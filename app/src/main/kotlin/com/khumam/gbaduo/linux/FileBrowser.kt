package com.khumam.gbaduo.linux

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.pointer.PointerEventType
import java.io.File

/**
 * Android hands GBADuo folders and files through the system picker; Linux has none that works with a controller, so this is
 * one: folders first, then (picking a file) the files with [extensions]. A opens, ◂ goes up, Y jumps to a drive, B cancels.
 */
class FileBrowser(
    private val title: String,
    private val pickFolder: Boolean,
    start: File?,
    private val extensions: Set<String> = emptySet(),
    private val onPick: (File) -> Unit,
) : Screen {
    private var dir by mutableStateOf(startDir(start))
    private val state = MenuState(::items)
    private val screen = object : ComposeScreen({ Page() }) {}

    init { state.onBack = { App.pop(this) } }

    private fun items(): List<MenuItem> {
        val list = mutableListOf<MenuItem>()
        if (pickFolder) list += action("✓  Use this folder", { dir.name.ifEmpty { "/" } }) { done(dir) }
        dir.parentFile?.let { up -> list += action("‥  Up", { up.path }) { open(up) } }
        val children = runCatching { dir.listFiles()?.toList() }.getOrNull().orEmpty()
            .filter { !it.name.startsWith(".") && it.canRead() }
        val dirs = children.filter { it.isDirectory }.sortedBy { it.name.lowercase() }
        val files = if (pickFolder) emptyList() else children.filter { it.isFile && matches(it) }.sortedBy { it.name.lowercase() }
        if (dirs.isNotEmpty()) list += header("Folders")
        dirs.forEach { d -> list += action("▸  ${d.name}") { open(d) } }
        if (files.isNotEmpty()) list += header("Files")
        files.forEach { f -> list += action(f.name, { sizeText(f.length()) }) { done(f) } }
        if (dirs.isEmpty() && files.isEmpty()) list += header(if (pickFolder) "No folders inside" else "Nothing to pick here")
        return list
    }

    private fun matches(f: File) = extensions.isEmpty() || f.extension.lowercase() in extensions

    private fun open(d: File) {
        val from = dir
        dir = d
        state.rebuild()
        // Going up lands on the folder just left.
        val back = state.items.indexOfFirst { it.label == "▸  ${from.name}" }
        state.index = if (back >= 0 && d == from.parentFile) back else state.items.indexOfFirst { !it.header }.coerceAtLeast(0)
    }

    private fun done(f: File) {
        lastDir = if (f.isDirectory) f else f.parentFile ?: lastDir
        App.pop(this)
        onPick(f)
    }

    private fun places() {
        val home = File(System.getProperty("user.home"))
        val user = System.getProperty("user.name")
        val mounts = listOf(File("/run/media/$user"), File("/run/media"), File("/media/$user"), File("/media"), File("/mnt"))
            .flatMap { root -> runCatching { root.listFiles()?.toList() }.getOrNull().orEmpty() }
            .filter { it.isDirectory && it.canRead() && it.name != user }
            .distinctBy { it.canonicalPath }
        val options = listOf(home) + listOfNotNull(File(home, "ROMs").takeIf { it.isDirectory }, File(home, "roms").takeIf { it.isDirectory },
            File(home, "Downloads").takeIf { it.isDirectory }) + mounts + File("/")
        App.overlay.pick("Go to", options, { if (it == home) "Home  (${it.path})" else it.path }, dir) { open(it) }
    }

    override fun onKey(key: Input.Key): Boolean {
        if (key.down && key.repeat == 0) when (key.code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> { dir.parentFile?.let(::open); return true }
            KeyEvent.KEYCODE_BUTTON_Y -> { places(); return true }
        }
        return state.onKey(key)
    }

    @androidx.compose.runtime.Composable
    private fun Page() {
        Column(Modifier.fillMaxSize().background(Theme.bg)) {
            Column(Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 20.dp, bottom = 8.dp)) {
                Txt(title, Theme.title(22.sp))
                Txt(dir.path, Theme.body(12.sp, Theme.faint), maxLines = 1)
            }
            Box(Modifier.weight(1f).padding(horizontal = 20.dp)) { MenuList(state, Modifier.fillMaxSize()) }
            Hints("A" to App.context.getString(com.khumam.gbaduo.R.string.hint_open), "◂" to "Up", "Y" to "Drives", "B" to "Cancel")
        }
    }

    override val needsDraw get() = screen.needsDraw
    override fun draw(w: Int, h: Int) = screen.draw(w, h)
    override fun onPointer(type: PointerEventType, x: Float, y: Float, touch: Boolean) = screen.onPointer(type, x, y, touch)
    override fun onScroll(x: Float, y: Float, dy: Float) = screen.onScroll(x, y, dy)
    override fun onResume() = screen.onResume()
    override fun onClose() = screen.onClose()

    companion object {
        /** Where the last pick was made: the next browser starts there. */
        private var lastDir: File? = null

        private fun startDir(start: File?): File =
            listOfNotNull(start, lastDir, File(System.getProperty("user.home"))).firstOrNull { it.isDirectory } ?: File("/")

        fun sizeText(bytes: Long): String = when {
            bytes >= 1 shl 20 -> "%.1f MB".format(bytes / 1048576.0)
            bytes >= 1 shl 10 -> "${bytes shr 10} KB"
            else -> "$bytes B"
        }

        val ROM_EXTENSIONS = setOf("gba", "gb", "gbc", "zip", "7z", "agb", "bin", "mb")
    }
}
