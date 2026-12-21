package com.example.agentpad.data

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.StatFs
import java.io.File
import java.util.Locale

/** 本地推理引擎：默认使用内置 GenieX（全量 AAR），保留 llama-server 作为备用实现。 */
enum class LocalBackend(val label: String, val desc: String) {
    GENIEX("GenieX 内置", "高通端侧运行时，可一键部署 / 卸载模型，NPU → GPU → CPU 自动回退"),
    LLAMA_SERVER("llama-server 备用", "连接外部已启动的 llama-server（OpenAI 兼容接口），模型由该服务自行管理"),
}

/** 本地推理计算单元偏好；仅作用于 llama.cpp 运行时（QNN AI Hub 模型固定 NPU）。 */
enum class LocalCompute(val label: String, val hint: String) {
    AUTO("自动", "优先 Hexagon NPU，失败时自动回退 Adreno GPU → CPU"),
    NPU("NPU", "固定使用 Hexagon HTP（失败自动回退 GPU → CPU）"),
    GPU("GPU", "Adreno GPU（OpenCL），失败回退 CPU"),
    CPU("CPU", "纯 CPU，兼容性最好、速度最慢"),
}

/** KV Cache 量化类型（llama.cpp 参数 --cache-type-k / --cache-type-v）。 */
enum class KvCacheType(val label: String, val llamaArg: String, val desc: String) {
    F16("F16", "f16", "默认精度，兼容性最好，KV 内存占用最高"),
    Q8_0("Q8_0", "q8_0", "8-bit 量化，KV 内存约为 F16 的 53%，长对话更省内存"),
}

/** 本地推理调优参数：全部来自「本地模型 → 引擎与参数」并持久化；未显式改动时与历史默认值一致。 */
data class LocalInferenceOptions(
    /** Decode 阶段线程数（ModelConfig.nThreads）。 */
    val threads: Int = 6,
    /** Prefill 阶段线程数（ModelConfig.nThreadsBatch）；默认与 Decode 一致（6）。 */
    val threadsBatch: Int = 6,
    val flashAttention: Boolean = true,
    val kvCacheType: KvCacheType = KvCacheType.Q8_0,
    /** Use mmap（load_mode=mmap）：默认开启；仅 GenieX CPU 候选通过桥接生效。 */
    val useMmap: Boolean = true,
    /** 逻辑最大批（ModelConfig.nBatch），默认 2048。 */
    val nBatch: Int = 2048,
    /** 物理最大批（ModelConfig.nUBatch），默认 512，且不得大于 nBatch。 */
    val nUBatch: Int = 512,
    /** 卸载到加速器的层数（ModelConfig.nGpuLayers）：-1=全部；qairt 运行时强制 0。 */
    val nGpuLayers: Int = -1,
    /** 最大并行序列数（ModelConfig.nSeqMax），默认 1。 */
    val nSeqMax: Int = 1,
    /** HTP power_mode（ModelConfig.power_mode），默认 Burst；仅 Hexagon NPU/HTP 生效。 */
    val powerMode: PowerMode = PowerMode.BURST,
)

/** 引擎加载前的最后一道参数清洗：即使设置被外部改坏也不会把非法值传给原生层。 */
internal fun LocalInferenceOptions.sanitized(): LocalInferenceOptions {
    val batch = nBatch.coerceIn(LocalParamBounds.NBATCH_MIN, LocalParamBounds.NBATCH_MAX)
    val ubatch = nUBatch.coerceIn(LocalParamBounds.NUBATCH_MIN, minOf(LocalParamBounds.NUBATCH_MAX, batch))
    return copy(
        threads = threads.coerceIn(LocalParamBounds.THREADS_MIN, LocalParamBounds.THREADS_MAX),
        threadsBatch = threadsBatch.coerceIn(LocalParamBounds.THREADS_MIN, LocalParamBounds.THREADS_MAX),
        nBatch = batch,
        nUBatch = ubatch,
        nGpuLayers = if (nGpuLayers == -1 || nGpuLayers in 0..LocalParamBounds.NGPU_LAYERS_MAX) nGpuLayers else LocalParamBounds.NGPU_LAYERS_DEFAULT,
        nSeqMax = nSeqMax.coerceIn(LocalParamBounds.NSEQ_MAX_MIN, LocalParamBounds.NSEQ_MAX_MAX),
    )
}

