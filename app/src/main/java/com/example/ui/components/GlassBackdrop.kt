package com.example.ui.components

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
 * DARK SMOKED frosted glass with adaptive GPU backdrop blur.
 * Automatically scales blur radius down on mid-tier hardware and skips
 * full-screen content capture on screens without floating blur overlays.
 */
@Stable
class GlassBackdropState(
    val sharpContentLayer: GraphicsLayer,
    val blurredContentLayer: GraphicsLayer,
    val sharpAmbientLayer: GraphicsLayer,
    val blurredAmbientLayer: GraphicsLayer,
    val quality: GraphicsQualityProfile,
) {
    val supportsHardwareBlur: Boolean get() = quality.supportsHardwareBlur

    init {
        if (quality.supportsHardwareBlur) {
            blurredContentLayer.renderEffect = BlurEffect(
                radiusX = quality.contentBlurRadiusPx,
                radiusY = quality.contentBlurRadiusPx,
                edgeTreatment = TileMode.Clamp,
            )
            blurredAmbientLayer.renderEffect = BlurEffect(
                radiusX = quality.ambientBlurRadiusPx,
                radiusY = quality.ambientBlurRadiusPx,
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
    val quality = rememberGraphicsQualityProfile()

    return remember(sharpContent, blurredContent, sharpAmbient, blurredAmbient, quality) {
        GlassBackdropState(
            sharpContentLayer = sharpContent,
            blurredContentLayer = blurredContent,
            sharpAmbientLayer = sharpAmbient,
            blurredAmbientLayer = blurredAmbient,
            quality = quality,
        )
    }
}

fun Modifier.glassAmbientBlurSource(state: GlassBackdropState): Modifier =
    if (!state.supportsHardwareBlur) {
        this
    } else {
        drawWithContent {
            state.sharpAmbientLayer.record {
                this@drawWithContent.drawContent()
            }
            drawLayer(state.sharpAmbientLayer)
            state.blurredAmbientLayer.record {
                drawLayer(state.sharpAmbientLayer)
            }
        }
    }

/**
 * Records scrolling screen content for floating overlays (Dynamic Island / bottom nav bar).
 * When [enabled] is false (e.g. on NowPlayingScreen where no bottom glass overlays exist),
 * skips GraphicsLayer recording and BlurEffect rendering entirely.
 */
fun Modifier.glassContentBlurSource(state: GlassBackdropState, enabled: Boolean = true): Modifier =
    if (!enabled || !state.supportsHardwareBlur) {
        this
    } else {
        drawWithContent {
            state.sharpContentLayer.record {
                this@drawWithContent.drawContent()
            }
            drawLayer(state.sharpContentLayer)
            state.blurredContentLayer.record {
                drawLayer(state.sharpContentLayer)
            }
        }
    }

/**
 * Refined dark smoked frosted glass (Apple iOS / Xiaomi HyperOS style):
 * - Real soft drop shadow for physical elevation & depth
 * - Real GPU-blurred backdrop sampled at exact root screen coordinates (adaptive per device tier)
 * - Deep smoked obsidian scrim so white text always reads effortlessly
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
    val hasHardwareBlur = backdrop?.supportsHardwareBlur == true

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
        .then(
            if (hasHardwareBlur) {
                Modifier.onGloballyPositioned { coords ->
                    val p = coords.positionInRoot()
                    pos[0] = p.x
                    pos[1] = p.y
                }
            } else Modifier
        )
        .clip(shape)
        .drawBehind {
            if (hasHardwareBlur) {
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

            // Slightly deeper smoked scrim when hardware blur is disabled (low-RAM / API < 31)
            val fallbackBoost = if (hasHardwareBlur) 0f else 0.16f
            val baseAlpha = (if (useFullContentBlur) scrimAlpha.coerceAtLeast(0.70f) else scrimAlpha.coerceAtLeast(0.62f)) + fallbackBoost
            drawRect(color = tintColor.copy(alpha = baseAlpha.coerceAtMost(0.94f)))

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
