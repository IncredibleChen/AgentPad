package com.example.agentpad.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.agentpad.AppViewModel
import com.example.agentpad.data.AttachmentRef
import com.example.agentpad.data.FileKind
import com.example.agentpad.data.FilePreviewMode
import com.example.agentpad.data.office.DocumentEntity
import com.example.agentpad.data.JsonFormatResult
import com.example.agentpad.data.PREVIEW_MAX_TEXT_CHARS
import com.example.agentpad.data.PreviewTextResult
import com.example.agentpad.data.capPreviewChars
import com.example.agentpad.data.formatBytes
import com.example.agentpad.data.formatJsonPretty
import com.example.agentpad.data.previewModeOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 每个预览标签读取到该文件后的可用数据（由引擎结果转换，方便 rememberPreviewText 统一管理加载 / 失败 / 可用 / 待渲染）。 */
private sealed interface PreviewData {
    data object Loading : PreviewData
    data class Ready(val text: String, val bytesTruncated: Boolean) : PreviewData
    data class Failed(val message: String) : PreviewData
}

private sealed interface BitmapData {
    data object Loading : BitmapData
    data class Ready(val bitmap: ImageBitmap, val extra: String = "") : BitmapData
    data class Failed(val message: String) : BitmapData
}

private sealed interface PdfData {
    data object Loading : PdfData
    data class Ready(val pages: List<ImageBitmap>, val totalPages: Int) : PdfData
    data class Failed(val message: String) : PdfData
}

/** 应用内预览最多渲染的 PDF 页数（避免一次解码过多位图占用内存）。 */
private const val MAX_PDF_PREVIEW_PAGES = 3
private const val MAX_IMAGE_DIM = 2400
private const val PDF_RENDER_WIDTH_PX = 1000

/** 预览内容来源抽象：资料库附件（FileStore）与工作区新建文件（DocumentEntity）共用同一套渲染组件。 */
internal data class PreviewSource(
    val id: String,
    val name: String,
    val kind: FileKind,
    val mime: String,
    val sizeBytes: Long,
    val loadText: suspend (Boolean) -> PreviewTextResult,
    val imageFile: () -> File?,
    val prepareFile: suspend () -> File?,
    val openExternal: () -> Unit,
)

/** 资料库 / 输入区附件文件的预览面板（带标签、刷新与外部打开）。 */
@Composable
fun FilePreviewPane(vm: AppViewModel, tab: AttachmentRef, modifier: Modifier = Modifier, onClose: (() -> Unit)? = null) {
    val source = remember(tab.id, tab.name, tab.kind, tab.mime, tab.size) {
        PreviewSource(
            id = tab.id,
            name = tab.name,
            kind = tab.kind,
            mime = tab.mime,
            sizeBytes = tab.size,
            loadText = { reload -> vm.loadFilePreviewText(tab, reload) },
            imageFile = { vm.previewImageFile(tab) },
            prepareFile = { vm.preparePreviewFile(tab) },
            openExternal = { vm.openFileExternally(tab) },
        )
    }
    FilePreviewPaneInternal(source, modifier, onClose)
}

/** 右侧栏「文档」标签内新建的常见文件（HTML/JSON/Markdown/代码/图片/PDF）预览面板。 */
@Composable
fun DocumentFilePreviewPane(vm: AppViewModel, doc: DocumentEntity, modifier: Modifier = Modifier, onClose: (() -> Unit)? = null) {
    val source = remember(doc.id, doc.rev, doc.name, doc.kind, doc.mime, doc.sizeBytes) {
        PreviewSource(
            id = "${doc.id}:${doc.rev}",
            name = doc.name,
            kind = doc.kind,
            mime = doc.mime,
            sizeBytes = doc.sizeBytes,
            loadText = { reload -> vm.loadDocumentPreviewText(doc, reload) },
            imageFile = { vm.previewDocumentImageFile(doc) },
            prepareFile = { vm.prepareDocumentPreviewFile(doc) },
            openExternal = { vm.openDocumentExternally(doc) },
        )
    }
    FilePreviewPaneInternal(source, modifier, onClose)
}

