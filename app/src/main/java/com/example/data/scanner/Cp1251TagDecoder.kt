package com.example.data.scanner

import android.content.Context
import android.net.Uri
import java.io.BufferedInputStream
import java.io.InputStream
import java.nio.charset.Charset
import kotlin.math.min

/**
 * Decodes legacy Windows-1251 (CP1251) Russian tags and repairs common ID3 mojibake
 * (where CP1251 bytes were mistakenly read as ISO-8859-1 / Latin-1, e.g. "Àëëà Ïóãà÷¸âà").
 *
 * Optimized for large libraries:
 * - Streaming ID3v2 parser skips huge APIC/GEOB/PRIV payloads without allocating 512 KB buffers.
 * - Compares 4-byte frame IDs directly (zero String allocation per skipped frame).
 * - Pure-ASCII fast paths avoid unnecessary CP1251/UTF-8 decoding and Cyrillic scoring.
 * - Hoisted Regex & format Set eliminate per-track object allocations.
 */
object Cp1251TagDecoder {
    private val cp1251: Charset = Charset.forName("windows-1251")
    private val iso88591: Charset = Charsets.ISO_8859_1
    private val utf8: Charset = Charsets.UTF_8

    private val REPLAY_GAIN_REGEX = Regex("""([+-]?\d+(?:\.\d+)?)\s*dB""", RegexOption.IGNORE_CASE)
    private val KNOWN_FORMATS = setOf("FLAC", "WAV", "OGG", "OPUS", "MP3", "M4A", "AAC")

    private const val MAX_HEADER_SCAN_BYTES = 512 * 1024
    private const val MAX_TEXT_FRAME_BYTES = 4096
    private const val MAX_TXXX_FRAME_BYTES = 2048
    private const val EARLY_STOP_AFTER_CORE_BYTES = 64 * 1024

    // Pre-encoded ASCII 4-byte IDs
    private const val ID_TIT2 = ('T'.code shl 24) or ('I'.code shl 16) or ('T'.code shl 8) or '2'.code
    private const val ID_TPE1 = ('T'.code shl 24) or ('P'.code shl 16) or ('E'.code shl 8) or '1'.code
    private const val ID_TALB = ('T'.code shl 24) or ('A'.code shl 16) or ('L'.code shl 8) or 'B'.code
    private const val ID_TXXX = ('T'.code shl 24) or ('X'.code shl 16) or ('X'.code shl 8) or 'X'.code

    data class ParsedId3Tags(
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val replayGainTrackDb: Float? = null,
    )

    /**
     * Repairs a String that may contain CP1251 bytes decoded as ISO-8859-1 (mojibake).
     * Never alters clean Cyrillic, clean ASCII, or valid Unicode strings.
     */
    fun fixMojibake(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val trimmed = raw.trim().trim('\u0000')
        if (trimmed.isEmpty()) return ""

        // Fast-path: pure ASCII strings never contain mojibake.
        var hasNonAscii = false
        var cyrillicCount = 0
        var extendedLatinCount = 0
        var allFitsByte = true
        for (i in 0 until trimmed.length) {
            val code = trimmed[i].code
            if (code >= 0x80) {
                hasNonAscii = true
                if (code > 0xFF) allFitsByte = false
                when {
                    code in 0x0400..0x04FF -> cyrillicCount++
                    code in 0x00C0..0x00FF || code == 0x00A8 || code == 0x00B8 -> extendedLatinCount++
                }
            }
        }
        if (!hasNonAscii) return trimmed

        if (cyrillicCount == 0 && extendedLatinCount >= 2 && allFitsByte) {
            val bytes = trimmed.toByteArray(iso88591)
            val asCp1251 = String(bytes, cp1251).trim()
            val cpScore = scoreCyrillicText(asCp1251)
            val asUtf8 = runCatching { String(bytes, utf8).trim() }.getOrDefault("")
            val utfScore = scoreCyrillicText(asUtf8)
            if (utfScore > cpScore && utfScore >= 2) return asUtf8
            if (cpScore >= 2) return asCp1251
        }
        return trimmed
    }

    /**
     * Heuristic scoring for natural Russian/Ukrainian/Belarusian text.
     */
    internal fun scoreCyrillicText(text: String): Int {
        var score = 0
        for (i in 0 until text.length) {
            val ch = text[i]
            when {
                ch in '\u0410'..'\u044F' || ch == 'Ё' || ch == 'ё' -> score += 2
                ch.isLetterOrDigit() || ch == ' ' || ch == '-' || ch == '.' || ch == '(' || ch == ')' -> {}
                ch == '\uFFFD' -> score -= 5
                ch in '\u0400'..'\u040F' || ch in '\u0450'..'\u04FF' -> score -= 1
            }
        }
        return score
    }

