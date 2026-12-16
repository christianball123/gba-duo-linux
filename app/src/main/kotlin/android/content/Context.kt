package android.content

import android.content.res.AssetManager
import android.content.res.Resources
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * GBADuo for Linux: the part of Android's Context upstream's code uses: preferences, private folders, assets and strings.
 * One per app ([App.context]); private storage is ~/.local/share/gbaduo (or $GBADUO_HOME).
 */
open class Context protected constructor(val dataDir: File) {
    val filesDir: File get() = File(dataDir, "files").apply { mkdirs() }
    val cacheDir: File get() = File(dataDir, "cache").apply { mkdirs() }
    val assets: AssetManager = AssetManager()
    val resources: Resources = Resources()
    open val applicationContext: Context get() = this

    fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        prefs.getOrPut(name) { FileSharedPreferences(File(dataDir, "shared_prefs/$name.json")) }

    fun getString(id: Int): String = resources.getString(id)
    fun getString(id: Int, vararg args: Any?): String = resources.getString(id, *args)
    fun getExternalFilesDir(type: String?): File = File(dataDir, "external").apply { mkdirs() }

    companion object {
        const val MODE_PRIVATE = 0
        private val prefs = ConcurrentHashMap<String, SharedPreferences>()
    }
}

/** The app's one context. */
object App : Context(
    File(System.getenv("GBADUO_HOME") ?: ((System.getenv("XDG_DATA_HOME") ?: (System.getProperty("user.home") + "/.local/share")) + "/gbaduo"))
        .apply { mkdirs() },
) {
    val context: Context get() = this
}
