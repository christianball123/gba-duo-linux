package com.khumam.gbaduo.linux

import com.khumam.gbaduo.BuildConfig
import com.khumam.gbaduo.R
import com.khumam.gbaduo.achievements.AchievementList
import com.khumam.gbaduo.achievements.HardcoreMode
import com.khumam.gbaduo.achievements.RetroAchievements
import com.khumam.gbaduo.cheats.ActiveCheat
import com.khumam.gbaduo.cheats.CheatCatalog
import com.khumam.gbaduo.cheats.CheatCatalogEntry
import com.khumam.gbaduo.cheats.CheatList
import com.khumam.gbaduo.cheats.GameCheats
import com.khumam.gbaduo.companion.CatalogPack
import com.khumam.gbaduo.companion.CatalogStatus
import com.khumam.gbaduo.companion.Fetch
import com.khumam.gbaduo.companion.PackCatalog
import com.khumam.gbaduo.companion.PackDownloader
import com.khumam.gbaduo.companion.PackInstaller
import com.khumam.gbaduo.companion.PackStore
import com.khumam.gbaduo.emu.ColorCorrection
import com.khumam.gbaduo.emu.ColorSettings
import com.khumam.gbaduo.library.GameTitle
import com.khumam.gbaduo.library.RomEntry
import com.khumam.gbaduo.library.RomLibrary
import com.khumam.gbaduo.library.RomPatch
import com.khumam.gbaduo.library.artwork.Artwork
import com.khumam.gbaduo.library.artwork.ArtworkImages
import com.khumam.gbaduo.library.artwork.ArtworkPrefs
import com.khumam.gbaduo.library.artwork.Outcome
import com.khumam.gbaduo.library.artwork.UrlHttp
import com.khumam.gbaduo.storage.GameSettingsKeys
import com.khumam.gbaduo.storage.GameStorage
import com.khumam.gbaduo.storage.LegacyMigration
import com.khumam.gbaduo.storage.SaveFolder
import com.khumam.gbaduo.storage.SaveImport
import com.khumam.gbaduo.storage.SaveLibrary
import java.io.File

/** Library > X (game options) and Y (companion pack), after upstream's GameSettingsActivity, CoverActivity and pack dialog. */
object GameOptions {
    private val context get() = App.context
    private val packsDir get() = File(context.filesDir, "packs")

    /** A game's folder is keyed by its checksum: reads it (slow for a big ROM) off the main thread, then [then]. */
    private fun withStorage(entry: RomEntry, library: RomLibrary, then: (Long, GameStorage) -> Unit) {
        Background.io({
            val crc = library.crc32(entry) ?: error("Could not read ${entry.fileName}")
            val storage = GameStorage.forGame(context.filesDir, entry.platform, entry.title, entry.gameCode, crc)
            LegacyMigration.migrate(context.filesDir, entry.fileName, crc, storage)
            crc to storage.ensureDirs()
        }) { r ->
            r.onSuccess { (crc, storage) -> then(crc, storage) }
                .onFailure { toast(context.getString(R.string.load_failed, entry.fileName), long = true) }
        }
    }

