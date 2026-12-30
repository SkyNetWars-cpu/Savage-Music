package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import com.example.data.model.DspSettings
import com.example.data.model.HrtfMode
import com.example.data.model.Track
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "dsp_profiles")
data class DspProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val description: String = "",
    val settingsJson: String,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "favorite_tracks")
data class FavoriteTrackEntity(
    @PrimaryKey val trackId: String,
    val addedAt: Long = System.currentTimeMillis(),
)

/**
 * Persistent cache of scanned MediaStore tracks keyed by ID + dateModified + sizeBytes.
 * Enables true incremental rescans (skips file I/O and ID3v2/CP1251 parsing for unchanged files).
 */
@Entity(tableName = "cached_tracks")
data class CachedTrackEntity(
    @PrimaryKey val id: String,
    val uri: String,
    val filePath: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val folderName: String,
    val folderPath: String,
    val durationMs: Long,
    val format: String,
    val bitrateKbps: Int,
    val sampleRateHz: Int,
    val replayGainDb: Float,
    val sizeBytes: Long,
    val artworkUri: String?,
    val dateAdded: Long,
    val dateModified: Long,
    val fixCp1251Applied: Boolean,
) {
    fun toTrack(): Track = Track(
        id = id,
        uri = uri,
        filePath = filePath,
        title = title,
        artist = artist,
        album = album,
        albumId = albumId,
        folderName = folderName,
        folderPath = folderPath,
        durationMs = durationMs,
        format = format,
        bitrateKbps = bitrateKbps,
        sampleRateHz = sampleRateHz,
        replayGainDb = replayGainDb,
        sizeBytes = sizeBytes,
        artworkUri = artworkUri,
        dateAdded = dateAdded,
    )

    companion object {
        fun fromTrack(track: Track, dateModified: Long, fixCp1251Applied: Boolean): CachedTrackEntity =
            CachedTrackEntity(
                id = track.id,
                uri = track.uri,
                filePath = track.filePath,
                title = track.title,
                artist = track.artist,
                album = track.album,
                albumId = track.albumId,
                folderName = track.folderName,
                folderPath = track.folderPath,
                durationMs = track.durationMs,
                format = track.format,
                bitrateKbps = track.bitrateKbps,
                sampleRateHz = track.sampleRateHz,
                replayGainDb = track.replayGainDb,
                sizeBytes = track.sizeBytes,
                artworkUri = track.artworkUri,
                dateAdded = track.dateAdded,
                dateModified = dateModified,
                fixCp1251Applied = fixCp1251Applied,
            )
    }
}

