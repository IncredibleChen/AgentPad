package com.example.agentpad.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * 自定义工具的 HTTP 执行配置：方法 + 模板化 URL / 请求头 / 请求体。
 * URL、请求头值与请求体都支持 `{{name}}`（原始值）、`{{enc:name}}`（URL 编码）、
 * `{{__args__}}`（完整参数 JSON）以及 `{{a.b}}` 嵌套取值。
 */
data class HttpToolConfig(
    val method: String = "GET",
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    val body: String = "",
    val timeoutMs: Int = 20_000,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("method", method.ifBlank { "GET" }.uppercase(Locale.US))
        put("url", url)
        put("body", body)
        put("timeoutMs", timeoutMs.coerceIn(1_000, 120_000))
        if (headers.isNotEmpty()) {
            val h = JSONObject()
            headers.forEach { (k, v) -> h.put(k, v) }
            put("headers", h)
        }
    }

    companion object {
        fun fromJson(o: JSONObject): HttpToolConfig {
            val method = o.optString("method", "GET").uppercase(Locale.US)
                .takeIf { it in HTTP_METHODS } ?: "GET"
            val headers = LinkedHashMap<String, String>()
            val hv = o.opt("headers")
            when (hv) {
                is JSONObject -> {
                    val keys = hv.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        headers[k] = hv.optString(k, "")
                    }
                }
                is JSONArray -> {
                    for (i in 0 until hv.length()) {
                        val h = hv.optJSONObject(i) ?: continue
                        val name = h.optString("name", "").ifBlank { h.optString("key", "") }
                        val value = h.optString("value", "")
                        if (name.isNotBlank()) headers[name] = value
                    }
                }
            }
            return HttpToolConfig(
                method = method,
                url = o.optString("url", ""),
                headers = headers,
                body = o.optString("body", ""),
                timeoutMs = o.optInt("timeoutMs", 20_000).coerceIn(1_000, 120_000),
            )
        }
    }
}

private val HTTP_METHODS = setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")

/**
 * 技能 / 连接器声明的自定义工具：OpenAI function schema + 可选的 HTTP 执行器。
 * [http] 为空表示仅声明无执行体（不会真正调用，仅注入 schema）。
 */
data class CustomToolSpec(
    val name: String,
    val description: String,
    val parameters: String = "{}",
    val http: HttpToolConfig? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("description", description)
        put("parameters", safeParams())
        http?.let { put("http", it.toJson()) }
    }

    /** 转为 OpenAI function-calling 的 tools 数组元素。 */
    fun toOpenAiFunction(): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function",
            JSONObject()
                .put("name", name)
                .put("description", description)
                .put("parameters", safeParams()),
        )

    /** 参数 JSON Schema 对象（解析失败回退 {}）。 */
    fun safeParams(): JSONObject = runCatching { JSONObject(parameters) }.getOrElse { JSONObject() }

    companion object {
        fun fromJson(o: JSONObject): CustomToolSpec? {
            val name = o.optString("name", "").trim()
            if (name.isBlank()) return null
            val paramsValue = o.opt("parameters")
            val paramsStr = when (paramsValue) {
                is JSONObject -> paramsValue.toString()
                is String -> runCatching { JSONObject(paramsValue).toString() }.getOrElse { "{}" }
                else -> "{}"
            }
            val http = o.optJSONObject("http")?.let { HttpToolConfig.fromJson(it) }
            return CustomToolSpec(name = name, description = o.optString("description", ""), parameters = paramsStr, http = http)
        }
    }
}

/** 模板插值：`{{name}}`、`{{enc:name}}`、`{{__args__}}`、`{{a.b.c}}`。 */
object ToolTemplates {
    private val TOKEN = Regex("""\{\{\s*([^{}]+?)\s*}}""")

    fun render(template: String, args: JSONObject): String {
        if (template.isBlank()) return template
        return TOKEN.replace(template) { m ->
            val token = m.groupValues[1].trim()
            when {
                token == "__args__" -> args.toString()
                token.startsWith("enc:") -> urlEncode(lookup(args, token.removePrefix("enc:")))
                else -> lookup(args, token)
            }
        }
    }

    fun hasTemplate(template: String): Boolean = TOKEN.containsMatchIn(template)

    private fun lookup(args: JSONObject, path: String): String {
        var cur: Any? = args
        for (key in path.split('.')) {
            if (key.isEmpty()) return ""
            cur = when (cur) {
                is JSONObject -> if (cur.has(key)) cur.opt(key) else return ""
                is JSONArray -> key.toIntOrNull()?.let { idx ->
                    if (idx in 0 until cur.length()) cur.opt(idx) else return ""
                } ?: return ""
                else -> return ""
            }
        }
        return when (cur) {
            null, JSONObject.NULL -> ""
            is String -> cur
            else -> cur.toString()
        }
    }

