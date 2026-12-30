package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.UserPreferences
import com.example.data.model.VisualizerType
import com.example.ui.components.LiquidGlassCard
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.GlassWhiteLow
import com.example.ui.theme.LocalCoverPalette
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * Clean, minimal iOS-style grouped Settings screen.
 */
@Composable
fun SettingsScreen(
    prefs: UserPreferences,
    onDynamicIslandChange: (Boolean) -> Unit,
    onVisualizerChange: (VisualizerType) -> Unit,
    onFixCp1251Change: (Boolean) -> Unit,
    onResumeChange: (Boolean) -> Unit,
    onShowDemoChange: (Boolean) -> Unit,
    onRescanLibrary: () -> Unit,
    onPickFiles: () -> Unit,
    contentPadding: PaddingValues,
) {
    val palette = LocalCoverPalette.current

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding()),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = 12.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                text = "Настройки",
                style = MaterialTheme.typography.displaySmall,
                color = TextPrimary,
            )
        }

        // Group 1: Interface
        item { GroupTitle("ИНТЕРФЕЙС") }
        item {
            LiquidGlassCard(shape = RoundedCornerShape(22.dp)) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    SimpleSwitchRow(
                        title = "Dynamic Island",
                        subtitle = "Плавающий островок в свёрнутом режиме",
                        checked = prefs.dynamicIslandEnabled,
                        onCheckedChange = onDynamicIslandChange,
                        testTag = "settings_dynamic_island_switch",
                    )
                    GlassDivider()
                    Column(modifier = Modifier.padding(vertical = 10.dp)) {
                        Text(
                            text = "Визуализатор",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            VisualizerType.entries.forEach { viz ->
                                val selected = prefs.visualizerType == viz
                                FilterChip(
                                    selected = selected,
                                    onClick = { onVisualizerChange(viz) },
                                    label = {
                                        Text(
                                            viz.shortLabel,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = palette.primary.copy(alpha = 0.24f),
                                        selectedLabelColor = TextPrimary,
                                        containerColor = Color.White.copy(alpha = 0.05f),
                                        labelColor = TextSecondary,
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = selected,
                                        borderColor = Color.White.copy(alpha = 0.12f),
                                        selectedBorderColor = palette.primary,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Group 2: Playback & Tags
        item { GroupTitle("ПЛЕЕР") }
        item {
            LiquidGlassCard(shape = RoundedCornerShape(22.dp)) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    SimpleSwitchRow(
                        title = "Продолжать с того же места",
                        checked = prefs.resumePlaybackOnStart,
                        onCheckedChange = onResumeChange,
                        testTag = "settings_resume_switch",
                    )
                    GlassDivider()
                    SimpleSwitchRow(
                        title = "Русские теги CP1251",
                        subtitle = "Убирать кракозябры в старых MP3",
                        checked = prefs.fixCp1251Tags,
                        onCheckedChange = onFixCp1251Change,
                        testTag = "settings_cp1251_switch",
                    )
                    GlassDivider()
                    SimpleSwitchRow(
                        title = "Референс-треки DSP",
                        checked = prefs.showDemoTracksWhenEmpty,
                        onCheckedChange = onShowDemoChange,
                        testTag = "settings_demo_tracks_switch",
                    )
                }
            }
        }

        // Group 3: Library
        item { GroupTitle("МЕДИАТЕКА") }
        item {
            LiquidGlassCard(shape = RoundedCornerShape(22.dp)) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    SimpleActionRow(
                        icon = Icons.Rounded.Refresh,
                        title = "Пересканировать музыку",
                        tint = palette.primary,
                        onClick = onRescanLibrary,
                    )
                    GlassDivider()
                    SimpleActionRow(
                        icon = Icons.Rounded.Add,
                        title = "Добавить файлы вручную",
                        tint = TextPrimary,
                        onClick = onPickFiles,
                    )
                }
            }
        }

        // Minimal About footer
        item {
            Text(
                text = "Savage Music 1.0  •  Android 10+  •  Сборка APK доступна в меню экспорта AI Studio",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun GroupTitle(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = TextMuted,
        modifier = Modifier.padding(start = 6.dp, top = 4.dp),
    )
}

@Composable
private fun GlassDivider() {
    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
}

@Composable
private fun SimpleSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    subtitle: String? = null,
) {
    val palette = LocalCoverPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextMuted)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF06070A),
                checkedTrackColor = palette.primary,
                uncheckedTrackColor = GlassWhiteLow,
                uncheckedBorderColor = GlassBorder,
            ),
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun SimpleActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Spacer(Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
    }
}
