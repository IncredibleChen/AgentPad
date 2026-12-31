package com.example.agentpad.data

/** 自动压缩较早对话时，始终完整保留的最近消息（轮次）数量。 */
internal const val COMPACT_KEEP_RECENT_TURNS: Int = 4

/** 较早对话自动压缩计划（下标对应传入的较早轮次列表）。 */
internal data class ConversationCompressionPlan(
    val replacements: Map<Int, String>,
    val promptTokensAfter: Int,
    val compressedTurns: Int,
    val savedTokens: Int,
    val overflowTokens: Int,
)

/**
 * 上下文不足时压缩「较早对话」：
 * - 仅处理调用方筛选出的较早轮次（最近若干轮与当前提问、工具轮由调用方排除）；
 * - 按 token 档位从宽到紧逐级压缩（384 → 256 → 160 → 96 → 48 → 24），每个档位优先压缩占用最大的旧轮次；
 * - 估算提示词回到 `ctx - 安全余量 - 最小输出预留` 以内即停止；返回替换表（key 为原轮次下标）；
 * - 全部压到最小档仍超出时，[ConversationCompressionPlan.overflowTokens] 给出剩余缺口，由调用方兜底提示。
 */
internal fun planConversationCompression(
    olderTurns: List<Pair<Int, String>>,
    promptTokens: Int,
    contextTokens: Int,
    reserveOutputTokens: Int = LOCAL_MIN_OUTPUT_TOKENS,
    minTurnTokens: Int = 24,
    stages: List<Int> = listOf(384, 256, 160, 96, 48, 24),
): ConversationCompressionPlan {
    val ctx = contextTokens.coerceIn(1024, 8192)
    val safety = localSafetyMargin(ctx)
    val targetPrompt = ctx - safety - reserveOutputTokens
    if (promptTokens <= targetPrompt) {
        return ConversationCompressionPlan(emptyMap(), promptTokens, 0, 0, 0)
    }
    if (olderTurns.isEmpty()) {
        return ConversationCompressionPlan(emptyMap(), promptTokens, 0, 0, (promptTokens - targetPrompt).coerceAtLeast(0))
    }
    val current = olderTurns.associate { (idx, text) -> idx to text }.toMutableMap()
    val replacements = LinkedHashMap<Int, String>()
    var savedTotal = 0
    val floor = minTurnTokens.coerceAtLeast(1)
    outer@ for (rawStage in stages) {
        val stage = rawStage.coerceAtLeast(floor)
        val order = current.entries.sortedByDescending { estimateTokens(it.value) }
        for ((idx, text) in order) {
            val before = estimateTokens(text)
            if (before <= stage) continue
            val compacted = compactOlderTurnForContext(text, stage)
            val after = estimateTokens(compacted)
            if (after >= before) continue
            current[idx] = compacted
            replacements[idx] = compacted
            savedTotal += before - after
            if (promptTokens - savedTotal <= targetPrompt) break@outer
        }
    }
    val afterPrompt = promptTokens - savedTotal
    return ConversationCompressionPlan(
        replacements = replacements,
        promptTokensAfter = afterPrompt,
        compressedTurns = replacements.size,
        savedTokens = savedTotal,
        overflowTokens = (afterPrompt - targetPrompt).coerceAtLeast(0),
    )
}

/**
 * 确定性压缩单条较早消息：保留开头 2/3 + 结尾 1/3 字符片段，并附省略标注；
 * 结果按 [estimateTokens] 估算不超过 [tokenBudget]（预算极小时退化为简短省略标记）。
 */
internal fun compactOlderTurnForContext(text: String, tokenBudget: Int): String {
    if (text.isEmpty()) return text
    if (tokenBudget <= 0) return "…[较早对话已压缩省略]…"
    if (estimateTokens(text) <= tokenBudget) return text
    fun build(head: Int, tail: Int): String = buildString {
        if (head > 0) append(text, 0, head)
        append("\n…[较早对话已自动压缩：原 ${text.length} 字符，保留开头 $head + 结尾 $tail 字符]…\n")
        if (tail > 0) append(text, text.length - tail, text.length)
    }
    val worstMarker = "\n…[较早对话已自动压缩：原 ${text.length} 字符，保留开头 ${text.length} + 结尾 ${text.length} 字符]…\n"
    val markerTokens = estimateTokens(worstMarker)
    if (markerTokens >= tokenBudget) return "…[较早对话已自动压缩]…"
    var contentBudget = (tokenBudget - markerTokens - 2).coerceAtLeast(1)
    while (contentBudget >= 1) {
        val headTokens = (contentBudget * 2) / 3
        val tailTokens = contentBudget - headTokens
        val headChars = fitPrefixCharCount(text, 0, headTokens)
        val tailChars = fitSuffixCharCount(text, tailTokens)
        if (headChars + tailChars < text.length) {
            val out = build(headChars, tailChars)
            if (estimateTokens(out) <= tokenBudget) return out
        }
        if (contentBudget == 1) break
        contentBudget = (contentBudget * 9) / 10
    }
    return "…[较早对话已自动压缩]…"
}

