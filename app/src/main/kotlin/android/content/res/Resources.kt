package android.content.res

import com.khumam.gbaduo.R

/**
 * Upstream's res/values/strings.xml, generated into [R] at build time, with its translations (values-es, ...):
 * [language] picks one (com.khumam.gbaduo.i18n.Language sets it); a string it lacks comes from the default.
 */
class Resources {
    fun getString(id: Int): String = language.let { R.localeStrings(it) ?: R.localeStrings(it.substringBefore('-')) }?.get(id)
        ?: R.stringTable[id] ?: "#$id"
    fun getString(id: Int, vararg args: Any?): String = AndroidFormat.format(getString(id), args)
    fun getQuantityString(id: Int, quantity: Int, vararg args: Any?): String {
        val forms = language.let { R.localePlurals(it) ?: R.localePlurals(it.substringBefore('-')) }?.get(id)
            ?: R.pluralTable[id] ?: return "#$id"
        val text = (if (quantity == 1) forms["one"] else null) ?: forms["other"] ?: forms.values.first()
        return AndroidFormat.format(text, args)
    }

    companion object {
        /** The language strings come out in ("en", "es", "pt-BR"); English is the default table. */
        @Volatile var language: String = "en"
    }
}

/** Android's String.format with its positional `%1$s` forms, which Java's formatter already understands. */
internal object AndroidFormat {
    fun format(pattern: String, args: Array<out Any?>): String =
        if (args.isEmpty()) pattern else runCatching { String.format(pattern, *args) }.getOrDefault(pattern)
}
