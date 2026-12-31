package com.example.agentpad.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.agentpad.AppUiState
import com.example.agentpad.AppViewModel
import com.example.agentpad.Destination
import com.example.agentpad.data.AttachmentRef
import com.example.agentpad.data.ScheduledTask
import com.example.agentpad.data.formatBytes
import com.example.agentpad.data.nextTriggerAt
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- 资料库 ----------

@Composable
fun LibraryScreen(state: AppUiState, vm: AppViewModel, widthClass: WidthClass, onOpenDrawer: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importFile(uri)
    }
    var expandedId by remember { mutableStateOf<String?>(null) }
    PageScaffold(
        title = "资料库",
        subtitle = "文件只保存在本机 · 自动提取正文供 AI 阅读",
        onOpenDrawer = onOpenDrawer,
        actions = {
            PillButton(
                text = if (state.importingFile) "导入中…" else "添加文件",
                icon = AppIcons.Plus,
                primary = true,
                enabled = !state.importingFile,
                onClick = { picker.launch(arrayOf("*/*")) },
            )
        },
    ) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                InfoNote("支持 TXT / Markdown( MD ) / HTML / JSON / YAML / XML / CSS / JS / 各类代码与配置、Word(.docx)、Excel(.xlsx)、PPT(.pptx)、PDF、图片（PNG / JPG / WebP / GIF 等）；单文件 ≤ 20MB，文本最多提取 12 万字。旧版 .doc / .xls / .ppt 请先另存为新格式。导入后 HTML / JSON / Markdown / 文本代码 / 图片 / PDF 可在右侧栏以标签页预览，也可随时点「在侧栏预览」重新打开。")
            }
            if (state.pendingFiles.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "输入框待发送 ${state.pendingFiles.size} 个文件",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.secondary,
                            modifier = Modifier.weight(1f),
                        )
                        IconTextAction(AppIcons.ArrowRight, "去对话", onClick = { vm.navigate(Destination.CHAT) })
                    }
                }
            }
            if (state.library.isEmpty()) {
                item {
                    EmptyNote(
                        "资料库为空",
                        "点右上角「添加文件」通过系统文件选择器导入。导入后会自动附加到输入框；也可以稍后在这里再次附加到任意会话。图片需在「模型设置」的 API 调用配置中开启「图片输入」才会发给模型（本地模型暂不解析图片）。",
                        Modifier.padding(top = 12.dp),
                    )
                }
            }
            items(state.library, key = { it.id }) { file ->
                FileCard(
                    file = file,
                    expanded = expandedId == file.id,
                    onToggle = { expandedId = if (expandedId == file.id) null else file.id },
                    vm = vm,
                )
            }
        }
    }
}

