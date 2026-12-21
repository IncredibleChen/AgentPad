package com.example.agentpad.ui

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.agentpad.AppUiState
import com.example.agentpad.AppViewModel
import com.example.agentpad.Destination
import com.example.agentpad.data.BUILTIN_EXPERTS
import com.example.agentpad.data.BUILTIN_SKILLS
import com.example.agentpad.data.DISCOVER_TEMPLATES
import com.example.agentpad.data.Skill
import com.example.agentpad.data.SkillCategory

// ---------- 专家 · 技能 · 连接器 ----------

@Composable
fun ExtensionScreen(state: AppUiState, vm: AppViewModel, widthClass: WidthClass, onOpenDrawer: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val tab = state.extensionTab
    val allSkills = BUILTIN_SKILLS + state.customSkills
    PageScaffold(
        title = "专家 · 技能 · 连接器",
        subtitle = "内置免费提示词技能与专家 · 连接器即你的模型配置",
        onOpenDrawer = onOpenDrawer,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("技能 ${allSkills.size}", "专家 ${BUILTIN_EXPERTS.size}", "连接器 ${state.profiles.size}").forEachIndexed { i, label ->
                PillChip(text = label, selected = tab == i, onClick = { vm.setExtensionTab(i) })
            }
        }
        when (tab) {
            0 -> SkillList(allSkills, BUILTIN_SKILLS.size, state, vm, Modifier.weight(1f))
            1 -> SkillList(BUILTIN_EXPERTS, 0, state, vm, Modifier.weight(1f))
            else -> ConnectorsTab(state, vm, Modifier.weight(1f))
        }
    }
}

@Composable
private fun SkillList(skills: List<Skill>, builtinCount: Int, state: AppUiState, vm: AppViewModel, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val currentPrompt = state.currentConversation?.systemPrompt.orEmpty()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importLocalSkill(uri)
    }
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            InfoNote("技能与专家都是本地提示词模板：不联网、不收费，也不改动你的 API 配置与本地模型。设为当前会话人设后随对话发送；点「新建任务」会带着该人设开一个新会话。")
        }
        if (builtinCount > 0) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PillButton("从本地添加技能", primary = false, onClick = { picker.launch(arrayOf("*/*")) })
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "支持 SKILL.md / txt：取一级标题作名称，全文作提示词",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }
        items(skills, key = { it.id }) { skill ->
            SkillCard(
                skill = skill,
                applied = currentPrompt == skill.prompt,
                vm = vm,
                onRemoveLocal = if (skill.local) ({ vm.removeLocalSkill(skill.id) }) else null,
            )
        }
    }
}

@Composable
private fun SkillCard(skill: Skill, applied: Boolean, vm: AppViewModel, onRemoveLocal: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    var showPrompt by remember(skill.id) { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(cs.surface)
            .border(1.dp, cs.outlineVariant, RoundedCornerShape(14.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SkillBadge(skill, size = 32.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                skill.name,
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            if (applied) {
                TagPill("当前会话已应用")
                Spacer(Modifier.width(6.dp))
            }
            TagPill(if (skill.local) "本地" else skill.tag, color = if (skill.local) cs.secondary else cs.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        Text(skill.desc, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(cs.surfaceVariant)
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Text(
                skill.prompt,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = if (showPrompt) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(4.dp))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (onRemoveLocal != null) {
                TextAction("移除本地技能", onClick = onRemoveLocal, tint = cs.error)
                Spacer(Modifier.weight(1f))
            }
            TextAction(if (showPrompt) "收起提示词" else "查看提示词", onClick = { showPrompt = !showPrompt })
            PillButton("用于当前会话", primary = false, onClick = { vm.applySkill(skill) })
            PillButton("新建任务", primary = true, onClick = { vm.startWithSkill(skill) })
        }
    }
}

@Composable
private fun ConnectorsTab(state: AppUiState, vm: AppViewModel, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                InfoNote("连接器对应你在「模型设置」中配置的模型：远程 API 调用（地址 + Key + 模型）或本地部署模型（GenieX 端侧推理 / GGUF 导入）。密钥由 Keystore 加密、只存本机；MCP 等外部连接器暂未接入。", Modifier.weight(1f))
                Spacer(Modifier.width(10.dp))
                PillButton("新增连接", primary = true, icon = AppIcons.Plus, onClick = { vm.openNewConnection() })
            }
        }
        if (state.profiles.isEmpty()) {
            item { EmptyNote("还没有连接器", "点右上角「新增连接」填接口地址、API Key 与模型名称；测试连通性通过后即可用于对话。") }
        }
        items(state.profiles, key = { it.id }) { p ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.surface)
                    .border(1.dp, cs.outlineVariant, RoundedCornerShape(14.dp))
                    .padding(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.displayName, style = MaterialTheme.typography.titleSmall, color = cs.onSurface, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val (status, color) = when (p.lastTestOk) {
                        true -> "可用" to cs.secondary
                        false -> "测试失败" to cs.error
                        null -> "未测试" to cs.onSurfaceVariant
                    }
                    TagPill(status, color)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "模型 ${p.model.ifBlank { "—" }} · ${if (p.streaming) "SSE 流式" else "非流式"} · 上下文 ${formatTokens(p.contextInput)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
                Spacer(Modifier.height(2.dp))
                Text(p.baseUrl, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    PillButton("管理此连接", primary = false, onClick = {
                        vm.selectProfileForEdit(p.id)
                        vm.navigate(Destination.API)
                    })
                }
            }
        }
    }
}

