package com.example.agentpad.data

import java.net.URI
import java.text.SimpleDateFormat

/** 深研检索中单次查询的结果，供聚合去重使用。 */
data class DeepSearchQueryResult(
    val query: String,
    val ok: Boolean,
    val sources: List<SearchSource>,
    val message: String = "",
)

/** 深研检索的聚合结果：多查询、去重后的来源、失败查询与错误信息。 */
data class DeepSearchResponse(
    val ok: Boolean,
    val queries: List<String> = emptyList(),
    val sources: List<SearchSource> = emptyList(),
    val failedQueries: List<String> = emptyList(),
    val message: String = "",
    val latencyMs: Long = 0L,
)

/**
 * 深研模式（Deep Research）的纯逻辑：
 * 1. 把一个复杂提问拆成多个互补检索词；
 * 2. 把多组检索结果按原文链接归一化去重、合并最丰富内容并重新编号；
 * 3. 构造带编号、要求交叉印证和 [n] 脚标的资料块。
 * 全部为纯函数，便于单元测试。
 */
object DeepSearch {
    const val MAX_QUERIES = 4
    const val MAX_QUERY_CHARS = 100

    /** 并列/对比结构切分：中文逗号、顿号、分号、换行，以及「和/与/以及/对比/区别/vs」。 */
    private val SPLIT_RE = Regex(
        "[,，;；、\\n]+|\\s+(?:和|与|以及|对比|区别|vs\\.?|versus)\\s+|(?:对比|区别|相比)\\s*",
        RegexOption.IGNORE_CASE,
    )

    /** 通用角度补充后缀，不针对特定领域，覆盖进展/官方/评测/用法/问题五类视角。 */
    private val ANGLE_SUFFIXES = listOf(
        "最新 进展",
        "官方 资料",
        "评测 对比",
        "使用 教程",
        "常见问题",
    )

    private val STOP_WORDS = setOf(
        "请", "帮我", "给我", "一下", "一下吧", "需要", "想要", "什么", "怎么", "如何", "为什么", "哪些", "哪个",
        "是否", "可以", "能否", "有没有", "的", "了", "吗", "呢", "吧", "和", "与", "及", "以及", "或", "还是",
        "在", "是", "有", "为", "对", "把", "被", "并", "也", "都", "很", "最", "一个", "一些", "关于", "介绍",
        "详细", "完整", "当前", "现在", "今天", "最近", "a", "an", "the", "of", "for", "to", "in", "on", "and", "or", "is", "are",
    )

    /** 生成主检索词：仅当追问带指代/承接信号（很短或以「它 / 这个 / 还有…」开头）时才拼接上一轮用户问题，避免检索脱离上下文。 */
    fun buildBaseQuery(text: String, history: List<ChatMessage>): String? {
        val prev = history.lastOrNull { it.role == Role.USER && it.content.isNotBlank() }?.content
        val combined = SearchQuery.withHistoryContext(text, prev)
        if (combined.isBlank()) return null
        return truncate(combined)
    }

    /**
     * 将一次提问拆为多个互补检索词（最多 [maxQueries] 条）：
     * 第 1 条永远是主查询，随后按并列结构拆分子句，再按通用视角补充；全部去重、限长。
     */
    fun planSearchQueries(
        question: String,
        history: List<ChatMessage> = emptyList(),
        maxQueries: Int = MAX_QUERIES,
    ): List<String> {
        val base = buildBaseQuery(question, history) ?: return emptyList()
        val limit = maxQueries.coerceIn(1, 6)
        val out = LinkedHashSet<String>()
        out.add(base)

        // 1) 并列/对比结构：拆出各子主题，短子句补主查询语境
        val parts = SPLIT_RE.split(base)
            .map { it.trim().trim('?', '？', '。', '！', '!', '.') }
            .filter { it.length >= 4 && !out.contains(it) }
        for (p in parts) {
            if (out.size >= limit) break
            val q = if (p.length < 14) "$base $p" else p
            out.add(truncate(q))
        }

        // 2) 通用视角补充：提取核心主题词，覆盖最新/官方/评测/教程/问题
        if (out.size < limit) {
            val core = extractCoreTopic(base)
            if (core.isNotBlank()) {
                for (suffix in ANGLE_SUFFIXES) {
                    if (out.size >= limit) break
                    val q = truncate("$core $suffix")
                    if (q !in out) out.add(q)
                }
            }
        }
        return out.toList()
    }

