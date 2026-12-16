package com.khumam.gbaduo.i18n

import android.content.Context
import android.content.res.Resources
import java.util.Locale

/** GBADuo for Linux: upstream's language choice, with the same names. [SYSTEM] follows the desktop's language ($LANG). */
enum class AppLanguage(val id: String, val tag: String?) {
    SYSTEM("system", null),
    ENGLISH("en", "en"),
    SPANISH("es", "es"),
    ;

    companion object {
        fun byId(id: String?): AppLanguage = entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

/** App-wide language choice. It covers the app's own screens and the texts of companion packs. */
object Language {
    private const val PREFS = "language"
    private const val KEY = "app_language"

    /** The JVM's locale as it started, from $LANG / $LC_ALL: what [AppLanguage.SYSTEM] means. */
    private val system: Locale = Locale.getDefault()

    fun get(context: Context): AppLanguage =
        AppLanguage.byId(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

    fun set(context: Context, language: AppLanguage) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, language.id).apply()
    }

    /** The language code in use right now: the choice, or the desktop's language when it is [AppLanguage.SYSTEM]. */
    fun effectiveCode(context: Context): String = get(context).tag ?: system.language.ifEmpty { "en" }

    /** Makes upstream's strings come out in the chosen language from now on. */
    fun apply(context: Context) {
        val code = effectiveCode(context)
        Resources.language = code
        Locale.setDefault(if (get(context).tag != null) Locale.forLanguageTag(code) else system)
    }
}
