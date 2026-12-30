package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.VisualizerType
import com.example.dsp.AudioTelemetryBus
import com.example.dsp.AudioTelemetrySnapshot
import com.example.ui.theme.ClipRed
import com.example.ui.theme.LocalCoverPalette
import com.example.ui.theme.SignalGreen
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmAmber
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Provides a lightweight ~30 fps snapshot of live audio telemetry ONLY when playing.
 * Stops polling completely when paused to eliminate idle CPU/GPU drain.
 */
@Composable
fun rememberAudioTelemetry(isPlaying: Boolean): AudioTelemetrySnapshot {
    var snapshot by remember { mutableStateOf(AudioTelemetryBus.latest.get()) }

    LaunchedEffect(isPlaying) {
        if (!isPlaying) {
            snapshot = AudioTelemetryBus.latest.get()
            return@LaunchedEffect
        }
        while (true) {
            snapshot = AudioTelemetryBus.latest.get()
            kotlinx.coroutines.delay(33L)
        }
    }
    return snapshot
}

@Composable
fun VisualizerSelectorStrip(
    selected: VisualizerType,
    onSelect: (VisualizerType) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCoverPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VisualizerType.entries.forEach { type ->
            val isActive = type == selected
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        if (isActive) palette.primary.copy(alpha = 0.24f)
                        else Color.White.copy(alpha = 0.06f)
                    )
                    .border(
                        width = 1.dp,
                        color = if (isActive) palette.primary.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(16.dp),
                    )
                    .clickable { onSelect(type) }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("visualizer_chip_${type.name.lowercase()}"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = type.shortLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isActive) TextPrimary else TextSecondary,
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }
    }
}

/**
 * Renders the selected real-time Canvas visualizer driven directly by PCM/FFT telemetry.
 */
@Composable
fun AudioVisualizerView(
    type: VisualizerType,
    snapshot: AudioTelemetrySnapshot,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCoverPalette.current
    when (type) {
        VisualizerType.MIRROR_SPECTRUM -> MirrorSpectrumCanvas(snapshot, palette.primary, palette.secondary, palette.tertiary, modifier)
        VisualizerType.COVER_RING -> CoverRingCanvas(snapshot, palette.primary, palette.secondary, modifier)
        VisualizerType.WAVEFORM -> WaveformCanvas(snapshot, palette.primary, palette.tertiary, modifier)
        VisualizerType.WATERFALL -> WaterfallCanvas(snapshot, palette.primary, palette.secondary, palette.tertiary, modifier)
        VisualizerType.VU_METERS -> AnalogVuMetersCanvas(snapshot, palette.tertiary, modifier)
        VisualizerType.PARTICLES -> ParticlesCanvas(snapshot, palette.primary, palette.secondary, palette.tertiary, modifier)
    }
}

@Composable
private fun MirrorSpectrumCanvas(
    snap: AudioTelemetrySnapshot,
    primary: Color,
    secondary: Color,
    tertiary: Color,
    modifier: Modifier = Modifier,
) {
    val spec = snap.spectrumOut
    val peaks = remember { FloatArray(spec.size) }
    Canvas(modifier = modifier.fillMaxSize()) {
        val count = 36.coerceAtMost(spec.size)
        val gap = 4.dp.toPx()
        val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
        val midY = size.height * 0.5f

        for (i in 0 until count) {
            val idx = (i * spec.size / count).coerceIn(0, spec.lastIndex)
            val v = spec[idx].coerceIn(0.03f, 1f)
            if (v > peaks[idx]) peaks[idx] = v else peaks[idx] = (peaks[idx] * 0.96f).coerceAtLeast(v)
            val h = v * (size.height * 0.44f)
            val x = i * (barW + gap)
            val frac = i.toFloat() / (count - 1).coerceAtLeast(1)
            val barColor = if (frac < 0.5f) {
                androidx.compose.ui.graphics.lerp(primary, secondary, frac * 2f)
            } else {
                androidx.compose.ui.graphics.lerp(secondary, tertiary, (frac - 0.5f) * 2f)
            }

            // Top mirrored bar
            drawRoundRect(
                color = barColor.copy(alpha = 0.92f),
                topLeft = Offset(x, midY - h),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f),
            )
            // Bottom mirrored reflection
            drawRoundRect(
                color = barColor.copy(alpha = 0.36f),
                topLeft = Offset(x, midY + 2f),
                size = Size(barW, h * 0.85f),
                cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f),
            )
            // Peak cap
            val py = midY - peaks[idx] * (size.height * 0.44f) - 4.dp.toPx()
            drawRoundRect(
                color = Color.White.copy(alpha = 0.72f),
                topLeft = Offset(x, py.coerceAtLeast(2f)),
                size = Size(barW, 2.dp.toPx()),
                cornerRadius = CornerRadius(2f, 2f),
            )
        }
    }
}

