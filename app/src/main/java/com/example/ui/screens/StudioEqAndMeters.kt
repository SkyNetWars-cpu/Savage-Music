package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.EqPresets
import com.example.data.model.HrtfMode
import com.example.dsp.AudioTelemetrySnapshot
import com.example.ui.components.LiquidGlassCard
import com.example.ui.theme.ClipRed
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.GlassWhiteLow
import com.example.ui.theme.LocalCoverPalette
import com.example.ui.theme.SignalGreen
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmAmber
import kotlin.math.cos
import kotlin.math.sin

/**
 * Live Studio analyzer showing Dry Input vs Wet Output FFT overlay, Peak dBFS,
 * Stereo Phase Correlation, and Limiter Gain Reduction dB.
 */
@Composable
fun StudioLiveAnalyzerCard(
    telemetry: AudioTelemetrySnapshot,
    isBypassed: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCoverPalette.current
    val inPath = remember { Path() }
    val outPath = remember { Path() }
    val outFill = remember { Path() }
    LiquidGlassCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        borderAlpha = if (isBypassed) 0.14f else 0.28f,
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "АНАЛИЗАТОР ВХОД / ВЫХОД",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
                Text(
                    text = "${telemetry.mutableSampleRateHz / 1000f} kHz • 32-bit float",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.primary,
                )
            }
            Spacer(Modifier.height(8.dp))
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF07090E)),
            ) {
                val specOut = telemetry.spectrumOut
                val specIn = telemetry.spectrumIn
                val n = specOut.size
                if (n < 2) return@Canvas

                // Grid lines
                for (g in 1..3) {
                    val y = size.height * g / 4f
                    drawLine(
                        Color.White.copy(alpha = 0.06f),
                        Offset(0f, y),
                        Offset(size.width, y),
                        1f,
                    )
                }

                inPath.reset()
                outPath.reset()
                outFill.reset()
                for (i in 0 until n) {
                    val x = size.width * i / (n - 1).toFloat()
                    val yIn = size.height * (1f - specIn[i].coerceIn(0f, 1f) * 0.9f)
                    val yOut = size.height * (1f - specOut[i].coerceIn(0f, 1f) * 0.9f)
                    if (i == 0) {
                        inPath.moveTo(x, yIn)
                        outPath.moveTo(x, yOut)
                        outFill.moveTo(x, size.height)
                        outFill.lineTo(x, yOut)
                    } else {
                        inPath.lineTo(x, yIn)
                        outPath.lineTo(x, yOut)
                        outFill.lineTo(x, yOut)
                    }
                }
                outFill.lineTo(size.width, size.height)
                outFill.close()

                drawPath(
                    outFill,
                    Brush.verticalGradient(
                        listOf(
                            (if (isBypassed) TextSecondary else palette.primary).copy(alpha = 0.30f),
                            Color.Transparent,
                        )
                    ),
                )
                drawPath(inPath, Color.White.copy(alpha = 0.32f), style = Stroke(width = 1.4.dp.toPx()))
                drawPath(
                    outPath,
                    if (isBypassed) TextSecondary else palette.primary,
                    style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round),
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                MetricReadout(
                    label = "ПИК",
                    value = "%.1f dB".format(telemetry.mutablePeakDbMax),
                    color = if (telemetry.mutablePeakDbMax > -0.5f) ClipRed else TextPrimary,
                )
                MetricReadout(
                    label = "RMS L/R",
                    value = "%.0f / %.0f".format(telemetry.mutableRmsDbL, telemetry.mutableRmsDbR),
                    color = TextSecondary,
                )
                MetricReadout(
                    label = "КОРР.",
                    value = "%+.2f".format(telemetry.mutableCorrelation),
                    color = if (telemetry.mutableCorrelation >= 0f) SignalGreen else WarmAmber,
                )
                MetricReadout(
                    label = "ЛИМИТ GR",
                    value = "%.1f dB".format(telemetry.mutableGainReductionDb),
                    color = if (telemetry.mutableGainReductionDb < -0.5f) WarmAmber else TextMuted,
                )
            }
        }
    }
}

@Composable
private fun MetricReadout(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Text(value, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.Bold)
    }
}

/**
 * Interactive 10-band EQ card with frequency curve preview, preset chips, and vertical sliders.
 */
