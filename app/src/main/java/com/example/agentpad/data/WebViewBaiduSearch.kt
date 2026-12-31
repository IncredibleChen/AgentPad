package com.example.agentpad.data

import android.app.Activity
import android.graphics.Color
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
import java.net.URLEncoder
import kotlin.coroutines.resume

/**
 * 「百度 WebView」搜索引擎：用系统 Chromium WebView 在前台窗口的 2×2 隐藏视图中渲染百度搜索结果页
 * （百度 PC 结果主体是 JS 渲染，纯 HTTP 抓不到；实测 14 条中文查询全部拿到相关自然结果、0 验证码）。
 *
 * 流程：加载 `www.baidu.com/s?wd=…`（桌面 Chrome UA）→ 轮询等待 `#content_left h3 / .result` 出现 →
 * 注入 JS 提取标题 / 链接 / 摘要 → 交给 [BaiduWebViewParser] 过滤广告 / 站内卡片与按跳转 token 去重。
 * 检测到百度安全验证（`wappass` / 「百度安全验证」标题）时立即返回失败，由多引擎聚合回退其它引擎。
 *
 * 约束：WebView 必须在主线程创建与调用；本类内部切主线程并用 [Mutex] 串行化（深研多查询同时到达时排队渲染）。
 * 生命周期：由 [MainActivity] 的 onCreate / onDestroy 调用 [attach] / [detach]。
 */
object WebViewBaiduSearch {
    private const val TAG = "BaiduWebView"
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private const val PAGE_LOAD_TIMEOUT_MS = 12_000L
    private const val READY_WAIT_MAX_MS = 7_000L
    private const val POLL_INTERVAL_MS = 250L
    /** 就绪后确认结果条数稳定的轮询间隔（替代原先固定等 1s 再提取）。 */
    private const val STABLE_POLL_MS = 250L
    /** 稳定确认最多等待时长：页面条数持续变化时最多再等这么久就按当前 DOM 提取。 */
    private const val STABLE_WAIT_MAX_MS = 750L
    private const val MAX_EXTRACT_ITEMS = 12
    private const val BAIDU_HOME = "https://www.baidu.com/"

    private const val CAPTCHA_MESSAGE = "百度触发了安全验证/验证码，内置浏览器检索已跳过；请稍后重试或改用其它搜索服务"
    private const val NOT_ATTACHED_MESSAGE = "百度 WebView 尚未就绪（应用不在前台），请回到应用后重试"

    private val mutex = Mutex()
    private var activityRef: WeakReference<Activity>? = null
    private var webView: WebView? = null
    private var loadDeferred: CompletableDeferred<String>? = null
    /** 是否有检索正在占用 WebView（warmUp 期间不抢占）。 */
    @Volatile
    private var inUse = false

    /** MainActivity.onCreate 调用（主线程）。Activity 重建时销毁旧 WebView，避免泄漏。 */
    fun attach(activity: Activity) {
        val old = activityRef?.get()
        if (old != null && old !== activity) destroyWeb()
        activityRef = WeakReference(activity)
    }

    /**
     * 预热隐藏 WebView：提前创建实例并访问百度首页（建立连接 / Cookie / 渲染进程），
     * 让首条查询不必承担初始化开销。只应在「确定要联网检索」时调用（例如规划检索词期间），
     * 已有实例、正在检索或应用不在前台时直接返回；可安全重复调用。
     */
    fun warmUp() {
        val activity = activityRef?.get() ?: return
        if (activity.isFinishing || activity.isDestroyed || webView != null || inUse) return
        activity.runOnUiThread {
            val act = activityRef?.get() ?: return@runOnUiThread
            if (act.isFinishing || act.isDestroyed || webView != null || inUse) return@runOnUiThread
            runCatching {
                ensureWebView(act).loadUrl(BAIDU_HOME)
            }.onFailure { Log.w(TAG, "warmUp failed: ${it.message}") }
        }
    }

    /** MainActivity.onDestroy 调用（主线程）：取消进行中的加载并释放 WebView。 */
    fun detach(activity: Activity) {
        if (activityRef?.get() !== activity) return
        destroyWeb()
        activityRef = null
    }

    private fun destroyWeb() {
        val d = loadDeferred
        loadDeferred = null
        if (d != null && !d.isCompleted) d.complete("__DETACHED__")
        runCatching {
            webView?.let { w ->
                w.stopLoading()
                (w.parent as? ViewGroup)?.removeView(w)
                w.destroy()
            }
        }.onFailure { Log.w(TAG, "destroy webview: ${it.message}") }
        webView = null
        runCatching { CookieManager.getInstance().flush() }
    }

