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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.model.VisualizerType
import com.example.dsp.AudioTelemetryBus
import com.example.dsp.AudioTelemetrySnapshot
import com.example.ui.theme.ClipRed
import com.example.ui.theme.LocalCoverPalette
import com.example.ui.theme.SignalGreen
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmAmber
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Tracks whether the host Lifecycle is currently at least STARTED (visible on screen).
 * Used to halt FFT telemetry, visualizers, and infinite ambient animations in background.
 */
@Composable
fun rememberIsLifecycleStarted(): Boolean {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isStarted by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            isStarted = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return isStarted
}

/**
 * Provides a ~30 fps snapshot of live audio telemetry ONLY when playing AND visible on screen.
 * Registers a consumer token with AudioTelemetryBus so the background FFT worker parks completely
 * with zero CPU usage when paused or when the app is minimized.
 */
@Composable
fun rememberAudioTelemetry(isPlaying: Boolean): AudioTelemetrySnapshot {
    val isStarted = rememberIsLifecycleStarted()
    val active = isPlaying && isStarted
    var snapshot by remember { mutableStateOf(AudioTelemetryBus.latest.get()) }
    var lastSeq by remember { mutableStateOf(-1L) }

    DisposableEffect(active) {
        if (active) {
            AudioTelemetryBus.acquireConsumer()
        }
        onDispose {
            if (active) {
                AudioTelemetryBus.releaseConsumer()
            }
        }
    }

    LaunchedEffect(active) {
        if (!active) {
            snapshot = AudioTelemetryBus.latest.get()
            lastSeq = snapshot.mutableSequenceId
            return@LaunchedEffect
        }
        while (true) {
            val latest = AudioTelemetryBus.latest.get()
            val seq = latest.mutableSequenceId
            if (seq != lastSeq) {
                lastSeq = seq
                snapshot = latest
            }
            delay(33L)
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
    val count = 36.coerceAtMost(spec.size)
    // Precompute bar gradient colors once per palette change
    val barColors = remember(primary, secondary, tertiary, count) {
        Array(count) { i ->
            val frac = i.toFloat() / (count - 1).coerceAtLeast(1)
            if (frac < 0.5f) lerp(primary, secondary, frac * 2f)
            else lerp(secondary, tertiary, (frac - 0.5f) * 2f)
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val gap = 4.dp.toPx()
        val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
        val midY = size.height * 0.5f
        val maxH = size.height * 0.44f
        val capH = 2.dp.toPx()
        val capOffset = 4.dp.toPx()
        val radius = CornerRadius(barW * 0.5f, barW * 0.5f)
        val capRadius = CornerRadius(2f, 2f)
        val capColor = Color.White.copy(alpha = 0.72f)

        for (i in 0 until count) {
            val idx = (i * spec.size / count).coerceIn(0, spec.lastIndex)
            val v = spec[idx].coerceIn(0.03f, 1f)
            if (v > peaks[idx]) peaks[idx] = v else peaks[idx] = (peaks[idx] * 0.96f).coerceAtLeast(v)
            val h = v * maxH
            val x = i * (barW + gap)
            val barColor = barColors[i]

            drawRoundRect(
                color = barColor.copy(alpha = 0.92f),
                topLeft = Offset(x, midY - h),
                size = Size(barW, h),
                cornerRadius = radius,
            )
            drawRoundRect(
                color = barColor.copy(alpha = 0.36f),
                topLeft = Offset(x, midY + 2f),
                size = Size(barW, h * 0.85f),
                cornerRadius = radius,
            )
            val py = midY - peaks[idx] * maxH - capOffset
            drawRoundRect(
                color = capColor,
                topLeft = Offset(x, py.coerceAtLeast(2f)),
                size = Size(barW, capH),
                cornerRadius = capRadius,
            )
        }
    }
}

private const val RING_BARS = 64
private val RING_COS = FloatArray(RING_BARS) { i ->
    cos((i.toDouble() / RING_BARS) * 2.0 * PI - PI / 2.0).toFloat()
}
private val RING_SIN = FloatArray(RING_BARS) { i ->
    sin((i.toDouble() / RING_BARS) * 2.0 * PI - PI / 2.0).toFloat()
}

@Composable
fun CoverRingCanvas(
    snap: AudioTelemetrySnapshot,
    primary: Color,
    secondary: Color,
    modifier: Modifier = Modifier,
) {
    val spec = snap.spectrumOut
    val ringColors = remember(primary, secondary) {
        val half = RING_BARS / 2
        Array(RING_BARS) { i ->
            val symIdx = if (i < half) i else (RING_BARS - 1 - i)
            lerp(primary, secondary, symIdx.toFloat() / half).copy(alpha = 0.85f)
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val minDim = minOf(size.width, size.height)
        val baseR = minDim * 0.40f
        val half = RING_BARS / 2
        val strokeW = 3.dp.toPx()

        val bassEnergy = ((spec.getOrElse(1) { 0f } + spec.getOrElse(2) { 0f }) * 0.5f).coerceIn(0f, 1f)
        val glowR = baseR * (1.28f + bassEnergy * 0.14f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(primary.copy(alpha = 0.28f + bassEnergy * 0.22f), Color.Transparent),
                center = Offset(cx, cy),
                radius = glowR,
            ),
            radius = glowR,
            center = Offset(cx, cy),
        )

        val innerR = baseR * 0.99f
        val ampScale = minDim * 0.11f
        for (i in 0 until RING_BARS) {
            val symIdx = if (i < half) i else (RING_BARS - 1 - i)
            val sIdx = (symIdx * spec.size / half).coerceIn(0, spec.lastIndex)
            val v = spec[sIdx].coerceIn(0.04f, 1f)
            val c = RING_COS[i]
            val s = RING_SIN[i]
            val outerR = baseR + v * ampScale
            drawLine(
                color = ringColors[i],
                start = Offset(cx + c * innerR, cy + s * innerR),
                end = Offset(cx + c * outerR, cy + s * outerR),
                strokeWidth = strokeW,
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
    val pathL = remember { Path() }
    val pathR = remember { Path() }

    Canvas(modifier = modifier.fillMaxSize()) {
        val midY = size.height * 0.5f
        val amp = size.height * 0.42f
        val n = waveL.size
        if (n < 2) return@Canvas

        drawLine(
            color = Color.White.copy(alpha = 0.10f),
            start = Offset(0f, midY),
            end = Offset(size.width, midY),
            strokeWidth = 1.dp.toPx(),
        )

        pathL.reset()
        pathR.reset()
        val invN = 1f / (n - 1).toFloat()
        for (i in 0 until n) {
            val x = size.width * i * invN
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
    val quality = rememberGraphicsQualityProfile()
    val totalRows = quality.waterfallRows
    val cols = quality.waterfallCols
    val ring = remember(totalRows) { Array(totalRows) { FloatArray(AudioTelemetryBus.SPECTRUM_BINS) } }
    val headAndSeq = remember(totalRows) { LongArray(2) { -1L } } // [headIdx, lastSeq]

    Canvas(modifier = modifier.fillMaxSize().clip(RoundedCornerShape(14.dp))) {
        val seq = snap.mutableSequenceId
        if (seq != headAndSeq[1] && seq > 0L) {
            headAndSeq[1] = seq
            val nextHead = if (headAndSeq[0] <= 0L) (totalRows - 1L) else (headAndSeq[0] - 1L)
            headAndSeq[0] = nextHead
            snap.spectrumOut.copyInto(ring[nextHead.toInt()])
        }
        val head = headAndSeq[0].coerceAtLeast(0L).toInt()
        val cellW = size.width / cols
        val cellH = size.height / totalRows

        for (r in 0 until totalRows) {
            val row = ring[(head + r) % totalRows]
            val fade = 1f - (r.toFloat() / totalRows) * 0.65f
            val y = r * cellH
            for (c in 0 until cols) {
                val idx = (c * row.size / cols).coerceIn(0, row.lastIndex)
                val v = row[idx].coerceIn(0f, 1f)
                if (v < 0.03f) continue // Skip near-invisible cells
                val color = when {
                    v < 0.35f -> secondary.copy(alpha = v * 1.4f * fade)
                    v < 0.72f -> lerp(secondary, primary, (v - 0.35f) / 0.37f).copy(alpha = 0.85f * fade)
                    else -> lerp(primary, tertiary, (v - 0.72f) / 0.28f).copy(alpha = 0.95f * fade)
                }
                drawRect(
                    color = color,
                    topLeft = Offset(c * cellW, y),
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
    // Store smoothed needle positions in a plain remembered array (no composition-body mutation!)
    val needles = remember { FloatArray(2) }

    Canvas(modifier = modifier.fillMaxSize()) {
        needles[0] += (snap.mutableRmsL.coerceIn(0f, 1f) * 1.6f - needles[0]) * 0.28f
        needles[1] += (snap.mutableRmsR.coerceIn(0f, 1f) * 1.6f - needles[1]) * 0.28f
        val gap = 14.dp.toPx()
        val dialW = (size.width - gap) / 2f
        val dialH = size.height
        drawVuDial(Offset(0f, 0f), Size(dialW, dialH), needles[0].coerceIn(0f, 1f), "L", accent)
        drawVuDial(Offset(dialW + gap, 0f), Size(dialW, dialH), needles[1].coerceIn(0f, 1f), "R", accent)
    }
}

private fun DrawScope.drawVuDial(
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
    drawCircle(
        color = if (channel == "L") SignalGreen.copy(alpha = 0.7f) else accent.copy(alpha = 0.7f),
        radius = 2.dp.toPx(),
        center = Offset(origin.x + 14.dp.toPx(), origin.y + 14.dp.toPx()),
    )
}

private data class Particle(
    val cosA: Float,
    val sinA: Float,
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
    val quality = rememberGraphicsQualityProfile()
    val count = quality.particleCount
    val particles = remember(count) {
        val rng = Random(42)
        List(count) {
            val angle = rng.nextFloat() * (PI * 2.0).toFloat()
            Particle(
                cosA = cos(angle),
                sinA = sin(angle),
                radius = rng.nextFloat(),
                speed = 0.008f + rng.nextFloat() * 0.016f,
                sizeDp = 2f + rng.nextFloat() * 4.5f,
                hueIdx = rng.nextInt(3),
            )
        }
    }
    val lastSeq = remember { LongArray(1) { -1L } }

    Canvas(modifier = modifier.fillMaxSize()) {
        val bass = ((snap.spectrumOut.getOrElse(1) { 0f } + snap.spectrumOut.getOrElse(2) { 0f }) * 0.5f).coerceIn(0f, 1f)
        val seq = snap.mutableSequenceId
        if (seq != lastSeq[0] && seq > 0L) {
            lastSeq[0] = seq
            val stepScale = 0.4f + bass * 2.4f
            for (i in particles.indices) {
                val p = particles[i]
                p.radius += p.speed * stepScale
                if (p.radius > 1.05f) p.radius = 0.02f
            }
        }

        val cx = size.width / 2f
        val cy = size.height / 2f
        val maxR = minOf(size.width, size.height) * 0.52f
        val glowR = maxR * (0.45f + bass * 0.35f)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(primary.copy(alpha = 0.25f + bass * 0.25f), Color.Transparent),
                center = Offset(cx, cy),
                radius = glowR,
            ),
            radius = glowR,
            center = Offset(cx, cy),
        )
        for (i in particles.indices) {
            val p = particles[i]
            val r = p.radius * maxR
            val x = cx + p.cosA * r
            val y = cy + p.sinA * r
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
