package com.example.agentpad.data

/**
 * 「星星增强提示词」：把用户输入的粗稿交给当前模型改写成更清晰、具体、可直接发送的提示词。
 * 这里只放与平台无关的纯函数（提示词模板、输出清洗），方便单元测试。
 */

/** 清洗后提示词的最大长度，避免模型输出异常冗长占满输入框。 */
const val MAX_ENHANCED_PROMPT_CHARS: Int = 8000

val PROMPT_ENHANCE_SYSTEM: String =
    "你是专业的提示词优化助手。用户会给你一段原始需求，请把它改写成一条更清晰、具体、可直接交给 AI 执行的高质量提示词。\n" +
        "要求：\n" +
        "1. 忠实保留原意、目标与语言（中文需求输出中文，英文需求输出英文），不要改变主题，不要替用户回答问题。\n" +
        "2. 明确任务目标、背景与约束、期望的输出形式/结构/篇幅；把含糊表述具体化，但不要编造用户未提供的具体事实、数据或来源，必要处用「（请补充：…）」标注。\n" +
        "3. 可按需分点组织步骤或验收要点，去掉冗余和口语化表达。\n" +
        "4. 只输出优化后的提示词正文，不要解释、不要加标题、不要使用代码块，也不要输出「优化后的提示词：」之类的前缀。"

/**
 * 解析「增强提示词」使用的配置档 ID：
 * 优先用户明确指定的配置档（仍存在时）；否则跟随当前会话/默认配置档；都没有时退回首个可用配置档。
 * 返回 null 表示当前没有任何可用配置档。
 */
fun resolvePromptEnhanceProfileId(
    storedProfileId: String,
    availableIds: List<String>,
    activeProfileId: String?,
): String? {
    if (availableIds.isEmpty()) return null
    val stored = storedProfileId.trim()
    if (stored.isNotEmpty() && stored in availableIds) return stored
    if (activeProfileId != null && activeProfileId in availableIds) return activeProfileId
    return availableIds.firstOrNull()
}

/** 构造发给模型进行改写的用户消息；附件名仅作为参考上下文，不参与改写输出。 */
fun buildPromptEnhanceUser(draft: String, attachmentNames: List<String> = emptyList()): String {
    val base = "请优化下面这段提示词，只返回优化后的提示词正文：\n\n${draft.trim()}"
    if (attachmentNames.isEmpty()) return base
    return "$base\n\n（用户同时附带了这些文件，优化时可自然引用它们：${attachmentNames.joinToString("、")}）"
}

private val LABEL_PREFIX = Regex(
    "^(?:\\*\\*)?(?:优化后的提示词|增强后的提示词|改进后的提示词|改写后的提示词|优化后提示词|提示词|prompt|enhanced prompt|optimized prompt)\\s*[:：]\\s*(?:\\*\\*)?\\s*",
    RegexOption.IGNORE_CASE,
)

private val WRAPPING_FENCE = Regex("^```[^\\n]*\\n([\\s\\S]*?)\\n?```$")

/**
 * 清洗模型输出：去掉整体代码围栏、「优化后的提示词：」等标签前缀、整体成对的引号，
 * 合并多余空行并限制最大长度。模型没有给出有效内容时返回空串。
 */
fun cleanEnhancedPrompt(raw: String, maxChars: Int = MAX_ENHANCED_PROMPT_CHARS): String {
    var s = raw.trim()
    if (s.isEmpty()) return ""
    WRAPPING_FENCE.matchEntire(s)?.let { s = it.groupValues[1].trim() }
    while (true) {
        val next = s.replaceFirst(LABEL_PREFIX, "").trimStart()
        if (next == s) break
        s = next
    }
    s = stripWrappingQuotes(s)
    s = s.replaceFirst(LABEL_PREFIX, "").trim()
    s = stripWrappingQuotes(s)
    s = s.replace(Regex("\\n{3,}"), "\n\n").trim()
    if (maxChars > 0 && s.length > maxChars) {
        s = s.take(maxChars).trimEnd() + "…"
    }
    return s
}

private fun stripWrappingQuotes(text: String): String {
    val pairs = listOf("\"" to "\"", "“" to "”", "「" to "」", "『" to "』", "`" to "`")
    for ((l, r) in pairs) {
        if (text.length > l.length + r.length && text.startsWith(l) && text.endsWith(r)) {
            val inner = text.substring(l.length, text.length - r.length)
            // 内部仍出现同种引号时说明不是整体包裹（如 "a" 和 "b"），不剥离
            if (!inner.contains(l) && !inner.contains(r)) return inner.trim()
        }
    }
    return text
}
