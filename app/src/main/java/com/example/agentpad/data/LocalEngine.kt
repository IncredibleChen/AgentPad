package com.example.agentpad.data

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import com.geniex.sdk.GenieXSdk
import com.geniex.sdk.LlmWrapper
import com.geniex.sdk.ModelManagerWrapper
import com.geniex.sdk.VlmWrapper
import com.geniex.sdk.bean.ChatMessage as SdkChatMessage
import com.geniex.sdk.bean.ChatTemplateGrammar
import com.geniex.sdk.bean.ToolCall as SdkToolCall
import com.geniex.sdk.bean.ComputeUnitValue
import com.geniex.sdk.bean.GenerationConfig
import com.geniex.sdk.bean.HubSource
import com.geniex.sdk.bean.LlmCreateInput
import com.geniex.sdk.bean.LlmStreamResult
import com.geniex.sdk.bean.ModelConfig
import com.geniex.sdk.bean.ModelPullInput
import com.geniex.sdk.bean.ModelType
import com.geniex.sdk.bean.ProfilingData
import com.geniex.sdk.bean.RuntimeIdValue
import com.geniex.sdk.bean.SamplerConfig
import com.geniex.sdk.bean.VlmChatMessage
import com.geniex.sdk.bean.VlmContent
import com.geniex.sdk.bean.VlmCreateInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToLong

/**
 * 本地推理引擎抽象：所有对话 / 加载 / 模型管理调用都收口到这里。
 * - 默认实现 [GenieXLocalEngine]：高通 GenieX Android SDK（全量 AAR，NPU / GPU / CPU）。
 * - 备用实现 [LlamaServerEngine]：把请求转给外部已启动的 llama-server（OpenAI 兼容）。
 * 若后续需要整体切换后端，只替换实现即可，UI 与对话编排不用改写。
 */
interface LocalEngine {
    suspend fun initialize(): Result<Unit>

    suspend fun listModelKeys(): List<String>

    suspend fun pathsOf(modelName: String): LocalModelPaths?

    /** 按 设备偏好 → 可用后端回退链 加载模型；[onAttempt] 用于 UI 展示当前尝试的计算单元。 */
    suspend fun load(
        modelName: String,
        nCtx: Int,
        compute: LocalCompute,
        backend: LocalBackend,
        llamaUrl: String,
        options: LocalInferenceOptions = LocalInferenceOptions(),
        onAttempt: (String) -> Unit = {},
    ): Result<LocalLoadInfo>

    /** 部署后自检：用极短提示试跑一次，返回首 token 延迟与生成速度。 */
    suspend fun warmup(
        modelName: String,
        contextTokens: Int,
        compute: LocalCompute,
        options: LocalInferenceOptions = LocalInferenceOptions(),
    ): Result<LocalRunStats>

    suspend fun stop()

    suspend fun release(modelName: String? = null)

    suspend fun removeModel(modelName: String): Result<Unit>

    suspend fun removeAllModels(): Result<Unit>

    fun loadedKey(): String?

    fun lastStats(): LocalRunStats?

    fun streamChat(
        profile: ProviderProfile,
        history: List<ChatMessage>,
        systemPrompt: String,
        effort: Effort,
        resolve: (AttachmentRef) -> ResolvedAttachment?,
        settings: AppSettings,
        /** OpenAI tools JSON；为 null 或空白时不启用工具调用。 */
        toolsJson: String? = null,
        /** 可选工具执行器（文档工具等）；为 null 时只执行 LocalTools 内置工具。 */
        toolExecutor: (suspend (LocalToolCall) -> String)? = null,
    ): Flow<StreamEvent>

    /** 拉取 Hugging Face 模型（仅供 GenieX 内置引擎）。 */
    fun pullModel(modelName: String, precision: String, hfToken: String): Flow<LocalPullEvent> =
        flowOf(LocalPullEvent.Error(-1, "当前引擎不支持应用内下载模型"))

    /** 从本地目录导入 GGUF / QAI Hub 模型包（仅供 GenieX 内置引擎）。 */
    fun pullLocal(directoryPath: String, cacheKey: String): Flow<LocalPullEvent> =
        flowOf(LocalPullEvent.Error(-1, "当前引擎不支持应用内导入模型"))

    /** 切换 GenieX 模型下载源：true 走国内镜像 hf-mirror.com，false 走 Hugging Face 官方。 */
    fun setDownloadMirror(enabled: Boolean) = Unit

    /** 标记下一次本地生成前清空会话 KV 缓存（切换会话 / 重新生成 / 独立任务开始时调用，不按每轮调用）。 */
    fun requestSessionReset() = Unit

    /** 立即清空当前本地会话 KV 缓存；仅会话边界使用，保留普通多轮的前缀缓存复用。 */
    suspend fun resetSession() = Unit

    /** 绑定当前会话 ID：用于按会话隔离并限额 VLM 压缩图片缓存。 */
    fun setConversationContext(id: String?) = Unit

    /** 温控降载：热状态偏高时把后续加载/重载的线程数上限降到 [cap]（null 恢复用户设置）。 */
    fun setThermalThreadCap(cap: Int?) = Unit

    /** 当前实际加载配置的紧凑只读描述（未加载返回 null），用于界面展示「实际 vs 待生效」。 */
    fun loadedConfigSummary(): String? = null
}

class GenieXLocalEngine(private val app: Context) : LocalEngine {
    private val initMutex = Mutex()

    @Volatile
    private var sdkReady = false

    private val pendingSessionReset = AtomicBoolean(false)

    /** 全局锁序仅允许 loadMutex -> genMutex；生成路径只持有 genMutex，绝不在其中获取 loadMutex。 */
    private val lifecycle = SessionLifecycle<Loaded>(
        onStop = { cur ->
            runCatching { cur.llm?.stopStream() }
            runCatching { cur.vlm?.stopStream() }
        },
        onClose = { cur ->
            runCatching { cur.llm?.close() }
            runCatching { cur.vlm?.close() }
        },
    )

    @Volatile
    private var lastStatsValue: LocalRunStats? = null

    @Volatile
    private var lastColdLoadMs = 0L

    @Volatile
    private var conversationContextId: String? = null

    @Volatile
    private var thermalThreadCap: Int? = null

    @Volatile
    private var mirrorEnabled = true

    init {
        applyDownloadEndpoint(true)
    }

    override fun setDownloadMirror(enabled: Boolean) {
        mirrorEnabled = enabled
        applyDownloadEndpoint(enabled)
    }

    override fun requestSessionReset() {
        pendingSessionReset.set(true)
    }

    override fun setConversationContext(id: String?) {
        conversationContextId = id
    }

    override fun setThermalThreadCap(cap: Int?) {
        thermalThreadCap = cap?.coerceIn(LocalParamBounds.THREADS_MIN, LocalParamBounds.THREADS_MAX)
    }

    override fun loadedConfigSummary(): String? {
        val cur = lifecycle.value() ?: return null
        val o = cur.options
        return "模型 ${cur.key.substringAfterLast('/')} · ${cur.backendLabel} · ctx=${cur.nCtx} · " +
            "线程 Decode ${o.threads} / Prefill ${o.threadsBatch} · nBatch ${o.nBatch} / nUBatch ${o.nUBatch} · " +
            "ngl=${o.nGpuLayers} · nSeqMax=${o.nSeqMax} · power=${o.powerMode.wire} · " +
            "load_mode=${if (o.useMmap && cur.backendLabel.startsWith("CPU")) "mmap" else "默认"}"
    }

    /** 清空当前会话 KV 缓存：只在会话切换 / 重新生成 / 新任务时调用，不按每轮生成调用。 */
    override suspend fun resetSession() {
        pendingSessionReset.set(true)
        lifecycle.genMutex.withLock {
            if (!pendingSessionReset.compareAndSet(true, false)) return@withLock
            val slot = lifecycle.slot() ?: return@withLock
            if (slot.stopping.get() || slot.closed.get()) return@withLock
            resetNative(slot.value)
        }
    }

    private suspend fun resetNative(session: Loaded) {
        runCatching { session.llm?.reset() }
        runCatching { session.vlm?.reset() }
    }

