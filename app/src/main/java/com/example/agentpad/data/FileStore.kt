package com.example.agentpad.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * 资料库文件存储：原始字节存为 files/attachments/{id}.bin，提取出的纯文本存为 {id}.txt。
 * 文本、Word/PPT/Excel（OOXML 零依赖解析）与 PDF（PDFBox-Android，Apache-2.0）会提取正文；
 * 图片以 data URL 形式随支持视觉的模型发送；其他二进制只保存原件与文件名。
 */
class FileStore(private val context: Context) {
    private val dir: File = File(context.filesDir, "attachments").apply { mkdirs() }

    private data class Extract(val text: String = "", val note: String = "")

    private fun binFile(id: String) = File(dir, "$id.bin")
    private fun textFile(id: String) = File(dir, "$id.txt")

    fun readText(id: String, limit: Int = MAX_TEXT_CHARS): String {
        val f = textFile(id)
        if (!f.exists()) return ""
        return runCatching { f.readText().take(limit) }.getOrDefault("")
    }

    private fun readTextLength(id: String): Int =
        runCatching { textFile(id).let { if (it.exists()) it.length().coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else 0 } }.getOrDefault(0)

    fun hasFile(id: String): Boolean = binFile(id).exists()

    /** 原件文件（附件二进制）；不存在返回 null。用于图片解码等只读预览。 */
    fun rawFileOf(id: String): File? = binFile(id).takeIf { it.exists() }

    /**
     * 读取原件字节用于右侧栏预览：最多读 [maxBytes] 字节，超出部分不读并返回 truncated=true；
     * 文件不存在或读取失败返回 null。
     */
    fun readRawForPreview(id: String, maxBytes: Int = PREVIEW_MAX_BYTES): Pair<ByteArray, Boolean>? {
        val f = binFile(id)
        if (!f.exists()) return null
        return readRawFileForPreview(f, maxBytes)
    }

    /**
     * 把原件复制到 cache/preview/<id前缀_安全文件名>，带真实扩展名，供 WebView / PdfRenderer /
     * FileProvider 外部应用打开；原件不存在或复制失败返回 null。
     */
    fun copyToPreviewCache(ref: AttachmentRef): File? = copyFileToPreviewCache(binFile(ref.id), ref.id, ref.name)

