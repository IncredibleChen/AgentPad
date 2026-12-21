package com.example.agentpad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.agentpad.ui.theme.glassSurface

data class ShortcutItem(val keys: List<String>, val label: String)

data class ShortcutGroup(val title: String, val items: List<ShortcutItem>)

/** 键盘快捷键清单：同时用于帮助面板与设置页入口。 */
val SHORTCUT_GROUPS: List<ShortcutGroup> = listOf(
    ShortcutGroup(
        "对话输入（输入框内）",
        listOf(
            ShortcutItem(listOf("Enter"), "发送消息"),
            ShortcutItem(listOf("Shift", "Enter"), "换行（不发送）"),
            ShortcutItem(listOf("Ctrl", "Enter"), "发送消息（等效 Enter）"),
            ShortcutItem(listOf("Esc"), "停止生成"),
        ),
    ),
    ShortcutGroup(
        "对话与导航",
        listOf(
            ShortcutItem(listOf("Ctrl", "N"), "新建对话"),
            ShortcutItem(listOf("Ctrl", "W"), "开 / 关当前会话的联网搜索"),
            ShortcutItem(listOf("Ctrl", "B"), "窄屏打开侧边栏；宽屏展开/收起右侧文档编辑区"),
            ShortcutItem(listOf("Ctrl", "1"), "对话"),
            ShortcutItem(listOf("Ctrl", "2"), "模型设置"),
            ShortcutItem(listOf("Ctrl", "3"), "扩展中心"),
            ShortcutItem(listOf("Ctrl", "4"), "资料库"),
            ShortcutItem(listOf("Ctrl", "5"), "定时任务"),
            ShortcutItem(listOf("Ctrl", "6"), "设置"),
            ShortcutItem(listOf("Ctrl", ","), "设置"),
        ),
    ),
    ShortcutGroup(
        "通用",
        listOf(
            ShortcutItem(listOf("Ctrl", "/"), "打开 / 关闭本快捷键面板"),
        ),
    ),
)

/** 快捷键帮助面板：圆角玻璃卡片 + 键帽样式，Esc 或 Ctrl + / 关闭。 */
@Composable
fun ShortcutHelpDialog(onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .glassSurface(shape = RoundedCornerShape(22.dp), base = cs.surface, border = cs.outline, overlay = true)
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val ctrl = ev.isCtrlPressed || ev.isMetaPressed
                    if (ev.key == Key.Escape || (ctrl && ev.key == Key.Slash)) {
                        onDismiss()
                        true
                    } else {
                        false
                    }
                }
                .focusRequester(focus)
                .focusable()
                .padding(horizontal = 18.dp, vertical = 14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Keyboard, contentDescription = null, tint = cs.secondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("键盘快捷键", style = MaterialTheme.typography.titleMedium, color = cs.onSurface, modifier = Modifier.weight(1f))
                IconBox(AppIcons.Close, onClick = onDismiss, contentDescription = "关闭快捷键面板")
            }
            Spacer(Modifier.height(4.dp))
            Column(Modifier.fillMaxWidth().heightIn(max = 470.dp).verticalScroll(rememberScrollState())) {
                SHORTCUT_GROUPS.forEach { group ->
                    Text(
                        group.title,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.secondary,
                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                    )
                    group.items.forEach { item -> ShortcutRow(item) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "输入框内 Enter 直接发送，Shift + Enter 换行；快捷键需外接实体键盘或模拟器键盘。",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ShortcutRow(item: ShortcutItem) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.width(142.dp), verticalAlignment = Alignment.CenterVertically) {
            item.keys.forEachIndexed { index, key ->
                if (index > 0) {
                    Text(
                        "+",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 3.dp),
                    )
                }
                KeyCap(key)
            }
        }
        Text(item.label, style = MaterialTheme.typography.bodySmall, color = cs.onSurface, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun KeyCap(text: String) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(cs.surfaceVariant)
            .border(1.dp, cs.outline, RoundedCornerShape(6.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = cs.onSurface,
            maxLines = 1,
        )
    }
}
