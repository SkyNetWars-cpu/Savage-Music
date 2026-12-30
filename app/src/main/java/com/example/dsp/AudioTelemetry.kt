package com.example.dsp

import androidx.compose.runtime.Immutable
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Fully immutable audio telemetry snapshot published to Compose UI.
 * Because every field and backing array belongs exclusively to this snapshot once published,
 * UI Canvas rendering can never observe partially overwritten data from the worker thread.
 */
@Immutable
class AudioTelemetrySnapshot(
    val sequenceId: Long = 0L,
    val spectrumOut: FloatArray = FloatArray(AudioTelemetryBus.SPECTRUM_BINS),
    val spectrumIn: FloatArray = FloatArray(AudioTelemetryBus.SPECTRUM_BINS),
    val waveformL: FloatArray = FloatArray(AudioTelemetryBus.WAVEFORM_POINTS),
    val waveformR: FloatArray = FloatArray(AudioTelemetryBus.WAVEFORM_POINTS),
    val rmsL: Float = 0f,
    val rmsR: Float = 0f,
    val peakDbMax: Float = -60f,
    val rmsDbL: Float = -60f,
    val rmsDbR: Float = -60f,
    val correlation: Float = 1f,
    val gainReductionDb: Float = 0f,
    val sampleRateHz: Int = 44100,
    val timestampMs: Long = 0L,
)

/**
 * Thread-safe, wait-free audio telemetry pipeline:
 *
 * Audio Thread  --[lock-free SPSC ring buffer, zero alloc]-->  Single Worker Thread  --[immutable snapshot]-->  Compose UI
 *
 * Strict single-writer ownership guarantees:
 * - Audio thread writes ONLY: ringInL/R, ringOutL/R, writeIdx, currentSampleRate, latestGainReductionDb.
 * - Worker thread writes ONLY: readIdx, frameFill, workInL/R, workOutL/R, fftReal/Imag, smoothSpecOut/In, latest.
 * - Control calls (publishSilence / releaseConsumer) NEVER mutate worker-owned state directly;
 *   they set AtomicBoolean command flags and unpark the worker so all resets execute race-free on one thread.
 */
