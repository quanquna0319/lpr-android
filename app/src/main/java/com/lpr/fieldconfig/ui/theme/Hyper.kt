package com.lpr.fieldconfig.ui.theme

import android.graphics.BlurMaskFilter
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Hyper-Neumorphic 设计系统在本项目的落地层（1.1.6）。
 *
 * 按 hyper-neumorphic skill 的核心规范实现，并针对现场工具的列表密度做了适配：
 * - 双色浮雕阴影：BlurMaskFilter 驱动，左上高光 + 右下暗影模拟凸起，内阴影模拟凹陷；
 * - 玻璃态：渐变描边 + 顶部 1dp 高光，页面背景统一绘制 Mesh 光斑，
 *   单个表面不再重复画 Mesh（与 skill Step 15 的口径一致）；
 * - 无涟漪点击：indication = null，按下 scale 0.97、150ms FastOutSlowInEasing 回弹，
 *   点击携带 TextHandleMove 触觉反馈（skill 的 HyperosClick 规范）；
 * - 阴影色对随深浅模式自动切换（skill 的 NeumDarkLight / NeumDarkDark 口径）。
 */
data class HyperColors(
    val pageGradientTop: Color,
    val pageGradientMid: Color,
    val pageGradientBottom: Color,
    val cardBackground: Color,
    val neumorphicHighlight: Color,
    val neumorphicShadow: Color,
    val glassBorderHi: Color,
    val glassBorderLo: Color,
    val meshSpots: List<Color>,
)

val LightHyperColors = HyperColors(
    pageGradientTop = PageGradientTopLight,
    pageGradientMid = PageGradientMidLight,
    pageGradientBottom = HyperBackgroundLight,
    cardBackground = Color.White,
    neumorphicHighlight = NeumHighlightLight,
    neumorphicShadow = NeumShadowLight,
    glassBorderHi = Color(0xCCFFFFFF),
    glassBorderLo = Color(0x1F000000),
    meshSpots = listOf(
        Color(0x735AA0F0),
        Color(0x669C8AE6),
        Color(0x6B4FB8C9),
        Color(0x617E86E0),
        Color(0x4F7FC0E8),
    ),
)

val DarkHyperColors = HyperColors(
    pageGradientTop = PageGradientTopDark,
    pageGradientMid = PageGradientMidDark,
    pageGradientBottom = HyperBackgroundDark,
    cardBackground = HyperCardDark,
    neumorphicHighlight = NeumHighlightDark,
    neumorphicShadow = NeumShadowDark,
    glassBorderHi = Color(0x8CFFFFFF),
    glassBorderLo = Color(0x1FFFFFFF),
    meshSpots = listOf(
        Color(0x8C4A6EAA),
        Color(0x73786096),
        Color(0x663C7878),
        Color(0x6B5A548C),
    ),
)

val LocalHyperColors = staticCompositionLocalOf { LightHyperColors }

/** 玻璃描边 + 顶部高光：在内容画完后叠加渐变描边与 1dp 顶部高光线（skill 的 glassConvex 口径）。 */
@Composable
private fun Modifier.glassEdge(cornerRadius: Dp): Modifier {
    val hyper = LocalHyperColors.current
    return this.drawWithContent {
        drawContent()
        val radiusPx = cornerRadius.toPx()
        val inset = 0.5.dp.toPx()
        drawRoundRect(
            brush = Brush.linearGradient(listOf(hyper.glassBorderHi, hyper.glassBorderLo)),
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2, size.height - inset * 2),
            cornerRadius = CornerRadius(radiusPx, radiusPx),
            style = Stroke(1.dp.toPx()),
        )
        drawRect(
            color = hyper.glassBorderHi,
            topLeft = Offset(radiusPx, 0f),
            size = Size((size.width - radiusPx * 2).coerceAtLeast(0f), 1.dp.toPx()),
        )
    }
}

/**
 * 凸起面：双色浮雕阴影（右下暗影 + 左上高光，BlurMaskFilter 模糊）+ 玻璃描边/顶部高光。
 * 阴影画在 clip/background 之前，不会被裁剪；fill 为表面填充色。
 */