    /** 通用：读取任意文件的前 [maxBytes] 字节用于预览；超出时 truncated=true。 */
    fun readRawFileForPreview(file: File, maxBytes: Int = PREVIEW_MAX_BYTES): Pair<ByteArray, Boolean>? {
        if (!file.exists()) return null
        return runCatching {
            file.inputStream().use { ins ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                var total = 0
                var truncated = false
                while (true) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    val room = maxBytes - total
                    if (room <= 0) {
                        truncated = true
                        break
                    }
                    val take = minOf(n, room)
                    out.write(buf, 0, take)
                    total += take
                    if (take < n) {
                        truncated = true
                        break
                    }
                }
                out.toByteArray() to truncated
            }
        }.getOrNull()
    }

    /** 通用：把带真实扩展名的源文件复制到预览缓存（供 FileProvider / PdfRenderer / WebView 使用）。 */
    fun copyFileToPreviewCache(src: File, idPrefix: String, displayName: String): File? {
        if (!src.exists()) return null
        return runCatching {
            val dir = File(context.cacheDir, "preview").apply { mkdirs() }
            val safe = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.').ifBlank { "file" }
            val dst = File(dir, "${idPrefix.take(8)}_$safe")
            if (!dst.exists() || dst.length() != src.length()) src.copyTo(dst, overwrite = true)
            dst
        }.getOrNull()
    }

    fun delete(id: String) {
        runCatching { binFile(id).delete() }
        runCatching { textFile(id).delete() }
    }

    /** 读取图片为 data URL；文件不存在或过大时返回 null。 */
    fun readDataUrl(ref: AttachmentRef): String? {
        if (ref.kind != FileKind.IMAGE) return null
        val f = binFile(ref.id)
        if (!f.exists()) return null
        return runCatching {
            val bytes = f.readBytes()
            val mime = ref.mime.ifBlank { "image/png" }
            "data:$mime;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
        }.getOrNull()
    }

    suspend fun import(uri: Uri): AttachmentRef = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var name = "未命名文件"
        var declaredSize = 0L
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (ni >= 0) c.getString(ni)?.takeIf { it.isNotBlank() }?.let { name = it }
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (si >= 0 && !c.isNull(si)) declaredSize = c.getLong(si)
                }
            }
        }
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("无法读取所选文件")
        if (bytes.isEmpty()) throw IOException("文件为空")
        if (bytes.size > MAX_FILE_BYTES) throw IOException("文件超过 20MB 上限（当前 ${formatBytes(bytes.size.toLong())}）")
        val mime = runCatching { resolver.getType(uri) }.getOrNull().orEmpty()
        val ext = name.substringAfterLast('.', "").lowercase()
        val kind = kindOf(ext, mime)
        val extracted = when (kind) {
            FileKind.HTML, FileKind.JSON, FileKind.MARKDOWN, FileKind.CODE, FileKind.TEXT -> {
                val decoded = decodeText(bytes)
                Extract(decoded, if (decoded.isBlank()) "文件为空或无法按 UTF-8 解码" else "")
            }
            FileKind.DOCX -> extractDocx(bytes)
            FileKind.XLSX -> extractXlsx(bytes)
            FileKind.PPTX -> extractPptx(bytes)
            FileKind.PDF -> extractPdf(bytes)
            FileKind.IMAGE -> Extract("", "")
            FileKind.OTHER -> Extract("", unsupportedNote(ext))
        }
        val id = UUID.randomUUID().toString()
        binFile(id).writeBytes(bytes)
        val text = extracted.text.trim()
        if (text.isNotEmpty()) {
            textFile(id).writeText(text.take(MAX_TEXT_CHARS))
        }
        AttachmentRef(
            id = id,
            name = name,
            mime = mime,
            size = if (declaredSize > 0) declaredSize else bytes.size.toLong(),
            kind = kind,
            chars = text.length,
            truncated = text.length > MAX_TEXT_CHARS,
            note = extracted.note,
        )
    }

    /** 保存应用内截图（PNG）并返回图片附件引用，供「截图提问」直接附加到输入框。 */
    suspend fun importBitmap(bitmap: Bitmap, name: String): AttachmentRef = withContext(Dispatchers.IO) {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 95, baos)
        val bytes = baos.toByteArray()
        if (bytes.isEmpty()) throw IOException("截图编码失败")
        val id = UUID.randomUUID().toString()
        binFile(id).writeBytes(bytes)
        AttachmentRef(
            id = id,
            name = name,
            mime = "image/png",
            size = bytes.size.toLong(),
            kind = FileKind.IMAGE,
            chars = 0,
            note = "",
        )
    }

    private fun kindOf(ext: String, mime: String): FileKind = classifyFileKindByExt(ext, mime)

    private fun unsupportedNote(ext: String): String = when (ext) {
        "doc", "xls", "ppt" -> "旧版 Office 二进制格式暂不支持，请另存为 .${ext}x 后再上传"
        "zip", "rar", "7z", "apk", "exe", "mp3", "mp4", "wav", "mov" -> "该格式暂不支持文本提取，仅保存原件并随消息发送文件名"
        else -> "该格式暂不支持文本提取，仅保存原件并随消息发送文件名"
    }

    private fun decodeText(bytes: ByteArray): String {
        val raw = String(bytes, Charsets.UTF_8)
        return if (raw.startsWith("\uFEFF")) raw.substring(1) else raw
    }

    // ---------- OOXML（Zip + 正则，无第三方依赖） ----------

    private fun readZipEntries(
        bytes: ByteArray,
        wanted: (String) -> Boolean,
        maxEntryBytes: Int = 12_000_000,
    ): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && wanted(entry.name)) {
                    val buf = ByteArrayOutputStream()
                    val tmp = ByteArray(16 * 1024)
                    var total = 0
                    while (total < maxEntryBytes) {
                        val n = zis.read(tmp)
                        if (n <= 0) break
                        val take = minOf(n, maxEntryBytes - total)
                        buf.write(tmp, 0, take)
                        total += take
                    }
                    out[entry.name] = buf.toString("UTF-8")
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return out
    }

    private fun extractDocx(bytes: ByteArray): Extract {
        val xml = runCatching {
            readZipEntries(bytes, { it == "word/document.xml" })["word/document.xml"]
        }.getOrNull() ?: return Extract("", "Word 正文解析失败（文件可能损坏或已加密）")
        val para = Regex("<w:p(?:\\s[^>]*)?>(.*?)</w:p>", RegexOption.DOT_MATCHES_ALL)
        val text = Regex("<w:t(?:\\s[^>]*)?>(.*?)</w:t>", RegexOption.DOT_MATCHES_ALL)
        val tab = Regex("<w:tab\\s*/>")
        val br = Regex("<w:br\\s*/>")
        val body = para.findAll(xml).map { m ->
            val inner = m.groupValues[1].replace(tab, "\t").replace(br, "\n")
            text.findAll(inner).joinToString("") { xmlUnescape(it.groupValues[1]) }.trim()
        }.filter { it.isNotBlank() }.joinToString("\n")
        return Extract(body, if (body.isBlank()) "未从 Word 文档中提取到正文文本" else "")
    }

    private fun extractPptx(bytes: ByteArray): Extract {
        val entries = runCatching {
            readZipEntries(bytes, { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") })
        }.getOrNull().orEmpty()
        if (entries.isEmpty()) return Extract("", "PPT 幻灯片解析失败（文件可能损坏或已加密）")
        val para = Regex("<a:p(?:\\s[^>]*)?>(.*?)</a:p>", RegexOption.DOT_MATCHES_ALL)
        val text = Regex("<a:t(?:\\s[^>]*)?>(.*?)</a:t>", RegexOption.DOT_MATCHES_ALL)
        val slideNo = Regex("slide(\\d+)")
        val body = entries.entries.sortedBy { slideNo.find(it.key)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
            .flatMap { (_, xml) ->
                para.findAll(xml).map { m ->
                    text.findAll(m.groupValues[1]).joinToString("") { xmlUnescape(it.groupValues[1]) }.trim()
                }.filter { it.isNotBlank() }
            }.joinToString("\n")
        return Extract(body, if (body.isBlank()) "未从幻灯片中提取到文本（可能只有图片）" else "")
    }

    private fun extractXlsx(bytes: ByteArray): Extract {
        val entries = runCatching {
            readZipEntries(
                bytes,
                { it == "xl/sharedStrings.xml" || (it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml")) },
            )
        }.getOrNull().orEmpty()
        if (entries.isEmpty()) return Extract("", "Excel 解析失败（文件可能损坏或已加密）")
        val shared = entries["xl/sharedStrings.xml"]?.let { xml ->
            Regex("<si(?:\\s[^>]*)?>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(xml).map { si ->
                Regex("<t(?:\\s[^>]*)?>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(si.groupValues[1]).joinToString("") { xmlUnescape(it.groupValues[1]) }
            }.toList()
        }.orEmpty()
        val sheets = entries.filterKeys { it.startsWith("xl/worksheets/") }.toSortedMap()
        val rowRe = Regex("<row(?:\\s[^>]*)?>(.*?)</row>", RegexOption.DOT_MATCHES_ALL)
        val cellRe = Regex("<c([^>]*)>(.*?)</c>", RegexOption.DOT_MATCHES_ALL)
        val vRe = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL)
        val tRe = Regex("<t(?:\\s[^>]*)?>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)
        val body = sheets.values.joinToString("\n") { xml ->
            rowRe.findAll(xml).joinToString("\n") { rm ->
                cellRe.findAll(rm.groupValues[1]).joinToString("\t") { cm ->
                    val attrs = cm.groupValues[1]
                    val cellBody = cm.groupValues[2]
                    val raw = vRe.find(cellBody)?.groupValues?.get(1) ?: ""
                    when {
                        attrs.contains("t=\"s\"") -> raw.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
                        attrs.contains("t=\"inlineStr\"") -> tRe.findAll(cellBody).joinToString("") { xmlUnescape(it.groupValues[1]) }
                        else -> xmlUnescape(raw)
                    }.replace('\n', ' ').replace('\t', ' ')
                }.trimEnd('\t')
            }
        }.trim()
        return Extract(body, if (body.isBlank()) "未从表格中提取到数据（可能只有图片或图表）" else "")
    }

    // ---------- PDF（PDFBox-Android） ----------

    private fun extractPdf(bytes: ByteArray): Extract {
        return try {
            PDFBoxResourceLoader.init(context.applicationContext)
            PDDocument.load(bytes).use { doc ->
                val body = PDFTextStripper().getText(doc).trim()
                Extract(body, if (body.isBlank()) "PDF 未提取到文字（可能为扫描件，需后续接 OCR）" else "")
            }
        } catch (t: Throwable) {
            Extract("", "PDF 解析失败（${t.javaClass.simpleName}），已保留原件")
        }
    }

    private fun xmlUnescape(raw: String): String {
        var s = raw.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'")
        s = NUM_ENTITY.replace(s) { m ->
            val hex = m.groupValues[1] == "x"
            val code = if (hex) m.groupValues[2].toIntOrNull(16) else m.groupValues[2].toIntOrNull()
            if (code != null && code in 1..0x10FFFF) String(Character.toChars(code)) else m.value
        }
        return s.replace("&amp;", "&")
    }

    companion object {
        const val MAX_FILE_BYTES: Long = 20L * 1024 * 1024
        const val MAX_TEXT_CHARS: Int = 120_000
        private val NUM_ENTITY = Regex("&#(x?)([0-9a-fA-F]+);")
    }
}
