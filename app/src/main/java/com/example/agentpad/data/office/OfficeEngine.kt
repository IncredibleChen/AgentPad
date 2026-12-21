package com.example.agentpad.data.office

import com.example.agentpad.data.FileKind
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// ---------------------------------------------------------------------------
// 公共工具
// ---------------------------------------------------------------------------

internal object XmlText {
    fun escape(s: String): String = buildString(s.length + 16) {
        for (ch in s) when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> append(ch)
        }
    }

    fun unescape(raw: String): String {
        if (!raw.contains('&')) return raw
        var s = raw.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
        if (s.contains("&#")) {
            s = Regex("&#(x?)([0-9a-fA-F]+);").replace(s) { m ->
                val hex = m.groupValues[1] == "x"
                val code = m.groupValues[2].toIntOrNull(if (hex) 16 else 10)
                if (code != null && code in 1..0x10FFFF) String(Character.toChars(code)) else m.value
            }
        }
        return s.replace("&amp;", "&")
    }
}

internal class ZipPackage private constructor(private val entries: LinkedHashMap<String, ByteArray>) {
    fun has(name: String): Boolean = entries.containsKey(name)

    fun xml(name: String): String? = entries[name]?.toString(Charsets.UTF_8)

    fun putXml(name: String, text: String) {
        entries[name] = text.toByteArray(Charsets.UTF_8)
    }

    fun remove(name: String) {
        entries.remove(name)
    }

    fun names(): Set<String> = entries.keys

