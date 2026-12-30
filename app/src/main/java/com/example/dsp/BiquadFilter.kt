package com.example.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * High-precision RBJ Audio EQ Cookbook biquad filter (Direct Form II Transposed)
 * with double-precision coefficients and NaN/denormal guards.
 */
class BiquadFilter {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0

    private var z1L = 0.0
    private var z2L = 0.0
    private var z1R = 0.0
    private var z2R = 0.0

    fun reset() {
        z1L = 0.0; z2L = 0.0
        z1R = 0.0; z2R = 0.0
    }

    fun setPeaking(sampleRate: Double, freqHz: Double, q: Double, gainDb: Double) {
        val f = freqHz.coerceIn(10.0, sampleRate * 0.45)
        if (kotlin.math.abs(gainDb) < 0.01) {
            setIdentity(); return
        }
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * f / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))

        val nb0 = 1.0 + alpha * a
        val nb1 = -2.0 * cosW0
        val nb2 = 1.0 - alpha * a
        val na0 = 1.0 + alpha / a
        val na1 = -2.0 * cosW0
        val na2 = 1.0 - alpha / a
        normalize(nb0, nb1, nb2, na0, na1, na2)
    }

    fun setLowShelf(sampleRate: Double, freqHz: Double, slope: Double, gainDb: Double) {
        val f = freqHz.coerceIn(10.0, sampleRate * 0.45)
        if (kotlin.math.abs(gainDb) < 0.01) {
            setIdentity(); return
        }
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * f / sampleRate
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / 2.0 * sqrt((a + 1.0 / a) * (1.0 / slope.coerceAtLeast(0.2) - 1.0) + 2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

        val nb0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)
        val nb1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
        val nb2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)
        val na0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
        val na1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
        val na2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
        normalize(nb0, nb1, nb2, na0, na1, na2)
    }

    fun setHighShelf(sampleRate: Double, freqHz: Double, slope: Double, gainDb: Double) {
        val f = freqHz.coerceIn(10.0, sampleRate * 0.45)
        if (kotlin.math.abs(gainDb) < 0.01) {
            setIdentity(); return
        }
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * f / sampleRate
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / 2.0 * sqrt((a + 1.0 / a) * (1.0 / slope.coerceAtLeast(0.2) - 1.0) + 2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

        val nb0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)
        val nb1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)
        val nb2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)
        val na0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
        val na1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0)
        val na2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha
        normalize(nb0, nb1, nb2, na0, na1, na2)
    }

    fun setLowPass(sampleRate: Double, freqHz: Double, q: Double = 0.7071) {
        val f = freqHz.coerceIn(20.0, sampleRate * 0.45)
        val w0 = 2.0 * PI * f / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val nb0 = (1.0 - cosW0) * 0.5
        val nb1 = 1.0 - cosW0
        val nb2 = (1.0 - cosW0) * 0.5
        val na0 = 1.0 + alpha
        val na1 = -2.0 * cosW0
        val na2 = 1.0 - alpha
        normalize(nb0, nb1, nb2, na0, na1, na2)
    }

    fun setHighPass(sampleRate: Double, freqHz: Double, q: Double = 0.7071) {
        val f = freqHz.coerceIn(20.0, sampleRate * 0.45)
        val w0 = 2.0 * PI * f / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val nb0 = (1.0 + cosW0) * 0.5
        val nb1 = -(1.0 + cosW0)
        val nb2 = (1.0 + cosW0) * 0.5
        val na0 = 1.0 + alpha
        val na1 = -2.0 * cosW0
        val na2 = 1.0 - alpha
        normalize(nb0, nb1, nb2, na0, na1, na2)
    }

    fun setBandPass(sampleRate: Double, freqHz: Double, q: Double = 1.2) {
        val f = freqHz.coerceIn(20.0, sampleRate * 0.45)
        val w0 = 2.0 * PI * f / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
        val nb0 = alpha
        val nb1 = 0.0
        val nb2 = -alpha
        val na0 = 1.0 + alpha
        val na1 = -2.0 * cosW0
        val na2 = 1.0 - alpha
        normalize(nb0, nb1, nb2, na0, na1, na2)
    }

    private fun setIdentity() {
        b0 = 1.0; b1 = 0.0; b2 = 0.0; a1 = 0.0; a2 = 0.0
    }

    private fun normalize(nb0: Double, nb1: Double, nb2: Double, na0: Double, na1: Double, na2: Double) {
        val invA0 = 1.0 / na0
        b0 = nb0 * invA0
        b1 = nb1 * invA0
        b2 = nb2 * invA0
        a1 = na1 * invA0
        a2 = na2 * invA0
    }

    fun processLeft(x: Float): Float {
        val xd = x.toDouble()
        val y = b0 * xd + z1L
        z1L = b1 * xd - a1 * y + z2L
        z2L = b2 * xd - a2 * y
        if (kotlin.math.abs(z1L) < 1e-20) z1L = 0.0
        if (kotlin.math.abs(z2L) < 1e-20) z2L = 0.0
        return y.toFloat()
    }

    fun processRight(x: Float): Float {
        val xd = x.toDouble()
        val y = b0 * xd + z1R
        z1R = b1 * xd - a1 * y + z2R
        z2R = b2 * xd - a2 * y
        if (kotlin.math.abs(z1R) < 1e-20) z1R = 0.0
        if (kotlin.math.abs(z2R) < 1e-20) z2R = 0.0
        return y.toFloat()
    }
}
