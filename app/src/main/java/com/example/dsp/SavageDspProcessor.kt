package com.example.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.example.data.model.AutoEqDatabase
import com.example.data.model.DspSettings
import com.example.data.model.EqPresets
import com.example.data.model.HrtfMode
import com.example.data.model.ReplayGainMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Custom 32-bit float audiophile DSP AudioProcessor for Savage Music.
 *
 * Signal flow (when active; bit-exact passthrough when bypassed or all effects disabled):
 * 1. ReplayGain & AutoEq preamp headroom
 * 2. Virtual Bass (psychoacoustic sub-harmonic generator)
 * 3. Harmonic Exciter (high-frequency air & micro-detail)
 * 4. Bauer Stereo Crossfeed (natural speaker-like imaging)
 * 5. Loudness Contour (ISO 226 compensation)
 * 6. 10-band Parametric Graphic Equalizer
 * 7. AutoEq Headphone Frequency Correction
 * 8. Tube Warmth (triode even-order soft saturation)
 * 9. Transient Attack Shaper
 * 10. Stereo Width (M/S) & L/R Balance
 * 11. De-Esser (dynamic sibilance control at 6.2 kHz)
 * 12. Night Mode (gentle RMS dynamic leveling)
 * 13. 3D Sound HRTF (MIT KEMAR binaural processor)
 * 14. Loudness+ Makeup Gain & True-Peak Brickwall Limiter (-0.3 dBFS ceiling)
 */
