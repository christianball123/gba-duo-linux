package com.khumam.gbaduo.linux

import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khumam.gbaduo.BuildConfig
import com.khumam.gbaduo.R
import com.khumam.gbaduo.companion.Fetch
import com.khumam.gbaduo.companion.PackDownloader
import com.khumam.gbaduo.companion.PackStore
import com.khumam.gbaduo.companion.PackUpdates
import com.khumam.gbaduo.library.GameMarks
import com.khumam.gbaduo.library.GameMarksStore
import com.khumam.gbaduo.library.GameTitle
import com.khumam.gbaduo.library.LibraryFilter
import com.khumam.gbaduo.library.Platform
import com.khumam.gbaduo.library.RomEntry
import com.khumam.gbaduo.library.RomLibrary
import com.khumam.gbaduo.library.ShelfFilter
import com.khumam.gbaduo.library.artwork.Artwork
import com.khumam.gbaduo.library.artwork.UrlHttp
import java.io.File

/**
 * The home screen, after upstream's LibraryActivity: every game in the ROM folders as a cover grid. ◂ ▸ ▴ ▾ move, A plays,
 * X opens the game's options, Y its companion pack, L2/R2 change the filter, R3 or Select marks a favorite, Start opens
 * settings, B (twice) leaves.
 */
class LibraryScreen : Screen {
    private val context = App.context
    private val library = RomLibrary(context)
    private val prefs = context.getSharedPreferences("library", 0)
    private val packsDir = File(context.filesDir, "packs")
    private val packStore = PackStore(packsDir)
    private val packUpdates = PackUpdates(context.getSharedPreferences("pack_updates", 0))

    private var all by mutableStateOf<List<RomEntry>>(emptyList())
    private var shown by mutableStateOf<List<RomEntry>>(emptyList())
    private var selected by mutableStateOf(0)
    private var filter by mutableStateOf(LibraryFilter.byId(prefs.getString(KEY_FILTER, null)))
    private var marks by mutableStateOf(GameMarks())
    private var packCodes by mutableStateOf<Set<String>>(emptySet())
    private var filterPackCodes: Set<String> = emptySet()
    private var scanning by mutableStateOf(true)
    private var hasFolders by mutableStateOf(library.folders.isNotEmpty())
    private var columns = 6
    private var generation = 0
    private var lastBack = 0L

    /** Covers by file name, once read; null while the game's checksum or art is not known yet. */
    private val covers = mutableStateMapOf<String, ImageBitmap>()
    private val crcs = HashMap<String, Long>()
    private var artGeneration = -1L

    private val screen = object : ComposeScreen({ Page() }) {}

    override fun onResume() {
        screen.onResume()
        refresh()
        checkPackUpdates()
        Updater.checkOnStartIfDue()
    }

    // ---- data ---------------------------------------------------------------------------

    fun refresh() {
        val gen = ++generation
        hasFolders = library.folders.isNotEmpty()
        if (all.isEmpty()) scanning = hasFolders
        Background.io({
            val entries = library.list()
            val packs = packStore.list()
            Pair(entries, packs.flatMap { it.allGameCodes }.toSet())
        }) { r ->
            if (gen != generation) return@io
            val (entries, codes) = r.getOrDefault(Pair(emptyList(), emptySet()))
            scanning = false
            all = entries
            GameMarksStore.setGameCount(context, entries.size)
            marks = GameMarksStore.loadForShelf(context, entries)
            packCodes = codes
            filterPackCodes = codes.map { it.uppercase() }.toSet() + packUpdates.catalogGameCodes()
            filter = ShelfFilter.valid(filter, entries, filterPackCodes, marks)
            showFiltered(keep = shown.getOrNull(selected)?.libraryKey ?: prefs.getString(KEY_LAST, null))
            loadCovers(entries)
        }
    }

    private fun showFiltered(keep: String?) {
        shown = ShelfFilter.apply(all, filter, filterPackCodes, marks)
        selected = shown.indexOfFirst { it.libraryKey == keep }.takeIf { it >= 0 }
            ?: shown.indexOfFirst { it.fileName == keep }.takeIf { it >= 0 }   // remembered by a version before 1.0.8
            ?: selected.coerceIn(0, (shown.size - 1).coerceAtLeast(0))
    }

