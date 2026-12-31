package com.example.agentpad.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** 百度 WebView 结果解析与清洗：广告/站内卡片过滤、跳转 token 去重、验证码识别、相对时间前缀。 */
class BaiduWebViewParserTest {

    private fun quoted(json: String): String = JSONObject.quote(json)

    @Test
    fun parsesAndFiltersAdsCardsAndDuplicateRedirects() {
        val items = JSONArray()
        items.put(JSONObject().put("title", "人工智能_上海市人民政府").put("href", "http://www.baidu.com/link?url=TOKEN_A").put("snip", "  上海市人民政府  政策 "))
        items.put(JSONObject().put("title", "重复跳转卡片").put("href", "https://www.baidu.com/link?url=TOKEN_A").put("snip", "same token"))
        items.put(JSONObject().put("title", "商业广告").put("href", "https://www.baidu.com/baidu.php?url=AD123").put("snip", "广告"))
        items.put(JSONObject().put("title", "视频大全卡片").put("href", "https://www.baidu.com/sf/vsearch?pd=video").put("snip", "video"))
        items.put(JSONObject().put("title", "上海人工智能实验室").put("href", "https://www.shlab.org.cn/").put("snip", "实验室官网"))
        items.put(JSONObject().put("title", "百度百科词条").put("href", "https://baike.baidu.com/item/上海/1").put("snip", "百科"))
        items.put(JSONObject().put("title", "空链接").put("href", "").put("snip", "x"))
        items.put(JSONObject().put("title", "脚本链接").put("href", "javascript:void(0)").put("snip", "x"))

        val payload = JSONObject().put("captcha", false).put("items", items).toString()
        // evaluateJavascript 返回的是被 JSON 再编码的字符串字面量
        val res = BaiduWebViewParser.parseExtract(quoted(payload), 10)
        assertFalse(res.captcha)
        assertEquals(3, res.items.size)

        val first = res.items[0]
        assertEquals("人工智能_上海市人民政府", first.title)
        assertEquals("https://www.baidu.com/link?url=TOKEN_A", first.url)
        assertEquals("上海市人民政府 政策", first.snippet)

        assertEquals("上海人工智能实验室", res.items[1].title)
        assertEquals("https://www.shlab.org.cn/", res.items[1].url)
        assertEquals("百度百科词条", res.items[2].title)
        assertTrue(res.items[2].url.startsWith("https://baike.baidu.com/"))
    }

    @Test
    fun respectsLimitAndHandlesMalformedJsValues() {
        val items = JSONArray()
        for (i in 1..8) items.put(JSONObject().put("title", "结果$i").put("href", "https://www.baidu.com/link?url=T$i").put("snip", "s"))
        val payload = JSONObject().put("captcha", false).put("items", items).toString()
        assertEquals(3, BaiduWebViewParser.parseExtract(quoted(payload), 3).items.size)
        // 直接 JSON 对象文本也可解析
        assertEquals(8, BaiduWebViewParser.parseExtract(payload, 20).items.size)
        // null / 非 JSON 不崩溃
        assertEquals(0, BaiduWebViewParser.parseExtract(null, 5).items.size)
        assertEquals(0, BaiduWebViewParser.parseExtract("null", 5).items.size)
        assertEquals(0, BaiduWebViewParser.parseExtract(quoted("not json"), 5).items.size)
    }

    @Test
    fun detectsCaptchaFlagInExtractAndState() {
        val extract = JSONObject().put("captcha", true).put("items", JSONArray()).toString()
        assertTrue(BaiduWebViewParser.parseExtract(quoted(extract), 5).captcha)
        assertTrue(BaiduWebViewParser.parseState(quoted(JSONObject().put("ready", false).put("captcha", true).toString())).captcha)
        val ready = BaiduWebViewParser.parseState(
            quoted(JSONObject().put("ready", true).put("captcha", false).put("title", "上海人工智能政策_百度搜索").toString()),
        )
        assertTrue(ready.ready)
        assertFalse(ready.captcha)
        assertEquals("上海人工智能政策_百度搜索", ready.title)
    }

    @Test
    fun pageStateExposesResultCountForStabilityCheck() {
        // 就绪轮询脚本返回 h3/res 数量，用于「条数稳定即提取」替代固定等待 1s
        val raw = JSONObject().put("ready", true).put("captcha", false).put("h3", 8).put("res", 10).toString()
        val st = BaiduWebViewParser.parseState(quoted(raw))
        assertTrue(st.ready)
        assertEquals(18, st.count)
        // 旧载荷/缺字段时 count 归零，不抛异常
        assertEquals(0, BaiduWebViewParser.parseState(quoted(JSONObject().put("ready", false).toString())).count)
    }

    @Test
    fun normalizesHrefsAndExtractsRedirectTokens() {
        assertEquals(
            "https://www.baidu.com/link?url=abc",
            BaiduWebViewParser.normalizeHref("//www.baidu.com/link?url=abc"),
        )
        assertEquals(
            "https://www.baidu.com/link?url=abc",
            BaiduWebViewParser.normalizeHref("http://www.baidu.com/link?url=abc"),
        )
        assertNull(BaiduWebViewParser.normalizeHref("https://www.baidu.com/baidu.php?url=x"))
        assertNull(BaiduWebViewParser.normalizeHref("https://www.baidu.com/s?wd=video"))
        assertNull(BaiduWebViewParser.normalizeHref("https://www.baidu.com/link"))
        assertNull(BaiduWebViewParser.normalizeHref("/relative/path"))
        assertEquals("https://zhuanlan.zhihu.com/p/1", BaiduWebViewParser.normalizeHref("https://zhuanlan.zhihu.com/p/1"))
        assertEquals("https://www.shlab.org.cn/", BaiduWebViewParser.normalizeHref("https://www.shlab.org.cn/"))

        assertEquals("TOKEN_A", BaiduWebViewParser.redirectToken("https://www.baidu.com/link?url=TOKEN_A"))
        assertEquals("T1", BaiduWebViewParser.redirectToken("https://www.baidu.com/link?foo=1&url=T1&bar=2"))
        assertNull(BaiduWebViewParser.redirectToken("https://www.shlab.org.cn/"))
        assertNull(BaiduWebViewParser.redirectToken("https://www.baidu.com/s?wd=x"))
    }

    @Test
    fun parsesBaiduRelativeDatePrefixes() {
        val client = WebSearchClient()
        val now = LocalDateTime.of(2026, 12, 29, 12, 0)
        assertEquals("2026-12-29" to "快讯内容", client.splitBingDatePrefix("5小时前 · 快讯内容", now))
        assertEquals("2026-12-25" to "政策发布", client.splitBingDatePrefix("4天前 - 政策发布", now))
        assertEquals("2026-12-29" to "今日要闻", client.splitBingDatePrefix("3 分钟前 今日要闻", now))
        // 只有「之前」写法继续兼容
        assertEquals("2026-12-26" to "快讯", client.splitBingDatePrefix("3 天之前 - 快讯", now))
    }
}
