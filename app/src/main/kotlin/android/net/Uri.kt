package android.net

import java.io.File

/** GBADuo for Linux: every Uri is a file path (file:///...) or a web address. */
class Uri private constructor(private val text: String) {
    val scheme: String? get() = text.substringBefore(':', "").takeIf { it.isNotEmpty() && text.contains("://") }
    val path: String? get() = if (text.startsWith("file://")) java.net.URI(text).path else if (scheme == null) text else runCatching { java.net.URI(text).path }.getOrNull()
    val lastPathSegment: String? get() = path?.trimEnd('/')?.substringAfterLast('/')
    val host: String? get() = runCatching { java.net.URI(text).host }.getOrNull()
    fun getQueryParameter(name: String): String? = runCatching {
        java.net.URI(text).rawQuery?.split('&')?.map { it.split('=', limit = 2) }?.firstOrNull { it[0] == name }?.getOrNull(1)
            ?.let { java.net.URLDecoder.decode(it, "UTF-8") }
    }.getOrNull()
    val file: File? get() = path?.let(::File)
    override fun toString(): String = text
    override fun equals(other: Any?): Boolean = other is Uri && other.text == text
    override fun hashCode(): Int = text.hashCode()

    companion object {
        @JvmStatic fun parse(s: String): Uri = Uri(s)
        @JvmStatic fun fromFile(f: File): Uri = Uri(f.absoluteFile.toURI().toString().let { if (it.startsWith("file:/") && !it.startsWith("file:///")) "file://" + it.removePrefix("file:") else it })
        @JvmStatic fun encode(s: String): String = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        @JvmField val EMPTY = Uri("")
    }
}
