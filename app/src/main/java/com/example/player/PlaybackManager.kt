package com.example.player

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.data.model.RepeatModeState
import com.example.data.model.Track
import com.example.dsp.AudioTelemetryBus
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PlaybackUiState(
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val durationMs: Long = 0L,
    val repeatMode: RepeatModeState = RepeatModeState.OFF,
    val shuffleEnabled: Boolean = false,
    val isConnected: Boolean = false,
    val playbackError: String? = null,
)

class PlaybackManager(
    private val context: Context,
    private val onTrackChanged: (Track?) -> Unit,
    private val onPersistPosition: (trackId: String, positionMs: Long) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var pollJob: Job? = null
    private var lastPersistAt = 0L

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private var trackLookup: Map<String, Track> = emptyMap()

    fun connect(initialRepeat: RepeatModeState, initialShuffle: Boolean) {
        if (controllerFuture != null) return
        _state.update { it.copy(repeatMode = initialRepeat, shuffleEnabled = initialShuffle) }

        val token = SessionToken(context, ComponentName(context, SavageMusicService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                runCatching { future.get() }.onSuccess { mc ->
                    controller = mc
                    mc.volume = 1.0f
                    mc.repeatMode = repeatToMedia3(initialRepeat)
                    mc.shuffleModeEnabled = initialShuffle
                    mc.addListener(playerListener)
                    _state.update { it.copy(isConnected = true) }
                    syncStateFromController()
                    if (mc.isPlaying) startPolling()
                }.onFailure { err ->
                    Log.e("SavageAudio", "MediaController connection failed", err)
                    _state.update { it.copy(playbackError = "Не удалось подключиться к аудиосервису") }
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying, playbackError = if (isPlaying) null else it.playbackError) }
            if (isPlaying) {
                controller?.volume = 1.0f
                startPolling()
            } else {
                stopPolling()
                AudioTelemetryBus.publishSilence()
                persistNow()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e("SavageAudio", "Player error: ${error.errorCodeName}", error)
            _state.update {
                it.copy(
                    isPlaying = false,
                    playbackError = "Ошибка звука: ${error.errorCodeName}",
                )
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncStateFromController()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            syncStateFromController()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            _state.update { it.copy(repeatMode = media3ToRepeat(repeatMode)) }
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            _state.update { it.copy(shuffleEnabled = shuffleModeEnabled) }
        }
    }

    fun clearError() {
        _state.update { it.copy(playbackError = null) }
    }

    private fun checkDeviceMediaVolume() {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val vol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (vol == 0) {
            _state.update { it.copy(playbackError = "Громкость мультимедиа на нуле — прибавьте звук устройства") }
        }
    }

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive) {
                val mc = controller ?: break
                if (!mc.isPlaying) break
                val pos = mc.currentPosition.coerceAtLeast(0L)
                val dur = mc.duration.coerceAtLeast(0L)
                _positionMs.value = pos
                val resolvedDur = if (dur > 0L) dur else (_state.value.currentTrack?.durationMs ?: 0L)
                if (resolvedDur != _state.value.durationMs) {
                    _state.update { it.copy(durationMs = resolvedDur) }
                }
                val now = System.currentTimeMillis()
                if (now - lastPersistAt > 5000L) {
                    lastPersistAt = now
                    persistNow()
                }
                delay(500L)
            }
        }
    }

    private fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    private fun persistNow() {
        val track = _state.value.currentTrack ?: return
        val pos = controller?.currentPosition ?: _positionMs.value
        onPersistPosition(track.id, pos.coerceAtLeast(0L))
    }

    private fun syncStateFromController() {
        val mc = controller ?: return
        val mediaId = mc.currentMediaItem?.mediaId
        val track = mediaId?.let { trackLookup[it] } ?: _state.value.queue.getOrNull(mc.currentMediaItemIndex)
        val idx = mc.currentMediaItemIndex
        val dur = mc.duration.coerceAtLeast(0L)
        val changed = track?.id != _state.value.currentTrack?.id
        _positionMs.value = mc.currentPosition.coerceAtLeast(0L)
        _state.update {
            it.copy(
                currentIndex = idx,
                currentTrack = track,
                isPlaying = mc.isPlaying,
                durationMs = if (dur > 0L) dur else (track?.durationMs ?: 0L),
                repeatMode = media3ToRepeat(mc.repeatMode),
                shuffleEnabled = mc.shuffleModeEnabled,
            )
        }
        if (changed) {
            onTrackChanged(track)
        }
    }

    fun playQueue(tracks: List<Track>, startIndex: Int, startPositionMs: Long = 0L, autoPlay: Boolean = true) {
        if (tracks.isEmpty()) return
        val safeIdx = startIndex.coerceIn(0, tracks.lastIndex)
        trackLookup = tracks.associateBy { it.id }
        val items = tracks.map { it.toMediaItem() }
        val mc = controller
        _positionMs.value = startPositionMs.coerceAtLeast(0L)
        _state.update {
            it.copy(
                queue = tracks,
                currentIndex = safeIdx,
                currentTrack = tracks[safeIdx],
                durationMs = tracks[safeIdx].durationMs,
            )
        }
        onTrackChanged(tracks[safeIdx])
        if (autoPlay) checkDeviceMediaVolume()
        if (mc != null) {
            mc.volume = 1.0f
            mc.setMediaItems(items, safeIdx, startPositionMs.coerceAtLeast(0L))
            mc.prepare()
            mc.playWhenReady = autoPlay
        } else {
            scope.launch {
                // Retry briefly if MediaController is finishing async connection
                repeat(15) {
                    delay(120L)
                    controller?.let { ready ->
                        ready.volume = 1.0f
                        ready.setMediaItems(items, safeIdx, startPositionMs.coerceAtLeast(0L))
                        ready.prepare()
                        ready.playWhenReady = autoPlay
                        return@launch
                    }
                }
            }
        }
    }

    fun togglePlayPause() {
        val mc = controller ?: return
        if (mc.isPlaying) {
            mc.pause()
        } else {
            checkDeviceMediaVolume()
            mc.volume = 1.0f
            if (mc.mediaItemCount == 0 && _state.value.queue.isNotEmpty()) {
                playQueue(_state.value.queue, _state.value.currentIndex.coerceAtLeast(0), _positionMs.value, true)
            } else {
                mc.play()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceIn(0L, _state.value.durationMs.coerceAtLeast(0L))
        controller?.seekTo(clamped)
        _positionMs.value = clamped
        persistNow()
    }

    fun next() {
        controller?.let {
            if (it.hasNextMediaItem()) it.seekToNextMediaItem() else it.seekToDefaultPosition(0)
        }
    }

    fun previous() {
        controller?.let {
            if (it.currentPosition > 3500L) it.seekTo(0L)
            else if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem()
            else it.seekTo(0L)
        }
    }

    fun cycleRepeatMode(): RepeatModeState {
        val next = when (_state.value.repeatMode) {
            RepeatModeState.OFF -> RepeatModeState.ALL
            RepeatModeState.ALL -> RepeatModeState.ONE
            RepeatModeState.ONE -> RepeatModeState.OFF
        }
        controller?.repeatMode = repeatToMedia3(next)
        _state.update { it.copy(repeatMode = next) }
        return next
    }

    fun toggleShuffle(): Boolean {
        val next = !_state.value.shuffleEnabled
        controller?.shuffleModeEnabled = next
        _state.update { it.copy(shuffleEnabled = next) }
        return next
    }

    fun release() {
        persistNow()
        stopPolling()
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        scope.cancel()
    }

    private fun repeatToMedia3(mode: RepeatModeState): Int = when (mode) {
        RepeatModeState.OFF -> Player.REPEAT_MODE_OFF
        RepeatModeState.ALL -> Player.REPEAT_MODE_ALL
        RepeatModeState.ONE -> Player.REPEAT_MODE_ONE
    }

    private fun media3ToRepeat(mode: Int): RepeatModeState = when (mode) {
        Player.REPEAT_MODE_ALL -> RepeatModeState.ALL
        Player.REPEAT_MODE_ONE -> RepeatModeState.ONE
        else -> RepeatModeState.OFF
    }

    private fun Track.toMediaItem(): MediaItem {
        val metaBuilder = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(album)
            .setExtras(Bundle().apply { putString("format", qualityBadge) })
        artworkUri?.let { metaBuilder.setArtworkUri(Uri.parse(it)) }
        return MediaItem.Builder()
            .setMediaId(id)
            .setUri(uri)
            .setMediaMetadata(metaBuilder.build())
            .build()
    }
}
