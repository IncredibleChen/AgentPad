package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** LLM 检索规划：模型输出解析（JSON / 代码块 / 数组 / 异常文本）与清洗规则。 */
class SearchPlannerTest {

    @Test
    fun parsesPlainJsonPlan() {
        val p = SearchPlanner.parse("""{"need_search": true, "queries": ["上海人工智能", "人工智能 发展现状", "AI 发展趋势"]}""")
        assertEquals(
            SearchPlanner.Plan.Queries(listOf("上海人工智能", "人工智能 发展现状", "AI 发展趋势")),
            p,
        )
    }

    @Test
    fun parsesPlanInsideCodeFenceAndProse() {
        val raw = "好的，计划如下：\n```json\n{\"need_search\": true, \"queries\": [\"上海人工智能\", \"上海人工智能实验室\"]}\n```\n希望有帮助。"
        assertEquals(
            SearchPlanner.Plan.Queries(listOf("上海人工智能", "上海人工智能实验室")),
            SearchPlanner.parse(raw),
        )
    }

    @Test
    fun needSearchFalseMeansNoSearch() {
        assertEquals(SearchPlanner.Plan.NoSearch, SearchPlanner.parse("""{"need_search": false, "queries": []}"""))
    }

    @Test
    fun cleansPrefixesQuotesBlankAndDeduplicates() {
        val raw = """{"queries": ["1. 「上海人工智能」", "- 上海人工智能", "  ", "人工智能  发展现状", "a", "Qwen3.5 发布", "第五条", "第六条"]}"""
        val p = SearchPlanner.parse(raw) as SearchPlanner.Plan.Queries
        assertEquals(listOf("上海人工智能", "人工智能 发展现状", "Qwen3.5 发布", "第五条"), p.queries)
    }

    @Test
    fun topLevelArrayIsAccepted() {
        assertEquals(
            SearchPlanner.Plan.Queries(listOf("上海人工智能", "AI 发展趋势")),
            SearchPlanner.parse("""["上海人工智能", "AI 发展趋势"]"""),
        )
    }

    @Test
    fun nonJsonOrEmptyOutputFails() {
        assertEquals(SearchPlanner.Plan.Failed, SearchPlanner.parse(""))
        assertEquals(SearchPlanner.Plan.Failed, SearchPlanner.parse("我不确定应该搜索什么，请提供更多信息。"))
        assertEquals(SearchPlanner.Plan.Failed, SearchPlanner.parse("""{"need_search": true}"""))
    }

    @Test
    fun userPromptCarriesPreviousQuestionOnlyWhenDifferent() {
        val p = SearchPlanner.userPrompt("它的最新进展", "上海人工智能产业发展")
        assertTrue(p.contains("上一轮用户问题"))
        assertTrue(p.contains("它的最新进展"))
        assertEquals("本轮用户问题：上海AI发展现状", SearchPlanner.userPrompt("上海AI发展现状", null))
        // 与上一轮相同的文本不重复附带
        assertEquals("本轮用户问题：上海AI发展现状", SearchPlanner.userPrompt("上海AI发展现状", "上海AI发展现状"))
    }
}