    fun open(entry: RomEntry, library: RomLibrary, onChanged: () -> Unit) = withStorage(entry, library) { crc, storage ->
        val title = GameTitle.display(entry.fileName, entry.title)
        val settings = storage.settings
        fun coverState(): String {
            val lock = settings.getString(GameSettingsKeys.ARTWORK)
            val meta = Artwork.store(context).meta(entry.platform.id, crc)
            return context.getString(when {
                lock == GameSettingsKeys.ARTWORK_NONE -> R.string.artwork_removed
                meta == null -> R.string.artwork_none
                lock == GameSettingsKeys.ARTWORK_PICKED -> R.string.artwork_picked
                meta.source == "folder" -> R.string.artwork_from_folder
                else -> R.string.artwork_from_sgdb
            })
        }
        fun colorLabel(c: ColorCorrection) =
            if (c == ColorCorrection.OFF) context.getString(R.string.shader_follow_default, ColorSettings.default(context).displayName) else c.displayName

        lateinit var screen: MenuScreen
        screen = MenuScreen(context.getString(R.string.game_settings), "${entry.platform.label} · $title") {
            listOf(
                header(title),
                action(context.getString(R.string.companion_pack), { storage.packId?.let { id -> PackStore(packsDir).byId(id)?.name ?: id } ?: context.getString(R.string.no_pack) }) {
                    companionPack(entry, storage) { screen.state.refresh() }
                },
                toggle("GBA DS second screen", { GbaDs.onFor(settings) }, enabled = { GbaDs.present && GbaDs.on && storage.packId == null },
                    hint = { "For a game without a pack: the bottom screen GBA DS has for it, if any. A pack always comes first" }) { GbaDs.setFor(settings, it) },
                header(context.getString(R.string.settings_group_picture)),
                action(context.getString(R.string.game_settings_shader), { ShaderPage.label(storage.settings) }) {
                    App.push(ShaderPage(storage.dir))
                },
                choice(context.getString(R.string.color_title), ColorCorrection.entries, ::colorLabel,
                    { ColorCorrection.byId(settings.getString(GameSettingsKeys.COLOR)) }) {
                    settings.put(GameSettingsKeys.COLOR, it.takeIf { c -> c != ColorCorrection.OFF }?.id)
                },
                header(context.getString(R.string.game_settings_artwork)),
                action(context.getString(R.string.artwork_find), { coverState() },
                    hint = { if (ArtworkPrefs.sgdbKey(context) == null) context.getString(R.string.artwork_find_needs_key) else null }) {
                    findCover(entry, crc, title, useFolder = false) { settings.put(GameSettingsKeys.ARTWORK, null); onChanged(); screen.state.refresh() }
                },
                action(context.getString(R.string.artwork_match_folder),
                    hint = { if (ArtworkPrefs.folderUri(context) == null) context.getString(R.string.artwork_match_needs_folder) else null }) {
                    findCover(entry, crc, title, useFolder = true) { settings.put(GameSettingsKeys.ARTWORK, null); onChanged(); screen.state.refresh() }
                },
                action("Use an image file…") {
                    App.push(FileBrowser("Cover image", pickFolder = false, start = null, extensions = setOf("png", "jpg", "jpeg", "webp", "bmp")) { f ->
                        Background.io({
                            val bytes = ArtworkImages.encode(f.readBytes()) ?: error("not an image")
                            Artwork.store(context).put(entry.platform.id, crc, bytes, "picked", f.path)
                        }) { r ->
                            if (r.isSuccess) { settings.put(GameSettingsKeys.ARTWORK, GameSettingsKeys.ARTWORK_PICKED); onChanged(); toast(context.getString(R.string.artwork_picked)) }
                            else toast("Could not read ${f.name}")
                            screen.state.refresh()
                        }
                    })
                },
                action(context.getString(R.string.artwork_remove), hint = { context.getString(R.string.artwork_remove_desc) }) {
                    Artwork.store(context).remove(entry.platform.id, crc)
                    settings.put(GameSettingsKeys.ARTWORK, GameSettingsKeys.ARTWORK_NONE)
                    onChanged()
                },
                action(context.getString(R.string.artwork_auto), hint = { context.getString(R.string.artwork_auto_desc) }) {
                    settings.put(GameSettingsKeys.ARTWORK, null)
                    onChanged()
                },
                header(context.getString(R.string.cheats_title)),
                action(context.getString(R.string.achievements_title), { achievementsText(storage) },
                    enabled = { savedAchievements(storage)?.let { it.items.isNotEmpty() || it.notice != null } == true }) {
                    savedAchievements(storage)?.let { list ->
                        App.push(MenuScreen(context.getString(R.string.achievements_title), title) { achievementItems(context, list) })
                    }
                },
                action(context.getString(R.string.cheats_title),
                    { GameCheats(storage.dir, HardcoreMode.cheatAccess(context).generation).active().size.takeIf { it > 0 }?.let { "$it on" } },
                    hint = { context.getString(if (HardcoreMode.enabled(context)) R.string.cheats_hardcore else R.string.cheats_game_settings) },
                    enabled = { !HardcoreMode.enabled(context) }) {
                    CheatsPage.open(entry, crc, storage.dir, title)
                },
                header(context.getString(R.string.game_settings_patch)),
                action(context.getString(R.string.patch_apply), hint = { context.getString(R.string.patch_apply_desc) }) {
                    App.push(FileBrowser(context.getString(R.string.patch_apply), pickFolder = false, start = entry.file?.parentFile,
                        extensions = setOf("ips", "ups", "bps")) { patch -> applyPatch(entry, library, patch, onChanged) })
                },
                header(context.getString(R.string.game_settings_save)),
                action(context.getString(R.string.save_load), hint = { context.getString(R.string.save_load_desc) }) {
                    App.push(FileBrowser(context.getString(R.string.save_load), pickFolder = false, start = entry.file?.parentFile,
                        extensions = setOf("sav", "srm", "sa1", "dsv")) { f -> importSave(storage, f) })
                },
            )
        }
        App.push(screen)
    }

