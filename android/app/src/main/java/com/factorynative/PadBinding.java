package com.factorynative;

import android.view.KeyEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What a profile element sends (PadProfile): a binding is a name as in the profile files of Factory (KEY_Q,
 * MOUSE_RIGHT_BUTTON, MOUSE_SCROLL_UP, MOUSE_MOVE_LEFT, NONE ...), so its layouts load as they are. Keys go to the
 * game as Android key codes, mouse buttons where the game's mouse is, the wheel as notches, mouse moves move the
 * cursor. GAMEPAD_ names are the on-screen gamepad's (gear menu → Геймпад, its own layout): they go to the
 * virtual SDL gamepad (GamepadView) — buttons, the triggers as axes, the two sticks' axes.
 */
final class PadBinding {
    private PadBinding() {}

    static final String NONE = "NONE";

    /** The key names of the picker, in its order (KEY_ dropped). */
    static final String[] KEYS = {
        "Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P", "A", "S", "D", "F", "G", "H", "J", "K", "L", "Z", "X", "C",
        "V", "B", "N", "M", "1", "2", "3", "4", "5", "6", "7", "8", "9", "0",
        "SHIFT_L", "CTRL_L", "ALT_L", "SPACE", "ENTER", "ESC", "TAB", "BKSP", "DEL", "INSERT", "HOME", "END", "PG_UP",
        "PG_DOWN", "UP", "DOWN", "LEFT", "RIGHT", "SHIFT_R", "CTRL_R", "ALT_R", "CAPS_LOCK", "NUM_LOCK", "PRTSCN",
        "F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12",
        "MINUS", "KP_ADD", "BRACKET_LEFT", "BRACKET_RIGHT", "BACKSLASH", "SLASH", "SEMICOLON", "COMMA", "PERIOD",
        "APOSTROPHE", "KP_0", "KP_1", "KP_2", "KP_3", "KP_4", "KP_5", "KP_6", "KP_7", "KP_8", "KP_9",
        "EQUALS", "GRAVE", "KP_SUBTRACT", "KP_MULTIPLY", "KP_DIVIDE", "KP_DOT", "KP_ENTER"};

    static final String[] MOUSE = {
        "MOUSE_LEFT_BUTTON", "MOUSE_RIGHT_BUTTON", "MOUSE_MIDDLE_BUTTON", "MOUSE_SCROLL_UP", "MOUSE_SCROLL_DOWN",
        "MOUSE_MOVE_UP", "MOUSE_MOVE_RIGHT", "MOUSE_MOVE_DOWN", "MOUSE_MOVE_LEFT"};

    /** The on-screen gamepad's controls, in the editor's order (GAMEPAD_ dropped); the sticks are analog. */
    static final String[] GAMEPAD = {
        "A", "B", "X", "Y", "LB", "RB", "LT", "RT", "BACK", "START", "L3", "R3",
        "DPAD_UP", "DPAD_RIGHT", "DPAD_DOWN", "DPAD_LEFT", "LSTICK", "RSTICK"};

    /** The virtual gamepad's axes (GamepadView): the sticks' x and y, the triggers. */
    static final int AXIS_LX = 0, AXIS_LY = 1, AXIS_RX = 2, AXIS_RY = 3, AXIS_LT = 4, AXIS_RT = 5;

    private static final Map<String, Integer> CODES = new HashMap<>();
    private static final Map<String, Integer> PAD_KEYS = new HashMap<>();

