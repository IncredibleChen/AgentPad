package com.example.agentpad.data.office

import com.example.agentpad.data.CODE_FILE_EXTS
import com.example.agentpad.data.FileKind
import com.example.agentpad.data.HTML_FILE_EXTS
import com.example.agentpad.data.IMAGE_FILE_EXTS
import com.example.agentpad.data.JSON_FILE_EXTS
import com.example.agentpad.data.MARKDOWN_FILE_EXTS
import com.example.agentpad.data.TEXT_FILE_EXTS
import com.example.agentpad.data.ALL_KNOWN_FILE_EXTS
import com.example.agentpad.data.OFFICE_FILE_EXTS
import com.example.agentpad.data.classifyFileKindByExt
import com.example.agentpad.data.fileExtOf
import com.example.agentpad.data.formatJsonPretty
import com.example.agentpad.data.JsonFormatResult
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale

/** create_document 解析后的文件类型规格。 */
data class CreatedFileSpec(val kind: FileKind, val ext: String)

/** AI 可直接创建的全部常见文件扩展名（Office + 文本/网页/数据/代码 + 图片 + PDF）。 */
val CREATABLE_FILE_EXTS: Set<String> = OFFICE_FILE_EXTS + setOf("pdf") +
    IMAGE_FILE_EXTS + HTML_FILE_EXTS + JSON_FILE_EXTS + MARKDOWN_FILE_EXTS + CODE_FILE_EXTS + TEXT_FILE_EXTS

/** 可用文本 content 直接创建的扩展名（其余为 Office / 位图 / PDF 专用生成路径）。 */
val CREATABLE_TEXT_EXTS: Set<String> = HTML_FILE_EXTS + JSON_FILE_EXTS + MARKDOWN_FILE_EXTS + CODE_FILE_EXTS + TEXT_FILE_EXTS

private val RASTER_IMAGE_EXTS: Set<String> = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif")

private val KIND_ALIASES: Map<String, String> = mapOf(
    "markdown" to "md",
    "text" to "txt",
    "javascript" to "js",
    "typescript" to "ts",
    "python" to "py",
    "kotlin" to "kt",
    "jpeg" to "jpg",
    "yml" to "yml",
    "htm" to "htm",
    "webpage" to "html",
    "网页" to "html",
    "图片" to "png",
)

/**
 * 解析 create_document 的 kind + name：
 * - kind 可为扩展名（html/json/md/yaml/xml/css/js/txt/png/pdf…）或 docx/xlsx/pptx 及其常见别名；
 * - kind 留空时按 name 的后缀推断；
 * - 返回最终文件类型与规范化扩展名。
 */
fun resolveCreatedFileSpec(rawKind: String, rawName: String): CreatedFileSpec {
    val k = rawKind.trim().lowercase(Locale.US).removePrefix(".")
    val ext = when (k) {
        "", "文件", "file", "auto" -> {
            val fromName = fileExtOf(rawName)
            if (fromName in CREATABLE_FILE_EXTS) fromName
            else throw IllegalArgumentException(
                "create_document 需要 kind；可创建：docx / xlsx / pptx / html / md / json / yaml / xml / css / js / txt / png / jpg / svg / pdf 等常见类型",
            )
        }
        "word", "doc", "document", "文档" -> "docx"
        "excel", "xls", "sheet", "spreadsheet", "表格" -> "xlsx"
        "ppt", "powerpoint", "slides", "slide", "演示文稿" -> "pptx"
        else -> KIND_ALIASES[k] ?: k
    }
    if (ext !in CREATABLE_FILE_EXTS) {
        throw IllegalArgumentException("不支持的类型「$rawKind」；可创建 Word/Excel/PPT 及 html、md、json、yaml、xml、css、js、txt、csv、svg、png/jpg/webp/gif/bmp、pdf 等常见文件")
    }
    return CreatedFileSpec(classifyFileKindByExt(ext, ""), ext)
}

/**
 * 清洗创建文件名并确保带目标扩展名：去掉路径与文件系统非法字符、折叠空白；
 * 若原名已带「已知文件后缀」则替换为目标扩展名，否则直接补全扩展名。
 */
fun sanitizeCreatedFileName(rawName: String, ext: String, fallbackStem: String = "新建文件"): String {
    val cleaned = rawName.trim()
        .substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .trim('.')
        .take(80)
    val existingExt = fileExtOf(cleaned)
    val stem = if (existingExt.isNotBlank() && existingExt in ALL_KNOWN_FILE_EXTS) {
        cleaned.substringBeforeLast('.').trim().trim('.')
    } else {
        cleaned
    }.ifBlank { fallbackStem }
    return "$stem.$ext"
}

