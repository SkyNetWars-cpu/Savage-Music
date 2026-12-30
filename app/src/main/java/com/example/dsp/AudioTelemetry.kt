package com.example.dsp

import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

data class AudioTelemetrySnapshot(
    val spectrumOut: FloatArray = FloatArray(48),
    val spectrumIn: FloatArray = FloatArray(48),
    val waveformL: FloatArray = FloatArray(96),
    val waveformR: FloatArray = FloatArray(96),
    val rmsL: Float = 0f,
    val rmsR: Float = 0f,
    val peakL: Float = 0f,
    val peakR: Float = 0f,
    val correlation: Float = 0f,
    val gainReductionDb: Float = 0f,
    val sampleRateHz: Int = 44100,
    val isBypassed: Boolean = true,
    val timestampMs: Long = 0L,
) {
    val rmsDbL: Float get() = linearToDb(rmsL)
    val rmsDbR: Float get() = linearToDb(rmsR)
    val peakDbMax: Float get() = linearToDb(max(peakL, peakR))

    private fun linearToDb(v: Float): Float {
        return if (v <= 1e-5f) -60f else (20f * log10(v)).coerceIn(-60f, 3f)
    }
}

/**
 * Lock-free audio telemetry collector computing real-time 512-point Hann-windowed FFT,
 * stereo RMS/Peak, phase correlation, and limiter gain reduction for visualizers & Studio meters.
 */
object AudioTelemetryBus {
    private const val FFT_SIZE = 512
    const val SPECTRUM_BINS = 48
    const val WAVEFORM_POINTS = 96

    val latest = AtomicReference(AudioTelemetrySnapshot())

