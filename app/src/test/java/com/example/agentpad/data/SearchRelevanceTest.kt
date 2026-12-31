package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** 检索相关性校验（必应地域泛化降级）、必应发布时间前缀解析、追问拼接策略测试。 */
class SearchRelevanceTest {

    private fun src(title: String, snippet: String, site: String) =
        SearchSource(title = title, url = "https://example.com/", site = site, snippet = snippet)

    /** 实测「上海 AI 发展现状」被必应降级后返回的页面（2026-12-28 抓取）。 */
    private val degradedShanghaiPages = listOf(
        src("上海市人民政府", "5 天之前 · 市教育考试院介绍，2027年全国硕士研究生招生考试将于2026年12月19日至20日举行。", "shanghai.gov.cn"),
        src("上海市_百度百科", "上海市总面积6340.5平方千米。2025年末，上海市辖16个区，常住人口2485.41万人。", "baike.baidu.com"),
        src("百度地图", "提供地铁线路图浏览，乘车方案查询，以及准确的票价和时间信息。", "map.baidu.com"),
        src("上海概况 - Shanghai", "1949年5月上海解放后，成立上海市人民政府，设黄浦、老闸、邑庙等区。", "cmp.whlyj.sh.gov.cn"),
        src("上海旅游指南和前往上海旅行", "官方上海中国旅游网站，为您提供上海旅游指南，包括酒店、交通、美食、景点。", "meet-in-shanghai.net"),
    )

    @Test
    fun regionDegradedBingResultsAreDetectedAndDropped() {
        val verdict = SearchRelevance.evaluate("上海 AI 发展现状", degradedShanghaiPages)
        assertTrue(verdict.degraded)
        assertTrue(verdict.kept.isEmpty())
        assertEquals(degradedShanghaiPages.size, verdict.dropped)
        // 只保留实质主题词：泛化后缀「发展现状」应被剥净，不能残留「发展」稀释拦截
        assertEquals(listOf("AI"), verdict.topicTerms)
    }

    @Test
    fun pureChineseRegionQueryIsAlsoDetected() {
        // 无空格纯中文：SearchQuery.toKeywordQuery 不会分词，靠「地域前缀 + 主题」拆分识别
        val q = SearchQuery.toKeywordQuery("上海人工智能发展现状")
        val verdict = SearchRelevance.evaluate(q, degradedShanghaiPages)
        assertTrue("query=$q", verdict.degraded)
        assertTrue(verdict.kept.isEmpty())
    }

    @Test
    fun yearTokensDoNotCountAsTopicEvidence() {
        // 模型工具查询「上海AI发展2025」时，百度百科「上海市」摘要里的「2025年末」曾让泛地域页面通过校验
        val pages = listOf(
            src("上海市_百度百科", "上海市总面积6340.5平方千米。2025年末，上海市辖16个区，常住人口2485.41万人。", "baike.baidu.com"),
        )
        val verdict = SearchRelevance.evaluate("上海 AI 发展 2025", pages)
        assertTrue(verdict.degraded)
        assertEquals(listOf("AI"), verdict.topicTerms)
        // 带字母的型号 / 版本号不算纯日期词，仍作为主题词保留
        assertTrue(SearchRelevance.parseTerms("Qwen3.5 发布").any { it.key == "qwen3.5" })
    }

    @Test
    fun regionPrefixIsSplitFromFusedTopicTerm() {
        val terms = SearchRelevance.parseTerms("北京人工智能发展现状")
        assertTrue(terms.any { it.region && it.key == "北京" })
        assertTrue(terms.any { !it.region && it.key == "人工智能" })
    }

    @Test
    fun relevantResultsSurviveAndGenericOnesAreFiltered() {
        val pages = listOf(
            src("上海市经济信息化委关于印发《上海市加快发展新一代人工智能实施意见》的通知", "现将《上海市加快发展新一代人工智能实施意见》印发给你们。", "sheitc.sh.gov.cn"),
            src("上海市人民政府办公厅印发《关于人工智能“模塑申城”的实施方案》", "为深入实施“人工智能+”行动，制定本实施方案。", "shanghai.gov.cn"),
            src("上海市_百度百科", "上海市总面积6340.5平方千米。", "baike.baidu.com"),
        )
        val verdict = SearchRelevance.evaluate("上海 人工智能 行动方案", pages)
        assertFalse(verdict.degraded)
        assertEquals(2, verdict.kept.size)
        assertEquals(1, verdict.dropped)
        assertTrue(verdict.kept.none { it.title.contains("百度百科") })
    }

    @Test
    fun singleRegionQueryKeepsAllResults() {
        val verdict = SearchRelevance.evaluate("上海", degradedShanghaiPages)
        assertFalse(verdict.degraded)
        assertEquals(degradedShanghaiPages.size, verdict.kept.size)
    }

    @Test
    fun withoutRegionAnchorUnmatchedResultsAreKeptConservatively() {
        // 无地域锚点时（同义改写 / 版本号写法差异）不判定降级，避免误杀
        val pages = listOf(src("通义千问 Qwen 大模型", "阿里云开源大模型家族介绍", "tongyi.aliyun.com"))
        val verdict = SearchRelevance.evaluate("Qwen3.5 发布", pages)
        assertFalse(verdict.degraded)
        assertEquals(1, verdict.kept.size)
    }

