package com.example.agentpad.data.office

import com.example.agentpad.data.FileKind
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** 可以交给文档 Agent 读写的 OOXML 类型。 */
val OFFICE_KINDS: Set<FileKind> = setOf(FileKind.DOCX, FileKind.XLSX, FileKind.PPTX)

fun officeKindOf(name: String, mime: String? = null): FileKind? {
    val ext = name.substringAfterLast('.', "").lowercase()
    val m = mime.orEmpty().lowercase()
    return when {
        ext == "docx" || m.contains("wordprocessingml.document") -> FileKind.DOCX
        ext == "xlsx" || m.contains("spreadsheetml.sheet") -> FileKind.XLSX
        ext == "pptx" || m.contains("presentationml.presentation") -> FileKind.PPTX
        else -> null
    }
}

fun officeMime(kind: FileKind): String = when (kind) {
    FileKind.DOCX -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    FileKind.XLSX -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    FileKind.PPTX -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    else -> "application/octet-stream"
}

fun officeExt(kind: FileKind): String = when (kind) {
    FileKind.DOCX -> "docx"
    FileKind.XLSX -> "xlsx"
    FileKind.PPTX -> "pptx"
    else -> "bin"
}

/** 工作区中的一份文档。localPath 为应用私有工作副本；uri 非空时表示来自 SAF 授权的原文件。 */
data class DocumentEntity(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "未命名文档",
    val kind: FileKind = FileKind.DOCX,
    /** 工作副本 / 导出使用的真实扩展名（不含点，如 docx / html / json / png）；旧数据为空时按 Office 类型推断。 */
    val ext: String = "",
    val mime: String = "",
    val uri: String? = null,
    val localPath: String = "",
    val sizeBytes: Long = 0L,
    val rev: Int = 0,
    val contentHash: String = "",
    val sourceHash: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    /** 是否在右侧以标签页形式打开；关闭标签后仍保留在工作区与历史版本中，可重新打开。 */
    val open: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("kind", kind.name)
        if (ext.isNotBlank()) put("ext", ext)
        put("mime", mime)
        if (!uri.isNullOrBlank()) put("uri", uri)
        put("localPath", localPath)
        put("sizeBytes", sizeBytes)
        put("rev", rev)
        put("contentHash", contentHash)
        put("sourceHash", sourceHash)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        put("open", open)
    }

    companion object {
        fun fromJson(o: JSONObject): DocumentEntity = DocumentEntity(
            id = o.optString("id", UUID.randomUUID().toString()),
            name = o.optString("name", "未命名文档"),
            kind = FileKind.entries.firstOrNull { it.name == o.optString("kind", "") } ?: FileKind.DOCX,
            ext = o.optString("ext", ""),
            mime = o.optString("mime", ""),
            uri = o.optString("uri", "").takeIf { it.isNotBlank() },
            localPath = o.optString("localPath", ""),
            sizeBytes = o.optLong("sizeBytes", 0L),
            rev = o.optInt("rev", 0),
            contentHash = o.optString("contentHash", ""),
            sourceHash = o.optString("sourceHash", ""),
            createdAt = o.optLong("createdAt", System.currentTimeMillis()),
            updatedAt = o.optLong("updatedAt", System.currentTimeMillis()),
            open = o.optBoolean("open", true),
        )
    }
}

data class DocRevision(
    val rev: Int,
    val summary: String,
    val source: String = "USER",
    val createdAt: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("rev", rev)
        put("summary", summary)
        put("source", source)
        put("createdAt", createdAt)
    }

    companion object {
        fun fromJson(o: JSONObject): DocRevision = DocRevision(
            rev = o.optInt("rev", 0),
            summary = o.optString("summary", ""),
            source = o.optString("source", "USER"),
            createdAt = o.optLong("createdAt", System.currentTimeMillis()),
        )
    }
}

