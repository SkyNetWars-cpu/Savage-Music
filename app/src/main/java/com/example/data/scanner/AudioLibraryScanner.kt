package com.example.data.scanner

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.example.data.local.CachedTrackEntity
import com.example.data.local.SavageRepository
import com.example.data.local.TrackCacheSignature
import com.example.data.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Distinguishes a genuine empty library from a MediaStore / permission / I/O failure
 * so callers never silently replace user tracks with demo tracks on transient errors.
 */
sealed class LibraryScanResult {
    data class Success(
        val tracks: List<Track>,
        val fromCacheCount: Int = 0,
        val parsedCount: Int = 0,
        val removedCount: Int = 0,
    ) : LibraryScanResult()

    data class Error(
        val message: String,
        val cause: Throwable? = null,
    ) : LibraryScanResult()
}

/**
 * Incremental MediaStore audio scanner for MP3, FLAC, OGG, WAV, M4A, AAC files:
 * - Reads lightweight TrackCacheSignature projections first (no full row deserialization for stale/changed items).
 * - Unchanged files skip ContentResolver.openInputStream and ID3v2 decoding completely.
 * - Deleted files are purged from cache in one batch transaction (skipped if nothing changed).
 * - Returns explicit LibraryScanResult.Error on failures instead of masking errors as emptyList().
 */
