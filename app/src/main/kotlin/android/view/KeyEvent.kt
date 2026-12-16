package android.view

/** GBADuo for Linux: Android's key codes. The SDL gamepad and keyboard are translated into them (see linux/Input.kt). */
class KeyEvent(val action: Int, val keyCode: Int) {
    var repeatCount: Int = 0
    val metaState: Int get() = 0

    companion object {
        const val ACTION_DOWN = 0
        const val ACTION_UP = 1
        const val KEYCODE_UNKNOWN = 0
        const val KEYCODE_HOME = 3
        const val KEYCODE_BACK = 4
        const val KEYCODE_DPAD_UP = 19
        const val KEYCODE_DPAD_DOWN = 20
        const val KEYCODE_DPAD_LEFT = 21
        const val KEYCODE_DPAD_RIGHT = 22
        const val KEYCODE_DPAD_CENTER = 23
        const val KEYCODE_VOLUME_UP = 24
        const val KEYCODE_VOLUME_DOWN = 25
        const val KEYCODE_A = 29
        const val KEYCODE_Z = 54
        const val KEYCODE_TAB = 61
        const val KEYCODE_SPACE = 62
        const val KEYCODE_ENTER = 66
        const val KEYCODE_DEL = 67
        const val KEYCODE_MENU = 82
        const val KEYCODE_PAGE_UP = 92
        const val KEYCODE_PAGE_DOWN = 93
        const val KEYCODE_BUTTON_A = 96
        const val KEYCODE_BUTTON_B = 97
        const val KEYCODE_BUTTON_C = 98
        const val KEYCODE_BUTTON_X = 99
        const val KEYCODE_BUTTON_Y = 100
        const val KEYCODE_BUTTON_Z = 101
        const val KEYCODE_BUTTON_L1 = 102
        const val KEYCODE_BUTTON_R1 = 103
        const val KEYCODE_BUTTON_L2 = 104
        const val KEYCODE_BUTTON_R2 = 105
        const val KEYCODE_BUTTON_THUMBL = 106
        const val KEYCODE_BUTTON_THUMBR = 107
        const val KEYCODE_BUTTON_START = 108
        const val KEYCODE_BUTTON_SELECT = 109
        const val KEYCODE_BUTTON_MODE = 110
        const val KEYCODE_ESCAPE = 111
        const val KEYCODE_FORWARD_DEL = 112
        const val KEYCODE_MOVE_HOME = 122
        const val KEYCODE_MOVE_END = 123
        const val KEYCODE_F1 = 131
        const val KEYCODE_F11 = 141
        const val KEYCODE_F12 = 142
        const val KEYCODE_BUTTON_L = KEYCODE_BUTTON_L1
        const val KEYCODE_BUTTON_R = KEYCODE_BUTTON_R1

        private val names: Map<Int, String> by lazy {
            KeyEvent.Companion::class.java.declaredFields.filter { it.name.startsWith("KEYCODE_") && it.type == Int::class.javaPrimitiveType }
                .mapNotNull { f -> runCatching { f.isAccessible = true; f.getInt(null) to f.name }.getOrNull() }
                .sortedByDescending { it.second.length }.toMap()
        }

        @JvmStatic fun keyCodeToString(keyCode: Int): String = names[keyCode] ?: keyCode.toString()
        @JvmStatic fun isGamepadButton(keyCode: Int): Boolean = keyCode in 96..110 || keyCode in 188..203
    }
}