    /**
     * Reads ID3v2.3/v2.4 frames (and ReplayGain TXXX frames) directly from a Content Uri.
     */
    fun readId3v2FromUri(context: Context, uri: Uri): ParsedId3Tags {
        return try {
            context.contentResolver.openInputStream(uri)?.use { raw ->
                readId3v2FromStream(if (raw is BufferedInputStream) raw else BufferedInputStream(raw, 8192))
            } ?: ParsedId3Tags()
        } catch (_: Exception) {
            ParsedId3Tags()
        }
    }

    /**
     * Streaming frame-by-frame ID3v2 parser:
     * Skips APIC album art and irrelevant frames directly on the stream without buffering them into RAM.
     */
    fun readId3v2FromStream(stream: InputStream): ParsedId3Tags {
        val header = ByteArray(10)
        if (readFully(stream, header, 10) < 10) return ParsedId3Tags()
        if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) {
            return ParsedId3Tags()
        }
        val majorVersion = header[3].toInt() and 0xFF
        val flags = header[5].toInt() and 0xFF
        val rawTagSize = synchsafeToInt(header, 6)
        if (rawTagSize <= 0) return ParsedId3Tags()
        val tagLimit = rawTagSize.coerceAtMost(MAX_HEADER_SCAN_BYTES)

        val frameHeader = ByteArray(10)
        var scratch = ByteArray(512)
        var consumed = 0

        // Skip ID3v2 extended header if present (bit 6)
        if ((flags and 0x40) != 0) {
            if (readFully(stream, frameHeader, 4) < 4) return ParsedId3Tags()
            val extSize = if (majorVersion >= 4) synchsafeToInt(frameHeader, 0) else bigEndianToInt(frameHeader, 0)
            val skipExt = (extSize - if (majorVersion >= 4) 4 else 0).coerceAtLeast(0)
            if (consumed + 4 + skipExt > tagLimit) return ParsedId3Tags()
            if (!skipFully(stream, skipExt.toLong())) return ParsedId3Tags()
            consumed += 4 + skipExt
        }

        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var rgDb: Float? = null
        var metadataBytesRead = 0

