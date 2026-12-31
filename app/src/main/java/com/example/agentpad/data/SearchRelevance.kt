package com.example.agentpad.data

/**
 * 检索结果相关性校验：识别并丢弃「搜索引擎把查询降级为地域泛化结果」的场景。
 *
 * 实测必应中文（直连网页结果页）对「地域词 + 泛化主题词」的查询会返回城市实体页
 * （政府门户 / 百科 / 地图 / 旅游攻略），且不含任何主题词：例如「上海 AI 发展现状」
 * 与「上海AI发展现状」「上海人工智能发展现状」返回完全相同的泛地域页面，
 * 换成「上海人工智能」「上海人工智能实验室」才返回实验室、政策文件等。
 * 这类结果若原样注入上下文，模型会被要求按 [n] 引用与问题无关的来源。
 *
 * 判定规则（纯函数，便于单测）：
 * 1. 把查询拆成「地域锚点」（行政区划 / 国家名）与「主题词」，剔除「最新 / 进展 / 现状 / 发展」等泛化后缀；
 * 2. 仅当查询带地域锚点时启用过滤：每条结果的标题 + 摘要 + 站点命中任一主题词才算相关，地域词本身不算相关证据；
 * 3. 一条都没命中 → 判定为被降级（degraded），全部丢弃；部分命中 → 只保留命中的结果。
 *    查询不带地域锚点时不做过滤（同义改写 / 缩写 / 版本号写法差异无法可靠判定，避免误杀）。
 *
 * 词表不完整时只会少判降级（放行），不会凭空丢弃结果。
 */
internal object SearchRelevance {
    data class Verdict(
        val kept: List<SearchSource>,
        val dropped: Int,
        val degraded: Boolean,
        val topicTerms: List<String> = emptyList(),
        val regionTerms: List<String> = emptyList(),
    )

    internal data class Term(val display: String, val key: String, val region: Boolean)

    private val BOUNDARY_RE = Regex("(?<=[\\p{IsHan}])(?=[A-Za-z0-9])|(?<=[A-Za-z0-9])(?=[\\p{IsHan}])")
    private val SPLIT_RE = Regex("[\\s,，、;；。!！?？:：/\\\\|()（）\\[\\]【】\"“”'‘’]+")

    /** 泛化 / 时效类后缀：不承载检索主题，匹配相关性时忽略；长词在前逐层剥离。 */
    private val SOFT_SUFFIXES = listOf(
        "最新进展", "最新动态", "最新消息", "最新新闻", "最新", "进展", "动态", "消息", "新闻",
        "现状", "情况", "趋势", "发展", "分析", "报告", "资料", "介绍", "评测", "教程",
        "官方", "使用", "对比", "常见问题", "相关问题", "相关内容", "是什么", "有哪些", "怎么样",
    )

    /** 行政区划（省 / 直辖市 / 自治区 / 特别行政区）、主要城市与常见国家，用于识别地域锚点。 */
    private val REGION_WORDS = setOf(
        "北京", "上海", "天津", "重庆", "河北", "山西", "辽宁", "吉林", "黑龙江", "江苏", "浙江", "安徽",
        "福建", "江西", "山东", "河南", "湖北", "湖南", "广东", "海南", "四川", "贵州", "云南", "陕西",
        "甘肃", "青海", "台湾", "内蒙古", "广西", "西藏", "宁夏", "新疆", "香港", "澳门",
        "广州", "深圳", "杭州", "南京", "苏州", "成都", "武汉", "西安", "郑州", "长沙", "青岛", "宁波",
        "厦门", "福州", "济南", "合肥", "昆明", "沈阳", "大连", "哈尔滨", "长春", "石家庄", "太原", "南昌",
        "贵阳", "南宁", "兰州", "乌鲁木齐", "呼和浩特", "银川", "西宁", "拉萨", "海口", "三亚", "无锡",
        "佛山", "东莞", "珠海", "温州", "泉州",
        "中国", "美国", "日本", "韩国", "英国", "法国", "德国", "印度", "新加坡",
    )
    private val REGION_SUFFIXES = listOf("特别行政区", "自治区", "市", "省")

    private val ASCII_ALNUM = Regex("[a-z0-9]+")
    private val NON_ALNUM = Regex("[^a-z0-9]")

    /** 日期 / 年份类词里的单位字：「2025」「2024年」「2025年12月」不承载主题语义，不能作为相关性证据。 */
    private val DATE_UNIT_CHARS = setOf('年', '月', '日', '号', '季', '度', '周', '天')

    /**
     * 评估一次检索的返回结果：
     * 仅当查询带地域锚点时启用过滤——命中主题词的结果保留；全部未命中判定为地域泛化降级并丢弃；
     * 不带地域锚点的查询原样放行（避免同义改写 / 版本号写法差异被误杀）。
     */
    fun evaluate(query: String, sources: List<SearchSource>): Verdict {
        val terms = parseTerms(query)
        val regions = terms.filter { it.region }
        val topics = terms.filter { !it.region }
        val topicNames = topics.map { it.display }
        val regionNames = regions.map { it.display }
        if (sources.isEmpty() || regions.isEmpty() || topics.isEmpty()) {
            return Verdict(sources, 0, degraded = false, topicTerms = topicNames, regionTerms = regionNames)
        }
        val kept = sources.filter { src ->
            val hay = haystack(src)
            topics.any { matchesTerm(it.key, hay) }
        }
        if (kept.isNotEmpty()) {
            return Verdict(kept, sources.size - kept.size, degraded = false, topicTerms = topicNames, regionTerms = regionNames)
        }
        return Verdict(emptyList(), dropped = sources.size, degraded = true, topicTerms = topicNames, regionTerms = regionNames)
    }

