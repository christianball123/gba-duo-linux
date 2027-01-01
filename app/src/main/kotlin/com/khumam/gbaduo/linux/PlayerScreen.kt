package com.khumam.gbaduo.linux

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khumam.gbaduo.R
import com.khumam.gbaduo.achievements.AchievementList
import com.khumam.gbaduo.achievements.HardcoreMode
import com.khumam.gbaduo.achievements.RetroAchievements
import com.khumam.gbaduo.companion.*
import com.khumam.gbaduo.controls.CompanionFocusKeys
import com.khumam.gbaduo.controls.ControlPrefs
import com.khumam.gbaduo.controls.HotkeyAction
import com.khumam.gbaduo.controls.KeyNames
import com.khumam.gbaduo.emu.*
import com.khumam.gbaduo.library.*
import com.khumam.gbaduo.player.AutoState
import com.khumam.gbaduo.player.SaveStates
import com.khumam.gbaduo.storage.GameSettingsKeys
import com.khumam.gbaduo.storage.GameStorage
import com.khumam.gbaduo.storage.LegacyMigration
import com.khumam.gbaduo.storage.SaveMirror
import com.khumam.gbaduo.storage.SaveSyncBusy
import com.khumam.gbaduo.storage.SessionWriteConsent
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.atomic.AtomicReference

/**
 * A game: upstream's PlayerActivity on Linux. The game is drawn by upstream's GameView into the top window; the quick
 * menu, notes and (without a second screen) the companion are Compose layers over it; the companion goes to the bottom
 * screen through [BottomLink].
 */
