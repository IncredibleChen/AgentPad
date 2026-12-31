package com.example.agentpad.data

import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * 读取模型响应中的文本字段（content / reasoning_content / arguments 等）。
 * Android `org.json` 的 `optString` 在键存在但值为 JSON `null` 时会返回字面字符串 "null"，
 * 而推理模型思考阶段的 SSE 帧常是 `{"content": null, "reasoning_content": "..."}`，
 * 直接 optString 会把 "null" 逐帧拼进正文。这里统一把 JSON null / 缺失视为空串。
 */
fun JSONObject.textOrEmpty(name: String): String {
    val v = opt(name) ?: return ""
    if (v === JSONObject.NULL) return ""
    return if (v is String) v else v.toString()
}

/**
 * 修复旧版把 `content: null` 误拼成字面 "null" 的脏正文：仅当整段文本完全由 "null" 重复组成时视为空。
 * 其他任何内容（包括正常以 "null" 开头的代码讲解）原样保留，避免误伤。
 */
fun repairNullInjectedContent(text: String): String {
    if (text.isEmpty() || text.length % 4 != 0) return text
    return if (text == "null".repeat(text.length / 4)) "" else text
}

/** 思考阶段耗尽本轮 max_tokens 被截断时的提示（正文尚未开始）。 */
private fun reasoningTruncatedMessage(maxOut: Int, reasoningChars: Int): String =
    "模型把本轮最大输出（max_tokens=$maxOut）全部用在了思考阶段（约 $reasoningChars 字）就被截断，正文还没开始生成。" +
        "请到「模型设置」把该配置档的「最大输出」调大（如 8192 / 16384），或把思考等级调低/关闭后再试。"

sealed interface StreamEvent {
    data class Delta(val text: String, val reasoning: String) : StreamEvent
    data class Failure(val message: String) : StreamEvent
    data object Completed : StreamEvent
}

/** 由 [FileStore] 在发送时解析出的附件内容（正文或图片 data URL）。 */
data class ResolvedAttachment(
    val kind: FileKind,
    val name: String,
    val text: String = "",
    val dataUrl: String? = null,
)

/**
 * 基线版本实现 OpenAI 兼容协议（/chat/completions，流式 SSE 或整段返回），
 * 测试连接优先 GET /models，失败（404）再降级到最小对话探测；
 * 额外提供模型列表拉取与按模型的能力探测（结果由上层缓存）。
 */
class AiClient {
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private val baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val testClient: OkHttpClient = baseClient.newBuilder()
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val streamClient: OkHttpClient = baseClient.newBuilder()
        .readTimeout(0, TimeUnit.SECONDS)
        .build()

    private fun base(profile: ProviderProfile): String = profile.baseUrl.trim().trimEnd('/')

    private fun authed(builder: Request.Builder, profile: ProviderProfile): Request.Builder =
        builder.header("Authorization", "Bearer ${profile.apiKey.trim()}")

    private fun humanError(e: Exception): String = when (e) {
        is UnknownHostException -> "无法解析域名，请检查接口地址或网络"
        is SSLException -> "TLS/证书校验失败，请确认地址与证书"
        is SocketTimeoutException -> "连接超时，请检查网络或代理"
        else -> e.message?.takeIf { it.isNotBlank() } ?: "网络请求异常"
    }

