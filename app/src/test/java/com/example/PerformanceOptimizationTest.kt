package com.example

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import com.example.data.model.DspSettings
import com.example.data.model.HrtfMode
import com.example.data.model.ReplayGainMode
import com.example.data.scanner.Cp1251TagDecoder
import com.example.dsp.AudioTelemetryBus
import com.example.dsp.SavageDspProcessor
import com.example.dsp.TelemetryPipeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
class PerformanceOptimizationTest {

    @Test
    fun `replayGain track update invalidates cached preamp even when DspSettings object is unchanged`() {
        val dsp = SavageDspProcessor()
        val settings = DspSettings(replayGainMode = ReplayGainMode.TRACK, replayGainPreampDb = 0f)

        val l1 = FloatArray(128) { 0.5f }
        val r1 = FloatArray(128) { 0.5f }
        dsp.updateTrackReplayGain(0f)
        dsp.processStereoBufferForTest(l1, r1, settings)
        assertEquals(0.5f, l1[64], 0.001f)

        // Update ONLY track ReplayGain (same DspSettings instance)
        val l2 = FloatArray(128) { 0.5f }
        val r2 = FloatArray(128) { 0.5f }
        dsp.updateTrackReplayGain(-6.0f) // ~0.501x linear gain
        dsp.processStereoBufferForTest(l2, r2, settings)
        assertEquals(0.2506f, l2[64], 0.01f)
    }

    @Test
    fun `hrtf modes produce distinct stereo spatialization without clipping or NaN`() {
        val dsp = SavageDspProcessor()
        val modes = listOf(HrtfMode.SPEAKERS, HrtfMode.CINEMA, HrtfMode.HALL)
        val energies = mutableListOf<Double>()
        for (mode in modes) {
            val l = FloatArray(2048) { i -> sin(2.0 * PI * 440.0 * i / 44100.0).toFloat() * 0.4f }
            val r = FloatArray(2048) { 0f }
            val settings = DspSettings(hrtfEnabled = true, hrtfMode = mode, hrtfAmount = 0.8f)
            dsp.processStereoBufferForTest(l, r, settings)
            assertTrue(l.all { it.isFinite() } && r.all { it.isFinite() })
            energies.add(r.sumOf { (it * it).toDouble() })
        }
        assertTrue("Expected cross-ear energy in SPEAKERS mode", energies[0] > 1.0)
        assertTrue("Expected stronger reflection energy in HALL than SPEAKERS", energies[2] > energies[0])
    }

    @Test
    fun `full dsp chain executes within real-time budget without NaN or clipping`() {
        val dsp = SavageDspProcessor()
        val n = 4096
        val l = FloatArray(n) { i -> sin(2.0 * PI * 180.0 * i / 44100.0).toFloat() * 0.45f }
        val r = FloatArray(n) { i -> sin(2.0 * PI * 360.0 * i / 44100.0).toFloat() * 0.45f }
        val settings = DspSettings(
            exciterEnabled = true, exciterAmount = 0.5f,
            virtualBassEnabled = true, virtualBassAmount = 0.6f,
            crossfeedEnabled = true, crossfeedAmount = 0.4f,
            loudnessEnabled = true, loudnessAmount = 0.4f,
            eqEnabled = true, eqGainsDb = listOf(2f, 1.5f, 0.5f, 0f, -0.5f, 0.5f, 1f, 1.5f, 2f, 1f),
            autoEqEnabled = true, autoEqProfileId = "sony_wh_1000xm5", autoEqAmount = 0.7f,
            tubeWarmthEnabled = true, tubeWarmthAmount = 0.4f,
            attackEnabled = true, attackAmount = 0.4f,
            stereoWidthEnabled = true, stereoWidthAmount = 0.5f,
            balanceEnabled = true, balanceValue = 0.1f,
            deEsserEnabled = true, deEsserAmount = 0.4f,
            nightModeEnabled = true, nightModeAmount = 0.3f,
            hrtfEnabled = true, hrtfMode = HrtfMode.CINEMA, hrtfAmount = 0.5f,
            limiterEnabled = true, loudnessPlusAmount = 0.5f,
        )

        // Warm up JIT once before measuring
        dsp.processStereoBufferForTest(l.copyOf(), r.copyOf(), settings)

        val t0 = System.nanoTime()
        // Process 20 blocks (~1.85 seconds of stereo 44.1 kHz audio)
        repeat(20) {
            dsp.processStereoBufferForTest(l, r, settings)
        }
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        val maxPeak = maxOf(l.maxOf { abs(it) }, r.maxOf { abs(it) })
        assertTrue("Output peak $maxPeak exceeded brickwall ceiling", maxPeak <= 0.97f)
        assertTrue("Output contained non-finite samples", l.all { it.isFinite() } && r.all { it.isFinite() })
        // Real-time budget for 1.85 s audio is 1850 ms; require strong headroom (< 500 ms on JVM).
        assertTrue(
            "DSP benchmark exceeded threshold: ${"%.2f".format(elapsedMs)} ms (limit 500 ms)",
            elapsedMs < 500.0,
        )
        println("JVM_BENCH: Full 15-stage DSP 1.85s stereo float audio took ${"%.2f".format(elapsedMs)} ms")
    }

