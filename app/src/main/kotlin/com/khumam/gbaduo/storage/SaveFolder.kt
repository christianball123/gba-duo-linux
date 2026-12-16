package com.khumam.gbaduo.storage

import android.content.Context
import android.net.Uri

/** GBADuo for Linux: upstream's save folder setting, a plain folder (file:// Uri) mirrored as a [FileSyncDir]. */
object SaveFolder {
    private const val PREFS = "save_folder"
    private const val KEY_TREE = "tree_uri"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun uri(context: Context): Uri? = prefs(context).getString(KEY_TREE, null)?.let(Uri::parse)

    fun displayName(context: Context): String? = uri(context)?.path

    fun open(context: Context): SyncDir? = uri(context)?.file?.takeIf { it.isDirectory || it.mkdirs() }?.let(::FileSyncDir)

    fun takePermission(context: Context, uri: Uri) {}

    fun use(context: Context, uri: Uri) {
        prefs(context).edit().putString(KEY_TREE, uri.toString()).apply()
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_TREE).apply()
    }

    fun release(context: Context, uri: Uri) {}
}
