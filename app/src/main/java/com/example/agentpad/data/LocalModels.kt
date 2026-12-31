package com.example.agentpad.data

import java.util.Locale

/** 本地推理引擎：内嵌 MobiInfer（Hexagon NPU，MoE 专家流式加载）为默认；保留 llama-server 作为备用后端定义。 */
enum class LocalBackend(val label: String, val desc: String) {
    MOBIINFER("MobiInfer 内置", "Hexagon NPU 端侧 MoE 引擎（专家权重常驻闪存、按需流式加载），支持 35B-A3B 级模型；模型列表可远程更新、应用内下载"),
    LLAMA_SERVER("llama-server 备用", "连接外部已启动的 llama-server（OpenAI 兼容接口），模型由该服务自行管理"),
}

/** 本地推理计算单元偏好（保留给 LocalEngine 接口签名；MobiInfer 引擎固定使用 Hexagon NPU）。 */
enum class LocalCompute(val label: String, val hint: String) {
    AUTO("自动", "优先 Hexagon NPU，失败时自动回退 Adreno GPU → CPU"),
    NPU("NPU", "固定使用 Hexagon HTP（失败自动回退 GPU → CPU）"),
    GPU("GPU", "Adreno GPU（OpenCL），失败回退 CPU"),
    CPU("CPU", "纯 CPU，兼容性最好、速度最慢"),
}

/** 本地推理调优参数（保留给 LocalEngine 接口签名；MobiInfer 引擎由「MobiInfer 引擎设置」控制）。 */
data class LocalInferenceOptions(
    val threads: Int = 6,
    val threadsBatch: Int = 6,
    val flashAttention: Boolean = true,
    val nBatch: Int = 2048,
    val nUBatch: Int = 512,
)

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
    val loadMs: Long = 0L,
)

data class LocalRunStats(
    val modelKey: String = "",
    val backendLabel: String = "",
    val ttftMs: Long = 0L,
    val tokensPerSec: Float = 0f,
    val promptTokens: Long = 0L,
    val generatedTokens: Long = 0L,
    val loadMs: Long = 0L,
    val decodeTimeMs: Long = 0L,
    val decodeSource: String = "",
) {
    fun summary(): String {
        val parts = mutableListOf<String>()
        if (ttftMs > 0) parts += "首 token ${ttftMs}ms"
        if (tokensPerSec > 0f) parts += String.format(Locale.US, "%.1f tok/s", tokensPerSec)
        if (generatedTokens > 0) parts += "$generatedTokens tokens"
        if (backendLabel.isNotBlank()) parts += backendLabel
        return parts.joinToString(" · ")
    }
}

fun formatStorage(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f GB", bytes / 1024.0 / 1024.0 / 1024.0)
    bytes >= 1024L * 1024 -> String.format(Locale.US, "%.0f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}
