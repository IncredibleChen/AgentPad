package com.example.agentpad.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 深研模式：多查询拆分、URL 归一化去重聚合、资料块构造与设置持久化测试。 */
class DeepSearchTest {

    private fun src(url: String, title: String, snippet: String = "", content: String = "") =
        SearchSource(title = title, url = url, site = "example.com", snippet = snippet, content = content)

    @Test
    fun planQueriesSplitsParallelStructureAndDeduplicates() {
        val q = "对比 Qwen3.5 和 DeepSeek V4 的价格，以及上下文长度"
        val queries = DeepSearch.planSearchQueries(q, emptyList(), maxQueries = 4)
        assertEquals(4, queries.size)
        assertEquals(q, queries.first())
        assertEquals(queries.size, queries.distinct().size)
        assertTrue(queries.any { it.contains("DeepSeek V4") })
        assertTrue(queries.any { it.contains("价格") })
        assertTrue(queries.all { it.length <= DeepSearch.MAX_QUERY_CHARS })
    }

    @Test
    fun planQueriesFillsWithAngleQueriesForSimpleQuestion() {
        val queries = DeepSearch.planSearchQueries("骁龙 8 Elite 的 NPU 性能", maxQueries = 3)
        assertEquals(3, queries.size)
        assertEquals("骁龙 8 Elite 的 NPU 性能", queries[0])
        assertTrue(queries[1].contains("最新 进展"))
        assertTrue(queries[2].contains("官方 资料"))
        assertEquals(queries.size, queries.distinct().size)
    }

    @Test
    fun planQueriesRespectsMaxLimitAndBlankInput() {
        assertTrue(DeepSearch.planSearchQueries("   ", emptyList()).isEmpty())
        val one = DeepSearch.planSearchQueries("A 与 B、C、D、E 的区别", maxQueries = 1)
        assertEquals(1, one.size)
        val many = DeepSearch.planSearchQueries("A 与 B、C、D、E 的区别", maxQueries = 6)
        assertTrue(many.size in 1..6)
        assertEquals(many.size, many.distinct().size)
    }

    @Test
    fun normalizeUrlRemovesTrackingAndFragment() {
        assertEquals(
            "https://example.com/article?a=1",
            DeepSearch.normalizeUrl("HTTPS://WWW.Example.com/article/?utm_source=x&a=1#section"),
        )
        assertEquals(
            "https://example.com/article?a=1&b=2",
            DeepSearch.normalizeUrl("https://m.example.com/article/?b=2&fbclid=abc&a=1"),
        )
        assertEquals("", DeepSearch.normalizeUrl(""))
        assertEquals("", DeepSearch.normalizeUrl("not-a-url"))
        // 含中文路径的非严格 URI 也能归一化而不抛异常
        assertTrue(DeepSearch.normalizeUrl("https://example.com/中文路径/文章?utm_medium=y").startsWith("https://example.com/"))
    }

    @Test
    fun aggregateDeduplicatesByUrlAndKeepsRichestContent() {
        val run1 = DeepSearchQueryResult(
            query = "q1", ok = true,
            sources = listOf(
                src("https://a.com/x?utm_source=1", "A短", "短摘要", "短正文"),
                src("https://b.com/only", "仅一次", "B摘要"),
            ),
        )
        val run2 = DeepSearchQueryResult(
            query = "q2", ok = true,
            sources = listOf(
                src("https://www.a.com/x#top", "A完整", "更长的摘要内容", "很长的正文内容".repeat(10)),
            ),
        )
        val run3 = DeepSearchQueryResult(query = "q3", ok = false, sources = emptyList(), message = "429")
        val out = DeepSearch.aggregateSources(listOf(run1, run2, run3))
        assertEquals(2, out.size)
        // 同一 URL 被两组命中且内容更丰富：排到第一，标题/正文取更丰富版本
        assertEquals("https://www.a.com/x#top", out[0].url)
        assertEquals("A完整", out[0].title)
        assertTrue(out[0].content.length > 20)
        // 重新编号 1..N
        assertEquals(listOf(1, 2), out.map { it.index })
        assertEquals("仅一次", out[1].title)
    }