    /** 提取核心主题词（去疑问词与停用词，保留前 3 个有意义片段）。 */
    fun extractCoreTopic(query: String): String {
        val cleaned = query.replace(Regex("[,，;；、。！？!?.\\n]"), " ").replace(Regex("\\s+"), " ")
        val words = cleaned.split(' ').map { it.trim() }.filter { it.isNotBlank() }
        val kept = words.filterNot { it.lowercase() in STOP_WORDS }
        val tokens = (kept.ifEmpty { words }).take(3).joinToString(" ")
        return truncate(tokens, 48)
    }

    /**
     * 聚合多组检索结果：按原文链接归一化去重，相同链接保留信息更丰富的一条，
     * 优先展示被多组查询命中的来源，最后重新编号 1..N。
     */
    fun aggregateSources(runs: List<DeepSearchQueryResult>): List<SearchSource> {
        val merged = LinkedHashMap<String, Pair<SearchSource, Int>>()
        for (run in runs) {
            if (!run.ok) continue
            for (src in run.sources) {
                val key = normalizeUrl(src.url)
                if (key.isBlank()) continue
                val prev = merged[key]
                if (prev == null) {
                    merged[key] = src to 1
                } else {
                    val (old, hits) = prev
                    val best = if (richness(src) >= richness(old)) {
                        src.copy(
                            title = src.title.ifBlank { old.title },
                            site = src.site.ifBlank { old.site },
                            snippet = longest(src.snippet, old.snippet),
                            publishedAt = src.publishedAt.ifBlank { old.publishedAt },
                            content = longest(src.content, old.content),
                        )
                    } else {
                        old.copy(
                            snippet = longest(old.snippet, src.snippet),
                            publishedAt = old.publishedAt.ifBlank { src.publishedAt },
                            content = longest(old.content, src.content),
                        )
                    }
                    merged[key] = best to (hits + 1)
                }
            }
        }
        return merged.values
            .sortedWith(
                compareByDescending<Pair<SearchSource, Int>> { it.second }
                    .thenByDescending { richness(it.first) },
            )
            .mapIndexed { i, (src, _) -> src.copy(index = i + 1) }
    }

    /**
     * 聚合后的裁剪：同一站点最多保留 [maxPerSite] 条、总数不超过 [maxTotal]，保持原有排序并重新编号。
     * 实测「上海AI发展现况」经 4 组检索 × 3 引擎聚合出 59 条来源（其中 shlab.org.cn 占 9 条、
     * 还混入旅游/地图/城市百科页），既超出本地模型上下文容量，也让 [n] 引用编号失去意义；
     * 按站点配额裁剪后只保留最有代表性的来源。
     */
    fun diversifySources(sources: List<SearchSource>, maxTotal: Int, maxPerSite: Int = 2): List<SearchSource> {
        if (sources.isEmpty() || maxTotal <= 0) return emptyList()
        val perSite = HashMap<String, Int>()
        val out = ArrayList<SearchSource>(minOf(maxTotal, sources.size))
        for (s in sources) {
            if (out.size >= maxTotal) break
            val host = hostKey(s)
            val used = perSite[host] ?: 0
            if (used >= maxPerSite) continue
            perSite[host] = used + 1
            out.add(s.copy(index = out.size + 1))
        }
        return out
    }

    private fun hostKey(s: SearchSource): String {
        val norm = normalizeUrl(s.url)
        return Regex("^https?://([^/]+)").find(norm)?.groupValues?.get(1)
            ?: s.site.lowercase().removePrefix("www.").ifBlank { "unknown" }
    }