enum class LocalModelKind(val label: String) {
    LLM("文本 LLM"),
    VLM("多模态 VLM · 支持图片输入"),
}

enum class LocalPhase(val label: String) {
    IDLE("空闲"),
    PREPARING("准备中"),
    DOWNLOADING("下载模型"),
    IMPORTING("复制 GGUF"),
    VERIFYING("校验 / 导入"),
    LOADING("加载引擎"),
    WARMUP("试跑模型"),
    READY("已就绪"),
    ERROR("部署失败"),
    CANCELLED("已取消"),
}

fun LocalPhase.isBusy(): Boolean =
    this == LocalPhase.PREPARING || this == LocalPhase.DOWNLOADING || this == LocalPhase.IMPORTING ||
        this == LocalPhase.VERIFYING || this == LocalPhase.LOADING || this == LocalPhase.WARMUP

fun LocalPhase.isTerminal(): Boolean =
    this == LocalPhase.IDLE || this == LocalPhase.READY || this == LocalPhase.ERROR || this == LocalPhase.CANCELLED

enum class LocalFit(val label: String, val deployable: Boolean) {
    READY("适合本机 · 推荐部署", true),
    TRY("内存偏紧 · 可尝试", true),
    LOW_RAM("运行内存不足", false),
    LOW_STORAGE("存储空间不足", false),
    UNSUPPORTED("设备不支持", false),
}

private fun gb(value: Double): Long = (value * 1024.0 * 1024.0 * 1024.0).toLong()

/** 内置精选模型（均可在 GenieX 中经 Hugging Face 拉取；Q4_0 优先落到 Hexagon NPU）。 */
data class LocalPreset(
    val id: String,
    val name: String,
    val desc: String,
    val modelName: String,
    val precision: String,
    val approxBytes: Long,
    val kind: LocalModelKind,
    val license: String,
    val minRamBytes: Long,
    val recommendRamBytes: Long,
    val supportsThinking: Boolean,
    val recommended: Boolean = false,
    val gated: Boolean = false,
    val note: String = "",
) {
    val approxLabel: String get() = formatStorage(approxBytes)
}

object LocalPresets {
    val ALL: List<LocalPreset> = listOf(
        LocalPreset(
            id = "qwen3-0_6b",
            name = "Qwen3-0.6B",
            desc = "最小的试跑档：验证 NPU 部署链路，或低内存设备日常问答。",
            modelName = "unsloth/Qwen3-0.6B-GGUF",
            precision = "Q4_0",
            approxBytes = gb(0.5),
            kind = LocalModelKind.LLM,
            license = "Apache-2.0",
            minRamBytes = gb(4.0),
            recommendRamBytes = gb(6.0),
            supportsThinking = true,
            note = "支持思考模式与工具调用（可开关）",
        ),
        LocalPreset(
            id = "qwen3-1_7b",
            name = "Qwen3-1.7B",
            desc = "轻量均衡档：响应快、占用小，适合 8GB 内存设备日常离线问答。",
            modelName = "unsloth/Qwen3-1.7B-GGUF",
            precision = "Q4_0",
            approxBytes = gb(1.2),
            kind = LocalModelKind.LLM,
            license = "Apache-2.0",
            minRamBytes = gb(6.0),
            recommendRamBytes = gb(8.0),
            supportsThinking = true,
            note = "支持思考模式与工具调用（可开关）",
        ),
        LocalPreset(
            id = "qwen3-4b",
            name = "Qwen3-4B",
            desc = "主力推荐档：综合能力最好；骁龙 8 Elite 建议 12GB 及以上内存。",
            modelName = "unsloth/Qwen3-4B-GGUF",
            precision = "Q4_0",
            approxBytes = gb(2.6),
            kind = LocalModelKind.LLM,
            license = "Apache-2.0",
            minRamBytes = gb(10.0),
            recommendRamBytes = gb(12.0),
            supportsThinking = true,
            recommended = true,
            note = "支持思考模式与工具调用（可开关）",
        ),
        LocalPreset(
            id = "gemma4-e2b",
            name = "Gemma 4 E2B",
            desc = "可选 Google 小模型；支持图片输入、思考模式与工具调用。",
            modelName = "unsloth/gemma-4-E2B-it-GGUF",
            precision = "Q4_0",
            approxBytes = gb(1.8),
            kind = LocalModelKind.VLM,
            license = "Gemma Terms",
            minRamBytes = gb(6.0),
            recommendRamBytes = gb(8.0),
            supportsThinking = true,
            gated = true,
            note = "多模态 VLM（需 mmproj）· 受限许可，可能需要填写 Hugging Face Token",
        ),
    )

