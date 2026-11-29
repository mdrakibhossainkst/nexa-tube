package com.nexa.tube.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Our own palettes (not Flow's). */
enum class Palette { CORAL, OCEAN, FOREST, LAVENDER, SUNSET }

data class Settings(
    val language: String = "en",            // "en" (default) | "bn"
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val palette: Palette = Palette.CORAL,
    val region: String = "BD",
    val quality: Int = 1080,                // starting quality on Wi-Fi (changeable any time in the player)
    /** 1.0.6: ONE setting — starting quality on mobile data; 0 = "Same as Wi-Fi" (was a separate on/off switch). */
    val dataSaverQuality: Int = 720,
    val audioOnly: Boolean = false,
    val backgroundPlay: Boolean = true,
    val autoPip: Boolean = true,
    val autoplayNext: Boolean = true,
    val defaultSpeed: Float = 1f,
    val subtitles: Boolean = false,
    val subtitleLang: String = "bn",
    val gestures: Boolean = true,
    val resumePlayback: Boolean = true,
    val downloadQuality: Int = 720,
    val appLock: Boolean = false,
    val biometric: Boolean = true,
    val pinHash: String? = null,
    val kidsMode: Boolean = false,
    val kidsLimitMin: Int = 60,
    val kidsPinHash: String? = null,
    val eqEnabled: Boolean = false,
    val eqPreset: Int = -1,                 // -1 = custom
    val eqBands: List<Int> = emptyList(),   // millibels per band
    val bassBoost: Int = 0,                 // 0..1000
    val usageStats: Boolean = true,         // anonymous install count (can be turned off)
    /** 1.0.5: when signed in with Google, use the YouTube account for Home recommendations + watch history. */
    val useYouTubeAccount: Boolean = true,
    val installId: String = "",
)

class SettingsStore(context: Context) {
    private val p: SharedPreferences = context.getSharedPreferences("nexatube_settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<Settings> = _state.asStateFlow()
    val value get() = _state.value

    private fun read(): Settings {
        val d = Settings()
        var id = p.getString("installId", null)
        if (id.isNullOrEmpty()) { id = UUID.randomUUID().toString(); p.edit().putString("installId", id).apply() }
        // v1.0.1: English became the default for everyone (owner's order); Bengali stays optional in Settings.
        if (!p.getBoolean("lang_en_default_v2", false)) p.edit().putString("language", "en").putBoolean("lang_en_default_v2", true).apply()
        // Owner's order 2026-11-28: start at 1080p on Wi-Fi and 720p on mobile data (applied once).
        if (!p.getBoolean("quality_defaults_v3", false)) p.edit().putInt("quality", 1080).putInt("dataSaverQuality", 720)
            .putBoolean("dataSaver", true).putBoolean("quality_defaults_v3", true).apply()
        // 1.0.6: "Separate quality on mobile data" switch merged into the picker. Switch was off → "Same as Wi-Fi" (0).
        // Also drops the keys of the removed Return YouTube Dislike / DeArrow options.
        if (!p.getBoolean("mobile_quality_merged_v106", false)) {
            val e = p.edit()
            if (p.contains("dataSaver") && !p.getBoolean("dataSaver", true)) e.putInt("dataSaverQuality", 0)
            e.remove("dataSaver").remove("deArrow").remove("showDislikes").putBoolean("mobile_quality_merged_v106", true).apply()
        }
        return Settings(
            language = p.getString("language", d.language)!!,
            themeMode = runCatching { ThemeMode.valueOf(p.getString("themeMode", d.themeMode.name)!!) }.getOrDefault(d.themeMode),
            palette = runCatching { Palette.valueOf(p.getString("palette", d.palette.name)!!) }.getOrDefault(d.palette),
            region = p.getString("region", d.region)!!,
            quality = p.getInt("quality", d.quality),
            dataSaverQuality = p.getInt("dataSaverQuality", d.dataSaverQuality),
            audioOnly = p.getBoolean("audioOnly", d.audioOnly),
            backgroundPlay = p.getBoolean("backgroundPlay", d.backgroundPlay),
            autoPip = p.getBoolean("autoPip", d.autoPip),
            autoplayNext = p.getBoolean("autoplayNext", d.autoplayNext),
            defaultSpeed = p.getFloat("defaultSpeed", d.defaultSpeed),
            subtitles = p.getBoolean("subtitles", d.subtitles),
            subtitleLang = p.getString("subtitleLang", d.subtitleLang)!!,
            gestures = p.getBoolean("gestures", d.gestures),
            resumePlayback = p.getBoolean("resumePlayback", d.resumePlayback),
            downloadQuality = p.getInt("downloadQuality", d.downloadQuality),
            appLock = p.getBoolean("appLock", d.appLock),
            biometric = p.getBoolean("biometric", d.biometric),
            pinHash = p.getString("pinHash", null),
            kidsMode = p.getBoolean("kidsMode", d.kidsMode),
            kidsLimitMin = p.getInt("kidsLimitMin", d.kidsLimitMin),
            kidsPinHash = p.getString("kidsPinHash", null),
            eqEnabled = p.getBoolean("eqEnabled", d.eqEnabled),
            eqPreset = p.getInt("eqPreset", d.eqPreset),
            eqBands = p.getString("eqBands", "")!!.split(",").mapNotNull { it.toIntOrNull() },
            bassBoost = p.getInt("bassBoost", d.bassBoost),
            usageStats = p.getBoolean("usageStats", d.usageStats),
            useYouTubeAccount = p.getBoolean("useYouTubeAccount", d.useYouTubeAccount),
            installId = id,
        )
    }

    fun update(f: (Settings) -> Settings) {
        val n = f(_state.value)
        p.edit().apply {
            putString("language", n.language); putString("themeMode", n.themeMode.name); putString("palette", n.palette.name)
            putString("region", n.region); putInt("quality", n.quality)
            putInt("dataSaverQuality", n.dataSaverQuality); putBoolean("audioOnly", n.audioOnly)
            putBoolean("backgroundPlay", n.backgroundPlay); putBoolean("autoPip", n.autoPip); putBoolean("autoplayNext", n.autoplayNext)
            putFloat("defaultSpeed", n.defaultSpeed)
            putBoolean("subtitles", n.subtitles); putString("subtitleLang", n.subtitleLang)
            putBoolean("gestures", n.gestures); putBoolean("resumePlayback", n.resumePlayback); putInt("downloadQuality", n.downloadQuality)
            putBoolean("appLock", n.appLock); putBoolean("biometric", n.biometric); putString("pinHash", n.pinHash)
            putBoolean("kidsMode", n.kidsMode); putInt("kidsLimitMin", n.kidsLimitMin); putString("kidsPinHash", n.kidsPinHash)
            putBoolean("eqEnabled", n.eqEnabled); putInt("eqPreset", n.eqPreset); putString("eqBands", n.eqBands.joinToString(","))
            putInt("bassBoost", n.bassBoost); putBoolean("usageStats", n.usageStats)
            putBoolean("useYouTubeAccount", n.useYouTubeAccount)
        }.apply()
        _state.value = n
    }

    // kids-mode usage counter (minutes watched today)
    fun kidsUsedTodayMs(): Long {
        val day = java.time.LocalDate.now().toString()
        return if (p.getString("kidsDay", "") == day) p.getLong("kidsUsedMs", 0) else 0
    }
    fun addKidsUsage(ms: Long) {
        val day = java.time.LocalDate.now().toString()
        val used = kidsUsedTodayMs() + ms
        p.edit().putString("kidsDay", day).putLong("kidsUsedMs", used).apply()
    }

    var lastPingDay: String
        get() = p.getString("lastPingDay", "")!!
        set(v) { p.edit().putString("lastPingDay", v).apply() }
}