    private val hann = FloatArray(FFT_SIZE) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / (FFT_SIZE - 1)))).toFloat()
    }

    private val inBuf = FloatArray(FFT_SIZE)
    private val outBufL = FloatArray(FFT_SIZE)
    private val outBufR = FloatArray(FFT_SIZE)
    private var fillIdx = 0

    private val reOut = FloatArray(FFT_SIZE)
    private val imOut = FloatArray(FFT_SIZE)
    private val reIn = FloatArray(FFT_SIZE)
    private val imIn = FloatArray(FFT_SIZE)

    private val smoothSpecOut = FloatArray(SPECTRUM_BINS)
    private val smoothSpecIn = FloatArray(SPECTRUM_BINS)
    private var smoothRmsL = 0f
    private var smoothRmsR = 0f
    private var smoothPeakL = 0f
    private var smoothPeakR = 0f
    private var smoothCorr = 0f

    // Precompute log-spaced bin edges mapped onto 48 display bands
    private val bandStart = IntArray(SPECTRUM_BINS)
    private val bandEnd = IntArray(SPECTRUM_BINS)

    init {
        val half = FFT_SIZE / 2
        val minLog = ln(1.0)
        val maxLog = ln(half.toDouble())
        for (b in 0 until SPECTRUM_BINS) {
            val s = kotlin.math.exp(minLog + (maxLog - minLog) * b / SPECTRUM_BINS).toInt().coerceIn(1, half - 1)
            val e = kotlin.math.exp(minLog + (maxLog - minLog) * (b + 1) / SPECTRUM_BINS).toInt().coerceIn(s + 1, half)
            bandStart[b] = s
            bandEnd[b] = e
        }
    }

    fun pushSample(inMono: Float, outL: Float, outR: Float, sampleRateHz: Int, gainReductionDb: Float, isBypassed: Boolean) {
        inBuf[fillIdx] = inMono
        outBufL[fillIdx] = outL
        outBufR[fillIdx] = outR
        fillIdx++

        if (fillIdx >= FFT_SIZE) {
            fillIdx = 0
            computeAndPublish(sampleRateHz, gainReductionDb, isBypassed)
        }
    }

    fun publishSilence() {
        for (i in 0 until SPECTRUM_BINS) {
            smoothSpecOut[i] *= 0.85f
            smoothSpecIn[i] *= 0.85f
        }
        smoothRmsL *= 0.8f
        smoothRmsR *= 0.8f
        smoothPeakL *= 0.8f
        smoothPeakR *= 0.8f
        latest.set(
            AudioTelemetrySnapshot(
                spectrumOut = smoothSpecOut.copyOf(),
                spectrumIn = smoothSpecIn.copyOf(),
                waveformL = FloatArray(WAVEFORM_POINTS),
                waveformR = FloatArray(WAVEFORM_POINTS),
                rmsL = smoothRmsL,
                rmsR = smoothRmsR,
                peakL = smoothPeakL,
                peakR = smoothPeakR,
                correlation = smoothCorr * 0.9f,
                gainReductionDb = 0f,
                timestampMs = System.currentTimeMillis(),
            )
        )
    }

    private fun computeAndPublish(sampleRateHz: Int, gainReductionDb: Float, isBypassed: Boolean) {
        var sumSqL = 0.0
        var sumSqR = 0.0
        var sumLR = 0.0
        var pL = 0f
        var pR = 0f

        for (i in 0 until FFT_SIZE) {
            val l = outBufL[i]
            val r = outBufR[i]
            val w = hann[i]
            sumSqL += l * l
            sumSqR += r * r
            sumLR += l * r
            val al = kotlin.math.abs(l)
            val ar = kotlin.math.abs(r)
            if (al > pL) pL = al
            if (ar > pR) pR = ar

            reOut[i] = 0.5f * (l + r) * w
            imOut[i] = 0f
            reIn[i] = inBuf[i] * w
            imIn[i] = 0f
        }

        fftInPlace(reOut, imOut)
        fftInPlace(reIn, imIn)

        val norm = 2.0f / FFT_SIZE
        for (b in 0 until SPECTRUM_BINS) {
            var maxOut = 0f
            var maxIn = 0f
            for (k in bandStart[b] until bandEnd[b]) {
                val magOut = sqrt(reOut[k] * reOut[k] + imOut[k] * imOut[k]) * norm
                val magIn = sqrt(reIn[k] * reIn[k] + imIn[k] * imIn[k]) * norm
                if (magOut > maxOut) maxOut = magOut
                if (magIn > maxIn) maxIn = magIn
            }
            // Convert magnitude to visually pleasant perceptual dB 0..1 scale
            val dbOut = ((20f * log10(maxOut.coerceAtLeast(1e-5f)) + 54f) / 54f).coerceIn(0f, 1f)
            val dbIn = ((20f * log10(maxIn.coerceAtLeast(1e-5f)) + 54f) / 54f).coerceIn(0f, 1f)
            smoothSpecOut[b] = if (dbOut > smoothSpecOut[b]) {
                smoothSpecOut[b] * 0.35f + dbOut * 0.65f
            } else {
                smoothSpecOut[b] * 0.78f + dbOut * 0.22f
            }
            smoothSpecIn[b] = if (dbIn > smoothSpecIn[b]) {
                smoothSpecIn[b] * 0.35f + dbIn * 0.65f
            } else {
                smoothSpecIn[b] * 0.78f + dbIn * 0.22f
            }
        }

        val rmsLNow = sqrt(sumSqL / FFT_SIZE).toFloat()
        val rmsRNow = sqrt(sumSqR / FFT_SIZE).toFloat()
        val denom = sqrt(sumSqL * sumSqR)
        val corrNow = if (denom > 1e-8) (sumLR / denom).toFloat().coerceIn(-1f, 1f) else 0f

        smoothRmsL = smoothRmsL * 0.45f + rmsLNow * 0.55f
        smoothRmsR = smoothRmsR * 0.45f + rmsRNow * 0.55f
        smoothPeakL = max(pL, smoothPeakL * 0.88f)
        smoothPeakR = max(pR, smoothPeakR * 0.88f)
        smoothCorr = smoothCorr * 0.6f + corrNow * 0.4f

        val waveL = FloatArray(WAVEFORM_POINTS)
        val waveR = FloatArray(WAVEFORM_POINTS)
        val stride = FFT_SIZE / WAVEFORM_POINTS
        for (i in 0 until WAVEFORM_POINTS) {
            val idx = (i * stride).coerceAtMost(FFT_SIZE - 1)
            waveL[i] = outBufL[idx].coerceIn(-1f, 1f)
            waveR[i] = outBufR[idx].coerceIn(-1f, 1f)
        }

        latest.set(
            AudioTelemetrySnapshot(
                spectrumOut = smoothSpecOut.copyOf(),
                spectrumIn = smoothSpecIn.copyOf(),
                waveformL = waveL,
                waveformR = waveR,
                rmsL = smoothRmsL,
                rmsR = smoothRmsR,
                peakL = smoothPeakL,
                peakR = smoothPeakR,
                correlation = smoothCorr,
                gainReductionDb = gainReductionDb,
                sampleRateHz = sampleRateHz,
                isBypassed = isBypassed,
                timestampMs = System.currentTimeMillis(),
            )
        )
    }

    private fun fftInPlace(real: FloatArray, imag: FloatArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wlenR = cos(ang).toFloat()
            val wlenI = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var wR = 1f
                var wI = 0f
                val half = len shr 1
                for (k in 0 until half) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val vR = real[i + k + half] * wR - imag[i + k + half] * wI
                    val vI = real[i + k + half] * wI + imag[i + k + half] * wR
                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[i + k + half] = uR - vR
                    imag[i + k + half] = uI - vI
                    val nwR = wR * wlenR - wI * wlenI
                    wI = wR * wlenI + wI * wlenR
                    wR = nwR
                }
                i += len
            }
            len = len shl 1
        }
    }
}
