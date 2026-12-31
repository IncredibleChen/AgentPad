package com.example.agentpad.data

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** 本地模型发起的一次工具调用（arguments 为 JSON 对象字符串）。 */
data class LocalToolCall(
    val id: String,
    val name: String,
    val arguments: String,
    /** 本轮该工具结果可占用的 token 预算（由本地引擎按 ctx / 已用 prompt 动态计算；远程或空值为默认）。 */
    val tokenBudget: Int? = null,
)

/**
 * 本地模型内置工具：不依赖远程 API，由引擎在工具调用循环里执行并把结果回填给模型。
 * - get_current_time：当前本地日期 / 时间 / 星期 / 时区
 * - calculate：安全数学表达式求值（不使用 eval）
 * - web_search：复用「设置 → 联网搜索」的检索服务（随会话「联网」开关按需暴露）
 */
object LocalTools {
    const val GET_TIME = "get_current_time"
    const val CALCULATE = "calculate"
    const val WEB_SEARCH = "web_search"

    const val INVALID_ARGS_ERROR = "工具参数不是合法 JSON，请修正后重试"

    /** 解析工具参数：空参数按 {} 处理；非法 JSON 返回 null，由调用方把明确错误返回给模型。 */
    internal fun parseToolArgs(argsJson: String): JSONObject? =
        runCatching { JSONObject(argsJson.ifBlank { "{}" }) }.getOrNull()

    private val toolLabels = mapOf(
        GET_TIME to "当前时间",
        CALCULATE to "计算器",
        WEB_SEARCH to "联网搜索",
        "list_documents" to "列出文档",
        "open_document" to "打开文档",
        "read_document" to "读取文档",
        "propose_edits" to "直接修改文档",
        "create_document" to "创建文档",
        "export_document" to "导出文档",
    )

    fun labelOf(name: String): String = toolLabels[name] ?: name

    /** 供 chat template 使用的 OpenAI tools JSON；[includeWebSearch] 仅在会话联网且配置了搜索 Key 时为 true。 */
    fun specsJson(includeWebSearch: Boolean): String {
        val tools = JSONArray()
        tools.put(
            toolSpec(
                name = GET_TIME,
                description = "获取当前本地日期、时间、星期与时区。",
                properties = JSONObject(),
                required = emptyList(),
            ),
        )
        tools.put(
            toolSpec(
                name = CALCULATE,
                description = "计算数学表达式，支持 + - * / % ^、括号及常用函数。",
                properties = JSONObject().put(
                    "expression",
                    JSONObject()
                        .put("type", "string")
                        .put("description", "数学表达式"),
                ),
                required = listOf("expression"),
            ),
        )
        if (includeWebSearch) {
            tools.put(
                toolSpec(
                    name = WEB_SEARCH,
                    description = "联网搜索实时资料；需要最新信息或不确定时调用。query 用 1~3 个简短具体的关键词（机构名 / 政策名 / 产品型号 / 主题词），不要整句提问，例如「上海人工智能」「人工智能 发展现状」。",
                    properties = JSONObject()
                        .put(
                            "query",
                            JSONObject().put("type", "string").put("description", "搜索关键词"),
                        )
                        .put(
                            "count",
                            JSONObject().put("type", "integer").put("description", "结果数 1-8，默认 5"),
                        ),
                    required = listOf("query"),
                ),
            )
        }
        return tools.toString()
    }