    static {
        for (char c = 'A'; c <= 'Z'; c++) CODES.put("KEY_" + c, KeyEvent.KEYCODE_A + (c - 'A'));
        for (int i = 0; i <= 9; i++) {
            CODES.put("KEY_" + i, KeyEvent.KEYCODE_0 + i);
            CODES.put("KEY_KP_" + i, KeyEvent.KEYCODE_NUMPAD_0 + i);
        }
        for (int i = 1; i <= 12; i++) CODES.put("KEY_F" + i, KeyEvent.KEYCODE_F1 + i - 1);
        Object[][] named = {
            {"KEY_UP", KeyEvent.KEYCODE_DPAD_UP}, {"KEY_RIGHT", KeyEvent.KEYCODE_DPAD_RIGHT},
            {"KEY_DOWN", KeyEvent.KEYCODE_DPAD_DOWN}, {"KEY_LEFT", KeyEvent.KEYCODE_DPAD_LEFT},
            {"KEY_ENTER", KeyEvent.KEYCODE_ENTER}, {"KEY_ESC", KeyEvent.KEYCODE_ESCAPE}, {"KEY_BKSP", KeyEvent.KEYCODE_DEL},
            {"KEY_DEL", KeyEvent.KEYCODE_FORWARD_DEL}, {"KEY_INSERT", KeyEvent.KEYCODE_INSERT}, {"KEY_TAB", KeyEvent.KEYCODE_TAB},
            {"KEY_SPACE", KeyEvent.KEYCODE_SPACE}, {"KEY_CTRL_L", KeyEvent.KEYCODE_CTRL_LEFT},
            {"KEY_CTRL_R", KeyEvent.KEYCODE_CTRL_RIGHT}, {"KEY_SHIFT_L", KeyEvent.KEYCODE_SHIFT_LEFT},
            {"KEY_SHIFT_R", KeyEvent.KEYCODE_SHIFT_RIGHT}, {"KEY_ALT_L", KeyEvent.KEYCODE_ALT_LEFT},
            {"KEY_ALT_R", KeyEvent.KEYCODE_ALT_RIGHT}, {"KEY_HOME", KeyEvent.KEYCODE_MOVE_HOME},
            {"KEY_PRTSCN", KeyEvent.KEYCODE_SYSRQ}, {"KEY_PG_UP", KeyEvent.KEYCODE_PAGE_UP},
            {"KEY_PG_DOWN", KeyEvent.KEYCODE_PAGE_DOWN}, {"KEY_END", KeyEvent.KEYCODE_MOVE_END},
            {"KEY_CAPS_LOCK", KeyEvent.KEYCODE_CAPS_LOCK}, {"KEY_NUM_LOCK", KeyEvent.KEYCODE_NUM_LOCK},
            {"KEY_BRACKET_LEFT", KeyEvent.KEYCODE_LEFT_BRACKET}, {"KEY_BRACKET_RIGHT", KeyEvent.KEYCODE_RIGHT_BRACKET},
            {"KEY_BACKSLASH", KeyEvent.KEYCODE_BACKSLASH}, {"KEY_SLASH", KeyEvent.KEYCODE_SLASH},
            {"KEY_SEMICOLON", KeyEvent.KEYCODE_SEMICOLON}, {"KEY_COMMA", KeyEvent.KEYCODE_COMMA},
            {"KEY_PERIOD", KeyEvent.KEYCODE_PERIOD}, {"KEY_APOSTROPHE", KeyEvent.KEYCODE_APOSTROPHE},
            {"KEY_KP_ADD", KeyEvent.KEYCODE_NUMPAD_ADD}, {"KEY_MINUS", KeyEvent.KEYCODE_MINUS},
            // the rest of a keyboard (0.314): = ` and the number pad's − * / . Enter
            {"KEY_EQUALS", KeyEvent.KEYCODE_EQUALS}, {"KEY_GRAVE", KeyEvent.KEYCODE_GRAVE},
            {"KEY_KP_SUBTRACT", KeyEvent.KEYCODE_NUMPAD_SUBTRACT}, {"KEY_KP_MULTIPLY", KeyEvent.KEYCODE_NUMPAD_MULTIPLY},
            {"KEY_KP_DIVIDE", KeyEvent.KEYCODE_NUMPAD_DIVIDE}, {"KEY_KP_DOT", KeyEvent.KEYCODE_NUMPAD_DOT},
            {"KEY_KP_ENTER", KeyEvent.KEYCODE_NUMPAD_ENTER},
            // names Factory accepted for the left modifiers
            {"KEY_CTRL", KeyEvent.KEYCODE_CTRL_LEFT}, {"KEY_SHIFT", KeyEvent.KEYCODE_SHIFT_LEFT}, {"KEY_ALT", KeyEvent.KEYCODE_ALT_LEFT}};
        for (Object[] n : named) CODES.put((String) n[0], (Integer) n[1]);
        Object[][] pad = {
            {"GAMEPAD_A", KeyEvent.KEYCODE_BUTTON_A}, {"GAMEPAD_B", KeyEvent.KEYCODE_BUTTON_B},
            {"GAMEPAD_X", KeyEvent.KEYCODE_BUTTON_X}, {"GAMEPAD_Y", KeyEvent.KEYCODE_BUTTON_Y},
            {"GAMEPAD_LB", KeyEvent.KEYCODE_BUTTON_L1}, {"GAMEPAD_RB", KeyEvent.KEYCODE_BUTTON_R1},
            {"GAMEPAD_BACK", KeyEvent.KEYCODE_BUTTON_SELECT}, {"GAMEPAD_START", KeyEvent.KEYCODE_BUTTON_START},
            {"GAMEPAD_L3", KeyEvent.KEYCODE_BUTTON_THUMBL}, {"GAMEPAD_R3", KeyEvent.KEYCODE_BUTTON_THUMBR},
            {"GAMEPAD_DPAD_UP", KeyEvent.KEYCODE_DPAD_UP}, {"GAMEPAD_DPAD_RIGHT", KeyEvent.KEYCODE_DPAD_RIGHT},
            {"GAMEPAD_DPAD_DOWN", KeyEvent.KEYCODE_DPAD_DOWN}, {"GAMEPAD_DPAD_LEFT", KeyEvent.KEYCODE_DPAD_LEFT}};
        for (Object[] n : pad) PAD_KEYS.put((String) n[0], (Integer) n[1]);
    }

