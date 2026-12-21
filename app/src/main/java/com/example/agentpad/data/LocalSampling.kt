package com.example.agentpad.data

/** 本地生成默认输出配额（上下文 4096 时优先保证工具调用 / 正文至少有 2048 tokens 空间）。 */
const val LOCAL_DEFAULT_OUTPUT_TOKENS: Int = 2048
internal const val LOCAL_MIN_OUTPUT_TOKENS: Int = 256

/** GenieX 本地模型家族：采样参数按 Qwen3 / Qwen3.5 / 其他模型区分。 */
internal enum class LocalModelFamily { QWEN3, QWEN35, OTHER }

/** 本地任务模式：普通对话 vs 严谨工具 / 编程 / JSON 提取任务。 */
internal enum class LocalTaskMode { CHAT, STRICT }

internal data class LocalSamplingPreset(
    val temperature: Float,
    val topP: Float,
    val topK: Int,
    val minP: Float,
    val presencePenalty: Float,
    val frequencyPenalty: Float,
    val repetitionPenalty: Float,
)

internal fun localModelFamily(modelKey: String): LocalModelFamily {
    val k = modelKey.lowercase()
    return when {
        k.contains("qwen3.5") || k.contains("qwen3_5") || k.contains("qwen35") -> LocalModelFamily.QWEN35
        k.contains("qwen3") -> LocalModelFamily.QWEN3
        else -> LocalModelFamily.OTHER
    }
}

/** 新建本地配置档时的推荐温度：Qwen3 思考 0.6 / 非思考 0.7，Qwen3.5 思考 1.0 / 非思考 0.7。 */
internal fun localRecommendedTemperature(modelKey: String, thinking: Boolean): Float = when (localModelFamily(modelKey)) {
    LocalModelFamily.QWEN35 -> if (thinking) 1.0f else 0.7f
    LocalModelFamily.QWEN3 -> if (thinking) 0.6f else 0.7f
    LocalModelFamily.OTHER -> 0.7f
}

private val STRICT_TASK_KEYWORDS = listOf(
    "代码", "编程", "脚本", "算法", "正则", "函数定义", "函数调用", "报错", "编译", "调试", "单元测试", "重构",
    "sql", "json", "xml", "yaml", "html", "css", "javascript", "typescript", "kotlin", "python", "java",
    "c++", "c#", "rust", "golang", "shell", "bash", "powershell", "regex", "debug", "bug", "api 调用",
    "接口文档", "数据结构", "复杂度",
)

/** 判断本轮任务是否属于严谨工具 / 编程 / 格式提取场景。 */
internal fun classifyLocalTask(
    modelKey: String,
    latestUserText: String,
    toolFollowUp: Boolean,
    forceStrict: Boolean = false,
): LocalTaskMode {
    if (toolFollowUp || forceStrict) return LocalTaskMode.STRICT
    val model = modelKey.lowercase()
    if (model.contains("coder")) return LocalTaskMode.STRICT
    val text = latestUserText.lowercase()
    if (STRICT_TASK_KEYWORDS.any { text.contains(it) }) return LocalTaskMode.STRICT
    return LocalTaskMode.CHAT
}

/** 按模型家族 / 思考开关 / 任务类型的自动推荐温度（用户留空时使用）。 */
internal fun localAutoTemperature(family: LocalModelFamily, mode: LocalTaskMode, thinking: Boolean): Float = when (family) {
    LocalModelFamily.QWEN35 -> when {
        mode == LocalTaskMode.STRICT && !thinking -> 0.2f
        mode == LocalTaskMode.STRICT -> 0.6f
        thinking -> 1.0f
        else -> 0.7f
    }
    LocalModelFamily.QWEN3 -> when {
        mode == LocalTaskMode.STRICT && !thinking -> 0.2f
        mode == LocalTaskMode.STRICT -> 0.6f
        thinking -> 0.6f
        else -> 0.7f
    }
    LocalModelFamily.OTHER -> if (mode == LocalTaskMode.STRICT) 0.2f else 0.7f
}

