package com.example.agentpad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.agentpad.data.FileKind
import com.example.agentpad.data.Skill
import com.example.agentpad.data.SkillCategory

/**
 * AgentPad 品牌标记：渐变对话气泡 + 镂空四角星，与应用启动图标同一套视觉。
 */
@Composable
fun AppMark(modifier: Modifier = Modifier, size: Dp = 30.dp) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val bubble = Path().apply {
            addRoundRect(
                RoundRect(
                    rect = Rect(0.05f * w, 0.13f * h, 0.95f * w, 0.75f * h),
                    cornerRadius = CornerRadius(0.27f * w, 0.27f * w),
                )
            )
            moveTo(0.24f * w, 0.71f * h)
            lineTo(0.19f * w, 0.96f * h)
            lineTo(0.47f * w, 0.76f * h)
            close()
        }
        drawPath(
            path = bubble,
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF66F5DA), Color(0xFF3FC8E8), Color(0xFF4F7DFF)),
                start = Offset(0f, 0f),
                end = Offset(w, h),
            ),
        )
        // 气泡内高光
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color.White.copy(alpha = 0.35f), Color.Transparent),
                center = Offset(0.3f * w, 0.26f * h),
                radius = 0.32f * w,
            ),
            radius = 0.32f * w,
            center = Offset(0.3f * w, 0.26f * h),
        )
        drawPath(
            path = sparklePath(0.52f * w, 0.44f * h, 0.21f * w),
            color = Color(0xFF0A1218),
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.9f),
            radius = 0.035f * w,
            center = Offset(0.73f * w, 0.30f * h),
        )
    }
}

private fun sparklePath(cx: Float, cy: Float, r: Float): Path = Path().apply {
    val k = r * 0.16f
    val t = r * 0.55f
    moveTo(cx, cy - r)
    cubicTo(cx + k, cy - t, cx + t, cy - k, cx + r, cy)
    cubicTo(cx + t, cy + k, cx + k, cy + t, cx, cy + r)
    cubicTo(cx - k, cy + t, cx - t, cy + k, cx - r, cy)
    cubicTo(cx - t, cy - k, cx - k, cy - t, cx, cy - r)
    close()
}

/** 技能 / 专家的彩色图形徽标：渐变圆角块（或圆形头像）内绘制对应主题图标。 */
@Composable
fun SkillBadge(skill: Skill, size: Dp = 30.dp, circular: Boolean = false) {
    val (start, end) = skillColors(skill)
    val shape = if (circular) CircleShape else RoundedCornerShape(size * 0.3f)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(Brush.linearGradient(listOf(start, end)))
            .border(0.8.dp, Color.White.copy(alpha = 0.28f), shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = skillIcon(skill),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(size * 0.56f),
        )
    }
}

private fun skillColors(skill: Skill): Pair<Color, Color> = when {
    skill.local -> Color(0xFF2DD4BF) to Color(0xFF0F8F86)
    skill.id == "expert-writer" -> Color(0xFFFB923C) to Color(0xFFD9480F)
    skill.id == "expert-analyst" -> Color(0xFF38BDF8) to Color(0xFF0369A1)
    skill.id == "expert-english" -> Color(0xFF34D399) to Color(0xFF047857)
    skill.id == "expert-reviewer" -> Color(0xFF818CF8) to Color(0xFF4338CA)
    skill.id == "expert-coach" -> Color(0xFFA78BFA) to Color(0xFF6D28D9)
    skill.id == "expert-life" -> Color(0xFFF472B6) to Color(0xFFBE185D)
    else -> when (skill.category) {
        SkillCategory.OFFICE -> Color(0xFF60A5FA) to Color(0xFF2563EB)
        SkillCategory.WRITING -> Color(0xFFFB923C) to Color(0xFFEA580C)
        SkillCategory.LEARNING -> Color(0xFF34D399) to Color(0xFF059669)
        SkillCategory.CODE -> Color(0xFF818CF8) to Color(0xFF4F46E5)
        SkillCategory.LIFE -> Color(0xFFF472B6) to Color(0xFFDB2777)
    }
}

fun skillIcon(skill: Skill): ImageVector = when {
    skill.local -> AppIcons.Wand
    skill.id.startsWith("expert-") -> when (skill.id) {
        "expert-writer" -> AppIcons.Pen
        "expert-analyst" -> AppIcons.Chart
        "expert-english" -> AppIcons.Globe
        "expert-reviewer" -> AppIcons.Code
        "expert-coach" -> AppIcons.Book
        "expert-life" -> AppIcons.Compass
        else -> AppIcons.Expert
    }
    else -> when (skill.id) {
        "weekly-report", "meeting-notes" -> AppIcons.FileText
        "email-polish" -> AppIcons.Pen
        "translate" -> AppIcons.Globe
        "summary" -> AppIcons.Book
        "code-review" -> AppIcons.Code
        "data-insight" -> AppIcons.Table
        "xiaohongshu" -> AppIcons.Sparkle
        "study-plan" -> AppIcons.Book
        "travel-plan" -> AppIcons.Compass
        else -> when (skill.category) {
            SkillCategory.OFFICE -> AppIcons.FileText
            SkillCategory.WRITING -> AppIcons.Pen
            SkillCategory.LEARNING -> AppIcons.Book
            SkillCategory.CODE -> AppIcons.Code
            SkillCategory.LIFE -> AppIcons.Compass
        }
    }
}

fun discoverIcon(category: SkillCategory): ImageVector = when (category) {
    SkillCategory.OFFICE -> AppIcons.FileText
    SkillCategory.WRITING -> AppIcons.Pen
    SkillCategory.LEARNING -> AppIcons.Book
    SkillCategory.CODE -> AppIcons.Code
    SkillCategory.LIFE -> AppIcons.Compass
}

fun fileKindIcon(kind: FileKind): ImageVector = when (kind) {
    FileKind.IMAGE -> AppIcons.ImageIcon
    FileKind.XLSX -> AppIcons.Table
    FileKind.PPTX -> AppIcons.Layers
    FileKind.HTML, FileKind.JSON, FileKind.CODE -> AppIcons.Code
    FileKind.MARKDOWN, FileKind.TEXT -> AppIcons.FileText
    FileKind.PDF -> AppIcons.FileText
    FileKind.DOCX -> AppIcons.FileText
    FileKind.OTHER -> AppIcons.FileText
}