    /**
     * 执行一次百度搜索。返回的 [SearchSource.url] 暂为百度跳转链接（已升级 HTTPS），
     * 由 [WebSearchClient] 统一还原真实 URL、做相关性校验并按结果条数截断。
     */
    suspend fun search(query: String, count: Int): WebSearchResponse = mutex.withLock {
        val q = query.replace(Regex("\\s+"), " ").trim()
        if (q.isBlank()) return@withLock WebSearchResponse(false, message = "检索词为空")
        val started = System.currentTimeMillis()
        val activity = activityRef?.get()
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            return@withLock WebSearchResponse(false, message = NOT_ATTACHED_MESSAGE)
        }
        inUse = true
        try {
        withContext(Dispatchers.Main.immediate) {
            try {
                val web = ensureWebView(activity)
                val url = "https://www.baidu.com/s?wd=" + URLEncoder.encode(q, "UTF-8") + "&ie=utf-8"
                val loadStarted = System.currentTimeMillis()
                val loaded = loadAndAwait(web, url)
                val loadMs = System.currentTimeMillis() - loadStarted
                if (loaded == null) {
                    return@withContext WebSearchResponse(
                        false,
                        message = "百度（内置浏览器）页面加载超时，请稍后重试",
                        latencyMs = System.currentTimeMillis() - started,
                    )
                }
                if (loaded == "__DETACHED__") {
                    return@withContext WebSearchResponse(
                        false,
                        message = "百度（内置浏览器）已关闭，请重试",
                        latencyMs = System.currentTimeMillis() - started,
                    )
                }

                // 轮询等待结果节点出现；同时检测百度安全验证页
                val readyStarted = System.currentTimeMillis()
                val deadline = readyStarted + READY_WAIT_MAX_MS
                var ready = false
                var readyCount = 0
                while (System.currentTimeMillis() < deadline) {
                    val state = BaiduWebViewParser.parseState(evalJs(web, READY_JS))
                    if (state.captcha) return@withContext captchaFailure(started)
                    if (state.ready) {
                        ready = true
                        readyCount = state.count
                        break
                    }
                    delay(POLL_INTERVAL_MS)
                }
                // 就绪后确认结果条数稳定（最多再等 STABLE_WAIT_MAX_MS，通常只需一个 250ms 周期），
                // 替代原先固定等 1s 再提取；条数仍在增长就继续观察到稳定。
                if (ready) {
                    var prevCount = readyCount
                    val stableDeadline = System.currentTimeMillis() + STABLE_WAIT_MAX_MS
                    while (System.currentTimeMillis() < stableDeadline) {
                        delay(STABLE_POLL_MS)
                        val st = BaiduWebViewParser.parseState(evalJs(web, READY_JS))
                        if (st.captcha) return@withContext captchaFailure(started)
                        if (st.count > 0 && st.count == prevCount) break
                        prevCount = st.count
                    }
                }
                val readyMs = System.currentTimeMillis() - readyStarted
                val extractStarted = System.currentTimeMillis()
                val result = extractItems(web, count)
                val extractMs = System.currentTimeMillis() - extractStarted
                if (result.captcha) return@withContext captchaFailure(started)
                if (result.items.isEmpty()) {
                    return@withContext WebSearchResponse(
                        false,
                        message = if (ready) "百度（内置浏览器）结果页中未提取到网页结果"
                        else "百度（内置浏览器）未能在限定时间内渲染出搜索结果，请稍后重试",
                        latencyMs = System.currentTimeMillis() - started,
                    )
                }
                Log.i(TAG, "query done: load=${loadMs}ms ready=${readyMs}ms extract=${extractMs}ms items=${result.items.size} q=${q.take(24)}")
                WebSearchResponse(
                    ok = true,
                    sources = result.items.map { SearchSource(title = it.title, url = it.url, snippet = it.snippet) },
                    latencyMs = System.currentTimeMillis() - started,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "search failed: ${t.message}", t)
                WebSearchResponse(
                    false,
                    message = "百度（内置浏览器）检索异常：${t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName}",
                    latencyMs = System.currentTimeMillis() - started,
                )
            }
        }
        } finally {
            inUse = false
        }
    }

    private fun captchaFailure(started: Long): WebSearchResponse =
        WebSearchResponse(false, message = CAPTCHA_MESSAGE, latencyMs = System.currentTimeMillis() - started)

    private fun ensureWebView(activity: Activity): WebView {
        webView?.let { return it }
        val w = WebView(activity)
        w.setBackgroundColor(Color.TRANSPARENT)
        w.alpha = 0.01f // 必须保持「可见」才会正常渲染 JS，但肉眼不可见
        w.isFocusable = false
        w.isFocusableInTouchMode = false
        w.isVerticalScrollBarEnabled = false
        w.overScrollMode = ViewGroup.OVER_SCROLL_NEVER
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(false)
            setBuiltInZoomControls(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = DESKTOP_UA
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            // 仅保留百度自身 Cookie（用于结果页渲染），不接受第三方 Cookie，减少跨站跟踪面
            setAcceptThirdPartyCookies(w, false)
        }
        w.webChromeClient = WebChromeClient()
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
            override fun onPageFinished(view: WebView?, url: String?) {
                val d = loadDeferred
                if (d != null && !d.isCompleted) d.complete(url.orEmpty())
            }
        }
        // 挂到当前窗口（2px × 2px，右下角，肉眼不可见；不拦截正常交互）
        runCatching {
            activity.addContentView(
                w,
                FrameLayout.LayoutParams(2, 2, Gravity.BOTTOM or Gravity.END),
            )
        }.onFailure { Log.w(TAG, "attach webview failed: ${it.message}") }
        webView = w
        return w
    }

    private suspend fun loadAndAwait(web: WebView, url: String): String? {
        val d = CompletableDeferred<String>()
        loadDeferred = d
        web.loadUrl(url)
        val loaded = withTimeoutOrNull(PAGE_LOAD_TIMEOUT_MS) { d.await() }
        if (loadDeferred === d) loadDeferred = null
        if (loaded == null) runCatching { web.stopLoading() }
        return loaded
    }

    private suspend fun evalJs(web: WebView, js: String): String? = suspendCancellableCoroutine { cont ->
        runCatching {
            web.evaluateJavascript(js) { value -> if (cont.isActive) cont.resume(value) }
        }.onFailure {
            if (cont.isActive) cont.resume(null)
        }
    }

    private suspend fun extractItems(web: WebView, count: Int): BaiduWebViewParser.ExtractResult {
        val raw = evalJs(web, EXTRACT_JS)
        return BaiduWebViewParser.parseExtract(raw, (count + 5).coerceIn(6, MAX_EXTRACT_ITEMS))
    }

    /** 轮询就绪状态 + 验证码检测（结果节点存在时忽略正文里偶然出现的「验证码」字眼）。 */
    private val READY_JS = """
        (function(){
          function t(e){return e?(e.innerText||e.textContent||'').replace(/\s+/g,' ').trim():''}
          var h3=document.querySelectorAll('#content_left h3').length;
          var res=document.querySelectorAll('#content_left .result, #content_left .c-container').length;
          var title=document.title||'', href=location.href;
          var body=t(document.body).slice(0,300);
          var cap=/wappass\.baidu\.com|\/captcha/i.test(href) || /百度安全验证|安全验证/.test(title)
            || (h3===0 && res===0 && /请完成(安全)?验证|请输入图片验证码/.test(body));
          return JSON.stringify({ready:(h3>0||res>0)&&!cap,captcha:!!cap,h3:h3,res:res,title:title,href:href});
        })()
    """.trimIndent()

    /** 提取自然结果：标题 / 链接（a.href 为绝对地址）/ 摘要；广告与去重由 [BaiduWebViewParser] 处理。 */
    private val EXTRACT_JS = """
        (function(){
          function t(e){return e?(e.innerText||e.textContent||'').replace(/\s+/g,' ').trim():''}
          var h3s=document.querySelectorAll('#content_left h3');
          var boxes=document.querySelectorAll('#content_left .result, #content_left .c-container');
          var title=document.title||'', href=location.href;
          var body=t(document.body).slice(0,300);
          var cap=/wappass\.baidu\.com|\/captcha/i.test(href) || /百度安全验证|安全验证/.test(title)
            || (h3s.length===0 && boxes.length===0 && /请完成(安全)?验证|请输入图片验证码/.test(body));
          var r={captcha:!!cap,title:title,href:href,items:[]};
          function push(title,href,snip){
            if(!href||r.items.length>=12)return;
            r.items.push({title:(title||'').slice(0,100),href:String(href).slice(0,300),snip:(snip||'').slice(0,160)});
          }
          for(var i=0;i<h3s.length && r.items.length<12;i++){
            var h=h3s[i], a=h.querySelector('a')||h.closest('a'); if(!a)continue;
            var box=h.closest('.result,.c-container,[class*="result"]')||h.parentElement.parentElement;
            push(t(h), a.href||a.getAttribute('href')||'', t(box));
          }
          if(r.items.length===0){
            for(var j=0;j<boxes.length && r.items.length<8;j++){
              var c=boxes[j], aa=c.querySelector('h3 a')||c.querySelector('a'); if(!aa)continue;
              push(t(c.querySelector('h3'))||t(aa), aa.href||aa.getAttribute('href')||'', t(c));
            }
          }
          return JSON.stringify(r);
        })()
    """.trimIndent()
}
