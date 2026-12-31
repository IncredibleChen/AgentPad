package com.example.agentpad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.example.agentpad.data.SearchSource
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 轻量 Markdown 渲染（无第三方依赖）：
 * 支持标题、段落、无序/有序列表、引用、围栏代码块、表格与分隔线，
 * 行内支持 **粗体** 与 `行内代码`。用于助手消息展示。
 */
sealed interface MdBlock {
    data class Paragraph(val text: String) : MdBlock
    data class Heading(val level: Int, val text: String) : MdBlock
    data class ListItem(val ordered: Boolean, val index: Int, val text: String) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Code(val lang: String, val code: String) : MdBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
    data object Rule : MdBlock
}

private val BULLET = Regex("^[-*+•]\\s+(.*)$")
private val ORDERED = Regex("^(\\d+)[.)、]\\s+(.*)$")
private val HEADING = Regex("^(#{1,4})\\s+(.*)$")
private val SEP_CELL = Regex("^:?-{1,}:?$")

private fun isTableRow(t: String): Boolean = t.count { it == '|' } >= 1 && !t.startsWith("```")

private fun isTableSeparator(t: String): Boolean {
    if (!t.contains('-') || !t.contains('|')) return false
    val cells = splitTableRow(t)
    return cells.isNotEmpty() && cells.all { SEP_CELL.matches(it) }
}

private fun splitTableRow(t: String): List<String> {
    var s = t.trim()
    if (s.startsWith("|")) s = s.substring(1)
    if (s.endsWith("|")) s = s.dropLast(1)
    return s.split('|').map { it.trim() }
}

internal fun parseMarkdown(raw: String): List<MdBlock> {
    val lines = raw.replace("\r\n", "\n").split('\n')
    val blocks = mutableListOf<MdBlock>()
    val para = StringBuilder()
    fun flushPara() {
        if (para.isNotBlank()) {
            blocks.add(MdBlock.Paragraph(para.toString().trim()))
            para.clear()
        }
    }
    var i = 0
    while (i < lines.size) {
        val t = lines[i].trim()
        when {
            t.startsWith("```") -> {
                flushPara()
                val lang = t.removePrefix("```").trim()
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(lines[i])
                    i++
                }
                if (i < lines.size) i++
                blocks.add(MdBlock.Code(lang, code.toString()))
            }
            t.isEmpty() -> {
                flushPara()
                i++
            }
            t == "---" || t == "***" || t == "___" -> {
                flushPara()
                blocks.add(MdBlock.Rule)
                i++
            }
            HEADING.matches(t) -> {
                flushPara()
                val m = HEADING.find(t)!!
                blocks.add(MdBlock.Heading(m.groupValues[1].length, m.groupValues[2].trim()))
                i++
            }
            isTableRow(t) && i + 1 < lines.size && isTableSeparator(lines[i + 1].trim()) -> {
                flushPara()
                val header = splitTableRow(t)
                i += 2
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && isTableRow(lines[i].trim())) {
                    rows.add(splitTableRow(lines[i].trim()))
                    i++
                }
                blocks.add(MdBlock.Table(header, rows))
            }
            BULLET.matches(t) -> {
                flushPara()
                blocks.add(MdBlock.ListItem(false, 0, BULLET.find(t)!!.groupValues[1]))
                i++
            }
            ORDERED.matches(t) -> {
                flushPara()
                val m = ORDERED.find(t)!!
                blocks.add(MdBlock.ListItem(true, m.groupValues[1].toIntOrNull() ?: 1, m.groupValues[2]))
                i++
            }
            t.startsWith(">") -> {
                flushPara()
                blocks.add(MdBlock.Quote(t.removePrefix(">").trim()))
                i++
            }
            else -> {
                if (para.isNotEmpty()) para.append('\n')
                para.append(t)
                i++
            }
        }
    }
    flushPara()
    return blocks
}

