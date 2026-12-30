package com.example.data.model

data class AutoEqProfile(
    val id: String,
    val brand: String,
    val model: String,
    val formFactor: String, // "TWS", "Over-Ear", "IEM", "On-Ear"
    val preampDb: Float,
    val gainsDb: List<Float>, // 10 bands: 31, 62, 125, 250, 500, 1k, 2k, 4k, 8k, 16k
) {
    val displayName: String
        get() = if (id == "none") model else "$brand $model"
}

/**
 * Curated offline database of AutoEq-style 10-band Harman target compensation curves
 * for popular headphones & TWS earbuds (especially Redmi/Xiaomi, Sony, Apple, Sennheiser).
 */
object AutoEqDatabase {
    val PROFILES: List<AutoEqProfile> = listOf(
        AutoEqProfile("none", "", "Не выбрано (плоско)", "Off", 0f, List(10) { 0f }),
        AutoEqProfile("redmi_buds_5_pro", "Redmi", "Buds 5 Pro", "TWS", -3.2f, listOf(-2.5f, -3.5f, -2.0f, -0.5f, 1.2f, 2.4f, 1.8f, 0.5f, -1.2f, 1.5f)),
        AutoEqProfile("redmi_buds_4_pro", "Redmi", "Buds 4 Pro", "TWS", -2.8f, listOf(-1.8f, -2.5f, -1.5f, 0.0f, 1.0f, 2.0f, 2.2f, -0.8f, -1.5f, 1.0f)),
        AutoEqProfile("xiaomi_buds_4_pro", "Xiaomi", "Buds 4 Pro", "TWS", -3.0f, listOf(-1.5f, -2.8f, -2.2f, -0.6f, 1.5f, 2.2f, 1.4f, -0.5f, 0.8f, 1.8f)),
        AutoEqProfile("airpods_pro_2", "Apple", "AirPods Pro 2", "TWS", -2.2f, listOf(0.8f, 0.4f, -0.8f, -0.4f, 0.5f, 0.8f, 1.2f, 1.5f, 0.4f, 1.2f)),
        AutoEqProfile("airpods_max", "Apple", "AirPods Max", "Over-Ear", -2.8f, listOf(0.5f, -0.8f, -1.2f, -0.2f, 0.6f, 1.2f, 2.0f, 2.4f, -0.8f, 1.0f)),
        AutoEqProfile("apple_earpods", "Apple", "EarPods", "IEM", -4.5f, listOf(4.5f, 3.8f, 1.5f, -1.2f, -1.8f, -0.5f, 1.2f, 2.5f, 1.0f, 3.0f)),
        AutoEqProfile("sony_xm5", "Sony", "WH-1000XM5", "Over-Ear", -3.6f, listOf(-2.8f, -3.5f, -2.5f, -1.2f, 0.8f, 1.8f, 2.6f, 1.5f, 0.8f, 2.2f)),
        AutoEqProfile("sony_xm4", "Sony", "WH-1000XM4", "Over-Ear", -4.0f, listOf(-3.2f, -4.2f, -3.0f, -1.5f, 1.2f, 2.2f, 3.0f, 1.2f, 0.5f, 2.0f)),
        AutoEqProfile("sony_wf_xm5", "Sony", "WF-1000XM5", "TWS", -2.6f, listOf(-1.5f, -1.8f, -1.0f, 0.2f, 0.8f, 1.5f, 1.8f, 2.2f, 0.5f, 1.8f)),
        AutoEqProfile("sennheiser_hd600", "Sennheiser", "HD 600", "Over-Ear", -4.8f, listOf(4.8f, 3.2f, 0.8f, -0.8f, -0.5f, -0.6f, -1.0f, -0.4f, 0.8f, 2.2f)),
        AutoEqProfile("sennheiser_hd650", "Sennheiser", "HD 650", "Over-Ear", -4.5f, listOf(4.5f, 3.0f, 0.2f, -1.2f, -0.6f, -0.2f, 0.5f, 1.2f, 1.8f, 2.6f)),
        AutoEqProfile("sennheiser_hd560s", "Sennheiser", "HD 560S", "Over-Ear", -3.4f, listOf(3.4f, 2.0f, 0.5f, 0.0f, 0.4f, 0.2f, -0.5f, -2.0f, -0.8f, 1.2f)),
        AutoEqProfile("sennheiser_ie200", "Sennheiser", "IE 200", "IEM", -2.5f, listOf(1.5f, 0.8f, -0.5f, -0.2f, 0.6f, 1.2f, 1.8f, -1.0f, -1.8f, 1.0f)),
        AutoEqProfile("beyer_dt770_80", "Beyerdynamic", "DT 770 Pro (80Ω)", "Over-Ear", -3.8f, listOf(1.2f, -0.8f, -1.8f, 0.6f, 1.4f, 0.8f, 1.8f, 2.8f, -3.5f, -1.5f)),
        AutoEqProfile("beyer_dt990", "Beyerdynamic", "DT 990 Pro", "Over-Ear", -4.2f, listOf(3.8f, 1.8f, -1.5f, -1.8f, 0.4f, 1.2f, 2.2f, 0.5f, -4.2f, -2.5f)),
        AutoEqProfile("ath_m50x", "Audio-Technica", "ATH-M50x", "Over-Ear", -3.2f, listOf(-1.5f, -2.2f, -1.2f, 0.5f, 1.2f, 0.8f, 1.5f, -1.2f, -2.0f, 1.2f)),
        AutoEqProfile("galaxy_buds2_pro", "Samsung", "Galaxy Buds2 Pro", "TWS", -2.4f, listOf(-0.8f, -1.2f, -0.6f, 0.2f, 0.5f, 0.8f, 0.4f, -1.8f, -2.2f, 0.8f)),
        AutoEqProfile("moondrop_chu2", "Moondrop", "Chu II", "IEM", -2.0f, listOf(-0.5f, -0.8f, -0.6f, 0.2f, 0.6f, 0.8f, 0.5f, -0.8f, 0.4f, 1.2f)),
        AutoEqProfile("moondrop_aria", "Moondrop", "Aria", "IEM", -2.2f, listOf(0.5f, -0.4f, -0.8f, 0.2f, 0.8f, 0.6f, 0.4f, 1.2f, 1.8f, 1.5f)),
        AutoEqProfile("kz_zsn_pro_x", "KZ", "ZSN Pro X", "IEM", -4.0f, listOf(-1.8f, -2.2f, -1.0f, 0.6f, 1.8f, 1.2f, -2.0f, -3.5f, -2.8f, 0.5f)),
        AutoEqProfile("bose_qc45", "Bose", "QuietComfort 45", "Over-Ear", -3.0f, listOf(-0.5f, -1.2f, -1.0f, 0.4f, 0.8f, 1.2f, 1.6f, -1.8f, -2.2f, 1.4f)),
        AutoEqProfile("marshall_major4", "Marshall", "Major IV", "On-Ear", -4.2f, listOf(-1.5f, -3.0f, -3.2f, -1.2f, 1.5f, 2.8f, 3.2f, 1.5f, -0.5f, 1.8f)),
        AutoEqProfile("akg_k371", "AKG", "K371", "Over-Ear", -1.8f, listOf(0.2f, -0.4f, -0.5f, 0.4f, 0.6f, 0.2f, 0.5f, 1.4f, 0.4f, 0.8f)),
        AutoEqProfile("koss_portapro", "Koss", "Porta Pro", "On-Ear", -3.8f, listOf(3.0f, 1.2f, -2.5f, -3.2f, -1.0f, 0.5f, 1.8f, 2.8f, 2.2f, 3.2f)),
    )

    fun findById(id: String): AutoEqProfile =
        PROFILES.firstOrNull { it.id == id } ?: PROFILES.first()
}