/** Word 预览块；type = "p" 或 "table"。 */
data class DocBlock(
    val index: Int = 0,
    val type: String = "p",
    val locator: String = "",
    val text: String = "",
    val style: String = "",
    val level: Int = 0,
    val rows: List<List<String>> = emptyList(),
)

data class DocSheet(
    val name: String,
    val rows: List<List<String>> = emptyList(),
    val colCount: Int = 0,
    val truncated: Boolean = false,
    val cellCount: Int = 0,
    /** 预览区域内含公式的单元格：A1 -> 公式文本（不含前导 =）。 */
    val formulas: Map<String, String> = emptyMap(),
)

data class DocSlide(
    val index: Int,
    val title: String = "",
    val lines: List<String> = emptyList(),
)

/** 右侧面板直接渲染的预览场景（与 OOXML 细节解耦）。 */
data class DocPreview(
    val kind: FileKind,
    val blocks: List<DocBlock> = emptyList(),
    val sheets: List<DocSheet> = emptyList(),
    val slides: List<DocSlide> = emptyList(),
    val outline: String = "",
    val warnings: List<String> = emptyList(),
    val charCount: Int = 0,
    val summary: String = "",
)

data class DiffHunk(
    val opIndex: Int,
    val locator: String,
    val kind: String, // ADDED / REMOVED / MODIFIED
    val label: String,
    val before: String = "",
    val after: String = "",
)

data class DocProposal(
    val id: String = UUID.randomUUID().toString(),
    val docId: String,
    val baseRev: Int,
    val summary: String = "",
    val hunks: List<DiffHunk> = emptyList(),
    val preview: DocPreview? = null,
    val warnings: List<String> = emptyList(),
)

enum class DocPanelTab(val label: String) { PREVIEW("预览"), DIFF("变更"), HISTORY("历史") }

data class DocSelection(val locator: String, val text: String)

/** 文档侧栏的完整 UI 状态；由 [com.example.agentpad.data.office.DocumentManager] 统一维护。 */
data class DocumentUiState(
    val docs: List<DocumentEntity> = emptyList(),
    val activeId: String? = null,
    val activeName: String = "",
    val activeKind: FileKind? = null,
    val activeRev: Int = 0,
    val preview: DocPreview? = null,
    val proposal: DocProposal? = null,
    val tab: DocPanelTab = DocPanelTab.PREVIEW,
    val revisions: List<DocRevision> = emptyList(),
    val selection: DocSelection? = null,
    val loading: Boolean = false,
    val busy: Boolean = false,
    val statusMessage: String = "",
    val error: String = "",
    val saveHint: String = "已保存",
    val lastAppliedSummary: String = "",
    val undoTargetRev: Int? = null,
    val selectionQuickHint: String = "",
) {
    val activeDoc: DocumentEntity?
        get() = docs.firstOrNull { it.id == activeId }

    /** 右侧当前打开的标签页（关闭的文档不在其中，但保留在工作区）。 */
    val openDocs: List<DocumentEntity>
        get() = docs.filter { it.open }
}

sealed interface DocEvent {
    data class Opened(val docId: String) : DocEvent
    /** AI 通过 create_document 新建了一份文档。 */
    data class Created(val docId: String, val name: String) : DocEvent
    data class ProposalCreated(val proposal: DocProposal) : DocEvent
    data class Applied(val docId: String, val rev: Int, val summary: String, val source: String = "USER") : DocEvent
    data class Discarded(val proposalId: String) : DocEvent
    data class Reverted(val docId: String, val rev: Int) : DocEvent
    data class Failed(val message: String) : DocEvent
}

/** 工具执行层返回给模型的文档工具错误（以普通中文文本返回即可，不需要抛异常）。 */
class DocToolException(message: String) : Exception(message)

internal fun JSONArray.toListOfJsonObjects(): List<JSONObject> =
    (0 until length()).mapNotNull { optJSONObject(it) }

internal fun JSONArray.toStringList(): List<String> =
    (0 until length()).map { optString(it, "") }