    fun byId(id: String?): LocalPreset? = ALL.firstOrNull { it.id == id }
    fun byModelKey(modelKey: String): LocalPreset? = ALL.firstOrNull { it.modelName == modelKey }
}

data class LocalDeviceInfo(
    val arm64: Boolean = false,
    val isSnapdragon: Boolean = false,
    val manufacturer: String = "",
    val socModel: String = "",
    val socLabel: String = "检测中…",
    val hexagon: String = "",
    val ramTotalBytes: Long = 0L,
    val ramAvailBytes: Long = 0L,
    val storageFreeBytes: Long = 0L,
    val storageTotalBytes: Long = 0L,
    val androidRelease: String = "",
    val detectNote: String = "",
) {
    val supported: Boolean get() = arm64
    val unsupportedReason: String
        get() = when {
            !arm64 -> "当前设备不是 arm64-v8a，无法加载本地推理引擎（GenieX 仅提供 arm64-v8a 原生库）"
            else -> ""
        }

    fun fitFor(preset: LocalPreset): LocalFit {
        if (!supported) return LocalFit.UNSUPPORTED
        val need = (preset.approxBytes * 1.25).toLong() + gb(0.5)
        if (storageFreeBytes > 0 && storageFreeBytes < need) return LocalFit.LOW_STORAGE
        if (ramTotalBytes > 0 && ramTotalBytes < preset.minRamBytes) return LocalFit.LOW_RAM
        if (!isSnapdragon || (ramTotalBytes > 0 && ramTotalBytes < preset.recommendRamBytes)) return LocalFit.TRY
        return LocalFit.READY
    }

    fun fitForGguf(sizeBytes: Long): LocalFit {
        if (!supported) return LocalFit.UNSUPPORTED
        if (sizeBytes <= 0L) return if (isSnapdragon) LocalFit.TRY else LocalFit.TRY
        // 复制到缓存 1× + SDK 导入 1× + 余量
        val need = (sizeBytes * 2.15).toLong() + gb(0.5)
        if (storageFreeBytes > 0 && storageFreeBytes < need) return LocalFit.LOW_STORAGE
        val ratio = sizeBytes.toDouble() / ramTotalBytes.coerceAtLeast(1L).toDouble()
        if (ramTotalBytes > 0 && ratio > 0.62) return LocalFit.LOW_RAM
        if (!isSnapdragon || ratio > 0.34) return LocalFit.TRY
        return LocalFit.READY
    }
}

data class LocalFileProgress(
    val fileName: String = "",
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
)

sealed interface LocalPullEvent {
    data class Progress(val files: List<LocalFileProgress>) : LocalPullEvent
    data object Completed : LocalPullEvent
    data class Error(val code: Int, val message: String) : LocalPullEvent
}

data class LocalModelPaths(
    val modelPath: String = "",
    val modelDir: String = "",
    val runtimeId: String = "",
    val modelType: String = "LLM",
    val mmprojPath: String? = null,
    val tokenizerPath: String? = null,
)

data class LocalLoadInfo(
    val backendLabel: String = "",
    val runtimeId: String = "",
    val modelType: String = "LLM",
    /** 本次冷加载耗时（命中已加载模型时为 0）。 */
    val loadMs: Long = 0L,
)

