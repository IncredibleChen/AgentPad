package com.example.agentpad.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

data class WebSearchResponse(
    val ok: Boolean,
    val sources: List<SearchSource> = emptyList(),
    val message: String = "",
    val latencyMs: Long = 0,
)

data class SearchTestReport(
    val ok: Boolean,
    val summary: String,
    val detail: String = "",
    val latencyMs: Long = 0,
)

/**
 * 面向 AI 的联网检索客户端（类似博查 / Tavily）：
 * - 检索：按所选服务发起 Web 搜索，统一归一化为 [SearchSource]（标题 / 链接 / 站点 / 时间 / 摘要）；
 * - 正文提取：可选对前 2 条结果抓取网页并抽取可读正文节选（类似 Tavily 的正文内容，无需额外 Key）；
 * - 所有网络调用运行在 IO 线程，异常统一转换为中文提示。
 */
class WebSearchClient {
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(35, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val pageHttp: OkHttpClient = http.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(14, TimeUnit.SECONDS)
        .build()

    private fun humanError(e: Exception): String = when (e) {
        is UnknownHostException -> "无法解析搜索服务域名，请检查网络、代理或接口地址"
        is SSLException -> "TLS/证书校验失败，请检查网络代理设置"
        is SocketTimeoutException -> "搜索请求超时，请检查网络或稍后重试"
        else -> e.message?.takeIf { it.isNotBlank() } ?: "网络请求异常"
    }

    suspend fun search(
        provider: SearchProvider,
        apiKey: String,
        query: String,
        count: Int = 5,
        extract: Boolean = true,
    ): WebSearchResponse = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isBlank()) return@withContext WebSearchResponse(false, message = "检索词为空")
        val key = apiKey.trim()
        if (key.isBlank()) {
            return@withContext WebSearchResponse(false, message = "未填写 ${provider.label} 的搜索 API Key")
        }
        val started = System.currentTimeMillis()
        val n = count.coerceIn(1, 10)
        val raw = try {
            when (provider) {
                SearchProvider.BOCHA -> searchBocha(key, q, n)
                SearchProvider.TAVILY -> searchTavily(key, q, n)
            }
        } catch (e: Exception) {
            return@withContext WebSearchResponse(false, message = humanError(e), latencyMs = System.currentTimeMillis() - started)
        }
        if (!raw.ok) return@withContext raw.copy(latencyMs = System.currentTimeMillis() - started)

