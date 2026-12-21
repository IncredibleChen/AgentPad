package com.example.agentpad.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** 模型卡片与配置页共用的上下文长度快捷档位（tokens to 标签）。 */
val CONTEXT_OPTIONS: List<Pair<Int, String>> = listOf(
    32768 to "32K",
    65536 to "64K",
    131072 to "128K",
    262144 to "256K",
    1048576 to "1M",
)

/** 单次请求实际允许的最大输出：受 max_tokens 与上下文窗口 1/4 共同约束。 */
fun effectiveMaxOutput(maxTokens: Int, contextTokens: Int): Int =
    minOf(maxTokens.coerceAtLeast(1), maxOf(contextTokens / 4, 256))

/** 粗略估算文本 tokens：CJK 等宽字符按 1 token，其余字符按 4 字符 1 token。 */
fun estimateTokens(text: String): Int {
    if (text.isEmpty()) return 0
    var wide = 0
    var ascii = 0
    for (ch in text) {
        if (ch.code > 0x2E7F) wide++ else ascii++
    }
    return wide + (ascii + 3) / 4
}

enum class Effort(val label: String, val chip: String) {
    AUTO("自动（请求层默认值）", "自动"),
    LOW("低", "低"),
    MEDIUM("中", "中"),
    HIGH("高", "高"),
    XHIGH("超高", "超高"),
    MAX("极致", "极致");

    companion object {
        val FIVE: List<Effort> = listOf(LOW, MEDIUM, HIGH, XHIGH, MAX)
        fun fromName(name: String?): Effort = entries.firstOrNull { it.name == name } ?: AUTO
    }
}

/** 本地模型思考等级：低 / 中 / 高，通过思考引导与生成长度预算体现，不等同云端 reasoning_effort。 */
val LOCAL_EFFORTS: List<Effort> = listOf(Effort.LOW, Effort.MEDIUM, Effort.HIGH)

/** 本地配置档的生效思考等级：AUTO 与更高档位归一到 低 / 中 / 高。 */
fun localEffortOf(effort: Effort?): Effort = when (effort) {
    Effort.LOW -> Effort.LOW
    Effort.HIGH, Effort.XHIGH, Effort.MAX -> Effort.HIGH
    else -> Effort.MEDIUM
}

enum class ThemeMode(val label: String) { SYSTEM("跟随系统"), DARK("深色"), LIGHT("浅色") }

/** 联网搜索服务：均为面向 AI 的搜索 API（返回标题 / 链接 / 摘要）。 */
enum class SearchProvider(val label: String, val keyHint: String) {
    BOCHA("博查 Bocha", "在 open.bochaai.com 创建 API Key"),
    TAVILY("Tavily", "在 tavily.com 创建 API Key（tvly-…）"),
}

/** 一条检索来源；[content] 为抓取到的正文节选，仅用于当次请求上下文，不落盘。 */
data class SearchSource(
    val index: Int = 0,
    val title: String = "",
    val url: String = "",
    val site: String = "",
    val snippet: String = "",
    val publishedAt: String = "",
    val content: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("index", index)
        put("title", title)
        put("url", url)
        put("site", site)
        if (snippet.isNotBlank()) put("snippet", snippet)
        if (publishedAt.isNotBlank()) put("publishedAt", publishedAt)
    }

    companion object {
        fun fromJson(o: JSONObject): SearchSource = SearchSource(
            index = o.optInt("index", 0),
            title = o.optString("title", ""),
            url = o.optString("url", ""),
            site = o.optString("site", ""),
            snippet = o.optString("snippet", ""),
            publishedAt = o.optString("publishedAt", ""),
        )
    }
}

enum class Role(val wire: String) {
    USER("user"), ASSISTANT("assistant"), SYSTEM("system");

    companion object {
        fun fromWire(wire: String?): Role = entries.firstOrNull { it.wire == wire } ?: ASSISTANT
    }
}