    private fun findCover(entry: RomEntry, crc: Long, title: String, useFolder: Boolean, found: () -> Unit) {
        if (!useFolder && ArtworkPrefs.sgdbKey(context) == null) { toast(context.getString(R.string.artwork_find_needs_key)); return }
        if (useFolder && ArtworkPrefs.folderUri(context) == null) { toast(context.getString(R.string.artwork_match_needs_folder)); return }
        toast("Looking for a cover…")
        Background.net({
            val target = com.khumam.gbaduo.library.artwork.ScrapeTarget(entry.platform, entry.fileName, title, entry.gameCode, crc)
            Artwork.scraper(context, useFolder = useFolder, useWeb = !useFolder, respectLocks = false).scrapeOne(target, replace = true)
        }) { r ->
            if (r.getOrNull() == Outcome.FOUND) { found(); toast(context.getString(R.string.artwork_match_found)) }
            else toast(context.getString(R.string.artwork_match_none))
        }
    }

    private fun applyPatch(entry: RomEntry, library: RomLibrary, patch: File, onChanged: () -> Unit) {
        if (!RomPatch.isPatchFileName(patch.name)) { toast(context.getString(R.string.patch_not_a_patch), long = true); return }
        toast(context.getString(R.string.patch_working))
        Background.io({ library.createPatchedCopy(entry, patch.name, patch.readBytes()) }) { r ->
            r.onSuccess { toast(context.getString(R.string.patch_done, it), long = true); onChanged() }.onFailure { e ->
                toast(when ((e as? RomPatch.PatchException)?.reason) {
                    RomPatch.Reason.WRONG_ROM -> context.getString(R.string.patch_wrong_rom)
                    RomPatch.Reason.CORRUPT -> context.getString(R.string.patch_corrupt)
                    RomPatch.Reason.UNSUPPORTED -> context.getString(R.string.patch_not_a_patch)
                    null -> context.getString(R.string.patch_failed, e.message ?: e.javaClass.simpleName)
                }, long = true)
            }
        }
    }

    /** What was recorded the last time this game was played, by the account in use now. */
    private fun savedAchievements(storage: GameStorage): AchievementList? {
        RetroAchievements.init(context)
        return AchievementList.load(File(storage.dir, AchievementList.FILE_NAME), RetroAchievements.storedUsername)
    }

    private fun achievementsText(storage: GameStorage): String {
        val list = savedAchievements(storage)
        return when {
            list == null -> context.getString(R.string.achievements_none)
            list.items.isEmpty() -> list.notice?.title ?: context.getString(R.string.ra_no_achievements)
            else -> context.getString(R.string.achievements_summary, list.unlocked, list.items.size, list.earnedPoints, list.points)
        }
    }

    private fun importSave(storage: GameStorage, f: File) {
        val bytes = runCatching { f.inputStream().use(SaveImport::readCapped) }.getOrNull()
        if (bytes == null || !SaveImport.isValid(bytes)) { toast(context.getString(R.string.save_load_invalid), long = true); return }
        val where = context.getString(if (SaveFolder.uri(context) != null) R.string.save_load_confirm_folder else R.string.save_load_confirm_device)
        App.overlay.confirm(context.getString(R.string.save_load), context.getString(R.string.save_load_confirm, where)) {
            Background.io({
                val folder = SaveFolder.uri(context)
                val root = folder?.let { runCatching { SaveFolder.open(context) }.getOrNull() }
                val remote = root?.let { runCatching { SaveLibrary.gameDir(it, storage.dir.parentFile?.name.orEmpty(), storage.dir.name, create = true) }.getOrNull() }
                val result = SaveImport.import(storage.dir, bytes, remote, folder?.toString().orEmpty())
                Triple(result, folder != null && remote == null, Unit)
            }) { r ->
                val (result, missed) = r.getOrNull() ?: return@io toast(context.getString(R.string.save_load_failed, r.exceptionOrNull()?.message), long = true)
                toast(when {
                    result is SaveImport.Result.Failed -> context.getString(R.string.save_load_failed, result.error)
                    result is SaveImport.Result.Done && (missed || !result.synced) -> context.getString(R.string.save_load_done_unsynced)
                    else -> context.getString(R.string.save_load_done)
                }, long = true)
            }
        }
    }

