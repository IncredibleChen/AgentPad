package com.example.agentpad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.agentpad.AppUiState
import com.example.agentpad.AppViewModel
import com.example.agentpad.data.SearchProvider
import com.example.agentpad.data.ThemeMode
import com.example.agentpad.data.formatStorage
import com.example.agentpad.data.isBusy

@Composable
fun SettingsScreen(state: AppUiState, vm: AppViewModel, widthClass: WidthClass, onOpenDrawer: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    var confirmClear by remember { mutableStateOf(false) }
    var showShortcuts by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(cs.background)) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onOpenDrawer != null) {
                IconBox(AppIcons.Menu, onClick = onOpenDrawer, contentDescription = "打开侧边栏")
            }
            Spacer(Modifier.width(4.dp))
            Text(
                "设置",
                style = MaterialTheme.typography.titleLarge,
                color = cs.onSurface,
            )
        }
        ThinDivider()
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 760.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp),
            ) {
                SectionTitle("外观")
                FieldLabel("界面风格")
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    StyleCard(
                        title = "经典",
                        desc = "纯色扁平 · 低负载",
                        selected = !state.settings.liquidGlass,
                        onClick = { vm.setLiquidGlass(false) },
                        modifier = Modifier.weight(1f),
                    ) { ClassicPreview() }
                    StyleCard(
                        title = "液态玻璃",
                        desc = "流动极光 · 磨砂高光",
                        selected = state.settings.liquidGlass,
                        onClick = { vm.setLiquidGlass(true) },
                        modifier = Modifier.weight(1f),
                    ) { GlassPreview() }
                }
                Hint("借鉴 MIUI / HyperOS 的大圆角、通透层次与胶囊控件：液态玻璃在底层绘制缓慢流动的极光色团，面板使用半透明基底、竖向高光与斜向高光描边。Android 8.0+ 均可用，无需额外权限；如觉耗电或文字对比不足，可随时切回经典。")
                FieldLabel("主题")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        PillChip(
                            text = mode.label,
                            selected = state.settings.theme == mode,
                            onClick = { vm.setTheme(mode) },
                        )
                    }
                }
                Hint("默认深色，贴合 WorkBuddy 的界面基调；液态玻璃同时提供深色与浅色两套通透配色。")

                SectionTitle("对话")
                FieldLabel("默认模型配置")
                val options = listOf("不指定（使用第一个配置）") + state.profiles.map { it.displayName }
                val index = if (state.settings.defaultProfileId == null) {
                    0
                } else {
                    state.profiles.indexOfFirst { it.id == state.settings.defaultProfileId } + 1
                }
                DropdownBox(
                    options = options,
                    selectedIndex = index.coerceIn(0, options.lastIndex),
                    label = { it },
                    onSelect = { i -> vm.setDefaultProfile(if (i <= 0) null else state.profiles.getOrNull(i - 1)?.id) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Hint("新会话未指定模型时使用该配置；会话内可在输入区右下角的模型芯片单独切换。")

                SectionTitle("工具执行安全")
                SwitchRow(
                    title = "自动执行高危 / 外发工具",
                    subtitle = "关闭时，AI 调用 propose_edits（修改原文档）、export_document（写入下载目录）、web_search（联网搜索）前会阻塞弹窗确认，并展示完整目标与未截断参数；默认关闭",
                    checked = state.settings.autoExecuteTools,
                    onCheckedChange = { vm.setAutoExecuteTools(it) },
                )
                Hint("关闭时每次执行前可选择「本次允许」或「拒绝」；拒绝会把「用户拒绝了本次操作」回传给模型，不会改动文档或发送搜索请求。")
                if (!state.settings.autoExecuteTools) {
                    Spacer(Modifier.height(6.dp))
                    TextAction(
                        label = "一键信任：自动执行 AI 所有操作",
                        onClick = { vm.trustAndAutoExecuteAll() },
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                }

                // ---------- 联网搜索 ----------
                SectionTitle("联网搜索")
                val provider = state.settings.searchProvider
                FieldLabel("搜索服务")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SearchProvider.entries.forEach { p ->
                        PillChip(
                            text = p.label,
                            selected = provider == p,
                            onClick = { vm.setSearchProvider(p) },
                        )
                    }
                }
                Hint("类似博查 / Tavily 的 AI 搜索：开启后会把检索词发给所选服务，返回标题、链接、摘要，并可按需抓取前两条网页正文节选；资料会随提问一起交给模型，回复中按 [1][2] 标注来源。")
                FieldLabel("${provider.label} API Key")
                var keyDraft by remember(provider) { mutableStateOf(state.settings.searchKeyFor(provider)) }
                AppTextField(
                    value = keyDraft,
                    onValueChange = { keyDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = provider.keyHint,
                    visualTransformation = PasswordVisualTransformation(),
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        text = "保存 Key",
                        primary = keyDraft.trim().isNotEmpty() && keyDraft.trim() != state.settings.searchKeyFor(provider),
                        enabled = keyDraft.trim().isNotEmpty(),
                        icon = AppIcons.Check,
                        onClick = { vm.setSearchKey(provider, keyDraft); keyDraft = keyDraft.trim() },
                    )
                    PillButton(
                        text = if (state.searchTesting) "测试中…" else "测试搜索",
                        enabled = !state.searchTesting && keyDraft.isNotBlank(),
                        icon = AppIcons.Globe,
                        onClick = {
                            vm.setSearchKey(provider, keyDraft)
                            keyDraft = keyDraft.trim()
                            vm.testWebSearch()
                        },
                    )
                }
                val report = state.searchTestReport
                if (report != null) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(
                            imageVector = if (report.ok) AppIcons.Check else AppIcons.Info,
                            contentDescription = null,
                            tint = if (report.ok) cs.secondary else cs.error,
                            modifier = Modifier.padding(top = 1.dp).size(15.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                report.summary + if (report.latencyMs > 0) " · ${report.latencyMs}ms" else "",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (report.ok) cs.secondary else cs.error,
                            )
                            if (report.detail.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    report.detail,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 3,
                                )
                            }
                        }
                    }
                }
                FieldLabel("结果条数")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(3, 5, 8).forEach { n ->
                        PillChip(
                            text = "$n 条",
                            selected = state.settings.searchCount == n,
                            onClick = { vm.setSearchCount(n) },
                        )
                    }
                }
                SwitchRow(
                    title = "抓取网页正文",
                    subtitle = "对排名前 2 的结果抓取网页并抽取正文节选，回答更准确，检索会稍慢",
                    checked = state.settings.searchExtract,
                    onCheckedChange = { vm.setSearchExtract(it) },
                )
                Hint("使用方式：在对话输入区开启「联网」胶囊后提问。搜索 Key 与 API Key 一样由 Android Keystore 加密保存在本机；未开启联网时不会发起任何搜索请求。")

                SectionTitle("键盘快捷键")
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outline, RoundedCornerShape(16.dp))
                        .padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(AppIcons.Keyboard, contentDescription = null, tint = cs.secondary, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "输入框内 Enter 直接发送，Shift + Enter 换行",
                            style = MaterialTheme.typography.titleSmall,
                            color = cs.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Ctrl + N 新建对话 · Ctrl + 1–6 切换页面 · Ctrl + W 开关联网 · Ctrl + B 侧栏 / 信息栏 · Esc 停止生成",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    PillButton("查看全部快捷键", icon = AppIcons.Keyboard, onClick = { showShortcuts = true })
                }
                Hint("快捷键需外接实体键盘或模拟器键盘；手机软键盘的回车键在输入框内会显示为「发送」。")

                SectionTitle("本地模型")
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outline, RoundedCornerShape(16.dp))
                        .padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(AppIcons.Chip, contentDescription = null, tint = cs.secondary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("端侧推理 · 骁龙 8 Elite / Hexagon NPU，离线可用", style = MaterialTheme.typography.titleSmall, color = cs.secondary)
                    }
                    Spacer(Modifier.height(8.dp))
                    InfoRow("设备", state.localDevice?.socLabel ?: "正在检测…")
                    InfoRow("推理引擎", state.settings.localBackend.label)
                    InfoRow(
                        "已部署",
                        if (state.localModels.isEmpty()) "暂无本地模型"
                        else "${state.localModels.size} 个 · 占用 ${formatStorage(state.localStorageBytes)}",
                    )
                    if (state.localDeploy.phase.isBusy()) {
                        InfoRow("进行中", "${state.localDeploy.targetName} · ${state.localDeploy.phase.label}")
                    }
                    Spacer(Modifier.height(10.dp))
                    PillButton(
                        text = "管理本地模型",
                        icon = AppIcons.Chip,
                        onClick = { vm.openModelSettings(1) },
                    )
                }
                Hint("本地模型与 API 调用统一在「模型设置」中管理：支持一键部署 Qwen3 / Gemma 4、导入本地 GGUF（可选附带 mmproj 投影）与一键卸载；不影响远程 API 主流程。")

                SectionTitle("数据")
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    TextAction("清空全部会话", onClick = { confirmClear = true }, tint = cs.error)
                }
                Hint("仅删除本机会话记录，不会修改模型设置中的 API 配置与本地模型。")

                SectionTitle("关于")
                InfoRow("版本", "0.2.0 · 本地导入支持 mmproj")
                InfoRow("协议", "API 调用：OpenAI 兼容 · /chat/completions · SSE")
                InfoRow("本地推理", "GenieX 内置引擎（llama.cpp / QNN）· GGUF 导入")
                InfoRow("存储", "本机 SharedPreferences · API Key / HF Token 由 Android Keystore 加密")
                InfoRow("窗口", "${widthClass.name} · 断点 600 / 840dp")
                Spacer(Modifier.height(30.dp))
            }
        }
    }
    if (showShortcuts) {
        ShortcutHelpDialog(onDismiss = { showShortcuts = false })
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空全部会话？") },
            text = { Text("所有历史消息与思考过程将被删除，且不可恢复；模型设置中的 API 配置与本地模型会保留。") },
            confirmButton = {
                TextAction(
                    label = "清空",
                    onClick = {
                        confirmClear = false
                        vm.clearAllConversations()
                    },
                    tint = cs.error,
                )
            },
            dismissButton = { TextAction("取消", onClick = { confirmClear = false }) },
        )
    }
}

