package com.example.agentpad

import android.util.Log
import com.example.agentpad.data.AppSettings
import com.example.agentpad.data.DeepSearch
import com.example.agentpad.data.DeepSearchResponse
import com.example.agentpad.data.SearchSource
import com.example.agentpad.data.WebSearchClient
import com.example.agentpad.data.WebSearchResponse
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 一次联网检索 / 深研检索的结果与展示元信息。 */
data class ChatSearchOutcome(
    val label: String,
    val ok: Boolean,
    val sources: List<SearchSource>,
    val context: String,
    val message: String,
    val failedCount: Int,
    val queryCount: Int,
    val useDeep: Boolean,
)

/**
 * 联网检索编排：多引擎并行扇出（直连 + API）、深研聚合、状态流更新与参考资料块构造。
 * 从 AppViewModel.startStream 抽离，使对话编排只关心「要不要联网 / 拿到什么资料」。
 */
class ChatSearchCoordinator(
    private val searchClient: WebSearchClient,
    private val updateState: ((AppUiState) -> AppUiState) -> Unit,
) {
    suspend fun execute(webQuery: String, queries: List<String>, settings: AppSettings): ChatSearchOutcome {
        val useDeep = queries.size > 1 || settings.searchDeep
        val firstQuery = queries.firstOrNull() ?: webQuery
        val startedAt = System.currentTimeMillis()
        updateState {
            it.copy(
                searching = true,
                searchStatus = if (useDeep) "正在检索 • ${queries.size} 组查询（${firstQuery.take(24)}）"
                else "正在联网检索 • ${firstQuery.take(28)}",
            )
        }
        var ok = true
        var sources = emptyList<SearchSource>()
        var context = ""
        var message = ""
        var failedCount = 0
        var queryCount = queries.size.coerceAtLeast(1)
        // 多引擎并行：必应直连 / 360 直连 / 已填 Key 的 API 服务一起查，结果按 URL 去重合并
        val engines = settings.searchEnginesForRequest()
        if (useDeep) {
            val r = runCatching {
                searchClient.searchDeepAll(
                    engines = engines,
                    queries = queries,
                    count = settings.searchCount,
                    extract = settings.searchExtract,
                    onProgress = { done, total ->
                        val elapsed = (System.currentTimeMillis() - startedAt) / 1000
                        updateState { s -> s.copy(searchStatus = "正在检索 • $done/$total 组查询 • 已用 ${elapsed}s") }
                    },
                    onPhase = { phase ->
                        updateState { s -> s.copy(searchStatus = "$phase • 已用 ${(System.currentTimeMillis() - startedAt) / 1000}s") }
                    },
                )
            }.getOrElse {
                DeepSearchResponse(false, queries, message = it.message?.takeIf { m -> m.isNotBlank() } ?: "检索异常")
            }
            ok = r.ok
            sources = r.sources
            context = DeepSearch.buildDeepResearchContext(r.queries, r.sources, r.failedQueries)
            message = r.message
            failedCount = r.failedQueries.size
            queryCount = r.queries.size
        } else {
            val r = runCatching {
                searchClient.searchAll(
                    engines = engines,
                    query = firstQuery,
                    count = settings.searchCount,
                    extract = settings.searchExtract,
                    onPhase = { phase ->
                        updateState { s -> s.copy(searchStatus = "$phase • 已用 ${(System.currentTimeMillis() - startedAt) / 1000}s") }
                    },
                )
            }.getOrElse {
                WebSearchResponse(false, message = it.message?.takeIf { m -> m.isNotBlank() } ?: "检索异常")
            }
            ok = r.ok
            sources = r.sources
            context = buildContext(firstQuery, r.sources)
            message = r.message
        }
        updateState { it.copy(searching = false, searchStatus = "") }
        Log.i(
            TAG,
            "search done mode=${if (useDeep) "deep" else "single"} totalMs=${System.currentTimeMillis() - startedAt} ok=$ok sources=${sources.size} queries=$queryCount failed=$failedCount",
        )
        return ChatSearchOutcome(
            label = if (useDeep) "深研检索" else "联网检索",
            ok = ok,
            sources = sources,
            context = context,
            message = message,
            failedCount = failedCount,
            queryCount = queryCount,
            useDeep = useDeep,
        )
    }

    companion object {
        const val TAG = "SearchTiming"

        /** 把检索结果整理为带编号的参考资料块，随系统提示词一同发送。 */
        fun buildContext(query: String, sources: List<SearchSource>): String {
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
            return buildString {
                append("【联网检索资料】\n")
                append("检索时间：$stamp；检索词：$query。以下为实时搜索返回的资料，可能不完整、过时或互相冲突，请把它当作参考依据而非绝对事实：\n")
                append("- 与问题相关的部分优先依据资料作答，并在对应句末用 [1]、[2] 这样的编号标注来源，不要编造不存在的编号。\n")
                append("- 资料不足以回答时，请明确说明哪些部分没有找到依据，再给出基于常识的建议。\n")
                append("- 不要原样复述本段说明或资料清单，除非用户明确要求。\n\n")
                sources.forEachIndexed { i, s ->
                    append("[${i + 1}] ${s.title.ifBlank { s.url }}\n")
                    val meta = listOf(s.site, s.publishedAt).filter { it.isNotBlank() }.joinToString(" · ")
                    if (meta.isNotBlank()) append("站点/时间：$meta\n")
                    append("链接：${s.url}\n")
                    if (s.snippet.isNotBlank()) append("摘要：${s.snippet.take(320)}\n")
                    if (s.content.isNotBlank()) append("正文节选：${s.content.take(700)}\n")
                    append("\n")
                }
            }.trim()
        }
    }
}
