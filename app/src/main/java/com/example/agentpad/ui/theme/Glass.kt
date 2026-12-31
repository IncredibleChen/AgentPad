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
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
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
fun LiquidBackground(dark: Boolean, accent: Color? = null, modifier: Modifier = Modifier) {
    // 低帧率推进（约 5fps）：极光仍缓慢流动，但重绘负载降一个数量级，避免与 NPU / DMA 抢 GPU/CPU 与发热
    val t by produceState(0f) {
        val start = System.nanoTime()
        while (true) {
            delay(200)
            value = ((System.nanoTime() - start) % 60_000_000_000L) / 60_000_000_000f
        }
    }
    fun tri(x: Float): Float {
        val m = x - kotlin.math.floor(x)
        return 1f - kotlin.math.abs(2f * m - 1f)
    }
    val t1 = tri(t)
    val t2 = tri(t * 0.83f + 0.31f)
    val t3 = tri(t * 1.17f + 0.63f)
    Canvas(modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val m = max(w, h)
        drawRect(
            brush = Brush.verticalGradient(
                if (dark) listOf(Color(0xFF070A12), Color(0xFF0B1322), Color(0xFF070A12))
                else listOf(Color(0xFFF3F6FB), Color(0xFFEAF0F9), Color(0xFFF5F2FA))
            )
        )
        // 纯粹的冷色基底：只保留三团大而柔的光晕；主色跟随用户选择的主题色，其余两团与其调和，低饱和不抢内容
        val a = accent ?: Color(0xFF14B8A6)
        val c1 = a
        val c2 = lerp(a, Color(0xFF3B82F6), 0.55f)
        val c3 = lerp(a, Color(0xFF6366F1), 0.50f)
        val baseAlpha = if (dark) 0.34f else 0.46f

        fun blob(cx: Float, cy: Float, radius: Float, color: Color, alpha: Float) {
            val c = Offset(cx, cy)
            drawCircle(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0f to color.copy(alpha = alpha),
                        0.45f to color.copy(alpha = alpha * 0.5f),
                        1f to Color.Transparent,
                    ),
                    center = c,
                    radius = radius,
                ),
                radius = radius,
                center = c,
            )
        }

        blob(w * (0.10f + 0.14f * t1), h * (0.14f + 0.08f * t2), m * 0.70f, c1, baseAlpha * 0.85f)
        blob(w * (0.92f - 0.12f * t2), h * (0.20f + 0.12f * t3), m * 0.66f, c2, baseAlpha)
        blob(w * (0.50f + 0.18f * t3), h * (0.98f - 0.10f * t1), m * 0.74f, c3, baseAlpha * 0.9f)

        // 顶部斜向柔光，模拟玻璃上的镜面反射
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (dark) 0.09f else 0.32f),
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
