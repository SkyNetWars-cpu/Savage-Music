package com.example.dsp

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
 * Immutable-by-convention view over a triple-buffered telemetry slot.
 * Arrays are owned by AudioTelemetryBus's 3-slot pool so steady-state updates
 * perform zero heap allocations on either the audio or worker thread.
 */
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
) {
    /** Mutable backing fields written exclusively by the single worker thread into an inactive slot. */
    @Volatile var mutableSequenceId: Long = sequenceId
        internal set
    @Volatile var mutableRmsL: Float = rmsL
        internal set
    @Volatile var mutableRmsR: Float = rmsR
        internal set
    @Volatile var mutablePeakDbMax: Float = peakDbMax
        internal set
    @Volatile var mutableRmsDbL: Float = rmsDbL
        internal set
    @Volatile var mutableRmsDbR: Float = rmsDbR
        internal set
    @Volatile var mutableCorrelation: Float = correlation
        internal set
    @Volatile var mutableGainReductionDb: Float = gainReductionDb
        internal set
    @Volatile var mutableSampleRateHz: Int = sampleRateHz
        internal set
    @Volatile var mutableTimestampMs: Long = timestampMs
        internal set
}

/**
 * Zero-allocation, non-blocking audio telemetry pipeline:
 *
 * Audio Thread  --[lock-free SPSC ring buffer]-->  Daemon Worker Thread  --[triple buffer]-->  Compose UI
 *
 * - Audio thread only stores 4 primitive floats and increments a write cursor (wait-free, never blocks, never allocates).
 * - Heavy FFT (2x 512-pt with precomputed twiddle tables), RMS, Peak, Stereo Correlation and smoothing
 *   run exclusively on a low-priority background daemon thread.
 * - When no UI consumers are attached (paused or app backgrounded/stopped), analysis halts completely
 *   and the worker thread parks with zero CPU usage.
 */
object AudioTelemetryBus {
    const val SPECTRUM_BINS = 40
    const val WAVEFORM_POINTS = 64
    private const val FFT_SIZE = 512
    private const val HALF_FFT = FFT_SIZE / 2

    // Power-of-two capacity (~185 ms at 44.1 kHz) so masking replaces modulo.
    private const val RING_CAPACITY = 8192
    private const val RING_MASK = RING_CAPACITY - 1

    // SPSC ring buffer arrays (written by audio thread, read by worker thread).
    private val ringInL = FloatArray(RING_CAPACITY)
    private val ringInR = FloatArray(RING_CAPACITY)
    private val ringOutL = FloatArray(RING_CAPACITY)
    private val ringOutR = FloatArray(RING_CAPACITY)
    private val writeIdx = AtomicLong(0L)
    private val readIdx = AtomicLong(0L)

    @Volatile private var currentSampleRate = 44100
    @Volatile private var latestGainReductionDb = 0f

    // Consumer ref-count: worker only runs FFT when at least one foreground UI consumer is active.
    private val activeConsumers = AtomicInteger(0)
    @Volatile private var workerThread: Thread? = null
    private val workerLock = Any()

    // Dropped/skipped frames counter (diagnostics only).
    private val droppedFrames = AtomicLong(0L)

    // Triple-buffered snapshot slots (no allocations after class init).
    private val slots = Array(3) { AudioTelemetrySnapshot() }
    private var nextSlotIdx = 0
    private val sequenceCounter = AtomicLong(1L)

    private val silentSnapshot = AudioTelemetrySnapshot()
    val latest = AtomicReference(silentSnapshot)

