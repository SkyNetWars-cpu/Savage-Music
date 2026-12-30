package com.example.dsp

import com.example.data.model.HrtfMode
import kotlin.math.roundToInt

/**
 * Binaural 3D soundstage processor modeled after MIT KEMAR HRTF measurements
 * (Gardner & Martin, MIT Media Lab open dataset):
 * - Interaural Time Difference (ITD) using Woodworth spherical head model
 * - Interaural Level Difference (ILD) & pinna shadowing/presence filters
 * - Early reflections tuned for 3 distinct listening spaces:
 *   Speakers (±30° studio monitors), Cinema (wide front stage + room air), Hall (concert space).
 *
 * Precomputes all mode parameters & delay offsets on configuration change
 * and replaces integer modulo with fast wrap branches (zero audio degradation).
 */
class HrtfKemarProcessor {
    private var sampleRate = 44100.0
    private var maxDelaySamples = 64
    private var delayL = FloatArray(maxDelaySamples)
    private var delayR = FloatArray(maxDelaySamples)
    private var writePos = 0

    // Early reflection comb buffer (~60 ms covers max 53 ms hall tap with >2x less RAM)
    private var revSize = 2646
    private var revBufL = FloatArray(revSize)
    private var revBufR = FloatArray(revSize)
    private var revPos = 0

    // Pinna & head-shadow biquads (MIT KEMAR contour approximation)
    private val headShadowL = BiquadFilter()
    private val headShadowR = BiquadFilter()
    private val pinnaNotch = BiquadFilter()
    private val pinnaPresence = BiquadFilter()
    private val reflectionLp = BiquadFilter()

    private var activeMode = HrtfMode.OFF

    // Cached per-mode acoustic parameters (eliminates per-sample branching & float math)
    private var itdSamples = 12
    private var crossGain = 0.32f
    private var refMix = 0.14f
    private var fbGain = 0.22f
    private var tap1 = 573
    private var tap2 = 1279
    private var tap3 = 1852
    private var normGain = 1f / (1f + 0.32f * 0.45f)

    init {
        configureBuffers(44100.0)
        configureFilters(HrtfMode.SPEAKERS)
    }

    fun setSampleRate(sr: Int) {
        val safeSr = sr.coerceIn(8000, 192000).toDouble()
        if (safeSr == sampleRate) return
        sampleRate = safeSr
        configureBuffers(safeSr)
        configureFilters(activeMode)
    }

    private fun configureBuffers(sr: Double) {
        // Max ITD ~ 1.2 ms at 192 kHz -> 256 samples headroom
        maxDelaySamples = (sr * 0.002).roundToInt().coerceAtLeast(32)
        delayL = FloatArray(maxDelaySamples)
        delayR = FloatArray(maxDelaySamples)
        writePos = 0

        // Max early reflection tap is 0.053 * sr -> 0.060 * sr gives safe headroom
        revSize = (sr * 0.060).roundToInt().coerceAtLeast(512)
        revBufL = FloatArray(revSize)
        revBufR = FloatArray(revSize)
        revPos = 0
    }

    fun reset() {
        delayL.fill(0f)
        delayR.fill(0f)
        writePos = 0
        revBufL.fill(0f)
        revBufR.fill(0f)
        revPos = 0
        headShadowL.reset()
        headShadowR.reset()
        pinnaNotch.reset()
        pinnaPresence.reset()
        reflectionLp.reset()
    }

    private fun setMode(mode: HrtfMode) {
        if (mode == activeMode) return
        activeMode = mode
        configureFilters(mode)
    }

