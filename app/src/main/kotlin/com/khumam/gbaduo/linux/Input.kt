package com.khumam.gbaduo.linux

import android.view.KeyEvent
import org.lwjgl.sdl.SDLEvents.*
import org.lwjgl.sdl.SDLGamepad.*
import org.lwjgl.sdl.SDLKeycode.*
import org.lwjgl.sdl.SDL_Event

/**
 * The controller and keyboard, as Android key codes (what upstream's ControlScheme and InputMapper work with). The Thor's
 * face buttons go by their printed labels (A is A whatever its position), the triggers become L2/R2 and the left stick the
 * d-pad. The Guide button, Esc and holding Select + Start are BACK: the quick menu, which nothing can unbind.
 */
object Input {
    /** One press or release; [repeat] counts auto-repeats of a held d-pad or stick direction (menus only). */
    data class Key(val code: Int, val down: Boolean, val repeat: Int = 0)

    private val pads = HashMap<Int, Long>()
    private val held = HashMap<Int, Int>()          // key code -> how many sources hold it
    private var stickX = 0
    private var stickY = 0
    private var l2 = false
    private var r2 = false
    private var selectStartSince = 0L
    private var comboFired = false

    // Menu auto-repeat of directions.
    private var repeatCode = 0
    private var repeatNext = 0L
    private var repeatCount = 0

    val gamepadName: String? get() = pads.values.firstOrNull()?.let { SDL_GetGamepadName(it) }

    fun isHeld(code: Int) = (held[code] ?: 0) > 0

    private fun press(code: Int, down: Boolean, out: MutableList<Key>) {
        val n = held[code] ?: 0
        if (down) {
            held[code] = n + 1
            if (n == 0) {
                out += Key(code, true)
                if (code in DIRECTIONS) { repeatCode = code; repeatCount = 0; repeatNext = System.nanoTime() + 380_000_000L }
            }
        } else if (n > 0) {
            held[code] = n - 1
            if (n == 1) {
                held.remove(code)
                out += Key(code, false)
                if (code == repeatCode) repeatCode = 0
            }
        }
    }

    /** Keys from one SDL event. */
    fun handle(e: SDL_Event, out: MutableList<Key>) {
        when (e.type()) {
            SDL_EVENT_GAMEPAD_ADDED -> {
                val id = e.gdevice().which()
                if (id !in pads) SDL_OpenGamepad(id).takeIf { it != 0L }?.let { pads[id] = it; android.util.Log.i("Input", "controller: ${SDL_GetGamepadName(it)}") }
            }
            SDL_EVENT_GAMEPAD_REMOVED -> {
                pads.remove(e.gdevice().which())?.let { SDL_CloseGamepad(it) }
                releaseAll(out)
            }
            SDL_EVENT_GAMEPAD_BUTTON_DOWN, SDL_EVENT_GAMEPAD_BUTTON_UP -> {
                val b = e.gbutton()
                val pad = pads[b.which()] ?: return
                val code = buttonCode(pad, b.button().toInt()) ?: return
                press(code, b.down(), out)
                checkCombo(out)
            }
            SDL_EVENT_GAMEPAD_AXIS_MOTION -> {
                val a = e.gaxis()
                val v = a.value().toInt()
                when (a.axis().toInt()) {
                    SDL_GAMEPAD_AXIS_LEFT_TRIGGER -> { val on = if (l2) v > 8000 else v > 16000; if (on != l2) { l2 = on; press(KeyEvent.KEYCODE_BUTTON_L2, on, out) } }
                    SDL_GAMEPAD_AXIS_RIGHT_TRIGGER -> { val on = if (r2) v > 8000 else v > 16000; if (on != r2) { r2 = on; press(KeyEvent.KEYCODE_BUTTON_R2, on, out) } }
                    SDL_GAMEPAD_AXIS_LEFTX -> stickX = stick(stickX, v, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, out)
                    SDL_GAMEPAD_AXIS_LEFTY -> stickY = stick(stickY, v, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, out)
                }
            }
            SDL_EVENT_KEY_DOWN, SDL_EVENT_KEY_UP -> {
                val k = e.key()
                if (k.repeat()) return
                val code = keyboardCode(k.key()) ?: return
                press(code, k.down(), out)
            }
        }
    }

    private fun stick(state: Int, v: Int, neg: Int, pos: Int, out: MutableList<Key>): Int {
        val next = when {
            v < -20000 || (state < 0 && v < -12000) -> -1
            v > 20000 || (state > 0 && v > 12000) -> 1
            else -> 0
        }
        if (next != state) {
            if (state < 0) press(neg, false, out)
            if (state > 0) press(pos, false, out)
            if (next < 0) press(neg, true, out)
            if (next > 0) press(pos, true, out)
        }
        return next
    }

    /** Called every loop: held Select + Start for a moment is BACK, and directions repeat for menus. */
    fun tick(out: MutableList<Key>) {
        checkCombo(out)
        val now = System.nanoTime()
        if (repeatCode != 0 && isHeld(repeatCode) && now >= repeatNext) {
            repeatCount++
            out += Key(repeatCode, true, repeatCount)
            repeatNext = now + 110_000_000L
        }
    }

    private fun checkCombo(out: MutableList<Key>) {
        val both = isHeld(KeyEvent.KEYCODE_BUTTON_SELECT) && isHeld(KeyEvent.KEYCODE_BUTTON_START)
        val now = System.nanoTime()
        if (!both) { selectStartSince = 0; comboFired = false; return }
        if (selectStartSince == 0L) selectStartSince = now
        if (!comboFired && now - selectStartSince > 600_000_000L) {
            comboFired = true
            out += Key(KeyEvent.KEYCODE_BACK, true)
            out += Key(KeyEvent.KEYCODE_BACK, false)
        }
    }