// ---------------- 远程 API 历史预算（ChatMessage 维度） ----------------

internal data class ChatHistoryBudgetPlan(
    val messages: List<ChatMessage>,
    val compressedCount: Int,
    val droppedCount: Int,
)

internal fun chatMessageBudgetCost(m: ChatMessage): Int {
    val attachCost = m.attachments.sumOf { a ->
        if (a.kind == FileKind.IMAGE) 900 else (minOf(a.chars, FileStore.MAX_TEXT_CHARS) / 2 + 24)
    }
    return estimateTokens(m.content) + attachCost + 8
}

/**
 * 按 token 预算准备发往远程模型的历史消息：
 * - [autoCompactHistory] 关闭：沿用原有行为，从最新消息向前保留至预算用尽，较早消息直接省略；
 * - 开启：先完整保留最近 [keepRecentMessages] 条（若它们本身超预算则按最新优先裁剪），
 *   再把较早消息压缩为带省略标注的短摘要并去掉附件引用；仍超出时从最旧的压缩消息开始省略；
 * - 最新一条消息始终保留。
 */
internal fun prepareChatHistoryForBudget(
    history: List<ChatMessage>,
    budgetTokens: Int,
    autoCompactHistory: Boolean,
    keepRecentMessages: Int = COMPACT_KEEP_RECENT_TURNS,
): ChatHistoryBudgetPlan {
    val usable = history.filter { it.role != Role.SYSTEM && (it.content.isNotBlank() || it.attachments.isNotEmpty()) }
    if (usable.isEmpty()) return ChatHistoryBudgetPlan(emptyList(), 0, 0)
    val budget = budgetTokens.coerceAtLeast(64)
    val totalCost = usable.sumOf { chatMessageBudgetCost(it) }
    if (!autoCompactHistory) {
        val kept = ArrayDeque<ChatMessage>()
        var used = 0
        for (m in usable.asReversed()) {
            val cost = chatMessageBudgetCost(m)
            if (kept.isNotEmpty() && used + cost > budget) break
            kept.addFirst(m)
            used += cost
        }
        return ChatHistoryBudgetPlan(kept.toList(), 0, usable.size - kept.size)
    }
    if (totalCost <= budget) return ChatHistoryBudgetPlan(usable, 0, 0)

    var protectedRecent = usable.takeLast(minOf(keepRecentMessages.coerceAtLeast(1), usable.size))
    while (protectedRecent.size > 1 && protectedRecent.sumOf { chatMessageBudgetCost(it) } > budget) {
        protectedRecent = protectedRecent.drop(1)
    }
    val older = usable.dropLast(protectedRecent.size)
    if (older.isEmpty()) {
        return ChatHistoryBudgetPlan(protectedRecent, 0, usable.size - protectedRecent.size)
    }
    val protectedCost = protectedRecent.sumOf { chatMessageBudgetCost(it) }
    val remaining = (budget - protectedCost).coerceAtLeast(0)
    // 每条旧消息平分剩余预算（上限 200 tokens），压缩后仍超出则再省略最旧的
    val perOld = (remaining / older.size).coerceIn(0, 200)
    val contentBudget = (perOld - 8).coerceAtLeast(8)
    val items = older.map { m ->
        val text = if (m.content.isNotBlank()) {
            compactOlderTurnForContext(m.content, contentBudget)
        } else {
            "…[较早对话中的附件内容已省略]…"
        }
        val changed = text != m.content || m.attachments.isNotEmpty() || m.reasoning.isNotEmpty()
        (m.copy(content = text, attachments = emptyList(), reasoning = "") to changed)
    }.toMutableList()
    var compressedCount = items.count { it.second }
    var dropped = 0
    var total = protectedCost + items.sumOf { chatMessageBudgetCost(it.first) }
    while (items.isNotEmpty() && total > budget) {
        val removed = items.removeAt(0)
        total -= chatMessageBudgetCost(removed.first)
        if (removed.second) compressedCount--
        dropped++
    }
    return ChatHistoryBudgetPlan(items.map { it.first } + protectedRecent, compressedCount.coerceAtLeast(0), dropped)
}