@Composable
fun StudioEqualizerCard(
    enabled: Boolean,
    presetId: String,
    gainsDb: List<Float>,
    onEnabledChange: (Boolean) -> Unit,
    onSelectPreset: (String) -> Unit,
    onBandChange: (Int, Float) -> Unit,
) {
    val palette = LocalCoverPalette.current
    LiquidGlassCard(
        shape = RoundedCornerShape(24.dp),
        borderAlpha = if (enabled) 0.30f else 0.12f,
        tint = if (enabled) palette.primary.copy(alpha = 0.08f) else Color(0xFF121620).copy(alpha = 0.56f),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "10-полосный эквалайзер",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (enabled) TextPrimary else TextSecondary,
                    )
                    Text(
                        "31 Гц — 16 кГц • ±12 дБ",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onEnabledChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF06070A),
                        checkedTrackColor = palette.primary,
                        uncheckedThumbColor = TextSecondary,
                        uncheckedTrackColor = GlassWhiteLow,
                        uncheckedBorderColor = GlassBorder,
                    ),
                    modifier = Modifier.testTag("eq_toggle_switch"),
                )
            }

            Spacer(Modifier.height(10.dp))

            // Curve preview Canvas
            EqCurvePreview(
                gainsDb = gainsDb,
                activeColor = if (enabled) palette.primary else TextMuted,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(74.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF07090E)),
            )

            Spacer(Modifier.height(10.dp))

            // Preset chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EqPresets.ALL.forEach { preset ->
                    val isSelected = presetId == preset.id
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isSelected && enabled) palette.primary.copy(alpha = 0.25f)
                                else Color.White.copy(alpha = 0.06f)
                            )
                            .border(
                                1.dp,
                                if (isSelected && enabled) palette.primary else Color.White.copy(alpha = 0.12f),
                                RoundedCornerShape(12.dp),
                            )
                            .clickable { onSelectPreset(preset.id) }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .testTag("eq_preset_${preset.id}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = preset.nameRu,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSelected && enabled) TextPrimary else TextSecondary,
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // 10 horizontal-row compact precision sliders (easy to drag accurately on phones!)
            gainsDb.forEachIndexed { idx, gain ->
                Row(
                    modifier = Modifier.fillMaxWidth().height(34.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = EqPresets.LABELS[idx],
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        modifier = Modifier.width(34.dp),
                    )
                    Slider(
                        value = gain,
                        onValueChange = { onBandChange(idx, it) },
                        valueRange = -12f..12f,
                        colors = SliderDefaults.colors(
                            thumbColor = if (enabled) Color.White else TextMuted,
                            activeTrackColor = if (enabled) palette.primary else TextMuted.copy(alpha = 0.4f),
                            inactiveTrackColor = Color.White.copy(alpha = 0.10f),
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "%+.1f".format(gain),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (enabled && kotlin.math.abs(gain) > 0.2f) palette.primary else TextMuted,
                        modifier = Modifier.width(42.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun EqCurvePreview(
    gainsDb: List<Float>,
    activeColor: Color,
    modifier: Modifier = Modifier,
) {
    val curve = remember { Path() }
    val fill = remember { Path() }
    Canvas(modifier = modifier) {
        val midY = size.height / 2f
        drawLine(Color.White.copy(alpha = 0.12f), Offset(0f, midY), Offset(size.width, midY), 1f)
        if (gainsDb.size < 2) return@Canvas

        val pts = gainsDb.mapIndexed { i, g ->
            val x = size.width * (i + 0.5f) / gainsDb.size
            val y = midY - (g.coerceIn(-12f, 12f) / 13f) * (size.height * 0.44f)
            Offset(x, y)
        }

        curve.reset()
        fill.reset()
        curve.moveTo(0f, pts.first().y)
        fill.moveTo(0f, midY)
        fill.lineTo(0f, pts.first().y)
        for (i in 0 until pts.lastIndex) {
            val p0 = pts[i]
            val p1 = pts[i + 1]
            val midX = (p0.x + p1.x) / 2f
            curve.cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
            fill.cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
        }
        curve.lineTo(size.width, pts.last().y)
        fill.lineTo(size.width, pts.last().y)
        fill.lineTo(size.width, midY)
        fill.close()

        drawPath(fill, activeColor.copy(alpha = 0.22f))
        drawPath(curve, activeColor, style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round))
        pts.forEach { pt ->
            drawCircle(Color.White, radius = 3.dp.toPx(), center = pt)
        }
    }
}

/**
 * Interactive MIT KEMAR 3D Soundstage Radar illustrating virtual speaker placement.
 */
@Composable
fun HrtfStageRadar(
    mode: HrtfMode,
    amount: Float,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCoverPalette.current
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(108.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF070A10)),
    ) {
        val cx = size.width / 2f
        val cy = size.height * 0.78f
        val maxR = minOf(size.width * 0.42f, size.height * 0.68f)

        // Concentric acoustic arcs
        for (ring in 1..3) {
            val r = maxR * ring / 3f
            drawArc(
                color = Color.White.copy(alpha = 0.08f),
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(cx - r, cy - r),
                size = androidx.compose.ui.geometry.Size(r * 2, r * 2),
                style = Stroke(width = 1.dp.toPx()),
            )
        }

        // Listener head
        drawCircle(Color.White.copy(alpha = 0.9f), radius = 6.dp.toPx(), center = Offset(cx, cy))
        drawCircle(palette.primary.copy(alpha = 0.28f), radius = 12.dp.toPx(), center = Offset(cx, cy))

        if (mode != HrtfMode.OFF) {
            val spreadDeg = when (mode) {
                HrtfMode.SPEAKERS -> 30.0
                HrtfMode.CINEMA -> 48.0
                HrtfMode.HALL -> 62.0
                HrtfMode.OFF -> 0.0
            }
            val dist = maxR * (0.52f + amount * 0.42f)
            val radL = Math.toRadians(-90.0 - spreadDeg)
            val radR = Math.toRadians(-90.0 + spreadDeg)
            val spL = Offset(cx + cos(radL).toFloat() * dist, cy + sin(radL).toFloat() * dist)
            val spR = Offset(cx + cos(radR).toFloat() * dist, cy + sin(radR).toFloat() * dist)

            // Virtual acoustic rays
            drawLine(palette.primary.copy(alpha = 0.4f), Offset(cx, cy), spL, 1.5.dp.toPx())
            drawLine(palette.primary.copy(alpha = 0.4f), Offset(cx, cy), spR, 1.5.dp.toPx())

            // Virtual speaker nodes
            drawCircle(palette.primary.copy(alpha = 0.25f), radius = 14.dp.toPx(), center = spL)
            drawCircle(palette.primary, radius = 6.dp.toPx(), center = spL)
            drawCircle(palette.primary.copy(alpha = 0.25f), radius = 14.dp.toPx(), center = spR)
            drawCircle(palette.primary, radius = 6.dp.toPx(), center = spR)
        }
    }
}
