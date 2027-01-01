package com.khumam.gbaduo.linux

import android.view.KeyEvent
import org.lwjgl.sdl.SDLEvents.*
import org.lwjgl.sdl.SDLGamepad.*
import org.lwjgl.sdl.SDLKeycode.*
import org.lwjgl.sdl.SDLSensor.*
import org.lwjgl.sdl.SDL_Event
import org.lwjgl.system.MemoryStack
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * The controller and keyboard, as Android key codes (what upstream's ControlScheme and InputMapper work with). The Thor's
 * face buttons go by their printed labels (A is A whatever its position), the triggers become L2/R2 and the left stick the
 * d-pad. The Guide button, Esc and pressing Select + Start together are BACK: the in-game menu, which nothing can unbind.
 *
 * Select and Start are held back for [COMBO_WINDOW_NS] when pressed, so pressing both together opens the menu without the
 * game seeing either; pressed alone, each reaches the game that much later. Holding one and then pressing the other opens the
 * menu as well (the game then sees the first one let go).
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
    // Select + Start: a press waiting to see whether the other one follows (code -> when), releases of taps still owed to the
    // game (code -> when), and whether the pair is spent on the menu until both are let go.
    private val gated = HashMap<Int, Long>()
    private val owedUps = HashMap<Int, Long>()
    private var comboActive = false
    private const val COMBO_WINDOW_NS = 90_000_000L
    private const val TAP_NS = 50_000_000L
    private val COMBO = setOf(KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_START)

    // For GBA DS's button layouts and tilted games: the buttons by place whatever their labels (GbaDs.PAD_*), and the sticks.
    var places = 0
        private set
    var leftX = 0f; private set
    var leftY = 0f; private set
    var rightX = 0f; private set
    var rightY = 0f; private set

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
            if (n == 0 && code in COMBO) comboDown(code, out)
            else if (n == 0) {
                out += Key(code, true)
                if (code in DIRECTIONS) { repeatCode = code; repeatCount = 0; repeatNext = System.nanoTime() + 380_000_000L }
            }
        } else if (n > 0) {
            held[code] = n - 1
            if (n == 1) {
                held.remove(code)
                if (code in COMBO) comboUp(code, out) else out += Key(code, false)
                if (code == repeatCode) repeatCode = 0
            }
        }
    }

    /** A press or release from elsewhere (the test script), handled as a controller button would be. */
    fun inject(code: Int, down: Boolean, out: MutableList<Key>) { place(placeOf(code), down); press(code, down, out) }

    private fun place(bit: Int, down: Boolean) { places = if (down) places or bit else places and bit.inv() }

    /** A key's place on a controller labelled like a GBA (A on the right, B below it). */
    private fun placeOf(code: Int): Int = when (code) {
        KeyEvent.KEYCODE_BUTTON_A -> GbaDs.PAD_RIGHT
        KeyEvent.KEYCODE_BUTTON_B -> GbaDs.PAD_BOTTOM
        KeyEvent.KEYCODE_BUTTON_X -> GbaDs.PAD_TOP
        KeyEvent.KEYCODE_BUTTON_Y -> GbaDs.PAD_LEFT
        KeyEvent.KEYCODE_BUTTON_L1 -> GbaDs.PAD_L1
        KeyEvent.KEYCODE_BUTTON_R1 -> GbaDs.PAD_R1
        KeyEvent.KEYCODE_DPAD_UP -> GbaDs.PAD_UP
        KeyEvent.KEYCODE_DPAD_DOWN -> GbaDs.PAD_DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> GbaDs.PAD_DLEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> GbaDs.PAD_DRIGHT
        else -> 0
    }

    /** The controller's motor, 0 to 1; to be called again while it runs. */
    fun rumble(level: Float) {
        val now = System.nanoTime()
        if (level == rumbling && (level == 0f || now < rumbleNext)) return
        rumbling = level; rumbleNext = now + 60_000_000L
        val v = (level.coerceIn(0f, 1f) * 0xFFFF).toInt().toShort()
        for (pad in pads.values) SDL_RumbleGamepad(pad, v, v, if (level > 0f) 150 else 0)
    }
    private var rumbling = 0f
    private var rumbleNext = 0L

    /** The controller's motion sensors, if it has any, on or off. */
    fun setMotion(on: Boolean) {
        for (pad in pads.values) for (s in intArrayOf(SDL_SENSOR_GYRO, SDL_SENSOR_ACCEL))
            if (SDL_GamepadHasSensor(pad, s) && SDL_GamepadSensorEnabled(pad, s) != on) SDL_SetGamepadSensorEnabled(pad, s, on)
    }

    private fun sensor(type: Int): FloatArray? = pads.values.firstOrNull { SDL_GamepadSensorEnabled(it, type) }?.let { pad ->
        MemoryStack.stackPush().use { st -> val f = st.mallocFloat(3); if (SDL_GetGamepadSensorData(pad, type, f)) floatArrayOf(f[0], f[1], f[2]) else null }
    }

    /** How fast the controller turns like a steering wheel, degrees a second clockwise; NaN without a gyro. (SDL: y is the axis out of its face.) */
    val turning: Float get() = sensor(SDL_SENSOR_GYRO)?.let { Math.toDegrees(-it[1].toDouble()).toFloat() } ?: Float.NaN

    /** How far it is turned that way, in degrees; NaN without an accelerometer, or lying flat. (SDL: x right, z towards the player.) */
    val lean: Float get() = sensor(SDL_SENSOR_ACCEL)?.takeIf { hypot(it[0], it[2]) > 3f }?.let { Math.toDegrees(-atan2(it[0], -it[2]).toDouble()).toFloat() } ?: Float.NaN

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
                place(PLACES[b.button().toInt()] ?: 0, b.down())
                val code = buttonCode(pad, b.button().toInt()) ?: return
                press(code, b.down(), out)
            }
            SDL_EVENT_GAMEPAD_AXIS_MOTION -> {
                val a = e.gaxis()
                val v = a.value().toInt()
                when (a.axis().toInt()) {
                    SDL_GAMEPAD_AXIS_LEFT_TRIGGER -> { val on = if (l2) v > 8000 else v > 16000; if (on != l2) { l2 = on; press(KeyEvent.KEYCODE_BUTTON_L2, on, out) } }
                    SDL_GAMEPAD_AXIS_RIGHT_TRIGGER -> { val on = if (r2) v > 8000 else v > 16000; if (on != r2) { r2 = on; press(KeyEvent.KEYCODE_BUTTON_R2, on, out) } }
                    SDL_GAMEPAD_AXIS_LEFTX -> { leftX = v / 32767f; stickX = stick(stickX, v, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, out) }
                    SDL_GAMEPAD_AXIS_LEFTY -> { leftY = v / 32767f; stickY = stick(stickY, v, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, out) }
                    SDL_GAMEPAD_AXIS_RIGHTX -> rightX = v / 32767f
                    SDL_GAMEPAD_AXIS_RIGHTY -> rightY = v / 32767f
                }
            }
            SDL_EVENT_KEY_DOWN, SDL_EVENT_KEY_UP -> {
                val k = e.key()
                if (k.repeat()) return
                val code = keyboardCode(k.key()) ?: return
                place(placeOf(code), k.down())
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

    /** Called every loop: Select / Start presses whose window ran out go through, and directions repeat for menus. */
    fun tick(out: MutableList<Key>) {
        val now = System.nanoTime()
        gated.entries.removeAll { (code, at) -> (now - at >= COMBO_WINDOW_NS).also { if (it) out += Key(code, true) } }
        owedUps.entries.removeAll { (code, at) -> (now >= at).also { if (it) out += Key(code, false) } }
        if (repeatCode != 0 && isHeld(repeatCode) && now >= repeatNext) {
            repeatCount++
            out += Key(repeatCode, true, repeatCount)
            repeatNext = now + 110_000_000L
        }
    }

    private fun comboDown(code: Int, out: MutableList<Key>) {
        if (comboActive) return
        val other = if (code == KeyEvent.KEYCODE_BUTTON_START) KeyEvent.KEYCODE_BUTTON_SELECT else KeyEvent.KEYCODE_BUTTON_START
        when {
            gated.remove(other) != null -> fireCombo(out)                       // both within the window: the game saw neither
            isHeld(other) -> { owedUps.remove(other); out += Key(other, false); fireCombo(out) }   // one held, then the other
            else -> { owedUps.remove(code)?.let { out += Key(code, false) }; gated[code] = System.nanoTime() }
        }
    }

    private fun comboUp(code: Int, out: MutableList<Key>) {
        when {
            comboActive -> if (COMBO.none(::isHeld)) comboActive = false
            // A tap shorter than the window: the game still gets it, held for a frame or so.
            gated.remove(code) != null -> { out += Key(code, true); owedUps[code] = System.nanoTime() + TAP_NS }
            else -> out += Key(code, false)
        }
    }

    private fun fireCombo(out: MutableList<Key>) {
        comboActive = true
        out += Key(KeyEvent.KEYCODE_BACK, true)
        out += Key(KeyEvent.KEYCODE_BACK, false)
    }

    fun releaseAll(out: MutableList<Key>) {
        gated.clear()   // presses the game never saw: nothing to release
        for (code in held.keys.toList()) { held[code] = 1; press(code, false, out) }
        held.clear(); stickX = 0; stickY = 0; l2 = false; r2 = false; repeatCode = 0
        places = 0; leftX = 0f; leftY = 0f; rightX = 0f; rightY = 0f
        comboActive = false
        for (code in owedUps.keys) out += Key(code, false)
        owedUps.clear()
    }

    private val PLACES = mapOf(
        SDL_GAMEPAD_BUTTON_SOUTH to GbaDs.PAD_BOTTOM, SDL_GAMEPAD_BUTTON_EAST to GbaDs.PAD_RIGHT, SDL_GAMEPAD_BUTTON_WEST to GbaDs.PAD_LEFT,
        SDL_GAMEPAD_BUTTON_NORTH to GbaDs.PAD_TOP, SDL_GAMEPAD_BUTTON_LEFT_SHOULDER to GbaDs.PAD_L1, SDL_GAMEPAD_BUTTON_RIGHT_SHOULDER to GbaDs.PAD_R1,
        SDL_GAMEPAD_BUTTON_DPAD_UP to GbaDs.PAD_UP, SDL_GAMEPAD_BUTTON_DPAD_DOWN to GbaDs.PAD_DOWN,
        SDL_GAMEPAD_BUTTON_DPAD_LEFT to GbaDs.PAD_DLEFT, SDL_GAMEPAD_BUTTON_DPAD_RIGHT to GbaDs.PAD_DRIGHT,
    )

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
