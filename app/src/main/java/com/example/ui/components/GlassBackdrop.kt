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
 * Holds Compose GraphicsLayers used for Apple/HyperOS-style dark smoked frosted glass
 * with adaptive GPU backdrop blur.
 *
 * Optimizations:
 * - Content blur recording is completely skipped on screens without floating bottom glass overlays.
 * - Ambient blur layer skips re-recording/re-blurring when the background is static (paused) and
 *   palette/size have not changed.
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

    var lastAmbientPaletteKey: Int = 0
    var lastAmbientWidth: Int = 0
    var lastAmbientHeight: Int = 0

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

fun Modifier.glassAmbientBlurSource(
    state: GlassBackdropState,
    isAnimated: Boolean = true,
    paletteKey: Int = 0,
): Modifier =
    if (!state.supportsHardwareBlur) {
        this
    } else {
        drawWithContent {
            val w = size.width.toInt()
            val h = size.height.toInt()
            val layerEmpty = state.blurredAmbientLayer.size.width == 0 || state.blurredAmbientLayer.size.height == 0
            val changed = layerEmpty ||
                w != state.lastAmbientWidth ||
                h != state.lastAmbientHeight ||
                paletteKey != state.lastAmbientPaletteKey

            if (isAnimated || changed) {
                state.lastAmbientWidth = w
                state.lastAmbientHeight = h
                state.lastAmbientPaletteKey = paletteKey
                state.sharpAmbientLayer.record {
                    this@drawWithContent.drawContent()
                }
                state.blurredAmbientLayer.record {
                    drawLayer(state.sharpAmbientLayer)
                }
            }
            drawLayer(state.sharpAmbientLayer)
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
