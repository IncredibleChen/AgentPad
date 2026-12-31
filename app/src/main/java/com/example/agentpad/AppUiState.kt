package com.example.agentpad

import com.example.agentpad.data.AppSettings
import com.example.agentpad.data.AttachmentRef
import com.example.agentpad.data.ConnectionReport
import com.example.agentpad.data.Connector
import com.example.agentpad.data.Conversation
import com.example.agentpad.data.FilePreviewState
import com.example.agentpad.data.MemoryVitals
import com.example.agentpad.data.MobiInferUiState
import com.example.agentpad.data.PendingToolConfirmation
import com.example.agentpad.data.ProviderProfile
import com.example.agentpad.data.ScheduledTask
import com.example.agentpad.data.SearchTestReport
import com.example.agentpad.data.Skill
import com.example.agentpad.data.office.DocumentUiState
import com.example.agentpad.data.usableWhen

/** 主导航目的地。 */
enum class Destination { CHAT, API, SETTINGS, EXPERTS, SCHEDULED, LIBRARY, ASSISTANTS, PROJECTS, DISCOVER }

/**
 * 流式生成中的助手消息草稿：独立于全局 [AppUiState]。
 * 流式 flush 只更新这一份轻量状态，避免每 ~40ms 复制整个 conversations 列表与全部消息对象；
 * 持久化 / 结束 / 停止时再合并回会话消息。
 */
data class StreamingDraft(
    val active: Boolean = false,
    val conversationId: String? = null,
    val messageId: String? = null,
    val content: String = "",
    val reasoning: String = "",
)

/**
 * 全局界面状态：由 [AppViewModel] 持有，经 StateFlow 暴露给 Compose。
 * 体积较大的子域已有各自的状态对象（[DocumentUiState]、[FilePreviewState]、[MobiInferUiState]）。
 */
data class AppUiState(
    val profiles: List<ProviderProfile> = emptyList(),
    val conversations: List<Conversation> = emptyList(),
    val currentConversationId: String? = null,
    val destination: Destination = Destination.CHAT,
    val streaming: Boolean = false,
    /** 正在用当前模型增强输入框里的提示词（星星按钮加载态）。 */
    val enhancingPrompt: Boolean = false,
    val settings: AppSettings = AppSettings(),
    val editingProfile: ProviderProfile? = null,
    val testing: Boolean = false,
    val testReport: ConnectionReport? = null,
    val importSelection: Set<String> = emptySet(),
    val draftModels: List<String> = emptyList(),
    val fetchingModels: Boolean = false,
    val probing: Boolean = false,
    val auxOpen: Boolean = false,
    val auxTab: Int = 0,
    /** 右上角侧边栏图标上的「新文件」角标：仅在有新文件出现（如 AI 新建文档）时累加，用户查看/操作侧栏后清零。 */
    val sidebarNewFiles: Int = 0,
    /** 三栏布局：左侧会话栏与右侧文档编辑区宽度（dp），长按分隔线拖动调整。 */
    val leftPaneDp: Float = 280f,
    val rightPaneDp: Float = 380f,
    val doc: DocumentUiState = DocumentUiState(),
    /** 右侧栏文件预览标签页（HTML / JSON / Markdown / 文本代码 / 图片 / PDF 等非 Office 附件）。 */
    val filePreview: FilePreviewState = FilePreviewState(),
    val apiCompactEditor: Boolean = false,
    val pendingFiles: List<AttachmentRef> = emptyList(),
    val importingFile: Boolean = false,
    val library: List<AttachmentRef> = emptyList(),
    val tasks: List<ScheduledTask> = emptyList(),
    val projects: List<String> = emptyList(),
    val expandedProject: String? = null,
    val customSkills: List<Skill> = emptyList(),
    /** 工具连接器：共享 Base URL / 鉴权的 HTTP 工具集合，启用后注入工具循环。 */
    val connectors: List<Connector> = emptyList(),
    val extensionTab: Int = 0,
    val searching: Boolean = false,
    val searchStatus: String = "",
    val searchTesting: Boolean = false,
    val searchTestReport: SearchTestReport? = null,
    // ---------- 模型设置：API 调用 / 本地模型 ----------
    val modelTab: Int = 0,
    /** 高危 / 外发工具执行前的阻塞式确认弹窗请求（null 表示无待确认操作）。 */
    val toolConfirm: PendingToolConfirmation? = null,
    /** 当前实际加载的本地配置（用于「实际 vs 待生效」只读对比）。 */
    val localLoadedSummary: String? = null,
    /** 当前引擎实际已加载的本地模型键（未加载为 null），用于解析参数作用配置档。 */
    val localLoadedKey: String? = null,
    /** 温控非阻塞提示（设备发热时显示，不遮挡对话）。 */
    val thermalWarning: String = "",
    /** 内存监控快照（约每 3 秒采样系统可用内存，用于聊天页「剩余内存」胶囊与自动换出）。 */
    val memory: MemoryVitals = MemoryVitals(),
    /** 已换出到存储的 swap 文件占用字节数。 */
    val swapBytes: Long = 0L,
    /** MobiInfer 内嵌引擎（模型目录 / 下载进度 / 加载状态）。 */
    val mobiInfer: MobiInferUiState = MobiInferUiState(),
) {
    val currentConversation: Conversation?
        get() = conversations.firstOrNull { it.id == currentConversationId }

    val activeProfile: ProviderProfile?
        get() {
            val conv = currentConversation
            // 本地模型总开关关闭时，本地配置档不可选用，自动回退到远程档
            val usable = profiles.usableWhen(settings.localModelEnabled)
            return usable.firstOrNull { it.id == conv?.profileId }
                ?: usable.firstOrNull { it.id == settings.defaultProfileId }
                ?: usable.firstOrNull()
        }

    /**
     * 「本地模型 → 引擎与参数」当前应作用的本地配置档：优先引擎实际已加载模型对应的配置档，
     * 其次任一可用本地档；全部悬空时返回 null。
     */
    val localTargetProfile: ProviderProfile?
        get() {
            if (!settings.miEngineEnabled) return null
            val loaded = localLoadedKey
            return profiles.firstOrNull { it.isLocal && loaded != null && it.localModelId == loaded }
                ?: profiles.firstOrNull { it.isLocal }
        }
}
