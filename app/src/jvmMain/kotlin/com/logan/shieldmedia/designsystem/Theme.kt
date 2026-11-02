package com.logan.shieldmedia.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.logan.shieldmedia.resources.Res
import com.logan.shieldmedia.resources.inter_display_500
import com.logan.shieldmedia.resources.inter_display_600
import com.logan.shieldmedia.resources.inter_display_700
import com.logan.shieldmedia.resources.inter_display_800
import com.logan.shieldmedia.resources.inter_text_400
import com.logan.shieldmedia.resources.inter_text_500
import com.logan.shieldmedia.resources.inter_text_600
import com.logan.shieldmedia.resources.inter_text_700
import org.jetbrains.compose.resources.Font

// Inter, baked into fixed weights (the desktop renderer ignores variable-font axes). The display
// cut (optical size 32) tightens spacing and sharpens details for large text, as the typeface intends.
@Composable
private fun interText() = FontFamily(
    Font(Res.font.inter_text_400, FontWeight.Normal),
    Font(Res.font.inter_text_500, FontWeight.Medium),
    Font(Res.font.inter_text_600, FontWeight.SemiBold),
    Font(Res.font.inter_text_700, FontWeight.Bold),
)

@Composable
private fun interDisplay() = FontFamily(
    Font(Res.font.inter_display_500, FontWeight.Medium),
    Font(Res.font.inter_display_600, FontWeight.SemiBold),
    Font(Res.font.inter_display_700, FontWeight.Bold),
    Font(Res.font.inter_display_800, FontWeight.ExtraBold),
)

private fun style(family: FontFamily, weight: Int, size: Int, line: Int, tracking: Double = 0.0) = TextStyle(
    fontFamily = family,
    fontWeight = FontWeight(weight),
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.em,
)

@Composable
private fun shieldTypography(): Typography {
    val text = interText()
    val display = interDisplay()
    return Typography(
        displayLarge = style(display, 700, 57, 64, -0.025),
        displayMedium = style(display, 700, 45, 52, -0.02),
        displaySmall = style(display, 700, 36, 44, -0.02),
        headlineLarge = style(display, 700, 32, 40, -0.015),
        headlineMedium = style(display, 600, 28, 36, -0.01),
        headlineSmall = style(display, 600, 24, 32, -0.01),
        titleLarge = style(text, 600, 20, 28, -0.005),
        titleMedium = style(text, 600, 16, 24),
        titleSmall = style(text, 600, 14, 20),
        bodyLarge = style(text, 400, 16, 24),
        bodyMedium = style(text, 400, 14, 20),
        bodySmall = style(text, 400, 12, 16),
        labelLarge = style(text, 500, 14, 20),
        labelMedium = style(text, 600, 12, 16, 0.02),
        labelSmall = style(text, 600, 11, 16, 0.06),
    )
}

@Composable
fun ShieldTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = ShieldColors.Accent,
            onPrimary = ShieldColors.OnAccent,
            background = ShieldColors.Background,
            onBackground = ShieldColors.OnSurface,
            surface = ShieldColors.Surface,
            onSurface = ShieldColors.OnSurface,
            surfaceVariant = ShieldColors.SurfaceHigh,
            onSurfaceVariant = ShieldColors.OnSurfaceMuted,
        ),
        typography = shieldTypography(),
        content = content,
    )
}
