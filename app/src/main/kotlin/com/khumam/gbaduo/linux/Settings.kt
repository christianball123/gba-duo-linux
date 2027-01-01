package com.khumam.gbaduo.linux

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khumam.gbaduo.BuildConfig
import com.khumam.gbaduo.R
import com.khumam.gbaduo.achievements.HardcoreMode
import com.khumam.gbaduo.achievements.RetroAchievements
import com.khumam.gbaduo.companion.CompanionMode
import com.khumam.gbaduo.companion.CompanionSettings
import com.khumam.gbaduo.controls.Binding
import com.khumam.gbaduo.controls.Change
import com.khumam.gbaduo.controls.ControlPrefs
import com.khumam.gbaduo.controls.ControlScheme
import com.khumam.gbaduo.controls.FastForwardMode
import com.khumam.gbaduo.controls.GAME_BUTTONS
import com.khumam.gbaduo.controls.HotkeyAction
import com.khumam.gbaduo.controls.KeyCapture
import com.khumam.gbaduo.controls.KeyNames
import com.khumam.gbaduo.controls.Refusal
import com.khumam.gbaduo.controls.Target
import com.khumam.gbaduo.emu.AspectRatio
import com.khumam.gbaduo.emu.AspectSettings
import com.khumam.gbaduo.emu.ColorCorrection
import com.khumam.gbaduo.emu.ColorSettings
import com.khumam.gbaduo.emu.InUse
import com.khumam.gbaduo.emu.PerfOverlay
import com.khumam.gbaduo.emu.PerfOverlaySettings
import com.khumam.gbaduo.emu.ScaleSettings
import com.khumam.gbaduo.emu.ShaderChoice
import com.khumam.gbaduo.emu.ShaderLibrary
import com.khumam.gbaduo.emu.ShaderPreset
import com.khumam.gbaduo.emu.ShaderSettings
import com.khumam.gbaduo.emu.TiltShift
import com.khumam.gbaduo.emu.TiltShiftSettings
import com.khumam.gbaduo.emu.shaderlib.ShaderCatalogStore
import com.khumam.gbaduo.emu.shaderlib.ShaderDownloader
import com.khumam.gbaduo.emu.shaderlib.ShaderListing
import com.khumam.gbaduo.emu.shaderlib.ShaderNode
import com.khumam.gbaduo.emu.shaderlib.ShaderTree
import com.khumam.gbaduo.companion.Fetch
import com.khumam.gbaduo.library.GameMarksStore
import com.khumam.gbaduo.library.RomLibrary
import com.khumam.gbaduo.library.artwork.Artwork
import com.khumam.gbaduo.library.artwork.ArtworkPrefs
import com.khumam.gbaduo.library.artwork.Stop
import com.khumam.gbaduo.library.artwork.UrlHttp
import com.khumam.gbaduo.player.AutoState
import com.khumam.gbaduo.settings.labelRes
import com.khumam.gbaduo.storage.GameSettings
import com.khumam.gbaduo.storage.GameSettingsKeys
import com.khumam.gbaduo.storage.SaveFolder
import com.khumam.gbaduo.storage.SaveLibrary
import com.khumam.gbaduo.storage.FileSyncDir
import android.net.Uri
import com.khumam.gbaduo.i18n.AppLanguage
import com.khumam.gbaduo.i18n.Language
import com.khumam.gbaduo.i18n.PackText
import java.io.File

/** Upstream's settings activities as controller menus. */
object Settings {
    private val c get() = App.context
    private fun s(id: Int, vararg args: Any?) = c.getString(id, *args)
    private fun onOff(on: Boolean) = if (on) "On" else "Off"

