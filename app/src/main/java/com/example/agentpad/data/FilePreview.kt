package com.example.agentpad.data

import java.util.Locale

/** 右侧栏预览时使用的渲染模式（与实际文件类型/扩展名解耦，旧资料库记录也能正确预览）。 */
enum class FilePreviewMode { HTML, JSON, MARKDOWN, TEXT, IMAGE, PDF, UNSUPPORTED }

/** 右侧栏文件预览标签页状态：tabs 为已打开预览的文件（资料库 / 附件引用），activeId 为当前前台标签。 */
data class FilePreviewState(
    val tabs: List<AttachmentRef> = emptyList(),
    val activeId: String? = null,
) {
    val active: AttachmentRef?
        get() = tabs.firstOrNull { it.id == activeId }
}

/** 打开或激活一份预览：同一文件重复打开只更新元数据并置前，不产生重复标签。 */
fun FilePreviewState.withOpenedTab(ref: AttachmentRef): FilePreviewState {
    val nextTabs = if (tabs.any { it.id == ref.id }) {
        tabs.map { if (it.id == ref.id) ref else it }
    } else {
        tabs + ref
    }
    return copy(tabs = nextTabs, activeId = ref.id)
}

/** 选中已有预览标签；标签不存在时状态原样返回（用 === 可判断是否命中）。 */
fun FilePreviewState.withSelectedTab(id: String): FilePreviewState =
    if (tabs.none { it.id == id }) this else copy(activeId = id)

/**
 * 关闭一个预览标签：关闭的是当前标签时切到左侧相邻标签，没有左侧则切到剩余首个，全部关闭后 activeId=null
 * （右侧栏此时自动回退到文档视图或空状态）；关闭非当前标签不影响当前前台。
 */
fun FilePreviewState.withClosedTab(id: String): FilePreviewState {
    val idx = tabs.indexOfFirst { it.id == id }
    if (idx < 0) return this
    val remaining = tabs.filterNot { it.id == id }
    val nextActive = if (activeId == id) {
        remaining.getOrNull((idx - 1).coerceAtLeast(0))?.id ?: remaining.firstOrNull()?.id
    } else {
        activeId
    }
    return copy(tabs = remaining, activeId = nextActive)
}

/** 预览读取上限：原件最多读取前 6MB；文本类展示最多 16 万字；JSON 美化结果最多 15 万字。 */
const val PREVIEW_MAX_BYTES: Int = 6 * 1024 * 1024
const val PREVIEW_MAX_TEXT_CHARS: Int = 160_000
const val PREVIEW_MAX_JSON_CHARS: Int = 150_000

/** 预览文本读取结果。 */
sealed interface PreviewTextResult {
    data class Ok(val text: String, val truncated: Boolean) : PreviewTextResult
    data class Failure(val message: String) : PreviewTextResult
}

/** 按字符数上限截断文本，避免截断代理对导致乱码。 */
data class CappedText(val text: String, val truncated: Boolean)

fun capPreviewChars(text: String, maxChars: Int = PREVIEW_MAX_TEXT_CHARS): CappedText {
    if (maxChars <= 0) return CappedText("", text.isNotEmpty())
    if (text.length <= maxChars) return CappedText(text, false)
    var end = maxChars
    if (end > 0 && Character.isHighSurrogate(text[end - 1])) end--
    return CappedText(text.substring(0, end), true)
}

/**
 * 根据文件类型 / 扩展名 / MIME 决定右侧栏的预览方式：
 * - HTML（含 .htm/.xhtml/.svg）→ WebView 离线渲染，可播放 CSS/JS 动效；
 * - JSON → 格式化着色查看；
 * - Markdown → 富文本渲染；
 * - 文本 / 代码（yaml、xml、css、js、py…）→ 等宽只读文本；
 * - 图片 → 位图查看；PDF → 页面渲染预览；
 * - Office 文档走既有可编辑文档标签，其他二进制返回 UNSUPPORTED（仅支持外部应用打开）。
 */