/** 创建出的文件是否为可编辑的 Office 文档（走既有 OOXML 解析与编辑链路）。 */
fun isOfficeCreateExt(ext: String): Boolean = ext in OFFICE_FILE_EXTS

/**
 * 从零生成 create_document 支持的非 Office 文件：
 * - 文本类（HTML/SVG/Markdown/JSON/YAML/XML/CSS/JS/TXT/源码…）：直接写 content 全文（JSON 会校验合法性，SVG 校验 <svg>）；
 * - 位图（PNG/JPG/WebP/GIF/BMP/HEIC）：content 传 data URL 或 base64，校验文件头后落盘；
 * - PDF：把文本内容排版为 A4 多页 PDF（内置 CJK 字体 STSong-Light / UniGB-UCS2-H，支持中英文）。
 * Office 类型仍交给 [OoxmlBuilder.build]。
 */
object DocumentFileBuilder {
    const val MAX_FILE_BYTES: Int = 20 * 1024 * 1024

    fun build(spec: CreatedFileSpec, args: org.json.JSONObject, fileName: String? = null): ByteArray {
        val bytes: ByteArray = when {
            isOfficeCreateExt(spec.ext) -> OoxmlBuilder.build(spec.kind, args, fileName)
            spec.ext in RASTER_IMAGE_EXTS -> buildRasterImage(spec.ext, args)
            spec.ext == "pdf" -> buildPdf(args, fileName)
            else -> buildText(spec.ext, args)
        }
        if (bytes.isEmpty()) throw IllegalArgumentException("生成的文件内容为空")
        if (bytes.size > MAX_FILE_BYTES) throw IllegalArgumentException("生成的文件超过 20MB 上限，请精简内容后重试")
        return bytes
    }

    private fun buildText(ext: String, args: org.json.JSONObject): ByteArray {
        val raw = extractContent(args, ext)
        if (raw.isBlank()) throw IllegalArgumentException("创建 .$ext 文件需要提供 content 全文（也兼容 text / blocks 字段）")
        if (ext == "json") {
            when (val r = formatJsonPretty(raw, maxChars = 1000)) {
                is JsonFormatResult.Error -> throw IllegalArgumentException("JSON 内容不合法：${r.message}")
                is JsonFormatResult.Ok -> Unit
            }
            val trimmed = raw.trim()
            val normalized = if (raw.endsWith("\n")) trimmed + "\n" else trimmed
            return normalized.toByteArray(StandardCharsets.UTF_8)
        }
        if (ext == "svg" && !raw.contains("<svg", ignoreCase = true)) {
            throw IllegalArgumentException("SVG 内容不合法：content 需包含 <svg ...> 根元素")
        }
        return raw.toByteArray(StandardCharsets.UTF_8)
    }

    /** 依次尝试 content / text / body / 对应类型字段；兼容模型把全文放进 blocks 字符串或 blocks 数组。 */
    internal fun extractContent(args: org.json.JSONObject, ext: String): String {
        fun fromValue(v: Any?, prettyJson: Boolean): String? = when (v) {
            is String -> v
            is org.json.JSONObject -> if (prettyJson) v.toString(2) else v.toString()
            is org.json.JSONArray -> if (prettyJson) v.toString(2) else v.toString()
            else -> null
        }
        val jsonKind = ext == "json" || ext == "geojson"
        val keys = listOf(
            "content", "text", "body", "source", "markdown", "html", "code",
            "json", "yaml", "xml", "css", "js", "data", "contentBase64", "dataUrl",
        )
        for (key in keys) {
            if (args.has(key) && !args.isNull(key)) {
                val s = fromValue(args.opt(key), jsonKind)
                if (!s.isNullOrBlank()) return s
            }
        }
        if (args.has("blocks") && !args.isNull("blocks")) {
            when (val blocks = args.opt("blocks")) {
                is String -> if (blocks.isNotBlank()) return blocks
                is org.json.JSONArray -> {
                    val joined = (0 until blocks.length()).joinToString("\n") { i ->
                        when (val b = blocks.opt(i)) {
                            is String -> b
                            is org.json.JSONObject -> listOf("text", "content", "title").firstNotNullOfOrNull { k ->
                                b.optString(k, "").takeIf { it.isNotBlank() }
                            } ?: ""
                            else -> ""
                        }
                    }.trim()
                    if (joined.isNotBlank()) return joined
                }
                else -> Unit
            }
        }
        return ""
    }

