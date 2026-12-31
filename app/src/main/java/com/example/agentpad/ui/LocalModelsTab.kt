package com.example.agentpad.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.agentpad.AppUiState
import com.example.agentpad.AppViewModel
import com.example.agentpad.data.formatStorage
import com.example.agentpad.ui.theme.LocalGlass
import com.example.agentpad.ui.theme.glassSurface

/**
 * 本地模型页：仅保留 MobiInfer 内嵌引擎（Hexagon NPU）的模型目录、下载、加载与引擎设置。
 * 原 GenieX 一键部署 / GGUF 导入 / llama-server 调优界面已随 GenieX 引擎一并移除。
 */
@Composable
internal fun LocalModelsTab(state: AppUiState, vm: AppViewModel) {
    val cs = MaterialTheme.colorScheme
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
                        "MobiInfer 端侧推理引擎：Hexagon NPU 运行 35B-A3B 级 MoE，模型存放在应用私有目录，支持应用内下载 / 暂停续传 / 加载 / 卸载",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))

            MobiInferSection(state, vm)
            MobiInferSettingsCard(state, vm)

            Text(
                "说明：MobiInfer 引擎与原生库随 APK 分发；模型文件保存在应用私有目录，可在上方模型卡片删除单个模型，卸载 AgentPad 会彻底清理全部模型与缓存。",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp, bottom = 28.dp),
            )
        }
    }
}

@Composable
private fun CardBox(
    modifier: Modifier = Modifier,
    borderColor: Color = MaterialTheme.colorScheme.outline,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val glass = LocalGlass.current
    val shape = RoundedCornerShape(20.dp)
    val base = if (glass.enabled) {
        modifier.clip(shape).glassSurface(shape = shape, base = cs.surface, border = borderColor)
    } else {
        modifier.clip(shape).background(cs.surface).border(1.dp, borderColor, shape)
    }
    Box(base.padding(14.dp)) { content() }
}

@Composable
private fun Badge(text: String, bg: Color, fg: Color) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = fg, maxLines = 1)
    }
}

