package com.example.agentpad.data.office

import com.example.agentpad.data.FileKind
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64

class DocumentFileBuilderTest {

    // ---------- 类型识别 ----------

    @Test
    fun resolvesAllCommonCreateKinds() {
        fun spec(kind: String, name: String = "") = resolveCreatedFileSpec(kind, name)

        assertEquals(CreatedFileSpec(FileKind.HTML, "html"), spec("html"))
        assertEquals(CreatedFileSpec(FileKind.HTML, "html"), spec("HTML"))
        assertEquals(CreatedFileSpec(FileKind.HTML, "svg"), spec("svg"))
        assertEquals(CreatedFileSpec(FileKind.JSON, "json"), spec("json"))
        assertEquals(CreatedFileSpec(FileKind.MARKDOWN, "md"), spec("md"))
        assertEquals(CreatedFileSpec(FileKind.MARKDOWN, "md"), spec("markdown"))
        assertEquals(CreatedFileSpec(FileKind.CODE, "yaml"), spec("yaml"))
        assertEquals(CreatedFileSpec(FileKind.CODE, "xml"), spec("xml"))
        assertEquals(CreatedFileSpec(FileKind.CODE, "css"), spec("css"))
        assertEquals(CreatedFileSpec(FileKind.CODE, "js"), spec("js"))
        assertEquals(CreatedFileSpec(FileKind.CODE, "ts"), spec("ts"))
        assertEquals(CreatedFileSpec(FileKind.TEXT, "txt"), spec("txt"))
        assertEquals(CreatedFileSpec(FileKind.TEXT, "csv"), spec("csv"))
        assertEquals(CreatedFileSpec(FileKind.IMAGE, "png"), spec("png"))
        assertEquals(CreatedFileSpec(FileKind.IMAGE, "jpg"), spec("jpg"))
        assertEquals(CreatedFileSpec(FileKind.IMAGE, "webp"), spec("webp"))
        assertEquals(CreatedFileSpec(FileKind.PDF, "pdf"), spec("pdf"))
        // Office 别名保持原有行为
        assertEquals(CreatedFileSpec(FileKind.DOCX, "docx"), spec("word"))
        assertEquals(CreatedFileSpec(FileKind.XLSX, "xlsx"), spec("excel"))
        assertEquals(CreatedFileSpec(FileKind.PPTX, "pptx"), spec("slides"))
        // kind 留空时按文件名推断
        assertEquals(CreatedFileSpec(FileKind.HTML, "html"), spec("", "index.html"))
        assertEquals(CreatedFileSpec(FileKind.JSON, "json"), spec("", "data.json"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun unknownKindIsRejectedWithHelpfulMessage() {
        resolveCreatedFileSpec("exe", "virus.exe")
    }

    @Test(expected = IllegalArgumentException::class)
    fun blankKindAndUnknownNameIsRejected() {
        resolveCreatedFileSpec("", "readme")
    }

    // ---------- 文件名清洗 ----------

    @Test
    fun sanitizeCreatedFileNameKeepsAndNormalizesExtension() {
        assertEquals("evil.html", sanitizeCreatedFileName("../../evil.html", "html"))
        assertEquals("report.html", sanitizeCreatedFileName("report", "html"))
        assertEquals("report.json", sanitizeCreatedFileName("report.txt", "json"))
        assertEquals("app.min.js", sanitizeCreatedFileName("app.min.js", "js"))
        assertEquals("v1.2 报告.md", sanitizeCreatedFileName("  v1.2   报告  ", "md"))
        assertEquals("a b c.css", sanitizeCreatedFileName("a:b*c?.css", "css"))
        assertEquals("新建文件.png", sanitizeCreatedFileName("...", "png"))
        assertEquals("index.html", sanitizeCreatedFileName("C:\\temp\\index.html", "html"))
    }

    // ---------- 文本类创建 ----------

    @Test
    fun buildsHtmlFromContentAndLegacyBlocksString() {
        val html = "<!DOCTYPE html><html><body><h1>鹈鹕骑自行车</h1></body></html>"
        val fromContent = DocumentFileBuilder.build(
            CreatedFileSpec(FileKind.HTML, "html"),
            JSONObject().put("kind", "html").put("name", "penguin_bike.html").put("content", html),
            "penguin_bike.html",
        )
        assertEquals(html, String(fromContent, StandardCharsets.UTF_8))

        // 兼容模型把全文塞进 blocks（字符串）的历史行为（见真机日志）
        val fromBlocks = DocumentFileBuilder.build(
            CreatedFileSpec(FileKind.HTML, "html"),
            JSONObject().put("kind", "html").put("name", "a.html").put("title", "标题").put("blocks", html),
            "a.html",
        )
        assertEquals(html, String(fromBlocks, StandardCharsets.UTF_8))
    }

    @Test
    fun buildsAllTextTypesWithCorrectEncoding() {
        val samples = mapOf(
            "md" to "# 标题\n\n正文",
            "yaml" to "name: agentpad\nversion: 0.2.0",
            "xml" to "<root><item>1</item></root>",
            "css" to "body { color: red; }",
            "js" to "console.log('你好');",
            "txt" to "纯文本 hello world",
            "csv" to "a,b\n1,2",
        )
        samples.forEach { (ext, content) ->
            val spec = resolveCreatedFileSpec(ext, "")
            val args = JSONObject().put("content", content)
            val bytes = DocumentFileBuilder.build(spec, args, "file.$ext")
            assertEquals("ext=$ext", content, String(bytes, StandardCharsets.UTF_8))
        }
    }

    @Test
    fun validatesJsonAndAcceptsJsonObjectContent() {
        val ok = DocumentFileBuilder.build(
            CreatedFileSpec(FileKind.JSON, "json"),
            JSONObject().put("content", """{"name":"agentpad","items":[1,2,3]}"""),
            "data.json",
        )
        assertEquals("""{"name":"agentpad","items":[1,2,3]}""", String(ok, StandardCharsets.UTF_8))

        // content 直接传 JSON 对象：自动格式化为两空格缩进
        val fromObj = DocumentFileBuilder.build(
            CreatedFileSpec(FileKind.JSON, "json"),
            JSONObject().put("content", JSONObject().put("a", 1).put("b", true)),
            "obj.json",
        )
        val text = String(fromObj, StandardCharsets.UTF_8)
        assertTrue(text.contains("\"a\": 1"))
        assertTrue(text.contains("\n"))

        val err = runCatching {
            DocumentFileBuilder.build(CreatedFileSpec(FileKind.JSON, "json"), JSONObject().put("content", "{bad json"), "x.json")
        }.exceptionOrNull()
        assertTrue(err is IllegalArgumentException)
        assertTrue(err!!.message!!.contains("JSON 内容不合法"))
    }

    @Test
    fun validatesSvgAndRequiresNonEmptyContent() {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><rect width="10" height="10" fill="red"/></svg>"""
        val bytes = DocumentFileBuilder.build(CreatedFileSpec(FileKind.HTML, "svg"), JSONObject().put("content", svg), "a.svg")
        assertEquals(svg, String(bytes, StandardCharsets.UTF_8))

        val noTag = runCatching {
            DocumentFileBuilder.build(CreatedFileSpec(FileKind.HTML, "svg"), JSONObject().put("content", "<div>not svg</div>"), "a.svg")
        }.exceptionOrNull()
        assertTrue(noTag is IllegalArgumentException)

        val empty = runCatching {
            DocumentFileBuilder.build(CreatedFileSpec(FileKind.HTML, "html"), JSONObject().put("title", "only title"), "a.html")
        }.exceptionOrNull()
        assertTrue(empty is IllegalArgumentException)
        assertTrue(empty!!.message!!.contains("content"))
    }

    // ---------- 图片（base64 / data URL） ----------

    private fun pngFixture(): ByteArray =
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(32) { (it + 1).toByte() }

    @Test
    fun buildsRasterImageFromBase64AndDataUrl() {
        val png = pngFixture()
        val b64 = Base64.getEncoder().encodeToString(png)
        val fromB64 = DocumentFileBuilder.build(
            CreatedFileSpec(FileKind.IMAGE, "png"),
            JSONObject().put("contentBase64", b64),
            "a.png",
        )
        assertArrayEquals(png, fromB64)

        val fromDataUrl = DocumentFileBuilder.build(
            CreatedFileSpec(FileKind.IMAGE, "png"),
            JSONObject().put("content", "data:image/png;base64,$b64"),
            "a.png",
        )
        assertArrayEquals(png, fromDataUrl)
    }

    @Test
    fun rejectsInvalidOrMissingImageData() {
        val missing = runCatching {
            DocumentFileBuilder.build(CreatedFileSpec(FileKind.IMAGE, "png"), JSONObject().put("name", "a.png"), "a.png")
        }.exceptionOrNull()
        assertTrue(missing is IllegalArgumentException)
        assertTrue(missing!!.message!!.contains("content"))

        val badMagic = runCatching {
            DocumentFileBuilder.build(
                CreatedFileSpec(FileKind.IMAGE, "png"),
                JSONObject().put("content", Base64.getEncoder().encodeToString("not a png".toByteArray())),
                "a.png",
            )
        }.exceptionOrNull()
        assertTrue(badMagic is IllegalArgumentException)
        assertTrue(badMagic!!.message!!.contains("文件头"))

        val badUrl = runCatching {
            DocumentFileBuilder.build(CreatedFileSpec(FileKind.IMAGE, "png"), JSONObject().put("content", "data:image/png,abc"), "a.png")
        }.exceptionOrNull()
        assertTrue(badUrl is IllegalArgumentException)
    }

    // ---------- PDF ----------

    @Test
    fun buildsValidMultiPagePdfWithChineseAndEnglish() {
        val lines = (1..90).joinToString("\n") { "第 $it 行：AgentPad PDF 生成测试，支持中文和 English mixed 1234567890。" }
        val bytes = DocumentFileBuilder.build(
            CreatedFileSpec(FileKind.PDF, "pdf"),
            JSONObject().put("title", "测试报告").put("content", lines),
            "report.pdf",
        )
        val head = String(bytes.copyOfRange(0, 8), StandardCharsets.ISO_8859_1)
        assertEquals("%PDF-1.4", head)
        val text = String(bytes, StandardCharsets.ISO_8859_1)
        assertTrue(text.contains("/BaseFont /STSong-Light"))
        assertTrue(text.contains("/Encoding /UniGB-UCS2-H"))
        assertTrue(text.contains("/Type /Catalog"))
        assertTrue(text.endsWith("%%EOF\n"))
        // 多页：/Count N 且 N > 1
        val count = Regex("/Count (\\d+)").find(text)!!.groupValues[1].toInt()
        assertTrue("应自动分页，实际 $count 页", count > 1)
        // 续行/正文文本以 UTF-16BE 十六进制写入；验证 xref 中每个对象偏移指向 "N 0 obj"
        assertTrue(text.contains("<" + hex("测试报告") + ">"))
        val startxref = Regex("startxref\\n(\\d+)\\n%%EOF").find(text)!!.groupValues[1].toInt()
        assertTrue(text.startsWith("xref", startxref))
        val header = text.substring(startxref).lineSequence().drop(2).filter { it.endsWith(" n ") }.toList()
        assertTrue(header.isNotEmpty())
        header.forEachIndexed { idx, line ->
            val off = line.trim().substringBefore(' ').toInt()
            val expect = "${idx + 1} 0 obj"
            assertTrue("object ${idx + 1} offset $off -> '${text.substring(off, minOf(off + 16, text.length))}'", text.startsWith(expect, off))
        }
    }

    @Test
    fun pdfWrapRespectsWidthAndHandlesEmptyLines() {
        val wrapped = PdfTextWriter.wrapText("a".repeat(100), 10.0)
        assertTrue(wrapped.size > 1)
        wrapped.forEach { assertTrue(it.length <= 20) } // ASCII 0.5 单位 → 最多 20 字符
        assertEquals(listOf(""), PdfTextWriter.wrapText("", 10.0))
        val cn = PdfTextWriter.wrapText("中".repeat(25), 10.0)
        assertTrue(cn.size >= 3)
    }

    @Test(expected = IllegalArgumentException::class)
    fun pdfWithoutContentFails() {
        DocumentFileBuilder.build(CreatedFileSpec(FileKind.PDF, "pdf"), JSONObject().put("title", "空"), "empty.pdf")
    }

    private fun hex(text: String): String {
        val b = text.toByteArray(StandardCharsets.UTF_16BE)
        val sb = StringBuilder()
        for (x in b) sb.append(String.format("%02X", x.toInt() and 0xFF))
        return sb.toString()
    }
}