/**
 * 本地采样预设：
 * - 所有覆盖项为 null 时按 Qwen3 / Qwen3.5 / 其他模型 + 思考 / 任务模式自动推荐；
 * - profile 中显式填写的 temperature / topP / topK / minP / repetition / presence / frequency 直接生效（仅做安全范围校验）；
 * - 工具回传 / JSON 提取等 STRICT 任务在未显式覆盖时使用低温低发散推荐值。
 */
internal fun localSamplingPreset(
    family: LocalModelFamily,
    mode: LocalTaskMode,
    thinking: Boolean,
    profileTemperature: Float?,
    overrideMinP: Float?,
    overridePresencePenalty: Float?,
    overrideTopP: Float? = null,
    overrideTopK: Int? = null,
    overrideRepetitionPenalty: Float? = null,
    overrideFrequencyPenalty: Float? = null,
): LocalSamplingPreset {
    val temperature = (profileTemperature ?: localAutoTemperature(family, mode, thinking)).coerceIn(0f, 2f)
    var topP = 0.9f
    var topK = 40
    var defaultPresence = 0f
    var repetition = 1.05f
    when (family) {
        LocalModelFamily.QWEN35 -> {
            repetition = 1f
            when {
                mode == LocalTaskMode.STRICT && !thinking -> {
                    topP = 0.8f
                    topK = 20
                    defaultPresence = 0f
                }
                mode == LocalTaskMode.STRICT -> {
                    // 精确编程 / 工具任务思考模式：官方推荐 0.6 / 0.95 / 20，presence 0 避免破坏代码
                    topP = 0.95f
                    topK = 20
                    defaultPresence = 0f
                }
                thinking -> {
                    topP = 0.95f
                    topK = 20
                    defaultPresence = 1.5f
                }
                else -> {
                    topP = 0.8f
                    topK = 20
                    defaultPresence = 1.5f
                }
            }
        }
        LocalModelFamily.QWEN3 -> {
            repetition = 1f
            when {
                mode == LocalTaskMode.STRICT && !thinking -> {
                    topP = 0.8f
                    topK = 20
                    defaultPresence = 0f
                }
                mode == LocalTaskMode.STRICT -> {
                    topP = 0.95f
                    topK = 20
                    defaultPresence = 0f
                }
                thinking -> {
                    // Qwen3 思考模式官方推荐 TopP=0.95, TopK=20, MinP=0
                    topP = 0.95f
                    topK = 20
                    defaultPresence = 0f
                }
                else -> {
                    // Qwen3 非思考模式官方推荐 TopP=0.8, TopK=20, MinP=0
                    topP = 0.8f
                    topK = 20
                    defaultPresence = 0f
                }
            }
        }
        else -> {
            if (mode == LocalTaskMode.STRICT) {
                topP = 0.8f
                topK = 20
            }
        }
    }
    return LocalSamplingPreset(
        temperature = temperature,
        topP = (overrideTopP ?: topP).coerceIn(LocalParamBounds.TOP_P_MIN, LocalParamBounds.TOP_P_MAX),
        topK = (overrideTopK ?: topK).coerceIn(LocalParamBounds.TOP_K_MIN, LocalParamBounds.TOP_K_MAX),
        minP = (overrideMinP ?: 0f).coerceIn(LocalParamBounds.MIN_P_MIN, LocalParamBounds.MIN_P_MAX),
        presencePenalty = (overridePresencePenalty ?: defaultPresence).coerceIn(LocalParamBounds.PENALTY_MIN, LocalParamBounds.PENALTY_MAX),
        frequencyPenalty = (overrideFrequencyPenalty ?: 0f).coerceIn(LocalParamBounds.PENALTY_MIN, LocalParamBounds.PENALTY_MAX),
        repetitionPenalty = (overrideRepetitionPenalty ?: repetition)
            .coerceIn(LocalParamBounds.REPETITION_PENALTY_MIN, LocalParamBounds.REPETITION_PENALTY_MAX),
    )
}