    /** 进程 PSS 与系统可用内存（MB）；每轮推理完成后采样一次。 */
    private fun sampleMemoryMb(): Pair<Int, Long> {
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val availMb = runCatching {
            val mi = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mi)
            mi.availMem / (1024L * 1024L)
        }.getOrDefault(0L)
        @Suppress("DEPRECATION")
        val pssMb = runCatching {
            val infos = am?.getProcessMemoryInfo(intArrayOf(Process.myPid()))
            (infos?.firstOrNull()?.totalPss ?: 0) / 1024
        }.getOrDefault(0)
        return pssMb to availMb
    }

    private fun thermalLabelNow(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "N/A"
        val status = runCatching {
            (app.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.currentThermalStatus
                ?: PowerManager.THERMAL_STATUS_NONE
        }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)
        return when (status) {
            PowerManager.THERMAL_STATUS_NONE -> "NONE"
            PowerManager.THERMAL_STATUS_LIGHT -> "LIGHT"
            PowerManager.THERMAL_STATUS_MODERATE -> "MODERATE"
            PowerManager.THERMAL_STATUS_SEVERE -> "SEVERE"
            PowerManager.THERMAL_STATUS_CRITICAL -> "CRITICAL"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "EMERGENCY"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "SHUTDOWN"
            else -> "UNKNOWN($status)"
        }
    }

    private fun recordColdLoad(modelKey: String, backendLabel: String, runtimeId: String, startedAt: Long): Long {
        val ms = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
        lastColdLoadMs = ms
        val (pss, avail) = sampleMemoryMb()
        Log.i(
            PERF_TAG,
            "load model=$modelKey runtime=$runtimeId backend=$backendLabel coldLoadMs=$ms " +
                "pssMb=$pss availMemMb=$avail thermal=${thermalLabelNow()}",
        )
        return ms
    }

    /**
     * 统一性能埋点：冷加载 / TTFT / Decode 耗时与 tok/s（优先 SDK ProfilingData，缺失时用首 token→结束自测）/
     * 输出 tokens / 后端标签 / PSS / 可用内存 / 热状态，输出到固定 Logcat Tag [PERF_TAG]。
     */
    private fun buildRunStats(
        modelKey: String,
        backendLabel: String,
        profile: ProfilingData?,
        measuredTtftMs: Long,
        firstTokenAt: Long,
        endAt: Long,
        generatedText: String,
        coldLoadMs: Long,
        round: Int,
        maxTokens: Int,
        fallbackTokens: Long = 0L,
    ): LocalRunStats {
        val outTokens = profile?.generatedTokens?.takeIf { it > 0L }
            ?: estimateTokens(generatedText).toLong().takeIf { it > 0L }
            ?: fallbackTokens
        val measuredDecodeMs = if (firstTokenAt > 0L && endAt > firstTokenAt) endAt - firstTokenAt else 0L
        val sdkDecodeMs = profile?.decodeTimeMs?.takeIf { it > 0.0 }?.toLong() ?: 0L
        val sdkSpeed = profile?.decodingSpeed?.takeIf { it > 0.0 }?.toFloat() ?: 0f
        val decodeMs: Long
        val decodeSpeed: Float
        val source: String
        when {
            sdkDecodeMs > 0L && outTokens > 0L -> {
                decodeMs = sdkDecodeMs
                decodeSpeed = (outTokens * 1000.0 / sdkDecodeMs).toFloat()
                source = "sdk_decode_time"
            }
            sdkSpeed > 0f -> {
                decodeMs = if (outTokens > 0L) (outTokens * 1000.0 / sdkSpeed).roundToLong() else 0L
                decodeSpeed = sdkSpeed
                source = "sdk_speed"
            }
            measuredDecodeMs > 0L && outTokens > 0L -> {
                decodeMs = measuredDecodeMs
                decodeSpeed = outTokens * 1000f / measuredDecodeMs
                source = "measured"
            }
            else -> {
                decodeMs = 0L
                decodeSpeed = 0f
                source = "none"
            }
        }
        val ttftMs = profile?.ttftMs?.takeIf { it > 0.0 }?.roundToLong() ?: measuredTtftMs.coerceAtLeast(0L)
        val (pssMb, availMemMb) = sampleMemoryMb()
        val thermal = thermalLabelNow()
        val stats = LocalRunStats(
            modelKey = modelKey,
            backendLabel = backendLabel,
            ttftMs = ttftMs,
            tokensPerSec = decodeSpeed,
            promptTokens = profile?.promptTokens ?: 0L,
            generatedTokens = outTokens,
            loadMs = coldLoadMs,
            decodeTimeMs = decodeMs,
            decodeSource = source,
            pssMb = pssMb,
            availMemMb = availMemMb,
            thermalLabel = thermal,
            round = round,
            maxTokens = maxTokens,
        )
        Log.i(
            PERF_TAG,
            "inference model=$modelKey backend=$backendLabel round=$round coldLoadMs=$coldLoadMs ttftMs=$ttftMs " +
                "decodeTokPerSec=${String.format(Locale.US, "%.2f", decodeSpeed)} decodeSource=$source decodeMs=$decodeMs " +
                "outputTokens=$outTokens promptTokens=${profile?.promptTokens ?: 0L} maxTokens=$maxTokens " +
                "pssMb=$pssMb availMemMb=$availMemMb thermal=$thermal",
        )
        return stats
    }

    /** GenieX 原生层通过环境变量 HF_ENDPOINT 选择 Hugging Face 站点，这里在进程内覆盖为镜像或官方源。 */
    private fun applyDownloadEndpoint(mirror: Boolean) {
        val endpoint = if (mirror) MIRROR_HF_ENDPOINT else OFFICIAL_HF_ENDPOINT
        runCatching { android.system.Os.setenv("HF_ENDPOINT", endpoint, true) }
    }

    private data class Loaded(
        val key: String,
        val nCtx: Int,
        val compute: LocalCompute,
        val runtimeId: String,
        val options: LocalInferenceOptions,
        val modelType: ModelType,
        val backendLabel: String,
        val llm: LlmWrapper? = null,
        val vlm: VlmWrapper? = null,
    )

    private class LocalGenerationFailure(val original: Throwable) : IOException(friendlyLocalError(original, "本地生成失败"))

    /** 识别 VLM 前缀缓存无法复用错误（GENIEX_ERROR_VLM_PREFIX_REUSE_FAILED = -201202）。 */
    private fun isVlmPrefixReuseFailure(t: Throwable): Boolean {
        var cur: Throwable? = t
        var depth = 0
        while (cur != null && depth < 6) {
            val msg = cur.message.orEmpty()
            if (msg.contains("prefix reuse", ignoreCase = true) ||
                msg.contains("PREFIX_REUSE", ignoreCase = true) ||
                msg.contains("-201202")
            ) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    override suspend fun initialize(): Result<Unit> = initMutex.withLock {
        if (sdkReady) return@withLock Result.success(Unit)
        withContext(Dispatchers.IO) {
            try {
                applyDownloadEndpoint(mirrorEnabled)
                val dataDir = File(app.filesDir, "geniex").apply { mkdirs() }
                var initError: String? = null
                GenieXSdk.getInstance().init(app, object : GenieXSdk.InitCallback {
                    override fun onSuccess() = Unit
                    override fun onFailure(reason: String) {
                        initError = reason
                    }
                })
                if (!initError.isNullOrBlank()) {
                    throw IOException("GenieX 初始化失败：${initError!!.trim()}")
                }
                val mm = ModelManagerWrapper.init(dataDir.absolutePath)
                if (mm.isFailure) throw mm.exceptionOrNull() ?: IOException("模型管理器初始化失败")
                sdkReady = true
                Result.success(Unit)
            } catch (t: Throwable) {
                Result.failure(IOException(friendlyLocalError(t, "本地推理运行时初始化失败")))
            }
        }
    }

    override suspend fun listModelKeys(): List<String> {
        if (initialize().isFailure) return emptyList()
        return withContext(Dispatchers.IO) {
            runCatching { ModelManagerWrapper.list() }.getOrElse { emptyList() }
        }
    }

    override suspend fun pathsOf(modelName: String): LocalModelPaths? {
        if (initialize().isFailure) return null
        val p = withContext(Dispatchers.IO) {
            runCatching { ModelManagerWrapper.getPaths(modelName) }.getOrNull()
        } ?: return null
        return LocalModelPaths(
            modelPath = p.model_path,
            modelDir = p.model_dir,
            runtimeId = p.runtime_id.ifBlank { RuntimeIdValue.LLAMA_CPP.value ?: "llama_cpp" },
            modelType = p.model_type.name,
            mmprojPath = p.mmproj_path,
            tokenizerPath = p.tokenizer_path,
        )
    }

    override fun loadedKey(): String? = lifecycle.value()?.key

    override fun lastStats(): LocalRunStats? = lastStatsValue

    override fun pullModel(modelName: String, precision: String, hfToken: String): Flow<LocalPullEvent> =
        pullFlowWith(
            ModelPullInput(
                model_name = modelName,
                precision = precision,
                hub = HubSource.HUGGINGFACE,
                hf_token = hfToken.trim().takeIf { it.isNotBlank() },
            ),
        )

    override fun pullLocal(directoryPath: String, cacheKey: String): Flow<LocalPullEvent> =
        pullFlowWith(
            ModelPullInput(
                model_name = cacheKey,
                hub = HubSource.LOCALFS,
                local_path = directoryPath,
            ),
        )

    private fun pullFlowWith(input: ModelPullInput): Flow<LocalPullEvent> = callbackFlow {
        val init = initialize()
        if (init.isFailure) {
            trySend(LocalPullEvent.Error(-1, init.exceptionOrNull()?.message ?: "推理运行时初始化失败"))
            close()
            return@callbackFlow
        }
        val job = launch(Dispatchers.IO) {
            try {
                ModelManagerWrapper.pullFlow(input).collect { ev ->
                    when (ev) {
                        is ModelManagerWrapper.PullEvent.Progress -> {
                            val files = ev.files.map {
                                LocalFileProgress(
                                    fileName = it.file_name,
                                    downloadedBytes = it.downloaded_bytes,
                                    totalBytes = it.total_bytes,
                                )
                            }
                            trySend(LocalPullEvent.Progress(files))
                        }
                        ModelManagerWrapper.PullEvent.Completed -> {
                            trySend(LocalPullEvent.Completed)
                            close()
                        }
                        is ModelManagerWrapper.PullEvent.Error -> {
                            trySend(LocalPullEvent.Error(ev.code, ev.message))
                            close()
                        }
                    }
                }
                close()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                trySend(LocalPullEvent.Error(-1, friendlyLocalError(t, "模型拉取失败")))
                close()
            }
        }
        awaitClose { job.cancel() }
    }

    /** 优先尝试以 load_mode=mmap 创建 LLM 句柄（GenieX C API 桥接）；不可用/失败时回退官方 builder（无 mmap）。 */
    private suspend fun createLlmWithMmap(input: LlmCreateInput, tryMmap: Boolean): Pair<LlmWrapper, Boolean> {
        if (tryMmap && GenieXMmapBridge.available()) {
            GenieXMmapBridge.createLlm(input, "mmap").getOrNull()?.let { return it to true }
        }
        return LlmWrapper.builder().llmCreateInput(input).build().getOrThrow() to false
    }

    /** 优先尝试以 load_mode=mmap 创建 VLM 句柄（GenieX C API 桥接）；不可用/失败时回退官方 builder（无 mmap）。 */
    private suspend fun createVlmWithMmap(input: VlmCreateInput, tryMmap: Boolean): Pair<VlmWrapper, Boolean> {
        if (tryMmap && GenieXMmapBridge.available()) {
            GenieXMmapBridge.createVlm(input, "mmap").getOrNull()?.let { return it to true }
        }
        return VlmWrapper.builder().vlmCreateInput(input).build().getOrThrow() to false
    }

    private fun candidatesFor(runtimeId: String, compute: LocalCompute): List<String?> {
        // QNN / AI Engine Direct 仅支持 NPU
        if (runtimeId.equals(RuntimeIdValue.QAIRT.value, ignoreCase = true)) return listOf(null)
        return when (compute) {
            // 显式 NPU 候选：避免 null 触发 llama.cpp 的 Hybrid 路径；失败按 GPU -> CPU 回退
            LocalCompute.AUTO -> listOf(
                ComputeUnitValue.NPU.value,
                ComputeUnitValue.GPU.value,
                ComputeUnitValue.CPU.value,
            )
            LocalCompute.NPU -> listOf(ComputeUnitValue.NPU.value, ComputeUnitValue.GPU.value, ComputeUnitValue.CPU.value)
            LocalCompute.GPU -> listOf(ComputeUnitValue.GPU.value, ComputeUnitValue.CPU.value)
            LocalCompute.CPU -> listOf(ComputeUnitValue.CPU.value)
        }
    }

    private fun labelFor(runtimeId: String, candidate: String?): String = when {
        runtimeId.equals(RuntimeIdValue.QAIRT.value, ignoreCase = true) -> "Hexagon NPU · QNN"
        candidate == null -> "Hexagon NPU / Hybrid"
        candidate == ComputeUnitValue.NPU.value -> "Hexagon NPU"
        candidate == ComputeUnitValue.HYBRID.value -> "NPU + CPU 混合"
        candidate == ComputeUnitValue.GPU.value -> "Adreno GPU（OpenCL）"
        candidate == ComputeUnitValue.CPU.value -> "CPU"
        else -> candidate
    }

    override suspend fun load(
        modelName: String,
        nCtx: Int,
        compute: LocalCompute,
        backend: LocalBackend,
        llamaUrl: String,
        options: LocalInferenceOptions,
        onAttempt: (String) -> Unit,
    ): Result<LocalLoadInfo> {
        if (backend == LocalBackend.LLAMA_SERVER) {
            return Result.failure(IOException("当前使用 llama-server 备用引擎，无需应用内加载模型"))
        }
        val init = initialize()
        if (init.isFailure) return Result.failure(init.exceptionOrNull() ?: IOException("推理运行时初始化失败"))
        return lifecycle.loadMutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    val paths = ModelManagerWrapper.getPaths(modelName)
                        ?: throw IOException("未找到模型文件，请重新部署或导入")
                    val runtimeId = paths.runtime_id.ifBlank { RuntimeIdValue.LLAMA_CPP.value ?: "llama_cpp" }
                    val safeCtx = nCtx.coerceIn(LocalParamBounds.CONTEXT_MIN, LocalParamBounds.CONTEXT_MAX)
                    val baseOptions = options.copy(
                        threads = options.threads.coerceIn(LocalParamBounds.THREADS_MIN, LocalParamBounds.THREADS_MAX),
                        threadsBatch = options.threadsBatch.coerceIn(LocalParamBounds.THREADS_MIN, LocalParamBounds.THREADS_MAX),
                    ).sanitized()
                    val cap = thermalThreadCap
                    val safeOptions = if (cap != null) {
                        baseOptions.copy(
                            threads = minOf(baseOptions.threads, cap),
                            threadsBatch = minOf(baseOptions.threadsBatch, cap),
                        )
                    } else {
                        baseOptions
                    }
                    val curSlot = lifecycle.slot()
                    val cur = curSlot?.value
                    if (curSlot != null && cur != null && !curSlot.stopping.get() && !curSlot.closed.get()) {
                        // 仅当真正进入 ModelConfig 的加载参数全部一致时复用已加载会话；采样参数无需重载
                        if (cur.key == modelName && cur.nCtx == safeCtx && cur.compute == compute &&
                            cur.runtimeId == runtimeId && cur.options.threads == safeOptions.threads &&
                            cur.options.threadsBatch == safeOptions.threadsBatch &&
                            cur.options.useMmap == safeOptions.useMmap &&
                            cur.options.nBatch == safeOptions.nBatch &&
                            cur.options.nUBatch == safeOptions.nUBatch &&
                            cur.options.nGpuLayers == safeOptions.nGpuLayers &&
                            cur.options.nSeqMax == safeOptions.nSeqMax &&
                            cur.options.powerMode == safeOptions.powerMode
                        ) {
                            return@withContext Result.success(
                                LocalLoadInfo(cur.backendLabel, cur.runtimeId, cur.modelType.name, loadMs = 0L),
                            )
                        }
                    }
                    // 卸载旧模型：摘除引用并标记 stopping → stopStream → 等 genMutex 在途生成退出 → close
                    lifecycle.unloadLocked()
                    val loadStartAt = SystemClock.elapsedRealtime()
                    val candidates = candidatesFor(runtimeId, compute)
                    val modelType = paths.model_type
                    val useVlm = modelType == ModelType.VLM || !paths.mmproj_path.isNullOrBlank()
                    // Decode / Prefill 线程数分别可调（默认 6 / 6）：骁龙 8 Elite 为 2 超大核 + 6 大核
                    val threads = safeOptions.threads
                    val threadsBatch = safeOptions.threadsBatch
                    val isQairt = runtimeId.equals(RuntimeIdValue.QAIRT.value, ignoreCase = true)
                    var lastError: Throwable? = null
                    var lastLabel = ""
                    for (candidate in candidates) {
                        currentCoroutineContext().ensureActive()
                        val baseLabel = labelFor(runtimeId, candidate)
                        lastLabel = baseLabel
                        onAttempt(baseLabel)
                        try {
                            // qairt 仅支持 NPU，显式传 0 避免传入插件不接受的上下文 / GPU 层参数
                            val config = ModelConfig(
                                nCtx = if (isQairt) 0 else safeCtx,
                                nThreads = threads,
                                nThreadsBatch = threadsBatch,
                                nBatch = safeOptions.nBatch,
                                nUBatch = safeOptions.nUBatch,
                                nSeqMax = safeOptions.nSeqMax,
                                nGpuLayers = if (isQairt) 0 else safeOptions.nGpuLayers,
                                power_mode = safeOptions.powerMode.wire,
                            )
                            // Use mmap 仅作用于 CPU 推理路径：Hexagon NPU / Adreno GPU 需要把权重搬运到专用内存，
                            // 与 GenieX 桌面端 mmap_matrix（CPU=true、GPU/NPU=false）一致；失败会自动回退官方加载。
                            val tryMmap = safeOptions.useMmap && candidate == ComputeUnitValue.CPU.value
                            if (useVlm) {
                                // NPU 上显式把 ViT 放 CPU，避免与 LM 争抢 / 共享 HTP0；失败时回退 SDK 默认 ViT 设备
                                val vitAttempts = if (candidate == ComputeUnitValue.NPU.value) listOf("cpu", null) else listOf(null)
                                var vlm: VlmWrapper? = null
                                var usedMmap = false
                                var createError: Throwable? = null
                                for (vitDevice in vitAttempts) {
                                    currentCoroutineContext().ensureActive()
                                    try {
                                        val input = VlmCreateInput(
                                            model_path = paths.model_path,
                                            mmproj_path = paths.mmproj_path,
                                            config = config,
                                            runtime_id = runtimeId,
                                            compute_unit = candidate,
                                            vit_device_id = vitDevice,
                                        )
                                        val created = createVlmWithMmap(input, tryMmap)
                                        vlm = created.first
                                        usedMmap = created.second
                                        createError = null
                                        break
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (t: Throwable) {
                                        createError = t
                                    }
                                }
                                val wrapper = vlm ?: throw (createError ?: IOException("创建 VLM 失败"))
                                val label = if (usedMmap) "$baseLabel · mmap" else baseLabel
                                lastLabel = label
                                try {
                                    currentCoroutineContext().ensureActive()
                                } catch (ce: CancellationException) {
                                    runCatching { wrapper.close() }
                                    throw ce
                                }
                                lifecycle.install(
                                    Loaded(modelName, safeCtx, compute, runtimeId, safeOptions, ModelType.VLM, label, vlm = wrapper),
                                )
                                val loadMs = recordColdLoad(modelName, label, runtimeId, loadStartAt)
                                return@withContext Result.success(
                                    LocalLoadInfo(label, runtimeId, ModelType.VLM.name, loadMs),
                                )
                            } else {
                                val input = LlmCreateInput(
                                    model_path = paths.model_path,
                                    tokenizer_path = paths.tokenizer_path,
                                    config = config,
                                    runtime_id = runtimeId,
                                    compute_unit = candidate,
                                )
                                val (llm, usedMmap) = createLlmWithMmap(input, tryMmap)
                                val label = if (usedMmap) "$baseLabel · mmap" else baseLabel
                                lastLabel = label
                                try {
                                    currentCoroutineContext().ensureActive()
                                } catch (ce: CancellationException) {
                                    runCatching { llm.close() }
                                    throw ce
                                }
                                lifecycle.install(
                                    Loaded(modelName, safeCtx, compute, runtimeId, safeOptions, ModelType.LLM, label, llm = llm),
                                )
                                val loadMs = recordColdLoad(modelName, label, runtimeId, loadStartAt)
                                return@withContext Result.success(
                                    LocalLoadInfo(label, runtimeId, ModelType.LLM.name, loadMs),
                                )
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            lastError = t
                        }
                    }
                    Result.failure(
                        IOException(
                            "加载失败（已尝试 ${candidates.size} 个计算单元，最后尝试 $lastLabel）：" +
                                (lastError?.message?.takeIf { it.isNotBlank() } ?: lastError?.javaClass?.simpleName ?: "未知错误"),
                        ),
                    )
                } catch (ce: CancellationException) {
                    lifecycle.unloadLocked()
                    throw ce
                } catch (t: Throwable) {
                    Result.failure(IOException(friendlyLocalError(t, "模型加载失败")))
                }
            }
        }
    }

    override suspend fun warmup(
        modelName: String,
        contextTokens: Int,
        compute: LocalCompute,
        options: LocalInferenceOptions,
    ): Result<LocalRunStats> {
        return try {
            val info = load(modelName, contextTokens, compute, LocalBackend.GENIEX, "", options).getOrThrow()
            val coldLoadMs = info.loadMs.takeIf { it > 0L } ?: lastColdLoadMs
            val probe = "你好"
            val genConfig = GenerationConfig(
                // 仅预热权重与内核：极短输出（SDK 接受正整数 maxTokens，8 足够触发 prefill + 首个 decode step）
                maxTokens = 8,
                samplerConfig = SamplerConfig(
                    temperature = 0.6f,
                    topP = 0.9f,
                    topK = 40,
                    repetitionPenalty = 1.05f,
                ),
            )
            var stats: LocalRunStats? = null
            var gotText = false
            var firstTokenAt = 0L
            val warmText = StringBuilder()
            val warmStartAt = SystemClock.elapsedRealtime()
            lifecycle.genMutex.withLock {
                val slot = lifecycle.slot() ?: throw IOException("模型尚未加载")
                if (slot.stopping.get() || slot.closed.get() || slot.value.key != modelName) {
                    throw IOException("模型尚未加载")
                }
                val session = slot.value
                withContext(NonCancellable) {
                    val formatted = if (session.modelType == ModelType.VLM) {
                        session.vlm!!.applyChatTemplate(
                            arrayOf(VlmChatMessage("user", listOf(VlmContent("text", probe)))),
                            null,
                            false,
                        ).getOrThrow().formattedText
                    } else {
                        session.llm!!.applyChatTemplate(arrayOf(SdkChatMessage("user", probe)), null, false).getOrThrow().formattedText
                    }
                    val flow = if (session.modelType == ModelType.VLM) {
                        session.vlm!!.generateStreamFlow(formatted, genConfig)
                    } else {
                        session.llm!!.generateStreamFlow(prompt = formatted, config = genConfig)
                    }
                    flow.collect { res ->
                        when (res) {
                            is LlmStreamResult.Token -> if (res.text.isNotEmpty()) {
                                if (firstTokenAt == 0L) firstTokenAt = SystemClock.elapsedRealtime()
                                gotText = true
                                warmText.append(res.text)
                            }
                            is LlmStreamResult.Completed -> {
                                val endAt = SystemClock.elapsedRealtime()
                                stats = buildRunStats(
                                    modelKey = modelName,
                                    backendLabel = info.backendLabel,
                                    profile = res.profile,
                                    measuredTtftMs = if (firstTokenAt > 0L) firstTokenAt - warmStartAt else 0L,
                                    firstTokenAt = firstTokenAt,
                                    endAt = endAt,
                                    generatedText = warmText.toString(),
                                    coldLoadMs = coldLoadMs,
                                    round = 0,
                                    maxTokens = genConfig.maxTokens,
                                )
                            }
                            is LlmStreamResult.Error -> throw IOException(friendlyLocalError(res.throwable, "模型试跑失败"))
                        }
                    }
                }
            }
            val result = stats ?: buildRunStats(
                modelKey = modelName,
                backendLabel = info.backendLabel,
                profile = null,
                measuredTtftMs = 0L,
                firstTokenAt = firstTokenAt,
                endAt = SystemClock.elapsedRealtime(),
                generatedText = warmText.toString(),
                coldLoadMs = coldLoadMs,
                round = 0,
                maxTokens = genConfig.maxTokens,
                fallbackTokens = if (gotText) 1L else 0L,
            )
            lastStatsValue = result
            Result.success(result)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(IOException(friendlyLocalError(t, "模型试跑失败")))
        }
    }

    override suspend fun stop() {
        val slot = lifecycle.slot() ?: return
        slot.stopStreamIfOpen()
    }

    override suspend fun release(modelName: String?) {
        lifecycle.loadMutex.withLock {
            lifecycle.unloadLocked { modelName == null || it.key == modelName }
        }
    }

    override suspend fun removeModel(modelName: String): Result<Unit> {
        val init = initialize()
        if (init.isFailure) return Result.failure(init.exceptionOrNull() ?: IOException("推理运行时初始化失败"))
        release(modelName)
        return withContext(Dispatchers.IO) {
            val rc = runCatching { ModelManagerWrapper.remove(modelName) }.getOrElse {
                return@withContext Result.failure(IOException(friendlyLocalError(it, "删除模型失败")))
            }
            if (rc == 0) Result.success(Unit) else Result.failure(IOException("删除模型失败（返回码 $rc）"))
        }
    }

    override suspend fun removeAllModels(): Result<Unit> {
        val init = initialize()
        if (init.isFailure) return Result.failure(init.exceptionOrNull() ?: IOException("推理运行时初始化失败"))
        release(null)
        return withContext(Dispatchers.IO) {
            val rc = runCatching { ModelManagerWrapper.clean() }.getOrElse {
                return@withContext Result.failure(IOException(friendlyLocalError(it, "清空模型失败")))
            }
            if (rc == 0) Result.success(Unit) else Result.failure(IOException("清空模型失败（返回码 $rc）"))
        }
    }

    private data class LocalTurn(
        val role: String,
        val text: String,
        val images: List<String> = emptyList(),
        val toolCalls: List<LocalToolCall> = emptyList(),
        val toolCallId: String? = null,
        val toolName: String? = null,
        val reasoning: String? = null,
    )

    private data class UserTurnParts(
        val text: String,
        val images: List<AttachmentRef>,
    )

    override fun streamChat(
        profile: ProviderProfile,
        history: List<ChatMessage>,
        systemPrompt: String,
        effort: Effort,
        resolve: (AttachmentRef) -> ResolvedAttachment?,
        settings: AppSettings,
        toolsJson: String?,
        toolExecutor: (suspend (LocalToolCall) -> String)?,
    ): Flow<StreamEvent> = callbackFlow {
        val job = launch(Dispatchers.IO) {
            try {
                val modelKey = profile.localModelId ?: profile.model
                val cacheSessionId = conversationContextId
                val info = load(
                    modelName = modelKey,
                    nCtx = profile.contextInput,
                    compute = settings.localCompute,
                    backend = settings.localBackend,
                    llamaUrl = settings.llamaServerUrl,
                    options = settings.localInferenceOptions(),
                ).getOrElse { throw IOException(friendlyLocalError(it, "模型加载失败")) }
                val coldLoadMs = info.loadMs.takeIf { it > 0L } ?: lastColdLoadMs

                val isVlm = info.modelType == ModelType.VLM.name
                val visionOn = isVlm && profile.vision
                val toolMode = profile.toolCalling && !toolsJson.isNullOrBlank()
                val thinking = profile.reasoning
                val effortLevel = localEffortOf(effort)
                val family = localModelFamily(modelKey)
                // 默认（未开启“工具轮强制关思考”）时 System Prompt 全程字节级稳定，最大化 LLM Prefix Cache；
                // 开启后仅在工具回传 / 格式纠错轮次临时切回无思考引导版本（会降低前缀缓存命中，供 A/B 评估）
                val systemForThinking = if (thinking) {
                    listOf(systemPrompt.trim(), localThinkingDirective(effortLevel))
                        .filter { it.isNotBlank() }
                        .joinToString("\n\n")
                } else {
                    systemPrompt
                }
                val baseSystemPrompt = systemPrompt

                val turns = ArrayList<LocalTurn>()
                var hasUser = false
                var latestUserText = ""
                val mediaDir by lazy { VlmMediaCache.mediaDir(app.cacheDir) }
                for (m in history) {
                    if (m.role == Role.SYSTEM) continue
                    if (m.role == Role.USER) {
                        hasUser = true
                        val parts = buildUserTurn(m, resolve, isVlm, visionOn)
                        val paths = ArrayList<String>()
                        var failedImages = 0
                        if (parts.images.isNotEmpty()) {
                            val dir = mediaDir.apply { mkdirs() }
                            for (ref in parts.images) {
                                // 命中会话/附件缓存直接复用，跳过 Base64 读取与反复解码/缩放/JPEG 编码
                                val cached = VlmMediaCache.lookup(dir, cacheSessionId, ref)
                                val path = if (cached != null) {
                                    cached.absolutePath
                                } else {
                                    val dataUrl = resolve(ref)?.dataUrl
                                    if (dataUrl == null) {
                                        null
                                    } else {
                                        val base = VlmMediaCache.fileBaseName(cacheSessionId, ref)
                                        val saved = decodeAndSaveImage(dataUrl, dir, base)
                                        if (saved != null) {
                                            VlmMediaCache.afterStore(dir, cacheSessionId, File(saved))
                                        }
                                        saved
                                    }
                                }
                                if (!path.isNullOrBlank()) paths += path else failedImages++
                            }
                        }
                        val text = if (failedImages == 0) {
                            parts.text
                        } else {
                            parts.text + "\n\n[有 $failedImages 个图片附件无法解析，已跳过]"
                        }
                        latestUserText = parts.text
                        turns += LocalTurn(role = "user", text = text, images = paths)
                    } else {
                        turns += LocalTurn(role = "assistant", text = m.content)
                    }
                }
                if (!hasUser) {
                    trySend(StreamEvent.Completed)
                    close()
                    return@launch
                }

                var sessionResetConsumed = false
                var sessionReleased = false
                var parseRetryUsed = false
                var forceStrictNextRound = false
                var round = 0
                val maxToolRounds = settings.localMaxToolRounds
                    .coerceIn(LocalParamBounds.MAX_TOOL_ROUNDS_MIN, LocalParamBounds.MAX_TOOL_ROUNDS_MAX)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val useTools = toolMode && round < maxToolRounds
                    val currentTools = if (useTools) toolsJson else null
                    val toolFollowUp = turns.lastOrNull()?.role == "tool"
                    val forcedStrict = forceStrictNextRound
                    forceStrictNextRound = false
                    // 默认不按轮切换思考/System Prompt 以保持前缀字节稳定；仅在用户开启开关时对工具回传/纠错轮关闭思考
                    val forceNoThinkThisRound = settings.localForceNoThinkingOnTool && (toolFollowUp || forcedStrict)
                    val roundThinking = thinking && !forceNoThinkThisRound
                    val systemForTurn = if (roundThinking) systemForThinking else baseSystemPrompt
                    val taskMode = classifyLocalTask(modelKey, latestUserText, toolFollowUp, forceStrict = forcedStrict)
                    var promptTokens = estimatePromptTokens(systemForTurn, turns, currentTools, isVlm)
                    val contextTokens = profile.contextInput
                    // 发往原生层前的上下文兜底：仅在超预算时渐进压缩较早已完成的工具轮，最近一轮与静态系统/工具前缀保持不动
                    val toolEntries = turns.withIndex()
                        .filter { it.value.role == "tool" }
                        .map { it.index to it.value.text }
                    val trailingToolTurns = turns.takeLastWhile { it.role == "tool" }.size
                    val compression = planHistoryCompression(
                        toolTurns = toolEntries,
                        promptTokens = promptTokens,
                        contextTokens = contextTokens,
                        reserveOutputTokens = LOCAL_MIN_OUTPUT_TOKENS,
                        keepLatestToolTurns = trailingToolTurns,
                    )
                    if (compression.replacements.isNotEmpty()) {
                        for ((idx, newText) in compression.replacements) {
                            if (idx in turns.indices) turns[idx] = turns[idx].copy(text = newText)
                        }
                        promptTokens = compression.promptTokensAfter
                        Log.i(
                            TAG,
                            "context preflight compacted older tool turns=${compression.compressedTurns} savedTokens=${compression.savedTokens} promptTokens=$promptTokens ctx=$contextTokens",
                        )
                    }
                    if (compression.overflowTokens > 0 || !hasUsableLocalOutputBudget(promptTokens, contextTokens)) {
                        val reserve = LOCAL_MIN_OUTPUT_TOKENS + localSafetyMargin(contextTokens)
                        val message = "当前对话内容超出本地模型上下文窗口（估算提示词 $promptTokens tokens，窗口 $contextTokens tokens，至少需保留 $reserve tokens 输出与安全余量）。已压缩较早的工具结果仍无法容纳：请减少读取或粘贴的文档内容，或在「模型设置 → 本地模型 → 引擎与参数」将默认上下文长度调至 8192 后重试。"
                        Log.w(TAG, "context preflight rejected request: promptTokens=$promptTokens ctx=$contextTokens")
                        trySend(StreamEvent.Failure(message))
                        close()
                        return@launch
                    }
                    val maxTokens = localOutputBudget(
                        configuredMaxTokens = profile.maxTokens,
                        configuredContextTokens = contextTokens,
                        thinking = roundThinking,
                        effort = effortLevel,
                        promptTokens = promptTokens,
                    )
                    if (maxTokens < LOCAL_MIN_OUTPUT_TOKENS) {
                        val message = "当前对话内容过多，剩余输出空间不足（估算提示词 $promptTokens tokens，窗口 $contextTokens tokens）。请减少文档内容，或在「模型设置 → 本地模型 → 引擎与参数」将上下文长度调至 8192 后重试。"
                        trySend(StreamEvent.Failure(message))
                        close()
                        return@launch
                    }
                    val llmMessages = if (!isVlm) buildLlmMessages(systemForTurn, turns) else null
                    val vlmMessages = if (isVlm) buildVlmMessages(systemForTurn, turns) else null

                    var raw = ""
                    var emittedReasoning = 0
                    var emittedContent = 0

                    fun emitVisible(cutTool: Boolean) {
                        val visible = if (cutTool) raw.substring(0, toolVisibleCut(raw)) else raw
                        val idx = visible.indexOf("</think>")
                        val fullReasoning: String
                        val fullContent: String
                        when {
                            idx >= 0 -> {
                                fullReasoning = visible.substring(0, idx)
                                fullContent = visible.substring(idx + 8)
                            }
                            roundThinking -> {
                                fullReasoning = visible
                                fullContent = ""
                            }
                            else -> {
                                fullReasoning = ""
                                fullContent = visible
                            }
                        }
                        val reasoningText = fullReasoning.trimStart('\n', ' ')
                        if (reasoningText.length > emittedReasoning) {
                            val delta = reasoningText.substring(emittedReasoning)
                            emittedReasoning = reasoningText.length
                            if (delta.isNotEmpty()) trySend(StreamEvent.Delta("", delta))
                        }
                        val contentText = fullContent.trimStart('\n')
                        if (contentText.length > emittedContent) {
                            val delta = contentText.substring(emittedContent)
                            emittedContent = contentText.length
                            if (delta.isNotEmpty()) trySend(StreamEvent.Delta(delta, ""))
                        }
                    }

                    lifecycle.genMutex.withLock {
                        // 在 genMutex 内读取当前会话：若已被 release/切换摘除或标记 stopping，直接退出，
                        // 不进入原生 generate，避免 stopStream 已经发出后才开始新的生成。
                        val slot = lifecycle.slot()
                        if (slot == null || slot.stopping.get() || slot.closed.get()) {
                            sessionReleased = true
                            return@withLock
                        }
                        val session = slot.value
                        if (session.key != modelKey || (session.modelType == ModelType.VLM) != isVlm) {
                            sessionReleased = true
                            return@withLock
                        }
                        // 原生 generate 的 token 回调期间不响应协程取消；停止生成通过 stop() → stopStream() 结束
                        withContext(NonCancellable) {
                            if (!sessionResetConsumed && pendingSessionReset.compareAndSet(true, false)) {
                                resetNative(session)
                                sessionResetConsumed = true
                            }
                            val roundStartAt = SystemClock.elapsedRealtime()
                            val applied = if (isVlm) {
                                val vm = vlmMessages!!
                                session.vlm!!.applyChatTemplate(vm.toTypedArray(), currentTools, roundThinking).getOrThrow()
                            } else {
                                val cm = llmMessages!!
                                session.llm!!.applyChatTemplate(cm.toTypedArray(), currentTools, roundThinking).getOrThrow()
                            }
                            val formatted = applied.formattedText
                            // 仅在存在工具的轮次启用 ChatTemplateGrammar；普通对话无可约束输出，不传 grammar
                            val templateGrammar = if (useTools) {
                                applied.chatTemplateGrammar?.takeIf { !it.grammar.isNullOrBlank() }
                            } else {
                                null
                            }
                            if (useTools && templateGrammar == null) {
                                Log.w(
                                    TAG,
                                    "chat template returned no grammar for tools (model=$modelKey, round=$round); fallback to plain sampling",
                                )
                            }
                            var grammarEnabled = templateGrammar != null
                            var samplerConfig = buildLocalSampler(profile, family, taskMode, roundThinking, templateGrammar)
                            var prefixRetried = false
                            var grammarRetried = false
                            var firstTokenAt = 0L
                            var attemptStartedAt = roundStartAt
                            while (true) {
                                try {
                                    val flow = if (isVlm) {
                                        val vm = vlmMessages!!
                                        var gen = GenerationConfig(maxTokens = maxTokens, samplerConfig = samplerConfig)
                                        if (vm.any { msg -> msg.contents.any { it.type == "image" || it.type == "audio" } }) {
                                            // 原生侧要求 image_count / audio_count 与模板中的媒体标记数量一致
                                            gen = session.vlm!!.injectMediaPathsToConfig(vm.toTypedArray(), gen)
                                        }
                                        session.vlm!!.generateStreamFlow(formatted, gen)
                                    } else {
                                        val gen = GenerationConfig(maxTokens = maxTokens, samplerConfig = samplerConfig)
                                        session.llm!!.generateStreamFlow(prompt = formatted, config = gen)
                                    }
                                    flow.collect { res ->
                                        when (res) {
                                            is LlmStreamResult.Token -> {
                                                if (res.text.isNotEmpty() && firstTokenAt == 0L) {
                                                    firstTokenAt = SystemClock.elapsedRealtime()
                                                }
                                                raw += res.text
                                                if (res.text.isNotEmpty()) emitVisible(cutTool = useTools)
                                            }
                                            is LlmStreamResult.Completed -> {
                                                val endAt = SystemClock.elapsedRealtime()
                                                lastStatsValue = buildRunStats(
                                                    modelKey = modelKey,
                                                    backendLabel = info.backendLabel,
                                                    profile = res.profile,
                                                    measuredTtftMs = if (firstTokenAt > 0L) firstTokenAt - attemptStartedAt else 0L,
                                                    firstTokenAt = firstTokenAt,
                                                    endAt = endAt,
                                                    generatedText = raw,
                                                    coldLoadMs = coldLoadMs,
                                                    round = round + 1,
                                                    maxTokens = maxTokens,
                                                )
                                            }
                                            is LlmStreamResult.Error -> {
                                                throw LocalGenerationFailure(res.throwable)
                                            }
                                        }
                                    }
                                    break
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (t: Throwable) {
                                    val original = (t as? LocalGenerationFailure)?.original ?: t
                                    if (!prefixRetried && isVlm && raw.isEmpty() && isVlmPrefixReuseFailure(original)) {
                                        // VLM 前缀缓存与当前请求不兼容（GENIEX_ERROR_VLM_PREFIX_REUSE_FAILED）：
                                        // 只在不影响已输出内容时 reset 一次并重试当前请求，不按每轮无条件 reset。
                                        prefixRetried = true
                                        runCatching { session.vlm!!.reset() }
                                        firstTokenAt = 0L
                                        attemptStartedAt = SystemClock.elapsedRealtime()
                                        continue
                                    }
                                    if (grammarEnabled && !grammarRetried && raw.isEmpty() && isGrammarRejection(original)) {
                                        // 引擎拒绝模板 grammar（解析失败 / 不支持的模板）：回退普通采样并记录告警
                                        grammarRetried = true
                                        grammarEnabled = false
                                        Log.w(
                                            TAG,
                                            "GenieX rejected chat-template grammar (model=$modelKey, round=$round); " +
                                                "fallback to plain sampling: ${original.message ?: original.javaClass.simpleName}",
                                        )
                                        samplerConfig = buildLocalSampler(profile, family, taskMode, roundThinking, null)
                                        firstTokenAt = 0L
                                        attemptStartedAt = SystemClock.elapsedRealtime()
                                        continue
                                    }
                                    throw t
                                }
                            }
                        }
                    }
                    if (sessionReleased) break

                    // 用户在生成途中点击停止：不再解析 / 执行工具调用
                    currentCoroutineContext().ensureActive()
                    val rawText = raw
                    val calls = if (useTools) LocalToolParser.parse(rawText) else emptyList()
                    if (calls.isEmpty()) {
                        val hiddenMarker = useTools && LocalToolParser.hasMarker(rawText)
                        if (hiddenMarker && !parseRetryUsed) {
                            emitVisible(cutTool = true)
                            parseRetryUsed = true
                            forceStrictNextRound = true
                            Log.w(
                                TAG,
                                "tool call parse failed (model=$modelKey, round=$round, chars=${rawText.length}); retrying once with format hint",
                            )
                            trySend(StreamEvent.Delta("", "\n\n[工具调用格式解析失败，已要求模型按规范重试一次]\n"))
                            turns += LocalTurn(role = "user", text = TOOL_FORMAT_RETRY_PROMPT)
                            continue
                        }
                        if (useTools) {
                            // 模型输出了工具标记但无法解析（格式不支持/被截断）：不要把这些原始标记刷到正文
                            emitVisible(cutTool = hiddenMarker)
                            if (hiddenMarker) {
                                Log.w(
                                    TAG,
                                    "tool call parse still failed after retry (model=$modelKey, round=$round, chars=${rawText.length}); ignoring malformed call",
                                )
                                trySend(StreamEvent.Delta("", "\n\n[模型尝试调用工具，但调用格式无法解析或未完整输出，已忽略]"))
                            }
                        }
                        break
                    }

                    val beforeMarker = rawText.substring(0, toolVisibleCut(rawText))
                    val visibleAnswer = visibleContentOf(beforeMarker, roundThinking)
                    val hiddenReasoning = visibleReasoningOf(beforeMarker, roundThinking)
                    turns += LocalTurn(
                        role = "assistant",
                        text = visibleAnswer,
                        toolCalls = calls,
                        reasoning = hiddenReasoning,
                    )

                    val header = if (round == 0) "【工具调用】" else "【工具调用 · 第 ${round + 1} 轮】"
                    trySend(StreamEvent.Delta("", "\n\n$header\n"))

                    // 本轮已写入的 assistant(toolCalls) 轮次尚未计入 promptTokens，执行工具前先把其估算开销叠加进去
                    var projectedPromptTokens = promptTokens + 16 + estimateTokens(visibleAnswer) +
                        calls.sumOf { 16 + estimateTokens(it.name) + estimateTokens(it.arguments) }
                    for ((i, call) in calls.withIndex()) {
                        val argsShort = shortenArgs(call.arguments)
                        val line = buildString {
                            append("· ").append(call.name)
                            append("（").append(LocalTools.labelOf(call.name)).append("）")
                            if (argsShort.isNotBlank()) append(' ').append(argsShort)
                        }
                        if (i >= MAX_TOOL_CALLS) {
                            val skipped = "[跳过] 单次回复最多执行 $MAX_TOOL_CALLS 次工具调用"
                            trySend(StreamEvent.Delta("", "$line → $skipped\n"))
                            turns += LocalTurn(role = "tool", text = skipped, toolCallId = call.id, toolName = call.name)
                            projectedPromptTokens += 16 + estimateTokens(skipped)
                            continue
                        }
                        trySend(StreamEvent.Delta("", "$line → "))
                        // 根据当前窗口与已用提示词动态计算本工具结果的 token 预算；手动上限只能收紧、不能突破动态安全预算
                        val autoToolBudget = toolResultTokenBudget(contextTokens, projectedPromptTokens)
                        val userCap = settings.localCompactToolMaxTokens
                        val totalToolBudget = if (userCap > 0) {
                            minOf(autoToolBudget, userCap.coerceIn(LocalParamBounds.TOOL_COMPACT_CAP_MIN, LocalParamBounds.TOOL_COMPACT_CAP_MAX))
                        } else {
                            autoToolBudget
                        }
                        val remainingCalls = (calls.size - i).coerceAtLeast(1)
                        val callBudget = if (calls.size > 1) {
                            (totalToolBudget / remainingCalls).coerceAtLeast(MIN_TOOL_RESULT_TOKENS)
                        } else {
                            totalToolBudget
                        }
                        val execCall = if (call.tokenBudget == null) call.copy(tokenBudget = callBudget) else call
                        val result = try {
                            toolExecutor?.invoke(execCall) ?: LocalTools.execute(execCall, settings)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            "工具执行失败：${t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName}"
                        }
                        trySend(StreamEvent.Delta("", "${shortenResult(result)}\n"))
                        // 写入时一次性头尾压缩到动态 token 预算内，后续轮次保持同一文本（避免前缀缓存失效与上下文滚雪球）
                        val contextResult = if (settings.compactToolResults) {
                            compactToolResultForContext(result, callBudget).also { compacted ->
                                if (compacted != result) {
                                    Log.i(
                                        TAG,
                                        "context compact tool=${call.name} rawChars=${result.length} keptChars=${compacted.length} " +
                                            "tokens=${estimateTokens(compacted)} budgetTokens=$callBudget",
                                    )
                                }
                            }
                        } else {
                            result
                        }
                        turns += LocalTurn(role = "tool", text = contextResult, toolCallId = call.id, toolName = call.name)
                        projectedPromptTokens += 16 + estimateTokens(contextResult)
                    }
                    round++
                }
                trySend(StreamEvent.Completed)
                close()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val original = (t as? LocalGenerationFailure)?.original ?: t
                trySend(StreamEvent.Failure(friendlyLocalError(original, "本地生成失败")))
                close()
            }
        }
        awaitClose { job.cancel() }
    }

    /** 本地模型思考等级：以系统提示中的思考引导体现（LOW / MEDIUM / HIGH）。 */
    private fun localThinkingDirective(effort: Effort): String = when (effort) {
        Effort.LOW -> "【思考等级：低】请控制思考长度：只做必要的快速分析（1–3 个关键要点），避免反复推演和冗长铺陈，尽快给出答案。"
        Effort.HIGH -> "【思考等级：高】请充分、严谨地分步推理：拆解问题、核对约束与边界情况，验证关键步骤后再给出结论；最终答案保持清晰简洁。"
        else -> "【思考等级：中】请先梳理关键条件并做适度的分步分析，再给出清晰答案；控制思考长度，避免重复与发散。"
    }

    /** 估算本轮提示词 tokens（系统提示 + 工具 schema + 历史 / 附件），用于为生成长度预留上下文余量。 */
    private fun estimatePromptTokens(
        systemPrompt: String,
        turns: List<LocalTurn>,
        toolsJson: String?,
        isVlm: Boolean,
    ): Int {
        var total = 32 + estimateTokens(systemPrompt)
        if (!toolsJson.isNullOrBlank()) total += 32 + estimateTokens(toolsJson)
        for (t in turns) {
            total += 16 + estimateTokens(t.text)
            t.reasoning?.takeIf { it.isNotBlank() }?.let { total += estimateTokens(it) }
            for (call in t.toolCalls) {
                total += 16 + estimateTokens(call.name) + estimateTokens(call.arguments)
            }
            if (isVlm && t.images.isNotEmpty()) total += t.images.size * 256
        }
        return total
    }

    private fun buildLocalSampler(
        profile: ProviderProfile,
        family: LocalModelFamily,
        mode: LocalTaskMode,
        thinking: Boolean,
        grammar: ChatTemplateGrammar?,
    ): SamplerConfig {
        val preset = localSamplingPreset(
            family = family,
            mode = mode,
            thinking = thinking,
            profileTemperature = profile.temperature,
            overrideMinP = profile.minP,
            overridePresencePenalty = profile.presencePenalty,
            overrideTopP = profile.topP,
            overrideTopK = profile.topK,
            overrideRepetitionPenalty = profile.repetitionPenalty,
            overrideFrequencyPenalty = profile.frequencyPenalty,
        )
        return SamplerConfig(
            temperature = preset.temperature,
            topP = preset.topP,
            topK = preset.topK,
            minP = preset.minP,
            repetitionPenalty = preset.repetitionPenalty,
            presencePenalty = preset.presencePenalty,
            frequencyPenalty = preset.frequencyPenalty,
            seed = profile.seed,
            chatTemplateGrammar = grammar,
        )
    }

    private fun isGrammarRejection(t: Throwable): Boolean {
        var cur: Throwable? = t
        var depth = 0
        while (cur != null && depth < 6) {
            val msg = cur.message.orEmpty()
            if (msg.contains("grammar", ignoreCase = true) ||
                msg.contains("gbnf", ignoreCase = true)
            ) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    private fun buildLlmMessages(systemPrompt: String, turns: List<LocalTurn>): List<SdkChatMessage> {
        val out = ArrayList<SdkChatMessage>(turns.size + 1)
        if (systemPrompt.isNotBlank()) out += SdkChatMessage(role = "system", content = systemPrompt)
        for (t in turns) {
            out += SdkChatMessage(
                role = t.role,
                content = t.text,
                toolCalls = t.toolCalls.map { toSdkToolCall(it) },
                toolCallId = t.toolCallId,
                toolName = t.toolName,
                reasoningContent = t.reasoning,
            )
        }
        return out
    }

    private fun buildVlmMessages(systemPrompt: String, turns: List<LocalTurn>): List<VlmChatMessage> {
        val out = ArrayList<VlmChatMessage>(turns.size + 1)
        if (systemPrompt.isNotBlank()) {
            out += VlmChatMessage(role = "system", contents = listOf(VlmContent(type = "text", text = systemPrompt)))
        }
        for (t in turns) {
            val contents = ArrayList<VlmContent>()
            if (t.role == "user") {
                // mtmd 按 contents 顺序绑定媒体与文本，图片必须排在文本之前以匹配注入的 imagePaths
                t.images.forEach { p -> contents += VlmContent(type = "image", text = p) }
                if (t.text.isNotBlank()) contents += VlmContent(type = "text", text = t.text)
            } else if (t.text.isNotBlank()) {
                contents += VlmContent(type = "text", text = t.text)
            }
            if (contents.isEmpty()) contents += VlmContent(type = "text", text = "")
            out += VlmChatMessage(
                role = t.role,
                contents = contents,
                toolCalls = t.toolCalls.map { toSdkToolCall(it) },
                toolCallId = t.toolCallId,
                toolName = t.toolName,
                reasoningContent = t.reasoning,
            )
        }
        return out
    }

    private fun toSdkToolCall(call: LocalToolCall): SdkToolCall =
        SdkToolCall(id = call.id, name = call.name, arguments = call.arguments)

    private fun buildUserTurn(
        m: ChatMessage,
        resolve: (AttachmentRef) -> ResolvedAttachment?,
        isVlm: Boolean,
        visionOn: Boolean,
    ): UserTurnParts {
        if (m.role != Role.USER || m.attachments.isEmpty()) return UserTurnParts(m.content, emptyList())
        val sb = StringBuilder(m.content)
        val images = ArrayList<AttachmentRef>()
        m.attachments.forEach { ref ->
            when (ref.kind) {
                FileKind.IMAGE -> when {
                    visionOn && isVlm -> images += ref
                    isVlm -> sb.append("\n\n[图片附件：${ref.name}（模型设置中已关闭「图片输入」，未解析）]")
                    else -> sb.append("\n\n[图片附件：${ref.name}（当前本地模型为纯文本模型，不支持图片输入；可部署 Gemma 4 等多模态模型）]")
                }
                FileKind.OTHER -> sb.append("\n\n[附件：${ref.name}，${formatBytes(ref.size)}，该格式暂不支持文本提取]")
                else -> {
                    val text = resolve(ref)?.text.orEmpty()
                    if (text.isNotBlank()) {
                        sb.append("\n\n[附件：${ref.name}")
                        if (ref.truncated) sb.append("（内容较长，仅包含前 ${text.length} 字）")
                        sb.append("]\n").append(text)
                    } else {
                        sb.append("\n\n[附件：${ref.name}（未能提取文本内容）]")
                    }
                }
            }
        }
        return UserTurnParts(sb.toString(), images)
    }

    /** 把图片附件的 data URL 解码、缩放到最长边不超过 [MAX_IMAGE_SIDE] 并转为 JPEG 临时文件，供原生 VLM 按绝对路径读取。 */
    private fun decodeAndSaveImage(dataUrl: String, dir: File, namePrefix: String): String? {
        if (dataUrl.length > MAX_IMAGE_DATA_URL_CHARS) return null
        val comma = dataUrl.indexOf(',')
        val b64 = if (dataUrl.startsWith("data:") && comma >= 0) dataUrl.substring(comma + 1) else dataUrl
        val bytes = try {
            Base64.decode(b64, Base64.DEFAULT)
        } catch (oom: OutOfMemoryError) {
            return null
        } catch (t: Throwable) {
            return null
        }
        if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        } catch (oom: OutOfMemoryError) {
            return null
        } catch (t: Throwable) {
            return null
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val pixels = bounds.outWidth.toLong() * bounds.outHeight.toLong()
        if (pixels <= 0L || pixels > MAX_IMAGE_PIXELS) return null
        val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxSide / sample > MAX_IMAGE_SIDE * 2) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var bmp: Bitmap? = null
        return try {
            // 仅在采样解码成功时继续；不再回退全尺寸解码，避免超大图片直接 OOM
            bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
            val current = bmp!!
            val longest = maxOf(current.width, current.height)
            if (longest <= 0) return null
            if (longest > MAX_IMAGE_SIDE) {
                val scale = MAX_IMAGE_SIDE.toFloat() / longest
                val w = (current.width * scale).toInt().coerceAtLeast(1)
                val h = (current.height * scale).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(current, w, h, true)
                if (scaled !== current) {
                    current.recycle()
                    bmp = scaled
                }
            }
            val safe = namePrefix.replace(Regex("[^A-Za-z0-9_-]"), "_")
            val out = File(dir, "$safe.jpg")
            try {
                FileOutputStream(out).use { fos ->
                    if (!bmp!!.compress(Bitmap.CompressFormat.JPEG, 88, fos)) throw IOException("图片编码失败")
                }
                out.absolutePath
            } catch (t: Throwable) {
                runCatching { out.delete() }
                null
            }
        } catch (oom: OutOfMemoryError) {
            null
        } catch (t: Throwable) {
            null
        } finally {
            runCatching { bmp?.recycle() }
        }
    }

    /** 工具模式下可见文本的截断点：最早出现的完整工具标记，以及末尾疑似标记前缀的部分。 */
    private fun toolVisibleCut(raw: String): Int {
        var cut = raw.length
        for (m in TOOL_MARKERS) {
            val idx = raw.indexOf(m)
            if (idx in 0 until cut) cut = idx
        }
        val maxLen = TOOL_MARKERS.maxOf { it.length }
        val tailStart = (raw.length - (maxLen - 1)).coerceAtLeast(0)
        for (m in TOOL_MARKERS) {
            for (start in tailStart until raw.length) {
                val len = raw.length - start
                if (len < m.length && raw.regionMatches(start, m, 0, len) && start < cut) cut = start
            }
        }
        return cut.coerceAtLeast(0)
    }

    private fun visibleContentOf(visible: String, thinking: Boolean): String {
        val idx = visible.indexOf("</think>")
        return when {
            idx >= 0 -> visible.substring(idx + 8).trim()
            thinking -> ""
            else -> visible.trim()
        }
    }

    private fun visibleReasoningOf(visible: String, thinking: Boolean): String? {
        val idx = visible.indexOf("</think>")
        val text = when {
            idx >= 0 -> visible.substring(0, idx)
            thinking -> visible
            else -> return null
        }
        return text.trimStart('\n', ' ').trim().takeIf { it.isNotBlank() }
    }

    private fun shortenArgs(args: String): String {
        val t = args.trim()
        if (t.isEmpty() || t == "{}") return ""
        return shortenSingleLine(t, 160)
    }

    private fun shortenResult(result: String): String = shortenSingleLine(result, 220)

    private fun shortenSingleLine(text: String, max: Int): String {
        val one = text.replace(Regex("\\s+"), " ").trim()
        return if (one.length > max) one.take(max) + "…" else one
    }

    companion object {
        private const val TAG = "GenieXLocalEngine"
        /** 固定性能埋点 Logcat Tag（可通过 adb logcat -s AgentPadPerf 抓取）。 */
        const val PERF_TAG = "AgentPadPerf"
        private const val MAX_TOOL_ROUNDS = 4
        private const val MAX_TOOL_CALLS = 6
        private const val MAX_IMAGE_SIDE = 1024
        private const val MAX_IMAGE_BYTES = 12 * 1024 * 1024
        private const val MAX_IMAGE_DATA_URL_CHARS = 16 * 1024 * 1024 + 1024
        private const val MAX_IMAGE_PIXELS = 20_000_000L
        private const val TOOL_FORMAT_RETRY_PROMPT =
            "格式错误：你上一条回复中的工具调用无法解析（JSON 引号/括号不完整、缺少标签或参数格式不合法）。" +
                "请严格按照工具定义重新发起调用：JSON 风格使用 <tool_call>{\"name\":\"工具名\",\"arguments\":{...}}</tool_call> " +
                "并确保 JSON 合法、括号与引号闭合；Qwen3.5/Coder XML 风格使用 " +
                "<tool_call><function=工具名><parameter=参数名>值</parameter></function></tool_call>，不要省略闭合标签。" +
                "若不需要调用工具，请直接用纯文本回答用户问题。"
        private val TOOL_MARKERS = listOf(LocalToolParser.MARKER_QWEN, LocalToolParser.MARKER_GEMMA)
        private const val MIRROR_HF_ENDPOINT = "https://hf-mirror.com"
        private const val OFFICIAL_HF_ENDPOINT = "https://huggingface.co"
    }
}

/** 清理上次异常退出 / 进程被杀后残留在 cache/geniex_media 的 VLM 临时图片（应用启动时调用）。 */
fun cleanupStaleGenieXMediaCache(cacheDir: File): Int {
    val dir = VlmMediaCache.mediaDir(cacheDir)
    if (!dir.exists()) return 0
    var removed = 0
    runCatching {
        dir.listFiles()?.forEach { f ->
            if (runCatching { f.deleteRecursively() }.getOrDefault(false)) removed++
        }
    }
    return removed
}

/** 备用引擎：把本地模型会话转成 OpenAI 兼容请求，发给外部已启动的 llama-server（默认 127.0.0.1:18181）。 */
class LlamaServerEngine(private val client: AiClient) : LocalEngine {
    private var lastStatsValue: LocalRunStats? = null

    override suspend fun initialize(): Result<Unit> = Result.success(Unit)

    override suspend fun listModelKeys(): List<String> = emptyList()

    override suspend fun pathsOf(modelName: String): LocalModelPaths? = null

    override suspend fun load(
        modelName: String,
        nCtx: Int,
        compute: LocalCompute,
        backend: LocalBackend,
        llamaUrl: String,
        options: LocalInferenceOptions,
        onAttempt: (String) -> Unit,
    ): Result<LocalLoadInfo> = Result.success(LocalLoadInfo("llama-server", "openai-compatible", "LLM"))

    override suspend fun warmup(
        modelName: String,
        contextTokens: Int,
        compute: LocalCompute,
        options: LocalInferenceOptions,
    ): Result<LocalRunStats> =
        Result.failure(IOException("llama-server 备用引擎由外部服务管理模型，无需应用内试跑"))

    override suspend fun stop() = Unit

    override suspend fun release(modelName: String?) = Unit

    override suspend fun removeModel(modelName: String): Result<Unit> =
        Result.failure(IOException("llama-server 备用引擎不支持应用内卸载，请在 llama-server 侧管理模型"))

    override suspend fun removeAllModels(): Result<Unit> =
        Result.failure(IOException("llama-server 备用引擎不支持应用内卸载，请在 llama-server 侧管理模型"))

    override fun loadedKey(): String? = null

    override fun lastStats(): LocalRunStats? = lastStatsValue

    override fun streamChat(
        profile: ProviderProfile,
        history: List<ChatMessage>,
        systemPrompt: String,
        effort: Effort,
        resolve: (AttachmentRef) -> ResolvedAttachment?,
        settings: AppSettings,
        toolsJson: String?,
        toolExecutor: (suspend (LocalToolCall) -> String)?,
    ): Flow<StreamEvent> {
        val url = settings.llamaServerUrl.trim().trimEnd('/')
        NetworkGuard.validateBaseUrl(url, "llama-server 地址")?.let { err ->
            return flowOf(StreamEvent.Failure(err))
        }
        val derived = ProviderProfile(
            id = profile.id,
            name = profile.name,
            baseUrl = url,
            apiKey = profile.apiKey.ifBlank { "local" },
            model = profile.localModelId ?: profile.model,
            toolCalling = false,
            vision = false,
            reasoning = profile.reasoning,
            reasoningOnly = false,
            allowDisableReasoning = profile.allowDisableReasoning,
            streaming = true,
            systemPrompt = profile.systemPrompt,
            defaultEffort = profile.defaultEffort,
            supportedEfforts = profile.supportedEfforts,
            contextInput = profile.contextInput,
            contextOutput = profile.contextOutput,
            temperature = profile.temperature ?: 0.7f,
            maxTokens = profile.maxTokens,
            timeoutSec = profile.timeoutSec,
            lastTestOk = true,
        )
        return client.streamChat(derived, history, systemPrompt, effort, resolve)
    }
}
