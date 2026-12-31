package com.example.agentpad.ui.theme

import android.app.Activity

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.example.agentpad.data.ThemeMode

private val DarkColors = darkColorScheme(
    primary = Color(0xFFF5F6F7),
    onPrimary = Color(0xFF111213),
    primaryContainer = Color(0xFF2B2D30),
    onPrimaryContainer = Color(0xFFECECEC),
    secondary = Color(0xFF34D3B0),
    onSecondary = Color(0xFF05231D),
    secondaryContainer = Color(0xFF1B3833),
    onSecondaryContainer = Color(0xFFA7EDDC),
    background = Color(0xFF131415),
    onBackground = Color(0xFFECECEC),
    surface = Color(0xFF1A1B1D),
    onSurface = Color(0xFFECECEC),
    surfaceVariant = Color(0xFF25272A),
    onSurfaceVariant = Color(0xFF9FA3AA),
    outline = Color(0xFF34363A),
    outlineVariant = Color(0xFF2A2C30),
    error = Color(0xFFF2695C),
    onError = Color(0xFF1F0705),
    errorContainer = Color(0xFF4A1A15),
    onErrorContainer = Color(0xFFFFD5CF),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF14161A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFECEEF1),
    onPrimaryContainer = Color(0xFF1A1C1F),
    secondary = Color(0xFF0F9D84),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFC9F2E8),
    onSecondaryContainer = Color(0xFF043A30),
    background = Color(0xFFF6F7F9),
    onBackground = Color(0xFF17181A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF17181A),
    surfaceVariant = Color(0xFFEFF0F3),
    onSurfaceVariant = Color(0xFF5F6368),
    outline = Color(0xFFD9DBDF),
    outlineVariant = Color(0xFFE6E8EB),
    error = Color(0xFFC23B2F),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFBE4E1),
    onErrorContainer = Color(0xFF5A140E),
)

private val AppTypography = Typography(
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.Medium),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 25.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 22.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 16.sp),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/** 液态玻璃 · 深色：透明底 + 高透明度冷色玻璃面板，文字保持高对比。 */
private val GlassDarkColors = darkColorScheme(
    primary = Color(0xFFF4FAFF),
    onPrimary = Color(0xFF0A141C),
    primaryContainer = Color(0x33FFFFFF),
    onPrimaryContainer = Color(0xFFF2F7FB),
    secondary = Color(0xFF4FE7CE),
    onSecondary = Color(0xFF04231D),
    secondaryContainer = Color(0x3D2FD9BC),
    onSecondaryContainer = Color(0xFFC4FFF4),
    background = Color.Transparent,
    onBackground = Color(0xFFF2F6FA),
    surface = Color(0x8F121922),
    onSurface = Color(0xFFF3F7FB),
    surfaceVariant = Color(0x661E2A38),
    onSurfaceVariant = Color(0xFFB7C5D3),
    outline = Color(0x52FFFFFF),
    outlineVariant = Color(0x26FFFFFF),
    error = Color(0xFFFF7A6E),
    onError = Color(0xFF2A0805),
    errorContainer = Color(0x664A1A15),
    onErrorContainer = Color(0xFFFFD5CF),
)

/** 液态玻璃 · 浅色：通透的白色磨砂面板浮在柔和极光之上。 */
private val GlassLightColors = lightColorScheme(
    primary = Color(0xFF0F1B24),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0x1F0F1B24),
    onPrimaryContainer = Color(0xFF0F1B24),
    secondary = Color(0xFF0C9E88),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0x3012A88F),
    onSecondaryContainer = Color(0xFF064A3F),
    background = Color.Transparent,
    onBackground = Color(0xFF101820),
    surface = Color(0xB8FFFFFF),
    onSurface = Color(0xFF101820),
    surfaceVariant = Color(0x85FFFFFF),
    onSurfaceVariant = Color(0xFF425466),
    outline = Color(0x33102030),
    outlineVariant = Color(0x1F102030),
    error = Color(0xFFC23B2F),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xCCFBE4E1),
    onErrorContainer = Color(0xFF5A140E),
)

/** 主题色预设（用户可在「设置 → 外观 → 主题色」中选择；也可从色板里自定义任意颜色）。 */
data class ThemeAccentPreset(val id: String, val label: String, val color: Color)

val THEME_ACCENT_PRESETS: List<ThemeAccentPreset> = listOf(
    ThemeAccentPreset("AURORA", "极光青", Color(0xFF14B8A6)),
    ThemeAccentPreset("OCEAN", "深海蓝", Color(0xFF3B82F6)),
    ThemeAccentPreset("VIOLET", "星河紫", Color(0xFF8B5CF6)),
    ThemeAccentPreset("ROSE", "暮光粉", Color(0xFFEC4899)),
    ThemeAccentPreset("AMBER", "琥珀橙", Color(0xFFF59E0B)),
    ThemeAccentPreset("LIME", "青柠绿", Color(0xFF84CC16)),
    ThemeAccentPreset("GRAPHITE", "石墨灰", Color(0xFF94A3B8)),
)

/** 自定义主题色可选色板。 */
val THEME_ACCENT_SWATCHES: List<Color> = listOf(
    Color(0xFFEF4444), Color(0xFFF97316), Color(0xFFF59E0B), Color(0xFFEAB308),
    Color(0xFF84CC16), Color(0xFF22C55E), Color(0xFF14B8A6), Color(0xFF06B6D4),
    Color(0xFF3B82F6), Color(0xFF6366F1), Color(0xFF8B5CF6), Color(0xFFEC4899),
)

fun resolveThemeAccent(id: String, customArgb: Long): Color =
    if (customArgb != 0L) Color(customArgb.toInt())
    else THEME_ACCENT_PRESETS.firstOrNull { it.id == id }?.color ?: THEME_ACCENT_PRESETS.first().color

@Composable
fun AgentPadTheme(
    mode: ThemeMode,
    liquidGlass: Boolean = false,
    accent: Color? = null,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val baseScheme = when {
        liquidGlass && dark -> GlassDarkColors
        liquidGlass -> GlassLightColors
        dark -> DarkColors
        else -> LightColors
    }
    // 用户主题色：统一派生 secondary / secondaryContainer / onSecondaryContainer，未指定时保持原青绿色
    val scheme = if (accent == null) baseScheme else baseScheme.copy(
        secondary = if (dark) lerp(accent, Color.White, 0.35f) else lerp(accent, Color.Black, 0.15f),
        onSecondary = if (dark) lerp(accent, Color.Black, 0.70f) else Color.White,
        secondaryContainer = accent.copy(alpha = if (dark) 0.30f else 0.20f),
        onSecondaryContainer = if (dark) lerp(accent, Color.White, 0.72f) else lerp(accent, Color.Black, 0.45f),
    )
    // 系统状态栏 / 导航栏图标与文字：深色主题用白色（浅色图标），浅色主题用深色，保证始终清晰可见
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    CompositionLocalProvider(LocalGlass provides GlassInfo(enabled = liquidGlass, dark = dark)) {
        MaterialTheme(
            colorScheme = scheme,
            typography = AppTypography,
            shapes = AppShapes,
        ) {
            Box(Modifier.fillMaxSize()) {
                if (liquidGlass) {
                    LiquidBackground(dark = dark, accent = accent, modifier = Modifier.matchParentSize())
                }
                content()
            }
        }
    }
}