    fun main(library: LibraryScreen?): Screen = MenuScreen(s(R.string.settings_title), "GBADuo ${BuildConfig.VERSION_NAME} for Linux") {
        listOf(
            header(s(R.string.settings_group_games)),
            action(s(R.string.manage_folders), { RomLibrary(c).folders.size.let { if (it == 0) s(R.string.no_folders_yet) else "$it" } }) {
                App.push(romFolders(library))
            },
            action(s(R.string.scraping_title), { Artwork.store(c).count().takeIf { it > 0 }?.let { "$it covers" } }) { App.push(scraping(library)) },

            header(s(R.string.settings_group_saves)),
            action(s(R.string.save_folder_title), { SaveFolder.displayName(c) ?: s(R.string.save_folder_none) }) { App.push(saveFolder()) },
            toggle(s(R.string.auto_save_title), { AutoState.save(c) }, hint = { s(if (AutoState.save(c)) R.string.auto_save_on else R.string.auto_save_off) }) { AutoState.setSave(c, it) },
            toggle(s(R.string.auto_load_title), { AutoState.load(c) }, hint = { s(if (AutoState.load(c)) R.string.auto_load_on else R.string.auto_load_off) }) { AutoState.setLoad(c, it) },

            header(s(R.string.settings_group_controls)),
            action(s(R.string.controls_buttons_title), hint = { s(R.string.controls_buttons_summary) }) { App.push(buttonMapping()) },
            action(s(R.string.controls_hotkeys_title), hint = { s(R.string.controls_hotkeys_summary) }) { App.push(hotkeys()) },
            toggle("Swap A/B and X/Y", { Input.swapFaceButtons }, hint = { "For pads that label the buttons the other way round" }) { Input.swapFaceButtons = it },

            header(s(R.string.settings_group_picture)),
            action(s(R.string.shader_title), { ShaderSettings.default(c).displayName }) { App.push(ShaderPage(null)) },
            choice(s(R.string.color_title), ColorCorrection.entries, { it.displayName }, { ColorSettings.default(c) }) { ColorSettings.setDefault(c, it) },
            choice(s(R.string.aspect_title), AspectRatio.entries, { it.displayName }, { AspectSettings.default(c) }) { AspectSettings.setDefault(c, it) },
            choice(s(R.string.tilt_title), TiltShift.entries, { it.displayName }, { TiltShiftSettings.default(c) }) { TiltShiftSettings.setDefault(c, it) },
            choice(s(R.string.scale_title), listOf(true, false), { s(if (it) R.string.scale_on else R.string.scale_off) }, { ScaleSettings.integer(c) }) { ScaleSettings.setInteger(c, it) },
            choice(s(R.string.perf_title), PerfOverlay.entries, { it.displayName }, { PerfOverlaySettings.default(c) }) { PerfOverlaySettings.setDefault(c, it) },

            header(s(R.string.settings_group_companion)),
            choice(s(R.string.companion_title), listOf(CompanionMode.ACTIVE, CompanionMode.BLANK_ART, CompanionMode.OFF), { companionTitle(it) },
                { CompanionSettings.mode(c) }, hint = { companionSummary(CompanionSettings.mode(c)) }) { CompanionSettings.setMode(c, it) },
            action(s(R.string.pack_writes_title), {
                s(when {
                    HardcoreMode.enabled(c) -> R.string.pack_writes_hardcore
                    CompanionSettings.allowWrites(c) -> R.string.pack_writes_on
                    else -> R.string.pack_writes_off
                })
            }) {
                when {
                    HardcoreMode.enabled(c) -> toast(s(R.string.pack_writes_hardcore))
                    CompanionSettings.allowWrites(c) -> CompanionSettings.setAllowWrites(c, false)
                    else -> App.overlay.message(s(R.string.pack_writes_confirm_title), s(R.string.pack_writes_confirm),
                        s(R.string.pack_writes_turn_on) to { CompanionSettings.setAllowWrites(c, true); App.top?.onResume() }, "Cancel" to {})
                }
            },
            toggle("GBA DS second screens", { GbaDs.on }, enabled = { GbaDs.present },
                hint = { "Games without a companion pack show their map, status page or HUD on the bottom screen, if GBA DS knows the game" }) { GbaDs.on = it },
            toggle("Pages turn by themselves", { GbaDs.pagesTurn }, enabled = { GbaDs.present && GbaDs.on },
                hint = { "GBA DS second screens with several pages. Either way, a tap on the bottom screen or pressing the right stick in turns them" }) { GbaDs.pagesTurn = it },
            toggle("Cartridge rumble", { GbaDs.rumbleOn }, enabled = { GbaDs.present && GbaDs.on },
                hint = { "Drill Dozer and other games with a motor in the cartridge, when GBA DS runs them" }) { GbaDs.rumbleOn = it },
            toggle("Game Boy Player", { GbaDs.gameBoyPlayer }, enabled = { GbaDs.present && GbaDs.on },
                hint = { "Games that know it rumble, like Pokémon Pinball: Ruby & Sapphire; some change their colours. From the next game on" }) { GbaDs.gameBoyPlayer = it },
            action("Bottom screen", { BottomLink.describe() }, hint = { "The Thor's second screen shows the companion while a game runs" }) {
                App.overlay.message("Bottom screen", BottomLink.explain(), "OK" to {})
            },

            header(s(R.string.settings_group_more)),
            choice(s(R.string.language_title), AppLanguage.entries.toList(), { s(languageName(it)) }, { Language.get(c) },
                hint = { s(R.string.language_summary) }) {
                if (it != Language.get(c)) {
                    Language.set(c, it)
                    Language.apply(c)
                    PackText.configure(c)
                    // Every open screen builds its texts again in the new language.
                    App.relayout()
                }
            },
            action(s(R.string.ra_title), {
                when (val st = RetroAchievements.state) {
                    is RetroAchievements.State.LoggedIn -> s(R.string.ra_logged_in_as, st.displayName, st.score)
                    RetroAchievements.State.LoggingIn -> s(R.string.ra_logging_in)
                    else -> s(R.string.ra_logged_out)
                }
            }) { App.push(retroAchievements()) },
            action("Updates", { Updater.describe() }, hint = { "New releases of GBADuo for Linux, from ${Updater.releasesPage}" }) { App.push(updates()) },
            action(s(R.string.about_title), hint = { s(R.string.about_tagline) }) { App.push(about()) },
            action("Quit GBADuo") { App.quit() },
        )
    }.also { RetroAchievements.init(c) }