data class LocalRunStats(
    val modelKey: String = "",
    val backendLabel: String = "",
    val ttftMs: Long = 0L,
    val tokensPerSec: Float = 0f,
    val promptTokens: Long = 0L,
    val generatedTokens: Long = 0L,
    /** 最近一次冷加载耗时（ms）。 */
    val loadMs: Long = 0L,
    /** Decode 阶段耗时（ms）：优先 SDK ProfilingData.decodeTimeMs，否则自测首 token→结束。 */
    val decodeTimeMs: Long = 0L,
    /** Decode 速度来源：sdk_decode_time / sdk_speed / measured / none。 */
    val decodeSource: String = "",
    /** 进程 PSS（MB）。 */
    val pssMb: Int = 0,
    /** 系统可用内存（MB）。 */
    val availMemMb: Long = 0L,
    /** 系统热状态标签（NONE / LIGHT / MODERATE / SEVERE / CRITICAL / ...）。 */
    val thermalLabel: String = "",
    val round: Int = 0,
    val maxTokens: Int = 0,
) {
    fun summary(): String {
        val parts = mutableListOf<String>()
        if (ttftMs > 0) parts += "首 token ${ttftMs}ms"
        if (tokensPerSec > 0f) parts += String.format(Locale.US, "%.1f tok/s", tokensPerSec)
        if (generatedTokens > 0) parts += "$generatedTokens tokens"
        if (backendLabel.isNotBlank()) parts += backendLabel
        return parts.joinToString(" · ")
    }

    /** 紧凑只读性能埋点行：冷加载 / PSS / 可用内存 / 热状态 / Decode 来源。 */
    fun perfLine(): String {
        val parts = mutableListOf<String>()
        if (loadMs > 0) parts += "冷加载 ${loadMs}ms"
        if (decodeTimeMs > 0) parts += "Decode ${decodeTimeMs}ms"
        if (decodeSource.isNotBlank()) parts += "来源 $decodeSource"
        if (pssMb > 0) parts += "PSS ${pssMb}MB"
        if (availMemMb > 0) parts += "可用 ${availMemMb}MB"
        if (thermalLabel.isNotBlank()) parts += "热 ${thermalLabel}"
        if (promptTokens > 0) parts += "输入 $promptTokens tok"
        if (maxTokens > 0) parts += "上限 $maxTokens"
        if (round > 0) parts += "第 $round 轮"
        return parts.joinToString(" · ")
    }
}

/** 本地导入 GGUF 文件名中的量化后缀（如 Q4_0 / Q4_K_M / Q5_K_M / IQ4_XS / F16）。 */
fun detectGgufQuant(fileName: String): String? {
    val name = fileName.substringAfterLast('/').substringAfterLast('\\')
    val regex = Regex("""(?i)(?:^|[._\-\s])(IQ\d+(?:_[A-Z0-9]+)*|Q\d+(?:_[A-Z0-9]+)*|BF16|F16|F32)(?:$|[._\-\s])""")
    return regex.find(name)?.groupValues?.getOrNull(1)?.uppercase(Locale.US)
}

/** 本地 GGUF 导入草稿中的单个已选文件（主模型或可选 mmproj 投影）。 */
data class LocalGgufFile(
    val uri: Uri? = null,
    val name: String = "",
    val sizeBytes: Long = -1L,
) {
    val picked: Boolean get() = uri != null
}

/** 「本地 GGUF 导入」卡片的选择草稿：主模型必选，mmproj 多模态投影可选（图文模型需要）。 */
data class LocalGgufImportDraft(
    val main: LocalGgufFile = LocalGgufFile(),
    val mmproj: LocalGgufFile = LocalGgufFile(),
) {
    /** 已知大小合计（任一已选文件大小未知返回 -1），用于导入前的内存 / 存储适配判断。 */
    val knownTotalBytes: Long
        get() = combinedGgufImportBytes(main.sizeBytes, if (mmproj.picked) mmproj.sizeBytes else null)
}

/**
 * 导入前估算的总字节数：[mmprojSizeBytes] 为 null 表示未选择 mmproj（只算主模型）；
 * 已选择但大小未知（<=0）或主模型大小未知时返回 -1。
 */
fun combinedGgufImportBytes(mainSizeBytes: Long, mmprojSizeBytes: Long?): Long = when {
    mainSizeBytes <= 0L -> -1L
    mmprojSizeBytes == null -> mainSizeBytes
    mmprojSizeBytes <= 0L -> -1L
    else -> mainSizeBytes + mmprojSizeBytes
}

/** 文件名是否看起来是 mmproj 多模态投影（不区分大小写，含 "mmproj"）。 */
fun isMmprojFileName(fileName: String): Boolean =
    fileName.substringAfterLast('/').substringAfterLast('\\').contains("mmproj", ignoreCase = true)

/**
 * 把用户选择的 mmproj 文件规范化为 GenieX LOCALFS 可识别的 `mmproj-*.gguf` 文件名：
 * 保留原名主体（仅替换不安全字符）；缺少 `mmproj` 前缀时补 `mmproj-`，`mmproj.gguf` 补为 `mmproj-model.gguf`。
 */
