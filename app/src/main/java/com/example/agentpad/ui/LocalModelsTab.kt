package com.example.agentpad.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.agentpad.AppUiState
import com.example.agentpad.AppViewModel
import com.example.agentpad.data.AppSettings
import com.example.agentpad.data.Effort
import com.example.agentpad.data.KvCacheType
import com.example.agentpad.data.LOCAL_EFFORTS
import com.example.agentpad.data.LocalBackend
import com.example.agentpad.data.LocalCompute
import com.example.agentpad.data.LocalDeployState
import com.example.agentpad.data.LocalDeviceInfo
import com.example.agentpad.data.LocalFit
import com.example.agentpad.data.LocalGgufImportDraft
import com.example.agentpad.data.LocalInstalledModel
import com.example.agentpad.data.LocalParamBounds
import com.example.agentpad.data.LocalPhase
import com.example.agentpad.data.LocalPreset
import com.example.agentpad.data.LocalPresets
import com.example.agentpad.data.PowerMode
import com.example.agentpad.data.detectGgufQuant
import com.example.agentpad.data.formatEta
import com.example.agentpad.data.formatParamFloat
import com.example.agentpad.data.formatSpeed
import com.example.agentpad.data.formatStorage
import com.example.agentpad.data.isBusy
import com.example.agentpad.data.localEffortOf
import com.example.agentpad.data.localRecommendedTemperature

private fun LocalBackend.isGenieX(): Boolean = this == LocalBackend.GENIEX

@Composable
internal fun LocalModelsTab(state: AppUiState, vm: AppViewModel) {
    val cs = MaterialTheme.colorScheme
    val geniex = state.settings.localBackend.isGenieX()
    val device = state.localDevice
    val draft = state.localDeploy
    val busy = draft.phase.isBusy()
    val uninstalling = state.localUninstalling

    var pendingUninstall by remember { mutableStateOf<LocalInstalledModel?>(null) }
    var confirmCleanAll by remember { mutableStateOf(false) }
    var llamaUrlDraft by remember(state.settings.llamaServerUrl) { mutableStateOf(state.settings.llamaServerUrl) }
    var hfDraft by remember(state.settings.hfToken) { mutableStateOf(state.settings.hfToken) }

    val ggufMainPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.pickLocalGgufMain(uri)
    }
    val ggufMmprojPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.pickLocalGgufMmproj(uri)
    }
    val pickGgufMain: () -> Unit = {
        // 部分文件管理器会按 MIME 过滤掉 .gguf，这里沿用「所有文件」保证可选到模型。
        ggufMainPicker.launch(arrayOf("*/*"))
    }
    val pickGgufMmproj: () -> Unit = {
        ggufMmprojPicker.launch(arrayOf("*/*"))
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 900.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("本地模型", style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
                    Text(
                        "利用骁龙 8 Elite 的 Hexagon NPU / Adreno GPU / CPU 端侧推理，模型存放在应用私有目录，可一键部署与卸载",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                PillButton(
                    text = if (state.localRefreshing) "检测中…" else "重新检测",
                    icon = AppIcons.Refresh,
                    enabled = !state.localRefreshing && !busy,
                    onClick = { vm.refreshLocal() },
                )
            }
            Spacer(Modifier.height(10.dp))

            LocalDeviceCard(state, device)

            if (state.localHint.isNotBlank() && geniex) {
                Spacer(Modifier.height(8.dp))
                LocalHintCard(state.localHint, error = true)
            }

            if (geniex) {
                DeployBanner(draft, state, vm)
                SectionTitle("推荐模型 · 一键部署")
                if (device == null) {
                    Text(
                        "正在读取设备信息，稍后即可判断每个模型的适配情况…",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
                LocalPresets.ALL.forEach { preset ->
                    PresetCard(preset, state, vm, device, busy)
                    Spacer(Modifier.height(10.dp))
                }

                InstalledSection(
                    state = state,
                    vm = vm,
                    busy = busy,
                    uninstalling = uninstalling,
                    onAskUninstall = { pendingUninstall = it },
                    onAskCleanAll = { confirmCleanAll = true },
                )

                SectionTitle("本地 GGUF 导入")
                GgufImportCard(
                    state = state,
                    device = device,
                    geniex = geniex,
                    busy = busy,
                    uninstalling = uninstalling,
                    draft = state.localGgufDraft,
                    onPickMain = pickGgufMain,
                    onPickMmproj = pickGgufMmproj,
                    onClearMmproj = { vm.clearLocalGgufMmproj() },
                    onStartImport = { vm.startLocalGgufImport() },
                )
            } else {
                Spacer(Modifier.height(10.dp))
                CardBox(Modifier.fillMaxWidth()) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(AppIcons.Server, contentDescription = null, tint = cs.secondary, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("llama-server 备用引擎", style = MaterialTheme.typography.titleSmall, color = cs.onSurface, modifier = Modifier.weight(1f))
                            Badge("备用模式", cs.surfaceVariant, cs.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "当前使用外部 llama-server：应用内的一键部署、GGUF 导入与一键卸载由该服务自行管理。请在下方「引擎与参数」填写地址并测试连通性，再在对话页的模型芯片中选择本地模型配置（配置里的模型名需与 llama-server 中的模型名 / --alias 一致）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                        val localCount = state.profiles.count { it.isLocal }
                        if (localCount > 0) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "当前有 $localCount 个本地模型配置档，可在对话输入区右下角模型芯片中切换。",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.secondary,
                            )
                        }
                    }
                }
            }

            EngineParamsCard(
                state = state,
                vm = vm,
                llamaUrlDraft = llamaUrlDraft,
                onLlamaUrlChange = { llamaUrlDraft = it },
                hfDraft = hfDraft,
                onHfChange = { hfDraft = it },
            )

            Text(
                "说明：推理引擎随 APK 分发（无法单独卸载）；模型权重、临时文件与推理缓存均位于应用私有目录，卸载 AgentPad 或执行「全部卸载」都会彻底清理。",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp, bottom = 28.dp),
            )
        }
    }

    pendingUninstall?.let { model ->
        val profile = state.profiles.firstOrNull { it.localModelId == model.modelKey }
        AlertDialog(
            onDismissRequest = { pendingUninstall = null },
            title = { Text("一键卸载「${profile?.name ?: model.name}」？") },
            text = {
                Text(
                    "将停止该模型的本地推理并释放内存，删除约 ${formatStorage(model.sizeBytes)} 的模型文件与缓存" +
                        ((if (profile != null) "，并移除对应的本地模型配置（当前会话若使用它会回退到其他配置）" else "")) +
                        "。卸载后再次使用需要重新部署或导入。",
                )
            },
            confirmButton = {
                TextAction(
                    label = "一键卸载",
                    icon = AppIcons.Trash,
                    tint = cs.error,
                    onClick = {
                        pendingUninstall = null
                        vm.uninstallLocalModel(model.modelKey)
                    },
                )
            },
            dismissButton = { TextAction("取消", onClick = { pendingUninstall = null }) },
        )
    }
    if (confirmCleanAll) {
        val models = state.localModels
        val total = models.sumOf { it.sizeBytes }.takeIf { it > 0L } ?: state.localStorageBytes
        AlertDialog(
            onDismissRequest = { confirmCleanAll = false },
            title = { Text("全部卸载本地模型？") },
            text = {
                Text(
                    "将删除全部 ${models.size} 个本地模型（约 ${formatStorage(total)}）与应用内模型缓存，并移除所有本地模型配置。" +
                        "此操作不可恢复；远程 API 配置不受影响。",
                )
            },
            confirmButton = {
                TextAction(
                    label = "全部卸载",
                    icon = AppIcons.Trash,
                    tint = cs.error,
                    onClick = {
                        confirmCleanAll = false
                        vm.uninstallAllLocalModels()
                    },
                )
            },
            dismissButton = { TextAction("取消", onClick = { confirmCleanAll = false }) },
        )
    }
}