    private fun languageName(language: AppLanguage) = when (language) {
        AppLanguage.SYSTEM -> R.string.language_system
        AppLanguage.ENGLISH -> R.string.language_english
        AppLanguage.SPANISH -> R.string.language_spanish
    }

    private fun companionTitle(m: CompanionMode) = s(when (m) {
        CompanionMode.OFF -> R.string.companion_off
        CompanionMode.BLANK_ART -> R.string.companion_blank
        CompanionMode.ACTIVE -> R.string.companion_active
    })

    private fun companionSummary(m: CompanionMode) = s(when (m) {
        CompanionMode.OFF -> R.string.companion_off_summary
        CompanionMode.BLANK_ART -> R.string.companion_blank_summary
        CompanionMode.ACTIVE -> R.string.companion_active_summary
    })

    // ---- games ------------------------------------------------------------------------------

    private fun romFolders(library: LibraryScreen?): Screen {
        val lib = RomLibrary(c)
        return MenuScreen(s(R.string.manage_folders), s(R.string.rom_folders_summary)) {
            buildList {
                add(action(s(R.string.add_rom_folder)) {
                    App.push(FileBrowser(s(R.string.add_rom_folder), pickFolder = true, start = null) { dir ->
                        lib.addFolder(dir); toast(s(R.string.folder_added)); library?.refresh()
                    })
                })
                val folders = lib.describeFolders()
                if (folders.isEmpty()) add(header(s(R.string.no_folders_yet)))
                else add(header("Folders · A removes"))
                for (f in folders) add(action(f.name, { if (File(f.uri.path ?: "").isDirectory) null else "missing" }) {
                    App.overlay.confirm(s(R.string.remove_folder_question, f.name), f.uri.path.orEmpty(), s(R.string.remove_confirm)) {
                        lib.removeFolder(f.uri); library?.refresh(); App.top?.onResume()
                    }
                })
            }
        }
    }