@Composable
private fun StyleCard(
    title: String,
    desc: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    preview: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .clip(shape)
            .background(cs.surface)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) cs.secondary else cs.outline, shape)
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(74.dp)
                .clip(RoundedCornerShape(12.dp)),
        ) {
            preview()
            if (selected) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(cs.secondary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Check, contentDescription = "已选", tint = cs.onSecondary, modifier = Modifier.size(12.dp))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
        Text(desc, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun ClassicPreview() {
    // 经典：纯色深底 + 平面卡片与分隔线
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF131415)),
    ) {
        Box(
            Modifier
                .align(Alignment.TopStart)
                .padding(start = 10.dp, top = 10.dp)
                .size(38.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF25272A)),
        )
        Column(Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.width(74.dp).height(7.dp).clip(RoundedCornerShape(50)).background(Color(0xFF34D3B0)))
            Box(Modifier.width(56.dp).height(7.dp).clip(RoundedCornerShape(50)).background(Color(0xFF2B2D30)))
            Box(Modifier.width(66.dp).height(7.dp).clip(RoundedCornerShape(50)).background(Color(0xFF2B2D30)))
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .fillMaxWidth()
                .height(16.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF1A1B1D))
                .border(1.dp, Color(0xFF34363A), RoundedCornerShape(8.dp)),
        )
    }
}

@Composable
private fun GlassPreview() {
    // 液态玻璃：极光渐变 + 半透明磨砂面板 + 高光描边
    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF062B30), Color(0xFF102A5C), Color(0xFF3B1D63), Color(0xFF5A1E48))
                )
            ),
    ) {
        Box(
            Modifier
                .align(Alignment.TopStart)
                .size(58.dp)
                .clip(CircleShape)
                .background(Brush.radialGradient(listOf(Color(0xCC2EE6C8), Color.Transparent))),
        )
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .size(64.dp)
                .clip(CircleShape)
                .background(Brush.radialGradient(listOf(Color(0xB38B5CF6), Color.Transparent))),
        )
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = 10.dp, end = 10.dp)
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(Color.White.copy(alpha = 0.18f))
                .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.7f), Color.White.copy(alpha = 0.15f))), RoundedCornerShape(11.dp)),
        )
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .fillMaxWidth()
                .height(20.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.16f))
                .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.65f), Color.White.copy(alpha = 0.12f))), RoundedCornerShape(10.dp)),
        )
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp),
    )
}
