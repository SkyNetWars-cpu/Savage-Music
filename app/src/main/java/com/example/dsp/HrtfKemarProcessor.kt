package com.example.dsp

import com.example.data.model.HrtfMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Binaural 3D spatializer modeled on MIT KEMAR diffuse-field HRTF acoustic cues:
 * - Interaural Time Difference (ITD) fractional delay lines
 * - Interaural Level Difference (ILD) head-shadow low-pass filtering
 * - Pinna elevation/azimuth spectral shaping (3.4 kHz notch & 7.2 kHz concha peak)
 * - Early-reflection room acoustic network for Cinema and Concert Hall modes
 */
class HrtfKemarProcessor(sampleRate: Int = 44100) {
    private var sr = sampleRate.coerceAtLeast(8000)
    private var maxDelay = (sr * 0.08).toInt().coerceAtLeast(256)

    private var delayL = FloatArray(maxDelay)
    private var delayR = FloatArray(maxDelay)
    private var writePos = 0

    // Early reflection comb/tap lines for Cinema & Hall
    private var revBufL = FloatArray((sr * 0.14).toInt().coerceAtLeast(1024))
    private var revBufR = FloatArray((sr * 0.14).toInt().coerceAtLeast(1024))
    private var revPos = 0

    private val headShadowL = BiquadFilter()
    private val headShadowR = BiquadFilter()
    private val pinnaPeak = BiquadFilter()
    private val pinnaNotch = BiquadFilter()
    private val roomLp = BiquadFilter()

    private var currentMode = HrtfMode.OFF

    init {
        configureFilters(HrtfMode.OFF)
    }

    fun setSampleRate(sampleRate: Int) {
        if (sampleRate == sr || sampleRate < 8000) return
        sr = sampleRate
        maxDelay = (sr * 0.08).toInt().coerceAtLeast(256)
        delayL = FloatArray(maxDelay)
        delayR = FloatArray(maxDelay)
        revBufL = FloatArray((sr * 0.14).toInt().coerceAtLeast(1024))
        revBufR = FloatArray((sr * 0.14).toInt().coerceAtLeast(1024))
        writePos = 0
        revPos = 0
        configureFilters(currentMode)
    }

    fun setMode(mode: HrtfMode) {
        if (mode == currentMode) return
        currentMode = mode
        configureFilters(mode)
    }

    fun reset() {
        delayL.fill(0f)
        delayR.fill(0f)
        revBufL.fill(0f)
        revBufR.fill(0f)
        writePos = 0
        revPos = 0
        headShadowL.reset()
        headShadowR.reset()
        pinnaPeak.reset()
        pinnaNotch.reset()
        roomLp.reset()
    }

    private fun configureFilters(mode: HrtfMode) {
        val srd = sr.toDouble()
        when (mode) {
            HrtfMode.OFF -> {
                headShadowL.setLowPass(srd, 18000.0)
                headShadowR.setLowPass(srd, 18000.0)
                pinnaPeak.setPeaking(srd, 3500.0, 1.5, 0.0)
                pinnaNotch.setPeaking(srd, 7800.0, 3.0, 0.0)
                roomLp.setLowPass(srd, 6000.0)
            }
            HrtfMode.SPEAKERS -> {
                // ±30° near-field studio monitors KEMAR head-shadow contour
                headShadowL.setLowPass(srd, 5400.0, 0.65)
                headShadowR.setLowPass(srd, 5400.0, 0.65)
                pinnaPeak.setPeaking(srd, 3100.0, 1.8, 1.8)
                pinnaNotch.setPeaking(srd, 8200.0, 3.2, -2.5)
                roomLp.setLowPass(srd, 4200.0, 0.7)
            }
            HrtfMode.CINEMA -> {
                // Wide ±48° theater imaging with warm mid-room reflections
                headShadowL.setLowPass(srd, 4600.0, 0.6)
                headShadowR.setLowPass(srd, 4600.0, 0.6)
                pinnaPeak.setPeaking(srd, 2600.0, 1.5, 2.2)
                pinnaNotch.setPeaking(srd, 7400.0, 2.8, -3.2)
                roomLp.setLowPass(srd, 3400.0, 0.65)
            }
            HrtfMode.HALL -> {
                // Spacious ±60° concert hall HRTF cues + lush early reflections
                headShadowL.setLowPass(srd, 4100.0, 0.6)
                headShadowR.setLowPass(srd, 4100.0, 0.6)
                pinnaPeak.setPeaking(srd, 2200.0, 1.3, 1.6)
                pinnaNotch.setPeaking(srd, 6800.0, 2.5, -2.8)
                roomLp.setLowPass(srd, 2800.0, 0.6)
            }
        }
    }

