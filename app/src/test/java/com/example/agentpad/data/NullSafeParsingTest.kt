package com.example.agentpad.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 远程流式解析的 JSON null 安全回归测试：
 * 推理模型思考阶段的 SSE 帧常见 `{"content": null, "reasoning_content": "..."}`，
 * Android org.json 的 optString 会把 JSON null 读成字面 "null" 拼进正文。
 */
class NullSafeParsingTest {

    @Test
    fun textOrEmptyTreatsJsonNullAsEmpty() {
        val delta = JSONObject("""{"content":null,"reasoning_content":"思考","tool_calls":null}""")
        assertEquals("", delta.textOrEmpty("content"))
        assertEquals("思考", delta.textOrEmpty("reasoning_content"))
        assertEquals("", delta.textOrEmpty("tool_calls"))
        // 缺失字段
        assertEquals("", delta.textOrEmpty("missing"))
        // 正常字符串、空串、数字
        assertEquals("正文", JSONObject("""{"content":"正文"}""").textOrEmpty("content"))
        assertEquals("", JSONObject("""{"content":""}""").textOrEmpty("content"))
        assertEquals("42", JSONObject("""{"content":42}""").textOrEmpty("content"))
    }

    @Test
    fun textOrEmptyKeepsLiteralNullString() {
        // 真正的字符串 "null" 原样返回（不会被当 JSON null 吞掉）
        assertEquals("null", JSONObject("""{"content":"null"}""").textOrEmpty("content"))
    }

    @Test
    fun repairStripsOnlyAllNullInjectedText() {
        // 整段都是 "null" 重复 → 清空（脏数据）
        assertEquals("", repairNullInjectedContent("null"))
        assertEquals("", repairNullInjectedContent("null".repeat(4)))
        assertEquals("", repairNullInjectedContent("null".repeat(3000)))
        // 空串/非 4 倍数/含其他内容 → 原样保留（不误伤正常正文）
        assertEquals("", repairNullInjectedContent(""))
        assertEquals("nul", repairNullInjectedContent("nul"))
        assertEquals("nullabc", repairNullInjectedContent("nullabc"))
        assertEquals("abcnull", repairNullInjectedContent("abcnull"))
        assertEquals("nullnullx", repairNullInjectedContent("nullnullx"))
        assertEquals(
            "null 在 Java 中表示空引用",
            repairNullInjectedContent("null 在 Java 中表示空引用"),
        )
    }

    @Test
    fun chatMessageFromJsonRepairsLegacyDirtyContent() {
        val raw = JSONObject(
            """{"id":"m1","role":"assistant","content":"${"null".repeat(100)}","reasoning":"正常思考","status":"DONE","error":""}""",
        )
        val msg = ChatMessage.fromJson(raw)
        assertEquals("", msg.content)
        assertEquals("正常思考", msg.reasoning)
        assertEquals(MessageStatus.DONE, msg.status)
        assertTrue(msg.id == "m1")
        // 正常内容不受影响
        val ok = ChatMessage.fromJson(
            JSONObject("""{"id":"m2","role":"assistant","content":"<html>ok</html>","reasoning":"","status":"DONE"}"""),
        )
        assertEquals("<html>ok</html>", ok.content)
    }
}
