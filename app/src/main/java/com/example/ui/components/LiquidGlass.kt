package com.example.ui.components

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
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
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.GlassWhiteLow
import com.example.ui.theme.IceCyan
import com.example.ui.theme.LocalCoverPalette
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin

/**
 * Extracts a vivid dark-compatible CoverPalette from either a bundled drawable or Content Uri bitmap.
 */
suspend fun extractCoverPalette(context: Context, track: Track?): CoverPalette =
    withContext(Dispatchers.IO) {
        if (track == null) return@withContext CoverPalette()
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

        try {
            val palette = Palette.from(bitmap).maximumColorCount(16).generate()
            val primaryInt = palette.getVibrantColor(
                palette.getLightVibrantColor(palette.getDominantColor(0xFF56CCF2.toInt()))
            )
            val secondaryInt = palette.getMutedColor(
                palette.getDarkVibrantColor(0xFF3A86FF.toInt())
            )
            val tertiaryInt = palette.getLightMutedColor(0xFFFFB454.toInt())
            val darkInt = palette.getDarkMutedColor(0xFF0C1422.toInt())

            // Ensure high contrast & vividness against pure obsidian background
            val p = lerp(Color(primaryInt), IceCyan, 0.22f)
            val s = lerp(Color(secondaryInt), ElectricAzure, 0.25f)
            val t = lerp(Color(tertiaryInt), WarmAmber, 0.30f)
            val d = lerp(Color(darkInt), ObsidianBg, 0.55f)
            CoverPalette(primary = p, secondary = s, tertiary = t, darkWash = d)
        } catch (_: Exception) {
            CoverPalette()
        } finally {
            bitmap.recycle()
        }
    }

/**
 * Animated living mesh background driven by the extracted colors of the current album artwork.
 */
@Composable
fun LivingCoverBackground(
    isPlaying: Boolean,
    intensity: Float = 1f,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCoverPalette.current
    val primary by animateColorAsState(palette.primary, tween(800), label = "bg_p")
    val secondary by animateColorAsState(palette.secondary, tween(1000), label = "bg_s")
    val darkWash by animateColorAsState(palette.darkWash, tween(800), label = "bg_d")

    val phase = if (isPlaying) {
        val transition = rememberInfiniteTransition(label = "living_bg")
        val animated by transition.animateFloat(
            initialValue = 0f,
            targetValue = (Math.PI * 2.0).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(18000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "living_phase",
        )
        animated
    } else {
        0.7f
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(darkWash, ObsidianBg, Color(0xFF040508)),
            )
        )
        val w = size.width
        val h = size.height
        val alphaBoost = intensity.coerceIn(0.25f, 1.0f)

        val orb1 = Offset(w * (0.28f + 0.12f * cos(phase)), h * (0.18f + 0.06f * sin(phase)))
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(primary.copy(alpha = 0.24f * alphaBoost), Color.Transparent),
                center = orb1,
                radius = w * 0.85f,
            ),
            radius = w * 0.85f,
            center = orb1,
        )

        val orb2 = Offset(w * (0.78f - 0.14f * sin(phase * 0.8f)), h * (0.50f + 0.08f * cos(phase)))
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(secondary.copy(alpha = 0.20f * alphaBoost), Color.Transparent),
                center = orb2,
                radius = w * 0.85f,
            ),
            radius = w * 0.85f,
            center = orb2,
        )
    }
}

/**
 * Translucent Liquid Glass card container with subtle specular top edge highlight.
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    tint: Color = Color(0xFF141822).copy(alpha = 0.56f),
    borderAlpha: Float = 0.16f,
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
            .clip(shape)
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.09f),
                        tint,
                        Color(0xFF0A0D13).copy(alpha = 0.72f),
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = borderAlpha * 1.4f),
                        Color.White.copy(alpha = borderAlpha * 0.45f),
                        Color.White.copy(alpha = borderAlpha * 0.18f),
                    )
                ),
                shape = shape,
            )
            .then(clickableMod),
        content = content,
    )
}

@Composable
fun AlbumArtwork(
    track: Track?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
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
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF1B2230), Color(0xFF0E121A))
                )
            )
            .border(1.dp, Color.White.copy(alpha = 0.14f), shape),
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
                tint = LocalCoverPalette.current.primary.copy(alpha = 0.8f),
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

/**
 * Reusable DSP effect row featuring title, subtitle, live % readout, toggle switch, and strength slider.
 */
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
        shape = RoundedCornerShape(22.dp),
        borderAlpha = if (enabled) 0.28f else 0.12f,
        tint = if (enabled) accentColor.copy(alpha = 0.08f) else Color(0xFF121620).copy(alpha = 0.56f),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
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
                        maxLines = 2,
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
                            checkedThumbColor = Color(0xFF06070A),
                            checkedTrackColor = accentColor,
                            uncheckedThumbColor = TextSecondary,
                            uncheckedTrackColor = GlassWhiteLow,
                            uncheckedBorderColor = GlassBorder,
                        ),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Slider(
                value = value,
                onValueChange = onValueChange,
                valueRange = valueRange,
                colors = SliderDefaults.colors(
                    thumbColor = if (enabled) Color.White else TextMuted,
                    activeTrackColor = if (enabled) accentColor else TextMuted.copy(alpha = 0.45f),
                    inactiveTrackColor = Color.White.copy(alpha = 0.12f),
                ),
                modifier = Modifier.fillMaxWidth().height(36.dp),
            )
        }
    }
}