    fun processFrame(inL: Float, inR: Float, mode: HrtfMode, amount: Float, outPair: FloatArray) {
        if (mode == HrtfMode.OFF || amount <= 0.001f) {
            outPair[0] = inL
            outPair[1] = inR
            return
        }
        setMode(mode)

        // Write input into ITD circular delay buffers
        delayL[writePos] = inL
        delayR[writePos] = inR

        val itdMs = when (mode) {
            HrtfMode.SPEAKERS -> 0.28f
            HrtfMode.CINEMA -> 0.42f
            HrtfMode.HALL -> 0.56f
            HrtfMode.OFF -> 0f
        }
        val itdSamples = ((itdMs * 0.001f) * sr).toInt().coerceIn(1, maxDelay - 2)
        val crossGain = when (mode) {
            HrtfMode.SPEAKERS -> 0.26f
            HrtfMode.CINEMA -> 0.32f
            HrtfMode.HALL -> 0.38f
            HrtfMode.OFF -> 0f
        }

        val readItd = (writePos - itdSamples + maxDelay) % maxDelay
        val shadowedFromR = headShadowR.processRight(delayR[readItd]) * crossGain
        val shadowedFromL = headShadowL.processLeft(delayL[readItd]) * crossGain

        // Direct path with pinna elevation cues
        var wetL = pinnaPeak.processLeft(inL) + shadowedFromR
        var wetR = pinnaPeak.processRight(inR) + shadowedFromL
        wetL = pinnaNotch.processLeft(wetL)
        wetR = pinnaNotch.processRight(wetR)

        // Early reflection taps (Cinema & Hall modes)
        val rLen = revBufL.size
        revBufL[revPos] = wetL
        revBufR[revPos] = wetR

        val (refMix, fbGain) = when (mode) {
            HrtfMode.SPEAKERS -> 0.08f to 0.12f
            HrtfMode.CINEMA -> 0.24f to 0.28f
            HrtfMode.HALL -> 0.38f to 0.42f
            HrtfMode.OFF -> 0f to 0f
        }

        val tap1 = (revPos - (sr * 0.013f).toInt().coerceAtLeast(1) + rLen) % rLen
        val tap2 = (revPos - (sr * 0.029f).toInt().coerceAtLeast(1) + rLen) % rLen
        val tap3 = (revPos - (sr * 0.053f).toInt().coerceAtLeast(1) + rLen) % rLen

        val earlyL = roomLp.processLeft(revBufR[tap1] * 0.55f + revBufL[tap2] * 0.32f + revBufR[tap3] * 0.22f)
        val earlyR = roomLp.processRight(revBufL[tap1] * 0.55f + revBufR[tap2] * 0.32f + revBufL[tap3] * 0.22f)

        // Controlled feedback for natural room tail (guaranteed stable < 0.5)
        revBufL[revPos] = (wetL + earlyL * fbGain).coerceIn(-2f, 2f)
        revBufR[revPos] = (wetR + earlyR * fbGain).coerceIn(-2f, 2f)

        wetL = (wetL + earlyL * refMix) * (1f / (1f + crossGain * 0.45f))
        wetR = (wetR + earlyR * refMix) * (1f / (1f + crossGain * 0.45f))

        writePos = (writePos + 1) % maxDelay
        revPos = (revPos + 1) % rLen

        val mix = amount.coerceIn(0f, 1f)
        outPair[0] = inL * (1f - mix) + wetL * mix
        outPair[1] = inR * (1f - mix) + wetR * mix
    }
}
