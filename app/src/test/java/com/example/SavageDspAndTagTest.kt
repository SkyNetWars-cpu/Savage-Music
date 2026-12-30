package com.example

import com.example.data.model.DspSettings
import com.example.data.model.HrtfMode
import com.example.data.model.ReplayGainMode
import com.example.data.scanner.Cp1251TagDecoder
import com.example.dsp.SavageDspProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.charset.Charset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
class SavageDspAndTagTest {

    @Test
    fun `disabled DSP performs bit-exact passthrough`() {
        val dsp = SavageDspProcessor()
        val left = FloatArray(512) { i -> sin(2.0 * PI * 440.0 * i / 44100.0).toFloat() * 0.5f }
        val right = FloatArray(512) { i -> sin(2.0 * PI * 880.0 * i / 44100.0).toFloat() * 0.4f }
        val origL = left.copyOf()
        val origR = right.copyOf()

        val settings = DspSettings()
        assertFalse(settings.hasActiveProcessing())
        dsp.processStereoBufferForTest(left, right, settings)

        for (i in left.indices) {
            assertEquals("Left sample changed at $i", origL[i], left[i], 0.0f)
            assertEquals("Right sample changed at $i", origR[i], right[i], 0.0f)
        }
    }

    @Test
    fun `master bypass prevents changes even when effects are enabled`() {
        val dsp = SavageDspProcessor()
        val left = FloatArray(256) { 0.35f }
        val right = FloatArray(256) { -0.25f }
        val settings = DspSettings(
            masterBypass = true,
            exciterEnabled = true,
            virtualBassEnabled = true,
            hrtfEnabled = true,
            hrtfMode = HrtfMode.HALL,
            eqEnabled = true,
            eqGainsDb = List(10) { 6f },
        )
        assertFalse(settings.hasActiveProcessing())
        dsp.processStereoBufferForTest(left, right, settings)
        assertEquals(0.35f, left[128], 0.0f)
        assertEquals(-0.25f, right[128], 0.0f)
    }

    @Test
    fun `limiter prevents clipping under extreme Loudness plus gain`() {
        val dsp = SavageDspProcessor()
        val left = FloatArray(2048) { i -> sin(2.0 * PI * 100.0 * i / 44100.0).toFloat() * 0.95f }
        val right = left.copyOf()
        val settings = DspSettings(
            limiterEnabled = true,
            loudnessPlusAmount = 1.0f, // +9 dB makeup into limiter
        )
        dsp.processStereoBufferForTest(left, right, settings)
        val maxPeak = maxOf(left.maxOf { abs(it) }, right.maxOf { abs(it) })
        assertTrue("Peak $maxPeak exceeded brickwall ceiling!", maxPeak <= 0.97f)
    }

    @Test
    fun `crossfeed bleeds left channel energy into silent right channel`() {
        val dsp = SavageDspProcessor()
        val left = FloatArray(1024) { i -> sin(2.0 * PI * 300.0 * i / 44100.0).toFloat() * 0.6f }
        val right = FloatArray(1024) { 0f }
        val settings = DspSettings(crossfeedEnabled = true, crossfeedAmount = 0.8f)
        dsp.processStereoBufferForTest(left, right, settings)
        val rightEnergy = right.sumOf { (it * it).toDouble() }
        assertTrue("Expected crossfeed bleed into right channel", rightEnergy > 0.5)
    }

    @Test
    fun `cp1251 mojibake decoder recovers Russian Cyrillic title`() {
        val original = "Алла Пугачёва - Миллион алых роз"
        val cpBytes = original.toByteArray(Charset.forName("windows-1251"))
        val mojibake = String(cpBytes, Charsets.ISO_8859_1)
        val fixed = Cp1251TagDecoder.fixMojibake(mojibake)
        assertEquals(original, fixed)
    }

    @Test
    fun `cp1251 decoder leaves clean Cyrillic untouched`() {
        val clean = "Кино - Группа крови"
        assertEquals(clean, Cp1251TagDecoder.fixMojibake(clean))
    }

    @Test
    fun `dsp settings JSON round-trip preserves all fields`() {
        val original = DspSettings(
            exciterEnabled = true,
            exciterAmount = 0.73f,
            virtualBassEnabled = true,
            virtualBassAmount = 0.61f,
            crossfeedEnabled = true,
            crossfeedAmount = 0.42f,
            loudnessEnabled = true,
            loudnessAmount = 0.55f,
            hrtfEnabled = true,
            hrtfMode = HrtfMode.CINEMA,
            hrtfAmount = 0.8f,
            eqEnabled = true,
            eqPresetId = "custom",
            eqGainsDb = listOf(3f, 2f, 1f, 0f, -1f, 0.5f, 1.5f, 2f, 3f, 2.5f),
            autoEqEnabled = true,
            autoEqProfileId = "redmi_buds_5_pro",
            autoEqAmount = 0.9f,
            tubeWarmthEnabled = true,
            tubeWarmthAmount = 0.4f,
            attackEnabled = true,
            attackAmount = 0.35f,
            stereoWidthEnabled = true,
            stereoWidthAmount = 0.5f,
            balanceEnabled = true,
            balanceValue = -0.15f,
            deEsserEnabled = true,
            deEsserAmount = 0.5f,
            nightModeEnabled = true,
            nightModeAmount = 0.6f,
            limiterEnabled = true,
            loudnessPlusAmount = 0.45f,
            replayGainMode = ReplayGainMode.TRACK,
            replayGainPreampDb = -1.5f,
        )
        val restored = DspSettings.fromJson(original.toJson())
        assertEquals(original, restored)
    }
}