    private fun toolSpec(
        name: String,
        description: String,
        properties: JSONObject,
        required: List<String>,
    ): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function",
            JSONObject()
                .put("name", name)
                .put("description", description)
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "object")
                        .put("properties", properties)
                        .put("required", JSONArray(required)),
                ),
        )

    suspend fun execute(call: LocalToolCall, settings: AppSettings): String {
        val args = parseToolArgs(call.arguments) ?: return INVALID_ARGS_ERROR
        return when (call.name) {
            GET_TIME -> currentTimeText()
            CALCULATE -> {
                val expr = args.optString("expression", "").trim()
                if (expr.isBlank()) {
                    "计算失败：缺少 expression 参数"
                } else {
                    runCatching { formatNumber(evalExpression(expr)) }
                        .getOrElse { "计算失败：${it.message?.takeIf { m -> m.isNotBlank() } ?: "表达式无效"}" }
                }
            }
            WEB_SEARCH -> searchWeb(args, settings)
            else -> "未知工具：${call.name}"
        }
    }

    private fun currentTimeText(): String {
        val now = Calendar.getInstance()
        val tz = TimeZone.getDefault()
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(now.time)
        val week = SimpleDateFormat("EEEE", Locale.CHINA).format(now.time)
        val rawOffset = tz.getOffset(now.timeInMillis)
        val sign = if (rawOffset >= 0) "+" else "-"
        val absMin = kotlin.math.abs(rawOffset) / 60000
        val offset = String.format(Locale.US, "UTC%s%02d:%02d", sign, absMin / 60, absMin % 60)
        return "当前本地时间：$time，$week，时区 ${tz.id}（$offset）"
    }

    private suspend fun searchWeb(args: JSONObject, settings: AppSettings): String {
        // 模型给的检索词原样使用（仅压缩空白、限长）：360 等引擎对自然短句友好，静态剥离反而可能破坏模型想好的关键词
        val query = args.optString("query", "").replace(Regex("\\s+"), " ").trim().take(80)
        if (query.isBlank()) return "搜索失败：缺少 query 参数"
        if (!settings.searchReady()) {
            return "联网搜索不可用：尚未在「设置 → 联网搜索」中填写 ${settings.missingSearchKeyLabels().joinToString("、")} 的 API Key。"
        }
        val count = args.optInt("count", settings.searchCount).coerceIn(1, 8)
        val res = runCatching {
            WebSearchClient().searchAll(
                engines = settings.searchEnginesForRequest(),
                query = query,
                count = count,
                extract = false,
            )
        }.getOrElse { WebSearchResponse(false, message = it.message?.takeIf { m -> m.isNotBlank() } ?: "检索异常") }
        if (!res.ok) return "搜索失败：${res.message.ifBlank { "未知错误" }}"
        if (res.sources.isEmpty()) return "没有搜索到与「${query.take(60)}」相关的结果。"
        return buildString {
            append("搜索「${query.take(60)}」的结果（${res.sources.size} 条）：\n")
            res.sources.forEachIndexed { i, s ->
                append("[${i + 1}] ${s.title.ifBlank { s.url }}\n")
                append("链接：${s.url}\n")
                val meta = listOf(s.site, s.publishedAt).filter { it.isNotBlank() }.joinToString(" · ")
                if (meta.isNotBlank()) append("站点/时间：$meta\n")
                if (s.snippet.isNotBlank()) append("摘要：${s.snippet.take(240)}\n")
                append("\n")
            }
        }.take(2600)
    }

    // ---------- 数学表达式求值 ----------

    private fun evalExpression(input: String): Double {
        if (input.length > 240) throw IllegalArgumentException("表达式过长")
        val v = ExprParser(input).parse()
        if (v.isNaN() || v.isInfinite()) throw IllegalArgumentException("结果无效（检查定义域或除数）")
        return v
    }

    private fun formatNumber(v: Double): String {
        if (abs(v) < 1e-12) return "0"
        val av = abs(v)
        if (av >= 1e15 || av < 1e-9) {
            return BigDecimal(v).round(MathContext(10)).stripTrailingZeros().toString()
        }
        return BigDecimal(v).round(MathContext(12)).stripTrailingZeros().toPlainString()
    }

    private class ExprParser(private val src: String) {
        private var i = 0

        fun parse(): Double {
            val v = expr()
            ws()
            if (i < src.length) throw IllegalArgumentException("无法识别「${src.substring(i).take(12)}」")
            return v
        }

        private fun ws() {
            while (i < src.length && src[i].isWhitespace()) i++
        }

        private fun peek(): Char? {
            ws()
            return if (i < src.length) src[i] else null
        }

        private fun expr(): Double {
            var v = term()
            while (true) {
                when (peek() ?: break) {
                    '+' -> { i++; v += term() }
                    '-' -> { i++; v -= term() }
                    else -> return v
                }
            }
            return v
        }

        private fun term(): Double {
            var v = unary()
            while (true) {
                when (peek() ?: break) {
                    '*' -> { i++; v *= unary() }
                    '/' -> {
                        i++
                        val d = unary()
                        if (d == 0.0) throw IllegalArgumentException("除数不能为 0")
                        v /= d
                    }
                    '%' -> {
                        i++
                        val d = unary()
                        if (d == 0.0) throw IllegalArgumentException("除数不能为 0")
                        v %= d
                    }
                    else -> return v
                }
            }
            return v
        }

        private fun unary(): Double = when (peek()) {
            '+' -> { i++; unary() }
            '-' -> { i++; -unary() }
            else -> power()
        }

        private fun power(): Double {
            val base = primary()
            if (peek() == '^') {
                i++
                return base.pow(unary())
            }
            return base
        }

        private fun primary(): Double {
            val c = peek() ?: throw IllegalArgumentException("表达式不完整")
            if (c == '(') {
                i++
                val v = expr()
                if (peek() != ')') throw IllegalArgumentException("缺少右括号")
                i++
                return v
            }
            if (c.isDigit() || c == '.') return number()
            if (c.isLetter()) return identifier()
            throw IllegalArgumentException("无法识别字符「$c」")
        }

        private fun number(): Double {
            val start = i
            var dots = 0
            var hasExp = false
            while (i < src.length) {
                val ch = src[i]
                val prev = if (i > start) src[i - 1] else ' '
                when {
                    ch.isDigit() -> i++
                    ch == '.' -> {
                        dots++
                        if (dots > 1 || hasExp) throw IllegalArgumentException("数字格式错误")
                        i++
                    }
                    (ch == 'e' || ch == 'E') && !hasExp -> {
                        hasExp = true
                        i++
                    }
                    (ch == '+' || ch == '-') && (prev == 'e' || prev == 'E') -> i++
                    else -> break
                }
            }
            val token = src.substring(start, i)
            return token.toDoubleOrNull() ?: throw IllegalArgumentException("数字格式错误：$token")
        }

        private fun identifier(): Double {
            val start = i
            while (i < src.length && (src[i].isLetterOrDigit() || src[i] == '_')) i++
            val name = src.substring(start, i).lowercase(Locale.US)
            when (name) {
                "pi" -> return PI
                "e" -> return Math.E
                "tau" -> return 2 * PI
            }
            if (peek() != '(') throw IllegalArgumentException("未知符号：$name（函数需写成 name(...)）")
            i++
            val args = ArrayList<Double>()
            if (peek() != ')') {
                args += expr()
                while (peek() == ',') {
                    i++
                    args += expr()
                }
            }
            if (peek() != ')') throw IllegalArgumentException("函数 $name 缺少右括号")
            i++
            fun one(): Double {
                if (args.isEmpty()) throw IllegalArgumentException("函数 $name 需要参数")
                return args[0]
            }
            fun two(): Pair<Double, Double> {
                if (args.size < 2) throw IllegalArgumentException("函数 $name 需要 2 个参数")
                return args[0] to args[1]
            }
            return when (name) {
                "sqrt" -> {
                    val x = one()
                    if (x < 0) throw IllegalArgumentException("sqrt 参数不能为负")
                    sqrt(x)
                }
                "abs" -> abs(one())
                "round" -> {
                    val x = one()
                    if (args.size >= 2) {
                        val digits = args[1].toInt().coerceIn(0, 10)
                        BigDecimal(x).setScale(digits, RoundingMode.HALF_UP).toDouble()
                    } else {
                        Math.round(x).toDouble()
                    }
                }
                "floor" -> floor(one())
                "ceil" -> ceil(one())
                "ln" -> {
                    val x = one()
                    if (x <= 0) throw IllegalArgumentException("ln 参数必须大于 0")
                    ln(x)
                }
                "log" -> {
                    val x = one()
                    if (x <= 0) throw IllegalArgumentException("log 参数必须大于 0")
                    log10(x)
                }
                "log2" -> {
                    val x = one()
                    if (x <= 0) throw IllegalArgumentException("log2 参数必须大于 0")
                    log2(x)
                }
                "exp" -> exp(one())
                "sin" -> sin(one())
                "cos" -> cos(one())
                "tan" -> tan(one())
                "asin" -> asin(one())
                "acos" -> acos(one())
                "atan" -> atan(one())
                "pow" -> {
                    val (a, b) = two()
                    a.pow(b)
                }
                "min" -> {
                    if (args.isEmpty()) throw IllegalArgumentException("min 需要参数")
                    args.min()
                }
                "max" -> {
                    if (args.isEmpty()) throw IllegalArgumentException("max 需要参数")
                    args.max()
                }
                "mod" -> {
                    val (a, b) = two()
                    if (b == 0.0) throw IllegalArgumentException("除数不能为 0")
                    a % b
                }
                else -> throw IllegalArgumentException("不支持的函数：$name")
            }
        }
    }
}