@Composable
fun Modifier.neumorphicConvex(
    cornerRadius: Dp = 20.dp,
    elevation: Dp = 6.dp,
    fill: Color? = null,
): Modifier {
    val hyper = LocalHyperColors.current
    val fillColor = fill ?: hyper.cardBackground
    return this
        .drawBehind {
            val radiusPx = cornerRadius.toPx()
            val e = elevation.toPx()
            drawIntoCanvas { canvas ->
                val paint = Paint().apply {
                    asFrameworkPaint().apply {
                        isAntiAlias = true
                        maskFilter = BlurMaskFilter(e, BlurMaskFilter.Blur.NORMAL)
                    }
                }
                // 右下暗影
                paint.color = hyper.neumorphicShadow
                canvas.drawRoundRect(
                    left = e * 0.5f,
                    top = e * 0.5f,
                    right = size.width + e * 0.5f,
                    bottom = size.height + e * 0.5f,
                    radiusX = radiusPx,
                    radiusY = radiusPx,
                    paint = paint,
                )
                // 左上高光
                paint.color = hyper.neumorphicHighlight
                canvas.drawRoundRect(
                    left = -e * 0.5f,
                    top = -e * 0.5f,
                    right = size.width - e * 0.5f,
                    bottom = size.height - e * 0.5f,
                    radiusX = radiusPx,
                    radiusY = radiusPx,
                    paint = paint,
                )
            }
        }
        .clip(RoundedCornerShape(cornerRadius))
        .background(fillColor)
        .glassEdge(cornerRadius)
}

/**
 * 凹陷面：内阴影模拟凹陷（左上暗内影 + 右下亮内高光），用于输入框等需要“陷下去”的表面。
 */
@Composable
fun Modifier.neumorphicConcave(
    cornerRadius: Dp = 16.dp,
    depth: Dp = 4.dp,
    fill: Color? = null,
): Modifier {
    val hyper = LocalHyperColors.current
    val fillColor = fill ?: hyper.cardBackground
    return this
        .clip(RoundedCornerShape(cornerRadius))
        .background(fillColor)
        .drawWithContent {
            val radiusPx = cornerRadius.toPx()
            val depthPx = depth.toPx()
            drawIntoCanvas { canvas ->
                val blurFilter = BlurMaskFilter(depthPx, BlurMaskFilter.Blur.NORMAL)
                val darkPaint = Paint().apply {
                    color = hyper.neumorphicShadow.copy(alpha = 0.8f)
                    asFrameworkPaint().apply {
                        isAntiAlias = true
                        maskFilter = blurFilter
                        style = android.graphics.Paint.Style.STROKE
                        strokeWidth = depthPx * 2
                    }
                }
                canvas.drawRoundRect(
                    left = -depthPx * 0.5f,
                    top = -depthPx * 0.5f,
                    right = size.width,
                    bottom = size.height,
                    radiusX = radiusPx,
                    radiusY = radiusPx,
                    paint = darkPaint,
                )
                val lightPaint = Paint().apply {
                    color = hyper.neumorphicHighlight
                    asFrameworkPaint().apply {
                        isAntiAlias = true
                        maskFilter = blurFilter
                        style = android.graphics.Paint.Style.STROKE
                        strokeWidth = depthPx * 2
                    }
                }
                canvas.drawRoundRect(
                    left = 0f,
                    top = 0f,
                    right = size.width + depthPx * 0.5f,
                    bottom = size.height + depthPx * 0.5f,
                    radiusX = radiusPx,
                    radiusY = radiusPx,
                    paint = lightPaint,
                )
            }
            drawContent()
        }
}

/**
 * HyperOS 无涟漪点击：按下 scale 0.97、松开 150ms FastOutSlowInEasing 回弹，
 * 无水波纹，点击触发 TextHandleMove 触觉反馈（skill Step 6 口径；
 * 这里用 InteractionSource 读按压态，保证在滚动列表里不抢手势、语义完整）。
 */
fun Modifier.hyperClickable(
    enabled: Boolean = true,
    pressedScale: Float = 0.97f,
    onClick: () -> Unit,
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = tween(150, easing = FastOutSlowInEasing),
        label = "hyperPressScale",
    )
    val haptic = LocalHapticFeedback.current
    this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        )
}

/** 页面 Mesh 背景：三段竖向渐变 + 径向光斑，全应用只画这一层（skill Step 15 口径）。 */
@Composable
fun HyperMeshBackground(modifier: Modifier = Modifier) {
    val hyper = LocalHyperColors.current
    val spotCenters = listOf(
        0.18f to 0.22f,
        0.86f to 0.15f,
        0.28f to 0.90f,
        0.90f to 0.84f,
        0.52f to 0.46f,
    )
    Box(
        modifier = modifier.fillMaxSize().drawBehind {
            drawRect(
                Brush.verticalGradient(
                    listOf(hyper.pageGradientTop, hyper.pageGradientMid, hyper.pageGradientBottom),
                ),
            )
            val minDim = minOf(size.width, size.height)
            hyper.meshSpots.forEachIndexed { index, spotColor ->
                val (fx, fy) = spotCenters[index % spotCenters.size]
                val center = Offset(fx * size.width, fy * size.height)
                drawRect(
                    Brush.radialGradient(
                        listOf(spotColor, Color.Transparent),
                        center = center,
                        radius = (minDim * 0.62f).coerceAtLeast(1f),
                    ),
                )
            }
        },
    )
}
