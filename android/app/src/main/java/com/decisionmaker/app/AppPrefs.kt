package com.decisionmaker.app

import android.content.Context

/** Conversation language: picks the Flux model and Nova-3 language. */
enum class Language(val fluxModel: String, val novaLanguage: String) {
    ENGLISH("flux-general-en", "en"),
    MULTILINGUAL("flux-general-multi", "multi"),
}

/** Small user settings, in SharedPreferences. No conversation content is stored here. */
class AppPrefs(private val context: Context) {

    private val prefs by lazy { context.getSharedPreferences(NAME, Context.MODE_PRIVATE) }

    var language: Language
        get() = runCatching { Language.valueOf(prefs.getString(KEY_LANGUAGE, null)!!) }.getOrDefault(Language.ENGLISH)
        set(value) = prefs.edit().putString(KEY_LANGUAGE, value.name).apply()

    /** Tone preselected in the pre-session sheet; null means none. */
    var defaultTone: Tone?
        get() = prefs.getString(KEY_TONE, null)?.let { name -> Tone.entries.firstOrNull { it.name == name } }
        set(value) = prefs.edit().putString(KEY_TONE, value?.name).apply()

    var consentSeen: Boolean
        get() = prefs.getBoolean(KEY_CONSENT, false)
        set(value) = prefs.edit().putBoolean(KEY_CONSENT, value).apply()

    private companion object {
        const val NAME = "decisionmaker"
        const val KEY_LANGUAGE = "language"
        const val KEY_TONE = "default_tone"
        const val KEY_CONSENT = "consent_seen"
    }
}