enum class MessageStatus { DONE, STREAMING, STOPPED, ERROR }

enum class Capability(val label: String) {
    TEXT("文本对话"),
    STREAM("流式响应"),
    VISION("图片理解"),
    TOOLS("工具调用"),
    MULTI_TURN_TOOLS("多轮工具"),
    AUDIO("音频输入"),
    REASONING("深度思考");

    companion object {
        fun fromName(name: String?): Capability? = entries.firstOrNull { it.name == name }
    }
}

enum class CapStatus(val label: String) {
    SUPPORTED("支持"),
    UNSUPPORTED("不支持"),
    UNKNOWN("未知");

    companion object {
        fun fromName(name: String?): CapStatus = entries.firstOrNull { it.name == name } ?: UNKNOWN
    }
}

data class ModelFetchResult(
    val ok: Boolean,
    val models: List<String> = emptyList(),
    val message: String = "",
    val latencyMs: Long = 0,
)

data class ProviderProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    val toolCalling: Boolean = true,
    val vision: Boolean = false,
    val reasoning: Boolean = true,
    val reasoningOnly: Boolean = false,
    val allowDisableReasoning: Boolean = true,
    val streaming: Boolean = true,
    val systemPrompt: String = "",
    val defaultEffort: Effort = Effort.AUTO,
    val supportedEfforts: Set<Effort> = setOf(Effort.LOW, Effort.MEDIUM, Effort.HIGH, Effort.XHIGH, Effort.MAX),
    val contextInput: Int = 128000,
    val contextOutput: Int = 16384,
    /** null 表示留空：本地按模型家族 / 思考 / 任务自动推荐，远程按 0.7；非空表示显式覆盖。 */
    val temperature: Float? = null,
    val maxTokens: Int = 4096,
    /** 采样覆盖项（null=自动推荐）；本地面板可编辑，远程仅保留字段不强制透传。 */
    val topP: Float? = null,
    val topK: Int? = null,
    val minP: Float? = null,
    val repetitionPenalty: Float? = null,
    val presencePenalty: Float? = null,
    val frequencyPenalty: Float? = null,
    /** null=随机种子；非空=固定 seed。 */
    val seed: Int? = null,
    val timeoutSec: Int = 60,
    val lastTestOk: Boolean? = null,
    val capabilityModel: String = "",
    val capabilityResults: Map<Capability, CapStatus> = emptyMap(),
    /** 非空表示这是一个本地模型配置档：值为 GenieX / llama-server 中的模型键（如 unsloth/Qwen3-0.6B-GGUF）。 */
    val localModelId: String? = null,
    val localBackend: String? = null,
) {
    val displayName: String
        get() = name.ifBlank { model.ifBlank { "未命名配置" } }

    val isLocal: Boolean
        get() = !localModelId.isNullOrBlank()

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("baseUrl", baseUrl)
        put("apiKey", KeyVault.encrypt(apiKey))
        put("model", model)
        put("toolCalling", toolCalling)
        put("vision", vision)
        put("reasoning", reasoning)
        put("reasoningOnly", reasoningOnly)
        put("allowDisableReasoning", allowDisableReasoning)
        put("defaultEffort", defaultEffort.name)
        put("supportedEfforts", JSONArray(supportedEfforts.map { it.name }))
        put("contextInput", contextInput)
        put("contextOutput", contextOutput)
        temperature?.let { put("temperature", it.toDouble()) }
        put("maxTokens", maxTokens)
        topP?.let { put("topP", it.toDouble()) }
        topK?.let { put("topK", it) }
        minP?.let { put("minP", it.toDouble()) }
        repetitionPenalty?.let { put("repetitionPenalty", it.toDouble()) }
        presencePenalty?.let { put("presencePenalty", it.toDouble()) }
        frequencyPenalty?.let { put("frequencyPenalty", it.toDouble()) }
        seed?.let { put("seed", it) }
        put("timeoutSec", timeoutSec)
        lastTestOk?.let { put("lastTestOk", it) }
        put("streaming", streaming)
        put("systemPrompt", systemPrompt)
        if (capabilityModel.isNotBlank()) put("capabilityModel", capabilityModel)
        if (capabilityResults.isNotEmpty()) {
            put("capabilityResults", JSONObject().apply {
                capabilityResults.forEach { (cap, status) -> put(cap.name, status.name) }
            })
        }
        localModelId?.takeIf { it.isNotBlank() }?.let { put("localModelId", it) }
        localBackend?.takeIf { it.isNotBlank() }?.let { put("localBackend", it) }
    }

    companion object {
        fun fromJson(o: JSONObject): ProviderProfile {
            val efforts = mutableSetOf<Effort>()
            o.optJSONArray("supportedEfforts")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val e = Effort.fromName(arr.optString(i))
                    if (e != Effort.AUTO) efforts.add(e)
                }
            }
            val lastTest: Boolean? = if (o.has("lastTestOk") && !o.isNull("lastTestOk")) o.optBoolean("lastTestOk") else null
            val caps = mutableMapOf<Capability, CapStatus>()
            o.optJSONObject("capabilityResults")?.let { obj ->
                obj.keys().forEach { key ->
                    Capability.fromName(key)?.let { cap -> caps[cap] = CapStatus.fromName(obj.optString(key)) }
                }
            }
            return ProviderProfile(
                id = o.optString("id", UUID.randomUUID().toString()),
                name = o.optString("name", ""),
                baseUrl = o.optString("baseUrl", ""),
                apiKey = KeyVault.decrypt(o.optString("apiKey", "")),
                model = o.optString("model", ""),
                toolCalling = o.optBoolean("toolCalling", true),
                vision = o.optBoolean("vision", false),
                reasoning = o.optBoolean("reasoning", true),
                reasoningOnly = o.optBoolean("reasoningOnly", false),
                allowDisableReasoning = o.optBoolean("allowDisableReasoning", true),
                streaming = o.optBoolean("streaming", true),
                systemPrompt = o.optString("systemPrompt", ""),
                defaultEffort = Effort.fromName(o.optString("defaultEffort", "AUTO")),
                supportedEfforts = if (efforts.isEmpty()) setOf(Effort.LOW, Effort.MEDIUM, Effort.HIGH, Effort.XHIGH, Effort.MAX) else efforts,
                contextInput = o.optInt("contextInput", 128000),
                contextOutput = o.optInt("contextOutput", 16384),
                temperature = if (o.has("temperature") && !o.isNull("temperature")) {
                    o.optDouble("temperature").toFloat().takeIf { it.isFinite() }?.coerceIn(0f, 2f) ?: 0.7f
                } else null,
                maxTokens = o.optInt("maxTokens", 4096),
                topP = if (o.has("topP") && !o.isNull("topP")) {
                    o.optDouble("topP").toFloat().takeIf { it.isFinite() }?.coerceIn(LocalParamBounds.TOP_P_MIN, LocalParamBounds.TOP_P_MAX) ?: 0.9f
                } else null,
                topK = if (o.has("topK") && !o.isNull("topK")) {
                    o.optInt("topK", 40).coerceIn(LocalParamBounds.TOP_K_MIN, LocalParamBounds.TOP_K_MAX)
                } else null,
                minP = if (o.has("minP") && !o.isNull("minP")) o.optDouble("minP").toFloat().coerceIn(0f, 1f) else null,
                repetitionPenalty = if (o.has("repetitionPenalty") && !o.isNull("repetitionPenalty")) {
                    o.optDouble("repetitionPenalty").toFloat().takeIf { it.isFinite() }
                        ?.coerceIn(LocalParamBounds.REPETITION_PENALTY_MIN, LocalParamBounds.REPETITION_PENALTY_MAX) ?: 1.05f
                } else null,
                presencePenalty = if (o.has("presencePenalty") && !o.isNull("presencePenalty")) {
                    o.optDouble("presencePenalty").toFloat().coerceIn(0f, 2f)
                } else null,
                frequencyPenalty = if (o.has("frequencyPenalty") && !o.isNull("frequencyPenalty")) {
                    o.optDouble("frequencyPenalty").toFloat().takeIf { it.isFinite() }?.coerceIn(0f, 2f) ?: 0f
                } else null,
                seed = if (o.has("seed") && !o.isNull("seed")) {
                    o.optInt("seed").takeIf { it >= 0 }
                } else null,
                timeoutSec = o.optInt("timeoutSec", 60),
                lastTestOk = lastTest,
                capabilityModel = o.optString("capabilityModel", ""),
                capabilityResults = caps,
                localModelId = o.optString("localModelId", "").takeIf { it.isNotBlank() },
                localBackend = o.optString("localBackend", "").takeIf { it.isNotBlank() },
            )
        }
    }
}