class PlayerScreen private constructor(
    private val romFileName: String,
    private val libraryKey: String,
    romBytes: ByteArray,
    private val header: RomHeader,
    private val crc32: Long,
    private val storage: GameStorage,
    private val saveMirror: SaveMirror?,
    private val onExit: () -> Unit,
) : Screen {
    private val context = App.context
    private val hardcore = HardcoreMode.enabled(context)
    private val gameTitle = GameTitle.display(romFileName, header.title)
    private val gameView = GameView(context)
    private val controls = ControlPrefs.load(context)
    private val input = InputMapper(controls)
    private val emu: EmuThread
    private val states: SaveStates
    private var savedShader: ShaderChoice
    private var stopHardcoreObserver: (() -> Unit)? = null
    private var resumedAt = 0L
    private var setUp = false
    private var closed = false

    // In-game UI over the picture.
    private var menu: MenuState? by mutableStateOf(null)
    private var menuTitle by mutableStateOf("")
    private var perfText by mutableStateOf<String?>(null)
    private val perfMode = PerfOverlaySettings.default(context)
    private val ui = ComposeLayer(App.width, App.height, App.density) { InGameUi() }

    // The companion.
    private var companion: CompanionController? = null
    private var companionLayer: ComposeLayer? = null
    private var bottom: BottomLink? = null
    /** The controller works the companion instead of the game, which waits: on the bottom screen, or over the game without one. */
    private var controllingCompanion by mutableStateOf(false)
    private val companionOverGame: Boolean get() = controllingCompanion && !companionHasScreen
    private val focusKeys = CompanionFocusKeys(controls)
    private var lastBottomFrame = 0L
    /** GBA DS runs the game and draws the bottom screen: the game has no pack, and GBA DS knows it. */
    private var gbaDs = false
    private var gbaDsSeen = -1L
    private var refreshWritePermission: (() -> Unit)? = null
    private var consentOpen = false
    private var consent: SessionWriteConsent? = null

    private val achievements = object : RetroAchievements.GameListener {
        override fun onGameLoaded(title: String?, total: Int, unlocked: Int, imageUrl: String?, error: String?, hardcore: Boolean) {
            when {
                error == RetroAchievements.ERROR_UNKNOWN_GAME -> Unit
                error != null -> toast("RetroAchievements: $error")
                total > 0 -> {
                    // The mode the unlocks count as; the hardcore rules can be on while they are still softcore.
                    val mode = context.getString(when {
                        hardcore -> R.string.ra_mode_hardcore
                        this@PlayerScreen.hardcore -> R.string.ra_mode_rules_only
                        else -> R.string.ra_mode_softcore
                    })
                    toast("RetroAchievements: " + context.getString(R.string.ra_game_summary, unlocked, total) + "\n" + mode, long = true)
                }
            }
        }
        override fun onEvent(type: Int, title: String?, description: String?, points: Int, badgeUrl: String?) {
            when (type) {
                RetroAchievements.EVENT_ACHIEVEMENT -> toast("🏆 ${title.orEmpty()} ($points)\n${description.orEmpty()}", long = true)
                RetroAchievements.EVENT_GAME_COMPLETED -> toast("🏆 Game mastered!", long = true)
                RetroAchievements.EVENT_DISCONNECTED -> toast("RetroAchievements: offline, unlocks are kept")
                RetroAchievements.EVENT_RECONNECTED -> toast("RetroAchievements: back online")
                RetroAchievements.EVENT_WARNING -> toast(context.getString(R.string.ra_warning) + ": " +
                    title.orEmpty().removePrefix(AchievementList.EMULATOR_WARNING) + "\n" + description.orEmpty(), long = true)
            }
        }
    }

    init {
        savedShader = ShaderSettings.forGame(context, storage.settings)
        RetroAchievements.init(context)
        RetroAchievements.addGameListener(achievements)
        gameView.setShader(savedShader)
        gameView.onShaderError = { message -> toast(context.getString(R.string.shader_start_failed, message), long = true) }
        gameView.setColorCorrection(ColorSettings.forGame(context, storage.settings))
        gameView.setIntegerScaling(ScaleSettings.integer(context))
        gameView.setAspectRatio(AspectSettings.default(context))
        gameView.setTiltShift(TiltShiftSettings.default(context))
        val ambientOn = storage.settings.getString(GameSettingsKeys.AMBIENT) == GameSettingsKeys.AMBIENT_ON
        gameView.setAmbient(ambientOn)
        val cheatAccess = HardcoreMode.cheatAccess(context)
        gbaDs = wantsGbaDs() && GbaDs.arm(romBytes, header.platform.id, crc32, storage.settings)
        emu = EmuThread(romBytes, storage.saveFile.absolutePath, gameView, AudioOut(), input, cheatAccess.generation)
        emu.hardcore = hardcore
        // No history to keep (and no cost) when no key can rewind.
        emu.rewindEnabled = controls.actions.containsKey(HotkeyAction.REWIND)
        stopHardcoreObserver = HardcoreMode.observe(context) { enabled -> if (enabled) emu.requestCheatLock() }
        if (cheatAccess.blocked) emu.requestCheatLock()
        emu.onCheatsRejected = { toast(context.getString(R.string.cheats_rejected), long = true) }
        if (AutoState.save(context)) emu.autoSavePath = storage.autoState.absolutePath
        if (AutoState.load(context)) emu.autoLoadPath = storage.autoState.absolutePath
        emu.wideMode = when (storage.settings.getString(GameSettingsKeys.WIDE)) {
            GameSettingsKeys.WIDE_ON -> WideMode.WIDE
            GameSettingsKeys.WIDE_EXTRA -> WideMode.EXTRA
            else -> WideMode.OFF
        }
        emu.ambientOn = ambientOn
        saveMirror?.let { mirror ->
            emu.onSaveDataChanged = mirror::requestOut
            emu.onStopped = { if (emu.loaded) mirror.finish() }
        }
        states = SaveStates(storage)
        emu.start()
        waitForLoad()
    }

    private fun waitForLoad() {
        MainThread.post(object : Runnable {
            override fun run() {
                if (closed) return
                if (!emu.isAlive && !emu.loaded) {
                    toast(if (emu.saveOpenFailed) context.getString(R.string.game_save_unavailable) else context.getString(R.string.load_failed, romFileName), long = true)
                    quit(); return
                }
                if (emu.loaded) {
                    setUp = true
                    GameMarksStore.recordPlayed(context, libraryKey)
                    GameMarksStore.setLastTitle(context, gameTitle)
                    setUpCompanion()
                } else MainThread.post(this, 16)
            }
        }, 16)
    }

    // ---- the companion ----

    private fun setUpCompanion() {
        val mode = CompanionSettings.mode(context)
        if (mode == CompanionMode.OFF || System.getenv("GBADUO_COMPANION") == "off") return
        if (gbaDs && GbaDs.playing()) {
            bottom = newBottomLink()
            bottomPossible = true
            return
        }
        gbaDs = false
        val controller = CompanionController(context, header.title, header.gameCode, crc32)
        val link = if (mode == CompanionMode.ACTIVE || mode == CompanionMode.BLANK_ART) newBottomLink() else null
        bottom = link
        bottomPossible = link != null
        companionLayer = ComposeLayer(1080, 1240, 2.6f) {
            if (mode == CompanionMode.BLANK_ART) BlankCompanion(gameTitle, header.gameCode) else controller.Content()
        }
        if (mode == CompanionMode.BLANK_ART) return
        companion = controller
        val packsDir = File(context.filesDir, "packs")
        val manifest = storage.packId?.let { PackStore(packsDir).byId(it) } ?: return
        // Not handed to the emu thread at all, so neither of its scripts runs. The game's pack choice is kept.
        if (HardcoreMode.blocks(manifest, hardcore)) { controller.showBlocked(manifest.name); return }
        val packDir = File(packsDir, manifest.id)
        if (!controller.showPack(manifest, packDir)) return
        emu.activePackDir = packDir
        val fingerprint = if (manifest.canWriteMemory) PackFingerprint.of(packDir) else ""
        val consent = SessionWriteConsent(
            read = { storage.writeConsent(manifest.id, fingerprint) },
            persist = { storage.setWriteConsent(manifest.id, it, fingerprint) },
        )
        this.consent = consent
        emu.onSafetyFailure = { toast(context.getString(R.string.pack_backup_failed), long = true) }
        applyPermission(writePermissionFor(manifest))
        refreshWritePermission = {
            consent.retryDenial()
            val now = writePermissionFor(manifest)
            if (now != emu.writePermission && !consentOpen && !(emu.preparingWrite && now == WritePermission.ALLOWED)) applyPermission(now)
        }
        emu.onWriteConsentNeeded = { runOnMain { askWriteConsent(manifest) } }
        val pending = AtomicReference<Map<String, Any?>?>(null)
        emu.onSnapshot = { snapshot ->
            if (pending.getAndSet(snapshot) == null) runOnMain { pending.getAndSet(null)?.let { companion?.update(it) } }
        }
        emu.onActionResult = { result -> runOnMain { companion?.applyScriptResult(result) } }
        controller.onUiChange = emu::setUiState
        controller.onScriptCall = { name, args ->
            when {
                WideControl.handles(name) -> setWide(WideControl.next(emu.wideMode, args))
                AmbientControl.handles(name) -> setAmbient(AmbientControl.next(emu.ambientOn, args))
                WritePermissionControl.handles(name) -> reaskWriteConsent(manifest)
                else -> emu.callAction(name, args)
            }
        }
        emu.setUiState(controller.uiState)
        emu.configurePack(manifest)
    }

    /** Not in hardcore mode: RetroAchievements has not approved GBA DS for it. */
    private fun wantsGbaDs(): Boolean =
        GbaDs.on && GbaDs.onFor(storage.settings) && !hardcore && System.getenv("GBADUO_COMPANION") != "off" &&
            CompanionSettings.mode(context) == CompanionMode.ACTIVE &&
            storage.packId?.let { PackStore(File(context.filesDir, "packs")).byId(it) } == null

    /** Without a second screen the companion is shown over the game (paused) on demand. */
    private val companionHasScreen: Boolean get() = bottom?.let { !it.gaveUp } == true

    private fun setWide(mode: WideMode) {
        if (mode != WideMode.OFF && !emu.wideAvailable) { toast(context.getString(R.string.wide_unavailable)); return }
        storage.settings.put(GameSettingsKeys.WIDE, when (mode) {
            WideMode.OFF -> null
            WideMode.WIDE -> GameSettingsKeys.WIDE_ON
            WideMode.EXTRA -> GameSettingsKeys.WIDE_EXTRA
        })
        emu.wideMode = mode
        emu.requestSnapshot()
    }

    private fun setAmbient(on: Boolean) {
        storage.settings.put(GameSettingsKeys.AMBIENT, if (on) GameSettingsKeys.AMBIENT_ON else null)
        emu.ambientOn = on
        gameView.setAmbient(on)
        emu.requestSnapshot()
    }

    /** A remembered or new Yes reaches the emulator as ASK: it turns into ALLOWED there once the state to go back to is on disk. */
    private fun applyPermission(permission: WritePermission) {
        val allowed = permission == WritePermission.ALLOWED
        val access = when (permission) {
            WritePermission.ALLOWED -> EmuThread.WriteAccess.ALLOWED
            WritePermission.ASK -> EmuThread.WriteAccess.ASK
            else -> EmuThread.WriteAccess.NONE
        }
        emu.writePermission = if (allowed) WritePermission.ASK else permission
        emu.answerWriteConsent(access, if (allowed) storage::safetyTarget else null)
    }

    private fun writePermissionFor(manifest: PackManifest): WritePermission = when {
        !manifest.canWriteMemory -> WritePermission.NONE
        hardcore || !CompanionSettings.allowWrites(context) -> WritePermission.OFF
        else -> when (consent?.current()) {
            true -> WritePermission.ALLOWED
            false -> WritePermission.DENIED
            null -> WritePermission.ASK
        }
    }

    private fun reaskWriteConsent(manifest: PackManifest) = runOnMain {
        when (writePermissionFor(manifest)) {
            WritePermission.NONE -> Unit
            WritePermission.OFF -> toast(context.getString(if (hardcore) R.string.pack_permission_hardcore else R.string.pack_permission_off), long = true)
            else -> askWriteConsent(manifest)
        }
    }

    private fun askWriteConsent(manifest: PackManifest) {
        val consent = consent ?: return
        if (closed || consentOpen) return
        consentOpen = true
        emu.awaitingConsent = true
        input.releaseAll()
        fun answer(allowed: Boolean) {
            consentOpen = false
            if (allowed && !hardcore && CompanionSettings.allowWrites(context)) {
                emu.writePermission = WritePermission.ASK
                emu.answerWriteConsent(EmuThread.WriteAccess.ALLOWED, storage::safetyTarget, consent.prepareGrant())
            } else {
                emu.answerWriteConsent(EmuThread.WriteAccess.NONE)
                emu.writePermission = WritePermission.DENIED
                if (!consent.deny()) toast(context.getString(R.string.pack_consent_failed), long = true)
            }
            emu.awaitingConsent = false
        }
        App.overlay.message(
            context.getString(R.string.pack_write_title),
            context.getString(R.string.pack_write_message, manifest.name, gameTitle),
            context.getString(R.string.pack_write_allow) to { answer(true) },
            context.getString(R.string.pack_write_deny) to { answer(false) },
            cancelIndex = null,
        )
    }

    private fun newBottomLink() = BottomLink { type, x, y ->
        if (gbaDs) gbaDsTouch(type, x, y) else companionLayer?.pointer(type, x, y, true)
    }

    private fun gbaDsTouch(type: PointerEventType, x: Float, y: Float) = when (type) {
        PointerEventType.Press -> GbaDs.touch(1, x, y)
        PointerEventType.Move -> GbaDs.touch(2, x, y)
        PointerEventType.Release, PointerEventType.Exit -> GbaDs.touch(0, x, y)
        else -> Unit
    }

    /** The companion's mode puts it on the bottom screen (the in-game menu can then hide and show it). */
    private var bottomPossible = false

    /** In-game menu > Bottom screen: closes the bottom window, or opens it again. Hidden, the companion can be shown over the game. */
    private fun setBottomShown(on: Boolean) {
        if (on == (bottom != null)) return
        if (on) {
            bottom = newBottomLink()
            lastBottomFrame = 0
            gbaDsSeen = -1
            companionLayer?.invalidate()
        } else {
            bottom?.close()
            bottom = null
        }
    }

    private fun toggleCompanion() { if (controllingCompanion) hideCompanion() else showCompanion() }

    /** Hands the controller to the companion, wherever it is; the game waits meanwhile. */
    private fun showCompanion() {
        if (controllingCompanion) return
        val c = companion ?: run { emu.paused = menu != null; return }
        controllingCompanion = true
        focusKeys.reset()
        input.releaseAll()
        emu.paused = true
        val displaced = focusKeys.displaced
        c.pad.enter(displaced)
        companionLayer?.invalidate()
        emu.requestSnapshot()
        toast(if (displaced == null) context.getString(R.string.focus_companion) else context.getString(R.string.focus_companion_remap, KeyNames.name(displaced)))
    }

    private fun hideCompanion() {
        if (!controllingCompanion) return
        controllingCompanion = false
        focusKeys.reset()
        companion?.pad?.leave()
        companionLayer?.invalidate()
        input.releaseAll()
        emu.paused = menu != null
        toast(context.getString(R.string.focus_game))
    }

    /** A key while the companion has the controller: the shortcut that got here goes back, B or Back too when the pack has no use for it. */
    private fun companionKey(key: Input.Key) {
        val code = focusKeys.route(key.code, key.down, key.repeat, ::hideCompanion) ?: return
        val used = companion?.pad?.key(code) == true
        if (!used && (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_ESCAPE)) hideCompanion()
        companionLayer?.invalidate()
    }

    // ---- the quick menu and hotkeys ----

    private var ffSpeed = 2
    private var rewindSpeed = 1
    private var tilt = TiltShiftSettings.default(context)
    private var integerScaling = ScaleSettings.integer(context)

    private fun openMenu(title: String, build: () -> List<MenuItem>) {
        input.releaseAll()
        emu.paused = true
        menuTitle = title
        menu = MenuState(build).also { it.onBack = ::closeMenu }
        ui.invalidate()
    }

    private fun closeMenu() {
        menu = null
        ui.invalidate()
        emu.paused = controllingCompanion
        input.releaseAll()
    }

    private fun openQuickMenu() = openMenu(context.getString(R.string.quick_menu_title)) {
        buildList {
            add(action(context.getString(R.string.resume)) { closeMenu() })
            // The bottom screen: shown or hidden for this game (unless there is no second screen at all).
            if (bottomPossible && bottom?.gaveUp != true) add(toggle("Bottom screen", { bottom != null },
                hint = { if (bottom != null) BottomLink.describe() else if (gbaDs) "Hidden: the game shows its whole picture on its own screen" else "Hidden: the companion can be shown over the game instead" }) { setBottomShown(it) })
            if (gbaDs) addAll(gbaDsMenu())
            if (companion != null) add(action(context.getString(if (companionHasScreen) R.string.focus_companion else R.string.companion_show),
                hint = { if (companionHasScreen) "Use the controller on the bottom screen; the game waits. B goes back" else null }) { menu = null; showCompanion() })
            // Checked when the menu opens: a later copy may have worked.
            saveMirror?.takeIf { it.failed }?.let { mirror ->
                add(action(context.getString(R.string.sync_retry)) { mirror.retryOut(); toast(context.getString(R.string.sync_retrying)); closeMenu() })
            }
            if (!hardcore) {
                add(action(context.getString(R.string.save_state)) { slotMenu(save = true) })
                add(action(context.getString(R.string.load_state)) { slotMenu(save = false) })
                add(choice(context.getString(R.string.ff_speed, ffSpeed).substringBefore(':'), listOf(2, 3, 4), { "${it}x" }, { ffSpeed }) { ffSpeed = it; emu.ffMultiplier = it })
                if (emu.rewindEnabled) add(choice(context.getString(R.string.rewind_speed, rewindSpeed).substringBefore(':'), (1..4).toList(), { "${it}x" }, { rewindSpeed }) {
                    rewindSpeed = it; emu.rewindMultiplier = it
                })
            }
            RetroAchievements.achievements()?.takeIf { it.items.isNotEmpty() }?.let { list ->
                add(action(context.getString(R.string.achievements_menu, list.unlocked, list.items.size)) { achievementsMenu(list) })
            }
            add(choice(context.getString(R.string.shader_title), shaderChoices(), { it.displayName }, { savedShader }) {
                savedShader = it; storage.settings.put(GameSettingsKeys.SHADER, it.id); gameView.setShader(it)
            })
            add(choice(context.getString(R.string.tilt_title), TiltShift.entries, { it.displayName }, { tilt }) {
                tilt = it; TiltShiftSettings.setDefault(context, it); gameView.setTiltShift(it)
            })
            add(toggle("Integer scaling", { integerScaling }) {
                integerScaling = it; ScaleSettings.setInteger(context, it); gameView.setIntegerScaling(it)
            })
            add(choice(context.getString(R.string.aspect_title), AspectRatio.entries, { it.displayName }, { AspectSettings.default(context) }) {
                AspectSettings.setDefault(context, it); gameView.setAspectRatio(it)
            })
            add(choice(context.getString(R.string.color_title), ColorCorrection.entries, { it.displayName }, { ColorSettings.forGame(context, storage.settings) }) {
                storage.settings.put(GameSettingsKeys.COLOR, it.id); gameView.setColorCorrection(it)
            })
            if (emu.wideAvailable) add(choice("Wide view", WideMode.entries, { it.name.lowercase().replaceFirstChar(Char::uppercase) }, { emu.wideMode }) { setWide(it) })
            if (emu.ambientAvailable) add(toggle("Ambient", { emu.ambientOn }) { setAmbient(it) })
            add(action(context.getString(R.string.settings_title), hint = { "Controls, picture, companion and more; the game waits" }) {
                App.push(Settings.main(null))
            })
            add(action("Quit game", hint = { "Back to the library; the game is auto-saved if Auto save is on" }) { quit() })
        }
    }

    /** In-game menu: what GBA DS has for this game. */
    private fun gbaDsMenu(): List<MenuItem> = buildList {
        val info = GbaDs.info()
        val game = storage.settings
        fun has(bit: Int) = info and bit != 0
        if (has(GbaDs.NOW_PAGES)) add(action("Turn the bottom screen's page", hint = { "Also: tap the bottom screen, or press the right stick in" }) { GbaDs.turnPage(); closeMenu() })
        if (has(GbaDs.HAS_STRETCH) && bottomPossible && bottom?.gaveUp != true) {
            add(toggle("Game over both screens", { GbaDs.stretch(game) },
                hint = { "The view goes on from the top screen to the bottom one. Off: the game alone, for when it runs slowly" }) { GbaDs.setStretch(game, it) })
            add(toggle("Same size on both screens", { GbaDs.sameSize }, enabled = { GbaDs.stretch(game) && !aspectStretched },
                hint = { "Makes the top half as small as the bottom one, so the two join" }) { GbaDs.sameSize = it })
        }
        val other = if (has(GbaDs.HAS_STICKS)) "Two sticks" else if (has(GbaDs.HAS_SNES)) "SNES" else if (has(GbaDs.HAS_FOUR)) "Four buttons" else null
        if (other != null) add(choice("Buttons", listOf(GbaDs.LAYOUT_GBA, GbaDs.LAYOUT_OTHER) + (if (has(GbaDs.HAS_AUTO)) listOf(GbaDs.LAYOUT_AUTO) else emptyList()),
            { when (it) { GbaDs.LAYOUT_OTHER -> other; GbaDs.LAYOUT_AUTO -> "Auto"; else -> "GBA" } }, { GbaDs.layout(game) },
            hint = { when (GbaDs.layout(game)) {
                GbaDs.LAYOUT_GBA -> "As on a GBA. $other: " + if (other == "Two sticks") "the left stick walks, the right one turns, R fires" else "the face buttons as in the game's console version"
                GbaDs.LAYOUT_AUTO -> "$other while playing, GBA in menus"
                else -> if (other == "Two sticks") "The left stick walks, the right one turns, R fires" else "The face buttons as in the game's console version"
            } }) { GbaDs.setLayout(game, it) })
        if (has(GbaDs.HAS_SUN)) add(choice("Sunlight", (0..10).toList(), { if (it == 0) "Dark" else if (it == 10) "Full sun" else "$it" }, { GbaDs.sun(game) },
            hint = { "What the cartridge's sun sensor sees" }) { GbaDs.setSun(game, it) })
        if (has(GbaDs.HAS_CPU)) add(toggle("Faster CPU", { GbaDs.fastCpu(game) }, hint = { "This game ran slowly on a real GBA; this makes it smoother" }) { GbaDs.setFastCpu(game, it) })
    }

    private val aspectStretched: Boolean get() = gameView.aspectRatio == AspectRatio.STRETCH

    /** The running game's achievements; still paused, B comes back to the quick menu. */
    private fun achievementsMenu(list: AchievementList) {
        openMenu(context.getString(R.string.achievements_title)) { achievementItems(context, list) }
        menu?.onBack = ::openQuickMenu
    }

    private fun shaderChoices(): List<ShaderChoice> {
        val builtins = ShaderPreset.entries.map { ShaderChoice.Builtin(it) }
        return if (savedShader is ShaderChoice.Library) builtins + savedShader else builtins
    }

    private fun slotMenu(save: Boolean) {
        val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        openMenu(context.getString(if (save) R.string.save_state else R.string.load_state)) {
            buildList {
                for (slot in 1..9) {
                    val label = if (states.slotExists(slot)) context.getString(R.string.slot_n, slot) + " — " + df.format(Date(states.slotModified(slot)))
                    else context.getString(R.string.slot_empty, slot)
                    add(action(label, enabled = { save || states.slotExists(slot) }) { state(states.slotPath(slot), save, slot) })
                }
                states.auto?.let { f -> add(action(context.getString(R.string.state_auto, df.format(Date(f.lastModified())))) { state(f.absolutePath, save, 0) }) }
                if (!save) {
                    states.beforePackWrite?.let { f -> add(action(context.getString(R.string.state_before_pack, df.format(Date(f.lastModified())))) { state(f.absolutePath, false, 0) }) }
                    fun recovery(label: String, f: File?) {
                        if (f != null) add(action(label + " — " + df.format(Date(f.lastModified()))) { state(f.absolutePath, false, 0) })
                    }
                    recovery(context.getString(R.string.state_pack_session), states.sessionPack)
                    for (slot in 1..9) recovery(context.getString(R.string.state_previous_slot, slot), states.backup(slot))
                    recovery(context.getString(R.string.state_previous_auto), states.autoBackup)
                }
            }
        }
        menu?.onBack = ::openQuickMenu
    }

    private fun state(path: String, save: Boolean, slot: Int) {
        if (slot > 0) storage.currentSlot = slot
        emu.requestState(path, save) { ok ->
            val text = when {
                slot == 0 -> context.getString(if (save) (if (ok) R.string.state_save_ok else R.string.state_save_error) else (if (ok) R.string.state_load_ok else R.string.state_load_error))
                save -> context.getString(if (ok) R.string.hotkey_saved else R.string.hotkey_save_failed, slot)
                else -> context.getString(if (ok) R.string.hotkey_loaded else R.string.hotkey_load_failed, slot)
            }
            toast(text)
        }
        closeMenu()
    }

    private fun perform(action: HotkeyAction) {
        when (action) {
            HotkeyAction.QUICK_MENU -> openQuickMenu()
            HotkeyAction.COMPANION -> toggleCompanion()
            HotkeyAction.EXIT -> {
                input.releaseAll()
                emu.paused = true
                App.overlay.message(context.getString(R.string.hotkey_exit_title), context.getString(R.string.hotkey_exit_message),
                    context.getString(R.string.quit) to { quit() },
                    context.getString(R.string.hotkey_keep_playing) to { emu.paused = menu != null || controllingCompanion })
            }
            HotkeyAction.FAST_FORWARD, HotkeyAction.REWIND -> Unit   // held, read by the InputMapper
            HotkeyAction.QUICK_SAVE, HotkeyAction.QUICK_LOAD, HotkeyAction.NEXT_SLOT, HotkeyAction.PREV_SLOT -> {
                if (hardcore) { toast(context.getString(R.string.hardcore_blocked)); return }
                val slot = storage.currentSlot
                when (action) {
                    HotkeyAction.QUICK_SAVE -> emu.requestState(states.slotPath(slot), save = true) { ok ->
                        toast(context.getString(if (ok) R.string.hotkey_saved else R.string.hotkey_save_failed, slot))
                    }
                    HotkeyAction.QUICK_LOAD -> if (!states.slotExists(slot)) toast(context.getString(R.string.hotkey_slot_empty, slot))
                        else emu.requestState(states.slotPath(slot), save = false) { ok ->
                            toast(context.getString(if (ok) R.string.hotkey_loaded else R.string.hotkey_load_failed, slot))
                        }
                    else -> {
                        val next = (slot - 1 + (if (action == HotkeyAction.NEXT_SLOT) 1 else -1) + 9) % 9 + 1
                        storage.currentSlot = next
                        toast(context.getString(if (states.slotExists(next)) R.string.hotkey_slot else R.string.hotkey_slot_none, next))
                    }
                }
            }
        }
    }

    override fun onKey(key: Input.Key): Boolean {
        val m = menu
        if (m != null) {
            if (key.code == KeyEvent.KEYCODE_BACK && key.down && key.repeat == 0) { closeMenu(); return true }
            return m.onKey(key).also { ui.invalidate() }
        }
        if (controllingCompanion) { companionKey(key); return true }
        if (key.repeat > 0) return true
        if (key.code == KeyEvent.KEYCODE_BACK) { if (key.down) openQuickMenu(); return true }
        return when (val result = input.onKey(key.code, key.down, key.repeat)) {
            KeyResult.Ignored -> (gbaDs && key.code == KeyEvent.KEYCODE_BUTTON_THUMBR).also { if (it && key.down) GbaDs.turnPage() }
            KeyResult.Consumed -> true
            is KeyResult.Action -> { if (setUp || result.action == HotkeyAction.QUICK_MENU) perform(result.action); true }
        }
    }

    override fun onPointer(type: PointerEventType, x: Float, y: Float, touch: Boolean) {
        if (menu != null) { ui.pointer(type, x, y, touch); return }
        if (companionOverGame) {
            val l = companionLayer ?: return
            val r = companionRect(App.width, App.height, l)
            l.pointer(type, (x - r[0]) * l.width / r[2], (y - r[1]) * l.height / r[3], touch)
        }
    }

    // ---- drawing ----

    override val needsDraw: Boolean get() = true
    override val continuous: Boolean get() = true

    private fun companionRect(w: Int, h: Int, l: ComposeLayer): FloatArray {
        val scale = minOf(w.toFloat() / l.width, h.toFloat() / l.height)
        val cw = l.width * scale; val ch = l.height * scale
        return floatArrayOf((w - cw) / 2, (h - ch) / 2, cw, ch)
    }

    private var perfAt = 0L
    private val perfMeter = PerfMeter()

    override fun draw(w: Int, h: Int) {
        gameView.drawFrame(w, if (gbaDs) stretchedHeight(w, h) else h, force = true)
        if (perfMode != PerfOverlay.OFF) {
            val now = System.nanoTime()
            if (now - perfAt > 500_000_000L) {
                perfAt = now
                val cpu = ProcessHandle.current().info().totalCpuDuration().map { it.toMillis() }.orElse(0L)
                perfMeter.sample(now, emu.framesRun, cpu, perfMode)?.let { perfText = it }
            }
        }
        val l = companionLayer
        if (companionOverGame && l != null) {
            val s = (minOf(w, h) / 411f).coerceIn(1f, 4f)
            val cw = (h * 0.75f).toInt().coerceAtMost(w)
            l.resize(cw, h, s)
            val r = companionRect(w, h, l)
            l.draw(r[0], r[1], r[2], r[3], w, h)
        }
        if (menu != null || perfText != null) {
            ui.resize(w, h, App.density)
            ui.draw(0f, 0f, w.toFloat(), h.toFloat(), w, h)
        }
        serviceBottom()
    }

    /**
     * The height, from the bottom edge up, that the picture gets of a [w] x [h] screen: all of it, but while GBA DS has the game
     * over both screens only the picture's own, so that it meets the other half; and no more than that half's with [GbaDs.sameSize].
     */
    private fun stretchedHeight(w: Int, h: Int): Int {
        val link = bottom
        if (link == null || GbaDs.info() and GbaDs.NOW_STRETCHED == 0 || aspectStretched) return h
        val (vw, vh) = if (header.platform.id == "gba") 240 to 160 else 160 to 144
        val fit = ScreenFit.viewport(w, h, vw, vh, gameView.aspectRatio, gameView.integerScaling)
        if (!GbaDs.sameSize || link.panelW <= 0) return fit.height
        // The Thor's panels: 6.0" of 1920 x 1080 and 3.92" of 1240 x 1080. Elsewhere pixels are taken to be equally large.
        val thor = maxOf(w, h) == 1920 && minOf(w, h) == 1080 && setOf(link.panelW, link.panelH) == setOf(1240, 1080)
        val bottomWidth = minOf(link.panelW.toFloat(), link.panelH.toFloat() * vw / vh) * if (thor) 367.2f / 419.5f else 1f
        if (bottomWidth >= fit.width) return fit.height
        val height = (bottomWidth * fit.height / fit.width).toInt()
        return if (gameView.integerScaling) (height / vh).coerceAtLeast(1) * vh else height
    }

    /** The bottom screen: its window's state, fingers, and the companion page every 30 ms at most when it changed. */
    private fun serviceBottom() {
        val l = companionLayer
        val link = bottom
        if (gbaDs) { serviceGbaDs(link); return }
        if (l != null && link != null && !link.gaveUp) {
            link.service()
            val now = System.nanoTime()
            if (link.ready && link.panelW > 0 && now - lastBottomFrame > 30_000_000L) {
                val pw = link.panelW.coerceAtMost(BottomLink.MAX_W); val ph = link.panelH.coerceAtMost(BottomLink.MAX_H)
                val density = System.getenv("GBADUO_BOTTOM_DENSITY")?.toFloatOrNull() ?: (minOf(pw, ph) / 411f).coerceIn(1f, 4f)
                val resized = l.width != pw || l.height != ph
                l.resize(pw, ph, density)
                if (l.needsRender || resized) {
                    lastBottomFrame = now
                    if (l.renderInto(link.nextBuffer(pw, ph), force = resized)) link.present(pw, ph)
                }
            }
        }
    }

    /** GBA DS's second screen, whenever its picture changed. */
    private fun serviceGbaDs(link: BottomLink?) {
        if (!setUp) return
        val info = GbaDs.info()
        val motion = info and (GbaDs.HAS_DIAL or GbaDs.HAS_TILT) != 0
        if (motion) Input.setMotion(true)
        GbaDs.pad(Input.places, Input.leftX, Input.leftY, Input.rightX, Input.rightY, if (motion) Input.turning else Float.NaN, if (motion) Input.lean else Float.NaN)
        // (WarioWare: Twisted! runs its motor all through; GBA DS leaves it off, as it is more than a handheld's is made for)
        Input.rumble(if (emu.paused || emu.away || !GbaDs.rumbleOn || info and GbaDs.HAS_DIAL != 0) 0f else GbaDs.rumble() / 65535f * 0.5f)
        GbaDs.setSecond(link != null && !link.gaveUp)
        if (link == null || link.gaveUp) return
        link.service()
        if (!link.ready || link.panelW <= 0) return
        val now = System.nanoTime()
        if (now - lastBottomFrame < 15_000_000L) return
        val pw = link.panelW.coerceAtMost(BottomLink.MAX_W); val ph = link.panelH.coerceAtMost(BottomLink.MAX_H)
        val picture = GbaDs.second(link.nextBuffer(pw, ph), pw, ph, gbaDsSeen)
        if (picture == gbaDsSeen) return
        gbaDsSeen = picture
        lastBottomFrame = now
        link.present(pw, ph)
    }

    @Composable
    private fun InGameUi() {
        Box(Modifier.fillMaxSize()) {
            perfText?.let { Txt(it, Theme.body(13.sp, Color(0xFFB8FF9C)), Modifier.align(Alignment.TopStart).background(Color(0x80000000)).padding(6.dp)) }
            menu?.let { m ->
                Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                    Column(Modifier.width(460.dp).background(Theme.panel, RoundedCornerShape(14.dp)).border(2.dp, Theme.accent, RoundedCornerShape(14.dp)).padding(18.dp)) {
                        Txt(menuTitle, Theme.title(16.sp, Theme.gold))
                        Txt(gameTitle, Theme.body(11.sp, Theme.faint), maxLines = 1)
                        Spacer(Modifier.height(10.dp))
                        MenuList(m, Modifier.heightIn(max = 400.dp), rowHeight = 34.dp)
                        Spacer(Modifier.height(8.dp))
                        Hints("A" to context.getString(R.string.hint_select), "◂ ▸" to context.getString(R.string.hint_change), "B" to context.getString(R.string.resume), modifier = Modifier.background(Theme.panel))
                    }
                }
            }
        }
    }

    // ---- life cycle ----

    override fun onResume() {
        resumedAt = SystemClock.elapsedRealtime()
        emu.away = false
        refreshWritePermission?.invoke()
    }

    override fun onPause() {
        if (resumedAt != 0L) { GameMarksStore.addPlaytime(context, SystemClock.elapsedRealtime() - resumedAt); resumedAt = 0 }
        emu.away = true   // stops at once, without waiting for the hardcore pause gate
        emu.requestAutoSave()
        saveMirror?.requestOut()
    }

    fun quit() {
        if (closed) return
        App.pop(this)
    }

    override fun onClose() {
        closed = true
        stopHardcoreObserver?.invoke()
        RetroAchievements.removeGameListener(achievements)
        emu.shutdown()
        emu.join(10_000)   // it closes the core and the speaker itself, and queues the last copy to the save folder
        if (gbaDs) { Input.rumble(0f); Input.setMotion(false) }
        if (gbaDs && !emu.isAlive) GbaDs.disarm()
        if (saveMirror != null) closing += storage
        gameView.onDetachedFromWindow()
        gameView.surfaceDestroyed()
        bottom?.close()
        companionLayer?.close()
        ui.close()
        onExit()
    }

    companion object {
        /** Reads the ROM (unpacking a zip or 7z) and starts the game; null (and a note) when it can't be read. */
        fun open(file: File, onExit: () -> Unit = {}): PlayerScreen? {
            val rom = runCatching { file.inputStream().use { RomArchive.readRom(file.name, it) } }
                .onFailure { Log.e("Player", "could not read $file", it) }.getOrNull()
            if (rom == null) { toast(App.context.getString(R.string.load_failed, file.name), long = true); return null }
            val bytes = rom.bytes
            val header = RomHeader.parse(rom.fileName, bytes.copyOf(minOf(bytes.size, RomHeader.SIZE)))
            val crc32 = RomIndex.crc32Of(bytes)
            val context = App.context
            val storage = GameStorage.forGame(context.filesDir, header.platform, header.title, header.gameCode, crc32)
            val mirror = try {
                SaveMirror.awaitIdle(storage)   // the same game, closed a moment ago, may still be copying its saves out
                LegacyMigration.migrate(context.filesDir, file.name, crc32, storage)
                storage.ensureDirs()
                SaveMirror.forGame(context, storage, file.name)?.also {
                    it.onUnavailable = { toast(context.getString(R.string.save_folder_unavailable), long = true) }
                    it.onPartialFailure = { count -> toast(context.getString(R.string.sync_partial, count), long = true) }
                    it.onRecovered = { toast(context.getString(R.string.sync_recovered), long = true) }
                    it.syncIn()
                }
            } catch (e: SaveSyncBusy) {
                Log.w("Player", "save folder busy", e)
                toast(context.getString(R.string.save_sync_busy), long = true)
                return null
            }
            return PlayerScreen(file.name, RomEntry.documentKey(Uri.fromFile(file)), bytes, header, crc32, storage, mirror, onExit)
        }

        /** Games closed since the app started whose saves are mirrored to a folder. */
        private val closing = LinkedHashSet<GameStorage>()

        /** Before the process ends: the last copies to the save folder run in the background and would be cut off. */
        fun awaitSaves() {
            for (s in closing) runCatching { SaveMirror.awaitIdle(s) }.onFailure { Log.w("Player", "leaving before the save folder was up to date", it) }
        }
    }
}

@Composable
private fun BlankCompanion(title: String, code: String) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Txt(title, Theme.title(18.sp, Color(0xFF3A3550)))
            Txt(code, Theme.body(12.sp, Color(0xFF2A2640)))
        }
    }
}
