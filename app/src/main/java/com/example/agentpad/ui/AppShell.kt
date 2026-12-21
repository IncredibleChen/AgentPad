package com.example.agentpad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.agentpad.AppUiState
import com.example.agentpad.AppViewModel
import com.example.agentpad.Destination
import com.example.agentpad.data.Conversation
import com.example.agentpad.data.LocalBackend
import com.example.agentpad.data.LocalPhase
import com.example.agentpad.data.formatEta
import com.example.agentpad.data.localEffortOf
import com.example.agentpad.data.formatSpeed
import com.example.agentpad.data.formatStorage
import com.example.agentpad.data.isBusy
import com.example.agentpad.ui.theme.AgentPadTheme
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class WidthClass { COMPACT, MEDIUM, EXPANDED }

@Composable
fun AppRoot(vm: AppViewModel) {
    val state by vm.state.collectAsState()
    val width = LocalConfiguration.current.screenWidthDp
    val widthClass = remember(width) {
        when {
            width >= 840 -> WidthClass.EXPANDED
            width >= 600 -> WidthClass.MEDIUM
            else -> WidthClass.COMPACT
        }
    }
    var shortcutsOpen by remember { mutableStateOf(false) }
    var drawerToggle by remember { mutableStateOf(0) }
    // 根容器持有焦点：切换页面后输入焦点被移除时仍能接收到全局快捷键
    val rootFocus = remember { FocusRequester() }
    LaunchedEffect(state.destination) {
        runCatching { rootFocus.requestFocus() }
    }
    AgentPadTheme(mode = state.settings.theme, liquidGlass = state.settings.liquidGlass) {
        val cs = MaterialTheme.colorScheme
        Box(
            Modifier
                .fillMaxSize()
                .background(cs.background)
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val key = ev.key
                    // Esc：正在生成时立即停止；其余情况交给子组件 / 系统处理
                    if (key == Key.Escape) {
                        return@onPreviewKeyEvent if (state.streaming) {
                            vm.stop()
                            true
                        } else {
                            false
                        }
                    }
                    val ctrl = ev.isCtrlPressed || ev.isMetaPressed
                    if (!ctrl || ev.isAltPressed) return@onPreviewKeyEvent false
                    when (key) {
                        Key.N -> {
                            vm.newConversation()
                            true
                        }
                        Key.B -> when (widthClass) {
                            WidthClass.COMPACT -> {
                                drawerToggle++
                                true
                            }
                            WidthClass.EXPANDED -> {
                                if (state.destination == Destination.CHAT) {
                                    vm.toggleAux()
                                    true
                                } else {
                                    false
                                }
                            }
                            else -> false
                        }
                        Key.W -> {
                            if (state.destination == Destination.CHAT) {
                                state.currentConversation?.let { vm.setWebSearch(!it.webSearch) }
                                true
                            } else {
                                false
                            }
                        }
                        Key.Slash -> {
                            shortcutsOpen = !shortcutsOpen
                            true
                        }
                        Key.Comma -> {
                            vm.navigate(Destination.SETTINGS)
                            true
                        }
                        Key.One -> {
                            vm.navigate(Destination.CHAT)
                            true
                        }
                        Key.Two -> {
                            vm.openModelSettings(0)
                            true
                        }
                        Key.Three -> {
                            vm.navigate(Destination.EXPERTS)
                            true
                        }
                        Key.Four -> {
                            vm.navigate(Destination.LIBRARY)
                            true
                        }
                        Key.Five -> {
                            vm.navigate(Destination.SCHEDULED)
                            true
                        }
                        Key.Six -> {
                            vm.navigate(Destination.SETTINGS)
                            true
                        }
                        else -> false
                    }
                }
                .focusRequester(rootFocus)
                .focusable(),
        ) {
            when (widthClass) {
                WidthClass.COMPACT -> CompactShell(state, vm, drawerToggle = drawerToggle)
                WidthClass.MEDIUM -> Row(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                    RailContent(state, vm)
                    PaneDivider()
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        AppBody(state, vm, widthClass, onOpenDrawer = null)
                    }
                }
                WidthClass.EXPANDED -> {
                    val totalW = LocalConfiguration.current.screenWidthDp.toFloat()
                    val rightPanelVisible = state.destination == Destination.CHAT && state.auxOpen
                    val rawRight = if (rightPanelVisible) state.rightPaneDp.coerceIn(280f, 720f) else 0f
                    val leftWidth = state.leftPaneDp.coerceIn(200f, 420f)
                        .coerceAtMost((totalW - rawRight - 360f).coerceAtLeast(200f))
                    val maxRight = (totalW - leftWidth - 360f).coerceIn(280f, 720f)
                    val rightWidth = state.rightPaneDp.coerceIn(280f, maxRight)
                    Row(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                        SidebarContent(state, vm, Modifier.width(leftWidth.dp).fillMaxHeight())
                        ResizablePaneDivider(
                            onDrag = { deltaDp ->
                                val reserve = if (rightPanelVisible) rightWidth else 0f
                                val maxLeft = (totalW - reserve - 360f).coerceIn(200f, 420f)
                                vm.adjustLeftPaneWidth(deltaDp, 200f, maxLeft)
                            },
                            onDragEnd = { vm.persistPaneWidths() },
                        )
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            AppBody(state, vm, widthClass, onOpenDrawer = null)
                        }
                        if (rightPanelVisible) {
                            ResizablePaneDivider(
                                onDrag = { deltaDp ->
                                    val maxRightNow = (totalW - leftWidth - 360f).coerceIn(280f, 720f)
                                    vm.adjustRightPaneWidth(deltaDp, 280f, maxRightNow)
                                },
                                onDragEnd = { vm.persistPaneWidths() },
                            )
                            AuxPanel(state, vm, Modifier.width(rightWidth.dp).fillMaxHeight())
                        }
                    }
                }
            }
            if (widthClass != WidthClass.EXPANDED && state.destination == Destination.CHAT && state.auxOpen) {
                Box(Modifier.fillMaxSize().background(cs.background).statusBarsPadding().navigationBarsPadding()) {
                    AuxPanel(state, vm, Modifier.fillMaxSize(), onClose = { vm.closeAux() })
                }
            }
            LocalDeployMiniBar(state, vm)
        }
        if (shortcutsOpen) {
            ShortcutHelpDialog(onDismiss = { shortcutsOpen = false })
        }
        state.toolConfirm?.let { request ->
            ToolConfirmDialog(
                request = request,
                onAllow = { vm.respondToolConfirm(true) },
                onDeny = { vm.respondToolConfirm(false) },
                onTrustAll = { vm.trustAndAutoExecuteAll() },
            )
        }
    }
}

