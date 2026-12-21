package com.example.agentpad.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalToolParserTest {

    @Test
    fun parsesQwen35XmlCallWithoutParameters() {
        val raw = """<tool_call>
<function=list_documents>
</function>
</tool_call>"""
        val calls = LocalToolParser.parse(raw)
        assertEquals(1, calls.size)
        assertEquals("list_documents", calls[0].name)
        assertEquals("{}", calls[0].arguments)
        assertTrue(LocalToolParser.hasMarker(raw))
    }

    @Test
    fun parsesQwen35XmlCallWithParameters() {
        val raw = """<tool_call>
<function=create_document>
<parameter=kind>docx</parameter>
<parameter=name>年终汇报.docx</parameter>
<parameter=title>锅炉巡视岗位年终汇报</parameter>
<parameter=blocks>[{"style":"Heading1","text":"全年工作"},{"style":"Normal","text":"完成巡视 320 次"}]</parameter>
</function>
</tool_call>"""
        val calls = LocalToolParser.parse(raw)
        assertEquals(1, calls.size)
        assertEquals("create_document", calls[0].name)
        val args = JSONObject(calls[0].arguments)
        assertEquals("docx", args.getString("kind"))
        assertEquals("年终汇报.docx", args.getString("name"))
        val blocks = args.getJSONArray("blocks")
        assertEquals(2, blocks.length())
        assertEquals("Heading1", blocks.getJSONObject(0).getString("style"))
        assertEquals("完成巡视 320 次", blocks.getJSONObject(1).getString("text"))
    }

    @Test
    fun parsesQwen35XmlCallWithNamedAttributesAndText() {
        val raw = """<tool_call>
<function name="propose_edits">
<parameter name="docId">abc123</parameter>
<parameter name="baseRev">1</parameter>
<parameter name="summary">精简第二段</parameter>
<parameter name="ops">[{"op":"replace_paragraph","target":"p:2","text":"新的第二段"}]</parameter>
</function>
</tool_call>"""
        val calls = LocalToolParser.parse(raw)
        assertEquals(1, calls.size)
        assertEquals("propose_edits", calls[0].name)
        val args = JSONObject(calls[0].arguments)
        assertEquals("abc123", args.getString("docId"))
        assertEquals(1, args.getInt("baseRev"))
        assertEquals("replace_paragraph", args.getJSONArray("ops").getJSONObject(0).getString("op"))
    }

    @Test
    fun parsesMultipleXmlCallsInOneBlockAndJsonVariantStillWorks() {
        val raw = """<tool_call>
<function=get_current_time>
</function>
<function=create_document>
<parameter=kind>xlsx</parameter>
<parameter=rows>[["日期","参数"],["12-01",9.8]]</parameter>
</function>
</tool_call>"""
        val calls = LocalToolParser.parse(raw)
        assertEquals(2, calls.size)
        assertEquals("get_current_time", calls[0].name)
        assertEquals("create_document", calls[1].name)
        val args = JSONObject(calls[1].arguments)
        assertEquals("xlsx", args.getString("kind"))
        assertEquals(9.8, args.getJSONArray("rows").getJSONArray(1).getDouble(1), 0.0001)

        val jsonRaw = """<tool_call>{"name":"calculate","arguments":{"expression":"1+2"}}</tool_call>"""
        val jsonCalls = LocalToolParser.parse(jsonRaw)
        assertEquals(1, jsonCalls.size)
        assertEquals("calculate", jsonCalls[0].name)
        assertEquals("1+2", JSONObject(jsonCalls[0].arguments).getString("expression"))
    }

    @Test
    fun parsesTruncatedCallAsEmptyAndDetectsMarker() {
        val raw = """<tool_call>
<function=create_document>
<parameter=kind>docx</parameter>"""
        assertFalse(LocalToolParser.hasMarker(raw).not())
        assertTrue(LocalToolParser.parse(raw).isEmpty())
        assertFalse(LocalToolParser.hasMarker("普通文本回复，没有调用工具"))
    }
}