    // Precomputed FFT & Hann window tables (zero trig in hot loops).
    private val hann = FloatArray(FFT_SIZE) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / (FFT_SIZE - 1)))).toFloat()
    }
    private val bitRev = IntArray(FFT_SIZE).also { table ->
        val bits = 9 // log2(512)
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
    // Twiddle factors for butterfly stages len = 2, 4, 8, ..., 512 (total half-size entries = 511)
    private val twiddleCos = FloatArray(FFT_SIZE)
    private val twiddleSin = FloatArray(FFT_SIZE)
    private val stageOffsets = IntArray(10)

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
    }

    // Worker-owned scratch arrays (never touched by audio or UI threads).
    private val workInL = FloatArray(FFT_SIZE)
    private val workInR = FloatArray(FFT_SIZE)
    private val workOutL = FloatArray(FFT_SIZE)
    private val workOutR = FloatArray(FFT_SIZE)
    private val fftReal = FloatArray(FFT_SIZE)
    private val fftImag = FloatArray(FFT_SIZE)
    private val smoothSpecOut = FloatArray(SPECTRUM_BINS)
    private val smoothSpecIn = FloatArray(SPECTRUM_BINS)
    private var frameFill = 0

    // Precomputed logarithmic bin boundaries for mapping 256 FFT bins -> 40 display bands.
    private val binStart = IntArray(SPECTRUM_BINS)
    private val binEnd = IntArray(SPECTRUM_BINS)

    init {
        for (b in 0 until SPECTRUM_BINS) {
            val start = (2 + (b * b * 0.145).toInt()).coerceIn(1, HALF_FFT - 2)
            val end = (start + 1 + (b * 0.25).toInt()).coerceIn(start + 1, HALF_FFT - 1)
            binStart[b] = start
            binEnd[b] = end
        }
    }

    /** True only when at least one foreground UI visualizer/analyzer is actively observing telemetry. */
    @Volatile
    var isAnalysisEnabled: Boolean = false
        private set

    fun acquireConsumer() {
        val count = activeConsumers.incrementAndGet()
        isAnalysisEnabled = count > 0
        ensureWorkerStarted()
        workerThread?.let { LockSupport.unpark(it) }
    }

    fun releaseConsumer() {
        val count = activeConsumers.decrementAndGet().coerceAtLeast(0)
        if (activeConsumers.get() < 0) activeConsumers.set(0)
        isAnalysisEnabled = count > 0
        if (!isAnalysisEnabled) {
            // Reset ring read cursor so stale samples aren't analyzed when resuming.
            readIdx.set(writeIdx.get())
            frameFill = 0
        }
    }

    fun activeConsumerCount(): Int = activeConsumers.get()
    fun getDroppedFrameCount(): Long = droppedFrames.get()

    /**
     * Wait-free, zero-allocation push called from the real-time ExoPlayer audio thread.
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
    }

    /**
     * Called in bulk once per audio buffer by SavageDspProcessor to wake the parked worker
     * without paying wake cost on every single sample.
     */
    fun notifySamplesAvailable() {
        if (!isAnalysisEnabled) return
        val w = writeIdx.get()
        val r = readIdx.get()
        if (w - r >= FFT_SIZE) {
            workerThread?.let { LockSupport.unpark(it) }
        }
    }

    fun publishSilence() {
        smoothSpecOut.fill(0f)
        smoothSpecIn.fill(0f)
        frameFill = 0
        readIdx.set(writeIdx.get())
        val seq = sequenceCounter.incrementAndGet()
        val slot = slots[nextSlotIdx]
        nextSlotIdx = (nextSlotIdx + 1) % slots.size
        slot.spectrumOut.fill(0f)
        slot.spectrumIn.fill(0f)
        slot.waveformL.fill(0f)
        slot.waveformR.fill(0f)
        slot.mutableSequenceId = seq
        slot.mutableRmsL = 0f
        slot.mutableRmsR = 0f
        slot.mutablePeakDbMax = -60f
        slot.mutableRmsDbL = -60f
        slot.mutableRmsDbR = -60f
        slot.mutableCorrelation = 1f
        slot.mutableGainReductionDb = 0f
        slot.mutableSampleRateHz = currentSampleRate
        slot.mutableTimestampMs = System.currentTimeMillis()
        latest.set(slot)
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
        while (true) {
            if (!isAnalysisEnabled) {
                LockSupport.parkNanos(120_000_000L) // 120 ms idle sleep when no consumer attached
                continue
            }

            val processed = drainAndAnalyze()
            if (!processed) {
                LockSupport.parkNanos(16_000_000L) // ~16 ms poll while waiting for next FFT block
            }
        }
    }

    /** Exposed for unit tests to drive worker analysis deterministically without sleeping. */
    internal fun drainAndAnalyze(): Boolean {
        var w = writeIdx.get()
        var r = readIdx.get()
        if (w <= r) return false

        // If worker fell far behind (> 2048 samples), jump to the latest FFT window to stay real-time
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
                computeAndPublishSlot()
                produced = true
                // Only publish the newest frame if multiple blocks queued up
                w = writeIdx.get()
                if (w - r > FFT_SIZE) {
                    r = w - FFT_SIZE
                }
            }
        }
        readIdx.lazySet(r)
        return produced
    }

    private fun computeAndPublishSlot() {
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

        val slot = slots[nextSlotIdx]
        nextSlotIdx = (nextSlotIdx + 1) % slots.size

        computeSpectrum(workOutL, workOutR, smoothSpecOut, slot.spectrumOut)
        computeSpectrum(workInL, workInR, smoothSpecIn, slot.spectrumIn)

        val stride = FFT_SIZE / WAVEFORM_POINTS
        for (i in 0 until WAVEFORM_POINTS) {
            val srcIdx = i * stride
            slot.waveformL[i] = workOutL[srcIdx]
            slot.waveformR[i] = workOutR[srcIdx]
        }

        slot.mutableSequenceId = sequenceCounter.incrementAndGet()
        slot.mutableRmsL = rmsL
        slot.mutableRmsR = rmsR
        slot.mutablePeakDbMax = linearToDb(maxPeak)
        slot.mutableRmsDbL = linearToDb(rmsL)
        slot.mutableRmsDbR = linearToDb(rmsR)
        slot.mutableCorrelation = corr
        slot.mutableGainReductionDb = latestGainReductionDb
        slot.mutableSampleRateHz = currentSampleRate
        slot.mutableTimestampMs = System.currentTimeMillis()
        latest.set(slot)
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

        for (b in 0 until SPECTRUM_BINS) {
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
        // Bit-reversal permutation using precomputed table
        for (i in 0 until n) {
            val j = bitRev[i]
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        // Cooley-Tukey radix-2 butterflies with precomputed twiddle factors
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

    private fun linearToDb(linear: Float): Float {
        return if (linear <= 1e-4f) -60f else (20.0 * log10(linear.toDouble())).toFloat().coerceIn(-60f, 6f)
    }
}
