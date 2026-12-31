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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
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
 * - 内嵌实现：MobiInferLocalEngine（MobiInferHost.kt，Hexagon NPU + 本机 127.0.0.1 OpenAI 兼容服务）。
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