    @Test
    fun `isolated telemetry pipeline stays idle without consumers and produces immutable FFT snapshot when active`() {
        val pipeline = TelemetryPipeline(autoStartWorker = false)
        assertFalse(pipeline.isAnalysisEnabled)
        val seqBefore = pipeline.latest.get().sequenceId

        // Push while disabled: must be ignored immediately without analyzing
        repeat(600) {
            pipeline.pushSample(0.5f, 0.5f, 0.5f, 0.5f, 0f, 44100)
        }
        assertFalse(pipeline.drainAndAnalyzeSingleThreaded(forcePublish = true))
        assertEquals(seqBefore, pipeline.latest.get().sequenceId)
        assertEquals(0L, pipeline.getPushedSampleCount())

        pipeline.acquireConsumer()
        try {
            assertTrue(pipeline.isAnalysisEnabled)
            for (i in 0 until 512) {
                val s = sin(2.0 * PI * 1000.0 * i / 44100.0).toFloat() * 0.6f
                pipeline.pushSample(s, s, s, s, -1.2f, 48000)
            }
            val produced = pipeline.drainAndAnalyzeSingleThreaded(forcePublish = true)
            assertTrue("Expected FFT snapshot after 512 samples", produced)
            val snap = pipeline.latest.get()
            assertNotNull(snap)
            assertTrue(snap.sequenceId > seqBefore)
            assertEquals(-1.2f, snap.gainReductionDb, 0.01f)
            assertEquals(48000, snap.sampleRateHz)
            assertTrue("Expected non-zero spectrum energy", snap.spectrumOut.any { it > 0.05f })
        } finally {
            pipeline.releaseConsumer()
        }
        assertFalse(pipeline.isAnalysisEnabled)
        // Drain pending reset flag on the single owner thread
        pipeline.drainAndAnalyzeSingleThreaded(forcePublish = true)
    }

    @Test
    fun `live telemetry pipeline handles concurrent producer silence resets and immutable UI reads`() {
        val pipeline = TelemetryPipeline(autoStartWorker = true)
        val errors = CopyOnWriteArrayList<Throwable>()
        val done = CountDownLatch(3)

        val producer = Thread {
            try {
                pipeline.acquireConsumer()
                for (i in 0 until 50_000) {
                    val s = sin(2.0 * PI * 440.0 * i / 48000.0).toFloat() * 0.5f
                    pipeline.pushSample(s, s, s, s, -0.5f, 48000)
                    if (i and 255 == 0) {
                        pipeline.notifySamplesAvailable()
                    }
                }
            } catch (t: Throwable) {
                errors.add(t)
            } finally {
                pipeline.releaseConsumer()
                done.countDown()
            }
        }

        val controller = Thread {
            try {
                repeat(40) { idx ->
                    Thread.sleep(2L)
                    pipeline.publishSilence()
                    if (idx % 5 == 0) {
                        pipeline.acquireConsumer()
                        pipeline.releaseConsumer()
                    }
                }
            } catch (t: Throwable) {
                errors.add(t)
            } finally {
                done.countDown()
            }
        }

        val uiReader = Thread {
            try {
                var lastSeq = -1L
                repeat(2_000) {
                    val snap = pipeline.latest.get()
                    assertTrue("Sequence ID regressed: ${snap.sequenceId} < $lastSeq", snap.sequenceId >= lastSeq)
                    lastSeq = snap.sequenceId
                    assertEquals(AudioTelemetryBus.SPECTRUM_BINS, snap.spectrumOut.size)
                    assertEquals(AudioTelemetryBus.WAVEFORM_POINTS, snap.waveformL.size)
                    assertTrue(snap.rmsL.isFinite() && snap.rmsR.isFinite())
                    assertTrue(snap.spectrumOut.all { it.isFinite() })
                    assertTrue(snap.waveformL.all { it.isFinite() })
                }
            } catch (t: Throwable) {
                errors.add(t)
            } finally {
                done.countDown()
            }
        }

        producer.start()
        controller.start()
        uiReader.start()

        assertTrue("Concurrent telemetry threads timed out", done.await(15, TimeUnit.SECONDS))
        assertTrue("Unexpected concurrency errors: $errors", errors.isEmpty())
    }

