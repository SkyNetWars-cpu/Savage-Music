package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.model.AppDestination
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.CompositionLocalProvider
import com.example.ui.components.ClassicMiniPlayerBar
import com.example.ui.components.DynamicIslandPill
import com.example.ui.components.LivingCoverBackground
import com.example.ui.components.LocalGlassBackdrop
import com.example.ui.components.glassAmbientBlurSource
import com.example.ui.components.glassContentBlurSource
import com.example.ui.components.realLiquidGlass
import com.example.ui.components.rememberGlassBackdropState
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.NowPlayingScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.theme.LocalCoverPalette
import com.example.ui.theme.SavageMusicTheme
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            val vm: MainViewModel = viewModel()
            val palette by vm.coverPalette.collectAsStateWithLifecycle()

            // Handle ACTION_VIEW intents for opening external audio files directly
            LaunchedEffect(intent?.data) {
                intent?.data?.let { uri ->
                    if (intent.action == Intent.ACTION_VIEW) {
                        vm.importAudioUris(listOf(uri))
                        vm.navigateTo(AppDestination.PLAYER)
                    }
                }
            }

            SavageMusicTheme(coverPalette = palette) {
                SavageMusicRoot(vm)
            }
        }
    }
}

@Composable
private fun SavageMusicRoot(vm: MainViewModel) {
    val context = LocalContext.current
    val destination by vm.destination.collectAsStateWithLifecycle()
    val library by vm.libraryState.collectAsStateWithLifecycle()
    val playback by vm.playbackState.collectAsStateWithLifecycle()
    val dsp by vm.dspSettings.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val profiles by vm.savedProfiles.collectAsStateWithLifecycle()
    val favoriteIds by vm.favoriteIds.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    val audioPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results[audioPermission] == true
        vm.onPermissionResult(granted)
    }

    val openAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
            }
            vm.importAudioUris(uris)
        }
    }

    // Check existing permission on launch
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED
        if (granted) vm.onPermissionResult(true)
    }

    LaunchedEffect(library.statusMessage) {
        library.statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            vm.clearStatusMessage()
        }
    }

    LaunchedEffect(playback.playbackError) {
        playback.playbackError?.let { err ->
            snackbarHostState.showSnackbar(err)
            vm.clearPlaybackError()
        }
    }

    val requestAudioPermission = {
        val perms = buildList {
            add(audioPermission)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        permissionLauncher.launch(perms)
    }

    val pickAudioFiles = {
        openAudioLauncher.launch(arrayOf("audio/*"))
    }

    val backdropState = rememberGlassBackdropState()
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomOverlayReserve = if (destination == AppDestination.PLAYER) {
        navBottom
    } else if (playback.currentTrack != null) {
        navBottom + 148.dp
    } else {
        navBottom + 84.dp
    }

    CompositionLocalProvider(LocalGlassBackdrop provides backdropState) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Layer 1 + 2: Full-bleed living cover background + screen capture (disabled on Player where no floating glass bar overlays it)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .glassContentBlurSource(
                        state = backdropState,
                        enabled = destination != AppDestination.PLAYER,
                    ),
            ) {
                val ambientPaletteKey = LocalCoverPalette.current.hashCode()
                LivingCoverBackground(
                    isPlaying = playback.isPlaying,
                    intensity = if (destination == AppDestination.PLAYER) 1.15f else 0.92f,
                    modifier = Modifier.glassAmbientBlurSource(
                        state = backdropState,
                        isAnimated = playback.isPlaying,
                        paletteKey = ambientPaletteKey,
                    ),
                )

                val screenInsets = PaddingValues(
                    top = statusTop,
                    bottom = bottomOverlayReserve,
                )
                AnimatedContent(
                    targetState = destination,
                    transitionSpec = {
                        if (targetState == AppDestination.PLAYER) {
                            (slideInVertically { it / 3 } + fadeIn()) togetherWith fadeOut()
                        } else if (initialState == AppDestination.PLAYER) {
                            fadeIn() togetherWith (slideOutVertically { it / 3 } + fadeOut())
                        } else {
                            fadeIn() togetherWith fadeOut()
                        }
                    },
                    label = "nav_content",
                ) { screen ->
                    when (screen) {
                        AppDestination.LIBRARY -> LibraryScreen(
                            state = library,
                            currentTrackId = playback.currentTrack?.id,
                            isPlaying = playback.isPlaying,
                            favoriteIds = favoriteIds,
                            onTabSelected = vm::setLibraryTab,
                            onSearchChange = vm::setSearchQuery,
                            onPlayTrack = vm::playTrack,
                            onToggleFavorite = vm::toggleFavorite,
                            onRequestPermission = requestAudioPermission,
                            onPickFiles = pickAudioFiles,
                            onRescan = vm::rescanLibrary,
                            onSelectAlbum = vm::selectAlbumFilter,
                            onSelectArtist = vm::selectArtistFilter,
                            onSelectFolder = vm::selectFolderFilter,
                            contentPadding = screenInsets,
                        )

                        AppDestination.PLAYER -> NowPlayingScreen(
                            playback = playback,
                            positionMsFlow = vm.positionMs,
                            dsp = dsp,
                            visualizerType = prefs.visualizerType,
                            isFavorite = playback.currentTrack?.let { favoriteIds.contains(it.id) } ?: false,
                            onCollapse = { vm.navigateTo(AppDestination.LIBRARY) },
                            onOpenStudio = { vm.navigateTo(AppDestination.STUDIO) },
                            onSelectVisualizer = vm::setVisualizerType,
                            onTogglePlay = vm::togglePlayPause,
                            onNext = vm::nextTrack,
                            onPrev = vm::previousTrack,
                            onSeek = vm::seekTo,
                            onToggleShuffle = vm::toggleShuffle,
                            onCycleRepeat = vm::cycleRepeat,
                            onToggleFavorite = {
                                playback.currentTrack?.id?.let { vm.toggleFavorite(it) }
                            },
                            contentPadding = screenInsets,
                        )

                        AppDestination.STUDIO -> StudioScreen(
                            dsp = dsp,
                            isPlaying = playback.isPlaying,
                            profiles = profiles,
                            onUpdateDsp = vm::updateDsp,
                            onSelectEqPreset = vm::applyEqPreset,
                            onEqBandChange = vm::setEqBand,
                            onResetAll = vm::resetAllDspToBypass,
                            onSaveProfile = vm::saveDspProfile,
                            onApplyProfile = vm::applyDspProfile,
                            onDeleteProfile = vm::deleteDspProfile,
                            contentPadding = screenInsets,
                        )

                        AppDestination.SETTINGS -> SettingsScreen(
                            prefs = prefs,
                            onDynamicIslandChange = vm::setDynamicIslandEnabled,
                            onVisualizerChange = vm::setVisualizerType,
                            onFixCp1251Change = vm::setFixCp1251,
                            onResumeChange = vm::setResumePlayback,
                            onShowDemoChange = vm::setShowDemoTracks,
                            onRescanLibrary = {
                                if (!library.hasPermission) requestAudioPermission() else vm.rescanLibrary()
                            },
                            onPickFiles = pickAudioFiles,
                            contentPadding = screenInsets,
                        )
                    }
                }
            }

            // Layer 3: Floating sibling overlays (genuinely blur scrolling Layer 2 directly behind them!)
            if (destination != AppDestination.PLAYER) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    playback.currentTrack?.let { currentTrack ->
                        if (prefs.dynamicIslandEnabled) {
                            DynamicIslandPill(
                                track = currentTrack,
                                isPlaying = playback.isPlaying,
                                onExpand = { vm.navigateTo(AppDestination.PLAYER) },
                                onTogglePlay = { vm.togglePlayPause() },
                                onNext = { vm.nextTrack() },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            ClassicMiniPlayerBar(
                                track = currentTrack,
                                isPlaying = playback.isPlaying,
                                positionMsFlow = vm.positionMs,
                                durationMs = playback.durationMs,
                                onExpand = { vm.navigateTo(AppDestination.PLAYER) },
                                onTogglePlay = { vm.togglePlayPause() },
                                onNext = { vm.nextTrack() },
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                    }

                    LiquidGlassBottomNav(
                        current = destination,
                        onSelect = { vm.navigateTo(it) },
                    )
                }
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = statusTop + 8.dp, start = 16.dp, end = 16.dp),
            )
        }
    }
}

