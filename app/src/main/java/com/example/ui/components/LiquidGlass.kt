package com.example.ui.components

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.palette.graphics.Palette
import coil.compose.AsyncImage
import com.example.data.model.Track
import com.example.ui.theme.CoverPalette
import com.example.ui.theme.ElectricAzure
import com.example.ui.theme.GlassWhiteLow
import com.example.ui.theme.IceCyan
import com.example.ui.theme.LocalCoverPalette
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SmokedGlassBase
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin

private val coverPaletteCache = LruCache<String, CoverPalette>(32)
private val paletteExtractMutex = Mutex()

/**
 * Extracts a gentle, muted dark-harmonized CoverPalette from album artwork.
 * Results are cached in an in-memory LRU cache keyed by artwork identity, and decoding
 * is serialized by a Mutex so rapid track skipping never piles up parallel bitmap decodes.
 */
suspend fun extractCoverPalette(context: Context, track: Track?): CoverPalette =
    withContext(Dispatchers.IO) {
        if (track == null) return@withContext CoverPalette()
        val cacheKey = track.bundledArtRes?.let { "res_$it" } ?: track.artworkUri ?: return@withContext CoverPalette()

        synchronized(coverPaletteCache) {
            coverPaletteCache.get(cacheKey)?.let { return@withContext it }
        }

        paletteExtractMutex.withLock {
            synchronized(coverPaletteCache) {
                coverPaletteCache.get(cacheKey)?.let { return@withContext it }
            }

            val bitmap = try {
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                when {
                    track.bundledArtRes != null ->
                        BitmapFactory.decodeResource(context.resources, track.bundledArtRes, opts)
                    track.artworkUri != null ->
                        context.contentResolver.openInputStream(Uri.parse(track.artworkUri))?.use {
                            BitmapFactory.decodeStream(it, null, opts)
                        }
                    else -> null
                }
            } catch (_: Exception) {
                null
            } ?: return@withContext CoverPalette()

            val extracted = try {
                val palette = Palette.from(bitmap).maximumColorCount(16).generate()
                val primaryInt = palette.getMutedColor(
                    palette.getVibrantColor(palette.getDominantColor(0xFFA4B8F5.toInt()))
                )
                val secondaryInt = palette.getDarkVibrantColor(
                    palette.getMutedColor(0xFFC5AED9.toInt())
                )
                val tertiaryInt = palette.getLightMutedColor(0xFFDEC4A2.toInt())
                val darkInt = palette.getDarkMutedColor(0xFF141824.toInt())

                val p = lerp(Color(primaryInt), IceCyan, 0.52f)
                val s = lerp(Color(secondaryInt), ElectricAzure, 0.56f)
                val t = lerp(Color(tertiaryInt), WarmAmber, 0.62f)
                val d = lerp(Color(darkInt), ObsidianBg, 0.62f)
                CoverPalette(primary = p, secondary = s, tertiary = t, darkWash = d)
            } catch (_: Exception) {
                CoverPalette()
            } finally {
                bitmap.recycle()
            }

            synchronized(coverPaletteCache) {
                coverPaletteCache.put(cacheKey, extracted)
            }
            extracted
        }
    }

/**
 * Soft atmospheric background derived gently from the active album artwork.
 * Caches vertical and radial gradient Brushes in drawWithCache and translates pre-built
 * orbs via GPU matrix transforms so animation frames perform zero Brush allocations.
 */
