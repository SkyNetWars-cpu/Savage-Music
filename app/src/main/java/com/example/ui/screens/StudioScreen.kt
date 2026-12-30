package com.example.ui.screens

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.DspProfileEntity
import com.example.data.model.AutoEqDatabase
import com.example.data.model.DspSettings
import com.example.data.model.HrtfMode
import com.example.data.model.ReplayGainMode
import com.example.ui.components.DspEffectControlCard
import com.example.ui.components.LiquidGlassCard
import com.example.ui.components.rememberAudioTelemetry
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.GlassWhiteLow
import com.example.ui.theme.LocalCoverPalette
import com.example.ui.theme.SignalGreen
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.TubeGold
import com.example.ui.theme.WarmAmber
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioScreen(
    dsp: DspSettings,
    isPlaying: Boolean,
    profiles: List<DspProfileEntity>,
    onUpdateDsp: ((DspSettings) -> DspSettings) -> Unit,
    onSelectEqPreset: (String) -> Unit,
    onEqBandChange: (Int, Float) -> Unit,
    onResetAll: () -> Unit,
    onSaveProfile: (String, String) -> Unit,
    onApplyProfile: (DspProfileEntity) -> Unit,
    onDeleteProfile: (Long) -> Unit,
    contentPadding: PaddingValues,
) {
    val palette = LocalCoverPalette.current
    val clipboard = LocalClipboardManager.current

    var showAutoEqSheet by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var copiedFeedback by remember { mutableStateOf(false) }

    val selectedHeadphone = remember(dsp.autoEqProfileId) {
        AutoEqDatabase.findById(dsp.autoEqProfileId)
    }
    val activeCount = dsp.activeEffectsCount()
    val isBitExact = dsp.masterBypass || !dsp.hasActiveProcessing()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding()),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = 10.dp,
            bottom = contentPadding.calculateBottomPadding() + 26.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header + Master A/B Bypass
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Студия", style = MaterialTheme.typography.displaySmall, color = TextPrimary)
                    Text(
                        text = if (isBitExact) "Чистый сигнал • без изменений" else "Float DSP • $activeCount активных эффектов",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isBitExact) TextSecondary else SignalGreen,
                    )
                }
                IconButton(
                    onClick = { showSaveDialog = true },
                    modifier = Modifier.testTag("studio_save_profile_button"),
                ) {
                    Icon(Icons.Rounded.BookmarkAdd, contentDescription = "Сохранить профиль", tint = palette.primary)
                }
                IconButton(
                    onClick = onResetAll,
                    modifier = Modifier.testTag("studio_reset_button"),
                ) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = "Сбросить всё в байпас", tint = TextSecondary)
                }
            }
        }

        // Master A/B Bypass Card
        item {
            LiquidGlassCard(
                shape = RoundedCornerShape(20.dp),
                tint = if (dsp.masterBypass) Color(0xFF1F1619).copy(alpha = 0.7f) else palette.primary.copy(alpha = 0.12f),
                borderAlpha = 0.30f,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (dsp.masterBypass) "A/B: БАЙПАС (оригинал)" else "A/B: ОБРАБОТКА АКТИВНА",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (dsp.masterBypass) WarmAmber else TextPrimary,
                        )
                        Text(
                            text = "Сравнение чистого звука и DSP-цепи в 1 касание",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    Switch(
                        checked = !dsp.masterBypass,
                        onCheckedChange = { enabled -> onUpdateDsp { it.copy(masterBypass = !enabled) } },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF06070A),
                            checkedTrackColor = SignalGreen,
                            uncheckedThumbColor = WarmAmber,
                            uncheckedTrackColor = GlassWhiteLow,
                        ),
                        modifier = Modifier.testTag("master_bypass_switch"),
                    )
                }
            }
        }

        // Live Analyzer & Telemetry (isolated recomposition scope)
        item {
            LiveStudioAnalyzerSlot(
                isPlaying = isPlaying,
                isBypassed = isBitExact,
            )
        }

        // Section: Core 4 Flagship Effects
        item { SectionHeader("ГЛАВНЫЕ ЭФФЕКТЫ", "Ядро премиального звука Savage") }

        item {
            DspEffectControlCard(
                title = "Гармонический эксайтер",
                subtitle = "Добавляет воздух, микродетали и чёткость выше 2.8 кГц",
                enabled = dsp.exciterEnabled,
                value = dsp.exciterAmount,
                valueLabel = "${(dsp.exciterAmount * 100).roundToInt()}%",
                onEnabledChange = { on -> onUpdateDsp { it.copy(exciterEnabled = on) } },
                onValueChange = { v -> onUpdateDsp { it.copy(exciterEnabled = true, exciterAmount = v) } },
                modifier = Modifier.testTag("dsp_exciter_card"),
            )
        }
        item {
            DspEffectControlCard(
                title = "Виртуальный бас",
                subtitle = "Психоакустические субгармоники для глубокого низа в наушниках",
                enabled = dsp.virtualBassEnabled,
                value = dsp.virtualBassAmount,
                valueLabel = "${(dsp.virtualBassAmount * 100).roundToInt()}%",
                accentColor = palette.secondary,
                onEnabledChange = { on -> onUpdateDsp { it.copy(virtualBassEnabled = on) } },
                onValueChange = { v -> onUpdateDsp { it.copy(virtualBassEnabled = true, virtualBassAmount = v) } },
                modifier = Modifier.testTag("dsp_vbass_card"),
            )
        }
        item {
            DspEffectControlCard(
                title = "Кроссфид (Bauer)",
                subtitle = "Естественное смешение каналов как на акустике, снижает усталость",
                enabled = dsp.crossfeedEnabled,
                value = dsp.crossfeedAmount,
                valueLabel = "${(dsp.crossfeedAmount * 100).roundToInt()}%",
                onEnabledChange = { on -> onUpdateDsp { it.copy(crossfeedEnabled = on) } },
                onValueChange = { v -> onUpdateDsp { it.copy(crossfeedEnabled = true, crossfeedAmount = v) } },
                modifier = Modifier.testTag("dsp_crossfeed_card"),
            )
        }
        item {
            DspEffectControlCard(
                title = "Тонкомпенсация (Loudness)",
                subtitle = "Контур ISO 226: баланс баса и верха на небольшой громкости",
                enabled = dsp.loudnessEnabled,
                value = dsp.loudnessAmount,
                valueLabel = "${(dsp.loudnessAmount * 100).roundToInt()}%",
                accentColor = palette.tertiary,
                onEnabledChange = { on -> onUpdateDsp { it.copy(loudnessEnabled = on) } },
                onValueChange = { v -> onUpdateDsp { it.copy(loudnessEnabled = true, loudnessAmount = v) } },
                modifier = Modifier.testTag("dsp_loudness_card"),
            )
        }

        // Section: 3D HRTF (MIT KEMAR)
        item { SectionHeader("3D-ЗВУК HRTF", "Бинауральная модель MIT KEMAR") }

        item {
            LiquidGlassCard(
                shape = RoundedCornerShape(24.dp),
                borderAlpha = if (dsp.hrtfEnabled && dsp.hrtfMode != HrtfMode.OFF) 0.30f else 0.12f,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.SurroundSound, contentDescription = null, tint = palette.primary)
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text("Пространственная сцена 3D", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                Text(dsp.hrtfMode.descriptionRu, style = MaterialTheme.typography.bodySmall, color = TextMuted)
                            }
                        }
                        Switch(
                            checked = dsp.hrtfEnabled && dsp.hrtfMode != HrtfMode.OFF,
                            onCheckedChange = { on ->
                                onUpdateDsp {
                                    it.copy(
                                        hrtfEnabled = on,
                                        hrtfMode = if (on && it.hrtfMode == HrtfMode.OFF) HrtfMode.SPEAKERS else it.hrtfMode,
                                    )
                                }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF06070A),
                                checkedTrackColor = palette.primary,
                                uncheckedTrackColor = GlassWhiteLow,
                                uncheckedBorderColor = GlassBorder,
                            ),
                            modifier = Modifier.testTag("hrtf_toggle_switch"),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    HrtfStageRadar(
                        mode = if (dsp.hrtfEnabled) dsp.hrtfMode else HrtfMode.OFF,
                        amount = dsp.hrtfAmount,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        HrtfMode.entries.forEach { mode ->
                            val selected = dsp.hrtfMode == mode && (dsp.hrtfEnabled || mode == HrtfMode.OFF)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) palette.primary.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.06f))
                                    .border(1.dp, if (selected) palette.primary else Color.White.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                                    .clickable {
                                        onUpdateDsp {
                                            it.copy(
                                                hrtfEnabled = mode != HrtfMode.OFF,
                                                hrtfMode = mode,
                                            )
                                        }
                                    }
                                    .padding(vertical = 8.dp)
                                    .testTag("hrtf_mode_${mode.name.lowercase()}"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    mode.labelRu,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) TextPrimary else TextSecondary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Глубина", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        Slider(
                            value = dsp.hrtfAmount,
                            onValueChange = { v -> onUpdateDsp { it.copy(hrtfAmount = v) } },
                            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = palette.primary),
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        )
                        Text("${(dsp.hrtfAmount * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = palette.primary)
                    }
                }
            }
        }

        // Section: AutoEq Headphones
        item { SectionHeader("AUTOEQ НАУШНИКИ", "Калибровка АЧХ под вашу модель") }

        item {
            LiquidGlassCard(
                shape = RoundedCornerShape(22.dp),
                borderAlpha = if (dsp.autoEqEnabled && selectedHeadphone.id != "none") 0.30f else 0.12f,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { showAutoEqSheet = true }
                                .padding(end = 8.dp)
                                .testTag("autoeq_selector_button"),
                        ) {
                            Icon(Icons.Rounded.Headphones, contentDescription = null, tint = palette.tertiary)
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(selectedHeadphone.displayName, style = MaterialTheme.typography.titleSmall, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (selectedHeadphone.id == "none") "Нажмите, чтобы выбрать наушники (25 моделей)"
                                    else "${selectedHeadphone.formFactor} • Preamp ${selectedHeadphone.preampDb} дБ",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.tertiary,
                                )
                            }
                        }
                        Switch(
                            checked = dsp.autoEqEnabled && selectedHeadphone.id != "none",
                            onCheckedChange = { on ->
                                if (on && selectedHeadphone.id == "none") showAutoEqSheet = true
                                else onUpdateDsp { it.copy(autoEqEnabled = on) }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF06070A),
                                checkedTrackColor = palette.tertiary,
                                uncheckedTrackColor = GlassWhiteLow,
                                uncheckedBorderColor = GlassBorder,
                            ),
                        )
                    }
                    if (selectedHeadphone.id != "none") {
                        Spacer(Modifier.height(10.dp))
                        EqCurvePreview(
                            gainsDb = selectedHeadphone.gainsDb.map { it * dsp.autoEqAmount },
                            activeColor = if (dsp.autoEqEnabled) palette.tertiary else TextMuted,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF07090E)),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Сила", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                            Slider(
                                value = dsp.autoEqAmount,
                                onValueChange = { v -> onUpdateDsp { it.copy(autoEqAmount = v) } },
                                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = palette.tertiary),
                                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                            )
                            Text("${(dsp.autoEqAmount * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = palette.tertiary)
                        }
                    }
                }
            }
        }

        // Section: 10-band EQ
        item {
            StudioEqualizerCard(
                enabled = dsp.eqEnabled,
                presetId = dsp.eqPresetId,
                gainsDb = dsp.eqGainsDb,
                onEnabledChange = { on -> onUpdateDsp { it.copy(eqEnabled = on) } },
                onSelectPreset = onSelectEqPreset,
                onBandChange = onEqBandChange,
            )
        }

        // Section: Studio Character & Dynamics
        item { SectionHeader("СТУДИЙНАЯ ОБРАБОТКА", "Окрас, динамика, сцена и комфорт") }

        item {
            DspEffectControlCard(
                title = "Ламповое тепло",
                subtitle = "Мягкое насыщение чётными гармониками (триод)",
                enabled = dsp.tubeWarmthEnabled,
                value = dsp.tubeWarmthAmount,
                valueLabel = "${(dsp.tubeWarmthAmount * 100).roundToInt()}%",
                accentColor = TubeGold,
                onEnabledChange = { on -> onUpdateDsp { it.copy(tubeWarmthEnabled = on) } },
                onValueChange = { v -> onUpdateDsp { it.copy(tubeWarmthEnabled = true, tubeWarmthAmount = v) } },
            )
        }
        item {
            DspEffectControlCard(
                title = "Атака (Transient Shaper)",
                subtitle = "Подчёркивает ударность бочки, щипков и барабанов",
                enabled = dsp.attackEnabled,
                value = dsp.attackAmount,
                valueLabel = "${(dsp.attackAmount * 100).roundToInt()}%",
                onEnabledChange = { on -> onUpdateDsp { it.copy(attackEnabled = on) } },
                onValueChange = { v -> onUpdateDsp { it.copy(attackEnabled = true, attackAmount = v) } },
            )
        }
        item {
            DspEffectControlCard(
                title = "Ширина стерео (M/S)",
                subtitle = "Расширение боковой составляющей звуковой сцены",
                enabled = dsp.stereoWidthEnabled,
                value = dsp.stereoWidthAmount,
                valueLabel = "%.2fx".format(1f + dsp.stereoWidthAmount * 0.85f),
                onEnabledChange = { on -> onUpdateDsp { it.copy(stereoWidthEnabled = on) } },
                onValueChange = { v -> onUpdateDsp { it.copy(stereoWidthEnabled = true, stereoWidthAmount = v) } },
            )
        }
        item {
            DspEffectControlCard(
                title = "Баланс каналов (L/R)",
                subtitle = "Точная центровка стереообраза под особенности слуха",
                enabled = dsp.balanceEnabled,
                value = dsp.balanceValue,
                valueRange = -1f..1f,
                valueLabel = when {
                    dsp.balanceValue < -0.04f -> "L ${(-dsp.balanceValue * 100).roundToInt()}"
                    dsp.balanceValue > 0.04f -> "R ${(dsp.balanceValue * 100).roundToInt()}"
                    else -> "C"
                },
                onEnabledChange = { on -> onUpdateDsp { it.copy(balanceEnabled = on) } },
                onValueChange = { v -> onUpdateDsp { it.copy(balanceEnabled = true, balanceValue = v) } },
            )
        }
        item {
            DspEffectControlCard(
                title = "Де-эссер",
                subtitle = "Сглаживает резкие сибилянты «с/ш/ц» около 6.2 кГц",
                enabled = dsp.deEsserEnabled,
                value = dsp.deEsserAmount,
                valueLabel = "${(dsp.deEsserAmount * 100).roundToInt()}%",
                onEnabledChange = { on -> onUpdateDsp { it.copy(deEsserEnabled = on) } },
                onValueChange = { v -> onUpdateDsp { it.copy(deEsserEnabled = true, deEsserAmount = v) } },
            )
        }
        item {
            DspEffectControlCard(
                title = "Ночной режим",
                subtitle = "Мягкий компрессор: выравнивает громкие пики и тихие детали",
                enabled = dsp.nightModeEnabled,
                value = dsp.nightModeAmount,
                valueLabel = "${(dsp.nightModeAmount * 100).roundToInt()}%",
                accentColor = palette.secondary,
                onEnabledChange = { on -> onUpdateDsp { it.copy(nightModeEnabled = on) } },
                onValueChange = { v -> onUpdateDsp { it.copy(nightModeEnabled = true, nightModeAmount = v) } },
            )
        }

        // Section: Output Loudness+ & ReplayGain
        item { SectionHeader("ГРОМКОСТЬ И ЗАЩИТА", "Лимитер без клиппинга и ReplayGain") }

        item {
            DspEffectControlCard(
                title = "Громкость+ и Лимитер",
                subtitle = "Усиление до +9 дБ с защитой от клиппинга (-0.3 dBFS)",
                enabled = dsp.limiterEnabled,
                value = dsp.loudnessPlusAmount,
                valueLabel = "+${"%.1f".format(dsp.loudnessPlusAmount * 9f)} дБ",
                accentColor = SignalGreen,
                onEnabledChange = { on -> onUpdateDsp { it.copy(limiterEnabled = on) } },
                onValueChange = { v -> onUpdateDsp { it.copy(limiterEnabled = true, loudnessPlusAmount = v) } },
            )
        }

        item {
            LiquidGlassCard(shape = RoundedCornerShape(22.dp)) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("ReplayGain", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    Text("Автовыравнивание громкости между треками", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        ReplayGainMode.entries.forEach { mode ->
                            val sel = dsp.replayGainMode == mode
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (sel) palette.primary.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.06f))
                                    .border(1.dp, if (sel) palette.primary else Color.White.copy(alpha = 0.1f), RoundedCornerShape(12.dp))
                                    .clickable { onUpdateDsp { it.copy(replayGainMode = mode) } }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(mode.labelRu, style = MaterialTheme.typography.bodySmall, color = if (sel) TextPrimary else TextSecondary)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Preamp", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        Slider(
                            value = dsp.replayGainPreampDb,
                            onValueChange = { v -> onUpdateDsp { it.copy(replayGainPreampDb = v) } },
                            valueRange = -12f..12f,
                            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = palette.primary),
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        )
                        Text("%+.1f дБ".format(dsp.replayGainPreampDb), style = MaterialTheme.typography.labelMedium, color = palette.primary)
                    }
                }
            }
        }

        // Section: Saved DSP Profiles
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SectionHeader("МОИ ПРОФИЛИ", "Сохраняйте и переключайте свои пресеты")
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(dsp.toJson()))
                        copiedFeedback = true
                    },
                ) {
                    Icon(
                        Icons.Rounded.ContentCopy,
                        contentDescription = "Скопировать профиль JSON",
                        tint = if (copiedFeedback) SignalGreen else TextSecondary,
                    )
                }
            }
        }

        items(profiles, key = { it.id }) { profile ->
            LiquidGlassCard(
                shape = RoundedCornerShape(18.dp),
                onClick = { onApplyProfile(profile) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(profile.name, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        if (profile.description.isNotBlank()) {
                            Text(profile.description, style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    TextButton(onClick = { onApplyProfile(profile) }) {
                        Text("Применить", color = palette.primary, fontWeight = FontWeight.Bold)
                    }
                    IconButton(onClick = { onDeleteProfile(profile.id) }) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Удалить профиль", tint = TextMuted, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }

    // AutoEq Headphone Picker Bottom Sheet
    if (showAutoEqSheet) {
        var search by remember { mutableStateOf("") }
        val filtered = remember(search) {
            AutoEqDatabase.PROFILES.filter {
                search.isBlank() || it.displayName.contains(search, ignoreCase = true) || it.formFactor.contains(search, ignoreCase = true)
            }
        }
        ModalBottomSheet(
            onDismissRequest = { showAutoEqSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF10131C),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text("База наушников AutoEq", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Поиск (Sony, Redmi, AirPods, HD600…)", color = TextMuted) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = TextSecondary) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.primary,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.14f),
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                LazyColumn(
                    modifier = Modifier.height(380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(filtered, key = { it.id }) { hp ->
                        val active = hp.id == dsp.autoEqProfileId
                        LiquidGlassCard(
                            shape = RoundedCornerShape(16.dp),
                            tint = if (active) palette.tertiary.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.04f),
                            borderAlpha = if (active) 0.45f else 0.10f,
                            onClick = {
                                onUpdateDsp {
                                    it.copy(
                                        autoEqProfileId = hp.id,
                                        autoEqEnabled = hp.id != "none",
                                    )
                                }
                                showAutoEqSheet = false
                            },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(hp.displayName, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                    Text("${hp.formFactor} • Preamp ${hp.preampDb} дБ", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                }
                                if (active) {
                                    Text("ВЫБРАНО", style = MaterialTheme.typography.labelSmall, color = palette.tertiary, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // Save Profile Dialog
    if (showSaveDialog) {
        var name by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            containerColor = Color(0xFF141824),
            title = { Text("Сохранить профиль DSP", color = TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Название") },
                        placeholder = { Text("Например: Redmi Buds — Бас") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = desc,
                        onValueChange = { desc = it },
                        label = { Text("Заметка (необязательно)") },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (name.isNotBlank()) {
                            onSaveProfile(name, desc)
                            showSaveDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.primary, contentColor = Color(0xFF06070A)),
                ) {
                    Text("Сохранить", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) { Text("Отмена", color = TextSecondary) }
            },
        )
    }
}

@Composable
private fun LiveStudioAnalyzerSlot(
    isPlaying: Boolean,
    isBypassed: Boolean,
) {
    val telemetry = rememberAudioTelemetry(isPlaying)
    StudioLiveAnalyzerCard(
        telemetry = telemetry,
        isBypassed = isBypassed,
    )
}

@Composable
private fun SectionHeader(title: String, subtitle: String) {
    Column(modifier = Modifier.padding(top = 6.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = LocalCoverPalette.current.primary, fontWeight = FontWeight.Bold)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextMuted)
    }
}
