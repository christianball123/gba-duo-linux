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

    fun onFor(game: GameSettings): Boolean = game.getString(KEY_GAME) != "off"
    fun setFor(game: GameSettings, on: Boolean) = game.put(KEY_GAME, if (on) null else "off")

    /**
     * Before the game's EmuThread starts: has GBA DS run it, if it has a second screen for it. It reopens the ROM for its hidden
     * copies while the game runs, so it gets a file of exactly the bytes GBADuo loaded (the library's may be a zip, or have a
     * patch beside it that GBA DS would apply by itself).
     */
    fun arm(rom: ByteArray, extension: String, crc32: Long): Boolean {
        if (!present || !supported(rom, crc32)) return false
        return runCatching {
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

    /** Draws the second screen into [out], [w] x [h] RGBA, unless it still is picture number [seen]; returns the picture's number. */
    external fun second(out: ByteBuffer, w: Int, h: Int, seen: Long): Long
}