    /** Reads each game's checksum (cached after the first time) and its cover from the artwork cache, in the background. */
    private fun loadCovers(entries: List<RomEntry>) {
        val store = Artwork.store(context)
        val gen = store.generation()
        if (gen != artGeneration) { covers.clear(); artGeneration = gen }
        val todo = entries.filter { it.libraryKey !in covers }
        if (todo.isEmpty()) return
        Background.io({
            for (e in todo) {
                val crc = crcs[e.libraryKey] ?: (library.cachedCrc32(e) ?: library.crc32(e))?.also { crcs[e.libraryKey] = it } ?: continue
                val file = store.file(e.platform.id, crc) ?: continue
                val image = runCatching { org.jetbrains.skia.Image.makeFromEncoded(file.readBytes()).toComposeImageBitmap() }.getOrNull() ?: continue
                runOnMain { covers[e.libraryKey] = image; App.requestDraw() }
            }
        })
    }

    /** At most twice a day: which games have a pack online (the Packs filter) and which installed packs have updates. */
    private fun checkPackUpdates() {
        val now = System.currentTimeMillis()
        if (!packUpdates.isStale(now)) return
        Background.net({ PackDownloader(UrlHttp(), packsDir, context.cacheDir).catalog() }) { r ->
            when (val f = r.getOrNull()) {
                is Fetch.Ok -> { packUpdates.save(f.value, now); refresh() }
                else -> packUpdates.markFailed(now)
            }
        }
    }

    // ---- actions -----------------------------------------------------------------------

    private fun selectedEntry(): RomEntry? = shown.getOrNull(selected)

    private fun move(d: Int) {
        if (shown.isEmpty()) return
        selected = (selected + d).coerceIn(0, shown.size - 1)
        selectedEntry()?.let { prefs.edit().putString(KEY_LAST, it.libraryKey).apply() }
    }

    private fun cycleFilter(d: Int) {
        filter = ShelfFilter.cycle(filter, all, filterPackCodes, d, marks)
        prefs.edit().putString(KEY_FILTER, filter.id).apply()
        showFiltered(selectedEntry()?.libraryKey)
    }

    private fun toggleFavorite() {
        val e = selectedEntry() ?: return
        val on = !marks.isFavorite(e.libraryKey)
        marks = GameMarksStore.setFavorite(context, e.libraryKey, on)
        toast(if (on) "★ Favorite" else "Not a favorite")
        if (filter == LibraryFilter.Favorites) {
            filter = ShelfFilter.valid(filter, all, filterPackCodes, marks)
            showFiltered(e.libraryKey)
        }
    }

    private fun play() {
        val e = selectedEntry() ?: return
        val file = e.file ?: return
        val player = PlayerScreen.open(file) ?: return
        App.push(player)
    }

    fun addFolder() {
        App.push(FileBrowser(context.getString(R.string.add_rom_folder), pickFolder = true, start = null) { dir ->
            library.addFolder(dir)
            toast(dir.path)
            refresh()
        })
    }

    private fun options() {
        val e = selectedEntry() ?: return
        GameOptions.open(e, library) { refresh() }
    }

    private fun packs() {
        val e = selectedEntry() ?: return
        GameOptions.companionPack(e, library)
    }

