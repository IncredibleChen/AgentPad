package com.example.agentpad.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.PopupPositionProvider
import com.example.agentpad.AppUiState
import com.example.agentpad.AppViewModel
import com.example.agentpad.Destination
import com.example.agentpad.data.AttachmentRef
import com.example.agentpad.data.BUILTIN_EXPERTS
import com.example.agentpad.data.BUILTIN_SKILLS
import com.example.agentpad.data.CONTEXT_OPTIONS
import com.example.agentpad.data.ChatMessage
import com.example.agentpad.data.Conversation
import com.example.agentpad.data.Effort
import com.example.agentpad.data.LOCAL_EFFORTS
import com.example.agentpad.data.LocalModelKind
import com.example.agentpad.data.LocalPresets
import com.example.agentpad.data.MessageStatus
import com.example.agentpad.data.ProviderProfile
import com.example.agentpad.data.Role
import com.example.agentpad.data.SearchSource
import com.example.agentpad.data.Skill
import com.example.agentpad.data.effectiveMaxOutput
import com.example.agentpad.data.formatBytes
import com.example.agentpad.data.localEffortOf
import com.example.agentpad.ui.theme.glassSurface
import kotlinx.coroutines.flow.collect
import java.util.Locale

@Composable
fun ChatScreen(state: AppUiState, vm: AppViewModel, widthClass: WidthClass, onOpenDrawer: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val conv = state.currentConversation
    val profile = state.activeProfile
    Column(Modifier.fillMaxSize().background(cs.background).imePadding()) {
        ChatTopBar(state, vm, widthClass, onOpenDrawer, conv, profile)
        ThinDivider()
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 840.dp).fillMaxSize()) {
                val messages = conv?.messages.orEmpty()
                if (messages.isEmpty()) {
                    EmptyChat(state, vm, profile, Modifier.weight(1f))
                } else {
                    val listState = rememberLazyListState()
                    val lastMessage = messages.lastOrNull()
                    // 是否跟随流式输出滚动到底部：用户上滑查看历史时暂停自动跟随，回到底部后恢复
                    var followTail by remember { mutableStateOf(true) }
                    LaunchedEffect(listState) {
                        snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }
                            .collect { (scrolling, canForward) ->
                                if (!scrolling) followTail = !canForward
                            }
                    }
                    LaunchedEffect(messages.size) {
                        followTail = true
                        if (messages.isNotEmpty()) {
                            // 滚动到长消息的底部而不是顶部，避免文末新增内容停在屏幕外；
                            // 用有限大偏移让列表回填到底部（Int.MAX_VALUE 在短消息场景可能触发测量溢出）
                            listState.scrollToItem(messages.lastIndex, BOTTOM_SCROLL_OFFSET)
                        }
                    }
                    LaunchedEffect(lastMessage?.status, lastMessage?.content?.length, lastMessage?.reasoning?.length) {
                        if (lastMessage?.status == MessageStatus.STREAMING && followTail && messages.isNotEmpty()) {
                            listState.scrollToItem(messages.lastIndex, BOTTOM_SCROLL_OFFSET)
                        }
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 22.dp),
                        verticalArrangement = Arrangement.spacedBy(22.dp),
                    ) {
                        items(messages, key = { it.id }) { msg ->
                            val lastAssistantId = messages.lastOrNull { it.role == Role.ASSISTANT }?.id
                            val searchingNote = if (state.searching && state.searchStatus.isNotBlank() && msg.id == lastAssistantId) {
                                state.searchStatus
                            } else {
                                null
                            }
                            MessageItem(
                                msg = msg,
                                isLastAssistant = msg.id == lastAssistantId,
                                streaming = state.streaming,
                                searchNote = searchingNote,
                                onCopy = { text -> copyToClipboard(context, text) },
                                onRegenerate = { vm.regenerate() },
                            )
                        }
                    }
                }
            }
        }
        Composer(state, vm, profile, widthClass)
    }
}

@Composable
private fun ChatTopBar(
    state: AppUiState,
    vm: AppViewModel,
    widthClass: WidthClass,
    onOpenDrawer: (() -> Unit)?,
    conv: Conversation?,
    profile: ProviderProfile?,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onOpenDrawer != null) {
            IconBox(AppIcons.Menu, onClick = onOpenDrawer, contentDescription = "打开侧边栏")
        }
        Text(
            conv?.title ?: "新对话",
            style = MaterialTheme.typography.titleMedium,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        if (conv?.askOnly == true) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(cs.secondaryContainer)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text("仅问答", style = MaterialTheme.typography.labelSmall, color = cs.onSecondaryContainer)
            }
            Spacer(Modifier.width(6.dp))
        }
        if (conv?.webSearch == true) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(cs.secondaryContainer)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(AppIcons.Globe, contentDescription = null, tint = cs.onSecondaryContainer, modifier = Modifier.size(11.dp))
                Spacer(Modifier.width(3.dp))
                Text("联网", style = MaterialTheme.typography.labelSmall, color = cs.onSecondaryContainer)
            }
            Spacer(Modifier.width(6.dp))
        }
        if (profile == null) {
            TextAction("模型设置", onClick = { vm.openModelSettings(0) }, tint = cs.secondary)
        }
        if (state.doc.activeId != null || state.doc.docs.isNotEmpty() || state.auxOpen) {
            PillChip(
                text = if (state.doc.openDocs.isNotEmpty()) "文档 ${state.doc.openDocs.size}" else "文档",
                selected = state.auxOpen,
                onClick = { if (state.auxOpen) vm.closeAux() else vm.setAuxTab(1) },
            )
            Spacer(Modifier.width(6.dp))
        }
    }
}

