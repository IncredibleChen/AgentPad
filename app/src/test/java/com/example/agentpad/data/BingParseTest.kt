package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 必应结果页解析测试。
 * 真实必应页面（桌面与移动）的结果链接都由 <a class="tilk"> 承载、标题在 <h2> 内；
 * 早期版本的 <h2><a>标题</a></h2> 结构作为兜底分支保留。
 */
class BingParseTest {

    private val client = WebSearchClient()

    @Test
    fun parsesRealBingStructureWithTilkLink() {
        // 模拟真实必应桌面端结果：tilk 链接 + h2 标题（含 strong 高亮）+ 摘要 + cite
        val html = """
            <ol>
              <li class="b_algo">
                <div class="b_tpcn"><a class="tilk" aria-label="shlab.org.cn" tabindex="-1" href="https://www.shlab.org.cn/" h="ID=SERP,5106.1"><div class="tpic"></div></a></div>
                <div class="b_title"><h2>首页 - <strong>上海人工智能</strong>实验室</h2></div>
                <div class="b_caption"><p class="b_lineclamp3" data-rslinkclamp-iid="">本次论坛以“智启新篇，共赴前沿”为主题，聚焦通用人工智能与科学智能的最新演进方向。</p></div>
                <div class="b_tpcn"><cite>www.shlab.org.cn</cite></div>
              </li>
              <li class="b_algo b_ad">
                <div class="b_tpcn"><a class="tilk" href="https://ads.example.com/">广告</a></div>
                <h2>某广告</h2>
              </li>
            </ol>
        """.trimIndent()
        val out = client.parseBingResults(html, count = 5)
        assertEquals(1, out.size)
        assertEquals("https://www.shlab.org.cn/", out[0].url)
        // h2 内含 <strong> 高亮，stripTags 后词间可能留空格，去空格后再断言
        assertTrue(out[0].title.replace(" ", "").contains("上海人工智能实验室"))
        assertTrue(out[0].snippet.contains("通用人工智能"))
    }

    @Test
    fun parsesMobileStructureWithoutCite() {
        val html = """
            <ol>
              <li class="b_algo">
                <div class="b_tpcn"><a class="tilk" aria-label="shanghai.gov.cn" href="https://www.shanghai.gov.cn/yshqrgzn/index.html" tabindex="-1">shanghai.gov.cn</a></div>
                <div class="b_title"><h2><strong>人工智能</strong>_<strong>上海</strong>市人民政府</h2></div>
                <div class="b_caption"><p class="b_lineclamp3">上海市人力资源和社会保障局关于印发《上海市支持人工智能赋能人力资源服务业转型升级的若干措施》的通知。</p></div>
              </li>
            </ol>
        """.trimIndent()
        val out = client.parseBingResults(html, count = 5)
        assertEquals(1, out.size)
        assertEquals("https://www.shanghai.gov.cn/yshqrgzn/index.html", out[0].url)
        assertTrue(out[0].title.contains("人工智能"))
        assertTrue(out[0].snippet.contains("人力资源"))
    }

    @Test
    fun parsesLegacyH2AnchorStructure() {
        // 兜底分支：早期 <h2><a>标题</a></h2> 结构（无 tilk）
        val html = """
            <ol>
              <li class="b_algo"><h2><a href="https://legacy.example.com/page">旧结构标题</a></h2></li>
            </ol>
        """.trimIndent()
        val out = client.parseBingResults(html, count = 5)
        assertEquals(1, out.size)
        assertEquals("https://legacy.example.com/page", out[0].url)
        assertEquals("旧结构标题", out[0].title)
    }

    @Test
    fun publishedAtComesFromBingDatePrefixNotBodyText() {
        // 实测摘要形如「5 天之前 · 市教育考试院介绍，考试将于2026年12月19日举行」：
        // 原始发布时间是「5 天之前」，正文里的考试日期不能被当成发布时间
        val html = """
            <ol>
              <li class="b_algo">
                <div class="b_tpcn"><a class="tilk" href="https://www.shanghai.gov.cn/" h="ID=SERP,5128.1">shanghai.gov.cn</a></div>
                <h2><a href="https://www.shanghai.gov.cn/">上海市人民政府</a></h2>
                <div class="b_caption"><p class="b_lineclamp2">5 天之前&ensp;&#0183;&ensp;市教育考试院介绍，考试将于2030年1月2日举行。</p></div>
              </li>
            </ol>
        """.trimIndent()
        val out = client.parseBingResults(html, count = 5)
        assertEquals(1, out.size)
        assertEquals(java.time.LocalDate.now().minusDays(5).toString(), out[0].publishedAt)
        assertTrue(out[0].snippet.startsWith("市教育考试院介绍"))
        assertTrue(!out[0].snippet.contains("天之前"))
    }

    @Test
    fun deduplicatesAndRespectsCount() {
        val block = { url: String, title: String ->
            """<li class="b_algo"><div class="b_tpcn"><a class="tilk" href="$url">site</a></div><h2>$title</h2></li>"""
        }
        val html = "<ol>" +
            block("https://a.com/x", "A") +
            block("https://a.com/x#frag", "A重复") +
            block("https://b.com/y", "B") +
            "</ol>"
        val out = client.parseBingResults(html, count = 5)
        assertEquals(2, out.size)
        val limited = client.parseBingResults(html, count = 1)
        assertEquals(1, limited.size)
    }
}