    override fun onKey(key: Input.Key): Boolean {
        if (!key.down) return false
        val first = key.repeat == 0
        when (key.code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> move(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> move(1)
            KeyEvent.KEYCODE_DPAD_UP -> if (selected >= columns) move(-columns)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (selected / columns < (shown.size - 1) / columns) move(columns.coerceAtMost(shown.size - 1 - selected).coerceAtLeast(1).let { if (selected + columns < shown.size) columns else it })
            KeyEvent.KEYCODE_BUTTON_L1 -> move(-columns * 2)
            KeyEvent.KEYCODE_BUTTON_R1 -> move(columns * 2)
            KeyEvent.KEYCODE_BUTTON_L2 -> if (first) cycleFilter(-1)
            KeyEvent.KEYCODE_BUTTON_R2 -> if (first) cycleFilter(1)
            KeyEvent.KEYCODE_BUTTON_THUMBR, KeyEvent.KEYCODE_BUTTON_SELECT -> if (first) toggleFavorite()
            KeyEvent.KEYCODE_BUTTON_A -> if (first) { if (shown.isNotEmpty()) play() else if (!scanning) addFolder() }
            KeyEvent.KEYCODE_BUTTON_X -> if (first) options()
            KeyEvent.KEYCODE_BUTTON_Y -> if (first) packs()
            KeyEvent.KEYCODE_BUTTON_START -> if (first) App.push(Settings.main(this))
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> if (first) {
                val now = System.currentTimeMillis()
                if (now - lastBack < 2000) App.quit() else toast("Press B again to quit")
                lastBack = now
            }
            else -> return false
        }
        return true
    }

    // ---- drawing -----------------------------------------------------------------------

    @Composable
    private fun Page() {
        Column(Modifier.fillMaxSize().background(Theme.bg)) {
            TopBar()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    shown.isNotEmpty() -> Grid()
                    scanning -> Empty(context.getString(R.string.empty_scanning_title), context.getString(R.string.scanning), null)
                    !hasFolders -> Empty(context.getString(R.string.empty_no_folder_title), context.getString(R.string.empty_no_folder_text), context.getString(R.string.add_rom_folder))
                    else -> Empty(context.getString(R.string.empty_no_games_title),
                        context.resources.getQuantityString(R.plurals.no_roms, library.folders.size, library.folders.size), context.getString(R.string.add_rom_folder))
                }
            }
            selectedEntry()?.let { Info(it) }
            if (shown.isNotEmpty()) {
                Hints("A" to context.getString(R.string.play), "X" to "Options", "Y" to context.getString(R.string.hint_pack), "L2 R2" to context.getString(R.string.hint_filter), "SELECT" to context.getString(R.string.hint_favorite), "START" to context.getString(R.string.settings_title))
            } else {
                Hints("A" to context.getString(R.string.add_rom_folder), "START" to context.getString(R.string.settings_title), "B B" to "Quit")
            }
        }
    }

    @Composable
    private fun TopBar() {
        Row(Modifier.fillMaxWidth().background(Theme.panel).padding(horizontal = 24.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt("GBADUO", Theme.title(20.sp, Theme.accent))
            Spacer(Modifier.width(24.dp))
            Box(Modifier.background(Theme.card, RoundedCornerShape(6.dp)).clickable { cycleFilter(1) }.padding(horizontal = 12.dp, vertical = 4.dp)) {
                Txt("◂ L2   ${filterName(filter).uppercase()}   R2 ▸", Theme.body(13.sp, Theme.gold, FontWeight.SemiBold))
            }
            Spacer(Modifier.weight(1f))
            val counts = buildList {
                add("GAMES ${all.size.toString().padStart(3, '0')}")
                for (p in Platform.entries) all.count { it.platform == p }.takeIf { it > 0 }?.let { add("${p.label} ${it.toString().padStart(3, '0')}") }
            }
            Txt(counts.joinToString("   "), Theme.body(12.sp, Theme.dim))
        }
    }

    private fun filterName(f: LibraryFilter) = when (f) {
        LibraryFilter.All -> context.getString(R.string.filter_all)
        LibraryFilter.Recent -> context.getString(R.string.filter_recent)
        LibraryFilter.Favorites -> context.getString(R.string.filter_favorites)
        LibraryFilter.Packs -> context.getString(R.string.filter_packs)
        is LibraryFilter.OfPlatform -> f.platform.label
    }

    @Composable
    private fun Grid() {
        val grid = rememberLazyGridState()
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp)) {
            val cols = (maxWidth / 150.dp).toInt().coerceIn(3, 10)
            SideEffect { columns = cols }
            LaunchedEffect(selected, cols) {
                val visible = grid.layoutInfo.visibleItemsInfo
                val fully = visible.filter { it.offset.y >= 0 && it.offset.y + it.size.height <= grid.layoutInfo.viewportEndOffset }
                if (fully.none { it.index == selected }) grid.animateScrollToItem((selected / cols) * cols)
            }
            LazyVerticalGrid(GridCells.Fixed(cols), state = grid, horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                itemsIndexed(shown, key = { _, e -> e.libraryKey }) { i, e ->
                    Card(e, i == selected) { if (selected == i) play() else selected = i }
                }
            }
        }
    }

    @Composable
    private fun Card(e: RomEntry, isSelected: Boolean, onClick: () -> Unit) {
        val shape = RoundedCornerShape(8.dp)
        Column(Modifier.clickable(remember { MutableInteractionSource() }, null, onClick = onClick)) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(0.75f).clip(shape).background(platformColor(e.platform))
                    .then(if (isSelected) Modifier.border(3.dp, Theme.gold, shape) else Modifier.border(1.dp, Theme.card, shape)),
            ) {
                val cover = covers[e.libraryKey]
                if (cover != null) {
                    Image(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.SpaceBetween) {
                        Txt(e.platform.label, Theme.title(12.sp, Color.White.copy(alpha = 0.7f)))
                        Box(Modifier.fillMaxWidth().weight(1f).padding(vertical = 8.dp).background(Color.Black.copy(alpha = 0.25f), RoundedCornerShape(4.dp)).padding(6.dp),
                            contentAlignment = Alignment.Center) {
                            Txt(GameTitle.display(e.fileName, e.title), Theme.body(12.sp, Color.White, FontWeight.SemiBold).copy(textAlign = TextAlign.Center), maxLines = 5)
                        }
                        Txt(e.gameCode, Theme.body(10.sp, Color.White.copy(alpha = 0.6f)), maxLines = 1)
                    }
                }
                Row(Modifier.align(Alignment.TopEnd).padding(5.dp)) {
                    if (e.gameCode.isNotEmpty() && e.gameCode in packCodes) Badge("PACK", Theme.accent)
                    if (marks.isFavorite(e.libraryKey)) { Spacer(Modifier.width(4.dp)); Badge("★", Theme.gold) }
                }
            }
            Spacer(Modifier.height(5.dp))
            Txt(GameTitle.display(e.fileName, e.title), Theme.body(11.sp, if (isSelected) Theme.text else Theme.dim, if (isSelected) FontWeight.SemiBold else FontWeight.Normal), maxLines = 1)
        }
    }

    @Composable
    private fun Badge(text: String, color: Color) {
        Box(Modifier.background(color, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp)) {
            Txt(text, Theme.body(10.sp, Color.Black, FontWeight.SemiBold))
        }
    }

    private fun platformColor(p: Platform) = when (p) {
        Platform.GBA -> Color(0xFF4B3F8F)
        Platform.GBC -> Color(0xFF2F6F73)
        Platform.GB -> Color(0xFF5E6B3A)
    }

    @Composable
    private fun Info(e: RomEntry) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt(GameTitle.display(e.fileName, e.title), Theme.title(16.sp), maxLines = 1)
                Txt(e.fileName, Theme.body(11.sp, Theme.faint), maxLines = 1)
            }
            Tag(e.platform.label)
            if (e.gameCode.isNotEmpty()) Tag(e.gameCode)
            if (e.gameCode.isNotEmpty() && e.gameCode in packCodes) Tag("PACK", Theme.accent)
            Spacer(Modifier.width(12.dp))
            Txt("${selected + 1}/${shown.size}", Theme.body(12.sp, Theme.dim))
        }
    }

    @Composable
    private fun Tag(text: String, color: Color = Theme.card) {
        Spacer(Modifier.width(8.dp))
        Box(Modifier.background(color, RoundedCornerShape(5.dp)).padding(horizontal = 8.dp, vertical = 3.dp)) {
            Txt(text, Theme.body(12.sp, Theme.text, FontWeight.SemiBold))
        }
    }

    @Composable
    private fun Empty(title: String, text: String, button: String?) {
        Column(Modifier.fillMaxSize().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Txt(title, Theme.title(22.sp))
            Spacer(Modifier.height(12.dp))
            Txt(text, Theme.body(14.sp, Theme.dim).copy(textAlign = TextAlign.Center))
            if (button != null) {
                Spacer(Modifier.height(22.dp))
                Box(Modifier.background(Theme.cardHi, RoundedCornerShape(8.dp)).border(2.dp, Theme.accent, RoundedCornerShape(8.dp))
                    .clickable { addFolder() }.padding(horizontal = 22.dp, vertical = 10.dp)) {
                    Txt("A  $button", Theme.body(15.sp, Theme.gold, FontWeight.SemiBold))
                }
            }
        }
    }

    override val needsDraw get() = screen.needsDraw
    override fun draw(w: Int, h: Int) = screen.draw(w, h)
    override fun onPointer(type: PointerEventType, x: Float, y: Float, touch: Boolean) = screen.onPointer(type, x, y, touch)
    override fun onScroll(x: Float, y: Float, dy: Float) = screen.onScroll(x, y, dy)
    override fun onClose() = screen.onClose()

    companion object {
        private const val KEY_LAST = "last_selected"
        private const val KEY_FILTER = "filter"
    }
}