@Composable
private fun FileCard(file: AttachmentRef, expanded: Boolean, onToggle: () -> Unit, vm: AppViewModel) {
    val cs = MaterialTheme.colorScheme
    val preview = remember(file.id, expanded) { if (expanded) vm.previewFile(file.id, 1200) else "" }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(cs.surface)
            .border(1.dp, cs.outlineVariant, RoundedCornerShape(14.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TagPill(file.kind.label)
            Spacer(Modifier.width(8.dp))
            Text(
                file.name,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            Text(formatBytes(file.size), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        val meta = buildList {
            if (file.chars > 0) add("已提取 ${file.chars} 字" + if (file.truncated) "（超长，发送时截断）" else "")
            if (file.note.isNotBlank()) add(file.note)
            if (isEmpty()) add(if (file.kind.label == "图片") "图片，随视觉模型发送" else "仅保存原件")
        }.joinToString(" · ")
        Text(meta, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(cs.surfaceVariant)
                    .padding(10.dp),
            ) {
                Text(
                    preview.ifBlank { "（该文件没有可预览的文本内容）" },
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
            if (preview.isNotBlank()) {
                Text(
                    "仅预览前 ${preview.length} 字；发送时最多携带 12 万字",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant.copy(alpha = 0.75f),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextAction(if (expanded) "收起预览" else "预览正文", onClick = onToggle)
            TextAction("在侧栏预览", onClick = { vm.openFilePreview(file) })
            TextAction("删除", onClick = { vm.deleteFile(file.id) }, tint = cs.error)
            PillButton("附加到对话", primary = true, onClick = { vm.attachFile(file.id) })
        }
    }
}

// ---------- 项目 / 分组 ----------

@Composable
fun ProjectsScreen(state: AppUiState, vm: AppViewModel, widthClass: WidthClass, onOpenDrawer: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    var name by remember { mutableStateOf("") }
    var assignFor by remember { mutableStateOf<String?>(null) }
    val ungrouped = state.conversations.filter { it.project.isBlank() }
    PageScaffold(
        title = "项目",
        subtitle = "BETA · 用分组整理会话，分组同步显示在侧栏",
        onOpenDrawer = onOpenDrawer,
    ) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            InfoNote("分组只是本地标签，不改变会话内容与模型设置。创建分组后，把会话「归入分组」即可整理；侧栏「分组」可展开查看，会话右侧「信息」面板也能随时切换所属项目。")
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppTextField(
                    value = name,
                    onValueChange = { name = it.take(24) },
                    modifier = Modifier.weight(1f),
                    placeholder = "新分组名称，如：工作 / 学习 / 周报",
                )
                Spacer(Modifier.width(8.dp))
                PillButton("创建", primary = true, onClick = {
                    vm.createProject(name)
                    name = ""
                })
            }
            Text("我的分组（${state.projects.size}）", style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
            if (state.projects.isEmpty()) {
                EmptyNote("还没有分组", "先在上方输入名称创建，例如「工作」「学习计划」，再把会话归入。")
            }
            state.projects.forEach { project ->
                val convs = state.conversations.filter { it.project == project }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outlineVariant, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            project,
                            style = MaterialTheme.typography.titleSmall,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text("${convs.size} 个会话", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        TextAction("删除分组", onClick = { vm.deleteProject(project) }, tint = cs.error)
                    }
                    if (convs.isEmpty()) {
                        Text(
                            "暂无会话，可在下方「未分组会话」中归入",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                    convs.forEach { c ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    vm.selectConversation(c.id)
                                    vm.navigate(Destination.CHAT)
                                }
                                .padding(start = 4.dp, top = 3.dp, bottom = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                c.title,
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TextAction("移出", onClick = { vm.assignProject(c.id, "") })
                        }
                    }
                }
            }
            Text("未分组会话（${ungrouped.size}）", style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
            if (ungrouped.isEmpty()) {
                Text("全部会话都已归入分组", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            ungrouped.forEach { c ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outlineVariant, RoundedCornerShape(12.dp))
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                vm.selectConversation(c.id)
                                vm.navigate(Destination.CHAT)
                            }
                            .padding(vertical = 4.dp),
                    ) {
                        Text(
                            c.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text("${c.messages.size} 条消息", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    }
                    if (state.projects.isNotEmpty()) {
                        TextAction("归入分组…", onClick = { assignFor = c.id })
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    val target = state.conversations.firstOrNull { it.id == assignFor }
    if (assignFor != null && target != null) {
        AlertDialog(
            onDismissRequest = { assignFor = null },
            title = { Text("把「${target.title}」归入分组") },
            text = {
                Column {
                    if (state.projects.isEmpty()) {
                        Text("还没有分组，请先创建分组。", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    FlowRow(
                        Modifier.padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.projects.forEach { p ->
                            PillChip(text = p, selected = target.project == p, onClick = {
                                vm.assignProject(target.id, p)
                                assignFor = null
                            })
                        }
                    }
                }
            },
            confirmButton = { TextAction("取消", onClick = { assignFor = null }) },
        )
    }
}

// ---------- 本地定时任务 ----------

@Composable
fun ScheduledScreen(state: AppUiState, vm: AppViewModel, widthClass: WidthClass, onOpenDrawer: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    var title by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var hour by remember { mutableStateOf("9") }
    var minute by remember { mutableStateOf("0") }
    var repeatDaily by remember { mutableStateOf(true) }
    var hasPerm by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPerm = granted
        if (!granted) vm.notify("未授予通知权限：任务会保存，但到点不会弹出提醒")
    }
    val ensurePerm = {
        if (Build.VERSION.SDK_INT >= 33 && !hasPerm) {
            permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    PageScaffold(
        title = "定时任务",
        subtitle = "本机系统闹钟到点提醒 · 点通知会在新任务中预填提示词",
        onOpenDrawer = onOpenDrawer,
    ) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (Build.VERSION.SDK_INT >= 33 && !hasPerm) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.secondary.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("需要通知权限", style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                        Text(
                            "到点提醒依赖系统通知；未授权时任务仍会保存，但不会弹出提醒。",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    PillButton("授权通知", primary = false, onClick = {
                        permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    })
                }
            }
            InfoNote("到点由 Android 系统闹钟触发通知；开启「每天重复」则每天同一时刻提醒，否则只提醒一次。点击通知会打开 AgentPad、新建任务并预填提示词，由你确认后发送（不会后台自动调用 API，不产生费用）。重启设备后请打开一次 App 以重新登记闹钟。")
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.surface)
                    .border(1.dp, cs.outlineVariant, RoundedCornerShape(14.dp))
                    .padding(14.dp),
            ) {
                Text("新建定时任务", style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                FieldLabel("名称（可选）")
                AppTextField(
                    value = title,
                    onValueChange = { title = it.take(24) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = "例如：每日早报",
                )
                FieldLabel("到点后要执行的任务提示词")
                AppTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = "例如：帮我列出今天的三件优先事项，并起草晨间计划",
                    singleLine = false,
                    maxLines = 4,
                )
                FieldLabel("提醒时间（24 小时制）")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppTextField(
                        value = hour,
                        onValueChange = { v -> hour = v.filter { it.isDigit() }.take(2) },
                        modifier = Modifier.width(84.dp),
                        placeholder = "时",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Text(" : ", style = MaterialTheme.typography.titleMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
                    AppTextField(
                        value = minute,
                        onValueChange = { v -> minute = v.filter { it.isDigit() }.take(2) },
                        modifier = Modifier.width(84.dp),
                        placeholder = "分",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                Spacer(Modifier.height(6.dp))
                SwitchRow(
                    title = "每天重复",
                    subtitle = "关闭后只提醒一次",
                    checked = repeatDaily,
                    onCheckedChange = { repeatDaily = it },
                )
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    PillButton("添加定时任务", primary = true, onClick = {
                        val h = hour.trim().toIntOrNull()
                        val m = minute.trim().toIntOrNull()
                        if (h == null || m == null) {
                            vm.notify("请输入数字时间：小时 0–23，分钟 0–59")
                            return@PillButton
                        }
                        if (vm.addTask(title, prompt, h, m, repeatDaily)) {
                            title = ""
                            prompt = ""
                            hour = "9"
                            minute = "0"
                            repeatDaily = true
                            ensurePerm()
                        }
                    })
                }
            }
            Text("已保存任务（${state.tasks.size}）", style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
            if (state.tasks.isEmpty()) {
                EmptyNote("暂无定时任务", "填好名称、提示词与时间后点「添加定时任务」。首次使用请允许通知权限。")
            }
            state.tasks.forEach { task ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outlineVariant, RoundedCornerShape(14.dp))
                        .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                task.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${task.timeLabel()} · ${if (task.repeatDaily) "每天" else "仅一次"} · " +
                                    if (task.enabled) "下次 ${nextLabel(task)}" else "已暂停",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (task.enabled) cs.secondary else cs.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = task.enabled,
                            onCheckedChange = { on ->
                                vm.toggleTask(task.id, on)
                                if (on) ensurePerm()
                            },
                        )
                        IconBox(AppIcons.Close, onClick = { vm.deleteTask(task.id) }, tint = cs.onSurfaceVariant, contentDescription = "删除任务")
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        task.prompt,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

private fun nextLabel(task: ScheduledTask): String =
    SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date(nextTriggerAt(task.hour, task.minute)))