    @Test
    fun `dsp processor decimates telemetry identically across bypass and active modes at 48k 96k and 192k`() {
        val sampleRates = listOf(48_000, 96_000, 192_000)
        val bypassCounts = mutableMapOf<Int, Long>()
        val activeCounts = mutableMapOf<Int, Long>()

        val bypassSettings = DspSettings()
        val activeSettings = DspSettings(exciterEnabled = true, exciterAmount = 0.5f, limiterEnabled = true)

        for (sr in sampleRates) {
            val framesPerSecond = sr
            val chunkFrames = 1024
            val chunks = framesPerSecond / chunkFrames
            val remainingFrames = framesPerSecond % chunkFrames

            fun measurePushed(settings: DspSettings): Pair<Long, Int> {
                val pipe = TelemetryPipeline(autoStartWorker = false)
                pipe.acquireConsumer()
                pipe.resetCountersForTest()
                val dsp = SavageDspProcessor(telemetryPipeline = pipe)
                dsp.configure(AudioFormat(sr, 2, C.ENCODING_PCM_FLOAT))
                dsp.flush()
                dsp.updateSettings(settings)

                val buf = ByteBuffer.allocateDirect(chunkFrames * 8).order(ByteOrder.nativeOrder())
                repeat(chunks) {
                    buf.clear()
                    repeat(chunkFrames) { i ->
                        val s = sin(2.0 * PI * 440.0 * i / sr).toFloat() * 0.4f
                        buf.putFloat(s)
                        buf.putFloat(s)
                    }
                    buf.flip()
                    dsp.queueInput(buf)
                    pipe.drainAndAnalyzeSingleThreaded(forcePublish = false)
                }
                if (remainingFrames > 0) {
                    val tail = ByteBuffer.allocateDirect(remainingFrames * 8).order(ByteOrder.nativeOrder())
                    repeat(remainingFrames) { i ->
                        val s = sin(2.0 * PI * 440.0 * i / sr).toFloat() * 0.4f
                        tail.putFloat(s)
                        tail.putFloat(s)
                    }
                    tail.flip()
                    dsp.queueInput(tail)
                    pipe.drainAndAnalyzeSingleThreaded(forcePublish = false)
                }
                pipe.drainAndAnalyzeSingleThreaded(forcePublish = true)
                assertEquals("Unexpected ring buffer drops at $sr Hz", 0L, pipe.getDroppedFrameCount())
                return pipe.getPushedSampleCount() to pipe.latest.get().sampleRateHz
            }

            val (bCount, bRate) = measurePushed(bypassSettings)
            val (aCount, aRate) = measurePushed(activeSettings)
            assertEquals("Expected real sample rate $sr in bypass snapshot", sr, bRate)
            assertEquals("Expected real sample rate $sr in active snapshot", sr, aRate)
            assertEquals("Bypass and active DSP telemetry count must match at $sr Hz", bCount, aCount)
            bypassCounts[sr] = bCount
            activeCounts[sr] = aCount
        }

        // All three sample rates should yield ~48,000 telemetry samples per second of audio.
        assertEquals(48_000L, bypassCounts[48_000])
        assertEquals(48_000L, bypassCounts[96_000])
        assertEquals(48_000L, bypassCounts[192_000])
        assertEquals(bypassCounts, activeCounts)
    }

