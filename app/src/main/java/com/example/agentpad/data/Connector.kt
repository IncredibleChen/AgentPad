package com.example.agentpad.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 工具连接器：一组共享 Base URL 与鉴权的 HTTP 工具，启用后其工具会注入模型工具循环。
 * API Key 由 [KeyVault] 加密后落盘，内存中是明文（仅用于构造请求头）。
 */
data class Connector(
    val id: String,
    val name: String,
    val description: String = "",
    val baseUrl: String = "",
    val apiKeyHeader: String = "Authorization",
    val apiKeyPrefix: String = "Bearer ",
    val apiKey: String = "",
    val tools: List<CustomToolSpec> = emptyList(),
    val enabled: Boolean = true,
) {
    fun authHeaderName(): String = apiKeyHeader.trim().ifBlank { "Authorization" }

    fun authHeaderValue(): String = if (apiKey.isBlank()) "" else apiKeyPrefix + apiKey

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("description", description)
        put("baseUrl", baseUrl)
        put("apiKeyHeader", apiKeyHeader)
        put("apiKeyPrefix", apiKeyPrefix)
        put("apiKey", KeyVault.encrypt(apiKey))
        put("enabled", enabled)
        val arr = JSONArray()
        tools.forEach { arr.put(it.toJson()) }
        put("tools", arr)
    }

    companion object {
        fun fromJson(o: JSONObject): Connector? {
            val name = o.optString("name", "").trim()
            if (name.isBlank()) return null
            val tools = ArrayList<CustomToolSpec>()
            o.optJSONArray("tools")?.let { arr ->
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { CustomToolSpec.fromJson(it)?.let(tools::add) }
            }
            return Connector(
                id = o.optString("id", UUID.randomUUID().toString()),
                name = name,
                description = o.optString("description", ""),
                baseUrl = o.optString("baseUrl", "").trimEnd('/'),
                apiKeyHeader = o.optString("apiKeyHeader", "Authorization"),
                apiKeyPrefix = o.optString("apiKeyPrefix", "Bearer "),
                apiKey = KeyVault.decrypt(o.optString("apiKey", "")),
                tools = tools.distinctBy { it.name },
                enabled = o.optBoolean("enabled", true),
            )
        }
    }
}