/** 资料库 / 消息附件共用的轻量引用；文件内容保存在应用私有目录，不写进会话 JSON。 */
enum class FileKind(val label: String) {
    TEXT("文本"), IMAGE("图片"), DOCX("Word"), XLSX("Excel"), PPTX("PPT"), PDF("PDF"), OTHER("文件")
}

data class AttachmentRef(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "未命名文件",
    val mime: String = "",
    val size: Long = 0L,
    val kind: FileKind = FileKind.OTHER,
    val chars: Int = 0,
    val truncated: Boolean = false,
    val note: String = "",
    val addedAt: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("mime", mime)
        put("size", size)
        put("kind", kind.name)
        put("chars", chars)
        put("truncated", truncated)
        put("note", note)
        put("addedAt", addedAt)
    }

    companion object {
        fun fromJson(o: JSONObject): AttachmentRef = AttachmentRef(
            id = o.optString("id", UUID.randomUUID().toString()),
            name = o.optString("name", "未命名文件"),
            mime = o.optString("mime", ""),
            size = o.optLong("size", 0L),
            kind = FileKind.entries.firstOrNull { it.name == o.optString("kind", "") } ?: FileKind.OTHER,
            chars = o.optInt("chars", 0),
            truncated = o.optBoolean("truncated", false),
            note = o.optString("note", ""),
            addedAt = o.optLong("addedAt", System.currentTimeMillis()),
        )
    }
}