    private fun scraping(library: LibraryScreen?): Screen {
        var replace = false
        var running = false
        var cancelled = false
        var status: String? = null
        lateinit var screen: MenuScreen
        screen = MenuScreen(s(R.string.scraping_title), s(R.string.scraping_intro)) {
            listOf(
                header("Sources"),
                action("Artwork folder", { ArtworkPrefs.folderName(c) ?: "Not set" }, hint = { "A folder of box art: named like the ROMs, by CRC, or RetroArch thumbnails" }) {
                    App.push(FileBrowser("Artwork folder", pickFolder = true, start = ArtworkPrefs.folderUri(c)?.path?.let(::File)) { dir ->
                        ArtworkPrefs.useFolder(c, Uri.fromFile(dir))
                    })
                },
                action("Stop using the artwork folder", enabled = { ArtworkPrefs.folderUri(c) != null }) { ArtworkPrefs.clearFolder(c) },
                action("SteamGridDB API key", { ArtworkPrefs.sgdbKey(c)?.let { "••••" + it.takeLast(4) } ?: "Not set" },
                    hint = { "Free at steamgriddb.com (Preferences > API). Covers are looked up by game title." }) {
                    App.overlay.textEntry("SteamGridDB API key", ArtworkPrefs.sgdbKey(c).orEmpty(), secret = true) { ArtworkPrefs.setSgdbKey(c, it); screen.state.refresh() }
                },
                header(s(R.string.scraping_run_label)),
                toggle("Replace covers already found", { replace }) { replace = it },
                action(if (running) s(R.string.scraping_cancel) else s(R.string.scraping_run), { status }, hint = { s(R.string.scraping_run_note) }) {
                    if (running) { cancelled = true; return@action }
                    val useFolder = ArtworkPrefs.folderUri(c) != null
                    val useWeb = ArtworkPrefs.sgdbKey(c) != null
                    if (!useFolder && !useWeb) { status = s(R.string.scraping_nothing_set); return@action }
                    running = true; cancelled = false; screen.state.rebuild()
                    val replaceNow = replace
                    Background.net({
                        val lib = RomLibrary(c)
                        val targets = lib.list().map { Artwork.target(lib, it) }
                        if (targets.isEmpty()) null else Artwork.scraper(c, useFolder, useWeb).run(targets, replaceNow, { cancelled }) { done, total ->
                            runOnMain { status = s(R.string.scraping_progress, done, total); screen.state.refresh() }
                        }
                    }) { r ->
                        running = false
                        status = r.fold({ sum ->
                            if (sum == null) s(R.string.scraping_no_games) else {
                                val why = when (sum.stopped) {
                                    Stop.NONE -> ""
                                    Stop.CANCELLED -> s(R.string.scraping_stopped) + " "
                                    Stop.SLOW_DOWN -> s(R.string.scraping_slow_down) + " "
                                    Stop.KEY_REJECTED -> s(R.string.scraping_key_rejected) + " "
                                }
                                why + s(R.string.scraping_done, sum.found, sum.notFound, sum.skipped)
                            }
                        }, { s(R.string.scraping_offline) })
                        toast(status.orEmpty(), long = true)
                        screen.state.rebuild()
                        library?.refresh()
                    }
                },
                action(s(R.string.scraping_remove_all), enabled = { !running }) {
                    App.overlay.confirm(s(R.string.scraping_remove_all), s(R.string.scraping_remove_all_confirm)) {
                        Artwork.store(c).removeAll(); status = s(R.string.scraping_removed_all); library?.refresh(); screen.state.refresh()
                    }
                },
            )
        }
        return screen
    }

    // ---- saves -------------------------------------------------------------------------------

    private fun saveFolder(): Screen {
        var busy = false
        lateinit var screen: MenuScreen
        screen = MenuScreen(s(R.string.save_folder_title), s(R.string.save_folder_intro)) {
            listOf(
                action(s(if (SaveFolder.uri(c) != null) R.string.save_folder_change else R.string.save_folder_choose), { SaveFolder.displayName(c) ?: s(R.string.save_folder_none) },
                    hint = { s(R.string.save_folder_what) }, enabled = { !busy }) {
                    App.push(FileBrowser(s(R.string.save_folder_choose), pickFolder = true, start = SaveFolder.uri(c)?.path?.let(::File)) { dir ->
                        val uri = Uri.fromFile(dir)
                        if (uri == SaveFolder.uri(c)) return@FileBrowser
                        busy = true
                        toast(s(R.string.save_folder_copying))
                        Background.io({ SaveLibrary.moveAll(File(c.filesDir, "games"), FileSyncDir(dir), uri.toString()) }) { r ->
                            busy = false
                            val result = r.getOrNull()
                            when {
                                result == null -> toast(s(R.string.save_folder_no_access), long = true)
                                result.ok -> {
                                    SaveFolder.use(c, uri)
                                    toast(if (result.games == 0) s(R.string.save_folder_ready)
                                        else c.resources.getQuantityString(R.plurals.save_folder_moved, result.games, result.games), long = true)
                                }
                                else -> toast(s(R.string.save_folder_move_failed, result.failed.joinToString(", ")), long = true)
                            }
                            screen.state.rebuild()
                        }
                    })
                },
                action(s(R.string.save_folder_stop), enabled = { SaveFolder.uri(c) != null && !busy }) {
                    SaveFolder.clear(c); toast(s(R.string.save_folder_stopped)); screen.state.refresh()
                },
                header(s(R.string.save_folder_what_title)),
                header(s(R.string.save_folder_conflicts)),
            )
        }
        return screen
    }

    // ---- controls ------------------------------------------------------------------------

