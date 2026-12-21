package com.example.agentpad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.example.agentpad.data.PendingToolConfirmation

/** 高危 / 外发工具执行前的阻塞式确认弹窗：展示完整目标与未截断参数。 */
@Composable
fun ToolConfirmDialog(
    request: PendingToolConfirmation,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
    onTrustAll: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDeny,
        title = { Text(request.title) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "工具：${request.toolName}（${request.toolLabel}）",
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.secondary,
                )
                Text(request.warning, style = MaterialTheme.typography.bodySmall, color = cs.error)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(cs.secondaryContainer)
                        .clickable(onClick = onTrustAll)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        AppIcons.Sparkle,
                        contentDescription = null,
                        tint = cs.onSecondaryContainer,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.size(7.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "一键信任并自动执行 AI 所有操作",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.onSecondaryContainer,
                        )
                        Text(
                            "立即允许本次操作，之后修改文档 / 导出 / 联网搜索不再逐次确认；可在「设置 → 工具执行安全」随时关闭。",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSecondaryContainer.copy(alpha = 0.82f),
                        )
                    }
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(cs.surfaceVariant)
                        .padding(10.dp),
                ) {
                    Text("完整目标", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    Spacer(Modifier.height(2.dp))
                    Text(request.target, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                }
                if (request.keyDetails.isNotBlank()) {
                    Text("关键参数（完整）", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    Text(request.keyDetails, style = MaterialTheme.typography.bodySmall, color = cs.onSurface)
                }
                Text("完整参数 JSON（未截断）", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                Text(
                    request.fullArguments,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = cs.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(cs.surfaceVariant)
                        .padding(10.dp),
                )
            }
        },
        confirmButton = { TextAction("本次允许", onClick = onAllow, tint = cs.secondary) },
        dismissButton = { TextAction("拒绝", onClick = onDeny, tint = cs.error) },
    )
}