    // ---- companion packs -----------------------------------------------------------------

    fun companionPack(entry: RomEntry, library: RomLibrary) = withStorage(entry, library) { _, storage -> companionPack(entry, storage) {} }

    /** No pack, the installed packs for this game, Import a .zip, Get from the web. The one in use has the cursor. */
    /** Gives the game [pack], unless hardcore blocks it (says so then, and returns false). */
    private fun assignPack(storage: GameStorage, pack: com.khumam.gbaduo.companion.PackManifest): Boolean {
        if (HardcoreMode.blocks(pack, HardcoreMode.enabled(context))) {
            toast(context.getString(R.string.pack_blocked_hardcore), long = true)
            return false
        }
        storage.packId = pack.id
        return true
    }

    fun companionPack(entry: RomEntry, storage: GameStorage, changed: () -> Unit) {
        Background.io({ PackStore(packsDir).matching(entry.gameCode, storage.crc32) }) { r ->
            val matches = r.getOrDefault(emptyList())
            val hardcore = HardcoreMode.enabled(context)
            val assigned = storage.packId
            val options = buildList<Pair<String, () -> Unit>> {
                add(context.getString(R.string.no_pack) to { storage.packId = null; changed() })
                for (pack in matches) {
                    val label = when {
                        HardcoreMode.blocks(pack, hardcore) -> "${pack.name} · ${context.getString(R.string.pack_blocked_hardcore)}"
                        pack.canWriteMemory -> "${pack.name} · ${context.getString(R.string.pack_modifies_game)}"
                        else -> pack.name
                    }
                    add(label to { if (assignPack(storage, pack)) { changed(); toast(pack.name) } })
                }
                add(context.getString(R.string.import_pack) to {
                    App.push(FileBrowser(context.getString(R.string.import_pack), pickFolder = false, start = null, extensions = setOf("zip")) { zip ->
                        Background.io({ PackInstaller.install(zip, packsDir) }) { res ->
                            res.onSuccess { m -> if (assignPack(storage, m)) { changed(); toast(m.name) } }
                                .onFailure { e -> toast(context.getString(R.string.pack_import_failed, e.message), long = true) }
                        }
                    })
                })
                add(context.getString(R.string.pack_web_get) to {
                    App.push(PackCatalogPage(entry.gameCode, GameTitle.display(entry.fileName, entry.title)) { id -> PackStore(packsDir).byId(id)?.let { if (assignPack(storage, it)) changed() } })
                })
            }
            val current = matches.indexOfFirst { it.id == assigned } + 1
            App.overlay.pick(context.getString(R.string.companion_pack), options.indices.toList(), { options[it].first }, current) { options[it].second() }
        }
    }

    private val GameStorage.crc32: Long get() = GameStorage.crcTagOf(dir.name)?.toLongOrNull(16) ?: 0L
}

/** Get a pack from the web: the online catalog's packs for this game (or related ones, or all), downloaded and installed. */
class PackCatalogPage(private val gameCode: String, private val gameTitle: String, private val onInstalled: (String) -> Unit) : Screen {
    private val context = App.context
    private val packsDir = File(context.filesDir, "packs")
    private val downloader = PackDownloader(UrlHttp(), packsDir, context.cacheDir)
    private val store = PackStore(packsDir)
    private var rows: List<MenuItem> = listOf(header(context.getString(R.string.pack_web_loading)))
    private val inner = MenuScreen(context.getString(R.string.pack_web_title), gameTitle) { rows }
    private var busy = false

    init { load() }