@Composable
fun CoverRingCanvas(
    snap: AudioTelemetrySnapshot,
    primary: Color,
    secondary: Color,
    modifier: Modifier = Modifier,
) {
    val spec = snap.spectrumOut
    Canvas(modifier = modifier.fillMaxSize()) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val baseR = minOf(size.width, size.height) * 0.40f
        val bars = 64

        // Outer soft bass glow
        val bassEnergy = ((spec.getOrElse(1) { 0f } + spec.getOrElse(2) { 0f }) * 0.5f).coerceIn(0f, 1f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(primary.copy(alpha = 0.28f + bassEnergy * 0.22f), Color.Transparent),
                center = Offset(cx, cy),
                radius = baseR * (1.28f + bassEnergy * 0.14f),
            ),
            radius = baseR * (1.28f + bassEnergy * 0.14f),
            center = Offset(cx, cy),
        )

        for (i in 0 until bars) {
            val symIdx = if (i < bars / 2) i else (bars - 1 - i)
            val sIdx = (symIdx * spec.size / (bars / 2)).coerceIn(0, spec.lastIndex)
            val v = spec[sIdx].coerceIn(0.04f, 1f)
            val angle = (i.toDouble() / bars) * 2.0 * PI - PI / 2.0
            val innerR = baseR * 0.99f
            val outerR = baseR + v * (minOf(size.width, size.height) * 0.11f)
            val start = Offset(cx + cos(angle).toFloat() * innerR, cy + sin(angle).toFloat() * innerR)
            val end = Offset(cx + cos(angle).toFloat() * outerR, cy + sin(angle).toFloat() * outerR)
            val color = androidx.compose.ui.graphics.lerp(primary, secondary, symIdx.toFloat() / (bars / 2))
            drawLine(
                color = color.copy(alpha = 0.85f),
                start = start,
                end = end,
                strokeWidth = 3.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun WaveformCanvas(
    snap: AudioTelemetrySnapshot,
    primary: Color,
    tertiary: Color,
    modifier: Modifier = Modifier,
) {
    val waveL = snap.waveformL
    val waveR = snap.waveformR
    Canvas(modifier = modifier.fillMaxSize()) {
        val midY = size.height * 0.5f
        val amp = size.height * 0.42f
        val n = waveL.size
        if (n < 2) return@Canvas

        // Reference zero axis
        drawLine(
            color = Color.White.copy(alpha = 0.10f),
            start = Offset(0f, midY),
            end = Offset(size.width, midY),
            strokeWidth = 1.dp.toPx(),
        )

        val pathL = Path()
        val pathR = Path()
        for (i in 0 until n) {
            val x = size.width * i / (n - 1).toFloat()
            val yL = midY - waveL[i] * amp
            val yR = midY - waveR[i] * amp
            if (i == 0) {
                pathL.moveTo(x, yL)
                pathR.moveTo(x, yR)
            } else {
                pathL.lineTo(x, yL)
                pathR.lineTo(x, yR)
            }
        }
        drawPath(pathR, color = tertiary.copy(alpha = 0.6f), style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
        drawPath(pathL, color = primary.copy(alpha = 0.95f), style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
private fun WaterfallCanvas(
    snap: AudioTelemetrySnapshot,
    primary: Color,
    secondary: Color,
    tertiary: Color,
    modifier: Modifier = Modifier,
) {
    val totalRows = 22
    val ring = remember { Array(totalRows) { FloatArray(AudioTelemetryBus.SPECTRUM_BINS) } }
    val state = remember { IntArray(2) } // [headIdx, lastTsHash]
    val tsHash = snap.timestampMs.toInt()
    if (tsHash != state[1] && snap.timestampMs > 0L) {
        state[1] = tsHash
        state[0] = (state[0] - 1 + totalRows) % totalRows
        snap.spectrumOut.copyInto(ring[state[0]])
    }

    Canvas(modifier = modifier.fillMaxSize().clip(RoundedCornerShape(14.dp))) {
        val cols = 28
        val cellW = size.width / cols
        val cellH = size.height / totalRows

        for (r in 0 until totalRows) {
            val row = ring[(state[0] + r) % totalRows]
            val fade = 1f - (r.toFloat() / totalRows) * 0.65f
            for (c in 0 until cols) {
                val idx = (c * row.size / cols).coerceIn(0, row.lastIndex)
                val v = row[idx].coerceIn(0f, 1f)
                val color = when {
                    v < 0.35f -> secondary.copy(alpha = v * 1.4f * fade)
                    v < 0.72f -> androidx.compose.ui.graphics.lerp(secondary, primary, (v - 0.35f) / 0.37f).copy(alpha = 0.85f * fade)
                    else -> androidx.compose.ui.graphics.lerp(primary, tertiary, (v - 0.72f) / 0.28f).copy(alpha = 0.95f * fade)
                }
                drawRect(
                    color = color,
                    topLeft = Offset(c * cellW, r * cellH),
                    size = Size(cellW + 0.5f, cellH + 0.5f),
                )
            }
        }
    }
}

@Composable
private fun AnalogVuMetersCanvas(
    snap: AudioTelemetrySnapshot,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    var needleL by remember { mutableStateOf(0f) }
    var needleR by remember { mutableStateOf(0f) }
    needleL += (snap.rmsL.coerceIn(0f, 1f) * 1.6f - needleL) * 0.28f
    needleR += (snap.rmsR.coerceIn(0f, 1f) * 1.6f - needleR) * 0.28f

    Canvas(modifier = modifier.fillMaxSize()) {
        val gap = 14.dp.toPx()
        val dialW = (size.width - gap) / 2f
        val dialH = size.height
        drawVuDial(Offset(0f, 0f), Size(dialW, dialH), needleL.coerceIn(0f, 1f), "L", accent)
        drawVuDial(Offset(dialW + gap, 0f), Size(dialW, dialH), needleR.coerceIn(0f, 1f), "R", accent)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawVuDial(
    origin: Offset,
    dialSize: Size,
    level: Float,
    channel: String,
    accent: Color,
) {
    drawRoundRect(
        brush = Brush.verticalGradient(
            listOf(Color(0xFF1F1912), Color(0xFF110F0D))
        ),
        topLeft = origin,
        size = dialSize,
        cornerRadius = CornerRadius(18.dp.toPx(), 18.dp.toPx()),
    )
    drawRoundRect(
        color = accent.copy(alpha = 0.28f),
        topLeft = origin,
        size = dialSize,
        cornerRadius = CornerRadius(18.dp.toPx(), 18.dp.toPx()),
        style = Stroke(width = 1.dp.toPx()),
    )

    val pivot = Offset(origin.x + dialSize.width * 0.5f, origin.y + dialSize.height * 0.92f)
    val radius = minOf(dialSize.width * 0.46f, dialSize.height * 0.72f)
    val startDeg = -142f
    val sweepDeg = 104f

    // Warm scale arc + red peak zone
    drawArc(
        color = WarmAmber.copy(alpha = 0.65f),
        startAngle = startDeg,
        sweepAngle = sweepDeg * 0.75f,
        useCenter = false,
        topLeft = Offset(pivot.x - radius, pivot.y - radius),
        size = Size(radius * 2f, radius * 2f),
        style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round),
    )
    drawArc(
        color = ClipRed.copy(alpha = 0.85f),
        startAngle = startDeg + sweepDeg * 0.75f,
        sweepAngle = sweepDeg * 0.25f,
        useCenter = false,
        topLeft = Offset(pivot.x - radius, pivot.y - radius),
        size = Size(radius * 2f, radius * 2f),
        style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round),
    )

    // Tick marks
    for (t in 0..10) {
        val ang = Math.toRadians((startDeg + sweepDeg * t / 10f).toDouble())
        val r0 = radius * 0.84f
        val r1 = radius * 1.0f
        drawLine(
            color = if (t >= 8) ClipRed else Color.White.copy(alpha = 0.65f),
            start = Offset(pivot.x + cos(ang).toFloat() * r0, pivot.y + sin(ang).toFloat() * r0),
            end = Offset(pivot.x + cos(ang).toFloat() * r1, pivot.y + sin(ang).toFloat() * r1),
            strokeWidth = if (t % 2 == 0) 2.dp.toPx() else 1.dp.toPx(),
        )
    }

    // Needle
    val needleRad = Math.toRadians((startDeg + sweepDeg * level).toDouble())
    val tip = Offset(
        pivot.x + cos(needleRad).toFloat() * (radius * 0.96f),
        pivot.y + sin(needleRad).toFloat() * (radius * 0.96f),
    )
    drawLine(
        color = if (level > 0.8f) ClipRed else Color.White,
        start = pivot,
        end = tip,
        strokeWidth = 2.2.dp.toPx(),
        cap = StrokeCap.Round,
    )
    drawCircle(color = accent, radius = 5.dp.toPx(), center = pivot)
    drawCircle(color = if (channel == "L") SignalGreen.copy(alpha = 0.7f) else accent.copy(alpha = 0.7f), radius = 2.dp.toPx(), center = Offset(origin.x + 14.dp.toPx(), origin.y + 14.dp.toPx()))
}

private data class Particle(
    val angle: Float,
    var radius: Float,
    val speed: Float,
    val sizeDp: Float,
    val hueIdx: Int,
)

@Composable
private fun ParticlesCanvas(
    snap: AudioTelemetrySnapshot,
    primary: Color,
    secondary: Color,
    tertiary: Color,
    modifier: Modifier = Modifier,
) {
    val particles = remember {
        val rng = Random(42)
        List(44) {
            Particle(
                angle = rng.nextFloat() * (Math.PI * 2f).toFloat(),
                radius = rng.nextFloat(),
                speed = 0.008f + rng.nextFloat() * 0.016f,
                sizeDp = 2f + rng.nextFloat() * 4.5f,
                hueIdx = rng.nextInt(3),
            )
        }
    }
    val bass = ((snap.spectrumOut.getOrElse(1) { 0f } + snap.spectrumOut.getOrElse(2) { 0f }) * 0.5f).coerceIn(0f, 1f)
    val lastHash = remember { IntArray(1) }
    val nowHash = snap.timestampMs.toInt()
    if (nowHash != lastHash[0] && snap.timestampMs > 0L) {
        lastHash[0] = nowHash
        particles.forEach { p ->
            p.radius += p.speed * (0.4f + bass * 2.4f)
            if (p.radius > 1.05f) p.radius = 0.02f
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val maxR = minOf(size.width, size.height) * 0.52f
        drawCircle(
            brush = Brush.radialGradient(
                listOf(primary.copy(alpha = 0.25f + bass * 0.25f), Color.Transparent),
                center = Offset(cx, cy),
                radius = maxR * (0.45f + bass * 0.35f),
            ),
            radius = maxR * (0.45f + bass * 0.35f),
            center = Offset(cx, cy),
        )
        particles.forEach { p ->
            val r = p.radius * maxR
            val x = cx + cos(p.angle) * r
            val y = cy + sin(p.angle) * r
            val color = when (p.hueIdx) {
                0 -> primary
                1 -> secondary
                else -> tertiary
            }
            val alpha = ((1f - p.radius) * (0.55f + bass * 0.45f)).coerceIn(0f, 1f)
            drawCircle(
                color = color.copy(alpha = alpha),
                radius = (p.sizeDp * (0.8f + bass * 0.8f)).dp.toPx(),
                center = Offset(x, y),
            )
        }
    }
}