    @Test
    fun generalQueryWithoutRegionNeverDropsIndividualResults() {
        // 实测「Qwen3.5 发布」的多数结果只写 Qwen3 / Qwen-3、不含「发布」或「Qwen3.5」字面：
        // 无地域锚点的查询不做逐条过滤，否则会把本来相关的结果误删
        val pages = listOf(
            src("Qwen3-235B-A22B_百度百科", "Qwen3-235B-A22B是阿里巴巴通义千问团队研发的混合专家模型。", "baike.baidu.com"),
            src("GitHub - QwenLM/Qwen3", "Qwen3 is the large language model series developed by Qwen team.", "github.com"),
        )
        val verdict = SearchRelevance.evaluate("Qwen3.5 发布", pages)
        assertFalse(verdict.degraded)
        assertEquals(2, verdict.kept.size)
        assertEquals(0, verdict.dropped)
    }

    @Test
    fun shortAsciiTokenMatchesOnWordBoundaryOnly() {
        // "Shanghai" / "baidu" 里的 "ai" 不能被当作主题词命中
        assertFalse(SearchRelevance.matchesTerm("ai", "shanghai.gov.cn 上海市人民政府 总面积6340.5平方千米"))
        assertFalse(SearchRelevance.matchesTerm("ai", "百度地图 map.baidu.com 地铁线路图"))
        assertTrue(SearchRelevance.matchesTerm("ai", "上海 ai 产业发展报告"))
        assertTrue(SearchRelevance.matchesTerm("ai", "上海ai产业规模"))
    }

    @Test
    fun bingRelativeAndAbsoluteDatePrefixesAreParsed() {
        val client = WebSearchClient()
        val now = LocalDateTime.of(2026, 12, 28, 14, 0)
        assertEquals(
            "2026-12-23" to "市教育考试院介绍，2027年全国硕士研究生招生考试将于2026年12月19日举行。",
            client.splitBingDatePrefix("5 天之前 · 市教育考试院介绍，2027年全国硕士研究生招生考试将于2026年12月19日举行。", now),
        )
        assertEquals(
            "2026-10-25" to "官方上海中国旅游网站，为您提供上海旅游指南",
            client.splitBingDatePrefix("2026年10月25日 · 官方上海中国旅游网站，为您提供上海旅游指南", now),
        )
        assertEquals("2026-12-27" to "官方发布", client.splitBingDatePrefix("昨天 · 官方发布", now))
        assertEquals("2026-12-28" to "快讯", client.splitBingDatePrefix("3 小时之前 · 快讯", now))
        assertEquals("2026-11-28" to "月度数据", client.splitBingDatePrefix("1 个月之前 · 月度数据", now))
    }

    @Test
    fun bodyDateInsideSnippetIsNotTreatedAsPublishedAt() {
        val client = WebSearchClient()
        val now = LocalDateTime.of(2026, 12, 28, 14, 0)
        val raw = "市教育考试院介绍，考试将于2026年12月19日至20日举行。"
        assertEquals("" to raw, client.splitBingDatePrefix(raw, now))
    }

    @Test
    fun chineseTermNeedsAtLeastHalfOfBigrams() {
        // 必应把「人工智能政策 2024」降级成「人工（汉语词汇）_百度百科」等词典页：只含「人工」不能算命中
        assertFalse(SearchRelevance.matchesTerm("人工智能政策", "人工（汉语词汇）_百度百科 人工的意思|汉典「人工」词语解释"))
        assertTrue(SearchRelevance.matchesTerm("人工智能政策", "上海市人工智能政策解读：加快建设人工智能产业高地"))
    }

    @Test
    fun stripsRegionWordsForFallbackRetry() {
        // 实测降级查询「上海 AI 发展现状」去掉地域词后「AI 发展现状」返回斯坦福/清华等报告
        assertEquals("AI 发展现状", SearchRelevance.stripRegionWords("上海 AI 发展现状"))
        assertEquals("人工智能发展现状", SearchRelevance.stripRegionWords("上海人工智能发展现状"))
        assertEquals("人工智能产业", SearchRelevance.stripRegionWords("上海市人工智能产业"))
        // 不含地域词的查询原样返回空串（不触发重试）
        assertEquals("", SearchRelevance.stripRegionWords("人工智能 发展现状"))
    }

    @Test
    fun selfContainedShortQuestionIsNotMergedWithPreviousTopic() {
        val prev = "帮我写一份包含年度总结和明年规划的年终总结报告，语气正式一点"
        // 8 字自包含问题不应拼上一轮无关提问
        assertEquals("上海AI发展现状", SearchQuery.withHistoryContext("上海AI发展现状", prev))
        // 指代性追问（承接词开头）仍拼接上一轮问题
        val followUp = SearchQuery.withHistoryContext("它的最新进展", prev)
        assertTrue(followUp.startsWith("帮我写一份"))
        assertTrue(followUp.endsWith("它的最新进展"))
        // 极短追问（≤4 字）也拼接
        assertTrue(SearchQuery.withHistoryContext("后来呢", prev).endsWith("后来呢"))
        assertEquals("", SearchQuery.withHistoryContext("   ", prev))
    }
}
