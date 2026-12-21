package com.example.agentpad.data.office

import com.example.agentpad.data.FileKind
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 从零生成标准 OOXML 文档包（.docx / .xlsx / .pptx），供 AI 的 create_document 工具使用。
 * 只依赖 JDK 的 ZipOutputStream 与 org.json，不引入 Apache POI；生成后由 OfficeEngine.parse 自检再落盘。
 *
 * 输入（JSONObject）约定：
 * - docx：title + blocks（字符串或 {"style":"Title|Heading1-3|Normal|Bullet|Table","text":...}；表格行 rows）
 * - xlsx：sheets（[{"name","rows":[[...]]}]）或 rows；单元格 "=" 开头为公式，数字字符串自动写为数值
 * - pptx：slides（[{"title","bullets":[...]}]）
 */
object OoxmlBuilder {
    const val MAX_BLOCKS = 500
    const val MAX_SHEETS = 10
    const val MAX_ROWS_PER_SHEET = 500
    const val MAX_COLS = 30
    const val MAX_SLIDES = 60
    private const val MAX_TABLE_ROWS = 120
    private const val MAX_TABLE_COLS = 12

    private val NUM_RE = Regex("^-?(0|[1-9]\\d*)(\\.\\d+)?$")
    private const val NS_W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val NS_A = "http://schemas.openxmlformats.org/drawingml/2006/main"
    private const val NS_P = "http://schemas.openxmlformats.org/presentationml/2006/main"
    private const val NS_R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val NS_PKG_REL = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val NS_CT = "http://schemas.openxmlformats.org/package/2006/content-types"
    private const val NS_SS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"

    fun build(kind: FileKind, args: JSONObject, fileName: String? = null): ByteArray {
        val title = args.optString("title", "").trim()
            .ifBlank { fileName?.substringBeforeLast('.')?.trim().orEmpty() }
        val bytes = when (kind) {
            FileKind.DOCX -> buildDocx(args, title)
            FileKind.XLSX -> buildXlsx(args, title)
            FileKind.PPTX -> buildPptx(args, title)
            else -> throw IllegalArgumentException("不支持创建该类型文档：${kind.label}")
        }
        if (bytes.isEmpty()) throw IllegalStateException("生成文档失败：内容为空")
        if (bytes.size > OfficeEngine.MAX_DOC_BYTES) {
            throw IllegalArgumentException("生成的文档超过 20MB 上限，请精简内容后重试")
        }
        return bytes
    }

    // ------------------------------------------------------------------
    // 通用工具
    // ------------------------------------------------------------------

