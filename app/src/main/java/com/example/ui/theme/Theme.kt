package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.dp

val LocalCoverPalette = compositionLocalOf { CoverPalette() }

private val SavageShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(36.dp),
)

@Composable
fun SavageMusicTheme(
    coverPalette: CoverPalette = CoverPalette(),
    content: @Composable () -> Unit,
) {
    val colorScheme = darkColorScheme(
        primary = coverPalette.primary,
        onPrimary = ObsidianBg,
        secondary = coverPalette.secondary,
        onSecondary = TextPrimary,
        tertiary = coverPalette.tertiary,
        background = ObsidianBg,
        onBackground = TextPrimary,
        surface = ObsidianSurface,
        onSurface = TextPrimary,
        surfaceVariant = ObsidianElevated,
        onSurfaceVariant = TextSecondary,
        outline = GlassBorder,
        outlineVariant = GlassWhiteLow,
        error = ClipRed,
        onError = TextPrimary,
    )

    CompositionLocalProvider(LocalCoverPalette provides coverPalette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SavageTypography,
            shapes = SavageShapes,
            content = content,
        )
    }
}