    private fun buildRasterImage(ext: String, args: org.json.JSONObject): ByteArray {
        val raw = listOf("contentBase64", "base64", "imageBase64", "dataUrl", "content", "data")
            .firstNotNullOfOrNull { k -> args.opt(k)?.let { if (it is String && it.isNotBlank()) it else null } as? String }
            ?.trim()
            .orEmpty()
        if (raw.isEmpty()) {
            throw IllegalArgumentException(
                "创建 .$ext 图片需要提供 content 或 contentBase64：data:image/${if (ext == "jpg") "jpeg" else ext};base64,..." +
                    "（AI 直接生成图片建议用 kind=svg 输出 SVG 矢量内容）",
            )
        }
        val payload = if (raw.startsWith("data:", ignoreCase = true)) {
            val comma = raw.indexOf(',')
            if (comma < 0 || !raw.substring(0, comma).contains("base64", ignoreCase = true)) {
                throw IllegalArgumentException("图片 data URL 需为 base64 编码（data:image/$ext;base64,...）")
            }
            raw.substring(comma + 1)
        } else raw
        val bytes = try {
            Base64.getMimeDecoder().decode(payload)
        } catch (t: Throwable) {
            throw IllegalArgumentException("图片 base64 内容无法解码：${t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName}")
        }
        if (bytes.isEmpty()) throw IllegalArgumentException("图片内容为空")
        if (!matchesImageMagic(ext, bytes)) {
            throw IllegalArgumentException("内容不是有效的 .$ext 图片数据（文件头校验失败）")
        }
        return bytes
    }

    private fun matchesImageMagic(ext: String, b: ByteArray): Boolean {
        fun startsWith(vararg sig: Int): Boolean {
            if (b.size < sig.size) return false
            return sig.indices.all { (b[it].toInt() and 0xFF) == sig[it] }
        }
        fun asciiAt(offset: Int, text: String): Boolean {
            if (b.size < offset + text.length) return false
            return text.indices.all { b[offset + it].toInt().toChar() == text[it] }
        }
        return when (ext) {
            "png" -> startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
            "jpg", "jpeg" -> startsWith(0xFF, 0xD8, 0xFF)
            "gif" -> asciiAt(0, "GIF87a") || asciiAt(0, "GIF89a")
            "bmp" -> asciiAt(0, "BM")
            "webp" -> asciiAt(0, "RIFF") && asciiAt(8, "WEBP")
            "heic", "heif" -> asciiAt(4, "ftyp")
            else -> true
        }
    }

    private fun buildPdf(args: org.json.JSONObject, fileName: String?): ByteArray {
        val body = extractContent(args, "pdf")
        if (body.isBlank()) throw IllegalArgumentException("创建 PDF 需要提供 content 文本（按换行分段）")
        val title = args.optString("title", "").trim()
            .ifBlank { fileName?.substringBeforeLast('.')?.trim().orEmpty() }
        return PdfTextWriter.build(title.ifBlank { "文档" }, body)
    }
}

/**
 * 零依赖「文本 → A4 多页 PDF」生成器：
 * 使用 PDF 预定义中文字体 STSong-Light + UniGB-UCS2-H 编码，UTF-16BE 十六进制写入文本，
 * 自动按页面宽度换行与分页，输出标准 PDF 1.4（xref / trailer 完整）。
 */
internal object PdfTextWriter {
    private const val PAGE_W = 595
    private const val PAGE_H = 842
    private const val MARGIN_X = 50
    private const val TOP_Y = 792
    private const val BOTTOM_Y = 64
    private const val FONT_SIZE = 12
    private const val LEADING = 16
    private const val MAX_UNITS = 41.0

