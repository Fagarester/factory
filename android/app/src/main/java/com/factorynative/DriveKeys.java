package com.factorynative;

import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.libsdl.app.SDLActivity;

/**
 * The driving keys of the standard controls (an experiment, gear menu switch): while the player rides a car, a tank or
 * a train (loader/vehicle.c), forward and back (W, S) on the left, left and right (A, D) on the right; the left
 * stick hides meanwhile. Not for a spidertron (the stick drives it). Above the right keys the vehicle's course in
 * degrees (0 north, clockwise), to check it is read right.
 */
final class DriveKeys {
    private final GameActivity a;
    private final LinearLayout leftBox, rightBox;
    private final TextView course;
    private final TextView[] keys;
    private final int[] codes = {KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_D};
    private final boolean[] down = new boolean[4];
    private final float[] state = new float[3];
    private boolean shown;

    DriveKeys(GameActivity a, FrameLayout overlay) {
        this.a = a;
        String[] labels = {"▲", "▼", "◀", "▶"};
        keys = new TextView[4];
        for (int i = 0; i < 4; i++) {
            final int k = i;
            TextView t = new TextView(a);
            t.setText(labels[i]);
            t.setContentDescription(labels[i]);
            t.setGravity(Gravity.CENTER);
            t.setTextSize(22);
            a.paintKey(t, false);
            t.setOnTouchListener((v, e) -> {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: press(k, true); return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: press(k, false); return true;
                    default: return true;
                }
            });
            keys[i] = t;
        }
        int size = a.dp(76), gap = a.dp(10);
        // left: forward above back, right of the key column
        leftBox = new LinearLayout(a);
        leftBox.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < 2; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.topMargin = i == 0 ? 0 : gap;
            leftBox.addView(keys[i], lp);
        }
        FrameLayout.LayoutParams lb = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
        lb.setMargins(a.dp(96), 0, 0, a.dp(16));
        overlay.addView(leftBox, lb);
        // right: the course, then left and right side by side, above the gear
        rightBox = new LinearLayout(a);
        rightBox.setOrientation(LinearLayout.VERTICAL);
        rightBox.setGravity(Gravity.CENTER_HORIZONTAL);
        course = new TextView(a);
        course.setTextSize(12);
        course.setTextColor(0xFFFFFFFF);
        course.setShadowLayer(a.dp(2f), 0, a.dp(1f), 0xFF000000);
        rightBox.addView(course);
        LinearLayout row = new LinearLayout(a);
        for (int i = 2; i < 4; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.leftMargin = i == 2 ? 0 : gap;
            row.addView(keys[i], lp);
        }
        rightBox.addView(row);
        FrameLayout.LayoutParams rb = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        rb.setMargins(0, 0, a.dp(16), a.dp(72));  // clear of the gear
        overlay.addView(rightBox, rb);
        leftBox.setVisibility(View.GONE);
        rightBox.setVisibility(View.GONE);
    }

    static boolean enabled(GameActivity a) {
        return a.gamePrefs().getBoolean("driveKeys", true);
    }

    private void press(int k, boolean on) {
        if (down[k] == on) return;
        down[k] = on;
        if (on) SDLActivity.onNativeKeyDown(codes[k]);
        else SDLActivity.onNativeKeyUp(codes[k]);
        a.paintKey(keys[k], on);
    }

    /** Looks at the vehicle (allowed: the standard keys are shown); true while the driving keys are up. */
    boolean update(boolean allowed) {
        try {
            GameActivity.nativeVehicle(state);
        } catch (UnsatisfiedLinkError e) {
            state[2] = -1;
        }
        int kind = Math.round(state[0]);
        // a car or tank (1) or a train (2), the game asked lately (5 s: not every frame asks while standing)
        boolean on = allowed && enabled(a) && state[2] >= 0 && state[2] < 5000 && (kind == 1 || kind == 2);
        if (on) course.setText(Tr.t("курс ") + Math.round(state[1]) % 360 + "°");
        show(on);
        return on;
    }

    void show(boolean on) {
        if (on == shown) return;
        shown = on;
        if (!on) for (int i = 0; i < 4; i++) press(i, false);
        leftBox.setVisibility(on ? View.VISIBLE : View.GONE);
        rightBox.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    boolean shown() {
        return shown;
    }
}