/** 单条工具结果的保守 token 上限（无上下文参数时的默认值；实际预算由 [toolResultTokenBudget] 动态计算）。 */
internal const val TOOL_RESULT_CONTEXT_CAP: Int = 896
/** 单条工具结果至少保留的 token 数（极小窗口 / 已逼近上限时仍返回带分页元信息的最小结果）。 */
internal const val MIN_TOOL_RESULT_TOKENS: Int = 128
/** 计算工具结果预算时至少为输出保留的 token 数。 */
internal const val TOOL_OUTPUT_RESERVE_TOKENS: Int = 1024
/** read_document 在未传入动态预算时的默认 token 上限（远程 / 非本地路径）。 */
internal const val DEFAULT_READ_DOCUMENT_TOKEN_BUDGET: Int = 1600

/** 上下文安全余量：至少 256 tokens（ctx=4096 时 256；更大窗口取 ctx/16）。 */
internal fun localSafetyMargin(contextTokens: Int): Int {
    val ctx = contextTokens.coerceIn(1024, 8192)
    return maxOf(256, ctx / 16)
}

/**
 * 根据当前窗口与已用提示词 tokens 计算单条工具结果可占用的 token 预算：
 * - 至少给输出保留 [reserveOutputTokens]（默认 1024）与上下文安全余量；
 * - 再按窗口大小设单条上限：ctx<=4096 约 896，ctx=8192 约 1856，避免单条结果吃满上下文。
 */
internal fun toolResultTokenBudget(
    configuredContextTokens: Int,
    promptTokens: Int,
    reserveOutputTokens: Int = TOOL_OUTPUT_RESERVE_TOKENS,
): Int {
    val ctx = configuredContextTokens.coerceIn(1024, 8192)
    val safety = localSafetyMargin(ctx)
    val raw = ctx - promptTokens.coerceAtLeast(0) - reserveOutputTokens - safety
    val cap = when {
        ctx <= 4096 -> TOOL_RESULT_CONTEXT_CAP
        ctx <= 6144 -> 1408
        else -> 1856
    }
    return raw.coerceIn(MIN_TOOL_RESULT_TOKENS, cap)
}

/** 以 [estimateTokens] 估算，返回从 [start] 开始不超过 [maxTokens] 的最长前缀字符数。 */
internal fun fitPrefixCharCount(text: String, start: Int, maxTokens: Int): Int {
    if (start >= text.length || maxTokens <= 0) return start
    var lo = start
    var hi = text.length
    while (lo < hi) {
        val mid = lo + (hi - lo + 1) / 2
        val tokens = estimateTokens(text.substring(start, mid))
        if (tokens <= maxTokens) lo = mid else hi = mid - 1
    }
    return lo
}

/** 以 [estimateTokens] 估算，返回末尾不超过 [maxTokens] 的最长后缀字符数（用于头尾压缩的尾部）。 */
internal fun fitSuffixCharCount(text: String, maxTokens: Int): Int {
    if (text.isEmpty() || maxTokens <= 0) return 0
    var lo = 0
    var hi = text.length
    while (lo < hi) {
        val mid = lo + (hi - lo + 1) / 2
        val tokens = estimateTokens(text.substring(text.length - mid))
        if (tokens <= maxTokens) lo = mid else hi = mid - 1
    }
    return lo
}

/**
 * 受控压缩单条工具结果（按 token 预算，头尾确定性保留）：
 * 在写入会话轮次时一次性确定，后续多轮不再改动（保持前缀字节稳定），
 * 防止超长工具结果在多步 Agent 中滚雪球；字符数仅用于定位，预算按 [estimateTokens] 计算。
 */
