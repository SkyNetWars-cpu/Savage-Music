package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.DspSettings
import com.example.data.model.RepeatModeState
import com.example.data.model.VisualizerType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.savagePrefsDataStore: DataStore<Preferences> by preferencesDataStore(name = "savage_prefs")

data class UserPreferences(
    val dynamicIslandEnabled: Boolean = true,
    val visualizerType: VisualizerType = VisualizerType.MIRROR_SPECTRUM,
    val fixCp1251Tags: Boolean = true,
    val resumePlaybackOnStart: Boolean = true,
    val showDemoTracksWhenEmpty: Boolean = true,
    val repeatMode: RepeatModeState = RepeatModeState.OFF,
    val shuffleEnabled: Boolean = false,
    val lastTrackId: String = "",
    val lastPositionMs: Long = 0L,
    val dspSettings: DspSettings = DspSettings(),
)

class PreferencesStore(private val context: Context) {
    private object Keys {
        val DYNAMIC_ISLAND = booleanPreferencesKey("dynamic_island_enabled")
        val VISUALIZER = stringPreferencesKey("visualizer_type")
        val FIX_CP1251 = booleanPreferencesKey("fix_cp1251_tags")
        val RESUME_ON_START = booleanPreferencesKey("resume_on_start")
        val SHOW_DEMO = booleanPreferencesKey("show_demo_when_empty")
        val REPEAT_MODE = stringPreferencesKey("repeat_mode")
        val SHUFFLE = booleanPreferencesKey("shuffle_enabled")
        val LAST_TRACK_ID = stringPreferencesKey("last_track_id")
        val LAST_POS_MS = longPreferencesKey("last_position_ms")
        val DSP_JSON = stringPreferencesKey("dsp_settings_json")
    }

    val prefsFlow: Flow<UserPreferences> = context.savagePrefsDataStore.data.map { p ->
        UserPreferences(
            dynamicIslandEnabled = p[Keys.DYNAMIC_ISLAND] ?: true,
            visualizerType = runCatching {
                VisualizerType.valueOf(p[Keys.VISUALIZER] ?: VisualizerType.MIRROR_SPECTRUM.name)
            }.getOrDefault(VisualizerType.MIRROR_SPECTRUM),
            fixCp1251Tags = p[Keys.FIX_CP1251] ?: true,
            resumePlaybackOnStart = p[Keys.RESUME_ON_START] ?: true,
            showDemoTracksWhenEmpty = p[Keys.SHOW_DEMO] ?: true,
            repeatMode = runCatching {
                RepeatModeState.valueOf(p[Keys.REPEAT_MODE] ?: RepeatModeState.OFF.name)
            }.getOrDefault(RepeatModeState.OFF),
            shuffleEnabled = p[Keys.SHUFFLE] ?: false,
            lastTrackId = p[Keys.LAST_TRACK_ID] ?: "",
            lastPositionMs = p[Keys.LAST_POS_MS] ?: 0L,
            dspSettings = DspSettings.fromJson(p[Keys.DSP_JSON]),
        )
    }

    suspend fun getSnapshot(): UserPreferences = prefsFlow.first()

    suspend fun setDynamicIslandEnabled(enabled: Boolean) {
        context.savagePrefsDataStore.edit { it[Keys.DYNAMIC_ISLAND] = enabled }
    }

    suspend fun setVisualizerType(type: VisualizerType) {
        context.savagePrefsDataStore.edit { it[Keys.VISUALIZER] = type.name }
    }

    suspend fun setFixCp1251Tags(enabled: Boolean) {
        context.savagePrefsDataStore.edit { it[Keys.FIX_CP1251] = enabled }
    }

    suspend fun setResumePlayback(enabled: Boolean) {
        context.savagePrefsDataStore.edit { it[Keys.RESUME_ON_START] = enabled }
    }

    suspend fun setShowDemoTracks(enabled: Boolean) {
        context.savagePrefsDataStore.edit { it[Keys.SHOW_DEMO] = enabled }
    }

    suspend fun setRepeatMode(mode: RepeatModeState) {
        context.savagePrefsDataStore.edit { it[Keys.REPEAT_MODE] = mode.name }
    }

    suspend fun setShuffleEnabled(enabled: Boolean) {
        context.savagePrefsDataStore.edit { it[Keys.SHUFFLE] = enabled }
    }

    suspend fun savePlaybackPosition(trackId: String, positionMs: Long) {
        context.savagePrefsDataStore.edit {
            it[Keys.LAST_TRACK_ID] = trackId
            it[Keys.LAST_POS_MS] = positionMs.coerceAtLeast(0L)
        }
    }

    suspend fun saveDspSettings(settings: DspSettings) {
        context.savagePrefsDataStore.edit {
            it[Keys.DSP_JSON] = settings.toJson()
        }
    }
}