@Composable
internal fun inlineMarkdown(
    text: String,
    color: Color,
    sources: List<SearchSource> = emptyList(),
    onOpenUrl: (String) -> Unit = {},
): AnnotatedString {
    val cs = MaterialTheme.colorScheme
    val openUrl = rememberUpdatedState(onOpenUrl)
    return remember(text, color, sources, cs.surfaceVariant, cs.secondary, cs.secondaryContainer) {
        buildAnnotatedString {
            val citeStyle = SpanStyle(
                color = cs.secondary,
                fontWeight = FontWeight.SemiBold,
                background = cs.secondaryContainer,
            )
            var i = 0
            loop@ while (i < text.length) {
                when {
                    text.startsWith("**", i) || text.startsWith("__", i) -> {
                        val marker = text.substring(i, i + 2)
                        val end = text.indexOf(marker, i + 2)
                        if (end > i + 2) {
                            pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = color))
                            append(text.substring(i + 2, end).replace("`", ""))
                            pop()
                            i = end + 2
                        } else {
                            append(marker)
                            i += 2
                        }
                    }
                    text[i] == '`' -> {
                        val end = text.indexOf('`', i + 1)
                        if (end > i + 1) {
                            pushStyle(
                                SpanStyle(
                                    fontFamily = FontFamily.Monospace,
                                    background = cs.surfaceVariant,
                                    color = cs.secondary,
                                ),
                            )
                            append(" ${text.substring(i + 1, end)} ")
                            pop()
                            i = end + 1
                        } else {
                            append('`')
                            i++
                        }
                    }
                    // 引用脚标 [n] 与内嵌原文链接 [标题](https://...)：点击直接打开对应来源原文
                    text[i] == '[' && sources.isNotEmpty() -> {
                        val close = text.indexOf(']', i + 1)
                        if (close > i + 1 && close - i <= 120) {
                            val label = text.substring(i + 1, close)
                            val paren = close + 1
                            val endParen = if (text.startsWith("](", close)) text.indexOf(')', paren + 1) else -1
                            val url = if (endParen > paren) text.substring(paren + 1, endParen) else ""
                            val cited = label.toIntOrNull()?.let { sources.getOrNull(it - 1) }
                            when {
                                url.startsWith("http://") || url.startsWith("https://") -> {
                                    pushLink(
                                        LinkAnnotation.Clickable("source_link", TextLinkStyles(style = citeStyle)) {
                                            openUrl.value(url)
                                        },
                                    )
                                    append(label)
                                    pop()
                                    i = endParen + 1
                                    continue@loop
                                }
                                cited != null && cited.url.isNotBlank() -> {
                                    pushLink(
                                        LinkAnnotation.Clickable("source_cite", TextLinkStyles(style = citeStyle)) {
                                            openUrl.value(cited.url)
                                        },
                                    )
                                    append("[$label]")
                                    pop()
                                    i = close + 1
                                    continue@loop
                                }
                            }
                        }
                        append(text[i])
                        i++
                    }
                    else -> {
                        append(text[i])
                        i++
                    }
                }
            }
        }
    }
}

@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
    sources: List<SearchSource> = emptyList(),
    onOpenUrl: (String) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val blocks = remember(text) { parseMarkdown(text) }
    // 允许用户长按选中并复制 AI 回答中的任意片段（跨段落 / 列表 / 代码块 / 表格）
    SelectionContainer(modifier = modifier.fillMaxWidth()) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Paragraph -> Text(
                    inlineMarkdown(block.text, color, sources, onOpenUrl),
                    style = MaterialTheme.typography.bodyLarge,
                    color = color,
                )
                is MdBlock.Heading -> {
                    val style = when (block.level) {
                        1 -> MaterialTheme.typography.titleMedium
                        2 -> MaterialTheme.typography.titleSmall
                        else -> MaterialTheme.typography.labelLarge
                    }
                    Text(
                        inlineMarkdown(block.text, color, sources, onOpenUrl),
                        style = style,
                        color = color,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                is MdBlock.ListItem -> Row(Modifier.fillMaxWidth()) {
                    Text(
                        if (block.ordered) "${block.index}." else "•",
                        style = MaterialTheme.typography.bodyLarge,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.width(24.dp),
                    )
                    Text(
                        inlineMarkdown(block.text, color, sources, onOpenUrl),
                        style = MaterialTheme.typography.bodyLarge,
                        color = color,
                        modifier = Modifier.weight(1f),
                    )
                }
                is MdBlock.Quote -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    Box(
                        Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(2.dp))
                            .background(cs.secondary),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        inlineMarkdown(block.text, cs.onSurfaceVariant, sources, onOpenUrl),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
                is MdBlock.Code -> CodeBlock(block)
                is MdBlock.Table -> TableBlock(block)
                MdBlock.Rule -> ThinDivider(Modifier.padding(vertical = 2.dp))
            }
        }
    }
    }
}

@Composable
private fun CodeBlock(block: MdBlock.Code) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(cs.surfaceVariant)
            .border(1.dp, cs.outlineVariant, RoundedCornerShape(10.dp)),
    ) {
        if (block.lang.isNotBlank()) {
            Text(
                block.lang,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp, top = 8.dp),
            )
        }
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp)) {
            Text(
                block.code,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 19.sp,
                ),
                color = cs.onSurface,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun TableBlock(block: MdBlock.Table) {
    val cs = MaterialTheme.colorScheme
    val cols = maxOf(block.header.size, block.rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, cs.outlineVariant, RoundedCornerShape(10.dp)),
    ) {
        Row(Modifier.fillMaxWidth().background(cs.surfaceVariant)) {
            for (c in 0 until cols) {
                Box(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Text(
                        inlineMarkdown(block.header.getOrElse(c) { "" }, cs.onSurface),
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurface,
                    )
                }
            }
        }
        block.rows.forEach { row ->
            ThinDivider()
            Row(Modifier.fillMaxWidth()) {
                for (c in 0 until cols) {
                    Box(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Text(
                            inlineMarkdown(row.getOrElse(c) { "" }, cs.onSurface),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurface,
                        )
                    }
                }
            }
        }
    }
}
