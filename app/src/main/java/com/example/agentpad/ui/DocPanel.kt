package com.example.agentpad.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.agentpad.AppUiState
import com.example.agentpad.AppViewModel
import com.example.agentpad.data.FileKind
import com.example.agentpad.data.office.DocBlock
import com.example.agentpad.data.office.DocPreview
import com.example.agentpad.data.office.DocSheet
import com.example.agentpad.data.office.DocSlide
import com.example.agentpad.data.office.DocumentUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 右侧文档面板：WorkBuddy 风格的多标签文件编辑区。
 * - 只保留文档标签栏 + 紧凑标题行 + 可编辑正文，不再有「预览 / 变更 / 历史」切换按钮；
 * - AI 通过文档工具直接修改并保存；用户也可在正文中直接手动编辑（Word 段落、Excel 单元格、PPT 标题与要点）；
 * - 每次修改（AI 或手动）都会自动生成新版本并备份旧版本，可在标题行「自动备份」菜单中恢复。
 */
@Composable
fun DocumentPanelContent(
    state: AppUiState,
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
) {
    val doc = state.doc
    val activePreview = state.filePreview.active
    val cs = MaterialTheme.colorScheme
    // 侧栏只展示当前会话自己的文档：其他会话打开/创建的文档不会出现在本对话的空状态列表里
    val convDocIds = state.conversations.firstOrNull { it.id == state.currentConversationId }?.sidebarDocIds.orEmpty().toSet()
    val convDocs = doc.docs.filter { it.id in convDocIds }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.addPickedFiles(uris)
    }
    Column(modifier.fillMaxHeight().background(cs.surface).padding(horizontal = 10.dp, vertical = 8.dp)) {
        DocTabStrip(state, vm, onPick = { picker.launch(arrayOf("*/*")) })
        Spacer(Modifier.height(6.dp))
        // 文件预览标签在前台：按类型渲染预览（HTML / JSON / Markdown / 文本代码 / 图片 / PDF）
        if (activePreview != null) {
            FilePreviewPane(vm, activePreview, modifier = Modifier.weight(1f).fillMaxWidth(), onClose = onClose)
            return@Column
        }
        if (doc.activeId == null) {
            if (doc.error.isNotBlank()) {
                DocNotice(text = doc.error, tint = cs.error, background = cs.errorContainer.copy(alpha = 0.35f), onClose = { vm.clearDocError() })
            }
            if (doc.loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
                Text(doc.statusMessage, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
            DocEmptyState(doc, convDocs, vm, onPick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f).fillMaxWidth())
            return@Column
        }
        DocHeader(doc, vm, onClose = onClose)
        if (doc.loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 3.dp))
        }
        if (doc.error.isNotBlank()) {
            DocNotice(text = doc.error, tint = cs.error, background = cs.errorContainer.copy(alpha = 0.35f), onClose = { vm.clearDocError() })
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val preview = doc.preview
            if (preview == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("正在解析文档…", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            } else {
                val enabled = !doc.loading
                val docId = doc.activeId.orEmpty()
                when (preview.kind) {
                    FileKind.DOCX -> DocxEditor(docId, preview, vm, enabled)
                    FileKind.XLSX -> XlsxEditor(docId, preview, vm, enabled)
                    FileKind.PPTX -> PptxEditor(docId, preview, vm, enabled)
                    else -> {
                        // HTML / JSON / Markdown / 文本代码 / 图片 / PDF 等新建文件：复用文件预览渲染器
                        val entity = doc.activeDoc
                        if (entity != null) {
                            DocumentFilePreviewPane(vm, entity, modifier = Modifier.fillMaxSize())
                        } else {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("此文档类型暂不支持编辑", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 顶部标签栏：统一展示「Office 文档标签」与「文件预览标签」，可切换 / 关闭标签或继续添加文件。
 * 文档标签与预览标签在同一行内按打开顺序排列，切换只改变前台内容区，互不干扰。
 */
@Composable
private fun DocTabStrip(state: AppUiState, vm: AppViewModel, onPick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val doc = state.doc
    val tabs = doc.openDocs
    val previewTabs = state.filePreview.tabs
    val activePreview = state.filePreview.active
    val listState = rememberLazyListState()
    LaunchedEffect(doc.activeId, activePreview?.id, tabs.size, previewTabs.size) {
        val idx = if (activePreview != null) {
            val p = previewTabs.indexOfFirst { it.id == activePreview.id }
            if (p >= 0) tabs.size + p else -1
        } else {
            tabs.indexOfFirst { it.id == doc.activeId }
        }
        if (idx >= 0) runCatching { listState.animateScrollToItem(idx) }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.4f))
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (tabs.isEmpty() && previewTabs.isEmpty()) {
            Text(
                "未打开文档或文件",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant.copy(alpha = 0.75f),
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 6.dp),
            )
        } else {
            LazyRow(
                state = listState,
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(tabs, key = { "doc:${it.id}" }) { d ->
                    val selected = activePreview == null && d.id == doc.activeId
                    SidebarTabItem(
                        icon = kindIcon(d.kind),
                        name = d.name,
                        selected = selected,
                        onSelect = { if (!selected) vm.selectDocTab(d.id) },
                        onClose = { vm.closeDocTab(d.id) },
                        closeDescription = "关闭 ${d.name}",
                    )
                }
                items(previewTabs, key = { "preview:${it.id}" }) { f ->
                    val selected = activePreview?.id == f.id
                    SidebarTabItem(
                        icon = fileKindIcon(f.kind),
                        name = f.name,
                        selected = selected,
                        onSelect = { if (!selected) vm.selectFilePreviewTab(f.id) },
                        onClose = { vm.closeFilePreviewTab(f.id) },
                        closeDescription = "关闭预览 ${f.name}",
                    )
                }
            }
        }
        Spacer(Modifier.width(2.dp))
        Box(
            Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(cs.surfaceVariant.copy(alpha = 0.6f))
                .clickable(onClick = onPick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(AppIcons.Plus, contentDescription = "添加文档或文件", tint = cs.onSurfaceVariant, modifier = Modifier.size(15.dp))
        }
    }
}

/** 标签栏里的单个标签（文档与预览共用同一视觉样式，选中态高亮 + 关闭按钮）。 */
@Composable
private fun SidebarTabItem(
    icon: ImageVector,
    name: String,
    selected: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    closeDescription: String,
) {
    val cs = MaterialTheme.colorScheme
    val tabShape = RoundedCornerShape(7.dp)
    Row(
        Modifier
            .height(30.dp)
            .clip(tabShape)
            .background(if (selected) cs.surface else Color.Transparent)
            .border(1.dp, if (selected) cs.secondary.copy(alpha = 0.4f) else Color.Transparent, tabShape)
            .clickable(onClick = onSelect)
            .padding(start = 7.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (selected) cs.secondary else cs.onSurfaceVariant,
            modifier = Modifier.size(13.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            name,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) cs.onSurface else cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 104.dp),
        )
        Spacer(Modifier.width(1.dp))
        Box(
            Modifier.size(20.dp).clip(RoundedCornerShape(50)).clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(AppIcons.Close, contentDescription = closeDescription, tint = cs.onSurfaceVariant, modifier = Modifier.size(11.dp))
        }
    }
}

/** 紧凑标题行：文件名 + 自动保存状态 + 自动备份/历史菜单（不再有预览/变更/历史按钮）。 */
@Composable
private fun DocHeader(doc: DocumentUiState, vm: AppViewModel, onClose: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    var historyOpen by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            kindIcon(doc.activeKind),
            contentDescription = null,
            tint = cs.secondary,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(
                doc.activeName,
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${doc.activeKind?.label ?: "文档"} · v${doc.activeRev} · ${doc.saveHint}",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).clickable { vm.exportActiveDoc() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(AppIcons.Download, contentDescription = "导出到下载目录", tint = cs.onSurfaceVariant, modifier = Modifier.size(15.dp))
        }
        Box {
            Box(
                Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).clickable { historyOpen = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Refresh, contentDescription = "自动备份与历史版本", tint = cs.onSurfaceVariant, modifier = Modifier.size(15.dp))
            }
            DropdownMenu(expanded = historyOpen, onDismissRequest = { historyOpen = false }) {
                Text(
                    "自动备份（每次修改均已保存）",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
                if (doc.undoTargetRev != null) {
                    DropdownMenuItem(
                        text = { Text("撤销上一步（恢复到 v${doc.undoTargetRev}）") },
                        onClick = {
                            historyOpen = false
                            vm.undoDocChange()
                        },
                    )
                    ThinDivider()
                }
                doc.revisions.take(14).forEach { rev ->
                    val current = rev.rev == doc.activeRev
                    DropdownMenuItem(
                        enabled = !current && !doc.loading,
                        text = {
                            Column {
                                Text(
                                    "v${rev.rev} · ${rev.summary.ifBlank { "版本" }.take(20)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (current) cs.secondary else cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${when (rev.source) { "AI" -> "AI 修改"; "IMPORT" -> "导入原文件"; "NEW" -> "AI 新建文档"; else -> "手动编辑" }} · ${formatDocTime(rev.createdAt)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        },
                        trailingIcon = {
                            if (current) Icon(AppIcons.Check, contentDescription = "当前版本", tint = cs.secondary, modifier = Modifier.size(14.dp))
                        },
                        onClick = {
                            historyOpen = false
                            vm.revertDocTo(rev.rev)
                        },
                    )
                }
            }
        }
        if (onClose != null) {
            Box(
                Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Close, contentDescription = "关闭文档面板", tint = cs.onSurfaceVariant, modifier = Modifier.size(15.dp))
            }
        }
    }
}

@Composable
private fun DocNotice(text: String, tint: Color, background: Color, onClose: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(9.dp)).background(background).padding(horizontal = 9.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = tint, modifier = Modifier.weight(1f))
        if (onClose != null) {
            Spacer(Modifier.width(6.dp))
            Icon(
                AppIcons.Close,
                contentDescription = "关闭提示",
                tint = tint,
                modifier = Modifier.size(13.dp).clickable { onClose() },
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 通用可编辑文本块（失焦 / 回车提交，提交后自动保存并备份）
// ---------------------------------------------------------------------------

@Composable
private fun EditableText(
    stateKey: String,
    initial: String,
    placeholder: String,
    textStyle: TextStyle,
    enabled: Boolean,
    onCommit: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var value by remember(stateKey) { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    var focused by remember(stateKey) { mutableStateOf(false) }
    LaunchedEffect(initial) {
        if (!focused && value.text != initial) value = TextFieldValue(initial, TextRange(initial.length))
    }
    BasicTextField(
        value = value,
        onValueChange = { value = it },
        enabled = enabled,
        textStyle = textStyle,
        cursorBrush = SolidColor(cs.secondary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(5.dp))
            .background(if (focused) cs.surfaceVariant.copy(alpha = 0.32f) else Color.Transparent)
            .onFocusChanged { st ->
                if (st.isFocused) {
                    focused = true
                } else if (focused) {
                    focused = false
                    val latest = value.text
                    if (latest != initial) onCommit(latest)
                }
            }
            .padding(horizontal = 5.dp, vertical = 4.dp),
        decorationBox = { inner ->
            Box {
                if (value.text.isEmpty()) {
                    Text(placeholder, style = textStyle, color = cs.onSurfaceVariant.copy(alpha = 0.42f))
                }
                inner()
            }
        },
    )
}

// ---------------------------------------------------------------------------
// Word 编辑器
// ---------------------------------------------------------------------------

@Composable
private fun DocxEditor(docId: String, preview: DocPreview, vm: AppViewModel, enabled: Boolean) {
    val cs = MaterialTheme.colorScheme
    var newText by remember(docId) { mutableStateOf("") }
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        contentPadding = PaddingValues(bottom = 18.dp),
    ) {
        if (preview.blocks.isEmpty()) {
            item(key = "empty") {
                Text(
                    "文档暂无文本内容，可在下方添加段落，或让 AI 直接写入。",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        }
        items(preview.blocks, key = { it.locator }) { b ->
            if (b.type == "table") {
                DocxTableBlock(b)
            } else {
                val style = when (b.level) {
                    1 -> MaterialTheme.typography.titleLarge
                    2 -> MaterialTheme.typography.titleMedium
                    3 -> MaterialTheme.typography.titleSmall
                    else -> MaterialTheme.typography.bodyMedium
                }.copy(
                    color = cs.onSurface,
                    fontWeight = if (b.level in 1..3) FontWeight.SemiBold else FontWeight.Normal,
                )
                EditableText(
                    stateKey = "docx:$docId:${b.locator}",
                    initial = b.text,
                    placeholder = "（空段落）",
                    textStyle = style,
                    enabled = enabled,
                    onCommit = { text -> vm.editDocParagraph(docId, b.locator, text) },
                )
            }
        }
        item(key = "append") {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    value = newText,
                    onValueChange = { newText = it },
                    enabled = enabled,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = cs.onSurface),
                    cursorBrush = SolidColor(cs.secondary),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, cs.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        if (newText.isNotBlank()) {
                            val t = newText.trim()
                            newText = ""
                            vm.appendDocParagraph(docId, t)
                        }
                    }),
                    decorationBox = { inner ->
                        Box {
                            if (newText.isEmpty()) {
                                Text("在文末添加新段落…", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant.copy(alpha = 0.5f))
                            }
                            inner()
                        }
                    },
                )
                Spacer(Modifier.width(6.dp))
                SmallEditorButton("添加", enabled = enabled && newText.isNotBlank()) {
                    val t = newText.trim()
                    newText = ""
                    vm.appendDocParagraph(docId, t)
                }
            }
        }
    }
}

@Composable
private fun DocxTableBlock(block: DocBlock) {
    val cs = MaterialTheme.colorScheme
    val hScroll = rememberScrollState()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, cs.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
            .padding(5.dp),
    ) {
        Column(Modifier.horizontalScroll(hScroll)) {
            block.rows.forEachIndexed { rIdx, row ->
                Row {
                    row.forEach { cell ->
                        Box(
                            Modifier
                                .width(110.dp)
                                .heightIn(min = 30.dp)
                                .border(0.5.dp, cs.outlineVariant.copy(alpha = 0.6f))
                                .background(if (rIdx == 0) cs.surfaceVariant.copy(alpha = 0.45f) else Color.Transparent)
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(cell, style = MaterialTheme.typography.labelSmall, color = cs.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        Text(
            "表格内容可由 AI 修改",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant.copy(alpha = 0.45f),
            modifier = Modifier.padding(top = 3.dp, start = 2.dp),
        )
    }
}

// ---------------------------------------------------------------------------
// Excel 编辑器：点选单元格 + 公式栏 / 单元格内直接编辑
// ---------------------------------------------------------------------------

private fun lookupCellInput(sheet: DocSheet, ref: String): String {
    val rc = parseCellRef(ref) ?: return ""
    val text = sheet.rows.getOrNull(rc.first - 1)?.getOrNull(rc.second - 1).orEmpty()
    val formula = sheet.formulas[ref]
    return if (!formula.isNullOrBlank()) "=$formula" else text
}

@Composable
private fun XlsxEditor(docId: String, preview: DocPreview, vm: AppViewModel, enabled: Boolean) {
    val cs = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val sheets = preview.sheets
    if (sheets.isEmpty()) {
        Text("工作簿没有可编辑的工作表", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        return
    }
    var sheetTab by rememberSaveable(docId) { mutableStateOf(0) }
    val sIdx = sheetTab.coerceIn(0, sheets.lastIndex)
    val sheet = sheets[sIdx]
    var selectedRef by rememberSaveable(docId) { mutableStateOf("A1") }
    var editValue by remember(docId) { mutableStateOf("") }
    var dirty by remember(docId) { mutableStateOf(false) }
    var barFocused by remember(docId) { mutableStateOf(false) }
    var cellFocused by remember(docId) { mutableStateOf(false) }

    fun commitCell() {
        if (!dirty) return
        val targetSheet = sheet
        val ref = selectedRef
        val value = editValue
        dirty = false
        if (value != lookupCellInput(targetSheet, ref)) vm.editDocCell(docId, targetSheet.name, ref, value)
    }

    fun chooseCell(ref: String) {
        if (ref == selectedRef) return
        if (dirty) commitCell()
        selectedRef = ref
        dirty = false
        editValue = lookupCellInput(sheet, ref)
    }

    fun chooseSheet(i: Int) {
        if (i == sIdx || i !in sheets.indices) return
        if (dirty) commitCell()
        sheetTab = i
        selectedRef = "A1"
        dirty = false
        editValue = lookupCellInput(sheets[i], "A1")
    }

    // AI 修改或保存完成、预览刷新后同步当前单元格内容（用户正在输入时不覆盖）
    LaunchedEffect(docId, sIdx, selectedRef, sheet.rows, sheet.formulas) {
        if (!dirty) {
            val latest = lookupCellInput(sheet, selectedRef)
            if (editValue != latest) editValue = latest
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            sheets.forEachIndexed { i, sh ->
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (i == sIdx) cs.secondaryContainer else cs.surfaceVariant.copy(alpha = 0.5f))
                        .clickable(enabled = enabled) { chooseSheet(i) }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                ) {
                    Text(
                        sh.name,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (i == sIdx) cs.onSecondaryContainer else cs.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(cs.surfaceVariant.copy(alpha = 0.35f))
                .border(1.dp, cs.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                .padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                selectedRef,
                style = MaterialTheme.typography.labelSmall,
                color = cs.secondary,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.widthIn(min = 42.dp),
            )
            BasicTextField(
                value = editValue,
                onValueChange = { editValue = it; dirty = true },
                enabled = enabled,
                singleLine = true,
                textStyle = MaterialTheme.typography.labelMedium.copy(color = cs.onSurface),
                cursorBrush = SolidColor(cs.secondary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    commitCell()
                    focus.clearFocus()
                }),
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { st ->
                        if (st.isFocused) {
                            barFocused = true
                        } else if (barFocused) {
                            barFocused = false
                            commitCell()
                        }
                    }
                    .padding(vertical = 6.dp, horizontal = 2.dp),
                decorationBox = { inner ->
                    Box {
                        if (editValue.isEmpty()) {
                            Text("输入内容，以 = 开头按公式保存", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant.copy(alpha = 0.45f))
                        }
                        inner()
                    }
                },
            )
            if (dirty) {
                Spacer(Modifier.width(4.dp))
                SmallEditorButton("保存", enabled = enabled) { commitCell() }
            } else {
                Icon(AppIcons.Check, contentDescription = "已自动保存", tint = cs.secondary.copy(alpha = 0.6f), modifier = Modifier.size(14.dp))
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "${sheet.rows.size} 行 × ${sheet.colCount} 列 · 点选单元格直接编辑或在上方输入；失焦 / 回车自动保存并备份",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant.copy(alpha = 0.85f),
            maxLines = 2,
        )
        Spacer(Modifier.height(5.dp))
        val hScroll = rememberScrollState()
        val vScroll = rememberScrollState()
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, cs.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                .horizontalScroll(hScroll)
                .verticalScroll(vScroll),
        ) {
            Column {
                Row {
                    Box(
                        Modifier.width(34.dp).height(28.dp).background(cs.surfaceVariant).border(0.5.dp, cs.outlineVariant.copy(alpha = 0.6f)),
                    )
                    for (c in 0 until sheet.colCount) {
                        Box(
                            Modifier.width(104.dp).height(28.dp).background(cs.surfaceVariant).border(0.5.dp, cs.outlineVariant.copy(alpha = 0.6f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(colLabel(c + 1), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        }
                    }
                }
                sheet.rows.forEachIndexed { rIdx, row ->
                    Row {
                        Box(
                            Modifier.width(34.dp).height(32.dp).background(cs.surfaceVariant).border(0.5.dp, cs.outlineVariant.copy(alpha = 0.6f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("${rIdx + 1}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        }
                        row.forEachIndexed { cIdx, cellText ->
                            val ref = colLabel(cIdx + 1) + (rIdx + 1)
                            val sel = ref == selectedRef
                            Box(
                                Modifier
                                    .width(104.dp)
                                    .height(32.dp)
                                    .background(
                                        when {
                                            sel -> cs.secondaryContainer.copy(alpha = 0.55f)
                                            rIdx == 0 -> cs.surfaceVariant.copy(alpha = 0.35f)
                                            else -> cs.surface
                                        },
                                    )
                                    .border(0.5.dp, cs.outlineVariant.copy(alpha = 0.6f))
                                    .clickable(enabled = enabled) { chooseCell(ref) }
                                    .padding(horizontal = 4.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (sel) {
                                    BasicTextField(
                                        value = editValue,
                                        onValueChange = { editValue = it; dirty = true },
                                        enabled = enabled,
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.labelSmall.copy(color = cs.onSurface),
                                        cursorBrush = SolidColor(cs.secondary),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                        keyboardActions = KeyboardActions(onDone = {
                                            commitCell()
                                            focus.clearFocus()
                                        }),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .onFocusChanged { st ->
                                                if (st.isFocused) {
                                                    cellFocused = true
                                                } else if (cellFocused) {
                                                    cellFocused = false
                                                    commitCell()
                                                }
                                            },
                                    )
                                } else {
                                    Text(
                                        cellText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// PowerPoint 编辑器：标题与要点直接编辑
// ---------------------------------------------------------------------------

@Composable
private fun PptxEditor(docId: String, preview: DocPreview, vm: AppViewModel, enabled: Boolean) {
    val cs = MaterialTheme.colorScheme
    if (preview.slides.isEmpty()) {
        Text("演示文稿没有幻灯片", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        return
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 18.dp),
    ) {
        items(preview.slides, key = { it.index }) { slide ->
            PptxSlideEditorCard(docId, slide, vm, enabled)
        }
    }
}

@Composable
private fun PptxSlideEditorCard(docId: String, slide: DocSlide, vm: AppViewModel, enabled: Boolean) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.28f))
            .border(1.dp, cs.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("第 ${slide.index} 页", style = MaterialTheme.typography.labelSmall, color = cs.secondary, modifier = Modifier.weight(1f))
            Text("点击文字直接编辑", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant.copy(alpha = 0.55f))
        }
        Spacer(Modifier.height(3.dp))
        EditableText(
            stateKey = "ppt:$docId:${slide.index}:title",
            initial = slide.title,
            placeholder = "（无标题）",
            textStyle = MaterialTheme.typography.titleSmall.copy(color = cs.onSurface, fontWeight = FontWeight.SemiBold),
            enabled = enabled,
            onCommit = { vm.editDocSlideTitle(docId, slide.index, it) },
        )
        if (slide.lines.isEmpty()) {
            Text(
                "（无正文要点，可让 AI 写入）",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.padding(start = 5.dp, top = 4.dp),
            )
        }
        slide.lines.forEachIndexed { idx, line ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Text(
                    "•",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.secondary,
                    modifier = Modifier.padding(top = 6.dp, start = 2.dp),
                )
                Spacer(Modifier.width(4.dp))
                Box(Modifier.weight(1f)) {
                    EditableText(
                        stateKey = "ppt:$docId:${slide.index}:line:$idx",
                        initial = line,
                        placeholder = "（空要点）",
                        textStyle = MaterialTheme.typography.bodySmall.copy(color = cs.onSurfaceVariant),
                        enabled = enabled,
                        onCommit = { newLine ->
                            val updated = slide.lines.toMutableList()
                            updated[idx] = newLine.trimEnd()
                            vm.editDocSlideBody(docId, slide.index, updated.map { it.trimEnd() }.filter { it.isNotBlank() })
                        },
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 空状态
// ---------------------------------------------------------------------------

@Composable
private fun DocEmptyState(doc: DocumentUiState, convDocs: List<com.example.agentpad.data.office.DocumentEntity>, vm: AppViewModel, onPick: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Spacer(Modifier.height(6.dp))
        Text("文档编辑", style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
        Text(
            "在输入框「+ → 上传文件」或下方选择已有文件：Word / Excel / PPT 自动识别为可编辑文档；HTML / JSON / Markdown / 文本代码 / 图片 / PDF 作为附件导入并自动在右侧栏标签页预览，其他文件按普通附件处理。也可以直接在对话里让 AI 创建，例如「帮我生成一份年终汇报 Word」「做一张巡检记录 Excel」「做一个 5 页的安全培训 PPT」。",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        DocButton("选择文件（文档 / 表格 / 幻灯片 / HTML / JSON / 图片 / PDF 等）", primary = true, modifier = Modifier.fillMaxWidth(), onClick = onPick)
        if (convDocs.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text("本对话中的文档（已关闭标签，可重新打开）", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            convDocs.forEach { d ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(cs.surfaceVariant.copy(alpha = 0.5f))
                        .border(0.5.dp, cs.outlineVariant, RoundedCornerShape(10.dp))
                        .clickable { vm.openWorkspaceDoc(d.id) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(kindIcon(d.kind), contentDescription = null, tint = cs.secondary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(d.name, style = MaterialTheme.typography.bodySmall, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${d.kind.label} · v${d.rev} · ${formatDocTime(d.updatedAt)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                    Text("重新打开", style = MaterialTheme.typography.labelSmall, color = cs.secondary)
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            "右侧编辑区同时支持：\n· AI 直接修改：在对话里说「把第二段改精简」「把渠道数据补成表格」等，修改会立即显示并保存；\n· 手动编辑：Word 直接点段落修改，Excel 点单元格后直接输入（= 开头为公式），PPT 点标题或要点修改；\n· 自动备份：每次修改都会在后台保留一份完整备份，点右上角备份图标可恢复任意版本。\n· 文件预览：HTML/SVG 网页渲染、JSON 格式化着色、Markdown 富文本、文本/代码等宽查看、图片与 PDF 预览，其他类型可「外部打开」；\n· 多文件：顶部标签统一排列文档与预览标签，点 × 仅关闭标签，文件与备份保留在工作区。",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------------------
// 小部件
// ---------------------------------------------------------------------------

@Composable
private fun DocButton(text: String, primary: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val bg = when {
        !enabled -> cs.surfaceVariant
        primary -> cs.primary
        else -> cs.surfaceVariant
    }
    val fg = when {
        !enabled -> cs.onSurfaceVariant.copy(alpha = 0.5f)
        primary -> cs.onPrimary
        else -> cs.onSurface
    }
    Box(
        modifier.clip(RoundedCornerShape(10.dp)).background(bg).clickable(enabled = enabled) { onClick() }.padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = fg, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SmallEditorButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (enabled) cs.secondaryContainer else cs.surfaceVariant.copy(alpha = 0.45f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) cs.onSecondaryContainer else cs.onSurfaceVariant.copy(alpha = 0.45f),
            fontWeight = FontWeight.Medium,
        )
    }
}

private fun kindIcon(kind: FileKind?): ImageVector = when (kind) {
    FileKind.XLSX -> AppIcons.Table
    FileKind.PPTX -> AppIcons.Chart
    FileKind.HTML, FileKind.JSON, FileKind.CODE, FileKind.MARKDOWN -> AppIcons.Code
    FileKind.IMAGE -> AppIcons.ImageIcon
    else -> AppIcons.FileText
}

private fun colLabel(index: Int): String {
    var n = index
    val sb = StringBuilder()
    while (n > 0) {
        val rem = (n - 1) % 26
        sb.append(('A' + rem))
        n = (n - 1) / 26
    }
    return sb.reverse().toString()
}

private fun parseCellRef(ref: String): Pair<Int, Int>? {
    val m = Regex("""^([A-Za-z]{1,3})([0-9]{1,7})$""").find(ref.trim()) ?: return null
    var col = 0
    for (ch in m.groupValues[1].uppercase(Locale.US)) col = col * 26 + (ch - 'A' + 1)
    val row = m.groupValues[2].toIntOrNull() ?: return null
    if (col !in 1..16384 || row !in 1..1048576) return null
    return row to col
}

private fun formatDocTime(ts: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ts))