fun formatBytes(size: Long): String = when {
    size >= 1024L * 1024 -> String.format(java.util.Locale.US, "%.1f MB", size / 1024.0 / 1024.0)
    size >= 1024 -> String.format(java.util.Locale.US, "%.1f KB", size / 1024.0)
    else -> "$size B"
}

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: Role = Role.ASSISTANT,
    val content: String = "",
    val reasoning: String = "",
    val effort: Effort? = null,
    val status: MessageStatus = MessageStatus.DONE,
    val error: String = "",
    val attachments: List<AttachmentRef> = emptyList(),
    val sources: List<SearchSource> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("role", role.wire)
        put("content", content)
        put("reasoning", reasoning)
        effort?.let { put("effort", it.name) }
        put("status", status.name)
        put("error", error)
        if (attachments.isNotEmpty()) {
            put("attachments", JSONArray().apply { attachments.forEach { put(it.toJson()) } })
        }
        if (sources.isNotEmpty()) {
            put("sources", JSONArray().apply { sources.forEach { put(it.toJson()) } })
        }
    }

    companion object {
        fun fromJson(o: JSONObject): ChatMessage {
            val atts = mutableListOf<AttachmentRef>()
            o.optJSONArray("attachments")?.let { arr ->
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { atts.add(AttachmentRef.fromJson(it)) }
            }
            val srcs = mutableListOf<SearchSource>()
            o.optJSONArray("sources")?.let { arr ->
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { srcs.add(SearchSource.fromJson(it)) }
            }
            return ChatMessage(
                id = o.optString("id", UUID.randomUUID().toString()),
                role = Role.fromWire(o.optString("role", "assistant")),
                content = o.optString("content", ""),
                reasoning = o.optString("reasoning", ""),
                effort = o.optString("effort", "").takeIf { it.isNotBlank() }?.let { Effort.fromName(it) },
                status = MessageStatus.entries.firstOrNull { it.name == o.optString("status", "DONE") } ?: MessageStatus.DONE,
                error = o.optString("error", ""),
                attachments = atts,
                sources = srcs,
            )
        }
    }
}

