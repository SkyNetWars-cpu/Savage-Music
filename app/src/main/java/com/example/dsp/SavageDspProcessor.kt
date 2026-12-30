package com.example.dsp

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.example.data.model.AutoEqDatabase
import com.example.data.model.DspSettings
import com.example.data.model.EqPresets
import com.example.data.model.HrtfMode
import com.example.data.model.ReplayGainMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Custom Media3 AudioProcessor executing the entire Savage Music audiophile DSP chain
 * strictly in 32-bit float.
 *
 * CRITICAL GUARANTEE: When [DspSettings.hasActiveProcessing] is false (or masterBypass is true),
 * incoming PCM bytes are copied to the output buffer bit-for-bit untouched (zero coloration).
 */
@OptIn(UnstableApi::class)
class SavageDspProcessor : BaseAudioProcessor() {

    private val settingsRef = AtomicReference(DspSettings())
    @Volatile
    private var currentTrackReplayGainDb: Float = 0f

    private var cachedSettings: DspSettings? = null
    private var sampleRate = 44100
    private var channels = 2

    // 10-band Graphic EQ + 10-band AutoEq biquads
    private val eqFilters = Array(10) { BiquadFilter() }
    private val autoEqFilters = Array(10) { BiquadFilter() }

    // Core 4 filters
    private val exciterHp = BiquadFilter()
    private val virtualBassLp = BiquadFilter()
    private val virtualBassHp = BiquadFilter()
    private val virtualBassShelf = BiquadFilter()
    private val crossfeedLp = BiquadFilter()
    private val loudnessLow = BiquadFilter()
    private val loudnessHigh = BiquadFilter()

    // Crossfeed delay line (~0.25 ms binaural speaker distance)
    private var cfDelayL = FloatArray(64)
    private var cfDelayR = FloatArray(64)
    private var cfPos = 0
    private var cfDelaySamples = 11

    // 3D HRTF (MIT KEMAR inspired)
    private val hrtf = HrtfKemarProcessor()
    private val hrtfOut = FloatArray(2)

    // De-esser split band (6.2 kHz sibilance detector)
    private val deEssBp = BiquadFilter()
    private var deEssEnv = 0f

    // Transient / Attack shaper envelopes
    private var fastEnv = 0f
    private var slowEnv = 0f

    // Night mode RMS compressor envelope
    private var compEnv = 0f

    // Brickwall soft limiter state
    private var limiterGain = 1f
    private var lastGainReductionDb = 0f

    // Preamp & output smoothing
    private var smoothPreamp = 1f
    private var cachedPreampDb = 0f
    private var cachedMakeupDb = 0f

    fun updateSettings(settings: DspSettings) {
        settingsRef.set(settings)
    }

    fun updateTrackReplayGain(trackGainDb: Float) {
        currentTrackReplayGainDb = trackGainDb.coerceIn(-18f, 18f)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        hrtf.setSampleRate(sampleRate)
        cfDelaySamples = (0.00025f * sampleRate).toInt().coerceIn(4, 56)
        cfDelayL = FloatArray(cfDelaySamples + 8)
        cfDelayR = FloatArray(cfDelaySamples + 8)
        cfPos = 0
        rebuildFilters(settingsRef.get())
        // Output stays PCM_FLOAT for maximum headroom & precision (or matches input if mono/16bit)
        return AudioProcessor.AudioFormat(
            sampleRate,
            channels,
            inputAudioFormat.encoding,
        )
    }