    private fun buttonMapping(): Screen {
        var scheme = ControlPrefs.load(c)
        lateinit var screen: MenuScreen
        screen = MenuScreen(s(R.string.controls_buttons_title), "A changes · the next button pressed is used") {
            GAME_BUTTONS.map { bit ->
                action(KeyNames.gameButton(bit), { KeyNames.name(scheme.buttons.getValue(bit)) }) {
                    App.push(CaptureScreen(KeyCapture(scheme.hotkeyButton, allowCombo = false), KeyNames.gameButton(bit)) { binding ->
                        val key = (binding as? Binding.Single)?.keyCode ?: return@CaptureScreen
                        when (val r = scheme.assignButton(bit, key)) {
                            is Change.Done -> {
                                scheme = r.scheme; ControlPrefs.save(c, scheme)
                                r.moved?.let { m -> toast(s(R.string.controls_moved, KeyNames.name(m.keyCode), targetName(m.to))) }
                            }
                            is Change.Refused -> toast(s(if (r.reason == Refusal.BACK_KEY) R.string.controls_refused_back else R.string.controls_refused_hotkey))
                        }
                    })
                }
            } + action(s(R.string.controls_reset)) {
                scheme = scheme.withDefaultButtons(); ControlPrefs.save(c, scheme); toast(s(R.string.controls_reset_done))
            }
        }
        return screen
    }

    private fun targetName(t: Target) = when (t) {
        is Target.Button -> KeyNames.gameButton(t.bit)
        is Target.Action -> s(t.action.labelRes())
    }

    private fun hotkeys(): Screen {
        var scheme = ControlPrefs.load(c)
        fun save(next: ControlScheme) { scheme = next; ControlPrefs.save(c, next) }
        fun setHotkey(key: Int?) = when (val r = scheme.setHotkeyButton(key)) {
            is Change.Done -> save(r.scheme)
            is Change.Refused -> toast(s(R.string.controls_refused_back))
        }
        return MenuScreen(s(R.string.controls_hotkeys_title), "A changes · Y clears") {
            buildList {
                add(action(s(R.string.controls_hotkey_button), { scheme.hotkeyButton?.let { KeyNames.name(it) } ?: s(R.string.controls_none) },
                    hint = { scheme.hotkeyButton?.takeIf { scheme.gameBitFor(it) != null }?.let { s(R.string.controls_hotkey_on_game, KeyNames.name(it)) } }) {
                    App.push(CaptureScreen(KeyCapture(scheme.hotkeyButton, allowCombo = false), s(R.string.controls_hotkey_button)) { binding ->
                        val key = (binding as? Binding.Single)?.keyCode ?: return@CaptureScreen
                        val dropped = scheme.actionsUnassignedBy(key)
                        if (dropped.isEmpty()) setHotkey(key)
                        else App.overlay.confirm("", s(R.string.controls_hotkey_unassigns, KeyNames.name(key), dropped.joinToString(", ") { s(it.labelRes()) }),
                            s(R.string.controls_use), s(R.string.controls_cancel)) { setHotkey(key) }
                    })
                })
                add(action(s(R.string.controls_clear_hotkey), enabled = { scheme.hotkeyButton != null }) { setHotkey(null) })
                add(header("Actions"))
                for (a in HotkeyAction.entries) {
                    add(action(s(a.labelRes()), { KeyNames.describe(scheme.actions[a], scheme.hotkeyButton, s(R.string.controls_unassigned)) }) {
                        App.push(CaptureScreen(KeyCapture(scheme.hotkeyButton, allowCombo = scheme.hotkeyButton != null), s(a.labelRes())) { binding ->
                            binding ?: return@CaptureScreen
                            when (val r = scheme.assignAction(a, binding)) {
                                is Change.Done -> {
                                    save(r.scheme)
                                    r.moved?.let { m ->
                                        toast(if (m.keyCode == 0) s(R.string.controls_cleared, targetName(m.to)) else s(R.string.controls_moved, KeyNames.name(m.keyCode), targetName(m.to)))
                                    }
                                }
                                is Change.Refused -> toast(when (r.reason) {
                                    Refusal.BACK_KEY -> s(R.string.controls_refused_back)
                                    Refusal.IS_HOTKEY_BUTTON -> s(R.string.controls_refused_hotkey)
                                    Refusal.WOULD_LEAVE_BUTTON_EMPTY -> s(R.string.controls_refused_empty, KeyNames.name(binding.keyCode),
                                        scheme.gameBitFor(binding.keyCode)?.let { KeyNames.gameButton(it) }.orEmpty())
                                }, long = true)
                            }
                        })
                    })
                    if (a == HotkeyAction.FAST_FORWARD) add(choice("Fast forward", FastForwardMode.entries,
                        { s(if (it == FastForwardMode.HOLD) R.string.controls_ff_hold else R.string.controls_ff_toggle) }, { scheme.ffMode }) { save(scheme.withFfMode(it)) })
                }
                add(action(s(R.string.controls_reset)) { save(scheme.withDefaultHotkeys()); toast(s(R.string.controls_reset_done)) })
            }
        }.also { screen ->
            // Y clears the action under the cursor.
            screen.extraKey = { key ->
                if (key.code == android.view.KeyEvent.KEYCODE_BUTTON_Y && key.down && key.repeat == 0) {
                    val label = screen.state.items.getOrNull(screen.state.index)?.label
                    HotkeyAction.entries.firstOrNull { s(it.labelRes()) == label }?.let { a ->
                        (scheme.assignAction(a, null) as? Change.Done)?.let { save(it.scheme) }
                        screen.state.refresh()
                    }
                    true
                } else false
            }
        }
    }

