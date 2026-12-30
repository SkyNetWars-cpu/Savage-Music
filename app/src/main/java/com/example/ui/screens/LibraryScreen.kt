package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.model.LibraryTab
import com.example.data.model.Track
import com.example.data.scanner.Cp1251TagDecoder
import com.example.ui.components.AlbumArtwork
import com.example.ui.components.LiquidGlassCard
import com.example.ui.theme.LocalCoverPalette
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.viewmodel.LibraryUiState

@Composable
fun LibraryScreen(
    state: LibraryUiState,
    currentTrackId: String?,
    isPlaying: Boolean,
    favoriteIds: Set<String>,
    onTabSelected: (LibraryTab) -> Unit,
    onSearchChange: (String) -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onRequestPermission: () -> Unit,
    onPickFiles: () -> Unit,
    onRescan: () -> Unit,
    onSelectAlbum: (String?) -> Unit,
    onSelectArtist: (String?) -> Unit,
    onSelectFolder: (String?) -> Unit,
    contentPadding: PaddingValues,
) {
    val palette = LocalCoverPalette.current
    val query = androidx.compose.runtime.remember(state.searchQuery) {
        state.searchQuery.trim().lowercase()
    }
    val filteredTracks = androidx.compose.runtime.remember(
        state.tracks,
        query,
        state.selectedAlbum,
        state.selectedArtist,
        state.selectedFolder,
    ) {
        state.tracks.filter { track ->
            val matchesSearch = query.isEmpty() ||
                track.title.lowercase().contains(query) ||
                track.artist.lowercase().contains(query) ||
                track.album.lowercase().contains(query) ||
                track.folderName.lowercase().contains(query)
            val matchesAlbum = state.selectedAlbum == null || track.album == state.selectedAlbum
            val matchesArtist = state.selectedArtist == null || track.artist == state.selectedArtist
            val matchesFolder = state.selectedFolder == null || track.folderName == state.selectedFolder
            matchesSearch && matchesAlbum && matchesArtist && matchesFolder
        }
    }
    val albumGroups = androidx.compose.runtime.remember(state.tracks) {
        state.tracks.groupBy { it.album }.entries.toList()
    }
    val artistGroups = androidx.compose.runtime.remember(state.tracks) {
        state.tracks.groupBy { it.artist }.entries.toList()
    }
    val folderGroups = androidx.compose.runtime.remember(state.tracks) {
        state.tracks.groupBy { it.folderName }.entries.toList()
    }

    val showingFilteredDetail = state.selectedAlbum != null || state.selectedArtist != null || state.selectedFolder != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding()),
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = "Savage Music",
                    style = MaterialTheme.typography.displaySmall,
                    color = TextPrimary,
                )
                Text(
                    text = "${state.tracks.size} треков • CP1251 / Hi-Res",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.primary.copy(alpha = 0.9f),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onPickFiles,
                    modifier = Modifier.testTag("import_audio_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Добавить аудиофайлы",
                        tint = TextPrimary,
                    )
                }
                IconButton(
                    onClick = {
                        if (!state.hasPermission) onRequestPermission() else onRescan()
                    },
                    modifier = Modifier.testTag("rescan_library_button"),
                ) {
                    if (state.isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = palette.primary,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Обновить медиатеку",
                            tint = TextSecondary,
                        )
                    }
                }
            }
        }

        // Permission prompt banner (compact, non-blocking)
        AnimatedVisibility(visible = !state.hasPermission) {
            LiquidGlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                shape = RoundedCornerShape(18.dp),
                tint = palette.primary.copy(alpha = 0.12f),
                borderAlpha = 0.30f,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = "Подключить музыку с телефона",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                        )
                        Text(
                            text = "MP3, FLAC, OGG, WAV, M4A/AAC • без кракозябр",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    Button(
                        onClick = onRequestPermission,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.primary,
                            contentColor = Color(0xFF06070A),
                        ),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("grant_audio_permission_button"),
                    ) {
                        Text("Открыть", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Search input
        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = onSearchChange,
            placeholder = {
                Text("Поиск песен, альбомов, папок…", color = TextMuted, style = MaterialTheme.typography.bodyMedium)
            },
            leadingIcon = {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = TextSecondary)
            },
            trailingIcon = {
                if (state.searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchChange("") }) {
                        Icon(Icons.Rounded.Clear, contentDescription = "Очистить", tint = TextSecondary)
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(18.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color.White.copy(alpha = 0.08f),
                unfocusedContainerColor = Color.White.copy(alpha = 0.05f),
                focusedBorderColor = palette.primary.copy(alpha = 0.65f),
                unfocusedBorderColor = Color.White.copy(alpha = 0.12f),
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary,
                cursorColor = palette.primary,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .testTag("library_search_input"),
        )

        // Category pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LibraryTab.entries.forEach { tab ->
                val active = state.activeTab == tab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (active) palette.primary.copy(alpha = 0.22f)
                            else Color.White.copy(alpha = 0.05f)
                        )
                        .border(
                            1.dp,
                            if (active) palette.primary.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.09f),
                            RoundedCornerShape(14.dp),
                        )
                        .clickable { onTabSelected(tab) }
                        .padding(vertical = 10.dp)
                        .testTag("library_tab_${tab.name.lowercase()}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = tab.labelRu,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) TextPrimary else TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Back breadcrumb when drilling into an Album / Artist / Folder
        if (showingFilteredDetail) {
            val label = state.selectedAlbum ?: state.selectedArtist ?: state.selectedFolder ?: ""
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        onSelectAlbum(null)
                        onSelectArtist(null)
                        onSelectFolder(null)
                    },
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад", tint = TextPrimary)
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.height(4.dp))

        if (filteredTracks.isEmpty() && !state.isScanning) {
            EmptyLibraryState(
                onPickFiles = onPickFiles,
                onRequestPermission = onRequestPermission,
                bottomPadding = contentPadding.calculateBottomPadding(),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = 6.dp,
                    bottom = contentPadding.calculateBottomPadding() + 18.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    state.activeTab == LibraryTab.SONGS || showingFilteredDetail || query.isNotEmpty() -> {
                        items(filteredTracks, key = { it.id }) { track ->
                            TrackListRow(
                                track = track,
                                isCurrent = track.id == currentTrackId,
                                isPlaying = isPlaying && track.id == currentTrackId,
                                isFavorite = favoriteIds.contains(track.id),
                                onClick = { onPlayTrack(track, filteredTracks) },
                                onToggleFavorite = { onToggleFavorite(track.id) },
                            )
                        }
                    }

                    state.activeTab == LibraryTab.ALBUMS -> {
                        items(albumGroups, key = { "alb_${it.key}" }) { (album, tracks) ->
                            GroupRowCard(
                                title = album,
                                subtitle = "${tracks.firstOrNull()?.artist ?: ""} • ${tracks.size} трек(ов)",
                                icon = Icons.Rounded.Album,
                                sampleTrack = tracks.firstOrNull(),
                                onClick = { onSelectAlbum(album) },
                            )
                        }
                    }

                    state.activeTab == LibraryTab.ARTISTS -> {
                        items(artistGroups, key = { "art_${it.key}" }) { (artist, tracks) ->
                            GroupRowCard(
                                title = artist,
                                subtitle = "${tracks.map { it.album }.distinct().size} альб. • ${tracks.size} трек(ов)",
                                icon = Icons.Rounded.Person,
                                sampleTrack = tracks.firstOrNull(),
                                onClick = { onSelectArtist(artist) },
                            )
                        }
                    }

                    state.activeTab == LibraryTab.FOLDERS -> {
                        items(folderGroups, key = { "fld_${it.key}" }) { (folder, tracks) ->
                            GroupRowCard(
                                title = folder,
                                subtitle = "${tracks.size} аудиофайл(ов)",
                                icon = Icons.Rounded.FolderOpen,
                                sampleTrack = tracks.firstOrNull(),
                                onClick = { onSelectFolder(folder) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackListRow(
    track: Track,
    isCurrent: Boolean,
    isPlaying: Boolean,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val palette = LocalCoverPalette.current
    LiquidGlassCard(
        shape = RoundedCornerShape(16.dp),
        tint = if (isCurrent) androidx.compose.ui.graphics.lerp(Color(0xFF13161E), palette.primary, 0.14f) else Color(0xFF13161E),
        borderAlpha = if (isCurrent) 0.24f else 0.08f,
        shadowElevation = if (isCurrent) 6.dp else 2.dp,
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("track_row_${track.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(contentAlignment = Alignment.Center) {
                AlbumArtwork(
                    track = track,
                    cornerRadius = 12.dp,
                    modifier = Modifier.size(50.dp),
                )
                if (isPlaying) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black.copy(alpha = 0.48f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = "Воспроизводится",
                            tint = palette.primary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (isCurrent) palette.primary else TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = track.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = if (track.isDemo) "РЕФЕРЕНС • ${track.format}" else track.format,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (track.format == "FLAC" || track.format == "WAV") palette.tertiary else TextSecondary,
                        )
                    }
                    Text(
                        text = Cp1251TagDecoder.formatDuration(track.durationMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted,
                    )
                }
            }
            IconButton(
                onClick = onToggleFavorite,
                modifier = Modifier.testTag("fav_button_${track.id}"),
            ) {
                Icon(
                    imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = if (isFavorite) "Убрать из избранного" else "В избранное",
                    tint = if (isFavorite) Color(0xFFFF5A79) else TextMuted,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun GroupRowCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    sampleTrack: Track?,
    onClick: () -> Unit,
) {
    val palette = LocalCoverPalette.current
    LiquidGlassCard(
        shape = RoundedCornerShape(18.dp),
        borderAlpha = 0.14f,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (sampleTrack != null) {
                AlbumArtwork(sampleTrack, modifier = Modifier.size(50.dp), cornerRadius = 12.dp)
            } else {
                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .clip(CircleShape)
                        .background(palette.primary.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = palette.primary)
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1)
            }
        }
    }
}

@Composable
private fun EmptyLibraryState(
    onPickFiles: () -> Unit,
    onRequestPermission: () -> Unit,
    bottomPadding: androidx.compose.ui.unit.Dp,
) {
    val palette = LocalCoverPalette.current
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_empty_headphones_1798621959736)
    } else null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp)
            .padding(bottom = bottomPadding + 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AsyncImage(
            model = R.drawable.img_empty_headphones_1798621959736,
            contentDescription = "Наушники Savage Music",
            placeholder = previewPainter,
            error = previewPainter,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(180.dp)
                .clip(RoundedCornerShape(32.dp))
                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(32.dp)),
        )
        Spacer(Modifier.height(20.dp))
        Text(
            text = "Ничего не найдено",
            style = MaterialTheme.typography.headlineSmall,
            color = TextPrimary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Выдайте доступ к аудиофайлам или выберите треки напрямую из папки телефона.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = onRequestPermission,
                colors = ButtonDefaults.buttonColors(containerColor = palette.primary, contentColor = Color(0xFF06070A)),
                shape = RoundedCornerShape(16.dp),
            ) {
                Text("Сканировать", fontWeight = FontWeight.Bold)
            }
            Button(
                onClick = onPickFiles,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.12f), contentColor = TextPrimary),
                shape = RoundedCornerShape(16.dp),
            ) {
                Text("Выбрать файлы")
            }
        }
    }
}