/** 离开本地模型页时的下载 / 导入迷你进度条：显示实时进度、网速与剩余时间，点击返回并展开下载卡。 */
@Composable
private fun LocalDeployMiniBar(state: AppUiState, vm: AppViewModel) {
    val draft = state.localDeploy
    val running = draft.phase == LocalPhase.DOWNLOADING || draft.phase == LocalPhase.IMPORTING
    if (!running) return
    // 本地模型页内已有内联进度卡（展开或收起），不重复显示浮层
    if (state.destination == Destination.API && state.modelTab == 1) return
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 86.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Row(
            Modifier
                .widthIn(max = 440.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(cs.surface)
                .border(1.dp, cs.secondary.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                .clickable {
                    vm.setLocalDeployCollapsed(false)
                    vm.openModelSettings(1)
                }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(AppIcons.Download, contentDescription = null, tint = cs.secondary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        draft.targetName.ifBlank { if (draft.phase == LocalPhase.DOWNLOADING) "正在下载本地模型" else "正在导入本地模型" },
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "${(draft.progress * 100).toInt().coerceIn(0, 100)}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.secondary,
                    )
                }
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { draft.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                    color = cs.secondary,
                    trackColor = cs.surfaceVariant,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    buildString {
                        append(if (draft.phase == LocalPhase.DOWNLOADING) "下载中" else "导入中")
                        if (draft.speedBytes > 0L) append(" · ${formatSpeed(draft.speedBytes)}")
                        draft.etaSeconds()?.let { append(" · 剩余 ${formatEta(it)}") }
                        append(" · 点击查看")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(AppIcons.ArrowUpRight, contentDescription = "查看下载进度", tint = cs.onSurfaceVariant, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun PaneDivider() {
    Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)))
}

/** 可拖动的栏间分隔线：长按后左右拖动调整左右两栏宽度，拖动时高亮。 */
@Composable
private fun ResizablePaneDivider(onDrag: (Float) -> Unit, onDragEnd: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    var dragging by remember { mutableStateOf(false) }
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    Box(
        Modifier
            .width(11.dp)
            .fillMaxHeight()
            .pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        dragging = true
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDragCancel = {
                        dragging = false
                        currentOnDragEnd()
                    },
                    onDragEnd = {
                        dragging = false
                        currentOnDragEnd()
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        currentOnDrag(dragAmount.x / density.density)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .width(if (dragging) 4.dp else 1.dp)
                .fillMaxHeight()
                .background(if (dragging) cs.secondary else cs.outline.copy(alpha = 0.65f)),
        )
    }
}

@Composable
private fun CompactShell(state: AppUiState, vm: AppViewModel, drawerToggle: Int = 0) {
    val cs = MaterialTheme.colorScheme
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    // Ctrl + B：切换侧边栏抽屉
    LaunchedEffect(drawerToggle) {
        if (drawerToggle > 0) {
            if (drawerState.isClosed) drawerState.open() else drawerState.close()
        }
    }
    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerState = drawerState,
                modifier = Modifier.width(304.dp),
                drawerContainerColor = cs.surface,
                drawerContentColor = cs.onSurface,
            ) {
                SidebarContent(
                    state = state,
                    vm = vm,
                    modifier = Modifier.fillMaxSize(),
                    onNavigate = { scope.launch { drawerState.close() } },
                )
            }
        },
    ) {
        Box(Modifier.fillMaxSize().background(cs.background).statusBarsPadding().navigationBarsPadding()) {
            AppBody(state, vm, WidthClass.COMPACT, onOpenDrawer = { scope.launch { drawerState.open() } })
        }
    }
}