    override fun onFlush() {
        eqFilters.forEach { it.reset() }
        autoEqFilters.forEach { it.reset() }
        exciterHp.reset()
        virtualBassLp.reset()
        virtualBassHp.reset()
        virtualBassShelf.reset()
        crossfeedLp.reset()
        loudnessLow.reset()
        loudnessHigh.reset()
        deEssBp.reset()
        hrtf.reset()
        cfDelayL.fill(0f)
        cfDelayR.fill(0f)
        cfPos = 0
        deEssEnv = 0f
        fastEnv = 0f
        slowEnv = 0f
        compEnv = 0f
        limiterGain = 1f
        lastGainReductionDb = 0f
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val settings = settingsRef.get()
        if (settings !== cachedSettings) {
            rebuildFilters(settings)
            cachedSettings = settings
        }

        val isBypassed = !settings.hasActiveProcessing()
        val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val bytesPerSample = if (isFloat) 4 else 2
        val frameSize = bytesPerSample * channels
        val frameCount = remaining / frameSize
        if (frameCount <= 0) return

        val outBuf = replaceOutputBuffer(frameCount * frameSize).order(ByteOrder.nativeOrder())

        if (isBypassed) {
            // BIT-EXACT PASSTHROUGH: zero DSP, zero rounding, exact copy!
            val startPos = inputBuffer.position()
            val duplicate = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
            outBuf.put(inputBuffer)
            outBuf.flip()

            // Read-only telemetry tap so all 6 visualizers still animate smoothly
            var pos = startPos
            for (f in 0 until frameCount) {
                val l: Float
                val r: Float
                if (isFloat) {
                    l = duplicate.getFloat(pos)
                    r = if (channels >= 2) duplicate.getFloat(pos + 4) else l
                } else {
                    l = duplicate.getShort(pos) / 32768f
                    r = if (channels >= 2) duplicate.getShort(pos + 2) / 32768f else l
                }
                AudioTelemetryBus.pushSample(0.5f * (l + r), l, r, sampleRate, 0f, true)
                pos += frameSize
            }
            return
        }

        // Active float DSP chain
        val framePair = FloatArray(2)
        for (f in 0 until frameCount) {
            val rawL: Float
            val rawR: Float
            if (isFloat) {
                rawL = inputBuffer.getFloat()
                rawR = if (channels >= 2) inputBuffer.getFloat() else rawL
                for (c in 2 until channels) inputBuffer.getFloat()
            } else {
                rawL = inputBuffer.getShort() / 32768f
                rawR = if (channels >= 2) inputBuffer.getShort() / 32768f else rawL
                for (c in 2 until channels) inputBuffer.getShort()
            }

            processStereoFloat(rawL, rawR, settings, framePair)
            val outL = framePair[0]
            val outR = framePair[1]

            AudioTelemetryBus.pushSample(
                inMono = 0.5f * (rawL + rawR),
                outL = outL,
                outR = outR,
                sampleRateHz = sampleRate,
                gainReductionDb = lastGainReductionDb,
                isBypassed = false,
            )

            if (isFloat) {
                outBuf.putFloat(outL.coerceIn(-1f, 1f))
                if (channels >= 2) outBuf.putFloat(outR.coerceIn(-1f, 1f))
                for (c in 2 until channels) outBuf.putFloat(0.5f * (outL + outR))
            } else {
                outBuf.putShort((outL.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                if (channels >= 2) outBuf.putShort((outR.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                for (c in 2 until channels) outBuf.putShort((0.5f * (outL + outR).coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            }
        }
        outBuf.flip()
    }

    /**
     * Exposed public helper for JVM unit testing of the DSP pipeline directly on float buffers.
     */
    fun processStereoBufferForTest(left: FloatArray, right: FloatArray, settings: DspSettings, sr: Int = 44100) {
        sampleRate = sr
        channels = 2
        hrtf.setSampleRate(sr)
        rebuildFilters(settings)
        val out = FloatArray(2)
        if (!settings.hasActiveProcessing()) return
        for (i in left.indices) {
            processStereoFloat(left[i], right[i], settings, out)
            left[i] = out[0]
            right[i] = out[1]
        }
    }

    private fun processStereoFloat(inL: Float, inR: Float, s: DspSettings, outPair: FloatArray) {
        var l = inL
        var r = inR

        // 1. Preamp (AutoEq headroom + ReplayGain)
        val targetPreamp = dbToLin(cachedPreampDb)
        smoothPreamp += (targetPreamp - smoothPreamp) * 0.002f
        l *= smoothPreamp
        r *= smoothPreamp

        // 2. AutoEq headphone correction (10 bands)
        if (s.autoEqEnabled && s.autoEqProfileId != "none" && s.autoEqAmount > 0.001f) {
            for (i in 0 until 10) {
                l = autoEqFilters[i].processLeft(l)
                r = autoEqFilters[i].processRight(r)
            }
        }

        // 3. 10-band Graphic EQ
        if (s.eqEnabled) {
            for (i in 0 until 10) {
                l = eqFilters[i].processLeft(l)
                r = eqFilters[i].processRight(r)
            }
        }

        // 4. Virtual Bass (psychoacoustic sub-harmonics + warm low-shelf)
        if (s.virtualBassEnabled && s.virtualBassAmount > 0.001f) {
            val vb = s.virtualBassAmount
            val subL = virtualBassLp.processLeft(l)
            val subR = virtualBassLp.processRight(r)
            // Full-wave + asymmetric harmonic synthesis creates 2nd & 3rd bass harmonics audible on small earbuds
            val harmL = virtualBassHp.processLeft(tanh((subL * 2.4f + subL * abs(subL) * 1.4f).toDouble()).toFloat())
            val harmR = virtualBassHp.processRight(tanh((subR * 2.4f + subR * abs(subR) * 1.4f).toDouble()).toFloat())
            l = virtualBassShelf.processLeft(l) + harmL * (0.28f * vb)
            r = virtualBassShelf.processRight(r) + harmR * (0.28f * vb)
        }

        // 5. Harmonic Exciter (air & presence harmonic generation above 2.8 kHz)
        if (s.exciterEnabled && s.exciterAmount > 0.001f) {
            val ex = s.exciterAmount
            val hiL = exciterHp.processLeft(l)
            val hiR = exciterHp.processRight(r)
            val drive = 1.5f + ex * 3.8f
            val satL = tanh((hiL * drive).toDouble()).toFloat() + 0.18f * (hiL * hiL) * (if (hiL >= 0f) 1f else -1f)
            val satR = tanh((hiR * drive).toDouble()).toFloat() + 0.18f * (hiR * hiR) * (if (hiR >= 0f) 1f else -1f)
            l += satL * (0.22f * ex)
            r += satR * (0.22f * ex)
        }

        // 6. Loudness / Тонкомпенсация (ISO 226 equal-loudness contour)
        if (s.loudnessEnabled && s.loudnessAmount > 0.001f) {
            l = loudnessHigh.processLeft(loudnessLow.processLeft(l))
            r = loudnessHigh.processRight(loudnessLow.processRight(r))
        }

        // 7. Crossfeed (Bauer/Jan Meier binaural speaker simulation)
        if (s.crossfeedEnabled && s.crossfeedAmount > 0.001f) {
            val cf = s.crossfeedAmount
            cfDelayL[cfPos] = l
            cfDelayR[cfPos] = r
            val rIdx = (cfPos - cfDelaySamples + cfDelayL.size) % cfDelayL.size
            val feedFromR = crossfeedLp.processRight(cfDelayR[rIdx])
            val feedFromL = crossfeedLp.processLeft(cfDelayL[rIdx])
            val bleed = 0.36f * cf
            val norm = 1f / (1f + bleed * 0.5f)
            l = (l + feedFromR * bleed) * norm
            r = (r + feedFromL * bleed) * norm
            cfPos = (cfPos + 1) % cfDelayL.size
        }

        // 8. 3D Sound HRTF (MIT KEMAR modes: Speakers, Cinema, Hall)
        if (s.hrtfEnabled && s.hrtfMode != HrtfMode.OFF && s.hrtfAmount > 0.001f) {
            hrtf.processFrame(l, r, s.hrtfMode, s.hrtfAmount, hrtfOut)
            l = hrtfOut[0]
            r = hrtfOut[1]
        }

        // 9. Tube Warmth (triode asymmetric even-order saturation)
        if (s.tubeWarmthEnabled && s.tubeWarmthAmount > 0.001f) {
            val tw = s.tubeWarmthAmount
            val drive = 1.0f + tw * 1.9f
            val wetL = (tanh((l * drive + 0.08f * tw).toDouble()) - tanh((0.08f * tw).toDouble())).toFloat() / (0.88f + 0.12f * drive)
            val wetR = (tanh((r * drive + 0.08f * tw).toDouble()) - tanh((0.08f * tw).toDouble())).toFloat() / (0.88f + 0.12f * drive)
            l = l * (1f - tw * 0.72f) + wetL * (tw * 0.72f)
            r = r * (1f - tw * 0.72f) + wetR * (tw * 0.72f)
        }

        // 10. Attack / Transient Shaper
        if (s.attackEnabled && s.attackAmount > 0.001f) {
            val monoAbs = max(abs(l), abs(r))
            fastEnv += (monoAbs - fastEnv) * (if (monoAbs > fastEnv) 0.08f else 0.005f)
            slowEnv += (monoAbs - slowEnv) * (if (monoAbs > slowEnv) 0.006f else 0.0015f)
            val diff = (fastEnv - slowEnv).coerceIn(0f, 0.5f)
            val gain = 1f + diff * (s.attackAmount * 3.2f)
            l *= gain
            r *= gain
        }

        // 11. De-Esser (split-band 6.2 kHz dynamic sibilance tamer)
        if (s.deEsserEnabled && s.deEsserAmount > 0.001f) {
            val sibL = deEssBp.processLeft(l)
            val sibR = deEssBp.processRight(r)
            val sibLevel = max(abs(sibL), abs(sibR))
            deEssEnv += (sibLevel - deEssEnv) * (if (sibLevel > deEssEnv) 0.06f else 0.004f)
            val thresh = 0.08f - s.deEsserAmount * 0.045f
            if (deEssEnv > thresh) {
                val excess = ((deEssEnv - thresh) / (deEssEnv + 1e-4f)) * s.deEsserAmount * 0.85f
                l -= sibL * excess
                r -= sibR * excess
            }
        }

        // 12. Night Mode (gentle dynamic range compressor)
        if (s.nightModeEnabled && s.nightModeAmount > 0.001f) {
            val nm = s.nightModeAmount
            val level = max(abs(l), abs(r))
            compEnv += (level - compEnv) * (if (level > compEnv) 0.01f else 0.0008f)
            val thresh = 0.22f - nm * 0.08f
            val ratio = 1f + nm * 4.5f
            val targetGain = if (compEnv > thresh) {
                (thresh + (compEnv - thresh) / ratio) / (compEnv + 1e-5f)
            } else {
                1f
            }
            val makeup = 1f + nm * 0.65f
            l *= targetGain * makeup
            r *= targetGain * makeup
        }

        // 13. Stereo Width (Mid / Side matrix)
        if (s.stereoWidthEnabled && s.stereoWidthAmount > 0.001f) {
            val width = 1f + s.stereoWidthAmount * 0.85f
            val mid = 0.5f * (l + r)
            val side = 0.5f * (l - r) * width
            l = mid + side
            r = mid - side
        }

        // 14. Balance (constant-power pan law)
        if (s.balanceEnabled && abs(s.balanceValue) > 0.005f) {
            val pan = s.balanceValue.coerceIn(-1f, 1f)
            val angle = (pan + 1f) * (PI / 4.0)
            val gainL = (cos(angle) * 1.41421356).toFloat()
            val gainR = (sin(angle) * 1.41421356).toFloat()
            l *= gainL
            r *= gainR
        }

        // 15. Loudness+ Maximizer & Brickwall Limiter (no clipping above -0.3 dBFS)
        if (s.limiterEnabled) {
            val makeup = dbToLin(cachedMakeupDb)
            l *= makeup
            r *= makeup
            val peak = max(abs(l), abs(r))
            val ceiling = 0.966f // -0.3 dBFS true-safe ceiling
            val desiredGain = if (peak > ceiling) ceiling / (peak + 1e-6f) else 1f
            limiterGain = if (desiredGain < limiterGain) {
                desiredGain
            } else {
                limiterGain + (desiredGain - limiterGain) * 0.003f
            }
            l *= limiterGain
            r *= limiterGain
            // Soft safety clamp for inter-sample peaks
            l = softLimit(l, ceiling)
            r = softLimit(r, ceiling)
            lastGainReductionDb = if (limiterGain < 0.999f) {
                (20f * log10(limiterGain)).coerceIn(-24f, 0f)
            } else {
                0f
            }
        } else {
            limiterGain = 1f
            lastGainReductionDb = 0f
            l = l.coerceIn(-1f, 1f)
            r = r.coerceIn(-1f, 1f)
        }

        outPair[0] = if (l.isFinite()) l else 0f
        outPair[1] = if (r.isFinite()) r else 0f
    }

    private fun softLimit(x: Float, ceiling: Float): Float {
        val ax = abs(x)
        if (ax <= ceiling * 0.92f) return x
        val sign = if (x >= 0f) 1f else -1f
        val excess = (ax - ceiling * 0.92f) / (ceiling * 0.08f)
        return sign * (ceiling * 0.92f + ceiling * 0.08f * tanh(excess.toDouble()).toFloat())
    }

    private fun rebuildFilters(s: DspSettings) {
        val srd = sampleRate.toDouble()
        val freqs = EqPresets.FREQUENCIES_HZ

        // 10-band graphic EQ
        for (i in 0 until 10) {
            val g = if (s.eqEnabled) s.eqGainsDb.getOrElse(i) { 0f }.toDouble() else 0.0
            eqFilters[i].setPeaking(srd, freqs[i].toDouble(), 1.41, g)
        }

        // AutoEq curve
        val profile = AutoEqDatabase.findById(s.autoEqProfileId)
        val autoScale = if (s.autoEqEnabled && profile.id != "none") s.autoEqAmount.toDouble() else 0.0
        for (i in 0 until 10) {
            autoEqFilters[i].setPeaking(srd, freqs[i].toDouble(), 1.35, profile.gainsDb[i] * autoScale)
        }

        // Preamp headroom calculation
        var preampDb = 0f
        if (s.autoEqEnabled && profile.id != "none") {
            preampDb += profile.preampDb * s.autoEqAmount
        }
        if (s.replayGainMode != ReplayGainMode.OFF) {
            preampDb += currentTrackReplayGainDb + s.replayGainPreampDb
        }
        // Subtle safety headroom if heavy EQ boost active
        if (s.eqEnabled) {
            val maxBoost = s.eqGainsDb.maxOrNull() ?: 0f
            if (maxBoost > 2f && !s.limiterEnabled) {
                preampDb -= (maxBoost - 2f) * 0.6f
            }
        }
        cachedPreampDb = preampDb.coerceIn(-15f, 12f)
        cachedMakeupDb = if (s.limiterEnabled) s.loudnessPlusAmount * 9.0f else 0f

        // Core 4 filters
        exciterHp.setHighPass(srd, 2800.0, 0.707)
        virtualBassLp.setLowPass(srd, 115.0, 0.75)
        virtualBassHp.setHighPass(srd, 95.0, 0.75)
        virtualBassShelf.setLowShelf(srd, 92.0, 0.85, (s.virtualBassAmount * 5.2).coerceIn(0.0, 6.0))
        crossfeedLp.setLowPass(srd, 700.0, 0.707)
        loudnessLow.setLowShelf(srd, 110.0, 0.8, (s.loudnessAmount * 5.5).coerceIn(0.0, 6.0))
        loudnessHigh.setHighShelf(srd, 8500.0, 0.8, (s.loudnessAmount * 3.8).coerceIn(0.0, 4.5))
        deEssBp.setBandPass(srd, 6200.0, 1.8)
    }

    private fun dbToLin(db: Float): Float = 10.0.pow((db / 20f).toDouble()).toFloat()
}
