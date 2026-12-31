package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextCompactionTest {

    // ---------- 5 档上下文与设置同步 ----------

    @Test
    fun contextLevelsAreFiveAndMatchSettingsPresets() {
        val local = contextLevelsFor(true)
        val remote = contextLevelsFor(false)
        assertEquals(5, local.size)
        assertEquals(5, remote.size)
        assertEquals(listOf("8K", "16K", "32K", "64K", "128K"), local.map { it.second })
        assertEquals(listOf(8192, 16384, 32768, 65536, 131072), local.map { it.first })
        // 与「MobiInfer 引擎设置」的上下文 5 档完全一致
        assertEquals(listOf(8192, 16384, 32768, 65536, 131072), LOCAL_CONTEXT_LEVELS.map { it.first })
        // 远程 5 档沿用 API 配置页的 CONTEXT_OPTIONS
        assertEquals(CONTEXT_OPTIONS.map { it.first }, remote.map { it.first })
        assertEquals(LOCAL_CONTEXT_LEVELS, contextLevelsFor(true))
    }

    @Test
    fun nearestContextLevelIndexMapsCurrentValueToFiveStops() {
        val local = contextLevelsFor(true)
        assertEquals(0, nearestContextLevelIndex(local, 8192))
        assertEquals(1, nearestContextLevelIndex(local, 16384))
        assertEquals(2, nearestContextLevelIndex(local, 32768))
        assertEquals(3, nearestContextLevelIndex(local, 65536))
        assertEquals(4, nearestContextLevelIndex(local, 131072))
        // 历史遗留的自定义值也能吸附到最近档位
        assertEquals(0, nearestContextLevelIndex(local, 4000))
        assertEquals(1, nearestContextLevelIndex(local, 20000))
        val remote = contextLevelsFor(false)
        assertEquals(4, nearestContextLevelIndex(remote, 1048576))
        assertEquals(0, nearestContextLevelIndex(remote, 1))
        assertEquals(0, nearestContextLevelIndex(emptyList(), 4096))
    }

    // ---------- 本地较早对话压缩 ----------

    @Test
    fun conversationCompressionNoopWhenPromptAlreadyFits() {
        val plan = planConversationCompression(
            olderTurns = listOf(0 to "旧对话".repeat(500)),
            promptTokens = 2000,
            contextTokens = 4096,
        )
        assertTrue(plan.replacements.isEmpty())
        assertEquals(0, plan.compressedTurns)
        assertEquals(0, plan.savedTokens)
        assertEquals(0, plan.overflowTokens)
        assertEquals(2000, plan.promptTokensAfter)
    }

    @Test
    fun conversationCompressionFitsOverflowByCompressingOldTurns() {
        val bigOld = "旧回复".repeat(3000) // 约 9000 tokens
        val older = listOf(
            0 to "用户：请总结一下".repeat(40),
            1 to bigOld,
            2 to "用户：继续".repeat(50),
        )
        val plan = planConversationCompression(
            olderTurns = older,
            promptTokens = 11000,
            contextTokens = 4096,
            reserveOutputTokens = LOCAL_MIN_OUTPUT_TOKENS,
        )
        assertTrue(plan.replacements.isNotEmpty())
        assertTrue(plan.savedTokens > 0)
        assertEquals(plan.promptTokensAfter, 11000 - plan.savedTokens)
        assertTrue(plan.promptTokensAfter < 11000)
        // 最大的旧轮次应被压缩且带省略标注
        val compacted = plan.replacements[1]
        assertNotNull(compacted)
        assertTrue(compacted!!.contains("较早对话已自动压缩"))
        assertTrue(estimateTokens(compacted) < estimateTokens(bigOld))
        // 4096 窗口目标预算 = 4096 - 256 安全余量 - 256 输出预留 = 3584
        assertTrue(plan.promptTokensAfter <= 3584)
        assertEquals(0, plan.overflowTokens)
    }

    @Test
    fun conversationCompressionWithNoOlderTurnsReportsOverflow() {
        val plan = planConversationCompression(emptyList(), promptTokens = 8000, contextTokens = 4096)
        assertTrue(plan.replacements.isEmpty())
        assertEquals(0, plan.compressedTurns)
        assertTrue(plan.overflowTokens > 0)
        assertEquals(plan.promptTokensAfter, 8000)
    }

    @Test
    fun conversationCompressionShrinksHugeSingleTurnToFit() {
        val huge = "长文本".repeat(5000) // 15000 wide tokens
        val prompt = estimateTokens(huge) + 500
        val plan = planConversationCompression(listOf(0 to huge), promptTokens = prompt, contextTokens = 4096)
        assertTrue(plan.replacements.isNotEmpty())
        assertTrue(plan.promptTokensAfter < prompt / 10)
        assertEquals(0, plan.overflowTokens)
    }

    @Test
    fun compactOlderTurnRespectsBudget() {
        val text = "A".repeat(20_000) // 约 5000 tokens
        val out256 = compactOlderTurnForContext(text, 256)
        assertTrue(out256.contains("较早对话已自动压缩"))
        assertTrue(estimateTokens(out256) <= 256)
        val out64 = compactOlderTurnForContext(text, 64)
        assertTrue(estimateTokens(out64) <= 64)
        val tiny = compactOlderTurnForContext(text, 10)
        assertTrue(estimateTokens(tiny) <= 24)
        // 不超预算的短文本保持原样；空串不变
        assertEquals("short", compactOlderTurnForContext("short", 100))
        assertEquals("", compactOlderTurnForContext("", 100))
    }

    // ---------- 远程历史预算 ----------

    private fun chatMsg(role: Role, text: String, attachments: List<AttachmentRef> = emptyList()) =
        ChatMessage(id = "m-${role.name}-${text.hashCode()}-${attachments.size}", role = role, content = text, attachments = attachments)

    @Test
    fun remoteHistoryWithoutCompactionDropsOldestMessages() {
        val hist = (1..10).map { i ->
            chatMsg(if (i % 2 == 0) Role.ASSISTANT else Role.USER, "message $i " + "word ".repeat(40))
        }
        val fullCost = hist.sumOf { chatMessageBudgetCost(it) }
        val budget = fullCost / 2
        val plan = prepareChatHistoryForBudget(hist, budget, autoCompactHistory = false)
        assertEquals(0, plan.compressedCount)
        assertTrue(plan.droppedCount > 0)
        assertTrue(plan.messages.size < hist.size)
        assertEquals(hist.last().content, plan.messages.last().content)
        assertTrue(plan.messages.sumOf { chatMessageBudgetCost(it) } <= budget)
    }

    @Test
    fun remoteHistoryWithCompactionKeepsRecentVerbatimAndCompressesOlder() {
        val oldLong = "很长的历史旧消息 ".repeat(60)
        val oldTurns = (1..4).map { i ->
            chatMsg(if (i % 2 == 0) Role.ASSISTANT else Role.USER, "旧对话 $i：" + oldLong)
        }
        val recent = listOf(
            chatMsg(Role.USER, "最新问题"),
            chatMsg(Role.ASSISTANT, "最新回答"),
            chatMsg(Role.USER, "再追问一句"),
            chatMsg(Role.ASSISTANT, "好的，这是最后回复"),
        )
        val hist = oldTurns + recent
        val fullCost = hist.sumOf { chatMessageBudgetCost(it) }
        val budget = fullCost / 2
        val plan = prepareChatHistoryForBudget(hist, budget, autoCompactHistory = true)
        assertTrue(plan.compressedCount > 0)
        assertTrue(plan.messages.sumOf { chatMessageBudgetCost(it) } <= budget)
        // 最近 4 条完整保留（顺序与原文不变）
        assertEquals(recent.map { it.content }, plan.messages.takeLast(4).map { it.content })
        // 较早消息被压缩成带省略标注的摘要
        val olderOut = plan.messages.dropLast(4)
        assertTrue(olderOut.isNotEmpty())
        assertTrue(olderOut.any { it.content.contains("较早对话已自动压缩") })
    }

    @Test
    fun remoteHistoryCompactionOmitsOlderAttachmentsAndKeepsLatest() {
        val att = AttachmentRef(id = "a1", name = "doc.pdf", size = 100, kind = FileKind.PDF, chars = 120_000)
        val hist = listOf(chatMsg(Role.USER, "", listOf(att))) +
            (2..8).map { i -> chatMsg(if (i % 2 == 0) Role.ASSISTANT else Role.USER, "reply $i " + "x".repeat(200)) }
        val plan = prepareChatHistoryForBudget(hist, budgetTokens = 500, autoCompactHistory = true)
        assertTrue(plan.messages.isNotEmpty())
        assertEquals(hist.last().content, plan.messages.last().content)
        // 旧附件引用不进入发送历史（压缩为纯文本标注）
        assertTrue(plan.messages.all { it.attachments.isEmpty() })
        assertTrue(plan.messages.first().content.isNotBlank())
    }

    @Test
    fun remoteHistoryAlwaysKeepsLatestMessageEvenWhenOverBudget() {
        val huge = chatMsg(Role.USER, "x".repeat(40_000)) // 约 10000 tokens
        val hist = listOf(
            chatMsg(Role.USER, "old ".repeat(100)),
            chatMsg(Role.ASSISTANT, "old reply ".repeat(100)),
            huge,
        )
        val plan = prepareChatHistoryForBudget(hist, budgetTokens = 300, autoCompactHistory = true)
        assertEquals(1, plan.messages.size)
        assertEquals(huge.content, plan.messages.single().content)
        val offPlan = prepareChatHistoryForBudget(hist, budgetTokens = 300, autoCompactHistory = false)
        assertEquals(1, offPlan.messages.size)
        assertEquals(huge.content, offPlan.messages.single().content)
    }

    @Test
    fun remoteHistoryFiltersSystemMessagesAndEmptyPlaceholders() {
        val hist = listOf(
            chatMsg(Role.SYSTEM, "system"),
            chatMsg(Role.USER, "   "),
            chatMsg(Role.USER, "hello"),
        )
        val plan = prepareChatHistoryForBudget(hist, budgetTokens = 4000, autoCompactHistory = true)
        assertEquals(1, plan.messages.size)
        assertEquals("hello", plan.messages.single().content)
        assertFalse(plan.messages.any { it.role == Role.SYSTEM })
        assertNull(plan.messages.firstOrNull { it.content.isBlank() })
    }
}
