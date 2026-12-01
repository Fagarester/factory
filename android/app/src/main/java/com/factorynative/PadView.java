package com.factorynative;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/**
 * One element of a profile on the screen (PadControls): its own view, so a finger on it never takes the fingers on
 * the game (Android gives a view that holds a finger every further finger inside its bounds). Draws itself in the
 * profile's look and turns its finger into the element's bindings. Rewritten for FNative after the elements of
 * Factory (button, d-pad, stick, trackpad, a row of keys, the wheel, the radial menu); the radial menu's buttons
 * are drawn outside the view (the parent does not clip), its finger follows them there.
 */
final class PadView extends View {
    private static final float STICK_DEAD = 0.15f, DPAD_DEAD = 0.3f;
    private static final long TAP_MS = 250, HYBRID_TAP_MS = 250, RANGE_HOLD_MS = 200, PRESS_MS = 30;

    final PadControls c;
    final PadProfile.Element e;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();
    private PadProfile.Style st;
    float u;  // the size step: 1 % of the screen width
    float halfW, halfH;
    boolean marked;  // the editor's selection

    // the finger
    private int pointer = -1;
    private float lastX, lastY, downX, downY, travel;
    private long downTime;
    private boolean pressed, on;  // on: a toggle button switched on
    private final boolean[] states = new boolean[4];
    // the stick: its knob and the value of mouse moves
    private float knobX, knobY, valX, valY;
    private final Runnable mouseLoop = new Runnable() {
        @Override public void run() {
            if (pointer < 0 || (valX == 0 && valY == 0)) return;
            float k = u * 0.9f * c.profile.cursorSpeed;
            c.moveMouse(valX * k, valY * k);
            postOnAnimation(this);
        }
    };
    // a row of keys
    private float scroll;
    private boolean scrolling, rangeDown;
    private String rangeBinding;
    private final Runnable rangePress = new Runnable() {
        @Override public void run() {
            if (pointer < 0 || scrolling || rangeBinding == null) return;
            c.bind(rangeBinding, true);
            rangeDown = true;
            invalidate();
        }
    };
    // the wheel
    private float wheelAcc, wheelShift, dialAngle, lastAngle, flingV;
    private boolean dialTracking;
    private int half = -1;  // BUTTONS: the held half
    private long lastMoveTime;
    private final Runnable repeat = new Runnable() {
        @Override public void run() {
            if (pointer < 0 || half < 0) return;
            tick(half, 1);
            long held = android.os.SystemClock.uptimeMillis() - downTime;
            postDelayed(this, held > 1200 ? 40 : 130);
        }
    };
    private final Runnable fling = new Runnable() {
        @Override public void run() {
            if (pointer >= 0 || Math.abs(flingV) < u * 0.05f) return;
            wheelMove(flingV);
            flingV *= 0.92f;
            postOnAnimation(this);
        }
    };
    // the radial menu
    boolean open;
    private int hover = -1;
    private boolean openedOnTouch, closedOnTouch;

    PadView(PadControls c, PadProfile.Element e) {
        super(c.a);
        this.c = c;
        this.e = e;
        p.setTextAlign(Paint.Align.CENTER);
    }

    // ---- size and place

    /** The half sizes in pixels for the step u (as Factory's elements, times the scale). */
    void measure(float u) {
        this.u = u;
        float w, h;
        switch (e.type) {
            case "D_PAD": w = h = 7; break;
            case "STICK":
            case "TRACKPAD": w = h = 6; break;
            case "RANGE_BUTTON":
                w = Math.max(2, e.bindings.length) * 2f;
                h = 2;
                if (e.orientation == 1) { float t = w; w = h; h = t; }
                break;
            case "SCROLL_WHEEL":
                switch (e.scrollStyle) {
                    case "DIAL": w = h = 5.5f; break;
                    case "BUTTONS": w = 3; h = 6; break;
                    default: w = 2.5f; h = 8; break;
                }
                if (!e.scrollStyle.equals("DIAL") && e.orientation != 1) { float t = w; w = h; h = t; }
                break;
            case "RADIAL_MENU":
            case "SIDE_DRAWER": w = h = 3; break;
            default:  // BUTTON, CUSTOM_MENU
                switch (e.shape) {
                    case "RECT":
                    case "ROUND_RECT": w = 4; h = 2; break;
                    case "SQUARE": w = h = 2.5f; break;
                    default: w = h = 3; break;
                }
        }
        halfW = w * u * e.scale;
        halfH = h * u * e.scale;
    }

    /** Whether the point (view coordinates) is on the element's shape (a round one is round to touch). */
    boolean hit(float x, float y) {
        if (x < 0 || y < 0 || x > getWidth() || y > getHeight()) return false;
        boolean round = (e.type.equals("BUTTON") && e.shape.equals("CIRCLE")) || e.type.equals("STICK") || e.type.equals("RADIAL_MENU")
                || (e.type.equals("SCROLL_WHEEL") && e.scrollStyle.equals("DIAL"));
        if (!round) return true;
        float dx = x - getWidth() / 2f, dy = y - getHeight() / 2f, rr = Math.min(getWidth(), getHeight()) / 2f;
        return dx * dx + dy * dy <= rr * rr * 1.1f;
    }

