package com.example.agentpad.data

import com.example.agentpad.data.office.buildCombinedAgentToolsJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolContextBudgetTest {

    private val docPrefix = "文档：陈磊11月小结.docx（id=1d62f615-cae8-4096-b06a-0cd27c786398，rev=2）\n"

    @Test
    fun slimToolSchemaStaysInTokenBudget() {
        val plain = buildCombinedAgentToolsJson(false)
        val tokens = estimateTokens(plain)
        println("combined tools (no web) chars=${plain.length} estTokens=$tokens")
        assertTrue("tools tokens=$tokens should be 600..900", tokens in 600..900)
        listOf(
            "get_current_time", "calculate", "create_document", "list_documents",
            "open_document", "read_document", "propose_edits", "export_document",
        ).forEach { name ->
            assertTrue("missing tool $name", plain.contains("\"name\":\"$name\""))
        }
        val withWeb = buildCombinedAgentToolsJson(true)
        assertTrue(withWeb.contains("\"name\":\"web_search\""))
        val webTokens = estimateTokens(withWeb)
        assertTrue("with web tokens=$webTokens", webTokens in (tokens + 40)..(tokens + 150))
    }

    @Test
    fun ctx4096ReadDocumentAndLongToolResultKeepOutputMargin() {
        // 用瘦身后的真实工具 JSON 估算基线：系统提示(安全规则+文档 Agent 规则) + 工具 schema + 本轮用户/工具调用轮次开销
        val toolTokens = estimateTokens(buildCombinedAgentToolsJson(false))
        val basePrompt = 32 + 578 + 32 + toolTokens + 150
        val budget = toolResultTokenBudget(4096, basePrompt)
        println("basePrompt=$basePrompt toolBudget=$budget")
        assertTrue("tool budget=$budget", budget in 640..960)

        // 1) read_document 返回 5200 中文字符：按动态预算截断并带分页元信息
        val chineseBody = "甲乙丙丁戊己庚辛壬癸".repeat(520)
        assertEquals(5200, chineseBody.length)
        val page1 = formatPaginatedReadResult(docPrefix, chineseBody, 0, budget)
        val page1Tokens = estimateTokens(page1)
        assertTrue("page1Tokens=$page1Tokens budget=$budget", page1Tokens <= budget)
        assertTrue(page1.contains("totalChars=5200"))
        val nextOffset = Regex("nextOffset=(\\d+)").find(page1)!!.groupValues[1].toInt()
        assertTrue(nextOffset in 1 until 5200)
        val page2 = formatPaginatedReadResult(docPrefix, chineseBody, nextOffset, budget)
        assertTrue(page2.contains("已返回 $nextOffset–"))
        assertTrue(estimateTokens(page2) <= budget)
        assertTrue(
            "second page must continue at offset",
            page2.removePrefix(docPrefix).startsWith(chineseBody[nextOffset].toString()) &&
                nextOffset < chineseBody.length,
        )

        val promptAfterRead = basePrompt + 16 + page1Tokens
        val outAfterRead = localOutputBudget(2048, 4096, thinking = true, effort = Effort.LOW, promptTokens = promptAfterRead)
        println("after read: prompt=$promptAfterRead outputBudget=$outAfterRead")
        assertTrue("output budget after Chinese read=$outAfterRead", outAfterRead >= 1024)
        assertTrue(hasUsableLocalOutputBudget(promptAfterRead, 4096))

        // 2) 6000 英文字符工具结果：按动态预算头尾压缩后仍留足输出余量
        val english = "word ".repeat(1200)
        assertEquals(6000, english.length)
        val compacted = compactToolResultForContext(english, budget)
        val compactTokens = estimateTokens(compacted)
        assertTrue("compactTokens=$compactTokens budget=$budget", compactTokens <= budget)
        assertTrue(compacted.contains("工具结果过长已压缩"))
        val promptAfterEnglish = basePrompt + 16 + compactTokens
        val outAfterEnglish = localOutputBudget(2048, 4096, thinking = true, effort = Effort.LOW, promptTokens = promptAfterEnglish)
        println("after english tool: prompt=$promptAfterEnglish outputBudget=$outAfterEnglish tokens=$compactTokens")
        assertTrue("output budget after English tool=$outAfterEnglish", outAfterEnglish >= 1024)
        assertTrue(hasUsableLocalOutputBudget(promptAfterEnglish, 4096))

        // 3) ctx=8192 时工具预算放宽，且仍受窗口/输出余量约束
        val wideBudget = toolResultTokenBudget(8192, basePrompt)
        assertTrue("wide budget=$wideBudget", wideBudget in 1200..1900)
        assertTrue(wideBudget > budget)
    }

    @Test
    fun olderToolTurnsCompressProgressivelyAndOverflowIsExplicit() {
        val basePrompt = 1500
        val turns = listOf(
            2 to "早".repeat(1800),
            5 to "旧".repeat(1800),
            8 to "近".repeat(1800),
            11 to "新".repeat(1800),
        )
        val promptTokens = basePrompt + turns.sumOf { 16 + estimateTokens(it.second) }
        val plan = planHistoryCompression(
            toolTurns = turns,
            promptTokens = promptTokens,
            contextTokens = 4096,
            reserveOutputTokens = LOCAL_MIN_OUTPUT_TOKENS,
            keepLatestToolTurns = 1,
        )
        println("history plan: before=$promptTokens after=${plan.promptTokensAfter} saved=${plan.savedTokens} compressed=${plan.compressedTurns}")
        assertTrue(plan.compressedTurns > 0)
        assertTrue(plan.savedTokens > 0)
        assertEquals(promptTokens - plan.savedTokens, plan.promptTokensAfter)
        assertEquals(0, plan.overflowTokens)
        assertTrue(hasUsableLocalOutputBudget(plan.promptTokensAfter, 4096))
        assertFalse("latest tool turn must stay untouched", plan.replacements.containsKey(11))
        assertTrue(plan.replacements.keys.all { it in listOf(2, 5, 8) })
        assertTrue(plan.replacements.values.all { estimateTokens(it) <= 1024 })

        // 渐进兜底后仍放不下：只压旧工具轮仍溢出，显式返回 overflow，绝不冒充可用
        val old = "旧".repeat(500)
        val latest = "新".repeat(300)
        val tooLong = 3900 + 16 + estimateTokens(old) + 16 + estimateTokens(latest)
        val stuck = planHistoryCompression(
            toolTurns = listOf(7 to old, 9 to latest),
            promptTokens = tooLong,
            contextTokens = 4096,
            reserveOutputTokens = LOCAL_MIN_OUTPUT_TOKENS,
            keepLatestToolTurns = 1,
        )
        assertTrue(stuck.compressedTurns > 0)
        assertTrue("still over target, overflow=${stuck.overflowTokens}", stuck.overflowTokens > 0)
        assertTrue(stuck.promptTokensAfter > 4096 - localSafetyMargin(4096) - LOCAL_MIN_OUTPUT_TOKENS)
        assertFalse(hasUsableLocalOutputBudget(stuck.promptTokensAfter, 4096))

        // 没有任何可压缩的旧工具轮时同样显式报溢出
        val noCandidate = planHistoryCompression(emptyList(), 3900, 4096, keepLatestToolTurns = 1)
        assertTrue(noCandidate.overflowTokens > 0)
        assertEquals(0, noCandidate.compressedTurns)

        // localOutputBudget 不再把负余量 / 不足 256 的余量伪装成 256
        assertEquals(0, localOutputBudget(2048, 4096, thinking = true, effort = Effort.HIGH, promptTokens = 4396))
        assertEquals(40, localOutputBudget(2048, 4096, thinking = false, effort = Effort.LOW, promptTokens = 3800))
        assertFalse(hasUsableLocalOutputBudget(3800, 4096))
        assertFalse(hasUsableLocalOutputBudget(4096, 4096))
    }
}
