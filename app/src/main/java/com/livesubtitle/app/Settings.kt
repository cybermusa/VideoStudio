package com.livesubtitle.app

import android.content.Context
import android.content.SharedPreferences

/** [name] is for Gemini, [region] completes the code for speech recognition. */
data class Language(val code: String?, val label: String, val name: String? = null, val region: String? = null)

val SOURCE_LANGUAGES = listOf(
    Language(null, "অটো (নিজে বুঝে নেবে)"),
    Language("hi", "হিন্দি (Hindi)", "Hindi", "IN"),
    Language("en", "ইংলিশ (English)", "English", "US"),
    Language("ko", "কোরিয়ান (Korean)", "Korean", "KR"),
    Language("ja", "জাপানিজ (Japanese)", "Japanese", "JP"),
    Language("zh", "চাইনিজ (Chinese)", "Chinese", "CN"),
    Language("ta", "তামিল (Tamil)", "Tamil", "IN"),
    Language("te", "তেলুগু (Telugu)", "Telugu", "IN"),
    Language("ml", "মালায়ালাম (Malayalam)", "Malayalam", "IN"),
    Language("kn", "কন্নড় (Kannada)", "Kannada", "IN"),
    Language("ur", "উর্দু (Urdu)", "Urdu", "PK"),
    Language("tr", "তুর্কি (Turkish)", "Turkish", "TR"),
    Language("ar", "আরবি (Arabic)", "Arabic", "EG"),
    Language("es", "স্প্যানিশ (Spanish)", "Spanish", "ES"),
    Language("fr", "ফ্রেঞ্চ (French)", "French", "FR"),
    Language("de", "জার্মান (German)", "German", "DE"),
    Language("it", "ইতালিয়ান (Italian)", "Italian", "IT"),
    Language("pt", "পর্তুগিজ (Portuguese)", "Portuguese", "BR"),
    Language("ru", "রাশিয়ান (Russian)", "Russian", "RU"),
    Language("th", "থাই (Thai)", "Thai", "TH"),
    Language("id", "ইন্দোনেশিয়ান (Indonesian)", "Indonesian", "ID"),
    Language("bn", "বাংলা (Bangla)", "Bangla", "BD"),
)
val TARGET_LANGUAGES = listOf(Language("bn", "বাংলা", "Bangla (Bangladesh)"), Language("en", "English", "English"))

/** Private to the app; backups are off in the manifest, so the key stays on this phone. */
class Settings(context: Context) {
    val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var apiKey: String
        get() = prefs.getString("key", "")!!
        set(v) = prefs.edit().putString("key", v).apply()
    var source: Language
        get() = SOURCE_LANGUAGES.firstOrNull { it.code == prefs.getString("source", null) } ?: SOURCE_LANGUAGES[0]
        set(v) = prefs.edit().putString("source", v.code).apply()
    var target: Language
        get() = TARGET_LANGUAGES.firstOrNull { it.code == prefs.getString("target", null) } ?: TARGET_LANGUAGES[0]
        set(v) = prefs.edit().putString("target", v.code).apply()
    var textSize: Int
        get() = prefs.getInt("size", 20)
        set(v) = prefs.edit().putInt("size", v).apply()
    /** How many subtitle lines are on screen at most: 1 or 2. */
    var lines: Int
        get() = prefs.getInt("lines", 2)
        set(v) = prefs.edit().putInt("lines", v).apply()
    var showOriginal: Boolean
        get() = prefs.getBoolean("original", false)
        set(v) = prefs.edit().putBoolean("original", v).apply()
    var shadow: Int
        get() = prefs.getInt("shadow", 5)
        set(v) = prefs.edit().putInt("shadow", v).apply()
    // Not "fast": version 1.1 stored true there by itself, and this mode is opt-in now.
    var fast: Boolean
        get() = prefs.getBoolean("fast_opt_in", false)
        set(v) = prefs.edit().putBoolean("fast_opt_in", v).apply()
    /** Where the subtitle was dragged to: pixels above the bottom edge, or -1. */
    var overlayY: Int
        get() = prefs.getInt("overlay_y", -1)
        set(v) = prefs.edit().putInt("overlay_y", v).apply()

    companion object {
        const val MIN_SIZE = 14
        const val MAX_SIZE = 34
        /** A change to any of these needs a new connection to Gemini. */
        val TRANSLATION_KEYS = setOf("key", "source", "target", "fast_opt_in")
    }
}
