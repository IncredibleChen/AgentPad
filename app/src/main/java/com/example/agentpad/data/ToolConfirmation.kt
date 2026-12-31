package com.example.agentpad.data

import org.json.JSONArray

/** 高危 / 外发工具执行前的阻塞式确认请求（UI 弹窗展示完整目标与参数，不截断）。 */
data class PendingToolConfirmation(
    val id: String,
    val toolName: String,
    val toolLabel: String,
    val title: String,
    val target: String,
    val keyDetails: String,
    val fullArguments: String,
    val warning: String,
)

/** 需要人工确认的高危 / 外发工具：修改原文档、导出文件到下载目录、联网搜索。 */
val CONFIRM_REQUIRED_TOOLS: Set<String> = setOf("propose_edits", "export_document", "web_search")

fun requiresToolConfirmation(name: String): Boolean = name in CONFIRM_REQUIRED_TOOLS

/** 是否需要在执行前弹窗确认：用户已一键信任（自动执行全部操作）时直接放行。 */
fun shouldConfirmTool(name: String, autoExecuteTools: Boolean): Boolean =
    !autoExecuteTools && requiresToolConfirmation(name)

/**
 * 构造确认弹窗内容：完整展示目标文档 / 检索词 / 修改摘要与完整参数 JSON，不做 160 字符等截断。
 * [docDescResolver] 按 docId 或文件名返回文档完整描述。
 */
fun buildToolConfirmation(
    id: String,
    name: String,
    arguments: String,
    searchProviderLabel: String,
    currentDocDesc: String,
    docDescResolver: (String) -> String,
): PendingToolConfirmation {
    val args = LocalTools.parseToolArgs(arguments)
    val prettyArgs = if (args != null) args.toString(2) else arguments
    val docKey = args?.optString("docId", "").orEmpty().trim()
    val resolvedDoc = when {
        docKey.isNotEmpty() -> docDescResolver(docKey).ifBlank { "未找到文档：$docKey" }
        currentDocDesc.isNotBlank() -> currentDocDesc
        else -> "当前活动文档（工作区中未找到打开文档）"
    }
    return when (name) {
        "propose_edits" -> {
            val summary = args?.optString("summary", "").orEmpty()
            val baseRev = if (args != null && args.has("baseRev") && !args.isNull("baseRev")) {
                args.opt("baseRev")?.toString() ?: "未指定"
            } else {
                "未指定"
            }
            val opsValue = args?.opt("ops")
            val opsText = when {
                opsValue is JSONArray -> opsValue.toString(2)
                opsValue is String -> runCatching { JSONArray(opsValue).toString(2) }.getOrElse { opsValue }
                opsValue == null -> "（未提供）"
                else -> opsValue?.toString() ?: "（未提供）"
            }
            val opsCount = when (opsValue) {
                is JSONArray -> opsValue.length()
                is String -> runCatching { JSONArray(opsValue).length() }.getOrDefault(-1)
                else -> -1
            }
            PendingToolConfirmation(
                id = id,
                toolName = name,
                toolLabel = LocalTools.labelOf(name),
                title = "确认修改原文档",
                target = "目标文档：$resolvedDoc",
                keyDetails = buildString {
                    append("修改摘要：").append(summary.ifBlank { "（未填写）" }).append('\n')
                    append("基于版本：baseRev=").append(baseRev)
                    if (opsCount >= 0) append(" · 修改条数：").append(opsCount)
                    append("\n修改指令（完整）：\n").append(opsText)
                },
                fullArguments = prettyArgs,
                warning = "该操作会直接修改真实文档并立即保存（自动备份旧版本）。",
            )
        }
        "export_document" -> PendingToolConfirmation(
            id = id,
            toolName = name,
            toolLabel = LocalTools.labelOf(name),
            title = "确认导出文档",
            target = "目标文档：$resolvedDoc",
            keyDetails = "导出位置：系统「下载/AgentPad/」目录（Android 10+）或应用文档目录（Android 8/9）\n原文档不会被修改。",
            fullArguments = prettyArgs,
            warning = "该操作会把文档副本写入设备下载目录。",
        )
        "web_search" -> {
            val query = args?.optString("query", "").orEmpty()
            val count = if (args != null && args.has("count") && !args.isNull("count")) {
                args.opt("count")?.toString() ?: "默认 5"
            } else {
                "默认 5"
            }
            PendingToolConfirmation(
                id = id,
                toolName = name,
                toolLabel = LocalTools.labelOf(name),
                title = "确认联网搜索",
                target = "搜索服务：${searchProviderLabel.ifBlank { "已配置的搜索服务" }}",
                keyDetails = "检索词（完整）：$query\n返回条数：$count",
                fullArguments = prettyArgs,
                warning = "该操作会把上述检索词发送给外部搜索服务。",
            )
        }
        else -> PendingToolConfirmation(
            id = id,
            toolName = name,
            toolLabel = LocalTools.labelOf(name),
            title = "确认执行工具",
            target = name,
            keyDetails = "",
            fullArguments = prettyArgs,
            warning = "请确认是否执行该工具。",
        )
    }
}

/** 技能 / 连接器声明的外部 HTTP 工具：执行前完整展示渲染后的请求地址与参数，避免外发超出用户预期。 */
fun buildExternalToolConfirmation(
    id: String,
    name: String,
    arguments: String,
    targetUrl: String,
    connectorName: String,
): PendingToolConfirmation {
    val args = LocalTools.parseToolArgs(arguments)
    val prettyArgs = if (args != null) args.toString(2) else arguments
    val target = buildString {
        append("工具：").append(name)
        if (connectorName.isNotBlank()) append("（连接器：").append(connectorName).append("）")
    }
    return PendingToolConfirmation(
        id = id,
        toolName = name,
        toolLabel = name,
        title = "确认调用外部工具",
        target = target,
        keyDetails = buildString {
            append("请求地址（模板渲染后）：").append(targetUrl.ifBlank { "（未配置）" }).append('\n')
            append("参数（完整）：\n").append(prettyArgs)
        },
        fullArguments = prettyArgs,
        warning = "该操作会向外部服务发起 HTTP 请求；仅应调用你信任、且由你本人配置的工具。",
    )
}