    /** The gamepad button's Android key code of a GAMEPAD_ binding (not the triggers, not the sticks), or 0. */
    static int padKey(String b) {
        Integer c = PAD_KEYS.get(b);
        return c != null ? c : 0;
    }

    /** The trigger's axis (AXIS_LT / AXIS_RT) of GAMEPAD_LT / GAMEPAD_RT, or -1. */
    static int padTrigger(String b) {
        return b.equals("GAMEPAD_LT") ? AXIS_LT : b.equals("GAMEPAD_RT") ? AXIS_RT : -1;
    }

    /** The stick's first axis (x; y is the next) of GAMEPAD_LSTICK / GAMEPAD_RSTICK, or -1. */
    static int padStick(String b) {
        return b == null ? -1 : b.equals("GAMEPAD_LSTICK") ? AXIS_LX : b.equals("GAMEPAD_RSTICK") ? AXIS_RX : -1;
    }

    static boolean isPad(String b) {
        return b != null && b.startsWith("GAMEPAD_");
    }

    /** The gamepad's controls a button may send: all but the sticks. */
    static List<String> padButtons() {
        List<String> l = new ArrayList<>();
        l.add(NONE);
        for (String g : GAMEPAD) if (!g.endsWith("STICK")) l.add("GAMEPAD_" + g);
        return l;
    }

    /** The Android key code of a KEY_ binding, or 0. */
    static int keyCode(String b) {
        Integer c = CODES.get(b);
        return c != null ? c : 0;
    }

    static boolean isKey(String b) {
        return keyCode(b) != 0;
    }

    static boolean isMouseMove(String b) {
        return b.startsWith("MOUSE_MOVE_");
    }

    static boolean isWheel(String b) {
        return b.equals("MOUSE_SCROLL_UP") || b.equals("MOUSE_SCROLL_DOWN");
    }

    /** The MotionEvent button of a mouse button binding, or 0. */
    static int mouseButton(String b) {
        switch (b) {
            case "MOUSE_LEFT_BUTTON": return android.view.MotionEvent.BUTTON_PRIMARY;
            case "MOUSE_RIGHT_BUTTON": return android.view.MotionEvent.BUTTON_SECONDARY;
            case "MOUSE_MIDDLE_BUTTON": return android.view.MotionEvent.BUTTON_TERTIARY;
            default: return 0;
        }
    }

    /** A known binding name (old gamepad names count: kept, inert). */
    static boolean known(String b) {
        return b.equals(NONE) || isKey(b) || mouseButton(b) != 0 || isWheel(b) || isMouseMove(b) || b.startsWith("GAMEPAD_")
                || quickBarSlot(b) >= 0 || isShortcut(b) || isSide(b);
    }

    /** SHORTCUT_<name>: a shortcut of the game's shortcut bar (alt mode, copy, paste, blueprint…), used as its click. */
    static boolean isShortcut(String b) {
        return b != null && b.startsWith("SHORTCUT_") && b.length() > 9;
    }

    /** SIDE_<name>: a button of the game's side menu by the minimap (production statistics, technology…). */
    static boolean isSide(String b) {
        return b != null && b.startsWith("SIDE_") && b.length() > 5;
    }

    static String sideName(String b) {
        return isSide(b) ? b.substring(5) : "";
    }

    static String shortcutName(String b) {
        return isShortcut(b) ? b.substring(9) : "";
    }

    /** QUICKBAR_1 … QUICKBAR_20: a slot of the game's quick bar (1–10 the upper row, 11–20 the lower). */
    static boolean isQuickBar(String b) {
        return b != null && b.startsWith("QUICKBAR_");
    }

