package com.example.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.Track
import com.example.ui.theme.LocalCoverPalette
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.flow.StateFlow

/**
 * Floating Apple-style Dynamic Island pill displayed in minimized mode.
 * Can be turned off completely in Settings (falling back to ClassicMiniPlayerBar).
 */
@Composable
fun DynamicIslandPill(
    track: Track,
    isPlaying: Boolean,
    onExpand: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCoverPalette.current

    Box(
        modifier = modifier
            .realLiquidGlass(
                shape = RoundedCornerShape(30.dp),
                useFullContentBlur = true,
                tintColor = Color(0xFF12151E),
                scrimAlpha = 0.78f,
                shadowElevation = 14.dp,
                borderAlpha = 0.16f,
            )
            .clickable { onExpand() }
            .animateContentSize(spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
            .padding(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
            .testTag("dynamic_island_pill"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AlbumArtwork(
                track = track,
                cornerRadius = 18.dp,
                modifier = Modifier.size(36.dp),
            )
            Column(modifier = Modifier.weight(1f, fill = false).padding(end = 2.dp)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = track.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            DynamicIslandMiniBars(isPlaying = isPlaying, barColor = palette.primary)
            IconButton(
                onClick = onTogglePlay,
                modifier = Modifier.testTag("island_play_pause_button"),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(palette.primary.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Пауза" else "Воспроизвести",
                        tint = TextPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            IconButton(
                onClick = onNext,
                modifier = Modifier.testTag("island_next_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = "Следующий трек",
                    tint = TextSecondary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

/**
 * Classic docked Liquid Glass mini-player bar used when Dynamic Island is disabled in Settings.
 */
@Composable
fun ClassicMiniPlayerBar(
    track: Track,
    isPlaying: Boolean,
    positionMsFlow: StateFlow<Long>,
    durationMs: Long,
    onExpand: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCoverPalette.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .realLiquidGlass(
                shape = RoundedCornerShape(18.dp),
                useFullContentBlur = true,
                tintColor = Color(0xFF12151E),
                scrimAlpha = 0.78f,
                shadowElevation = 12.dp,
                borderAlpha = 0.14f,
            )
            .clickable { onExpand() }
            .testTag("classic_mini_player"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlbumArtwork(
                    track = track,
                    cornerRadius = 12.dp,
                    modifier = Modifier.size(44.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${track.artist} • ${track.qualityBadge}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onTogglePlay,
                    modifier = Modifier.testTag("mini_play_pause_button"),
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Пауза" else "Воспроизвести",
                        tint = TextPrimary,
                        modifier = Modifier.size(26.dp),
                    )
                }
                IconButton(
                    onClick = onNext,
                    modifier = Modifier.testTag("mini_next_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Следующий трек",
                        tint = TextSecondary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            MiniPlayerProgressBar(
                positionMsFlow = positionMsFlow,
                durationMs = durationMs,
                color = palette.primary,
            )
        }
    }
}

@Composable
private fun MiniPlayerProgressBar(
    positionMsFlow: StateFlow<Long>,
    durationMs: Long,
    color: Color,
) {
    val positionMs by positionMsFlow.collectAsStateWithLifecycle()
    val progress = if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    LinearProgressIndicator(
        progress = { progress },
        color = color,
        trackColor = Color.White.copy(alpha = 0.08f),
        modifier = Modifier.fillMaxWidth().height(2.dp),
    )
}

@Composable
private fun DynamicIslandMiniBars(
    isPlaying: Boolean,
    barColor: Color,
) {
    val snapshot = rememberAudioTelemetry(isPlaying)
    Canvas(modifier = Modifier.width(22.dp).height(18.dp)) {
        val barCount = 4
        val gap = 2.5.dp.toPx()
        val bw = (size.width - gap * (barCount - 1)) / barCount
        for (i in 0 until barCount) {
            val v = if (isPlaying) {
                snapshot.spectrumOut.getOrElse(2 + i * 5) { 0.1f }.coerceIn(0.18f, 1f)
            } else 0.2f
            val bh = size.height * v
            drawRoundRect(
                color = barColor,
                topLeft = Offset(i * (bw + gap), (size.height - bh) / 2f),
                size = Size(bw, bh),
                cornerRadius = CornerRadius(bw / 2f, bw / 2f),
            )
        }
    }
}