class AudioLibraryScanner(
    private val context: Context,
    private val repository: SavageRepository? = null,
) {
    private val supportedExtensions = setOf("mp3", "flac", "ogg", "opus", "wav", "m4a", "aac")
    private val albumArtBaseUri: Uri = Uri.parse("content://media/external/audio/albumart")

    suspend fun scanDeviceAudio(fixCp1251: Boolean): LibraryScanResult = withContext(Dispatchers.IO) {
        val signatures: Map<String, TrackCacheSignature> = try {
            repository?.getCachedTrackSignatures() ?: emptyMap()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            emptyMap()
        }

        val orderedIds = ArrayList<String>(signatures.size.coerceAtLeast(16))
        val unchangedIds = ArrayList<String>(signatures.size.coerceAtLeast(16))
        val parsedById = HashMap<String, Track>()
        val upserts = ArrayList<CachedTrackEntity>()
        val seenIds = HashSet<String>(signatures.size.coerceAtLeast(16))

        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.DATE_MODIFIED,
        )

        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.DURATION} >= 15000"
        val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC"

        try {
            val cursor = context.contentResolver.query(collection, projection, selection, null, sortOrder)
                ?: return@withContext LibraryScanResult.Error("MediaStore вернул пустой ответ при чтении аудио")

            cursor.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val albumIdCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val durationCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val dataCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                val displayNameCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val mimeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val dateCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val modCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)

                while (c.moveToNext()) {
                    currentCoroutineContext().ensureActive()

                    val id = c.getLong(idCol)
                    val trackId = "ms_$id"
                    val displayName = c.getString(displayNameCol) ?: ""
                    val path = c.getString(dataCol) ?: ""
                    val nameOrPath = displayName.ifEmpty { path }
                    val ext = nameOrPath.substringAfterLast('.', "").lowercase()
                    if (ext.isNotEmpty() && ext !in supportedExtensions) continue

                    val duration = c.getLong(durationCol)
                    if (duration < 3000L) continue

                    val sizeBytes = c.getLong(sizeCol)
                    val dateModified = c.getLong(modCol)
                    seenIds.add(trackId)
                    orderedIds.add(trackId)

                    val sig = signatures[trackId]
                    if (sig != null &&
                        sig.dateModified == dateModified &&
                        sig.sizeBytes == sizeBytes &&
                        sig.durationMs == duration &&
                        sig.fixCp1251Applied == fixCp1251
                    ) {
                        unchangedIds.add(trackId)
                        continue
                    }

                    val uri = ContentUris.withAppendedId(collection, id)
                    val mime = c.getString(mimeCol) ?: ""
                    val rawTitle = c.getString(titleCol) ?: displayName.substringBeforeLast('.')
                    val rawArtist = c.getString(artistCol) ?: "Неизвестный исполнитель"
                    val rawAlbum = c.getString(albumCol) ?: "Без альбома"
                    val albumId = c.getLong(albumIdCol)
                    val dateAdded = c.getLong(dateCol)

                    var title = if (fixCp1251) Cp1251TagDecoder.fixMojibake(rawTitle) else rawTitle
                    var artist = if (fixCp1251) Cp1251TagDecoder.fixMojibake(rawArtist) else rawArtist
                    var album = if (fixCp1251) Cp1251TagDecoder.fixMojibake(rawAlbum) else rawAlbum
                    var replayGainDb = 0f

                    if (ext == "mp3" && fixCp1251) {
                        val id3 = Cp1251TagDecoder.readId3v2FromUri(context, uri)
                        if (!id3.title.isNullOrBlank()) title = id3.title
                        if (!id3.artist.isNullOrBlank()) artist = id3.artist
                        if (!id3.album.isNullOrBlank()) album = id3.album
                        if (id3.replayGainTrackDb != null) replayGainDb = id3.replayGainTrackDb
                    }

                    val folderPath = path.substringBeforeLast('/', "")
                    val folderName = folderPath.substringAfterLast('/', "Музыка").ifBlank { "Музыка" }
                    val artUri = if (albumId > 0L) {
                        ContentUris.withAppendedId(albumArtBaseUri, albumId).toString()
                    } else null

                    val bitrateKbps = if (duration > 0L && sizeBytes > 0L) {
                        ((sizeBytes * 8L) / duration).toInt().coerceIn(0, 9999)
                    } else 0

                    val track = Track(
                        id = trackId,
                        uri = uri.toString(),
                        filePath = path,
                        title = title.ifBlank { displayName.substringBeforeLast('.') },
                        artist = artist.ifBlank { "Неизвестный исполнитель" }.let {
                            if (it == "<unknown>") "Неизвестный исполнитель" else it
                        },
                        album = album.ifBlank { "Без альбома" }.let {
                            if (it == "<unknown>") "Без альбома" else it
                        },
                        albumId = albumId,
                        folderName = folderName,
                        folderPath = folderPath,
                        durationMs = duration,
                        format = Cp1251TagDecoder.inferFormat(nameOrPath, mime),
                        bitrateKbps = bitrateKbps,
                        sampleRateHz = 44100,
                        replayGainDb = replayGainDb,
                        sizeBytes = sizeBytes,
                        artworkUri = artUri,
                        dateAdded = dateAdded,
                    )
                    parsedById[trackId] = track
                    upserts.add(CachedTrackEntity.fromTrack(track, dateModified, fixCp1251))
                }
            }
        } catch (se: SecurityException) {
            return@withContext LibraryScanResult.Error("Нет доступа к аудиофайлам устройства", se)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            return@withContext LibraryScanResult.Error("Ошибка сканирования медиатеки: ${e.localizedMessage ?: "неизвестно"}", e)
        }

        // Load full cached rows only for the unchanged IDs present on device.
        val cachedById = if (repository != null && unchangedIds.isNotEmpty()) {
            try {
                repository.getCachedTracksByIds(unchangedIds)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                return@withContext LibraryScanResult.Error(
                    "Не удалось прочитать кеш аудиобиблиотеки",
                    e,
                )
            }
        } else emptyMap()

        // Never report a partial library as a successful scan when a cached row is missing.
        // The caller can retain its previous deviceTracks and retry on the next scan.
        if (cachedById.size != unchangedIds.size) {
            return@withContext LibraryScanResult.Error(
                "Кеш аудиобиблиотеки неполный: ожидалось ${unchangedIds.size}, получено ${cachedById.size} записей",
            )
        }

        val result = ArrayList<Track>(orderedIds.size)
        var fromCacheCount = 0
        for (trackId in orderedIds) {
            val parsed = parsedById[trackId]
            if (parsed != null) {
                result.add(parsed)
            } else {
                val cached = cachedById[trackId]
                if (cached != null) {
                    result.add(cached.toTrack())
                    fromCacheCount++
                }
            }
        }

        val removedIds = if (repository != null && signatures.isNotEmpty()) {
            signatures.keys.filter { it !in seenIds }
        } else emptyList()

        if (repository != null && (upserts.isNotEmpty() || removedIds.isNotEmpty())) {
            runCatching { repository.syncCachedTracks(upserts, removedIds) }
        }

        LibraryScanResult.Success(
            tracks = result,
            fromCacheCount = fromCacheCount,
            parsedCount = upserts.size,
            removedCount = removedIds.size,
        )
    }

    suspend fun importFromUri(uri: Uri, fixCp1251: Boolean): Track? = withContext(Dispatchers.IO) {
        try {
            val displayName = DemoTrackGenerator.resolveDisplayName(context, uri)
            val mime = context.contentResolver.getType(uri)
            val retriever = MediaMetadataRetriever()
            var title = displayName.substringBeforeLast('.')
            var artist = "Локальный файл"
            var album = "Импортированные"
            var duration = 0L
            var bitrate = 0
            var sampleRate = 44100

            try {
                retriever.setDataSource(context, uri)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.let {
                    title = if (fixCp1251) Cp1251TagDecoder.fixMojibake(it) else it
                }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.let {
                    artist = if (fixCp1251) Cp1251TagDecoder.fixMojibake(it) else it
                }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.let {
                    album = if (fixCp1251) Cp1251TagDecoder.fixMojibake(it) else it
                }
                duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                bitrate = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0) / 1000
                sampleRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull() ?: 44100
            } catch (_: Exception) {
            } finally {
                runCatching { retriever.release() }
            }

            var rgDb = 0f
            if (fixCp1251 && displayName.endsWith(".mp3", true)) {
                val id3 = Cp1251TagDecoder.readId3v2FromUri(context, uri)
                if (!id3.title.isNullOrBlank()) title = id3.title
                if (!id3.artist.isNullOrBlank()) artist = id3.artist
                if (!id3.album.isNullOrBlank()) album = id3.album
                if (id3.replayGainTrackDb != null) rgDb = id3.replayGainTrackDb
            }

            Track(
                id = "saf_${uri.hashCode()}",
                uri = uri.toString(),
                filePath = uri.toString(),
                title = title.ifBlank { "Аудиотрек" },
                artist = artist.ifBlank { "Локальный файл" },
                album = album.ifBlank { "Импортированные" },
                folderName = "Импорт",
                folderPath = "SAF",
                durationMs = duration,
                format = Cp1251TagDecoder.inferFormat(displayName, mime),
                bitrateKbps = bitrate,
                sampleRateHz = sampleRate,
                replayGainDb = rgDb,
                dateAdded = System.currentTimeMillis() / 1000L,
            )
        } catch (_: Exception) {
            null
        }
    }
}