// ---------- 助理 ----------

@Composable
fun AssistantScreen(state: AppUiState, vm: AppViewModel, widthClass: WidthClass, onOpenDrawer: (() -> Unit)?) {
    val current = state.currentConversation
    PageScaffold(
        title = "助理",
        subtitle = "BETA · 选择会话人设，一键开始新任务",
        onOpenDrawer = onOpenDrawer,
    ) {
        val currentPrompt = current?.systemPrompt.orEmpty()
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                val cs = MaterialTheme.colorScheme
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(cs.surfaceVariant).border(1.dp, cs.outline, RoundedCornerShape(12.dp)).padding(12.dp),
                ) {
                    Text("当前会话", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    Spacer(Modifier.height(2.dp))
                    Text(current?.title ?: "新对话", style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        when {
                            currentPrompt.isBlank() -> "未设置人设 · 使用模型配置里的默认系统提示词"
                            else -> "当前人设：${BUILTIN_EXPERTS.firstOrNull { it.prompt == currentPrompt }?.name ?: BUILTIN_SKILLS.firstOrNull { it.prompt == currentPrompt }?.name ?: "自定义提示词"}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                    if (currentPrompt.isNotBlank()) {
                        TextAction("清除当前会话人设", onClick = { vm.clearConversationPrompt() }, tint = cs.error)
                    }
                }
            }
            items(BUILTIN_EXPERTS, key = { it.id }) { expert ->
                SkillCard(expert, applied = currentPrompt == expert.prompt, vm = vm)
            }
        }
    }
}

// ---------- 发现 ----------

@Composable
fun DiscoverScreen(state: AppUiState, vm: AppViewModel, widthClass: WidthClass, onOpenDrawer: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    var category by remember { mutableStateOf<SkillCategory?>(null) }
    PageScaffold(
        title = "发现",
        subtitle = "提示词模板 · 点一下新建任务并填入输入框",
        onOpenDrawer = onOpenDrawer,
    ) {
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PillChip(text = "全部", selected = category == null, onClick = { category = null })
            SkillCategory.entries.forEach { c ->
                PillChip(text = c.label, selected = category == c, onClick = { category = c })
            }
        }
        val list = DISCOVER_TEMPLATES.filter { category == null || it.category == category }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(list, key = { it.id }) { tpl ->
                val skillName = tpl.skillId?.let { id -> (BUILTIN_SKILLS + BUILTIN_EXPERTS).firstOrNull { it.id == id }?.name }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(cs.surface)
                        .border(1.dp, cs.outlineVariant, RoundedCornerShape(14.dp))
                        .clickable { vm.useTemplate(tpl) }
                        .padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tpl.title, style = MaterialTheme.typography.titleSmall, color = cs.onSurface, modifier = Modifier.weight(1f))
                        TagPill(tpl.category.label, color = cs.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(tpl.desc, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        tpl.prompt,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(cs.surfaceVariant)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (skillName != null) {
                            Text("内置技能：$skillName", style = MaterialTheme.typography.labelSmall, color = cs.secondary)
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            if (tpl.skillId != null) "用此模板" else "填入输入框",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.secondary,
                        )
                    }
                }
            }
        }
    }
}
