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
import com.example.data.model.DspSettings
import com.example.data.model.HrtfMode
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

@Database(
    entities = [DspProfileEntity::class, FavoriteTrackEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class SavageDatabase : RoomDatabase() {
    abstract fun dspProfileDao(): DspProfileDao
    abstract fun favoriteTrackDao(): FavoriteTrackDao

    companion object {
        @Volatile
        private var INSTANCE: SavageDatabase? = null

        fun getInstance(context: Context): SavageDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SavageDatabase::class.java,
                    "savage_music.db",
                ).build().also { INSTANCE = it }
            }
    }
}

class SavageRepository(private val db: SavageDatabase) {
    val profiles: Flow<List<DspProfileEntity>> = db.dspProfileDao().observeAll()
    val favoriteIds: Flow<List<String>> = db.favoriteTrackDao().observeIds()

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
