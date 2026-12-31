package com.example.agentpad.data

import java.util.Locale

/** 常见文件扩展名集合（分类、命名清洗与 create_document 共用）。 */
val IMAGE_FILE_EXTS: Set<String> = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif")
val HTML_FILE_EXTS: Set<String> = setOf("html", "htm", "xhtml", "svg")
val JSON_FILE_EXTS: Set<String> = setOf("json", "geojson", "webmanifest")
val MARKDOWN_FILE_EXTS: Set<String> = setOf("md", "markdown", "mdown", "mkd")
val CODE_FILE_EXTS: Set<String> = setOf(
    "js", "mjs", "cjs", "jsx", "ts", "tsx", "vue", "svelte",
    "css", "scss", "sass", "less",
    "yaml", "yml", "xml", "xsd", "xsl", "xslt", "svgz", "plist",
    "kt", "kts", "java", "py", "go", "rs", "c", "h", "cpp", "hpp", "cc", "cs",
    "php", "rb", "sh", "bash", "zsh", "bat", "ps1", "sql", "toml", "gradle",
    "swift", "dart", "lua", "r", "dockerfile",
)
val TEXT_FILE_EXTS: Set<String> = setOf(
    "txt", "csv", "tsv", "jsonl", "ndjson", "log", "ini", "conf", "cfg", "properties", "env", "srt", "vtt",
)
val OFFICE_FILE_EXTS: Set<String> = setOf("docx", "xlsx", "pptx")
val LEGACY_OFFICE_EXTS: Set<String> = setOf("doc", "xls", "ppt")

/** 全部可识别的「文件扩展名」（用于判断一个文件名是否已带后缀、以及创建时替换后缀）。 */
val ALL_KNOWN_FILE_EXTS: Set<String> = IMAGE_FILE_EXTS + HTML_FILE_EXTS + JSON_FILE_EXTS +
    MARKDOWN_FILE_EXTS + CODE_FILE_EXTS + TEXT_FILE_EXTS + OFFICE_FILE_EXTS + LEGACY_OFFICE_EXTS + "pdf"

/** 从文件名取小写扩展名（不带点）；无有效后缀返回空串。 */
fun fileExtOf(name: String): String {
    val raw = name.substringAfterLast('/').substringAfterLast('\\')
    if (!raw.contains('.')) return ""
    val ext = raw.substringAfterLast('.').lowercase(Locale.US)
    return if (ext.length in 1..10 && ext.all { it.isLetterOrDigit() }) ext else ""
}

/** 按扩展名 + MIME 统一判定文件类型；FileStore 导入、附件预览与 create_document 共用。 */
fun classifyFileKindByExt(ext: String, mime: String = ""): FileKind {
    val e = ext.lowercase(Locale.US).removePrefix(".")
    val m = mime.lowercase(Locale.US)
    return when {
        e == "docx" || m.contains("wordprocessingml.document") -> FileKind.DOCX
        e == "xlsx" || m.contains("spreadsheetml.sheet") -> FileKind.XLSX
        e == "pptx" || m.contains("presentationml.presentation") -> FileKind.PPTX
        e == "pdf" || m == "application/pdf" -> FileKind.PDF
        // HTML / SVG 用 WebView 渲染；JSON 走格式化；Markdown 富文本渲染
        e in HTML_FILE_EXTS || m == "text/html" || m == "application/xhtml+xml" || m == "image/svg+xml" -> FileKind.HTML
        e in JSON_FILE_EXTS || m.contains("json") -> FileKind.JSON
        e in MARKDOWN_FILE_EXTS || m == "text/markdown" -> FileKind.MARKDOWN
        m.startsWith("image/") || e in IMAGE_FILE_EXTS -> FileKind.IMAGE
        e in CODE_FILE_EXTS || m.contains("javascript") || m.contains("xml") || m.contains("yaml") || m.contains("css") -> FileKind.CODE
        e in TEXT_FILE_EXTS || m.startsWith("text/") || m.contains("csv") -> FileKind.TEXT
        else -> FileKind.OTHER
    }
}

/** 扩展名 → MIME（用于导出 / 外部打开；未知返回 application/octet-stream）。 */
fun mimeForExt(ext: String): String = when (ext.lowercase(Locale.US)) {
    "html", "htm" -> "text/html"
    "xhtml" -> "application/xhtml+xml"
    "svg" -> "image/svg+xml"
    "json", "geojson", "webmanifest" -> "application/json"
    "md", "markdown", "mdown", "mkd" -> "text/markdown"
    "yaml", "yml" -> "application/yaml"
    "xml" -> "application/xml"
    "css" -> "text/css"
    "js", "mjs", "cjs" -> "text/javascript"
    "ts" -> "text/plain"
    "csv" -> "text/csv"
    "tsv" -> "text/tab-separated-values"
    "txt", "log", "ini", "conf", "cfg", "properties", "env", "py", "java", "kt", "kts", "c", "h", "cpp", "hpp", "go", "rs", "sh", "sql", "toml" -> "text/plain"
    "pdf" -> "application/pdf"
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "webp" -> "image/webp"
    "gif" -> "image/gif"
    "bmp" -> "image/bmp"
    "heic" -> "image/heic"
    "heif" -> "image/heif"
    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    else -> "application/octet-stream"
}
