package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.AutoEqDatabase
import com.example.data.model.DspSettings
import com.example.data.model.RepeatModeState
import com.example.data.model.VisualizerType
import com.example.data.scanner.Cp1251TagDecoder
import com.example.player.PlaybackUiState
import com.example.ui.components.AlbumArtwork
import com.example.ui.components.AudioVisualizerView
import com.example.ui.components.CoverRingCanvas
import com.example.ui.components.LiquidGlassCard
import com.example.ui.components.VisualizerSelectorStrip
import com.example.ui.components.rememberAudioTelemetry
import com.example.ui.theme.LocalCoverPalette
import com.example.ui.theme.SignalGreen
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.flow.StateFlow

@Composable
fun NowPlayingScreen(
    playback: PlaybackUiState,
    positionMsFlow: StateFlow<Long>,
    dsp: DspSettings,
    visualizerType: VisualizerType,
    isFavorite: Boolean,
    onCollapse: () -> Unit,
    onOpenStudio: () -> Unit,
    onSelectVisualizer: (VisualizerType) -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleFavorite: () -> Unit,
    contentPadding: PaddingValues,
) {
    BackHandler { onCollapse() }

    val palette = LocalCoverPalette.current
    val track = playback.currentTrack
    val artScale by animateFloatAsState(
        targetValue = if (playback.isPlaying) 1.0f else 0.92f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "art_scale",
    )

    val activeEffects = dsp.activeEffectsCount()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                top = contentPadding.calculateTopPadding() + 6.dp,
                bottom = contentPadding.calculateBottomPadding() + 18.dp,
                start = 22.dp,
                end = 22.dp,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Top minimal header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(
                onClick = onCollapse,
                modifier = Modifier.testTag("collapse_player_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Свернуть плеер",
                    tint = TextPrimary,
                    modifier = Modifier.size(30.dp),
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "SAVAGE MUSIC",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted,
                )
                Text(
                    text = if (dsp.masterBypass || !dsp.hasActiveProcessing()) "BIT-EXACT DIRECT"
                    else "FLOAT DSP • $activeEffects ЭФФ.",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (dsp.masterBypass || !dsp.hasActiveProcessing()) TextSecondary else SignalGreen,
                )
            }
            IconButton(
                onClick = onOpenStudio,
                modifier = Modifier.testTag("open_studio_from_player_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "Открыть Студию звука",
                    tint = palette.primary,
                    modifier = Modifier.size(24.dp),
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // Hero Artwork + optional Cover Ring visualizer wrapped directly around cover
        Box(
            modifier = Modifier
                .fillMaxWidth(0.84f)
                .aspectRatio(1f),
            contentAlignment = Alignment.Center,
        ) {
            if (visualizerType == VisualizerType.COVER_RING) {
                LiveCoverRingOverlay(
                    isPlaying = playback.isPlaying,
                    primary = palette.primary,
                    secondary = palette.secondary,
                )
            }
            AlbumArtwork(
                track = track,
                cornerRadius = if (visualizerType == VisualizerType.COVER_RING) 999.dp else 22.dp,
                shadowElevation = if (playback.isPlaying) 22.dp else 10.dp,
                modifier = Modifier
                    .fillMaxWidth(if (visualizerType == VisualizerType.COVER_RING) 0.72f else 0.94f)
                    .aspectRatio(1f)
                    .scale(artScale),
            )
        }

        Spacer(Modifier.height(18.dp))

        // Inline visualizer glass stage (for the 5 non-ring visualizers)
        if (visualizerType != VisualizerType.COVER_RING) {
            LiquidGlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp),
                shape = RoundedCornerShape(20.dp),
                borderAlpha = 0.16f,
            ) {
                LiveVisualizerSlot(
                    type = visualizerType,
                    isPlaying = playback.isPlaying,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 10.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
        }

        // Visualizer selector strip (all 6 modes)
        VisualizerSelectorStrip(
            selected = visualizerType,
            onSelect = onSelectVisualizer,
        )

        Spacer(Modifier.height(18.dp))

        // Track title, artist, quality badge, favorite
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                Text(
                    text = track?.title ?: "Выберите трек",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = track?.artist ?: "Медиатека Savage Music",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = onToggleFavorite,
                modifier = Modifier.testTag("player_favorite_button"),
            ) {
                Icon(
                    imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "Избранное",
                    tint = if (isFavorite) Color(0xFFFF5A79) else TextSecondary,
                    modifier = Modifier.size(26.dp),
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Isolated seek section: only this subtree recomposes on 500 ms position ticks.
        PlayerSeekSection(
            positionMsFlow = positionMsFlow,
            durationMs = playback.durationMs,
            qualityBadge = track?.qualityBadge ?: "PCM 32-bit float",
            accentColor = palette.primary,
            badgeColor = palette.tertiary,
            onSeek = onSeek,
        )

        Spacer(Modifier.height(14.dp))

        // Main transport controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            IconButton(
                onClick = onToggleShuffle,
                modifier = Modifier.testTag("player_shuffle_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shuffle,
                    contentDescription = "Перемешивание",
                    tint = if (playback.shuffleEnabled) palette.primary else TextMuted,
                    modifier = Modifier.size(24.dp),
                )
            }
            IconButton(
                onClick = onPrev,
                modifier = Modifier.size(56.dp).testTag("player_prev_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipPrevious,
                    contentDescription = "Предыдущий трек",
                    tint = TextPrimary,
                    modifier = Modifier.size(38.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .shadow(
                        elevation = 14.dp,
                        shape = CircleShape,
                        ambientColor = palette.primary.copy(alpha = 0.35f),
                        spotColor = Color.Black.copy(alpha = 0.7f),
                    )
                    .clip(CircleShape)
                    .background(TextPrimary)
                    .clickable { onTogglePlay() }
                    .testTag("player_play_pause_button"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (playback.isPlaying) "Пауза" else "Воспроизвести",
                    tint = Color(0xFF0A0B0F),
                    modifier = Modifier.size(34.dp),
                )
            }
            IconButton(
                onClick = onNext,
                modifier = Modifier.size(56.dp).testTag("player_next_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = "Следующий трек",
                    tint = TextPrimary,
                    modifier = Modifier.size(38.dp),
                )
            }
            IconButton(
                onClick = onCycleRepeat,
                modifier = Modifier.testTag("player_repeat_button"),
            ) {
                Icon(
                    imageVector = if (playback.repeatMode == RepeatModeState.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    contentDescription = "Повтор",
                    tint = if (playback.repeatMode != RepeatModeState.OFF) palette.primary else TextMuted,
                    modifier = Modifier.size(24.dp),
                )
            }
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun LiveCoverRingOverlay(
    isPlaying: Boolean,
    primary: Color,
    secondary: Color,
) {
    val telemetry = rememberAudioTelemetry(isPlaying)
    CoverRingCanvas(
        snap = telemetry,
        primary = primary,
        secondary = secondary,
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun LiveVisualizerSlot(
    type: VisualizerType,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val telemetry = rememberAudioTelemetry(isPlaying)
    AudioVisualizerView(
        type = type,
        snapshot = telemetry,
        modifier = modifier,
    )
}

@Composable
private fun PlayerSeekSection(
    positionMsFlow: StateFlow<Long>,
    durationMs: Long,
    qualityBadge: String,
    accentColor: Color,
    badgeColor: Color,
    onSeek: (Long) -> Unit,
) {
    val positionMs by positionMsFlow.collectAsStateWithLifecycle()
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }

    val progress = if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Slider(
        value = if (isScrubbing) scrubFraction else progress,
        onValueChange = {
            isScrubbing = true
            scrubFraction = it
        },
        onValueChangeFinished = {
            isScrubbing = false
            onSeek((scrubFraction * durationMs).toLong())
        },
        colors = SliderDefaults.colors(
            thumbColor = Color.White,
            activeTrackColor = accentColor,
            inactiveTrackColor = Color.White.copy(alpha = 0.16f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("player_seek_slider"),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = Cp1251TagDecoder.formatDuration(
                if (isScrubbing) (scrubFraction * durationMs).toLong() else positionMs
            ),
            style = MaterialTheme.typography.labelMedium,
            color = TextSecondary,
        )
        Text(
            text = qualityBadge,
            style = MaterialTheme.typography.labelSmall,
            color = badgeColor,
        )
        Text(
            text = Cp1251TagDecoder.formatDuration(durationMs),
            style = MaterialTheme.typography.labelMedium,
            color = TextSecondary,
        )
    }
}
