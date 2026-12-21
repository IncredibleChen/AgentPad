package com.example.agentpad.ui.theme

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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    surface = Color(0xCC121922),
    onSurface = Color(0xFFF3F7FB),
    surfaceVariant = Color(0x99202A36),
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
    surface = Color(0xD9FFFFFF),
    onSurface = Color(0xFF101820),
    surfaceVariant = Color(0x99FFFFFF),
    onSurfaceVariant = Color(0xFF425466),
    outline = Color(0x33102030),
    outlineVariant = Color(0x1F102030),
    error = Color(0xFFC23B2F),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xCCFBE4E1),
    onErrorContainer = Color(0xFF5A140E),
)

@Composable
fun AgentPadTheme(
    mode: ThemeMode,
    liquidGlass: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val scheme = when {
        liquidGlass && dark -> GlassDarkColors
        liquidGlass -> GlassLightColors
        dark -> DarkColors
        else -> LightColors
    }
    CompositionLocalProvider(LocalGlass provides GlassInfo(enabled = liquidGlass, dark = dark)) {
        MaterialTheme(
            colorScheme = scheme,
            typography = AppTypography,
            shapes = AppShapes,
        ) {
            Box(Modifier.fillMaxSize()) {
                if (liquidGlass) {
                    LiquidBackground(dark = dark, modifier = Modifier.matchParentSize())
                }
                content()
            }
        }
    }
}
