package com.khumam.gbaduo.linux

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
import com.khumam.gbaduo.controls.ControlPrefs
import com.khumam.gbaduo.controls.HotkeyAction
import com.khumam.gbaduo.emu.*
import com.khumam.gbaduo.library.*
import com.khumam.gbaduo.player.AutoState
import com.khumam.gbaduo.player.SaveStates
import com.khumam.gbaduo.storage.GameSettingsKeys
import com.khumam.gbaduo.storage.GameStorage
import com.khumam.gbaduo.storage.LegacyMigration
import com.khumam.gbaduo.storage.SaveMirror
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
    romBytes: ByteArray,
    private val header: RomHeader,
    private val crc32: Long,
    private val onExit: () -> Unit,
) : Screen {
    private val context = App.context
    private val hardcore = HardcoreMode.enabled(context)
    private val storage = GameStorage.forGame(context.filesDir, header.platform, header.title, header.gameCode, crc32)
    private val gameTitle = GameTitle.display(romFileName, header.title)
    private val gameView = GameView(context)
    private val controls = ControlPrefs.load(context)
    private val input = InputMapper(controls)
    private val audioOut = AudioOut()
    private val emu: EmuThread
    private val states: SaveStates
    private var saveMirror: SaveMirror? = null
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
    private var companionOverGame by mutableStateOf(false)
    private var lastBottomFrame = 0L
    private var refreshWritePermission: (() -> Unit)? = null
    private var consentOpen = false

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
        storage.ensureDirs()
        LegacyMigration.migrate(context.filesDir, romFileName, crc32, storage)
        GameMarksStore.recordPlayed(context, romFileName)
        GameMarksStore.setLastTitle(context, gameTitle)
        savedShader = ShaderSettings.forGame(context, storage.settings)
        saveMirror = SaveMirror.forGame(context, storage, romFileName)?.also { mirror ->
            mirror.onUnavailable = { toast(context.getString(R.string.save_folder_unavailable), long = true) }
            mirror.syncIn()
        }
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
        emu = EmuThread(romBytes, storage.saveFile.absolutePath, gameView, audioOut, input, cheatAccess.generation)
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
            emu.onStopped = { mirror.finish() }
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
                    toast(context.getString(R.string.load_failed, romFileName), long = true)
                    quit(); return
                }
                if (emu.loaded) { setUp = true; setUpCompanion() } else MainThread.post(this, 16)
            }
        }, 16)
    }

    // ---- the companion ----

    private fun setUpCompanion() {
        val mode = CompanionSettings.mode(context)
        if (mode == CompanionMode.OFF || System.getenv("GBADUO_COMPANION") == "off") return
        val controller = CompanionController(context, header.title, header.gameCode, crc32)
        companion = controller
        val link = if (mode == CompanionMode.ACTIVE || mode == CompanionMode.BLANK_ART) newBottomLink() else null
        bottom = link
        bottomPossible = link != null
        companionLayer = ComposeLayer(1080, 1240, 2.6f) {
            if (mode == CompanionMode.BLANK_ART) BlankCompanion(gameTitle, header.gameCode) else controller.Content()
        }
        if (mode == CompanionMode.BLANK_ART) return
        val packsDir = File(context.filesDir, "packs")
        val manifest = storage.packId?.let { PackStore(packsDir).byId(it) } ?: return
        // Not handed to the emu thread at all, so neither of its scripts runs. The game's pack choice is kept.
        if (HardcoreMode.blocks(manifest, hardcore)) { controller.showBlocked(manifest.name); return }
        val packDir = File(packsDir, manifest.id)
        if (!controller.showPack(manifest, packDir)) return
        emu.activePackDir = packDir
        val fingerprint = if (manifest.canWriteMemory) PackFingerprint.of(packDir) else ""
        emu.writeAccess = writeAccessFor(manifest, fingerprint)
        emu.writePermission = writePermissionFor(manifest, fingerprint)
        refreshWritePermission = {
            val now = writePermissionFor(manifest, fingerprint)
            if (now != emu.writePermission && !consentOpen) {
                emu.writeAccess = writeAccessFor(manifest, fingerprint)
                emu.writePermission = now
                emu.requestSnapshot()
            }
        }
        emu.onWriteConsentNeeded = { runOnMain { askWriteConsent(manifest, fingerprint) } }
        emu.activePack = manifest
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
                WritePermissionControl.handles(name) -> reaskWriteConsent(manifest, fingerprint)
                else -> emu.callAction(name, args)
            }
        }
        emu.setUiState(controller.uiState)
    }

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

    private fun writeAccessFor(manifest: PackManifest, fingerprint: String): EmuThread.WriteAccess = when {
        hardcore || !manifest.canWriteMemory || !CompanionSettings.allowWrites(context) -> EmuThread.WriteAccess.NONE
        else -> when (storage.writeConsent(manifest.id, fingerprint)) {
            true -> EmuThread.WriteAccess.ALLOWED
            false -> EmuThread.WriteAccess.NONE
            null -> EmuThread.WriteAccess.ASK
        }
    }

    private fun writePermissionFor(manifest: PackManifest, fingerprint: String): WritePermission = when {
        !manifest.canWriteMemory -> WritePermission.NONE
        hardcore || !CompanionSettings.allowWrites(context) -> WritePermission.OFF
        else -> when (storage.writeConsent(manifest.id, fingerprint)) {
            true -> WritePermission.ALLOWED
            false -> WritePermission.DENIED
            null -> WritePermission.ASK
        }
    }

    private fun reaskWriteConsent(manifest: PackManifest, fingerprint: String) = runOnMain {
        when (writePermissionFor(manifest, fingerprint)) {
            WritePermission.NONE -> Unit
            WritePermission.OFF -> toast(context.getString(if (hardcore) R.string.pack_permission_hardcore else R.string.pack_permission_off), long = true)
            else -> askWriteConsent(manifest, fingerprint, reask = true)
        }
    }

    private fun askWriteConsent(manifest: PackManifest, fingerprint: String, reask: Boolean = false) {
        if (closed || consentOpen) return
        consentOpen = true
        val wasPaused = emu.paused
        emu.paused = true
        input.releaseAll()
        fun answer(allowed: Boolean) {
            consentOpen = false
            storage.setWriteConsent(manifest.id, allowed, fingerprint)
            emu.writePermission = if (allowed) WritePermission.ALLOWED else WritePermission.DENIED
            emu.requestSnapshot()
            emu.answerWriteConsent(
                if (allowed) EmuThread.WriteAccess.ALLOWED else EmuThread.WriteAccess.NONE,
                safetyState = storage.beforePackWriteState.takeIf { allowed && !(reask && it.exists()) }?.absolutePath,
            )
            emu.paused = wasPaused
        }
        App.overlay.message(
            context.getString(R.string.pack_write_title),
            context.getString(R.string.pack_write_message, manifest.name, gameTitle),
            context.getString(R.string.pack_write_allow) to { answer(true) },
            context.getString(R.string.pack_write_deny) to { answer(false) },
            cancelIndex = null,
        )
    }

    private fun newBottomLink() = BottomLink { type, x, y -> companionLayer?.pointer(type, x, y, true) }

    /** The companion's mode puts it on the bottom screen (the in-game menu can then hide and show it). */
    private var bottomPossible = false

    /** In-game menu > Bottom screen: closes the bottom window, or opens it again. Hidden, the companion can be shown over the game. */
    private fun setBottomShown(on: Boolean) {
        if (on == (bottom != null)) return
        if (on) {
            bottom = newBottomLink()
            lastBottomFrame = 0
            companionLayer?.invalidate()
        } else {
            bottom?.close()
            bottom = null
        }
    }

    private fun toggleCompanion() {
        if (companion == null || companionHasScreen) return
        if (companionOverGame) hideCompanion() else showCompanion()
    }

    private fun showCompanion() {
        input.releaseAll()
        emu.paused = true
        companionOverGame = true
        emu.requestSnapshot()
    }

    private fun hideCompanion() {
        companionOverGame = false
        input.releaseAll()
        emu.paused = menu != null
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
        emu.paused = companionOverGame
        input.releaseAll()
    }

    private fun openQuickMenu() = openMenu(context.getString(R.string.quick_menu_title)) {
        buildList {
            add(action(context.getString(R.string.resume)) { closeMenu() })
            // The bottom screen: shown or hidden for this game (unless there is no second screen at all).
            if (bottomPossible && bottom?.gaveUp != true) add(toggle("Bottom screen", { bottom != null },
                hint = { if (bottom != null) BottomLink.describe() else "Hidden: the companion can be shown over the game instead" }) { setBottomShown(it) })
            if (companion != null && !companionHasScreen) add(action(context.getString(R.string.companion_show)) { menu = null; showCompanion() })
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
                if (!save) states.beforePackWrite?.let { f -> add(action(context.getString(R.string.state_before_pack, df.format(Date(f.lastModified())))) { state(f.absolutePath, false, 0) }) }
            }
        }
        menu?.onBack = ::openQuickMenu
    }

    private fun state(path: String, save: Boolean, slot: Int) {
        if (slot > 0) storage.currentSlot = slot
        emu.requestState(path, save) { ok ->
            val text = when {
                slot == 0 -> if (ok) (if (save) "State saved" else "State loaded") else "That didn't work"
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
                    context.getString(R.string.hotkey_keep_playing) to { emu.paused = menu != null || companionOverGame })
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
        if (key.repeat > 0) return true
        if (companionOverGame) {
            if (key.code == KeyEvent.KEYCODE_BACK || key.code == KeyEvent.KEYCODE_BUTTON_B) { if (key.down) hideCompanion(); return true }
            val r = input.onKey(key.code, key.down)
            if (r is KeyResult.Action && r.action == HotkeyAction.COMPANION) hideCompanion()
            return true
        }
        if (key.code == KeyEvent.KEYCODE_BACK) { if (key.down) openQuickMenu(); return true }
        return when (val result = input.onKey(key.code, key.down, key.repeat)) {
            KeyResult.Ignored -> false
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
        gameView.drawFrame(w, h, force = true)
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

    /** The bottom screen: its window's state, fingers, and the companion page every 30 ms at most when it changed. */
    private fun serviceBottom() {
        val l = companionLayer
        val link = bottom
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
        emu.paused = menu != null || companionOverGame
        emu.away = false
        refreshWritePermission?.invoke()
    }

    override fun onPause() {
        if (resumedAt != 0L) { GameMarksStore.addPlaytime(context, SystemClock.elapsedRealtime() - resumedAt); resumedAt = 0 }
        emu.paused = true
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
        emu.join(3000)
        audioOut.release()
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
            return PlayerScreen(file.name, bytes, header, RomIndex.crc32Of(bytes), onExit)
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