    private fun failText(f: Fetch.Failed) = when (f.reason) {
        Fetch.Reason.OFFLINE -> context.getString(R.string.pack_web_offline)
        Fetch.Reason.UNSUPPORTED_CATALOG -> context.getString(R.string.pack_web_unsupported)
        Fetch.Reason.DOWNLOAD_FAILED -> context.getString(R.string.pack_web_download_failed)
        Fetch.Reason.TOO_BIG -> context.getString(R.string.pack_web_too_big)
        Fetch.Reason.BAD_CHECKSUM -> context.getString(R.string.pack_web_bad_checksum)
        Fetch.Reason.INSTALL_FAILED -> context.getString(R.string.pack_import_failed, f.detail.orEmpty())
    }

    private fun show(items: List<MenuItem>) { rows = items; inner.state.rebuild(); inner.state.index = items.indexOfFirst { !it.header }.coerceAtLeast(0) }

    private fun load() {
        show(listOf(header(context.getString(R.string.pack_web_loading))))
        Background.net({ downloader.catalog() }) { r ->
            when (val res = r.getOrNull()) {
                is Fetch.Ok -> {
                    val all = res.value
                    val exact = PackCatalog.forGame(all, gameCode).sorted()
                    if (exact.isNotEmpty()) show(cards(exact))
                    else {
                        val related = PackCatalog.relatedTo(all, gameCode).sorted()
                        show(buildList {
                            add(header(context.getString(R.string.pack_web_none, gameTitle.ifBlank { gameCode })))
                            if (related.isNotEmpty()) { add(header(context.getString(R.string.pack_web_related))); addAll(cards(related)) }
                            if (all.isNotEmpty()) add(action(context.getString(R.string.pack_web_browse_all)) {
                                show(listOf(header(context.getString(R.string.pack_web_all_title))) + cards(all.sorted()))
                            })
                        })
                    }
                }
                is Fetch.Failed -> show(listOf(header(failText(res)), action(context.getString(R.string.pack_web_retry)) { load() }))
                null -> show(listOf(header(context.getString(R.string.pack_web_offline)), action(context.getString(R.string.pack_web_retry)) { load() }))
            }
        }
    }

    private fun List<CatalogPack>.sorted() = sortedWith(compareByDescending<CatalogPack> { it.official }.thenBy { it.title })

    private fun cards(packs: List<CatalogPack>): List<MenuItem> = packs.map { pack ->
        val status = PackCatalog.status(pack, store.byId(pack.id)?.version, BuildConfig.VERSION_NAME)
        val statusText = when (status) {
            CatalogStatus.NEW -> null
            CatalogStatus.INSTALLED -> context.getString(R.string.pack_web_installed)
            CatalogStatus.UPDATE -> context.getString(R.string.pack_web_update)
            CatalogStatus.NEEDS_NEWER_APP -> context.getString(R.string.pack_web_needs_app, pack.minAppVersion.orEmpty())
        }
        val meta = listOfNotNull("v${pack.version}", pack.author.ifBlank { null },
            if (pack.canModifyGame) context.getString(R.string.pack_modifies_game) else null).joinToString(" · ")
        action(pack.title, { statusText }, hint = { "$meta — ${pack.description}" }) {
            if (status == CatalogStatus.NEEDS_NEWER_APP) toast(statusText.orEmpty()) else download(pack)
        }
    }

    private fun download(pack: CatalogPack) {
        if (busy) return
        busy = true
        toast(context.getString(R.string.pack_web_downloading, pack.title))
        Background.net({ downloader.install(pack) }) { r ->
            busy = false
            when (val res = r.getOrNull()) {
                is Fetch.Ok -> { toast(res.value.name); App.pop(this); onInstalled(res.value.id) }
                is Fetch.Failed -> toast(failText(res), long = true)
                null -> toast(context.getString(R.string.pack_web_download_failed), long = true)
            }
        }
    }

    override fun onKey(key: Input.Key): Boolean {
        if (key.down && key.repeat == 0 && (key.code == android.view.KeyEvent.KEYCODE_BUTTON_B || key.code == android.view.KeyEvent.KEYCODE_BACK)) { App.pop(this); return true }
        return inner.onKey(key)
    }
    override val needsDraw get() = inner.needsDraw
    override fun draw(w: Int, h: Int) = inner.draw(w, h)
    override fun onPointer(type: androidx.compose.ui.input.pointer.PointerEventType, x: Float, y: Float, touch: Boolean) = inner.onPointer(type, x, y, touch)
    override fun onScroll(x: Float, y: Float, dy: Float) = inner.onScroll(x, y, dy)
    override fun onResume() = inner.onResume()
    override fun onClose() = inner.onClose()
}