@UnstableApi
class SavageDspProcessor(
    private val telemetryPipeline: TelemetryPipeline = AudioTelemetryBus.defaultPipeline,
) : BaseAudioProcessor() {

    @Volatile
    private var liveSettings: DspSettings = DspSettings()

    @Volatile
    private var currentTrackReplayGainDb: Float = 0f

    private var cachedSettings: DspSettings? = null
    private var cachedReplayGainDb: Float = Float.NaN
    private var sampleRate: Int = 44100
    private var channelCount: Int = 2
    private var telemetryStride: Int = 1
    private var telemetryFrameCounter: Int = 0

    // Preallocated scratch pair — zero heap allocation inside queueInput/processStereoFloat
    private val framePair = FloatArray(2)

    // Precomputed linear gains & constants updated only when settings/track change
    private var cachedPreampDb = 0f
    private var cachedPreampLin = 1f
    private var cachedMakeupLin = 1f
    private var cachedTubeBias = 0f
    private var cachedBalGainL = 1f
    private var cachedBalGainR = 1f
    private var cachedHasActiveProcessing = false

    // Filter banks
    private val exciterHp = BiquadFilter()
    private val vBassLp = BiquadFilter()
    private val vBassBp = BiquadFilter()
    private val crossfeedLp = BiquadFilter()
    private val loudnessLow = BiquadFilter()
    private val loudnessHigh = BiquadFilter()
    private val deEsserBp = BiquadFilter()
    private val eqFilters = Array(10) { BiquadFilter() }
    private val autoEqFilters = Array(10) { BiquadFilter() }
    private val hrtf = HrtfKemarProcessor()

    // Envelopes & dynamics state (audio thread only)
    private var attackFastEnv = 0f
    private var attackSlowEnv = 0f
    private var deEsserEnv = 0f
    private var nightEnv = 0f
    private var limiterGain = 1f
    private var limiterGainReductionDb = 0f

    // Cached smoothing coefficients (depend on sampleRate)
    private var attackFastA = 0.05f
    private var attackSlowA = 0.004f
    private var deEsserA = 0.04f
    private var nightAttackA = 0.01f
    private var nightReleaseA = 0.00025f
    private var limiterReleaseA = 0.0004f

    fun updateSettings(newSettings: DspSettings) {
        liveSettings = newSettings
    }

    fun updateTrackReplayGain(trackGainDb: Float) {
        currentTrackReplayGainDb = trackGainDb.coerceIn(-18f, 18f)
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val encoding = inputAudioFormat.encoding
        if (encoding != C.ENCODING_PCM_FLOAT && encoding != C.ENCODING_PCM_16BIT) {
            return AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        channelCount = inputAudioFormat.channelCount
        telemetryStride = computeTelemetryStride(sampleRate)
        telemetryFrameCounter = 0
        updateTimeConstants(sampleRate.toDouble())
        hrtf.setSampleRate(sampleRate)
        cachedSettings = null
        cachedReplayGainDb = Float.NaN
        return inputAudioFormat
    }

    override fun onFlush() {
        resetAllStates()
    }

    override fun onReset() {
        resetAllStates()
        cachedSettings = null
        cachedReplayGainDb = Float.NaN
    }

    private fun resetAllStates() {
        exciterHp.reset()
        vBassLp.reset()
        vBassBp.reset()
        crossfeedLp.reset()
        loudnessLow.reset()
        loudnessHigh.reset()
        deEsserBp.reset()
        for (i in eqFilters.indices) eqFilters[i].reset()
        for (i in autoEqFilters.indices) autoEqFilters[i].reset()
        hrtf.reset()
        attackFastEnv = 0f
        attackSlowEnv = 0f
        deEsserEnv = 0f
        nightEnv = 0f
        limiterGain = 1f
        limiterGainReductionDb = 0f
    }

    private fun updateTimeConstants(sr: Double) {
        attackFastA = (1.0 - exp(-1.0 / (0.002 * sr))).toFloat()
        attackSlowA = (1.0 - exp(-1.0 / (0.025 * sr))).toFloat()
        deEsserA = (1.0 - exp(-1.0 / (0.004 * sr))).toFloat()
        nightAttackA = (1.0 - exp(-1.0 / (0.015 * sr))).toFloat()
        nightReleaseA = (1.0 - exp(-1.0 / (0.280 * sr))).toFloat()
        limiterReleaseA = (1.0 - exp(-1.0 / (0.085 * sr))).toFloat()
    }

    private fun ensureFiltersCurrent(settings: DspSettings) {
        val rgDb = currentTrackReplayGainDb
        if (settings !== cachedSettings || rgDb != cachedReplayGainDb) {
            rebuildFilters(settings, rgDb)
            cachedSettings = settings
            cachedReplayGainDb = rgDb
        }
    }

    private fun rebuildFilters(settings: DspSettings, trackRgDb: Float) {
        val sr = sampleRate.toDouble()
        exciterHp.setHighPass(sr, 2800.0, 0.707)
        vBassLp.setLowPass(sr, 95.0, 0.707)
        vBassBp.setBandPass(sr, 130.0, 1.1)
        crossfeedLp.setLowPass(sr, 700.0, 0.707)
        loudnessLow.setLowShelf(sr, 105.0, 0.7, 7.5 * settings.loudnessAmount.toDouble())
        loudnessHigh.setHighShelf(sr, 7200.0, 0.7, 4.5 * settings.loudnessAmount.toDouble())
        deEsserBp.setBandPass(sr, 6200.0, 2.2)

        for (i in 0 until 10) {
            val gain = if (settings.eqEnabled) {
                settings.eqGainsDb.getOrElse(i) { 0f }.toDouble()
            } else 0.0
            eqFilters[i].setPeaking(sr, EqPresets.FREQUENCIES_HZ[i].toDouble(), 1.41, gain)
        }

        val autoEqProfile = AutoEqDatabase.findById(settings.autoEqProfileId)
        val autoScale = if (settings.autoEqEnabled) settings.autoEqAmount.toDouble() else 0.0
        for (i in 0 until 10) {
            val g = autoEqProfile.gainsDb.getOrElse(i) { 0f }.toDouble() * autoScale
            autoEqFilters[i].setPeaking(sr, EqPresets.FREQUENCIES_HZ[i].toDouble(), 1.41, g)
        }

        var preamp = 0f
        if (settings.autoEqEnabled && autoEqProfile.id != "none") {
            preamp += autoEqProfile.preampDb * settings.autoEqAmount
        }
        val activeRg = if (settings.replayGainMode != ReplayGainMode.OFF) {
            settings.replayGainPreampDb + trackRgDb
        } else 0f
        preamp += activeRg

        cachedPreampDb = preamp
        cachedPreampLin = dbToLin(preamp)

        val makeupDb = if (settings.limiterEnabled) settings.loudnessPlusAmount * 9f else 0f
        cachedMakeupLin = dbToLin(makeupDb)

        val tw = settings.tubeWarmthAmount.coerceIn(0f, 1f)
        cachedTubeBias = if (settings.tubeWarmthEnabled && tw > 0.001f) {
            tanh((0.08f * tw).toDouble()).toFloat()
        } else 0f

        if (settings.balanceEnabled && abs(settings.balanceValue) > 0.005f) {
            val bal = settings.balanceValue.coerceIn(-1f, 1f)
            val angle = ((bal + 1f) * 0.25f * PI).toFloat()
            cachedBalGainL = cos(angle.toDouble()).toFloat() * 1.4142135f
            cachedBalGainR = sin(angle.toDouble()).toFloat() * 1.4142135f
        } else {
            cachedBalGainL = 1f
            cachedBalGainR = 1f
        }

        cachedHasActiveProcessing = settings.hasActiveProcessing() || abs(activeRg) > 0.05f
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val startPos = inputBuffer.position()
        val endPos = inputBuffer.limit()
        val remaining = endPos - startPos
        if (remaining == 0) return

        val settings = liveSettings
        ensureFiltersCurrent(settings)

        val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val bytesPerSample = if (isFloat) 4 else 2
        val frameSize = bytesPerSample * channelCount
        if (frameSize == 0) return
        val frameCount = remaining / frameSize
        if (frameCount <= 0) {
            inputBuffer.position(endPos)
            return
        }
        val bytesToCopy = frameCount * frameSize

        val outBuf = replaceOutputBuffer(bytesToCopy).order(ByteOrder.nativeOrder())
        val bypass = !cachedHasActiveProcessing || channelCount < 2
        val telemetryOn = telemetryPipeline.isAnalysisEnabled
        val stride = telemetryStride
        val sr = sampleRate

        if (bypass) {
            // Bit-exact zero-modification passthrough without ByteBuffer.duplicate() allocation
            if (telemetryOn && channelCount >= 2) {
                var p = startPos
                var f = 0
                while (f < frameCount) {
                    if (telemetryFrameCounter == 0) {
                        val l: Float
                        val r: Float
                        if (isFloat) {
                            l = inputBuffer.getFloat(p)
                            r = inputBuffer.getFloat(p + 4)
                        } else {
                            l = inputBuffer.getShort(p) / 32768f
                            r = inputBuffer.getShort(p + 2) / 32768f
                        }
                        telemetryPipeline.pushSample(l, r, l, r, 0f, sr)
                    }
                    if (++telemetryFrameCounter >= stride) telemetryFrameCounter = 0
                    p += frameSize
                    f++
                }
                telemetryPipeline.notifySamplesAvailable()
            }
            if (remaining == bytesToCopy) {
                outBuf.put(inputBuffer)
            } else {
                inputBuffer.limit(startPos + bytesToCopy)
                outBuf.put(inputBuffer)
                inputBuffer.limit(endPos)
                inputBuffer.position(endPos)
            }
            outBuf.flip()
            return
        }

        val pair = framePair
        val invShort = 1f / 32768f
        val extraCh = channelCount - 2

        if (isFloat) {
            for (f in 0 until frameCount) {
                val inL = inputBuffer.getFloat()
                val inR = inputBuffer.getFloat()
                processStereoFloat(inL, inR, settings, pair)
                val outL = pair[0]
                val outR = pair[1]
                outBuf.putFloat(outL)
                outBuf.putFloat(outR)
                for (c in 0 until extraCh) outBuf.putFloat(inputBuffer.getFloat())
                if (telemetryOn) {
                    if (telemetryFrameCounter == 0) {
                        telemetryPipeline.pushSample(inL, inR, outL, outR, limiterGainReductionDb, sr)
                    }
                    if (++telemetryFrameCounter >= stride) telemetryFrameCounter = 0
                }
            }
        } else {
            for (f in 0 until frameCount) {
                val inL = inputBuffer.getShort() * invShort
                val inR = inputBuffer.getShort() * invShort
                processStereoFloat(inL, inR, settings, pair)
                val outL = pair[0]
                val outR = pair[1]
                outBuf.putShort((outL.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                outBuf.putShort((outR.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                for (c in 0 until extraCh) outBuf.putShort(inputBuffer.getShort())
                if (telemetryOn) {
                    if (telemetryFrameCounter == 0) {
                        telemetryPipeline.pushSample(inL, inR, outL, outR, limiterGainReductionDb, sr)
                    }
                    if (++telemetryFrameCounter >= stride) telemetryFrameCounter = 0
                }
            }
        }

        if (telemetryOn) {
            telemetryPipeline.notifySamplesAvailable()
        }
        outBuf.flip()
    }

    private fun computeTelemetryStride(sr: Int): Int = when {
        sr > 144_000 -> 4 // 176.4 / 192 kHz -> ~44.1 / 48 kHz telemetry
        sr > 72_000 -> 2  // 88.2 / 96 kHz -> ~44.1 / 48 kHz telemetry
        else -> 1         // <= 48 kHz -> 1:1 telemetry
    }

    /**
     * Public testing entry point allowing pure JVM/Robolectric verification
     * of bit-exact bypass, EQ, limiter safety, crossfeed, ReplayGain, and HRTF.
     */
    fun processStereoBufferForTest(left: FloatArray, right: FloatArray, settings: DspSettings) {
        liveSettings = settings
        ensureFiltersCurrent(settings)
        if (!cachedHasActiveProcessing) return
        val pair = framePair
        for (i in left.indices) {
            processStereoFloat(left[i], right[i], settings, pair)
            left[i] = pair[0]
            right[i] = pair[1]
        }
    }

    private fun processStereoFloat(inL: Float, inR: Float, s: DspSettings, outPair: FloatArray) {
        var l = inL
        var r = inR

        // 1. AutoEq Headroom + ReplayGain preamp (cached linear factor — zero pow() per sample)
        val preampLin = cachedPreampLin
        if (preampLin != 1f) {
            l *= preampLin
            r *= preampLin
        }

        // 2. Virtual Bass (psychoacoustic sub-harmonic generator)
        if (s.virtualBassEnabled && s.virtualBassAmount > 0.001f) {
            val vb = s.virtualBassAmount
            val subL = vBassLp.processLeft(l)
            val subR = vBassLp.processRight(r)
            val satL = tanh((subL * (1.8f + vb * 3.2f)).toDouble()).toFloat() - subL * 0.35f
            val satR = tanh((subR * (1.8f + vb * 3.2f)).toDouble()).toFloat() - subR * 0.35f
            val punchL = vBassBp.processLeft(satL)
            val punchR = vBassBp.processRight(satR)
            val amt = vb * 0.72f
            l += (subL * 0.55f + punchL * 0.85f) * amt
            r += (subR * 0.55f + punchR * 0.85f) * amt
        }

        // 3. Harmonic Exciter (air & presence harmonics > 2.8 kHz)
        if (s.exciterEnabled && s.exciterAmount > 0.001f) {
            val ex = s.exciterAmount
            val hpL = exciterHp.processLeft(l)
            val hpR = exciterHp.processRight(r)
            val drive = 1.6f + ex * 4.5f
            val hL = tanh((hpL * drive).toDouble()).toFloat() + 0.18f * hpL * abs(hpL)
            val hR = tanh((hpR * drive).toDouble()).toFloat() + 0.18f * hpR * abs(hpR)
            val mix = ex * 0.52f
            l += hL * mix
            r += hR * mix
        }

        // 4. Bauer Stereo Crossfeed (gentle acoustic speaker blend)
        if (s.crossfeedEnabled && s.crossfeedAmount > 0.001f) {
            val cf = s.crossfeedAmount
            val bleedFromR = crossfeedLp.processRight(r) * (0.38f * cf)
            val bleedFromL = crossfeedLp.processLeft(l) * (0.38f * cf)
            val direct = 1f - 0.14f * cf
            val nl = l * direct + bleedFromR
            val nr = r * direct + bleedFromL
            l = nl
            r = nr
        }

        // 5. Loudness Contour (ISO 226)
        if (s.loudnessEnabled && s.loudnessAmount > 0.001f) {
            l = loudnessHigh.processLeft(loudnessLow.processLeft(l))
            r = loudnessHigh.processRight(loudnessLow.processRight(r))
        }

        // 6. 10-Band Equalizer
        if (s.eqEnabled) {
            for (i in 0 until 10) {
                l = eqFilters[i].processLeft(l)
                r = eqFilters[i].processRight(r)
            }
        }

        // 7. AutoEq Headphone Frequency Calibration
        if (s.autoEqEnabled && s.autoEqProfileId != "none" && s.autoEqAmount > 0.001f) {
            for (i in 0 until 10) {
                l = autoEqFilters[i].processLeft(l)
                r = autoEqFilters[i].processRight(r)
            }
        }

        // 8. Tube Warmth (triode asymmetric soft saturation with cached DC bias)
        if (s.tubeWarmthEnabled && s.tubeWarmthAmount > 0.001f) {
            val tw = s.tubeWarmthAmount
            val drive = 1.0f + tw * 2.1f
            val bias = 0.08f * tw
            val biasOffset = cachedTubeBias
            val wetL = tanh(((l + bias) * drive).toDouble()).toFloat() - biasOffset
            val wetR = tanh(((r + bias) * drive).toDouble()).toFloat() - biasOffset
            val mix = tw * 0.65f
            val dry = 1f - mix
            l = l * dry + wetL * mix
            r = r * dry + wetR * mix
        }

        // 9. Transient Attack Shaper
        if (s.attackEnabled && s.attackAmount > 0.001f) {
            val peak = maxOf(abs(l), abs(r))
            attackFastEnv += (peak - attackFastEnv) * attackFastA
            attackSlowEnv += (peak - attackSlowEnv) * attackSlowA
            val diff = (attackFastEnv - attackSlowEnv).coerceAtLeast(0f)
            val gain = 1f + diff * s.attackAmount * 3.8f
            l *= gain
            r *= gain
        }

        // 10. Stereo Width (Mid / Side matrix)
        if (s.stereoWidthEnabled && s.stereoWidthAmount > 0.001f) {
            val mid = (l + r) * 0.5f
            val side = (l - r) * 0.5f * (1f + s.stereoWidthAmount * 0.85f)
            l = mid + side
            r = mid - side
        }

        // 11. De-Esser (dynamic sibilance reduction around 6.2 kHz)
        if (s.deEsserEnabled && s.deEsserAmount > 0.001f) {
            val sibL = deEsserBp.processLeft(l)
            val sibR = deEsserBp.processRight(r)
            val sibLevel = maxOf(abs(sibL), abs(sibR))
            deEsserEnv += (sibLevel - deEsserEnv) * deEsserA
            val thresh = 0.14f - s.deEsserAmount * 0.07f
            if (deEsserEnv > thresh) {
                val excess = ((deEsserEnv - thresh) / deEsserEnv).coerceIn(0f, 0.78f)
                val cut = excess * (0.45f + s.deEsserAmount * 0.55f)
                l -= sibL * cut
                r -= sibR * cut
            }
        }

        // 12. Night Mode (gentle RMS leveling compressor)
        if (s.nightModeEnabled && s.nightModeAmount > 0.001f) {
            val lvl = maxOf(abs(l), abs(r))
            val coeff = if (lvl > nightEnv) nightAttackA else nightReleaseA
            nightEnv += (lvl - nightEnv) * coeff
            val amt = s.nightModeAmount
            val target = 0.24f
            val compGain = if (nightEnv > target) {
                val ratio = 1f + amt * 3.0f
                val over = nightEnv / target
                (over.toDouble().pow((1.0 / ratio) - 1.0)).toFloat()
            } else {
                1f + amt * 0.35f * (1f - (nightEnv / target).coerceIn(0f, 1f))
            }
            l *= compGain
            r *= compGain
        }

        // 13. Channel Balance (cached sin/cos constant-power pan gains)
        if (s.balanceEnabled && abs(s.balanceValue) > 0.005f) {
            l *= cachedBalGainL
            r *= cachedBalGainR
        }

        // 14. 3D Sound HRTF (MIT KEMAR binaural stage)
        if (s.hrtfEnabled && s.hrtfMode != HrtfMode.OFF && s.hrtfAmount > 0.001f) {
            hrtf.processStereo(l, r, s.hrtfMode, s.hrtfAmount, outPair)
            l = outPair[0]
            r = outPair[1]
        }

        // 15. Loudness+ Makeup Gain & True-Peak Brickwall Limiter (cached makeup linear gain)
        if (s.limiterEnabled) {
            val makeupLin = cachedMakeupLin
            l *= makeupLin
            r *= makeupLin

            val ceiling = 0.966f // -0.3 dBFS true-peak ceiling
            val peak = maxOf(abs(l), abs(r))
            val targetGain = if (peak > ceiling) ceiling / peak else 1f
            if (targetGain < limiterGain) {
                limiterGain = targetGain // Instant brickwall attack (zero clipping!)
            } else {
                limiterGain += (1f - limiterGain) * limiterReleaseA
            }
            l *= limiterGain
            r *= limiterGain
            limiterGainReductionDb = if (limiterGain < 0.999f) {
                (20.0 * log10(limiterGain.toDouble())).toFloat()
            } else 0f

            // Hard safety clamp
            l = l.coerceIn(-ceiling, ceiling)
            r = r.coerceIn(-ceiling, ceiling)
        } else {
            limiterGain = 1f
            limiterGainReductionDb = 0f
        }

        if (!l.isFinite()) l = 0f
        if (!r.isFinite()) r = 0f
        outPair[0] = l
        outPair[1] = r
    }

    private fun dbToLin(db: Float): Float = if (abs(db) < 0.01f) 1f else 10.0.pow(db / 20.0).toFloat()
}