@Composable
private fun EmptyChat(state: AppUiState, vm: AppViewModel, profile: ProviderProfile?, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AppMark(size = 58.dp)
        Spacer(Modifier.height(16.dp))
        Text("有什么可以帮你？", style = MaterialTheme.typography.titleLarge, color = cs.onSurface, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(
            if (profile == null) "先在模型设置中配置 API 调用，或部署一个本地模型。会话与密钥都只保存在本机。"
            else if (profile.isLocal) "当前模型：${profile.displayName} · 本地推理 · 会话保存在本机"
            else "当前模型：${profile.displayName} · 会话保存在本机",
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        if (profile == null) {
            PillButton("前往模型设置", primary = true, onClick = { vm.openModelSettings(0) })
        } else {
            val suggestions = listOf(
                "帮我写一份本周工作周报的大纲",
                "把下面这段话改写得更简洁、正式",
                "用表格对比三种方案的成本与风险：A、B、C",
            )
            suggestions.forEach { s ->
                Row(
                    Modifier
                        .padding(vertical = 5.dp)
                        .widthIn(max = 480.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outlineVariant, RoundedCornerShape(14.dp))
                        .clickable { vm.setDraft(s) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(AppIcons.Sparkle, contentDescription = null, tint = cs.secondary, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(9.dp))
                    Text(s, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                }
            }
        }
    }
}

@Composable
private fun MessageItem(
    msg: ChatMessage,
    isLastAssistant: Boolean,
    streaming: Boolean,
    searchNote: String? = null,
    onCopy: (String) -> Unit,
    onRegenerate: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    when (msg.role) {
        Role.USER -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Column(
                Modifier
                    .widthIn(max = 600.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(cs.surfaceVariant)
                    .border(1.dp, cs.outlineVariant, RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                if (msg.attachments.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        msg.attachments.forEach { file -> SentFileChip(file) }
                    }
                    if (msg.content.isNotBlank()) Spacer(Modifier.height(8.dp))
                }
                if (msg.content.isNotBlank()) {
                    Text(msg.content, style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
                }
            }
        }

        else -> Column(Modifier.fillMaxWidth()) {
            if (msg.reasoning.isNotBlank()) {
                var expanded by rememberSaveable(msg.id) { mutableStateOf(false) }
                val reasoningScroll = rememberScrollState()
                val reasoningLive = msg.status == MessageStatus.STREAMING
                // 展开且仍在生成时，内部滚动自动跟随到最新思考内容；结束后停止跟随，便于自由回看
                LaunchedEffect(msg.id, expanded, msg.status) {
                    if (expanded && reasoningLive) {
                        snapshotFlow { reasoningScroll.maxValue }.collect { reasoningScroll.scrollTo(it) }
                    }
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outlineVariant, RoundedCornerShape(12.dp)),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { expanded = !expanded }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(AppIcons.Sparkle, contentDescription = null, tint = cs.secondary, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (expanded) "思考过程" else "思考过程（已折叠）",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.secondary,
                        )
                        if (reasoningLive) {
                            Spacer(Modifier.width(6.dp))
                            Text("实时更新中", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = if (expanded) AppIcons.ChevronDown else AppIcons.ChevronRight,
                            contentDescription = null,
                            tint = cs.secondary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    if (expanded) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 12.dp, bottom = if (reasoningLive) 4.dp else 10.dp)
                                .heightIn(max = if (reasoningLive) 300.dp else 420.dp)
                                .verticalScroll(reasoningScroll),
                        ) {
                            Text(msg.reasoning, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                        if (reasoningLive) {
                            Text(
                                "正在思考 · 自动跟随最新内容",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant.copy(alpha = 0.75f),
                                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 9.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            when {
                msg.status == MessageStatus.STREAMING && msg.content.isEmpty() -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (searchNote != null) AppIcons.Globe else AppIcons.Sparkle,
                            contentDescription = null,
                            tint = cs.secondary,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            searchNote ?: if (msg.effort != null) "正在思考…" else "正在生成…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (searchNote != null) cs.secondary else cs.onSurfaceVariant,
                        )
                    }
                }
                msg.status == MessageStatus.ERROR -> {
                    Column {
                        if (msg.content.isNotBlank()) {
                            MarkdownText(msg.content)
                            Spacer(Modifier.height(8.dp))
                        }
                        Box(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(cs.errorContainer).padding(12.dp),
                        ) {
                            Text(
                                msg.error.ifBlank { "请求失败，请稍后重试" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onErrorContainer,
                            )
                        }
                    }
                }
                msg.status == MessageStatus.STOPPED && msg.content.isEmpty() -> {
                    Text("已停止生成", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
                else -> {
                    MarkdownText(msg.content + if (msg.status == MessageStatus.STREAMING) " ▍" else "")
                }
            }
            if (msg.sources.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                MessageSources(msg.sources)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (msg.content.isNotBlank()) {
                    IconTextAction(AppIcons.Copy, "复制", onClick = { onCopy(msg.content) })
                }
                if (isLastAssistant && !streaming) {
                    IconTextAction(AppIcons.Refresh, "重新生成", onClick = onRegenerate)
                }
                if (msg.status == MessageStatus.STOPPED && msg.content.isNotBlank()) {
                    Text("已停止", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}

/** 回答下方的「参考来源」列表：编号 / 标题 / 站点·时间 / 摘要，点击在浏览器打开原文。 */
@Composable
private fun MessageSources(sources: List<SearchSource>) {
    val cs = MaterialTheme.colorScheme
    val uriHandler = LocalUriHandler.current
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .glassSurface(shape = shape, base = cs.surface, border = cs.outlineVariant)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(AppIcons.Globe, contentDescription = null, tint = cs.secondary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text("参考来源", style = MaterialTheme.typography.labelMedium, color = cs.secondary)
            Spacer(Modifier.width(6.dp))
            Text("${sources.size} 条", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
        Spacer(Modifier.height(6.dp))
        sources.forEachIndexed { i, src ->
            if (i > 0) ThinDivider(Modifier.padding(vertical = 6.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = src.url.isNotBlank()) {
                        runCatching { uriHandler.openUri(src.url) }
                    }
                    .padding(2.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    Modifier
                        .padding(top = 1.dp)
                        .size(18.dp)
                        .clip(RoundedCornerShape(50))
                        .background(cs.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "${i + 1}",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSecondaryContainer,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        src.title.ifBlank { src.url },
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = cs.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOf(src.site, src.publishedAt).filter { it.isNotBlank() }.joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(meta, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (src.snippet.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            src.snippet,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Icon(
                    AppIcons.ArrowUpRight,
                    contentDescription = "打开来源",
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp).size(14.dp),
                )
            }
        }
    }
}

@Composable
private fun Composer(state: AppUiState, vm: AppViewModel, profile: ProviderProfile?, widthClass: WidthClass) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val view = LocalView.current
    // 统一文件选择：docx/xlsx/pptx 自动打开到右侧文档标签页，其余作为附件导入
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.addPickedFiles(uris)
    }
    val skillPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importLocalSkill(uri)
    }
    var menuOpen by remember { mutableStateOf(false) }
    var anchorBounds by remember { mutableStateOf(Rect.Zero) }
    var hasAnchor by remember { mutableStateOf(false) }

    // 外接键盘或模拟器键盘：用于展示 Enter 发送提示，并把回车键接入发送
    val configuration = LocalConfiguration.current
    val hasHardwareKeyboard = configuration.keyboard != Configuration.KEYBOARD_NOKEYS &&
        configuration.hardKeyboardHidden != Configuration.HARDKEYBOARDHIDDEN_YES
    val submit = { if (!state.streaming) vm.send() }
    // 输入框保留光标位置：Shift + Enter 在光标处插入换行（而不是依赖系统对组合键的处理）
    var input by remember { mutableStateOf(TextFieldValue(state.draft)) }
    LaunchedEffect(state.draft) {
        if (state.draft != input.text) {
            input = TextFieldValue(state.draft)
        }
    }

    /** 截取当前应用界面作为图片附件；随后可在输入框补充问题一起发送。 */
    val captureForQuestion = {
        try {
            val w = view.width
            val h = view.height
            if (w <= 0 || h <= 0) {
                vm.notify("当前界面尚未就绪，无法截图")
            } else {
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = AndroidCanvas(bitmap)
                view.draw(canvas)
                vm.importScreenshot(bitmap)
            }
        } catch (t: Throwable) {
            vm.notify("截图失败：${t.message ?: t.javaClass.simpleName}")
        }
    }

    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 840.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            if (profile == null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(cs.surfaceVariant)
                        .border(1.dp, cs.outline, RoundedCornerShape(12.dp))
                        .clickable { vm.openModelSettings(0) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "尚未配置模型，点击前往「模型设置」添加 API 或部署本地模型",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.secondary,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(AppIcons.ArrowRight, contentDescription = null, tint = cs.secondary, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.height(8.dp))
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .glassSurface(
                        shape = RoundedCornerShape(22.dp),
                        base = cs.surface,
                        border = cs.outline,
                    )
                    .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
            ) {
                if (state.doc.selection != null) {
                    val sel = state.doc.selection
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(8.dp)).background(cs.secondaryContainer).padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(AppIcons.FileText, contentDescription = null, tint = cs.onSecondaryContainer, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "已引用 ${state.doc.activeName.take(10)} · ${sel?.locator ?: ""}：${sel?.text?.replace('\n', ' ')?.take(40) ?: ""}",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            AppIcons.Close,
                            contentDescription = "取消引用",
                            tint = cs.onSecondaryContainer,
                            modifier = Modifier.size(14.dp).clickable { vm.clearDocSelection() },
                        )
                    }
                }
                if (state.pendingFiles.isNotEmpty()) {
                    FlowRow(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        state.pendingFiles.forEach { file ->
                            PendingFileChip(file, onRemove = { vm.removePending(file.id) })
                        }
                    }
                }
                BasicTextField(
                    value = input,
                    onValueChange = { v ->
                        input = v
                        vm.setDraft(v.text)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 42.dp)
                        .onPreviewKeyEvent { ev ->
                            if (ev.type == KeyEventType.KeyDown && (ev.key == Key.Enter || ev.key == Key.NumPadEnter)) {
                                // Shift / Alt + Enter 在光标处换行；Enter 与 Ctrl + Enter 直接发送
                                if (ev.isShiftPressed || ev.isAltPressed) {
                                    val cur = input
                                    val sel = cur.selection
                                    val newText = cur.text.replaceRange(sel.min, sel.max, "\n")
                                    input = TextFieldValue(newText, TextRange(sel.min + 1))
                                    vm.setDraft(newText)
                                    true
                                } else {
                                    submit()
                                    true
                                }
                            } else {
                                false
                            }
                        },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
                    cursorBrush = SolidColor(cs.secondary),
                    maxLines = 6,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submit() }),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.TopStart) {
                            if (state.draft.isEmpty()) {
                                Text(
                                    when {
                                        profile == null -> "配置模型后即可开始对话…"
                                        state.pendingFiles.isNotEmpty() -> "可以补充说明，或直接发送附件…"
                                        else -> "今天你想做些什么？输入问题开始对话…"
                                    },
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = cs.onSurfaceVariant.copy(alpha = 0.6f),
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                            inner()
                        }
                    },
                )
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .onGloballyPositioned { coords: LayoutCoordinates ->
                                anchorBounds = coords.boundsInWindow()
                                hasAnchor = true
                            },
                    ) {
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(50))
                                .background(if (menuOpen) cs.secondaryContainer else cs.surfaceVariant)
                                .clickable(enabled = !state.importingFile) { menuOpen = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = AppIcons.Plus,
                                contentDescription = "添加文件与更多",
                                tint = if (menuOpen) cs.onSecondaryContainer else cs.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        if (menuOpen && hasAnchor) {
                            PlusMenuPopup(
                                anchor = anchorBounds,
                                widthClass = widthClass,
                                state = state,
                                vm = vm,
                                onDismiss = { menuOpen = false },
                                onPickFile = {
                                    menuOpen = false
                                    filePicker.launch(arrayOf("*/*"))
                                },
                                onCapture = {
                                    menuOpen = false
                                    captureForQuestion()
                                },
                                onPickLocalSkill = {
                                    menuOpen = false
                                    skillPicker.launch(arrayOf("*/*"))
                                },
                            )
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    if (profile != null) {
                        EffortInline(vm, profile)
                    }
                    if (profile != null) {
                        WebSearchChip(state, vm)
                    }
                    Spacer(Modifier.width(4.dp))
                    Row(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (profile != null) {
                            ComposerModelChip(state, vm, profile, widthClass)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    if (state.streaming) {
                        Box(
                            Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(50))
                                .background(cs.primary)
                                .clickable { vm.stop() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(AppIcons.Stop, contentDescription = "停止生成", tint = cs.onPrimary, modifier = Modifier.size(16.dp))
                        }
                    } else {
                        val canSend = (state.draft.isNotBlank() || state.pendingFiles.isNotEmpty()) && profile != null
                        Box(
                            Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(50))
                                .background(if (canSend) cs.primary else cs.surfaceVariant)
                                .clickable(enabled = canSend) { vm.send() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = AppIcons.ArrowUp,
                                contentDescription = "发送",
                                tint = if (canSend) cs.onPrimary else cs.onSurfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (hasHardwareKeyboard) {
                    Text(
                        "Enter 发送 · Shift + Enter 换行 · Ctrl + / 快捷键",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant.copy(alpha = 0.85f),
                    )
                    Spacer(Modifier.height(2.dp))
                }
                Text(
                    "内容由 AI 生成，请核实重要信息",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant.copy(alpha = 0.65f),
                )
            }
        }
    }
}

// ---------- 加号弹层（WorkBuddy 风格多级菜单） ----------

private enum class PlusSub(val title: String) {
    GROUP_FILES("引用分组文件"),
    MODE("模式"),
    EXPERTS("专家"),
    SKILLS("技能"),
    CONNECTORS("连接器"),
}

@Composable
private fun PlusMenuPopup(
    anchor: Rect,
    widthClass: WidthClass,
    state: AppUiState,
    vm: AppViewModel,
    onDismiss: () -> Unit,
    onPickFile: () -> Unit,
    onCapture: () -> Unit,
    onPickLocalSkill: () -> Unit,
) {
    val density = LocalDensity.current
    val compact = widthClass == WidthClass.COMPACT
    var sub by remember { mutableStateOf<PlusSub?>(null) }
    val gapPx = with(density) { 8.dp.roundToPx() }
    val provider = remember(density) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val x = (anchorBounds.left).coerceIn(gapPx, (windowSize.width - popupContentSize.width - gapPx).coerceAtLeast(gapPx))
                val y = (anchorBounds.top - popupContentSize.height - gapPx).coerceAtLeast(gapPx)
                return IntOffset(x, y)
            }
        }
    }
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    Popup(
        popupPositionProvider = provider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, dismissOnClickOutside = true, dismissOnBackPress = true),
    ) {
        Row(
            Modifier
                .shadow(22.dp, shape)
                .glassSurface(shape = shape, base = cs.surface, border = cs.outline, overlay = true)
                .padding(6.dp),
            verticalAlignment = Alignment.Top,
        ) {
            val mainWidth = if (compact) 282.dp else 232.dp
            if (!compact || sub == null) {
                Column(Modifier.width(mainWidth).padding(vertical = 2.dp)) {
                    PlusMenuItem(AppIcons.Paperclip, "上传文件", onClick = onPickFile, hint = "自动识别文档")
                    PlusMenuItem(
                        icon = AppIcons.AtSign,
                        label = "引用分组文件",
                        onClick = { sub = PlusSub.GROUP_FILES },
                        selected = sub == PlusSub.GROUP_FILES,
                        showChevron = true,
                    )
                    PlusMenuItem(AppIcons.Crop, "截图提问", onClick = onCapture)
                    MenuDivider()
                    PlusMenuItem(
                        icon = AppIcons.Sliders,
                        label = "模式",
                        onClick = { sub = PlusSub.MODE },
                        selected = sub == PlusSub.MODE,
                        showChevron = true,
                        hint = if (state.currentConversation?.askOnly == true) "仅问答" else null,
                    )
                    PlusMenuItem(
                        icon = AppIcons.Expert,
                        label = "专家",
                        onClick = { sub = PlusSub.EXPERTS },
                        selected = sub == PlusSub.EXPERTS,
                        showChevron = true,
                    )
                    PlusMenuItem(
                        icon = AppIcons.Wand,
                        label = "技能",
                        onClick = { sub = PlusSub.SKILLS },
                        selected = sub == PlusSub.SKILLS,
                        showChevron = true,
                    )
                    PlusMenuItem(
                        icon = AppIcons.Plug,
                        label = "连接器",
                        onClick = { sub = PlusSub.CONNECTORS },
                        selected = sub == PlusSub.CONNECTORS,
                        showChevron = true,
                    )
                }
            }
            if (sub != null) {
                val subWidth = if (compact) 282.dp else 326.dp
                Column(Modifier.width(subWidth)) {
                    if (compact) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { sub = null }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(AppIcons.ChevronLeft, contentDescription = "返回", tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(sub!!.title, style = MaterialTheme.typography.labelLarge, color = cs.onSurface)
                        }
                    }
                    when (sub) {
                        PlusSub.GROUP_FILES -> GroupFilesPanel(state, vm, onDismiss)
                        PlusSub.MODE -> ModePanel(state, vm)
                        PlusSub.EXPERTS -> ExpertsPanel(state, vm, onDismiss)
                        PlusSub.SKILLS -> SkillsPanel(state, vm, onPickLocalSkill, onDismiss)
                        PlusSub.CONNECTORS -> ConnectorsPanel(state, vm, onDismiss)
                        null -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 5.dp)
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant),
    )
}

@Composable
private fun PlusMenuItem(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    selected: Boolean = false,
    showChevron: Boolean = false,
    hint: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) cs.surfaceVariant else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) cs.secondary else cs.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface, modifier = Modifier.weight(1f))
        if (hint != null) {
            Text(hint, style = MaterialTheme.typography.labelSmall, color = cs.secondary, modifier = Modifier.padding(end = 4.dp))
        }
        if (showChevron) {
            Icon(AppIcons.ChevronRight, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun MenuSearchField(value: String, onValueChange: (String) -> Unit, placeholder: String) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(cs.surfaceVariant)
            .border(1.dp, cs.outlineVariant, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Search, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant.copy(alpha = 0.7f))
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = cs.onSurface),
                cursorBrush = SolidColor(cs.secondary),
            )
        }
        if (value.isNotEmpty()) {
            Icon(
                imageVector = AppIcons.Close,
                contentDescription = "清空搜索",
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(14.dp).clickable { onValueChange("") },
            )
        }
    }
}

@Composable
private fun MenuFooterRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = cs.secondary, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
    }
}

@Composable
private fun MenuHintText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

@Composable
private fun SkillsPanel(state: AppUiState, vm: AppViewModel, onPickLocalSkill: () -> Unit, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    val all = remember(state.customSkills) { BUILTIN_SKILLS + state.customSkills }
    val filtered = if (query.isBlank()) all else all.filter {
        it.name.contains(query, ignoreCase = true) || it.tag.contains(query, ignoreCase = true) || it.desc.contains(query, ignoreCase = true)
    }
    val appliedPrompt = state.currentConversation?.systemPrompt.orEmpty()
    Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
        MenuSearchField(query, { query = it }, "搜索技能")
        Column(
            Modifier.fillMaxWidth().heightIn(max = 286.dp).verticalScroll(rememberScrollState()),
        ) {
            if (filtered.isEmpty()) {
                MenuHintText("没有匹配的技能，换个关键词试试")
            }
            filtered.forEach { skill ->
                val applied = appliedPrompt == skill.prompt
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            vm.applySkill(skill)
                            onDismiss()
                        }
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SkillBadge(skill, size = 30.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                skill.name,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (skill.local) {
                                Spacer(Modifier.width(6.dp))
                                Text("本地", style = MaterialTheme.typography.labelSmall, color = cs.secondary)
                            }
                        }
                        Text(
                            skill.desc,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (applied) {
                        Spacer(Modifier.width(6.dp))
                        Icon(AppIcons.Check, contentDescription = "已应用", tint = cs.secondary, modifier = Modifier.size(15.dp))
                    }
                }
            }
        }
        MenuDivider()
        MenuFooterRow(AppIcons.Upload, "从本地添加技能", onPickLocalSkill)
        MenuFooterRow(AppIcons.Settings, "管理技能") {
            vm.openExtension(0)
            onDismiss()
        }
    }
}

@Composable
private fun ExpertsPanel(state: AppUiState, vm: AppViewModel, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    val filtered = if (query.isBlank()) BUILTIN_EXPERTS else BUILTIN_EXPERTS.filter {
        it.name.contains(query, ignoreCase = true) || it.tag.contains(query, ignoreCase = true) || it.desc.contains(query, ignoreCase = true)
    }
    val appliedPrompt = state.currentConversation?.systemPrompt.orEmpty()
    Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
        MenuSearchField(query, { query = it }, "搜索专家")
        Column(
            Modifier.fillMaxWidth().heightIn(max = 286.dp).verticalScroll(rememberScrollState()),
        ) {
            if (filtered.isEmpty()) {
                MenuHintText("没有匹配的专家，可到扩展中心查看全部")
            }
            filtered.forEach { expert ->
                val applied = appliedPrompt == expert.prompt
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            vm.applySkill(expert)
                            onDismiss()
                        }
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SkillBadge(expert, size = 30.dp, circular = true)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            expert.name,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            expert.desc,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (applied) {
                        Spacer(Modifier.width(6.dp))
                        Icon(AppIcons.Check, contentDescription = "已应用", tint = cs.secondary, modifier = Modifier.size(15.dp))
                    }
                }
            }
        }
        MenuDivider()
        MenuFooterRow(AppIcons.ArrowUpRight, "召唤更多专家") {
            vm.openExtension(1)
            onDismiss()
        }
    }
}

