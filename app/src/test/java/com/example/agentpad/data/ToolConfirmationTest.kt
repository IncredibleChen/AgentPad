package com.example.agentpad.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolConfirmationTest {

    @Test
    fun highRiskAndExternalToolsRequireConfirmation() {
        assertTrue(requiresToolConfirmation("propose_edits"))
        assertTrue(requiresToolConfirmation("export_document"))
        assertTrue(requiresToolConfirmation("web_search"))
        assertFalse(requiresToolConfirmation("read_document"))
        assertFalse(requiresToolConfirmation("list_documents"))
        assertFalse(requiresToolConfirmation("create_document"))
    }

    @Test
    fun trustAllBypassesConfirmationOnlyWhenEnabled() {
        assertTrue(shouldConfirmTool("propose_edits", autoExecuteTools = false))
        assertTrue(shouldConfirmTool("export_document", autoExecuteTools = false))
        assertTrue(shouldConfirmTool("web_search", autoExecuteTools = false))
        assertFalse(shouldConfirmTool("propose_edits", autoExecuteTools = true))
        assertFalse(shouldConfirmTool("export_document", autoExecuteTools = true))
        assertFalse(shouldConfirmTool("web_search", autoExecuteTools = true))
        assertFalse(shouldConfirmTool("read_document", autoExecuteTools = false))
        assertFalse(shouldConfirmTool("create_document", autoExecuteTools = false))
    }

    @Test
    fun proposeEditsConfirmationShowsFullTargetAndUntruncatedArguments() {
        val longSummary = "把第一段改成更正式的表达并保留全部数据：" + "非常长的修改说明".repeat(40)
        val longText = "新的正文内容".repeat(80)
        val ops = JSONArray().put(
            JSONObject()
                .put("op", "replace_paragraph")
                .put("target", "p:1")
                .put("text", longText),
        )
        val args = JSONObject()
            .put("docId", "doc-1")
            .put("baseRev", 2)
            .put("summary", longSummary)
            .put("ops", ops)
            .toString()
        val request = buildToolConfirmation(
            id = "c1",
            name = "propose_edits",
            arguments = args,
            searchProviderLabel = "博查 Bocha",
            currentDocDesc = "《年度报告.docx》（Word v2 id=doc-1）",
            docDescResolver = { "《年度报告.docx》（Word v2 id=doc-1）" },
        )
        assertTrue(request.target.contains("《年度报告.docx》"))
        assertTrue(request.keyDetails.contains(longSummary))
        assertTrue(request.keyDetails.contains(longText))
        assertTrue(request.fullArguments.contains(longSummary))
        assertTrue(request.fullArguments.contains(longText))
        assertTrue(request.target.isNotBlank())
    }

    @Test
    fun webSearchConfirmationShowsFullQuery() {
        val query = "骁龙 8 Elite 本地大模型 NPU 部署与量化参数完整对比 ".repeat(8).trim()
        val args = JSONObject().put("query", query).put("count", 8).toString()
        val request = buildToolConfirmation(
            id = "c2",
            name = "web_search",
            arguments = args,
            searchProviderLabel = "Tavily",
            currentDocDesc = "",
            docDescResolver = { "" },
        )
        assertTrue(request.target.contains("Tavily"))
        assertTrue(request.keyDetails.contains(query))
        assertTrue(request.fullArguments.contains(query))
        assertFalse(request.keyDetails.contains("…"))
    }
}