@Dao
interface DspProfileDao {
    @Query("SELECT * FROM dsp_profiles ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DspProfileEntity>>

    @Query("SELECT COUNT(*) FROM dsp_profiles")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(profile: DspProfileEntity): Long

    @Query("DELETE FROM dsp_profiles WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface FavoriteTrackDao {
    @Query("SELECT trackId FROM favorite_tracks")
    fun observeIds(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun add(entity: FavoriteTrackEntity)

    @Query("DELETE FROM favorite_tracks WHERE trackId = :trackId")
    suspend fun remove(trackId: String)
}

data class TrackCacheSignature(
    val id: String,
    val dateModified: Long,
    val sizeBytes: Long,
    val durationMs: Long,
    val fixCp1251Applied: Boolean,
)

@Dao
interface CachedTrackDao {
    @Query("SELECT id, dateModified, sizeBytes, durationMs, fixCp1251Applied FROM cached_tracks")
    suspend fun getSignatures(): List<TrackCacheSignature>

    @Query("SELECT * FROM cached_tracks WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<CachedTrackEntity>

    @Query("SELECT * FROM cached_tracks")
    suspend fun getAll(): List<CachedTrackEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tracks: List<CachedTrackEntity>)

    @Query("DELETE FROM cached_tracks WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Transaction
    suspend fun syncIncremental(upserts: List<CachedTrackEntity>, removedIds: List<String>) {
        if (upserts.isNotEmpty()) upsertAll(upserts)
        if (removedIds.isNotEmpty()) {
            // Chunk to stay safely below SQLite 999 bind parameter limit
            removedIds.chunked(500).forEach { deleteByIds(it) }
        }
    }
}

@Database(
    entities = [DspProfileEntity::class, FavoriteTrackEntity::class, CachedTrackEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class SavageDatabase : RoomDatabase() {
    abstract fun dspProfileDao(): DspProfileDao
    abstract fun favoriteTrackDao(): FavoriteTrackDao
    abstract fun cachedTrackDao(): CachedTrackDao

    companion object {
        @Volatile
        private var INSTANCE: SavageDatabase? = null

        fun getInstance(context: Context): SavageDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SavageDatabase::class.java,
                    "savage_music.db",
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
    }
}

class SavageRepository(private val db: SavageDatabase) {
    val profiles: Flow<List<DspProfileEntity>> = db.dspProfileDao().observeAll()
    val favoriteIds: Flow<List<String>> = db.favoriteTrackDao().observeIds()

    suspend fun getCachedTrackSignatures(): Map<String, TrackCacheSignature> {
        val list = db.cachedTrackDao().getSignatures()
        val map = HashMap<String, TrackCacheSignature>(list.size)
        for (sig in list) map[sig.id] = sig
        return map
    }

    suspend fun getCachedTracksByIds(ids: List<String>): Map<String, CachedTrackEntity> {
        if (ids.isEmpty()) return emptyMap()
        val map = HashMap<String, CachedTrackEntity>(ids.size)
        ids.chunked(500).forEach { chunk ->
            for (entity in db.cachedTrackDao().getByIds(chunk)) {
                map[entity.id] = entity
            }
        }
        return map
    }

    suspend fun getCachedTracks(): List<CachedTrackEntity> = db.cachedTrackDao().getAll()

    suspend fun syncCachedTracks(upserts: List<CachedTrackEntity>, removedIds: List<String>) {
        if (upserts.isEmpty() && removedIds.isEmpty()) return
        db.cachedTrackDao().syncIncremental(upserts, removedIds)
    }

    suspend fun saveProfile(name: String, description: String, settings: DspSettings): Long {
        return db.dspProfileDao().insert(
            DspProfileEntity(
                name = name.trim(),
                description = description.trim(),
                settingsJson = settings.toJson(),
            )
        )
    }

    suspend fun deleteProfile(id: Long) = db.dspProfileDao().deleteById(id)

    suspend fun toggleFavorite(trackId: String, currentlyFavorite: Boolean) {
        if (currentlyFavorite) {
            db.favoriteTrackDao().remove(trackId)
        } else {
            db.favoriteTrackDao().add(FavoriteTrackEntity(trackId))
        }
    }

    suspend fun seedDefaultProfilesIfEmpty() {
        if (db.dspProfileDao().count() > 0) return
        val defaults = listOf(
            Triple(
                "Референс (Байпас)",
                "Чистый бит-точный звук без обработки",
                DspSettings(masterBypass = false),
            ),
            Triple(
                "Тёплая лампа",
                "Ламповое тепло, лёгкий эксайтер и кроссфид",
                DspSettings(
                    exciterEnabled = true, exciterAmount = 0.30f,
                    crossfeedEnabled = true, crossfeedAmount = 0.42f,
                    tubeWarmthEnabled = true, tubeWarmthAmount = 0.55f,
                    loudnessEnabled = true, loudnessAmount = 0.25f,
                ),
            ),
            Triple(
                "Кинотеатр 3D",
                "MIT KEMAR Кино, виртуальный бас и широкая сцена",
                DspSettings(
                    hrtfEnabled = true, hrtfMode = HrtfMode.CINEMA, hrtfAmount = 0.72f,
                    virtualBassEnabled = true, virtualBassAmount = 0.58f,
                    stereoWidthEnabled = true, stereoWidthAmount = 0.40f,
                    limiterEnabled = true, loudnessPlusAmount = 0.25f,
                ),
            ),
            Triple(
                "Ночной релакс",
                "Ночной компрессор, тонкомпенсация и де-эссер",
                DspSettings(
                    nightModeEnabled = true, nightModeAmount = 0.65f,
                    loudnessEnabled = true, loudnessAmount = 0.50f,
                    deEsserEnabled = true, deEsserAmount = 0.55f,
                    crossfeedEnabled = true, crossfeedAmount = 0.50f,
                ),
            ),
        )
        defaults.forEach { (name, desc, cfg) ->
            db.dspProfileDao().insert(
                DspProfileEntity(name = name, description = desc, settingsJson = cfg.toJson())
            )
        }
    }
}