/**
 * 从模型原始输出中解析工具调用：
 * - Qwen3 / Hermes JSON 风格：`<tool_call>{"name":"...","arguments":{...}}</tool_call>`（也兼容 OpenAI `function` 包裹）
 * - Qwen3.5 / Qwen3-Coder XML 风格：`<tool_call><function=NAME><parameter=key>value</parameter></function></tool_call>`
 * - Gemma 4 风格：`<|tool_call>call:NAME{key:value,...}<tool_call|>`（字符串以 `<|"|>` 包裹，非 JSON）
 */
object LocalToolParser {
    const val MARKER_QWEN = "<tool_call>"
    const val MARKER_GEMMA = "<|tool_call>"
    private const val QWEN_END = "</tool_call>"
    private const val GEMMA_OPEN = "<|tool_call>call:"
    private const val GEMMA_CLOSE = "<tool_call|>"
    private const val GEMMA_STR = "<|\"|>"

    private var seq = 0

    private fun newId(): String {
        seq = (seq + 1) % 1_000_000
        return "call_${System.currentTimeMillis() % 1_000_000}_$seq"
    }

    fun parse(raw: String): List<LocalToolCall> {
        if (raw.isEmpty()) return emptyList()
        val out = ArrayList<LocalToolCall>()
        if (raw.contains(MARKER_QWEN)) parseQwen(raw, out)
        if (raw.contains(MARKER_GEMMA)) parseGemma(raw, out)
        return out
    }

