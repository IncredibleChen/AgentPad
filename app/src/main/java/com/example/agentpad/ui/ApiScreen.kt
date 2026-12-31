package com.example.agentpad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.agentpad.AppUiState
import com.example.agentpad.AppViewModel
import com.example.agentpad.data.CONTEXT_OPTIONS
import com.example.agentpad.data.CapStatus
import com.example.agentpad.data.Capability
import com.example.agentpad.data.Effort
import com.example.agentpad.data.ProviderProfile
import java.util.Locale

private data class ProviderPreset(
    val label: String,
    val baseUrl: String,
    val modelHint: String,
    val input: Int,
    val output: Int,
)

private val PRESETS = listOf(
    ProviderPreset("自定义（手动填写）", "", "", 128000, 16384),
    ProviderPreset("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", 128000, 16384),
    ProviderPreset("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat", 128000, 8192),
    ProviderPreset("通义千问 · DashScope 兼容", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus", 128000, 8192),
    ProviderPreset("Kimi · Moonshot", "https://api.moonshot.cn/v1", "moonshot-v1-8k", 128000, 8192),
    ProviderPreset("智谱 GLM", "https://open.bigmodel.cn/api/paas/v4", "glm-4-plus", 128000, 8192),
    ProviderPreset("硅基流动 SiliconFlow", "https://api.siliconflow.cn/v1", "deepseek-ai/DeepSeek-V3", 128000, 8192),
)

@Composable
fun ApiScreen(state: AppUiState, vm: AppViewModel, widthClass: WidthClass, onOpenDrawer: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val twoPane = widthClass != WidthClass.COMPACT
    val tab = state.modelTab.coerceIn(0, 1)
    val draft = state.editingProfile?.takeIf { !it.isLocal }
    val apiCount = state.profiles.count { !it.isLocal }
    val localCount = state.profiles.count { it.isLocal } + state.mobiInfer.downloaded.count { id -> state.profiles.none { it.localModelId == id } }
    Column(Modifier.fillMaxSize().background(cs.background)) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onOpenDrawer != null) {
                IconBox(AppIcons.Menu, onClick = onOpenDrawer, contentDescription = "打开侧边栏")
            }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text("模型设置", style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
                Text(
                    "API 调用：OpenAI 兼容接口 · SSE 流式 ｜ 本地模型：MobiInfer 端侧 MoE（NPU）· 应用内下载 / 加载",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (twoPane && tab == 0) {
                PillButton("新增配置", primary = true, icon = AppIcons.Plus, onClick = {
                    vm.setApiCompactEditor(false)
                    vm.startNewProfile()
                })
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PillChip(
                text = "API 调用 · $apiCount",
                selected = tab == 0,
                onClick = { vm.setModelTab(0) },
            )
            PillChip(
                text = buildString {
                    append("本地模型 · $localCount")
                },
                selected = tab == 1,
                onClick = { vm.setModelTab(1) },
            )
            Spacer(Modifier.weight(1f))
            if (tab == 0) {
                Text(
                    "远程 / 自建接口",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            } else if (localCount > 0) {
                Text(
                    "模型占用 ${com.example.agentpad.data.formatStorage(state.mobiInfer.downloaded.sumOf { id -> state.mobiInfer.catalog.firstOrNull { it.id == id }?.sizeBytes ?: 0L })}",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
        ThinDivider()
        if (tab == 1) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LocalModelsTab(state, vm)
            }
        } else if (twoPane) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                ProfileList(
                    state = state,
                    vm = vm,
                    modifier = Modifier.width(if (widthClass == WidthClass.MEDIUM) 216.dp else 300.dp).fillMaxHeight(),
                    onClickItem = { vm.selectProfileForEdit(it) },
                    onAdd = { vm.startNewProfile() },
                    onOpenLocal = { vm.setModelTab(1) },
                )
                Box(Modifier.width(1.dp).fillMaxHeight().background(cs.outline.copy(alpha = 0.65f)))
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (draft != null) {
                        ProfileEditor(state, vm, draft, Modifier.fillMaxSize(), showBack = false)
                    } else {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("从左侧选择一个配置，或新增配置", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                        }
                    }
                }
            }
        } else {
            if (draft != null && state.apiCompactEditor) {
                ProfileEditor(state, vm, draft, Modifier.fillMaxSize(), showBack = true)
            } else {
                ProfileList(
                    state = state,
                    vm = vm,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    onClickItem = { id ->
                        vm.selectProfileForEdit(id)
                        vm.setApiCompactEditor(true)
                    },
                    onAdd = {
                        vm.startNewProfile()
                        vm.setApiCompactEditor(true)
                    },
                    onOpenLocal = { vm.setModelTab(1) },
                )
            }
        }
    }
}

