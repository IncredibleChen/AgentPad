package com.example.agentpad

import android.app.Application
import android.net.Uri
import com.example.agentpad.data.AppSettings
import com.example.agentpad.data.AppStore
import com.example.agentpad.data.Effort
import com.example.agentpad.data.LocalBackend
import com.example.agentpad.data.MobiInferCatalogEntry
import com.example.agentpad.data.MobiInferDownloadService
import com.example.agentpad.data.MobiInferHost
import com.example.agentpad.data.ProviderProfile
import com.example.agentpad.data.toMobiInferLoadOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 本地模型（MobiInfer）管理控制器：引擎开关、目录刷新、模型下载/导入/加载/卸载、引擎参数与配置档激活。
 * 从 AppViewModel 拆出；通过 [getState] / [updateState] 操作全局状态，持久化走注入的回调。
 */
class MobiInferController(
    private val app: Application,
    private val scope: CoroutineScope,
    private val store: AppStore,
    private val getState: () -> AppUiState,
    private val updateState: ((AppUiState) -> AppUiState) -> Unit,
    private val persistProfiles: (List<ProviderProfile>) -> Unit,
    private val persistConversations: (List<com.example.agentpad.data.Conversation>) -> Unit,
    private val toast: (String) -> Unit,
    /** 关闭引擎时若本地模型正在生成，调用方负责先停止生成。 */
    private val stopLocalStreaming: () -> Unit,
) {
    /** 引擎总开关：关闭时卸载模型、停止本机服务并停用本地配置档；开启后可重新加载。 */
    fun setEngineEnabled(enabled: Boolean) {
        if (getState().settings.miEngineEnabled == enabled) return
        val before = getState()
        if (!enabled && before.streaming && before.activeProfile?.isLocal == true) stopLocalStreaming()
        // 与「本地模型总开关」合并：同一个开关同时控制本地配置档是否可用
        updateState { it.copy(settings = it.settings.copy(miEngineEnabled = enabled, localModelEnabled = enabled)) }
        store.saveSettings(getState().settings)
        scope.launch {
            if (!enabled) {
                MobiInferHost.shutdown()
                toast("MobiInfer 引擎已关闭：已卸载模型并释放 NPU 内存")
            } else {
                toast("MobiInfer 引擎已开启：在下方模型列表点「加载」即可使用")
            }
        }
    }

    fun setContextSize(v: Int) {
        val size = v.coerceIn(4096, 131072)
        updateSetting("上下文长度", "miContextSize") { it.copy(miContextSize = size) }
        // 本地配置档的上下文同步到引擎设置，避免界面仍显示旧窗口
        val s = getState()
        val updated = s.profiles.map { p -> if (p.isLocal) p.copy(contextInput = size, contextOutput = maxOf(p.contextOutput, minOf(8192, size / 4))) else p }
        if (updated != s.profiles) {
            updateState { it.copy(profiles = updated) }
            persistProfiles(updated)
        }
    }

    fun setMemoryBudgetMb(v: Int) =
        updateSetting("内存预算", "miMemoryBudgetMb") { it.copy(miMemoryBudgetMb = v.coerceIn(0, 32768)) }

    fun setMaxTokens(v: Int) {
        val n = v.coerceIn(256, 32768)
        updateSetting("最大输出", "miMaxTokens") { it.copy(miMaxTokens = n) }
        val s = getState()
        val updated = s.profiles.map { p -> if (p.isLocal) p.copy(maxTokens = n, contextOutput = maxOf(p.contextOutput, n)) else p }
        if (updated != s.profiles) {
            updateState { it.copy(profiles = updated) }
            persistProfiles(updated)
        }
    }

    fun setTemperature(v: Float) {
        val t = v.coerceIn(0f, 2f)
        updateSetting("采样温度", "miTemperature") { it.copy(miTemperature = t) }
        val s = getState()
        val updated = s.profiles.map { p -> if (p.isLocal) p.copy(temperature = t) else p }
        if (updated != s.profiles) {
            updateState { it.copy(profiles = updated) }
            persistProfiles(updated)
        }
    }

    fun setThinking(v: Boolean) = updateSetting("思考模式", "miThinking") { it.copy(miThinking = v) }
    fun setElasticCache(v: Boolean) = updateSetting("弹性专家缓存", "miElasticCache") { it.copy(miElasticCache = v) }

    private fun updateSetting(label: String, key: String, transform: (AppSettings) -> AppSettings) {
        val next = transform(getState().settings)
        if (next == getState().settings) return
        updateState { it.copy(settings = next) }
        store.saveSettings(next)
        val loaded = MobiInferHost.state.value.loadedId != null
        toast(if (loaded) "$label 已保存：点模型卡片「重新加载」后生效" else "$label 已保存：下次加载模型生效")
        // 若引擎未加载，直接让新参数在下次加载时读取；若已加载则不改动当前运行实例
        if (key.isEmpty()) return
    }

    /** 一键更新：刷新远程模型目录，并检查 MobiInfer 引擎组件是否有新版本。 */
    fun oneClickUpdate() {
        scope.launch(Dispatchers.IO) {
            val refreshed = MobiInferHost.refreshCatalog(app)
            val latest = MobiInferHost.fetchLatestEngineVersion()
            val cur = MobiInferHost.ENGINE_VERSION
            val verText = when {
                latest == null -> "引擎组件 $cur（无法连接更新服务器，请稍后再试）"
                latest.trimStart('v', 'V') == cur -> "引擎组件 $cur 已是最新"
                else -> "发现新引擎组件 ${latest}（当前 $cur）：引擎随 APK 分发，请下载新版 AgentPad 后生效"
            }
            updateState { it.copy(mobiInfer = it.mobiInfer.copy(message = (if (refreshed) "模型列表已更新 · " else "模型列表更新失败，已沿用当前列表 · ") + verText)) }
            withContext(Dispatchers.Main) { toast(verText) }
        }
    }

    /** 从远程更新模型目录（失败时沿用缓存/内置列表）。 */
    fun refreshCatalog() {
        scope.launch {
            val ok = MobiInferHost.refreshCatalog(app)
            toast(if (ok) "模型列表已更新" else "模型列表更新失败，已沿用当前列表")
        }
    }

    /** 下载（或继续下载）指定模型包到应用私有目录。 */
    fun download(id: String) {
        val entry = getState().mobiInfer.catalog.firstOrNull { it.id == id } ?: return
        if (getState().mobiInfer.downloadingId != null) {
            toast("已有下载任务进行中")
            return
        }
        try {
            MobiInferDownloadService.start(app, entry.id)
        } catch (e: Exception) {
            // 前景服务不可用时退回应用内协程下载（仍支持断点续传）
            scope.launch { MobiInferHost.download(app, entry) }
        }
    }

    /** 从系统目录选择器导入自己下载的模型目录（SAF 目录树 → 应用私有目录 + 自定义模型登记）。 */
    fun importDirectory(uri: Uri) {
        scope.launch {
            val err = MobiInferHost.importFromTree(app, uri)
            toast(err ?: "模型目录导入完成：已加入模型列表，可直接点「加载」")
        }
    }

    fun cancelDownload() {
        MobiInferHost.cancelDownload()
    }

    /** 删除已下载的模型文件（仅本应用私有目录；不影响对话记录）。 */
    fun delete(id: String) {
        val entry = getState().mobiInfer.catalog.firstOrNull { it.id == id } ?: return
        scope.launch {
            MobiInferHost.deleteModel(app, entry)
            toast("已删除「${entry.name} ${entry.tier}」")
        }
    }

    /** 用内嵌 MobiInfer 引擎加载模型，并创建/切换为本地配置档（isLocal=true）。 */
    fun load(id: String) {
        val entry = getState().mobiInfer.catalog.firstOrNull { it.id == id } ?: return
        if (!getState().settings.miEngineEnabled) {
            toast("MobiInfer 引擎已关闭：请先在「MobiInfer 引擎设置」里打开总开关")
            return
        }
        scope.launch {
            // 已加载同一模型时点「重新加载」：强制卸载后按最新引擎设置重新加载
            val forceReload = MobiInferHost.state.value.loadedId == id && MobiInferHost.state.value.runningPort > 0
            val err = MobiInferHost.load(app, entry, getState().settings.toMobiInferLoadOptions(), force = forceReload)
            if (err == null) {
                activateProfile(entry)
                toast("已加载「${entry.name} ${entry.tier}」，当前会话已切到本地模型「MobiInfer · ${entry.name} ${entry.tier}」")
            } else {
                toast(err)
            }
        }
    }

    fun unload() {
        scope.launch {
            MobiInferHost.unload()
            toast("已卸载 MobiInfer 模型并释放 NPU 内存")
        }
    }

    /** 把当前已加载的 MobiInfer 模型对应的本地配置档设为当前会话使用的模型。 */
    fun useLoaded() {
        val entry = MobiInferHost.loadedEntry() ?: return
        if (getState().settings.localBackend != LocalBackend.MOBIINFER) {
            updateState { it.copy(settings = it.settings.copy(localBackend = LocalBackend.MOBIINFER, localModelEnabled = true)) }
            store.saveSettings(getState().settings)
        }
        activateProfile(entry)
        toast("当前会话已使用本地模型「MobiInfer · ${entry.name} ${entry.tier}」")
    }

    private fun activateProfile(entry: MobiInferCatalogEntry) {
        val st = MobiInferHost.state.value
        if (st.runningPort <= 0) return
        val pid = "mobiinfer-local"
        val settings = getState().settings
        val profile = ProviderProfile(
            id = pid,
            name = "MobiInfer · ${entry.name} ${entry.tier}",
            baseUrl = "",
            apiKey = "",
            model = entry.id,
            toolCalling = true,
            vision = entry.vision,
            reasoning = true,
            reasoningOnly = false,
            allowDisableReasoning = true,
            streaming = true,
            defaultEffort = Effort.AUTO,
            contextInput = settings.miContextSize,
            contextOutput = maxOf(4096, settings.miMaxTokens),
            temperature = settings.miTemperature,
            maxTokens = settings.miMaxTokens,
            timeoutSec = 600,
            lastTestOk = true,
            localModelId = entry.id,
            localBackend = LocalBackend.MOBIINFER.name,
        )
        val s = getState()
        val exists = s.profiles.any { it.id == pid }
        val profiles = if (exists) s.profiles.map { if (it.id == pid) profile else it } else s.profiles + profile
        val convs = s.conversations.map { c -> if (c.id == s.currentConversationId) c.copy(profileId = pid) else c }
        updateState {
            it.copy(
                profiles = profiles,
                conversations = convs,
                settings = it.settings.copy(
                    localBackend = LocalBackend.MOBIINFER,
                    localModelEnabled = true,
                    defaultProfileId = pid,
                ),
                localLoadedKey = entry.id,
                localLoadedSummary = "MobiInfer · ${entry.name} ${entry.tier} · ${st.backendDesc}",
            )
        }
        persistProfiles(profiles)
        persistConversations(convs)
        store.saveSettings(getState().settings)
    }
}