/** Game options > Cheats: pick a list from the libretro cheat database, tick codes, save; they apply when the game next starts. */
object CheatsPage {
    private val context get() = App.context

    fun open(entry: RomEntry, crc: Long, gameDir: File, gameTitle: String) {
        val access = HardcoreMode.cheatAccess(context)
        if (access.blocked) { toast(context.getString(R.string.cheats_hardcore)); return }
        val store = GameCheats(gameDir, access.generation)
        val catalog = CheatCatalog(UrlHttp(), File(context.cacheDir, "cheats"))
        val tag = CheatCatalog.crcTag(crc)

        fun configure(file: String, title: String) {
            toast(context.getString(R.string.cheats_loading))
            Background.net({
                val list: CheatList = catalog.codes(entry.platform, file)
                if (list.codes.isEmpty()) null else list to store.openList(file, title)
            }) { r ->
                val (list, selection) = r.getOrNull() ?: run {
                    toast(context.getString(if (r.isFailure) R.string.cheats_load_failed else R.string.cheats_no_supported), long = true)
                    return@net
                }
                val chosen = selection.active.map(ActiveCheat::code).toSet()
                val checked = list.codes.filter { it in chosen }.map { it.index }.toMutableSet()
                lateinit var page: MenuScreen
                page = MenuScreen(context.getString(R.string.cheats_title), title) {
                    buildList {
                        add(action(context.getString(R.string.cheats_save), { "${checked.size} on" }) {
                            val picked = list.codes.filter { it.index in checked }
                            Background.io({ store.select(file, picked) }) { res ->
                                toast(context.getString(if (res.isSuccess) R.string.cheats_saved else R.string.cheats_save_failed))
                                if (res.isSuccess) App.pop(page)
                            }
                        })
                        if (list.unsupported > 0) add(header(context.getString(R.string.cheats_unsupported, list.unsupported)))
                        add(header(context.getString(R.string.cheats_next_launch)))
                        for (code in list.codes) add(toggle(code.name, { code.index in checked }) { on -> if (on) checked += code.index else checked -= code.index })
                    }
                }
                App.push(page)
            }
        }

        fun browse() {
            toast(context.getString(R.string.cheats_loading))
            Background.net({ catalog.index(entry.platform) }) { r ->
                val entries = r.getOrNull() ?: run { toast(context.getString(R.string.cheats_load_failed), long = true); return@net }
                val sorted = entries.sortedWith(compareBy<CheatCatalogEntry> {
                    when {
                        it.matches(tag) -> 0
                        gameTitle.isNotBlank() && (it.title.startsWith(gameTitle, true) || gameTitle.startsWith(it.title, true)) -> 1
                        else -> 2
                    }
                }.thenBy { it.title.lowercase() }.thenBy { it.file })
                if (sorted.isEmpty()) { toast(context.getString(R.string.cheats_catalog_empty), long = true); return@net }
                App.push(MenuScreen(context.getString(R.string.cheats_browse),
                    context.getString(if (sorted.first().matches(tag)) R.string.cheats_match_hint else R.string.cheats_manual_hint)) {
                    sorted.map { e ->
                        val label = if (e.matches(tag)) context.getString(R.string.cheats_match_label, e.displayName) else e.displayName
                        action(label) {
                            if (e.crc32s.isNotEmpty() && !e.matches(tag)) {
                                App.overlay.confirm(e.displayName, context.getString(R.string.cheats_crc_mismatch), context.getString(R.string.cheats_open_list)) { configure(e.file, e.displayName) }
                            } else configure(e.file, e.displayName)
                        }
                    }
                })
            }
        }

        App.push(MenuScreen(context.getString(R.string.cheats_title), "${entry.platform.label} · $gameTitle") {
            buildList {
                add(action(context.getString(R.string.cheats_browse), hint = { context.getString(R.string.cheats_browse_summary) }) { browse() })
                store.selection().list?.let { link ->
                    add(header(context.getString(R.string.cheats_list)))
                    add(action(link.title, { store.active().size.takeIf { it > 0 }?.let { "$it on" } }, hint = { context.getString(R.string.cheats_configure) }) {
                        configure(link.file, link.title)
                    })
                }
            }
        })
    }
}
