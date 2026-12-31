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

/**
 * 联网搜索服务：
 * - [BING_DIRECT] / [SO_360]：直连抓取搜索结果页并在本地解析 HTML，无需 Key，可同时启用（多引擎并行聚合）；
 * - [BAIDU_WEBVIEW]：用系统 Chromium WebView 渲染百度搜索结果页再提取结果（无需 Key，覆盖百度 JS 渲染）；
 * - [BOCHA] / [TAVILY] / [BAIDU_QIANFAN]：面向 AI 的搜索 API（返回标题 / 链接 / 摘要），需要对应 Key。
 */
enum class SearchProvider(val label: String, val keyHint: String) {
    BING_DIRECT("必应直连", "无需 API Key：直接抓取必应网页搜索结果"),
    SO_360("360 直连", "无需 API Key：直接抓取 360 搜索网页结果"),
    BAIDU_WEBVIEW("百度 WebView", "无需 API Key：内置 Chromium WebView 渲染百度搜索结果页"),
    BOCHA("博查 Bocha", "在 open.bochaai.com 创建 API Key"),
    TAVILY("Tavily", "在 tavily.com 创建 API Key（tvly-…）"),
    BAIDU_QIANFAN("百度千帆", "在 cloud.baidu.com 千帆控制台创建 API Key（bce-v3/…）");

    /** 直连 / 内置浏览器渲染类引擎无需 API Key。 */
    val free: Boolean get() = this == BING_DIRECT || this == SO_360 || this == BAIDU_WEBVIEW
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

/**
 * 检索词优化：把用户自然语言整句转换为搜索引擎更友好的关键词串。
 *
 * 直连必应的对照实验证实：带时效词（「最新」「进展」等）的中文长句会被搜索引擎
 * 降级为对主体词的泛化匹配——「上海人工智能最新进展」返回政府门户 / 百科 / 地图 /
 * 旅游页，而去掉时效词后的「上海人工智能」返回上海人工智能实验室、政策文件等优质
 * 结果；加空格切分无效。因此这里以「剥离时效词」为核心策略，时效性语义由深研模式
 * 的多查询聚合（[DeepSearch] 视角补充含「最新 进展」）补偿。
 *
 * 纯中文无空格、无中英文边界，不做词典分词（不引入依赖），只做轻量处理：
 * 剥离疑问句式前后缀与时效词、剔除语气助词、按中英文边界切分。
 */
object SearchQuery {
    /** 疑问句式前后缀（含中文标点与常见英文问句开头），按出现顺序逐个剥离。 */
    private val PREFIX_RE = Regex(
        "^(?:请问|请教|帮我|帮忙|想要|告诉我|介绍一下|介绍下|问一下|问下|说说|讲讲|看看|了解一?下|查一?下|搜一?下|请|麻烦|想|需要)[\\s,，、:：]*",
    )
    private val SUFFIX_RE = Regex(
        "[\\s,，、。！!？?]*" +
            "(?:是什么|怎么样|如何|怎样|什么意思|有哪些|有什么|是什么情况|的相关资料|的相关介绍|相关资料|相关资料介绍|介绍|情况|相关内容)$",
    )
    /**
     * 时效词：必应对「主题词 + 时效词」的查询会泛化降级，必须剥离。
     * 循环应用以处理「最新进展」「最新动态」「最新」等叠加组合。
     */
    private val RECENCY_RE = Regex(
        "(?:最新进展|最新动态|最新消息|最新新闻|最新|进展|动态|新闻)$",
    )
    /** 语气助词 / 无意义虚词，直接剔除。 */
    private val FILLER_RE = Regex("[的了呢吧啊呀嘛哦哈啦]+")
    /** 按中英文 / 数字边界切分：在「汉字↔拉丁/数字」之间插入空格。 */
    private val BOUNDARY_RE = Regex("(?<=[\\p{IsHan}])(?=[A-Za-z0-9])|(?<=[A-Za-z0-9])(?=[\\p{IsHan}])")
    /** 停用词：疑问 / 泛化词，切分后剔除，避免污染检索意图。 */
    private val STOP_WORDS = setOf(
        "相关", "一下", "什么", "怎么", "如何", "哪些", "哪个",
        "的", "了", "吗", "呢", "吧", "和", "与", "及", "以及", "或", "还是", "在", "是", "有", "为",
    )
    /**
     * 承接 / 指代信号：只有本轮消息以这类词开头，或本身极短（≤4 字）时，才视为依赖上一轮的追问。
     * 旧规则按「长度 ≤ 8」判断，会把「上海AI发展现状」这种 8 字自包含问题也拼上上一轮提问，
     * 导致多轮对话里换个短话题时检索词被旧话题污染。
     */
    private val FOLLOW_UP_RE = Regex(
        "^(?:那|这|它|它们|他|他们|她|她们|其|该|此|上面|上述|前面|刚才|继续|还有|另外|然后|所以|" +
            "为什么|为啥|怎么|怎样|如何|能否|可以|是不是|有没有|哪个|哪些|对比|比较|详细|展开|再说|再讲|举个例子|比如)",
    )

