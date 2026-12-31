package com.example.agentpad.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomToolTest {

    private fun args(vararg pairs: Pair<String, Any?>): JSONObject {
        val o = JSONObject()
        pairs.forEach { (k, v) -> o.put(k, v) }
        return o
    }

    @Test
    fun templateInterpolatesPlainEncodedAndWholeArgs() {
        val a = args("city" to "北京", "n" to 7, "flag" to true)
        assertEquals("北京", ToolTemplates.render("{{city}}", a))
        assertEquals("7", ToolTemplates.render("{{n}}", a))
        assertEquals("true", ToolTemplates.render("{{flag}}", a))
        // enc: 需要 URL 编码（中文会被 percent-encode）
        assertTrue(ToolTemplates.render("{{enc:city}}", a).startsWith("%"))
        // __args__ 返回完整 JSON
        assertEquals(a.toString(), ToolTemplates.render("{{__args__}}", a))
    }

    @Test
    fun templateMissingKeyReturnsEmptyAndNestedLookup() {
        val a = args("a" to JSONObject().put("b", "val"))
        assertEquals("", ToolTemplates.render("{{missing}}", a))
        assertEquals("val", ToolTemplates.render("{{a.b}}", a))
        assertEquals("", ToolTemplates.render("{{a.b.c}}", a))
    }

    @Test
    fun specJsonRoundtripPreservesFields() {
        val spec = CustomToolSpec(
            name = "get_weather",
            description = "查询天气",
            parameters = """{"type":"object","properties":{"city":{"type":"string"}},"required":["city"]}""",
            http = HttpToolConfig(
                method = "post",
                url = "/weather?city={{enc:city}}",
                headers = mapOf("X-Token" to "{{token}}"),
                body = """{"city":"{{city}}"}""",
                timeoutMs = 5000,
            ),
        )
        val restored = CustomToolSpec.fromJson(spec.toJson())
        assertTrue(restored != null)
        restored!!
        assertEquals(spec.name, restored.name)
        assertEquals(spec.description, restored.description)
        assertEquals("POST", restored.http!!.method)
        assertEquals(spec.http!!.url, restored.http!!.url)
        assertEquals("{{token}}", restored.http!!.headers["X-Token"])
        assertEquals(spec.http!!.body, restored.http!!.body)
    }

    @Test
    fun parserParsesArrayAndRejectsInvalid() {
        val json = """
            [
              {"name":"a","description":"da","parameters":{"type":"object"}},
              {"name":"b","description":"db","http":{"method":"GET","url":"https://x"}}
            ]
        """.trimIndent()
        val parsed = CustomToolParser.parseArray(json)
        assertEquals(2, parsed.size)
        assertEquals(listOf("a", "b"), parsed.map { it.name })
        assertNull(CustomToolParser.parseError(json))
        assertTrue(CustomToolParser.parseArray("not json").isEmpty())
        assertEquals("工具定义必须是 JSON 数组", CustomToolParser.parseError("not json"))
    }

    @Test
    fun openAiFunctionWrapsParameters() {
        val spec = CustomToolSpec("t", "d", """{"type":"object"}""")
        val fn = spec.toOpenAiFunction()
        assertEquals("function", fn.optString("type"))
        assertEquals("t", fn.optJSONObject("function").optString("name"))
        assertEquals("object", fn.optJSONObject("function").optJSONObject("parameters").optString("type"))
    }

    @Test
    fun renderUrlResolvesRelativeAndAbsolute() {
        val a = args("city" to "BJ")
        assertEquals(
            "https://api.x.com/weather?city=BJ",
            CustomToolExecutor.renderUrl("/weather?city={{city}}", "https://api.x.com/", a),
        )
        assertEquals(
            "https://abs.x.com/q=BJ",
            CustomToolExecutor.renderUrl("https://abs.x.com/q={{city}}", "https://api.x.com/", a),
        )
    }
}