fun previewModeOf(name: String, kind: FileKind, mime: String = ""): FilePreviewMode {
    val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
    val m = mime.lowercase(Locale.US)
    return when (kind) {
        FileKind.HTML -> FilePreviewMode.HTML
        FileKind.JSON -> FilePreviewMode.JSON
        FileKind.MARKDOWN -> FilePreviewMode.MARKDOWN
        FileKind.IMAGE -> FilePreviewMode.IMAGE
        FileKind.PDF -> FilePreviewMode.PDF
        FileKind.DOCX, FileKind.XLSX, FileKind.PPTX -> FilePreviewMode.UNSUPPORTED
        // 代码类里 HTML/SVG 仍然按网页渲染，其余按等宽文本查看
        FileKind.CODE -> if (ext in HTML_LIKE_EXTS) FilePreviewMode.HTML else FilePreviewMode.TEXT
        // 兼容旧版把 html/json/md 存成 TEXT 的记录：按扩展名再细分
        FileKind.TEXT -> when (ext) {
            in HTML_LIKE_EXTS -> FilePreviewMode.HTML
            "json", "geojson", "webmanifest" -> FilePreviewMode.JSON
            "md", "markdown", "mdown", "mkd" -> FilePreviewMode.MARKDOWN
            "png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif" -> FilePreviewMode.IMAGE
            else -> FilePreviewMode.TEXT
        }
        FileKind.OTHER -> when {
            m.startsWith("image/") -> FilePreviewMode.IMAGE
            m == "application/pdf" -> FilePreviewMode.PDF
            ext in HTML_LIKE_EXTS -> FilePreviewMode.HTML
            ext == "json" -> FilePreviewMode.JSON
            ext == "md" || ext == "markdown" -> FilePreviewMode.MARKDOWN
            else -> FilePreviewMode.UNSUPPORTED
        }
    }
}

private val HTML_LIKE_EXTS = setOf("html", "htm", "xhtml", "svg")

/** 供 FileProvider / 系统「用其他应用打开」使用的 MIME 推断（优先扩展名，再退回附件记录的 MIME）。 */
fun previewMimeOf(ref: AttachmentRef): String {
    val ext = ref.name.substringAfterLast('.', "").lowercase(Locale.US)
    val byExt = when (ext) {
        "html", "htm" -> "text/html"
        "xhtml" -> "application/xhtml+xml"
        "svg" -> "image/svg+xml"
        "json", "geojson", "webmanifest" -> "application/json"
        "md", "markdown", "mdown", "mkd" -> "text/markdown"
        "yaml", "yml" -> "application/yaml"
        "xml" -> "application/xml"
        "css" -> "text/css"
        "js", "mjs", "cjs" -> "text/javascript"
        "csv" -> "text/csv"
        "tsv" -> "text/tab-separated-values"
        "txt", "log", "ini", "conf", "properties" -> "text/plain"
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        "heic" -> "image/heic"
        "heif" -> "image/heif"
        else -> null
    }
    return byExt ?: ref.mime.takeIf { it.isNotBlank() } ?: "application/octet-stream"
}

/** JSON 美化结果：Ok 为格式化后的文本（可能按上限截断），Error 为不合法 JSON 的位置提示。 */
sealed interface JsonFormatResult {
    data class Ok(val text: String, val truncated: Boolean) : JsonFormatResult
    data class Error(val message: String) : JsonFormatResult
}

private val JSON_NUMBER = Regex("""^-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?$""")

/**
 * 将 JSON 文本格式化为带缩进的可读形式（2 空格缩进），保留原始数字 / 字符串写法不做类型转换。
 * 不合法时返回 [JsonFormatResult.Error] 并指出出错位置，调用方可回退展示原文。
 */