    private fun zip(entries: LinkedHashMap<String, String>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            for ((name, content) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun cleanXml(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            when {
                ch == '\t' || ch == '\n' || ch == '\r' -> sb.append(ch)
                ch.code < 0x20 -> Unit
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun escapeXml(s: String): String = cleanXml(s)
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun coreXml(title: String): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val now = fmt.format(Date())
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" xmlns:dcmitype="http://purl.org/dc/dcmitype/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"><dc:title>${escapeXml(title)}</dc:title><dc:creator>AgentPad</dc:creator><cp:lastModifiedBy>AgentPad</cp:lastModifiedBy><dcterms:created xsi:type="dcterms:W3CDTF">$now</dcterms:created><dcterms:modified xsi:type="dcterms:W3CDTF">$now</dcterms:modified></cp:coreProperties>"""
    }

    private fun rowToAnyList(row: JSONArray): List<Any?> = (0 until row.length()).map { j ->
        val v = row.opt(j)
        if (v == null || v == JSONObject.NULL) null else v
    }

    private fun rowsToAnyMatrix(arr: JSONArray?): List<List<Any?>> {
        if (arr == null) return emptyList()
        val out = ArrayList<List<Any?>>()
        for (i in 0 until arr.length()) {
            val row = arr.optJSONArray(i)
            when {
                row != null -> out += rowToAnyList(row)
                else -> {
                    val item = arr.opt(i)
                    if (item is JSONObject) {
                        val cells = item.optJSONArray("cells") ?: item.optJSONArray("values") ?: item.optJSONArray("row")
                        if (cells != null) out += rowToAnyList(cells) else out += listOf(item)
                    } else if (item != null && item != JSONObject.NULL) {
                        out += listOf(item)
                    }
                }
            }
        }
        return out
    }

    private fun rowsToStringMatrix(rows: JSONArray?): List<List<String>> {
        if (rows == null) return emptyList()
        val out = ArrayList<List<String>>()
        for (i in 0 until rows.length()) {
            val arr = rows.optJSONArray(i)
            if (arr != null) {
                out += (0 until arr.length()).map { j ->
                    val v = arr.opt(j)
                    if (v == null || v == JSONObject.NULL) "" else v.toString()
                }
            } else {
                val v = rows.opt(i)
                if (v != null && v != JSONObject.NULL) out += listOf(v.toString())
            }
        }
        return out
    }

    // ------------------------------------------------------------------
    // DOCX
    // ------------------------------------------------------------------

    private fun normalizeDocxStyle(raw: String): String {
        val s = raw.trim().lowercase(Locale.US).replace(" ", "").replace("_", "").replace("-", "")
        return when (s) {
            "title", "doctitle", "标题", "文档标题" -> "Title"
            "heading1", "h1", "标题1", "一级标题" -> "Heading1"
            "heading2", "h2", "标题2", "二级标题" -> "Heading2"
            "heading3", "h3", "标题3", "三级标题" -> "Heading3"
            "heading4", "h4", "标题4" -> "Heading4"
            "bullet", "list", "listitem", "bulletitem", "li", "要点", "列表" -> "Bullet"
            "table", "表格" -> "Table"
            else -> "Normal"
        }
    }

    private fun docxRuns(text: String, bold: Boolean = false): String {
        val lines = cleanXml(text).split('\n')
        val rPr = if (bold) "<w:rPr><w:b/><w:bCs/></w:rPr>" else ""
        val sb = StringBuilder()
        lines.forEachIndexed { i, line ->
            if (i > 0) sb.append("<w:r>").append(rPr).append("<w:br/></w:r>")
            if (line.isNotEmpty()) {
                sb.append("<w:r>").append(rPr).append("<w:t xml:space=\"preserve\">")
                    .append(escapeXml(line)).append("</w:t></w:r>")
            }
        }
        if (sb.isEmpty()) sb.append("<w:r><w:t xml:space=\"preserve\"></w:t></w:r>")
        return sb.toString()
    }

    private fun docxParagraph(text: String, style: String): String {
        val pPr = when (style) {
            "Title", "Heading1", "Heading2", "Heading3", "Heading4" ->
                "<w:pPr><w:pStyle w:val=\"$style\"/></w:pPr>"
            "Bullet" -> "<w:pPr><w:pStyle w:val=\"Normal\"/><w:ind w:left=\"420\" w:hanging=\"240\"/></w:pPr>"
            else -> ""
        }
        val plain = cleanXml(text)
        if (style == "Normal" && plain.isBlank()) return "<w:p/>"
        val body = if (style == "Bullet") docxRuns("• $plain") else docxRuns(plain)
        return "<w:p>$pPr$body</w:p>"
    }

    private fun docxTable(matrixIn: List<List<String>>): String {
        val matrix = matrixIn.filter { row -> row.any { it.isNotBlank() } }
        if (matrix.isEmpty()) return ""
        val rows = matrix.take(MAX_TABLE_ROWS)
        val cols = rows.maxOf { it.size }.coerceIn(1, MAX_TABLE_COLS)
        val cellW = (9026 / cols).coerceAtLeast(400)
        val border = { side: String -> "<w:$side w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"BFBFBF\"/>" }
        val sb = StringBuilder()
        sb.append("<w:tbl><w:tblPr><w:tblW w:w=\"9026\" w:type=\"dxa\"/><w:tblBorders>")
        listOf("top", "left", "bottom", "right", "insideH", "insideV").forEach { sb.append(border(it)) }
        sb.append("</w:tblBorders><w:tblCellMar><w:top w:w=\"50\" w:type=\"dxa\"/><w:left w:w=\"100\" w:type=\"dxa\"/>")
        sb.append("<w:bottom w:w=\"50\" w:type=\"dxa\"/><w:right w:w=\"100\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr><w:tblGrid>")
        repeat(cols) { sb.append("<w:gridCol w:w=\"").append(cellW).append("\"/>") }
        sb.append("</w:tblGrid>")
        rows.forEachIndexed { rIdx, row ->
            sb.append("<w:tr>")
            for (c in 0 until cols) {
                val cell = row.getOrNull(c).orEmpty()
                val bold = rIdx == 0
                sb.append("<w:tc><w:tcPr><w:tcW w:w=\"").append(cellW).append("\" w:type=\"dxa\"/></w:tcPr><w:p>")
                sb.append(docxRuns(cell, bold))
                sb.append("</w:p></w:tc>")
            }
            sb.append("</w:tr>")
        }
        sb.append("</w:tbl>")
        return sb.toString()
    }

    private fun buildDocx(args: JSONObject, title: String): ByteArray {
        val arr = args.optJSONArray("blocks") ?: args.optJSONArray("content") ?: args.optJSONArray("paragraphs")
        val body = StringBuilder()
        var count = 0
        val rawTitle = args.optString("title", "").trim()
        if (rawTitle.isNotBlank() && (arr == null || arr.length() == 0 || !startsWithTitleBlock(arr))) {
            body.append(docxParagraph(rawTitle.take(200), "Title"))
        }
        if (arr != null) {
            for (i in 0 until arr.length()) {
                if (count >= MAX_BLOCKS) break
                when (val item = arr.opt(i)) {
                    null, JSONObject.NULL -> Unit
                    is String -> {
                        body.append(docxParagraph(item, "Normal"))
                        count++
                    }
                    is JSONObject -> {
                        val rawStyle = item.optString("style", item.optString("type", "")).trim()
                        val style = normalizeDocxStyle(rawStyle)
                        val rowsArr = item.optJSONArray("rows")
                        if (style == "Table" || rowsArr != null) {
                            val matrix = ArrayList<List<String>>()
                            val headers = item.optJSONArray("headers")
                            if (headers != null) matrix += (0 until headers.length()).map { headers.optString(it, "") }
                            if (rowsArr != null) matrix += rowsToStringMatrix(rowsArr)
                            val tableXml = docxTable(matrix)
                            if (tableXml.isNotBlank()) {
                                body.append(tableXml)
                                count++
                                continue
                            }
                        }
                        val text = item.optString(
                            "text",
                            item.optString("content", item.optString("value", "")),
                        )
                        val finalStyle = if (style == "Table") "Normal" else style
                        body.append(docxParagraph(text, finalStyle))
                        count++
                    }
                    else -> {
                        body.append(docxParagraph(item.toString(), "Normal"))
                        count++
                    }
                }
            }
        }
        if (count == 0 && rawTitle.isBlank()) {
            throw IllegalArgumentException("Word 内容为空：请提供 title 或 blocks（段落/标题/要点/表格）")
        }

        val documentXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="$NS_W" xmlns:r="$NS_R"><w:body>$body<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440" w:header="851" w:footer="992" w:gutter="0"/><w:cols w:space="425"/><w:docGrid w:type="lines" w:linePitch="312"/></w:sectPr></w:body></w:document>"""

        val stylesXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="$NS_W"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:eastAsia="Microsoft YaHei" w:cs="Calibri"/><w:sz w:val="22"/><w:szCs w:val="22"/><w:lang w:val="en-US" w:eastAsia="zh-CN"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after="120" w:line="300" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults><w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/><w:qFormat/></w:style><w:style w:type="paragraph" w:styleId="Title"><w:name w:val="Title"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:spacing w:before="240" w:after="160"/></w:pPr><w:rPr><w:b/><w:bCs/><w:sz w:val="44"/><w:szCs w:val="44"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before="280" w:after="120"/><w:outlineLvl w:val="0"/></w:pPr><w:rPr><w:b/><w:bCs/><w:sz w:val="32"/><w:szCs w:val="32"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="Heading2"><w:name w:val="heading 2"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before="240" w:after="100"/><w:outlineLvl w:val="1"/></w:pPr><w:rPr><w:b/><w:bCs/><w:sz w:val="28"/><w:szCs w:val="28"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="Heading3"><w:name w:val="heading 3"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before="200" w:after="80"/><w:outlineLvl w:val="2"/></w:pPr><w:rPr><w:b/><w:bCs/><w:sz w:val="24"/><w:szCs w:val="24"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="Heading4"><w:name w:val="heading 4"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:outlineLvl w:val="3"/></w:pPr><w:rPr><w:b/><w:bCs/><w:sz w:val="22"/><w:szCs w:val="22"/></w:rPr></w:style></w:styles>"""

        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="$NS_CT"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/><Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/></Types>"""

        val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="$NS_PKG_REL"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/></Relationships>"""

        val docRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="$NS_PKG_REL"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>"""

        return zip(
            linkedMapOf(
                "[Content_Types].xml" to contentTypes,
                "_rels/.rels" to rootRels,
                "word/document.xml" to documentXml,
                "word/styles.xml" to stylesXml,
                "word/_rels/document.xml.rels" to docRels,
                "docProps/core.xml" to coreXml(title),
            ),
        )
    }

    private fun startsWithTitleBlock(arr: JSONArray): Boolean {
        val first = arr.optJSONObject(0) ?: return false
        return normalizeDocxStyle(first.optString("style", first.optString("type", ""))) == "Title"
    }

    // ------------------------------------------------------------------
    // XLSX
    // ------------------------------------------------------------------

    private fun colName(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            sb.append(('A' + rem))
            n = (n - 1) / 26
        }
        return sb.reverse().toString()
    }

    private fun sanitizeSheetName(raw: String, fallback: String, used: MutableSet<String>): String {
        var n = raw.trim().replace(Regex("[\\[\\]:*?/\\\\]"), " ").replace(Regex("\\s+"), " ").trim()
        if (n.startsWith("'")) n = n.drop(1)
        if (n.endsWith("'")) n = n.dropLast(1)
        n = n.take(31).trim().ifBlank { fallback }
        var candidate = n
        var i = 2
        while (!used.add(candidate.lowercase(Locale.US))) {
            val suffix = " (${i++})"
            candidate = n.take((31 - suffix.length).coerceAtLeast(1)) + suffix
        }
        return candidate
    }

    private fun numberXml(value: Number): String? {
        val d = value.toDouble()
        if (d.isNaN() || d.isInfinite()) return null
        return when (value) {
            is Long, is Int, is Short, is Byte -> value.toLong().toString()
            is java.math.BigInteger -> value.toString()
            is java.math.BigDecimal -> value.toPlainString()
            else -> if (d == Math.rint(d) && kotlin.math.abs(d) < 9.0e15) d.toLong().toString() else value.toString()
        }
    }

    private fun xlsxCellXml(ref: String, value: Any?, header: Boolean): String? {
        if (value == null || value == JSONObject.NULL) return null
        val style = if (header) " s=\"1\"" else ""
        if (value is Number) {
            val n = numberXml(value)
                ?: return "<c r=\"$ref\"$style t=\"inlineStr\"><is><t xml:space=\"preserve\">${escapeXml(value.toString())}</t></is></c>"
            return "<c r=\"$ref\"$style><v>$n</v></c>"
        }
        if (value is Boolean) return "<c r=\"$ref\"$style t=\"b\"><v>${if (value) 1 else 0}</v></c>"
        val text = value.toString()
        val trimmed = text.trim()
        if (trimmed.length > 1 && trimmed.startsWith("=")) {
            return "<c r=\"$ref\"$style><f>${escapeXml(trimmed.substring(1))}</f></c>"
        }
        if (trimmed.isNotEmpty() && trimmed.length <= 15 && NUM_RE.matches(trimmed)) {
            return "<c r=\"$ref\"$style><v>$trimmed</v></c>"
        }
        if (text.isEmpty()) return null
        return "<c r=\"$ref\"$style t=\"inlineStr\"><is><t xml:space=\"preserve\">${escapeXml(text)}</t></is></c>"
    }

    private fun xlsxSheetXml(rows: List<List<Any?>>): String {
        val maxRow = rows.size
        val maxCol = rows.maxOfOrNull { it.size } ?: 0
        val dim = if (maxRow == 0 || maxCol == 0) "A1" else "A1:${colName(maxCol)}$maxRow"
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><worksheet xmlns=\"$NS_SS\"><dimension ref=\"$dim\"/>")
        sb.append("<sheetViews><sheetView workbookViewId=\"0\"/></sheetViews><sheetFormatPr defaultRowHeight=\"15\"/>")
        if (maxCol > 0) {
            val colsOut = minOf(maxCol, 26)
            val widths = DoubleArray(colsOut) { 9.0 }
            for (c in 0 until colsOut) {
                var maxW = 6.0
                for (r in 0 until minOf(maxRow, 60)) {
                    val raw = rows[r].getOrNull(c)?.toString().orEmpty().lineSequence().firstOrNull().orEmpty()
                    if (raw.isEmpty()) continue
                    var w = 0.0
                    for (ch in raw) w += if (ch.code > 0x2E7F) 2.0 else 1.1
                    if (w > maxW) maxW = w
                }
                widths[c] = (maxW + 2.5).coerceIn(9.0, 48.0)
            }
            sb.append("<cols>")
            for (c in 0 until colsOut) {
                sb.append("<col min=\"").append(c + 1).append("\" max=\"").append(c + 1)
                    .append("\" width=\"").append(String.format(Locale.US, "%.1f", widths[c]))
                    .append("\" customWidth=\"1\"/>")
            }
            sb.append("</cols>")
        }
        sb.append("<sheetData>")
        rows.forEachIndexed { r, row ->
            if (row.isEmpty()) return@forEachIndexed
            val rowNum = r + 1
            val cells = StringBuilder()
            row.forEachIndexed { c, v ->
                if (c >= MAX_COLS) return@forEachIndexed
                val ref = colName(c + 1) + rowNum
                xlsxCellXml(ref, v, header = r == 0)?.let { cells.append(it) }
            }
            if (cells.isNotEmpty()) sb.append("<row r=\"").append(rowNum).append("\">").append(cells).append("</row>")
        }
        sb.append("</sheetData><pageMargins left=\"0.7\" right=\"0.7\" top=\"0.75\" bottom=\"0.75\" header=\"0.3\" footer=\"0.3\"/></worksheet>")
        return sb.toString()
    }

    private fun buildXlsx(args: JSONObject, title: String): ByteArray {
        val used = HashSet<String>()
        val sheets = ArrayList<Pair<String, List<List<Any?>>>>()

        fun normalizeRows(rowsIn: List<List<Any?>>, sheetLabel: String): List<List<Any?>> {
            if (rowsIn.size > MAX_ROWS_PER_SHEET) {
                throw IllegalArgumentException("工作表「$sheetLabel」行数过多（${rowsIn.size} 行，最多 $MAX_ROWS_PER_SHEET 行），请精简或拆分")
            }
            val wide = rowsIn.firstOrNull { it.size > MAX_COLS }
            if (wide != null) {
                throw IllegalArgumentException("工作表「$sheetLabel」列数过多（${wide.size} 列，最多 $MAX_COLS 列）")
            }
            return rowsIn
        }

        val arr = args.optJSONArray("sheets")
        if (arr != null) {
            for (i in 0 until minOf(arr.length(), MAX_SHEETS)) {
                val o = arr.optJSONObject(i) ?: continue
                val rawName = o.optString("name", o.optString("sheet", "Sheet${i + 1}"))
                val name = sanitizeSheetName(rawName, "Sheet${i + 1}", used)
                val rows = rowsToAnyMatrix(o.optJSONArray("rows") ?: o.optJSONArray("data"))
                sheets += name to normalizeRows(rows, name)
            }
            if (arr.length() > MAX_SHEETS) {
                throw IllegalArgumentException("工作表数量过多（${arr.length()} 个，最多 $MAX_SHEETS 个）")
            }
        }
        if (sheets.isEmpty()) {
            val rows = rowsToAnyMatrix(args.optJSONArray("rows") ?: args.optJSONArray("data")).toMutableList()
            if (rows.isEmpty() && title.isNotBlank()) rows += listOf(title)
            val name = sanitizeSheetName(args.optString("sheetName", args.optString("sheet", "Sheet1")), "Sheet1", used)
            sheets += name to normalizeRows(rows, name)
        }

        val sheetOverrides = StringBuilder()
        val sheetRels = StringBuilder()
        val sheetEntries = ArrayList<Pair<String, String>>()
        sheets.forEachIndexed { idx, (name, rows) ->
            val part = "worksheets/sheet${idx + 1}.xml"
            sheetRels.append("<Relationship Id=\"rId${idx + 1}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"$part\"/>")
            sheetOverrides.append("<Override PartName=\"/xl/$part\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>")
            sheetEntries += "xl/$part" to xlsxSheetXml(rows)
        }
        val stylesRelId = "rId${sheets.size + 1}"
        sheetRels.append("<Relationship Id=\"$stylesRelId\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>")

        val workbookXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="$NS_SS" xmlns:r="$NS_R"><bookViews><workbookView xWindow="0" yWindow="0" windowWidth="24000" windowHeight="12000"/></bookViews><sheets>${sheets.mapIndexed { i, (name, _) -> "<sheet name=\"${escapeXml(name)}\" sheetId=\"${i + 1}\" r:id=\"rId${i + 1}\"/>" }.joinToString("")}</sheets><calcPr calcId="191029" fullCalcOnLoad="1"/></workbook>"""

        val workbookRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="$NS_PKG_REL">$sheetRels</Relationships>"""

        val stylesXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="$NS_SS"><fonts count="2"><font><sz val="11"/><name val="Calibri"/><family val="2"/></font><font><b/><sz val="11"/><name val="Calibri"/><family val="2"/></font></fonts><fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles><dxfs count="0"/><tableStyles count="0" defaultTableStyle="TableStyleMedium2" defaultPivotStyle="PivotStyleLight16"/></styleSheet>"""

        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="$NS_CT"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>$sheetOverrides<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/></Types>"""

        val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="$NS_PKG_REL"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/></Relationships>"""

        val entries = LinkedHashMap<String, String>()
        entries["[Content_Types].xml"] = contentTypes
        entries["_rels/.rels"] = rootRels
        entries["xl/workbook.xml"] = workbookXml
        entries["xl/_rels/workbook.xml.rels"] = workbookRels
        entries["xl/styles.xml"] = stylesXml
        sheetEntries.forEach { (k, v) -> entries[k] = v }
        entries["docProps/core.xml"] = coreXml(title)
        return zip(entries)
    }

    // ------------------------------------------------------------------
    // PPTX
    // ------------------------------------------------------------------

    private fun pptxShape(
        id: Int,
        name: String,
        phTag: String,
        offX: Int,
        offY: Int,
        cx: Int,
        cy: Int,
        paragraphsXml: String,
    ): String = """<p:sp><p:nvSpPr><p:cNvPr id="$id" name="${escapeXml(name)}"/><p:cNvSpPr><a:spLocks noGrp="1"/></p:cNvSpPr><p:nvPr>$phTag</p:nvPr></p:nvSpPr><p:spPr><a:xfrm><a:off x="$offX" y="$offY"/><a:ext cx="$cx" cy="$cy"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom><a:noFill/></p:spPr><p:txBody><a:bodyPr wrap="square" rtlCol="0"><a:normAutofit/></a:bodyPr><a:lstStyle/>$paragraphsXml</p:txBody></p:sp>"""

    private fun pptxSlideXml(title: String, bullets: List<String>): String {
        val titleParas = buildString {
            append("<a:p>")
            val lines = cleanXml(title).split('\n').filter { it.isNotBlank() }.ifEmpty { listOf(title) }
            lines.forEachIndexed { i, line ->
                if (i > 0) append("<a:br><a:rPr lang=\"zh-CN\" sz=\"3000\" b=\"1\"/></a:br>")
                append("<a:r><a:rPr lang=\"zh-CN\" altLang=\"en-US\" sz=\"3000\" b=\"1\"/><a:t>")
                    .append(escapeXml(line)).append("</a:t></a:r>")
            }
            append("<a:endParaRPr lang=\"zh-CN\" sz=\"3000\"/></a:p>")
        }
        val bodyParas = buildString {
            if (bullets.isEmpty()) {
                append("<a:p><a:endParaRPr lang=\"zh-CN\" sz=\"2000\"/></a:p>")
            } else {
                bullets.forEach { line ->
                    val parts = cleanXml(line).split('\n').filter { it.isNotBlank() }.ifEmpty { listOf(line) }
                    parts.forEachIndexed { i, part ->
                        append("<a:p><a:pPr marL=\"342900\" indent=\"-228600\" algn=\"l\">")
                        if (i == 0) append("<a:buFont typeface=\"Arial\"/><a:buChar char=\"•\"/>") else append("<a:buNone/>")
                        append("</a:pPr>")
                        append("<a:r><a:rPr lang=\"zh-CN\" altLang=\"en-US\" sz=\"2000\" dirty=\"0\"/><a:t>")
                            .append(escapeXml(part)).append("</a:t></a:r><a:endParaRPr lang=\"zh-CN\" sz=\"2000\"/></a:p>")
                    }
                }
            }
        }
        val titleShape = pptxShape(
            id = 2, name = "Title 1", phTag = "<p:ph type=\"title\"/>",
            offX = 838200, offY = 365125, cx = 10515600, cy = 1325563,
            paragraphsXml = titleParas,
        )
        val bodyShape = pptxShape(
            id = 3, name = "Content Placeholder 2", phTag = "<p:ph type=\"body\" idx=\"1\"/>",
            offX = 838200, offY = 1825625, cx = 10515600, cy = 4351338,
            paragraphsXml = bodyParas,
        )
        val tree = """<p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>$titleShape$bodyShape</p:spTree>"""
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sld xmlns:a="$NS_A" xmlns:r="$NS_R" xmlns:p="$NS_P"><p:cSld><p:bg><p:bgPr><a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>$tree</p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"""
    }

    private fun buildPptx(args: JSONObject, title: String): ByteArray {
        val slides = ArrayList<Pair<String, List<String>>>()
        val arr = args.optJSONArray("slides") ?: args.optJSONArray("pages")
        if (arr != null) {
            if (arr.length() > MAX_SLIDES) throw IllegalArgumentException("幻灯片过多（${arr.length()} 页，最多 $MAX_SLIDES 页）")
            for (i in 0 until arr.length()) {
                when (val item = arr.opt(i)) {
                    null, JSONObject.NULL -> Unit
                    is String -> {
                        if (item.isNotBlank()) slides += item.trim().take(200) to emptyList()
                    }
                    is JSONObject -> {
                        var t = item.optString("title", item.optString("heading", "")).trim()
                        val bullets = ArrayList<String>()
                        val bArr = item.optJSONArray("bullets") ?: item.optJSONArray("items")
                            ?: item.optJSONArray("lines") ?: item.optJSONArray("content")
                        if (bArr != null) {
                            for (j in 0 until bArr.length()) {
                                val v = bArr.opt(j)
                                if (v == null || v == JSONObject.NULL) continue
                                val s = v.toString().trim()
                                if (s.isNotEmpty()) bullets += s
                            }
                        } else {
                            val content = item.optString("content", item.optString("bullets", item.optString("text", ""))).trim()
                            if (content.isNotEmpty()) {
                                content.split('\n').forEach { rawLine ->
                                    val s = rawLine.trim().trimStart('-', '•', '*', '·').trim()
                                    if (s.isNotEmpty()) bullets += s
                                }
                            }
                        }
                        if (t.isBlank() && bullets.isNotEmpty()) {
                            t = bullets.first()
                            bullets.removeAt(0)
                        }
                        if (t.isBlank() && bullets.isEmpty()) continue
                        slides += t.take(200) to bullets.take(24).map { it.take(600) }
                    }
                    else -> slides += item.toString().take(200) to emptyList()
                }
            }
        }
        if (slides.isEmpty()) {
            if (title.isBlank()) throw IllegalArgumentException("PPT 内容为空：请提供 slides（每页含 title 与 bullets）")
            slides += title.take(200) to emptyList()
        }

        val n = slides.size
        val slideOverrides = StringBuilder()
        val presRels = StringBuilder()
        val sldIds = StringBuilder()
        presRels.append("<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"slideMasters/slideMaster1.xml\"/>")
        val entries = LinkedHashMap<String, String>()
        slides.forEachIndexed { i, (t, bullets) ->
            val no = i + 1
            val rid = "rId${i + 2}"
            sldIds.append("<p:sldId id=\"${256 + i}\" r:id=\"$rid\"/>")
            presRels.append("<Relationship Id=\"$rid\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" Target=\"slides/slide$no.xml\"/>")
            slideOverrides.append("<Override PartName=\"/ppt/slides/slide$no.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>")
            entries["ppt/slides/slide$no.xml"] = pptxSlideXml(t, bullets)
            entries["ppt/slides/_rels/slide$no.xml.rels"] = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="$NS_PKG_REL"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/></Relationships>"""
        }

        val presentation = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:presentation xmlns:a="$NS_A" xmlns:r="$NS_R" xmlns:p="$NS_P" saveSubsetFonts="1"><p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst><p:sldIdLst>$sldIds</p:sldIdLst><p:sldSz cx="12192000" cy="6858000"/><p:notesSz cx="6858000" cy="9144000"/><p:defaultTextStyle><a:defPPr><a:defRPr lang="zh-CN"/></a:defPPr></p:defaultTextStyle></p:presentation>"""

        val presentationRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="$NS_PKG_REL">$presRels</Relationships>"""

        val masterTree = """<p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr></p:spTree>"""
        val slideMaster = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sldMaster xmlns:a="$NS_A" xmlns:r="$NS_R" xmlns:p="$NS_P"><p:cSld><p:bg><p:bgPr><a:solidFill><a:schemeClr val="bg1"/></a:solidFill><a:effectLst/></p:bgPr></p:bg>$masterTree</p:cSld><p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/><p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst><p:txStyles><p:titleStyle><a:lvl1pPr algn="l"><a:defRPr sz="3200" b="1"/></a:lvl1pPr></p:titleStyle><p:bodyStyle><a:lvl1pPr marL="342900" indent="-228600"><a:defRPr sz="2000"/></a:lvl1pPr></p:bodyStyle><p:otherStyle><a:defPPr><a:defRPr lang="zh-CN"/></a:defPPr></p:otherStyle></p:txStyles></p:sldMaster>"""

        val masterRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="$NS_PKG_REL"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/></Relationships>"""

        val slideLayout = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sldLayout xmlns:a="$NS_A" xmlns:r="$NS_R" xmlns:p="$NS_P" type="blank" preserve="1"><p:cSld name="Blank">$masterTree</p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>"""

        val layoutRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="$NS_PKG_REL"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/></Relationships>"""

        val theme = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<a:theme xmlns:a="$NS_A" name="Office Theme"><a:themeElements><a:clrScheme name="Office"><a:dk1><a:sysClr val="windowText" lastClr="000000"/></a:dk1><a:lt1><a:sysClr val="window" lastClr="FFFFFF"/></a:lt1><a:dk2><a:srgbClr val="44546A"/></a:dk2><a:lt2><a:srgbClr val="E7E6E6"/></a:lt2><a:accent1><a:srgbClr val="4472C4"/></a:accent1><a:accent2><a:srgbClr val="ED7D31"/></a:accent2><a:accent3><a:srgbClr val="A5A5A5"/></a:accent3><a:accent4><a:srgbClr val="FFC000"/></a:accent4><a:accent5><a:srgbClr val="5B9BD5"/></a:accent5><a:accent6><a:srgbClr val="70AD47"/></a:accent6><a:hlink><a:srgbClr val="0563C1"/></a:hlink><a:folHlink><a:srgbClr val="954F72"/></a:folHlink></a:clrScheme><a:fontScheme name="Office"><a:majorFont><a:latin typeface="Calibri Light"/><a:ea typeface="Microsoft YaHei"/><a:cs typeface=""/></a:majorFont><a:minorFont><a:latin typeface="Calibri"/><a:ea typeface="Microsoft YaHei"/><a:cs typeface=""/></a:minorFont></a:fontScheme><a:fmtScheme name="Office"><a:fillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:fillStyleLst><a:lnStyleLst><a:ln w="6350" cap="flat" cmpd="sng" algn="ctr"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:prstDash val="solid"/></a:ln><a:ln w="12700" cap="flat" cmpd="sng" algn="ctr"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:prstDash val="solid"/></a:ln><a:ln w="19050" cap="flat" cmpd="sng" algn="ctr"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:prstDash val="solid"/></a:ln></a:lnStyleLst><a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst><a:bgFillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:bgFillStyleLst></a:fmtScheme></a:themeElements><a:objectDefaults/><a:extraClrSchemeLst/></a:theme>"""

        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="$NS_CT"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/><Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/><Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/><Override PartName="/ppt/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/>$slideOverrides<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/></Types>"""

        val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="$NS_PKG_REL"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/></Relationships>"""

        val out = LinkedHashMap<String, String>()
        out["[Content_Types].xml"] = contentTypes
        out["_rels/.rels"] = rootRels
        out["ppt/presentation.xml"] = presentation
        out["ppt/_rels/presentation.xml.rels"] = presentationRels
        out["ppt/slideMasters/slideMaster1.xml"] = slideMaster
        out["ppt/slideMasters/_rels/slideMaster1.xml.rels"] = masterRels
        out["ppt/slideLayouts/slideLayout1.xml"] = slideLayout
        out["ppt/slideLayouts/_rels/slideLayout1.xml.rels"] = layoutRels
        out["ppt/theme/theme1.xml"] = theme
        entries.forEach { (k, v) -> out[k] = v }
        out["docProps/core.xml"] = coreXml(title)
        return zip(out)
    }
}