    /** 把查询拆成词项：中英文边界切分 → 去标点 → 剥泛化后缀 → 拆分「地域 + 主题」复合词。 */
    internal fun parseTerms(query: String): List<Term> {
        val normalized = BOUNDARY_RE.replace(query.trim(), " ")
        val out = LinkedHashSet<Term>()
        for (raw in normalized.split(SPLIT_RE)) {
            var text = raw.trim()
            if (text.length < 2) continue
            // 逐层剥离泛化后缀（「发展现状」→「发展」→ 空 → 丢弃）
            var changed = true
            while (changed && text.isNotEmpty()) {
                changed = false
                for (suf in SOFT_SUFFIXES) {
                    if (text.length >= suf.length && text.endsWith(suf)) {
                        text = text.dropLast(suf.length)
                        changed = true
                    }
                }
            }
            if (text.length < 2) continue
            // 纯数字 / 年份月份（2025、2024年）不能当主题证据：实测工具查询「上海AI发展2025」时，
            // 百度百科「上海市」摘要里的「2025年末」会让泛地域页面通过校验，必须剔除。
            // 含字母的型号（Qwen3.5、5G、V4）不受影响。
            if (text.any { it.isDigit() } && text.none { it.isLetter() && it !in DATE_UNIT_CHARS }) continue
            val key = text.lowercase()
            // 整词就是地域（含「上海市 / 内蒙古自治区」等写法）
            val stem = regionStemOf(key)
            if (stem != null) {
                out.add(Term(text, stem, region = true))
                continue
            }
            // 复合词「上海人工智能」「北京人工智能」：拆出地域锚点 + 剩余主题词
            val prefix = REGION_WORDS.filter { key.startsWith(it) && key.length - it.length >= 2 }.maxByOrNull { it.length }
            if (prefix != null) {
                out.add(Term(prefix, prefix, region = true))
                // 「上海市人工智能产业」去掉「上海」后还剩「市人工智能产业」，先剥掉紧邻的行政区划字
                val rest = text.substring(prefix.length).trimStart('市', '省', '区', '县')
                if (rest.length >= 2) out.add(Term(rest, rest.lowercase(), region = false))
            } else {
                out.add(Term(text, key, region = false))
            }
        }
        return out.toList()
    }

    /** 词项是否出现在小写化的文本中：英文缩写按词边界、长英文/版本号容忍分隔符、中文按整词或二元组。 */
    internal fun matchesTerm(key: String, haystackLower: String): Boolean {
        if (key.isBlank()) return false
        val cjk = key.filter { it.code in 0x4E00..0x9FFF }
        if (cjk.isEmpty()) {
            // 短英文缩写（AI / 5G / NPU）必须按词边界匹配，避免命中 Shanghai / baidu 里的 "ai"
            if (key.length <= 3 && ASCII_ALNUM.matches(key)) {
                return Regex("(?<![a-z0-9])" + Regex.escape(key) + "(?![a-z0-9])").containsMatchIn(haystackLower)
            }
            // 长英文 / 版本号（qwen3.5 / deepseek）：去掉点号、连字符后做包含匹配，容忍写法差异
            val normKey = key.replace(NON_ALNUM, "")
            if (normKey.isEmpty()) return false
            return haystackLower.replace(NON_ALNUM, "").contains(normKey)
        }
        if (cjk.length <= 2) return haystackLower.contains(cjk)
        // 3 字以上中文词：至少命中一半的二元组才算相关（容忍「产业发展现状」这类搭配差异，
        // 同时避免「人工智能政策」被「人工（汉语词汇）_百度百科」这种只含「人工」的词典页误判为命中）
        val grams = (0 until cjk.length - 1).map { cjk.substring(it, it + 2) }
        val hits = grams.count { haystackLower.contains(it) }
        return hits >= (grams.size + 1) / 2
    }

    /**
     * 去掉查询里的地域锚点词，得到纯主题检索式（用于必应降级后的重试）：
     * 「上海 AI 发展现状」→「AI 发展现状」；「上海市人工智能产业」→「人工智能产业」。
     * 查询不含地域词、或去掉后过短时返回 ""。
     */
    fun stripRegionWords(query: String): String {
        val regions = parseTerms(query).filter { it.region }.map { it.key }.distinct()
        if (regions.isEmpty()) return ""
        var s = query
        for (r in regions) {
            s = Regex(Regex.escape(r) + "(?:特别行政区|自治区|市|省)?").replace(s, " ")
        }
        s = s.replace(Regex("\\s+"), " ").trim().trim(',', '，', '、', '：', ':')
        return if (s.length < 2 || s == query.trim()) "" else s
    }

    private fun regionStemOf(key: String): String? {
        if (key in REGION_WORDS) return key
        for (suffix in REGION_SUFFIXES) {
            if (key.length > suffix.length && key.endsWith(suffix)) {
                val stem = key.dropLast(suffix.length)
                if (stem in REGION_WORDS) return stem
            }
        }
        return null
    }

    private fun haystack(src: SearchSource): String = (src.title + " " + src.snippet + " " + src.site).lowercase()
}
