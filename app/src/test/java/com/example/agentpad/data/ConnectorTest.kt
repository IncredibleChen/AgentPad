package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectorTest {

    private fun sampleTools() = listOf(
        CustomToolSpec(
            name = "get_weather",
            description = "查询天气",
            parameters = """{"type":"object","properties":{"city":{"type":"string"}},"required":["city"]}""",
            http = HttpToolConfig(method = "GET", url = "/weather?city={{enc:city}}"),
        ),
        CustomToolSpec(
            name = "list_orders",
            description = "列出订单",
            parameters = """{"type":"object"}""",
            http = HttpToolConfig(method = "GET", url = "https://orders.example.com/list"),
        ),
    )

    @Test
    fun connectorJsonRoundtripPreservesMetadataAndTools() {
        // apiKey 留空以绕开 Android Keystore（纯 JVM 单测不可用）
        val c = Connector(
            id = "conn-1",
            name = "订单中心",
            description = "内部订单服务",
            baseUrl = "https://api.example.com/",
            apiKeyHeader = "X-Api-Key",
            apiKeyPrefix = "",
            apiKey = "",
            tools = sampleTools(),
            enabled = false,
        )
        val restored = Connector.fromJson(c.toJson())
        assertTrue(restored != null)
        restored!!
        assertEquals(c.id, restored.id)
        assertEquals(c.name, restored.name)
        assertEquals("https://api.example.com", restored.baseUrl)
        assertEquals("X-Api-Key", restored.apiKeyHeader)
        assertEquals(false, restored.enabled)
        assertEquals(2, restored.tools.size)
        assertEquals("get_weather", restored.tools[0].name)
        assertEquals("/weather?city={{enc:city}}", restored.tools[0].http!!.url)
    }

    @Test
    fun authHeaderValueCombinesPrefixAndKey() {
        val withPrefix = Connector(id = "c", name = "n", apiKeyPrefix = "Bearer ", apiKey = "sk-123")
        assertEquals("Bearer sk-123", withPrefix.authHeaderValue())
        val noKey = Connector(id = "c", name = "n", apiKeyPrefix = "Bearer ", apiKey = "")
        assertEquals("", noKey.authHeaderValue())
        assertEquals("Authorization", Connector(id = "c", name = "n", apiKeyHeader = "  ").authHeaderName())
    }

    @Test
    fun skillPackParsesInlineToolsFrontmatter() {
        val md = """
            ---
            name: 天气助手
            description: 查询天气
            tools: [{"name":"get_weather","description":"查询天气","parameters":{"type":"object","properties":{"city":{"type":"string"}},"required":["city"]},"http":{"method":"GET","url":"/weather?city={{enc:city}}"}}]
            ---
            # 天气助手

            你是天气助手。
        """.trimIndent()
        val skill = SkillPack.parseSkillFromText(md, "天气助手")
        assertEquals(1, skill.tools.size)
        assertEquals("get_weather", skill.tools[0].name)
        assertEquals("/weather?city={{enc:city}}", skill.tools[0].http!!.url)
    }

    @Test
    fun skillPackParsesBlockScalarTools() {
        val md = """
            ---
            name: 天气助手
            tools: |
              [
                {"name":"get_weather","description":"查询天气","parameters":{"type":"object"}}
              ]
            ---
            # 天气助手
        """.trimIndent()
        val skill = SkillPack.parseSkillFromText(md, "天气助手")
        assertEquals(1, skill.tools.size)
        assertEquals("get_weather", skill.tools[0].name)
    }
}