    /** 原始输出中是否包含工具调用起始标记（用于隐藏未解析成功的工具标记，避免原文漏到正文）。 */
    fun hasMarker(raw: String): Boolean = raw.contains(MARKER_QWEN) || raw.contains(MARKER_GEMMA)

    /**
     * 输出里出现了工具调用起始标记但缺少对应闭合标记：通常是被 maxTokens 截断（未完整输出），
     * 与「已闭合但格式不合法」区分开，用于决定重试策略与提示文案。
     */
    fun hasUnclosedCall(raw: String): Boolean {
        val q = raw.indexOf(MARKER_QWEN)
        if (q >= 0 && raw.indexOf(QWEN_END, q + MARKER_QWEN.length) < 0) return true
        val g = raw.indexOf(MARKER_GEMMA)
        if (g >= 0 && raw.indexOf(GEMMA_CLOSE, g + MARKER_GEMMA.length) < 0) return true
        return false
    }

    private fun parseQwen(raw: String, out: MutableList<LocalToolCall>) {
        var from = 0
        while (true) {
            val start = raw.indexOf(MARKER_QWEN, from)
            if (start < 0) break
            val bodyStart = start + MARKER_QWEN.length
            val end = raw.indexOf(QWEN_END, bodyStart)
            // 未闭合的调用可能被 maxTokens 截断，不执行不完整的调用
            if (end < 0) break
            val body = raw.substring(bodyStart, end)
            from = end + QWEN_END.length
            when {
                // Qwen3.5 / Qwen3-Coder XML 格式：<function=NAME><parameter=key>value</parameter></function>
                body.contains("<function") -> parseQwenXml(body, out)
                else -> extractJsonObjects(body).forEach { obj -> addOpenAiStyle(obj, out) }
            }
        }
    }

    private val XML_FN_OPEN = Regex(
        """<function\s*(?:=\s*(?:"([^"]+)"|'([^']+)'|([^>\s]+))|name\s*=\s*["']([^"']+)["'])[^>]*>"""
    )
    private val XML_PARAM_OPEN = Regex(
        """<parameter\s*(?:=\s*(?:"([^"]+)"|'([^']+)'|([^>\s]+))|name\s*=\s*["']([^"']+)["'])[^>]*>"""
    )

