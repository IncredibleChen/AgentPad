package com.example.agentpad.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.URLEncoder
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.net.UnknownHostException
import java.nio.charset.Charset
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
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

/** 一个搜索请求的引擎与凭据：直连类引擎 apiKey 为空；API 类引擎带各自 Key。 */
data class SearchEngine(val provider: SearchProvider, val apiKey: String = "")

/**
 * 面向 AI 的联网检索客户端：
 * - 多引擎检索：一次查询可并行发给多个引擎（[searchAll] / [searchDeepAll]），结果统一归一化为
 *   [SearchSource]（标题 / 链接 / 站点 / 时间 / 摘要），按原文链接去重合并、多引擎同时命中的排前；
 *   必应直连（[SearchProvider.BING_DIRECT]）与 360 直连（[SearchProvider.SO_360]）无需 Key，
 *   直接抓取结果页并在本地解析；百度 WebView（[SearchProvider.BAIDU_WEBVIEW]）用系统 Chromium WebView
 *   渲染百度结果页再提取（无需 Key）；博查 / Tavily / 百度千帆为可选的 API 检索；
 * - 相关性校验：直连引擎被「地域泛化降级」时会丢弃无关结果，并自动去掉地域词重试一次；
 * - 正文提取：可选对前若干条结果抓取网页并抽取可读正文节选（聚合去重后统一抓，单次最多 [MAX_EXTRACT_TOTAL] 页）；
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
        // 必应结果页所在 CDN 的 TLS ALPN 不返回 h2，OkHttp 默认的 h2 协商会被服务端
        // 直接断开连接（表现为 EOFException），因此显式限定为 HTTP/1.1 优先。
        .protocols(listOf(Protocol.HTTP_1_1, Protocol.HTTP_2))
        .retryOnConnectionFailure(true)
        .build()

    private val pageHttp: OkHttpClient = http.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(14, TimeUnit.SECONDS)
        .build()

    /** 还原百度跳转链接用：不自动跟随 302（只读 Location），避免下载目标页正文。 */
    private val redirectHttp: OkHttpClient = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()

    private fun humanError(e: Exception): String = when (e) {
        is UnknownHostException -> "无法解析搜索服务域名，请检查网络、代理或接口地址"
        is SSLException -> "TLS/证书校验失败，请检查网络代理设置"
        is SocketTimeoutException -> "搜索请求超时，请检查网络或稍后重试"
        else -> e.message?.takeIf { it.isNotBlank() } ?: "网络请求异常（${e.javaClass.simpleName}）"
    }

    /** 单引擎检索（兼容入口，等价于只启用一个引擎的 [searchAll]）。 */
    suspend fun search(
        provider: SearchProvider,
        apiKey: String,
        query: String,
        count: Int = 5,
        extract: Boolean = true,
    ): WebSearchResponse = searchAll(listOf(SearchEngine(provider, apiKey)), query, count, extract)

    /**
     * 多引擎单查询检索：并行请求所有启用的引擎（各自做相关性校验 / 降级兜底），
     * 再按 URL 归一化去重合并（多引擎同时命中的排前），最后对前若干条结果统一抓取正文。
     */
    suspend fun searchAll(
        engines: List<SearchEngine>,
        query: String,
        count: Int = 5,
        extract: Boolean = true,
        onPhase: ((String) -> Unit)? = null,
    ): WebSearchResponse = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isBlank()) return@withContext WebSearchResponse(false, message = "检索词为空")
        val list = engines.ifEmpty { listOf(SearchEngine(SearchProvider.BING_DIRECT)) }
        val started = System.currentTimeMillis()
        val n = count.coerceIn(1, 10)
        val runs = coroutineScope {
            list.map { engine -> async { rawSearch(engine, q, n) } }.awaitAll()
        }
        val okRuns = runs.filter { it.ok }
        if (okRuns.isEmpty()) {
            val msgs = runs.map { it.message }.filter { it.isNotBlank() }.distinct()
            return@withContext WebSearchResponse(false, message = msgs.joinToString("；").ifBlank { "检索失败" }, latencyMs = System.currentTimeMillis() - started)
        }
        // 多引擎按 URL 归一化去重合并：被多个引擎同时命中的来源排前，其余按信息丰富度排序
        val merged = DeepSearch.aggregateSources(
            okRuns.mapIndexed { i, r -> DeepSearchQueryResult("engine_$i", true, r.sources) },
        )
        if (merged.isEmpty()) {
            val msg = okRuns.map { it.message }.filter { it.isNotBlank() }.distinct().joinToString("；")
            return@withContext WebSearchResponse(true, sources = emptyList(), message = msg, latencyMs = System.currentTimeMillis() - started)
        }
        val top = DeepSearch.diversifySources(merged, n, maxPerSite = MAX_SOURCES_PER_SITE)
        val searchMs = System.currentTimeMillis() - started
        // 正文抓取跟随结果条数（前 top.size 条，最多 MAX_EXTRACT_TOTAL），不再固定只读前 2 条
        if (extract) onPhase?.invoke("正在抓取网页正文（最多 ${top.size.coerceAtMost(MAX_EXTRACT_TOTAL)} 篇）…")
        val extractStarted = System.currentTimeMillis()
        val sources = if (extract) extractTop(top, top.size.coerceAtMost(MAX_EXTRACT_TOTAL)) else top
        Log.i(LOG_TAG, "single query=\"${q.take(24)}\" engines=${list.size} searchMs=$searchMs extractMs=${if (extract) System.currentTimeMillis() - extractStarted else 0} totalMs=${System.currentTimeMillis() - started} sources=${sources.size}")
        WebSearchResponse(true, sources = sources.mapIndexed { i, s -> s.copy(index = i + 1) }, latencyMs = System.currentTimeMillis() - started)
    }

    /** 单引擎原始检索（不抓正文）：直连类走抓取+解析+相关性校验，API 类走各自接口，百度 WebView 走隐藏浏览器桥接。 */
    private suspend fun rawSearch(engine: SearchEngine, query: String, count: Int): WebSearchResponse {
        val key = engine.apiKey.trim()
        if (!engine.provider.free && key.isBlank()) {
            return WebSearchResponse(false, message = "未填写 ${engine.provider.label} 的搜索 API Key")
        }
        return try {
            when (engine.provider) {
                SearchProvider.BING_DIRECT -> searchBingDirect(query, count)
                SearchProvider.SO_360 -> searchSo360Direct(query, count)
                SearchProvider.BAIDU_WEBVIEW -> searchBaiduWebView(query, count)
                SearchProvider.BOCHA -> gateApiResults(query, searchBocha(key, query, count))
                SearchProvider.TAVILY -> gateApiResults(query, searchTavily(key, query, count))
                SearchProvider.BAIDU_QIANFAN -> gateApiResults(query, searchBaiduQianfan(key, query, count))
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            WebSearchResponse(false, message = humanError(e))
        }
    }

    /**
     * 对前 [limit] 条结果抓取正文：并发上限 [EXTRACT_CONCURRENCY]，且整批受 [budgetMs] 总预算约束。
     * 单页最长 [EXTRACT_PAGE_MAX_MS]、并且不超过剩余总预算；超时/未轮到的条目保持摘要不阻塞整体。
     * 正文明显比摘要长才替换（正文只用于当次请求上下文，不落盘）。
     */
    private suspend fun extractTop(
        sources: List<SearchSource>,
        limit: Int,
        budgetMs: Long = EXTRACT_TOTAL_BUDGET_MS,
    ): List<SearchSource> = coroutineScope {
        val deadline = System.currentTimeMillis() + budgetMs
        val gate = Semaphore(EXTRACT_CONCURRENCY)
        sources.mapIndexed { i, src ->
            async {
                if (i >= limit) return@async src
                gate.withPermit {
                    val remaining = deadline - System.currentTimeMillis()
                    if (remaining < EXTRACT_MIN_PAGE_MS) return@withPermit src
                    val perPage = remaining.coerceAtMost(EXTRACT_PAGE_MAX_MS)
                    val body = runCatching { extractPage(src.url, perPage) }.getOrNull().orEmpty()
                    if (body.length > src.snippet.length + 40) src.copy(content = body) else src
                }
            }
        }.awaitAll()
    }

    /** 单引擎深研检索（兼容入口，等价于只启用一个引擎的 [searchDeepAll]）。 */
    suspend fun searchDeep(
        provider: SearchProvider,
        apiKey: String,
        queries: List<String>,
        count: Int = 5,
        extract: Boolean = true,
        onProgress: ((Int, Int) -> Unit)? = null,
    ): DeepSearchResponse = searchDeepAll(listOf(SearchEngine(provider, apiKey)), queries, count, extract, onProgress)

    /**
     * 多引擎深研检索：每组检索词并行请求所有启用的引擎（查询并发上限 3，引擎内再并行），
     * 跨查询 + 跨引擎按原文链接归一化去重合并；聚合完成后统一对前 `min(10, count × 查询组数)` 条抓正文。
     */
    suspend fun searchDeepAll(
        engines: List<SearchEngine>,
        queries: List<String>,
        count: Int = 5,
        extract: Boolean = true,
        onProgress: ((Int, Int) -> Unit)? = null,
        onPhase: ((String) -> Unit)? = null,
    ): DeepSearchResponse = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val unique = queries.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (unique.isEmpty()) return@withContext DeepSearchResponse(false, message = "检索词为空")
        val list = engines.ifEmpty { listOf(SearchEngine(SearchProvider.BING_DIRECT)) }
        val n = count.coerceIn(1, 10)
        val gate = Semaphore(3)
        val runs = coroutineScope {
            unique.mapIndexed { idx, q ->
                async {
                    gate.withPermit {
                        onProgress?.invoke(idx + 1, unique.size)
                        val perEngine = list.map { engine -> async { rawSearch(engine, q, n) } }.awaitAll()
                        val okRuns = perEngine.filter { it.ok }
                        val sources = okRuns.flatMap { it.sources }
                        val ok = okRuns.isNotEmpty()
                        val message = if (ok) "" else perEngine.map { it.message }.filter { it.isNotBlank() }.distinct().joinToString("；").ifBlank { "检索失败" }
                        DeepSearchQueryResult(q, ok, sources, message)
                    }
                }
            }.awaitAll()
        }
        // 跨查询 + 跨引擎聚合可能膨胀到几十条（4 组 × 3 引擎 × 8 条），且同一站点重复占位；
        // 先按站点配额裁剪到 MAX_DEEP_SOURCES 条再抓正文，避免撑爆本地模型上下文与稀释引用编号。
        val merged = DeepSearch.diversifySources(
            DeepSearch.aggregateSources(runs),
            maxTotal = MAX_DEEP_SOURCES,
            maxPerSite = MAX_SOURCES_PER_SITE,
        )
        val searchMs = System.currentTimeMillis() - started
        val extractLimit = if (extract && merged.isNotEmpty()) minOf(MAX_EXTRACT_TOTAL, merged.size) else 0
        if (extractLimit > 0) onPhase?.invoke("正在抓取网页正文（最多 $extractLimit 篇）…")
        val extractStarted = System.currentTimeMillis()
        val sources = if (extractLimit > 0) extractTop(merged, extractLimit) else merged
        Log.i(LOG_TAG, "deep queries=${unique.size} engines=${list.size} okQueries=${runs.count { it.ok }}/${runs.size} searchMs=$searchMs extractMs=${if (extractLimit > 0) System.currentTimeMillis() - extractStarted else 0} totalMs=${System.currentTimeMillis() - started} sources=${sources.size} q=[${unique.joinToString(" | ") { it.take(18) }}]")
        val failed = runs.filter { !it.ok }
        val ok = failed.size < runs.size
        val message = when {
            failed.isEmpty() -> ""
            !ok -> failed.firstOrNull()?.message.orEmpty().ifBlank { "所有检索词均失败" }
            else -> "${failed.size}/${runs.size} 组检索失败，已聚合其余结果"
        }
        DeepSearchResponse(ok, unique, sources, failed.map { it.query }, message, System.currentTimeMillis() - started)
    }

    // ---------- 直连引擎公共：抓取结果页 → 解析 → 相关性校验 / 降级兜底 ----------

    /** 直连引擎一次抓取解析的结果：ok=false 时 [message] 为中文失败原因；ok=true 时 [sources] 为候选（未做相关性过滤）。 */
    private data class DirectPage(val ok: Boolean, val sources: List<SearchSource> = emptyList(), val message: String = "")

    private fun readPageHtml(resp: okhttp3.Response, body: okhttp3.ResponseBody): String = body.source().let { source ->
        // source.request 只是「尽力」预读，响应体不足或分块传输未结束时 buffer
        // 里的字节数会小于请求量；readByteArray(n) 要求 buffer 至少有 n 字节，
        // 否则会抛 EOFException，因此按实际可用字节数读取。
        runCatching { source.request(MAX_PAGE_BYTES.toLong()) }
        val size = minOf(source.buffer.size, MAX_PAGE_BYTES.toLong())
        val bytes = if (size > 0) source.buffer.readByteArray(size) else ByteArray(0)
        String(bytes, detectCharset(resp.header("Content-Type").orEmpty(), bytes))
    }

    /**
     * 直连引擎通用的结果判定：先做相关性校验；若被搜索引擎「地域泛化降级」（全是与主题无关的城市实体页），
     * 自动去掉地域词改用纯主题检索式重试一次，仍不合格则给出可操作的中文提示。
     */
    private fun searchDirectWithGate(
        query: String,
        count: Int,
        engineName: String,
        fetch: (String, Int) -> DirectPage,
    ): WebSearchResponse {
        val page = fetch(query, count)
        if (!page.ok) return WebSearchResponse(false, message = page.message)
        val parsed = page.sources
        val verdict = SearchRelevance.evaluate(query, parsed)
        if (verdict.degraded) {
            // 降级兜底：去掉地域词、改用纯主题检索式重试一次。
            // 实测必应「上海 AI 发展现状」被降级，而「AI 发展现状」返回斯坦福 / 清华 / 知乎 / 阿里云等报告。
            val fallbackQuery = SearchRelevance.stripRegionWords(query)
            if (fallbackQuery.isNotBlank()) {
                val retry = runCatching { fetch(fallbackQuery, count) }.getOrNull()
                if (retry != null && retry.ok) {
                    // 用原查询（含地域词不算证据）复核重试结果是否真的涉及主题词，避免白跑一趟
                    val retryVerdict = SearchRelevance.evaluate(query, retry.sources)
                    if (retryVerdict.kept.isNotEmpty()) {
                        return WebSearchResponse(true, sources = retryVerdict.kept.take(count))
                    }
                }
            }
            val topic = verdict.topicTerms.joinToString("、") { it.take(16) }.ifBlank { query.take(24) }
            return WebSearchResponse(
                false,
                message = "$engineName 把「${query.take(28)}」降级成了地域泛化结果：返回的 ${parsed.size} 条均未涉及「$topic」，已全部丢弃。" +
                    "建议换更具体的检索词（机构名 / 政策名 / 产品型号），或在 设置 → 联网搜索 调整搜索服务",
            )
        }
        val out = verdict.kept.take(count)
        return if (out.isNotEmpty()) {
            WebSearchResponse(true, sources = out)
        } else {
            WebSearchResponse(false, message = "$engineName 结果页中未解析到网页结果")
        }
    }

    /**
     * API 类引擎（博查 / Tavily / 百度千帆）同样做相关性校验：其实测聚合结果里也可能混入
     * 旅游攻略 / 地图 / 城市百科等与检索主题无关的页面（「上海AI发展现况」曾出现 tripadvisor、
     * meet-in-shanghai、map.baidu.com）。降级（全部不涉及主题）→ 丢弃并报错；部分命中 → 只保留命中项；
     * 查询不带地域锚点时 [SearchRelevance.evaluate] 原样放行，不会误杀同义改写结果。
     */
    private fun gateApiResults(query: String, raw: WebSearchResponse): WebSearchResponse {
        if (!raw.ok || raw.sources.isEmpty()) return raw
        val verdict = SearchRelevance.evaluate(query, raw.sources)
        if (verdict.degraded) {
            val topic = verdict.topicTerms.joinToString("、") { it.take(16) }.ifBlank { query.take(24) }
            return WebSearchResponse(
                false,
                message = "结果均未涉及检索主题「$topic」（疑似被降级为泛化页面），已全部丢弃",
                latencyMs = raw.latencyMs,
            )
        }
        val kept = verdict.kept
        return if (kept.size == raw.sources.size) {
            raw
        } else {
            raw.copy(sources = kept.mapIndexed { i, s -> s.copy(index = i + 1) })
        }
    }

    // ---------- 必应直连（无需 API Key，直接抓取搜索结果页并在本地解析） ----------

    /**
     * 抓取并解析一次必应结果页（不做相关性判断）：[sources] 为最多 count+6 条候选（供过滤后截断）。
     * 网络错误、HTTP 拒绝、人机验证页、解析为空都会返回 ok=false 与中文提示。
     */
    private fun fetchBingPage(query: String, count: Int): DirectPage {
        val request = Request.Builder()
            .url(BING_SEARCH_ENDPOINT + "?q=" + URLEncoder.encode(query, "UTF-8") + "&count=" + (count + 6).coerceAtMost(20) + "&setlang=zh-hans")
            .header("User-Agent", DESKTOP_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6")
            .get()
            .build()
        http.newCall(request).execute().use { resp ->
            val body = resp.body ?: return DirectPage(false, message = "必应返回了空响应")
            val html = readPageHtml(resp, body)
            if (resp.code !in 200..299) {
                // 429/403 多为必应风控（请求过频 / 被识别为机器人）
                val msg = if (resp.code == 429 || resp.code == 403) {
                    "必应拒绝了请求（HTTP ${resp.code}），可能触发了反爬限制，请稍后重试"
                } else {
                    "必应搜索页返回 HTTP ${resp.code}"
                }
                return DirectPage(false, message = msg)
            }
            val candidateLimit = (count + 6).coerceAtMost(20)
            val parsed = parseBingResults(html, candidateLimit)
            if (parsed.isNotEmpty()) return DirectPage(true, sources = parsed)
            // 解析不出结果但页面明显是人机验证页时给出更明确的提示
            val blocked = Regex("(?:bop|captcha|验证|异常流量|unusual traffic)", RegexOption.IGNORE_CASE).containsMatchIn(html)
            return if (blocked) {
                DirectPage(false, message = "必应返回了人机验证页，未能解析搜索结果，请稍后重试或更换检索词")
            } else {
                DirectPage(false, message = "必应结果页中未解析到网页结果")
            }
        }
    }

    private fun searchBingDirect(query: String, count: Int): WebSearchResponse =
        searchDirectWithGate(query, count, "必应") { q, n -> fetchBingPage(q, n) }

    // ---------- 360 搜索直连（so.com，无需 API Key，结果页服务端直出 HTML） ----------

    // 360 的 Cookie 状态（_S / QiHooGUID）：无 Cookie 的直连请求会被 360 降级为「只有广告与相关词、没有自然结果」的页面，
    // 先访问首页领取 Cookie 再搜索即可拿到正常结果；高频访问被软限时也通过刷新 Cookie 重试一次。
    private val so360CookieLock = Any()

    @Volatile
    private var so360Cookie: String = ""

    @Volatile
    private var so360CookieAt: Long = 0L

    private fun so360CookieHeader(refresh: Boolean): String {
        synchronized(so360CookieLock) {
            val fresh = now() - so360CookieAt < SO_360_COOKIE_TTL_MS
            if (!refresh && so360Cookie.isNotBlank() && fresh) return so360Cookie
            val jar = LinkedHashMap<String, String>()
            runCatching {
                val req = Request.Builder()
                    .url(SO_360_HOME)
                    .header("User-Agent", DESKTOP_UA)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6")
                    .get()
                    .build()
                http.newCall(req).execute().use { resp ->
                    collectCookies(resp, jar)
                    resp.body?.string()
                }
            }
            if (jar.isNotEmpty()) {
                so360Cookie = jar.entries.joinToString("; ") { "${it.key}=${it.value}" }
                so360CookieAt = now()
            }
            return so360Cookie
        }
    }

    private fun collectCookies(resp: okhttp3.Response, into: MutableMap<String, String>) {
        resp.headers("Set-Cookie").forEach { raw ->
            val nv = raw.substringBefore(';').trim()
            val idx = nv.indexOf('=')
            if (idx > 0) {
                into[nv.substring(0, idx).trim()] = nv.substring(idx + 1).trim()
            }
        }
    }

    private fun now(): Long = System.currentTimeMillis()

    /**
     * 抓取 360 搜索结果页；解析不到自然结果时刷新一次 Cookie 重试（360 对无 Cookie / 高频请求只回广告与相关词）。
     * 结果页结构：`li.res-list` → `h3.res-title > a`（真实地址优先取 `data-mdurl`）、`p.res-desc` 摘要、`cite` 站点。
     */
    private fun fetchSo360Page(query: String, count: Int): DirectPage {
        val first = fetchSo360PageOnce(query, count, refreshCookie = false)
        if (first.ok) return first
        // 只有「解析不到网页结果」才值得换 Cookie 重试；HTTP 错误 / 安全验证页重试无意义
        if (first.message == MSG_SO360_EMPTY) {
            val second = fetchSo360PageOnce(query, count, refreshCookie = true)
            if (second.ok) return second
        }
        return first
    }

    private fun fetchSo360PageOnce(query: String, count: Int, refreshCookie: Boolean): DirectPage {
        val cookie = so360CookieHeader(refreshCookie)
        val request = Request.Builder()
            .url(SO_360_ENDPOINT + "?q=" + URLEncoder.encode(query, "UTF-8") + "&ie=utf-8")
            .header("User-Agent", DESKTOP_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6")
            .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
            .get()
            .build()
        http.newCall(request).execute().use { resp ->
            val body = resp.body ?: return DirectPage(false, message = "360 搜索返回了空响应")
            val html = readPageHtml(resp, body)
            if (resp.code !in 200..299) {
                val msg = if (resp.code == 429 || resp.code == 403) {
                    "360 搜索拒绝了请求（HTTP ${resp.code}），可能触发了反爬限制，请稍后重试"
                } else {
                    "360 搜索页返回 HTTP ${resp.code}"
                }
                return DirectPage(false, message = msg)
            }
            val parsed = parseSo360Results(html, (count + 6).coerceAtMost(20))
            if (parsed.isNotEmpty()) return DirectPage(true, sources = parsed)
            val blocked = Regex("(?:验证码|captcha|安全验证|异常访问|请完成验证)", RegexOption.IGNORE_CASE).containsMatchIn(html)
            return if (blocked) {
                DirectPage(false, message = "360 搜索返回了安全验证页，未能解析搜索结果，请稍后重试")
            } else {
                DirectPage(false, message = MSG_SO360_EMPTY)
            }
        }
    }

    private fun searchSo360Direct(query: String, count: Int): WebSearchResponse =
        searchDirectWithGate(query, count, "360 搜索") { q, n -> fetchSo360Page(q, n) }

    /** 解析 360 搜索结果页：跳过广告与 360 自家跳转 / AI 聚合链接，按真实 URL 去重。 */
    internal fun parseSo360Results(html: String, count: Int): List<SearchSource> {
        val out = mutableListOf<SearchSource>()
        val seen = mutableSetOf<String>()
        val blockRe = Regex("<li class=\"res-list[^\"]*\"[^>]*>([\\s\\S]*?)</li>", RegexOption.IGNORE_CASE)
        val titleRe = Regex("<h3[^>]*class=\"res-title[^\"]*\"[^>]*>\\s*<a[^>]*href=\"([^\"]+)\"[^>]*>([\\s\\S]*?)</a>", RegexOption.IGNORE_CASE)
        val mdUrlRe = Regex("<a[^>]*data-mdurl=\"([^\"]+)\"", RegexOption.IGNORE_CASE)
        val descRe = Regex("<p[^>]*class=\"res-desc[^\"]*\"[^>]*>([\\s\\S]*?)</p>", RegexOption.IGNORE_CASE)
        val citeRe = Regex("<cite[^>]*>([\\s\\S]*?)</cite>", RegexOption.IGNORE_CASE)
        for (block in blockRe.findAll(html)) {
            if (out.size >= count) break
            val text = block.groupValues[1]
            // 跳过广告条目与 360 自家聚合内容
            if (Regex("data-result-type=\"ad\"|商业推广|e_clearfix.*?m-spread", RegexOption.IGNORE_CASE).containsMatchIn(block.value)) continue
            val tm = titleRe.find(text) ?: continue
            val href = HtmlExtractor.decodeEntities(tm.groupValues[1]).trim()
            val mdUrl = mdUrlRe.find(text)?.groupValues?.get(1)?.let { HtmlExtractor.decodeEntities(it).trim() }
            val realUrl = chooseSo360Url(mdUrl, href) ?: continue
            if (!seen.add(DeepSearch.normalizeUrl(realUrl))) continue
            val title = stripInlineHighlight(tm.groupValues[2])
            val rawSnippet = descRe.find(text)
                ?.let { HtmlExtractor.stripTags(it.groupValues[1]).replace(Regex("\\s+"), " ").trim() }
                .orEmpty()
            // 摘要开头的「2025年9月11日 - 」这类时间前缀拆成 publishedAt，不留在摘要里
            val (date, snippetBody) = splitBingDatePrefix(rawSnippet)
            val site = siteOf(realUrl).ifBlank {
                citeRe.find(text)?.let { HtmlExtractor.stripTags(it.groupValues[1]).trim() }.orEmpty()
            }
            out.add(
                SearchSource(
                    title = title.ifBlank { realUrl }.take(120),
                    url = realUrl,
                    site = site,
                    snippet = snippetBody.take(420),
                    publishedAt = date,
                )
            )
        }
        return out
    }

    /** 去掉 <em> 高亮标签再清洗，避免「上海<em>人工智能</em>」被替换成带空格的中文标题。 */
    private fun stripInlineHighlight(raw: String): String =
        HtmlExtractor.stripTags(raw.replace(Regex("</?em[^>]*>", RegexOption.IGNORE_CASE), ""))

    /** 选 360 结果的真实 URL：优先 data-mdurl；跳过 so.com 跳转页与 ai.so.com 聚合页。 */
    private fun chooseSo360Url(mdUrl: String?, href: String): String? {
        if (mdUrl != null && mdUrl.startsWith("http") && !isSo360NonContent(mdUrl)) return mdUrl
        if (href.startsWith("http") && !isSo360NonContent(href)) return href
        return null
    }

    /** 360 自家搜索 / 跳转 / AI 聚合链接不是内容页。 */
    private fun isSo360NonContent(url: String): Boolean {
        val u = runCatching { URI(url) }.getOrNull() ?: return false
        val host = u.host?.lowercase().orEmpty()
        val path = u.path.orEmpty()
        return when {
            host == "www.so.com" || host == "so.com" -> path.startsWith("/link") || path.startsWith("/s")
            host == "ai.so.com" -> true
            else -> false
        }
    }

    /** 解析必应搜索结果页：仅取 [li.b_algo] 条目，过滤广告（b_ad）与推荐位，按标题链接去重。 */
    internal fun parseBingResults(html: String, count: Int): List<SearchSource> {
        val out = mutableListOf<SearchSource>()
        val seen = mutableSetOf<String>()
        val blockRe = Regex("<li class=\"b_algo\\b[^>]*>([\\s\\S]*?)</li\\s*>", RegexOption.IGNORE_CASE)
        val titleRe = Regex("<h2[^>]*>\\s*<a[^>]*href=\"([^\"]+)\"[^>]*>([\\s\\S]*?)</a>", RegexOption.IGNORE_CASE)
        // 移动端结果页链接由 <a class="tilk"> 承载（标题在 h2 内、链接在 h2 外），桌面端则是 <h2><a>；
        // 两种结构都兼容，避免必应下发移动端页面时解析为空。
        val tilkRe = Regex("<a class=\"tilk\"[^>]*href=\"([^\"]+)\"", RegexOption.IGNORE_CASE)
        val h2Re = Regex("<h2[^>]*>([\\s\\S]*?)</h2>", RegexOption.IGNORE_CASE)
        val citeRe = Regex("<cite[^>]*>([\\s\\S]*?)</cite>", RegexOption.IGNORE_CASE)
        val snippetRe = Regex("<p class=\"b_lineclamp\\d\"[^>]*>([\\s\\S]*?)</p\\s*>", RegexOption.IGNORE_CASE)
        for (block in blockRe.findAll(html)) {
            if (out.size >= count) break
            val blockText = block.groupValues[1]
            // 广告条目（b_ad / b_adTab）与「大家还在搜」推荐位不参与检索；
            // 注意 b_ad 等 class 可能出现在 <li> 开始标签上，因此检查整个 block 匹配而非仅内部内容
            if (Regex("b_ad\\b|b_adTab|b_ans\\b", RegexOption.IGNORE_CASE).containsMatchIn(block.value)) continue
            // 必应桌面端与移动端的结果链接都由 <a class="tilk"> 承载（标题在 <h2> 内、与链接分离），
            // 早期版本曾出现 <h2><a>标题</a></h2> 结构，作为兜底保留。
            val km = tilkRe.find(blockText)
            val url: String
            val titleRaw: String
            if (km != null) {
                url = km.groupValues[1]
                titleRaw = h2Re.find(blockText)?.groupValues?.get(1) ?: km.groupValues[1]
            } else {
                val tm = titleRe.find(blockText) ?: continue
                url = tm.groupValues[1]
                titleRaw = tm.groupValues[2]
            }
            val decodedUrl = decodeRedirectUrl(url)
            if (decodedUrl.isBlank() || !decodedUrl.startsWith("http")) continue
            if (!seen.add(DeepSearch.normalizeUrl(decodedUrl))) continue
            val title = HtmlExtractor.stripTags(titleRaw).take(120)
            val cite = citeRe.find(blockText)?.let { HtmlExtractor.stripTags(it.groupValues[1]) }.orEmpty()
            val rawSnippet = snippetRe.find(blockText)
                ?.let { HtmlExtractor.stripTags(it.groupValues[1]).replace(Regex("\\s+"), " ").trim() }
                .orEmpty()
            // 只认必应放在摘要开头的发布时间前缀（「5 天之前 · 」「2026年10月25日 · 」）；
            // 摘要正文里的日期（考试时间、统计口径等）不是发布时间，解析不到就留空，避免编造时效。
            val (date, snippetBody) = splitBingDatePrefix(rawSnippet)
            val snippet = snippetBody.take(420)
            val site = siteOf(decodedUrl).ifBlank {
                cite.substringBefore(" › ").trim().removePrefix("https://").removePrefix("www.")
            }
            out.add(
                SearchSource(
                    title = title.ifBlank { decodedUrl },
                    url = decodedUrl,
                    site = site,
                    snippet = snippet,
                    publishedAt = date,
                )
            )
        }
        return out
    }

    /**
     * 解码必应跳转链接：结果链接可能是 https://cn.bing.com/ck/a?...&u=a1<base64>... 形式，
     * 需从 u 参数（或 /ck/a 路径段）还原真实地址；直链原样返回。
     */
    private fun decodeRedirectUrl(raw: String): String {
        val url = HtmlExtractor.decodeEntities(raw).trim()
        if (!url.startsWith("http")) return ""
        if (!url.contains("/ck/a") && !url.contains("bing.com/ck/")) return url
        return runCatching {
            val u = URI(url)
            val params = u.query.orEmpty().split('&')
                .mapNotNull { p -> p.substringBefore('=').takeIf { it.isNotBlank() }?.let { it to p.substringAfter('=', "") } }
                .toMap()
            val encoded = params["u"]?.takeIf { it.startsWith("a1") }?.removePrefix("a1")
                ?: url.substringAfter("/ck/a?", "").substringBefore('&')
            if (encoded.isBlank()) return url
            val decoded = java.util.Base64.getUrlDecoder().decode(encoded.trimEnd('-', '='))
            val text = String(decoded, Charsets.ISO_8859_1)
            // base64 解出的片段可能混有协议前缀与跟踪后缀，截取 http 起始的连续片段
            Regex("https?://[^\u0000-\u001F\\s\"'<>]+").find(text)?.value ?: url
        }.getOrElse { url }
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

    // ---------- 百度千帆 · 百度搜索（官方 API，需千帆 API Key） ----------

    /**
     * 调用百度智能云千帆「百度搜索」接口：POST /v2/ai_search/web_search。
     * 官方接口返回结构化 references（标题 / 链接 / 站点 / 摘要 / 时间），不会被验证码或地域降级影响；
     * 免费额度每月 1500 次（按天发放约 50 次/天），超出按量后付费。
     */
    private fun searchBaiduQianfan(key: String, query: String, count: Int): WebSearchResponse {
        val q = baiduQueryFor(query)
        val payload = JSONObject().apply {
            put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", q)))
            put("search_source", "baidu_search_v2")
            put("edition", "standard")
            put("resource_type_filter", JSONArray().put(JSONObject().put("type", "web").put("top_k", count.coerceIn(1, 50))))
            put("query_policy", JSONObject().put("enable_rewrite", true))
        }
        val request = Request.Builder()
            .url(BAIDU_QIANFAN_ENDPOINT)
            .header("Authorization", "Bearer $key")
            .header("Accept", "application/json")
            .post(payload.toString().toRequestBody(jsonType))
            .build()
        http.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (resp.code !in 200..299) {
                return WebSearchResponse(false, message = baiduHttpErrorMessage(resp.code, text))
            }
            return parseBaiduQianfanResults(text, count)
        }
    }

    /**
     * 解析百度千帆「百度搜索」响应：正常时读取 `references` 里的网页条目（过滤非 web / 阿拉丁 / 无链接条目），
     * 返回体带 `code` 时按业务错误码给出可操作的中文提示。
     */
    internal fun parseBaiduQianfanResults(text: String, count: Int): WebSearchResponse {
        val obj = runCatching { JSONObject(text) }.getOrNull()
            ?: return WebSearchResponse(false, message = "百度千帆返回了无法解析的响应")
        val code = obj.optString("code").trim()
        if (code.isNotBlank() && code != "0") {
            return WebSearchResponse(false, message = baiduApiErrorMessage(code, obj.optString("message").trim()))
        }
        val arr = obj.optJSONArray("references")
        val out = mutableListOf<SearchSource>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                if (out.size >= count) break
                val o = arr.optJSONObject(i) ?: continue
                if (o.optBoolean("is_aladdin", false)) continue
                val type = o.optString("type").trim().lowercase()
                if (type.isNotBlank() && type != "web") continue
                val url = o.optString("url").trim()
                if (url.isBlank()) continue
                // 摘要优先用 snippet；旧版/个别返回只有 content（2000 字内原文片段）时回退
                val snippet = o.optString("snippet").trim().ifBlank { o.optString("content").trim() }
                out.add(
                    SearchSource(
                        title = o.optString("title").trim().ifBlank { url }.take(120),
                        url = url,
                        site = o.optString("website").trim().ifBlank { siteOf(url) },
                        snippet = snippet.replace(Regex("\\s+"), " ").take(420),
                        publishedAt = normalizeDate(o.optString("date")),
                    )
                )
            }
        }
        return WebSearchResponse(true, sources = out, message = if (out.isEmpty()) "搜索未返回网页结果" else "")
    }

    /**
     * 百度搜索接口限制 query ≤ 72 字符（一个汉字占 2 字符），超长只取前面的部分；
     * 顺便压缩空白，避免检索词里的换行 / 连续空格占掉额度导致后半句被截掉。
     */
    internal fun baiduQueryFor(query: String): String {
        val q = query.replace(Regex("\\s+"), " ").trim()
        var units = 0
        val sb = StringBuilder(q.length)
        for (ch in q) {
            val w = if (ch.code <= 0x7F) 1 else 2
            if (units + w > BAIDU_QUERY_MAX_UNITS) break
            sb.append(ch)
            units += w
        }
        return sb.toString().trim()
    }

    /** 把百度千帆业务错误码（HTTP 200/4xx 返回体的 code）翻译成可操作的中文提示。 */
    internal fun baiduApiErrorMessage(code: String, message: String): String = when {
        code.contains("QUOTA_USER_DAILY_FREE", true) || message.contains("daily free quota", true) ->
            "百度千帆今日免费额度已用完（每日约 50 次，次日重置）；可在千帆控制台开通后付费，或先取消勾选百度千帆"
        code.contains("RATE_LIMIT", true) || message.contains("QPS", true) ->
            "百度千帆请求过于频繁（默认 3 QPS），请稍后重试"
        code.contains("BILLING_INSUFFICIENT_BALANCE", true) || message.contains("insufficient balance", true) ->
            "百度千帆账户余额不足，请充值或关闭后付费"
        code == "216003" || message.contains("InvalidHTTPAuthHeader", true) || message.contains("apikey", true) ->
            "百度千帆 API Key 无效（$code），请在千帆控制台确认 Key 正确且已启用百度搜索"
        else -> "百度千帆返回错误（$code）" + if (message.isNotBlank()) "：${message.take(100)}" else ""
    }

    internal fun baiduHttpErrorMessage(httpCode: Int, body: String): String {
        val obj = runCatching { JSONObject(body) }.getOrNull()
        val code = obj?.optString("code")?.trim().orEmpty()
        val message = obj?.optString("message")?.trim().orEmpty().ifBlank { obj?.optString("msg")?.trim().orEmpty() }
        if (code.isNotBlank()) {
            val mapped = baiduApiErrorMessage(code, message)
            if (!mapped.startsWith("百度千帆返回错误")) return mapped
        }
        return when (httpCode) {
            401, 403 -> "百度千帆 API Key 无效或无权限（HTTP $httpCode），请在千帆控制台确认 Key 与百度搜索权限"
            429 -> "百度千帆搜索额度或频率受限（HTTP 429），请稍后重试"
            else -> "百度千帆搜索失败（HTTP $httpCode）" + if (message.isNotBlank()) "：${message.take(100)}" else ""
        }
    }

    // ---------- 百度 WebView（内置 Chromium WebView 渲染百度结果页，无需 Key） ----------

    /**
     * 百度 WebView 检索收尾：
     * 1) 还原 `www.baidu.com/link?url=…` 跳转链接为真实 URL（跨引擎去重 / 来源展示 / 正文抓取都依赖真实地址）；
     * 2) 复用相对时间解析，把百度摘要开头的「4 天前 / 5 小时前」拆成发布时间；
     * 3) 相关性校验：百度返回与主题无关的泛化结果时判降级并丢弃。
     */
    private suspend fun searchBaiduWebView(query: String, count: Int): WebSearchResponse {
        val raw = WebViewBaiduSearch.search(query, count)
        if (!raw.ok || raw.sources.isEmpty()) return raw
        val resolved = withContext(Dispatchers.IO) {
            coroutineScope {
                raw.sources.map { src ->
                    async {
                        val real = resolveBaiduRedirect(src.url)
                        val finalUrl = real.ifBlank { src.url }
                        val (date, snippet) = splitBingDatePrefix(src.snippet)
                        src.copy(
                            url = finalUrl,
                            site = siteOf(finalUrl).ifBlank { src.site },
                            snippet = snippet.ifBlank { src.snippet },
                            publishedAt = date,
                        )
                    }
                }.awaitAll()
            }
        }
        val verdict = SearchRelevance.evaluate(query, resolved)
        val kept = if (verdict.degraded) emptyList() else verdict.kept.ifEmpty { resolved }
        if (kept.isEmpty()) {
            return WebSearchResponse(
                false,
                message = "百度 WebView 返回的 ${resolved.size} 条结果均未涉及检索主题，已丢弃",
                latencyMs = raw.latencyMs,
            )
        }
        return raw.copy(sources = kept.take(count))
    }

    /** 沿百度 `/link?url=…` 的 302 链还原真实地址（最多 4 跳）；失败则保留原跳转链接（浏览器仍可打开）。 */
    private fun resolveBaiduRedirect(href: String): String {
        // 同一跳转链接（深研多查询 / 重复提问）直接命中缓存，避免重复 302 往返
        synchronized(redirectCache) { redirectCache[href] }?.let { return it }
        var cur = href
        var hops = 0
        while (hops < 4) {
            val uri = runCatching { URI(cur) }.getOrNull() ?: break
            val host = uri.host.orEmpty().lowercase()
            if (!host.endsWith("baidu.com") || uri.path.orEmpty() != "/link") break
            val next = runCatching {
                val req = Request.Builder()
                    .url(cur)
                    .header("User-Agent", DESKTOP_UA)
                    .header("Accept-Language", "zh-CN,zh;q=0.9")
                    .get()
                    .build()
                redirectHttp.newCall(req).execute().use { resp ->
                    val loc = resp.header("Location")
                    if (resp.code in 300..399 && !loc.isNullOrBlank()) resp.request.url.resolve(loc)?.toString() else null
                }
            }.getOrNull() ?: break
            cur = next
            hops++
        }
        val resolved = if (cur.startsWith("http://") || cur.startsWith("https://")) cur else href
        if (resolved != href) synchronized(redirectCache) { redirectCache[href] = resolved }
        return resolved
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

    /**
     * 拆分必应摘要开头的发布时间前缀并归一化为 yyyy-MM-dd：
     * - 相对时间：「刚刚」「5 分钟之前」「3 小时之前」「昨天」「前天」「5 天之前」「2 周之前」「1 个月之前」；
     * - 绝对日期：「2026年10月25日」。
     * 返回 (发布时间, 去掉前缀后的摘要)；没有时间前缀时返回 ("" , 原文)，绝不从正文里抓取日期冒充发布时间。
     */
    internal fun splitBingDatePrefix(snippet: String, now: LocalDateTime = LocalDateTime.now()): Pair<String, String> {
        if (snippet.isBlank()) return "" to snippet
        REL_DATE_RE.find(snippet)?.let { m ->
            val token = m.groupValues[1].replace(Regex("\\s+"), "").removeSuffix("之前").removeSuffix("前")
            val date: LocalDate? = when {
                token == "刚刚" || token.endsWith("分钟") -> now.toLocalDate()
                token.endsWith("小时") -> token.removeSuffix("小时").toLongOrNull()?.let { now.minusHours(it).toLocalDate() }
                token == "昨天" -> now.toLocalDate().minusDays(1)
                token == "前天" -> now.toLocalDate().minusDays(2)
                token.endsWith("天") -> token.removeSuffix("天").toLongOrNull()?.let { now.toLocalDate().minusDays(it) }
                token.endsWith("周") -> token.removeSuffix("周").toLongOrNull()?.let { now.toLocalDate().minusWeeks(it) }
                token.endsWith("个月") -> token.removeSuffix("个月").toLongOrNull()?.let { now.toLocalDate().minusMonths(it) }
                else -> null
            }
            val rest = snippet.substring(m.value.length).trim()
            return (date?.format(DATE_FMT) ?: "") to rest.ifEmpty { snippet }
        }
        ABS_DATE_RE.find(snippet)?.let { m ->
            val date = runCatching {
                LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            }.getOrNull() ?: return@let
            val rest = snippet.substring(m.value.length).trim()
            return date.format(DATE_FMT) to rest.ifEmpty { snippet }
        }
        return "" to snippet
    }

    // ---------- 网页正文抓取（Tavily extract 的轻量替代） ----------

    /** 抓取网页并抽取可读正文节选（最多约 1800 字）；失败返回空串由调用方降级为仅用摘要。 */
    suspend fun fetchPageText(url: String): String = withContext(Dispatchers.IO) {
        runCatching { extractPage(url) }.getOrDefault("")
    }

    private fun extractPage(url: String, timeoutMs: Long = 0L): String {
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
        // 预算内单页抓取：按剩余预算收紧连接/读取/调用超时（共享连接池与线程池，不新建资源）
        val client = if (timeoutMs > 0L) {
            pageHttp.newBuilder()
                .connectTimeout(timeoutMs.coerceAtMost(5_000L), TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build()
        } else {
            pageHttp
        }
        client.newCall(request).execute().use { resp ->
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
        const val BAIDU_QIANFAN_ENDPOINT = "https://qianfan.baidubce.com/v2/ai_search/web_search"
        /** 百度搜索接口的 query 长度上限：72 个字符单位（汉字按 2 计）。 */
        const val BAIDU_QUERY_MAX_UNITS = 72
        const val BING_SEARCH_ENDPOINT = "https://cn.bing.com/search"
        const val SO_360_ENDPOINT = "https://www.so.com/s"
        const val SO_360_HOME = "https://www.so.com/"
        const val SO_360_COOKIE_TTL_MS = 30 * 60_000L
        const val MSG_SO360_EMPTY = "360 搜索结果页中未解析到网页结果（可能被反爬限制为广告页，请稍后重试）"
        const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        const val MAX_PAGE_BYTES = 380_000
        const val MAX_TEXT_CHARS = 1800
        /** 聚合后最多注入的来源数：4 组查询 × 多引擎实测可膨胀到 59 条，必须裁剪以适配上下文。 */
        const val MAX_DEEP_SOURCES = 10
        /** 同一站点最多保留的来源数，避免单一站点（如实验室官网 9 个页面）刷屏。 */
        const val MAX_SOURCES_PER_SITE = 2
        /** 正文抓取整批总预算：避免单页卡住把整个检索拖到每页 14s 的上限。 */
        const val EXTRACT_TOTAL_BUDGET_MS = 6_000L
        /** 单页正文抓取上限（并受整批剩余预算约束）。 */
        const val EXTRACT_PAGE_MAX_MS = 5_000L
        /** 剩余预算低于此值不再发起新的正文抓取。 */
        const val EXTRACT_MIN_PAGE_MS = 600L
        /** 正文抓取并发上限，避免与隐藏 WebView / 其它引擎抢带宽。 */
        const val EXTRACT_CONCURRENCY = 4
        const val LOG_TAG = "SearchTiming"

        /** 百度跳转链接 → 真实地址的 LRU 缓存（跨查询 / 跨问题复用，避免重复 302 解析）。 */
        val redirectCache = object : java.util.LinkedHashMap<String, String>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 64
        }

        /** 单次检索最多抓取正文的条数（聚合去重后统一抓，不再固定只读前 2 条）。 */
        const val MAX_EXTRACT_TOTAL = 10

        /** 摘要开头的发布时间前缀（相对时间 / 绝对日期），后跟可选的「·」或「-」分隔符（360 用「-」）。 */
        val REL_DATE_RE = Regex("^(刚刚|\\d{1,3}\\s*分钟(?:之前|前)|\\d{1,2}\\s*小时(?:之前|前)|昨天|前天|\\d{1,3}\\s*天(?:之前|前)|\\d{1,2}\\s*周(?:之前|前)|\\d{1,2}\\s*个月(?:之前|前))\\s*[·•|\\-–—]?\\s*")
        val ABS_DATE_RE = Regex("^(\\d{4})\\s*年\\s*(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*日\\s*[·•|\\-–—]?\\s*")
        val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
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

    /** 去除 HTML 标签并解码实体（用于搜索结果标题 / 摘要等内联片段的清洗）。 */
    fun stripTags(fragment: String): String {
        if (fragment.isBlank()) return ""
        val withBreaks = blockBreaks.replace(fragment, " ")
        return multiSpace.replace(decodeEntities(anyTag.replace(withBreaks, " ")), " ").trim()
    }

    /** 实体解码：公开供必应直连的跳转链接还原使用（见 [WebSearchClient.decodeRedirectUrl]）。 */
    fun decodeEntities(s: String): String {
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