        while (consumed + 10 <= tagLimit) {
            if (readFully(stream, frameHeader, 10) < 10) break
            consumed += 10

            // Padding zero bytes mark end of ID3 frames
            if (frameHeader[0] == 0.toByte() && frameHeader[1] == 0.toByte() &&
                frameHeader[2] == 0.toByte() && frameHeader[3] == 0.toByte()
            ) {
                break
            }

            val frameSize = if (majorVersion >= 4) {
                synchsafeToInt(frameHeader, 4)
            } else {
                bigEndianToInt(frameHeader, 4)
            }
            if (frameSize <= 0 || consumed + frameSize > rawTagSize) break

            val frameIdInt = bigEndianToInt(frameHeader, 0)
            val isCore = frameIdInt == ID_TIT2 || frameIdInt == ID_TPE1 || frameIdInt == ID_TALB
            val isTxxx = frameIdInt == ID_TXXX && rgDb == null

            if ((isCore && frameSize <= MAX_TEXT_FRAME_BYTES) || (isTxxx && frameSize <= MAX_TXXX_FRAME_BYTES)) {
                if (scratch.size < frameSize) scratch = ByteArray(frameSize)
                if (readFully(stream, scratch, frameSize) < frameSize) break
                consumed += frameSize
                metadataBytesRead += frameSize

                when (frameIdInt) {
                    ID_TIT2 -> title = decodeTextFrame(scratch, 0, frameSize)
                    ID_TPE1 -> artist = decodeTextFrame(scratch, 0, frameSize)
                    ID_TALB -> album = decodeTextFrame(scratch, 0, frameSize)
                    ID_TXXX -> {
                        val text = decodeTextFrame(scratch, 0, frameSize)
                        if (text != null && text.contains("replaygain_track_gain", ignoreCase = true)) {
                            rgDb = parseReplayGainDb(text)
                        }
                    }
                }
            } else {
                // Skip APIC album art, PRIV, GEOB, COMM, etc. without allocating memory!
                if (!skipFully(stream, frameSize.toLong())) break
                consumed += frameSize
            }

            // Early exit once all requested tags (including ReplayGain) are collected,
            // or once core tags are found and substantial non-art metadata has been scanned.
            val hasCore = title != null && artist != null && album != null
            if (hasCore && (rgDb != null || metadataBytesRead >= EARLY_STOP_AFTER_CORE_BYTES)) {
                break
            }
        }
        return ParsedId3Tags(title, artist, album, rgDb)
    }

    /**
     * Decodes a raw 128-byte ID3v1 tag using CP1251 when Latin-1 looks like Cyrillic mojibake.
     */
    fun decodeId3v1(bytes128: ByteArray): ParsedId3Tags {
        if (bytes128.size < 128) return ParsedId3Tags()
        if (bytes128[0] != 'T'.code.toByte() || bytes128[1] != 'A'.code.toByte() || bytes128[2] != 'G'.code.toByte()) {
            return ParsedId3Tags()
        }
        fun field(start: Int, len: Int): String? {
            var end = start
            val limit = start + len
            while (end < limit && bytes128[end] != 0.toByte()) end++
            val actualLen = end - start
            if (actualLen <= 0) return null
            if (isPureAscii(bytes128, start, actualLen)) {
                return String(bytes128, start, actualLen, iso88591).trim().ifBlank { null }
            }
            val asCp = String(bytes128, start, actualLen, cp1251).trim()
            val asLatin = String(bytes128, start, actualLen, iso88591).trim()
            return if (scoreCyrillicText(asCp) >= 2) asCp else fixMojibake(asLatin).ifBlank { null }
        }
        return ParsedId3Tags(
            title = field(3, 30),
            artist = field(33, 30),
            album = field(63, 30),
        )
    }

    internal fun decodeTextFrame(data: ByteArray, start: Int, length: Int): String? {
        if (length <= 1) return null
        val encoding = data[start].toInt() and 0xFF
        val contentStart = start + 1
        val contentLen = length - 1
        val raw = when (encoding) {
            0x00 -> {
                // Fast-path: pure ASCII skips CP1251/UTF-8 decoding & scoring entirely
                if (isPureAscii(data, contentStart, contentLen)) {
                    String(data, contentStart, contentLen, iso88591).trim('\u0000', ' ')
                } else {
                    // ISO-8859-1 — frequently holds CP1251 bytes in old Russian MP3s!
                    val asCp1251 = String(data, contentStart, contentLen, cp1251).trim('\u0000', ' ')
                    val cpScore = scoreCyrillicText(asCp1251)
                    val asUtf8 = runCatching { String(data, contentStart, contentLen, utf8).trim('\u0000', ' ') }.getOrDefault("")
                    val utfScore = scoreCyrillicText(asUtf8)
                    when {
                        utfScore > cpScore && utfScore >= 2 -> asUtf8
                        cpScore >= 2 -> asCp1251
                        else -> fixMojibake(String(data, contentStart, contentLen, iso88591).trim('\u0000', ' '))
                    }
                }
            }
            0x01 -> runCatching {
                String(data, contentStart, contentLen, Charsets.UTF_16).trim('\u0000', ' ')
            }.getOrDefault("")
            0x02 -> runCatching {
                String(data, contentStart, contentLen, Charsets.UTF_16BE).trim('\u0000', ' ')
            }.getOrDefault("")
            0x03 -> runCatching {
                String(data, contentStart, contentLen, utf8).trim('\u0000', ' ')
            }.getOrDefault("")
            else -> fixMojibake(String(data, contentStart, contentLen, iso88591))
        }
        return raw.ifBlank { null }
    }

    private fun isPureAscii(data: ByteArray, start: Int, len: Int): Boolean {
        val end = start + len
        for (i in start until end) {
            if ((data[i].toInt() and 0x80) != 0) return false
        }
        return true
    }

    private fun parseReplayGainDb(text: String): Float? {
        val match = REPLAY_GAIN_REGEX.find(text) ?: return null
        return match.groupValues[1].toFloatOrNull()?.coerceIn(-18f, 18f)
    }

    private fun readFully(stream: InputStream, buffer: ByteArray, count: Int): Int {
        var total = 0
        while (total < count) {
            val read = stream.read(buffer, total, count - total)
            if (read <= 0) break
            total += read
        }
        return total
    }

    private fun skipFully(stream: InputStream, bytesToSkip: Long): Boolean {
        var remaining = bytesToSkip
        val discard = ByteArray(1024)
        while (remaining > 0L) {
            val skipped = stream.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val read = stream.read(discard, 0, remaining.coerceAtMost(discard.size.toLong()).toInt())
                if (read <= 0) return false
                remaining -= read.toLong()
            }
        }
        return true
    }

    private fun synchsafeToInt(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0x7F) shl 21) or
            ((bytes[offset + 1].toInt() and 0x7F) shl 14) or
            ((bytes[offset + 2].toInt() and 0x7F) shl 7) or
            (bytes[offset + 3].toInt() and 0x7F)
    }

    private fun bigEndianToInt(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return "%d:%02d".format(mins, secs)
    }

    fun inferFormat(fileName: String, mimeType: String?): String {
        val ext = fileName.substringAfterLast('.', "").uppercase()
        return when {
            ext in KNOWN_FORMATS -> ext
            mimeType?.contains("flac", true) == true -> "FLAC"
            mimeType?.contains("wav", true) == true -> "WAV"
            mimeType?.contains("ogg", true) == true -> "OGG"
            mimeType?.contains("mp4", true) == true || mimeType?.contains("m4a", true) == true -> "M4A"
            mimeType?.contains("aac", true) == true -> "AAC"
            else -> min(ext.length, 4).let { if (it > 0) ext.take(4) else "MP3" }
        }
    }
}