@Composable
private fun FilePreviewPaneInternal(source: PreviewSource, modifier: Modifier, onClose: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val mode = remember(source.id, source.name, source.kind, source.mime) { previewModeOf(source.name, source.kind, source.mime) }
    var reloadToken by remember(source.id) { mutableStateOf(0) }
    Column(modifier.fillMaxHeight()) {
        PreviewHeader(
            source = source,
            mode = mode,
            onReload = { reloadToken += 1 },
            onOpenExternal = source.openExternal,
            onClose = onClose,
        )
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(cs.surfaceVariant.copy(alpha = 0.35f)),
        ) {
            when (mode) {
                FilePreviewMode.HTML -> HtmlPreview(source, reloadToken)
                FilePreviewMode.JSON -> JsonPreview(source, reloadToken)
                FilePreviewMode.MARKDOWN -> MarkdownPreview(source, reloadToken)
                FilePreviewMode.TEXT -> RawTextPreview(source, reloadToken)
                FilePreviewMode.IMAGE -> ImagePreview(source, reloadToken)
                FilePreviewMode.PDF -> PdfPreview(source, reloadToken)
                FilePreviewMode.UNSUPPORTED -> UnsupportedPreview(source)
            }
        }
    }
}

@Composable
private fun PreviewHeader(
    source: PreviewSource,
    mode: FilePreviewMode,
    onReload: () -> Unit,
    onOpenExternal: () -> Unit,
    onClose: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(fileKindIcon(source.kind), contentDescription = null, tint = cs.secondary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(
                source.name,
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${source.kind.label} · ${formatBytes(source.sizeBytes)} · ${previewModeLabel(mode)}",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (mode != FilePreviewMode.UNSUPPORTED) {
            PreviewHeaderButton("刷新", AppIcons.Refresh, onClick = onReload)
            Spacer(Modifier.width(2.dp))
        }
        PreviewHeaderButton("外部打开", AppIcons.Folder, onClick = onOpenExternal)
        if (onClose != null) {
            Spacer(Modifier.width(2.dp))
            Box(
                Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Close, contentDescription = "关闭侧栏", tint = cs.onSurfaceVariant, modifier = Modifier.size(15.dp))
            }
        }
    }
}

@Composable
private fun PreviewHeaderButton(text: String, icon: ImageVector, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = cs.secondary, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(3.dp))
        Text(text, style = MaterialTheme.typography.labelSmall, color = cs.secondary)
    }
}

private fun previewModeLabel(mode: FilePreviewMode): String = when (mode) {
    FilePreviewMode.HTML -> "网页渲染"
    FilePreviewMode.JSON -> "JSON 格式化"
    FilePreviewMode.MARKDOWN -> "Markdown 渲染"
    FilePreviewMode.TEXT -> "文本 / 代码预览"
    FilePreviewMode.IMAGE -> "图片预览"
    FilePreviewMode.PDF -> "PDF 页面预览"
    FilePreviewMode.UNSUPPORTED -> "仅支持外部打开"
}

/** 文本类预览统一加载入口：IO 线程读原件 + UTF-8 解码（ViewModel 侧带 LRU 缓存）。 */
@Composable
private fun previewDataState(source: PreviewSource, reloadToken: Int): PreviewData {
    var state by remember(source.id) { mutableStateOf<PreviewData>(PreviewData.Loading) }
    LaunchedEffect(source.id, reloadToken) {
        state = PreviewData.Loading
        state = when (val r = source.loadText(reloadToken > 0)) {
            is PreviewTextResult.Ok -> PreviewData.Ready(r.text, r.truncated)
            is PreviewTextResult.Failure -> PreviewData.Failed(r.message)
        }
    }
    return state
}

// ---------------- HTML：WebView 离线渲染（可播放 CSS / JS） ----------------

