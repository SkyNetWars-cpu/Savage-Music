package com.example.ui.components

import android.os.Build
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Holds real-time Compose GraphicsLayers used for Apple/HyperOS-style
 * DARK SMOKED frosted glass with genuine GPU backdrop blur and zero milky overexposure.
 */
@Stable
class GlassBackdropState(
    val sharpContentLayer: GraphicsLayer,
    val blurredContentLayer: GraphicsLayer,
    val sharpAmbientLayer: GraphicsLayer,
    val blurredAmbientLayer: GraphicsLayer,
    val supportsHardwareBlur: Boolean,
) {
    init {
        if (supportsHardwareBlur) {
            blurredContentLayer.renderEffect = BlurEffect(
                radiusX = 52f,
                radiusY = 52f,
                edgeTreatment = TileMode.Clamp,
            )
            blurredAmbientLayer.renderEffect = BlurEffect(
                radiusX = 64f,
                radiusY = 64f,
                edgeTreatment = TileMode.Clamp,
            )
        }
    }
}

val LocalGlassBackdrop = compositionLocalOf<GlassBackdropState?> { null }

@Composable
fun rememberGlassBackdropState(): GlassBackdropState {
    val sharpContent = rememberGraphicsLayer()
    val blurredContent = rememberGraphicsLayer()
    val sharpAmbient = rememberGraphicsLayer()
    val blurredAmbient = rememberGraphicsLayer()
    val supportsBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    return remember(sharpContent, blurredContent, sharpAmbient, blurredAmbient, supportsBlur) {
        GlassBackdropState(
            sharpContentLayer = sharpContent,
            blurredContentLayer = blurredContent,
            sharpAmbientLayer = sharpAmbient,
            blurredAmbientLayer = blurredAmbient,
            supportsHardwareBlur = supportsBlur,
        )
    }
}

fun Modifier.glassAmbientBlurSource(state: GlassBackdropState): Modifier = drawWithContent {
    state.sharpAmbientLayer.record {
        this@drawWithContent.drawContent()
    }
    drawLayer(state.sharpAmbientLayer)
    if (state.supportsHardwareBlur) {
        state.blurredAmbientLayer.record {
            drawLayer(state.sharpAmbientLayer)
        }
    }
}

fun Modifier.glassContentBlurSource(state: GlassBackdropState): Modifier = drawWithContent {
    state.sharpContentLayer.record {
        this@drawWithContent.drawContent()
    }
    drawLayer(state.sharpContentLayer)
    if (state.supportsHardwareBlur) {
        state.blurredContentLayer.record {
            drawLayer(state.sharpContentLayer)
        }
    }
}

/**
 * Refined dark smoked frosted glass (Apple iOS / Xiaomi HyperOS style):
 * - Real soft drop shadow for physical elevation & depth
 * - Real GPU-blurred backdrop sampled at exact root screen coordinates
 * - Deep smoked obsidian scrim (0.68..0.80f) so white text always reads effortlessly
 * - Delicate 0.7.dp hairline specular top rim (never overexposed or neon)
 */
fun Modifier.realLiquidGlass(
    shape: Shape,
    useFullContentBlur: Boolean = false,
    tintColor: Color = Color(0xFF13161E),
    scrimAlpha: Float = 0.72f,
    shadowElevation: Dp = 0.dp,
    borderAlpha: Float = 0.14f,
): Modifier = composed {
    val backdrop = LocalGlassBackdrop.current
    val pos = remember { FloatArray(2) }

    this
        .then(
            if (shadowElevation > 0.dp) {
                Modifier.shadow(
                    elevation = shadowElevation,
                    shape = shape,
                    ambientColor = Color.Black.copy(alpha = 0.55f),
                    spotColor = Color.Black.copy(alpha = 0.65f),
                )
            } else Modifier
        )
        .onGloballyPositioned { coords ->
            val p = coords.positionInRoot()
            pos[0] = p.x
            pos[1] = p.y
        }
        .clip(shape)
        .drawBehind {
            // 1. Real blurred backdrop layer behind this panel
            if (backdrop != null && backdrop.supportsHardwareBlur) {
                val targetLayer = if (useFullContentBlur) {
                    backdrop.blurredContentLayer
                } else {
                    backdrop.blurredAmbientLayer
                }
                if (targetLayer.size.width > 0 && targetLayer.size.height > 0) {
                    translate(left = -pos[0], top = -pos[1]) {
                        drawLayer(targetLayer)
                    }
                }
            }

            // 2. Deep smoked obsidian tint (prevents milky overexposure, preserves crisp text contrast!)
            val baseAlpha = if (useFullContentBlur) scrimAlpha.coerceAtLeast(0.70f) else scrimAlpha.coerceAtLeast(0.62f)
            drawRect(color = tintColor.copy(alpha = baseAlpha))

            // 3. Very subtle velvet vertical sheen (2-4% white at top edge only)
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.055f),
                        Color.Transparent,
                        Color.Black.copy(alpha = 0.12f),
                    )
                )
            )
        }
        .border(
            width = 0.7.dp,
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = borderAlpha.coerceIn(0.06f, 0.22f)),
                    Color.White.copy(alpha = (borderAlpha * 0.35f).coerceAtLeast(0.03f)),
                    Color.White.copy(alpha = 0.02f),
                ),
            ),
            shape = shape,
        )
}