@Composable
private fun CardBox(
    modifier: Modifier = Modifier,
    borderColor: Color = MaterialTheme.colorScheme.outline,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(cs.surface)
            .border(1.dp, borderColor, RoundedCornerShape(16.dp))
            .padding(14.dp),
    ) {
        content()
    }
}

@Composable
private fun Badge(text: String, bg: Color, fg: Color) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = fg, maxLines = 1)
    }
}

@Composable
private fun LocalHintCard(text: String, error: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (error) cs.errorContainer else cs.secondaryContainer)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            AppIcons.Info,
            contentDescription = null,
            tint = if (error) cs.onErrorContainer else cs.onSecondaryContainer,
            modifier = Modifier.padding(top = 1.dp).size(15.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = if (error) cs.onErrorContainer else cs.onSecondaryContainer,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun LocalDeviceCard(state: AppUiState, device: LocalDeviceInfo?) {
    val cs = MaterialTheme.colorScheme
    CardBox(Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(cs.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Chip, contentDescription = null, tint = cs.onSecondaryContainer, modifier = Modifier.size(17.dp))
                }
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    Text("设备与运行环境", style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                    Text(
                        "自动识别芯片、内存、存储与可用计算后端",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                if (device != null) {
                    if (device.isSnapdragon) Badge("骁龙平台", cs.secondaryContainer, cs.onSecondaryContainer)
                    else if (device.arm64) Badge("非骁龙", cs.surfaceVariant, cs.onSurfaceVariant)
                    else Badge("不支持", cs.errorContainer, cs.onErrorContainer)
                }
            }
            Spacer(Modifier.height(8.dp))
            if (device == null) {
                Text("正在检测设备能力…", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            } else {
                InfoRow("芯片平台", device.socLabel)
                if (device.hexagon.isNotBlank()) InfoRow("Hexagon NPU", "${device.hexagon} · HTP")
                InfoRow("指令集", if (device.arm64) "arm64-v8a · 已支持" else "不支持 arm64-v8a")
                InfoRow("运行内存", "${formatStorage(device.ramTotalBytes)} · 可用 ${formatStorage(device.ramAvailBytes)}")
                InfoRow("存储空间", "可用 ${formatStorage(device.storageFreeBytes)} / ${formatStorage(device.storageTotalBytes)}")
                InfoRow("模型占用", formatStorage(state.localStorageBytes))
                InfoRow(
                    "加速后端",
                    when {
                        !device.arm64 -> "不可用"
                        device.isSnapdragon -> "Hexagon NPU / Hybrid → Adreno GPU → CPU"
                        else -> "仅可尝试 CPU（非骁龙平台性能有限）"
                    },
                )
                if (device.detectNote.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(device.detectNote, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
                if (!device.supported) {
                    Spacer(Modifier.height(6.dp))
                    LocalHintCard(device.unsupportedReason, error = true)
                }
            }
        }
    }
}

@Composable
private fun DeployBanner(draft: LocalDeployState, state: AppUiState, vm: AppViewModel) {
    val cs = MaterialTheme.colorScheme
    val phase = draft.phase
    if (phase == LocalPhase.IDLE) return
    if ((phase == LocalPhase.DOWNLOADING || phase == LocalPhase.IMPORTING) && draft.collapsed) {
        Spacer(Modifier.height(10.dp))
        CollapsedDeployCard(draft, vm)
        return
    }
    val border = when (phase) {
        LocalPhase.ERROR -> cs.error.copy(alpha = 0.55f)
        LocalPhase.READY -> cs.secondary.copy(alpha = 0.6f)
        LocalPhase.CANCELLED -> cs.outline
        else -> cs.secondary.copy(alpha = 0.4f)
    }
    Spacer(Modifier.height(10.dp))
    CardBox(Modifier.fillMaxWidth(), borderColor = border) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (phase == LocalPhase.READY) {
                    Icon(AppIcons.Check, contentDescription = null, tint = cs.secondary, modifier = Modifier.size(18.dp))
                } else if (phase == LocalPhase.ERROR) {
                    Icon(AppIcons.Info, contentDescription = null, tint = cs.error, modifier = Modifier.size(18.dp))
                } else {
                    Badge(phase.label, cs.secondaryContainer, cs.onSecondaryContainer)
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (phase == LocalPhase.READY || phase == LocalPhase.ERROR || phase == LocalPhase.CANCELLED) draft.targetName else "正在处理：${draft.targetName}",
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (draft.message.isNotBlank()) {
                        Text(
                            draft.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (phase == LocalPhase.ERROR) cs.error else cs.onSurfaceVariant,
                        )
                    }
                }
                if (phase == LocalPhase.DOWNLOADING || phase == LocalPhase.IMPORTING) {
                    TextAction("收起", icon = AppIcons.ChevronDown, onClick = { vm.setLocalDeployCollapsed(true) })
                }
                if (phase.isBusy()) {
                    Spacer(Modifier.width(4.dp))
                    TextAction("取消", icon = AppIcons.Close, tint = cs.error, onClick = { vm.cancelLocalDeploy() })
                }
            }
            when (phase) {
                LocalPhase.DOWNLOADING, LocalPhase.IMPORTING -> {
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { draft.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = cs.secondary,
                        trackColor = cs.surfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val text = buildString {
                            append("${(draft.progress * 100).toInt().coerceIn(0, 100)}% · ")
                            append("${formatStorage(draft.downloadedBytes)} / ${formatStorage(draft.totalBytes)}")
                            if (draft.speedBytes > 0L) append(" · ${formatSpeed(draft.speedBytes)}")
                        }
                        Text(text, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
                        draft.etaSeconds()?.let { eta ->
                            Text("剩余约 ${formatEta(eta)}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (phase == LocalPhase.DOWNLOADING) {
                            val source = if (state.settings.localMirror) "国内镜像 hf-mirror.com" else "Hugging Face 官方"
                            "当前下载源：$source（可在下方「引擎与参数」切换）。支持断点续传：取消或退出后已下载分片会保留，再次部署可继续；请保持应用在前台，收起后可从页面底部迷你进度条查看。"
                        } else {
                            "导入过程会先复制到应用缓存再写入私有目录，期间需要约 2 倍文件大小的临时空间。"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant.copy(alpha = 0.85f),
                    )
                }
                LocalPhase.PREPARING, LocalPhase.VERIFYING, LocalPhase.LOADING, LocalPhase.WARMUP -> {
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = cs.secondary,
                        trackColor = cs.surfaceVariant,
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(
                        "请保持应用在前台；加载阶段会自动尝试自动回退，无需手动操作。",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant.copy(alpha = 0.85f),
                    )
                }
                LocalPhase.READY -> {
                    draft.stats?.let { stats ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "试跑实测：${stats.summary()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (draft.profileId.isNotBlank()) {
                            PillButton(
                                text = "去对话",
                                primary = true,
                                icon = AppIcons.Chat,
                                enabled = !state.streaming,
                                onClick = { vm.useLocalProfile(draft.profileId) },
                            )
                        }
                        PillButton(text = "关闭", icon = AppIcons.Check, onClick = { vm.dismissLocalDeploy() })
                        val profile = state.profiles.firstOrNull { it.id == draft.profileId }
                        if (profile != null) {
                            Text(
                                "已在模型芯片中新增「${profile.name}」",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                }
                LocalPhase.ERROR, LocalPhase.CANCELLED -> {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val canRetry = LocalPresets.byId(draft.targetId) != null || draft.targetId.startsWith("gguf:")
                        PillButton(
                            text = if (draft.targetId.startsWith("gguf:") && phase == LocalPhase.ERROR) "重新选择 GGUF" else "重试 / 继续",
                            primary = true,
                            icon = AppIcons.Refresh,
                            onClick = { vm.retryLocalDeploy() },
                        )
                        PillButton(text = "关闭", icon = AppIcons.Close, onClick = { vm.dismissLocalDeploy() })
                        if (!canRetry) {
                            Text("模型文件可在下方「本地 GGUF 导入」重新选择", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        }
                    }
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun CollapsedDeployCard(draft: LocalDeployState, vm: AppViewModel) {
    val cs = MaterialTheme.colorScheme
    val downloading = draft.phase == LocalPhase.DOWNLOADING
    val pct = (draft.progress * 100).toInt().coerceIn(0, 100)
    CardBox(Modifier.fillMaxWidth(), borderColor = cs.secondary.copy(alpha = 0.45f)) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Download, contentDescription = null, tint = cs.secondary, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(7.dp))
                Text(
                    draft.targetName.ifBlank { if (downloading) "正在下载本地模型" else "正在导入本地模型" },
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                Text("$pct%", style = MaterialTheme.typography.labelMedium, color = cs.secondary)
                TextAction("展开", icon = AppIcons.ChevronDown, onClick = { vm.setLocalDeployCollapsed(false) })
            }
            LinearProgressIndicator(
                progress = { draft.progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                color = cs.secondary,
                trackColor = cs.surfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    buildString {
                        append(if (downloading) "下载中" else "导入中")
                        append(" · ${formatStorage(draft.downloadedBytes)} / ${formatStorage(draft.totalBytes)}")
                        if (draft.speedBytes > 0L) append(" · ${formatSpeed(draft.speedBytes)}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                draft.etaSeconds()?.let { eta ->
                    Text("剩余约 ${formatEta(eta)}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun PresetCard(
    preset: LocalPreset,
    state: AppUiState,
    vm: AppViewModel,
    device: LocalDeviceInfo?,
    busy: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val draft = state.localDeploy
    val installed = state.localModels.firstOrNull { it.modelKey == preset.modelName || it.presetId == preset.id }
    val profile = state.profiles.firstOrNull { it.localModelId == preset.modelName }
    val fit = device?.fitFor(preset)
    val deployingThis = draft.targetId == preset.id && draft.phase.isBusy()
    val canDeploy = device != null && fit != null && fit.deployable && !busy

    CardBox(Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(cs.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Sparkle, contentDescription = null, tint = cs.onSecondaryContainer, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(preset.name, style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                        Spacer(Modifier.width(6.dp))
                        if (preset.recommended) Badge("推荐", cs.secondary, cs.onSecondary)
                        if (preset.gated) {
                            Spacer(Modifier.width(4.dp))
                            Badge("受限许可", cs.surfaceVariant, cs.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(preset.desc, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Badge("${preset.precision} · 约 ${preset.approxLabel}", cs.surfaceVariant, cs.onSurface)
                Badge(preset.kind.label, cs.surfaceVariant, cs.onSurface)
                Badge(preset.license, cs.surfaceVariant, cs.onSurface)
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    preset.modelName,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                if (fit != null) {
                    val color = when (fit) {
                        LocalFit.READY -> cs.secondary
                        LocalFit.TRY -> cs.onSurfaceVariant
                        else -> cs.error
                    }
                    Text(fit.label, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
                }
            }
            if (preset.note.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(preset.note, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant.copy(alpha = 0.85f))
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (installed != null) {
                    Badge("已部署", cs.secondaryContainer, cs.onSecondaryContainer)
                    Spacer(Modifier.weight(1f))
                    if (profile != null) {
                        PillButton(
                            text = "去对话",
                            primary = true,
                            icon = AppIcons.Chat,
                            enabled = !state.streaming,
                            onClick = { vm.useLocalProfile(profile.id) },
                        )
                    } else {
                        Text("配置档已在对话中移除，可重新部署", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    }
                } else {
                    PillButton(
                        text = when {
                            deployingThis -> "${draft.phase.label}…"
                            busy -> "其他任务进行中"
                            else -> "一键部署"
                        },
                        primary = true,
                        icon = AppIcons.Download,
                        enabled = canDeploy && !deployingThis,
                        onClick = { vm.startLocalDeploy(preset) },
                    )
                    if (fit != null && !fit.deployable) {
                        val reason = when (fit) {
                            LocalFit.LOW_RAM -> "设备内存低于该档最低要求"
                            LocalFit.LOW_STORAGE -> "可用存储不足（需约 ${formatStorage((preset.approxBytes * 1.25).toLong() + 512L * 1024 * 1024)}）"
                            LocalFit.UNSUPPORTED -> "设备不支持"
                            else -> fit.label
                        }
                        Text(reason, style = MaterialTheme.typography.labelSmall, color = cs.error, modifier = Modifier.weight(1f))
                    } else if (fit == LocalFit.TRY) {
                        Text("可部署，但内存偏紧；建议关闭其他应用", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun InstalledSection(
    state: AppUiState,
    vm: AppViewModel,
    busy: Boolean,
    uninstalling: Boolean,
    onAskUninstall: (LocalInstalledModel) -> Unit,
    onAskCleanAll: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val models = state.localModels
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp)) {
        Text(
            "已部署模型 · ${models.size}",
            style = MaterialTheme.typography.titleSmall,
            color = cs.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (models.isNotEmpty()) {
            val total = models.sumOf { it.sizeBytes }.takeIf { it > 0L } ?: state.localStorageBytes
            Text("共 ${formatStorage(total)}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            if (uninstalling) {
                Text("处理中…", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            } else {
                TextAction(
                    label = "全部卸载",
                    icon = AppIcons.Trash,
                    tint = cs.error,
                    onClick = { if (!busy) onAskCleanAll() else vm.notify("请先等待当前部署/导入任务结束或取消") },
                )
            }
        }
    }
    if (models.isEmpty()) {
        CardBox(Modifier.fillMaxWidth()) {
            Text(
                "还没有已部署的本地模型。点击上方「一键部署」下载并配置，或导入本地 GGUF；部署完成后会出现在这里，也可在对话页的模型芯片中直接选择。",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
        return
    }
    models.forEach { model ->
        val preset = LocalPresets.byId(model.presetId)
        val profile = state.profiles.firstOrNull { it.localModelId == model.modelKey }
        val lastRun = state.localLastRun?.takeIf { it.modelKey == model.modelKey }
        Spacer(Modifier.height(8.dp))
        CardBox(Modifier.fillMaxWidth()) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(cs.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(AppIcons.HardDrive, contentDescription = null, tint = cs.secondary, modifier = Modifier.size(17.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                profile?.name ?: preset?.name ?: model.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.width(6.dp))
                            Badge(if (model.isImported) "GGUF 导入" else "内置预设", cs.surfaceVariant, cs.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(2.dp))
                        val quant = detectGgufQuant(model.modelKey) ?: preset?.precision
                        val meta = buildString {
                            append(formatStorage(model.sizeBytes))
                            append(" · ").append(if (model.modelType == "VLM") "VLM（支持图片输入）" else "LLM")
                            append(" · ").append(model.runtimeId)
                            if (!quant.isNullOrBlank()) append(" · 量化 ").append(quant)
                            profile?.let { append(" · 上下文 ").append(formatTokens(it.contextInput)) }
                        }
                        Text(meta, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!quant.isNullOrBlank() && !quant.uppercase().startsWith("Q4_0")) {
                            Text(
                                "非 Q4_0 量化（$quant）：Hexagon NPU 路径可能回退 GPU/CPU 或较慢，建议优先 Q4_0",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.error,
                            )
                        }
                        if (model.isImported) {
                            Text(
                                "原始 GGUF 仍保留，SDK 已存副本（共约 2 倍空间），可自行清理原文件",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        Text(
                            model.modelKey,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant.copy(alpha = 0.75f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (lastRun != null) {
                            Spacer(Modifier.height(2.dp))
                            Text("最近实测：${lastRun.summary()}", style = MaterialTheme.typography.labelSmall, color = cs.secondary)
                            val perf = lastRun.perfLine()
                            if (perf.isNotBlank()) {
                                Text(perf, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (profile != null) {
                        PillButton(
                            text = "去对话",
                            primary = true,
                            icon = AppIcons.Chat,
                            enabled = !state.streaming,
                            onClick = { vm.useLocalProfile(profile.id) },
                        )
                    } else {
                        PillButton(text = "重建配置档", icon = AppIcons.Plus, enabled = !busy && !uninstalling, onClick = { vm.useLocalModelAgain(model.modelKey) })
                    }
                    Spacer(Modifier.weight(1f))
                    PillButton(
                        text = if (uninstalling) "卸载中…" else "一键卸载",
                        icon = AppIcons.Trash,
                        enabled = !uninstalling,
                        onClick = { onAskUninstall(model) },
                    )
                }
            }
        }
    }
}

@Composable
private fun GgufImportCard(
    state: AppUiState,
    device: LocalDeviceInfo?,
    geniex: Boolean,
    busy: Boolean,
    uninstalling: Boolean,
    draft: LocalGgufImportDraft,
    onPickMain: () -> Unit,
    onPickMmproj: () -> Unit,
    onClearMmproj: () -> Unit,
    onStartImport: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val enabled = geniex && device?.supported == true && !busy && !uninstalling
    val main = draft.main
    val mmproj = draft.mmproj
    val totalKnown = draft.knownTotalBytes
    val fit = if (totalKnown > 0L) device?.fitForGguf(totalKnown) else null
    CardBox(Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(cs.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Upload, contentDescription = null, tint = cs.secondary, modifier = Modifier.size(17.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("导入本地 GGUF", style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                    Text(
                        "已有 .gguf 模型文件？先选择模型文件（图文模型可再选一个 mmproj.gguf 视觉投影），确认后通过系统文件选择器导入为本地模型，自动复制到应用私有目录并试跑。需约 2 倍文件大小的临时空间。",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Q4_0 量化优先使用 Hexagon NPU；Q4_K_M / Q8_0 / F16 等通常回退 GPU 或 CPU。纯文本模型只需主模型文件；Gemma 4 等 VLM 需同时选择 mmproj.gguf（文件名通常含 mmproj，如 mmproj-F16.gguf），否则按纯文本模型加载。",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant.copy(alpha = 0.85f),
            )
            Spacer(Modifier.height(10.dp))

            // ---- 主模型（必选）----
            GgufFileRow(
                label = "主模型（必选）",
                fileName = main.name,
                sizeBytes = main.sizeBytes,
                picked = main.picked,
                enabled = enabled,
                emptyHint = "未选择 · .gguf 权重文件",
                buttonText = if (main.picked) "更换模型" else "选择 GGUF 文件",
                onPick = onPickMain,
                onClear = null,
            )
            Spacer(Modifier.height(6.dp))

            // ---- mmproj（可选）----
            GgufFileRow(
                label = "mmproj 多模态投影（可选）",
                fileName = mmproj.name,
                sizeBytes = mmproj.sizeBytes,
                picked = mmproj.picked,
                enabled = enabled,
                emptyHint = "未选择 · 纯文本模型可留空；VLM 请选择 mmproj-*.gguf",
                buttonText = if (mmproj.picked) "更换 mmproj" else "选择 mmproj 文件",
                onPick = onPickMmproj,
                onClear = if (mmproj.picked) onClearMmproj else null,
            )

            if (mmproj.picked) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "已选择 mmproj：导入时会与主模型放入同一目录，VLM 将同时加载视觉编码器并自动识别为「多模态 VLM · 支持图片输入」。",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.secondary,
                )
            }
            if (main.picked && mmproj.picked && mmproj.uri != null && main.uri == mmproj.uri) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "mmproj 不能与主模型为同一个文件，请重新选择。",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.error,
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(
                    text = "开始导入",
                    primary = true,
                    icon = AppIcons.Download,
                    enabled = enabled && main.picked && mmproj.uri != main.uri,
                    onClick = onStartImport,
                )
                Text(
                    when {
                        !geniex -> "仅 GenieX 内置引擎支持导入"
                        device == null || !device.supported -> "当前设备不支持"
                        busy -> "请等待当前部署任务结束"
                        !main.picked -> "先选择主模型 GGUF，再按需选择 mmproj"
                        fit != null && !fit.deployable -> "无法导入：${fit.label}"
                        else -> when {
                            mmproj.picked -> "将导入主模型 + mmproj（约 ${formatStorage(totalKnown.takeIf { it > 0L } ?: 0L)}）并在对话中可直接选择"
                            else -> "导入后在对话中直接选择该本地模型（纯文本）"
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (fit != null && !fit.deployable) cs.error else cs.onSurfaceVariant,
                )
            }
        }
    }
}

/** 单行文件选择框：左侧标题 + 已选文件名 / 大小，右侧选择（与清除）按钮；未选择时显示提示文案。 */
@Composable
private fun GgufFileRow(
    label: String,
    fileName: String,
    sizeBytes: Long,
    picked: Boolean,
    enabled: Boolean,
    emptyHint: String,
    buttonText: String,
    onPick: () -> Unit,
    onClear: (() -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.45f))
            .border(1.dp, cs.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (picked) fileName.ifBlank { "已选择文件" } else emptyHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (picked) cs.onSurface else cs.onSurfaceVariant.copy(alpha = 0.75f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (picked && sizeBytes > 0L) {
                    Text(
                        formatStorage(sizeBytes),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
            if (onClear != null) {
                PillButton(
                    text = "清除",
                    enabled = enabled,
                    onClick = onClear,
                )
            }
            PillButton(
                text = buttonText,
                icon = AppIcons.Folder,
                enabled = enabled,
                onClick = onPick,
            )
        }
    }
}

@Composable
private fun EngineParamsCard(
    state: AppUiState,
    vm: AppViewModel,
    llamaUrlDraft: String,
    onLlamaUrlChange: (String) -> Unit,
    hfDraft: String,
    onHfChange: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val settings = state.settings
    val geniex = settings.localBackend.isGenieX()
    SectionTitle("引擎与参数")
    CardBox(Modifier.fillMaxWidth()) {
        Column {
            FieldLabel("推理引擎")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LocalBackend.entries.forEach { backend ->
                    PillChip(
                        text = backend.label,
                        selected = settings.localBackend == backend,
                        onClick = { vm.setLocalBackend(backend) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(settings.localBackend.desc, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            Text(
                "本地对话支持内置工具调用（当前时间、计算器；会话开启联网且配置搜索 Key 时含联网搜索）与 VLM 图片输入（Gemma 4 等带 mmproj 的模型）。两项能力可在对话页模型详情卡片中分别开关，工具调用过程显示在回复的「思考过程」折叠区。",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant.copy(alpha = 0.85f),
                modifier = Modifier.padding(top = 6.dp),
            )

            if (!geniex) {
                Spacer(Modifier.height(4.dp))
                FieldLabel("llama-server 地址（OpenAI 兼容 Base URL）")
                AppTextField(
                    value = llamaUrlDraft,
                    onValueChange = onLlamaUrlChange,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = "http://127.0.0.1:18181/v1",
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        text = "保存地址",
                        primary = llamaUrlDraft.trim().isNotBlank() && llamaUrlDraft.trim() != settings.llamaServerUrl,
                        enabled = llamaUrlDraft.trim().isNotBlank(),
                        icon = AppIcons.Check,
                        onClick = {
                            vm.setLlamaServerUrl(llamaUrlDraft)
                            onLlamaUrlChange(llamaUrlDraft.trim())
                        },
                    )
                    PillButton(
                        text = if (state.llamaServerTesting) "测试中…" else "测试连接",
                        enabled = !state.llamaServerTesting && llamaUrlDraft.trim().isNotBlank(),
                        icon = AppIcons.Server,
                        onClick = {
                            vm.setLlamaServerUrl(llamaUrlDraft)
                            onLlamaUrlChange(llamaUrlDraft.trim())
                            vm.testLlamaServer()
                        },
                    )
                }
                Text(
                    "示例：llama-server --host 127.0.0.1 --port 18181 -m model.gguf --alias local-model；在对话页把本地配置的模型名匹配为该 alias。出于安全考虑应用仅允许本机回环地址使用 http://，跨设备/局域网连接请启用 HTTPS，或先执行 adb reverse tcp:18181 tcp:18181 映射到 127.0.0.1。",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
                state.llamaServerTest?.let { report ->
                    Spacer(Modifier.height(8.dp))
                    LocalHintCard(
                        text = report.summary + if (report.detail.isNotBlank()) " · ${report.detail}" else "" +
                            if (report.latencyMs > 0) " · ${report.latencyMs}ms" else "",
                        error = !report.ok,
                    )
                }
            } else {
                FieldLabel("模型下载源（Hugging Face 仓库）")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillChip(
                        text = "国内镜像 hf-mirror.com",
                        selected = settings.localMirror,
                        onClick = { vm.setLocalMirror(true) },
                    )
                    PillChip(
                        text = "Hugging Face 官方",
                        selected = !settings.localMirror,
                        onClick = { vm.setLocalMirror(false) },
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    if (settings.localMirror) {
                        "默认通过 hf-mirror.com 镜像加速国内下载，仓库名与 HF Token 用法不变；镜像不可用时可在上方切回官方源。"
                    } else {
                        "直连 huggingface.co，海外网络更快；国内网络可能较慢或超时，可切回国内镜像。"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )

                FieldLabel("Hugging Face Token（可选 · 受限仓库需要）")
                AppTextField(
                    value = hfDraft,
                    onValueChange = onHfChange,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = "hf_… 仅 Gemma 等受限模型需要",
                    visualTransformation = PasswordVisualTransformation(),
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        text = "保存 Token",
                        enabled = hfDraft.trim().isNotBlank() && hfDraft.trim() != settings.hfToken,
                        icon = AppIcons.Check,
                        onClick = {
                            vm.setHfToken(hfDraft)
                            onHfChange(hfDraft.trim())
                        },
                    )
                    if (settings.hfToken.isNotBlank()) {
                        TextAction("清空 Token", icon = AppIcons.Close, tint = cs.error, onClick = {
                            onHfChange("")
                            vm.setHfToken("")
                        })
                    }
                    if (settings.hfToken.isNotBlank()) {
                        Text("已保存（本机加密）", style = MaterialTheme.typography.labelSmall, color = cs.secondary)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Token 与 API Key 一样由 Android Keystore 加密保存；使用受限模型前还需在 Hugging Face 网页接受对应模型许可协议。",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            InferenceTuningBlock(state, vm, geniex)
        }
    }
}

@Composable
private fun InferenceTuningBlock(state: AppUiState, vm: AppViewModel, geniex: Boolean) {
    val settings = state.settings
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val targetProfile = state.activeProfile?.takeIf { it.isLocal } ?: state.profiles.lastOrNull { it.isLocal }
    val profileId = targetProfile?.id
    val hasProfile = targetProfile != null
    val targetCtx = targetProfile?.contextInput ?: settings.localContext
    val targetRuntime = targetProfile?.localModelId
        ?.let { key -> state.localModels.firstOrNull { it.modelKey == key }?.runtimeId }
        .orEmpty()
    val qairtLocked = targetRuntime.equals("qairt", ignoreCase = true)
    val kv = settings.localKvCacheType
    var advancedOpen by remember { mutableStateOf(false) }

    val llamaCmd = buildString {
        append("llama-server -m <模型.gguf> --alias <模型名> --host 127.0.0.1 --port 18181")
        append(" -c ").append(targetCtx)
        append(" -t ").append(settings.localThreads)
        append(" -tb ").append(settings.localThreadsBatch)
        append(" -b ").append(settings.localNBatch)
        append(" -ub ").append(settings.localNUBatch)
        append(if (settings.localFlashAttention) " --flash-attn on" else " --flash-attn off")
        append(" --cache-type-k ").append(kv.llamaArg)
        append(" --cache-type-v ").append(kv.llamaArg)
    }

    Spacer(Modifier.height(10.dp))
    ThinDivider()
    Spacer(Modifier.height(10.dp))

    // 只读运行态：当前实际加载配置 vs 待生效配置 + 性能埋点摘要
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.55f))
            .padding(10.dp),
    ) {
        Text(
            "当前实际加载：${state.localLoadedSummary ?: "尚未加载模型"}",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurface,
        )
        Text(
            "待生效：ctx=$targetCtx · 计算单元=${settings.localCompute.label} · 线程 Decode ${settings.localThreads} / Prefill ${settings.localThreadsBatch} · " +
                "nBatch ${settings.localNBatch} / nUBatch ${settings.localNUBatch} · ngl ${if (qairtLocked) "0（qairt 锁定）" else settings.localNGpuLayers.toString()} · " +
                "nSeqMax ${settings.localNSeqMax} · power ${settings.localPowerMode.wire} · " +
                "load_mode ${if (settings.localUseMmap) "mmap（仅 CPU）" else "默认（仅 CPU）"} · " +
                "工具结果=${if (settings.compactToolResults) "压缩" else "完整"}/${if (settings.localCompactToolMaxTokens == 0) "自动" else "${settings.localCompactToolMaxTokens}tok"} · " +
                "Agent 最多 ${settings.localMaxToolRounds} 轮",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
        val perf = state.localLastRun
        if (perf != null) {
            Text(
                "最近推理埋点：${perf.summary()}",
                style = MaterialTheme.typography.labelSmall,
                color = cs.secondary,
                modifier = Modifier.padding(top = 2.dp),
            )
            val perfLine = perf.perfLine()
            if (perfLine.isNotBlank()) {
                Text(perfLine, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }
        if (state.thermalWarning.isNotBlank()) {
            Text(
                state.thermalWarning,
                style = MaterialTheme.typography.labelSmall,
                color = cs.error,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }

    Spacer(Modifier.height(10.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(cs.secondaryContainer.copy(alpha = 0.35f))
            .padding(10.dp),
    ) {
        Text(
            "参数作用配置档：${targetProfile?.displayName ?: "未找到本地配置档"}",
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurface,
        )
        Text(
            "基础参数中的计算单元/上下文/线程/硬件项需重载生效；maxTokens、思考、温度与高级采样/Agent 项下一轮生效。" +
                "配置档字段与对话页模型详情卡片共用同一份数据，不会两处打架。",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(
                text = if (state.localReloading) "正在重载…" else "应用并立即重载",
                primary = true,
                enabled = geniex && hasProfile && !state.localReloading && !state.streaming,
                icon = AppIcons.Refresh,
                onClick = { vm.reloadLocalModel(profileId) },
            )
            Text(
                when {
                    !geniex -> "llama-server 备用引擎请重启外部服务"
                    !hasProfile -> "请先部署 / 导入本地模型"
                    state.streaming -> "生成中，先停止再重载"
                    state.localReloading -> "正在安全释放旧模型并按新参数加载…"
                    else -> "修改需重载项后点击；采样参数无需重载"
                },
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
    }

    // ---------------- 一、基础参数（常驻可见） ----------------
    Spacer(Modifier.height(12.dp))
    Text("基础参数", style = MaterialTheme.typography.labelMedium, color = cs.secondary)

    FieldLabel("计算单元（需重载生效）")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LocalCompute.entries.forEach { compute ->
            PillChip(
                text = compute.label,
                selected = settings.localCompute == compute,
                onClick = { vm.setLocalCompute(compute) },
            )
        }
    }
    Spacer(Modifier.height(4.dp))
    Text(
        "${settings.localCompute.hint}；AUTO 依次尝试 NPU → GPU → CPU（不启用 Hybrid 实验路径）。修改后点上方「应用并立即重载」。",
        style = MaterialTheme.typography.labelSmall,
        color = cs.onSurfaceVariant,
    )

    Spacer(Modifier.height(10.dp))
    FieldLabel("上下文长度 nCtx（需重载生效 · 1024–8192）")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LocalParamBounds.CONTEXT_PRESETS.forEach { tokens ->
            PillChip(
                text = when (tokens) {
                    2048 -> "2K（2048）"
                    4096 -> "4K（4096）"
                    6144 -> "6K（6144）"
                    else -> "8K（8192）"
                },
                selected = targetCtx == tokens,
                onClick = { vm.setLocalProfileContext(profileId, tokens) },
            )
        }
    }
    Spacer(Modifier.height(6.dp))
    ParamInputField(
        label = "自定义 nCtx（留空不保存；非法值不会生效）",
        initial = targetCtx.toString(),
        placeholder = "例如 6144",
        allowBlank = false,
        decimal = false,
        validate = { raw -> validateIntInput(raw, allowBlank = false, validator = LocalParamBounds::validateContext) },
        onValid = { raw -> raw.trim().toIntOrNull()?.let { vm.setLocalProfileContext(profileId, it) } },
        hint = "默认 4096；选 6144/8192 更占内存；当前配置档实际将以该值加载。目标配置档跟随当前会话的本地模型（可在对话页模型芯片切换）。",
    )
    val ctxWarning = LocalParamBounds.contextMemoryWarning(
        contextTokens = targetCtx,
        modelKey = targetProfile?.localModelId ?: targetProfile?.model ?: "",
        totalRamBytes = state.localDevice?.ramTotalBytes ?: 0L,
    )
    if (ctxWarning != null) {
        Spacer(Modifier.height(4.dp))
        Text(ctxWarning, style = MaterialTheme.typography.labelSmall, color = cs.error)
    }

    Spacer(Modifier.height(10.dp))
    FieldLabel("Decode 线程数 nThreads（需重载生效 · 1–8，推荐 6）")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        (LocalParamBounds.THREADS_MIN..LocalParamBounds.THREADS_MAX).forEach { n ->
            PillChip(
                text = if (n == 6) "6（推荐）" else "$n",
                selected = settings.localThreads == n,
                onClick = { vm.setLocalThreads(n) },
            )
        }
    }
    Spacer(Modifier.height(10.dp))
    FieldLabel("Prefill 线程数 nThreadsBatch（需重载生效 · 1–8，推荐 6，可对比 8）")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        (LocalParamBounds.THREADS_MIN..LocalParamBounds.THREADS_MAX).forEach { n ->
            PillChip(
                text = if (n == 6) "6（推荐）" else "$n",
                selected = settings.localThreadsBatch == n,
                onClick = { vm.setLocalThreadsBatch(n) },
            )
        }
    }
    Spacer(Modifier.height(4.dp))
    Text(
        "当前设备 ${Runtime.getRuntime().availableProcessors()} 个逻辑核；骁龙 8 Elite 为 2 超大核 + 6 大核（无小核）。" +
            "6 线程通常综合吞吐最稳；可对比 Decode 6 / Prefill 8 或双 8 的首 token 与温升。硬件温控触发时实际线程会被临时限制到 4。",
        style = MaterialTheme.typography.labelSmall,
        color = cs.onSurfaceVariant,
    )

    Spacer(Modifier.height(10.dp))
    FieldLabel("输出上限 maxTokens（下一轮生效 · 64–4096）")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(1024, 2048, 3072, 4096).forEach { n ->
            PillChip(
                text = n.toString(),
                selected = targetProfile?.maxTokens == n,
                enabled = hasProfile,
                onClick = { profileId?.let { vm.setLocalProfileMaxTokens(it, n) } },
            )
        }
    }
    Spacer(Modifier.height(6.dp))
    ParamInputField(
        label = "自定义 maxTokens",
        initial = targetProfile?.maxTokens?.toString() ?: "",
        placeholder = if (hasProfile) "默认 2048" else "请先部署本地模型",
        enabled = hasProfile,
        allowBlank = false,
        decimal = false,
        validate = { raw -> validateIntInput(raw, allowBlank = false, validator = LocalParamBounds::validateMaxTokens) },
        onValid = { raw -> profileId?.let { id -> raw.trim().toIntOrNull()?.let { vm.setLocalProfileMaxTokens(id, it) } } },
        hint = "实际输出还会被「上下文 − 提示词估算 − 安全余量」截断（ctx=4096 时通常约 1.2–1.7K）。",
    )

    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("思考模式", style = MaterialTheme.typography.labelMedium, color = cs.onSurface)
            Text(
                if (targetProfile?.reasoning == true) "开启：按所选等级在 System Prompt 中加入思考引导并预留思考预算；关闭：直接用非思考模板。"
                else "关闭：不启用思考模板；开启后可用思考等级（低 / 中 / 高）。",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = targetProfile?.reasoning == true,
            enabled = hasProfile,
            onCheckedChange = { on -> profileId?.let { vm.setLocalProfileReasoning(it, on) } },
        )
    }
    Spacer(Modifier.height(8.dp))
    FieldLabel("思考等级（下一轮生效 · LOCAL：低 / 中 / 高）")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LOCAL_EFFORTS.forEach { e ->
            PillChip(
                text = when (e) {
                    Effort.LOW -> "低（快速作答）"
                    Effort.HIGH -> "高（充分推理）"
                    else -> "中（适度分析）"
                },
                selected = targetProfile?.reasoning == true && localEffortOf(targetProfile.defaultEffort) == e,
                enabled = hasProfile && targetProfile?.reasoning == true,
                onClick = { profileId?.let { vm.setLocalProfileEffort(it, e) } },
            )
        }
    }
    Spacer(Modifier.height(4.dp))
    Text(
        "等级同时影响 System Prompt 思考引导与输出预算；修改与对话页模型详情卡片实时同步。",
        style = MaterialTheme.typography.labelSmall,
        color = cs.onSurfaceVariant.copy(alpha = 0.85f),
    )

    Spacer(Modifier.height(10.dp))
    ParamInputField(
        label = "Temperature（下一轮生效 · 留空=自动推荐，0.0–2.0）",
        initial = targetProfile?.temperature?.let { formatParamFloat(it) } ?: "",
        placeholder = "留空 = 按模型家族/思考/任务自动推荐",
        enabled = hasProfile,
        allowBlank = true,
        decimal = true,
        validate = { raw ->
            if (raw.isBlank()) null
            else validateFloatInput(raw, allowBlank = true, validator = LocalParamBounds::validateTemperature)
        },
        onValid = { raw ->
            profileId?.let { id ->
                vm.setLocalProfileTemperature(id, if (raw.isBlank()) null else raw.trim().replace(',', '.').toFloatOrNull())
            }
        },
        hint = "自动推荐示例：Qwen3 思考约 0.6 / 非思考 0.7，Qwen3.5 思考 1.0；工具/JSON 任务自动更低。可随时清空回到自动。",
    )

    // ---------------- 二、高级参数（默认折叠） ----------------
    Spacer(Modifier.height(12.dp))
    ThinDivider()
    Spacer(Modifier.height(8.dp))
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { advancedOpen = !advancedOpen }
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "高级参数（加载/硬件、采样解码、Agent 控制）",
            style = MaterialTheme.typography.labelMedium,
            color = cs.secondary,
            modifier = Modifier.weight(1f),
        )
        Text(if (advancedOpen) "收起" else "展开", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        Spacer(Modifier.width(2.dp))
        Icon(
            imageVector = if (advancedOpen) AppIcons.ChevronDown else AppIcons.ChevronRight,
            contentDescription = null,
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
    if (!advancedOpen) {
        Text(
            "默认折叠防误调；展开后每项标注生效范围与「留空=默认」说明。",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant.copy(alpha = 0.8f),
        )
    } else {
        // ---- 加载与硬件（需重载生效） ----
        Text("加载与硬件（需重载生效 · 写入 ModelConfig）", style = MaterialTheme.typography.labelSmall, color = cs.secondary)
        Spacer(Modifier.height(6.dp))

        FieldLabel("power_mode（仅 Hexagon NPU/HTP 生效 · 默认 Burst）")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PowerMode.entries.forEach { mode ->
                PillChip(
                    text = mode.label,
                    selected = settings.localPowerMode == mode,
                    onClick = { vm.setLocalPowerMode(mode) },
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "当前：${settings.localPowerMode.wire}（C 枚举 ${settings.localPowerMode.cValue}）· ${settings.localPowerMode.desc}。" +
                "仅 Hexagon NPU/HTP 生效，CPU/GPU 忽略；切换后需重载，且只对之后新建的 HTP 会话生效（已有其他模型占用 HTP 会话时不会影响它）。",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )

        Spacer(Modifier.height(10.dp))
        FieldLabel("load_mode（仅 CPU 推理桥接生效 · 默认 mmap）")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillChip(
                text = "mmap（仅 CPU）",
                selected = settings.localUseMmap,
                onClick = { vm.setLocalUseMmap(true) },
            )
            PillChip(
                text = "默认 / none",
                selected = !settings.localUseMmap,
                onClick = { vm.setLocalUseMmap(false) },
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "GenieX 0.13.0 的 Java ModelConfig 未暴露 load_mode；仅当计算单元落到 CPU 候选时经 mmap 桥接传 load_mode=mmap。" +
                "关闭时走官方 builder（Android 默认 none）；NPU / GPU 需搬运权重，不受此项控制。",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ParamInputField(
                label = "nBatch（64–8192）",
                initial = settings.localNBatch.toString(),
                allowBlank = false,
                validate = { raw -> validateIntInput(raw, allowBlank = false, validator = LocalParamBounds::validateNBatch) },
                onValid = { raw -> raw.trim().toIntOrNull()?.let { vm.setLocalNBatch(it) } },
                hint = "逻辑最大批，默认 2048。",
                modifier = Modifier.weight(1f),
            )
            ParamInputField(
                label = "nUBatch（32–4096）",
                initial = settings.localNUBatch.toString(),
                allowBlank = false,
                validate = { raw ->
                    val err = validateIntInput(raw, allowBlank = false, validator = LocalParamBounds::validateNUBatch)
                    if (err != null) err
                    else {
                        val v = raw.trim().toIntOrNull() ?: return@ParamInputField "请输入整数"
                        if (v > settings.localNBatch) "不能大于 nBatch（${settings.localNBatch}）" else null
                    }
                },
                onValid = { raw -> raw.trim().toIntOrNull()?.let { vm.setLocalNUBatch(it) } },
                hint = "物理最大批，默认 512；必须 ≤ nBatch，过大易 OOM。",
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ParamInputField(
                label = "nGpuLayers（-1 或 0–256）",
                initial = if (qairtLocked) "0" else settings.localNGpuLayers.toString(),
                enabled = !qairtLocked,
                allowBlank = false,
                decimal = true,
                validate = { raw -> validateIntInput(raw, allowBlank = false, validator = LocalParamBounds::validateNGpuLayers) },
                onValid = { raw -> raw.trim().toIntOrNull()?.let { vm.setLocalNGpuLayers(it) } },
                hint = if (qairtLocked) "qairt 运行时强制 0（纯 NPU），输入已锁定。" else "-1=全部层；0=仅 CPU；其余为卸载层数。CPU 计算单元下 SDK 也会强制 0。",
                modifier = Modifier.weight(1f),
            )
            ParamInputField(
                label = "nSeqMax（1–4）",
                initial = settings.localNSeqMax.toString(),
                allowBlank = false,
                validate = { raw -> validateIntInput(raw, allowBlank = false, validator = LocalParamBounds::validateNSeqMax) },
                onValid = { raw -> raw.trim().toIntOrNull()?.let { vm.setLocalNSeqMax(it) } },
                hint = "默认 1；>1 会增加 KV / 会话内存，12GB 运存不建议提高。",
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "以上 ModelConfig 字段需重载后生效（可点上方按钮）；不启用 spec_* 投机解码。",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant.copy(alpha = 0.85f),
        )

        Spacer(Modifier.height(10.dp))
        Text(
            "仅 llama-server 备用引擎生效（GenieX 内置未开放，不会传给原生层）",
            style = MaterialTheme.typography.labelSmall,
            color = cs.secondary,
        )
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Flash Attention（仅 llama-server）", style = MaterialTheme.typography.labelMedium, color = cs.onSurface)
                Text(
                    if (settings.localFlashAttention) "已开启 · 只写入下方推荐启动参数；GenieX 由运行时按计算单元自动决定"
                    else "已关闭 · 只写入下方推荐启动参数；GenieX 不受此项控制",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            Switch(
                checked = settings.localFlashAttention,
                onCheckedChange = { vm.setLocalFlashAttention(it) },
            )
        }
        Spacer(Modifier.height(6.dp))
        FieldLabel("KV Cache 类型（仅 llama-server 生效）")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KvCacheType.entries.forEach { type ->
                PillChip(
                    text = if (type == KvCacheType.Q8_0) "${type.label}（推荐）" else type.label,
                    selected = kv == type,
                    onClick = { vm.setLocalKvCacheType(type) },
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "${kv.desc}。GenieX 0.13.0 的 ModelConfig 无 KV Cache 量化字段（固定 F16），不提供假开关；此项仅写入 llama-server 推荐参数。",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant.copy(alpha = 0.85f),
        )

        // ---- 采样与解码（每轮立即生效） ----
        Spacer(Modifier.height(12.dp))
        ThinDivider()
        Spacer(Modifier.height(8.dp))
        Text("采样与解码（每轮立即生效，无需重载）", style = MaterialTheme.typography.labelSmall, color = cs.secondary)
        Spacer(Modifier.height(2.dp))
        Text(
            "全部支持留空=按模型家族 / 思考 / 普通对话或严谨任务自动推荐；填写则显式覆盖。" +
                "temperature 在基础参数区；以下字段与对话页模型详情共用同一配置档。",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant.copy(alpha = 0.85f),
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ParamInputField(
                label = "topP（0.01–1.0，留空自动）",
                initial = targetProfile?.topP?.let { formatParamFloat(it) } ?: "",
                placeholder = "留空=自动",
                enabled = hasProfile,
                decimal = true,
                validate = { raw -> if (raw.isBlank()) null else validateFloatInput(raw, allowBlank = true, validator = LocalParamBounds::validateTopP) },
                onValid = { raw -> profileId?.let { id -> vm.setLocalProfileTopP(id, raw.takeIf { it.isNotBlank() }?.trim()?.replace(',', '.')?.toFloatOrNull()) } },
                hint = "核采样累积概率，越高候选越多；自动约 0.8–0.95。",
                modifier = Modifier.weight(1f),
            )
            ParamInputField(
                label = "topK（0–256，留空自动）",
                initial = targetProfile?.topK?.toString() ?: "",
                placeholder = "留空=自动",
                enabled = hasProfile,
                validate = { raw -> if (raw.isBlank()) null else validateIntInput(raw, allowBlank = true, validator = LocalParamBounds::validateTopK) },
                onValid = { raw -> profileId?.let { id -> vm.setLocalProfileTopK(id, raw.takeIf { it.isNotBlank() }?.trim()?.toIntOrNull()) } },
                hint = "每步只保留概率最高的 K 个候选；0=不限制（易发散），自动约 20。",
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ParamInputField(
                label = "minP（0.0–1.0，留空自动）",
                initial = targetProfile?.minP?.let { formatParamFloat(it) } ?: "",
                placeholder = "留空=自动（0）",
                enabled = hasProfile,
                decimal = true,
                validate = { raw -> if (raw.isBlank()) null else validateFloatInput(raw, allowBlank = true, validator = LocalParamBounds::validateMinP) },
                onValid = { raw -> profileId?.let { id -> vm.setLocalProfileMinP(id, raw.takeIf { it.isNotBlank() }?.trim()?.replace(',', '.')?.toFloatOrNull()) } },
                hint = "相对最高概率的最小阈值，过滤低概率 token。",
                modifier = Modifier.weight(1f),
            )
            ParamInputField(
                label = "repetitionPenalty（0.5–2.0，留空自动）",
                initial = targetProfile?.repetitionPenalty?.let { formatParamFloat(it) } ?: "",
                placeholder = "留空=自动（1.0）",
                enabled = hasProfile,
                decimal = true,
                validate = { raw -> if (raw.isBlank()) null else validateFloatInput(raw, allowBlank = true, validator = LocalParamBounds::validateRepetitionPenalty) },
                onValid = { raw -> profileId?.let { id -> vm.setLocalProfileRepetitionPenalty(id, raw.takeIf { it.isNotBlank() }?.trim()?.replace(',', '.')?.toFloatOrNull()) } },
                hint = "重复惩罚；1.0=不惩罚，过大可能破坏语法/格式。",
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ParamInputField(
                label = "presencePenalty（0.0–2.0，留空自动）",
                initial = targetProfile?.presencePenalty?.let { formatParamFloat(it) } ?: "",
                placeholder = "留空=自动",
                enabled = hasProfile,
                decimal = true,
                validate = { raw -> if (raw.isBlank()) null else validateFloatInput(raw, allowBlank = true, validator = LocalParamBounds::validatePresencePenalty) },
                onValid = { raw -> profileId?.let { id -> vm.setLocalProfilePresencePenalty(id, raw.takeIf { it.isNotBlank() }?.trim()?.replace(',', '.')?.toFloatOrNull()) } },
                hint = "按是否出现过惩罚重复话题；Qwen3.5 自动思考约 1.5。",
                modifier = Modifier.weight(1f),
            )
            ParamInputField(
                label = "frequencyPenalty（0.0–2.0，留空自动）",
                initial = targetProfile?.frequencyPenalty?.let { formatParamFloat(it) } ?: "",
                placeholder = "留空=自动（0）",
                enabled = hasProfile,
                decimal = true,
                validate = { raw -> if (raw.isBlank()) null else validateFloatInput(raw, allowBlank = true, validator = LocalParamBounds::validateFrequencyPenalty) },
                onValid = { raw -> profileId?.let { id -> vm.setLocalProfileFrequencyPenalty(id, raw.takeIf { it.isNotBlank() }?.trim()?.replace(',', '.')?.toFloatOrNull()) } },
                hint = "按词频累计惩罚重复；过高易复读或语法崩坏。",
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(4.dp))
        ParamInputField(
            label = "seed（留空=随机；0–2147483647 固定）",
            initial = targetProfile?.seed?.toString() ?: "",
            placeholder = "留空 = 每次随机",
            enabled = hasProfile,
            validate = { raw -> if (raw.isBlank()) null else validateIntInput(raw, allowBlank = true, validator = LocalParamBounds::validateSeed) },
            onValid = { raw -> profileId?.let { id -> vm.setLocalProfileSeed(id, raw.takeIf { it.isNotBlank() }?.trim()?.toIntOrNull()) } },
            hint = "固定种子便于 A/B 复现；相同种子不保证所有后端逐字一致。",
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(
                text = "恢复推荐默认值",
                enabled = hasProfile,
                icon = AppIcons.Refresh,
                onClick = { profileId?.let { vm.resetLocalSamplingDefaults(it) } },
            )
            Text(
                "清空全部采样覆盖项（temperature/topP/topK/minP/penalties/seed）→ 回到自动推荐",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }

        // ---- Agent / 上下文控制 ----
        Spacer(Modifier.height(12.dp))
        ThinDivider()
        Spacer(Modifier.height(8.dp))
        Text("Agent / 上下文控制（下一轮生效）", style = MaterialTheme.typography.labelSmall, color = cs.secondary)
        Spacer(Modifier.height(6.dp))
        ParamInputField(
            label = "最大工具调用轮数（1–8，默认 4）",
            initial = settings.localMaxToolRounds.toString(),
            allowBlank = false,
            validate = { raw -> validateIntInput(raw, allowBlank = false, validator = LocalParamBounds::validateMaxToolRounds) },
            onValid = { raw -> raw.trim().toIntOrNull()?.let { vm.setLocalMaxToolRounds(it) } },
            hint = "单条用户消息内最多几轮「模型→工具→模型」循环；过高会显著拉长响应与上下文占用。",
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("压缩超长工具结果", style = MaterialTheme.typography.labelMedium, color = cs.onSurface)
                Text(
                    if (settings.compactToolResults) "已开启 · 单条工具结果超出 token 预算时在写入轮次时一次性头尾压缩，后续轮次文本不变以保护 Prefix Cache"
                    else "已关闭 · 其余工具结果完整保留（read_document 仍按 token 预算分页防爆窗）；上下文不足时由发送前预检压缩旧轮次或给出可恢复提示",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Switch(
                checked = settings.compactToolResults,
                onCheckedChange = { vm.setCompactToolResults(it) },
            )
        }
        Spacer(Modifier.height(6.dp))
        ParamInputField(
            label = "单条工具结果 token 上限（留空/0=自动，128–2048）",
            initial = if (settings.localCompactToolMaxTokens == 0) "" else settings.localCompactToolMaxTokens.toString(),
            placeholder = "留空 / 0 = 自动按上下文预算",
            decimal = false,
            validate = { raw -> validateIntInput(raw, allowBlank = true, validator = LocalParamBounds::validateToolCompactCap) },
            onValid = { raw -> vm.setLocalCompactToolMaxTokens(raw.trim().toIntOrNull() ?: 0) },
            hint = "自动模式按 ctx 与已用提示词动态计算（如 ctx=4096 约 896 tokens、ctx=8192 约 1856）；手填只能再收紧，不能突破安全预算。",
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("工具回传 / 纠错轮次强制关闭思考", style = MaterialTheme.typography.labelMedium, color = cs.onSurface)
                Text(
                    if (settings.localForceNoThinkingOnTool) "已开启 · 工具结果回传与格式纠错轮次临时关闭思考并去掉思考引导（会降低 System Prompt 前缀缓存命中，适合 A/B）"
                    else "已关闭（默认）· 全程保持同一思考开关与 System Prompt，Prefix Cache 命中更稳",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Switch(
                checked = settings.localForceNoThinkingOnTool,
                onCheckedChange = { vm.setLocalForceNoThinkingOnTool(it) },
            )
        }
    }

    Spacer(Modifier.height(10.dp))
    FieldLabel("llama-server 推荐启动参数（仅备用引擎 · 复制到电脑端使用）")
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.5f))
            .border(1.dp, cs.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
            .padding(8.dp),
    ) {
        Text(
            llamaCmd,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = cs.onSurface,
        )
    }
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PillButton(
            text = "复制推荐参数",
            primary = false,
            icon = AppIcons.Copy,
            onClick = {
                runCatching {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        ?: error("剪贴板不可用")
                    cm.setPrimaryClip(ClipData.newPlainText("llama-server 参数", llamaCmd))
                }.onSuccess { vm.notify("已复制 llama-server 推荐启动参数") }
                    .onFailure { vm.notify("复制失败：${it.message ?: "剪贴板不可用"}") }
            },
        )
        Text(
            "含 -c/-t/-tb/-b/-ub、Flash Attention 与 KV Cache 类型；仅对 llama-server 生效",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
    }
}

@Composable
private fun ParamInputField(
    label: String,
    initial: String,
    onValid: (String) -> Unit,
    validate: (String) -> String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: String = "",
    hint: String = "",
    decimal: Boolean = false,
    allowBlank: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    var text by remember(initial) { mutableStateOf(initial) }
    val error = validate(text)
    Column(modifier) {
        FieldLabel(label)
        AppTextField(
            value = text,
            onValueChange = { raw ->
                text = raw
                if (validate(raw) == null) onValid(raw)
            },
            modifier = Modifier.fillMaxWidth(),
            placeholder = placeholder.ifBlank { null },
            enabled = enabled,
            keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        )
        val tip = error ?: hint
        if (tip.isNotBlank()) {
            Text(
                tip,
                style = MaterialTheme.typography.labelSmall,
                color = if (error != null) cs.error else cs.onSurfaceVariant.copy(alpha = 0.82f),
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}

private fun validateIntInput(raw: String, allowBlank: Boolean, validator: (Int) -> String?): String? {
    val t = raw.trim()
    if (t.isEmpty()) return if (allowBlank) null else "不能为空，请输入整数"
    val v = t.toIntOrNull() ?: return "请输入整数"
    return validator(v)
}

private fun validateFloatInput(raw: String, allowBlank: Boolean, validator: (Float) -> String?): String? {
    val t = raw.trim().replace(',', '.')
    if (t.isEmpty()) return if (allowBlank) null else "不能为空，请输入数字"
    val v = t.toFloatOrNull() ?: return "请输入数字"
    return validator(v)
}