    fun releaseAll(out: MutableList<Key>) {
        for (code in held.keys.toList()) { held[code] = 1; press(code, false, out) }
        held.clear(); stickX = 0; stickY = 0; l2 = false; r2 = false; repeatCode = 0
    }

    private fun buttonCode(pad: Long, button: Int): Int? = when (button) {
        SDL_GAMEPAD_BUTTON_SOUTH, SDL_GAMEPAD_BUTTON_EAST, SDL_GAMEPAD_BUTTON_WEST, SDL_GAMEPAD_BUTTON_NORTH ->
            when (SDL_GetGamepadButtonLabel(pad, button)) {
                SDL_GAMEPAD_BUTTON_LABEL_A, SDL_GAMEPAD_BUTTON_LABEL_CROSS -> KeyEvent.KEYCODE_BUTTON_A
                SDL_GAMEPAD_BUTTON_LABEL_B, SDL_GAMEPAD_BUTTON_LABEL_CIRCLE -> KeyEvent.KEYCODE_BUTTON_B
                SDL_GAMEPAD_BUTTON_LABEL_X, SDL_GAMEPAD_BUTTON_LABEL_SQUARE -> KeyEvent.KEYCODE_BUTTON_X
                SDL_GAMEPAD_BUTTON_LABEL_Y, SDL_GAMEPAD_BUTTON_LABEL_TRIANGLE -> KeyEvent.KEYCODE_BUTTON_Y
                else -> when (button) {
                    SDL_GAMEPAD_BUTTON_SOUTH -> KeyEvent.KEYCODE_BUTTON_A
                    SDL_GAMEPAD_BUTTON_EAST -> KeyEvent.KEYCODE_BUTTON_B
                    SDL_GAMEPAD_BUTTON_WEST -> KeyEvent.KEYCODE_BUTTON_X
                    else -> KeyEvent.KEYCODE_BUTTON_Y
                }
            }.let { if (swapFaceButtons) swapAB(it) else it }
        SDL_GAMEPAD_BUTTON_LEFT_SHOULDER -> KeyEvent.KEYCODE_BUTTON_L1
        SDL_GAMEPAD_BUTTON_RIGHT_SHOULDER -> KeyEvent.KEYCODE_BUTTON_R1
        SDL_GAMEPAD_BUTTON_LEFT_STICK -> KeyEvent.KEYCODE_BUTTON_THUMBL
        SDL_GAMEPAD_BUTTON_RIGHT_STICK -> KeyEvent.KEYCODE_BUTTON_THUMBR
        SDL_GAMEPAD_BUTTON_START -> KeyEvent.KEYCODE_BUTTON_START
        SDL_GAMEPAD_BUTTON_BACK -> KeyEvent.KEYCODE_BUTTON_SELECT
        SDL_GAMEPAD_BUTTON_GUIDE -> KeyEvent.KEYCODE_BACK
        SDL_GAMEPAD_BUTTON_DPAD_UP -> KeyEvent.KEYCODE_DPAD_UP
        SDL_GAMEPAD_BUTTON_DPAD_DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
        SDL_GAMEPAD_BUTTON_DPAD_LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
        SDL_GAMEPAD_BUTTON_DPAD_RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
        SDL_GAMEPAD_BUTTON_MISC1 -> KeyEvent.KEYCODE_BUTTON_MODE
        else -> null
    }

    /** Settings > Swap A/B: for pads whose printed labels are the other way round from what the player wants. */
    var swapFaceButtons: Boolean
        get() = System.getenv("GBADUO_SWAP_AB") == "1" || App.context.getSharedPreferences("controls_linux", 0).getBoolean("swap_ab", false)
        set(v) { App.context.getSharedPreferences("controls_linux", 0).edit().putBoolean("swap_ab", v).apply() }

    private fun swapAB(code: Int) = when (code) {
        KeyEvent.KEYCODE_BUTTON_A -> KeyEvent.KEYCODE_BUTTON_B
        KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BUTTON_A
        KeyEvent.KEYCODE_BUTTON_X -> KeyEvent.KEYCODE_BUTTON_Y
        KeyEvent.KEYCODE_BUTTON_Y -> KeyEvent.KEYCODE_BUTTON_X
        else -> code
    }

    /** Keyboard: arrows, X/Z = A/B, S/A = X/Y, Q/W = L/R, 1/3 = L2/R2, Enter = Start, Right Shift/Backspace = Select, Esc/F1 = menu. */
    private fun keyboardCode(key: Int): Int? = when (key) {
        SDLK_UP -> KeyEvent.KEYCODE_DPAD_UP
        SDLK_DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
        SDLK_LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
        SDLK_RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
        SDLK_X -> KeyEvent.KEYCODE_BUTTON_A
        SDLK_Z -> KeyEvent.KEYCODE_BUTTON_B
        SDLK_S -> KeyEvent.KEYCODE_BUTTON_X
        SDLK_A -> KeyEvent.KEYCODE_BUTTON_Y
        SDLK_Q -> KeyEvent.KEYCODE_BUTTON_L1
        SDLK_W -> KeyEvent.KEYCODE_BUTTON_R1
        SDLK_1 -> KeyEvent.KEYCODE_BUTTON_L2
        SDLK_3, SDLK_TAB -> KeyEvent.KEYCODE_BUTTON_R2
        SDLK_RETURN, SDLK_KP_ENTER -> KeyEvent.KEYCODE_BUTTON_START
        SDLK_RSHIFT, SDLK_BACKSPACE -> KeyEvent.KEYCODE_BUTTON_SELECT
        SDLK_ESCAPE, SDLK_F1 -> KeyEvent.KEYCODE_BACK
        else -> null
    }

    private val DIRECTIONS = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
}