    /** 解析 Qwen3.5 / Qwen3-Coder 的 XML 工具调用；无参数的调用（如 list_documents）解析为 {}。 */
    private fun parseQwenXml(body: String, out: MutableList<LocalToolCall>) {
        var from = 0
        while (true) {
            val m = XML_FN_OPEN.find(body, from) ?: break
            val name = pickXmlName(m)
            val contentStart = m.range.last + 1
            val closeFn = body.indexOf("</function>", contentStart)
            val nextFn = XML_FN_OPEN.find(body, contentStart)?.range?.first
            val contentEnd = when {
                closeFn >= 0 && (nextFn == null || closeFn < nextFn) -> closeFn
                nextFn != null -> nextFn
                else -> body.length
            }
            val content = if (contentEnd >= contentStart) body.substring(contentStart, contentEnd) else ""
            from = when {
                closeFn >= 0 && closeFn == contentEnd -> closeFn + "</function>".length
                nextFn != null -> nextFn
                else -> body.length
            }.coerceAtLeast(m.range.last + 1)
            if (name.isBlank()) continue
            val args = JSONObject()
            var pFrom = 0
            while (true) {
                val pm = XML_PARAM_OPEN.find(content, pFrom) ?: break
                val key = pickXmlName(pm)
                val vStart = pm.range.last + 1
                val vEnd = content.indexOf("</parameter>", vStart)
                if (vEnd < 0) break
                val raw = content.substring(vStart, vEnd).trim('\n', '\r', ' ', '\t')
                if (key.isNotBlank()) args.put(key, parseXmlParamValue(raw))
                pFrom = vEnd + "</parameter>".length
            }
            out += LocalToolCall(newId(), name, args.toString())
        }
    }

    private fun pickXmlName(m: MatchResult): String = m.groupValues.drop(1).firstOrNull { it.isNotBlank() }?.trim().orEmpty()

    /** XML 参数值：能解析为 JSON 对象/数组/布尔/null/数字则按类型保存，其余保留原始文本。 */
    private fun parseXmlParamValue(raw: String): Any {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        val jsonLike = (t.startsWith("{") && t.endsWith("}")) ||
            (t.startsWith("[") && t.endsWith("]")) ||
            (t.startsWith("\"") && t.endsWith("\""))
        if (jsonLike) {
            val parsed = runCatching {
                when {
                    t.startsWith("{") -> JSONObject(t)
                    t.startsWith("[") -> JSONArray(t)
                    else -> JSONArray("[$t]").opt(0)
                }
            }.getOrNull()
            if (parsed != null && parsed != JSONObject.NULL) return parsed
        }
        return when (t) {
            "true" -> true
            "false" -> false
            "null" -> JSONObject.NULL
            else -> {
                if (t.length <= 15 && Regex("^-?(0|[1-9]\\d*)(\\.\\d+)?$").matches(t)) {
                    t.toLongOrNull() ?: t.toDoubleOrNull() ?: raw
                } else raw
            }
        }
    }

    private fun extractJsonObjects(text: String): List<JSONObject> {
        val t = text.trim()
        if (t.isEmpty()) return emptyList()
        runCatching { JSONObject(t) }.getOrNull()?.let { return listOf(it) }
        val res = ArrayList<JSONObject>()
        var i = 0
        while (i < t.length) {
            if (t[i] != '{') {
                i++
                continue
            }
            val end = balancedEnd(t, i, '{', '}') ?: break
            runCatching { JSONObject(t.substring(i, end + 1)) }.getOrNull()?.let { res += it }
            i = end + 1
        }
        return res
    }

    private fun addOpenAiStyle(obj: JSONObject, out: MutableList<LocalToolCall>) {
        var name = obj.optString("name", "").trim()
        var argsValue: Any? = obj.opt("arguments")
        if (name.isBlank()) {
            val fn = obj.optJSONObject("function")
            if (fn != null) {
                name = fn.optString("name", "").trim()
                argsValue = fn.opt("arguments")
            }
        }
        if (name.isBlank()) return
        val args = normalizeArguments(argsValue)
        out += LocalToolCall(newId(), name, args)
    }

    private fun normalizeArguments(value: Any?): String = when (value) {
        is JSONObject -> value.toString()
        is JSONArray -> JSONObject().put("args", value).toString()
        is String -> {
            val t = value.trim()
            when {
                t.isEmpty() -> "{}"
                runCatching { JSONObject(t) }.isSuccess -> t
                else -> JSONObject().put("value", t).toString()
            }
        }
        null -> "{}"
        else -> JSONObject().put("value", value).toString()
    }