// ① 状态与开关 + 模型列表
@Composable
private fun MobiInferSection(state: AppUiState, vm: AppViewModel) {
    val cs = MaterialTheme.colorScheme
    val m = state.mobiInfer
    val engineOn = state.settings.miEngineEnabled
    val busy = m.engineBusy
    val loadedEntry = m.catalog.firstOrNull { it.id == m.loadedId }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.mobiInferImportDirectory(uri)
    }

    SectionTitle("MobiInfer 引擎 · 35B 级 MoE（Hexagon NPU）")

    CardBox(Modifier.fillMaxWidth(), borderColor = if (engineOn) cs.primary else cs.outline) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("MobiInfer 引擎", style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                        Spacer(Modifier.width(8.dp))
                        Badge(
                            if (engineOn) "已开启" else "已关闭",
                            if (engineOn) cs.primaryContainer else cs.surfaceVariant,
                            if (engineOn) cs.onPrimaryContainer else cs.onSurfaceVariant,
                        )
                        if (m.loadedId != null) {
                            Spacer(Modifier.width(6.dp))
                            Badge("模型已加载", cs.secondaryContainer, cs.onSecondaryContainer)
                        }
                    }
                    Text(
                        "专家权重常驻闪存、按需流式加载进 NPU，可跑 35B-A3B 级 MoE。这是本地模型唯一开关：关闭会卸载模型并释放 NPU 内存；开启后在下方模型列表加载即可使用。",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = engineOn, onCheckedChange = { vm.setMobiInferEngineEnabled(it) })
            }
            if (m.loadedId != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "运行中：${loadedEntry?.let { "${it.name} ${it.tier}" } ?: m.loadedId} · 127.0.0.1:${m.runningPort} · ${m.backendDesc}",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.secondary,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PillButton(text = "设为当前会话模型", primary = true, enabled = !busy, onClick = { vm.mobiInferUseLoaded() })
                    Spacer(Modifier.width(8.dp))
                    PillButton(text = "卸载", enabled = !busy, onClick = { vm.mobiInferUnload() })
                }
            }
            if (m.prefillActive) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = cs.secondary,
                    trackColor = cs.surfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "预填充（Prefill）中：模型正在处理输入，首个 token 生成后自动结束…",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            } else if (m.prefillTotal > 0 && m.prefillProcessed < m.prefillTotal) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { (m.prefillProcessed.toFloat() / m.prefillTotal).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = cs.secondary,
                    trackColor = cs.surfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "预填充（Prefill）${m.prefillProcessed} / ${m.prefillTotal} tokens · ${m.prefillMs} ms",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            if (m.perfPrefillTokens > 0.0 || m.perfDecodeTokens > 0.0) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "原生性能统计：prefill ${"%.1f".format(m.perfPrefillTps)} tok/s（${m.perfPrefillTokens.toInt()} tok） · decode ${"%.1f".format(m.perfDecodeTps)} tok/s（${m.perfDecodeTokens.toInt()} tok）",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            if (m.message.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(m.message, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
            if (m.error.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(m.error, style = MaterialTheme.typography.labelSmall, color = cs.error)
            }
        }
    }
    Spacer(Modifier.height(8.dp))

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("模型列表", style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
            Text(
                "来源：${m.catalogSource} · 共 ${m.catalog.size} 个规格 · 已下载 ${m.downloaded.size} 个",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
        PillButton(
            text = "一键更新",
            primary = true,
            icon = AppIcons.Download,
            enabled = !m.refreshingCatalog && m.downloadingId == null && !busy,
            onClick = { vm.mobiInferOneClickUpdate() },
        )
        Spacer(Modifier.width(6.dp))
        PillButton(
            text = if (m.refreshingCatalog) "更新中…" else "仅刷新列表",
            icon = AppIcons.Refresh,
            enabled = !m.refreshingCatalog && !busy,
            onClick = { vm.mobiInferRefreshCatalog() },
        )
    }
    Text(
        "「一键更新」= 刷新远程模型目录 + 检查引擎组件版本（引擎原生库随 APK 分发，如有新版本会提示更新安装包）。",
        style = MaterialTheme.typography.labelSmall,
        color = cs.onSurfaceVariant.copy(alpha = 0.85f),
        modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
    )

    if (m.catalog.isEmpty()) {
        Text(
            "暂无模型目录：请检查网络后点「仅刷新列表」，或重新安装应用以载入内置目录。",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 6.dp),
        )
        return
    }

    // 按本机内存与可用存储给出的推荐：降低首次选择 12 个模型包的成本
    val recEntries = m.recommendedIds.mapNotNull { id -> m.catalog.firstOrNull { it.id == id } }
    if (recEntries.isNotEmpty()) {
        CardBox(Modifier.fillMaxWidth(), borderColor = cs.secondary.copy(alpha = 0.55f)) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Badge("为你推荐", cs.secondaryContainer, cs.onSecondaryContainer)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        m.recommendReason,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
                recEntries.forEachIndexed { idx, e ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                        Text(
                            if (idx == 0) "首推" else "备选",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.secondary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "${e.name} · ${e.tier}（${formatStorage(e.sizeBytes)}${if (e.vision) " · 视觉" else ""}）",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        val downloaded = e.id in m.downloaded
                        val downloading = m.downloadingId == e.id
                        when {
                            downloading -> Text("下载中…", style = MaterialTheme.typography.labelSmall, color = cs.secondary)
                            !downloaded -> PillButton(
                                text = "下载",
                                primary = idx == 0,
                                enabled = m.downloadingId == null && !busy,
                                onClick = { vm.mobiInferDownload(e.id) },
                            )
                            m.loadedId != e.id -> PillButton(
                                text = "加载",
                                primary = idx == 0,
                                enabled = !busy,
                                onClick = { vm.mobiInferLoad(e.id) },
                            )
                            else -> Text("已加载", style = MaterialTheme.typography.labelSmall, color = cs.secondary)
                        }
                    }
                }
                val lastEntry = m.lastLoadedId
                    ?.takeIf { it != m.loadedId }
                    ?.let { id -> m.catalog.firstOrNull { it.id == id } }
                if (lastEntry != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "上次使用：${lastEntry.name} · ${lastEntry.tier}" +
                            if (lastEntry.id in m.downloaded) "（可直接点「加载」）" else "（本地文件已删除，需重新下载）",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    var lastGroup = ""
    m.catalog.forEach { entry ->
        val group = "${entry.name} · ${entry.params}"
        if (group != lastGroup) {
            if (lastGroup.isNotEmpty()) Spacer(Modifier.height(4.dp))
            Text(
                group,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp, start = 2.dp),
            )
            lastGroup = group
        }
        val downloading = m.downloadingId == entry.id
        val downloaded = entry.id in m.downloaded
        val loaded = m.loadedId == entry.id
        CardBox(Modifier.fillMaxWidth(), borderColor = if (loaded) cs.primary else cs.outline) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(entry.tier, style = MaterialTheme.typography.labelMedium, color = cs.onSurface)
                    Spacer(Modifier.width(6.dp))
                    Badge(entry.tierLabel, cs.primaryContainer, cs.onPrimaryContainer)
                    Spacer(Modifier.width(6.dp))
                    Badge("NPU", cs.secondaryContainer, cs.onSecondaryContainer)
                    if (entry.vision) {
                        Spacer(Modifier.width(6.dp))
                        Badge("视觉", cs.surfaceVariant, cs.onSurfaceVariant)
                    }
                    if (entry.id == m.recommendedIds.firstOrNull()) {
                        Spacer(Modifier.width(6.dp))
                        Badge("推荐", cs.secondaryContainer, cs.onSecondaryContainer)
                    }
                    if (entry.id == m.lastLoadedId) {
                        Spacer(Modifier.width(6.dp))
                        Badge("上次使用", cs.surfaceVariant, cs.onSurfaceVariant)
                    }
                    Spacer(Modifier.weight(1f))
                    Text(formatStorage(entry.sizeBytes), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
                Spacer(Modifier.height(6.dp))
                Text(entry.desc, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)

                if (downloading) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { m.downloadProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = cs.secondary,
                        trackColor = cs.surfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            m.downloadStatus.ifBlank { "下载中…" },
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(6.dp))
                        PillButton(text = "暂停", onClick = { vm.mobiInferCancelDownload() })
                    }
                } else {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        when {
                            loaded -> Badge("运行中", cs.primary, cs.onPrimary)
                            downloaded -> Badge("已下载", cs.secondaryContainer, cs.onSecondaryContainer)
                            else -> Unit
                        }
                        Spacer(Modifier.weight(1f))
                        if (downloaded) {
                            PillButton(
                                text = if (busy) "加载中…" else if (loaded) "重新加载" else "加载",
                                primary = true,
                                enabled = engineOn && !busy && m.downloadingId == null,
                                onClick = { vm.mobiInferLoad(entry.id) },
                            )
                            Spacer(Modifier.width(6.dp))
                            PillButton(
                                text = "删除",
                                enabled = engineOn && !busy && !loaded && m.downloadingId == null,
                                onClick = { vm.mobiInferDelete(entry.id) },
                            )
                        } else {
                            PillButton(
                                text = "下载",
                                primary = true,
                                enabled = engineOn && !busy && m.downloadingId == null,
                                onClick = { vm.mobiInferDownload(entry.id) },
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    // ③ 导入自己下载的模型
    CardBox(Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("导入自己下载的模型", style = MaterialTheme.typography.titleSmall, color = cs.onSurface, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "已经从 ModelScope 手动下载了解压好的模型整包（例如 fengerhu1/Qwen4-35B-A3B-gguf-hexagon-q2k）？把整个模型根目录放到平板「下载」里，然后点下面按钮选择该根目录即可导入。\n" +
                    "· 根目录需保留原始结构：主模型 models/qwen4-les-hexagon.gguf（或任意 *les-hexagon.gguf）、可选草稿 *Dflash2*/DSpark*.gguf、可选视觉投影 *mmproj*.gguf、专家目录 experts-htp-tiled（含 manifest.json + layer_*.bin）。\n" +
                    "· 导入会把整个目录复制到应用私有目录（数 GB–数十 GB，请保持前台并预留约 2 倍空间）；完成后出现在上方模型列表，可直接点「加载」。\n" +
                    "· 说明：模型主文件名需保持原包命名（引擎按文件名识别 qwen4/qwen35/minicpm 等架构），不要自行改名；纯文本稠密小模型（如 Qwen3-4B）请走 API 配置或其他方式，MobiInfer 本地引擎以 MoE 整包为主。",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                PillButton(
                    text = "选择模型目录导入…",
                    primary = true,
                    icon = AppIcons.Folder,
                    enabled = m.downloadingId == null && !busy,
                    onClick = { importLauncher.launch(null) },
                )
                Spacer(Modifier.width(8.dp))
                Text("首次选择后系统会请求该目录的读取权限", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }
    }
    Spacer(Modifier.height(8.dp))

    if (!engineOn) {
        Text(
            "引擎已关闭：打开上方「MobiInfer 引擎」开关后才能下载或加载模型。",
            style = MaterialTheme.typography.labelSmall,
            color = cs.error,
            modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
        )
    }
}

// ② 引擎设置
@Composable
private fun MobiInferSettingsCard(state: AppUiState, vm: AppViewModel) {
    val cs = MaterialTheme.colorScheme
    val s = state.settings
    val loaded = state.mobiInfer.loadedId != null

    SectionTitle("MobiInfer 引擎设置")
    CardBox(Modifier.fillMaxWidth()) {
        Column {
            Text(
                "以下参数在「加载 / 重新加载」模型时生效，当前已加载模型不受影响" + if (loaded) "（当前有模型运行中，修改后请点模型卡片的「重新加载」）。" else "。",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )

            // 上下文
            Spacer(Modifier.height(10.dp))
            SettingTitle("上下文长度", "当前 ${s.miContextSize / 1024}K")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(8192 to "8K", 16384 to "16K", 32768 to "32K", 65536 to "64K", 131072 to "128K").forEach { (v, label) ->
                    PillButton(text = label, primary = s.miContextSize == v, onClick = { vm.setMiContextSize(v) })
                }
            }
            SettingHint("单次对话最多记住的 token 数，与对话页上下文胶囊、模型详情卡使用同一套档位。Qwen4-35B-A3B 原生支持最长 1M；档位越大 KV 占用越多（32K 约 2 GB、128K 建议 16GB 以上设备）。若请求因内存不足失败（llama_decode=-2），会自动降到较小档位重载并重试一次，并提示你当前生效值。")

            DividerGap()

            // 最大输出
            SettingTitle("最大输出 tokens", "当前 ${s.miMaxTokens}")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(2048 to "2K", 4096 to "4K", 8192 to "8K", 16384 to "16K").forEach { (v, label) ->
                    PillButton(text = label, primary = s.miMaxTokens == v, onClick = { vm.setMiMaxTokens(v) })
                }
            }
            SettingHint("单次回答最多生成多少 token（含思考过程）。写长文档、长代码或开启思考模式时建议 8K 以上；实际输出同时受上下文窗口的 1/4 限制。")

            DividerGap()

            // 温度
            SettingTitle("采样温度", String.format(java.util.Locale.US, "当前 %.1f", s.miTemperature))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0.2f to "0.2 精确", 0.5f to "0.5 稳健", 0.7f to "0.7 均衡", 1.0f to "1.0 发散").forEach { (v, label) ->
                    PillButton(text = label, primary = kotlin.math.abs(s.miTemperature - v) < 0.01f, onClick = { vm.setMiTemperature(v) })
                }
            }
            SettingHint("越低越稳定严谨（适合代码 / 文档 / 工具调用），越高越发散有创意。默认 0.7。")

            DividerGap()

            // 内存预算
            SettingTitle("内存预算（专家缓存常驻槽位）", null)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0 to "自动", 6000 to "6 GB", 7000 to "7 GB", 8000 to "8 GB").forEach { (v, label) ->
                    PillButton(text = label, primary = s.miMemoryBudgetMb == v, onClick = { vm.setMiMemoryBudgetMb(v) })
                }
            }
            SettingHint(
                if (s.miMemoryBudgetMb == 0) "自动（性能优先）：16GB 设备取 8 GB 预算，实测专家缓存 92 槽、预填充约 240 tok/s，加载后仍余约 2GB 可用内存；预算越大命中缓存的专家越多、生成越快。修改后点模型卡片「重新加载」生效。"
                else "手动上限 ${s.miMemoryBudgetMb} MB（弹性关闭时上限 8 GB；弹性开启时由引擎按可用内存自动裁剪）。预算越大，命中缓存的专家越多、生成越快。",
            )

            DividerGap()

            SwitchRow(
                title = "思考模式",
                desc = "让模型先输出思考过程再回答，更慢、更耗 token；复杂推理/规划可开，日常问答建议关闭。",
                checked = s.miThinking,
                onChange = { vm.setMiThinking(it) },
            )
            SwitchRow(
                title = "弹性专家缓存",
                desc = "关闭（默认，性能优先）：按内存预算固定分配专家缓存（16GB 自动 8GB → 92 槽，首 token 快约 2.4 倍、解码更快）。开启（省内存）：加载时按可用内存动态裁剪（同一设备约 5.9GB → 60 槽），更省内存但更慢。修改后需「重新加载」生效。",
                checked = s.miElasticCache,
                onChange = { vm.setMiElasticCache(it) },
            )
        }
    }
}

@Composable
private fun SettingTitle(title: String, trailing: String?) {
    val cs = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = cs.onSurface, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
    }
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun SettingHint(text: String) {
    val cs = MaterialTheme.colorScheme
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = cs.onSurfaceVariant.copy(alpha = 0.85f),
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun DividerGap() {
    Spacer(Modifier.height(10.dp))
    ThinDivider()
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun SwitchRow(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = cs.onSurface)
            Text(desc, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