        var sources = raw.sources
        if (extract && sources.isNotEmpty()) {
            // 只对排名前 2 的结果抓取正文，控制延迟与流量
            sources = coroutineScope {
                sources.mapIndexed { i, src ->
                    async {
                        if (i < MAX_EXTRACT_PAGES) {
                            val body = runCatching { extractPage(src.url) }.getOrNull().orEmpty()
                            if (body.length > src.snippet.length + 40) src.copy(content = body) else src
                        } else {
                            src
                        }
                    }
                }.awaitAll()
            }
        }
        val indexed = sources.mapIndexed { i, s -> s.copy(index = i + 1) }
        WebSearchResponse(true, sources = indexed, latencyMs = System.currentTimeMillis() - started)
    }

    // ---------- 博查 Bocha ----------

    private fun searchBocha(key: String, query: String, count: Int): WebSearchResponse {
        val payload = JSONObject().apply {
            put("query", query)
            put("summary", true)
            put("count", count)
            put("freshness", "noLimit")
        }
        val request = Request.Builder()
            .url(BOCHA_ENDPOINT)
            .header("Authorization", "Bearer $key")
            .post(payload.toString().toRequestBody(jsonType))
            .build()
        http.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (resp.code !in 200..299) return WebSearchResponse(false, message = httpMessage("博查", resp.code, text))
            val obj = JSONObject(text)
            val code = obj.optInt("code", 200)
            if (code != 200) {
                val msg = obj.optString("msg").ifBlank { obj.optString("message") }.ifBlank { "博查返回错误码 $code" }
                return WebSearchResponse(false, message = msg)
            }
            val arr = obj.optJSONObject("data")?.optJSONObject("webPages")?.optJSONArray("value")
            val out = mutableListOf<SearchSource>()
            if (arr != null) {
                for (i in 0 until minOf(arr.length(), count)) {
                    val o = arr.optJSONObject(i) ?: continue
                    val url = o.optString("url").trim()
                    if (url.isBlank()) continue
                    val summary = o.optString("summary").trim()
                    val snippet = o.optString("snippet").trim()
                    val date = o.optString("datePublished").ifBlank { o.optString("dateLastCrawled") }
                    out.add(
                        SearchSource(
                            title = o.optString("name").trim().ifBlank { url }.take(120),
                            url = url,
                            site = o.optString("siteName").trim().ifBlank { siteOf(url) },
                            snippet = (summary.ifBlank { snippet }).replace(Regex("\\s+"), " ").take(420),
                            publishedAt = normalizeDate(date),
                        )
                    )
                }
            }
            return WebSearchResponse(true, sources = out, message = if (out.isEmpty()) "搜索未返回网页结果" else "")
        }
    }

    // ---------- Tavily ----------

    private fun searchTavily(key: String, query: String, count: Int): WebSearchResponse {
        val payload = JSONObject().apply {
            put("query", query)
            put("search_depth", "basic")
            put("max_results", count)
            put("include_answer", false)
            put("include_raw_content", false)
        }
        val request = Request.Builder()
            .url(TAVILY_ENDPOINT)
            .header("Authorization", "Bearer $key")
            .post(payload.toString().toRequestBody(jsonType))
            .build()
        http.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (resp.code !in 200..299) return WebSearchResponse(false, message = httpMessage("Tavily", resp.code, text))
            val obj = JSONObject(text)
            val arr = obj.optJSONArray("results")
            val out = mutableListOf<SearchSource>()
            if (arr != null) {
                for (i in 0 until minOf(arr.length(), count)) {
                    val o = arr.optJSONObject(i) ?: continue
                    val url = o.optString("url").trim()
                    if (url.isBlank()) continue
                    out.add(
                        SearchSource(
                            title = o.optString("title").trim().ifBlank { url }.take(120),
                            url = url,
                            site = siteOf(url),
                            snippet = o.optString("content").replace(Regex("\\s+"), " ").trim().take(420),
                            publishedAt = normalizeDate(o.optString("published_date")),
                        )
                    )
                }
            }
            return WebSearchResponse(true, sources = out, message = if (out.isEmpty()) "搜索未返回网页结果" else "")
        }
    }

    // ---------- 错误信息 ----------

    private fun httpMessage(name: String, code: Int, body: String): String {
        val detail = runCatching {
            val o = JSONObject(body)
            listOf("error", "message", "msg", "detail").firstNotNullOfOrNull { k ->
                o.optString(k).takeIf { it.isNotBlank() }
            }
        }.getOrNull() ?: body.trim().take(120)
        return when {
            code == 401 || code == 403 -> "$name 搜索 API Key 无效或无权限（HTTP $code）"
            code == 429 -> "$name 搜索额度或频率受限（HTTP 429），请稍后重试"
            code == 400 -> "$name 拒绝了请求（HTTP 400）" + if (detail.isNotBlank()) "：$detail" else ""
            else -> "$name 搜索失败（HTTP $code）" + if (detail.isNotBlank()) "：$detail" else ""
        }
    }

    private fun siteOf(url: String): String {
        val host = runCatching { URI(url).host }.getOrNull()
            ?: Regex("^https?://([^/]+)").find(url)?.groupValues?.get(1)
        return host.orEmpty().removePrefix("www.").removePrefix("m.")
    }

    private fun normalizeDate(raw: String): String {
        val t = raw.trim()
        if (t.isBlank()) return ""
        return t.replace('T', ' ').take(16)
    }

    // ---------- 网页正文抓取（Tavily extract 的轻量替代） ----------

    /** 抓取网页并抽取可读正文节选（最多约 1800 字）；失败返回空串由调用方降级为仅用摘要。 */
    suspend fun fetchPageText(url: String): String = withContext(Dispatchers.IO) {
        runCatching { extractPage(url) }.getOrDefault("")
    }

    private fun extractPage(url: String): String {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return ""
        val request = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36 AgentPad/0.1",
            )
            .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.5")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6")
            .get()
            .build()
        pageHttp.newCall(request).execute().use { resp ->
            if (resp.code !in 200..299) return ""
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            if (contentType.isNotBlank() && !contentType.contains("text/html") && !contentType.contains("application/xhtml") && !contentType.contains("text/plain")) {
                return ""
            }
            val body = resp.body ?: return ""
            val source = body.source()
            runCatching { source.request(MAX_PAGE_BYTES.toLong()) }
            val buffer = source.buffer
            val size = minOf(buffer.size, MAX_PAGE_BYTES.toLong()).toInt()
            if (size <= 0) return ""
            val bytes = buffer.readByteArray(size.toLong())
            val charset = detectCharset(contentType, bytes)
            val raw = String(bytes, charset)
            if (contentType.contains("text/plain")) {
                return raw.replace(Regex("[ \\t\\u00A0]+"), " ").replace(Regex("\\n{3,}"), "\n\n").trim().take(MAX_TEXT_CHARS)
            }
            return HtmlExtractor.extract(raw).take(MAX_TEXT_CHARS)
        }
    }

    private fun detectCharset(contentType: String, bytes: ByteArray): Charset {
        val headerCharset = Regex("charset=([a-zA-Z0-9_\\-]+)").find(contentType)?.groupValues?.get(1)
        val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1)
        val metaCharset = Regex("<meta[^>]+charset\\s*=\\s*[\"']?([a-zA-Z0-9_\\-]+)", RegexOption.IGNORE_CASE)
            .find(head)?.groupValues?.get(1)
        val name = (metaCharset ?: headerCharset)?.lowercase()?.let {
            when (it) {
                "gb2312", "gbk", "gb-2312" -> "GBK"
                else -> it
            }
        }
        return runCatching { if (name != null) Charset.forName(name) else Charsets.UTF_8 }.getOrDefault(Charsets.UTF_8)
    }

    private companion object {
        const val BOCHA_ENDPOINT = "https://api.bochaai.com/v1/web-search"
        const val TAVILY_ENDPOINT = "https://api.tavily.com/search"
        const val MAX_PAGE_BYTES = 380_000
        const val MAX_TEXT_CHARS = 1800
        const val MAX_EXTRACT_PAGES = 2
    }
}