@Composable
private fun ModePanel(state: AppUiState, vm: AppViewModel) {
    val cs = MaterialTheme.colorScheme
    val askOnly = state.currentConversation?.askOnly == true
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text(
            if (askOnly) "当前为仅问答模式：只直接回答你的问题，不主动规划多步任务或执行操作。"
            else "当前为默认模式，可高效执行并完成任务。",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
        )
        MenuDivider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("仅问答", style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
            Spacer(Modifier.width(6.dp))
            Text("Ask", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Switch(
                checked = askOnly,
                onCheckedChange = { vm.setAskOnly(it) },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = cs.onSecondary,
                    checkedTrackColor = cs.secondary,
                    checkedBorderColor = cs.secondary,
                    uncheckedThumbColor = cs.onSurfaceVariant,
                    uncheckedTrackColor = cs.surfaceVariant,
                    uncheckedBorderColor = cs.outline,
                ),
            )
        }
    }
}

@Composable
private fun GroupFilesPanel(state: AppUiState, vm: AppViewModel, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val conv = state.currentConversation
    val project = conv?.project.orEmpty()
    val files = if (project.isBlank()) emptyList() else state.conversations
        .filter { it.project == project }
        .flatMap { c -> c.messages.flatMap { it.attachments } }
        .distinctBy { it.id }
    Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("引用分组文件", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
            if (project.isNotBlank()) {
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(cs.secondaryContainer).padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(project, style = MaterialTheme.typography.labelSmall, color = cs.onSecondaryContainer, maxLines = 1)
                }
            }
        }
        when {
            project.isBlank() -> MenuHintText("当前会话尚未归入分组。先到「项目」页把会话归入分组，这里会列出该分组会话引用过的文件。")
            files.isEmpty() -> MenuHintText("分组「$project」中的会话还没有引用过文件。可在资料库上传文件并附加到该分组的会话后再来引用。")
            else -> Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                files.forEach { ref ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                vm.quoteAttachment(ref)
                                onDismiss()
                            }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(fileKindIcon(ref.kind), contentDescription = null, tint = cs.secondary, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(ref.name, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${ref.kind.label} · ${formatBytes(ref.size)}" + if (ref.chars > 0) " · ${ref.chars} 字" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        MenuDivider()
        MenuFooterRow(AppIcons.Book, "打开资料库") {
            vm.navigate(Destination.LIBRARY)
            onDismiss()
        }
    }
}

@Composable
private fun ConnectorsPanel(state: AppUiState, vm: AppViewModel, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val activeId = state.activeProfile?.id
    Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
        Text(
            "连接器",
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        )
        if (state.profiles.isEmpty()) {
            MenuHintText("还没有模型配置。在「模型设置」中新增 API 调用或部署本地模型后，即可在会话中切换。")
        } else {
            Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                state.profiles.forEach { p ->
                    val active = p.id == activeId
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                vm.selectProfileForConversation(p.id)
                                onDismiss()
                            }
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(cs.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (p.isLocal) AppIcons.Chip else AppIcons.Server,
                                contentDescription = null,
                                tint = cs.secondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    p.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (p.isLocal) {
                                    Spacer(Modifier.width(5.dp))
                                    Box(
                                        Modifier.clip(RoundedCornerShape(50)).background(cs.secondaryContainer).padding(horizontal = 5.dp, vertical = 1.dp),
                                    ) {
                                        Text("本地", style = MaterialTheme.typography.labelSmall, color = cs.onSecondaryContainer)
                                    }
                                }
                            }
                            Text(
                                if (p.isLocal) "本地模型 · ${p.model}" else p.model.ifBlank { p.baseUrl },
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val (statusColor, statusText) = when (p.lastTestOk) {
                            true -> cs.secondary to "可用"
                            false -> cs.error to "失败"
                            null -> cs.onSurfaceVariant to "未测"
                        }
                        Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(statusColor))
                        Spacer(Modifier.width(4.dp))
                        Text(statusText, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        if (active) {
                            Spacer(Modifier.width(6.dp))
                            Icon(AppIcons.Check, contentDescription = "使用中", tint = cs.secondary, modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }
        }
        MenuDivider()
        MenuFooterRow(AppIcons.Plus, "新增连接") {
            vm.openNewConnection()
            onDismiss()
        }
        MenuFooterRow(AppIcons.Server, "模型设置") {
            vm.openModelSettings(0)
            onDismiss()
        }
        MenuFooterRow(AppIcons.Settings, "管理连接器") {
            vm.openExtension(2)
            onDismiss()
        }
    }
}

// ---------- 输入区子控件 ----------

@Composable
private fun EffortInline(vm: AppViewModel, profile: ProviderProfile) {
    if (profile.isLocal) {
        // 本地模型思考开关 + 低 / 中 / 高 思考等级
        val lcs = MaterialTheme.colorScheme
        val thinking = profile.reasoning
        val level = localEffortOf(profile.defaultEffort)
        var expanded by remember { mutableStateOf(false) }
        Box {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable { expanded = true }
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (thinking) lcs.secondary else lcs.onSurfaceVariant.copy(alpha = 0.55f)),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "思考 · ${if (thinking) level.chip else "关"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = lcs.onSurfaceVariant,
                )
                Spacer(Modifier.width(2.dp))
                Icon(AppIcons.ChevronDown, contentDescription = null, tint = lcs.onSurfaceVariant, modifier = Modifier.size(14.dp))
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                LOCAL_EFFORTS.forEach { e ->
                    DropdownMenuItem(
                        text = { Text("思考等级 · ${e.label}") },
                        trailingIcon = {
                            if (thinking && level == e) {
                                Icon(AppIcons.Check, contentDescription = "已选", tint = lcs.secondary, modifier = Modifier.size(16.dp))
                            }
                        },
                        onClick = {
                            expanded = false
                            vm.updateProfileSettings(profile.id) { it.copy(reasoning = true, defaultEffort = e) }
                        },
                    )
                }
                if (profile.allowDisableReasoning) {
                    ThinDivider(Modifier.padding(vertical = 4.dp))
                    DropdownMenuItem(
                        text = { Text(if (thinking) "关闭思考" else "保持关闭") },
                        onClick = {
                            expanded = false
                            vm.updateProfileSettings(profile.id) { it.copy(reasoning = false) }
                        },
                    )
                }
            }
        }
        return
    }
    if (!profile.reasoning && !profile.allowDisableReasoning) return
    val cs = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    val thinking = profile.reasoning
    Box {
        Row(
            Modifier.clip(RoundedCornerShape(50)).clickable { expanded = true }.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (thinking) cs.secondary else cs.onSurfaceVariant.copy(alpha = 0.55f)),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "思考 · ${if (thinking) profile.defaultEffort.chip else "关"}",
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            Spacer(Modifier.width(2.dp))
            Icon(AppIcons.ChevronDown, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(14.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (thinking) {
                DropdownMenuItem(
                    text = { Text("自动（请求层默认值）") },
                    trailingIcon = {
                        if (profile.defaultEffort == Effort.AUTO) {
                            Icon(AppIcons.Check, contentDescription = "已选", tint = cs.secondary, modifier = Modifier.size(16.dp))
                        }
                    },
                    onClick = {
                        expanded = false
                        vm.updateProfileSettings(profile.id) { it.copy(defaultEffort = Effort.AUTO) }
                    },
                )
            }
            Effort.FIVE.filter { it in profile.supportedEfforts }.forEach { e ->
                DropdownMenuItem(
                    text = { Text("思考强度 · ${e.label}") },
                    trailingIcon = {
                        if (thinking && profile.defaultEffort == e) {
                            Icon(AppIcons.Check, contentDescription = "已选", tint = cs.secondary, modifier = Modifier.size(16.dp))
                        }
                    },
                    onClick = {
                        expanded = false
                        vm.updateProfileSettings(profile.id) { it.copy(reasoning = true, defaultEffort = e) }
                    },
                )
            }
            if (profile.allowDisableReasoning) {
                ThinDivider(Modifier.padding(vertical = 4.dp))
                DropdownMenuItem(
                    text = { Text(if (thinking) "关闭思考" else "开启思考（按默认强度）") },
                    onClick = {
                        expanded = false
                        vm.updateProfileSettings(profile.id) { it.copy(reasoning = !thinking) }
                    },
                )
            }
        }
    }
}

