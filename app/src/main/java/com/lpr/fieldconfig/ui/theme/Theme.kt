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
    primary = Blue40,
    onPrimary = androidx.compose.ui.graphics.Color.White,
    primaryContainer = Blue90,
    onPrimaryContainer = Blue10,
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
    background = Slate95,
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
    primary = Blue80,
    onPrimary = Blue10,
    primaryContainer = Color(0xFF0D466A),
    onPrimaryContainer = Blue90,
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
    background = Slate10,
    onBackground = Slate90,
    surface = Slate20,
    onSurface = Slate90,
    surfaceContainerLowest = Color(0xFF0B151C),
    surfaceContainerLow = Color(0xFF16242E),
    surfaceContainer = Slate20,
    surfaceContainerHigh = Color(0xFF273B48),
    surfaceContainerHighest = Color(0xFF304653),
    surfaceVariant = Color(0xFF334651),
    onSurfaceVariant = Color(0xFFBDCAD3),
    outline = Color(0xFF87959F),
    outlineVariant = Color(0xFF41535E),
)

private val AppTypography = Typography(
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 16.sp),
)

/** 全应用统一圆角：卡片 16dp、弹窗 28dp、输入框/小组件 12dp，避免各页面各自为政。 */
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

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
    MaterialTheme(colorScheme = colors, typography = AppTypography, shapes = AppShapes, content = content)
}