    @Test
    fun `streaming ID3v2 parser skips huge APIC art frame and decodes CP1251 Russian tags`() {
        val cp1251 = Charset.forName("windows-1251")
        val baos = ByteArrayOutputStream()

        fun writeFrame(id: String, payload: ByteArray) {
            baos.write(id.toByteArray(Charsets.ISO_8859_1))
            val len = payload.size
            baos.write((len ushr 24) and 0xFF)
            baos.write((len ushr 16) and 0xFF)
            baos.write((len ushr 8) and 0xFF)
            baos.write(len and 0xFF)
            baos.write(0); baos.write(0)
            baos.write(payload)
        }

        fun cp1251Frame(text: String): ByteArray = byteArrayOf(0x00) + text.toByteArray(cp1251)

        val fakeApic = ByteArray(120 * 1024) { (it and 0xFF).toByte() }
        writeFrame("APIC", fakeApic)
        writeFrame("TIT2", cp1251Frame("Звезда по имени Солнце"))
        writeFrame("TPE1", cp1251Frame("Кино"))
        writeFrame("TALB", cp1251Frame("Звезда"))
        writeFrame("TXXX", cp1251Frame("replaygain_track_gain\u0000-4.50 dB"))

        val body = baos.toByteArray()
        val header = ByteArray(10)
        header[0] = 'I'.code.toByte()
        header[1] = 'D'.code.toByte()
        header[2] = '3'.code.toByte()
        header[3] = 3
        header[6] = ((body.size ushr 21) and 0x7F).toByte()
        header[7] = ((body.size ushr 14) and 0x7F).toByte()
        header[8] = ((body.size ushr 7) and 0x7F).toByte()
        header[9] = (body.size and 0x7F).toByte()

        val t0 = System.nanoTime()
        val tags = Cp1251TagDecoder.readId3v2FromStream(ByteArrayInputStream(header + body))
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0

        assertEquals("Звезда по имени Солнце", tags.title)
        assertEquals("Кино", tags.artist)
        assertEquals("Звезда", tags.album)
        assertEquals(-4.5f, tags.replayGainTrackDb ?: 0f, 0.01f)
        println("JVM_BENCH: Streaming ID3v2 parse (120 KB APIC skipped) took ${"%.2f".format(elapsedMs)} ms")
    }

    @Test
    fun `queueInput outputs audible bit-exact 16-bit PCM in bypass and non-zero samples when DSP active`() {
        val dsp = SavageDspProcessor()
        val format16 = AudioFormat(44100, 2, C.ENCODING_PCM_16BIT)
        dsp.configure(format16)
        dsp.flush()

        val frames = 256
        val input = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
        val expected = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * 440.0 * i / 44100.0) * 16000.0).toInt().toShort()
            input.putShort(s); input.putShort(s)
            expected[i * 2] = s; expected[i * 2 + 1] = s
        }
        input.flip()

        dsp.updateSettings(DspSettings())
        dsp.queueInput(input)
        val bypassOut = dsp.output
        assertEquals(frames * 4, bypassOut.remaining())
        for (i in expected.indices) {
            assertEquals("16-bit bypass mismatch at $i", expected[i], bypassOut.short)
        }

        input.rewind()
        dsp.updateSettings(DspSettings(exciterEnabled = true, exciterAmount = 0.5f, limiterEnabled = true))
        dsp.queueInput(input)
        val wetOut = dsp.output
        assertEquals(frames * 4, wetOut.remaining())
        var maxAbs = 0
        while (wetOut.hasRemaining()) {
            val v = abs(wetOut.short.toInt())
            if (v > maxAbs) maxAbs = v
        }
        assertTrue("Expected audible non-zero 16-bit DSP output, got maxAbs=$maxAbs", maxAbs > 5000)
    }

    @Test
    fun `queueInput outputs audible bit-exact Float PCM in bypass and non-zero samples when DSP active`() {
        val dsp = SavageDspProcessor()
        val formatF = AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT)
        dsp.configure(formatF)
        dsp.flush()

        val frames = 256
        val input = ByteBuffer.allocateDirect(frames * 8).order(ByteOrder.nativeOrder())
        val expected = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * 440.0 * i / 48000.0) * 0.5).toFloat()
            input.putFloat(s); input.putFloat(s)
            expected[i * 2] = s; expected[i * 2 + 1] = s
        }
        input.flip()

        dsp.updateSettings(DspSettings())
        dsp.queueInput(input)
        val bypassOut = dsp.output
        assertEquals(frames * 8, bypassOut.remaining())
        for (i in expected.indices) {
            assertEquals(expected[i], bypassOut.float, 0.0f)
        }

        input.rewind()
        dsp.updateSettings(DspSettings(virtualBassEnabled = true, virtualBassAmount = 0.6f, limiterEnabled = true))
        dsp.queueInput(input)
        val wetOut = dsp.output
        assertEquals(frames * 8, wetOut.remaining())
        var maxAbs = 0f
        while (wetOut.hasRemaining()) {
            val v = abs(wetOut.float)
            if (v > maxAbs) maxAbs = v
        }
        assertTrue("Expected audible non-zero float DSP output, got maxAbs=$maxAbs", maxAbs > 0.2f)
    }
}