/** 输入区「联网」胶囊：控制当前会话是否在提问前先做联网检索。 */
@Composable
private fun WebSearchChip(state: AppUiState, vm: AppViewModel) {
    val cs = MaterialTheme.colorScheme
    val on = state.currentConversation?.webSearch == true
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (on) cs.secondaryContainer else Color.Transparent)
            .clickable { vm.setWebSearch(!on) }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = AppIcons.Globe,
            contentDescription = "联网搜索",
            tint = if (on) cs.onSecondaryContainer else cs.onSurfaceVariant,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            "联网",
            style = MaterialTheme.typography.labelMedium,
            color = if (on) cs.onSecondaryContainer else cs.onSurfaceVariant,
        )
    }
}

@Composable
private fun ComposerModelChip(
    state: AppUiState,
    vm: AppViewModel,
    profile: ProviderProfile,
    widthClass: WidthClass,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    var previewId by remember { mutableStateOf(profile.id) }
    LaunchedEffect(expanded) { if (expanded) previewId = profile.id }
    val preview = state.profiles.firstOrNull { it.id == previewId } ?: profile
    val showDetail = widthClass != WidthClass.COMPACT && state.profiles.isNotEmpty()

    Box(modifier) {
        Row(
            Modifier.clip(RoundedCornerShape(50)).clickable { expanded = true }.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(cs.secondary))
            Spacer(Modifier.width(6.dp))
            Text(
                if (profile.isLocal) profile.name.ifBlank { profile.displayName } else profile.model.ifBlank { profile.displayName },
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 170.dp).weight(1f, fill = false),
            )
            Spacer(Modifier.width(2.dp))
            Icon(AppIcons.ChevronDown, contentDescription = "切换模型", tint = cs.onSurfaceVariant, modifier = Modifier.size(14.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Row(Modifier.height(IntrinsicSize.Min)) {
                Column(Modifier.width(264.dp).padding(vertical = 4.dp)) {
                    Text(
                        "选择模型",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                    state.profiles.forEach { p ->
                        val active = p.id == profile.id
                        val isPreview = p.id == previewId
                        val interaction = remember(p.id) { MutableInteractionSource() }
                        val hovered by interaction.collectIsHoveredAsState()
                        LaunchedEffect(hovered) { if (hovered) previewId = p.id }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .hoverable(interaction)
                                .clickable(
                                    interactionSource = interaction,
                                    indication = LocalIndication.current,
                                ) {
                                    expanded = false
                                    vm.selectProfileForConversation(p.id)
                                }
                                .background(if (isPreview) cs.surfaceVariant else Color.Transparent)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        p.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (p.isLocal) {
                                        Spacer(Modifier.width(5.dp))
                                        Box(
                                            Modifier.clip(RoundedCornerShape(50)).background(cs.secondaryContainer).padding(horizontal = 5.dp, vertical = 1.dp),
                                        ) {
                                            Text("本地", style = MaterialTheme.typography.labelSmall, color = cs.onSecondaryContainer)
                                        }
                                    }
                                }
                                if (p.model.isNotBlank() && p.model != p.displayName) {
                                    Text(
                                        if (p.isLocal) "本地模型 · ${p.model}" else p.model,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(
                                formatTokens(p.contextInput),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                            if (active) {
                                Spacer(Modifier.width(6.dp))
                                Icon(AppIcons.Check, contentDescription = "使用中", tint = cs.secondary, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                    ThinDivider(Modifier.padding(vertical = 4.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                expanded = false
                                vm.openModelSettings(0)
                            }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("打开模型设置（API 调用 / 本地模型）", style = MaterialTheme.typography.bodyMedium, color = cs.secondary, modifier = Modifier.weight(1f))
                        Icon(AppIcons.ArrowRight, contentDescription = null, tint = cs.secondary, modifier = Modifier.size(16.dp))
                    }
                }
                if (showDetail) {
                    Box(Modifier.width(1.dp).fillMaxHeight().background(cs.outlineVariant))
                    ModelDetailCard(vm, preview, active = preview.id == profile.id)
                }
            }
        }
    }
}

@Composable
private fun ModelDetailCard(vm: AppViewModel, profile: ProviderProfile, active: Boolean) {
    val cs = MaterialTheme.colorScheme
    val thinking = profile.reasoning
    val context = profile.contextInput
    Column(
        Modifier
            .width(312.dp)
            .background(cs.surface)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                profile.displayName,
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (profile.isLocal) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(cs.secondaryContainer)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text("本地", style = MaterialTheme.typography.labelSmall, color = cs.onSecondaryContainer)
                }
                Spacer(Modifier.width(6.dp))
            }
            if (active) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(cs.secondaryContainer)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text("使用中", style = MaterialTheme.typography.labelSmall, color = cs.onSecondaryContainer)
                }
            }
        }
        if (profile.model.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                profile.model,
                style = MaterialTheme.typography.labelSmall,
                color = cs.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        val caps = buildList {
            if (profile.isLocal) add("本地推理 · 无需 API Key") else add("OpenAI 兼容")
            if (profile.toolCalling) add("工具调用")
            if (profile.vision) add("图片输入")
            if (profile.reasoning) add("思考模式")
        }.joinToString(" · ")
        Text(caps, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        ThinDivider()
        Spacer(Modifier.height(6.dp))

        // 思考开关（写回该配置，并即时影响请求与本会话）
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("思考模式", style = MaterialTheme.typography.labelMedium, color = cs.onSurface)
                Text(
                    when {
                        profile.isLocal && thinking -> "开启：按对话模板启用思考，并使用下方所选等级"
                        profile.isLocal -> "关闭：不启用思考（跳过思考模板，忽略等级）"
                        thinking && !profile.allowDisableReasoning -> "已锁定开启（配置不允许关闭思考）"
                        thinking -> "开启：按所选强度请求并展示思考过程"
                        else -> "关闭：以非思考方式请求（reasoning_effort=none 等）"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = thinking,
                enabled = if (thinking) profile.allowDisableReasoning else true,
                onCheckedChange = { on ->
                    vm.updateProfileSettings(profile.id) { it.copy(reasoning = on) }
                },
            )
        }

        if (profile.isLocal) {
            val localLevel = localEffortOf(profile.defaultEffort)
            Spacer(Modifier.height(8.dp))
            Text("思考等级", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            Spacer(Modifier.height(5.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LOCAL_EFFORTS.forEach { e ->
                    SettingChip(
                        text = e.label,
                        selected = thinking && localLevel == e,
                        enabled = thinking,
                        onClick = { vm.updateProfileSettings(profile.id) { it.copy(reasoning = true, defaultEffort = e) } },
                    )
                }
            }
            Text(
                "本地模型以对话模板开关思考，并按等级调整思考引导与生成长度预算：低=快速作答、中=适度分析、高=充分推理。关闭思考后等级不生效。",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant.copy(alpha = 0.8f),
                modifier = Modifier.padding(top = 6.dp),
            )
        } else {
            Spacer(Modifier.height(8.dp))
            Text("思考强度", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            Spacer(Modifier.height(5.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SettingChip(
                    text = "自动",
                    selected = thinking && profile.defaultEffort == Effort.AUTO,
                    enabled = thinking,
                    onClick = { vm.updateProfileSettings(profile.id) { it.copy(defaultEffort = Effort.AUTO) } },
                )
                Effort.FIVE.filter { it in profile.supportedEfforts }.forEach { e ->
                    SettingChip(
                        text = e.label,
                        selected = thinking && profile.defaultEffort == e,
                        enabled = thinking,
                        onClick = { vm.updateProfileSettings(profile.id) { it.copy(defaultEffort = e) } },
                    )
                }
            }
        }

        if (profile.isLocal) {
            val localKey = profile.localModelId.orEmpty()
            val localVlm = LocalPresets.byModelKey(localKey)?.kind == LocalModelKind.VLM ||
                vm.state.value.localModels.firstOrNull { it.modelKey == localKey }?.modelType == "VLM"
            Spacer(Modifier.height(10.dp))
            ThinDivider()
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("工具调用", style = MaterialTheme.typography.labelMedium, color = cs.onSurface)
                    Text(
                        if (profile.toolCalling) {
                            "开启：模型可调用本地工具（当前时间、计算器、右侧文档读写；会话开启联网且已配置搜索 Key 时含联网搜索）"
                        } else {
                            "关闭：不向模型提供工具，仅直接对话"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = profile.toolCalling,
                    onCheckedChange = { on ->
                        vm.updateProfileSettings(profile.id) { it.copy(toolCalling = on) }
                    },
                )
            }
            Text(
                "调用过程（工具名、参数与结果摘要）显示在回复的「思考过程」折叠区；支持 Qwen3 / Gemma 4 的工具调用格式。",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant.copy(alpha = 0.8f),
                modifier = Modifier.padding(top = 4.dp),
            )
            if (localVlm) {
                Spacer(Modifier.height(8.dp))
                ThinDivider()
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("图片输入", style = MaterialTheme.typography.labelMedium, color = cs.onSurface)
                        Text(
                            if (profile.vision) {
                                "开启：图片附件经 mmproj 多模态投影交给模型解析"
                            } else {
                                "关闭：图片附件只保留文件名占位，不解析内容"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = profile.vision,
                        onCheckedChange = { on ->
                            vm.updateProfileSettings(profile.id) { it.copy(vision = on) }
                        },
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Text("上下文长度", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(5.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val contextOptions = if (profile.isLocal) LOCAL_CONTEXT_OPTIONS else CONTEXT_OPTIONS
            contextOptions.forEach { (tokens, label) ->
                SettingChip(
                    text = label,
                    selected = context == tokens,
                    onClick = { vm.updateProfileSettings(profile.id) { it.copy(contextInput = tokens) } },
                )
            }
        }
        Text(
            "当前 ${formatTokens(context)} · 超出时自动省略较早的消息",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant.copy(alpha = 0.75f),
            modifier = Modifier.padding(top = 6.dp),
        )

        Spacer(Modifier.height(4.dp))
        ThinDivider()
        Spacer(Modifier.height(2.dp))
        DetailRow("最大输出", "${effectiveMaxOutput(profile.maxTokens, context)} tokens")
        DetailRow("采样温度", profile.temperature?.let { String.format(Locale.US, "%.1f", it) } ?: "自动推荐")
        DetailRow(
            label = if (profile.isLocal) "运行状态" else "连接状态",
            value = if (profile.isLocal) {
                when (profile.lastTestOk) {
                    true -> "本地已就绪"
                    false -> "上次试跑失败"
                    null -> "待试跑"
                }
            } else {
                when (profile.lastTestOk) {
                    true -> "可用"
                    false -> "上次测试失败"
                    null -> "未测试"
                }
            },
            valueColor = when (profile.lastTestOk) {
                true -> cs.secondary
                false -> cs.error
                null -> cs.onSurfaceVariant
            },
        )
        Spacer(Modifier.height(4.dp))
        Text(
            if (profile.isLocal) {
                val engineName = if (profile.localBackend == "LLAMA_SERVER") "llama-server" else "GenieX"
                "本地模型 ${profile.localModelId ?: profile.model} · 由 $engineName 运行"
            } else {
                profile.baseUrl
            },
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant.copy(alpha = 0.75f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (profile.isLocal) {
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(cs.secondaryContainer.copy(alpha = 0.55f))
                    .clickable { vm.openModelSettings(1) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(AppIcons.Chip, contentDescription = null, tint = cs.onSecondaryContainer, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "管理本地模型 · 部署 / 导入 GGUF / 卸载",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSecondaryContainer,
                    modifier = Modifier.weight(1f),
                )
                Icon(AppIcons.ChevronRight, contentDescription = null, tint = cs.onSecondaryContainer, modifier = Modifier.size(14.dp))
            }
        }
    }
}

private val LOCAL_CONTEXT_OPTIONS = listOf(2048 to "2K", 4096 to "4K", 8192 to "8K")

/** 让最后一条消息底部对齐视口的有限滚动偏移（远大于任意单条消息高度，且不会整数溢出）。 */
private const val BOTTOM_SCROLL_OFFSET = 1_000_000

@Composable
private fun SettingChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val bg = if (selected) cs.secondaryContainer else cs.surfaceVariant
    val fg = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant
    val border = if (selected) cs.secondary.copy(alpha = 0.55f) else cs.outline
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (enabled) bg else bg.copy(alpha = 0.5f))
            .border(1.dp, border.copy(alpha = if (enabled) 1f else 0.4f), RoundedCornerShape(50))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) fg else fg.copy(alpha = 0.4f),
            maxLines = 1,
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String, valueColor: Color = Color.Unspecified) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.labelMedium,
            color = if (valueColor == Color.Unspecified) cs.onSurface else valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 156.dp),
        )
    }
}

internal fun formatTokens(n: Int): String = when {
    n >= 1_048_576 && n % 1_048_576 == 0 -> "${n / 1_048_576}M"
    n >= 1000 && n % 1000 == 0 -> "${n / 1000}K"
    n >= 1024 && n % 1024 == 0 -> "${n / 1024}K"
    n >= 1000 -> "${n / 1000}K"
    else -> "$n"
}

@Composable
private fun PendingFileChip(file: AttachmentRef, onRemove: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(cs.surfaceVariant)
            .border(1.dp, cs.secondary.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .padding(start = 8.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(fileKindIcon(file.kind), contentDescription = null, tint = cs.secondary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(
            file.name,
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 150.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(formatBytes(file.size), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        Spacer(Modifier.width(2.dp))
        Box(
            Modifier.size(22.dp).clip(RoundedCornerShape(50)).clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(AppIcons.Close, contentDescription = "移除附件", tint = cs.onSurfaceVariant, modifier = Modifier.size(12.dp))
        }
    }
}

@Composable
private fun SentFileChip(file: AttachmentRef) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(cs.surface)
            .border(1.dp, cs.outlineVariant, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(fileKindIcon(file.kind), contentDescription = null, tint = cs.secondary, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            file.kind.label,
            style = MaterialTheme.typography.labelSmall,
            color = cs.secondary,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            file.name,
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 180.dp),
        )
    }
}