    suspend fun testConnection(profile: ProviderProfile): ConnectionReport = withContext(Dispatchers.IO) {
        val base = base(profile)
        if (base.isBlank()) {
            return@withContext ConnectionReport(false, "接口地址为空", "请填写以 http(s):// 开头的接口地址")
        }
        NetworkGuard.validateBaseUrl(base)?.let { err ->
            return@withContext ConnectionReport(false, "接口地址不符合安全策略", err)
        }
        if (profile.apiKey.isBlank()) {
            return@withContext ConnectionReport(false, "API Key 为空", "请填写密钥后再测试连接")
        }
        val started = System.currentTimeMillis()
        try {
            // ① GET {base}/models
            val modelsReq = authed(Request.Builder().url("$base/models").get(), profile).build()
            testClient.newCall(modelsReq).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - started
                val code = resp.code
                val text = resp.body?.string().orEmpty()
                if (code in 200..299) {
                    val names = parseModelIds(text).distinct()
                    val modelInfo = if (profile.model.isNotBlank() && names.isNotEmpty()) {
                        if (names.any { it == profile.model.trim() }) "模型已命中列表" else "模型未在列表中，仍可手动指定"
                    } else ""
                    val summary = "连接成功 · Key 有效" + if (names.isNotEmpty()) " · 模型 ${names.size} 个" else ""
                    val detail = listOfNotNull(
                        "GET /models 返回 200",
                        modelInfo.takeIf { it.isNotBlank() },
                        "延迟 ${elapsed}ms",
                    ).joinToString(" · ")
                    return@withContext ConnectionReport(true, summary, detail, elapsed, models = names)
                }
                if (code == 401 || code == 403) {
                    return@withContext ConnectionReport(false, "认证失败（HTTP $code）", "API Key 无效或无权限，请检查密钥与账号状态。", elapsed)
                }
                if (code == 429) {
                    return@withContext ConnectionReport(true, "配置有效，但请求受限（HTTP 429）", "频率或额度受限，稍后重试。", elapsed)
                }
                if (code != 404) {
                    return@withContext ConnectionReport(false, "服务端错误（HTTP $code）", errorText(text).ifBlank { "请稍后重试或检查服务状态。" }, elapsed)
                }
            }

            // ② 404 时降级：POST /chat/completions 最小对话
            val payload = JSONObject().apply {
                put("model", profile.model.trim().ifBlank { "gpt-4o-mini" })
                put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "ping")))
                put("max_tokens", 1)
                put("stream", false)
            }
            val chatReq = authed(
                Request.Builder().url("$base/chat/completions").post(payload.toString().toRequestBody(jsonType)),
                profile,
            ).build()
            testClient.newCall(chatReq).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - started
                val code = resp.code
                val text = resp.body?.string().orEmpty()
                when {
                    code in 200..299 -> ConnectionReport(
                        true, "连接成功 · 对话接口可用",
                        "GET /models 未提供，已用 /chat/completions 探测成功 · 延迟 ${elapsed}ms", elapsed,
                    )
                    code == 404 -> ConnectionReport(
                        false, "接口地址可能不正确（HTTP 404）",
                        "请确认地址是否包含 /v1 等路径前缀，例如 https://host/v1。", elapsed,
                    )
                    code == 401 || code == 403 -> ConnectionReport(false, "认证失败（HTTP $code）", "API Key 无效或无权限。", elapsed)
                    code == 429 -> ConnectionReport(true, "配置有效，但请求受限（HTTP 429）", "频率或额度受限，稍后重试。", elapsed)
                    else -> ConnectionReport(
                        false, "对话接口返回 HTTP $code",
                        errorText(text).ifBlank { "请检查模型名是否正确，或服务端是否可用。" }, elapsed,
                    )
                }
            }
        } catch (e: Exception) {
            val elapsed = System.currentTimeMillis() - started
            ConnectionReport(false, "连接失败", humanError(e), elapsed)
        }
    }

    /** 显式拉取模型列表（GET /models）。 */
    suspend fun fetchModels(profile: ProviderProfile): ModelFetchResult = withContext(Dispatchers.IO) {
        val base = base(profile)
        if (base.isBlank()) return@withContext ModelFetchResult(false, message = "请先填写接口地址")
        NetworkGuard.validateBaseUrl(base)?.let { err ->
            return@withContext ModelFetchResult(false, message = err)
        }
        if (profile.apiKey.isBlank()) return@withContext ModelFetchResult(false, message = "请先填写 API Key")
        val started = System.currentTimeMillis()
        try {
            val req = authed(Request.Builder().url("$base/models").get(), profile).build()
            testClient.newCall(req).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - started
                val text = resp.body?.string().orEmpty()
                when {
                    resp.code in 200..299 -> {
                        val names = parseModelIds(text).distinct()
                        if (names.isEmpty()) {
                            ModelFetchResult(false, message = "接口未返回模型列表，可手动填写模型名称", latencyMs = elapsed)
                        } else {
                            ModelFetchResult(true, models = names, message = "已拉取 ${names.size} 个模型", latencyMs = elapsed)
                        }
                    }
                    resp.code == 401 || resp.code == 403 ->
                        ModelFetchResult(false, message = "认证失败（HTTP ${resp.code}），请检查 API Key", latencyMs = elapsed)
                    resp.code == 404 ->
                        ModelFetchResult(false, message = "接口不支持 /models（HTTP 404），请手动填写模型名称", latencyMs = elapsed)
                    else -> ModelFetchResult(
                        false,
                        message = "拉取失败（HTTP ${resp.code}）" + errorText(text).let { if (it.isBlank()) "" else "：$it" },
                        latencyMs = elapsed,
                    )
                }
            }
        } catch (e: Exception) {
            ModelFetchResult(false, message = humanError(e))
        }
    }

    // ---------- 能力探测 ----------

    private data class HttpOutcome(val code: Int, val body: String = "", val error: String = "") {
        val ok: Boolean get() = code in 200..299
    }

    private fun postChat(profile: ProviderProfile, payload: JSONObject): HttpOutcome {
        return try {
            val request = authed(
                Request.Builder().url("${base(profile)}/chat/completions").post(payload.toString().toRequestBody(jsonType)),
                profile,
            ).build()
            testClient.newCall(request).execute().use { resp ->
                HttpOutcome(resp.code, resp.body?.string().orEmpty())
            }
        } catch (e: Exception) {
            HttpOutcome(0, error = humanError(e))
        }
    }

    /** 网络或鉴权失败无法下结论 → UNKNOWN；明确的请求错误 → UNSUPPORTED。 */
    private fun statusOf(outcome: HttpOutcome): CapStatus = when {
        outcome.code == 0 -> CapStatus.UNKNOWN
        outcome.ok -> CapStatus.SUPPORTED
        outcome.code == 401 || outcome.code == 403 || outcome.code == 408 || outcome.code == 429 || outcome.code >= 500 -> CapStatus.UNKNOWN
        else -> CapStatus.UNSUPPORTED
    }

    private fun chatPayload(profile: ProviderProfile, messages: JSONArray, maxTokens: Int = 8): JSONObject =
        JSONObject().apply {
            put("model", profile.model.trim())
            put("messages", messages)
            put("max_tokens", maxTokens)
            put("stream", false)
        }

    private fun userMessage(content: Any): JSONObject =
        JSONObject().put("role", "user").put("content", content)

    private fun probeText(profile: ProviderProfile): CapStatus {
        val payload = chatPayload(profile, JSONArray().put(userMessage("ping")))
        return statusOf(postChat(profile, payload))
    }

    private fun probeStream(profile: ProviderProfile): CapStatus {
        val payload = chatPayload(profile, JSONArray().put(userMessage("hi"))).apply {
            put("stream", true)
        }
        val request = authed(
            Request.Builder().url("${base(profile)}/chat/completions").post(payload.toString().toRequestBody(jsonType)),
            profile,
        ).build()
        return try {
            streamClient.newBuilder().readTimeout(30, TimeUnit.SECONDS).build().newCall(request).execute().use { resp ->
                val code = resp.code
                if (code == 401 || code == 403 || code == 408 || code == 429 || code >= 500) return CapStatus.UNKNOWN
                if (code !in 200..299) return CapStatus.UNSUPPORTED
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                val source = resp.body?.source() ?: return CapStatus.UNKNOWN
                var sawData = false
                var lines = 0
                while (!source.exhausted() && lines < 60) {
                    val line = source.readUtf8Line() ?: break
                    lines++
                    val t = line.trim()
                    if (t.startsWith("data:")) {
                        val data = t.removePrefix("data:").trim()
                        if (data.isNotEmpty()) {
                            sawData = true
                            if (data == "[DONE]" || data.contains("choices") || data.contains("delta")) break
                        }
                    }
                }
                when {
                    sawData || contentType.contains("text/event-stream") -> CapStatus.SUPPORTED
                    contentType.contains("json") -> CapStatus.UNSUPPORTED
                    else -> CapStatus.UNKNOWN
                }
            }
        } catch (_: Throwable) {
            CapStatus.UNKNOWN
        }
    }

    private fun probeVision(profile: ProviderProfile): CapStatus {
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", "What is in this image?"))
            .put(
                JSONObject()
                    .put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:image/png;base64,$TINY_PNG_BASE64")),
            )
        val payload = chatPayload(profile, JSONArray().put(userMessage(content)))
        return statusOf(postChat(profile, payload))
    }

    private fun weatherTools(): JSONArray = JSONArray().put(
        JSONObject()
            .put("type", "function")
            .put(
                "function",
                JSONObject()
                    .put("name", "get_weather")
                    .put("description", "Get current weather for a city")
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "object")
                            .put(
                                "properties",
                                JSONObject().put(
                                    "city",
                                    JSONObject().put("type", "string").put("description", "City name"),
                                ),
                            )
                            .put("required", JSONArray().put("city")),
                    ),
            ),
    )

    private fun probeTools(profile: ProviderProfile): CapStatus {
        val payload = chatPayload(
            profile,
            JSONArray().put(userMessage("What is the weather in Beijing? Use the get_weather tool.")),
            maxTokens = 16,
        ).apply {
            put("tools", weatherTools())
            put("tool_choice", "auto")
        }
        return statusOf(postChat(profile, payload))
    }

    private fun probeMultiTurnTools(profile: ProviderProfile, toolsStatus: CapStatus): CapStatus {
        if (toolsStatus == CapStatus.UNSUPPORTED) return CapStatus.UNSUPPORTED
        if (toolsStatus != CapStatus.SUPPORTED) return CapStatus.UNKNOWN
        val firstUser = userMessage("Get the weather in Beijing using the get_weather tool.")
        val payload1 = chatPayload(profile, JSONArray().put(firstUser), maxTokens = 48).apply {
            put("tools", weatherTools())
            put("tool_choice", JSONObject().put("type", "function").put("function", JSONObject().put("name", "get_weather")))
        }
        val out1 = postChat(profile, payload1)
        if (!out1.ok) return statusOf(out1)
        val message1 = runCatching {
            JSONObject(out1.body).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
        }.getOrNull() ?: return CapStatus.UNKNOWN
        val call = message1.optJSONArray("tool_calls")?.optJSONObject(0) ?: return CapStatus.UNKNOWN
        val callId = call.textOrEmpty("id").ifBlank { "call_0" }
        val toolResult = JSONObject().put("role", "tool").put("tool_call_id", callId).put("content", "{\"weather\":\"sunny\",\"temp\":21}")
        val payload2 = chatPayload(profile, JSONArray().put(firstUser).put(message1).put(toolResult), maxTokens = 16).apply {
            put("tools", weatherTools())
        }
        val out2 = postChat(profile, payload2)
        if (!out2.ok) return statusOf(out2)
        val hasFinal = runCatching {
            val msg = JSONObject(out2.body).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            msg != null && (msg.textOrEmpty("content").isNotBlank() || (msg.optJSONArray("tool_calls")?.length() ?: 0) > 0)
        }.getOrDefault(false)
        return if (hasFinal) CapStatus.SUPPORTED else CapStatus.UNKNOWN
    }

    private fun probeAudio(profile: ProviderProfile): CapStatus {
        val audio = JSONObject()
            .put("type", "input_audio")
            .put("input_audio", JSONObject().put("data", tinyWavBase64()).put("format", "wav"))
        val payload = chatPayload(profile, JSONArray().put(userMessage(JSONArray().put(audio))))
        return statusOf(postChat(profile, payload))
    }

    private fun probeReasoning(profile: ProviderProfile): CapStatus {
        val payload = chatPayload(
            profile,
            JSONArray().put(userMessage("What is 17 * 23? Think step by step.")),
            maxTokens = 96,
        ).apply {
            put("reasoning_effort", "low")
        }
        val out = postChat(profile, payload)
        if (!out.ok) return statusOf(out)
        val message = runCatching {
            JSONObject(out.body).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
        }.getOrNull() ?: return CapStatus.UNKNOWN
        val reasoning = message.textOrEmpty("reasoning_content").ifEmpty { message.textOrEmpty("reasoning") }
        return if (reasoning.isNotBlank()) CapStatus.SUPPORTED else CapStatus.UNKNOWN
    }

    /**
     * 依次探测各能力，每完成一项回调一次。
     * 所有请求均为最小化负载；探测结果只代表“该模型名 + 该接口”当前表现。
     */
    suspend fun probeCapabilities(
        profile: ProviderProfile,
        onResult: (Capability, CapStatus) -> Unit = { _, _ -> },
    ): Map<Capability, CapStatus> = withContext(Dispatchers.IO) {
        val results = linkedMapOf<Capability, CapStatus>()
        for (cap in Capability.entries) {
            val status = try {
                when (cap) {
                    Capability.TEXT -> probeText(profile)
                    Capability.STREAM -> probeStream(profile)
                    Capability.VISION -> probeVision(profile)
                    Capability.TOOLS -> probeTools(profile)
                    Capability.MULTI_TURN_TOOLS -> probeMultiTurnTools(profile, results[Capability.TOOLS] ?: CapStatus.UNKNOWN)
                    Capability.AUDIO -> probeAudio(profile)
                    Capability.REASONING -> probeReasoning(profile)
                }
            } catch (_: Throwable) {
                CapStatus.UNKNOWN
            }
            results[cap] = status
            try {
                onResult(cap, status)
            } catch (_: Throwable) {
                // 回调异常不影响后续探测
            }
        }
        results
    }

    // ---------- 对话 ----------

    fun streamChat(
        profile: ProviderProfile,
        history: List<ChatMessage>,
        systemPrompt: String,
        effort: Effort,
        resolve: (AttachmentRef) -> ResolvedAttachment? = { null },
        autoCompactHistory: Boolean = true,
    ): Flow<StreamEvent> = callbackFlow {
        val base = base(profile)
        if (base.isBlank() || profile.apiKey.isBlank() || profile.model.isBlank()) {
            trySend(StreamEvent.Failure("配置不完整：请先在「模型设置」里填写接口地址、API Key 与模型名称"))
            close()
            return@callbackFlow
        }
        NetworkGuard.validateBaseUrl(base)?.let { err ->
            trySend(StreamEvent.Failure(err))
            close()
            return@callbackFlow
        }
        val system = systemPrompt.trim()
        val contextTokens = profile.contextInput.coerceAtLeast(1024)
        val maxOut = effectiveMaxOutput(profile.maxTokens, contextTokens)
        val budget = (contextTokens - estimateTokens(system) - maxOut - 64).coerceAtLeast(256)
        val recent = prepareChatHistoryForBudget(history, budget, autoCompactHistory).messages
        val messages = JSONArray()
        if (system.isNotBlank()) {
            messages.put(JSONObject().put("role", "system").put("content", system))
        }
        recent.forEach { m ->
            messages.put(JSONObject().put("role", m.role.wire).put("content", contentFor(m, profile, resolve)))
        }
        val payload = JSONObject().apply {
            put("model", profile.model.trim())
            put("messages", messages)
            put("stream", profile.streaming)
            put("temperature", (profile.temperature ?: 0.7f).toDouble())
            put("max_tokens", maxOut)
            putConfiguredSampling(profile)
            when {
                // 关闭思考：按供应商附带关闭参数；开启时只在指定强度档位时附带 reasoning_effort
                !profile.reasoning -> putThinkingOff(profile.baseUrl)
                effort != Effort.AUTO -> put("reasoning_effort", wireEffort(effort))
            }
        }
        val request = authed(
            Request.Builder().url("$base/chat/completions").post(payload.toString().toRequestBody(jsonType)),
            profile,
        ).build()

        // 关闭 SSE 时走整段返回：一次请求取完整内容后发出
        if (!profile.streaming) {
            try {
                testClient.newBuilder()
                    .readTimeout(profile.timeoutSec.coerceIn(10, 300).toLong(), TimeUnit.SECONDS)
                    .build()
                    .newCall(request)
                    .execute()
                    .use { resp ->
                        val text = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) {
                            val suffix = errorText(text)
                            trySend(StreamEvent.Failure("请求失败（HTTP ${resp.code}）" + if (suffix.isBlank()) "" else "：$suffix"))
                            close()
                            return@callbackFlow
                        }
                        val message = runCatching {
                            JSONObject(text).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                        }.getOrNull()
                        if (message == null) {
                            trySend(StreamEvent.Failure("响应格式无法解析，请检查接口是否为 OpenAI 兼容协议"))
                            close()
                            return@callbackFlow
                        }
                        val content = message.textOrEmpty("content")
                        val reasoning = message.textOrEmpty("reasoning_content").ifEmpty { message.textOrEmpty("reasoning") }
                        if (content.isNotEmpty() || reasoning.isNotEmpty()) {
                            trySend(StreamEvent.Delta(content, reasoning))
                        }
                        trySend(StreamEvent.Completed)
                        close()
                    }
            } catch (e: Exception) {
                trySend(StreamEvent.Failure(humanError(e)))
                close()
            }
            return@callbackFlow
        }

        val streamedText = StringBuilder()
        val streamedReasoning = StringBuilder()
        var streamFinishReason = ""
        var streamClosed = false
        fun completeStream() {
            if (streamClosed) return
            streamClosed = true
            // 思考阶段吃光 max_tokens 被 length 截断、正文为 0：明确报错，而不是留下一条只有思考的空白回答
            if (streamFinishReason == "length" && streamedText.isEmpty() && streamedReasoning.isNotEmpty()) {
                trySend(StreamEvent.Failure(reasoningTruncatedMessage(maxOut, streamedReasoning.length)))
            } else {
                trySend(StreamEvent.Completed)
            }
            close()
        }
        val listener = object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) = Unit

            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                val chunk = data.trim()
                if (chunk.isEmpty()) return
                if (chunk == "[DONE]") {
                    completeStream()
                    return
                }
                try {
                    val obj = JSONObject(chunk)
                    obj.optJSONObject("error")?.let { err ->
                        val message = err.textOrEmpty("message").ifBlank { "服务端返回错误" }
                        trySend(StreamEvent.Failure(message))
                    }
                    val choices = obj.optJSONArray("choices") ?: return
                    if (choices.length() == 0) return
                    val choice = choices.optJSONObject(0) ?: return
                    choice.textOrEmpty("finish_reason").takeIf { it.isNotBlank() }?.let { streamFinishReason = it }
                    val delta = choice.optJSONObject("delta") ?: return
                    val text = delta.textOrEmpty("content")
                    val reasoning = delta.textOrEmpty("reasoning_content").ifEmpty { delta.textOrEmpty("reasoning") }
                    if (text.isNotEmpty() || reasoning.isNotEmpty()) {
                        streamedText.append(text)
                        streamedReasoning.append(reasoning)
                        trySend(StreamEvent.Delta(text, reasoning))
                    }
                } catch (_: Throwable) {
                    // 忽略无法解析的心跳/注释帧
                }
            }

            override fun onClosed(eventSource: EventSource) {
                completeStream()
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                val code = response?.code
                val body = runCatching { response?.body?.string() }.getOrNull().orEmpty()
                val message = when {
                    code != null -> {
                        val suffix = errorText(body)
                        "请求失败（HTTP $code）" + if (suffix.isBlank()) "" else "：$suffix"
                    }
                    t is UnknownHostException -> "无法解析域名，请检查接口地址或网络"
                    t is SocketTimeoutException -> "请求超时，请检查网络或增大超时时间"
                    t != null -> "连接中断：${t.message ?: t.javaClass.simpleName}"
                    else -> "连接中断，请稍后重试"
                }
                trySend(StreamEvent.Failure(message))
                close()
            }
        }
        val eventSource = EventSources.createFactory(streamClient).newEventSource(request, listener)
        awaitClose { eventSource.cancel() }
    }.flowOn(Dispatchers.IO)

    // ---------- 工具调用循环（OpenAI 兼容 tools / tool_calls） ----------

    private data class ToolCallAcc(var id: String, var name: String, val args: StringBuilder)

    /**
     * 与 [streamChat] 相同的请求配置，但支持 OpenAI 兼容的工具调用：
     * 流式/非流式累积 tool_calls → 回调 [executeTool] 执行 → 以 role=tool 回填 → 继续生成；
     * 最多 [MAX_TOOL_ROUNDS] 轮，最后一轮不再下发工具，要求模型直接给出最终答复。
     */
    fun streamChatWithTools(
        profile: ProviderProfile,
        history: List<ChatMessage>,
        systemPrompt: String,
        effort: Effort,
        resolve: (AttachmentRef) -> ResolvedAttachment?,
        toolsJson: String,
        executeTool: suspend (name: String, arguments: String) -> String,
        autoCompactHistory: Boolean = true,
    ): Flow<StreamEvent> = flow {
        val base = base(profile)
        if (base.isBlank() || profile.apiKey.isBlank() || profile.model.isBlank()) {
            emit(StreamEvent.Failure("配置不完整：请先在「模型设置」里填写接口地址、API Key 与模型名称"))
            return@flow
        }
        NetworkGuard.validateBaseUrl(base)?.let { err ->
            emit(StreamEvent.Failure(err))
            return@flow
        }
        val system = systemPrompt.trim()
        val contextTokens = profile.contextInput.coerceAtLeast(1024)
        val maxOut = effectiveMaxOutput(profile.maxTokens, contextTokens)
        val budget = (contextTokens - estimateTokens(system) - maxOut - 64).coerceAtLeast(256)
        val recent = prepareChatHistoryForBudget(history, budget, autoCompactHistory).messages
        val messages = JSONArray()
        val systemMessage = if (system.isNotBlank()) JSONObject().put("role", "system").put("content", system) else null
        if (systemMessage != null) messages.put(systemMessage)
        recent.forEach { m ->
            messages.put(JSONObject().put("role", m.role.wire).put("content", contentFor(m, profile, resolve)))
        }
        val tools = runCatching { JSONArray(toolsJson) }.getOrDefault(JSONArray())
        var round = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val useTools = round < MAX_TOOL_ROUNDS && tools.length() > 0
            // 工具轮次用尽后不再下发 tools：必须明确告知模型停止调用、直接作答，
            // 否则模型会把 <tool_call> 标记直接写进正文（最终漏成乱码文本）。
            if (!useTools && round > 0 && tools.length() > 0) {
                val hint = "\n\n【系统提示】工具调用次数已达上限，本轮不要再调用任何工具，也不要输出 <tool_call> 等函数调用标记；" +
                    "请直接基于已经获得的资料和自身知识给出最终回答，资料不足时如实说明。"
                if (systemMessage != null) systemMessage.put("content", system + hint)
                else messages.put(JSONObject().put("role", "user").put("content", hint.trim()))
            }
            val payload = JSONObject().apply {
                put("model", profile.model.trim())
                put("messages", messages)
                put("stream", profile.streaming)
                put("temperature", (profile.temperature ?: 0.7f).toDouble())
                put("max_tokens", maxOut)
                putConfiguredSampling(profile)
                when {
                    !profile.reasoning -> putThinkingOff(profile.baseUrl)
                    effort != Effort.AUTO -> put("reasoning_effort", wireEffort(effort))
                }
                if (useTools) {
                    put("tools", tools)
                    put("tool_choice", "auto")
                }
            }
            val request = authed(
                Request.Builder().url("$base/chat/completions").post(payload.toString().toRequestBody(jsonType)),
                profile,
            ).build()
            val content = StringBuilder()
            val reasoning = StringBuilder()
            var finishReason = ""
            val toolAcc = LinkedHashMap<Int, ToolCallAcc>()
            // 正文里的内联工具调用标记（<tool_call>…</tool_call>）不进 UI：完整块扣下，只展示普通文本
            val markupFilter = ToolCallMarkupFilter()
            val visibleContent = StringBuilder()
            val client = if (profile.streaming) streamClient else streamClient.newBuilder()
                .readTimeout(profile.timeoutSec.coerceIn(10, 300).toLong(), TimeUnit.SECONDS)
                .build()
            val call = client.newCall(request)
            val job = currentCoroutineContext()[Job]
            val handle = job?.invokeOnCompletion { call.cancel() }
            try {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val text = resp.body?.string().orEmpty()
                        val suffix = errorText(text)
                        // 首轮 400/422 多数是服务端不接受 tools / tool_choice 参数：统一降级为普通对话重试一次
                        val toolUnsupported = round == 0 && resp.code in 400..422
                        if (toolUnsupported) {
                            // 该接口/模型不支持 tools 参数：自动降级为普通对话，保证不影响原有会话
                            emitAll(streamChat(profile, history, systemPrompt, effort, resolve))
                            return@flow
                        }
                        emit(StreamEvent.Failure("请求失败（HTTP ${resp.code}）" + if (suffix.isBlank()) "" else "：$suffix"))
                        return@flow
                    }
                    if (!profile.streaming) {
                        val text = resp.body?.string().orEmpty()
                        val choiceObj = runCatching {
                            JSONObject(text).optJSONArray("choices")?.optJSONObject(0)
                        }.getOrNull()
                        val message = choiceObj?.optJSONObject("message")
                        if (message == null) {
                            emit(StreamEvent.Failure("响应格式无法解析，请检查接口是否为 OpenAI 兼容协议"))
                            return@flow
                        }
                        finishReason = choiceObj?.textOrEmpty("finish_reason") ?: ""
                        val c = message.textOrEmpty("content")
                        val r = message.textOrEmpty("reasoning_content").ifEmpty { message.textOrEmpty("reasoning") }
                        if (c.isNotEmpty() || r.isNotEmpty()) {
                            content.append(c)
                            reasoning.append(r)
                            val visible = markupFilter.feed(c)
                            if (visible.isNotEmpty()) visibleContent.append(visible)
                            emit(StreamEvent.Delta(visible, r))
                        }
                        message.optJSONArray("tool_calls")?.let { arr ->
                            for (i in 0 until arr.length()) {
                                val tc = arr.optJSONObject(i) ?: continue
                                val fn = tc.optJSONObject("function")
                                val idx = tc.optInt("index", i)
                                toolAcc[idx] = ToolCallAcc(
                                    id = tc.optString("id", ""),
                                    name = fn?.textOrEmpty("name").orEmpty(),
                                    args = StringBuilder(fn?.textOrEmpty("arguments").orEmpty()),
                                )
                            }
                        }
                    } else {
                        val source = resp.body?.source()
                        if (source == null) {
                            emit(StreamEvent.Failure("连接中断，请稍后重试"))
                            return@flow
                        }
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val line = source.readUtf8Line() ?: break
                            if (!line.startsWith("data:")) continue
                            val data = line.removePrefix("data:").trim()
                            if (data.isEmpty()) continue
                            if (data == "[DONE]") break
                            try {
                                val obj = JSONObject(data)
                                obj.optJSONObject("error")?.let { err ->
                                    throw IOException(err.textOrEmpty("message").ifBlank { "服务端返回错误" })
                                }
                                val choice = obj.optJSONArray("choices")?.optJSONObject(0) ?: continue
                                choice.textOrEmpty("finish_reason").takeIf { it.isNotBlank() }?.let { fr ->
                                    finishReason = fr
                                    android.util.Log.i("AiClient", "stream finish_reason=$fr usage=${obj.opt("usage") ?: ""}")
                                }
                                val delta = choice.optJSONObject("delta") ?: continue
                                val c = delta.textOrEmpty("content")
                                val r = delta.textOrEmpty("reasoning_content").ifEmpty { delta.textOrEmpty("reasoning") }
                                if (c.isNotEmpty()) {
                                    content.append(c)
                                    val visible = markupFilter.feed(c)
                                    if (visible.isNotEmpty()) {
                                        visibleContent.append(visible)
                                        emit(StreamEvent.Delta(visible, ""))
                                    }
                                }
                                if (r.isNotEmpty()) {
                                    reasoning.append(r)
                                    emit(StreamEvent.Delta("", r))
                                }
                                delta.optJSONArray("tool_calls")?.let { arr ->
                                    for (i in 0 until arr.length()) {
                                        val tc = arr.optJSONObject(i) ?: continue
                                        val idx = tc.optInt("index", i)
                                        val acc = toolAcc.getOrPut(idx) { ToolCallAcc("", "", StringBuilder()) }
                                        tc.textOrEmpty("id").takeIf { it.isNotBlank() }?.let { acc.id = it }
                                        tc.optJSONObject("function")?.let { fn ->
                                            fn.textOrEmpty("name").takeIf { it.isNotBlank() }?.let { n ->
                                                if (acc.name.isEmpty()) acc.name = n
                                            }
                                            fn.textOrEmpty("arguments").let { acc.args.append(it) }
                                        }
                                    }
                                }
                            } catch (e: IOException) {
                                throw e
                            } catch (_: Throwable) {
                                // 忽略无法解析的心跳 / 注释帧
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                emit(StreamEvent.Failure(humanError(e)))
                return@flow
            } finally {
                handle?.dispose()
            }
            // 冲掉过滤器里残留的普通文本；未闭合的残缺工具标记直接丢弃，避免半截标签漏进正文
            val tailVisible = markupFilter.finish()
            if (tailVisible.isNotEmpty()) {
                visibleContent.append(tailVisible)
                emit(StreamEvent.Delta(tailVisible, ""))
            }
            var calls = toolAcc.values.filter { it.name.isNotBlank() }
            val inlineBlocks = markupFilter.blocks
            if (calls.isEmpty() && useTools && inlineBlocks.isNotEmpty()) {
                // 服务端没把标记解析成结构化 tool_calls（部分 OpenAI 兼容端点 / 本地引擎会把标记直接写进正文）：
                // 用本地解析器还原成工具调用继续执行，而不是把 <tool_call> 原文当成回答展示。
                val inline = inlineBlocks.flatMap { LocalToolParser.parse(it) }
                if (inline.isNotEmpty()) {
                    calls = inline.mapIndexed { i, call ->
                        ToolCallAcc("call_${round}_$i", call.name, StringBuilder(call.arguments))
                    }
                }
            }
            // 思考阶段吃光 max_tokens 被 length 截断、正文为 0：明确报错，提示调大最大输出或降低思考，避免静默返回空回答
            if (finishReason == "length" && content.isEmpty() && reasoning.isNotEmpty() && (!useTools || calls.isEmpty())) {
                emit(StreamEvent.Failure(reasoningTruncatedMessage(maxOut, reasoning.length)))
                return@flow
            }
            if (!useTools || calls.isEmpty()) {
                if (inlineBlocks.isNotEmpty()) {
                    // 标记块已被过滤器扣下、没有执行：给用户一句明确说明，避免正文突然断在半句
                    val note = if (!useTools) {
                        "已达到最大工具调用轮数（$MAX_TOOL_ROUNDS 轮），已忽略模型继续发起的工具调用"
                    } else {
                        "模型输出的工具调用无法解析，已忽略"
                    }
                    emit(StreamEvent.Delta("", "\n\n[$note]\n"))
                    if (visibleContent.isEmpty()) {
                        emit(StreamEvent.Delta("（$note；模型未给出最终回答，可重新发送问题或换更具体的问法重试。）", ""))
                    }
                }
                emit(StreamEvent.Completed)
                return@flow
            }
            // 把本轮 assistant 的 tool_calls 追加回上下文
            val tcJson = JSONArray()
            calls.forEachIndexed { i, acc ->
                if (acc.id.isBlank()) acc.id = "call_${round}_$i"
                tcJson.put(
                    JSONObject()
                        .put("id", acc.id)
                        .put("type", "function")
                        .put(
                            "function",
                            JSONObject()
                                .put("name", acc.name)
                                .put("arguments", acc.args.toString().ifBlank { "{}" }),
                        ),
                )
            }
            messages.put(
                JSONObject()
                    .put("role", "assistant")
                    .put("content", content.toString())
                    .put("tool_calls", tcJson),
            )
            val header = if (round == 0) "【工具调用】" else "【工具调用 · 第 ${round + 1} 轮】"
            emit(StreamEvent.Delta("", "\n\n$header\n"))
            calls.forEachIndexed { index, acc ->
                val argsStr = acc.args.toString().ifBlank { "{}" }
                val shortArgs = argsStr.replace(Regex("\\s+"), " ").take(160)
                val line = buildString {
                    append("· ").append(acc.name).append("（").append(LocalTools.labelOf(acc.name)).append("）")
                    if (shortArgs.isNotBlank() && shortArgs != "{}") append(' ').append(shortArgs)
                    append(" → ")
                }
                if (index >= MAX_TOOL_CALLS) {
                    val skipped = "[跳过] 单次回复最多执行 $MAX_TOOL_CALLS 次工具调用"
                    emit(StreamEvent.Delta("", "$line$skipped\n"))
                    messages.put(JSONObject().put("role", "tool").put("tool_call_id", acc.id).put("content", skipped))
                    return@forEachIndexed
                }
                emit(StreamEvent.Delta("", line))
                val result = try {
                    executeTool(acc.name, argsStr)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    "工具执行失败：${t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName}"
                }
                emit(StreamEvent.Delta("", result.replace(Regex("\\s+"), " ").take(220) + "\n"))
                messages.put(JSONObject().put("role", "tool").put("tool_call_id", acc.id).put("content", result))
            }
            round++
        }
    }.flowOn(Dispatchers.IO)

    /** 仅当配置档显式填写 Min-P / Presence Penalty 时透传给 OpenAI 兼容服务端（留空保持原请求不变）。 */
    private fun JSONObject.putConfiguredSampling(profile: ProviderProfile) {
        profile.presencePenalty?.let { put("presence_penalty", it.toDouble()) }
        profile.minP?.let { put("min_p", it.toDouble()) }
    }

    /** 关闭思考时的供应商参数：通义/百炼与硅基流动用 enable_thinking，智谱用 thinking，其余按 OpenAI 兼容推理网关惯例用 reasoning_effort=none。 */
    private fun JSONObject.putThinkingOff(baseUrl: String) {
        val host = baseUrl.lowercase()
        when {
            host.contains("dashscope") || host.contains("aliyuncs") || host.contains("siliconflow") ->
                put("enable_thinking", false)
            host.contains("bigmodel") ->
                put("thinking", JSONObject().put("type", "disabled"))
            else -> put("reasoning_effort", "none")
        }
    }

    /**
     * 把消息正文与附件拼成 OpenAI 兼容的 content：
     * 文本类附件以「[附件：名称] + 提取正文」形式追加；图片在配置开启「图片输入」时以 image_url data URL 发送。
     */
    private fun contentFor(
        m: ChatMessage,
        profile: ProviderProfile,
        resolve: (AttachmentRef) -> ResolvedAttachment?,
    ): Any {
        if (m.role != Role.USER || m.attachments.isEmpty()) return m.content
        val sb = StringBuilder(m.content)
        val imageParts = JSONArray()
        m.attachments.forEach { ref ->
            val data = resolve(ref)
            when (ref.kind) {
                FileKind.IMAGE -> {
                    val url = data?.dataUrl
                    when {
                        url == null -> sb.append("\n\n[图片附件：${ref.name}（文件已不在本机）]")
                        profile.vision -> imageParts.put(
                            JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", url)),
                        )
                        else -> sb.append("\n\n[图片附件：${ref.name}（当前配置未启用「图片输入」，未发送图片内容）]")
                    }
                }
                FileKind.OTHER -> sb.append("\n\n[附件：${ref.name}，${formatBytes(ref.size)}，该格式暂不支持文本提取]")
                else -> {
                    val text = data?.text.orEmpty()
                    if (text.isNotBlank()) {
                        sb.append("\n\n[附件：${ref.name}")
                        if (ref.truncated) sb.append("（内容较长，仅包含前 ${text.length} 字）")
                        sb.append("]\n").append(text)
                    } else {
                        sb.append("\n\n[附件：${ref.name}（未能提取文本内容）]")
                    }
                }
            }
        }
        if (imageParts.length() == 0) return sb.toString()
        val parts = JSONArray()
        if (sb.isNotBlank()) parts.put(JSONObject().put("type", "text").put("text", sb.toString()))
        for (i in 0 until imageParts.length()) parts.put(imageParts.opt(i))
        return parts
    }

    private fun wireEffort(effort: Effort): String = when (effort) {
        Effort.LOW -> "low"
        Effort.MEDIUM -> "medium"
        Effort.HIGH, Effort.XHIGH, Effort.MAX -> "high"
        Effort.AUTO -> "medium"
    }

    private fun parseModelIds(text: String): List<String> {
        return try {
            val trimmed = text.trim()
            val arr = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                JSONObject(trimmed).optJSONArray("data") ?: JSONArray()
            }
            val out = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.textOrEmpty("id").ifBlank { o.textOrEmpty("name") }
                if (id.isNotBlank()) out.add(id)
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun errorText(body: String): String {
        if (body.isBlank()) return ""
        return try {
            val o = JSONObject(body)
            val fromError = o.optJSONObject("error")?.textOrEmpty("message").orEmpty()
            if (fromError.isNotBlank()) fromError.take(200) else o.textOrEmpty("message").take(200)
        } catch (_: Throwable) {
            body.trim().take(160)
        }
    }

    private companion object {
        const val MAX_TOOL_ROUNDS = 4
        const val MAX_TOOL_CALLS = 6
        const val TINY_PNG_BASE64 =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII="

        fun tinyWavBase64(): String {
            val sampleRate = 8000
            val samples = 80
            val dataSize = samples * 2
            val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
            buf.put("RIFF".toByteArray(Charsets.US_ASCII))
            buf.putInt(36 + dataSize)
            buf.put("WAVE".toByteArray(Charsets.US_ASCII))
            buf.put("fmt ".toByteArray(Charsets.US_ASCII))
            buf.putInt(16)
            buf.putShort(1)
            buf.putShort(1)
            buf.putInt(sampleRate)
            buf.putInt(sampleRate * 2)
            buf.putShort(2)
            buf.putShort(16)
            buf.put("data".toByteArray(Charsets.US_ASCII))
            buf.putInt(dataSize)
            repeat(samples) { buf.putShort(0) }
            return Base64.encodeToString(buf.array(), Base64.NO_WRAP)
        }
    }
}