    // ---- touches

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (c.editing) return false;
        int i = ev.getActionIndex();
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                if (pointer >= 0 || !hit(ev.getX(i), ev.getY(i))) return pointer >= 0;
                pointer = ev.getPointerId(i);
                down(ev.getX(i), ev.getY(i), ev.getEventTime());
                return true;
            case MotionEvent.ACTION_MOVE: {
                int at = ev.findPointerIndex(pointer);
                if (at >= 0) move(ev.getX(at), ev.getY(at), ev.getEventTime());
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                if (ev.getPointerId(i) == pointer) {
                    up(ev.getX(i), ev.getY(i), ev.getEventTime(), true);
                    pointer = -1;
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (pointer >= 0) cancel();
                return true;
        }
        return true;
    }

    private void down(float x, float y, long t) {
        downX = lastX = x;
        downY = lastY = y;
        downTime = t;
        travel = 0;
        switch (e.type) {
            case "BUTTON":
                if (!e.toggle || !on) c.binds(e.bindings, true);
                pressed = true;
                break;
            case "D_PAD":
            case "STICK":
                knobX = x;
                knobY = y;
                steer(x, y);
                break;
            case "TRACKPAD":
                pressed = true;
                break;
            case "RANGE_BUTTON":
                scrolling = false;
                rangeDown = false;
                rangeBinding = rangeAt(x, y);
                pressed = true;
                postDelayed(rangePress, RANGE_HOLD_MS);
                break;
            case "SCROLL_WHEEL":
                removeCallbacks(fling);
                flingV = 0;
                pressed = true;
                wheelAcc = 0;
                if (e.scrollStyle.equals("BUTTONS")) {
                    half = (e.orientation == 1 ? y < getHeight() / 2f : x < getWidth() / 2f) ? 0 : 1;
                    tick(half, 1);
                    postDelayed(repeat, 350);
                } else if (e.scrollStyle.equals("DIAL")) {
                    dialTracking = false;
                    dial(x, y);
                }
                break;
            case "RADIAL_MENU": {
                boolean center = Math.hypot(x - getWidth() / 2f, y - getHeight() / 2f) < getWidth() / 2f;
                hover = -1;
                openedOnTouch = closedOnTouch = false;
                if (open) {
                    if (center) {
                        setOpen(false);
                        closedOnTouch = true;
                    } else if (!e.trigger.equals("TAP")) hover = sectorAt(x, y);
                } else {
                    setOpen(true);
                    openedOnTouch = true;
                }
                break;
            }
            default:  // a kind this app does not have yet: a tap shows it in the console
                pressed = true;
                c.unsupported(e);
                break;
        }
        invalidate();
    }

    private void move(float x, float y, long t) {
        float dx = x - lastX, dy = y - lastY;
        travel += Math.abs(dx) + Math.abs(dy);
        switch (e.type) {
            case "BUTTON":
                if (e.mouseMoveMode) c.moveMouse(dx * 1.5f * c.profile.cursorSpeed, dy * 1.5f * c.profile.cursorSpeed);
                break;
            case "D_PAD":
            case "STICK":
                steer(x, y);
                break;
            case "TRACKPAD":
                trackpad(dx, dy);
                break;
            case "RANGE_BUTTON": {
                float d = e.orientation == 1 ? dy : dx;
                if (!scrolling && travel > u * 1.5f && !rangeDown) {
                    scrolling = true;
                    removeCallbacks(rangePress);
                }
                if (scrolling) scroll -= d;
                break;
            }
            case "SCROLL_WHEEL":
                if (e.scrollStyle.equals("STRIP")) {
                    float d = -(e.orientation == 1 ? dy : -dx);  // finger up (or right) = up
                    long dt = Math.max(1, t - lastMoveTime);
                    flingV = d * 16f / dt;
                    lastMoveTime = t;
                    wheelMove(d);
                } else if (e.scrollStyle.equals("DIAL")) {
                    dial(x, y);
                }
                break;
            case "RADIAL_MENU":
                if (open && !e.trigger.equals("TAP")) {
                    int h = sectorAt(x, y);
                    if (h != hover) {
                        hover = h;
                        invalidate();
                    }
                }
                break;
            default:
                break;
        }
        lastX = x;
        lastY = y;
    }