data class Conversation(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "新对话",
    val profileId: String? = null,
    val systemPrompt: String = "",
    val project: String = "",
    val askOnly: Boolean = false,
    val webSearch: Boolean = false,
    val messages: List<ChatMessage> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        profileId?.let { put("profileId", it) }
        put("systemPrompt", systemPrompt)
        if (project.isNotBlank()) put("project", project)
        if (askOnly) put("askOnly", true)
        if (webSearch) put("webSearch", true)
        put("messages", JSONArray().apply { messages.forEach { put(it.toJson()) } })
        put("updatedAt", updatedAt)
    }

    companion object {
        fun fromJson(o: JSONObject): Conversation {
            val msgs = mutableListOf<ChatMessage>()
            o.optJSONArray("messages")?.let { arr ->
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { msgs.add(ChatMessage.fromJson(it)) }
            }
            return Conversation(
                id = o.optString("id", UUID.randomUUID().toString()),
                title = o.optString("title", "新对话"),
                profileId = o.optString("profileId", "").takeIf { it.isNotBlank() },
                systemPrompt = o.optString("systemPrompt", ""),
                project = o.optString("project", ""),
                askOnly = o.optBoolean("askOnly", false),
                webSearch = o.optBoolean("webSearch", false),
                messages = msgs,
                updatedAt = o.optLong("updatedAt", System.currentTimeMillis()),
            )
        }
    }
}