    // ---- RetroAchievements ---------------------------------------------------------------

    private fun retroAchievements(): Screen {
        var user = RetroAchievements.storedUsername.orEmpty()
        lateinit var screen: MenuScreen
        val listener: (RetroAchievements.State) -> Unit = { st ->
            runOnMain {
                if (st is RetroAchievements.State.Failed) toast(s(R.string.ra_login_failed, st.message), long = true)
                if (st is RetroAchievements.State.LoggedIn) toast(s(R.string.ra_logged_in_as, st.displayName, st.score))
                screen.state.rebuild()
            }
        }
        screen = MenuScreen(s(R.string.ra_title), s(R.string.ra_intro)) {
            buildList {
                when (val st = RetroAchievements.state) {
                    is RetroAchievements.State.LoggedIn -> {
                        add(header("${s(R.string.ra_player_label)} ${st.displayName} · ${s(R.string.ra_points_label)} ${st.score.toString().padStart(6, '0')}"))
                        add(action(s(R.string.ra_logout)) { RetroAchievements.logout() })
                    }
                    RetroAchievements.State.LoggingIn -> add(header(s(R.string.ra_logging_in)))
                    else -> {
                        add(action(s(R.string.ra_username), { user.ifEmpty { "—" } }) {
                            App.overlay.textEntry(s(R.string.ra_username), user) { user = it.trim(); screen.state.refresh() }
                        })
                        add(action(s(R.string.ra_login), hint = { s(R.string.ra_password) + ": asked next; only the token is kept" }, enabled = { user.isNotEmpty() }) {
                            App.overlay.textEntry(s(R.string.ra_password), "", secret = true) { pass ->
                                if (pass.isNotEmpty()) RetroAchievements.login(user, pass)
                            }
                        })
                    }
                }
                add(header(s(R.string.hardcore_title)))
                add(toggle(s(R.string.hardcore_title), { HardcoreMode.enabled(c) }, hint = { s(R.string.hardcore_rules) }) { HardcoreMode.setEnabled(c, it) })
                add(header(s(R.string.ra_softcore)))
                add(header(s(R.string.ra_privacy)))
            }
        }
        RetroAchievements.addStateListener(listener)
        screen.onClosed = { RetroAchievements.removeStateListener(listener) }
        return screen
    }

    // ---- updates --------------------------------------------------------------------------

    private fun updates(): Screen = MenuScreen("Updates", "GBADuo for Linux ${Updater.version}") {
        listOf(
            action("Check now", { Updater.describe() }) { Updater.checkNow() },
            toggle("Check when GBADuo starts", { Updater.checkOnStart },
                hint = { "Asks GitHub for a newer release when the library opens; it never updates without asking you" }) { Updater.checkOnStart = it },
            header("Releases: ${Updater.releasesPage}. New GBADuo releases on Android are built for Linux automatically."),
        )
    }

    // ---- about ----------------------------------------------------------------------------

    private fun about(): Screen {
        val stats = GameMarksStore.stats(c)
        return MenuScreen(s(R.string.about_title), s(R.string.about_tagline)) {
            listOf(
                action("Version", { "${Updater.version} (Linux)" }) {},
                action("Played", { "${stats.games} games · " + com.khumam.gbaduo.library.PlayStats.formatPlaytime(stats.playtimeMs) }) {},
                action("Data folder", { c.filesDir.parentFile.path }) {},
                header("GBADuo by khumam · github.com/khumam/gba-duo"),
                header("Emulation by mGBA (MPL 2.0) · Lua (MIT) · rcheevos (MIT)"),
                header("Linux port: SDL3 window, Compose UI, ArmadaOS bottom screen via armada-run-bottom"),
            )
        }
    }
}

/** "Press a button for X": takes the next press (or hotkey combo) for a mapping; Back or 2 s of nothing cancels. */
class CaptureScreen(private val capture: KeyCapture, private val what: String, private val onDone: (Binding?) -> Unit) : Screen {
    private var left by mutableStateOf(2)
    private val page = object : ComposeScreen({ Prompt() }) {}
    private val started = System.currentTimeMillis()
    private var finished = false