    private void up(float x, float y, long t, boolean ok) {
        switch (e.type) {
            case "BUTTON":
                if (e.toggle) {
                    if (on) c.binds(e.bindings, false);
                    on = !on;
                } else c.binds(e.bindings, false);
                pressed = false;
                break;
            case "D_PAD":
            case "STICK":
                letGo();
                break;
            case "TRACKPAD":
                // a short tap without travel: a left click where the cursor is
                if (ok && travel < u * 1.5f && t - downTime < TAP_MS) c.click("MOUSE_LEFT_BUTTON");
                letGo();
                pressed = false;
                break;
            case "RANGE_BUTTON":
                removeCallbacks(rangePress);
                if (rangeDown) c.bind(rangeBinding, false);
                else if (ok && !scrolling && rangeBinding != null) c.click(rangeBinding);
                rangeDown = false;
                pressed = false;
                break;
            case "SCROLL_WHEEL":
                removeCallbacks(repeat);
                half = -1;
                pressed = false;
                if (ok && e.scrollStyle.equals("STRIP") && t - lastMoveTime < 60) postOnAnimation(fling);
                break;
            case "RADIAL_MENU":
                if (ok) radialUp(x, y, t);
                break;
            default:
                pressed = false;
                break;
        }
        invalidate();
    }

    /** Lets go of all it holds and forgets its finger, firing nothing (PadControls.releaseAll). */
    void cancel() {
        removeCallbacks(rangePress);
        removeCallbacks(repeat);
        removeCallbacks(fling);
        removeCallbacks(mouseLoop);
        if (e.type.equals("BUTTON") && (pressed || on)) c.binds(e.bindings, false);
        if (rangeDown) c.bind(rangeBinding, false);
        letGo();
        pressed = on = rangeDown = false;
        half = -1;
        if (open) setOpen(false);
        pointer = -1;
        invalidate();
    }

    private void letGo() {
        for (int i = 0; i < 4; i++) {
            if (states[i]) c.bind(e.binding(i), false);
            states[i] = false;
        }
        valX = valY = 0;
        removeCallbacks(mouseLoop);
    }

    // ---- the stick and the d-pad: four directions (0 up, 1 right, 2 down, 3 left)

