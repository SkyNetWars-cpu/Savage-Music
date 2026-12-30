package com.example.data.model

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

enum class HrtfMode(val labelRu: String, val descriptionRu: String) {
    OFF("Выкл", "Чистое стерео без бинауральной обработки"),
    SPEAKERS("Колонки", "Студийные мониторы ±30° по MIT KEMAR"),
    CINEMA("Кино", "Широкая сцена и мягкие ранние отражения"),
    HALL("Зал", "Концертный объём и пространственная глубина"),
}

enum class ReplayGainMode(val labelRu: String) {
    OFF("Выкл"),
    TRACK("По треку"),
    ALBUM("По альбому"),
}

data class EqPreset(
    val id: String,
    val nameRu: String,
    val gainsDb: List<Float>,
)

object EqPresets {
    val FREQUENCIES_HZ = intArrayOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    val LABELS = arrayOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")

    val ALL: List<EqPreset> = listOf(
        EqPreset("flat", "Ровный", listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
        EqPreset("audiophile", "Аудиофил", listOf(1.5f, 1f, 0.5f, 0f, -0.5f, 0f, 0.8f, 1.5f, 2f, 1.5f)),
        EqPreset("bass_boost", "Глубокий бас", listOf(5.5f, 4.5f, 3f, 1f, 0f, 0f, 0f, 0.5f, 1f, 1f)),
        EqPreset("vocal", "Вокал", listOf(-1.5f, -1f, 0f, 1.5f, 3f, 3.5f, 2.5f, 1f, 0f, -0.5f)),
        EqPreset("rock", "Рок", listOf(3.5f, 2.5f, 1f, -1f, -1.5f, 0.5f, 2f, 3f, 3.5f, 2.5f)),
        EqPreset("electronic", "Электроника", listOf(4.5f, 3.5f, 1.5f, -0.5f, -1f, 0.5f, 1.5f, 2.5f, 3.5f, 3f)),
        EqPreset("jazz", "Джаз", listOf(2f, 1.5f, 0.5f, 1.5f, -0.5f, -0.5f, 0.5f, 1.5f, 2f, 2.5f)),
        EqPreset("classical", "Классика", listOf(2.5f, 1.5f, 0f, -0.5f, -0.5f, 0f, 0.5f, 2f, 3f, 3.5f)),
        EqPreset("acoustic", "Акустика", listOf(2f, 1.5f, 1f, 0.5f, 0.5f, 1f, 2f, 2.5f, 2f, 1.5f)),
        EqPreset("late_night", "Тихий вечер", listOf(3f, 2f, 0.5f, 0f, 0.5f, 1f, 0f, -1f, -1.5f, -2f)),
    )
}

data class DspSettings(
    val masterBypass: Boolean = false,
    // Core 4 flagship effects
    val exciterEnabled: Boolean = false,
    val exciterAmount: Float = 0.45f,
    val virtualBassEnabled: Boolean = false,
    val virtualBassAmount: Float = 0.5f,
    val crossfeedEnabled: Boolean = false,
    val crossfeedAmount: Float = 0.5f,
    val loudnessEnabled: Boolean = false,
    val loudnessAmount: Float = 0.45f,
    // 3D HRTF (MIT KEMAR inspired)
    val hrtfEnabled: Boolean = false,
    val hrtfMode: HrtfMode = HrtfMode.OFF,
    val hrtfAmount: Float = 0.65f,
    // 10-band EQ
    val eqEnabled: Boolean = false,
    val eqPresetId: String = "flat",
    val eqGainsDb: List<Float> = List(10) { 0f },
    // AutoEq Headphone correction
    val autoEqEnabled: Boolean = false,
    val autoEqProfileId: String = "none",
    val autoEqAmount: Float = 1.0f,
    // Studio Mastering & Character
    val tubeWarmthEnabled: Boolean = false,
    val tubeWarmthAmount: Float = 0.4f,
    val attackEnabled: Boolean = false,
    val attackAmount: Float = 0.45f,
    val stereoWidthEnabled: Boolean = false,
    val stereoWidthAmount: Float = 0.35f, // 0 = natural 1.0x, 1 = wide 1.85x
    val balanceEnabled: Boolean = false,
    val balanceValue: Float = 0f, // -1f (Left) .. 0f (Center) .. +1f (Right)
    val deEsserEnabled: Boolean = false,
    val deEsserAmount: Float = 0.45f,
    val nightModeEnabled: Boolean = false,
    val nightModeAmount: Float = 0.55f,
    // Output Loudness+ / Limiter & ReplayGain
    val limiterEnabled: Boolean = false,
    val loudnessPlusAmount: Float = 0.3f, // 0..1f => 0..+9 dB makeup into brickwall limiter
    val replayGainMode: ReplayGainMode = ReplayGainMode.OFF,
    val replayGainPreampDb: Float = 0f,
) {
    /**
     * Returns true ONLY when at least one effect would actually alter audio samples.
     * When false (or masterBypass == true), SavageDspProcessor performs a bit-exact passthrough.
     */
    fun hasActiveProcessing(): Boolean {
        if (masterBypass) return false
        if (exciterEnabled && exciterAmount > 0.001f) return true
        if (virtualBassEnabled && virtualBassAmount > 0.001f) return true
        if (crossfeedEnabled && crossfeedAmount > 0.001f) return true
        if (loudnessEnabled && loudnessAmount > 0.001f) return true
        if (hrtfEnabled && hrtfMode != HrtfMode.OFF && hrtfAmount > 0.001f) return true
        if (eqEnabled && eqGainsDb.any { abs(it) > 0.05f }) return true
        if (autoEqEnabled && autoEqProfileId != "none" && autoEqAmount > 0.001f) return true
        if (tubeWarmthEnabled && tubeWarmthAmount > 0.001f) return true
        if (attackEnabled && attackAmount > 0.001f) return true
        if (stereoWidthEnabled && stereoWidthAmount > 0.001f) return true
        if (balanceEnabled && abs(balanceValue) > 0.005f) return true
        if (deEsserEnabled && deEsserAmount > 0.001f) return true
        if (nightModeEnabled && nightModeAmount > 0.001f) return true
        if (limiterEnabled && loudnessPlusAmount > 0.001f) return true
        if (replayGainMode != ReplayGainMode.OFF && abs(replayGainPreampDb) > 0.05f) return true
        return false
    }

    fun activeEffectsCount(): Int {
        if (masterBypass) return 0
        var c = 0
        if (exciterEnabled) c++
        if (virtualBassEnabled) c++
        if (crossfeedEnabled) c++
        if (loudnessEnabled) c++
        if (hrtfEnabled && hrtfMode != HrtfMode.OFF) c++
        if (eqEnabled) c++
        if (autoEqEnabled && autoEqProfileId != "none") c++
        if (tubeWarmthEnabled) c++
        if (attackEnabled) c++
        if (stereoWidthEnabled) c++
        if (balanceEnabled) c++
        if (deEsserEnabled) c++
        if (nightModeEnabled) c++
        if (limiterEnabled) c++
        if (replayGainMode != ReplayGainMode.OFF) c++
        return c
    }

    fun toJson(): String {
        val obj = JSONObject()
        obj.put("masterBypass", masterBypass)
        obj.put("exciterEnabled", exciterEnabled)
        obj.put("exciterAmount", exciterAmount.toDouble())
        obj.put("virtualBassEnabled", virtualBassEnabled)
        obj.put("virtualBassAmount", virtualBassAmount.toDouble())
        obj.put("crossfeedEnabled", crossfeedEnabled)
        obj.put("crossfeedAmount", crossfeedAmount.toDouble())
        obj.put("loudnessEnabled", loudnessEnabled)
        obj.put("loudnessAmount", loudnessAmount.toDouble())
        obj.put("hrtfEnabled", hrtfEnabled)
        obj.put("hrtfMode", hrtfMode.name)
        obj.put("hrtfAmount", hrtfAmount.toDouble())
        obj.put("eqEnabled", eqEnabled)
        obj.put("eqPresetId", eqPresetId)
        val arr = JSONArray()
        eqGainsDb.forEach { arr.put(it.toDouble()) }
        obj.put("eqGainsDb", arr)
        obj.put("autoEqEnabled", autoEqEnabled)
        obj.put("autoEqProfileId", autoEqProfileId)
        obj.put("autoEqAmount", autoEqAmount.toDouble())
        obj.put("tubeWarmthEnabled", tubeWarmthEnabled)
        obj.put("tubeWarmthAmount", tubeWarmthAmount.toDouble())
        obj.put("attackEnabled", attackEnabled)
        obj.put("attackAmount", attackAmount.toDouble())
        obj.put("stereoWidthEnabled", stereoWidthEnabled)
        obj.put("stereoWidthAmount", stereoWidthAmount.toDouble())
        obj.put("balanceEnabled", balanceEnabled)
        obj.put("balanceValue", balanceValue.toDouble())
        obj.put("deEsserEnabled", deEsserEnabled)
        obj.put("deEsserAmount", deEsserAmount.toDouble())
        obj.put("nightModeEnabled", nightModeEnabled)
        obj.put("nightModeAmount", nightModeAmount.toDouble())
        obj.put("limiterEnabled", limiterEnabled)
        obj.put("loudnessPlusAmount", loudnessPlusAmount.toDouble())
        obj.put("replayGainMode", replayGainMode.name)
        obj.put("replayGainPreampDb", replayGainPreampDb.toDouble())
        return obj.toString()
    }

    companion object {
        fun fromJson(json: String?): DspSettings {
            if (json.isNullOrBlank()) return DspSettings()
            return try {
                val obj = JSONObject(json)
                val arr = obj.optJSONArray("eqGainsDb")
                val gains = if (arr != null && arr.length() == 10) {
                    List(10) { i -> arr.optDouble(i, 0.0).toFloat().coerceIn(-12f, 12f) }
                } else {
                    List(10) { 0f }
                }
                DspSettings(
                    masterBypass = obj.optBoolean("masterBypass", false),
                    exciterEnabled = obj.optBoolean("exciterEnabled", false),
                    exciterAmount = obj.optDouble("exciterAmount", 0.45).toFloat().coerceIn(0f, 1f),
                    virtualBassEnabled = obj.optBoolean("virtualBassEnabled", false),
                    virtualBassAmount = obj.optDouble("virtualBassAmount", 0.5).toFloat().coerceIn(0f, 1f),
                    crossfeedEnabled = obj.optBoolean("crossfeedEnabled", false),
                    crossfeedAmount = obj.optDouble("crossfeedAmount", 0.5).toFloat().coerceIn(0f, 1f),
                    loudnessEnabled = obj.optBoolean("loudnessEnabled", false),
                    loudnessAmount = obj.optDouble("loudnessAmount", 0.45).toFloat().coerceIn(0f, 1f),
                    hrtfEnabled = obj.optBoolean("hrtfEnabled", false),
                    hrtfMode = runCatching {
                        HrtfMode.valueOf(obj.optString("hrtfMode", HrtfMode.OFF.name))
                    }.getOrDefault(HrtfMode.OFF),
                    hrtfAmount = obj.optDouble("hrtfAmount", 0.65).toFloat().coerceIn(0f, 1f),
                    eqEnabled = obj.optBoolean("eqEnabled", false),
                    eqPresetId = obj.optString("eqPresetId", "flat"),
                    eqGainsDb = gains,
                    autoEqEnabled = obj.optBoolean("autoEqEnabled", false),
                    autoEqProfileId = obj.optString("autoEqProfileId", "none"),
                    autoEqAmount = obj.optDouble("autoEqAmount", 1.0).toFloat().coerceIn(0f, 1f),
                    tubeWarmthEnabled = obj.optBoolean("tubeWarmthEnabled", false),
                    tubeWarmthAmount = obj.optDouble("tubeWarmthAmount", 0.4).toFloat().coerceIn(0f, 1f),
                    attackEnabled = obj.optBoolean("attackEnabled", false),
                    attackAmount = obj.optDouble("attackAmount", 0.45).toFloat().coerceIn(0f, 1f),
                    stereoWidthEnabled = obj.optBoolean("stereoWidthEnabled", false),
                    stereoWidthAmount = obj.optDouble("stereoWidthAmount", 0.35).toFloat().coerceIn(0f, 1f),
                    balanceEnabled = obj.optBoolean("balanceEnabled", false),
                    balanceValue = obj.optDouble("balanceValue", 0.0).toFloat().coerceIn(-1f, 1f),
                    deEsserEnabled = obj.optBoolean("deEsserEnabled", false),
                    deEsserAmount = obj.optDouble("deEsserAmount", 0.45).toFloat().coerceIn(0f, 1f),
                    nightModeEnabled = obj.optBoolean("nightModeEnabled", false),
                    nightModeAmount = obj.optDouble("nightModeAmount", 0.55).toFloat().coerceIn(0f, 1f),
                    limiterEnabled = obj.optBoolean("limiterEnabled", false),
                    loudnessPlusAmount = obj.optDouble("loudnessPlusAmount", 0.3).toFloat().coerceIn(0f, 1f),
                    replayGainMode = runCatching {
                        ReplayGainMode.valueOf(obj.optString("replayGainMode", ReplayGainMode.OFF.name))
                    }.getOrDefault(ReplayGainMode.OFF),
                    replayGainPreampDb = obj.optDouble("replayGainPreampDb", 0.0).toFloat().coerceIn(-12f, 12f),
                )
            } catch (_: Exception) {
                DspSettings()
            }
        }
    }
}
