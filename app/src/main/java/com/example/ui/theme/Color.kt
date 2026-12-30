package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// Unified Bang & Olufsen / Apple Music inspired soft dark palette
val ObsidianBg = Color(0xFF0A0B0F)
val ObsidianSurface = Color(0xFF12141B)
val ObsidianElevated = Color(0xFF191C25)

val SmokedGlassBase = Color(0xFF13161F)
val GlassWhiteLow = Color(0x12FFFFFF)
val GlassWhiteMid = Color(0x1EFFFFFF)
val GlassBorder = Color(0x1AFFFFFF)
val GlassBorderBright = Color(0x2EFFFFFF)

val TextPrimary = Color(0xFFF3F4F8)
val TextSecondary = Color(0xFFA0A7B7)
val TextMuted = Color(0xFF686F80)

// Gentle, cohesive pastel-muted audiophile accents (no harsh neon!)
val IceCyan = Color(0xFFA4B8F5)       // Soft Periwinkle Mist
val ElectricAzure = Color(0xFFC5AED9) // Dusty Lavender
val WarmAmber = Color(0xFFDEC4A2)     // Champagne Sand
val SignalGreen = Color(0xFF90C4A7)   // Muted Sage Mint
val ClipRed = Color(0xFFE58C96)       // Soft Rose Coral
val TubeGold = Color(0xFFDAB98E)      // Warm Brushed Brass

data class CoverPalette(
    val primary: Color = IceCyan,
    val secondary: Color = ElectricAzure,
    val tertiary: Color = WarmAmber,
    val darkWash: Color = Color(0xFF12151E),
)
