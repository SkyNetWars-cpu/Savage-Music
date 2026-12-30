package com.example.data.model

import androidx.annotation.DrawableRes

data class Track(
    val id: String,
    val uri: String,
    val filePath: String = "",
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long = -1L,
    val folderName: String,
    val folderPath: String,
    val durationMs: Long,
    val format: String,
    val bitrateKbps: Int = 0,
    val sampleRateHz: Int = 44100,
    val replayGainDb: Float = 0f,
    val sizeBytes: Long = 0L,
    val artworkUri: String? = null,
    @DrawableRes val bundledArtRes: Int? = null,
    val isDemo: Boolean = false,
    val dateAdded: Long = 0L,
) {
    val qualityBadge: String
        get() = when {
            format.equals("FLAC", true) || format.equals("WAV", true) ->
                if (sampleRateHz >= 88200) "Hi-Res $format" else "Lossless $format"
            bitrateKbps > 0 -> "$format • ${bitrateKbps} kbps"
            else -> format
        }
}

enum class LibraryTab(val labelRu: String) {
    SONGS("Песни"),
    ALBUMS("Альбомы"),
    ARTISTS("Исполнители"),
    FOLDERS("Папки"),
}

enum class RepeatModeState {
    OFF,
    ALL,
    ONE,
}

enum class VisualizerType(val labelRu: String, val shortLabel: String) {
    MIRROR_SPECTRUM("Зеркальный спектр", "Спектр"),
    COVER_RING("Кольцо вокруг обложки", "Кольцо"),
    WAVEFORM("Осциллограф (волна)", "Волна"),
    WATERFALL("Водопад (спектрограмма)", "Водопад"),
    VU_METERS("Стрелочные VU", "VU"),
    PARTICLES("Частицы", "Частицы"),
}

enum class AppDestination {
    LIBRARY,
    PLAYER,
    STUDIO,
    SETTINGS,
}
