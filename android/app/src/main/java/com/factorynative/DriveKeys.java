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
    private final FrameLayout box;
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

    /** The driving keys as own Lua keys (null without Lua: the four keys of this class). */
    final CustomKeys custom;
    private static final String[] IDS = {"forward", "back", "left", "right"};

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
        // the keys and the course over the whole screen, each where it was put (DriveEditor), see-through as the keys
        box = new FrameLayout(a);
        box.setClipChildren(false);
        for (TextView t : keys) box.addView(t, new FrameLayout.LayoutParams(1, 1));
        course = new TextView(a);
        course.setTextSize(12);
        course.setTextColor(0xFFFFFFFF);
        course.setShadowLayer(a.dp(2f), 0, a.dp(1f), 0xFF000000);
        box.addView(course, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        overlay.addView(box, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        // with Lua: the driving keys are a layout of own keys (drive.json, the code editor), the four above unused
        if (CustomKeys.available()) {
            custom = new CustomKeys(a);
            overlay.addView(custom.layer, overlay.indexOfChild(box),
                    new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            custom.layer.setVisibility(View.GONE);
            for (TextView t : keys) t.setVisibility(View.GONE);
        } else custom = null;
        box.addOnLayoutChangeListener((v, l, t, r, b2, ol, ot, or, ob) -> {
            if (r - l != or - ol || b2 - t != ob - ot) v.post(this::place);
        });
        box.setVisibility(View.GONE);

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
        overlay.addView(stick, overlay.indexOfChild(box), new FrameLayout.LayoutParams(0, 0, Gravity.BOTTOM | Gravity.START));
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
        external = false;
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
        public boolean hasOverlappingRendering() {
            return false;  // see-through without a layer cut to the zone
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

    // ---- where the keys are: per key its middle (parts of the screen) and its size (dp); defaults as first made

    /** Key i's place {middle x, middle y (0..1 of the screen), width dp, height dp}: saved, or the default. */
    float[] placeOf(int i, int w, int h) {
        String saved = a.gamePrefs().getString("driveKey" + i, null);
        if (saved != null) try {
            String[] p = saved.split(",");
            float kw = Float.parseFloat(p[2]), kh = p.length > 3 ? Float.parseFloat(p[3]) : kw;  // 0.304: one size
            return new float[] {Float.parseFloat(p[0]), Float.parseFloat(p[1]), kw, kh};
        } catch (RuntimeException broken) {
            // the default
        }
        return standardPlace(a, i, w, h);
    }

    /** As first made: forward above back right of the key column; left and right side by side above the gear. */
    static float[] standardPlace(GameActivity a, int i, int w, int h) {
        float s = a.dp(76), g = a.dp(10), x, y;
        switch (i) {
            case 0: x = a.dp(96) + s / 2; y = h - a.dp(16) - s - g - s / 2; break;
            case 1: x = a.dp(96) + s / 2; y = h - a.dp(16) - s / 2; break;
            case 2: x = w - a.dp(16) - s - g - s / 2; y = h - a.dp(72) - s / 2; break;
            default: x = w - a.dp(16) - s / 2; y = h - a.dp(72) - s / 2; break;
        }
        return new float[] {x / Math.max(1, w), y / Math.max(1, h), 76, 76};
    }

    void save(int i, float[] place) {
        a.gamePrefs().edit().putString("driveKey" + i, place[0] + "," + place[1] + "," + place[2] + "," + place[3]).apply();
    }

    static void reset(GameActivity a) {
        android.content.SharedPreferences.Editor e = a.gamePrefs().edit();
        for (int i = 0; i < 4; i++) e.remove("driveKey" + i);
        e.apply();
    }

    /** The keys where they are put; the course above the middle of left and right. */
    void place() {
        int w = box.getWidth(), h = box.getHeight();
        if (w == 0 || h == 0) return;
        for (int i = 0; i < 4; i++) {
            float[] p = placeOf(i, w, h);
            int kw = Math.round(a.dp(p[2])), kh = Math.round(a.dp(p[3]));
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) keys[i].getLayoutParams();
            lp.width = kw;
            lp.height = kh;
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.leftMargin = Math.round(Math.max(0, Math.min(w - kw, p[0] * w - kw / 2f)));
            lp.topMargin = Math.round(Math.max(0, Math.min(h - kh, p[1] * h - kh / 2f)));
            keys[i].setLayoutParams(lp);
        }
        FrameLayout.LayoutParams l2 = (FrameLayout.LayoutParams) keys[2].getLayoutParams(), l3 = (FrameLayout.LayoutParams) keys[3].getLayoutParams();
        FrameLayout.LayoutParams cp = (FrameLayout.LayoutParams) course.getLayoutParams();
        cp.gravity = Gravity.TOP | Gravity.START;
        int mid = (l2.leftMargin + l2.width / 2 + l3.leftMargin + l3.width / 2) / 2;
        cp.leftMargin = Math.max(0, mid - a.dp(24));
        cp.topMargin = Math.max(0, Math.min(l2.topMargin, l3.topMargin) - a.dp(18));
        course.setLayoutParams(cp);
    }

    /** The see-through buttons (gear menu). */
    void setAlpha(float al) {
        box.setAlpha(al);
        if (custom != null) custom.layer.setAlpha(al);
        stick.setAlpha(al);
    }

    static boolean enabled(GameActivity a) {
        return a.gamePrefs().getBoolean("driveKeys", true);
    }

    private void press(int k, boolean on) {
        if (down[k] == on) return;
        down[k] = on;
        if (on) SDLActivity.onNativeKeyDown(codes[k]);
        else SDLActivity.onNativeKeyUp(codes[k]);
        if (custom == null) a.paintKey(keys[k], on);
        else {  // the finger or stick drive: the own key of that way lit, if there still is one
            View v = custom.views.get(IDS[k]);
            if (v != null) a.paintKey(v, on);
        }
    }

    /** The own keys' layout, made once the screen's size is known: saved, else the four where they were put. */
    boolean layoutReady() {
        if (custom == null) return false;
        if (custom.layout != null) return true;
        View screen = (View) box.getParent();  // the overlay: the box itself has no size while hidden (not riding)
        int w = screen.getWidth(), h = screen.getHeight();
        if (w == 0 || h == 0) return false;
        float density = a.getResources().getDisplayMetrics().density;
        float[][] places = new float[4][];
        for (int i = 0; i < 4; i++) {
            float[] p = placeOf(i, w, h);  // middle (parts of the screen), width, height dp
            places[i] = new float[] {Math.round(p[0] * w / density - p[2] / 2), Math.round(p[1] * h / density - p[3] / 2), p[2], p[3]};
        }
        custom.apply(CustomLayout.loadDrive(a, places));
        return true;
    }

    /** "Сбросить" of the code editor: the four first keys again. */
    void resetLayout() {
        if (custom == null) return;
        reset(a);
        custom.layout = null;
        layoutReady();
    }

    /** The own keys shown for their editor (true / false) or as the game wants them (null). */
    private boolean editing;  // the code editor has the own keys (shown or hidden as it wants, also while "Проба")

    void forEditor(Boolean on) {
        if (custom == null) return;
        layoutReady();
        editing = on != null;
        if (on != null) {
            custom.layer.setVisibility(on ? View.VISIBLE : View.GONE);
            custom.layer.setAlpha(1f);
        } else {
            custom.layer.setVisibility(shown ? View.VISIBLE : View.GONE);
            custom.layer.setAlpha(box.getAlpha());
        }
    }

    /** How it drives now (after update): 0 not, 1 the keys, 2 the stick, 3 the finger. */
    int riding;
    private boolean external;  // a profile's part steers now (its stick or the transport element's circle)

    /**
     * A profile's part (view v: the transport element's stick or circle) steers: the finger dx, dy (px) from its middle,
     * no drive within dead px of it. As the stick drive or the finger drive, for as long as that way drives.
     */
    void steer(View v, float dx, float dy, float deadPx) {
        if (source != v) {
            if (fieldPointer >= 0) return;  // another one drives now
            start(v, 0, deadPx);
            external = true;
        }
        dead = deadPx;
        fx = dx;
        fy = dy;
    }

    void steerStop(View v) {
        if (source == v) stop();
    }

    /**
     * Looks at the vehicle (allowed: the standard keys are shown, or a profile with a transport element); way: that
     * element's way to drive (PadProfile.DRIVES, on without the gear menu's switches; the profile's parts drive then,
     * not these keys, field and stick), null: the gear menu's switches. True while driving.
     */
    boolean update(boolean allowed, String way) {
        try {
            GameActivity.nativeVehicle(state);
        } catch (UnsatisfiedLinkError e) {
            state[2] = -1;
        }
        int kind = Math.round(state[0]);
        // a car or tank (1) or a train (2), the game asked lately (5 s: not every frame asks while standing)
        boolean recent = allowed && state[2] >= 0 && state[2] < 5000;
        // the finger drive or the stick drive (car and tank), under the driving keys' switch: only with it on
        boolean any = way != null || enabled(a);
        boolean finger = recent && any && (way != null ? way.equals("FINGER") : fingerEnabled(a)) && kind == 1;
        boolean stickOn = recent && any && (way != null ? way.equals("STICK") : stickEnabled(a)) && !finger && kind == 1;
        // the keys: a train always; a car or tank only when neither the finger nor the stick drives it
        boolean on = recent && any && (kind == 2 || (kind == 1 && !finger && !stickOn));
        riding = on ? 1 : stickOn ? 2 : finger ? 3 : 0;
        boolean mine = way == null;  // a profile: its parts instead of these
        if (on && mine) course.setText(Tr.t("курс ") + Math.round(state[1]) % 360 + "°");
        show(on && mine);
        if ((source == field && !(finger && mine)) || (source == stick && !(stickOn && mine))
                || (external && source != null && (mine || !(finger || stickOn)))) stop();
        field.setVisibility(finger && mine ? View.VISIBLE : View.GONE);
        stick.setVisibility(stickOn && mine ? View.VISIBLE : View.GONE);
        return on || finger || stickOn;
    }

    void show(boolean on) {
        if (on == shown) return;
        shown = on;
        if (!on) for (int i = 0; i < 4; i++) press(i, false);
        box.setVisibility(on ? View.VISIBLE : View.GONE);
        if (custom != null && !editing) {
            if (on) layoutReady();
            else custom.releaseAll();
            custom.layer.setVisibility(on ? View.VISIBLE : View.GONE);
        }
    }

    boolean shown() {
        return shown;
    }
}