@Composable
private fun LiquidGlassBottomNav(
    current: AppDestination,
    onSelect: (AppDestination) -> Unit,
) {
    val palette = LocalCoverPalette.current
    val items = NAV_ITEMS

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .realLiquidGlass(
                shape = RoundedCornerShape(26.dp),
                useFullContentBlur = true,
                tintColor = Color(0xFF12151E),
                scrimAlpha = 0.80f,
                shadowElevation = 16.dp,
                borderAlpha = 0.15f,
            )
            .padding(horizontal = 6.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { item ->
            val selected = current == item.dest
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        if (selected) palette.primary.copy(alpha = 0.16f) else Color.Transparent
                    )
                    .clickable { onSelect(item.dest) }
                    .padding(vertical = 8.dp)
                    .testTag("nav_${item.dest.name.lowercase()}"),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = if (selected) item.activeIcon else item.inactiveIcon,
                    contentDescription = item.label,
                    tint = if (selected) palette.primary else TextMuted,
                    modifier = Modifier.size(21.dp),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = item.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) TextPrimary else TextMuted,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

private data class NavEntry(
    val dest: AppDestination,
    val label: String,
    val activeIcon: ImageVector,
    val inactiveIcon: ImageVector,
)

private val NAV_ITEMS = listOf(
    NavEntry(AppDestination.LIBRARY, "Медиатека", Icons.Rounded.LibraryMusic, Icons.Outlined.LibraryMusic),
    NavEntry(AppDestination.PLAYER, "Плеер", Icons.Rounded.PlayCircle, Icons.Outlined.PlayCircle),
    NavEntry(AppDestination.STUDIO, "Студия", Icons.Rounded.Tune, Icons.Outlined.Tune),
    NavEntry(AppDestination.SETTINGS, "Настройки", Icons.Rounded.Settings, Icons.Outlined.Settings),
)
