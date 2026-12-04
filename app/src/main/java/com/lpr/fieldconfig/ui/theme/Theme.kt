package com.lpr.fieldconfig.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val LightColors = lightColorScheme(
    primary = HyperBlue,
    onPrimary = androidx.compose.ui.graphics.Color.White,
    primaryContainer = HyperPrimaryContainerLight,
    onPrimaryContainer = HyperOnPrimaryContainerLight,
    secondary = Slate20,
    onSecondary = androidx.compose.ui.graphics.Color.White,
    secondaryContainer = Slate90,
    onSecondaryContainer = Slate10,
    tertiary = Amber40,
    onTertiary = androidx.compose.ui.graphics.Color.White,
    tertiaryContainer = Amber90,
    onTertiaryContainer = Color(0xFF2D1600),
    error = Red40,
    onError = androidx.compose.ui.graphics.Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = HyperBackgroundLight,
    onBackground = Slate10,
    surface = androidx.compose.ui.graphics.Color.White,
    onSurface = Slate10,
    surfaceContainerLowest = androidx.compose.ui.graphics.Color.White,
    surfaceContainerLow = Color(0xFFEFF4F8),
    surfaceContainer = Color(0xFFE9F0F5),
    surfaceContainerHigh = Color(0xFFE1EAF1),
    surfaceContainerHighest = Color(0xFFD8E4EC),
    surfaceVariant = Color(0xFFE7EEF3),
    onSurfaceVariant = Color(0xFF41535E),
    outline = Color(0xFF72838E),
    outlineVariant = Color(0xFFC5D0D7),
)

private val DarkColors = darkColorScheme(
    primary = HyperBlueDark,
    onPrimary = androidx.compose.ui.graphics.Color.White,
    primaryContainer = HyperPrimaryContainerDark,
    onPrimaryContainer = HyperPrimaryContainerLight,
    secondary = Color(0xFFB7C9D5),
    onSecondary = Slate20,
    secondaryContainer = Color(0xFF334651),
    onSecondaryContainer = Slate90,
    tertiary = Amber80,
    onTertiary = Color(0xFF492900),
    tertiaryContainer = Color(0xFF683D00),
    onTertiaryContainer = Amber90,
    error = Red80,
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = HyperBackgroundDark,
    onBackground = Slate90,
    surface = HyperCardDark,
    onSurface = Slate90,
    surfaceContainerLowest = Color(0xFF0E1319),
    surfaceContainerLow = Color(0xFF1A2129),
    surfaceContainer = Color(0xFF212A33),
    surfaceContainerHigh = Color(0xFF28323D),
    surfaceContainerHighest = Color(0xFF303B47),
    surfaceVariant = Color(0xFF334651),
    onSurfaceVariant = Color(0xFFBDCAD3),
    outline = Color(0xFF87959F),
    outlineVariant = Color(0xFF41535E),
)

/** 排版层级按 hyper-neumorphic skill 的字重口径：标题 SemiBold、标签 Medium，正文保持常规字重与既有字号。 */
private val AppTypography = Typography(
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 16.sp),
)

/**
 * 圆角体系按 hyper-neumorphic skill 的层级（1.1.6 起）：
 * 卡片 20dp（medium，现场列表密度下对 skill 的 28dp 卡片圆角做适配）、
 * 按钮 26dp（large，M3 Button 的默认圆角档）、弹窗 24dp（extraLarge）、输入框/芯片 16dp（small）。
 */
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun LprConfigTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colors = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> DarkColors
        else -> LightColors
    }
    // Hyper 设计令牌随深浅模式切换（浮雕阴影色对、Mesh 光斑、页面渐变）。
    val hyperColors = if (darkTheme) DarkHyperColors else LightHyperColors
    androidx.compose.runtime.CompositionLocalProvider(LocalHyperColors provides hyperColors) {
        MaterialTheme(colorScheme = colors, typography = AppTypography, shapes = AppShapes) {
            // skill 规范：全局不用涟漪，按压反馈交给缩放动画与触觉（见 Hyper.kt 的 hyperClickable）。
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalRippleConfiguration provides null,
                content = content,
            )
        }
    }
}