internal fun compactToolResultForContext(result: String, tokenBudget: Int = TOOL_RESULT_CONTEXT_CAP): String {
    if (tokenBudget <= 0) return "…[工具结果已省略：上下文预算不足]…"
    if (estimateTokens(result) <= tokenBudget) return result
    fun build(h: Int, t: Int): String = buildString {
        append(result, 0, h)
        append("\n…[工具结果过长已压缩：原 ${result.length} 字符，保留前 $h + 后 $t 字符；如需细节请缩小读取范围/selector 再查]…\n")
        append(result, result.length - t, result.length)
    }
    // 用最长可能位数估算压缩提示行 token，再为头尾内容留预算；若仍略超则逐轮收紧
    val metaTokens = estimateTokens(
        "\n…[工具结果过长已压缩：原 ${result.length} 字符，保留前 ${result.length} + 后 ${result.length} 字符；如需细节请缩小读取范围/selector 再查]…\n",
    )
    var contentBudget = (tokenBudget - metaTokens - 2).coerceAtLeast(8)
    while (contentBudget >= 1) {
        val headTokens = (contentBudget * 2) / 3
        val tailTokens = contentBudget - headTokens
        val headChars = fitPrefixCharCount(result, 0, headTokens)
        val tailChars = fitSuffixCharCount(result, tailTokens)
        if (headChars + tailChars < result.length) {
            val out = build(headChars, tailChars)
            if (estimateTokens(out) <= tokenBudget) return out
        }
        if (contentBudget == 1) break
        contentBudget = (contentBudget * 9) / 10
    }
    // 极端小预算：仅保留极短片段与提示
    return build(minOf(1, result.length), 0)
}

/** 工具结果在带定位/说明前缀时（如 read_document）的 token 预算；前缀也计入预算。 */
internal fun paginateTextByTokens(
    fullText: String,
    offset: Int,
    tokenBudget: Int,
    label: String = "内容",
): String {
    val total = fullText.length
    val start = offset.coerceIn(0, total)
    val budget = tokenBudget.coerceAtLeast(64)
    if (start >= total) {
        return "…[${label}已到末尾：totalChars=$total，offset=$start]…"
    }
    val remaining = fullText.substring(start)
    if (estimateTokens(remaining) <= budget) return remaining

    fun metaFor(endChar: Int): String =
        "\n…[${label}已按上下文预算截断：totalChars=$total，已返回 $start–$endChar，nextOffset=$endChar；继续读取请传 offset=$endChar]…"
    fun build(endChar: Int): String = fullText.substring(start, endChar) + metaFor(endChar)
    val metaTokens = estimateTokens(metaFor(total))
    var contentBudget = (budget - metaTokens - 2).coerceAtLeast(8)
    while (contentBudget >= 1) {
        val end = fitPrefixCharCount(fullText, start, contentBudget)
        if (end > start) {
            val out = build(end)
            if (estimateTokens(out) <= budget) return out
        }
        if (contentBudget == 1) break
        contentBudget = (contentBudget * 9) / 10
    }
    val end = minOf(total, start + 1)
    return build(end)
}

/** 组装 read_document 结果：文档元信息前缀 + 按 token 预算分页后的正文；总估算不超过 [tokenBudget]。 */
internal fun formatPaginatedReadResult(
    prefix: String,
    body: String,
    offset: Int = 0,
    tokenBudget: Int = DEFAULT_READ_DOCUMENT_TOKEN_BUDGET,
): String {
    val budget = tokenBudget.coerceAtLeast(MIN_TOOL_RESULT_TOKENS)
    val bodyBudget = (budget - estimateTokens(prefix)).coerceAtLeast(48)
    return prefix + paginateTextByTokens(body, offset, bodyBudget, label = "文档内容")
}

/** 历史工具轮渐进压缩结果（索引对应原 turns 列表下标）。 */
internal data class HistoryCompressionPlan(
    val replacements: Map<Int, String>,
    val promptTokensAfter: Int,
    val compressedTurns: Int,
    val savedTokens: Int,
    val overflowTokens: Int,
)

/**
 * 发往原生层前的上下文兜底：
 * - 只压缩「较早已完成」的工具轮（跳过最近 [keepLatestToolTurns] 条工具结果，避免破坏最近一轮与静态前缀）；
 * - 按 token 预算逐级收紧（1024 → 768 → 512 → 320 → 192 → 96 → 64），够用即停；
 * - 若压到最小档仍超出 `ctx - safety - reserveOutput`，返回剩余缺口 [HistoryCompressionPlan.overflowTokens]，
 *   由调用方给出可恢复提示，绝不继续发超窗请求。
 */