    /**
     * 结合上一轮用户提问生成检索基串：仅当本轮像指代性追问（承接词开头或极短）且上一轮更长时才拼接，
     * 避免把自包含的新问题与无关旧话题混在一起检索。
     */
    fun withHistoryContext(text: String, prevUserText: String?): String {
        val base = text.replace(Regex("\\s+"), " ").trim()
        if (base.isBlank()) return ""
        val prev = prevUserText?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() }
        val followUp = base.length <= 4 || FOLLOW_UP_RE.containsMatchIn(base)
        return if (followUp && prev != null && prev.length > base.length) "${prev.take(48)} $base" else base
    }

    /** 把自然语言整句转换为关键词检索串；剥离疑问句式与时效词，输入过短时原样返回。 */
    fun toKeywordQuery(query: String): String {
        var s = query.replace(Regex("\\s+"), " ").trim()
        if (s.isBlank()) return ""
        // 1) 循环剥离疑问句式前后缀（处理「请问…是什么」这类叠加结构）
        var changed = true
        while (changed) {
            changed = false
            val t = s.trim().trimStart('，', '、', '：', ':', ' ').let {
                PREFIX_RE.replace(it, "").trim()
            }
            if (t != s.trim()) { s = t; changed = true }
            val t2 = SUFFIX_RE.replace(s.trim(), "").trim()
            if (t2 != s.trim()) { s = t2; changed = true }
        }
        // 2) 循环剥离句尾时效词；剥离后整体过短（如整句就是「最新进展」）则还原
        var recencyStripped = true
        while (recencyStripped) {
            recencyStripped = false
            val t = RECENCY_RE.replace(s, "").trim().trimEnd('，', '、', ' ', '。')
            if (t != s) {
                if (t.length >= 4) { s = t; recencyStripped = true } else { recencyStripped = false }
            }
        }
        // 3) 剔除语气助词，按中英文边界切分
        s = FILLER_RE.replace(s, "")
        s = BOUNDARY_RE.replace(s, " ")
        // 4) 去停用词、去空白、限长
        val tokens = s.split(' ')
            .map { it.trim() }
            .filter { it.isNotBlank() && it.lowercase() !in STOP_WORDS }
        val result = tokens.distinct().joinToString(" ")
        // 5) 退化保护：切分后过短（如纯停用词）则回退为原始整句
        return if (result.isBlank() || result.length < 4) query.trim().take(60) else result.take(80)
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
    TEXT("文本"),
    IMAGE("图片"),
    MARKDOWN("Markdown"),
    HTML("HTML"),
    JSON("JSON"),
    CODE("代码"),
    DOCX("Word"),
    XLSX("Excel"),
    PPTX("PPT"),
    PDF("PDF"),
    OTHER("文件"),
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
                content = repairNullInjectedContent(o.optString("content", "")),
                reasoning = repairNullInjectedContent(o.optString("reasoning", "")),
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
    /**
     * 仅内存态：该会话的消息正文已换出到磁盘 swap 文件，内存里只剩元数据占位。
     * 不写入 JSON 持久化；切回会话或持久化时会从 [ConversationSwapStore] 读回原文。
     */
    val swapped: Boolean = false,
    /** 当前会话挂载的技能 ID 列表（可同时挂载多个，随系统提示词一起发送）。 */
    val skillIds: List<String> = emptyList(),
    // ---------- 每个会话独立的右侧栏（文档 / 文件预览标签），切换会话互不影响 ----------
    /** 本会话涉及过的文档 id（打开过 / AI 创建过；用于空状态里「本对话的文档」列表，关闭标签后仍可重新打开）。 */
    val sidebarDocIds: List<String> = emptyList(),
    /** 本会话当前打开的文档标签 id（按顺序）。 */
    val sidebarOpenDocIds: List<String> = emptyList(),
    /** 本会话当前激活的文档标签 id。 */
    val sidebarActiveDocId: String? = null,
    /** 本会话当前打开的右侧栏文件预览标签。 */
    val sidebarPreviewTabs: List<AttachmentRef> = emptyList(),
    /** 本会话当前激活的预览标签 id。 */
    val sidebarActivePreviewId: String? = null,
    /** 本会话右侧栏是否展开。 */
    val sidebarOpen: Boolean = false,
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
        if (skillIds.isNotEmpty()) put("skillIds", JSONArray(skillIds))
        if (sidebarDocIds.isNotEmpty()) put("sidebarDocIds", JSONArray(sidebarDocIds))
        if (sidebarOpenDocIds.isNotEmpty()) put("sidebarOpenDocIds", JSONArray(sidebarOpenDocIds))
        sidebarActiveDocId?.let { put("sidebarActiveDocId", it) }
        if (sidebarPreviewTabs.isNotEmpty()) put("sidebarPreviewTabs", JSONArray().apply { sidebarPreviewTabs.forEach { put(it.toJson()) } })
        sidebarActivePreviewId?.let { put("sidebarActivePreviewId", it) }
        if (sidebarOpen) put("sidebarOpen", true)
        put("updatedAt", updatedAt)
    }