    /** The slot (0..19) of a QUICKBAR_ binding, or -1. */
    static int quickBarSlot(String b) {
        if (!isQuickBar(b)) return -1;
        try {
            int n = Integer.parseInt(b.substring(9)) - 1;
            return n >= 0 && n < 20 ? n : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** The short text of a binding on a button (as Factory showed it). */
    static String label(String b) {
        String l = labelSource(b);
        return l.matches(".*[А-Яа-яЁё].*") ? Tr.t(l) : l;  // the mouse's and sticks' names in the phone's language
    }

    private static String labelSource(String b) {
        if (b == null || b.equals(NONE)) return "";
        switch (b) {
            case "KEY_SHIFT_L": case "KEY_SHIFT": return "Shift";
            case "KEY_SHIFT_R": return "R Shift";
            case "KEY_CTRL_L": case "KEY_CTRL": return "Ctrl";
            case "KEY_CTRL_R": return "R Ctrl";
            case "KEY_ALT_L": case "KEY_ALT": return "Alt";
            case "KEY_ALT_R": return "R Alt";
            case "KEY_ENTER": return "Enter";
            case "KEY_ESC": return "Esc";
            case "KEY_TAB": return "Tab";
            case "KEY_SPACE": return "Space";
            case "KEY_BKSP": return "⌫";
            case "KEY_DEL": return "Del";
            case "KEY_UP": return "↑";
            case "KEY_DOWN": return "↓";
            case "KEY_LEFT": return "←";
            case "KEY_RIGHT": return "→";
            case "KEY_PG_UP": return "PgUp";
            case "KEY_PG_DOWN": return "PgDn";
            case "KEY_BRACKET_LEFT": return "[";
            case "KEY_BRACKET_RIGHT": return "]";
            case "KEY_BACKSLASH": return "\\";
            case "KEY_SLASH": return "/";
            case "KEY_SEMICOLON": return ";";
            case "KEY_COMMA": return ",";
            case "KEY_PERIOD": return ".";
            case "KEY_APOSTROPHE": return "'";
            case "KEY_MINUS": return "-";
            case "KEY_KP_ADD": return "+";
            case "KEY_EQUALS": return "=";
            case "KEY_GRAVE": return "`";
            case "KEY_KP_SUBTRACT": return "Num−";
            case "KEY_KP_MULTIPLY": return "Num*";
            case "KEY_KP_DIVIDE": return "Num/";
            case "KEY_KP_DOT": return "Num.";
            case "KEY_KP_ENTER": return "Num⏎";
            case "MOUSE_LEFT_BUTTON": return "ЛКМ";
            case "MOUSE_RIGHT_BUTTON": return "ПКМ";
            case "MOUSE_MIDDLE_BUTTON": return "СКМ";
            case "MOUSE_SCROLL_UP": return "Кол.↑";
            case "MOUSE_SCROLL_DOWN": return "Кол.↓";
            case "MOUSE_MOVE_UP": return "Мышь↑";
            case "MOUSE_MOVE_DOWN": return "Мышь↓";
            case "MOUSE_MOVE_LEFT": return "Мышь←";
            case "MOUSE_MOVE_RIGHT": return "Мышь→";
        }
        if (b.startsWith("KEY_KP_")) return "Num" + b.substring(7);
        if (b.startsWith("KEY_")) {
            String s = b.substring(4);
            return s.length() <= 3 ? s : s.charAt(0) + s.substring(1).toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        }
        if (quickBarSlot(b) >= 0) return Tr.t("Слот ") + (quickBarSlot(b) + 1);
        if (isShortcut(b)) return shortcutName(b);
        if (isSide(b)) return sideName(b);
        if (b.startsWith("GAMEPAD_")) {
            switch (b) {
                case "GAMEPAD_DPAD_UP": return "▲";
                case "GAMEPAD_DPAD_RIGHT": return "▶";
                case "GAMEPAD_DPAD_DOWN": return "▼";
                case "GAMEPAD_DPAD_LEFT": return "◀";
                case "GAMEPAD_BACK": return "Back";
                case "GAMEPAD_START": return "Start";
                case "GAMEPAD_LSTICK": return "Левый стик";
                case "GAMEPAD_RSTICK": return "Правый стик";
                default: return b.substring(8);
            }
        }
        return b;
    }

    /** All bindings of the picker: none, the keys, the mouse. */
    static List<String> all() {
        List<String> l = new ArrayList<>();
        l.add(NONE);
        for (String k : KEYS) l.add("KEY_" + k);
        for (String m : MOUSE) l.add(m);
        return l;
    }
}
