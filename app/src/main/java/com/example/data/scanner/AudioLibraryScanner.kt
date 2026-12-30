package com.example.data.scanner

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.example.data.local.CachedTrackEntity
import com.example.data.local.SavageRepository
import com.example.data.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Incremental MediaStore audio scanner for MP3, FLAC, OGG, WAV, M4A, AAC files:
 * - Caches parsed track metadata & CP1251/ReplayGain ID3 tags in Room keyed by (id, dateModified, sizeBytes).
 * - Unchanged files skip ContentResolver.openInputStream and ID3v2 decoding completely.
 * - Deleted files are purged from cache in one batch transaction.
 * - Respects coroutine cancellation for large libraries.
 */
class AudioLibraryScanner(
    private val context: Context,
    private val repository: SavageRepository? = null,
) {
    private val supportedExtensions = setOf("mp3", "flac", "ogg", "opus", "wav", "m4a", "aac")
    private val albumArtBaseUri: Uri = Uri.parse("content://media/external/audio/albumart")

    suspend fun scanDeviceAudio(fixCp1251: Boolean): List<Track> = withContext(Dispatchers.IO) {
        val cachedById = HashMap<String, CachedTrackEntity>()
        repository?.getCachedTracks()?.forEach { cachedById[it.id] = it }

        val result = ArrayList<Track>(cachedById.size.coerceAtLeast(16))
        val upserts = ArrayList<CachedTrackEntity>()
        val seenIds = HashSet<String>(cachedById.size.coerceAtLeast(16))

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
            context.contentResolver.query(collection, projection, selection, null, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                val displayNameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val modCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)

                while (cursor.moveToNext()) {
                    currentCoroutineContext().ensureActive()

                    val id = cursor.getLong(idCol)
                    val trackId = "ms_$id"
                    val displayName = cursor.getString(displayNameCol) ?: ""
                    val path = cursor.getString(dataCol) ?: ""
                    val nameOrPath = displayName.ifEmpty { path }
                    val ext = nameOrPath.substringAfterLast('.', "").lowercase()
                    if (ext.isNotEmpty() && ext !in supportedExtensions) continue

                    val duration = cursor.getLong(durationCol)
                    if (duration < 3000L) continue

                    val sizeBytes = cursor.getLong(sizeCol)
                    val dateModified = cursor.getLong(modCol)
                    seenIds.add(trackId)

                    // Incremental fast-path: reuse cached row with zero file I/O if unchanged
                    val cached = cachedById[trackId]
                    if (cached != null &&
                        cached.dateModified == dateModified &&
                        cached.sizeBytes == sizeBytes &&
                        cached.durationMs == duration &&
                        cached.fixCp1251Applied == fixCp1251
                    ) {
                        result.add(cached.toTrack())
                        continue
                    }

                    val uri = ContentUris.withAppendedId(collection, id)
                    val mime = cursor.getString(mimeCol) ?: ""
                    val rawTitle = cursor.getString(titleCol) ?: displayName.substringBeforeLast('.')
                    val rawArtist = cursor.getString(artistCol) ?: "Неизвестный исполнитель"
                    val rawAlbum = cursor.getString(albumCol) ?: "Без альбома"
                    val albumId = cursor.getLong(albumIdCol)
                    val dateAdded = cursor.getLong(dateCol)

                    var title = if (fixCp1251) Cp1251TagDecoder.fixMojibake(rawTitle) else rawTitle
                    var artist = if (fixCp1251) Cp1251TagDecoder.fixMojibake(rawArtist) else rawArtist
                    var album = if (fixCp1251) Cp1251TagDecoder.fixMojibake(rawAlbum) else rawAlbum
                    var replayGainDb = 0f

                    // Streaming ID3v2 CP1251 & ReplayGain inspection only for new/modified MP3 files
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
                    result.add(track)
                    upserts.add(CachedTrackEntity.fromTrack(track, dateModified, fixCp1251))
                }
            }
        } catch (_: SecurityException) {
            return@withContext emptyList()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Exception) {
            return@withContext emptyList()
        }

        // Batch sync added/updated/deleted tracks into Room cache
        if (repository != null) {
            val removedIds = cachedById.keys.filter { it !in seenIds }
            runCatching { repository.syncCachedTracks(upserts, removedIds) }
        }

        result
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
