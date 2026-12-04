package com.factorynative;

import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.libsdl.app.SDLActivity;
import org.libsdl.app.SDLInputConnection;

/**
 * The number pad for the game's number fields (loader/textnum.c says when): a small window in the game's look, about
 * 2.5 x 3.5 cm, keys as a PIN pad (1 2 3 / 4 5 6 / 7 8 9, then . 0 ⌫ and − , ⏎), dragged by its title, closed by ✕;
 * under the keys "Клавиатура" and "Символы": the keyboard the gear menu chose (the system one or the game-styled),
 * on its letters or on its symbols.
 */
final class NumPad extends LinearLayout {
    private final GameActivity a;
    private float downX, downY, startX, startY;

    interface Keyboard {
        void open(boolean symbols);
    }

    NumPad(GameActivity a, Runnable close, Keyboard keyboard) {
        super(a);
        this.a = a;
        setOrientation(VERTICAL);
        setBackground(PadLook.frame(a));
        int pad = a.skinned() ? a.skin.px(8) : a.dp(6);
        setPadding(pad, pad / 2, pad, pad);
        setClickable(true);  // the game gets nothing through it

        // the title: dragged to move the window; ✕ closes it
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(a);
        title.setText(Tr.t("Число"));
        title.setTextSize(13);
        PadLook.heading(a, title);
        title.setPadding(a.dp(2), 0, 0, 0);
        head.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        TextView x = new TextView(a);
        x.setText("✕");
        x.setTextSize(14);
        x.setTextColor(0xFFFFFFFF);
        x.setGravity(Gravity.CENTER);
        if (a.skinned()) {  // the game's close mark
            x.setText("");
            x.setBackground(a.skin.frameButton());
            android.graphics.drawable.Drawable ci = a.skin.closeIcon();
            if (ci != null) {
                ci.setBounds(0, 0, a.dp(14), a.dp(14));
                x.setCompoundDrawables(ci, null, null, null);
                x.setPadding(a.dp(5), 0, 0, 0);
            } else x.setText("✕");
        }
        x.setOnClickListener(v -> close.run());
        head.addView(x, new LayoutParams(a.dp(24), a.dp(24)));
        head.setOnTouchListener((v, e) -> drag(e));
        addView(head, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // the keys
        String[][] rows = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {".", "0", "⌫"}, {"-", ",", "⏎"}};
        LinearLayout keys = new LinearLayout(a);
        keys.setOrientation(VERTICAL);
        keys.setBackground(PadLook.page(a));
        keys.setPadding(a.dp(2), a.dp(2), a.dp(2), a.dp(2));
        for (String[] row : rows) {
            LinearLayout r = new LinearLayout(a);
            for (String k : row) {
                TextView t = key(k.equals("-") ? "−" : k);
                t.setOnClickListener(v -> press(k));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, a.dp(30), 1f);
                lp.setMargins(a.dp(1), a.dp(1), a.dp(1), a.dp(1));
                r.addView(t, lp);
            }
            keys.addView(r);
        }
        LayoutParams kp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        kp.topMargin = a.dp(3);
        addView(keys, kp);

        // the keyboards: letters, symbols
        LinearLayout bottom = new LinearLayout(a);
        for (int i = 0; i < 2; i++) {
            final boolean symbols = i == 1;
            TextView t = key(symbols ? Tr.t("Символы") : Tr.t("Клавиатура"));
            t.setOnClickListener(v -> keyboard.open(symbols));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, a.dp(28), 1f);
            lp.setMargins(a.dp(1), a.dp(3), a.dp(1), 0);
            bottom.addView(t, lp);
        }
        addView(bottom, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    private TextView key(String label) {
        TextView t = new TextView(a);
        t.setText(label);
        t.setTextSize(label.length() > 2 ? 11 : 15);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, 0, 0, 0);
        PadLook.button(a, t);
        return t;
    }

    /** A key: digits and signs as the system keyboard types them (a key press for the game's shortcuts, the text). */
    private static void press(String k) {
        switch (k) {
            case "⌫": tap(KeyEvent.KEYCODE_DEL); return;
            case "⏎": tap(KeyEvent.KEYCODE_ENTER); return;
            default:
                SDLInputConnection.nativeGenerateScancodeForUnichar(k.charAt(0));
                SDLInputConnection.nativeCommitText(k, 0);
        }
    }

    private static void tap(int keycode) {
        SDLActivity.onNativeKeyDown(keycode);
        SDLActivity.onNativeKeyUp(keycode);
    }

    /** The title dragged: the window goes with the finger, kept on the screen. */
    private boolean drag(MotionEvent e) {
        View parent = (View) getParent();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getRawX();
                downY = e.getRawY();
                startX = getX();
                startY = getY();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (parent == null) return true;
                setX(Math.max(0, Math.min(parent.getWidth() - getWidth(), startX + e.getRawX() - downX)));
                setY(Math.max(0, Math.min(parent.getHeight() - getHeight(), startY + e.getRawY() - downY)));
                return true;
            default:
                return true;
        }
    }

    /** The window's width in px: about 2.5 cm of this screen. */
    static int widthPx(GameActivity a) {
        return Math.round(2.5f / 2.54f * a.getResources().getDisplayMetrics().xdpi);
    }
}
