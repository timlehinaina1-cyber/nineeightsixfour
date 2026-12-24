package com.nineeightsixfour.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Obsidian Halo — Dark-only OLED monochrome design tokens from Stitch DESIGN.md.
 */
object ObsidianColors {
    val Background = Color(0xFF000000)
    val Surface = Color(0xFF050507)
    val SurfaceDim = Color(0xFF000000)
    val SurfaceBright = Color(0xFF1C1C22)

    val SurfaceContainerLowest = Color(0xFF08080B)
    val SurfaceContainerLow = Color(0xFF0E0E12)
    val SurfaceContainer = Color(0xFF141419)
    val SurfaceContainerHigh = Color(0xFF1C1C24)
    val SurfaceContainerHighest = Color(0xFF262630)

    val Primary = Color(0xFFFFFFFF)
    val OnPrimary = Color(0xFF050507)
    val PrimaryContainer = Color(0xFF26262E)
    val OnPrimaryContainer = Color(0xFFFFFFFF)

    val Secondary = Color(0xFFD4D4D8)
    val OnSecondary = Color(0xFF09090B)
    val SecondaryContainer = Color(0xFF1F1F26)
    val OnSecondaryContainer = Color(0xFFE4E4E7)

    val OnBackground = Color(0xFFF5F5F7)
    val OnSurface = Color(0xFFF5F5F7)
    val OnSurfaceVariant = Color(0xFFA1A1AA)

    val Outline = Color(0xFF71717A)
    val OutlineVariant = Color(0xFF27272F)
    val Scrim = Color(0xFF000000)

    val Success = Color(0xFF34D399)
    val OnSuccess = Color(0xFF052E16)
    val Warning = Color(0xFFFBBF24)
    val OnWarning = Color(0xFF451A03)
    val Error = Color(0xFFF87171)
    val OnError = Color(0xFF450A0A)
}

private val ObsidianDarkColorScheme = darkColorScheme(
    primary = ObsidianColors.Primary,
    onPrimary = ObsidianColors.OnPrimary,
    primaryContainer = ObsidianColors.PrimaryContainer,
    onPrimaryContainer = ObsidianColors.OnPrimaryContainer,
    secondary = ObsidianColors.Secondary,
    onSecondary = ObsidianColors.OnSecondary,
    secondaryContainer = ObsidianColors.SecondaryContainer,
    onSecondaryContainer = ObsidianColors.OnSecondaryContainer,
    background = ObsidianColors.Background,
    onBackground = ObsidianColors.OnBackground,
    surface = ObsidianColors.Surface,
    onSurface = ObsidianColors.OnSurface,
    surfaceVariant = ObsidianColors.SurfaceContainerHigh,
    onSurfaceVariant = ObsidianColors.OnSurfaceVariant,
    surfaceContainerLowest = ObsidianColors.SurfaceContainerLowest,
    surfaceContainerLow = ObsidianColors.SurfaceContainerLow,
    surfaceContainer = ObsidianColors.SurfaceContainer,
    surfaceContainerHigh = ObsidianColors.SurfaceContainerHigh,
    surfaceContainerHighest = ObsidianColors.SurfaceContainerHighest,
    outline = ObsidianColors.Outline,
    outlineVariant = ObsidianColors.OutlineVariant,
    scrim = ObsidianColors.Scrim,
    error = ObsidianColors.Error,
    onError = ObsidianColors.OnError,
    errorContainer = Color(0xFF2A1215),
    onErrorContainer = ObsidianColors.Error,
)

object ObsidianTextStyles {
    val MonoMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = "tnum"
    )

    val MonoSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.24.sp,
        fontFeatureSettings = "tnum"
    )
}

private val ObsidianTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.56).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.33).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.18).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.08).sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.12.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.14.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.48.sp
    ),
)

private val ObsidianShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * Restrained soft diffused white outer halo glow for focal monochrome controls.
 */
fun Modifier.haloGlow(
    color: Color = ObsidianColors.Primary,
    alpha: Float = 0.22f,
    spread: Dp = 14.dp,
    cornerRadius: Dp = 999.dp
): Modifier = this.drawBehind {
    val spreadPx = spread.toPx()
    val steps = 4
    for (i in steps downTo 1) {
        val fraction = i.toFloat() / steps.toFloat()
        val inset = spreadPx * fraction
        val stepAlpha = alpha * (1f - fraction * 0.72f) / steps * 1.8f
        val radiusPx = (cornerRadius.toPx() + inset).coerceAtMost((size.minDimension + inset * 2f) / 2f)
        drawRoundRect(
            color = color.copy(alpha = stepAlpha),
            topLeft = Offset(-inset, -inset),
            size = androidx.compose.ui.geometry.Size(
                width = size.width + inset * 2f,
                height = size.height + inset * 2f
            ),
            cornerRadius = CornerRadius(radiusPx, radiusPx)
        )
    }
}

/**
 * Subtle radial white aura behind circular icons or pills.
 */
fun Modifier.radialHalo(
    alpha: Float = 0.24f,
    radiusScale: Float = 1.6f
): Modifier = this.drawBehind {
    val radius = (size.maxDimension / 2f) * radiusScale
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                ObsidianColors.Primary.copy(alpha = alpha),
                Color.Transparent
            ),
            center = center,
            radius = radius
        ),
        radius = radius,
        center = center
    )
}

@Composable
fun ObsidianHaloTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = ObsidianDarkColorScheme,
        typography = ObsidianTypography,
        shapes = ObsidianShapes,
        content = content
    )
}
