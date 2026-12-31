package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilePreviewTest {

    private fun ref(name: String, kind: FileKind = FileKind.OTHER, mime: String = "") =
        AttachmentRef(id = "id-$name", name = name, kind = kind, mime = mime)

    // ---------- previewModeOf ----------

    @Test
    fun previewModeCoversAllCommonTypes() {
        assertEquals(FilePreviewMode.HTML, previewModeOf("index.html", FileKind.HTML))
        assertEquals(FilePreviewMode.HTML, previewModeOf("INDEX.HTM", FileKind.HTML))
        assertEquals(FilePreviewMode.HTML, previewModeOf("logo.svg", FileKind.HTML))
        assertEquals(FilePreviewMode.JSON, previewModeOf("package.json", FileKind.JSON))
        assertEquals(FilePreviewMode.MARKDOWN, previewModeOf("README.md", FileKind.MARKDOWN))
        assertEquals(FilePreviewMode.TEXT, previewModeOf("config.yaml", FileKind.CODE))
        assertEquals(FilePreviewMode.TEXT, previewModeOf("notes.txt", FileKind.TEXT))
        assertEquals(FilePreviewMode.TEXT, previewModeOf("app.js", FileKind.CODE))
        assertEquals(FilePreviewMode.IMAGE, previewModeOf("photo.png", FileKind.IMAGE))
        assertEquals(FilePreviewMode.PDF, previewModeOf("manual.pdf", FileKind.PDF))
        assertEquals(FilePreviewMode.UNSUPPORTED, previewModeOf("archive.zip", FileKind.OTHER))
        assertEquals(FilePreviewMode.UNSUPPORTED, previewModeOf("a.docx", FileKind.DOCX))
    }

    @Test
    fun legacyTextRecordsAreRefinedByExtension() {
        // 旧版本把 html / json / md 统一存成 TEXT，也能正确预览
        assertEquals(FilePreviewMode.HTML, previewModeOf("report.html", FileKind.TEXT))
        assertEquals(FilePreviewMode.JSON, previewModeOf("data.json", FileKind.TEXT))
        assertEquals(FilePreviewMode.MARKDOWN, previewModeOf("guide.markdown", FileKind.TEXT))
        assertEquals(FilePreviewMode.TEXT, previewModeOf("log.txt", FileKind.TEXT))
    }

    @Test
    fun otherKindFallsBackToMime() {
        assertEquals(FilePreviewMode.IMAGE, previewModeOf("photo", FileKind.OTHER, "image/png"))
        assertEquals(FilePreviewMode.PDF, previewModeOf("doc", FileKind.OTHER, "application/pdf"))
    }

    @Test
    fun previewMimeInfersCommonExtensions() {
        assertEquals("text/html", previewMimeOf(ref("index.html")))
        assertEquals("application/json", previewMimeOf(ref("a.json")))
        assertEquals("application/pdf", previewMimeOf(ref("a.pdf")))
        assertEquals("image/svg+xml", previewMimeOf(ref("i.svg")))
        assertEquals("text/plain", previewMimeOf(ref("n.txt")))
        // 扩展名无法识别时退回记录里的 MIME，再退回通用二进制
        assertEquals("application/x-custom", previewMimeOf(ref("data.bin", mime = "application/x-custom")))
        assertEquals("application/octet-stream", previewMimeOf(ref("data.bin")))
    }

    // ---------- formatJsonPretty ----------

    @Test
    fun jsonPrettyFormatsObjectsAndArraysWithIndent() {
        val res = formatJsonPretty("""{"a":1,"b":[true,false,null],"c":{"d":"x y"},"e":[]}""")
        assertTrue(res is JsonFormatResult.Ok)
        val text = (res as JsonFormatResult.Ok).text
        assertEquals(
            "{\n" +
                "  \"a\": 1,\n" +
                "  \"b\": [\n" +
                "    true,\n" +
                "    false,\n" +
                "    null\n" +
                "  ],\n" +
                "  \"c\": {\n" +
                "    \"d\": \"x y\"\n" +
                "  },\n" +
                "  \"e\": []\n" +
                "}",
            text,
        )
        assertFalse(res.truncated)
    }

    @Test
    fun jsonPrettyKeepsStringContentVerbatim() {
        val raw = """{"msg":"a, b: {c} [d] \"q\"","n":-1.50e+3,"big":12345678901234567890}"""
        val res = formatJsonPretty(raw) as JsonFormatResult.Ok
        assertTrue(res.text.contains("\"msg\": \"a, b: {c} [d] \\\"q\\\"\""))
        assertTrue(res.text.contains("\"n\": -1.50e+3"))
        assertTrue(res.text.contains("\"big\": 12345678901234567890"))
    }

    @Test
    fun jsonPrettyReportsInvalidInput() {
        assertTrue(formatJsonPretty("") is JsonFormatResult.Error)
        assertTrue(formatJsonPretty("{") is JsonFormatResult.Error)
        assertTrue(formatJsonPretty("{\"a\": }") is JsonFormatResult.Error)
        assertTrue(formatJsonPretty("{\"a\":1}}") is JsonFormatResult.Error)
        assertTrue(formatJsonPretty("{\"a\":\"unterminated}") is JsonFormatResult.Error)
        assertTrue(formatJsonPretty("{\"a\": tru}") is JsonFormatResult.Error)
        assertTrue(formatJsonPretty("{\"a\" 1}") is JsonFormatResult.Error)
        val err = formatJsonPretty("{\n  \"a\": 1,\n  \"b\": nope\n}") as JsonFormatResult.Error
        assertTrue(err.message.contains("第 3 行"))
    }

    @Test
    fun jsonPrettyTruncatesOversizedOutput() {
        val big = "[" + (1..500).joinToString(",") + "]"
        val res = formatJsonPretty(big, maxChars = 100) as JsonFormatResult.Ok
        assertTrue(res.truncated)
        assertTrue(res.text.length <= 100)
    }

    // ---------- capPreviewChars ----------

    @Test
    fun capPreviewCharsTruncatesWithoutSplittingSurrogatePair() {
        val text = "abc😀def" // 表情占两个 char
        val capped = capPreviewChars(text, 4)
        assertTrue(capped.truncated)
        assertEquals("abc", capped.text) // 第 4 个 char 是高代理，不应被单独截出
        assertFalse(capPreviewChars("short", 20).truncated)
        assertEquals("", capPreviewChars("abc", 0).text)
    }

    // ---------- FilePreviewState tab management ----------

    @Test
    fun previewTabsOpenDedupeSelectAndCloseWithNeighborFallback() {
        val a = ref("a.html", FileKind.HTML)
        val b = ref("b.json", FileKind.JSON)
        val c = ref("c.md", FileKind.MARKDOWN)

        var st = FilePreviewState()
        st = st.withOpenedTab(a).withOpenedTab(b).withOpenedTab(c)
        assertEquals(listOf("id-a.html", "id-b.json", "id-c.md"), st.tabs.map { it.id })
        assertEquals("id-c.md", st.activeId)

        // 重复打开同一文件：不新增标签，仅置前
        st = st.withOpenedTab(a)
        assertEquals(3, st.tabs.size)
        assertEquals("id-a.html", st.activeId)

        // 选择不存在的标签：状态原样返回
        assertTrue(st.withSelectedTab("nope") === st)
        st = st.withSelectedTab("id-b.json")
        assertEquals("id-b.json", st.activeId)

        // 关闭非当前标签：前台不变
        st = st.withClosedTab("id-a.html")
        assertEquals(listOf("id-b.json", "id-c.md"), st.tabs.map { it.id })
        assertEquals("id-b.json", st.activeId)

        // 关闭当前标签：优先切到左侧相邻标签
        st = st.withSelectedTab("id-c.md").withClosedTab("id-c.md")
        assertEquals("id-b.json", st.activeId)

        // 关闭最后一个标签：activeId 清空（右侧栏回到文档视图 / 空状态）
        st = st.withClosedTab("id-b.json")
        assertTrue(st.tabs.isEmpty())
        assertNull(st.activeId)
        assertNull(st.active)
    }

    @Test
    fun closingFirstActiveTabFallsBackToNextRemaining() {
        val a = ref("a.txt", FileKind.TEXT)
        val b = ref("b.txt", FileKind.TEXT)
        val st = FilePreviewState().withOpenedTab(a).withOpenedTab(b).withSelectedTab("id-a.txt").withClosedTab("id-a.txt")
        assertEquals("id-b.txt", st.activeId)
        assertEquals(1, st.tabs.size)
    }
}