    companion object {
        fun fromJson(o: JSONObject): Conversation {
            val msgs = mutableListOf<ChatMessage>()
            o.optJSONArray("messages")?.let { arr ->
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { msgs.add(ChatMessage.fromJson(it)) }
            }
            val skillIds = mutableListOf<String>()
            o.optJSONArray("skillIds")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { skillIds.add(it) }
            }
            fun strList(key: String): List<String> {
                val out = mutableListOf<String>()
                o.optJSONArray(key)?.let { arr -> for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { out.add(it) } }
                return out
            }
            val previewTabs = mutableListOf<AttachmentRef>()
            o.optJSONArray("sidebarPreviewTabs")?.let { arr ->
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { previewTabs.add(AttachmentRef.fromJson(it)) }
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
                skillIds = skillIds,
                sidebarDocIds = strList("sidebarDocIds"),
                sidebarOpenDocIds = strList("sidebarOpenDocIds"),
                sidebarActiveDocId = o.optString("sidebarActiveDocId", "").takeIf { it.isNotBlank() },
                sidebarPreviewTabs = previewTabs,
                sidebarActivePreviewId = o.optString("sidebarActivePreviewId", "").takeIf { it.isNotBlank() },
                sidebarOpen = o.optBoolean("sidebarOpen", false),
            )
        }
    }
}

