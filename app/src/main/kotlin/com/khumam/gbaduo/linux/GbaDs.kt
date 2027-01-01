package com.khumam.gbaduo.linux

import android.content.Context
import android.util.Log
import com.khumam.gbaduo.emu.NativeCore
import com.khumam.gbaduo.storage.GameSettings
import java.io.File
import java.nio.ByteBuffer

/**
 * GBA DS (github.com/kyannon/gba-ds, GPL-3.0) for games without a companion pack: its engine, libgbads.so, runs the game in place
 * of GBADuo's own and draws the game's map, status page or moved HUD for the bottom screen. See native/gbads/bridge.c.
 */
object GbaDs {
    private const val PREFS = "gbads"
    private const val KEY_ON = "on"
    /** Per game, in its settings file: "off", or absent. */
    private const val KEY_GAME = "gbads"

    /** NativeCore's library holds this object's functions too: naming it here loads it. */
    private val library = NativeCore

    /** libgbads.so is in this build and opens. */
    val present: Boolean by lazy { library.run { runCatching { available() }.getOrDefault(false) } }

    /** In Settings: games without a pack get GBA DS's second screen. */
    var on: Boolean
        get() = App.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, true)
        set(v) { App.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, v).apply() }

    private fun flag(key: String, default: Boolean) = App.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(key, default)
    private fun setFlag(key: String, v: Boolean) = App.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(key, v).apply()

    /** In Settings, for all games: pages that turn by themselves, the cartridge's motor in the controller, a Game Boy Player. */
    var pagesTurn: Boolean
        get() = flag("pages", true)
        set(v) { setFlag("pages", v); set(SET_PAGES, if (v) 1 else 0) }
    var rumbleOn: Boolean
        get() = flag("rumble", true)
        set(v) = setFlag("rumble", v)
    var gameBoyPlayer: Boolean
        get() = flag("gbp", false)
        set(v) { setFlag("gbp", v); set(SET_GBP, if (v) 1 else 0) }
    /** A game over both screens: the halves equally large to the eye, rather than each as large as its screen allows. */
    var sameSize: Boolean
        get() = flag("same_size", false)
        set(v) = setFlag("same_size", v)

    /** Per game, in the in-game menu. */
    fun stretch(game: GameSettings): Boolean = game.getString("gbads_stretch") != "off"
    fun setStretch(game: GameSettings, v: Boolean) { game.put("gbads_stretch", if (v) null else "off"); set(SET_STRETCH, if (v) 1 else 0) }
    fun fastCpu(game: GameSettings): Boolean = game.getString("gbads_cpu") == "on"
    fun setFastCpu(game: GameSettings, v: Boolean) { game.put("gbads_cpu", if (v) "on" else null); set(SET_CPU, if (v) 1 else 0) }
    fun layout(game: GameSettings): Int = when (game.getString("gbads_buttons")) { "other" -> LAYOUT_OTHER; "auto" -> LAYOUT_AUTO; else -> LAYOUT_GBA }
    fun setLayout(game: GameSettings, v: Int) { game.put("gbads_buttons", when (v) { LAYOUT_OTHER -> "other"; LAYOUT_AUTO -> "auto"; else -> null }); set(SET_LAYOUT, v) }
    fun sun(game: GameSettings): Int = game.getString("gbads_sun")?.toIntOrNull()?.coerceIn(0, 10) ?: 6
    fun setSun(game: GameSettings, v: Int) { game.put("gbads_sun", v.toString()); setSun(v) }

    /** [game]'s settings and the ones for all games, before it loads. */
    private fun apply(game: GameSettings) {
        set(SET_STRETCH, if (stretch(game)) 1 else 0); set(SET_CPU, if (fastCpu(game)) 1 else 0); set(SET_LAYOUT, layout(game)); setSun(sun(game))
        set(SET_PAGES, if (pagesTurn) 1 else 0); set(SET_GBP, if (gameBoyPlayer) 1 else 0)
    }

    fun onFor(game: GameSettings): Boolean = game.getString(KEY_GAME) != "off"
    fun setFor(game: GameSettings, on: Boolean) = game.put(KEY_GAME, if (on) null else "off")

    /**
     * Before the game's EmuThread starts: has GBA DS run it, if it has a second screen for it. It reopens the ROM for its hidden
     * copies while the game runs, so it gets a file of exactly the bytes GBADuo loaded (the library's may be a zip, or have a
     * patch beside it that GBA DS would apply by itself).
     */
    fun arm(rom: ByteArray, extension: String, crc32: Long, game: GameSettings): Boolean {
        if (!present || !supported(rom, crc32)) return false
        return runCatching {
            apply(game)
            val dir = File(App.context.cacheDir, "gbads").apply { deleteRecursively(); mkdirs() }
            val file = File(dir, "game.$extension").apply { writeBytes(rom) }
            arm(file.path, File(App.context.filesDir, "gbads").apply { mkdirs() }.path)
            true
        }.onFailure { Log.w("GbaDs", "the game runs without GBA DS", it) }.getOrDefault(false)
    }

    /** After the game closed. */
    fun disarm() {
        arm(null, null)
        File(App.context.cacheDir, "gbads").deleteRecursively()
    }

    private external fun available(): Boolean
    private external fun supported(rom: ByteArray, crc32: Long): Boolean
    private external fun arm(rom: String?, dir: String?)

    /** GBA DS runs the loaded game. */
    external fun playing(): Boolean

    /** Whether there is a screen for the second picture; without one nothing is moved off the game's. */
    external fun setSecond(on: Boolean)

    // native/gbads/pad.h
    private const val SET_STRETCH = 0
    private const val SET_PAGES = 1
    private const val SET_CPU = 2
    private const val SET_LAYOUT = 3
    private const val SET_GBP = 4
    const val LAYOUT_GBA = 0
    const val LAYOUT_OTHER = 1
    const val LAYOUT_AUTO = 2
    const val HAS_STRETCH = 1
    const val HAS_CPU = 2
    const val HAS_SUN = 4
    const val HAS_FOUR = 8
    const val HAS_SNES = 16
    const val HAS_STICKS = 32
    const val HAS_AUTO = 64
    const val HAS_DIAL = 128
    const val HAS_TILT = 256
    const val NOW_STRETCHED = 1 shl 16
    const val NOW_PAGES = 1 shl 17
    const val PAD_BOTTOM = 1
    const val PAD_RIGHT = 2
    const val PAD_LEFT = 4
    const val PAD_TOP = 8
    const val PAD_L1 = 16
    const val PAD_R1 = 32
    const val PAD_UP = 64
    const val PAD_DOWN = 128
    const val PAD_DLEFT = 256
    const val PAD_DRIGHT = 512

    private external fun set(what: Int, value: Int)
    private external fun setSun(level: Int)

    /** What the running game has (HAS_*), and what it shows right now (NOW_*). */
    external fun info(): Int

    /** The cartridge's motor, 0 to 65535. */
    external fun rumble(): Int

    /** The controller beside the GBA's buttons, each frame: [buttons] PAD_*, the sticks, and the motion sensors (NaN: none). */
    external fun pad(buttons: Int, lx: Float, ly: Float, rx: Float, ry: Float, gyro: Float, lean: Float)

    /** A finger on the picture [second] drew last: [type] 1 down, 2 moved, 0 up. */
    external fun touch(type: Int, x: Float, y: Float)

    /** The bottom screen's next page, if the game has more than one there now. */
    external fun turnPage()

    /** Draws the second screen into [out], [w] x [h] RGBA, unless it still is picture number [seen]; returns the picture's number. */
    external fun second(out: ByteBuffer, w: Int, h: Int, seen: Long): Long
}