fun formatJsonPretty(raw: String, maxChars: Int = PREVIEW_MAX_JSON_CHARS, indentUnit: String = "  "): JsonFormatResult {
    val src = raw.trim()
    if (src.isEmpty()) return JsonFormatResult.Error("内容为空，没有可格式化的 JSON")
    // 先按标准 JSON 语法整体校验（缺值、缺冒号、多余字符等），再自行扫描输出以保留数字/字符串原文写法
    try {
        val tokener = org.json.JSONTokener(src)
        tokener.nextValue()
        if (tokener.nextClean() != '\u0000') return JsonFormatResult.Error("顶层 JSON 值之后存在多余内容")
    } catch (t: Throwable) {
        return JsonFormatResult.Error("不是合法的 JSON：${t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName}")
    }
    val out = StringBuilder()
    val stack = ArrayDeque<Char>()
    var inString = false
    var escaped = false
    var i = 0
    fun newlineIndent(depth: Int): String = "\n" + indentUnit.repeat(depth)
    while (i < src.length) {
        val c = src[i]
        if (inString) {
            out.append(c)
            when {
                escaped -> escaped = false
                c == '\\' -> escaped = true
                c == '"' -> inString = false
            }
            i++
            continue
        }
        when (c) {
            ' ', '\t', '\r', '\n' -> i++
            '"' -> {
                inString = true
                out.append(c)
                i++
            }
            '{', '[' -> {
                stack.addLast(c)
                out.append(c)
                out.append(newlineIndent(stack.size))
                i++
            }
            '}', ']' -> {
                val expectedOpen = if (c == '}') '{' else '['
                if (stack.isEmpty() || stack.last() != expectedOpen) {
                    return JsonFormatResult.Error("第 ${lineCol(src, i)} 处括号不匹配：意外的 '$c'")
                }
                // 空对象/空数组：开括号后刚写入的换行缩进直接撤回，闭合为 {} / []
                val openingPad = newlineIndent(stack.size)
                stack.removeLast()
                if (out.endsWith(openingPad)) {
                    out.setLength(out.length - openingPad.length)
                } else {
                    out.append(newlineIndent(stack.size))
                }
                out.append(c)
                i++
            }
            ',' -> {
                if (stack.isEmpty()) return JsonFormatResult.Error("第 ${lineCol(src, i)} 处出现多余的逗号")
                var k = i + 1
                while (k < src.length && src[k].isWhitespace()) k++
                if (k >= src.length || src[k] == '}' || src[k] == ']') {
                    return JsonFormatResult.Error("第 ${lineCol(src, i)} 处存在多余的逗号")
                }
                out.append(',')
                out.append(newlineIndent(stack.size))
                i++
            }
            ':' -> {
                out.append(": ")
                i++
            }
            else -> {
                var j = i
                while (j < src.length && src[j] !in " \t\r\n{}[],:\"") j++
                val token = src.substring(i, j)
                val valid = token == "true" || token == "false" || token == "null" || JSON_NUMBER.matches(token)
                if (!valid) return JsonFormatResult.Error("第 ${lineCol(src, i)} 处不是合法的 JSON 值：$token")
                out.append(token)
                i = j
            }
        }
    }
    if (inString) return JsonFormatResult.Error("字符串缺少结束的双引号")
    if (stack.isNotEmpty()) {
        return JsonFormatResult.Error("JSON 括号未闭合（缺少 ${stack.size} 个结束括号）")
    }
    var text = out.toString()
    var truncated = false
    if (text.length > maxChars) {
        text = capPreviewChars(text, maxChars).text
        truncated = true
    }
    return JsonFormatResult.Ok(text, truncated)
}

private fun lineCol(src: String, index: Int): String {
    var line = 1
    var col = 1
    for (k in 0 until index.coerceAtMost(src.length)) {
        if (src[k] == '\n') {
            line++
            col = 1
        } else {
            col++
        }
    }
    return "第 ${line} 行第 ${col} 列"
}
