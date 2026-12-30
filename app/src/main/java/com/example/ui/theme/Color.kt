package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// Core Obsidian & Frosted Liquid Glass palette
val ObsidianBg = Color(0xFF06070A)
val ObsidianSurface = Color(0xFF0E1117)
val ObsidianElevated = Color(0xFF161A23)
val GlassWhiteLow = Color(0x14FFFFFF)
val GlassWhiteMid = Color(0x22FFFFFF)
val GlassBorder = Color(0x2AFFFFFF)
val GlassBorderBright = Color(0x45FFFFFF)

val TextPrimary = Color(0xFFF6F8FC)
val TextSecondary = Color(0xFFA6B0C3)
val TextMuted = Color(0xFF6B7487)

// Signature audiophile accents (used as defaults when no cover palette is active)
val IceCyan = Color(0xFF56CCF2)
val ElectricAzure = Color(0xFF3A86FF)
val WarmAmber = Color(0xFFFFB454)
val SignalGreen = Color(0xFF4ADE80)
val ClipRed = Color(0xFFFF5A6E)
val TubeGold = Color(0xFFE9A052)

data class CoverPalette(
    val primary: Color = IceCyan,
    val secondary: Color = ElectricAzure,
    val tertiary: Color = WarmAmber,
    val darkWash: Color = Color(0xFF0C1422),
)
