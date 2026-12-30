package com.example.data.scanner

import android.content.Context
import android.net.Uri
import java.io.InputStream
import java.nio.charset.Charset
import kotlin.math.min

/**
 * Decodes legacy Windows-1251 (CP1251) Russian tags and repairs common ID3 mojibake
 * (where CP1251 bytes were mistakenly read as ISO-8859-1 / Latin-1, e.g. "Àëëà Ïóãà÷¸âà").
 */
object Cp1251TagDecoder {
    private val cp1251: Charset = Charset.forName("windows-1251")
    private val iso88591: Charset = Charsets.ISO_8859_1
    private val utf8: Charset = Charsets.UTF_8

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

        // If already contains genuine Russian Cyrillic characters, keep it unless it's UTF-8-as-CP1251
        val cyrillicCount = trimmed.count { it in '\u0400'..'\u04FF' }
        val extendedLatinCount = trimmed.count { it in '\u00C0'..'\u00FF' || it == '\u00A8' || it == '\u00B8' }

        if (cyrillicCount == 0 && extendedLatinCount >= 2) {
            // Only convert if every char fits inside ISO-8859-1 single-byte range
            if (trimmed.all { it.code <= 0xFF }) {
                val bytes = trimmed.toByteArray(iso88591)
                val asCp1251 = String(bytes, cp1251).trim()
                val asUtf8 = runCatching { String(bytes, utf8).trim() }.getOrDefault("")
                if (scoreCyrillicText(asUtf8) > scoreCyrillicText(asCp1251) && scoreCyrillicText(asUtf8) >= 2) {
                    return asUtf8
                }
                if (scoreCyrillicText(asCp1251) >= 2) {
                    return asCp1251
                }
            }
        }
        return trimmed
    }

    /**
     * Heuristic scoring for natural Russian/Ukrainian/Belarusian text.
     */
    internal fun scoreCyrillicText(text: String): Int {
        var score = 0
        for (ch in text) {
            when {
                ch in '\u0410'..'\u044F' || ch == 'Ё' || ch == 'ё' -> score += 2
                ch.isLetterOrDigit() || ch == ' ' || ch == '-' || ch == '.' || ch == '(' || ch == ')' -> score += 0
                ch == '\uFFFD' -> score -= 5
                ch in '\u0400'..'\u040F' || ch in '\u0450'..'\u04FF' -> score -= 1
            }
        }
        return score
    }

    /**
     * Reads ID3v2.3/v2.4 frames (and falls back to ReplayGain TXXX frames) directly from a Content Uri.
     */
    fun readId3v2FromUri(context: Context, uri: Uri): ParsedId3Tags {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                readId3v2FromStream(stream)
            } ?: ParsedId3Tags()
        } catch (_: Exception) {
            ParsedId3Tags()
        }
    }

    fun readId3v2FromStream(stream: InputStream): ParsedId3Tags {
        val header = ByteArray(10)
        if (readFully(stream, header) < 10) return ParsedId3Tags()
        if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) {
            return ParsedId3Tags()
        }
        val majorVersion = header[3].toInt() and 0xFF
        val tagSize = synchsafeToInt(header, 6).coerceAtMost(512 * 1024) // cap at 512 KB for speed
        if (tagSize <= 0) return ParsedId3Tags()

        val tagBytes = ByteArray(tagSize)
        val actuallyRead = readFully(stream, tagBytes)
        if (actuallyRead < 10) return ParsedId3Tags()

        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var rgDb: Float? = null

        var offset = 0
        while (offset + 10 <= actuallyRead) {
            val frameId = String(tagBytes, offset, 4, iso88591)
            if (frameId.all { it == '\u0000' }) break
            val frameSize = if (majorVersion >= 4) {
                synchsafeToInt(tagBytes, offset + 4)
            } else {
                bigEndianToInt(tagBytes, offset + 4)
            }
            if (frameSize <= 0 || offset + 10 + frameSize > actuallyRead) break

            val payloadStart = offset + 10
            when (frameId) {
                "TIT2" -> title = decodeTextFrame(tagBytes, payloadStart, frameSize)
                "TPE1" -> artist = decodeTextFrame(tagBytes, payloadStart, frameSize)
                "TALB" -> album = decodeTextFrame(tagBytes, payloadStart, frameSize)
                "TXXX" -> {
                    val text = decodeTextFrame(tagBytes, payloadStart, frameSize)
                    if (text != null && text.contains("replaygain_track_gain", ignoreCase = true)) {
                        rgDb = parseReplayGainDb(text)
                    }
                }
            }
            offset += 10 + frameSize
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
            val raw = bytes128.copyOfRange(start, start + len)
            val end = raw.indexOf(0.toByte()).let { if (it < 0) raw.size else it }
            if (end <= 0) return null
            val asCp = String(raw, 0, end, cp1251).trim()
            val asLatin = String(raw, 0, end, iso88591).trim()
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
                // ISO-8859-1 — frequently holds CP1251 bytes in old Russian MP3s!
                val asCp1251 = String(data, contentStart, contentLen, cp1251).trim('\u0000', ' ')
                val asUtf8 = runCatching { String(data, contentStart, contentLen, utf8).trim('\u0000', ' ') }.getOrDefault("")
                val asLatin = String(data, contentStart, contentLen, iso88591).trim('\u0000', ' ')
                when {
                    scoreCyrillicText(asUtf8) > scoreCyrillicText(asCp1251) && scoreCyrillicText(asUtf8) >= 2 -> asUtf8
                    scoreCyrillicText(asCp1251) >= 2 -> asCp1251
                    else -> fixMojibake(asLatin)
                }
            }
            0x01 -> {
                // UTF-16 with BOM
                runCatching {
                    String(data, contentStart, contentLen, Charsets.UTF_16).trim('\u0000', ' ')
                }.getOrDefault("")
            }
            0x02 -> {
                runCatching {
                    String(data, contentStart, contentLen, Charsets.UTF_16BE).trim('\u0000', ' ')
                }.getOrDefault("")
            }
            0x03 -> {
                runCatching {
                    String(data, contentStart, contentLen, utf8).trim('\u0000', ' ')
                }.getOrDefault("")
            }
            else -> fixMojibake(String(data, contentStart, contentLen, iso88591))
        }
        return raw.ifBlank { null }
    }

    private fun parseReplayGainDb(text: String): Float? {
        val regex = Regex("""([+-]?\d+(?:\.\d+)?)\s*dB""", RegexOption.IGNORE_CASE)
        val match = regex.find(text) ?: return null
        return match.groupValues[1].toFloatOrNull()?.coerceIn(-18f, 18f)
    }

    private fun readFully(stream: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val read = stream.read(buffer, total, buffer.size - total)
            if (read <= 0) break
            total += read
        }
        return total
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
            ext in listOf("FLAC", "WAV", "OGG", "OPUS", "MP3", "M4A", "AAC") -> ext
            mimeType?.contains("flac", true) == true -> "FLAC"
            mimeType?.contains("wav", true) == true -> "WAV"
            mimeType?.contains("ogg", true) == true -> "OGG"
            mimeType?.contains("mp4", true) == true || mimeType?.contains("m4a", true) == true -> "M4A"
            mimeType?.contains("aac", true) == true -> "AAC"
            else -> min(ext.length, 4).let { if (it > 0) ext.take(4) else "MP3" }
        }
    }
}
