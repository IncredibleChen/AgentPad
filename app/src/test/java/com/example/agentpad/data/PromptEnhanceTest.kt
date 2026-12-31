package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptEnhanceTest {

    @Test
    fun cleanStripsCodeFenceAndLabel() {
        val raw = "```markdown\n优化后的提示词：\n请帮我写一份周报\n```"
        assertEquals("请帮我写一份周报", cleanEnhancedPrompt(raw))
    }

    @Test
    fun cleanStripsBoldLabelAndWrappingQuotes() {
        assertEquals("总结这篇文章的三个要点", cleanEnhancedPrompt("**优化后的提示词：** \"总结这篇文章的三个要点\""))
        assertEquals("请列出五个步骤", cleanEnhancedPrompt("「请列出五个步骤」"))
        assertEquals("请列出五个步骤", cleanEnhancedPrompt("```\nPrompt: 请列出五个步骤\n```"))
    }

    @Test
    fun cleanKeepsMultilineBodyAndNormalizesBlankLines() {
        val raw = "优化后的提示词：\n目标：写一份报告\n\n\n\n要求：\n1. 分三节\n2. 不少于 500 字"
        assertEquals("目标：写一份报告\n\n要求：\n1. 分三节\n2. 不少于 500 字", cleanEnhancedPrompt(raw))
    }

    @Test
    fun cleanDoesNotStripInlineQuotesOrLabelsInMiddle() {
        val text = "请以「提示词：写作」为主题写一段说明，并比较 \"方案 A\" 与 \"方案 B\""
        assertEquals(text, cleanEnhancedPrompt(text))
    }

    @Test
    fun cleanEmptyOrWhitespaceReturnsEmpty() {
        assertEquals("", cleanEnhancedPrompt(""))
        assertEquals("", cleanEnhancedPrompt("   \n\t  "))
        assertEquals("", cleanEnhancedPrompt("```\n\n```"))
        assertEquals("", cleanEnhancedPrompt("优化后的提示词："))
    }

    @Test
    fun cleanCapsOverlongOutput() {
        val long = "a".repeat(MAX_ENHANCED_PROMPT_CHARS + 50)
        val cleaned = cleanEnhancedPrompt(long)
        assertEquals(MAX_ENHANCED_PROMPT_CHARS + 1, cleaned.length)
        assertTrue(cleaned.endsWith("…"))
        assertEquals("abc…", cleanEnhancedPrompt("abcdef", maxChars = 3))
    }

    @Test
    fun buildUserMessageContainsDraftAndAttachments() {
        val withFiles = buildPromptEnhanceUser("  帮我看看这个报告  ", listOf("报告.pdf", "数据.csv"))
        assertTrue(withFiles.contains("帮我看看这个报告"))
        assertTrue(withFiles.contains("报告.pdf") && withFiles.contains("数据.csv"))
        val noFiles = buildPromptEnhanceUser("写一首诗")
        assertTrue(noFiles.contains("写一首诗"))
        assertFalse(noFiles.contains("附带了"))
    }

    @Test
    fun systemPromptRequiresPromptOnlyOutput() {
        assertTrue(PROMPT_ENHANCE_SYSTEM.contains("只输出优化后的提示词正文"))
        assertTrue(PROMPT_ENHANCE_SYSTEM.contains("不要替用户回答问题"))
    }

    @Test
    fun enhanceProfilePrefersStoredThenActiveThenFirst() {
        val ids = listOf("api-a", "local-b", "api-c")
        // 明确指定且仍存在 → 用指定档（可跨 API / 本地）
        assertEquals("local-b", resolvePromptEnhanceProfileId("local-b", ids, "api-a"))
        // 未指定（空串，跟随当前）→ 用当前会话/默认档
        assertEquals("api-a", resolvePromptEnhanceProfileId("", ids, "api-a"))
        assertEquals("api-c", resolvePromptEnhanceProfileId("  ", ids, "api-c"))
        // 指定档已删除 → 回退到当前档
        assertEquals("api-a", resolvePromptEnhanceProfileId("deleted-id", ids, "api-a"))
        // 当前档也不在列表 → 回退到首个可用档
        assertEquals("api-a", resolvePromptEnhanceProfileId("deleted-id", ids, "gone"))
        // 没有任何配置档 → null
        assertEquals(null, resolvePromptEnhanceProfileId("local-b", emptyList(), "api-a"))
        assertEquals(null, resolvePromptEnhanceProfileId("", emptyList(), null))
    }
}