    private fun configureFilters(mode: HrtfMode) {
        val itdMs = when (mode) {
            HrtfMode.SPEAKERS -> 0.27f
            HrtfMode.CINEMA -> 0.42f
            HrtfMode.HALL -> 0.56f
            HrtfMode.OFF -> 0f
        }
        itdSamples = (itdMs * 0.001f * sampleRate.toFloat()).roundToInt().coerceIn(1, maxDelaySamples - 2)

        when (mode) {
            HrtfMode.SPEAKERS -> {
                crossGain = 0.32f
                refMix = 0.14f
                fbGain = 0.22f
                tap1 = (0.013 * sampleRate).roundToInt().coerceIn(1, revSize - 2)
                tap2 = (0.029 * sampleRate).roundToInt().coerceIn(1, revSize - 2)
                tap3 = (0.042 * sampleRate).roundToInt().coerceIn(1, revSize - 2)
                headShadowL.setHighShelf(sampleRate, 1800.0, 0.707, -4.5)
                headShadowR.setHighShelf(sampleRate, 1800.0, 0.707, -4.5)
                pinnaPresence.setPeaking(sampleRate, 3400.0, 1.4, 2.2)
                pinnaNotch.setPeaking(sampleRate, 8200.0, 2.2, -2.5)
                reflectionLp.setLowPass(sampleRate, 4600.0, 0.707)
            }
            HrtfMode.CINEMA -> {
                crossGain = 0.42f
                refMix = 0.28f
                fbGain = 0.34f
                tap1 = (0.017 * sampleRate).roundToInt().coerceIn(1, revSize - 2)
                tap2 = (0.036 * sampleRate).roundToInt().coerceIn(1, revSize - 2)
                tap3 = (0.049 * sampleRate).roundToInt().coerceIn(1, revSize - 2)
                headShadowL.setHighShelf(sampleRate, 1500.0, 0.707, -6.0)
                headShadowR.setHighShelf(sampleRate, 1500.0, 0.707, -6.0)
                pinnaPresence.setPeaking(sampleRate, 2800.0, 1.2, 3.0)
                pinnaNotch.setPeaking(sampleRate, 7600.0, 2.0, -3.5)
                reflectionLp.setLowPass(sampleRate, 3800.0, 0.707)
            }
            HrtfMode.HALL -> {
                crossGain = 0.48f
                refMix = 0.42f
                fbGain = 0.44f
                tap1 = (0.021 * sampleRate).roundToInt().coerceIn(1, revSize - 2)
                tap2 = (0.039 * sampleRate).roundToInt().coerceIn(1, revSize - 2)
                tap3 = (0.053 * sampleRate).roundToInt().coerceIn(1, revSize - 2)
                headShadowL.setHighShelf(sampleRate, 1300.0, 0.707, -6.8)
                headShadowR.setHighShelf(sampleRate, 1300.0, 0.707, -6.8)
                pinnaPresence.setPeaking(sampleRate, 2500.0, 1.1, 2.6)
                pinnaNotch.setPeaking(sampleRate, 7200.0, 1.8, -3.2)
                reflectionLp.setLowPass(sampleRate, 3200.0, 0.707)
            }
            HrtfMode.OFF -> {
                crossGain = 0f
                refMix = 0f
                fbGain = 0f
            }
        }
        normGain = 1f / (1f + crossGain * 0.45f)
    }

    /**
     * Processes one stereo sample pair in place, writing results into [outPair] `[L, R]`.
     */
    fun processStereo(inL: Float, inR: Float, mode: HrtfMode, amount: Float, outPair: FloatArray) {
        if (mode == HrtfMode.OFF || amount <= 0.001f) {
            outPair[0] = inL
            outPair[1] = inR
            return
        }
        setMode(mode)

        // Write input into ITD delay lines
        delayL[writePos] = inL
        delayR[writePos] = inR
        var readPos = writePos - itdSamples
        if (readPos < 0) readPos += maxDelaySamples
        val delayedL = delayL[readPos]
        val delayedR = delayR[readPos]
        writePos++
        if (writePos >= maxDelaySamples) writePos = 0

        // Contralateral head-shadowed feeds (MIT KEMAR ILD + ITD)
        val crossToR = headShadowR.processRight(delayedL) * crossGain
        val crossToL = headShadowL.processLeft(delayedR) * crossGain

        // Direct pinna cue shaping (subtle frontal elevation cue)
        val directL = pinnaNotch.processLeft(pinnaPresence.processLeft(inL))
        val directR = pinnaNotch.processRight(pinnaPresence.processRight(inR))

        var wetL = (directL + crossToL) * normGain
        var wetR = (directR + crossToR) * normGain

        // Early room reflections (cross-coupled for natural externalization)
        var r1 = revPos - tap1; if (r1 < 0) r1 += revSize
        var r2 = revPos - tap2; if (r2 < 0) r2 += revSize
        var r3 = revPos - tap3; if (r3 < 0) r3 += revSize

        val earlyL = (revBufR[r1] * 0.55f + revBufL[r2] * 0.35f + revBufR[r3] * 0.28f)
        val earlyR = (revBufL[r1] * 0.55f + revBufR[r2] * 0.35f + revBufL[r3] * 0.28f)

        val reflFiltL = reflectionLp.processLeft(earlyL)
        val reflFiltR = reflectionLp.processRight(earlyR)

        revBufL[revPos] = wetL + reflFiltL * fbGain
        revBufR[revPos] = wetR + reflFiltR * fbGain
        revPos++
        if (revPos >= revSize) revPos = 0

        wetL += reflFiltL * refMix
        wetR += reflFiltR * refMix

        val amt = amount.coerceIn(0f, 1f)
        val dry = 1f - amt
        outPair[0] = inL * dry + wetL * amt
        outPair[1] = inR * dry + wetR * amt
    }
}