data class AppSettings(
    val theme: ThemeMode = ThemeMode.DARK,
    val liquidGlass: Boolean = true,
    /** 主题色：预设 id（AURORA/OCEAN/...）；themeAccentCustom != 0 时优先生效。 */
    val themeAccent: String = "AURORA",
    val themeAccentCustom: Long = 0L,
    val defaultProfileId: String? = null,
    /** 启用的搜索服务（可多选，并行检索后按链接去重聚合）；默认「必应直连 + 360 直连」双通道。 */
    val searchEngines: List<SearchProvider> = listOf(SearchProvider.BING_DIRECT, SearchProvider.SO_360),
    val bochaApiKey: String = "",
    val tavilyApiKey: String = "",
    /** 百度智能云千帆「百度搜索」API Key（bce-v3/…；每月 1500 次免费额度，按天发放约 50 次/天）。 */
    val baiduQianfanApiKey: String = "",
    val searchCount: Int = 5,
    val searchExtract: Boolean = true,
    /** 深研模式：把一次提问拆成多组查询并行检索、按原文链接去重聚合，并交叉印证标注脚标。 */
    val searchDeep: Boolean = false,
    /** 先让 AI 规划检索词：提问后先用当前模型生成 1~4 条短检索式再联网检索；规划失败/超时会回退静态关键词规则。 */
    val searchPlan: Boolean = true,
    /** 本地模型：推理引擎、备用 llama-server 地址、计算单元偏好、默认上下文与可选 HF Token。 */
    val localBackend: LocalBackend = LocalBackend.MOBIINFER,
    /** MobiInfer 引擎设置：上下文窗口 / 内存预算（MB，0=自动按设备内存计算）/ 思考模式 / 弹性专家缓存。 */
    val miEngineEnabled: Boolean = true,
    val miContextSize: Int = 32768,
    val miMemoryBudgetMb: Int = 0,
    val miMaxTokens: Int = 4096,
    val miTemperature: Float = 0.7f,
    val miThinking: Boolean = false,
    /** 弹性专家缓存：默认关闭（性能优先）。关闭时按预算固定分配（16GB 设备自动 8GB → 92 槽，首 token 与解码更快）；
     *  开启时按加载瞬间可用内存动态裁剪（同一设备约 5.9GB → 60 槽，省内存但更慢）。 */
    val miElasticCache: Boolean = false,
    /** 性能调优配置版本：1 = 非弹性 + 8GB 预算默认；旧版本设置升级时自动迁移一次。 */
    val perfTuneVersion: Int = 1,
    /** 本地模型总开关：关闭后释放已加载模型并停用本地配置档（保留模型文件与配置档，区别于卸载）。 */
    val localModelEnabled: Boolean = true,
    val llamaServerUrl: String = "http://127.0.0.1:18181/v1",
    /** 三栏布局宽度（dp）：左侧会话栏 / 右侧文档编辑区，可长按分隔线拖动调整。 */
    val leftPaneDp: Int = 280,
    val rightPaneDp: Int = 380,
    /** Use mmap（内存映射 / load_mode=mmap）：默认开启；仅 GenieX CPU 候选经桥梁生效。 */
    /** ModelConfig.nBatch / nUBatch：逻辑/物理最大批，默认 2048 / 512（需重载）。 */
    /** ModelConfig.nGpuLayers：-1=全部层；qairt 运行时强制 0（需重载）。 */
    /** ModelConfig.nSeqMax：默认 1；>1 会增加 KV / 会话内存（需重载）。 */
    /** ModelConfig.power_mode：默认 Burst；仅 Hexagon NPU/HTP 生效（需重载）。 */
    /** 本地多步 Agent：单条用户消息内最多允许的工具调用轮数（默认 4，下一轮生效）。 */
    /** 工具结果压缩 token 上限：0=按上下文动态自动；非 0 仅为上限（128–2048），不突破动态安全预算。 */
    val localCompactToolMaxTokens: Int = 0,
    /** 是否在工具回传 / 格式纠错轮次强制关闭思考（默认关闭以保持 System Prompt 字节稳定、保护 Prefix Cache）。 */
    /** 自动执行高危 / 外发工具（propose_edits / export_document / web_search）；默认关闭，逐次弹窗确认。 */
    val autoExecuteTools: Boolean = false,
    /** 本地多步 Agent：单条工具结果超出 token 预算时在写入轮次时头尾压缩，后续轮次保持稳定且不爆窗。 */
    val compactToolResults: Boolean = true,
    /** 上下文不足时自动压缩较早对话（保留最近轮次完整，较早消息压缩为头尾摘要），本地与远程模型均生效。 */
    val autoCompactHistory: Boolean = true,
    /** 星星增强提示词使用的配置档 ID；空串表示跟随当前会话模型（仍可回退到首个可用配置档）。 */
    val promptEnhanceProfileId: String = "",
) {
    fun searchKeyFor(provider: SearchProvider): String = when (provider) {
        SearchProvider.BING_DIRECT, SearchProvider.SO_360, SearchProvider.BAIDU_WEBVIEW -> "" // 直连 / 内置浏览器无需 Key
        SearchProvider.BOCHA -> bochaApiKey
        SearchProvider.TAVILY -> tavilyApiKey
        SearchProvider.BAIDU_QIANFAN -> baiduQianfanApiKey
    }

    /** 主搜索服务（第一个启用的服务）；保留给只关心单个名称的提示文案。 */
    val searchProvider: SearchProvider get() = searchEngines.firstOrNull() ?: SearchProvider.BING_DIRECT

    /** 启用的搜索服务（按枚举顺序去重；异常为空时回退必应直连）。 */
    fun enabledSearchProviders(): List<SearchProvider> =
        SearchProvider.entries.filter { it in searchEngines }.ifEmpty { listOf(SearchProvider.BING_DIRECT) }

    /** 尚未填写 Key 的 API 类服务名称（直连类永远就绪）。 */
    fun missingSearchKeyLabels(): List<String> =
        enabledSearchProviders().filter { !it.free && searchKeyFor(it).isBlank() }.map { it.label }

    /** 所有启用的搜索服务是否就绪：直连类永远就绪；API 类需已填写对应 Key。 */
    fun searchReady(): Boolean = missingSearchKeyLabels().isEmpty()

    /** 当前请求要并行查询的引擎列表（直连类 apiKey 为空；API 类带各自 Key）。 */
    fun searchEnginesForRequest(): List<SearchEngine> =
        enabledSearchProviders().map { SearchEngine(it, searchKeyFor(it)) }

    fun withSearchKey(provider: SearchProvider, key: String): AppSettings = when (provider) {
        SearchProvider.BING_DIRECT, SearchProvider.SO_360, SearchProvider.BAIDU_WEBVIEW -> this // 直连 / 内置浏览器无需 Key
        SearchProvider.BOCHA -> copy(bochaApiKey = key)
        SearchProvider.TAVILY -> copy(tavilyApiKey = key)
        SearchProvider.BAIDU_QIANFAN -> copy(baiduQianfanApiKey = key)
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("theme", theme.name)
        put("liquidGlass", liquidGlass)
        put("themeAccent", themeAccent)
        put("themeAccentCustom", themeAccentCustom)
        defaultProfileId?.let { put("defaultProfileId", it) }
        put("searchEngines", JSONArray().apply { searchEngines.forEach { put(it.name) } })
        put("searchProvider", searchProvider.name) // 兼容旧版本读取
        if (bochaApiKey.isNotBlank()) put("bochaApiKey", KeyVault.encrypt(bochaApiKey))
        if (tavilyApiKey.isNotBlank()) put("tavilyApiKey", KeyVault.encrypt(tavilyApiKey))
        if (baiduQianfanApiKey.isNotBlank()) put("baiduQianfanApiKey", KeyVault.encrypt(baiduQianfanApiKey))
        put("searchCount", searchCount)
        put("searchExtract", searchExtract)
        put("searchDeep", searchDeep)
        put("searchPlan", searchPlan)
        put("localBackend", localBackend.name)
        put("miEngineEnabled", miEngineEnabled)
        put("miContextSize", miContextSize)
        put("miMemoryBudgetMb", miMemoryBudgetMb)
        put("miMaxTokens", miMaxTokens)
        put("miTemperature", miTemperature.toDouble())
        put("miThinking", miThinking)
        put("miElasticCache", miElasticCache)
        put("perfTuneVersion", perfTuneVersion)
        put("localModelEnabled", localModelEnabled)
        put("llamaServerUrl", llamaServerUrl)
        put("leftPaneDp", leftPaneDp)
        put("rightPaneDp", rightPaneDp)
        put("autoExecuteTools", autoExecuteTools)
        put("compactToolResults", compactToolResults)
        put("autoCompactHistory", autoCompactHistory)
        if (promptEnhanceProfileId.isNotBlank()) put("promptEnhanceProfileId", promptEnhanceProfileId)
    }

    companion object {
        fun fromJson(o: JSONObject?): AppSettings {
            if (o == null) return AppSettings()
            val theme = ThemeMode.entries.firstOrNull { it.name == o.optString("theme", "DARK") } ?: ThemeMode.DARK
            val defaultId = o.optString("defaultProfileId", "").takeIf { it.isNotBlank() }
            // 搜索服务多选：优先读 searchEngines；旧版只有单个 searchProvider 时迁移
            // （旧版默认的必应直连升级为「必应 + 360」双通道，其它单服务保持不变）
            val legacyProvider = SearchProvider.entries.firstOrNull { it.name == o.optString("searchProvider", "") }
            val savedEngines = o.optJSONArray("searchEngines")?.let { arr ->
                (0 until arr.length()).mapNotNull { i -> SearchProvider.entries.firstOrNull { it.name == arr.optString(i) } }
            }.orEmpty()
            val engines = when {
                savedEngines.isNotEmpty() -> SearchProvider.entries.filter { it in savedEngines }
                legacyProvider == SearchProvider.BING_DIRECT -> listOf(SearchProvider.BING_DIRECT, SearchProvider.SO_360)
                legacyProvider != null -> listOf(legacyProvider)
                else -> listOf(SearchProvider.BING_DIRECT, SearchProvider.SO_360)
            }
            val parsed = AppSettings(
                theme = theme,
                liquidGlass = o.optBoolean("liquidGlass", true),
                themeAccent = o.optString("themeAccent", "AURORA").ifBlank { "AURORA" },
                themeAccentCustom = o.optLong("themeAccentCustom", 0L),
                defaultProfileId = defaultId,
                searchEngines = engines,
                bochaApiKey = KeyVault.decrypt(o.optString("bochaApiKey", "")),
                tavilyApiKey = KeyVault.decrypt(o.optString("tavilyApiKey", "")),
                baiduQianfanApiKey = KeyVault.decrypt(o.optString("baiduQianfanApiKey", "")),
                searchCount = o.optInt("searchCount", 5).coerceIn(1, 10),
                searchExtract = o.optBoolean("searchExtract", true),
                searchDeep = o.optBoolean("searchDeep", false),
                searchPlan = o.optBoolean("searchPlan", true),
                // 旧版 GENIEX / 其它后端设置统一迁移到内嵌 MobiInfer 引擎（仅保留 llama-server 备用）
                localBackend = if (o.optString("localBackend", "MOBIINFER") == "LLAMA_SERVER") LocalBackend.LLAMA_SERVER else LocalBackend.MOBIINFER,
                miEngineEnabled = o.optBoolean("miEngineEnabled", true),
                miContextSize = o.optInt("miContextSize", 32768).coerceIn(4096, 131072),
                miMemoryBudgetMb = o.optInt("miMemoryBudgetMb", 0).coerceIn(0, 32768),
                miMaxTokens = o.optInt("miMaxTokens", 4096).coerceIn(256, 32768),
                miTemperature = o.optDouble("miTemperature", 0.7).toFloat().coerceIn(0f, 2f),
                miThinking = o.optBoolean("miThinking", false),
                // 性能调优迁移（perfTuneVersion < 1）：旧版默认「弹性专家缓存=开」会让原生按可用内存把预算裁到约 5.9GB（60 槽），
                // 首 token 与解码明显偏慢；升级后默认切到「关闭弹性 + 自动 8GB 预算」（92 槽），用户仍可手动重新开启。
                miElasticCache = if (o.optInt("perfTuneVersion", 0) < 1) false else o.optBoolean("miElasticCache", false),
                perfTuneVersion = 1,
                localModelEnabled = o.optBoolean("localModelEnabled", true),
                llamaServerUrl = o.optString("llamaServerUrl", "http://127.0.0.1:18181/v1").ifBlank { "http://127.0.0.1:18181/v1" },
                leftPaneDp = o.optInt("leftPaneDp", 280).coerceIn(200, 420),
                rightPaneDp = o.optInt("rightPaneDp", 380).coerceIn(280, 720),
                autoExecuteTools = o.optBoolean("autoExecuteTools", false),
                compactToolResults = o.optBoolean("compactToolResults", true),
                autoCompactHistory = o.optBoolean("autoCompactHistory", true),
                promptEnhanceProfileId = o.optString("promptEnhanceProfileId", "").trim(),
            )
            return LocalParamBounds.sanitizeSettingsValue(parsed)
        }
    }
}

/** 本地模型停用时过滤掉本地配置档（关闭 = 停用不卸载；文件与配置档都保留）。 */
fun List<ProviderProfile>.usableWhen(localEnabled: Boolean): List<ProviderProfile> =
    if (localEnabled) this else filterNot { it.isLocal }

data class ConnectionReport(
    val ok: Boolean,
    val summary: String,
    val detail: String = "",
    val latencyMs: Long = 0,
    val models: List<String> = emptyList(),
)