    /** URL 归一化：小写协议/主机、去掉 fragment 与常见跟踪参数、去 www./m. 前缀与末尾斜杠。 */
    fun normalizeUrl(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return ""
        return runCatching {
            val u = URI(trimmed)
            if (u.host.isNullOrBlank()) return@runCatching ""
            val host = u.host.lowercase().removePrefix("www.").removePrefix("m.")
            val port = if (u.port in 1..65535 && u.port != 80 && u.port != 443) ":${u.port}" else ""
            val query = u.query.orEmpty()
                .split('&')
                .filter { part ->
                    val k = part.substringBefore('=').lowercase()
                    k !in TRACKING_PARAMS && part.isNotBlank()
                }
                .sorted()
                .joinToString("&")
            val path = u.path.orEmpty().trimEnd('/')
            "https://$host$port$path" + if (query.isNotBlank()) "?$query" else ""
        }.getOrElse {
            // 非严格 URI（如含中文路径/下划线主机）：仅做去参数、去 fragment、小写域名
            val noFrag = trimmed.substringBefore('#')
            val host = Regex("^https?://([^/]+)", RegexOption.IGNORE_CASE)
                .find(noFrag)?.groupValues?.get(1)?.lowercase()?.removePrefix("www.").orEmpty()
            val path = noFrag.substringAfter("://").substringAfter('/', "").substringBefore('?').trimEnd('/')
            val query = noFrag.substringAfter('?', "")
                .split('&').filter { it.isNotBlank() && it.substringBefore('=').lowercase() !in TRACKING_PARAMS }
                .sorted().joinToString("&")
            if (host.isBlank()) "" else "https://$host/$path" + if (query.isNotBlank()) "?$query" else ""
        }
    }

    /** 构造深研资料块：列出所有检索词与聚合来源，要求交叉印证、指出冲突并给出 [n] 脚标。 */
    fun buildDeepResearchContext(
        queries: List<String>,
        sources: List<SearchSource>,
        failedQueries: List<String> = emptyList(),
    ): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
        return buildString {
            append("【深研模式 · 联网检索资料】\n")
            append("检索时间：$stamp；共执行 ${queries.size} 组检索词：\n")
            queries.forEachIndexed { i, q -> append("${i + 1}. $q\n") }
            if (failedQueries.isNotEmpty()) {
                append("其中 ${failedQueries.size} 组检索失败，以下依据其余成功结果整理。\n")
            }
            append("\n以下是多组检索去重合并后的实时资料，可能不完整、过时或互相冲突，请作为参考依据而非绝对事实：\n")
            append("- 请先综合多个来源作答：一致结论可合并 [1][3]，存在冲突时明确指出不同来源的说法与出处。\n")
            append("- 每个关键事实、数据或引述句末必须用 [n] 标注来源编号；只使用下方实际存在的编号，不得编造。\n")
            append("- 可在正文中用 [n](原文链接) 的形式直接内嵌可点击的原文链接。\n")
            append("- 资料不足以回答时明确说明哪些部分没有依据，再给出基于常识的建议。\n")
            append("- 不要原样复述本说明或资料清单。\n\n")
            sources.forEach { s ->
                append("[${s.index}] ${s.title.ifBlank { s.url }}\n")
                val meta = listOf(s.site, s.publishedAt).filter { it.isNotBlank() }.joinToString(" · ")
                if (meta.isNotBlank()) append("站点/时间：$meta\n")
                append("原文链接：${s.url}\n")
                if (s.snippet.isNotBlank()) append("摘要：${s.snippet.take(320)}\n")
                if (s.content.isNotBlank()) append("正文节选：${s.content.take(700)}\n")
                append("\n")
            }
        }.trim()
    }

    private fun richness(s: SearchSource): Int = s.content.length * 2 + s.snippet.length + s.title.length

    private fun longest(a: String, b: String): String = if (a.length >= b.length) a else b

    private fun truncate(s: String, max: Int = MAX_QUERY_CHARS): String =
        s.replace(Regex("\\s+"), " ").trim().take(max)

    private val TRACKING_PARAMS = setOf(
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
        "fbclid", "gclid", "spm", "from", "ref", "share_token",
    )
}
