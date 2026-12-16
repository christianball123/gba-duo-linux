package android.content.res

import com.khumam.gbaduo.R

/** Upstream's res/values/strings.xml, generated into [R.strings] at build time. */
class Resources {
    fun getString(id: Int): String = R.stringTable[id] ?: "#$id"
    fun getString(id: Int, vararg args: Any?): String = AndroidFormat.format(getString(id), args)
    fun getQuantityString(id: Int, quantity: Int, vararg args: Any?): String {
        val forms = R.pluralTable[id] ?: return "#$id"
        val text = (if (quantity == 1) forms["one"] else null) ?: forms["other"] ?: forms.values.first()
        return AndroidFormat.format(text, args)
    }
}

/** Android's String.format with its positional `%1$s` forms, which Java's formatter already understands. */
internal object AndroidFormat {
    fun format(pattern: String, args: Array<out Any?>): String =
        if (args.isEmpty()) pattern else runCatching { String.format(pattern, *args) }.getOrDefault(pattern)
}
