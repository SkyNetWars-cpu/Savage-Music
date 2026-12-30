package com.example.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.SavageMusicApp
import com.example.data.local.DspProfileEntity
import com.example.data.local.UserPreferences
import com.example.data.model.AppDestination
import com.example.data.model.DspSettings
import com.example.data.model.EqPresets
import com.example.data.model.LibraryTab
import com.example.data.model.RepeatModeState
import com.example.data.model.Track
import com.example.data.model.VisualizerType
import com.example.data.scanner.DemoTrackGenerator
import com.example.data.scanner.LibraryScanResult
import com.example.player.PlaybackManager
import com.example.player.PlaybackUiState
import com.example.ui.components.extractCoverPalette
import com.example.ui.theme.CoverPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

data class LibraryUiState(
    val tracks: List<Track> = emptyList(),
    val importedTracks: List<Track> = emptyList(),
    val activeTab: LibraryTab = LibraryTab.SONGS,
    val searchQuery: String = "",
    val selectedFolder: String? = null,
    val selectedAlbum: String? = null,
    val selectedArtist: String? = null,
    val isScanning: Boolean = false,
    val hasPermission: Boolean = false,
    val statusMessage: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as SavageMusicApp
    private val prefsStore = app.preferencesStore
    private val repository = app.repository
    private val scanner = app.libraryScanner
    private val dspProcessor = app.dspProcessor

    private val _destination = MutableStateFlow(AppDestination.LIBRARY)
    val destination: StateFlow<AppDestination> = _destination.asStateFlow()

    private val _libraryState = MutableStateFlow(LibraryUiState())
    val libraryState: StateFlow<LibraryUiState> = _libraryState.asStateFlow()

    private val _dspSettings = MutableStateFlow(DspSettings())
    val dspSettings: StateFlow<DspSettings> = _dspSettings.asStateFlow()

    private val _coverPalette = MutableStateFlow(CoverPalette())
    val coverPalette: StateFlow<CoverPalette> = _coverPalette.asStateFlow()

    private val _prefs = MutableStateFlow(UserPreferences())
    val prefs: StateFlow<UserPreferences> = _prefs.asStateFlow()

    val savedProfiles: StateFlow<List<DspProfileEntity>> = repository.profiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val favoriteIds: StateFlow<Set<String>> = repository.favoriteIds
        .map { it.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    private var lastPaletteArtKey: String? = null
    private var dspSaveJob: Job? = null
    private var paletteJob: Job? = null
    private var scanJob: Job? = null
    private val scanGeneration = AtomicLong(0L)
    private val scanMutex = Mutex()
    private var lastDeviceTracks: List<Track> = emptyList()

    private val playbackManager = PlaybackManager(
        context = application,
        onTrackChanged = { track ->
            dspProcessor.updateTrackReplayGain(track?.replayGainDb ?: 0f)
            val artKey = track?.bundledArtRes?.toString() ?: track?.artworkUri
            if (artKey != lastPaletteArtKey) {
                lastPaletteArtKey = artKey
                paletteJob?.cancel()
                paletteJob = viewModelScope.launch {
                    _coverPalette.value = extractCoverPalette(app, track)
                }
            }
        },
        onPersistPosition = { trackId, posMs ->
            viewModelScope.launch {
                prefsStore.savePlaybackPosition(trackId, posMs)
            }
        },
    )

    val playbackState: StateFlow<PlaybackUiState> = playbackManager.state
    val positionMs: StateFlow<Long> = playbackManager.positionMs

    private var demoTracks: List<Track> = emptyList()
    private var initialRestoreDone = false

    init {
        viewModelScope.launch {
            repository.seedDefaultProfilesIfEmpty()
            val snapshot = prefsStore.getSnapshot()
            _prefs.value = snapshot
            _dspSettings.value = snapshot.dspSettings
            dspProcessor.updateSettings(snapshot.dspSettings)
            playbackManager.connect(snapshot.repeatMode, snapshot.shuffleEnabled)

            demoTracks = DemoTrackGenerator.getOrCreateDemoTracks(app)
            scheduleLibraryScan(hasPermission = false, initialSnapshot = snapshot)

            // Ignore high-frequency lastPositionMs / dspJson churn from DataStore so the root UI
            // does not recompose every 5 seconds during background playback.
            prefsStore.prefsFlow
                .distinctUntilChanged { old, new ->
                    old.dynamicIslandEnabled == new.dynamicIslandEnabled &&
                        old.visualizerType == new.visualizerType &&
                        old.fixCp1251Tags == new.fixCp1251Tags &&
                        old.resumePlaybackOnStart == new.resumePlaybackOnStart &&
                        old.showDemoTracksWhenEmpty == new.showDemoTracksWhenEmpty &&
                        old.repeatMode == new.repeatMode &&
                        old.shuffleEnabled == new.shuffleEnabled
                }
                .collect { updated ->
                    _prefs.value = updated
                }
        }
    }

    fun navigateTo(dest: AppDestination) {
        _destination.value = dest
    }

    fun onPermissionResult(granted: Boolean) {
        _libraryState.update { it.copy(hasPermission = granted) }
        scheduleLibraryScan(hasPermission = granted, initialSnapshot = _prefs.value)
    }

    fun rescanLibrary() {
        scheduleLibraryScan(hasPermission = _libraryState.value.hasPermission, initialSnapshot = null)
    }

    private fun scheduleLibraryScan(hasPermission: Boolean, initialSnapshot: UserPreferences?) {
        val gen = scanGeneration.incrementAndGet()
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            scanMutex.withLock {
                if (gen != scanGeneration.get()) return@withLock
                refreshLibrary(gen = gen, hasPermission = hasPermission, initialSnapshot = initialSnapshot)
            }
        }
    }

    private suspend fun refreshLibrary(
        gen: Long,
        hasPermission: Boolean,
        initialSnapshot: UserPreferences?,
    ) {
        _libraryState.update { it.copy(isScanning = true) }
        var scanErrorMessage: String? = null
        val deviceTracks: List<Track> = if (hasPermission) {
            try {
                when (val result = scanner.scanDeviceAudio(fixCp1251 = _prefs.value.fixCp1251Tags)) {
                    is LibraryScanResult.Success -> {
                        lastDeviceTracks = result.tracks
                        result.tracks
                    }
                    is LibraryScanResult.Error -> {
                        scanErrorMessage = result.message
                        lastDeviceTracks
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            }
        } else {
            lastDeviceTracks = emptyList()
            emptyList()
        }

        if (gen != scanGeneration.get()) return

        val showDemo = _prefs.value.showDemoTracksWhenEmpty
        val imported = _libraryState.value.importedTracks
        val combined = buildList {
            addAll(imported)
            addAll(deviceTracks)
            // Never replace user library with demo tracks if scan returned an error.
            if (scanErrorMessage == null && ((deviceTracks.isEmpty() && imported.isEmpty()) || showDemo)) {
                addAll(demoTracks)
            } else if (scanErrorMessage != null && deviceTracks.isEmpty() && imported.isEmpty() && showDemo) {
                addAll(demoTracks)
            }
        }.distinctBy { it.id }

        _libraryState.update {
            it.copy(
                tracks = combined,
                isScanning = false,
                hasPermission = hasPermission || it.hasPermission,
                statusMessage = scanErrorMessage ?: it.statusMessage,
            )
        }

        if (!initialRestoreDone && combined.isNotEmpty() && initialSnapshot != null) {
            initialRestoreDone = true
            val resumeIdx = if (initialSnapshot.resumePlaybackOnStart && initialSnapshot.lastTrackId.isNotBlank()) {
                combined.indexOfFirst { it.id == initialSnapshot.lastTrackId }.coerceAtLeast(0)
            } else 0
            val resumePos = if (initialSnapshot.resumePlaybackOnStart && initialSnapshot.lastTrackId == combined[resumeIdx].id) {
                initialSnapshot.lastPositionMs
            } else 0L
            playbackManager.playQueue(combined, resumeIdx, resumePos, autoPlay = false)
        }
    }

    fun importAudioUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val imported = mutableListOf<Track>()
            for (uri in uris) {
                scanner.importFromUri(uri, _prefs.value.fixCp1251Tags)?.let { imported.add(it) }
            }
            if (imported.isNotEmpty()) {
                val newImported = (_libraryState.value.importedTracks + imported).distinctBy { it.id }
                val newAll = (imported + _libraryState.value.tracks).distinctBy { it.id }
                _libraryState.update {
                    it.copy(
                        importedTracks = newImported,
                        tracks = newAll,
                        statusMessage = "Добавлено треков: ${imported.size}",
                    )
                }
                playTrack(imported.first(), newAll)
            }
        }
    }

    fun clearStatusMessage() {
        _libraryState.update { it.copy(statusMessage = null) }
    }

    fun clearPlaybackError() = playbackManager.clearError()

    fun setLibraryTab(tab: LibraryTab) {
        _libraryState.update {
            it.copy(
                activeTab = tab,
                selectedAlbum = null,
                selectedArtist = null,
                selectedFolder = null,
            )
        }
    }

    fun setSearchQuery(q: String) {
        _libraryState.update { it.copy(searchQuery = q) }
    }

    fun selectAlbumFilter(album: String?) {
        _libraryState.update { it.copy(selectedAlbum = album) }
    }

    fun selectArtistFilter(artist: String?) {
        _libraryState.update { it.copy(selectedArtist = artist) }
    }

    fun selectFolderFilter(folder: String?) {
        _libraryState.update { it.copy(selectedFolder = folder) }
    }

    fun playTrack(track: Track, listContext: List<Track> = _libraryState.value.tracks) {
        val queue = listContext.ifEmpty { _libraryState.value.tracks }
        val idx = queue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        playbackManager.playQueue(queue, idx, 0L, autoPlay = true)
    }

    fun togglePlayPause() = playbackManager.togglePlayPause()
    fun seekTo(ms: Long) = playbackManager.seekTo(ms)
    fun nextTrack() = playbackManager.next()
    fun previousTrack() = playbackManager.previous()

    fun cycleRepeat() {
        val next = playbackManager.cycleRepeatMode()
        viewModelScope.launch { prefsStore.setRepeatMode(next) }
    }

    fun toggleShuffle() {
        val next = playbackManager.toggleShuffle()
        viewModelScope.launch { prefsStore.setShuffleEnabled(next) }
    }

    fun toggleFavorite(trackId: String) {
        viewModelScope.launch {
            val isFav = favoriteIds.value.contains(trackId)
            repository.toggleFavorite(trackId, isFav)
        }
    }

    // ---- DSP Controls ----
    fun updateDsp(transform: (DspSettings) -> DspSettings) {
        val updated = transform(_dspSettings.value)
        _dspSettings.value = updated
        // Real-time DSP audio updates immediately (lock-free volatile write)
        dspProcessor.updateSettings(updated)
        // Disk serialization to DataStore is debounced so slider drags cause zero I/O or GC stalls
        dspSaveJob?.cancel()
        dspSaveJob = viewModelScope.launch {
            delay(250L)
            prefsStore.saveDspSettings(updated)
        }
    }

    fun applyEqPreset(presetId: String) {
        val preset = EqPresets.ALL.firstOrNull { it.id == presetId } ?: return
        updateDsp {
            it.copy(
                eqEnabled = true,
                eqPresetId = preset.id,
                eqGainsDb = preset.gainsDb.toList(),
            )
        }
    }

    fun setEqBand(index: Int, gainDb: Float) {
        updateDsp {
            val mutable = it.eqGainsDb.toMutableList()
            if (index in mutable.indices) {
                mutable[index] = gainDb.coerceIn(-12f, 12f)
            }
            it.copy(eqEnabled = true, eqPresetId = "custom", eqGainsDb = mutable)
        }
    }

    fun resetAllDspToBypass() {
        updateDsp { DspSettings() }
    }

    fun saveDspProfile(name: String, description: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            repository.saveProfile(name, description, _dspSettings.value)
            _libraryState.update { it.copy(statusMessage = "Профиль «$name» сохранён") }
        }
    }

    fun applyDspProfile(profile: DspProfileEntity) {
        val parsed = DspSettings.fromJson(profile.settingsJson)
        _dspSettings.value = parsed
        dspProcessor.updateSettings(parsed)
        viewModelScope.launch { prefsStore.saveDspSettings(parsed) }
        _libraryState.update { it.copy(statusMessage = "Применён профиль «${profile.name}»") }
    }

    fun deleteDspProfile(id: Long) {
        viewModelScope.launch { repository.deleteProfile(id) }
    }

    // ---- Preferences ----
    fun setDynamicIslandEnabled(enabled: Boolean) {
        viewModelScope.launch { prefsStore.setDynamicIslandEnabled(enabled) }
    }

    fun setVisualizerType(type: VisualizerType) {
        viewModelScope.launch { prefsStore.setVisualizerType(type) }
    }

    fun setFixCp1251(enabled: Boolean) {
        viewModelScope.launch {
            prefsStore.setFixCp1251Tags(enabled)
            scheduleLibraryScan(hasPermission = _libraryState.value.hasPermission, initialSnapshot = null)
        }
    }

    fun setResumePlayback(enabled: Boolean) {
        viewModelScope.launch { prefsStore.setResumePlayback(enabled) }
    }

    fun setShowDemoTracks(enabled: Boolean) {
        viewModelScope.launch {
            prefsStore.setShowDemoTracks(enabled)
            scheduleLibraryScan(hasPermission = _libraryState.value.hasPermission, initialSnapshot = null)
        }
    }

    override fun onCleared() {
        scanJob?.cancel()
        dspSaveJob?.cancel()
        paletteJob?.cancel()
        playbackManager.release()
        super.onCleared()
    }
}
