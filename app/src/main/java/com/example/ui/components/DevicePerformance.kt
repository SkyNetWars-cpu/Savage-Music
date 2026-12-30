package com.example.ui.components

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Classifies device rendering headroom to adapt GPU blur radius, waterfall grid density,
 * and particle count cleanly without degrading the visual aesthetic.
 */
@Immutable
data class GraphicsQualityProfile(
    val supportsHardwareBlur: Boolean,
    val contentBlurRadiusPx: Float,
    val ambientBlurRadiusPx: Float,
    val waterfallRows: Int,
    val waterfallCols: Int,
    val particleCount: Int,
    val isLowTier: Boolean,
)

@Composable
fun rememberGraphicsQualityProfile(): GraphicsQualityProfile {
    val context = LocalContext.current
    return remember(context) { detectGraphicsQualityProfile(context) }
}

fun detectGraphicsQualityProfile(context: Context): GraphicsQualityProfile {
    val sdkSupportsBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val isLowRam = am?.isLowRamDevice == true
    val cores = Runtime.getRuntime().availableProcessors()
    val memClassMb = am?.memoryClass ?: 256

    return when {
        isLowRam || memClassMb <= 128 || cores <= 4 -> GraphicsQualityProfile(
            supportsHardwareBlur = false, // Fallback to high-contrast smoked scrim on low-end GPUs
            contentBlurRadiusPx = 0f,
            ambientBlurRadiusPx = 0f,
            waterfallRows = 14,
            waterfallCols = 18,
            particleCount = 24,
            isLowTier = true,
        )
        !sdkSupportsBlur -> GraphicsQualityProfile(
            supportsHardwareBlur = false,
            contentBlurRadiusPx = 0f,
            ambientBlurRadiusPx = 0f,
            waterfallRows = 18,
            waterfallCols = 24,
            particleCount = 34,
            isLowTier = false,
        )
        cores <= 6 || memClassMb <= 256 -> GraphicsQualityProfile(
            supportsHardwareBlur = true,
            contentBlurRadiusPx = 36f,
            ambientBlurRadiusPx = 44f,
            waterfallRows = 18,
            waterfallCols = 24,
            particleCount = 36,
            isLowTier = false,
        )
        else -> GraphicsQualityProfile(
            supportsHardwareBlur = true,
            contentBlurRadiusPx = 48f,
            ambientBlurRadiusPx = 56f,
            waterfallRows = 22,
            waterfallCols = 28,
            particleCount = 44,
            isLowTier = false,
        )
    }
}
