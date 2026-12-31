package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 百度千帆「百度搜索」响应解析、query 截断与错误提示测试。 */
class BaiduQianfanParseTest {

    private val client = WebSearchClient()

    @Test
    fun parsesWebReferencesAndSkipsNonWebOrAladdinItems() {
        val body = """
            {
              "request_id": "req-1",
              "references": [
                {
                  "id": 1, "type": "web",
                  "title": "上海市促进人工智能产业发展条例",
                  "url": "https://www.shanghai.gov.cn/nw12344/20220922/abc.html",
                  "website": "上海市人民政府",
                  "snippet": "  上海市人大常委会表决通过《上海市促进人工智能产业发展条例》。  ",
                  "content": "更长的原文片段",
                  "date": "2025-09-11 09:30:00"
                },
                {
                  "id": 2, "type": "image",
                  "title": "示意图", "url": "https://img.example.com/1.jpg"
                },
                {
                  "id": 3, "type": "web", "is_aladdin": true,
                  "title": "阿拉丁卡片", "url": "https://www.baidu.com/aladdin"
                },
                {
                  "id": 4, "type": "web",
                  "title": "无摘要但有原文",
                  "url": "https://www.example.org/policy",
                  "website": "",
                  "content": "  原文片段内容  ",
                  "date": ""
                },
                { "id": 5, "type": "web", "title": "缺少链接", "url": "" }
              ]
            }
        """.trimIndent()

        val res = client.parseBaiduQianfanResults(body, count = 5)
        assertTrue(res.ok)
        assertEquals(2, res.sources.size)

        val first = res.sources[0]
        assertEquals("上海市促进人工智能产业发展条例", first.title)
        assertEquals("https://www.shanghai.gov.cn/nw12344/20220922/abc.html", first.url)
        assertEquals("上海市人民政府", first.site)
        assertTrue(first.snippet.startsWith("上海市人大常委会"))
        assertEquals("2025-09-11 09:30", first.publishedAt)

        val second = res.sources[1]
        assertEquals("无摘要但有原文", second.title)
        // website 为空时从 URL 提取站点
        assertEquals("example.org", second.site)
        assertEquals("原文片段内容", second.snippet)
        assertEquals("", second.publishedAt)
    }

    @Test
    fun respectsRequestedCount() {
        val refs = (1..8).joinToString(",") {
            """{"id":$it,"type":"web","title":"结果$it","url":"https://example.com/$it","snippet":"摘要"}"""
        }
        val res = client.parseBaiduQianfanResults("""{"references":[$refs]}""", count = 3)
        assertTrue(res.ok)
        assertEquals(3, res.sources.size)
        assertEquals("结果1", res.sources.first().title)
    }

    @Test
    fun emptyReferencesIsOkWithEmptySourcesAndMessage() {
        val res = client.parseBaiduQianfanResults("""{"request_id":"r","references":[]}""", count = 5)
        assertTrue(res.ok)
        assertTrue(res.sources.isEmpty())
        assertTrue(res.message.contains("未返回网页结果"))
    }

    @Test
    fun businessErrorCodeInBodyBecomesFriendlyMessage() {
        val quota = client.parseBaiduQianfanResults(
            """{"code":"QUOTA_USER_DAILY_FREE","message":"Daily free quota per user for Web Search exceeded"}""",
            count = 5,
        )
        assertFalse(quota.ok)
        assertTrue(quota.message.contains("今日免费额度已用完"))
        assertTrue(quota.message.contains("50"))

        val qps = client.parseBaiduQianfanResults("""{"code":"RATE_LIMIT_SEARCH_QPS","message":"qps"}""", count = 5)
        assertFalse(qps.ok)
        assertTrue(qps.message.contains("频繁"))
    }

    @Test
    fun httpErrorsMapToActionableMessages() {
        val badKey = client.baiduHttpErrorMessage(
            401,
            """{"code":216003,"message":"[Code: InvalidHTTPAuthHeader; Message: Fail to parse apikey authorization]"}""",
        )
        assertTrue(badKey.contains("API Key 无效"))

        val quota = client.baiduHttpErrorMessage(429, """{"code":"QUOTA_USER_DAILY_FREE","message":"exceeded"}""")
        assertTrue(quota.contains("今日免费额度已用完"))

        val rate = client.baiduHttpErrorMessage(429, """{"code":"RATE_LIMIT_SEARCH_QPS","message":"qps"}""")
        assertTrue(rate.contains("频繁"))

        val unknown = client.baiduHttpErrorMessage(502, "Bad Gateway")
        assertTrue(unknown.contains("HTTP 502"))
    }

    @Test
    fun queryIsCompressedAndTruncatedByApiLengthLimit() {
        // 短检索词保持原样（仅压缩空白）
        assertEquals("上海 人工智能 政策", client.baiduQueryFor("  上海   人工智能\t政策  "))

        // 接口限制 72 字符单位：一个汉字算 2 → 最多 36 个汉字
        val longCn = "一".repeat(50)
        val cut = client.baiduQueryFor(longCn)
        assertEquals(36, cut.length)

        // ASCII 字符算 1 → 72 个字母
        val longEn = "a".repeat(100)
        assertEquals(72, client.baiduQueryFor(longEn).length)

        // 中英混合按权重累计到 72 为止：6 个汉字占 12，余 60 给英文字母
        val mixed = "上海人工智能" + "a".repeat(80)
        val mixedOut = client.baiduQueryFor(mixed)
        assertEquals(66, mixedOut.length)
        assertTrue(mixedOut.startsWith("上海人工智能"))
        assertEquals("上海人工智能" + "a".repeat(60), mixedOut)
    }
}
