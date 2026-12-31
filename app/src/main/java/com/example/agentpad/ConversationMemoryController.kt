package com.example.agentpad

import android.app.Application
import android.os.SystemClock
import android.util.Log
import com.example.agentpad.data.AppStore
import com.example.agentpad.data.Conversation
import com.example.agentpad.data.ConversationSwapStore
import com.example.agentpad.data.MemoryGuard
import com.example.agentpad.data.MemoryPressure
import com.example.agentpad.data.MemorySwapPolicy
import com.example.agentpad.data.MobiInferHost
import com.example.agentpad.data.VlmMediaCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 内存轮询间隔（聊天页「剩余内存」胶囊与自动存储换出共用）。 */
private const val MEMORY_POLL_INTERVAL_MS = 3000L
/** 自动换出的最小间隔，避免一次内存低谷内反复写盘。 */
private const val MEMORY_SWAP_DEBOUNCE_MS = 4000L
/** 进入应用后释放后台内存的最小间隔（避免频繁来回切换反复清理）。 */
private const val FOREGROUND_RELEASE_MIN_INTERVAL_MS = 30_000L

/**
 * 内存治理控制器：系统内存采样、压力换出（会话正文 → swap 文件）、前台释放、会话读回与持久化回填。
 * 从 AppViewModel 拆出，独立负责内存域的状态转换；通过 [getState] / [updateState] 读写全局状态。
 */