    @androidx.compose.runtime.Composable
    private fun Prompt() {
        Box(Modifier.fillMaxSize().background(Theme.bg), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Txt(what, Theme.title(22.sp, Theme.gold))
                Spacer(Modifier.height(16.dp))
                Txt("Press a button", Theme.body(18.sp))
                Spacer(Modifier.height(8.dp))
                Txt("Hold the hotkey button first for a combo · Back cancels", Theme.body(12.sp, Theme.faint).copy(textAlign = TextAlign.Center))
            }
        }
    }

    private fun finish(binding: Binding?) {
        if (finished) return
        finished = true
        App.pop(this)
        if (binding == null) toast("Cancelled") else onDone(binding)
    }

    override val continuous get() = true

    override fun onKey(key: Input.Key): Boolean {
        if (key.repeat > 0) return true
        // The press that opened this page (A) is still coming up: ignore releases with no press seen.
        when (val o = capture.onKey(key.code, key.down, System.currentTimeMillis())) {
            is KeyCapture.Outcome.Captured -> finish(o.binding)
            KeyCapture.Outcome.Cancelled -> finish(null)
            KeyCapture.Outcome.Waiting -> {}
        }
        return true
    }

    override fun draw(w: Int, h: Int) {
        if (capture.onTick(System.currentTimeMillis()) == KeyCapture.Outcome.Cancelled) finish(null)
        else if (System.currentTimeMillis() - started > 10_000) finish(null)
        page.draw(w, h)
    }

    override val needsDraw get() = true
    override fun onResume() = page.onResume()
    override fun onClose() = page.onClose()
}

/**
 * Settings > Shader (and a game's Shader): what is in use and why, the built-in shaders, and the libretro slang library
 * browsed folder by folder, after upstream's ShaderActivity. [gameDir] picks for one game; null picks the default.
 */
class ShaderPage(private val gameDir: File?, private val folder: String? = null) : Screen {
    private val c = App.context
    private val settings = gameDir?.let { GameSettings(File(it, "settings.json")) }
    private val library = ShaderLibrary.of(c)
    private val store = ShaderCatalogStore(UrlHttp(), File(c.filesDir, "shaders/catalog.json"))
    private val downloader = ShaderDownloader(UrlHttp(), library, File(c.cacheDir, "shader-download"))
    private var state = if (folder == null) "ready" else "loading"
    private val downloads = HashMap<String, String>()
    private val inner = MenuScreen(title(), gameDir?.name) { rows() }

    init { if (folder != null) load(false) }

    private fun title() = when (folder) {
        null -> c.getString(R.string.shader_title)
        "" -> c.getString(R.string.shader_library_title)
        else -> folder.substringAfterLast('/')
    }

    private fun inUse(): InUse = ShaderSettings.inUse(c, settings)

    private fun rows(): List<MenuItem> = buildList {
        val use = inUse()
        add(header("${c.getString(R.string.shader_in_use)}: ${use.choice.displayName} · " + c.getString(when (use.source) {
            InUse.Source.GAME -> R.string.shader_why_game
            InUse.Source.DEFAULT -> R.string.shader_why_default
            InUse.Source.NONE -> R.string.shader_why_none
        })))
        use.missing?.let { add(header(c.getString(R.string.shader_missing, it.displayName))) }
        if (folder == null) {
            add(header(c.getString(R.string.shader_header_builtin)))
            for (p in ShaderPreset.entries) {
                val name = if (p == ShaderPreset.OFF && gameDir != null) c.getString(R.string.shader_follow_default, ShaderSettings.default(c).displayName) else p.displayName
                add(action(name, { if (use.choice == ShaderChoice.Builtin(p)) "●" else null }) { apply(ShaderChoice.Builtin(p)) })
            }
            add(header(c.getString(R.string.shader_header_library)))
            add(action(c.getString(R.string.shader_library_entry),
                hint = { c.getString(if (App.es3) R.string.shader_library_summary else R.string.shader_library_needs_es3) }, enabled = { App.es3 }) {
                App.push(ShaderPage(gameDir, ""))
            })
            return@buildList
        }
        val t = tree
        if (t == null) {
            add(header(c.getString(if (state == "loading") R.string.shader_list_loading else R.string.shader_list_unavailable)))
            if (state != "loading") add(action(c.getString(R.string.shader_retry)) { load(true) })
            return@buildList
        }
        for (node in t.children(folder)) when (node) {
            is ShaderNode.Folder -> add(action("▸  ${node.name}") { App.push(ShaderPage(gameDir, node.path)) })
            is ShaderNode.Preset -> {
                val path = node.path
                add(action(node.name, {
                    downloads[path] ?: when {
                        use.choice == ShaderChoice.Library(path) -> c.getString(R.string.shader_state_in_use)
                        library.isDownloaded(path) -> c.getString(R.string.shader_state_downloaded)
                        else -> c.getString(R.string.shader_state_get)
                    }
                }) { if (library.isDownloaded(path)) apply(ShaderChoice.Library(path)) else download(path) })
            }
        }
        if (folder == "") add(action(c.getString(R.string.shader_list_refresh)) { load(true) })
    }

