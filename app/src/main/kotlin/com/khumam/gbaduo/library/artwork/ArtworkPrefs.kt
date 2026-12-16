package com.khumam.gbaduo.library.artwork

import android.content.Context
import android.net.Uri
import com.khumam.gbaduo.storage.FileSyncDir
import com.khumam.gbaduo.storage.SyncDir

/** GBADuo for Linux: upstream's Scraping settings, with the artwork folder a plain folder. */
object ArtworkPrefs {
    private const val PREFS = "artwork"
    private const val KEY_FOLDER = "folder_uri"
    private const val KEY_SGDB = "sgdb_key"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun folderUri(context: Context): Uri? = prefs(context).getString(KEY_FOLDER, null)?.let(Uri::parse)
    fun folderName(context: Context): String? = folderUri(context)?.path
    fun openFolder(context: Context): SyncDir? = folderUri(context)?.file?.takeIf { it.isDirectory }?.let(::FileSyncDir)
    fun useFolder(context: Context, uri: Uri) { prefs(context).edit().putString(KEY_FOLDER, uri.toString()).apply() }
    fun clearFolder(context: Context) { prefs(context).edit().remove(KEY_FOLDER).apply() }
    fun sgdbKey(context: Context): String? = prefs(context).getString(KEY_SGDB, null)?.takeIf { it.isNotBlank() }
    fun setSgdbKey(context: Context, key: String) { prefs(context).edit().putString(KEY_SGDB, key.trim()).apply() }
}