fun normalizeMmprojStagedName(fileName: String): String {
    val base = fileName.substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[^A-Za-z0-9._-]"), "_")
    val noExt = if (base.length > 5 && base.lowercase(Locale.US).endsWith(".gguf")) base.dropLast(5) else base
    val rawStem = noExt.ifBlank { "model" }
    val stem = if (rawStem.any { it.isLetterOrDigit() }) rawStem else "model"
    val normalizedStem = if (stem.lowercase(Locale.US).startsWith("mmproj")) {
        val rest = stem.drop("mmproj".length).trimStart('-', '_', '.')
        "mmproj-" + rest.ifBlank { "model" }
    } else {
        "mmproj-$stem"
    }
    return "$normalizedStem.gguf"
}

data class LocalInstalledModel(
    val modelKey: String,
    val name: String,
    val sizeBytes: Long = 0L,
    val modelType: String = "LLM",
    val runtimeId: String = "llama_cpp",
    val path: String = "",
    val presetId: String? = null,
    val isImported: Boolean = false,
)

data class LocalDeployState(
    val targetId: String = "",
    val targetName: String = "",
    val phase: LocalPhase = LocalPhase.IDLE,
    val message: String = "",
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytes: Long = 0L,
    val error: String = "",
    val backendLabel: String = "",
    val profileId: String = "",
    val stats: LocalRunStats? = null,
    /** 下载 / 导入进度卡是否收起为紧凑进度条。 */
    val collapsed: Boolean = false,
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

    fun etaSeconds(): Long? {
        if (totalBytes <= 0L || downloadedBytes >= totalBytes || speedBytes <= 0L) return null
        return ((totalBytes - downloadedBytes) / speedBytes).coerceAtLeast(0L)
    }
}

fun detectLocalDevice(context: Context): LocalDeviceInfo {
    val abis = runCatching { Build.SUPPORTED_ABIS?.toList() ?: emptyList() }.getOrDefault(emptyList())
    val arm64 = abis.contains("arm64-v8a")

    val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        runCatching { Build.SOC_MODEL.orEmpty() }.getOrDefault("")
    } else ""
    val socManufacturer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        runCatching { Build.SOC_MANUFACTURER.orEmpty() }.getOrDefault("")
    } else ""
    val hardware = runCatching { Build.HARDWARE.orEmpty() }.getOrDefault("")
    val board = runCatching { Build.BOARD.orEmpty() }.getOrDefault("")
    val fingerprint = runCatching { Build.FINGERPRINT.orEmpty() }.getOrDefault("")
    val probe = listOf(socModel, socManufacturer, hardware, board, fingerprint).joinToString(" ").lowercase(Locale.US)
    val isSnapdragon = listOf("qualcomm", "qcom", "qti", "snapdragon").any { it in probe } ||
        Regex("\\bsm(6|7|8)\\d{3}").containsMatchIn(probe) ||
        listOf("kalama", "taro", "sun", "crow", "pineapple", "kona").any { probe.contains(it) }

    val hexagon = when {
        socModel.contains("SM8750", true) || socModel.contains("QCS8750", true) || hardware == "sun" -> "Hexagon v79"
        socModel.contains("SM8850", true) || socModel.contains("QCS8850", true) -> "Hexagon v81"
        socModel.contains("SM8650", true) || socModel.contains("SM8650", true) -> "Hexagon v75"
        socModel.contains("SM8550", true) -> "Hexagon v73"
        else -> ""
    }
    val socLabel = when {
        socModel.contains("SM8750", true) || socModel.contains("QCS8750", true) ->
            "骁龙 8 Elite（SM8750 · Hexagon v79）"
        socModel.contains("SM8850", true) || socModel.contains("QCS8850", true) ->
            "骁龙 8 Elite Gen 5（SM8850 · Hexagon v81）"
        socModel.isNotBlank() ->
            listOf(socManufacturer, socModel).filter { it.isNotBlank() }.joinToString(" ").trim()
        hardware.isNotBlank() -> "${hardware}（未读取到 SoC 型号）"
        else -> "未知芯片"
    }

    var ramTotal = 0L
    var ramAvail = 0L
    runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return@runCatching
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        ramTotal = mi.totalMem
        ramAvail = mi.availMem
    }
    var freeStorage = 0L
    var totalStorage = 0L
    runCatching {
        val sf = StatFs(context.filesDir.absolutePath)
        freeStorage = sf.availableBytes
        totalStorage = sf.totalBytes
    }

    val note = buildString {
        if (!isSnapdragon && arm64) append("未识别为骁龙平台：GenieX 仅对骁龙提供 NPU/GPU 优化，可尝试 CPU 回退。")
        if (!arm64) append("需要 arm64-v8a 设备。")
    }
    return LocalDeviceInfo(
        arm64 = arm64,
        isSnapdragon = isSnapdragon,
        manufacturer = socManufacturer.ifBlank { runCatching { Build.MANUFACTURER }.getOrDefault("") },
        socModel = socModel.ifBlank { hardware },
        socLabel = socLabel,
        hexagon = hexagon,
        ramTotalBytes = ramTotal,
        ramAvailBytes = ramAvail,
        storageFreeBytes = freeStorage,
        storageTotalBytes = totalStorage,
        androidRelease = runCatching { Build.VERSION.RELEASE.orEmpty() }.getOrDefault(""),
        detectNote = note,
    )
}

