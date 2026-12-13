package com.factorynative;

import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A key picked on a keyboard instead of a long list (the profile editor's hotkeys and bindings): the keys where a
 * real keyboard has them (found by habit), in the gear menu's look, the current one lit; under it a block of the
 * mouse at the left, the keys over the arrows with the arrows and the number pad at the right. A tap picks and closes.
 */
final class KeyPicker {
    private KeyPicker() {}

    interface Got {
        void got(String binding);
    }

    // rows of {binding without KEY_ (or "" a gap), width in key units}; 15 units a row
    private static final Object[][][] MAIN = {
        {{"ESC", 1.5f}, {"", 0.5f}, {"F1", 1f}, {"F2", 1f}, {"F3", 1f}, {"F4", 1f}, {"", 0.25f}, {"F5", 1f}, {"F6", 1f},
            {"F7", 1f}, {"F8", 1f}, {"", 0.25f}, {"F9", 1f}, {"F10", 1f}, {"F11", 1f}, {"F12", 1f}},
        {{"GRAVE", 1f}, {"1", 1f}, {"2", 1f}, {"3", 1f}, {"4", 1f}, {"5", 1f}, {"6", 1f}, {"7", 1f}, {"8", 1f}, {"9", 1f},
            {"0", 1f}, {"MINUS", 1f}, {"EQUALS", 1f}, {"BKSP", 2f}},
        {{"TAB", 1.5f}, {"Q", 1f}, {"W", 1f}, {"E", 1f}, {"R", 1f}, {"T", 1f}, {"Y", 1f}, {"U", 1f}, {"I", 1f}, {"O", 1f},
            {"P", 1f}, {"BRACKET_LEFT", 1f}, {"BRACKET_RIGHT", 1f}, {"BACKSLASH", 1.5f}},
        {{"CAPS_LOCK", 1.75f}, {"A", 1f}, {"S", 1f}, {"D", 1f}, {"F", 1f}, {"G", 1f}, {"H", 1f}, {"J", 1f}, {"K", 1f},
            {"L", 1f}, {"SEMICOLON", 1f}, {"APOSTROPHE", 1f}, {"ENTER", 2.25f}},
        {{"SHIFT_L", 2.25f}, {"Z", 1f}, {"X", 1f}, {"C", 1f}, {"V", 1f}, {"B", 1f}, {"N", 1f}, {"M", 1f}, {"COMMA", 1f},
            {"PERIOD", 1f}, {"SLASH", 1f}, {"SHIFT_R", 2.75f}},
        {{"CTRL_L", 1.5f}, {"", 1f}, {"ALT_L", 1.5f}, {"SPACE", 7f}, {"ALT_R", 1.5f}, {"", 1f}, {"CTRL_R", 1.5f}},
    };
    // under it, 5 rows: the mouse (left), then at the right the keys over the arrows with the arrows, and the number
    // pad; "NONE" stands for the "— нет —" key where a binding may be empty (else a gap)
    private static final Object[][][] BELOW = {
        {{"MOUSE_LEFT_BUTTON", 1f}, {"MOUSE_MIDDLE_BUTTON", 1f}, {"MOUSE_RIGHT_BUTTON", 1f}, {"MOUSE_SCROLL_UP", 1f},
            {"", 2.5f}, {"PRTSCN", 1f}, {"INSERT", 1f}, {"HOME", 1f}, {"PG_UP", 1f}, {"", 0.5f},
            {"", 1f}, {"KP_DIVIDE", 1f}, {"KP_MULTIPLY", 1f}, {"KP_SUBTRACT", 1f}},
        {{"", 1f}, {"MOUSE_MOVE_UP", 1f}, {"", 1f}, {"MOUSE_SCROLL_DOWN", 1f},
            {"", 2.5f}, {"", 1f}, {"DEL", 1f}, {"END", 1f}, {"PG_DOWN", 1f}, {"", 0.5f},
            {"KP_7", 1f}, {"KP_8", 1f}, {"KP_9", 1f}, {"KP_ADD", 1f}},
        {{"MOUSE_MOVE_LEFT", 1f}, {"MOUSE_MOVE_DOWN", 1f}, {"MOUSE_MOVE_RIGHT", 1f}, {"", 1f},
            {"", 2.5f}, {"", 4f}, {"", 0.5f},
            {"KP_4", 1f}, {"KP_5", 1f}, {"KP_6", 1f}, {"", 1f}},
        {{"NONE", 2f}, {"", 2f},
            {"", 2.5f}, {"", 1f}, {"", 1f}, {"UP", 1f}, {"", 1f}, {"", 0.5f},
            {"KP_1", 1f}, {"KP_2", 1f}, {"KP_3", 1f}, {"KP_ENTER", 1f}},
        {{"", 4f},
            {"", 2.5f}, {"", 1f}, {"LEFT", 1f}, {"DOWN", 1f}, {"RIGHT", 1f}, {"", 0.5f},
            {"KP_0", 2f}, {"KP_DOT", 1f}, {"", 1f}},
    };

    /** The keyboard window; none: a "— нет —" key too (a binding that may be empty). */
    /** A tap of a key: true closes the window. */
    private interface Tap {
        boolean tap(String binding, TextView key);
    }

    static void show(GameActivity a, String title, String current, boolean none, Got got) {
        open(a, title, current, none, true, (b, t) -> {
            got.got(b);
            return true;
        });
    }

    /**
     * The keyboard that presses keys in the game (it waits for a key: Settings → Controls, "Ожидание"): no mouse block
     * (the mouse clicks the game as it is), Shift / Ctrl / Alt stick until the next key, which goes with them. Stays
     * open: the caller closes it when the game no longer waits.
     */
    static PadDialog presser(GameActivity a) {
        java.util.Map<String, TextView> held = new java.util.LinkedHashMap<>();
        return open(a, Tr.t("Нажми клавишу"), null, false, false, (b, t) -> {
            if (b.startsWith("KEY_SHIFT") || b.startsWith("KEY_CTRL") || b.startsWith("KEY_ALT")) {
                boolean on = held.remove(b) == null;
                if (on) held.put(b, t);
                lit(a, t, on);
                return false;
            }
            int code = PadBinding.keyCode(b);
            if (code == 0) return false;
            for (String m : held.keySet()) org.libsdl.app.SDLActivity.onNativeKeyDown(PadBinding.keyCode(m));
            org.libsdl.app.SDLActivity.onNativeKeyDown(code);
            org.libsdl.app.SDLActivity.onNativeKeyUp(code);
            for (String m : held.keySet()) org.libsdl.app.SDLActivity.onNativeKeyUp(PadBinding.keyCode(m));
            for (TextView m : held.values()) lit(a, m, false);
            held.clear();
            return false;
        });
    }

    /** A key lit or not, its text size kept (the look's own shrinking off). */
    private static void lit(GameActivity a, TextView t, boolean on) {
        float size = t.getTextSize();
        PadLook.choice(a, t, on);
        t.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size);
    }

    private static PadDialog open(GameActivity a, String title, String current, boolean none, boolean mouse, Tap got) {
        PadDialog w = new PadDialog(a, title);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(PadLook.page(a));
        box.setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4));
        for (Object[][] row : MAIN) box.addView(row(a, w, row, current, none, mouse, got));
        TextView gap = new TextView(a);
        box.addView(gap, new LinearLayout.LayoutParams(1, a.dp(6)));
        for (Object[][] row : BELOW) box.addView(row(a, w, row, current, none, mouse, got));
        // no buttons (a tap beside the window or Back closes it), no scroll: the keys are sized to the screen (fit)
        w.noScroll();
        w.d.setCanceledOnTouchOutside(true);
        w.closeMark();
        w.content(box).show();
        fit(a, w, box);
        // the screen turned while it is open: the window's width, the keys' height and text again
        View screen = a.getWindow().getDecorView();
        int[] was = {screen.getWidth(), screen.getHeight()};
        View.OnLayoutChangeListener turned = (v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l == was[0] && b - t == was[1]) return;
            was[0] = r - l;
            was[1] = b - t;
            v.post(() -> fit(a, w, box));
        };
        screen.addOnLayoutChangeListener(turned);
        w.d.setOnDismissListener(x -> screen.removeOnLayoutChangeListener(turned));
        return w;
    }

    /**
     * Sizes for the screen as it is now: the window's width (92 % of the screen, at most 760 dp), one key unit of it
     * (15 a row), the keys' text from it (and from their height); the keys' height from the screen's height (11
     * rows, 18..34 dp): the whole keyboard is seen without a scroll, also lying down.
     */
    private static void fit(GameActivity a, PadDialog w, LinearLayout box) {
        android.util.DisplayMetrics dm = a.getResources().getDisplayMetrics();
        w.width(760);
        float inner = Math.min(dm.widthPixels * 0.92f, a.dp(760)) - a.dp(44), unit = inner / 15f;
        float text0 = Math.max(a.dp(7f), Math.min(a.dp(12f), unit * 0.36f));
        // 11 rows of keys, each with 2 dp of margins; the title, the frame and the gaps about 110 dp
        int keyH = Math.round(Math.max(a.dp(18f), Math.min(a.dp(34f), (dm.heightPixels * 0.94f - a.dp(110)) / 11f - a.dp(2f))));
        for (int i = 0; i < box.getChildCount(); i++) {
            if (!(box.getChildAt(i) instanceof LinearLayout)) continue;
            LinearLayout row = (LinearLayout) box.getChildAt(i);
            for (int k = 0; k < row.getChildCount(); k++) {
                View v = row.getChildAt(k);
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
                lp.height = keyH;
                v.setLayoutParams(lp);
                if (v instanceof TextView) ((TextView) v).setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.min(text0, keyH * 0.5f));
            }
        }
    }

    private static LinearLayout row(GameActivity a, PadDialog w, Object[][] keys, String current, boolean none, boolean mouse, Tap got) {
        LinearLayout r = new LinearLayout(a);
        r.setWeightSum(15f);  // one key unit the same in every row: the keys stand in columns as on a keyboard
        for (Object[] k : keys) {
            String b = (String) k[0];
            float units = (Float) k[1];
            if (b.isEmpty() || (b.equals(PadBinding.NONE) && !none) || (!mouse && b.startsWith("MOUSE_"))) {
                r.addView(new android.view.View(a), weighted(a, units));
                continue;
            }
            String binding = b.equals(PadBinding.NONE) || b.startsWith("MOUSE_") ? b : "KEY_" + b;
            String label = b.equals(PadBinding.NONE) ? Tr.t("— нет —") : shortLabel(binding);
            r.addView(key(a, w, binding, label, current, got), weighted(a, units));
        }
        return r;
    }

    private static LinearLayout.LayoutParams weighted(GameActivity a, float units) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, a.dp(34), units);
        lp.setMargins(a.dp(1), a.dp(1), a.dp(1), a.dp(1));
        return lp;
    }

    /** A key's name on the keyboard: short (the block says what it is: the number pad's "7", the mouse's "М↑"). */
    private static String shortLabel(String b) {
        String l = shortSource(b);
        return l.matches(".*[А-Яа-яЁё].*") ? Tr.t(l) : l;
    }

    private static String shortSource(String b) {
        if (b.startsWith("KEY_KP_")) {
            switch (b) {
                case "KEY_KP_ADD": return "+";
                case "KEY_KP_SUBTRACT": return "−";
                case "KEY_KP_MULTIPLY": return "*";
                case "KEY_KP_DIVIDE": return "/";
                case "KEY_KP_DOT": return ".";
                case "KEY_KP_ENTER": return "⏎";
                default: return b.substring(7);
            }
        }
        switch (b) {
            case "KEY_CAPS_LOCK": return "Caps";
            case "KEY_INSERT": return "Ins";
            case "KEY_PRTSCN": return "PrtSc";
            case "KEY_BKSP": return "⌫";
            case "MOUSE_SCROLL_UP": return "Кол↑";
            case "MOUSE_SCROLL_DOWN": return "Кол↓";
            case "MOUSE_MOVE_UP": return "М↑";
            case "MOUSE_MOVE_DOWN": return "М↓";
            case "MOUSE_MOVE_LEFT": return "М←";
            case "MOUSE_MOVE_RIGHT": return "М→";
            default: return PadBinding.label(b);
        }
    }

    private static TextView key(GameActivity a, PadDialog w, String binding, String label, String current, Tap got) {
        TextView t = new TextView(a);
        t.setText(label);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, 0, 0, 0);
        PadLook.choice(a, t, binding.equals(current));  // the game's button, the current one lit
        t.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);  // the window's one size (fit), not its own
        t.setIncludeFontPadding(false);
        t.setOnClickListener(v -> {
            if (got.tap(binding, t)) w.dismiss();
        });
        return t;
    }
}