@Composable
private fun HtmlPreview(source: PreviewSource, reloadToken: Int) {
    when (val s = previewDataState(source, reloadToken)) {
        PreviewData.Loading -> PreviewLoading("正在准备网页渲染…")
        is PreviewData.Failed -> PreviewMessage(s.message)
        is PreviewData.Ready -> Column(Modifier.fillMaxSize()) {
            if (s.bytesTruncated) {
                PreviewBanner("文件超过 ${formatBytes(com.example.agentpad.data.PREVIEW_MAX_BYTES.toLong())}，仅渲染前段内容；完整内容请用其他应用打开")
                Spacer(Modifier.height(6.dp))
            }
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White),
            ) {
                key(source.id, reloadToken) {
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowFileAccess = true
                                settings.allowContentAccess = true
                                settings.mediaPlaybackRequiresUserGesture = false
                                settings.builtInZoomControls = true
                                settings.displayZoomControls = false
                                setBackgroundColor(AndroidColor.WHITE)
                                webViewClient = WebViewClient()
                            }
                        },
                        update = { web ->
                            val renderKey = "${source.id}:$reloadToken"
                            if (web.tag != renderKey) {
                                web.tag = renderKey
                                // SVG 按矢量图文档加载，其余按 HTML；baseUrl 传 null：纯离线渲染，不依赖本机路径
                                val mime = if (source.name.lowercase().endsWith(".svg")) "image/svg+xml" else "text/html"
                                web.loadDataWithBaseURL(null, s.text, mime, "UTF-8", null)
                            }
                        },
                        onRelease = { web ->
                            runCatching {
                                web.stopLoading()
                                web.loadUrl("about:blank")
                                web.destroy()
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

// ---------------- JSON：格式化 + 语法着色 ----------------

@Composable
private fun JsonPreview(source: PreviewSource, reloadToken: Int) {
    val cs = MaterialTheme.colorScheme
    when (val s = previewDataState(source, reloadToken)) {
        PreviewData.Loading -> PreviewLoading("正在读取并格式化 JSON…")
        is PreviewData.Failed -> PreviewMessage(s.message)
        is PreviewData.Ready -> {
            // 大 JSON 的格式化放到 Default 线程执行，避免切到 JSON 标签时阻塞主线程掉帧
            val formatted by produceState<JsonFormatResult?>(initialValue = null, s.text) {
                value = withContext(Dispatchers.Default) { formatJsonPretty(s.text) }
            }
            val result = formatted
            if (result == null) {
                PreviewLoading("正在格式化 JSON…")
            } else {
                when (result) {
                    is JsonFormatResult.Error -> Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp),
                    ) {
                        Text("JSON 解析失败：${result.message}", style = MaterialTheme.typography.labelSmall, color = cs.error)
                        Spacer(Modifier.height(4.dp))
                        Text("以下为原始内容（可能不是严格 JSON，或文件被截断）：", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        RawMonospaceBlock(s.text, Modifier.fillMaxWidth())
                    }
                    is JsonFormatResult.Ok -> Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        if (s.bytesTruncated) {
                            PreviewBanner("文件超过 ${formatBytes(com.example.agentpad.data.PREVIEW_MAX_BYTES.toLong())}，仅格式化前段内容")
                            Spacer(Modifier.height(6.dp))
                        } else if (result.truncated) {
                            PreviewBanner("JSON 内容较长，仅展示格式化后的前 ${result.text.length} 个字符")
                            Spacer(Modifier.height(6.dp))
                        }
                        SelectionContainer {
                            Text(
                                highlightJson(
                                    result.text,
                                    keyColor = cs.secondary,
                                    stringColor = cs.tertiary,
                                    numberColor = cs.primary,
                                    literalColor = cs.error,
                                    plainColor = cs.onSurfaceVariant,
                                ),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                color = cs.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 给格式化后的 JSON 上色：键与字符串区分，数字 / 字面量 / 标点各自颜色，便于阅读。 */
private fun highlightJson(
    text: String,
    keyColor: Color,
    stringColor: Color,
    numberColor: Color,
    literalColor: Color,
    plainColor: Color,
) = buildAnnotatedString {
    val n = text.length
    var i = 0
    while (i < n) {
        val c = text[i]
        when {
            c == '"' -> {
                var j = i + 1
                var escaped = false
                while (j < n) {
                    val ch = text[j]
                    if (escaped) {
                        escaped = false
                    } else if (ch == '\\') {
                        escaped = true
                    } else if (ch == '"') {
                        j++
                        break
                    }
                    j++
                }
                val token = text.substring(i, j)
                var k = j
                while (k < n && text[k] == ' ') k++
                val isKey = k < n && text[k] == ':'
                withStyle(
                    SpanStyle(
                        color = if (isKey) keyColor else stringColor,
                        fontWeight = if (isKey) FontWeight.Medium else FontWeight.Normal,
                    ),
                ) { append(token) }
                i = j
            }
            c == '-' || c.isDigit() -> {
                var j = i
                while (j < n && (text[j].isDigit() || text[j] in "-+.eE")) j++
                withStyle(SpanStyle(color = numberColor)) { append(text.substring(i, j)) }
                i = j
            }
            text.startsWith("true", i) || text.startsWith("false", i) || text.startsWith("null", i) -> {
                val len = if (text.startsWith("false", i)) 5 else 4
                withStyle(SpanStyle(color = literalColor, fontWeight = FontWeight.Medium)) { append(text.substring(i, i + len)) }
                i += len
            }
            else -> {
                withStyle(SpanStyle(color = plainColor)) { append(c) }
                i++
            }
        }
    }
}

// ---------------- Markdown：复用对话区富文本渲染 ----------------

@Composable
private fun MarkdownPreview(source: PreviewSource, reloadToken: Int) {
    when (val s = previewDataState(source, reloadToken)) {
        PreviewData.Loading -> PreviewLoading("正在渲染 Markdown…")
        is PreviewData.Failed -> PreviewMessage(s.message)
        is PreviewData.Ready -> {
            val capped = remember(s.text) { capPreviewChars(s.text, PREVIEW_MAX_TEXT_CHARS) }
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (capped.truncated) {
                    PreviewBanner("内容较长，仅渲染前 ${capped.text.length} 个字符；完整内容可用其他应用打开")
                    Spacer(Modifier.height(8.dp))
                }
                MarkdownText(capped.text.ifBlank { "（空文件）" })
            }
        }
    }
}

// ---------------- 文本 / 代码（txt、yaml、xml、css、js 等）：等宽只读 ----------------

@Composable
private fun RawTextPreview(source: PreviewSource, reloadToken: Int) {
    when (val s = previewDataState(source, reloadToken)) {
        PreviewData.Loading -> PreviewLoading("正在读取文本…")
        is PreviewData.Failed -> PreviewMessage(s.message)
        is PreviewData.Ready -> Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        ) {
            RawMonospaceBlock(s.text, Modifier.fillMaxWidth(), showBanner = true)
        }
    }
}

/** 等宽只读文本块：可选横向滚动（不自动换行），超长自动截断并给出提示。 */
@Composable
private fun RawMonospaceBlock(text: String, modifier: Modifier = Modifier, showBanner: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val capped = remember(text) { capPreviewChars(text, PREVIEW_MAX_TEXT_CHARS) }
    Column(modifier) {
        if (showBanner && capped.truncated) {
            PreviewBanner("内容较长，仅预览前 ${capped.text.length} 个字符；完整内容可用其他应用打开")
            Spacer(Modifier.height(6.dp))
        }
        SelectionContainer {
            Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                Text(
                    capped.text.ifEmpty { "（空文件）" },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = cs.onSurface,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
            }
        }
    }
}

// ---------------- 图片：降采样位图适配显示 ----------------

@Composable
private fun ImagePreview(source: PreviewSource, reloadToken: Int) {
    var state by remember(source.id) { mutableStateOf<BitmapData>(BitmapData.Loading) }
    LaunchedEffect(source.id, reloadToken) {
        state = BitmapData.Loading
        state = withContext(Dispatchers.IO) {
            val file = source.imageFile()
                ?: return@withContext BitmapData.Failed("文件已不在本机，请重新导入")
            val bmp = decodeDownsampledBitmap(file, MAX_IMAGE_DIM)
            if (bmp == null) BitmapData.Failed("无法解码该图片（可能为损坏或设备不支持的格式），可用其他应用打开") else BitmapData.Ready(bmp)
        }
    }
    when (val s = state) {
        BitmapData.Loading -> PreviewLoading("正在解码图片…")
        is BitmapData.Failed -> PreviewMessage(s.message)
        is BitmapData.Ready -> Box(Modifier.fillMaxSize().padding(6.dp), contentAlignment = Alignment.Center) {
            Image(
                bitmap = s.bitmap,
                contentDescription = source.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** 按最大边降采样解码位图（2 的幂采样，避免超大图 OOM）。 */
private fun decodeDownsampledBitmap(file: File, maxDim: Int): ImageBitmap? {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            var sample = 1
            while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
        }
    }.getOrNull()
}

// ---------------- PDF：PdfRenderer 渲染前几页 ----------------

@Composable
private fun PdfPreview(source: PreviewSource, reloadToken: Int) {
    val cs = MaterialTheme.colorScheme
    var state by remember(source.id) { mutableStateOf<PdfData>(PdfData.Loading) }
    LaunchedEffect(source.id, reloadToken) {
        state = PdfData.Loading
        state = withContext(Dispatchers.IO) {
            val file = source.prepareFile()
                ?: return@withContext PdfData.Failed("文件已不在本机，请重新导入")
            runCatching {
                var pfd: ParcelFileDescriptor? = null
                var renderer: PdfRenderer? = null
                try {
                    pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                    renderer = PdfRenderer(pfd)
                    val total = renderer.pageCount
                    val pages = ArrayList<ImageBitmap>()
                    val count = minOf(total, MAX_PDF_PREVIEW_PAGES)
                    for (i in 0 until count) {
                        val page = renderer.openPage(i)
                        try {
                            val w = PDF_RENDER_WIDTH_PX
                            val h = (page.height.toFloat() * w / page.width).toInt().coerceAtLeast(1)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(AndroidColor.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            pages += bmp.asImageBitmap()
                        } finally {
                            page.close()
                        }
                    }
                    PdfData.Ready(pages, total)
                } finally {
                    runCatching { renderer?.close() }
                    runCatching { pfd?.close() }
                }
            }.getOrElse { t ->
                PdfData.Failed("PDF 渲染失败（${t.javaClass.simpleName}）：可能已加密或损坏，可用其他应用打开")
            }
        }
    }
    when (val s = state) {
        PdfData.Loading -> PreviewLoading("正在渲染 PDF 页面…")
        is PdfData.Failed -> PreviewMessage(s.message)
        is PdfData.Ready -> Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        ) {
            if (s.totalPages > s.pages.size) {
                PreviewBanner("共 ${s.totalPages} 页，应用内预览前 ${s.pages.size} 页；完整内容请用其他应用打开")
                Spacer(Modifier.height(8.dp))
            }
            s.pages.forEachIndexed { idx, page ->
                if (idx > 0) Spacer(Modifier.height(10.dp))
                Text(
                    "第 ${idx + 1} 页 / 共 ${s.totalPages} 页",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Image(
                    bitmap = page,
                    contentDescription = "PDF 第 ${idx + 1} 页",
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.White),
                )
            }
        }
    }
}

// ---------------- 不支持应用内预览的类型 ----------------

@Composable
private fun UnsupportedPreview(source: PreviewSource) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(fileKindIcon(source.kind), contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(38.dp))
        Spacer(Modifier.height(10.dp))
        Text("「${source.name}」暂不支持应用内预览", style = MaterialTheme.typography.titleSmall, color = cs.onSurface, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Text("可尝试用其他应用直接打开原件。", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        PillButton(text = "用其他应用打开", icon = AppIcons.Folder, primary = true, onClick = source.openExternal)
    }
}

// ---------------- 通用小组件 ----------------

@Composable
private fun PreviewLoading(text: String) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp)
        Spacer(Modifier.height(8.dp))
        Text(text, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
    }
}

@Composable
private fun PreviewMessage(text: String) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().padding(18.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun PreviewBanner(text: String) {
    val cs = MaterialTheme.colorScheme
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = cs.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.6f))
            .padding(horizontal = 8.dp, vertical = 5.dp),
    )
}
