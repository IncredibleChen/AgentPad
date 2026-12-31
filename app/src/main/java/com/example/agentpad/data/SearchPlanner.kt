package com.example.agentpad.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * LLM 检索规划：先让模型把用户问题改写成 1~4 条「搜索引擎友好」的短检索式，再执行联网检索。
 *
 * 背景（实测必应中文直连）：必应对「地域词 + 多个泛化词」的查询会降级为城市实体页——
 * 「上海 AI 发展现状」「上海AI发展2025」「上海人工智能政策2024」「上海市人工智能产业现状」全部返回同一批
 * 泛上海页面；而「上海人工智能」「上海人工智能实验室」「人工智能 发展现状」「AI 发展现状」返回正常结果。
 * 因此规划规则的核心是：短（≤3 个词）、实体化、把地域与主题拆开、不要叠加多个泛化词。
 *
 * [parse] 为纯函数，便于单测；模型输出不是合法 JSON 时返回 [Plan.Failed]，由调用方回退静态规则。
 */
object SearchPlanner {
    const val MAX_QUERIES = 4
    const val MAX_QUERY_CHARS = 40

    sealed interface Plan {
        data class Queries(val queries: List<String>) : Plan
        data object NoSearch : Plan
        data object Failed : Plan
    }

    const val SYSTEM_PROMPT: String = """你是联网检索规划器。根据用户问题设计 1~4 条互补的网页检索式，只输出一个 JSON 对象，不要解释，不要调用工具。

检索式硬性要求：
1. 短：每条 1~3 个词（共 2~12 个字），词之间用空格分隔；不要整句提问，不要标点。
2. 具体：优先用实体、机构名、政策名、产品型号、人名、地名、英文原名；把缩写和口语换成正式说法（如 AI 改成 人工智能）。
3. 严禁叠加多个泛化词：不要写「地域 + 现状 / 发展 / 政策 / 趋势 / 年份」这类组合（搜索引擎会把它降级成城市百科页）。
4. 互补拆分，通常 3 条：
   - 一条「地域 + 核心主题」的短实体短语（如「杭州 电商」）；
   - 一条不含地域的「主题 + 1 个具体词」（如「人工智能 发展现状」）；
   - 一条英文或权威实体（如「AI 发展趋势」「上海人工智能实验室」）。
5. 若问题不需要联网（闲聊、计算、翻译、润色），输出 need_search=false 且 queries 为空数组。

输出格式（仅此 JSON，不要代码块）：{"need_search": true, "queries": ["检索式1", "检索式2", "检索式3"]}"""

    fun userPrompt(question: String, prevQuestion: String?): String {
        val q = question.replace(Regex("\\s+"), " ").trim().take(600)
        val prev = prevQuestion?.replace(Regex("\\s+"), " ")?.trim()?.take(200)
        return buildString {
            if (!prev.isNullOrBlank() && prev != q) append("上一轮用户问题（仅供理解指代）：").append(prev).append('\n')
            append("本轮用户问题：").append(q)
        }
    }

    /** 解析模型输出：只接受可识别的检索计划；兼容 ```json 代码块、前后解释文字、顶层数组。 */
    fun parse(raw: String): Plan {
        val text = raw.trim()
        if (text.isEmpty()) return Plan.Failed
        val obj = extractJsonObject(text)
        if (obj != null) {
            val need = when (val rawNeed = obj.opt("need_search")) {
                is Boolean -> rawNeed
                is String -> rawNeed.equals("true", ignoreCase = true)
                else -> true
            }
            val queries = sanitize(obj.optJSONArray("queries"))
            if (!need && queries.isEmpty()) return Plan.NoSearch
            return if (queries.isEmpty()) Plan.Failed else Plan.Queries(queries)
        }
        // 顶层数组（部分模型会直接给 ["q1","q2"]）
        val arr = extractJsonArray(text)
        if (arr != null) {
            val queries = sanitize(arr)
            if (queries.isNotEmpty()) return Plan.Queries(queries)
        }
        return Plan.Failed
    }

    private fun sanitize(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = LinkedHashSet<String>()
        for (i in 0 until arr.length()) {
            val q = cleanQuery(arr.optString(i)) ?: continue
            out.add(q)
            if (out.size >= MAX_QUERIES) break
        }
        return out.toList()
    }

    /** 单条检索式清洗：去列表前缀、引号、换行，压缩空白，限长；空串/过短返回 null。 */
    internal fun cleanQuery(raw: String): String? {
        var s = raw.lineSequence().firstOrNull()?.trim().orEmpty()
        s = s.replace(Regex("^(?:\\d+[.、)]|[-*•])\\s*"), "")
        s = s.trim('"', '\'', '“', '”', '「', '」', '`', '。', '，', ',', ';', '；')
        s = s.replace(Regex("\\s+"), " ").trim()
        if (s.length < 2) return null
        if (s.length > MAX_QUERY_CHARS) s = s.take(MAX_QUERY_CHARS).trim()
        return s.ifBlank { null }
    }

    private fun extractJsonObject(text: String): JSONObject? {
        var from = 0
        while (true) {
            val start = text.indexOf('{', from)
            if (start < 0) return null
            // 从最远的 '}' 往回尝试，兼容 JSON 前后还跟着解释文字
            var end = text.lastIndexOf('}')
            while (end > start) {
                val candidate = text.substring(start, end + 1)
                val obj = runCatching { JSONObject(candidate) }.getOrNull()
                if (obj != null && (obj.has("queries") || obj.has("need_search"))) return obj
                end = text.lastIndexOf('}', end - 1)
            }
            from = start + 1
        }
    }

    private fun extractJsonArray(text: String): JSONArray? {
        val start = text.indexOf('[')
        val end = text.lastIndexOf(']')
        if (start < 0 || end <= start) return null
        return runCatching { JSONArray(text.substring(start, end + 1)) }.getOrNull()
    }
}