data class AppSettings(
    val theme: ThemeMode = ThemeMode.DARK,
    val liquidGlass: Boolean = true,
    val defaultProfileId: String? = null,
    val searchProvider: SearchProvider = SearchProvider.BOCHA,
    val bochaApiKey: String = "",
    val tavilyApiKey: String = "",
    val searchCount: Int = 5,
    val searchExtract: Boolean = true,
    /** 本地模型：推理引擎、备用 llama-server 地址、计算单元偏好、默认上下文与可选 HF Token。 */
    val localBackend: LocalBackend = LocalBackend.GENIEX,
    val llamaServerUrl: String = "http://127.0.0.1:18181/v1",
    val localCompute: LocalCompute = LocalCompute.AUTO,
    val localContext: Int = 4096,
    val hfToken: String = "",
    /** 本地模型下载源：默认走国内镜像 hf-mirror.com，可切回 Hugging Face 官方。 */
    val localMirror: Boolean = true,
    /** 三栏布局宽度（dp）：左侧会话栏 / 右侧文档编辑区，可长按分隔线拖动调整。 */
    val leftPaneDp: Int = 280,
    val rightPaneDp: Int = 380,
    /** 本地推理调优：Decode 线程数（nThreads）与 Prefill 线程数（nThreadsBatch），默认均 6。 */
    val localThreads: Int = 6,
    val localThreadsBatch: Int = 6,
    val localFlashAttention: Boolean = true,
    val localKvCacheType: KvCacheType = KvCacheType.Q8_0,
    /** Use mmap（内存映射 / load_mode=mmap）：默认开启；仅 GenieX CPU 候选经桥梁生效。 */
    val localUseMmap: Boolean = true,
    /** ModelConfig.nBatch / nUBatch：逻辑/物理最大批，默认 2048 / 512（需重载）。 */
    val localNBatch: Int = 2048,
    val localNUBatch: Int = 512,
    /** ModelConfig.nGpuLayers：-1=全部层；qairt 运行时强制 0（需重载）。 */
    val localNGpuLayers: Int = -1,
    /** ModelConfig.nSeqMax：默认 1；>1 会增加 KV / 会话内存（需重载）。 */
    val localNSeqMax: Int = 1,
    /** ModelConfig.power_mode：默认 Burst；仅 Hexagon NPU/HTP 生效（需重载）。 */
    val localPowerMode: PowerMode = PowerMode.BURST,
    /** 本地多步 Agent：单条用户消息内最多允许的工具调用轮数（默认 4，下一轮生效）。 */
    val localMaxToolRounds: Int = 4,
    /** 工具结果压缩 token 上限：0=按上下文动态自动；非 0 仅为上限（128–2048），不突破动态安全预算。 */
    val localCompactToolMaxTokens: Int = 0,
    /** 是否在工具回传 / 格式纠错轮次强制关闭思考（默认关闭以保持 System Prompt 字节稳定、保护 Prefix Cache）。 */
    val localForceNoThinkingOnTool: Boolean = false,
    /** 自动执行高危 / 外发工具（propose_edits / export_document / web_search）；默认关闭，逐次弹窗确认。 */
    val autoExecuteTools: Boolean = false,
    /** 本地多步 Agent：单条工具结果超出 token 预算时在写入轮次时头尾压缩，后续轮次保持稳定且不爆窗。 */
    val compactToolResults: Boolean = true,
) {
    fun searchKeyFor(provider: SearchProvider): String =
        if (provider == SearchProvider.BOCHA) bochaApiKey else tavilyApiKey

    fun activeSearchKey(): String = searchKeyFor(searchProvider)

    fun withSearchKey(provider: SearchProvider, key: String): AppSettings =
        if (provider == SearchProvider.BOCHA) copy(bochaApiKey = key) else copy(tavilyApiKey = key)

    fun toJson(): JSONObject = JSONObject().apply {
        put("theme", theme.name)
        put("liquidGlass", liquidGlass)
        defaultProfileId?.let { put("defaultProfileId", it) }
        put("searchProvider", searchProvider.name)
        if (bochaApiKey.isNotBlank()) put("bochaApiKey", KeyVault.encrypt(bochaApiKey))
        if (tavilyApiKey.isNotBlank()) put("tavilyApiKey", KeyVault.encrypt(tavilyApiKey))
        put("searchCount", searchCount)
        put("searchExtract", searchExtract)
        put("localBackend", localBackend.name)
        put("llamaServerUrl", llamaServerUrl)
        put("localCompute", localCompute.name)
        put("localContext", localContext)
        put("localMirror", localMirror)
        put("leftPaneDp", leftPaneDp)
        put("rightPaneDp", rightPaneDp)
        put("localThreads", localThreads)
        put("localThreadsBatch", localThreadsBatch)
        put("localFlashAttention", localFlashAttention)
        put("localKvCacheType", localKvCacheType.name)
        put("localUseMmap", localUseMmap)
        put("localNBatch", localNBatch)
        put("localNUBatch", localNUBatch)
        put("localNGpuLayers", localNGpuLayers)
        put("localNSeqMax", localNSeqMax)
        put("localPowerMode", localPowerMode.wire)
        put("localMaxToolRounds", localMaxToolRounds)
        put("localCompactToolMaxTokens", localCompactToolMaxTokens)
        put("localForceNoThinkingOnTool", localForceNoThinkingOnTool)
        put("autoExecuteTools", autoExecuteTools)
        put("compactToolResults", compactToolResults)
        if (hfToken.isNotBlank()) put("hfToken", KeyVault.encrypt(hfToken))
    }

    companion object {
        fun fromJson(o: JSONObject?): AppSettings {
            if (o == null) return AppSettings()
            val theme = ThemeMode.entries.firstOrNull { it.name == o.optString("theme", "DARK") } ?: ThemeMode.DARK
            val defaultId = o.optString("defaultProfileId", "").takeIf { it.isNotBlank() }
            val provider = SearchProvider.entries.firstOrNull { it.name == o.optString("searchProvider", "BOCHA") } ?: SearchProvider.BOCHA
            val parsed = AppSettings(
                theme = theme,
                liquidGlass = o.optBoolean("liquidGlass", true),
                defaultProfileId = defaultId,
                searchProvider = provider,
                bochaApiKey = KeyVault.decrypt(o.optString("bochaApiKey", "")),
                tavilyApiKey = KeyVault.decrypt(o.optString("tavilyApiKey", "")),
                searchCount = o.optInt("searchCount", 5).coerceIn(1, 10),
                searchExtract = o.optBoolean("searchExtract", true),
                localBackend = LocalBackend.entries.firstOrNull { it.name == o.optString("localBackend", "GENIEX") } ?: LocalBackend.GENIEX,
                llamaServerUrl = o.optString("llamaServerUrl", "http://127.0.0.1:18181/v1").ifBlank { "http://127.0.0.1:18181/v1" },
                localCompute = LocalCompute.entries.firstOrNull { it.name == o.optString("localCompute", "AUTO") } ?: LocalCompute.AUTO,
                localContext = o.optInt("localContext", 4096),
                hfToken = KeyVault.decrypt(o.optString("hfToken", "")),
                localMirror = o.optBoolean("localMirror", true),
                leftPaneDp = o.optInt("leftPaneDp", 280).coerceIn(200, 420),
                rightPaneDp = o.optInt("rightPaneDp", 380).coerceIn(280, 720),
                localThreads = o.optInt("localThreads", 6),
                localThreadsBatch = o.optInt("localThreadsBatch", 6),
                localFlashAttention = o.optBoolean("localFlashAttention", true),
                localKvCacheType = KvCacheType.entries.firstOrNull { it.name == o.optString("localKvCacheType", "Q8_0") }
                    ?: KvCacheType.Q8_0,
                localUseMmap = o.optBoolean("localUseMmap", true),
                localNBatch = o.optInt("localNBatch", 2048),
                localNUBatch = o.optInt("localNUBatch", 512),
                localNGpuLayers = o.optInt("localNGpuLayers", -1),
                localNSeqMax = o.optInt("localNSeqMax", 1),
                localPowerMode = PowerMode.fromAliasOrDefault(o.optString("localPowerMode", "burst")),
                localMaxToolRounds = o.optInt("localMaxToolRounds", 4),
                localCompactToolMaxTokens = o.optInt("localCompactToolMaxTokens", 0),
                localForceNoThinkingOnTool = o.optBoolean("localForceNoThinkingOnTool", false),
                autoExecuteTools = o.optBoolean("autoExecuteTools", false),
                compactToolResults = o.optBoolean("compactToolResults", true),
            )
            return LocalParamBounds.sanitizeSettingsValue(parsed)
        }
    }
}

/** 把持久化的本地推理设置转为引擎加载参数（含全部 ModelConfig 可调项；加载前会再清洗一次）。 */
fun AppSettings.localInferenceOptions(): LocalInferenceOptions = LocalInferenceOptions(
    threads = localThreads.coerceIn(LocalParamBounds.THREADS_MIN, LocalParamBounds.THREADS_MAX),
    threadsBatch = localThreadsBatch.coerceIn(LocalParamBounds.THREADS_MIN, LocalParamBounds.THREADS_MAX),
    flashAttention = localFlashAttention,
    kvCacheType = localKvCacheType,
    useMmap = localUseMmap,
    nBatch = localNBatch,
    nUBatch = localNUBatch,
    nGpuLayers = localNGpuLayers,
    nSeqMax = localNSeqMax,
    powerMode = localPowerMode,
).sanitized()

data class ConnectionReport(
    val ok: Boolean,
    val summary: String,
    val detail: String = "",
    val latencyMs: Long = 0,
    val models: List<String> = emptyList(),
)
