package com.knox.app.util

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Stores the chosen app language and applies it through per-app locales.
 * On Android 13+ this uses [LocaleManager]; on older versions [com.knox.app.MainActivity]
 * wraps its base context using the stored tag.
 */
object LocalePreferences {

    private const val FILE = "knox_locale"
    private const val KEY = "language"

    fun get(context: Context): String =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, "en") ?: "en"

    fun set(context: Context, tag: String) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, tag).apply()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val manager = context.getSystemService(LocaleManager::class.java)
            val locales = if (tag == "en") LocaleList.getEmptyLocaleList() else LocaleList(Locale.forLanguageTag(tag))
            manager?.applicationLocales = locales
        }
        context.findActivity()?.recreate()
    }

    fun wrap(base: Context, tag: String): Context {
        if (tag == "en") return base
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val configuration = Configuration(base.resources.configuration)
        configuration.setLocale(locale)
        return base.createConfigurationContext(configuration)
    }
}

/** Applies the chosen language through per-app locales and recreates the UI. */
fun applyLocaleLanguage(context: Context, tag: String) = LocalePreferences.set(context, tag)

/** Languages offered in the Language settings tab. */
data class LanguageOption(val tag: String, val label: String)

val SupportedLanguages = listOf(
    LanguageOption("en", "English"),
    LanguageOption("es", "Español"),
    LanguageOption("fr", "Français"),
    LanguageOption("de", "Deutsch"),
    LanguageOption("hi", "हिन्दी"),
    LanguageOption("ja", "日本語"),
)