class TelemetryPipeline(
    private val autoStartWorker: Boolean = true,
) {
    private val ringInL = FloatArray(RING_CAPACITY)
    private val ringInR = FloatArray(RING_CAPACITY)
    private val ringOutL = FloatArray(RING_CAPACITY)
    private val ringOutR = FloatArray(RING_CAPACITY)
    private val writeIdx = AtomicLong(0L)
    private val readIdx = AtomicLong(0L)

    @Volatile private var currentSampleRate = 44100
    @Volatile private var latestGainReductionDb = 0f

    // Consumer ref-count & cross-thread control flags (never touch worker state directly).
    private val activeConsumers = AtomicInteger(0)
    private val pendingReset = AtomicBoolean(false)
    private val pendingSilence = AtomicBoolean(false)
    private val isShutdown = AtomicBoolean(false)

    @Volatile private var workerThread: Thread? = null
    private val workerLock = Any()

    // Diagnostics counters
    private val droppedFrames = AtomicLong(0L)
    private val pushedSamples = AtomicLong(0L)

    // Published immutable snapshot sequence (updated exclusively by worker thread).
    private val sequenceCounter = AtomicLong(0L)
    private val silentSnapshot = AudioTelemetrySnapshot()
    val latest = AtomicReference(silentSnapshot)

    // Worker-owned scratch arrays (NEVER accessed by audio thread or UI thread).
    private val workInL = FloatArray(FFT_SIZE)
    private val workInR = FloatArray(FFT_SIZE)
    private val workOutL = FloatArray(FFT_SIZE)
    private val workOutR = FloatArray(FFT_SIZE)
    private val fftReal = FloatArray(FFT_SIZE)
    private val fftImag = FloatArray(FFT_SIZE)
    private val smoothSpecOut = FloatArray(AudioTelemetryBus.SPECTRUM_BINS)
    private val smoothSpecIn = FloatArray(AudioTelemetryBus.SPECTRUM_BINS)
    private var frameFill = 0
    private var lastPublishNs = 0L

    @Volatile
    var isAnalysisEnabled: Boolean = false
        private set

    fun acquireConsumer() {
        val count = activeConsumers.incrementAndGet()
        isAnalysisEnabled = count > 0
        if (autoStartWorker && !isShutdown.get()) {
            ensureWorkerStarted()
            workerThread?.let { LockSupport.unpark(it) }
        }
    }

    fun releaseConsumer() {
        val count = activeConsumers.updateAndGet { cur -> (cur - 1).coerceAtLeast(0) }
        isAnalysisEnabled = count > 0
        if (!isAnalysisEnabled) {
            pendingReset.set(true)
            workerThread?.let { LockSupport.unpark(it) }
        }
    }

    fun activeConsumerCount(): Int = activeConsumers.get()
    fun getDroppedFrameCount(): Long = droppedFrames.get()
    fun getPushedSampleCount(): Long = pushedSamples.get()

    /**
     * Wait-free, zero-allocation push called exclusively from the audio thread.
     * Drops silently if analysis is inactive or if the ring buffer is momentarily full.
     */
    fun pushSample(
        inL: Float,
        inR: Float,
        outL: Float,
        outR: Float,
        limiterGainReductionDb: Float,
        sampleRateHz: Int,
    ) {
        if (!isAnalysisEnabled) return
        currentSampleRate = sampleRateHz
        latestGainReductionDb = limiterGainReductionDb

        val w = writeIdx.get()
        val r = readIdx.get()
        if (w - r >= RING_CAPACITY) {
            droppedFrames.incrementAndGet()
            return
        }
        val idx = (w and RING_MASK.toLong()).toInt()
        ringInL[idx] = inL
        ringInR[idx] = inR
        ringOutL[idx] = outL
        ringOutR[idx] = outR
        writeIdx.lazySet(w + 1L)
        pushedSamples.lazySet(pushedSamples.get() + 1L)
    }

    /** Called once per audio buffer to wake the parked worker when enough samples accumulated. */
    fun notifySamplesAvailable() {
        if (!isAnalysisEnabled) return
        val w = writeIdx.get()
        val r = readIdx.get()
        if (w - r >= FFT_SIZE) {
            workerThread?.let { LockSupport.unpark(it) }
        }
    }

    /**
     * Requests a silence snapshot & ring reset on the worker thread.
     * Safe to call from any thread (UI / PlaybackManager / tests) without racing the worker.
     */
    fun publishSilence() {
        pendingSilence.set(true)
        pendingReset.set(true)
        val wt = workerThread
        if (wt != null) {
            LockSupport.unpark(wt)
        } else if (!autoStartWorker) {
            // Single-threaded test mode with no live worker running.
            drainAndAnalyzeSingleThreaded(forcePublish = true)
        } else {
            // No worker has ever started yet: publish a fresh immutable silent snapshot directly.
            val seq = sequenceCounter.incrementAndGet()
            latest.set(
                AudioTelemetrySnapshot(
                    sequenceId = seq,
                    sampleRateHz = currentSampleRate,
                    timestampMs = System.currentTimeMillis(),
                )
            )
            pendingSilence.set(false)
            pendingReset.set(false)
        }
    }

    fun resetCountersForTest() {
        droppedFrames.set(0L)
        pushedSamples.set(0L)
    }

    private fun ensureWorkerStarted() {
        if (workerThread != null) return
        synchronized(workerLock) {
            if (workerThread != null) return
            val thread = Thread({ runWorkerLoop() }, "SavageTelemetryWorker").apply {
                isDaemon = true
                priority = (Thread.NORM_PRIORITY - 1).coerceAtLeast(Thread.MIN_PRIORITY)
                start()
            }
            workerThread = thread
        }
    }

    private fun runWorkerLoop() {
        while (!isShutdown.get()) {
            val handledControl = processPendingControlFlags()
            if (!isAnalysisEnabled) {
                if (!handledControl) {
                    LockSupport.parkNanos(IDLE_PARK_NS)
                }
                continue
            }
            val produced = drainAndAnalyzeInternal(forcePublish = false)
            if (!produced && !handledControl) {
                LockSupport.parkNanos(ACTIVE_PARK_NS)
            }
        }
    }

    /** Exposed ONLY for isolated unit tests created with autoStartWorker = false. */
    internal fun drainAndAnalyzeSingleThreaded(forcePublish: Boolean = true): Boolean {
        check(!autoStartWorker) {
            "Do not call drainAndAnalyzeSingleThreaded when live worker thread is active"
        }
        val handled = processPendingControlFlags()
        return drainAndAnalyzeInternal(forcePublish = forcePublish) || handled
    }

    /**
     * Executed exclusively by the single worker thread (or single-threaded test owner).
     * Processes pending silence/reset commands atomically before reading new samples.
     */
    private fun processPendingControlFlags(): Boolean {
        val doSilence = pendingSilence.getAndSet(false)
        val doReset = pendingReset.getAndSet(false)
        if (!doSilence && !doReset) return false

        smoothSpecOut.fill(0f)
        smoothSpecIn.fill(0f)
        frameFill = 0
        // Only the worker advances readIdx (strict single-writer invariant).
        readIdx.lazySet(writeIdx.get())

        if (doSilence) {
            val seq = sequenceCounter.incrementAndGet()
            latest.set(
                AudioTelemetrySnapshot(
                    sequenceId = seq,
                    sampleRateHz = currentSampleRate,
                    timestampMs = System.currentTimeMillis(),
                )
            )
            lastPublishNs = System.nanoTime()
        }
        return true
    }

    private fun drainAndAnalyzeInternal(forcePublish: Boolean): Boolean {
        var w = writeIdx.get()
        var r = readIdx.get()
        if (w <= r) return false

        // Keep latency bounded if worker fell behind > 4 FFT windows.
        if (w - r > FFT_SIZE * 4) {
            r = w - FFT_SIZE
            frameFill = 0
        }

        var produced = false
        while (r < w) {
            val idx = (r and RING_MASK.toLong()).toInt()
            workInL[frameFill] = ringInL[idx]
            workInR[frameFill] = ringInR[idx]
            workOutL[frameFill] = ringOutL[idx]
            workOutR[frameFill] = ringOutR[idx]
            frameFill++
            r++

            if (frameFill == FFT_SIZE) {
                frameFill = 0
                val nowNs = System.nanoTime()
                val shouldPublish = forcePublish || (nowNs - lastPublishNs >= MIN_PUBLISH_INTERVAL_NS)
                if (shouldPublish) {
                    computeAndPublishImmutableSnapshot()
                    lastPublishNs = nowNs
                    produced = true
                }
                w = writeIdx.get()
                if (w - r > FFT_SIZE) {
                    r = w - FFT_SIZE
                }
            }
        }
        readIdx.lazySet(r)
        return produced
    }

    private fun computeAndPublishImmutableSnapshot() {
        var sumSqL = 0.0
        var sumSqR = 0.0
        var cross = 0.0
        var maxPeak = 0f

        for (i in 0 until FFT_SIZE) {
            val ol = workOutL[i]
            val or = workOutR[i]
            val al = abs(ol)
            val ar = abs(or)
            if (al > maxPeak) maxPeak = al
            if (ar > maxPeak) maxPeak = ar
            sumSqL += ol * ol
            sumSqR += or * or
            cross += ol * or
        }

        val rmsL = sqrt(sumSqL / FFT_SIZE).toFloat()
        val rmsR = sqrt(sumSqR / FFT_SIZE).toFloat()
        val denom = sqrt(sumSqL * sumSqR)
        val corr = if (denom > 1e-9) (cross / denom).toFloat().coerceIn(-1f, 1f) else 1f

        val outSpectrum = FloatArray(AudioTelemetryBus.SPECTRUM_BINS)
        val inSpectrum = FloatArray(AudioTelemetryBus.SPECTRUM_BINS)
        computeSpectrum(workOutL, workOutR, smoothSpecOut, outSpectrum)
        computeSpectrum(workInL, workInR, smoothSpecIn, inSpectrum)

        val waveL = FloatArray(AudioTelemetryBus.WAVEFORM_POINTS)
        val waveR = FloatArray(AudioTelemetryBus.WAVEFORM_POINTS)
        val stride = FFT_SIZE / AudioTelemetryBus.WAVEFORM_POINTS
        for (i in 0 until AudioTelemetryBus.WAVEFORM_POINTS) {
            val srcIdx = i * stride
            waveL[i] = workOutL[srcIdx]
            waveR[i] = workOutR[srcIdx]
        }

        val seq = sequenceCounter.incrementAndGet()
        latest.set(
            AudioTelemetrySnapshot(
                sequenceId = seq,
                spectrumOut = outSpectrum,
                spectrumIn = inSpectrum,
                waveformL = waveL,
                waveformR = waveR,
                rmsL = rmsL,
                rmsR = rmsR,
                peakDbMax = linearToDb(maxPeak),
                rmsDbL = linearToDb(rmsL),
                rmsDbR = linearToDb(rmsR),
                correlation = corr,
                gainReductionDb = latestGainReductionDb,
                sampleRateHz = currentSampleRate,
                timestampMs = System.currentTimeMillis(),
            )
        )
    }

    private fun computeSpectrum(
        srcL: FloatArray,
        srcR: FloatArray,
        smoothed: FloatArray,
        dest: FloatArray,
    ) {
        for (i in 0 until FFT_SIZE) {
            fftReal[i] = (srcL[i] + srcR[i]) * 0.5f * hann[i]
            fftImag[i] = 0f
        }
        fftInPlace(fftReal, fftImag)

        for (b in 0 until AudioTelemetryBus.SPECTRUM_BINS) {
            val start = binStart[b]
            val end = binEnd[b]
            var magSum = 0f
            for (k in start until end) {
                val re = fftReal[k]
                val im = fftImag[k]
                magSum += sqrt(re * re + im * im)
            }
            val mag = magSum / (end - start).coerceAtLeast(1)
            val norm = (linearToDb(mag / 24f) + 60f) / 60f
            val clamped = norm.coerceIn(0f, 1f)
            val prev = smoothed[b]
            val next = if (clamped > prev) {
                prev * 0.35f + clamped * 0.65f
            } else {
                prev * 0.80f + clamped * 0.20f
            }
            smoothed[b] = next
            dest[b] = next
        }
    }

    private fun fftInPlace(real: FloatArray, imag: FloatArray) {
        val n = real.size
        for (i in 0 until n) {
            val j = bitRev[i]
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        var stage = 0
        while (len <= n) {
            val half = len ushr 1
            val twOffset = stageOffsets[stage]
            var i = 0
            while (i < n) {
                for (j in 0 until half) {
                    val wRe = twiddleCos[twOffset + j]
                    val wIm = twiddleSin[twOffset + j]
                    val idx1 = i + j
                    val idx2 = idx1 + half
                    val uRe = real[idx1]
                    val uIm = imag[idx1]
                    val r2 = real[idx2]
                    val i2 = imag[idx2]
                    val vRe = r2 * wRe - i2 * wIm
                    val vIm = r2 * wIm + i2 * wRe
                    real[idx1] = uRe + vRe
                    imag[idx1] = uIm + vIm
                    real[idx2] = uRe - vRe
                    imag[idx2] = uIm - vIm
                }
                i += len
            }
            len = len shl 1
            stage++
        }
    }

    companion object {
        const val FFT_SIZE = 512
        private const val HALF_FFT = FFT_SIZE / 2
        const val RING_CAPACITY = 8192
        private const val RING_MASK = RING_CAPACITY - 1

        // Cap UI snapshot publication to ~30 Hz (allocated on worker thread only, zero audio-thread alloc).
        private const val MIN_PUBLISH_INTERVAL_NS = 33_000_000L
        private const val ACTIVE_PARK_NS = 16_000_000L
        private const val IDLE_PARK_NS = 120_000_000L

        private val hann = FloatArray(FFT_SIZE) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / (FFT_SIZE - 1)))).toFloat()
        }
        private val bitRev = IntArray(FFT_SIZE).also { table ->
            val bits = 9
            for (i in 0 until FFT_SIZE) {
                var x = i
                var r = 0
                for (b in 0 until bits) {
                    r = (r shl 1) or (x and 1)
                    x = x ushr 1
                }
                table[i] = r
            }
        }
        private val twiddleCos = FloatArray(FFT_SIZE)
        private val twiddleSin = FloatArray(FFT_SIZE)
        private val stageOffsets = IntArray(10)
        private val binStart = IntArray(AudioTelemetryBus.SPECTRUM_BINS)
        private val binEnd = IntArray(AudioTelemetryBus.SPECTRUM_BINS)

        init {
            var offset = 0
            var len = 2
            var stage = 0
            while (len <= FFT_SIZE) {
                val half = len ushr 1
                stageOffsets[stage] = offset
                val angStep = -2.0 * PI / len
                for (j in 0 until half) {
                    twiddleCos[offset + j] = cos(angStep * j).toFloat()
                    twiddleSin[offset + j] = sin(angStep * j).toFloat()
                }
                offset += half
                len = len shl 1
                stage++
            }
            for (b in 0 until AudioTelemetryBus.SPECTRUM_BINS) {
                val start = (2 + (b * b * 0.145).toInt()).coerceIn(1, HALF_FFT - 2)
                val end = (start + 1 + (b * 0.25).toInt()).coerceIn(start + 1, HALF_FFT - 1)
                binStart[b] = start
                binEnd[b] = end
            }
        }

        private fun linearToDb(linear: Float): Float {
            return if (linear <= 1e-4f) -60f else (20.0 * log10(linear.toDouble())).toFloat().coerceIn(-60f, 6f)
        }
    }
}

