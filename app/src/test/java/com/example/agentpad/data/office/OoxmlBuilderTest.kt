package com.example.agentpad.data.office

import com.example.agentpad.data.FileKind
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class OoxmlBuilderTest {

    /** 校验 zip 内每个 XML 部件格式良好（近似 Office 打开时的基础检查）。 */
    private fun assertXmlPartsWellFormed(bytes: ByteArray) {
        val pkg = ZipPackage.read(bytes)
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        var checked = 0
        for (name in pkg.names()) {
            if (!name.endsWith(".xml") && !name.endsWith(".rels")) continue
            val xml = pkg.xml(name) ?: continue
            factory.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
            checked++
        }
        assertTrue("应至少校验多个 XML 部件", checked >= 4)
    }

    private fun dump(name: String, bytes: ByteArray): ByteArray {
        val dir = File("build/ooxml-samples").apply { mkdirs() }
        File(dir, name).writeBytes(bytes)
        return bytes
    }

    @Test
    fun createDocxParsesEditsAndKeepsFormat() {
        val args = JSONObject()
            .put("kind", "docx")
            .put("title", "锅炉巡视岗位年终汇报")
            .put(
                "blocks",
                JSONArray()
                    .put(JSONObject().put("style", "Heading1").put("text", "一、全年工作概况"))
                    .put(JSONObject().put("style", "Normal").put("text", "全年完成锅炉巡视 320 次，发现并处置隐患 18 项。"))
                    .put(JSONObject().put("style", "Bullet").put("text", "严格执行两票三制"))
                    .put(JSONObject().put("style", "Bullet").put("text", "完善巡检记录台账"))
                    .put(
                        JSONObject().put("style", "Table").put(
                            "rows",
                            JSONArray()
                                .put(JSONArray().put("季度").put("巡视次数").put("隐患数"))
                                .put(JSONArray().put("Q1").put(80).put(5))
                                .put(JSONArray().put("Q2").put(82).put(4)),
                        ),
                    )
                    .put(
                        JSONObject().put("style", "Heading2").put("text", "二、下一步计划")
                    )
                    .put("补充：加强夜班巡视。"),
            )

        val bytes = dump("create-sample.docx", OoxmlBuilder.build(FileKind.DOCX, args, "年终汇报.docx"))
        assertXmlPartsWellFormed(bytes)

        val parsed = OfficeEngine.parse(FileKind.DOCX, bytes)
        val blocks = parsed.preview.blocks
        assertEquals("锅炉巡视岗位年终汇报", blocks[0].text)
        assertEquals("Title", blocks[0].style)
        assertTrue(blocks.any { it.text == "一、全年工作概况" && it.level == 1 })
        assertTrue(blocks.any { it.text == "二、下一步计划" && it.level == 2 })
        assertTrue(blocks.any { it.text.contains("严格执行两票三制") })
        val table = blocks.first { it.type == "table" }
        assertEquals(listOf("季度", "巡视次数", "隐患数"), table.rows[0])
        assertEquals("Q1", table.rows[1][0])

        // 新建文档可继续被 AI 通过 EditOp 修改
        val ops = JSONArray()
            .put(JSONObject().put("op", "replace_paragraph").put("target", "p:3").put("text", "全年完成锅炉巡视 350 次。"))
            .put(JSONObject().put("op", "append_paragraph").put("text", "新增结尾段落"))
        val applied = OfficeEngine.applyOps(parsed, bytes, ops)
        val reparsed = OfficeEngine.parse(FileKind.DOCX, applied.bytes)
        assertTrue(reparsed.docx!!.paragraphs.any { it.text == "全年完成锅炉巡视 350 次。" })
        assertTrue(reparsed.docx!!.paragraphs.any { it.text == "新增结尾段落" })
    }

    @Test
    fun createXlsxParsesNumbersFormulasMultiSheet() {
        val args = JSONObject()
            .put("kind", "xlsx")
            .put("title", "巡检台账")
            .put(
                "sheets",
                JSONArray()
                    .put(
                        JSONObject().put("name", "巡检记录").put(
                            "rows",
                            JSONArray()
                                .put(JSONArray().put("日期").put("锅炉编号").put("压力MPa").put("备注"))
                                .put(JSONArray().put("2026-12-01").put("1#").put(9.8).put("正常"))
                                .put(JSONArray().put("2026-12-02").put("2#").put("9.6").put("正常")),
                        ),
                    )
                    .put(
                        JSONObject().put("name", "统计").put(
                            "rows",
                            JSONArray()
                                .put(JSONArray().put("指标").put("数值"))
                                .put(JSONArray().put("记录条数").put("=COUNTA(巡检记录!A2:A3)"))
                                .put(JSONArray().put("最大压力").put("=MAX(巡检记录!C2:C3)")),
                        ),
                    ),
            )

        val bytes = dump("create-sample.xlsx", OoxmlBuilder.build(FileKind.XLSX, args, "台账.xlsx"))
        assertXmlPartsWellFormed(bytes)

        val parsed = OfficeEngine.parse(FileKind.XLSX, bytes)
        val sheets = parsed.xlsx!!.sheets
        assertEquals(listOf("巡检记录", "统计"), sheets.map { it.name })
        assertEquals("日期", sheets[0].cells["A1"]?.text)
        assertEquals("9.8", sheets[0].cells["C2"]?.text)
        assertEquals("正常", sheets[0].cells["D3"]?.text)
        // 数字字符串按数值写入（预览仍显示 9.6）
        assertTrue(sheets[0].cells["C3"]!!.numeric)
        assertEquals("=COUNTA(巡检记录!A2:A3)", sheets[1].cells["B2"]?.text)
        assertEquals("COUNTA(巡检记录!A2:A3)", sheets[1].cells["B2"]?.formula)

        // 新建工作簿可继续 set_cell / set_table
        val ops = JSONArray()
            .put(JSONObject().put("op", "set_cell").put("sheet", "统计").put("cell", "A4").put("value", "平均压力"))
            .put(JSONObject().put("op", "set_formula").put("sheet", "统计").put("cell", "B4").put("formula", "=AVERAGE(巡检记录!C2:C3)"))
        val applied = OfficeEngine.applyOps(parsed, bytes, ops)
        val reparsed = OfficeEngine.parse(FileKind.XLSX, applied.bytes)
        assertEquals("平均压力", reparsed.xlsx!!.sheets[1].cells["A4"]?.text)
        assertEquals("AVERAGE(巡检记录!C2:C3)", reparsed.xlsx!!.sheets[1].cells["B4"]?.formula)
    }

    @Test
    fun createXlsxDefaultsSingleSheetFromRows() {
        val args = JSONObject()
            .put("kind", "excel")
            .put("name", "simple.xlsx")
            .put("rows", JSONArray().put(JSONArray().put("姓名").put("分数")).put(JSONArray().put("张三").put(95)))
        val bytes = OoxmlBuilder.build(FileKind.XLSX, args, "simple.xlsx")
        assertXmlPartsWellFormed(bytes)
        val parsed = OfficeEngine.parse(FileKind.XLSX, bytes)
        assertEquals(1, parsed.xlsx!!.sheets.size)
        assertEquals("Sheet1", parsed.xlsx!!.sheets[0].name)
        assertEquals("95", parsed.xlsx!!.sheets[0].cells["B2"]?.text)
    }

    @Test
    fun createPptxParsesSlidesAndEdits() {
        val args = JSONObject()
            .put("kind", "pptx")
            .put("title", "新员工安全培训")
            .put(
                "slides",
                JSONArray()
                    .put(
                        JSONObject().put("title", "锅炉巡视安全要点")
                            .put("bullets", JSONArray().put("进入现场必须佩戴安全帽").put("按巡检路线逐项确认")),
                    )
                    .put(
                        JSONObject().put("title", "异常处置流程")
                            .put("bullets", JSONArray().put("发现泄漏立即上报").put("记录压力与温度参数")),
                    ),
            )

        val bytes = dump("create-sample.pptx", OoxmlBuilder.build(FileKind.PPTX, args, "培训.pptx"))
        assertXmlPartsWellFormed(bytes)

        val parsed = OfficeEngine.parse(FileKind.PPTX, bytes)
        assertEquals(2, parsed.preview.slides.size)
        assertEquals("锅炉巡视安全要点", parsed.preview.slides[0].title)
        assertEquals(listOf("进入现场必须佩戴安全帽", "按巡检路线逐项确认"), parsed.preview.slides[0].lines)
        assertEquals("异常处置流程", parsed.preview.slides[1].title)

        // 新建 PPT 可继续 set_slide_text
        val ops = JSONArray()
            .put(JSONObject().put("op", "set_slide_text").put("slide", 1).put("target", "title").put("text", "锅炉巡视安全要点（修订）"))
            .put(JSONObject().put("op", "set_slide_text").put("slide", 2).put("target", "body").put("items", JSONArray().put("新要点一").put("新要点二").put("新要点三")))
        val applied = OfficeEngine.applyOps(parsed, bytes, ops)
        val reparsed = OfficeEngine.parse(FileKind.PPTX, applied.bytes)
        assertEquals("锅炉巡视安全要点（修订）", reparsed.preview.slides[0].title)
        assertEquals(listOf("新要点一", "新要点二", "新要点三"), reparsed.preview.slides[1].lines)
    }

    @Test
    fun rejectsUnsupportedKindOrEmptyContent() {
        val emptyDocx = runCatching { OoxmlBuilder.build(FileKind.DOCX, JSONObject()) }
        assertTrue(emptyDocx.isFailure)
        val badKind = runCatching { OoxmlBuilder.build(FileKind.IMAGE, JSONObject()) }
        assertTrue(badKind.isFailure)
        // 只有 title 的 PPT 也能生成一页封面
        val cover = OoxmlBuilder.build(FileKind.PPTX, JSONObject().put("title", "封面标题"), "封面.pptx")
        val parsed = OfficeEngine.parse(FileKind.PPTX, cover)
        assertEquals("封面标题", parsed.preview.slides[0].title)
        assertFalse(parsed.preview.slides.isEmpty())
    }
}