    private void steer(float x, float y) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f, rad = getWidth() / 2f;
        float ox = x - cx, oy = y - cy, d = (float) Math.hypot(ox, oy);
        if (d > rad) {
            ox = ox * rad / d;
            oy = oy * rad / d;
        }
        float vx = ox / rad, vy = oy / rad, dead = e.type.equals("STICK") ? STICK_DEAD : DPAD_DEAD;
        knobX = cx + ox;
        knobY = cy + oy;
        boolean[] want = {vy <= -dead, vx >= dead, vy >= dead, vx <= -dead};
        boolean moves = false;
        for (int i = 0; i < 4; i++) {
            String b = e.binding(i);
            if (PadBinding.isMouseMove(b)) {
                moves = true;
                continue;
            }
            if (want[i] != states[i]) c.bind(b, want[i]);
            states[i] = want[i];
        }
        if (moves) {
            boolean was = valX != 0 || valY != 0;
            valX = Math.abs(vx) >= dead ? moveSign(vx > 0 ? 1 : 3) * Math.abs(vx) : 0;
            valY = Math.abs(vy) >= dead ? moveSign(vy > 0 ? 2 : 0) * Math.abs(vy) : 0;
            if (!was && (valX != 0 || valY != 0)) postOnAnimation(mouseLoop);
        }
        invalidate();
    }

    /** The direction a mouse move binding of side i moves along its axis: +1, -1, or 0 (not a move on this axis). */
    private float moveSign(int i) {
        switch (e.binding(i)) {
            case "MOUSE_MOVE_RIGHT":
            case "MOUSE_MOVE_DOWN": return 1;
            case "MOUSE_MOVE_LEFT":
            case "MOUSE_MOVE_UP": return -1;
            default: return 0;
        }
    }

    // ---- the trackpad: mouse moves move the cursor; key bindings are held while the finger goes their way

    private void trackpad(float dx, float dy) {
        boolean keys = false;
        for (int i = 0; i < 4; i++) if (!PadBinding.isMouseMove(e.binding(i)) && !e.binding(i).equals(PadBinding.NONE)) keys = true;
        if (!keys) {
            float k = 1.5f * c.profile.cursorSpeed;
            float sx = Math.abs(dx) > u * 0.4f ? dx * 1.6f : dx, sy = Math.abs(dy) > u * 0.4f ? dy * 1.6f : dy;  // fast = farther
            c.moveMouse(sx * k, sy * k);
            return;
        }
        float min = u * 0.08f;
        boolean[] want = {dy <= -min, dx >= min, dy >= min, dx <= -min};
        for (int i = 0; i < 4; i++) {
            if (want[i] != states[i]) c.bind(e.binding(i), want[i]);
            states[i] = want[i];
        }
    }

    // ---- a row of keys: drag to scroll, tap = the key, hold = the key held

    private int rangeCount() {
        switch (e.range) {
            case "FROM_A_TO_Z": return 26;
            case "FROM_F1_TO_F12": return 12;
            default: return 10;
        }
    }

    private String rangeItem(int i, boolean binding) {
        switch (e.range) {
            case "FROM_A_TO_Z": return (binding ? "KEY_" : "") + (char) ('A' + i);
            case "FROM_F1_TO_F12": return (binding ? "KEY_F" : "F") + (i + 1);
            case "FROM_NP0_TO_NP9": return (binding ? "KEY_KP_" : "Num") + (i + 1) % 10;
            default: return (binding ? "KEY_" : "") + (i + 1) % 10;
        }
    }

    private float cell() {
        return (e.orientation == 1 ? getHeight() : getWidth()) / (float) Math.max(2, e.bindings.length);
    }

    private int rangeIndexAt(float pos) {
        int n = rangeCount();
        int i = (int) Math.floor((pos + scroll) / cell());
        return ((i % n) + n) % n;
    }

    private String rangeAt(float x, float y) {
        return rangeItem(rangeIndexAt(e.orientation == 1 ? y : x), true);
    }

    // ---- the wheel: bindings 0 = up, 1 = down

    private void tick(int which, int n) {
        String b = e.binding(which);
        for (int i = 0; i < Math.min(n, 12); i++) c.tap(b);
    }

    private void wheelMove(float d) {
        wheelShift += d;
        wheelAcc += d;
        float step = u * 2f;
        while (wheelAcc >= step) { tick(0, 1); wheelAcc -= step; }
        while (wheelAcc <= -step) { tick(1, 1); wheelAcc += step; }
        invalidate();
    }

    private void dial(float x, float y) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        if (Math.hypot(x - cx, y - cy) < getWidth() * 0.5f * 0.25f) {
            dialTracking = false;
            return;
        }
        float a = (float) Math.atan2(y - cy, x - cx);
        if (!dialTracking) {
            lastAngle = a;
            dialTracking = true;
            return;
        }
        float d = a - lastAngle;
        if (d > Math.PI) d -= 2 * Math.PI;
        if (d < -Math.PI) d += 2 * Math.PI;
        lastAngle = a;
        dialAngle += d;
        wheelAcc += d;
        float step = (float) Math.toRadians(15);
        while (wheelAcc >= step) { tick(0, 1); wheelAcc -= step; }  // clockwise = up
        while (wheelAcc <= -step) { tick(1, 1); wheelAcc += step; }
        invalidate();
    }

    // ---- the radial menu

    void setOpen(boolean o) {
        if (open == o) return;
        open = o;
        hover = -1;
        c.menuOpened(this, o);
        invalidate();
    }

    private float innerR() {
        float w = getWidth();
        return Math.max(w / 2f + u * 0.25f, (w / 2f + u * 0.5f) * e.radialDistance);
    }

    private float outerR() {
        float w = getWidth(), baseIn = w / 2f + u * 0.5f;
        float baseOut = e.radialStyle.equals("BUBBLES") ? w * 1.5f : w + u * e.scale;
        return innerR() + baseOut - baseIn;
    }

    /** The active sectors: {start degrees clockwise from 12 o'clock, sweep, binding index}. */
    private java.util.List<float[]> sectors() {
        java.util.List<float[]> l = new java.util.ArrayList<>();
        int parts = Math.max(1, e.radialParts);
        float part = 360f / parts;
        int offset = 0;
        for (int i = 0; i < parts && i < e.radialPartCounts.length; i++) {
            int n = Math.max(1, e.radialPartCounts[i]);
            if ((e.radialPartMask & (1 << i)) != 0) {
                float start = (parts == 1 ? 0 : -part / 2 + i * part) + e.radialAngle, sweep = part / n;
                for (int j = 0; j < n; j++) l.add(new float[] {start + j * sweep, sweep, offset + j});
            }
            offset += n;
        }
        return l;
    }

    /** The binding index under the point (view coordinates), or -1. */
    int sectorAt(float x, float y) {
        float dx = x - getWidth() / 2f, dy = y - getHeight() / 2f, d = (float) Math.hypot(dx, dy);
        if (d <= innerR() || d > outerR() + u) return -1;
        float ang = (float) Math.toDegrees(Math.atan2(dy, dx)) + 90f;
        for (float[] s : sectors()) {
            float delta = (((ang - s[0]) % 360) + 360) % 360;
            if (delta < s[1]) return (int) s[2];
        }
        return -1;
    }

    /** A tap on the open menu outside the view (PadControls' catcher): fires the sector or closes. */
    void outsideTap(float x, float y) {
        int s = sectorAt(x, y);
        if (s >= 0 && !e.binding(s).equals(PadBinding.NONE)) fire(s);
        else setOpen(false);
    }

    private void fire(int s) {
        setOpen(false);
        c.tap(e.binding(s));
    }

    private void radialUp(float x, float y, long t) {
        if (!open) return;
        int s = sectorAt(x, y);
        boolean has = s >= 0 && !e.binding(s).equals(PadBinding.NONE);
        hover = -1;
        if (e.trigger.equals("TAP")) {
            if (has) fire(s);
            return;
        }
        if (closedOnTouch) return;
        if (has) fire(s);
        else if (e.trigger.equals("HYBRID")) {
            if (openedOnTouch && t - downTime >= HYBRID_TAP_MS) setOpen(false);  // a quick tap leaves it open
        } else setOpen(false);
    }

    // ---- drawing

    private static int argb(int rgb, float a) {
        return (Math.round(Math.max(0, Math.min(1, a)) * 255) << 24) | (rgb & 0xFFFFFF);
    }

    private int outline() {
        return marked ? 0xFFFF9F1C : argb(st.outlineColor, st.outlineAlpha);
    }

    private int content() {
        return argb(st.contentColor, st.contentAlpha);
    }

    private static final int DARK = 0xFF1E1E1E;

    @Override
    protected void onDraw(Canvas cv) {
        st = PadProfile.Style.resolve(c.profile.style, e.style);
        float sw = u * 0.25f;
        p.setStrokeWidth(sw);
        p.setColorFilter(null);
        p.setShader(null);
        float w = getWidth(), h = getHeight(), cx = w / 2f, cy = h / 2f;
        switch (e.type) {
            case "D_PAD": drawDpad(cv, sw); break;
            case "STICK": drawStick(cv, sw); break;
            case "TRACKPAD":
                r.set(sw / 2, sw / 2, w - sw / 2, h - sw / 2);
                if (pressed) {
                    fill(argb(st.outlineColor, st.outlineAlpha * 0.25f));
                    cv.drawRoundRect(r, u, u, p);
                }
                stroke(outline());
                cv.drawRoundRect(r, u, u, p);
                drawContent(cv, cx, cy, w * 0.5f, h * 0.5f, content(), label());
                break;
            case "RANGE_BUTTON": drawRange(cv, sw); break;
            case "SCROLL_WHEEL": drawWheel(cv, sw); break;
            case "RADIAL_MENU":
                if (open) drawRadial(cv, sw);
                drawButton(cv, sw, "CIRCLE", open || pressed);
                break;
            default: drawButton(cv, sw, e.shape, pressed || on); break;
        }
        if (c.editing && !"BUTTON D_PAD STICK TRACKPAD RANGE_BUTTON SCROLL_WHEEL RADIAL_MENU".contains(e.type)) {
            fill(0xFFFF5050);
            p.setTextSize(u * 1.6f);
            cv.drawText(Tr.t("скоро"), cx, h + u * 1.8f, p);
        }
    }

    private void fill(int color) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
    }

    private void stroke(int color) {
        p.setStyle(Paint.Style.STROKE);
        p.setColor(color);
    }

    /** What a button shows without an icon: its text, else its bindings joined by "+". */
    private String label() {
        if (e.text != null && !e.text.isEmpty()) return e.text;
        StringBuilder sb = new StringBuilder();
        if (e.type.equals("BUTTON")) {
            for (String b : e.bindings) {
                if (b.equals(PadBinding.NONE)) continue;
                if (sb.length() > 0) sb.append('+');
                sb.append(PadBinding.label(b));
            }
        }
        return e.type.equals("BUTTON") ? sb.toString() : e.type.equals("RADIAL_MENU") ? "◎" : "";
    }

    private void drawButton(Canvas cv, float sw, String shape, boolean down) {
        float w = getWidth(), h = getHeight(), cx = w / 2f, cy = h / 2f;
        r.set(sw / 2, sw / 2, w - sw / 2, h - sw / 2);
        boolean outlined = st.showOutline || marked;
        int ink = outline();
        for (int pass = 0; pass < 2; pass++) {
            if (pass == 0) {
                if (!down) continue;
                fill(outlined ? ink : argb(st.outlineColor, st.outlineAlpha * 0.35f));
            } else {
                if (!outlined) continue;
                stroke(ink);
            }
            switch (shape) {
                case "CIRCLE": cv.drawCircle(cx, cy, Math.min(w, h) / 2f - sw / 2, p); break;
                case "RECT": cv.drawRect(r, p); break;
                case "ROUND_RECT": cv.drawRoundRect(r, h / 2f, h / 2f, p); break;
                default: cv.drawRoundRect(r, u * 0.75f * e.scale, u * 0.75f * e.scale, p); break;
            }
        }
        glow(cv, cx, cy, Math.min(w, h) / 2f);
        drawContent(cv, cx, cy, w - sw * 2, h - sw * 2, down && outlined ? DARK : content(), label());
    }

    private void glow(Canvas cv, float cx, float cy, float rad) {
        if (st.glowStrength == null || st.glowStrength <= 0 || rad <= 0) return;
        int a = Math.round(Math.min(1f, st.glowStrength) * 230), col = st.glowColor & 0xFFFFFF;
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF000000);
        p.setShader(new android.graphics.RadialGradient(cx, cy, rad, new int[] {(a << 24) | col, ((a * 2 / 3) << 24) | col, col},
                new float[] {0f, 0.55f, 1f}, android.graphics.Shader.TileMode.CLAMP));
        cv.drawCircle(cx, cy, rad, p);
        p.setShader(null);
    }

    /** The icon (a picture or a drawn sign) or the text, in a box w x h around (cx, cy). */
    private void drawContent(Canvas cv, float cx, float cy, float w, float h, int ink, String text) {
        int id = e.iconId;
        boolean square = e.shape.equals("CIRCLE") || e.shape.equals("SQUARE") || !e.type.equals("BUTTON");
        float margin = u * (square ? 1.3f : 0.7f) * e.scale;
        float half = Math.max(1, (Math.min(w, h) - margin) * 0.5f * e.iconScale);
        if (id > 0 && PadIcons.isSign(id)) {
            drawSign(cv, id, cx, cy, half, ink);
            return;
        }
        Bitmap b = id > 0 ? c.icons.get(id) : null;
        if (b != null) {
            float hw = half, hh = half;
            if (b.getWidth() > b.getHeight()) hh = half * b.getHeight() / b.getWidth();
            else if (b.getHeight() > b.getWidth()) hw = half * b.getWidth() / b.getHeight();
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFFFFFFF);
            if (ink == DARK && (st.iconFilter || st.iconGray)) p.setColorFilter(new android.graphics.PorterDuffColorFilter(DARK, android.graphics.PorterDuff.Mode.SRC_IN));
            else if (st.iconGray) p.setColorFilter(gray());
            else if (st.iconFilter && !c.icons.keepsColors(id)) p.setColorFilter(tint(ink));
            p.setAlpha(ink >>> 24);
            r.set(cx - hw, cy - hh, cx + hw, cy + hh);
            cv.drawBitmap(b, null, r, p);
            p.setColorFilter(null);
            p.setAlpha(255);
            return;
        }
        if (text == null || text.isEmpty()) return;
        fill(ink);
        p.setTextSize(48);
        float fit = 48 * Math.max(1, w - u * 0.6f) / Math.max(1, p.measureText(text));
        p.setTextSize(Math.min(fit, u * 2f * e.scale));
        cv.drawText(text, cx, cy - (p.descent() + p.ascent()) / 2f, p);
    }

    private static android.graphics.ColorFilter gray() {
        float r = 0.299f * 1.15f, g = 0.587f * 1.15f, b = 0.114f * 1.15f;
        return new android.graphics.ColorMatrixColorFilter(new float[] {r, g, b, 0, 12, r, g, b, 0, 12, r, g, b, 0, 12, 0, 0, 0, 1, 0});
    }

    /** The icon in the colour, its light and shade kept: black → 45 % of the colour, mid grey and lighter → all. */
    private static android.graphics.ColorFilter tint(int rgb) {
        float cr = ((rgb >> 16) & 0xFF) / 255f, cg = ((rgb >> 8) & 0xFF) / 255f, cb = (rgb & 0xFF) / 255f;
        float r = 0.299f * 0.9f, g = 0.587f * 0.9f, b = 0.114f * 0.9f, base = 0.45f * 255;
        return new android.graphics.ColorMatrixColorFilter(new float[] {cr * r, cr * g, cr * b, 0, cr * base,
            cg * r, cg * g, cg * b, 0, cg * base, cb * r, cb * g, cb * b, 0, cb * base, 0, 0, 0, 1, 0});
    }

    /** The app's drawn signs (PadIcons.SIGNS) in a square of half size s. */
    private void drawSign(Canvas cv, int id, float cx, float cy, float s, int ink) {
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        float lw = s * 0.16f;
        switch (id) {
            case PadIcons.SIGN_ENTER:
                stroke(ink);
                p.setStrokeWidth(lw);
                path.reset();
                path.moveTo(cx + s * 0.7f, cy - s * 0.6f);
                path.lineTo(cx + s * 0.7f, cy + s * 0.1f);
                path.lineTo(cx - s * 0.5f, cy + s * 0.1f);
                cv.drawPath(path, p);
                fill(ink);
                path.reset();
                path.moveTo(cx - s * 0.85f, cy + s * 0.1f);
                path.lineTo(cx - s * 0.35f, cy - s * 0.35f);
                path.lineTo(cx - s * 0.35f, cy + s * 0.55f);
                path.close();
                cv.drawPath(path, p);
                break;
            case PadIcons.SIGN_MENU:
                stroke(ink);
                p.setStrokeWidth(lw * 1.2f);
                for (int i = -1; i <= 1; i++) cv.drawLine(cx - s * 0.7f, cy + i * s * 0.5f, cx + s * 0.7f, cy + i * s * 0.5f, p);
                break;
            default: {  // the mouse, its pressed part filled
                float mw = s * 0.62f, mh = s * 0.95f;
                r.set(cx - mw, cy - mh, cx + mw, cy + mh);
                fill(ink);
                cv.save();
                cv.clipRect(id == PadIcons.SIGN_MOUSE_RIGHT ? cx : cx - mw, cy - mh, id == PadIcons.SIGN_MOUSE_LEFT ? cx : cx + mw, cy - mh * 0.1f);
                if (id != PadIcons.SIGN_MOUSE_MIDDLE) cv.drawRoundRect(r, mw, mw * 0.9f, p);
                cv.restore();
                stroke(ink);
                p.setStrokeWidth(lw * 0.8f);
                cv.drawRoundRect(r, mw, mw * 0.9f, p);
                cv.drawLine(cx - mw, cy - mh * 0.1f, cx + mw, cy - mh * 0.1f, p);
                cv.drawLine(cx, cy - mh, cx, cy - mh * 0.1f, p);
                if (id == PadIcons.SIGN_MOUSE_MIDDLE) {
                    fill(ink);
                    cv.drawRoundRect(cx - mw * 0.2f, cy - mh * 0.75f, cx + mw * 0.2f, cy - mh * 0.3f, mw * 0.2f, mw * 0.2f, p);
                }
                break;
            }
        }
        p.setStrokeWidth(u * 0.25f);
        p.setStrokeCap(Paint.Cap.BUTT);
    }

    private void drawDpad(Canvas cv, float sw) {
        float w = getWidth(), h = getHeight(), cx = w / 2f, cy = h / 2f, s = u * e.scale;
        float ox = 2 * s, oy = 3 * s, st0 = s, l = sw / 2, t = sw / 2, rt = w - sw / 2, b = h - sw / 2;
        Path[] arms = new Path[4];
        for (int i = 0; i < 4; i++) arms[i] = new Path();
        arms[0].moveTo(cx, cy - st0); arms[0].lineTo(cx - ox, cy - oy); arms[0].lineTo(cx - ox, t); arms[0].lineTo(cx + ox, t); arms[0].lineTo(cx + ox, cy - oy);
        arms[1].moveTo(cx + st0, cy); arms[1].lineTo(cx + oy, cy - ox); arms[1].lineTo(rt, cy - ox); arms[1].lineTo(rt, cy + ox); arms[1].lineTo(cx + oy, cy + ox);
        arms[2].moveTo(cx, cy + st0); arms[2].lineTo(cx - ox, cy + oy); arms[2].lineTo(cx - ox, b); arms[2].lineTo(cx + ox, b); arms[2].lineTo(cx + ox, cy + oy);
        arms[3].moveTo(cx - st0, cy); arms[3].lineTo(cx - oy, cy - ox); arms[3].lineTo(l, cy - ox); arms[3].lineTo(l, cy + ox); arms[3].lineTo(cx - oy, cy + ox);
        for (int i = 0; i < 4; i++) {
            arms[i].close();
            if (states[i]) {
                fill(outline());
                cv.drawPath(arms[i], p);
            }
            stroke(outline());
            cv.drawPath(arms[i], p);
        }
    }

    private void drawStick(Canvas cv, float sw) {
        float w = getWidth(), cx = w / 2f, cy = getHeight() / 2f, rad = w / 2f - sw / 2;
        stroke(outline());
        cv.drawCircle(cx, cy, rad, p);
        float kx = pointer >= 0 ? knobX : cx, ky = pointer >= 0 ? knobY : cy, kr = rad * 0.42f;
        if (pointer >= 0) {
            fill(outline());
            cv.drawCircle(kx, ky, kr, p);
        } else {
            stroke(outline());
            cv.drawCircle(kx, ky, kr, p);
        }
    }

    private void drawRange(Canvas cv, float sw) {
        float w = getWidth(), h = getHeight(), rad = u * 0.75f * e.scale, cellSize = cell();
        boolean vert = e.orientation == 1;
        r.set(sw / 2, sw / 2, w - sw / 2, h - sw / 2);
        stroke(outline());
        cv.drawRoundRect(r, rad, rad, p);
        cv.save();
        path.reset();
        path.addRoundRect(r, rad, rad, Path.Direction.CW);
        cv.clipPath(path);
        int n = rangeCount(), first = (int) Math.floor(scroll / cellSize);
        float start = first * cellSize - scroll;
        for (int k = 0; k <= Math.max(2, e.bindings.length); k++) {
            int idx = (((first + k) % n) + n) % n;
            float a0 = start + k * cellSize;
            String item = rangeItem(idx, true);
            boolean down = pressed && !scrolling && item.equals(rangeBinding);
            if (vert) r.set(0, a0, w, a0 + cellSize);
            else r.set(a0, 0, a0 + cellSize, h);
            if (down) {
                fill(outline());
                cv.drawRect(r, p);
            }
            if (k > 0) {
                stroke(outline());
                if (vert) cv.drawLine(0, a0, w, a0, p);
                else cv.drawLine(a0, 0, a0, h, p);
            }
            fill(down ? DARK : content());
            String t = rangeItem(idx, false);
            p.setTextSize(48);
            float fit = 48 * (Math.min(r.width(), r.height() * 1.6f) - sw * 2) / Math.max(1, p.measureText(t));
            p.setTextSize(Math.min(fit, u * 2f * e.scale));
            cv.drawText(t, r.centerX(), r.centerY() - (p.descent() + p.ascent()) / 2f, p);
        }
        cv.restore();
    }

    private void drawWheel(Canvas cv, float sw) {
        float w = getWidth(), h = getHeight(), cx = w / 2f, cy = h / 2f;
        boolean vert = e.orientation == 1;
        switch (e.scrollStyle) {
            case "DIAL": {
                float rad = w / 2f - sw / 2;
                if (pressed) {
                    fill(argb(st.outlineColor, st.outlineAlpha * 0.2f));
                    cv.drawCircle(cx, cy, rad, p);
                }
                stroke(outline());
                cv.drawCircle(cx, cy, rad, p);
                for (int i = 0; i < 12; i++) {
                    double a = dialAngle + i * Math.PI / 6;
                    float c1 = (float) Math.cos(a), s1 = (float) Math.sin(a);
                    cv.drawLine(cx + c1 * rad * 0.72f, cy + s1 * rad * 0.72f, cx + c1 * rad * 0.9f, cy + s1 * rad * 0.9f, p);
                }
                fill(outline());
                double a = dialAngle - Math.PI / 2;
                cv.drawCircle(cx + (float) Math.cos(a) * rad * 0.5f, cy + (float) Math.sin(a) * rad * 0.5f, u * 0.7f * e.scale, p);
                break;
            }
            case "BUTTONS": {
                r.set(sw / 2, sw / 2, w - sw / 2, h - sw / 2);
                for (int i = 0; i < 2; i++) {
                    RectF hr = vert ? new RectF(r.left, i == 0 ? r.top : cy, r.right, i == 0 ? cy : r.bottom)
                            : new RectF(i == 0 ? r.left : cx, r.top, i == 0 ? cx : r.right, r.bottom);
                    if (half == i) {
                        fill(outline());
                        cv.drawRoundRect(hr, u, u, p);
                    }
                    stroke(outline());
                    cv.drawRoundRect(hr, u, u, p);
                    fill(half == i ? DARK : content());
                    String t = vert ? (i == 0 ? "▲" : "▼") : (i == 0 ? "◀" : "▶");
                    p.setTextSize(u * 2.2f * e.scale);
                    cv.drawText(t, hr.centerX(), hr.centerY() - (p.descent() + p.ascent()) / 2f, p);
                }
                break;
            }
            default: {  // STRIP: notches that run with the finger
                r.set(sw / 2, sw / 2, w - sw / 2, h - sw / 2);
                float rad = Math.min(w, h) / 2f;
                if (pressed) {
                    fill(argb(st.outlineColor, st.outlineAlpha * 0.2f));
                    cv.drawRoundRect(r, rad, rad, p);
                }
                stroke(outline());
                cv.drawRoundRect(r, rad, rad, p);
                cv.save();
                path.reset();
                path.addRoundRect(r, rad, rad, Path.Direction.CW);
                cv.clipPath(path);
                float step = u * 2f, len = vert ? h : w, across = vert ? w : h;
                float shift = ((vert ? -wheelShift : wheelShift) % step + step) % step;
                for (float at = shift - step; at < len + step; at += step) {
                    float edge = Math.abs(at - len / 2f) / (len / 2f);  // fainter to the ends: a drum
                    stroke(argb(st.outlineColor, st.outlineAlpha * Math.max(0.15f, 1f - edge)));
                    if (vert) cv.drawLine(across * 0.25f, at, across * 0.75f, at, p);
                    else cv.drawLine(at, across * 0.25f, at, across * 0.75f, p);
                }
                cv.restore();
                break;
            }
        }
    }

    private void drawRadial(Canvas cv, float sw) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f, in = innerR(), out = outerR();
        boolean bubbles = e.radialStyle.equals("BUBBLES");
        for (float[] s : sectors()) {
            int idx = (int) s[2];
            boolean hov = idx == hover;
            float mid = (float) Math.toRadians(s[0] + s[1] / 2 - 90), ring = (in + out) / 2f;
            float lx = cx + (float) Math.cos(mid) * ring, ly = cy + (float) Math.sin(mid) * ring, room;
            if (bubbles) {
                float halfSweep = (float) Math.toRadians(Math.min(s[1], 180f) / 2);
                float br = Math.min((out - in) * 0.45f, (float) (ring * Math.sin(halfSweep) * 0.88f));
                if (hov) fill(outline()); else fill(argb(0, 0.45f));
                cv.drawCircle(lx, ly, br, p);
                stroke(outline());
                cv.drawCircle(lx, ly, br, p);
                room = br * 1.5f;
            } else {
                float start = s[0] - 90, margin = Math.min(2f, s[1] * 0.2f), inMargin = Math.min(margin * out / in, s[1] * 0.3f);
                path.reset();
                path.arcTo(new RectF(cx - out, cy - out, cx + out, cy + out), start + margin, s[1] - margin * 2);
                path.arcTo(new RectF(cx - in, cy - in, cx + in, cy + in), start + s[1] - inMargin, -(s[1] - inMargin * 2));
                path.close();
                if (hov) fill(outline()); else fill(argb(0, 0.45f));
                cv.drawPath(path, p);
                stroke(outline());
                cv.drawPath(path, p);
                room = Math.min(out - in, (float) (ring * Math.toRadians(s[1]))) * 0.85f;
            }
            String t = PadBinding.label(e.binding(idx));
            if (t.isEmpty()) continue;
            fill(hov ? DARK : content());
            p.setTextSize(48);
            p.setTextSize(Math.min(48 * room / Math.max(1, p.measureText(t)), u * 2f * e.scale));
            cv.drawText(t, lx, ly - (p.descent() + p.ascent()) / 2f, p);
        }
    }
}
