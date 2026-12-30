package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SmartButton
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.UserPreferences
import com.example.data.model.VisualizerType
import com.example.ui.components.LiquidGlassCard
import com.example.ui.theme.GlassWhiteLow
import com.example.ui.theme.LocalCoverPalette
import com.example.ui.theme.SignalGreen
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmAmber

/**
 * Compact, refined Apple iOS / Xiaomi HyperOS style grouped Settings list:
 * - Small 28.dp rounded-square icon badges
 * - Dense ~50.dp single-line rows
 * - Inset hairline dividers matching icon alignment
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
            start = 16.dp,
            end = 16.dp,
            top = 12.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
    ) {
        item {
            Text(
                text = "Настройки",
                style = MaterialTheme.typography.displaySmall,
                color = TextPrimary,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            )
        }

        // Section: Interface
        item { SectionCaption("ИНТЕРФЕЙС") }
        item {
            LiquidGlassCard(shape = RoundedCornerShape(16.dp), shadowElevation = 4.dp) {
                Column {
                    IosSwitchRow(
                        icon = Icons.Rounded.SmartButton,
                        iconBg = palette.primary,
                        title = "Dynamic Island",
                        checked = prefs.dynamicIslandEnabled,
                        onCheckedChange = onDynamicIslandChange,
                        testTag = "settings_dynamic_island_switch",
                    )
                    InsetDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SettingsIconBadge(Icons.Rounded.GraphicEq, palette.secondary)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Визуализатор",
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimary,
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                VisualizerType.entries.forEach { viz ->
                                    val selected = prefs.visualizerType == viz
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(
                                                if (selected) palette.primary.copy(alpha = 0.24f)
                                                else Color.White.copy(alpha = 0.06f)
                                            )
                                            .clickable { onVisualizerChange(viz) }
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                    ) {
                                        Text(
                                            text = viz.shortLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                            color = if (selected) palette.primary else TextSecondary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Section: Playback
        item { SectionCaption("ВОСПРОИЗВЕДЕНИЕ") }
        item {
            LiquidGlassCard(shape = RoundedCornerShape(16.dp), shadowElevation = 4.dp) {
                Column {
                    IosSwitchRow(
                        icon = Icons.Rounded.AudioFile,
                        iconBg = SignalGreen,
                        title = "Продолжать с того же места",
                        checked = prefs.resumePlaybackOnStart,
                        onCheckedChange = onResumeChange,
                        testTag = "settings_resume_switch",
                    )
                    InsetDivider()
                    IosSwitchRow(
                        icon = Icons.Rounded.Translate,
                        iconBg = WarmAmber,
                        title = "Исправлять теги CP1251",
                        checked = prefs.fixCp1251Tags,
                        onCheckedChange = onFixCp1251Change,
                        testTag = "settings_cp1251_switch",
                    )
                    InsetDivider()
                    IosSwitchRow(
                        icon = Icons.Rounded.GraphicEq,
                        iconBg = Color(0xFFB5A8E5),
                        title = "Референс-треки DSP",
                        checked = prefs.showDemoTracksWhenEmpty,
                        onCheckedChange = onShowDemoChange,
                        testTag = "settings_demo_tracks_switch",
                    )
                }
            }
        }

        // Section: Library
        item { SectionCaption("МЕДИАТЕКА") }
        item {
            LiquidGlassCard(shape = RoundedCornerShape(16.dp), shadowElevation = 4.dp) {
                Column {
                    IosActionRow(
                        icon = Icons.Rounded.Refresh,
                        iconBg = palette.primary,
                        title = "Пересканировать музыку",
                        onClick = onRescanLibrary,
                    )
                    InsetDivider()
                    IosActionRow(
                        icon = Icons.Rounded.Add,
                        iconBg = Color(0xFF8EA1B8),
                        title = "Добавить файлы вручную",
                        onClick = onPickFiles,
                    )
                }
            }
        }

        // Section: About
        item { SectionCaption("О ПРИЛОЖЕНИИ") }
        item {
            LiquidGlassCard(shape = RoundedCornerShape(16.dp), shadowElevation = 4.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SettingsIconBadge(Icons.Rounded.Info, Color(0xFF7B8599))
                    Spacer(Modifier.width(12.dp))
                    Text("Savage Music", style = MaterialTheme.typography.titleSmall, color = TextPrimary, modifier = Modifier.weight(1f))
                    Text("1.0 • APK в меню", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                }
            }
        }
    }
}

@Composable
private fun SectionCaption(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = TextMuted,
        modifier = Modifier.padding(start = 14.dp, top = 18.dp, bottom = 6.dp),
    )
}

@Composable
private fun SettingsIconBadge(icon: ImageVector, bgColor: Color) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor.copy(alpha = 0.22f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = bgColor,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun InsetDivider() {
    HorizontalDivider(
        color = Color.White.copy(alpha = 0.06f),
        thickness = 0.6.dp,
        modifier = Modifier.padding(start = 54.dp),
    )
}

@Composable
private fun IosSwitchRow(
    icon: ImageVector,
    iconBg: Color,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    val palette = LocalCoverPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(start = 14.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIconBadge(icon, iconBg)
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = TextPrimary,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF0A0B0F),
                checkedTrackColor = palette.primary,
                uncheckedThumbColor = TextSecondary,
                uncheckedTrackColor = GlassWhiteLow,
                uncheckedBorderColor = Color.White.copy(alpha = 0.10f),
            ),
            modifier = Modifier
                .scale(0.84f)
                .testTag(testTag),
        )
    }
}

@Composable
private fun IosActionRow(
    icon: ImageVector,
    iconBg: Color,
    title: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clickable { onClick() }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIconBadge(icon, iconBg)
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = TextPrimary,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = TextMuted,
            modifier = Modifier.size(18.dp),
        )
    }
}