    fun toBytes(): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos, Charsets.UTF_8).use { zos ->
            for ((name, data) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    companion object {
        private const val MAX_ENTRIES = 4000
        private const val MAX_ENTRY_BYTES = 40 * 1024 * 1024
        private const val MAX_TOTAL_BYTES = 90 * 1024 * 1024

        fun read(bytes: ByteArray): ZipPackage {
            val entries = LinkedHashMap<String, ByteArray>()
            var total = 0L
            var count = 0
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    count++
                    if (count > MAX_ENTRIES) throw IllegalArgumentException("文档内部文件过多，无法安全处理")
                    if (!entry.isDirectory) {
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        var size = 0
                        while (true) {
                            val n = zis.read(buf)
                            if (n < 0) break
                            size += n
                            if (size > MAX_ENTRY_BYTES) throw IllegalArgumentException("文档内部包含过大的文件部件，已拒绝处理")
                            if (total + size > MAX_TOTAL_BYTES) throw IllegalArgumentException("文档解压后体积过大，已拒绝处理")
                            out.write(buf, 0, n)
                        }
                        entries[entry.name] = out.toByteArray()
                        total += size
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            if (entries.isEmpty()) throw IllegalArgumentException("文件不是有效的 Office 文档（无法读取压缩包）")
            return ZipPackage(entries)
        }
    }
}

private val TAG_ATTR_REGEX = Regex("""([A-Za-z_:][-A-Za-z0-9_:.]*)\s*=\s*"([^"]*)"""")

internal fun attrsOf(tag: String): Map<String, String> {
    val out = HashMap<String, String>()
    for (m in TAG_ATTR_REGEX.findAll(tag)) out[m.groupValues[1]] = m.groupValues[2]
    return out
}

internal fun attrOf(tag: String, name: String): String? = attrsOf(tag)[name]

private fun esc(s: String): String = XmlText.escape(s)
private fun unesc(s: String): String = XmlText.unescape(s)

// ---------------------------------------------------------------------------
// 解析结果模型
// ---------------------------------------------------------------------------

data class ParsedDocument internal constructor(
    val kind: FileKind,
    val preview: DocPreview,
    val outline: String,
    val plainText: String,
    internal val docx: DocxModel? = null,
    internal val xlsx: XlsxModel? = null,
    internal val pptx: PptxModel? = null,
)

internal data class DocxPara(val idx: Int, val text: String, val style: String, val level: Int)
internal data class DocxTable(val idx: Int, val rows: List<List<String>>)
internal data class DocxModel(val paragraphs: List<DocxPara>, val tables: List<DocxTable>)

internal data class XlsxCellModel(
    val ref: String,
    val row: Int,
    val col: Int,
    val text: String,
    val formula: String? = null,
    val numeric: Boolean = false,
)
internal data class XlsxSheetModel(
    val name: String,
    val part: String,
    val cells: Map<String, XlsxCellModel>,
    val maxRow: Int,
    val maxCol: Int,
)
internal data class XlsxModel(val sheets: List<XlsxSheetModel>)

internal data class PptxShapeModel(
    val id: Int,
    val placeholder: String,
    val name: String,
    val paragraphs: List<String>,
)
internal data class PptxSlideModel(val index: Int, val part: String, val shapes: List<PptxShapeModel>)
internal data class PptxModel(val slides: List<PptxSlideModel>)

data class ApplyResult(
    val bytes: ByteArray,
    val hunks: List<DiffHunk>,
    val warnings: List<String> = emptyList(),
)

// ---------------------------------------------------------------------------
// 入口：OfficeEngine
// ---------------------------------------------------------------------------

object OfficeEngine {
    const val MAX_DOC_BYTES: Long = 20L * 1024 * 1024
    const val MAX_OPS: Int = 80

    fun parse(kind: FileKind, bytes: ByteArray): ParsedDocument {
        if (bytes.isEmpty()) throw IllegalArgumentException("文档内容为空")
        if (bytes.size > MAX_DOC_BYTES) throw IllegalArgumentException("文档超过 20MB 上限")
        if (!isZip(bytes)) throw IllegalArgumentException("文件不是有效的 .docx / .xlsx / .pptx（可能已加密、损坏或是旧版 .doc/.xls/.ppt）")
        val pkg = ZipPackage.read(bytes)
        return when (kind) {
            FileKind.DOCX -> parseDocx(pkg)
            FileKind.XLSX -> parseXlsx(pkg)
            FileKind.PPTX -> parsePptx(pkg)
            else -> throw IllegalArgumentException("仅支持 Word(.docx)、Excel(.xlsx)、PowerPoint(.pptx)")
        }
    }

    fun applyOps(parsed: ParsedDocument, originalBytes: ByteArray, ops: JSONArray): ApplyResult {
        if (ops.length() == 0) throw IllegalArgumentException("ops 为空：没有可执行的修改")
        if (ops.length() > MAX_OPS) throw IllegalArgumentException("单次修改最多 ${MAX_OPS} 条操作，当前 ${ops.length()} 条")
        val pkg = ZipPackage.read(originalBytes)
        val hunks = when (parsed.kind) {
            FileKind.DOCX -> applyDocx(pkg, ops)
            FileKind.XLSX -> applyXlsx(pkg, ops)
            FileKind.PPTX -> applyPptx(pkg, ops)
            else -> throw IllegalArgumentException("不支持的文档类型")
        }
        if (hunks.isEmpty()) throw IllegalArgumentException("修改内容与原文一致，没有产生任何变更")
        return ApplyResult(pkg.toBytes(), hunks)
    }

    private fun isZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()

    // -----------------------------------------------------------------------
    // DOCX
    // -----------------------------------------------------------------------

    private val W_BLOCK_REGEX = Regex(
        """<w:tbl(?:\s[^>]*)?>.*?</w:tbl>|<w:p(?:\s[^>]*)?/>|<w:p(?:\s[^>]*)?>.*?</w:p>""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val W_T_REGEX = Regex("""<w:t(?:\s[^>]*)?>(.*?)</w:t>""", RegexOption.DOT_MATCHES_ALL)
    private val W_PPR_REGEX = Regex("""^\s*(<w:pPr(?:\s[^>]*)?>.*?</w:pPr>|<w:pPr[^>]*/>)""", RegexOption.DOT_MATCHES_ALL)
    private val W_STYLE_REGEX = Regex("<w:pStyle\\s+w:val=\"([^\"]*)\"")
    private val W_OUTLINE_REGEX = Regex("<w:outlineLvl\\s+w:val=\"(\\d+)\"")
    private val W_TR_REGEX = Regex("""<w:tr(?:\s[^>]*)?>.*?</w:tr>""", RegexOption.DOT_MATCHES_ALL)
    private val W_TC_REGEX = Regex("""<w:tc(?:\s[^>]*)?>.*?</w:tc>""", RegexOption.DOT_MATCHES_ALL)

    private fun headingLevel(style: String, inner: String): Int {
        Regex("""(?i)(?:heading|标题)\s*([1-6])""").find(style)?.let { return it.groupValues[1].toInt() }
        if (style.matches(Regex("[1-6]"))) return style.toInt()
        W_OUTLINE_REGEX.find(inner)?.let { return it.groupValues[1].toInt() + 1 }
        return 0
    }

    private fun paragraphText(inner: String): String {
        val sb = StringBuilder()
        W_T_REGEX.findAll(inner).forEach { sb.append(unesc(it.groupValues[1])) }
        return sb.toString()
    }

    private fun parseDocx(pkg: ZipPackage): ParsedDocument {
        val xml = pkg.xml("word/document.xml") ?: throw IllegalArgumentException("不是有效的 Word 文档（缺少 word/document.xml）")
        val body = bodyRange(xml)
        val warnings = mutableListOf<String>()
        val paragraphs = mutableListOf<DocxPara>()
        val tables = mutableListOf<DocxTable>()
        val blocks = mutableListOf<DocBlock>()
        var pIdx = 0
        var tIdx = 0
        W_BLOCK_REGEX.findAll(body.inner).forEach { m ->
            val value = m.value
            if (value.startsWith("<w:tbl")) {
                tIdx++
                val rows = W_TR_REGEX.findAll(value).map { tr ->
                    W_TC_REGEX.findAll(tr.value).map { tc -> paragraphText(tc.value).trim() }.toList()
                }.toList()
                tables += DocxTable(tIdx, rows)
                val flat = rows.joinToString("\n") { it.joinToString(" | ") }
                blocks += DocBlock(index = pIdx, type = "table", locator = "tbl:$tIdx", rows = rows, text = flat)
            } else {
                pIdx++
                val selfClosing = value.endsWith("/>")
                val inner = if (selfClosing) "" else {
                    val gt = value.indexOf('>')
                    if (gt >= 0) value.substring(gt + 1, value.length - "</w:p>".length) else ""
                }
                val pPr = W_PPR_REGEX.find(inner)?.groupValues?.get(1).orEmpty()
                val style = W_STYLE_REGEX.find(pPr)?.groupValues?.get(1)
                    ?: W_STYLE_REGEX.find(inner)?.groupValues?.get(1).orEmpty()
                val level = headingLevel(style, inner)
                val text = paragraphText(inner)
                paragraphs += DocxPara(pIdx, text, style, level)
                if (text.isNotBlank()) {
                    blocks += DocBlock(index = pIdx, type = "p", locator = "p:$pIdx", text = text, style = style, level = level)
                }
            }
        }
        if (pIdx == 0 && tIdx == 0) warnings += "文档正文为空"
        val plain = buildString {
            blocks.forEachIndexed { i, b ->
                if (b.type == "table") {
                    append("[tbl:${b.index}] ").append(b.text.replace('\n', ' ')).append('\n')
                } else {
                    append('[').append(b.locator).append(']')
                    if (b.level > 0) append(" H").append(b.level)
                    append(' ').append(b.text).append('\n')
                }
            }
        }.trim()
        val outline = buildString {
            val heads = blocks.filter { it.type == "p" && it.level > 0 }
            if (heads.isNotEmpty()) {
                heads.take(40).forEach { append("${it.locator} ${"  ".repeat((it.level - 1).coerceIn(0, 4))}${it.text}\n") }
                if (heads.size > 40) append("… 共 ${heads.size} 个标题\n")
            } else {
                blocks.filter { it.type == "p" && it.text.isNotBlank() }.take(8).forEach { append("${it.locator} ${it.text.take(60)}\n") }
            }
        }.trim()
        val chars = paragraphs.sumOf { it.text.length } + tables.sumOf { t -> t.rows.sumOf { r -> r.sumOf { it.length } } }
        val preview = DocPreview(
            kind = FileKind.DOCX,
            blocks = blocks,
            outline = outline,
            warnings = warnings,
            charCount = chars,
            summary = "Word 文档 · ${paragraphs.size} 个段落 · ${tables.size} 个表格 · 约 $chars 字",
        )
        return ParsedDocument(
            kind = FileKind.DOCX,
            preview = preview,
            outline = "段落/表格定位：p:N 表示第 N 个顶层段落，tbl:N 表示第 N 个表格。\n$outline",
            plainText = plain,
            docx = DocxModel(paragraphs, tables),
        )
    }

    private data class BodyTriple(val start: Int, val end: Int, val inner: String)

    private fun bodyRange(xml: String): BodyTriple {
        val open = Regex("""<w:body(?:\s[^>]*)?>""").find(xml) ?: throw IllegalArgumentException("Word 文档缺少 w:body")
        val end = xml.lastIndexOf("</w:body>")
        if (end <= open.range.last) throw IllegalArgumentException("Word 文档正文结构异常")
        val start = open.range.last + 1
        return BodyTriple(start, end, xml.substring(start, end))
    }

    private data class WBlock(
        val kind: String,
        val paraIdx: Int?,
        val tableIdx: Int?,
        val start: Int,
        val end: Int,
        val xml: String,
    )

    private fun scanWBlocks(xml: String): List<WBlock> {
        val body = bodyRange(xml)
        val out = mutableListOf<WBlock>()
        var pIdx = 0
        var tIdx = 0
        W_BLOCK_REGEX.findAll(body.inner).forEach { m ->
            val s = body.start + m.range.first
            val e = body.start + m.range.last + 1
            if (m.value.startsWith("<w:tbl")) {
                tIdx++
                out += WBlock("table", null, tIdx, s, e, m.value)
            } else {
                pIdx++
                out += WBlock("p", pIdx, null, s, e, m.value)
            }
        }
        return out
    }

    private fun wordRunXml(text: String): String {
        val lines = text.split('\n')
        return buildString {
            lines.forEachIndexed { i, line ->
                if (i > 0) append("<w:r><w:br/></w:r>")
                append("<w:r><w:t xml:space=\"preserve\">").append(esc(line)).append("</w:t></w:r>")
            }
        }
    }

    private fun wordParagraphXml(text: String, style: String?): String {
        val styleXml = style?.trim().orEmpty().let { raw ->
            if (raw.isEmpty() || raw.equals("Normal", true) || raw == "正文") ""
            else {
                val id = when (raw.uppercase(Locale.US)) {
                    "H1", "HEADING1", "HEADING 1", "标题1" -> "Heading1"
                    "H2", "HEADING2", "HEADING 2", "标题2" -> "Heading2"
                    "H3", "HEADING3", "HEADING 3", "标题3" -> "Heading3"
                    else -> raw
                }
                "<w:pPr><w:pStyle w:val=\"${esc(id)}\"/></w:pPr>"
            }
        }
        return "<w:p>$styleXml${wordRunXml(text)}</w:p>"
    }

    private fun wordTableXml(headers: List<String>, rows: List<List<String>>): String {
        val all = ArrayList<List<String>>()
        if (headers.isNotEmpty()) all += headers
        all += rows
        val cols = (all.maxOfOrNull { it.size } ?: 1).coerceAtLeast(1)
        val width = (9000 / cols).coerceAtLeast(600)
        return buildString {
            append("<w:tbl><w:tblPr><w:tblW w:w=\"0\" w:type=\"auto\"/><w:tblBorders>")
            append("<w:top w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"auto\"/>")
            append("<w:left w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"auto\"/>")
            append("<w:bottom w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"auto\"/>")
            append("<w:right w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"auto\"/>")
            append("<w:insideH w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"auto\"/>")
            append("<w:insideV w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"auto\"/>")
            append("</w:tblBorders></w:tblPr><w:tblGrid>")
            repeat(cols) { append("<w:gridCol w:w=\"$width\"/>") }
            append("</w:tblGrid>")
            all.forEach { row ->
                append("<w:tr>")
                for (c in 0 until cols) {
                    val text = row.getOrElse(c) { "" }
                    append("<w:tc><w:tcPr><w:tcW w:w=\"$width\" w:type=\"dxa\"/></w:tcPr><w:p><w:r><w:t xml:space=\"preserve\">")
                    append(esc(text)).append("</w:t></w:r></w:p></w:tc>")
                }
                append("</w:tr>")
            }
            append("</w:tbl>")
        }
    }

    private fun bodyEndInsertPos(xml: String): Int {
        val body = bodyRange(xml)
        val sub = xml.substring(body.start, body.end)
        val sect = sub.lastIndexOf("<w:sectPr")
        return if (sect >= 0) body.start + sect else body.end
    }

    private fun applyDocx(pkg: ZipPackage, ops: JSONArray): List<DiffHunk> {
        var xml = pkg.xml("word/document.xml") ?: throw IllegalArgumentException("Word 文档缺少正文部件")
        val initial = parseDocx(pkg)
        val initialParas = initial.docx?.paragraphs.orEmpty().associateBy { it.idx }
        // 同一批 ops 的 p:N / tbl:N 全部以读取时的快照编号解析：
        // 批次内先删除/插入段落只会更新槽位，不会让后续操作的目标编号左移或指向错误段落。
        data class Slot(val kind: String, val origParaIdx: Int?, val origTableIdx: Int?)
        val slots = ArrayList<Slot>()
        for (b in scanWBlocks(xml)) {
            slots += if (b.kind == "p") Slot("p", b.paraIdx, null) else Slot("table", null, b.tableIdx)
        }
        fun currentBlocks(): List<WBlock> {
            val blocks = scanWBlocks(xml)
            if (blocks.size != slots.size) {
                throw IllegalArgumentException("文档结构异常：段落索引不一致，请重新打开文档后重试")
            }
            return blocks
        }
        val staleHint = "（若之前插入或删除过段落，p:N/tbl:N 已重新编号，请先 read_document 获取最新定位符）"
        val hunks = mutableListOf<DiffHunk>()
        for (i in 0 until ops.length()) {
            val op = ops.optJSONObject(i) ?: throw IllegalArgumentException("第 ${i + 1} 条操作不是 JSON 对象")
            val name = op.optString("op", "").trim()
            when (name) {
                "replace_paragraph" -> {
                    val idx = parseIndex(op.optString("target"), "p:")
                        ?: throw IllegalArgumentException("第 ${i + 1} 条：replace_paragraph 需要 target，如 \"p:3\"")
                    val text = op.optString("text", null) ?: throw IllegalArgumentException("第 ${i + 1} 条：replace_paragraph 缺少 text")
                    if (text.length > 20000) throw IllegalArgumentException("第 ${i + 1} 条：段落文本过长")
                    val slotIdx = slots.indexOfFirst { it.kind == "p" && it.origParaIdx == idx }
                    if (slotIdx < 0) throw IllegalArgumentException("第 ${i + 1} 条：找不到段落 p:$idx$staleHint")
                    val block = currentBlocks()[slotIdx]
                    val currentText = wordText(block.xml)
                    val oldText = initialParas[idx]?.text ?: currentText
                    if (currentText == text) continue
                    val raw = block.xml
                    val prefix: String
                    val inner: String
                    if (raw.endsWith("/>")) {
                        prefix = raw.dropLast(2) + ">"
                        inner = ""
                    } else {
                        val gt = raw.indexOf('>')
                        prefix = raw.substring(0, gt + 1)
                        inner = raw.substring(gt + 1, raw.length - "</w:p>".length)
                    }
                    val pPr = W_PPR_REGEX.find(inner)?.groupValues?.get(1).orEmpty()
                    val newXml = prefix + pPr + wordRunXml(text) + "</w:p>"
                    xml = xml.replaceRange(block.start, block.end, newXml)
                    hunks += DiffHunk(i, "p:$idx", "MODIFIED", "段落 p:$idx", oldText, text)
                }
                "insert_paragraph", "append_paragraph", "insert_table" -> {
                    val after = if (name == "append_paragraph") "end" else op.optString("after", "end").ifBlank { "end" }
                    val insertAt: Int
                    val insertSlotIdx: Int
                    val label: String
                    if (after == "end") {
                        insertAt = bodyEndInsertPos(xml)
                        insertSlotIdx = slots.size
                        label = "文末"
                    } else {
                        val blocks = currentBlocks()
                        val targetSlotIdx = when {
                            after.startsWith("p:") -> parseIndex(after, "p:")?.let { n ->
                                slots.indexOfFirst { it.kind == "p" && it.origParaIdx == n }.takeIf { it >= 0 }
                            }
                            after.startsWith("tbl:") -> parseIndex(after, "tbl:")?.let { n ->
                                slots.indexOfFirst { it.kind == "table" && it.origTableIdx == n }.takeIf { it >= 0 }
                            }
                            else -> null
                        } ?: throw IllegalArgumentException("第 ${i + 1} 条：after 定位符不存在：$after$staleHint")
                        insertAt = blocks[targetSlotIdx].end
                        insertSlotIdx = targetSlotIdx + 1
                        label = "$after 后"
                    }
                    if (name == "insert_table") {
                        val headers = op.optJSONArray("headers")?.toStringList().orEmpty()
                        val rowsArr = op.optJSONArray("rows") ?: throw IllegalArgumentException("第 ${i + 1} 条：insert_table 缺少 rows")
                        val rows = ArrayList<List<String>>()
                        for (r in 0 until rowsArr.length()) {
                            val ra = rowsArr.optJSONArray(r) ?: throw IllegalArgumentException("第 ${i + 1} 条：rows[$r] 必须是数组")
                            rows += ra.toStringList()
                        }
                        if (headers.isEmpty() && rows.isEmpty()) throw IllegalArgumentException("第 ${i + 1} 条：表格没有内容")
                        if ((headers.size + rows.size) * maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0) > 5000) {
                            throw IllegalArgumentException("第 ${i + 1} 条：表格过大（最多约 500 个单元格）")
                        }
                        val snippet = wordTableXml(headers, rows)
                        xml = xml.substring(0, insertAt) + snippet + xml.substring(insertAt)
                        slots.add(insertSlotIdx, Slot("table", null, null))
                        val preview = (if (headers.isNotEmpty()) listOf(headers.joinToString(" | ")) else emptyList()) +
                            rows.map { it.joinToString(" | ") }
                        hunks += DiffHunk(i, "tbl:new", "ADDED", "在 $label 新增表格（${rows.size + (if (headers.isNotEmpty()) 1 else 0)} 行）", "", preview.joinToString("\n"))
                    } else {
                        val text = op.optString("text", null) ?: throw IllegalArgumentException("第 ${i + 1} 条：$name 缺少 text")
                        if (text.isBlank()) throw IllegalArgumentException("第 ${i + 1} 条：段落文本不能为空")
                        val style = op.optString("style", "")
                        val snippet = wordParagraphXml(text, style)
                        xml = xml.substring(0, insertAt) + snippet + xml.substring(insertAt)
                        slots.add(insertSlotIdx, Slot("p", null, null))
                        hunks += DiffHunk(i, "p:new", "ADDED", "在 $label 新增段落", "", text)
                    }
                }
                "delete_paragraph" -> {
                    val idx = parseIndex(op.optString("target"), "p:")
                        ?: throw IllegalArgumentException("第 ${i + 1} 条：delete_paragraph 需要 target，如 \"p:3\"")
                    if (slots.count { it.kind == "p" } <= 1) throw IllegalArgumentException("第 ${i + 1} 条：不能删除文档的最后一个段落")
                    val slotIdx = slots.indexOfFirst { it.kind == "p" && it.origParaIdx == idx }
                    if (slotIdx < 0) throw IllegalArgumentException("第 ${i + 1} 条：找不到段落 p:$idx$staleHint")
                    val block = currentBlocks()[slotIdx]
                    val oldText = initialParas[idx]?.text ?: wordText(block.xml)
                    xml = xml.replaceRange(block.start, block.end, "")
                    slots.removeAt(slotIdx)
                    hunks += DiffHunk(i, "p:$idx", "REMOVED", "删除段落 p:$idx", oldText, "")
                }
                else -> throw IllegalArgumentException("第 ${i + 1} 条：Word 文档不支持操作「$name」。可用：replace_paragraph、insert_paragraph、append_paragraph、delete_paragraph、insert_table")
            }
        }
        pkg.putXml("word/document.xml", xml)
        return hunks
    }

    private fun wordText(paragraphXml: String): String {
        val gt = paragraphXml.indexOf('>')
        if (gt < 0 || paragraphXml.endsWith("/>")) return ""
        val end = paragraphXml.length - "</w:p>".length
        if (end <= gt) return ""
        return paragraphText(paragraphXml.substring(gt + 1, end))
    }

    private fun parseIndex(raw: String?, prefix: String): Int? {
        val s = raw?.trim().orEmpty()
        if (!s.startsWith(prefix)) return null
        return s.removePrefix(prefix).trim().toIntOrNull()?.takeIf { it > 0 }
    }

    // -----------------------------------------------------------------------
    // XLSX
    // -----------------------------------------------------------------------

    private data class SheetEntry(val name: String, val part: String)

    private fun parseRelationships(xml: String?): Map<String, String> {
        if (xml == null) return emptyMap()
        val map = HashMap<String, String>()
        Regex("""<Relationship\b[^>]*/?>""").findAll(xml).forEach { m ->
            val tag = m.value
            val id = attrOf(tag, "Id") ?: return@forEach
            val target = attrOf(tag, "Target") ?: return@forEach
            map[id] = target
        }
        return map
    }

    private fun resolveTarget(baseDir: String, target: String): String {
        var t = target.trim()
        if (t.startsWith("http://") || t.startsWith("https://")) return t
        if (t.startsWith("/")) return t.trimStart('/')
        if (t.startsWith("xl/") || t.startsWith("ppt/") || t.startsWith("word/") || t.startsWith("docProps/")) return t
        // 简化处理 ../ 与 ./（office 内部部件通常只向上一级）
        val parts = (baseDir.trim('/').split('/').filter { it.isNotEmpty() } + t.split('/')).toMutableList()
        val stack = ArrayDeque<String>()
        for (p in parts) {
            when (p) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(p)
            }
        }
        return stack.joinToString("/")
    }

    private fun loadSheetEntries(pkg: ZipPackage): List<SheetEntry> {
        val workbook = pkg.xml("xl/workbook.xml") ?: throw IllegalArgumentException("不是有效的 Excel 文档（缺少 xl/workbook.xml）")
        val rels = parseRelationships(pkg.xml("xl/_rels/workbook.xml.rels"))
        val out = ArrayList<SheetEntry>()
        Regex("""<sheet\b[^>]*/?>""").findAll(workbook).forEach { m ->
            val tag = m.value
            val name = unesc(attrOf(tag, "name") ?: return@forEach)
            val rid = attrOf(tag, "r:id") ?: return@forEach
            val target = rels[rid] ?: return@forEach
            out += SheetEntry(name, resolveTarget("xl", target))
        }
        if (out.isEmpty()) throw IllegalArgumentException("Excel 文档中没有工作表")
        return out
    }

    private fun parseSharedStrings(xml: String?): List<String> {
        if (xml == null) return emptyList()
        val tRegex = Regex("""<t(?:\s[^>]*)?>(.*?)</t>""", RegexOption.DOT_MATCHES_ALL)
        return Regex("""<si(?:\s[^>]*)?>(.*?)</si>|<si\s*/>""", RegexOption.DOT_MATCHES_ALL).findAll(xml).map { m ->
            if (m.value.endsWith("/>")) "" else tRegex.findAll(m.groupValues[1]).joinToString("") { unesc(it.groupValues[1]) }
        }.toList()
    }

    private fun colToIndex(letters: String): Int {
        var n = 0
        for (ch in letters.uppercase(Locale.US)) {
            if (ch !in 'A'..'Z') return 0
            n = n * 26 + (ch - 'A' + 1)
        }
        return n
    }

    private fun indexToCol(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            sb.append(('A' + rem))
            n = (n - 1) / 26
        }
        return sb.reverse().toString()
    }

    private fun refToRC(ref: String): Pair<Int, Int>? {
        val m = Regex("""^\$?([A-Za-z]{1,3})\$?([0-9]{1,7})$""").find(ref.trim()) ?: return null
        val col = colToIndex(m.groupValues[1])
        val row = m.groupValues[2].toIntOrNull() ?: return null
        if (col !in 1..16384 || row !in 1..1048576) return null
        return row to col
    }

    private fun normalizeRef(raw: String): String? {
        val rc = refToRC(raw) ?: return null
        return indexToCol(rc.second) + rc.first
    }

    private fun parseXlsx(pkg: ZipPackage): ParsedDocument {
        val sheetsInfo = loadSheetEntries(pkg)
        val shared = parseSharedStrings(pkg.xml("xl/sharedStrings.xml"))
        val warnings = mutableListOf<String>()
        val sheets = ArrayList<XlsxSheetModel>()
        var totalCells = 0
        var truncated = false
        for (entry in sheetsInfo) {
            val xml = pkg.xml(entry.part) ?: throw IllegalArgumentException("Excel 缺少工作表部件：${entry.part}")
            val cells = LinkedHashMap<String, XlsxCellModel>()
            var maxRow = 0
            var maxCol = 0
            val cellRegex = Regex("""<c\b([^>]*?)(?:/>|>(.*?)</c>)""", RegexOption.DOT_MATCHES_ALL)
            val fRegex = Regex("""<f(?:\s[^>]*)?>(.*?)</f>|<f(?:\s[^>]*)?/>""", RegexOption.DOT_MATCHES_ALL)
            val vRegex = Regex("""<v(?:\s[^>]*)?>(.*?)</v>""", RegexOption.DOT_MATCHES_ALL)
            val tRegex = Regex("""<t(?:\s[^>]*)?>(.*?)</t>""", RegexOption.DOT_MATCHES_ALL)
            for (m in cellRegex.findAll(xml)) {
                if (totalCells >= 60000 || cells.size >= 20000) { truncated = true; break }
                val attrs = m.groupValues[1]
                val ref = attrOf("<c $attrs>", "r")?.let { normalizeRef(it) } ?: continue
                val inner = m.groupValues[2]
                val rc = refToRC(ref) ?: continue
                val type = attrOf("<c $attrs>", "t").orEmpty()
                val rawV = vRegex.find(inner)?.groupValues?.get(1)?.let { unesc(it) }.orEmpty()
                val formula = fRegex.find(inner)?.let { it.groupValues.getOrNull(1)?.let { f -> unesc(f) } }
                    ?.takeIf { it.isNotBlank() }
                val isBlock = Regex("""<is(?:\s[^>]*)?>(.*?)</is>""", RegexOption.DOT_MATCHES_ALL).find(inner)?.groupValues?.get(1).orEmpty()
                val display = when (type) {
                    "s" -> shared.getOrNull(rawV.toIntOrNull() ?: -1).orEmpty()
                    "inlineStr" -> tRegex.findAll(isBlock).joinToString("") { unesc(it.groupValues[1]) }
                    "b" -> if (rawV == "1") "TRUE" else if (rawV == "0") "FALSE" else rawV
                    else -> rawV
                }
                val text = display.ifBlank { formula?.let { "=$it" }.orEmpty() }
                cells[ref] = XlsxCellModel(ref, rc.first, rc.second, text, formula, numeric = type.isEmpty() && rawV.toDoubleOrNull() != null)
                if (rc.first > maxRow) maxRow = rc.first
                if (rc.second > maxCol) maxCol = rc.second
                totalCells++
            }
            sheets += XlsxSheetModel(entry.name, entry.part, cells, maxRow, maxCol)
        }
        val previewSheets = sheets.map { s ->
            val rows = ArrayList<List<String>>()
            val maxR = minOf(s.maxRow, 40)
            val maxC = minOf(s.maxCol, 16)
            for (r in 1..maxR) {
                val row = ArrayList<String>()
                for (c in 1..maxC) row += s.cells[indexToCol(c) + r]?.text.orEmpty()
                rows += row
            }
            val formulas = HashMap<String, String>()
            for (r in 1..maxR) {
                for (c in 1..maxC) {
                    val ref = indexToCol(c) + r
                    s.cells[ref]?.formula?.takeIf { it.isNotBlank() }?.let { formulas[ref] = it }
                }
            }
            DocSheet(
                name = s.name,
                rows = rows,
                colCount = maxC,
                truncated = s.maxRow > 40 || s.maxCol > 16 || truncated && s.cells.size >= 20000,
                cellCount = s.cells.size,
                formulas = formulas,
            )
        }
        if (truncated) warnings += "工作簿数据量较大，部分单元格未解析/预览，仅显示前 40 行 × 16 列"
        val plain = buildString {
            sheets.forEach { s ->
                append("【工作表：${s.name}】（${s.maxRow} 行 × ${s.maxCol} 列，${s.cells.size} 个非空单元格）\n")
                s.cells.values.take(800).forEach { c ->
                    append(c.ref).append('=')
                    if (c.formula != null) append('=').append(c.formula).append("  ")
                    append(c.text.replace('\n', ' ')).append('\n')
                }
                if (s.cells.size > 800) append("… 其余 ${s.cells.size - 800} 个单元格已省略\n")
            }
        }.trim()
        val outline = sheets.joinToString("\n") { "工作表「${it.name}」：${it.maxRow} 行 × ${it.maxCol} 列，${it.cells.size} 个非空单元格" }
        val preview = DocPreview(
            kind = FileKind.XLSX,
            sheets = previewSheets,
            outline = outline,
            warnings = warnings,
            charCount = plain.length,
            summary = "Excel 工作簿 · ${sheets.size} 个工作表 · 共 $totalCells 个单元格",
        )
        return ParsedDocument(
            kind = FileKind.XLSX,
            preview = preview,
            outline = outline,
            plainText = plain,
            xlsx = XlsxModel(sheets),
        )
    }

    private fun sheetXmlOrThrow(pkg: ZipPackage, sheets: List<SheetEntry>, name: String): Pair<SheetEntry, String> {
        val entry = sheets.firstOrNull { it.name == name } ?: sheets.firstOrNull { it.name.equals(name, true) }
            ?: throw IllegalArgumentException("找不到工作表「$name」，现有工作表：${sheets.joinToString("、") { it.name }}")
        val xml = pkg.xml(entry.part) ?: throw IllegalArgumentException("工作表部件缺失：${entry.part}")
        return entry to xml
    }

    private fun putCell(sheetXml: String, ref: String, innerXml: String, typeAttr: String, styleAttr: String? = null): String {
        val existing = Regex(
            """<c\b[^>]*\br\s*=\s*"${Regex.escape(ref)}"[^>]*(?:/>|>.*?</c>)""",
            RegexOption.DOT_MATCHES_ALL,
        ).find(sheetXml)
        if (existing != null) {
            val oldTag = existing.value.substringBefore('>') + ">"
            val s = styleAttr ?: attrOf(oldTag, "s")
            val newCell = buildString {
                append("<c r=\"").append(ref).append('"')
                if (!s.isNullOrBlank()) append(" s=\"").append(esc(s)).append('"')
                if (typeAttr.isNotBlank()) append(' ').append(typeAttr)
                append('>').append(innerXml).append("</c>")
            }
            return sheetXml.replaceRange(existing.range, newCell)
        }
        val rc = refToRC(ref) ?: throw IllegalArgumentException("无效单元格坐标：$ref")
        val (row, col) = rc
        val newCell = buildString {
            append("<c r=\"").append(ref).append('"')
            if (!styleAttr.isNullOrBlank()) append(" s=\"").append(esc(styleAttr)).append('"')
            if (typeAttr.isNotBlank()) append(' ').append(typeAttr)
            append('>').append(innerXml).append("</c>")
        }
        val sheetDataRegex = Regex("""<sheetData\s*/>|<sheetData(?:\s[^>]*)?>.*?</sheetData>""", RegexOption.DOT_MATCHES_ALL)
        val sd = sheetDataRegex.find(sheetXml) ?: throw IllegalArgumentException("工作表 XML 缺少 sheetData")
        if (sd.value.trimEnd().endsWith("/>")) {
            val open = sd.value.trimEnd().removeSuffix("/>") + ">"
            val replacement = "$open<row r=\"$row\">$newCell</row></sheetData>"
            return sheetXml.replaceRange(sd.range, replacement)
        }
        val rowRegex = Regex("""<row\b[^>]*\br\s*=\s*"$row"[^>]*(?:/>|>.*?</row>)""", RegexOption.DOT_MATCHES_ALL)
        val rowMatch = rowRegex.find(sheetXml)
        if (rowMatch != null) {
            val raw = rowMatch.value
            val openTag = raw.substringBefore('>') + ">"
            val newRow = if (raw.endsWith("/>")) {
                val attrs = raw.removeSuffix("/>")
                "$attrs>$newCell</row>"
            } else {
                val inner = raw.substring(openTag.length, raw.length - "</row>".length)
                val cellsInRow = Regex("""<c\b[^>]*\br\s*=\s*"([A-Z]+[0-9]+)"[^>]*(?:/>|>.*?</c>)""", RegexOption.DOT_MATCHES_ALL)
                    .findAll(inner).toList()
                var insertInner = inner.length
                for (cm in cellsInRow) {
                    val otherCol = refToRC(cm.groupValues[1])?.second ?: continue
                    if (otherCol > col) { insertInner = cm.range.first; break }
                }
                val merged = inner.substring(0, insertInner) + newCell + inner.substring(insertInner)
                "$openTag$merged</row>"
            }
            return sheetXml.replaceRange(rowMatch.range, newRow)
        }
        // 新建 row，按行号插入到合适位置
        val sdRange = sd.range
        val sdOpenEnd = sheetXml.indexOf('>', sdRange.first) + 1
        val sdCloseStart = sdRange.last + 1 - "</sheetData>".length
        val inner = sheetXml.substring(sdOpenEnd, sdCloseStart)
        val newRowXml = "<row r=\"$row\">$newCell</row>"
        var insertAt = inner.length
        Regex("<row\\b[^>]*\\br\\s*=\\s*\"([0-9]+)\"").findAll(inner).forEach { rm ->
            val r = rm.groupValues[1].toIntOrNull() ?: return@forEach
            if (r > row && insertAt == inner.length) insertAt = rm.range.first
        }
        val merged = inner.substring(0, insertAt) + newRowXml + inner.substring(insertAt)
        return sheetXml.substring(0, sdOpenEnd) + merged + "</sheetData>" + sheetXml.substring(sdRange.last + 1)
    }

    private fun buildInlineCellInner(text: String, numeric: Boolean): Pair<String, String> {
        return if (numeric) {
            "<v>$text</v>" to ""
        } else {
            "<is><t xml:space=\"preserve\">${esc(text)}</t></is>" to "t=\"inlineStr\""
        }
    }

    private fun xlsxNumericText(value: Any?): String? {
        return when (value) {
            is Number -> {
                val d = value.toDouble()
                if (d.isNaN() || d.isInfinite()) null
                else if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString()
                else java.math.BigDecimal(d.toString()).stripTrailingZeros().toPlainString()
            }
            else -> null
        }
    }

    private fun applyXlsx(pkg: ZipPackage, ops: JSONArray): List<DiffHunk> {
        val sheetsInfo = loadSheetEntries(pkg)
        val initialSheets = (parseXlsx(pkg).xlsx?.sheets.orEmpty()).associateBy { it.name }
        val hunks = mutableListOf<DiffHunk>()
        var calcDirty = false
        for (i in 0 until ops.length()) {
            val op = ops.optJSONObject(i) ?: throw IllegalArgumentException("第 ${i + 1} 条操作不是 JSON 对象")
            val name = op.optString("op", "").trim()
            fun mutateSheet(sheetName: String, transform: (String) -> Pair<String, String?>) {
                val (entry, xml) = sheetXmlOrThrow(pkg, sheetsInfo, sheetName)
                val (newXml, _) = transform(xml)
                pkg.putXml(entry.part, newXml)
            }
            when (name) {
                "set_cell" -> {
                    val sheet = op.optString("sheet", "").trim()
                    if (sheet.isBlank()) throw IllegalArgumentException("第 ${i + 1} 条：set_cell 需要 sheet（工作表名）")
                    val ref = normalizeRef(op.optString("cell", "")) ?: throw IllegalArgumentException("第 ${i + 1} 条：无效的 cell 坐标，应为 A1 形式")
                    val rawValue = op.opt("value")
                    val numericText = xlsxNumericText(rawValue)
                    val forceText = op.optBoolean("text", false)
                    var afterText: String
                    val text = when {
                        rawValue == null || rawValue == JSONObject.NULL -> ""
                        numericText != null && !forceText -> numericText
                        rawValue is Boolean -> if (rawValue) "TRUE" else "FALSE"
                        else -> rawValue.toString()
                    }
                    val (innerXml, typeAttr) = buildInlineCellInner(text, numericText != null && !forceText)
                    mutateSheet(sheet) { xml -> putCell(xml, ref, innerXml, typeAttr) to null }
                    afterText = text
                    val before = initialSheets[sheet]?.cells?.get(ref)?.let { if (it.formula != null) "=${it.formula}" else it.text }.orEmpty()
                    if (before == afterText) continue
                    hunks += DiffHunk(
                        i, "$sheet!$ref", if (before.isBlank()) "ADDED" else "MODIFIED",
                        "$sheet!$ref", before, afterText,
                    )
                }
                "set_formula" -> {
                    val sheet = op.optString("sheet", "").trim()
                    if (sheet.isBlank()) throw IllegalArgumentException("第 ${i + 1} 条：set_formula 需要 sheet")
                    val ref = normalizeRef(op.optString("cell", "")) ?: throw IllegalArgumentException("第 ${i + 1} 条：无效的 cell 坐标")
                    val formula = op.optString("formula", "").trim().removePrefix("=")
                    if (formula.isBlank()) throw IllegalArgumentException("第 ${i + 1} 条：formula 不能为空")
                    mutateSheet(sheet) { xml -> putCell(xml, ref, "<f>${esc(formula)}</f>", "", null) to null }
                    calcDirty = true
                    val before = initialSheets[sheet]?.cells?.get(ref)?.let { if (it.formula != null) "=${it.formula}" else it.text }.orEmpty()
                    val after = "=$formula"
                    if (before == after) continue
                    hunks += DiffHunk(
                        i, "$sheet!$ref", if (before.isBlank()) "ADDED" else "MODIFIED",
                        "$sheet!$ref", before, after,
                    )
                }
                "set_table" -> {
                    val sheet = op.optString("sheet", "").trim()
                    if (sheet.isBlank()) throw IllegalArgumentException("第 ${i + 1} 条：set_table 需要 sheet")
                    val start = normalizeRef(op.optString("start", "A1")) ?: throw IllegalArgumentException("第 ${i + 1} 条：无效的 start 坐标")
                    val startRc = refToRC(start)!!
                    val rowsArr = op.optJSONArray("rows") ?: throw IllegalArgumentException("第 ${i + 1} 条：set_table 缺少 rows 二维数组")
                    if (rowsArr.length() == 0 || rowsArr.length() > 200) throw IllegalArgumentException("第 ${i + 1} 条：表格行数需在 1–200 之间")
                    var written = 0
                    val previewLines = mutableListOf<String>()
                    val (_, baseXml) = sheetXmlOrThrow(pkg, sheetsInfo, sheet)
                    var xml = baseXml
                    for (r in 0 until rowsArr.length()) {
                        val rowArr = rowsArr.optJSONArray(r) ?: continue
                        if (rowArr.length() > 30) throw IllegalArgumentException("第 ${i + 1} 条：单行最多 30 列")
                        if (r < 3) previewLines += rowArr.toStringList().joinToString(" | ")
                        for (c in 0 until rowArr.length()) {
                            val value = rowArr.opt(c)
                            if (value == null || value == JSONObject.NULL) continue
                            written++
                            if (written > 400) throw IllegalArgumentException("第 ${i + 1} 条：表格单元格过多（最多 400）")
                            val ref = indexToCol(startRc.second + c) + (startRc.first + r)
                            val numText = xlsxNumericText(value)?.takeIf { !op.optBoolean("text", false) }
                            if (numText != null) {
                                xml = putCell(xml, ref, "<v>$numText</v>", "", null)
                            } else {
                                val txt = if (value is Boolean) (if (value) "TRUE" else "FALSE") else value.toString()
                                xml = putCell(xml, ref, "<is><t xml:space=\"preserve\">${esc(txt)}</t></is>", "t=\"inlineStr\"", null)
                            }
                        }
                    }
                    if (written == 0) throw IllegalArgumentException("第 ${i + 1} 条：表格没有可写入的数据")
                    val entry = sheetsInfo.first { it.name.equals(sheet, true) || it.name == sheet }
                    pkg.putXml(entry.part, xml)
                    hunks += DiffHunk(
                        i, "$sheet!$start", "ADDED",
                        "$sheet!$start 写入表格（${rowsArr.length()} 行）", "", previewLines.joinToString("\n"),
                    )
                }
                else -> throw IllegalArgumentException("第 ${i + 1} 条：Excel 文档不支持操作「$name」。可用：set_cell、set_formula、set_table")
            }
        }
        val wb = pkg.xml("xl/workbook.xml")
        if (wb != null && (calcDirty || hunks.any { it.kind == "ADDED" || it.kind == "MODIFIED" })) {
            var newWb = wb
            val cp = Regex("""<calcPr\b[^>]*/>""").find(newWb)
            if (cp != null) {
                val tag = cp.value
                val fixed = if (tag.contains("fullCalcOnLoad")) tag.replace(Regex("""\s*fullCalcOnLoad\s*=\s*"[^"]*""""), " fullCalcOnLoad=\"1\"")
                else tag.replace("/>", " fullCalcOnLoad=\"1\"/>")
                newWb = newWb.replaceRange(cp.range, fixed)
            } else {
                newWb = newWb.replace("</workbook>", "<calcPr calcId=\"191029\" fullCalcOnLoad=\"1\"/></workbook>")
            }
            pkg.putXml("xl/workbook.xml", newWb)
            if (pkg.has("xl/calcChain.xml")) {
                pkg.remove("xl/calcChain.xml")
                pkg.xml("[Content_Types].xml")?.let { ct ->
                    pkg.putXml("[Content_Types].xml", ct.replace(Regex("""<Override\b[^>]*calcChain[^>]*/>"""), ""))
                }
                pkg.xml("xl/_rels/workbook.xml.rels")?.let { rels ->
                    pkg.putXml("xl/_rels/workbook.xml.rels", rels.replace(Regex("""<Relationship\b[^>]*calcChain[^>]*/>"""), ""))
                }
            }
        }
        return hunks
    }

    // -----------------------------------------------------------------------
    // PPTX
    // -----------------------------------------------------------------------

    private fun loadSlides(pkg: ZipPackage): List<Pair<Int, String>> {
        val pres = pkg.xml("ppt/presentation.xml") ?: throw IllegalArgumentException("不是有效的 PowerPoint 文档（缺少 ppt/presentation.xml）")
        val rels = parseRelationships(pkg.xml("ppt/_rels/presentation.xml.rels"))
        val out = ArrayList<Pair<Int, String>>()
        Regex("""<p:sldId\b[^>]*/?>""").findAll(pres).forEach { m ->
            val rid = attrOf(m.value, "r:id") ?: return@forEach
            val target = rels[rid] ?: return@forEach
            out += out.size + 1 to resolveTarget("ppt", target)
        }
        if (out.isEmpty()) throw IllegalArgumentException("PowerPoint 文档没有幻灯片")
        return out
    }

    private val P_SP_REGEX = Regex("""<p:sp\b[^>]*>.*?</p:sp>""", RegexOption.DOT_MATCHES_ALL)
    private val P_TXBODY_REGEX = Regex("""<p:txBody\b[^>]*>.*?</p:txBody>""", RegexOption.DOT_MATCHES_ALL)
    private val A_P_REGEX = Regex("""<a:p\b[^>]*>(.*?)</a:p>|<a:p\b[^>]*/>""", RegexOption.DOT_MATCHES_ALL)
    private val A_T_REGEX = Regex("""<a:t(?:\s[^>]*)?>(.*?)</a:t>""", RegexOption.DOT_MATCHES_ALL)

    private fun parseSlideShapes(slideXml: String, slideIndex: Int): List<PptxShapeModel> {
        val out = ArrayList<PptxShapeModel>()
        P_SP_REGEX.findAll(slideXml).forEach { m ->
            val sp = m.value
            val tx = P_TXBODY_REGEX.find(sp) ?: return@forEach
            val cNvPr = Regex("""<p:cNvPr\b[^>]*/?>""").find(sp)?.value ?: return@forEach
            val id = attrOf(cNvPr, "id")?.toIntOrNull() ?: return@forEach
            val name = unesc(attrOf(cNvPr, "name").orEmpty())
            val ph = Regex("""<p:ph\b[^>]*/?>""").find(sp)?.value
            val phType = ph?.let { attrOf(it, "type") }
            val phIdx = ph?.let { attrOf(it, "idx") }
            val placeholder = phType?.lowercase(Locale.US) ?: if (phIdx != null) "idx:$phIdx" else ""
            val paragraphs = A_P_REGEX.findAll(tx.value).mapNotNull { pm ->
                if (pm.value.endsWith("/>")) null else {
                    val text = A_T_REGEX.findAll(pm.groupValues[1]).joinToString("") { unesc(it.groupValues[1]) }
                    text.takeIf { it.isNotBlank() }
                }
            }.toList()
            val hasPlaceholder = ph != null
            if (paragraphs.isNotEmpty() || hasPlaceholder || placeholder.isNotEmpty()) {
                out += PptxShapeModel(id, placeholder, name, paragraphs)
            }
        }
        return out
    }

    private fun parsePptx(pkg: ZipPackage): ParsedDocument {
        val slidesInfo = loadSlides(pkg)
        val warnings = mutableListOf<String>()
        val slides = ArrayList<PptxSlideModel>()
        for ((idx, part) in slidesInfo) {
            val xml = pkg.xml(part) ?: throw IllegalArgumentException("缺少幻灯片部件：$part")
            slides += PptxSlideModel(idx, part, parseSlideShapes(xml, idx))
        }
        fun isTitleShape(s: PptxShapeModel) = s.placeholder in setOf("title", "ctrtitle")
        val previewSlides = slides.map { s ->
            val titleShape = s.shapes.firstOrNull { isTitleShape(it) } ?: s.shapes.firstOrNull { it.paragraphs.isNotEmpty() }
            val title = titleShape?.paragraphs?.joinToString(" ").orEmpty()
            val lines = s.shapes.filter { it !== titleShape }.flatMap { it.paragraphs }.filter { it.isNotBlank() }
            DocSlide(s.index, title, lines)
        }
        val plain = buildString {
            slides.forEach { s ->
                val titleShape = s.shapes.firstOrNull { isTitleShape(it) }
                append("【幻灯片 ${s.index}】\n")
                if (titleShape != null) append("[title] ").append(titleShape.paragraphs.joinToString(" / ")).append('\n')
                s.shapes.filter { it !== titleShape }.forEach { sh ->
                    if (sh.paragraphs.isNotEmpty()) {
                        append("[shape:${sh.id}] ").append(sh.paragraphs.joinToString("\n")).append('\n')
                    }
                }
            }
        }.trim()
        val outline = slides.joinToString("\n") { s ->
            val title = s.shapes.firstOrNull { isTitleShape(it) }?.paragraphs?.joinToString(" ").orEmpty().ifBlank { "（无标题）" }
            "幻灯片 ${s.index}：$title（${s.shapes.size} 个文本形状）"
        }
        val preview = DocPreview(
            kind = FileKind.PPTX,
            slides = previewSlides,
            outline = outline,
            warnings = warnings,
            charCount = plain.length,
            summary = "PPT 演示文稿 · ${slides.size} 页 · 约 ${plain.length} 字",
        )
        return ParsedDocument(
            kind = FileKind.PPTX,
            preview = preview,
            outline = "定位：slide:N 表示第 N 页（从 1 开始）；target 可用 title / body / shape:<形状id>。\n$outline",
            plainText = plain,
            pptx = PptxModel(slides),
        )
    }

    private fun applyPptx(pkg: ZipPackage, ops: JSONArray): List<DiffHunk> {
        val parsed = parsePptx(pkg)
        val slides = parsed.pptx?.slides.orEmpty()
        val hunks = mutableListOf<DiffHunk>()
        for (i in 0 until ops.length()) {
            val op = ops.optJSONObject(i) ?: throw IllegalArgumentException("第 ${i + 1} 条操作不是 JSON 对象")
            val name = op.optString("op", "").trim()
            if (name != "set_slide_text") {
                throw IllegalArgumentException("第 ${i + 1} 条：PPT 文档不支持操作「$name」。可用：set_slide_text")
            }
            val slideNo = when (val v = op.opt("slide")) {
                is Number -> v.toInt()
                is String -> v.trim().removePrefix("slide:").toIntOrNull()
                else -> null
            } ?: throw IllegalArgumentException("第 ${i + 1} 条：set_slide_text 需要 slide（页码，从 1 开始）")
            val slide = slides.firstOrNull { it.index == slideNo }
                ?: throw IllegalArgumentException("第 ${i + 1} 条：找不到第 $slideNo 页（共 ${slides.size} 页）")
            val target = op.optString("target", "body").trim().lowercase(Locale.US)
            fun isTitle(s: PptxShapeModel) = s.placeholder in setOf("title", "ctrtitle")
            val shape = when {
                target == "title" -> slide.shapes.firstOrNull { isTitle(it) } ?: slide.shapes.firstOrNull { it.paragraphs.isNotEmpty() }
                target == "body" -> slide.shapes.firstOrNull {
                    it.placeholder in setOf("body", "subtitle", "obj") || (it.placeholder.startsWith("idx:") && it.placeholder != "idx:0")
                }?.takeIf { !isTitle(it) }
                    ?: slide.shapes.firstOrNull { !isTitle(it) && it.paragraphs.isNotEmpty() }
                    ?: slide.shapes.firstOrNull { !isTitle(it) }
                target.startsWith("shape:") -> {
                    val id = target.removePrefix("shape:").toIntOrNull()
                    slide.shapes.firstOrNull { it.id == id }
                }
                target.toIntOrNull() != null -> slide.shapes.firstOrNull { it.id == target.toInt() }
                else -> throw IllegalArgumentException("第 ${i + 1} 条：target 应为 title、body 或 shape:<id>")
            } ?: throw IllegalArgumentException("第 ${i + 1} 条：第 $slideNo 页找不到目标文本框（target=$target）")

            val newParagraphs: List<String> = when {
                op.has("items") && op.optJSONArray("items") != null -> op.optJSONArray("items")!!.toStringList()
                op.has("text") -> op.optString("text", "").split('\n')
                else -> throw IllegalArgumentException("第 ${i + 1} 条：set_slide_text 需要 text 或 items")
            }
            if (newParagraphs.size > 40) throw IllegalArgumentException("第 ${i + 1} 条：段落数过多（最多 40）")
            val oldText = shape.paragraphs.joinToString("\n")
            val newText = newParagraphs.joinToString("\n")
            if (oldText == newText) continue

            val slideXml = pkg.xml(slide.part) ?: throw IllegalArgumentException("幻灯片部件缺失")
            val shapeRange = P_SP_REGEX.findAll(slideXml).firstOrNull { m ->
                Regex("""<p:cNvPr\b[^>]*/?>""").find(m.value)?.value?.let { attrOf(it, "id")?.toIntOrNull() } == shape.id
            } ?: throw IllegalArgumentException("第 ${i + 1} 条：幻灯片 XML 中找不到形状 ${shape.id}")
            val shapeXml = shapeRange.value
            val txRange = P_TXBODY_REGEX.find(shapeXml)
                ?: throw IllegalArgumentException("第 ${i + 1} 条：目标形状没有文本框（shape:${shape.id}）")
            val tx = txRange.value
            val inner = tx.removePrefix(tx.substringBefore('>') + ">").removeSuffix("</p:txBody>")
            val bodyPr = Regex("""<a:bodyPr\b[^>]*/>|<a:bodyPr\b[^>]*>.*?</a:bodyPr>""", RegexOption.DOT_MATCHES_ALL).find(inner)?.value.orEmpty()
            val lstStyle = Regex("""<a:lstStyle\b[^>]*/>|<a:lstStyle\b[^>]*>.*?</a:lstStyle>""", RegexOption.DOT_MATCHES_ALL).find(inner)?.value.orEmpty()
            val firstPara = A_P_REGEX.find(inner)
            val firstParaInner = firstPara?.let { pm -> if (pm.value.endsWith("/>")) "" else pm.groupValues[1] }.orEmpty()
            val pPr = Regex("""<a:pPr\b[^>]*/>|<a:pPr\b[^>]*>.*?</a:pPr>""", RegexOption.DOT_MATCHES_ALL).find(firstParaInner)?.value.orEmpty()
            val rPr = Regex("""<a:rPr\b[^>]*/>|<a:rPr\b[^>]*>.*?</a:rPr>""", RegexOption.DOT_MATCHES_ALL).find(firstParaInner)?.value.orEmpty()
            val paras = if (newParagraphs.isEmpty()) listOf("") else newParagraphs
            val newTxBody = buildString {
                append("<p:txBody>").append(bodyPr).append(lstStyle)
                paras.forEach { line ->
                    append("<a:p>").append(pPr)
                    if (line.isNotEmpty()) {
                        append("<a:r>").append(rPr).append("<a:t>").append(esc(line)).append("</a:t></a:r>")
                    } else {
                        append("<a:endParaRPr lang=\"zh-CN\"/>")
                    }
                    append("</a:p>")
                }
                append("</p:txBody>")
            }
            val newShape = shapeXml.replaceRange(txRange.range, newTxBody)
            val newSlideXml = slideXml.replaceRange(shapeRange.range, newShape)
            pkg.putXml(slide.part, newSlideXml)
            val label = when {
                target == "title" -> "幻灯片 $slideNo · 标题"
                target == "body" -> "幻灯片 $slideNo · 正文"
                else -> "幻灯片 $slideNo · 形状 ${shape.id}"
            }
            hunks += DiffHunk(
                i, "slide:$slideNo/shape:${shape.id}",
                if (oldText.isBlank()) "ADDED" else "MODIFIED",
                label, oldText, newText,
            )
        }
        return hunks
    }
}
