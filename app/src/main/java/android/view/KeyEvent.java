package android.view;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

/**
 * GBADuo for Linux: Android's key codes. The SDL gamepad and keyboard are translated into them (see linux/Input.kt).
 * Java, not Kotlin: upstream star-imports the constants (import android.view.KeyEvent.*), which works on static fields only.
 */
public class KeyEvent {
    public static final int ACTION_DOWN = 0;
    public static final int ACTION_UP = 1;
    public static final int KEYCODE_UNKNOWN = 0;
    public static final int KEYCODE_HOME = 3;
    public static final int KEYCODE_BACK = 4;
    public static final int KEYCODE_DPAD_UP = 19;
    public static final int KEYCODE_DPAD_DOWN = 20;
    public static final int KEYCODE_DPAD_LEFT = 21;
    public static final int KEYCODE_DPAD_RIGHT = 22;
    public static final int KEYCODE_DPAD_CENTER = 23;
    public static final int KEYCODE_VOLUME_UP = 24;
    public static final int KEYCODE_VOLUME_DOWN = 25;
    public static final int KEYCODE_A = 29;
    public static final int KEYCODE_Z = 54;
    public static final int KEYCODE_TAB = 61;
    public static final int KEYCODE_SPACE = 62;
    public static final int KEYCODE_ENTER = 66;
    public static final int KEYCODE_DEL = 67;
    public static final int KEYCODE_MENU = 82;
    public static final int KEYCODE_PAGE_UP = 92;
    public static final int KEYCODE_PAGE_DOWN = 93;
    public static final int KEYCODE_BUTTON_A = 96;
    public static final int KEYCODE_BUTTON_B = 97;
    public static final int KEYCODE_BUTTON_C = 98;
    public static final int KEYCODE_BUTTON_X = 99;
    public static final int KEYCODE_BUTTON_Y = 100;
    public static final int KEYCODE_BUTTON_Z = 101;
    public static final int KEYCODE_BUTTON_L1 = 102;
    public static final int KEYCODE_BUTTON_R1 = 103;
    public static final int KEYCODE_BUTTON_L2 = 104;
    public static final int KEYCODE_BUTTON_R2 = 105;
    public static final int KEYCODE_BUTTON_THUMBL = 106;
    public static final int KEYCODE_BUTTON_THUMBR = 107;
    public static final int KEYCODE_BUTTON_START = 108;
    public static final int KEYCODE_BUTTON_SELECT = 109;
    public static final int KEYCODE_BUTTON_MODE = 110;
    public static final int KEYCODE_ESCAPE = 111;
    public static final int KEYCODE_FORWARD_DEL = 112;
    public static final int KEYCODE_MOVE_HOME = 122;
    public static final int KEYCODE_MOVE_END = 123;
    public static final int KEYCODE_F1 = 131;
    public static final int KEYCODE_F11 = 141;
    public static final int KEYCODE_F12 = 142;
    public static final int KEYCODE_BUTTON_L = KEYCODE_BUTTON_L1;
    public static final int KEYCODE_BUTTON_R = KEYCODE_BUTTON_R1;

    private final int action;
    private final int keyCode;
    private final int repeatCount;

    public KeyEvent(int action, int keyCode) { this(action, keyCode, 0); }
    public KeyEvent(int action, int keyCode, int repeatCount) {
        this.action = action;
        this.keyCode = keyCode;
        this.repeatCount = repeatCount;
    }

    public int getAction() { return action; }
    public int getKeyCode() { return keyCode; }
    public int getRepeatCount() { return repeatCount; }
    public int getMetaState() { return 0; }

    private static final class Names {
        static final Map<Integer, String> BY_CODE = new HashMap<>();
        static {
            for (Field f : KeyEvent.class.getDeclaredFields()) {
                if (!f.getName().startsWith("KEYCODE_")) continue;
                try {
                    // two names for one code (BUTTON_L and BUTTON_L1): the shorter one, as before
                    BY_CODE.merge(f.getInt(null), f.getName(), (a, b) -> a.length() <= b.length() ? a : b);
                } catch (IllegalAccessException e) {
                    throw new AssertionError(e);
                }
            }
        }
    }

    public static String keyCodeToString(int keyCode) {
        String name = Names.BY_CODE.get(keyCode);
        return name != null ? name : Integer.toString(keyCode);
    }

    public static boolean isGamepadButton(int keyCode) {
        return (keyCode >= 96 && keyCode <= 110) || (keyCode >= 188 && keyCode <= 203);
    }
}