/** 轻量 HTML 正文抽取：去噪 → 优先 article/main → 块级换行 → 去标签 → 实体解码 → 按行清洗。 */
internal object HtmlExtractor {
    private val comment = Regex("<!--[\\s\\S]*?-->")
    private val dropTags = listOf("script", "style", "noscript", "svg", "canvas", "template", "iframe", "form", "select", "button", "nav", "footer", "aside")
    private val dropBlocks = dropTags.map { Regex("<$it\\b[^>]*>[\\s\\S]*?</$it\\s*>", RegexOption.IGNORE_CASE) }
    private val headBlock = Regex("<head\\b[^>]*>[\\s\\S]*?</head\\s*>", RegexOption.IGNORE_CASE)
    private val articleBlocks = Regex("<article\\b[^>]*>([\\s\\S]*?)</article\\s*>", RegexOption.IGNORE_CASE)
    private val mainBlocks = Regex("<main\\b[^>]*>([\\s\\S]*?)</main\\s*>", RegexOption.IGNORE_CASE)
    private val blockBreaks = Regex("</?(p|div|section|article|main|li|ul|ol|tr|table|h[1-6]|blockquote|pre|figure|figcaption|dt|dd)\\b[^>]*>|<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val anyTag = Regex("<[^>]+>")
    private val multiSpace = Regex("[ \\t\\u00A0\\u3000]+")
    private val multiBlank = Regex("\\n{2,}")

    fun extract(html: String): String {
        if (html.isBlank()) return ""
        var doc = comment.replace(html, " ")
        dropBlocks.forEach { doc = it.replace(doc, " ") }
        doc = headBlock.replace(doc, " ")

        // 优先正文容器，避免把整页导航/推荐区带进来
        val articleText = collectText(articleBlocks.findAll(doc).map { it.groupValues[1] }.joinToString("\n"))
        if (articleText.length >= 180) return articleText
        val mainText = collectText(mainBlocks.findAll(doc).map { it.groupValues[1] }.joinToString("\n"))
        if (mainText.length >= 160) return mainText
        val body = Regex("<body\\b[^>]*>([\\s\\S]*)</body\\s*>", RegexOption.IGNORE_CASE).find(doc)?.groupValues?.get(1) ?: doc
        return collectText(body)
    }

    private fun collectText(fragment: String): String {
        if (fragment.isBlank()) return ""
        val withBreaks = blockBreaks.replace(fragment, "\n")
        val stripped = anyTag.replace(withBreaks, " ")
        val decoded = decodeEntities(stripped)
        val lines = decoded.split('\n').map { multiSpace.replace(it, " ").trim() }
        val cleaned = ArrayList<String>(lines.size)
        for (line in lines) {
            if (line.length < 8) continue
            // 跳过明显的脚本/样式残片
            if (line.startsWith("function") || line.startsWith("var ") || line.startsWith("{") && line.endsWith("}")) continue
            if (cleaned.isNotEmpty() && cleaned.last() == line) continue
            cleaned.add(line)
        }
        val joined = if (cleaned.isEmpty()) {
            decoded.lines().map { multiSpace.replace(it, " ").trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        } else {
            cleaned.joinToString("\n")
        }
        return multiBlank.replace(joined, "\n").trim()
    }

    private fun decodeEntities(s: String): String {
        if (!s.contains('&')) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '&') {
                val semi = s.indexOf(';', i + 1)
                if (semi in (i + 2)..(i + 12)) {
                    val ent = s.substring(i + 1, semi)
                    val rep = entity(ent)
                    if (rep != null) {
                        sb.append(rep)
                        i = semi + 1
                        continue
                    }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }

    private fun entity(name: String): String? {
        return when {
            name == "nbsp" || name == "ensp" || name == "emsp" || name == "thinsp" -> " "
            name == "amp" -> "&"
            name == "lt" -> "<"
            name == "gt" -> ">"
            name == "quot" -> "\""
            name == "apos" || name == "#39" -> "'"
            name == "ldquo" -> "“"
            name == "rdquo" -> "”"
            name == "lsquo" -> "‘"
            name == "rsquo" -> "’"
            name == "mdash" -> "—"
            name == "ndash" -> "–"
            name == "hellip" -> "…"
            name == "middot" -> "·"
            name == "copy" -> "©"
            name == "reg" -> "®"
            name == "trade" -> "™"
            name.startsWith("#x") || name.startsWith("#X") -> {
                val cp = name.substring(2).toIntOrNull(16) ?: return null
                codePoint(cp)
            }
            name.startsWith("#") -> {
                val cp = name.substring(1).toIntOrNull() ?: return null
                codePoint(cp)
            }
            else -> null
        }
    }

    private fun codePoint(cp: Int): String? {
        if (cp <= 0 || cp > 0x10FFFF) return null
        if (cp in 0xD800..0xDFFF) return null
        return runCatching { String(Character.toChars(cp)) }.getOrNull()
    }
}
