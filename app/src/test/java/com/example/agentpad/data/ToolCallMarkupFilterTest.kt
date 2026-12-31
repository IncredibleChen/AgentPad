package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 流式内联工具调用标记过滤器：漏出的 <tool_call> 不能进正文，完整块要能被还原成工具调用。 */
class ToolCallMarkupFilterTest {

    private val leaked = "用户问的是上海人工智能发展现状。我来搜索一下最新信息。<tool_call>\n" +
        "<function=web_search>\n<parameter=query>\n上海市人工智能产业现状\n</parameter>\n" +
        "<parameter=count>\n5\n</parameter>\n</function>\n</tool_call>"

    @Test
    fun stripsInlineQwenToolCallFromVisibleText() {
        val f = ToolCallMarkupFilter()
        val visible = StringBuilder()
        // 按 3 字符切块，模拟流式 delta 把标记拆到多个分片里
        leaked.chunked(3).forEach { visible.append(f.feed(it)) }
        visible.append(f.finish())
        assertEquals("用户问的是上海人工智能发展现状。我来搜索一下最新信息。", visible.toString())
        assertEquals(1, f.blocks.size)
        val calls = LocalToolParser.parse(f.blocks[0])
        assertEquals(1, calls.size)
        assertEquals("web_search", calls[0].name)
        assertTrue(calls[0].arguments.contains("上海市人工智能产业现状"))
    }

    @Test
    fun passesPlainTextThroughUnchanged() {
        val f = ToolCallMarkupFilter()
        val sb = StringBuilder()
        "普通文本回复，包含数学公式 a < b 与 & 符号，没有调用工具。".chunked(2).forEach { sb.append(f.feed(it)) }
        sb.append(f.finish())
        assertEquals("普通文本回复，包含数学公式 a < b 与 & 符号，没有调用工具。", sb.toString())
        assertTrue(f.blocks.isEmpty())
        assertTrue(!f.droppedIncomplete)
    }

    @Test
    fun keepsTextAfterClosedBlockAndHandlesGemmaMarkers() {
        val f = ToolCallMarkupFilter()
        val raw = "前文<|tool_call>call:web_search{query:<|\"|>上海人工智能<|\"|>}<tool_call|>后文"
        assertEquals("前文后文", f.feed(raw) + f.finish())
        assertEquals(1, f.blocks.size)
        assertTrue(f.blocks[0].startsWith("<|tool_call>"))
    }

    @Test
    fun dropsUnclosedMarkupAtEndOfStream() {
        val f = ToolCallMarkupFilter()
        val visible = f.feed("我来搜索一下。<tool_call>\n<function=web_search>") + f.finish()
        assertEquals("我来搜索一下。", visible)
        assertTrue(f.droppedIncomplete)
    }
}