@Composable
private fun AppBody(state: AppUiState, vm: AppViewModel, widthClass: WidthClass, onOpenDrawer: (() -> Unit)?) {
    when (state.destination) {
        Destination.CHAT -> ChatScreen(state, vm, widthClass, onOpenDrawer)
        Destination.API -> ApiScreen(state, vm, widthClass, onOpenDrawer)
        Destination.SETTINGS -> SettingsScreen(state, vm, widthClass, onOpenDrawer)
        Destination.EXPERTS -> ExtensionScreen(state, vm, widthClass, onOpenDrawer)
        Destination.SCHEDULED -> ScheduledScreen(state, vm, widthClass, onOpenDrawer)
        Destination.LIBRARY -> LibraryScreen(state, vm, widthClass, onOpenDrawer)
        Destination.ASSISTANTS -> AssistantScreen(state, vm, widthClass, onOpenDrawer)
        Destination.PROJECTS -> ProjectsScreen(state, vm, widthClass, onOpenDrawer)
        Destination.DISCOVER -> DiscoverScreen(state, vm, widthClass, onOpenDrawer)
    }
}

@Composable
private fun SidebarContent(
    state: AppUiState,
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    onNavigate: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val savedDest = state.destination
    Column(modifier.background(cs.surface).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppMark(size = 32.dp)
            Spacer(Modifier.width(10.dp))
            Column {
                Text("AgentPad", style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
                Text("平板 AI 工作台", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(cs.primary)
                .clickable {
                    vm.newConversation()
                    onNavigate()
                }
                .padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = AppIcons.Plus,
                contentDescription = null,
                tint = cs.onPrimary,
                modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text("新建任务", style = MaterialTheme.typography.labelLarge, color = cs.onPrimary)
        }
        Spacer(Modifier.height(4.dp))
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            item {
                NavRow("专家 · 技能 · 连接器", AppIcons.Blocks, selected = savedDest == Destination.EXPERTS) {
                    vm.navigate(Destination.EXPERTS)
                    onNavigate()
                }
            }
            item {
                val enabled = state.tasks.count { it.enabled }
                NavRow(
                    title = "定时任务", icon = AppIcons.Alarm, selected = savedDest == Destination.SCHEDULED,
                    trailing = if (enabled > 0) enabled.toString() else null,
                ) {
                    vm.navigate(Destination.SCHEDULED)
                    onNavigate()
                }
            }
            item {
                NavRow(
                    title = "资料库", icon = AppIcons.Book, selected = savedDest == Destination.LIBRARY,
                    trailing = if (state.library.isNotEmpty()) state.library.size.toString() else null,
                ) {
                    vm.navigate(Destination.LIBRARY)
                    onNavigate()
                }
            }
            item {
                NavRow("助理", AppIcons.Robot, badge = "BETA", selected = savedDest == Destination.ASSISTANTS) {
                    vm.navigate(Destination.ASSISTANTS)
                    onNavigate()
                }
            }
            item {
                NavRow("项目", AppIcons.FolderStar, badge = "BETA", selected = savedDest == Destination.PROJECTS) {
                    vm.navigate(Destination.PROJECTS)
                    onNavigate()
                }
            }
            item {
                NavRow("发现", AppIcons.Compass, selected = savedDest == Destination.DISCOVER) {
                    vm.navigate(Destination.DISCOVER)
                    onNavigate()
                }
            }

            item { SectionLabel("最近") }
            val recent = state.conversations.filter { it.project.isBlank() }
            if (recent.isEmpty()) {
                item {
                    Text(
                        if (state.projects.isEmpty()) "暂无会话，点上方「新建任务」开始" else "未分组的会话为空",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                    )
                }
            }
            items(recent, key = { "recent_${it.id}" }) { conv ->
                ConversationRow(
                    conv = conv,
                    selected = conv.id == state.currentConversationId && savedDest == Destination.CHAT,
                    indented = false,
                    onClick = {
                        vm.selectConversation(conv.id)
                        onNavigate()
                    },
                    onDelete = { vm.deleteConversation(conv.id) },
                )
            }

            if (state.projects.isNotEmpty()) {
                item { SectionLabel("分组") }
                state.projects.forEach { project ->
                    val convs = state.conversations.filter { it.project == project }
                    val expanded = state.expandedProject == project
                    item(key = "proj_$project") {
                        ProjectGroupRow(
                            name = project,
                            count = convs.size,
                            expanded = expanded,
                            onClick = { vm.toggleProjectExpanded(project) },
                        )
                    }
                    if (expanded) {
                        if (convs.isEmpty()) {
                            item(key = "proj_empty_$project") {
                                Text(
                                    "暂无会话 · 在会话右侧「信息」里移入",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 26.dp, top = 4.dp, bottom = 6.dp, end = 8.dp),
                                )
                            }
                        }
                        items(convs, key = { "proj_${project}_${it.id}" }) { conv ->
                            ConversationRow(
                                conv = conv,
                                selected = conv.id == state.currentConversationId && savedDest == Destination.CHAT,
                                indented = true,
                                onClick = {
                                    vm.selectConversation(conv.id)
                                    onNavigate()
                                },
                                onDelete = { vm.deleteConversation(conv.id) },
                            )
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(6.dp)) }
            item { ThinDivider() }
            item { Spacer(Modifier.height(4.dp)) }
        }
        ThinDivider()
        Spacer(Modifier.height(6.dp))
        NavRow(
            title = "模型设置", icon = AppIcons.Server, selected = savedDest == Destination.API,
            trailing = if (state.profiles.isNotEmpty()) state.profiles.size.toString() else null,
        ) {
            vm.navigate(Destination.API)
            onNavigate()
        }
        NavRow("设置", AppIcons.Settings, selected = savedDest == Destination.SETTINGS) {
            vm.navigate(Destination.SETTINGS)
            onNavigate()
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable {
                    vm.navigate(Destination.SETTINGS)
                    onNavigate()
                }
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(28.dp).clip(RoundedCornerShape(50)).background(cs.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.User,
                    contentDescription = null,
                    tint = cs.onSecondaryContainer,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("本地用户", style = MaterialTheme.typography.labelMedium, color = cs.onSurface)
                Text("BYOK 个人版", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
            Icon(
                imageVector = AppIcons.Settings,
                contentDescription = "设置",
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 4.dp),
    )
}

@Composable
private fun ProjectGroupRow(name: String, count: Int, expanded: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (expanded) AppIcons.ChevronDown else AppIcons.ChevronRight,
            contentDescription = if (expanded) "收起" else "展开",
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(6.dp))
        Icon(
            imageVector = AppIcons.Folder,
            contentDescription = null,
            tint = cs.secondary,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            name,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text("$count", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
    }
}

@Composable
private fun ConversationRow(
    conv: Conversation,
    selected: Boolean,
    indented: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = if (indented) 14.dp else 0.dp, top = 1.dp, bottom = 1.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) cs.surfaceVariant else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) {
            Box(Modifier.size(6.dp).clip(RoundedCornerShape(50)).background(cs.secondary))
            Spacer(Modifier.width(7.dp))
        }
        Text(
            conv.title,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            relativeTime(conv.updatedAt),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant.copy(alpha = 0.8f),
            maxLines = 1,
        )
        Box(
            Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onDelete),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = AppIcons.Close,
                contentDescription = "删除会话",
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

private fun relativeTime(ts: Long): String {
    val diff = System.currentTimeMillis() - ts
    return when {
        diff < 60_000L -> "刚刚"
        diff < 3_600_000L -> "${diff / 60_000L}分钟前"
        diff < 86_400_000L -> "${diff / 3_600_000L}小时前"
        diff < 172_800_000L -> "昨天"
        else -> SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(ts))
    }
}

@Composable
private fun NavRow(
    title: String,
    icon: ImageVector,
    selected: Boolean,
    trailing: String? = null,
    badge: String? = null,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) cs.surfaceVariant else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(if (selected) cs.secondaryContainer else cs.surfaceVariant.copy(alpha = 0.75f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) cs.onSurface else cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (badge != null) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(cs.surfaceVariant)
                    .border(1.dp, cs.outline, RoundedCornerShape(50))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            ) {
                Text(badge, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(6.dp))
            Text(trailing, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun RailContent(state: AppUiState, vm: AppViewModel) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier
            .width(74.dp)
            .fillMaxHeight()
            .background(cs.surface)
            .verticalScroll(rememberScrollState())
            .padding(vertical = 10.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AppMark(size = 34.dp)
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(50)).background(cs.primary).clickable { vm.newConversation() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(AppIcons.Plus, contentDescription = "新建任务", tint = cs.onPrimary, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.height(8.dp))
        data class RailDest(val label: String, val icon: ImageVector, val dest: Destination)
        val items = listOf(
            RailDest("会话", AppIcons.Chat, Destination.CHAT),
            RailDest("扩展", AppIcons.Blocks, Destination.EXPERTS),
            RailDest("定时", AppIcons.Alarm, Destination.SCHEDULED),
            RailDest("资料", AppIcons.Book, Destination.LIBRARY),
            RailDest("助理", AppIcons.Robot, Destination.ASSISTANTS),
            RailDest("项目", AppIcons.FolderStar, Destination.PROJECTS),
            RailDest("发现", AppIcons.Compass, Destination.DISCOVER),
            RailDest("模型", AppIcons.Server, Destination.API),
            RailDest("设置", AppIcons.Settings, Destination.SETTINGS),
        )
        items.forEach { item ->
            RailItem(item.icon, item.label, state.destination == item.dest) { vm.navigate(item.dest) }
        }
        Spacer(Modifier.height(8.dp))
        Text("${state.profiles.size} 配置", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
    }
}

@Composable
private fun RailItem(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) cs.surfaceVariant else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(28.dp).clip(RoundedCornerShape(9.dp)).background(if (selected) cs.secondaryContainer else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = if (selected) cs.onSurface else cs.onSurfaceVariant)
    }
}

/** 右侧边栏：仅显示多开文件的标签与可编辑文档内容（不再包含会话信息）。 */
@Composable
private fun AuxPanel(
    state: AppUiState,
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
) {
    DocumentPanelContent(state, vm, modifier, onClose = onClose)
}
