package com.example.agentpad.data

import org.json.JSONObject
import org.json.JSONTokener
import java.net.URI

/**
 * 「百度 WebView」搜索结果解析与清洗（纯逻辑，便于单元测试）：
 * - 解码 evaluateJavascript 返回的 JSON（可能被再编码成字符串字面量）；
 * - 过滤广告（`baidu.php` 商业推广卡片）与百度站内卡片（视频大全 / 相关搜索等）；
 * - 百度自然结果都是 `www.baidu.com/link?url=…` 跳转链接：统一升级为 HTTPS（App 禁明文 HTTP），
 *   并按跳转 token 去重（百度的文库 / 报告聚合卡片会多个标题共用一个 token）；
 * - 解析页面是否处于百度安全验证（验证码）状态。
 */
object BaiduWebViewParser {
    data class RawItem(val title: String, val url: String, val snippet: String)
    data class ExtractResult(val captcha: Boolean, val items: List<RawItem>)
    /** [count] 为结果节点数量（h3 + 结果容器），用于判断页面渲染是否已稳定。 */
    data class PageState(val ready: Boolean, val captcha: Boolean, val title: String = "", val href: String = "", val count: Int = 0)

    /** 解析就绪轮询脚本的返回值：`{ready, captcha, h3, res, title, href}`。 */
    fun parseState(rawJsValue: String?): PageState {
        val json = decodeJsString(rawJsValue) ?: return PageState(false, false)
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return PageState(false, false)
        return PageState(
            ready = obj.optBoolean("ready", false),
            captcha = obj.optBoolean("captcha", false),
            title = obj.optString("title"),
            href = obj.optString("href"),
            count = obj.optInt("h3", 0) + obj.optInt("res", 0),
        )
    }

    /** 解析提取脚本的返回值：`{captcha: bool, items: [{title, href, snip}]}`。 */
    fun parseExtract(rawJsValue: String?, limit: Int): ExtractResult {
        val json = decodeJsString(rawJsValue) ?: return ExtractResult(false, emptyList())
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return ExtractResult(false, emptyList())
        val captcha = obj.optBoolean("captcha", false)
        val arr = obj.optJSONArray("items") ?: return ExtractResult(captcha, emptyList())
        val out = ArrayList<RawItem>()
        val seenKeys = HashSet<String>()
        for (i in 0 until arr.length()) {
            if (out.size >= limit) break
            val o = arr.optJSONObject(i) ?: continue
            val url = normalizeHref(o.optString("href")) ?: continue
            val dedupKey = redirectToken(url)?.let { "t:$it" } ?: "u:$url"
            if (!seenKeys.add(dedupKey)) continue
            val title = o.optString("title").trim().take(120).ifBlank { url }
            val snippet = o.optString("snip").replace(Regex("\\s+"), " ").trim().take(420)
            out.add(RawItem(title, url, snippet))
        }
        return ExtractResult(captcha, out)
    }

    /** 解码 evaluateJavascript 返回值：兼容 JSON 字符串字面量（含转义）与直接 JSON 对象文本。 */
    fun decodeJsString(value: String?): String? {
        val v = value?.trim().orEmpty()
        if (v.isEmpty() || v == "null") return null
        if (v.startsWith("{")) return v
        return runCatching {
            val decoded = JSONTokener(v).nextValue()
            if (decoded is String) decoded else null
        }.getOrNull()
    }

    /**
     * 规范化百度结果链接：只接受 http/https；剔除广告（baidu.php）与百度站内聚合卡片；
     * 自然结果跳转链接 `http://www.baidu.com/link?url=…` 升级成 HTTPS 并保留原样。
     */
    fun normalizeHref(raw: String): String? {
        var s = raw.trim()
        if (s.startsWith("//")) s = "https:$s"
        if (!s.startsWith("http://") && !s.startsWith("https://")) return null
        val uri = runCatching { URI(s) }.getOrNull() ?: return null
        val host = uri.host.orEmpty().lowercase()
        val path = uri.path.orEmpty()
        if (host.endsWith("baidu.com")) {
            if (path.contains("baidu.php")) return null // 商业推广 / 广告
            if (path.startsWith("/link")) {
                if (uri.query.isNullOrBlank()) return null
                return if (s.startsWith("http://")) "https://" + s.removePrefix("http://") else s
            }
            // 百度自家站内卡片（视频大全 / 相关搜索 / 贴吧卡片 / 阿拉丁等）；保留百科 / 知道 / 文库 / 百家号等自然结果
            if (host == "www.baidu.com" || host == "baidu.com" || host == "m.baidu.com" || host == "wap.baidu.com") return null
        }
        return s
    }

    /** 百度自然结果跳转链接 `www.baidu.com/link?url=TOKEN` 的 token，用作去重键；其它链接返回 null。 */
    fun redirectToken(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (!uri.host.orEmpty().lowercase().endsWith("baidu.com")) return null
        if (uri.path.orEmpty() != "/link") return null
        val query = uri.rawQuery ?: return null
        return query.split('&').firstOrNull { it.startsWith("url=") }
            ?.substringAfter("url=")?.takeIf { it.isNotBlank() }
    }
}