@Composable
fun LivingCoverBackground(
    isPlaying: Boolean,
    intensity: Float = 1f,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCoverPalette.current
    val primary by animateColorAsState(palette.primary, tween(900), label = "bg_p")
    val secondary by animateColorAsState(palette.secondary, tween(1100), label = "bg_s")
    val darkWash by animateColorAsState(palette.darkWash, tween(900), label = "bg_d")

    val isStarted = rememberIsLifecycleStarted()
    val phaseState = if (isPlaying && isStarted) {
        val transition = rememberInfiniteTransition(label = "living_bg")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (Math.PI * 2.0).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(22000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "living_phase",
        )
    } else null

    val boost = intensity.coerceIn(0.4f, 1.0f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val w = size.width
                val h = size.height
                val orb1R = w * 0.85f
                val orb2R = w * 0.90f
                val bgBrush = Brush.verticalGradient(
                    colors = listOf(darkWash, ObsidianBg, Color(0xFF07080B)),
                    startY = 0f,
                    endY = h,
                )
                val orb1Brush = Brush.radialGradient(
                    colors = listOf(primary.copy(alpha = 0.24f * boost), Color.Transparent),
                    center = Offset.Zero,
                    radius = orb1R,
                )
                val orb2Brush = Brush.radialGradient(
                    colors = listOf(secondary.copy(alpha = 0.18f * boost), Color.Transparent),
                    center = Offset.Zero,
                    radius = orb2R,
                )
                onDrawBehind {
                    val phase = phaseState?.value ?: 0.9f
                    drawRect(brush = bgBrush)

                    val ox1 = w * (0.22f + 0.12f * cos(phase))
                    val oy1 = h * (0.14f + 0.05f * sin(phase))
                    withTransform({ translate(left = ox1, top = oy1) }) {
                        drawCircle(brush = orb1Brush, radius = orb1R, center = Offset.Zero)
                    }

                    val ox2 = w * (0.82f - 0.12f * sin(phase * 0.8f))
                    val oy2 = h * (0.58f + 0.06f * cos(phase))
                    withTransform({ translate(left = ox2, top = oy2) }) {
                        drawCircle(brush = orb2Brush, radius = orb2R, center = Offset.Zero)
                    }
                }
            }
    )
}

/**
 * Refined dark smoked glass card with real elevation drop shadow and delicate 0.7dp edge.
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(18.dp),
    tint: Color = SmokedGlassBase,
    borderAlpha: Float = 0.12f,
    shadowElevation: Dp = 6.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val clickableMod = if (onClick != null) {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onClick,
        )
    } else Modifier

    Box(
        modifier = modifier
            .realLiquidGlass(
                shape = shape,
                useFullContentBlur = false,
                tintColor = tint,
                scrimAlpha = 0.72f,
                shadowElevation = shadowElevation,
                borderAlpha = borderAlpha,
            )
            .then(clickableMod),
        content = content,
    )
}

@Composable
fun AlbumArtwork(
    track: Track?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp,
    shadowElevation: Dp = 0.dp,
    contentDescription: String = "Обложка альбома",
) {
    val shape = RoundedCornerShape(cornerRadius)
    val inspection = LocalInspectionMode.current
    val model: Any? = track?.bundledArtRes ?: track?.artworkUri
    val previewPainter = if (inspection && track?.bundledArtRes != null) {
        painterResource(track.bundledArtRes)
    } else null

    Box(
        modifier = modifier
            .then(
                if (shadowElevation > 0.dp) {
                    Modifier.shadow(
                        elevation = shadowElevation,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = 0.7f),
                        spotColor = Color.Black.copy(alpha = 0.8f),
                    )
                } else Modifier
            )
            .clip(shape)
            .background(Color(0xFF181B24))
            .border(0.6.dp, Color.White.copy(alpha = 0.14f), shape),
        contentAlignment = Alignment.Center,
    ) {
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = contentDescription,
                placeholder = previewPainter,
                error = previewPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = contentDescription,
                tint = LocalCoverPalette.current.primary.copy(alpha = 0.75f),
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
fun DspEffectControlCard(
    title: String,
    subtitle: String,
    enabled: Boolean,
    value: Float,
    valueLabel: String,
    onEnabledChange: (Boolean) -> Unit,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
) {
    LiquidGlassCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        borderAlpha = if (enabled) 0.22f else 0.10f,
        tint = if (enabled) lerp(SmokedGlassBase, accentColor, 0.08f) else SmokedGlassBase,
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (enabled) TextPrimary else TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = valueLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (enabled) accentColor else TextMuted,
                    )
                    Spacer(Modifier.width(10.dp))
                    Switch(
                        checked = enabled,
                        onCheckedChange = onEnabledChange,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF0A0B0F),
                            checkedTrackColor = accentColor,
                            uncheckedThumbColor = TextSecondary,
                            uncheckedTrackColor = GlassWhiteLow,
                            uncheckedBorderColor = Color.White.copy(alpha = 0.12f),
                        ),
                    )
                }
            }
            Slider(
                value = value,
                onValueChange = onValueChange,
                valueRange = valueRange,
                colors = SliderDefaults.colors(
                    thumbColor = if (enabled) TextPrimary else TextMuted,
                    activeTrackColor = if (enabled) accentColor else TextMuted.copy(alpha = 0.35f),
                    inactiveTrackColor = Color.White.copy(alpha = 0.10f),
                ),
                modifier = Modifier.fillMaxWidth().height(32.dp),
            )
        }
    }
}
