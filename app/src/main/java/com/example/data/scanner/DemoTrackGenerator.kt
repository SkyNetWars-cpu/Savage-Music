package com.example.data.scanner

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.R
import com.example.data.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Generates 3 crisp, stereo-rich 44.1 kHz 16-bit PCM WAV reference tracks on first run so users
 * without local files (or in preview/studio testing) can immediately play music, watch all
 * 6 visualizers react in real time, and audition every DSP effect (Exciter, Virtual Bass,
 * Crossfeed, Loudness, HRTF 3D, EQ, Tube Warmth, Attack, Stereo Width, Limiter).
 */
object DemoTrackGenerator {
    private const val SAMPLE_RATE = 44100
    private const val DURATION_SEC = 16

    suspend fun getOrCreateDemoTracks(context: Context): List<Track> = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "savage_reference_wav").apply { mkdirs() }
        val specs = listOf(
            DemoSpec(
                id = "ref_midnight_glass",
                fileName = "midnight_glass.wav",
                title = "Ночной обсидиан (Референс)",
                artist = "Savage Studio Lab",
                album = "Акустические тесты",
                artRes = R.drawable.img_cover_midnight_vinyl_1798621959045,
                style = 0,
            ),
            DemoSpec(
                id = "ref_velvet_tube",
                fileName = "velvet_tube.wav",
                title = "Ламповый триод (Тест сцены)",
                artist = "Savage Studio Lab",
                album = "Акустические тесты",
                artRes = R.drawable.img_cover_velvet_tube_1798621960339,
                style = 1,
            ),
            DemoSpec(
                id = "ref_arctic_pulse",
                fileName = "arctic_pulse.wav",
                title = "Кристальный бас (Тест DSP)",
                artist = "Savage Studio Lab",
                album = "Акустические тесты",
                artRes = R.drawable.img_cover_arctic_pulse_1798621959618,
                style = 2,
            ),
        )

        specs.map { spec ->
            val file = File(dir, spec.fileName)
            if (!file.exists() || file.length() < 44) {
                writeStereoWav(file, spec.style)
            }
            Track(
                id = spec.id,
                uri = Uri.fromFile(file).toString(),
                filePath = file.absolutePath,
                title = spec.title,
                artist = spec.artist,
                album = spec.album,
                folderName = "Референс DSP",
                folderPath = dir.absolutePath,
                durationMs = DURATION_SEC * 1000L,
                format = "WAV",
                bitrateKbps = 1411,
                sampleRateHz = SAMPLE_RATE,
                replayGainDb = -1.5f,
                sizeBytes = file.length(),
                artworkUri = null,
                bundledArtRes = spec.artRes,
                isDemo = true,
            )
        }
    }

    private data class DemoSpec(
        val id: String,
        val fileName: String,
        val title: String,
        val artist: String,
        val album: String,
        val artRes: Int,
        val style: Int,
    )

    private fun writeStereoWav(file: File, style: Int) {
        val totalFrames = SAMPLE_RATE * DURATION_SEC
        val dataSize = totalFrames * 4 // 2 ch * 16-bit
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataSize)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1) // PCM
            putShort(2) // stereo
            putInt(SAMPLE_RATE)
            putInt(SAMPLE_RATE * 4)
            putShort(4)
            putShort(16)
            put("data".toByteArray())
            putInt(dataSize)
        }

        // Musical chord progressions in Hz
        val chords = when (style) {
            0 -> arrayOf( // Am9 - Fmaj7 - Dm9 - Em7
                doubleArrayOf(110.0, 220.0, 261.63, 329.63, 493.88),
                doubleArrayOf(87.31, 174.61, 220.0, 261.63, 329.63),
                doubleArrayOf(73.42, 146.83, 220.0, 261.63, 329.63),
                doubleArrayOf(82.41, 164.81, 246.94, 293.66, 392.00),
            )
            1 -> arrayOf( // Warm jazz CMaj7 - Am7 - Dm7 - G9
                doubleArrayOf(130.81, 196.00, 246.94, 329.63, 392.00),
                doubleArrayOf(110.00, 196.00, 261.63, 329.63, 440.00),
                doubleArrayOf(73.42, 174.61, 220.00, 261.63, 349.23),
                doubleArrayOf(98.00, 196.00, 246.94, 293.66, 440.00),
            )
            else -> arrayOf( // Deep bass pulse Fm - Db - Ab - Eb
                doubleArrayOf(43.65, 87.31, 174.61, 261.63, 311.13),
                doubleArrayOf(69.30, 138.59, 207.65, 277.18, 349.23),
                doubleArrayOf(51.91, 103.83, 207.65, 261.63, 392.00),
                doubleArrayOf(77.78, 155.56, 233.08, 311.13, 466.16),
            )
        }

        val buf = ByteBuffer.allocate(4096 * 4).order(ByteOrder.LITTLE_ENDIAN)
        val bpm = when (style) {
            0 -> 96.0
            1 -> 84.0
            else -> 120.0
        }
        val beatSec = 60.0 / bpm

        FileOutputStream(file).use { out ->
            out.write(header.array())
            var written = 0
            for (i in 0 until totalFrames) {
                val t = i.toDouble() / SAMPLE_RATE.toDouble()
                val chordIdx = ((t / 4.0).toInt()) % chords.size
                val chord = chords[chordIdx]
                val chordPhase = (t % 4.0) / 4.0

                // Smooth fade in/out for seamless loop
                val loopEnv = when {
                    t < 0.08 -> t / 0.08
                    t > DURATION_SEC - 0.12 -> (DURATION_SEC - t) / 0.12
                    else -> 1.0
                }.coerceIn(0.0, 1.0)

                // Lush detuned stereo pad
                var padL = 0.0
                var padR = 0.0
                for (n in chord.indices) {
                    val f = chord[n]
                    val pan = (n - 2.0) * 0.25
                    val gL = 0.7 - pan * 0.35
                    val gR = 0.7 + pan * 0.35
                    val s1 = sin(2.0 * PI * f * t + n * 0.7)
                    val s2 = sin(2.0 * PI * (f * 1.0025) * t + n * 1.3) * 0.5
                    val voice = (s1 + s2) * (0.28 / (n * 0.45 + 1.0))
                    padL += voice * gL
                    padR += voice * gR
                }
                val padBreath = 0.68 + 0.32 * sin(2.0 * PI * 0.25 * t)
                padL *= padBreath
                padR *= padBreath

                // Punchy kick drum
                val beatPos = t % beatSec
                val kickFreq = 46.0 + 130.0 * exp(-beatPos * 26.0)
                val kickEnv = exp(-beatPos * (if (style == 2) 7.5 else 10.0))
                val kick = sin(2.0 * PI * kickFreq * beatPos) * kickEnv * (if (style == 2) 0.52 else 0.36)

                // Arpeggio / stereo pluck for exciter & transient shaper testing
                val stepSec = beatSec / 2.0
                val stepIdx = (t / stepSec).toInt()
                val stepPos = t % stepSec
                val arpFreq = chord[(stepIdx % chord.size)] * (if (style == 1) 2.0 else 4.0)
                val arpEnv = exp(-stepPos * 14.0)
                val arpSig = (sin(2.0 * PI * arpFreq * stepPos) + 0.35 * sin(4.0 * PI * arpFreq * stepPos)) * arpEnv * 0.16
                val arpPan = sin(stepIdx * 1.2)
                val arpL = arpSig * (0.5 - arpPan * 0.42)
                val arpR = arpSig * (0.5 + arpPan * 0.42)

                // Crisp subtle hi-hat air (pseudo noise via summed high sines)
                val hatPos = (t + stepSec * 0.5) % stepSec
                val hatEnv = exp(-hatPos * 42.0)
                val hat = (
                    sin(2.0 * PI * 6840.0 * t) +
                    sin(2.0 * PI * 9130.0 * t) +
                    sin(2.0 * PI * 11920.0 * t) +
                    sin(2.0 * PI * 14370.0 * t)
                ) * 0.022 * hatEnv

                val chordAccent = 0.85 + 0.15 * sin(PI * chordPhase)
                val l = ((padL * chordAccent + kick + arpL + hat * 0.9) * loopEnv * 0.65).coerceIn(-0.98, 0.98)
                val r = ((padR * chordAccent + kick + arpR + hat * 1.1) * loopEnv * 0.65).coerceIn(-0.98, 0.98)

                buf.putShort((l * 32767.0).toInt().toShort())
                buf.putShort((r * 32767.0).toInt().toShort())
                written++
                if (written == 4096) {
                    out.write(buf.array(), 0, buf.position())
                    buf.clear()
                    written = 0
                }
            }
            if (written > 0) {
                out.write(buf.array(), 0, buf.position())
            }
        }
    }

    fun resolveDisplayName(context: Context, uri: Uri): String {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: uri.lastPathSegment ?: "Аудиофайл"
        } catch (_: Exception) {
            uri.lastPathSegment ?: "Аудиофайл"
        }
    }
}
