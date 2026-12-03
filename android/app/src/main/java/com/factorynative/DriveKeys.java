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
 *
 * The finger drive (another switch, car and tank only): an unseen coin-sized field (a 1 euro coin, 23 mm) in the
 * screen's middle, where the game keeps the car. Touched and dragged out of it, the car goes after the finger as a
 * horse after the reins: ahead of the car (within 90° of its course) W, behind it S — chosen when the finger first
 * leaves the field and kept for the touch; and A or D, held on its side until the nose (going back: the tail) points
 * at the finger, within 6° (a sharp turn of the finger turns the car round). The finger's way is taken from the screen's middle (north is up).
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
    private final View field;  // the finger drive's field
    private int fieldPointer = -1;
    private float fx, fy;  // the finger from the field's middle
    private boolean reverse;  // the finger drive goes back (the finger behind the car when it first left the field)
    private boolean wayChosen;  // forward or back is chosen for this touch
    private int turn;  // the turn held: -1 left (A), 1 right (D), 0 none
    private final float coin;  // the field's radius, px
    private float dead;  // the drive's dead radius now: the coin (finger drive) or the stick's middle (stick drive)
    private View source;  // the view the driving finger is on (the field or the stick)
    private final StickZone stick;  // the stick drive's zone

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

        coin = 11.6f / 25.4f * a.getResources().getDisplayMetrics().xdpi;
        field = new View(a);
        field.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (fieldPointer >= 0) return true;  // the stick drives now
                    start(field, e.getPointerId(0), coin);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int i = e.findPointerIndex(fieldPointer);
                    if (i >= 0) {
                        fx = e.getX(i) - v.getWidth() / 2f;
                        fy = e.getY(i) - v.getHeight() / 2f;
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (source == field) stop();
                    return true;
                default:
                    return true;
            }
        });
        // the stick drive: the left part of the screen, as the standard stick's zone; under the driving keys
        stick = new StickZone(a);
        overlay.addView(stick, overlay.indexOfChild(leftBox), new FrameLayout.LayoutParams(0, 0, Gravity.BOTTOM | Gravity.START));
        overlay.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            FrameLayout.LayoutParams zp = (FrameLayout.LayoutParams) stick.getLayoutParams();
            int zw = Math.round((r - l) * 0.4f), zh = Math.round((b - t) * 0.75f);
            if (zp.width != zw || zp.height != zh) {
                zp.width = zw;
                zp.height = zh;
                stick.post(() -> stick.setLayoutParams(zp));
            }
        });
        stick.setVisibility(View.GONE);
        int d = Math.round(coin * 2);
        overlay.addView(field, new FrameLayout.LayoutParams(d, d, Gravity.CENTER));
        field.setVisibility(View.GONE);
    }

    /** A driving touch begins on view v (its finger p): the way and the turn chosen anew. */
    private void start(View v, int p, float deadRadius) {
        source = v;
        fieldPointer = p;
        dead = deadRadius;
        fx = fy = 0;
        reverse = wayChosen = false;
        turn = 0;
        v.postOnAnimation(drive);
    }

    private void stop() {
        fieldPointer = -1;
        source = null;
        for (int k = 0; k < 4; k++) press(k, false);
        stick.invalidate();
    }

    static boolean stickEnabled(GameActivity a) {
        return a.gamePrefs().getBoolean("stickDrive", false);
    }

    /**
     * The stick drive: a stick in the left part of the screen (where the finger lands, a ring and a knob), its way
     * driving as the finger drive's finger.
     */
    private final class StickZone extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private float cx, cy;
        private final float ring = a.dp(56f);

        StickZone(android.content.Context c) {
            super(c);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (fieldPointer >= 0) return false;  // the field drives now
                    cx = e.getX();
                    cy = e.getY();
                    start(this, e.getPointerId(0), a.dp(14f));
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int i = e.findPointerIndex(fieldPointer);
                    if (i >= 0 && source == this) {
                        float dx = e.getX(i) - cx, dy = e.getY(i) - cy, len = (float) Math.hypot(dx, dy);
                        if (len > ring) {  // on a leash, as the standard stick
                            cx += dx / len * (len - ring);
                            cy += dy / len * (len - ring);
                            dx = e.getX(i) - cx;
                            dy = e.getY(i) - cy;
                        }
                        fx = dx;
                        fy = dy;
                        invalidate();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (source == this) stop();
                    return true;
                default:
                    return true;
            }
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            if (source != this) return;
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeWidth(a.dp(2f));
            p.setColor(0x99FFFFFF);
            c.drawCircle(cx, cy, ring, p);
            p.setStyle(android.graphics.Paint.Style.FILL);
            p.setColor(0x88FFFFFF);
            c.drawCircle(cx + fx, cy + fy, a.dp(22f), p);
        }
    }

    static boolean fingerEnabled(GameActivity a) {
        return a.gamePrefs().getBoolean("fingerDrive", false);
    }

    /** The finger drive, every frame while the finger is down: W or S, A or D after the finger and the car's course. */
    private final Runnable drive = new Runnable() {
        @Override public void run() {
            if (fieldPointer < 0) return;
            try {
                GameActivity.nativeVehicle(state);
            } catch (UnsatisfiedLinkError e) {
                state[0] = 0;
            }
            boolean[] want = new boolean[4];  // W, S, A, D
            if (Math.round(state[0]) == 1 && Math.hypot(fx, fy) > dead) {
                float finger = (float) Math.toDegrees(Math.atan2(fx, -fy));  // 0 up, clockwise
                if (!wayChosen) {  // once a touch: the finger ahead goes forward, behind goes back; kept (a sharp
                    wayChosen = true;  // turn of the finger turns the car round, it does not start backing)
                    reverse = Math.abs(wrap(finger - state[1])) > 90;
                }
                float err = wrap((reverse ? finger + 180 : finger) - state[1]);
                want[reverse ? 1 : 0] = true;
                // the turn: begun on a side, held on it until the car points at the finger (no flapping round 180°)
                if (turn == 0 && Math.abs(err) > 6) turn = err > 0 ? 1 : -1;
                else if (turn != 0 && Math.abs(err) <= 6) turn = 0;
                want[3] = turn > 0;
                want[2] = turn < 0;
            } else turn = 0;
            for (int k = 0; k < 4; k++) press(k, want[k]);
            if (source != null) source.postOnAnimation(this);
        }
    };

    /** An angle to -180..180. */
    private static float wrap(float deg) {
        deg %= 360;
        if (deg > 180) deg -= 360;
        if (deg <= -180) deg += 360;
        return deg;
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
        boolean recent = allowed && state[2] >= 0 && state[2] < 5000;
        boolean on = recent && enabled(a) && (kind == 1 || kind == 2);
        if (on) course.setText(Tr.t("курс ") + Math.round(state[1]) % 360 + "°");
        show(on);
        boolean finger = recent && fingerEnabled(a) && kind == 1;  // the finger drive: car and tank
        boolean stickOn = recent && stickEnabled(a) && kind == 1;  // the stick drive: car and tank
        if ((source == field && !finger) || (source == stick && !stickOn)) stop();
        field.setVisibility(finger ? View.VISIBLE : View.GONE);
        stick.setVisibility(stickOn ? View.VISIBLE : View.GONE);
        return on || finger || stickOn;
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