@Composable
private fun ProfileList(
    state: AppUiState,
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    onClickItem: ((String) -> Unit)? = null,
    onAdd: (() -> Unit)? = null,
    onOpenLocal: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val apiProfiles = state.profiles.filter { !it.isLocal }
    val localProfileCount = state.profiles.count { it.isLocal }
    val localDeployed = state.mobiInfer.downloaded.size
    Column(modifier.background(cs.surface)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "已配置 API · ${apiProfiles.size}",
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (onAdd != null) {
                TextAction("新增", icon = AppIcons.Plus, onClick = { onAdd() }, tint = cs.secondary)
            }
        }
        if (localProfileCount > 0 || localDeployed > 0) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .padding(bottom = 6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(cs.secondaryContainer.copy(alpha = 0.55f))
                    .clickable(enabled = onOpenLocal != null) { onOpenLocal?.invoke() }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(AppIcons.Chip, contentDescription = null, tint = cs.onSecondaryContainer, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "已下载 $localDeployed 个本地模型 · 本地配置档 $localProfileCount 个 · 在「本地模型」分区管理 / 加载 / 卸载",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSecondaryContainer,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(AppIcons.ChevronRight, contentDescription = null, tint = cs.onSecondaryContainer, modifier = Modifier.size(14.dp))
            }
        }
        if (apiProfiles.isEmpty()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("还没有 API 配置", style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
                Spacer(Modifier.height(6.dp))
                Text(
                    "添加接口地址、API Key 与模型名称，即可调用远程或自建 OpenAI 兼容接口；也可以改用本地模型离线推理。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                PillButton("新增配置", primary = true, icon = AppIcons.Plus, onClick = { if (onAdd != null) onAdd() else vm.startNewProfile() })
                if (onOpenLocal != null) {
                    Spacer(Modifier.height(8.dp))
                    PillButton("部署本地模型", primary = false, icon = AppIcons.Chip, onClick = onOpenLocal)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(apiProfiles, key = { it.id }) { p ->
                    val selected = state.editingProfile?.id == p.id
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) cs.surfaceVariant else Color.Transparent)
                            .border(1.dp, if (selected) cs.outline else Color.Transparent, RoundedCornerShape(12.dp))
                            .clickable { if (onClickItem != null) onClickItem(p.id) else vm.selectProfileForEdit(p.id) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                p.displayName,
                                style = MaterialTheme.typography.bodyLarge,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            val dotColor = when (p.lastTestOk) {
                                true -> cs.secondary
                                false -> cs.error
                                null -> cs.outline
                            }
                            Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(dotColor))
                            if (state.settings.defaultProfileId == p.id) {
                                Spacer(Modifier.width(6.dp))
                                Text("默认", style = MaterialTheme.typography.labelSmall, color = cs.secondary)
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "${p.model.ifBlank { "未填写模型" }} · ${p.baseUrl.ifBlank { "未填写地址" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(6.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(50)).background(cs.secondary.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text("OpenAI 兼容", style = MaterialTheme.typography.labelSmall, color = cs.secondary)
                        }
                    }
                }
            }
        }
    }
}

private fun formatSamplingValue(v: Float): String =
    String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')