/**
 * Application-wide telemetry singleton delegating to a thread-safe [TelemetryPipeline].
 */
object AudioTelemetryBus {
    const val SPECTRUM_BINS = 40
    const val WAVEFORM_POINTS = 64

    val defaultPipeline = TelemetryPipeline(autoStartWorker = true)

    val latest: AtomicReference<AudioTelemetrySnapshot> get() = defaultPipeline.latest
    val isAnalysisEnabled: Boolean get() = defaultPipeline.isAnalysisEnabled

    fun acquireConsumer() = defaultPipeline.acquireConsumer()
    fun releaseConsumer() = defaultPipeline.releaseConsumer()
    fun activeConsumerCount(): Int = defaultPipeline.activeConsumerCount()
    fun getDroppedFrameCount(): Long = defaultPipeline.getDroppedFrameCount()
    fun pushSample(
        inL: Float,
        inR: Float,
        outL: Float,
        outR: Float,
        limiterGainReductionDb: Float,
        sampleRateHz: Int,
    ) = defaultPipeline.pushSample(inL, inR, outL, outR, limiterGainReductionDb, sampleRateHz)

    fun notifySamplesAvailable() = defaultPipeline.notifySamplesAvailable()
    fun publishSilence() = defaultPipeline.publishSilence()
}
