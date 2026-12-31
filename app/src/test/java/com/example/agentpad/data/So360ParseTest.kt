package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** 360 搜索（so.com）结果页解析测试：真实结构为 `li.res-list` + `h3.res-title > a` + `p.res-desc`。 */
class So360ParseTest {

    private val client = WebSearchClient()

    private val html = """
        <ul class="result">
          <li class="res-list" data-result-type="ad">
            <h3 class="res-title"><a href="https://www.so.com/link?m=ad">某广告条目</a></h3>
            <p class="res-desc">广告内容</p>
          </li>
          <li class="res-list" data-result-type="normal">
            <h3 class="res-title " > <a href="https://ai.so.com/search?search=abc" rel="noopener">八张图看懂<em>上海</em>人工智能产业<em>发展现状</em></a></h3>
            <p class="res-desc"><span data-result-summary>以下是基于搜索结果整理的上海人工智能产业要点。</span></p>
            <p class="g-linkinfo"><cite><a href="https://www.so.com/link?m=ai" class="g-linkinfo-a">ai.so.com</a></cite></p>
          </li>
          <li class="res-list" data-result-type="normal" data-result-pos="4">
            <h3 class="res-title " > <a href="https://www.so.com/link?m=w1g" data-mdurl="https://m.chinairn.com/hyzx/20250911/154904691.shtml" rel="noopener"><em>上海AI</em>+制造行业<em>现状</em>与<em>发展</em>趋势分析--手机中研网</a></h3>
            <p class="res-desc"><span class="gray g-c-gray">2025年9月11日&nbsp;-&nbsp;</span><span data-result-summary><em>上海AI</em>+制造行业<em>现状</em>与<em>发展</em>趋势分析当特斯拉<em>上海</em>超级工厂的机械臂以毫米级精度完成组装。</span></p>
            <p class="g-linkinfo"><cite><a href="https://www.so.com/link?m=bCQ" class="g-linkinfo-a" rel="noopener">m.chinairn.com</a></cite></p>
          </li>
          <li class="res-list" data-result-type="normal">
            <h3 class="res-title "><a href="https://www.shanghai.gov.cn/yshqrgzn/">人工智能_上海市人民政府</a></h3>
            <p class="res-desc"><span data-result-summary>上海市人工智能产业相关政策与解读。</span></p>
            <p class="g-linkinfo"><cite><a href="https://www.so.com/link?m=gov">www.shanghai.gov.cn</a></cite></p>
          </li>
          <li class="res-list" data-result-type="normal">
            <h3 class="res-title "><a href="https://www.so.com/link?m=dup" data-mdurl="https://m.chinairn.com/hyzx/20250911/154904691.shtml" rel="noopener">上海AI+制造行业现状重复条目</a></h3>
            <p class="res-desc">重复链接应被去重</p>
          </li>
        </ul>
    """.trimIndent()

    @Test
    fun parsesRealSo360StructureAndSkipsAdsAndInternalLinks() {
        val out = client.parseSo360Results(html, count = 10)
        assertEquals(2, out.size)
        // 广告条目与 360 自家 AI 聚合页（ai.so.com/search）都不应作为来源
        assertTrue(out.none { it.title.contains("广告") })
        assertTrue(out.none { it.url.contains("ai.so.com") })

        val first = out[0]
        assertEquals("https://m.chinairn.com/hyzx/20250911/154904691.shtml", first.url)
        // <em> 高亮标签去掉后中文标题不应被插入空格
        assertTrue(first.title.contains("上海AI+制造行业现状与发展趋势分析"))
        assertEquals("2025-09-11", first.publishedAt)
        assertFalse("日期前缀不应留在摘要里", first.snippet.startsWith("2025年"))
        assertTrue(first.snippet.contains("制造行业"))
        // siteOf 会去掉 m. / www. 前缀
        assertEquals("chinairn.com", first.site)

        val second = out[1]
        assertEquals("https://www.shanghai.gov.cn/yshqrgzn/", second.url)
        assertEquals("", second.publishedAt)
        assertEquals("shanghai.gov.cn", second.site)
    }

    @Test
    fun respectsCountLimit() {
        val limited = client.parseSo360Results(html, count = 1)
        assertEquals(1, limited.size)
        assertEquals("https://m.chinairn.com/hyzx/20250911/154904691.shtml", limited[0].url)
    }

    @Test
    fun datePrefixWithDashSeparatorIsParsed() {
        val now = LocalDateTime.of(2026, 12, 29, 8, 0)
        assertEquals(
            "2025-09-11" to "上海AI+制造行业现状与发展趋势分析",
            client.splitBingDatePrefix("2025年9月11日 - 上海AI+制造行业现状与发展趋势分析", now),
        )
        assertEquals("2026-12-26" to "快讯内容", client.splitBingDatePrefix("3 天之前 - 快讯内容", now))
    }

    @Test
    fun searchSo360ReturnsEmptyWhenPageHasNoResults() {
        assertTrue(client.parseSo360Results("<html><body>暂无结果</body></html>", count = 5).isEmpty())
    }
}