internal fun planHistoryCompression(
    toolTurns: List<Pair<Int, String>>,
    promptTokens: Int,
    contextTokens: Int,
    reserveOutputTokens: Int = LOCAL_MIN_OUTPUT_TOKENS,
    keepLatestToolTurns: Int = 1,
): HistoryCompressionPlan {
    val ctx = contextTokens.coerceIn(1024, 8192)
    val safety = localSafetyMargin(ctx)
    val targetPrompt = ctx - safety - reserveOutputTokens
    if (promptTokens <= targetPrompt) {
        return HistoryCompressionPlan(emptyMap(), promptTokens, 0, 0, 0)
    }
    val keep = keepLatestToolTurns.coerceAtLeast(0)
    val candidates = if (keep == 0) toolTurns else toolTurns.dropLast(keep)
    if (candidates.isEmpty()) {
        return HistoryCompressionPlan(emptyMap(), promptTokens, 0, 0, promptTokens - targetPrompt)
    }
    val current = candidates.associate { (idx, text) -> idx to text }.toMutableMap()
    val replacements = LinkedHashMap<Int, String>()
    var savedTotal = 0
    val stages = listOf(1024, 768, 512, 320, 192, 96, 64)
    outer@ for (stage in stages) {
        // 每档优先压缩当前占用最大的旧工具结果
        val order = current.entries.sortedByDescending { estimateTokens(it.value) }
        for ((idx, text) in order) {
            val before = estimateTokens(text)
            if (before <= stage) continue
            val compacted = compactToolResultForContext(text, stage)
            val after = estimateTokens(compacted)
            if (after >= before) continue
            current[idx] = compacted
            replacements[idx] = compacted
            savedTotal += before - after
            if (promptTokens - savedTotal <= targetPrompt) break@outer
        }
    }
    val afterPrompt = promptTokens - savedTotal
    return HistoryCompressionPlan(
        replacements = replacements,
        promptTokensAfter = afterPrompt,
        compressedTurns = replacements.size,
        savedTokens = savedTotal,
        overflowTokens = (afterPrompt - targetPrompt).coerceAtLeast(0),
    )
}

/** 当前提示词在保留安全余量与最小输出后是否仍可发起本地生成。 */
internal fun hasUsableLocalOutputBudget(promptTokens: Int, contextTokens: Int): Boolean {
    val ctx = contextTokens.coerceIn(1024, 8192)
    val available = ctx - promptTokens.coerceAtLeast(0) - localSafetyMargin(ctx)
    return available >= LOCAL_MIN_OUTPUT_TOKENS
}

/**
 * 本地生成长度预算：
 * - 常规 / 工具输出基准额度与思考预算拆开（思考按等级额外增加 512~1536 tokens）；
 * - 默认推荐 ctx=4096 时基准至少 2048（配置更大时保持配置值）；
 * - 始终按「ctx - 估算提示词 - 安全余量」计算可用量；**不再把负余量静默抬成 256**，
 *   余量不足时返回真实数值（可能 <=0），由调用方走压缩兜底或显式提示。
 */
internal fun localOutputBudget(
    configuredMaxTokens: Int,
    configuredContextTokens: Int,
    thinking: Boolean,
    effort: Effort,
    promptTokens: Int,
): Int {
    val ctx = configuredContextTokens.coerceIn(1024, 8192)
    val baseline = maxOf(
        configuredMaxTokens.coerceAtLeast(LOCAL_MIN_OUTPUT_TOKENS),
        if (ctx >= 4096) LOCAL_DEFAULT_OUTPUT_TOKENS else ctx / 2,
    )
    val thinkingAllowance = if (!thinking) 0 else when (effort) {
        Effort.LOW -> 512
        Effort.HIGH, Effort.XHIGH, Effort.MAX -> 1536
        else -> 1024
    }
    val desired = (baseline + thinkingAllowance).coerceAtMost(4096)
    val safety = localSafetyMargin(ctx)
    val available = ctx - promptTokens.coerceAtLeast(0) - safety
    if (available <= 0) return 0
    return minOf(desired, available)
}
