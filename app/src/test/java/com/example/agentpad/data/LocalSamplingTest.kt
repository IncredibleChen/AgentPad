package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSamplingTest {

    @Test
    fun recommendedTemperatureFollowsModelFamilyAndThinkingMode() {
        assertEquals(0.6f, localRecommendedTemperature("qwen3-4b-q4", thinking = true), 0f)
        assertEquals(0.7f, localRecommendedTemperature("qwen3-4b-q4", thinking = false), 0f)
        assertEquals(1.0f, localRecommendedTemperature("Qwen3.5-9B", thinking = true), 0f)
        assertEquals(1.0f, localRecommendedTemperature("qwen35-4b", thinking = true), 0f)
        assertEquals(0.7f, localRecommendedTemperature("qwen35-4b", thinking = false), 0f)
        assertEquals(0.7f, localRecommendedTemperature("gemma-4-e2b", thinking = true), 0f)
    }

    @Test
    fun safetyMarginScalesWithContextAndNeverDropsBelowFloor() {
        assertEquals(256, localSafetyMargin(1024))
        assertEquals(256, localSafetyMargin(4096))
        assertEquals(256, localSafetyMargin(0))
        assertEquals(384, localSafetyMargin(6144))
        assertEquals(512, localSafetyMargin(8192))
        assertEquals(512, localSafetyMargin(100_000))
    }

    @Test
    fun suffixFitIsMonotonicAndBoundedByBudget() {
        val text = "中".repeat(200)
        assertEquals(0, fitSuffixCharCount(text, 0))
        assertEquals(0, fitSuffixCharCount("", 10))
        assertEquals(200, fitSuffixCharCount(text, 100_000))
        val small = fitSuffixCharCount(text, 50)
        val large = fitSuffixCharCount(text, 100)
        assertTrue(small in 1 until large)
        assertTrue(estimateTokens(text.substring(text.length - small)) <= 50)
        assertTrue(estimateTokens(text.substring(text.length - large)) <= 100)
    }

    @Test
    fun paginationStaysWithinBudgetAndPointsToNextOffset() {
        val body = "这是一段很长的文档正文，用于验证分页结果始终落在 token 预算之内。".repeat(60)
        val budget = 220
        val first = paginateTextByTokens(body, 0, budget, label = "文档内容")
        assertTrue(estimateTokens(first) <= budget)
        assertTrue(first.contains("nextOffset="))
        assertTrue(first.contains("offset="))
        assertFalse(first.contains("已到末尾"))

        // 按 nextOffset 续读应得到不同片段，且仍不超过预算
        val next = Regex("nextOffset=(\\d+)").find(first)!!.groupValues[1].toInt()
        assertTrue(next in 1 until body.length)
        val second = paginateTextByTokens(body, next, budget, label = "文档内容")
        assertTrue(estimateTokens(second) <= budget)
        assertFalse(second.startsWith(first.substringBefore("…")))

        // 短文本原样返回；越界 offset 给出末尾提示
        assertEquals("短文本", paginateTextByTokens("短文本", 0, budget))
        assertTrue(paginateTextByTokens("短文本", 99, budget).contains("已到末尾"))
    }

    @Test
    fun formattedReadResultKeepsPrefixAndTotalBudget() {
        val prefix = "【文档：spec.md · 第 1 页】\n"
        val body = "正文内容 ".repeat(400)
        val out = formatPaginatedReadResult(prefix, body, offset = 0, tokenBudget = 300)
        assertTrue(out.startsWith(prefix))
        assertTrue(estimateTokens(out) <= 300)
        // 极小预算也会被抬到 MIN_TOOL_RESULT_TOKENS 对应的安全下限，不产生空正文
        val tiny = formatPaginatedReadResult(prefix, body, offset = 0, tokenBudget = 1)
        assertTrue(tiny.length > prefix.length)
    }

    @Test
    fun prefixFitRespectsStartAndBudget() {
        val text = "abcdefghij".repeat(30)
        assertEquals(0, fitPrefixCharCount(text, 0, 0))
        assertEquals(text.length, fitPrefixCharCount(text, text.length, 10))
        val end = fitPrefixCharCount(text, 0, 20)
        assertTrue(end in 1 until text.length)
        assertTrue(estimateTokens(text.substring(0, end)) <= 20)
        assertTrue(estimateTokens(text.substring(0, end + 1)) > 20)
    }
}