fun formatStorage(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f GB", bytes / 1024.0 / 1024.0 / 1024.0)
    bytes >= 1024L * 1024 -> String.format(Locale.US, "%.0f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

/** 下载 / 导入速度：MB/s 保留 1 位小数，低于 1 MB/s 用 KB/s。 */
fun formatSpeed(bytesPerSec: Long): String = when {
    bytesPerSec >= 1024L * 1024 -> String.format(Locale.US, "%.1f MB/s", bytesPerSec / 1024.0 / 1024.0)
    bytesPerSec >= 1024L -> String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
    else -> "$bytesPerSec B/s"
}

/** 剩余时间：秒 / 分秒 / 小时分。 */
fun formatEta(seconds: Long): String = when {
    seconds >= 3600L -> "${seconds / 3600} 小时 ${(seconds % 3600) / 60} 分"
    seconds >= 60L -> "${seconds / 60} 分 ${seconds % 60} 秒"
    else -> "$seconds 秒"
}

/** 目录/文件占用大小；不存在或异常返回 0。 */
fun fileTreeSize(file: File?): Long {
    if (file == null || !file.exists()) return 0L
    return runCatching {
        if (file.isFile) file.length() else file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }.getOrDefault(0L)
}

/** 把底层异常 / SDK 错误码转成用户可读的中文提示。 */
fun friendlyLocalError(t: Throwable?, fallback: String = ""): String {
    val raw = listOfNotNull(fallback.takeIf { it.isNotBlank() }, t?.message, t?.cause?.message)
        .joinToString(" | ").trim()
    val lower = raw.lowercase(Locale.US)
    return when {
        lower.isBlank() -> t?.javaClass?.simpleName ?: "未知错误"
        listOf("cancel").any { it in lower } -> "操作已取消"
        listOf("401", "403", "unauthorized", "forbidden", "gated", "hf_token", "token", "license", "access denied").any { it in lower } ->
            "模型仓库受限或需要授权：请在「引擎与参数」中填写 Hugging Face Token，并在 Hugging Face 网页接受模型许可后重试。（$raw）"
        listOf("enospc", "no space", "disk full", "insufficient storage").any { it in lower } ->
            "存储空间不足：请释放空间后重试。（$raw）"
        listOf("outofmemory", "oom", "cannot allocate", "alloc failed", "failed to allocate", "mmap").any { it in lower } ->
            "内存或存储不足，模型加载失败：可关闭其他应用、换更小模型或降低上下文后重试。（$raw）"
        listOf("unknownhost", "unresolved", "unable to resolve", "connectexception", "failed to connect", "timed out", "timeout", "network", "dns", "connection refused", "socket").any { it in lower } ->
            "网络无法访问模型仓库（Hugging Face）：请检查网络、代理或稍后重试；已下载的部分会保留用于续传。（$raw）"
        listOf("404", "not found", "no such", "precision", "quant").any { it in lower } ->
            "模型仓库或量化版本不存在（Q4_0 可能未在该仓库提供）：可更换模型，或改用「导入本地 GGUF」。（$raw）"
        listOf("unsupported", "invalid argument", "not supported", "no backend", "dlopen", "unsatisfiedlink", "npu", "htp", "qnn", "opencl", "gpu").any { it in lower } ->
            "当前设备或计算后端不支持：已尝试自动回退，若仍失败可把计算单元切到 CPU 后重试。（$raw）"
        else -> raw
    }
}