    private fun balancedEnd(s: String, start: Int, open: Char, close: Char): Int? {
        var depth = 0
        var inStr = false
        var esc = false
        var i = start
        while (i < s.length) {
            val c = s[i]
            if (inStr) {
                when {
                    esc -> esc = false
                    c == '\\' -> esc = true
                    c == '"' -> inStr = false
                }
            } else {
                when (c) {
                    '"' -> inStr = true
                    open -> depth++
                    close -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
            i++
        }
        return null
    }

    // ---------- Gemma 4 工具调用格式 ----------

    private fun parseGemma(raw: String, out: MutableList<LocalToolCall>) {
        var from = 0
        while (true) {
            val start = raw.indexOf(GEMMA_OPEN, from)
            if (start < 0) break
            val nameStart = start + GEMMA_OPEN.length
            val brace = raw.indexOf('{', nameStart)
            if (brace < 0) break
            val name = raw.substring(nameStart, brace).trim()
            val parsed = parseGemmaValue(raw, brace) ?: break
            val (value, next) = parsed
            if (name.isNotEmpty() && value is JSONObject) {
                out += LocalToolCall(newId(), name, value.toString())
            }
            val close = raw.indexOf(GEMMA_CLOSE, next)
            from = if (close >= 0) close + GEMMA_CLOSE.length else next.coerceAtLeast(brace + 1)
        }
    }

    private fun skipWs(s: String, from: Int): Int {
        var i = from
        while (i < s.length && s[i].isWhitespace()) i++
        return i
    }

    /** 解析一个 Gemma 风格的值，返回 (值, 结束后的下标)。 */
    private fun parseGemmaValue(s: String, from: Int): Pair<Any?, Int>? {
        var i = skipWs(s, from)
        if (i >= s.length) return null
        if (s.startsWith(GEMMA_STR, i)) {
            val bodyStart = i + GEMMA_STR.length
            val end = s.indexOf(GEMMA_STR, bodyStart) ?: return null
            return s.substring(bodyStart, end) to (end + GEMMA_STR.length)
        }
        if (s[i] == '{') return parseGemmaObject(s, i)
        if (s[i] == '[') return parseGemmaArray(s, i)
        val start = i
        while (i < s.length && s[i] != ',' && s[i] != '}' && s[i] != ']' && s[i] != '\n') i++
        val token = s.substring(start, i).trim()
        return when (token) {
            "true" -> true to i
            "false" -> false to i
            "null" -> null to i
            else -> {
                val num = token.toDoubleOrNull()
                if (num != null) {
                    val value: Any = if (num % 1.0 == 0.0 && abs(num) < 9e15) num.toLong() else num
                    value to i
                } else {
                    token to i
                }
            }
        }
    }

    private fun parseGemmaObject(s: String, start: Int): Pair<JSONObject, Int>? {
        val obj = JSONObject()
        var i = skipWs(s, start + 1)
        if (i < s.length && s[i] == '}') return obj to (i + 1)
        while (i < s.length) {
            i = skipWs(s, i)
            if (i >= s.length) return null
            // key：裸键直到 ':'，或 <|"|>字符串<|"|>
            val key: String
            if (s.startsWith(GEMMA_STR, i)) {
                val keyStart = i + GEMMA_STR.length
                val keyEnd = s.indexOf(GEMMA_STR, keyStart) ?: return null
                key = s.substring(keyStart, keyEnd)
                i = keyEnd + GEMMA_STR.length
            } else {
                val keyStart = i
                while (i < s.length && s[i] != ':' && s[i] != ',' && s[i] != '}') i++
                key = s.substring(keyStart, i).trim()
            }
            if (key.isEmpty()) return null
            i = skipWs(s, i)
            if (i >= s.length || s[i] != ':') return null
            val v = parseGemmaValue(s, i + 1) ?: return null
            obj.put(key, v.first ?: JSONObject.NULL)
            i = skipWs(s, v.second)
            if (i < s.length && s[i] == ',') {
                i++
                continue
            }
            if (i < s.length && s[i] == '}') return obj to (i + 1)
            return null
        }
        return null
    }

    private fun parseGemmaArray(s: String, start: Int): Pair<JSONArray, Int>? {
        val arr = JSONArray()
        var i = skipWs(s, start + 1)
        if (i < s.length && s[i] == ']') return arr to (i + 1)
        while (i < s.length) {
            val v = parseGemmaValue(s, i) ?: return null
            arr.put(v.first ?: JSONObject.NULL)
            i = skipWs(s, v.second)
            if (i < s.length && s[i] == ',') {
                i++
                continue
            }
            if (i < s.length && s[i] == ']') return arr to (i + 1)
            return null
        }
        return null
    }
}

/**
 * 流式过滤模型正文中的「内联工具调用标记」。
 *
 * 正常工具调用走 OpenAI `tool_calls` 字段；但部分 OpenAI 兼容端点 / 本地引擎在解析失败、或末轮不再下发
 * tools 时，模型会把 Qwen 的 `<tool_call>…</tool_call>`、Gemma 的 `<|tool_call>…<tool_call|>` 直接写进正文。
 * 若原样流式显示，就会把 `<tool_call><function=web_search>…` 这段标记漏给用户。
 *
 * 本过滤器：只放行普通文本；把完整标记块扣进 [blocks]（供上层解析成工具调用或丢弃）；
 * 标记被拆到多个 delta（如 "<tool" + "_call>"）也能正确拼回；流结束时未闭合的残缺标记直接丢弃，不漏出半截标签。
 */
internal class ToolCallMarkupFilter {
    private data class Marker(val open: String, val close: String)

    private val markers = listOf(
        Marker(LocalToolParser.MARKER_QWEN, "</tool_call>"),
        Marker(LocalToolParser.MARKER_GEMMA, "<tool_call|>"),
    )
    private val pending = StringBuilder()

    /** 被扣下的完整工具调用标记块（原文，含起止标记）。 */
    val blocks = ArrayList<String>()

    /** 流结束时是否丢弃了未闭合的残缺标记。 */
    var droppedIncomplete: Boolean = false
        private set

    /** 喂入一段正文 delta，返回可以立即展示的普通文本。 */
    fun feed(chunk: String): String {
        if (chunk.isEmpty()) return ""
        pending.append(chunk)
        val out = StringBuilder()
        while (pending.isNotEmpty()) {
            val text = pending.toString()
            var startIdx = -1
            var marker: Marker? = null
            for (m in markers) {
                val i = text.indexOf(m.open)
                if (i >= 0 && (startIdx == -1 || i < startIdx)) {
                    startIdx = i
                    marker = m
                }
            }
            if (startIdx < 0) {
                // 没有完整起始标记：只扣住结尾可能是「半个标记」的部分，其余立即放行
                val hold = partialPrefixSuffixLen(text)
                val safeLen = text.length - hold
                if (safeLen > 0) {
                    out.append(text, 0, safeLen)
                    pending.delete(0, safeLen)
                }
                break
            }
            if (startIdx > 0) {
                out.append(text, 0, startIdx)
                pending.delete(0, startIdx)
                continue
            }
            // pending 以完整起始标记开头：等闭合标记，未闭合前一直扣着
            val m = marker!!
            val closeIdx = text.indexOf(m.close, m.open.length)
            if (closeIdx < 0) break
            val end = closeIdx + m.close.length
            blocks.add(text.substring(0, end))
            pending.delete(0, end)
        }
        return out.toString()
    }

    /** 流结束：返回残留的可展示文本；未闭合的残缺标记会被丢弃并记录 [droppedIncomplete]。 */
    fun finish(): String {
        if (pending.isEmpty()) return ""
        val text = pending.toString()
        pending.setLength(0)
        val startsLikeMarker = markers.any { text.startsWith(it.open) } ||
            (text.length >= 4 && markers.any { it.open.startsWith(text) })
        if (startsLikeMarker) {
            droppedIncomplete = true
            return ""
        }
        return text
    }

    /** 文本结尾可能是「尚未收全的起始标记前缀」（如 "<tool" / "<|tool_"）的长度；没有则返回 0。 */
    private fun partialPrefixSuffixLen(text: String): Int {
        var hold = 0
        for (m in markers) {
            val max = minOf(m.open.length - 1, text.length)
            for (k in max downTo 1) {
                if (text.endsWith(m.open.substring(0, k))) {
                    if (k > hold) hold = k
                    break
                }
            }
        }
        return hold
    }
}
