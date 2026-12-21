package com.example.agentpad.data.office

import com.example.agentpad.data.FileKind
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import java.io.ByteArrayInputStream

class OfficeEngineTest {

    private fun zip(entries: Map<String, String>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            entries.forEach { (name, content) ->
                z.putNextEntry(ZipEntry(name))
                z.write(content.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun xmlWellFormed(xml: String) {
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
    }

    private fun op(o: String, build: JSONObject.() -> Unit): JSONObject = JSONObject().put("op", o).apply(build)

    @Test
    fun docxParseAndPatchLosslessly() {
        val body = """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
            <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>季度报告</w:t></w:r></w:p>
            <w:p><w:r><w:t>第一段</w:t></w:r><w:r><w:t>继续内容</w:t></w:r></w:p>
            <w:tbl><w:tr><w:tc><w:p><w:r><w:t>A1</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>B1</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
            <w:sectPr><w:pgSz w:w="11906" w:h="16838"/></w:sectPr>
            </w:body></w:document>"""
        val bytes = zip(mapOf("word/document.xml" to body, "docProps/core.xml" to "<cp:coreProperties/>"))
        val parsed = OfficeEngine.parse(FileKind.DOCX, bytes)
        val blocks = parsed.preview.blocks
        assertEquals(3, blocks.size)
        assertEquals("p:1", blocks[0].locator)
        assertEquals(1, blocks[0].level)
        assertEquals("第一段继续内容", blocks[1].text)
        assertEquals("tbl:1", blocks[2].locator)
        assertEquals(listOf(listOf("A1", "B1")), blocks[2].rows)

        val ops = JSONArray()
            .put(op("replace_paragraph") { put("target", "p:2"); put("text", "精简后的第二段") })
            .put(op("insert_paragraph") { put("after", "p:2"); put("style", "Heading2"); put("text", "新增小节") })
            .put(op("append_paragraph") { put("text", "结尾段落") })
            .put(op("insert_table") {
                put("after", "p:2")
                put("headers", JSONArray().put("渠道").put("收入"))
                put("rows", JSONArray().put(JSONArray().put("直营").put(120)))
            })
            .put(op("delete_paragraph") { put("target", "p:1") })
        val result = OfficeEngine.applyOps(parsed, bytes, ops)
        assertEquals(5, result.hunks.size)

        val reparsed = OfficeEngine.parse(FileKind.DOCX, result.bytes)
        val allText = reparsed.docx!!.paragraphs.joinToString("|") { it.text }
        assertTrue(allText.contains("精简后的第二段"))
        assertTrue(allText.contains("新增小节"))
        assertTrue(allText.contains("结尾段落"))
        assertTrue(!allText.contains("季度报告"))
        assertEquals(2, reparsed.docx!!.tables.size)
        assertEquals(listOf("渠道", "收入"), reparsed.docx!!.tables[0].rows[0])
        assertEquals(listOf(listOf("A1", "B1")), reparsed.docx!!.tables[1].rows)
        // 未改动部件原样保留，sectPr 仍在 body 末尾
        val pkg = ZipPackage.read(result.bytes)
        assertEquals("<cp:coreProperties/>", pkg.xml("docProps/core.xml"))
        val docXml = pkg.xml("word/document.xml")!!
        xmlWellFormed(docXml)
        assertTrue(docXml.trim().endsWith("</w:body></w:document>"))
        assertTrue(docXml.indexOf("<w:sectPr>") > docXml.indexOf("结尾段落"))
    }

    @Test
    fun docxDeleteParagraphUsesSnapshotLocatorsWithinBatchAndNextRevision() {
        val body = """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
            <w:p><w:r><w:t>A</w:t></w:r></w:p>
            <w:p><w:r><w:t>B</w:t></w:r></w:p>
            <w:p><w:r><w:t>C</w:t></w:r></w:p>
            <w:p><w:r><w:t>D</w:t></w:r></w:p>
            <w:p><w:r><w:t>E</w:t></w:r></w:p>
            </w:body></w:document>"""
        val bytes = zip(mapOf("word/document.xml" to body))
        val parsed = OfficeEngine.parse(FileKind.DOCX, bytes)
        // 同一批 ops 中先删除 p:2 / p:4，再按读取时的快照编号修改 p:5 / p:1 并在 p:3 后插入：
        // 删除导致后续编号左移时，仍应命中原始目标而不是误删/找不到段落。
        val ops = JSONArray()
            .put(op("delete_paragraph") { put("target", "p:2") })
            .put(op("delete_paragraph") { put("target", "p:4") })
            .put(op("replace_paragraph") { put("target", "p:5"); put("text", "E-改") })
            .put(op("insert_paragraph") { put("after", "p:3"); put("style", "Heading2"); put("text", "C-后") })
            .put(op("replace_paragraph") { put("target", "p:1"); put("text", "A-改") })
        val r1 = OfficeEngine.applyOps(parsed, bytes, ops)
        assertEquals(5, r1.hunks.size)
        val parsed1 = OfficeEngine.parse(FileKind.DOCX, r1.bytes)
        assertEquals(listOf("A-改", "C", "C-后", "E-改"), parsed1.docx!!.paragraphs.map { it.text })
        assertEquals(
            listOf("p:1", "p:2", "p:3", "p:4"),
            parsed1.preview.blocks.filter { it.type == "p" }.map { it.locator },
        )
        xmlWellFormed(ZipPackage.read(r1.bytes).xml("word/document.xml")!!)

        // 删除后重新读取得到连续的新编号，下一次修改可继续正常定位 p:2（原 C）
        val r2 = OfficeEngine.applyOps(
            parsed1,
            r1.bytes,
            JSONArray().put(op("replace_paragraph") { put("target", "p:2"); put("text", "C-再改") }),
        )
        val parsed2 = OfficeEngine.parse(FileKind.DOCX, r2.bytes)
        assertEquals(listOf("A-改", "C-再改", "C-后", "E-改"), parsed2.docx!!.paragraphs.map { it.text })
        xmlWellFormed(ZipPackage.read(r2.bytes).xml("word/document.xml")!!)

        // 越界/失效编号返回带 re-read 提示的明确错误
        val err = runCatching {
            OfficeEngine.applyOps(parsed2, r2.bytes, JSONArray().put(op("delete_paragraph") { put("target", "p:9") }))
        }.exceptionOrNull()
        assertTrue(err is IllegalArgumentException && err.message!!.contains("找不到段落") && err.message!!.contains("read_document"))
    }

    @Test
    fun xlsxSharedStringsFormulaAndTable() {
        val workbook = """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/><sheet name="汇总" sheetId="2" r:id="rId2"/></sheets></workbook>"""
        val rels = """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://x/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="http://x/worksheet" Target="worksheets/sheet2.xml"/><Relationship Id="rId9" Type="http://x/calcChain" Target="calcChain.xml"/></Relationships>"""
        val shared = """<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><si><t>名称</t></si><si><t>数值</t></si><si><t>苹果</t></si></sst>"""
        val sheet1 = """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row><row r="2"><c r="A2" t="s"><v>2</v></c><c r="B2"><v>10</v></c></row></sheetData></worksheet>"""
        val sheet2 = """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData/></worksheet>"""
        val ct = """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Override PartName="/xl/calcChain.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.calcChain+xml"/></Types>"""
        val bytes = zip(
            mapOf(
                "xl/workbook.xml" to workbook,
                "xl/_rels/workbook.xml.rels" to rels,
                "xl/sharedStrings.xml" to shared,
                "xl/worksheets/sheet1.xml" to sheet1,
                "xl/worksheets/sheet2.xml" to sheet2,
                "xl/calcChain.xml" to "<calcChain/>",
                "[Content_Types].xml" to ct,
            ),
        )
        val parsed = OfficeEngine.parse(FileKind.XLSX, bytes)
        assertEquals(2, parsed.xlsx!!.sheets.size)
        assertEquals("苹果", parsed.xlsx!!.sheets[0].cells["A2"]?.text)
        assertEquals("10", parsed.xlsx!!.sheets[0].cells["B2"]?.text)
        assertEquals("Sheet1", parsed.preview.sheets[0].name)

        val ops = JSONArray()
            .put(op("set_cell") { put("sheet", "Sheet1"); put("cell", "B2"); put("value", 25) })
            .put(op("set_formula") { put("sheet", "Sheet1"); put("cell", "C2"); put("formula", "=SUM(B2:B2)") })
            .put(op("set_table") {
                put("sheet", "Sheet1"); put("start", "A4")
                put("rows", JSONArray().put(JSONArray().put("渠道").put("收入")).put(JSONArray().put("直营").put(120)))
            })
        val result = OfficeEngine.applyOps(parsed, bytes, ops)
        val reparsed = OfficeEngine.parse(FileKind.XLSX, result.bytes)
        val s1 = reparsed.xlsx!!.sheets[0]
        assertEquals("25", s1.cells["B2"]?.text)
        assertEquals("SUM(B2:B2)", s1.cells["C2"]?.formula)
        assertEquals("=SUM(B2:B2)", s1.cells["C2"]?.text)
        assertEquals("渠道", s1.cells["A4"]?.text)
        assertEquals("120", s1.cells["B5"]?.text)
        // 编辑区公式回显：包含公式的单元格在预览模型中保留公式原文本
        val s1Preview = reparsed.preview.sheets.first { it.name == "Sheet1" }
        assertEquals("SUM(B2:B2)", s1Preview.formulas["C2"])
        // calcChain 清理、fullCalcOnLoad 写入
        val pkg = ZipPackage.read(result.bytes)
        assertTrue(!pkg.has("xl/calcChain.xml"))
        assertTrue(!pkg.xml("[Content_Types].xml")!!.contains("calcChain"))
        assertTrue(pkg.xml("xl/workbook.xml")!!.contains("fullCalcOnLoad=\"1\""))
        xmlWellFormed(pkg.xml("xl/worksheets/sheet1.xml")!!)
        xmlWellFormed(pkg.xml("xl/workbook.xml")!!)
    }

    @Test
    fun pptxTextReplacement() {
        val pres = """<p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><p:sldIdLst><p:sldId id="256" r:id="rId2"/></p:sldIdLst></p:presentation>"""
        val rels = """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId2" Type="http://x/slide" Target="slides/slide1.xml"/></Relationships>"""
        val slide = """<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><p:cSld><p:spTree>
            <p:sp><p:nvSpPr><p:cNvPr id="2" name="Title 1"/><p:cNvSpPr/><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr><p:spPr/><p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:r><a:rPr lang="zh-CN" sz="3200"/><a:t>旧标题</a:t></a:r></a:p></p:txBody></p:sp>
            <p:sp><p:nvSpPr><p:cNvPr id="3" name="Content Placeholder 2"/><p:cNvSpPr/><p:nvPr><p:ph idx="1"/></p:nvPr></p:nvSpPr><p:spPr/><p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:pPr lvl="0"/><a:r><a:rPr lang="zh-CN"/><a:t>旧要点</a:t></a:r></a:p></p:txBody></p:sp>
            </p:spTree></p:cSld></p:sld>"""
        val bytes = zip(
            mapOf(
                "ppt/presentation.xml" to pres,
                "ppt/_rels/presentation.xml.rels" to rels,
                "ppt/slides/slide1.xml" to slide,
            ),
        )
        val parsed = OfficeEngine.parse(FileKind.PPTX, bytes)
        assertEquals("旧标题", parsed.preview.slides[0].title)
        assertEquals(listOf("旧要点"), parsed.preview.slides[0].lines)

        val ops = JSONArray()
            .put(op("set_slide_text") { put("slide", 1); put("target", "title"); put("text", "新标题") })
            .put(op("set_slide_text") { put("slide", 1); put("target", "body"); put("items", JSONArray().put("要点一").put("要点二")) })
        val result = OfficeEngine.applyOps(parsed, bytes, ops)
        val reparsed = OfficeEngine.parse(FileKind.PPTX, result.bytes)
        assertEquals("新标题", reparsed.preview.slides[0].title)
        assertEquals(listOf("要点一", "要点二"), reparsed.preview.slides[0].lines)
        val pkg = ZipPackage.read(result.bytes)
        xmlWellFormed(pkg.xml("ppt/slides/slide1.xml")!!)
        assertTrue(pkg.xml("ppt/slides/slide1.xml")!!.contains("sz=\"3200\""))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonZip() {
        OfficeEngine.parse(FileKind.DOCX, "not a zip".toByteArray())
    }

    @Test
    fun rejectsStaleOrUnknownOpWithFriendlyMessage() {
        val body = """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>A</w:t></w:r></w:p></w:body></w:document>"""
        val bytes = zip(mapOf("word/document.xml" to body))
        val parsed = OfficeEngine.parse(FileKind.DOCX, bytes)
        val err = runCatching {
            OfficeEngine.applyOps(parsed, bytes, JSONArray().put(op("replace_paragraph") { put("target", "p:9"); put("text", "x") }))
        }.exceptionOrNull()
        assertTrue(err is IllegalArgumentException && err.message!!.contains("找不到段落"))
    }
}