    @Test
    fun buildDeepResearchContextIncludesQueriesLinksAndCitationRules() {
        val sources = listOf(
            src("https://a.com/1", "来源一", "摘要一").copy(index = 1),
            src("https://b.com/2", "来源二", "摘要二").copy(index = 2),
        )
        val ctx = DeepSearch.buildDeepResearchContext(
            queries = listOf("主查询", "角度查询"),
            sources = sources,
            failedQueries = listOf("失败查询"),
        )
        assertTrue(ctx.contains("深研模式"))
        assertTrue(ctx.contains("主查询") && ctx.contains("角度查询"))
        assertTrue(ctx.contains("1 组检索失败"))
        assertTrue(ctx.contains("[1] 来源一") && ctx.contains("原文链接：https://a.com/1"))
        assertTrue(ctx.contains("[2] 来源二") && ctx.contains("原文链接：https://b.com/2"))
        assertTrue(ctx.contains("[n]") && ctx.contains("[n](原文链接)"))
    }

    @Test
    fun searchQueryStripsInterrogativeAndRecencySuffixes() {
        // 必应对「主题词 + 时效词」会泛化降级（实测「上海人工智能最新进展」返回政府/百科/旅游页），
        // 检索词应剥离句尾时效词，保留核心主题
        val q = SearchQuery.toKeywordQuery("上海人工智能最新进展")
        assertTrue(q.contains("上海"))
        assertTrue(q.contains("人工智能"))
        assertFalse(q.contains("最新"))
        assertFalse(q.contains("进展"))
        // 疑问句式前后缀应被剥离
        assertEquals("上海人工智能", SearchQuery.toKeywordQuery("请问上海人工智能是什么"))
        assertEquals("上海人工智能", SearchQuery.toKeywordQuery("帮我看看上海人工智能"))
        // 叠加时效词循环剥离：最新动态/进展
        assertEquals("上海人工智能", SearchQuery.toKeywordQuery("上海人工智能最新动态"))
        // 中英文边界切分
        assertEquals("Qwen3 模型", SearchQuery.toKeywordQuery("Qwen3模型"))
        // 空白与退化保护
        assertEquals("", SearchQuery.toKeywordQuery("   "))
        // 整句就是时效词时无法剥离，原样返回
        assertEquals("最新进展", SearchQuery.toKeywordQuery("最新进展"))
    }

    @Test
    fun diversifySourcesCapsPerSiteAndTotalPreservingOrder() {
        // 复现真实场景：9 条同站点（实验室官网）+ 多站点混合，聚合后需要按站点配额裁剪
        val raw = buildList {
            repeat(9) { i -> add(src("https://www.shlab.org.cn/p$i", "实验室页面$i")) }
            add(src("https://www.shanghai.gov.cn/a", "上海政策A"))
            add(src("https://www.shanghai.gov.cn/b", "上海政策B"))
            add(src("https://www.shanghai.gov.cn/c", "上海政策C"))
            add(src("https://news.cn/x", "新华网报道"))
            add(src("https://zhihu.com/q/1", "知乎讨论"))
            add(src("https://tripadvisor.com/t", "旅游攻略"))
        }
        val picked = DeepSearch.diversifySources(raw, maxTotal = 6, maxPerSite = 2)
        assertEquals(6, picked.size)
        // 重新编号为 1..N
        assertEquals((1..6).toList(), picked.map { it.index })
        // 每个站点最多 2 条
        assertTrue(picked.count { it.url.contains("shlab.org.cn") } <= 2)
        assertTrue(picked.count { it.url.contains("shanghai.gov.cn") } <= 2)
        // 保持原排序：第一条仍是原第一条
        assertEquals("https://www.shlab.org.cn/p0", picked.first().url)
        // 不足上限的输入原样保留并重编号
        val few = DeepSearch.diversifySources(listOf(src("https://a.com/1", "A")), maxTotal = 5)
        assertEquals(1, few.size)
        assertEquals(1, few.first().index)
        assertTrue(DeepSearch.diversifySources(emptyList(), maxTotal = 5).isEmpty())
        assertTrue(DeepSearch.diversifySources(raw, maxTotal = 0).isEmpty())
    }

    @Test
    fun settingsDeepResearchFlagRoundTrips() {
        assertFalse(AppSettings().searchDeep)
        val on = AppSettings().copy(searchDeep = true)
        val parsed = AppSettings.fromJson(JSONObject(on.toJson().toString()))
        assertTrue(parsed.searchDeep)
        assertFalse(AppSettings.fromJson(JSONObject("{}")).searchDeep)
    }
}