    private fun urlEncode(s: String): String = runCatching { URLEncoder.encode(s, "UTF-8") }.getOrDefault(s)
}

/** 自定义工具 HTTP 执行器：仅 http/https、限制响应体积与超时，返回给模型的可读文本。 */
object CustomToolExecutor {
    const val MAX_RESPONSE_BYTES = 200_000

    suspend fun execute(
        spec: CustomToolSpec,
        baseUrl: String = "",
        authHeaderName: String = "",
        authHeaderValue: String = "",
        argumentsJson: String,
    ): String {
        val http = spec.http
        if (http == null) return "工具 ${spec.name} 未配置 HTTP 执行方式"
        val args = runCatching { JSONObject(argumentsJson.ifBlank { "{}" }) }.getOrNull()
            ?: return LocalTools.INVALID_ARGS_ERROR
        val urlStr = renderUrl(http.url, baseUrl, args).trim()
        // 与远程 API 同一套出站策略：仅 https，明文 http 只允许本机回环；拒绝链路本地 / 云元数据地址
        NetworkGuard.validateToolUrl(urlStr, "工具 ${spec.name} 的地址")?.let { return it }
        return withContext(Dispatchers.IO) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = http.method
                    connectTimeout = http.timeoutMs
                    readTimeout = http.timeoutMs
                    // 不自动跟随重定向：避免模型可控参数把请求（含连接器鉴权头）带到其它主机
                    instanceFollowRedirects = false
                    setRequestProperty("Accept", "application/json, text/plain, */*")
                    http.headers.forEach { (k, v) ->
                        setRequestProperty(ToolTemplates.render(k, args), ToolTemplates.render(v, args))
                    }
                    if (authHeaderName.isNotBlank() && authHeaderValue.isNotBlank()) {
                        setRequestProperty(authHeaderName, authHeaderValue)
                    }
                    if (http.method in setOf("POST", "PUT", "PATCH")) {
                        doOutput = true
                        outputStream.use { it.write(ToolTemplates.render(http.body, args).toByteArray(Charsets.UTF_8)) }
                    }
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    return@withContext "工具 ${spec.name} 调用被拒绝：服务端返回重定向（HTTP $code），请把地址改为最终 HTTPS 端点"
                }
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.use { readLimited(it, MAX_RESPONSE_BYTES) }?.trim().orEmpty()
                if (code !in 200..299) {
                    "工具 ${spec.name} 调用失败：HTTP $code" + if (text.isNotBlank()) "，$text" else ""
                } else {
                    text.ifBlank { "工具 ${spec.name} 返回空响应（HTTP $code）" }
                }
            } catch (e: Throwable) {
                "工具 ${spec.name} 调用异常：${e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName}"
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
    }

    /** 渲染 URL 模板并相对 baseUrl 解析（仅用于展示与校验，执行时仍走完整渲染）。 */
    fun renderUrl(urlTemplate: String, baseUrl: String, args: JSONObject): String {
        val rendered = ToolTemplates.render(urlTemplate, args)
        return when {
            rendered.contains("://") -> rendered
            rendered.startsWith("/") && baseUrl.isNotBlank() -> baseUrl.trimEnd('/') + rendered
            baseUrl.isNotBlank() && rendered.isNotBlank() -> baseUrl.trimEnd('/') + "/" + rendered.trimStart('/')
            else -> rendered
        }
    }

    private fun readLimited(input: InputStream, limit: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (out.size() + n > limit) {
                out.write(buf, 0, limit - out.size())
                break
            }
            out.write(buf, 0, n)
        }
        return out.toString("UTF-8")
    }
}

/** 从 JSON 数组文本解析自定义工具声明。 */
object CustomToolParser {
    fun parseArray(jsonText: String): List<CustomToolSpec> {
        val t = jsonText.trim().removeSurrounding("```").trim()
        if (t.isEmpty()) return emptyList()
        val arr = runCatching { JSONArray(t) }.getOrNull() ?: return emptyList()
        val out = ArrayList<CustomToolSpec>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { CustomToolSpec.fromJson(it)?.let(out::add) }
        }
        return out.distinctBy { it.name }
    }

    /** 校验是否为可解析的工具数组（至少一个合法项），供保存连接器时提示。 */
    fun parseError(jsonText: String): String? {
        val t = jsonText.trim()
        if (t.isEmpty()) return "工具定义不能为空"
        val arr = runCatching { JSONArray(t) }.getOrNull() ?: return "工具定义必须是 JSON 数组"
        if (arr.length() == 0) return "工具数组为空"
        var valid = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i)
            if (o == null || o.optString("name", "").isBlank()) continue
            valid++
        }
        return if (valid == 0) "没有解析到任何带 name 的工具" else null
    }
}
