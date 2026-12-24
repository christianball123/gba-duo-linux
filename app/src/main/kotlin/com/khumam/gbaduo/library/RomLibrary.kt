package com.khumam.gbaduo.library

import android.content.Context
import android.net.Uri
import com.khumam.gbaduo.storage.LegacyMigration
import java.io.File
import java.io.IOException
import java.io.InputStream

// GBADuo for Linux: upstream's RomLibrary, with folders on the file system (file:// Uris) instead of Android's document trees.

data class RomEntry(
    val uri: Uri?,
    val fileName: String,
    val title: String,
    val gameCode: String,
    val platform: Platform = Platform.GBA,
    val size: Long = 0,
    val lastModified: Long = 0,
) {
    fun saveFileName(): String = LegacyMigration.legacySaveName(fileName)
    val file: File? get() = uri?.file

    /** What favorites and recents go by: the file itself, however it was reached (the library, a Steam shortcut, a symlink). */
    val libraryKey: String = uri?.let(::documentKey) ?: fileName

    companion object {
        fun documentKey(uri: Uri): String {
            val file = uri.file ?: return uri.toString()
            return Uri.fromFile(runCatching { file.canonicalFile }.getOrDefault(file)).toString()
        }

        fun fromHeader(fileName: String, header: ByteArray, uri: Uri? = null): RomEntry {
            val parsed = RomHeader.parse(fileName, header)
            return RomEntry(uri, fileName, parsed.title, parsed.gameCode, parsed.platform)
        }
    }
}

data class LibraryFolder(val uri: Uri, val name: String)

class RomLibrary(private val context: Context) {

    private val prefs = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val index = RomIndex(File(context.filesDir, "rom_index.json"))

    var folders: List<Uri>
        get() = FolderList.decode(prefs.getString(KEY_FOLDERS, null), null).map(Uri::parse)
        private set(value) = prefs.edit().putString(KEY_FOLDERS, FolderList.encode(value.map(Uri::toString))).apply()

    fun addFolder(uri: Uri) {
        folders = FolderList.add(folders.map(Uri::toString), uri.toString()).map(Uri::parse)
    }

    fun addFolder(dir: File) = addFolder(Uri.fromFile(dir))

    fun removeFolder(uri: Uri) {
        folders = FolderList.remove(folders.map(Uri::toString), uri.toString()).map(Uri::parse)
    }

    fun describeFolders(): List<LibraryFolder> = folders.map { uri -> LibraryFolder(uri, uri.path ?: uri.toString()) }

    fun list(): List<RomEntry> {
        var complete = true
        val files = folders.flatMap { tree ->
            val dir = tree.file
            if (dir == null || !dir.isDirectory) { complete = false; emptyList() } else collectRomFiles(dir) { complete = false }
        }.distinctBy { it.canonicalPath }
        val entries = files.withIndex().mapNotNull { (i, file) ->
            // A first scan of a big card is slow: keep what is read, in case the player leaves before it ends.
            if (i % SAVE_EVERY == SAVE_EVERY - 1) index.save()
            readEntry(file)
        }.sortedBy { it.title.lowercase() }
        if (complete) index.retainOnly(files.mapTo(HashSet()) { Uri.fromFile(it).toString() })
        index.save()
        return entries
    }

    fun open(entry: RomEntry): InputStream = entry.file?.inputStream() ?: throw IOException("No file for ${entry.fileName}")

    fun crc32(entry: RomEntry): Long? {
        val uri = entry.uri ?: return null
        val key = uri.toString()
        index.crc32(key, entry.size, entry.lastModified)?.let { return it }
        val crc = runCatching { open(entry).use { RomArchive.crc32(entry.fileName, it) } }.getOrNull() ?: return null
        index.put(key, entry.size, entry.lastModified, crc)
        index.save()
        return crc
    }

    fun cachedCrc32(entry: RomEntry): Long? = entry.uri?.let { index.crc32(it.toString(), entry.size, entry.lastModified) }

    fun createPatchedCopy(entry: RomEntry, patchName: String, patch: ByteArray): String {
        val source = entry.file ?: throw IOException("No file for ${entry.fileName}")
        val rom = source.inputStream().use { RomArchive.readRom(entry.fileName, it) } ?: throw IOException("Could not read ${entry.fileName}")
        val patched = RomPatch.apply(rom.bytes, patch, patchName)
        val name = patchedName(rom.fileName, patchName)
        File(source.parentFile, name).writeBytes(patched)
        return name
    }

    /** The files under [root]; [onSkipped] when a subfolder can't be listed (its games are then not forgotten). */
    private fun collectRomFiles(root: File, onSkipped: () -> Unit): List<File> {
        val out = ArrayList<File>()
        fun walk(dir: File, depth: Int) {
            val children = dir.listFiles() ?: run { onSkipped(); return }
            for (f in children) {
                if (f.name.startsWith(".")) continue
                if (f.isDirectory) { if (depth < MAX_DEPTH) walk(f, depth + 1) }
                else if (RomArchive.isLibraryFileName(f.name)) out += f
            }
        }
        walk(root, 0)
        return out
    }

    private fun readEntry(file: File): RomEntry? {
        val uri = Uri.fromFile(file)
        val key = uri.toString()
        val size = file.length()
        val modified = file.lastModified()
        val header = index.header(key, size, modified) ?: run {
            // a zip without a ROM isn't listed, nor opened again until it changes (a card of other
            // systems' zips would be unpacked on every visit).
            if (RomArchive.tooBigForARom(file.name, size) || index.holdsNoRom(key, size, modified)) return null
            var opened = false
            val read = runCatching { file.inputStream().use { opened = true; RomArchive.readHeader(file.name, it) } }
            val rom = read.getOrNull() ?: run {
                // A file that failed to read is tried again; one read through with no ROM in it is not.
                if (opened && read.isSuccess) index.putNoRom(key, size, modified)
                return null
            }
            val parsed = RomEntry.fromHeader(rom.fileName, rom.bytes)
            RomIndex.Header(parsed.title, parsed.gameCode, parsed.platform).also { index.putHeader(key, size, modified, it) }
        }
        return RomEntry(uri, file.name, header.title, header.gameCode, header.platform, size, modified)
    }

    companion object {
        fun patchedName(romFileName: String, patchName: String): String {
            val ext = romFileName.substringAfterLast('.', "gba")
            val game = romFileName.substringBeforeLast('.')
            val patch = patchName.substringBeforeLast('.')
            return "$game [$patch].$ext".replace(Regex("[\\\\/:*?\"<>|]"), "_")
        }

        private const val MAX_DEPTH = 8

        /** How many files a scan reads between writes of what it has learned. */
        private const val SAVE_EVERY = 25
        private const val KEY_FOLDERS = "folder_uris"
    }
}
