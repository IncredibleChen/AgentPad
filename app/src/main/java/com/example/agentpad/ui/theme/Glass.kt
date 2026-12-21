package com.example.agentpad.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max

@Immutable
data class GlassInfo(
    val enabled: Boolean = false,
    val dark: Boolean = true,
)

val LocalGlass = compositionLocalOf { GlassInfo() }

/**
 * 液态玻璃的底层：缓慢流动的极光色团。
 * 用多层径向渐变叠加实现柔和过渡（API 26+ 通用，无需 RenderEffect / 外部库）。
 */
@Composable
fun LiquidBackground(dark: Boolean, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "liquid_aurora")
    val t1 by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(19000, easing = LinearEasing), RepeatMode.Reverse),
        label = "t1",
    )
    val t2 by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(23000, easing = LinearEasing), RepeatMode.Reverse),
        label = "t2",
    )
    val t3 by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(17000, easing = LinearEasing), RepeatMode.Reverse),
        label = "t3",
    )
    Canvas(modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val m = max(w, h)
        drawRect(
            brush = Brush.verticalGradient(
                if (dark) listOf(Color(0xFF06090E), Color(0xFF0A121B), Color(0xFF070A10))
                else listOf(Color(0xFFF1F6FC), Color(0xFFE9F2FB), Color(0xFFF6F0FB))
            )
        )
        // 深色：青绿 / 蓝 / 紫 / 玫红 / 暖金；浅色：同色系但更柔和通透
        val teal = if (dark) Color(0xFF16C7B2) else Color(0xFF7FE7DA)
        val blue = if (dark) Color(0xFF3B82F6) else Color(0xFF9CC8FF)
        val violet = if (dark) Color(0xFF8B5CF6) else Color(0xFFC9B8FF)
        val rose = if (dark) Color(0xFFF472B6) else Color(0xFFFBB6D3)
        val amber = if (dark) Color(0xFFF59E0B) else Color(0xFFFDE3A7)
        val baseAlpha = if (dark) 0.52f else 0.62f

        fun blob(cx: Float, cy: Float, radius: Float, color: Color, alpha: Float) {
            val c = Offset(cx, cy)
            drawCircle(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0f to color.copy(alpha = alpha),
                        0.45f to color.copy(alpha = alpha * 0.55f),
                        1f to Color.Transparent,
                    ),
                    center = c,
                    radius = radius,
                ),
                radius = radius,
                center = c,
            )
        }

        blob(w * (0.08f + 0.26f * t1), h * (0.12f + 0.12f * t2), m * 0.62f, teal, baseAlpha)
        blob(w * (0.94f - 0.22f * t2), h * (0.18f + 0.20f * t3), m * 0.56f, blue, baseAlpha * 0.88f)
        blob(w * (0.50f + 0.34f * t3), h * (0.98f - 0.18f * t1), m * 0.66f, violet, baseAlpha * 0.80f)
        blob(w * (0.06f + 0.16f * t2), h * (0.90f - 0.12f * t3), m * 0.46f, rose, baseAlpha * 0.65f)
        blob(w * (0.88f - 0.12f * t1), h * (0.80f + 0.10f * t2), m * 0.42f, amber, baseAlpha * 0.42f)

        // 顶部斜向柔光，模拟玻璃上的镜面反射
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (dark) 0.07f else 0.30f),
                    Color.Transparent,
                    Color.Transparent,
                ),
                start = Offset(0f, 0f),
                end = Offset(w * 0.9f, h * 0.7f),
            )
        )
    }
}

/**
 * 玻璃面板：半透明基底 + 顶部高光竖向渐变 + 斜向高光描边。
 * 非玻璃模式退化为普通的「圆角 + 纯色 + 1dp 描边」。
 */
@Composable
fun Modifier.glassSurface(
    shape: Shape,
    base: Color,
    border: Color,
    borderWidth: Dp = 1.dp,
    overlay: Boolean = false,
): Modifier {
    val glass = LocalGlass.current
    if (!glass.enabled) {
        return this.clip(shape).background(base).border(borderWidth, border, shape)
    }
    // 浮层（弹出菜单）需要更高的不透明度，避免底层文字透出影响可读性
    val fill = if (overlay) base.copy(alpha = max(base.alpha, if (glass.dark) 0.94f else 0.96f)) else base
    val specular = if (glass.dark) {
        listOf(
            Color.White.copy(alpha = 0.52f),
            Color.White.copy(alpha = 0.10f),
            Color.White.copy(alpha = 0.30f),
        )
    } else {
        listOf(
            Color.White.copy(alpha = 0.95f),
            Color.White.copy(alpha = 0.35f),
            Color(0xFF1B2A3A).copy(alpha = 0.16f),
        )
    }
    return this
        .clip(shape)
        .background(fill)
        .then(
            Modifier
                .background(
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = if (glass.dark) 0.12f else 0.34f),
                        0.45f to Color.White.copy(alpha = 0.02f),
                        1f to Color.White.copy(alpha = if (glass.dark) 0.05f else 0.12f),
                    )
                )
                .border(borderWidth, Brush.linearGradient(specular), shape)
        )
}