    fun build(title: String, body: String): ByteArray {
        val rawLines = ArrayList<String>()
        wrapText(title, MAX_UNITS - 2.0).forEach { rawLines += it }
        rawLines += ""
        body.replace("\r\n", "\n").replace('\r', '\n').split('\n').forEach { line ->
            if (line.isEmpty()) rawLines += "" else wrapText(line, MAX_UNITS).forEach { rawLines += it }
        }
        while (rawLines.isNotEmpty() && rawLines.last().isEmpty()) rawLines.removeAt(rawLines.size - 1)
        if (rawLines.isEmpty()) rawLines += " "
        val linesPerPage = ((TOP_Y - BOTTOM_Y) / LEADING) + 1
        val pages = rawLines.chunked(linesPerPage)
        val outputs = pages.map { pageLines -> buildContentStream(pageLines) }
        val pageCount = pages.size
        val out = ByteArrayOutputStream()
        val offsets = HashMap<Int, Int>()
        fun write(text: String) = out.write(text.toByteArray(StandardCharsets.ISO_8859_1))
        write("%PDF-1.4\n")
        out.write(byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte()))
        write("\n")
        val totalObjects = 5 + pageCount * 2
        fun beginObj(num: Int) {
            offsets[num] = out.size()
            write("$num 0 obj\n")
        }
        fun endObj() = write("endobj\n")
        beginObj(1)
        write("<< /Type /Catalog /Pages 2 0 R >>\n")
        endObj()
        beginObj(2)
        val kids = (0 until pageCount).joinToString(" ") { "${6 + it * 2} 0 R" }
        write("<< /Type /Pages /Kids [$kids] /Count $pageCount >>\n")
        endObj()
        beginObj(3)
        write("<< /Type /Font /Subtype /Type0 /BaseFont /STSong-Light /Encoding /UniGB-UCS2-H /DescendantFonts [4 0 R] >>\n")
        endObj()
        beginObj(4)
        write("<< /Type /Font /Subtype /CIDFontType0 /BaseFont /STSong-Light /CIDSystemInfo << /Registry (Adobe) /Ordering (GB1) /Supplement 4 >> /FontDescriptor 5 0 R /DW 1000 >>\n")
        endObj()
        beginObj(5)
        write("<< /Type /FontDescriptor /FontName /STSong-Light /Flags 4 /FontBBox [-25 -254 1000 880] /ItalicAngle 0 /Ascent 880 /Descent -120 /CapHeight 880 /StemV 93 >>\n")
        endObj()
        outputs.forEachIndexed { idx, content ->
            val pageNum = 6 + idx * 2
            val contentNum = pageNum + 1
            beginObj(pageNum)
            write("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $PAGE_W $PAGE_H] /Resources << /Font << /F1 3 0 R >> >> /Contents $contentNum 0 R >>\n")
            endObj()
            beginObj(contentNum)
            write("<< /Length ${content.size} >>\nstream\n")
            out.write(content)
            write("\nendstream\n")
            endObj()
        }
        val xrefPos = out.size()
        write("xref\n0 $totalObjects\n")
        write("0000000000 65535 f \n")
        for (num in 1 until totalObjects) {
            val off = offsets[num] ?: 0
            write(String.format(Locale.US, "%010d 00000 n \n", off))
        }
        write("trailer\n<< /Size $totalObjects /Root 1 0 R >>\nstartxref\n$xrefPos\n%%EOF\n")
        return out.toByteArray()
    }

    private fun buildContentStream(lines: List<String>): ByteArray {
        val sb = StringBuilder()
        sb.append("BT\n/F1 ").append(FONT_SIZE).append(" Tf\n").append(LEADING).append(" TL\n")
        sb.append(MARGIN_X).append(' ').append(TOP_Y).append(" Td\n")
        lines.forEachIndexed { idx, line ->
            if (idx > 0) sb.append("T*\n")
            if (line.isNotEmpty()) {
                sb.append('<').append(toUtf16Hex(line)).append("> Tj\n")
            }
        }
        sb.append("ET\n")
        return sb.toString().toByteArray(StandardCharsets.ISO_8859_1)
    }

    private fun toUtf16Hex(text: String): String {
        val bytes = text.toByteArray(StandardCharsets.UTF_16BE)
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    private const val HEX = "0123456789ABCDEF"

    private fun charUnits(ch: Char): Double = when {
        ch.code < 0x80 -> 0.5
        ch.code in 0xFF61..0xFFDC -> 0.5 // 半角片假名
        else -> 1.0
    }

    /** 按视觉宽度换行（中文 1 单位、ASCII 0.5 单位），保留空行。 */
    internal fun wrapText(text: String, maxUnits: Double): List<String> {
        if (text.isEmpty()) return listOf("")
        val limit = maxUnits.coerceAtLeast(2.0)
        val result = ArrayList<String>()
        val line = StringBuilder()
        var units = 0.0
        for (ch in text) {
            val u = charUnits(ch)
            if (units + u > limit && line.isNotEmpty()) {
                result += line.toString().trimEnd()
                line.setLength(0)
                line.append("    ") // 自动换行续行缩进
                units = 2.0
            }
            line.append(ch)
            units += u
        }
        if (line.isNotEmpty()) result += line.toString().trimEnd()
        return result.ifEmpty { listOf("") }
    }
}