class ConversationMemoryController(
    private val app: Application,
    private val scope: CoroutineScope,
    private val store: AppStore,
    private val getState: () -> AppUiState,
    private val updateState: ((AppUiState) -> AppUiState) -> Unit,
    private val persist: (List<Conversation>) -> Unit,
    private val clearPreviewCache: () -> Unit,
    private val toast: (String) -> Unit,
    /** 是否有在途生成 / 加载任务：有任务时不卸载空闲本地模型。 */
    private val isBusy: () -> Boolean,
) {
    /** 会话正文的内存 → 存储换出仓库（应用私有目录 files/memory_swap）。 */
    private val swapStore = ConversationSwapStore(File(app.filesDir, "memory_swap"))
    @Volatile
    private var lastSwapPassAt = 0L
    /** 启动时的 swap 清理完成信号：进入前台释放内存前先等它，避免与清理竞争把刚换出的正文删掉。 */
    private val swapStoreReady = kotlinx.coroutines.CompletableDeferred<Unit>()
    @Volatile
    private var lastForegroundReleaseAt = 0L

    /** 每 3 秒采样系统可用内存：刷新聊天页「剩余内存」胶囊；内存偏低时把非当前会话正文换出到存储。 */
    suspend fun runMonitor() {
        // 启动时所有会话已从持久层完整载入；上个进程遗留的 swap 文件已是孤儿，先清掉
        val initialBytes = withContext(Dispatchers.IO) {
            runCatching { swapStore.clearAll() }
            swapStore.totalBytes()
        }
        updateState { it.copy(swapBytes = initialBytes) }
        swapStoreReady.complete(Unit)
        while (true) {
            val vitals = withContext(Dispatchers.IO) { MemoryGuard.sample(app) }
            if (vitals != getState().memory) updateState { it.copy(memory = vitals) }
            if (vitals.pressure != MemoryPressure.NORMAL) swapOutForPressure(vitals.pressure)
            delay(MEMORY_POLL_INTERVAL_MS)
        }
    }

    /** 内存压力：清理非当前会话的 VLM 压缩缓存；换出非当前会话正文；严重压力且空闲时卸载本地模型。 */
    fun onTrimMemory(critical: Boolean) {
        val keepConversation = getState().currentConversationId
        scope.launch(Dispatchers.IO) {
            runCatching { VlmMediaCache.clearOtherSessions(app.cacheDir, keepConversation) }
            runCatching { clearPreviewCache() }
        }
        // 把非当前会话的消息正文落盘换出到存储，降低内存压力（先于卸载模型的更轻量手段）
        swapOutForPressure(if (critical) MemoryPressure.CRITICAL else MemoryPressure.ELEVATED)
        if (!critical) return
        if (isBusy()) return
        if (MobiInferHost.state.value.loadedId == null) return
        scope.launch {
            runCatching { MobiInferHost.unload() }
            updateState { it.copy(localLoadedSummary = null, localLoadedKey = null) }
            toast("内存压力较高，已释放空闲本地模型；下次提问将重新加载")
        }
    }

    /**
     * 进入应用（冷启动或从后台回到前台）后自动释放本应用可回收的内存：
     * 1) 清掉本应用非当前会话的图片/预览缓存；2) 换出非当前会话正文；3) 重新采样并提示释放结果。
     * 不尝试结束其它应用的后台进程（Android 14+ 已限制该能力，且徒增权限与扫描开销）。
     */
    fun onAppForeground() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastForegroundReleaseAt < FOREGROUND_RELEASE_MIN_INTERVAL_MS) return
        lastForegroundReleaseAt = now
        val before = MemoryGuard.sample(app)
        scope.launch(Dispatchers.IO) {
            swapStoreReady.await()
            val keepId = getState().currentConversationId
            runCatching { VlmMediaCache.clearOtherSessions(app.cacheDir, keepId) }
            clearPreviewCache()
            val swappedCount = swapOutAllInactive()
            runCatching { Runtime.getRuntime().gc() }
            val after = MemoryGuard.sample(app)
            val availGain = after.availMb - before.availMb
            val pssFreed = (before.pssMb - after.pssMb).coerceAtLeast(0L)
            Log.i("AppViewModel", "foreground memory release: swappedConvs=$swappedCount avail=${before.availMb}->${after.availMb}MB pss=${before.pssMb}->${after.pssMb}MB")
            withContext(Dispatchers.Main) {
                updateState { it.copy(memory = after, swapBytes = swapStore.totalBytes()) }
                if (swappedCount > 0 || availGain >= 32 || pssFreed >= 8) {
                    val detail = buildList {
                        if (swappedCount > 0) add("换出 $swappedCount 个历史会话")
                        if (pssFreed > 0) add("本应用 -${pssFreed}MB")
                    }.joinToString("，")
                    toast("已释放后台内存：可用 ${MemoryGuard.formatMb(before.availMb)} → ${MemoryGuard.formatMb(after.availMb)}" + if (detail.isNotBlank()) "（$detail）" else "")
                }
            }
        }
    }

    /** 内存紧张时自动把非当前会话的正文写到 swap 文件并从内存状态换出（仅留占位）。流式生成期间跳过。 */
    private fun swapOutForPressure(pressure: MemoryPressure) {
        val quota = MemorySwapPolicy.quotaFor(pressure)
        if (quota <= 0) return
        val snapshot = getState()
        if (snapshot.streaming) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastSwapPassAt < MEMORY_SWAP_DEBOUNCE_MS) return
        val targets = MemorySwapPolicy.candidates(snapshot.conversations, snapshot.currentConversationId).take(quota)
        if (targets.isEmpty()) return
        lastSwapPassAt = now
        scope.launch(Dispatchers.IO) {
            val swapped = targets.mapNotNull { c -> if (swapStore.store(c)) c.id else null }.toSet()
            if (swapped.isEmpty()) return@launch
            updateState { st ->
                st.copy(
                    conversations = st.conversations.map { c ->
                        if (c.id in swapped && !c.swapped && c.id != st.currentConversationId) MemorySwapPolicy.placeholderOf(c) else c
                    },
                    swapBytes = swapStore.totalBytes(),
                )
            }
        }
    }

    /** 把所有非当前会话的正文换出到存储（无配额限制），返回换出的会话数。 */
    private fun swapOutAllInactive(): Int {
        val snapshot = getState()
        if (snapshot.streaming) return 0
        val targets = MemorySwapPolicy.candidates(snapshot.conversations, snapshot.currentConversationId)
        if (targets.isEmpty()) return 0
        val swapped = targets.mapNotNull { c -> if (swapStore.store(c)) c.id else null }.toSet()
        if (swapped.isEmpty()) return 0
        updateState { st ->
            st.copy(
                conversations = st.conversations.map { c ->
                    if (c.id in swapped && !c.swapped && c.id != st.currentConversationId) MemorySwapPolicy.placeholderOf(c) else c
                },
                swapBytes = swapStore.totalBytes(),
            )
        }
        return swapped.size
    }

    /** 手动「立即把部分内存压力转移到存储」：把正文最大的若干非当前会话落盘换出，切回会话时自动读回。 */
    fun releaseMemoryToStorage() {
        val snapshot = getState()
        val targets = MemorySwapPolicy.candidates(snapshot.conversations, snapshot.currentConversationId)
            .take(MemorySwapPolicy.MAX_MANUAL_SWAPS)
        if (targets.isEmpty()) {
            toast("没有可换出的历史会话（只有当前会话，或历史会话正文过短）")
            return
        }
        scope.launch {
            // 写 swap 文件走 IO；toast 必须在主线程（scope 默认 Main.immediate）
            val swapped = withContext(Dispatchers.IO) {
                targets.mapNotNull { c -> if (swapStore.store(c)) c.id else null }.toSet()
            }
            if (swapped.isEmpty()) {
                toast("换出到存储失败，请检查设备存储空间")
                return@launch
            }
            val bytes = withContext(Dispatchers.IO) { swapStore.totalBytes() }
            updateState { st ->
                st.copy(
                    conversations = st.conversations.map { c ->
                        if (c.id in swapped && !c.swapped && c.id != st.currentConversationId) MemorySwapPolicy.placeholderOf(c) else c
                    },
                    swapBytes = bytes,
                )
            }
            toast("已把 ${swapped.size} 个历史会话正文换出到存储，切回会话时自动读回")
        }
    }

    /** 若该会话正文已换出到存储，切回前从 swap 文件（或持久化存储兜底）读回完整消息。 */
    fun swapInIfNeeded(id: String) {
        val target = getState().conversations.firstOrNull { it.id == id } ?: return
        if (!target.swapped) return
        val restored = swapStore.load(id) ?: store.loadConversations().firstOrNull { it.id == id } ?: return
        runCatching { swapStore.remove(id) }
        updateState { s ->
            s.copy(
                conversations = s.conversations.map { c ->
                    if (c.id == id) restored.copy(swapped = false) else c
                },
                swapBytes = swapStore.totalBytes(),
            )
        }
    }

    /** 删除会话时同步清理其 swap 文件并刷新占用字节数。 */
    fun removeStored(id: String) {
        runCatching { swapStore.remove(id) }
        updateState { it.copy(swapBytes = swapStore.totalBytes()) }
    }

    /**
     * 真正的持久化（仅 IO 线程调用）：
     * 已换出到存储的会话在内存里只有占位，必须用 swap 文件里的完整正文回填；
     * swap 文件缺失时才退回持久层已有的完整版本（避免每次写盘都全量反序列化）。
     * 绝不能把空壳正文写回持久层（否则等于删除历史消息）。
     */
    fun persistNow(conversations: List<Conversation>) {
        val hasSwapped = conversations.any { it.swapped }
        val resolved = if (!hasSwapped) {
            conversations
        } else {
            var persisted: Map<String, Conversation>? = null
            conversations.map { c ->
                if (!c.swapped) {
                    c
                } else {
                    val fromSwap = swapStore.load(c.id)
                    if (fromSwap != null) {
                        fromSwap.copy(swapped = false)
                    } else {
                        val map = persisted ?: store.loadConversations().associateBy { it.id }.also { persisted = it }
                        (map[c.id] ?: c).copy(swapped = false)
                    }
                }
            }
        }
        store.saveConversations(resolved)
    }
}