@Composable
private fun ProfileEditor(
    state: AppUiState,
    vm: AppViewModel,
    draft: ProviderProfile,
    modifier: Modifier = Modifier,
    showBack: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    var showKey by remember(draft.id) { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var promptExpanded by remember(draft.id) { mutableStateOf(draft.systemPrompt.isNotBlank()) }
    var minPText by remember(draft.id) { mutableStateOf(draft.minP?.let(::formatSamplingValue).orEmpty()) }
    var presenceText by remember(draft.id) { mutableStateOf(draft.presencePenalty?.let(::formatSamplingValue).orEmpty()) }
    val existing = state.profiles.any { it.id == draft.id }
    val presetIndex = PRESETS.indexOfFirst { it.baseUrl.isNotBlank() && it.baseUrl == draft.baseUrl }

    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showBack) {
                IconBox(AppIcons.ChevronLeft, onClick = { vm.setApiCompactEditor(false) }, contentDescription = "返回")
            }
            Text(
                if (existing) "编辑配置" else "新增配置",
                style = MaterialTheme.typography.titleMedium,
                color = cs.onSurface,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            )
            if (existing && state.settings.defaultProfileId == draft.id) {
                Text("默认配置", style = MaterialTheme.typography.labelMedium, color = cs.secondary, modifier = Modifier.padding(horizontal = 8.dp))
            } else if (existing) {
                TextAction("设为默认", onClick = { vm.setDefaultProfile(draft.id) }, tint = cs.secondary)
            }
        }
        ThinDivider()
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp),
        ) {
            FieldLabel("名称")
            AppTextField(
                value = draft.name,
                onValueChange = { v -> vm.updateDraft { it.copy(name = v) } },
                modifier = Modifier.fillMaxWidth(),
                placeholder = "例如：主力模型",
            )
            FieldLabel("供应商预设（仅支持 OpenAI 兼容协议 API）")
            DropdownBox(
                options = PRESETS,
                selectedIndex = presetIndex,
                label = { it.label },
                placeholder = "选择预设快速填充…",
                onSelect = { idx ->
                    val preset = PRESETS[idx]
                    if (preset.baseUrl.isBlank()) {
                        vm.updateDraft { it.copy(baseUrl = "", model = "") }
                    } else {
                        vm.updateDraft { d ->
                            d.copy(
                                baseUrl = preset.baseUrl,
                                model = d.model.ifBlank { preset.modelHint },
                                contextInput = preset.input,
                                contextOutput = preset.output,
                            )
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            SectionTitle("连接")
            FieldLabel("API Key / 访问令牌")
            AppTextField(
                value = draft.apiKey,
                onValueChange = { v -> vm.updateDraft { it.copy(apiKey = v) } },
                modifier = Modifier.fillMaxWidth(),
                placeholder = "sk-…",
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = { TextAction(if (showKey) "隐藏" else "显示", onClick = { showKey = !showKey }) },
            )
            FieldLabel("接口地址 (Base URL)")
            AppTextField(
                value = draft.baseUrl,
                onValueChange = { v -> vm.updateDraft { it.copy(baseUrl = v) } },
                modifier = Modifier.fillMaxWidth(),
                placeholder = "https://api.example.com/v1",
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "模型名称 (Model)",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextAction(
                    label = if (state.fetchingModels) "拉取中…" else "拉取模型列表",
                    icon = AppIcons.Refresh,
                    onClick = { vm.fetchModels() },
                    tint = cs.secondary,
                )
            }
            AppTextField(
                value = draft.model,
                onValueChange = { v -> vm.updateDraft { it.copy(model = v) } },
                modifier = Modifier.fillMaxWidth(),
                placeholder = "例如 deepseek-chat / gpt-4o",
            )
            if (state.draftModels.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                DropdownBox(
                    options = state.draftModels,
                    selectedIndex = state.draftModels.indexOf(draft.model.trim()),
                    label = { it },
                    placeholder = "从已拉取的 ${state.draftModels.size} 个模型中选择…",
                    onSelect = { idx ->
                        val picked = state.draftModels.getOrNull(idx) ?: return@DropdownBox
                        vm.updateDraft { it.copy(model = picked) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(4.dp))
            SwitchRow(
                title = "SSE 实时流式输出",
                subtitle = "逐字输出并实时显示思考过程；关闭后整段返回",
                checked = draft.streaming,
                onCheckedChange = { v -> vm.updateDraft { it.copy(streaming = v) } },
            )

            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "人设与自定义偏好（Prompt）",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        "保存后作为该配置的默认系统提示词，会话级提示词优先",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant.copy(alpha = 0.8f),
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                TextAction(
                    label = if (promptExpanded) "收起" else "展开自定义",
                    onClick = { promptExpanded = !promptExpanded },
                    tint = cs.secondary,
                )
            }
            if (promptExpanded) {
                Spacer(Modifier.height(6.dp))
                AppTextField(
                    value = draft.systemPrompt,
                    onValueChange = { v -> vm.updateDraft { it.copy(systemPrompt = v) } },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = "例如：你是一名严谨的技术顾问，回答先给结论再给依据…",
                    singleLine = false,
                    maxLines = 5,
                )
            }

            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(
                    text = if (state.testing) "测试中…" else "测试连通性",
                    primary = false,
                    enabled = !state.testing,
                    onClick = { vm.testDraft() },
                    modifier = Modifier.weight(1f),
                )
                PillButton(
                    text = if (state.probing) "检测中…" else "检测模型能力",
                    primary = false,
                    enabled = !state.probing,
                    onClick = { vm.detectCapabilities() },
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                "先测试再保存，减少无效配置；能力检测会发起少量最小化请求",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            state.testReport?.let { report ->
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (report.ok) cs.secondaryContainer else cs.errorContainer)
                        .padding(12.dp),
                ) {
                    Column {
                        Text(
                            report.summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (report.ok) cs.onSecondaryContainer else cs.onErrorContainer,
                        )
                        if (report.detail.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                report.detail,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (report.ok) cs.onSecondaryContainer.copy(alpha = 0.82f) else cs.onErrorContainer.copy(alpha = 0.85f),
                            )
                        }
                    }
                }
                if (report.ok && report.models.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    ModelImportPanel(state, vm, draft, report.models)
                }
            }
            CapabilitySection(state, draft)

            SectionTitle("高级配置")
            SwitchRow(
                title = "工具调用",
                subtitle = "允许模型调用工具；本地工具执行在 V1 提供",
                checked = draft.toolCalling,
                onCheckedChange = { v -> vm.updateDraft { it.copy(toolCalling = v) } },
            )
            SwitchRow(
                title = "图片输入",
                subtitle = "模型支持视觉理解时开启；附件上传在 V1 提供",
                checked = draft.vision,
                onCheckedChange = { v -> vm.updateDraft { it.copy(vision = v) } },
            )
            SwitchRow(
                title = "思考模式",
                subtitle = "开启后按所选强度请求思考并折叠展示思考过程；关闭后以非思考方式请求",
                checked = draft.reasoning,
                onCheckedChange = { v -> vm.updateDraft { it.copy(reasoning = v) } },
            )
            SwitchRow(
                title = "仅思考模式",
                subtitle = "只返回思考内容",
                checked = draft.reasoningOnly,
                enabled = draft.reasoning,
                onCheckedChange = { v -> vm.updateDraft { it.copy(reasoningOnly = v) } },
            )
            SwitchRow(
                title = "允许关闭思考",
                subtitle = "允许在会话模型卡片或输入区菜单中临时关闭；关掉后开关锁定为开启",
                checked = draft.allowDisableReasoning,
                enabled = draft.reasoning,
                onCheckedChange = { v -> vm.updateDraft { it.copy(allowDisableReasoning = v) } },
            )

            SectionTitle("思考")
            FieldLabel("默认思考强度")
            DropdownBox(
                options = Effort.entries,
                selectedIndex = Effort.entries.indexOf(draft.defaultEffort),
                label = { it.label },
                onSelect = { idx -> vm.updateDraft { it.copy(defaultEffort = Effort.entries[idx]) } },
                modifier = Modifier.fillMaxWidth(),
            )
            FieldLabel("支持的思考强度")
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Effort.FIVE.forEach { e ->
                    val on = e in draft.supportedEfforts
                    PillChip(
                        text = e.label,
                        selected = on,
                        onClick = {
                            val next = if (on) draft.supportedEfforts - e else draft.supportedEfforts + e
                            if (next.isNotEmpty()) vm.updateDraft { it.copy(supportedEfforts = next) }
                        },
                    )
                }
            }
            Text(
                "至少保留一档；未勾选的强度不会出现在输入区的思考菜单与模型卡片中。",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )

            SectionTitle("上下文与输出")
            FieldLabel("输入上下文 tokens")
            AppTextField(
                value = draft.contextInput.toString(),
                onValueChange = { v ->
                    val digits = v.filter { it.isDigit() }.take(9)
                    vm.updateDraft { it.copy(contextInput = digits.toIntOrNull() ?: 0) }
                },
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CONTEXT_OPTIONS.forEach { (tokens, label) ->
                    PillChip(
                        text = label,
                        selected = draft.contextInput == tokens,
                        onClick = { vm.updateDraft { it.copy(contextInput = tokens) } },
                    )
                }
            }
            Text(
                "输入上下文决定随请求携带的历史上限：超出时自动省略较早消息，输出上限也会受其约束；会话模型卡片中可直接切换。",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            FieldLabel("输出上下文 tokens")
            AppTextField(
                value = draft.contextOutput.toString(),
                onValueChange = { v ->
                    val digits = v.filter { it.isDigit() }.take(9)
                    vm.updateDraft { it.copy(contextOutput = digits.toIntOrNull() ?: 0) }
                },
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(8192 to "8K", 16384 to "16K", 32768 to "32K", 65536 to "64K").forEach { pair ->
                    PillChip(
                        text = pair.second,
                        selected = draft.contextOutput == pair.first,
                        onClick = { vm.updateDraft { it.copy(contextOutput = pair.first) } },
                    )
                }
            }

            SectionTitle("采样参数")
            val draftTemp = draft.temperature ?: 0.7f
            FieldLabel(
                "Temperature · " + if (draft.temperature == null) "自动推荐（远程默认 0.7）"
                else String.format(Locale.US, "%.1f", draftTemp),
            )
            Slider(
                value = draftTemp,
                onValueChange = { v -> vm.updateDraft { it.copy(temperature = Math.round(v * 10f) / 10f) } },
                valueRange = 0f..2f,
                modifier = Modifier.fillMaxWidth(),
            )
            FieldLabel("最大输出 tokens（max_tokens）")
            AppTextField(
                value = draft.maxTokens.toString(),
                onValueChange = { v ->
                    val digits = v.filter { it.isDigit() }.take(7)
                    vm.updateDraft { it.copy(maxTokens = digits.toIntOrNull() ?: 0) }
                },
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Spacer(Modifier.height(8.dp))
            FieldLabel("Min-P（0–1，留空按模型 / 任务自动推荐）")
            AppTextField(
                value = minPText,
                onValueChange = { raw ->
                    val filtered = raw.filter { it.isDigit() || it == '.' }.take(5)
                    minPText = filtered
                    vm.updateDraft {
                        it.copy(minP = filtered.takeIf { s -> s.isNotBlank() }?.toFloatOrNull()?.coerceIn(0f, 1f))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                placeholder = "自动（Qwen3 / Qwen3.5 推荐 0）",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            Spacer(Modifier.height(8.dp))
            FieldLabel("Presence Penalty（0–2，留空按模型 / 任务自动推荐）")
            AppTextField(
                value = presenceText,
                onValueChange = { raw ->
                    val filtered = raw.filter { it.isDigit() || it == '.' }.take(5)
                    presenceText = filtered
                    vm.updateDraft {
                        it.copy(presencePenalty = filtered.takeIf { s -> s.isNotBlank() }?.toFloatOrNull()?.coerceIn(0f, 2f))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                placeholder = "自动（Qwen3 0 / Qwen3.5 1.5；代码工具 0）",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            Text(
                "本地引擎会按 Qwen3 / Qwen3.5、普通对话 / 严谨工具与编程任务自动选择 Top-P、Top-K、Min-P 与 Presence Penalty；填写后会覆盖对应自动推荐值。",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            Spacer(Modifier.height(20.dp))
        }
        ThinDivider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (existing) {
                TextAction("删除配置", onClick = { confirmDelete = true }, tint = cs.error)
            }
            Spacer(Modifier.weight(1f))
            PillButton(text = "取消", primary = false, onClick = { vm.cancelDraft() })
            Spacer(Modifier.width(8.dp))
            PillButton("保存配置", primary = true, onClick = { vm.saveDraft() })
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除配置？") },
            text = { Text("「${draft.displayName}」将被删除；使用它的历史会话会回退到默认配置。") },
            confirmButton = {
                TextAction(
                    label = "删除",
                    onClick = {
                        confirmDelete = false
                        vm.deleteProfile(draft.id)
                        vm.setApiCompactEditor(false)
                    },
                    tint = cs.error,
                )
            },
            dismissButton = { TextAction("取消", onClick = { confirmDelete = false }) },
        )
    }
}

@Composable
private fun ModelImportPanel(
    state: AppUiState,
    vm: AppViewModel,
    draft: ProviderProfile,
    models: List<String>,
) {
    val cs = MaterialTheme.colorScheme
    val baseUrl = draft.baseUrl.trim().trimEnd('/')
    val draftModel = draft.model.trim()
    val savedDraft = state.profiles.any { it.id == draft.id }
    val selection = state.importSelection
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(cs.surface)
            .border(1.dp, cs.outline, RoundedCornerShape(10.dp))
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "可导入模型（已选 ${selection.size}/${models.size}）",
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.onSurface,
                )
                Text(
                    "勾选后保存为独立配置，可在会话顶栏切换模型",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            TextAction("全选", onClick = { vm.setImportSelection(models.toSet()) }, tint = cs.secondary)
            TextAction("清空", onClick = { vm.setImportSelection(emptySet()) }, tint = cs.onSurfaceVariant)
        }
        Spacer(Modifier.height(8.dp))
        Column(
            Modifier.fillMaxWidth().heightIn(max = 224.dp).verticalScroll(rememberScrollState()),
        ) {
            models.forEach { id ->
                val imported = state.profiles.any { it.id != draft.id && it.baseUrl == baseUrl && it.model == id } ||
                    (savedDraft && draftModel == id)
                ModelCheckRow(
                    label = id,
                    checked = id in selection,
                    imported = imported,
                    current = draftModel == id,
                    enabled = !imported,
                    onToggle = { vm.toggleImportModel(id) },
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            PillButton(
                text = if (selection.isEmpty()) "导入所选模型" else "导入所选模型（${selection.size}）",
                primary = true,
                enabled = selection.isNotEmpty(),
                onClick = { vm.importSelected() },
            )
            Spacer(Modifier.width(10.dp))
            Text(
                if (selection.isEmpty()) "请勾选要导入的模型" else "将为每个勾选模型生成一条配置",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ModelCheckRow(
    label: String,
    checked: Boolean,
    imported: Boolean,
    current: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val marked = checked || imported
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onToggle)
            .padding(horizontal = 4.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(18.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(if (marked) cs.secondary else Color.Transparent)
                .border(1.dp, if (marked) cs.secondary else cs.outline, RoundedCornerShape(5.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (marked) {
                Icon(AppIcons.Check, contentDescription = null, tint = cs.onSecondary, modifier = Modifier.size(11.dp))
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) cs.onSurface else cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (current) {
            ImportTag("当前", cs.secondary)
        }
        if (imported) {
            ImportTag("已导入", cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun ImportTag(text: String, color: Color) {
    Box(
        Modifier
            .padding(start = 6.dp)
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

@Composable
private fun CapabilitySection(state: AppUiState, draft: ProviderProfile) {
    val cs = MaterialTheme.colorScheme
    val modelKey = draft.model.trim()
    val cached = draft.capabilityModel.isNotBlank() && draft.capabilityModel == modelKey && draft.capabilityResults.isNotEmpty()
    if (modelKey.isBlank() && draft.capabilityModel.isBlank()) return
    Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "能力缓存 (OPENAI_CHAT)",
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                when {
                    state.probing -> "${draft.capabilityModel.ifBlank { modelKey }} · 检测中…"
                    cached -> draft.capabilityModel
                    else -> modelKey
                },
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        ThinDivider()
        Spacer(Modifier.height(4.dp))
        if (state.probing || cached) {
            Capability.entries.forEach { cap ->
                val status = draft.capabilityResults[cap]
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        cap.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    when {
                        status != null -> Text(
                            status.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = when (status) {
                                CapStatus.SUPPORTED -> cs.secondary
                                CapStatus.UNSUPPORTED -> cs.error
                                CapStatus.UNKNOWN -> cs.onSurfaceVariant
                            },
                        )
                        state.probing -> Text(
                            "检测中…",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant.copy(alpha = 0.65f),
                        )
                        else -> Text("—", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    }
                }
            }
        } else {
            Text(
                if (modelKey.isBlank()) "填写模型名称后点击「检测模型能力」，结果会按模型缓存。"
                else "当前模型尚未检测，点击「检测模型能力」开始（会发起少量最小化请求）。",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        }
    }
}