    private fun load(refresh: Boolean) {
        state = "loading"
        inner.state.rebuild()
        Background.net({ store.load(refresh) }) { r ->
            when (val res = r.getOrNull()) {
                is Fetch.Ok -> { listing = res.value; tree = treeFor(res.value); state = "ready" }
                else -> state = "failed"
            }
            inner.state.rebuild()
        }
    }

    private fun apply(choice: ShaderChoice) {
        val game = settings
        if (game != null) game.put(GameSettingsKeys.SHADER, choice.takeIf { it != ShaderChoice.OFF }?.id)
        else ShaderSettings.setDefault(c, choice)
        toast(c.getString(R.string.shader_applied, choice.displayName))
        inner.state.refresh()
    }

    private fun download(path: String) {
        val sha = listing?.sha ?: return
        if (path in downloads) return
        downloads[path] = c.getString(R.string.shader_downloading, 0, 1)
        Background.net({
            downloader.install(path, sha) { done, total -> runOnMain { if (path in downloads) { downloads[path] = c.getString(R.string.shader_downloading, done, total); inner.state.refresh() } } }
        }) { r ->
            downloads.remove(path)
            when (val res = r.getOrNull()) {
                is Fetch.Ok -> apply(ShaderChoice.Library(path))
                is Fetch.Failed -> toast(c.getString(R.string.shader_err_install, res.detail.orEmpty()), long = true)
                null -> toast(c.getString(R.string.shader_err_offline), long = true)
            }
            inner.state.refresh()
        }
    }

    override fun onKey(key: Input.Key): Boolean {
        if (key.down && key.repeat == 0 && (key.code == android.view.KeyEvent.KEYCODE_BUTTON_B || key.code == android.view.KeyEvent.KEYCODE_BACK)) { App.pop(this); return true }
        if (key.down && key.repeat == 0 && key.code == android.view.KeyEvent.KEYCODE_BUTTON_Y && folder != null) {
            // Y removes a downloaded shader.
            val label = inner.state.items.getOrNull(inner.state.index)?.label
            tree?.children(folder)?.filterIsInstance<ShaderNode.Preset>()?.firstOrNull { it.name == label && library.isDownloaded(it.path) }?.let { p ->
                App.overlay.confirm(c.getString(R.string.shader_remove), c.getString(R.string.shader_remove_confirm, p.name), c.getString(R.string.shader_remove)) {
                    library.delete(p.path); toast(c.getString(R.string.shader_removed, p.name)); inner.state.refresh()
                }
            }
            return true
        }
        return inner.onKey(key)
    }

    override val needsDraw get() = inner.needsDraw
    override fun draw(w: Int, h: Int) = inner.draw(w, h)
    override fun onPointer(type: androidx.compose.ui.input.pointer.PointerEventType, x: Float, y: Float, touch: Boolean) = inner.onPointer(type, x, y, touch)
    override fun onScroll(x: Float, y: Float, dy: Float) = inner.onScroll(x, y, dy)
    override fun onResume() = inner.onResume()
    override fun onClose() = inner.onClose()

    companion object {
        private var listing: ShaderListing? = null
        private var tree: ShaderTree? = null
        private var lastTree: Pair<ShaderListing, ShaderTree>? = null
        private fun treeFor(l: ShaderListing): ShaderTree = lastTree?.takeIf { it.first === l }?.second ?: ShaderTree(l.presets).also { lastTree = l to it }

        /** A game's shader in words: its own, or "Default (X)". */
        fun label(settings: GameSettings): String {
            val picked = ShaderChoice.parse(settings.getString(GameSettingsKeys.SHADER))
            return if (picked == ShaderChoice.OFF) App.context.getString(R.string.shader_follow_default, ShaderSettings.default(App.context).displayName) else picked.displayName
        }
    }
}
