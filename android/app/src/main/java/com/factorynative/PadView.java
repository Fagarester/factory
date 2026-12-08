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

    /** The half sizes in pixels for the step u (as Factory's elements, times the scale); sw, sh: the screen. */
    void measure(float u, int sw, int sh) {
        this.u = u;
        if (e.type.equals("SIDE_DRAWER")) {
            measureDrawer(sw, sh);
            return;
        }
        if (e.type.equals("STICK")) {  // the view is the stick's zone: a touch there puts the stick under the finger
            halfW = Math.max(u, e.zoneW * sw / 2f);
            halfH = Math.max(u, e.zoneH * sh / 2f);
            return;
        }
        float w, h;
        switch (e.type) {
            case "D_PAD": w = h = 7; break;
            case "TRACKPAD": w = h = 6; break;
            case "RANGE_BUTTON":
                w = Math.max(2, e.bindings.length) * 2f;
                h = 2;
                if (e.orientation == 1) { float t = w; w = h; h = t; }
                break;
            case "RADIAL_MENU": w = h = 3; break;
            case "VEHICLE": w = h = e.drive.equals("FINGER") ? 7.5f : 3; break;  // the finger's circle: about a coin
            default: {  // BUTTON, CUSTOM_MENU, SCROLL_WHEEL: the look's form at rest, turned; the view holds it
                PadProfile.Layer t = e.look.rest;
                if (e.type.equals("SCROLL_WHEEL")) e.orientation = t.aspect <= 1 ? 1 : 0;  // a high strip runs up and down
                float sq = (float) Math.sqrt(Math.max(0.25f, Math.min(4f, t.aspect)));
                float hw = e.look.base * u * e.scale * sq * t.scale, hh = e.look.base * u * e.scale / sq * t.scale;
                double ang = Math.toRadians(t.rotation);
                float c = (float) Math.abs(Math.cos(ang)), si = (float) Math.abs(Math.sin(ang));
                halfW = hw * c + hh * si;
                halfH = hw * si + hh * c;
                return;
            }
        }
        halfW = w * u * e.scale;
        halfH = h * u * e.scale;
    }

    // ---- the look of a button (PadProfile.Look): layers, each a rounded square turned, flattened or stretched,
    //      with fill, line, neon, effect and an idle animation; a press grows or shrinks a layer, or morphs it into
    //      another layer's look

    private final Path shapePath = new Path();
    private final android.graphics.Matrix turn = new android.graphics.Matrix();

    private boolean looked() {
        return e.type.equals("BUTTON") || e.type.equals("CUSTOM_MENU") || e.type.equals("SCROLL_WHEEL");
    }

    /** One drawn state of a layer: what a press and an animation make of it, or a mix of two layers (a morph). */
    private static final class V {
        float corner, rot, aspect, scale, alpha, lineA, neonA, neonSize, fxA, fxStrength, fxSize, fx2A, fx2Strength, fx2Size, wave, waveA;
        int color, color2, lineColor, lineColor2, neonColor, fxColor, fx2Color, pressColor;
        float lineA2, alpha2, gradIn, gradOut;
        float pressA;
        boolean line, neonOver;
        String fx = "NONE", fx2 = "NONE";
    }

    /** A state (PadProfile.Look.rest or pressed) as drawn. */
    private V state(PadProfile.Layer y) {
        V v = new V();
        v.corner = Math.max(0, Math.min(1, y.corner));
        v.rot = y.rotation;
        v.aspect = Math.max(0.25f, Math.min(4f, y.aspect));
        v.scale = y.scale;
        v.color = y.color;
        v.alpha = y.alpha;
        // a plain fill is a gradient of one colour: so a plain and a gradient state flow into each other
        v.color2 = y.fillGrad ? y.color2 : y.color;
        v.alpha2 = y.fillGrad ? y.alpha2 : y.alpha;
        v.gradIn = y.gradIn;
        v.gradOut = y.gradOut;
        v.line = y.line && (st.showOutline || y.lineColor >= 0);
        v.lineColor = y.lineColor >= 0 ? y.lineColor : st.outlineColor;
        v.lineA = y.lineColor >= 0 ? y.lineAlpha : st.outlineAlpha;
        // a plain line is a gradient of one colour: so a plain and a gradient state flow into each other
        v.lineColor2 = v.lineColor;  // the line is one colour (its gradient of 0.237-0.239 is no more)
        v.lineA2 = v.lineA;
        v.neonA = y.neon ? 1f : 0f;
        v.neonColor = y.neonColor;
        v.neonSize = y.neonSize;
        v.neonOver = y.neonOver;
        v.fx = y.fx;
        v.fxA = 1f;
        v.fxStrength = y.fxStrength;
        v.fxSize = y.fxSize;
        v.fxColor = y.fxColor;
        v.wave = -1;
        return v;
    }

    private static float mix(float a, float b, float k) {
        return a + (b - a) * k;
    }

    private static int mixColor(int a, int b, float k) {
        int r = Math.round(mix((a >> 16) & 0xFF, (b >> 16) & 0xFF, k)), g = Math.round(mix((a >> 8) & 0xFF, (b >> 8) & 0xFF, k)),
                bl = Math.round(mix(a & 0xFF, b & 0xFF, k));
        return (r << 16) | (g << 8) | bl;
    }

    /**
     * State a flowing into state b by k: the form, the colours and the glow mix; two different effects cross-fade. A
     * part unseen in one state (no fill, no line, no neon) takes its colour wholly from the other one, so an unseen
     * colour (a default) never tints the flow.
     */
    private static V morph(V a, V b, float k) {
        V v = new V();
        v.corner = mix(a.corner, b.corner, k);
        v.rot = a.rot + (b.rot - a.rot) * k;  // all the way: 0 → 360 is a whole turn clockwise, minus turns back
        v.aspect = (float) Math.exp(mix((float) Math.log(a.aspect), (float) Math.log(b.aspect), k));
        v.scale = mix(a.scale, b.scale, k);
        boolean fillA = a.alpha > 0.001f || a.alpha2 > 0.001f, fillB = b.alpha > 0.001f || b.alpha2 > 0.001f;
        v.color = fillA && fillB ? mixColor(a.color, b.color, k) : fillA ? a.color : b.color;
        v.color2 = fillA && fillB ? mixColor(a.color2, b.color2, k) : fillA ? a.color2 : b.color2;
        v.alpha = mix(a.alpha, b.alpha, k);
        v.alpha2 = mix(a.alpha2, b.alpha2, k);
        v.gradIn = mix(a.gradIn, b.gradIn, k);
        v.gradOut = mix(a.gradOut, b.gradOut, k);
        float la = a.line ? a.lineA : 0, lb = b.line ? b.lineA : 0, la2 = a.line ? a.lineA2 : 0, lb2 = b.line ? b.lineA2 : 0;
        v.line = a.line || b.line;
        boolean lineA = la > 0.001f || la2 > 0.001f, lineB = lb > 0.001f || lb2 > 0.001f;
        v.lineColor = lineA && lineB ? mixColor(a.lineColor, b.lineColor, k) : lineA ? a.lineColor : b.lineColor;
        v.lineColor2 = lineA && lineB ? mixColor(a.lineColor2, b.lineColor2, k) : lineA ? a.lineColor2 : b.lineColor2;
        v.lineA = mix(la, lb, k);
        v.lineA2 = mix(la2, lb2, k);
        boolean both = seen(a.neonA, b.neonA);
        v.neonColor = both ? mixColor(a.neonColor, b.neonColor, k) : a.neonA > 0 ? a.neonColor : b.neonColor;
        v.neonSize = both ? mix(a.neonSize, b.neonSize, k) : a.neonA > 0 ? a.neonSize : b.neonSize;
        v.neonA = mix(a.neonA, b.neonA, k);
        v.neonOver = both ? (k < 0.5f ? a.neonOver : b.neonOver) : a.neonA > 0 ? a.neonOver : b.neonOver;
        if (a.fx.equals(b.fx)) {
            v.fx = a.fx;
            v.fxA = 1;
            v.fxStrength = mix(a.fxStrength, b.fxStrength, k);
            v.fxSize = mix(a.fxSize, b.fxSize, k);
            v.fxColor = mixColor(a.fxColor, b.fxColor, k);
        } else {  // NONE on one side: the other one fades in or out in its own colour
            v.fx = a.fx;
            v.fxA = 1 - k;
            v.fxStrength = a.fxStrength;
            v.fxSize = a.fxSize;
            v.fxColor = a.fxColor;
            v.fx2 = b.fx;
            v.fx2A = k;
            v.fx2Strength = b.fxStrength;
            v.fx2Size = b.fxSize;
            v.fx2Color = b.fxColor;
        }
        v.wave = -1;
        return v;
    }

    /** Both sides seen (a colour to mix from): else the seen side's colour is used alone. */
    private static boolean seen(float a, float b) {
        return a > 0.001f && b > 0.001f;
    }

    // where a state is drawn: its centre, its base half size, an aspect of the place (a drawer's panel) or NaN: its own
    private float ox, oy, ob, oAspect = Float.NaN;

    private void at(float cx, float cy, float base) {
        ox = cx;
        oy = cy;
        ob = base;
        oAspect = Float.NaN;
    }

    /** The element's own place: the view's centre, its look's size. */
    private void atHome() {
        at(getWidth() / 2f, getHeight() / 2f, e.look.base * u * e.scale);
    }

    private float halfW(V v) {
        float a = Float.isNaN(oAspect) ? v.aspect : oAspect;
        return ob * (float) Math.sqrt(a) * v.scale;
    }

    private float halfH(V v) {
        float a = Float.isNaN(oAspect) ? v.aspect : oAspect;
        return ob / (float) Math.sqrt(a) * v.scale;
    }

    /** The form of a state around the place set by at(). */
    private Path form(V v, Path out) {
        float cx = ox, cy = oy, hw = halfW(v), hh = halfH(v);
        float rad = v.corner * Math.min(hw, hh);
        out.reset();
        out.addRoundRect(cx - hw, cy - hh, cx + hw, cy + hh, rad, rad, Path.Direction.CW);
        if (v.rot != 0) {
            turn.setRotate(v.rot, cx, cy);
            out.transform(turn);
        }
        return out;
    }

    private boolean onForm(float x, float y) {
        atHome();
        V v = state(e.look.rest);
        v.scale *= 1.08f;  // a little bigger: edges are easy to touch
        android.graphics.Region rg = new android.graphics.Region(), clip = new android.graphics.Region(0, 0,
                Math.max(1, getWidth()), Math.max(1, getHeight()));
        rg.setPath(form(v, shapePath), clip);
        return rg.contains(Math.round(x), Math.round(y));
    }

    // how far the press is now (0 let go … 1 pressed): sizes, glows and morphs follow it, smoothly
    private float pressK;
    private long pressAt;
    private final Runnable pressAnim = new Runnable() {
        @Override public void run() {
            float target = pressTarget();
            long now = android.os.SystemClock.uptimeMillis();
            float step = Math.min(1f, (now - pressAt) / (float) Math.max(30, e.look.morphMs));
            pressAt = now;
            pressK = Math.abs(target - pressK) <= step ? target : pressK + Math.signum(target - pressK) * step;
            invalidate();
            if (pressK != target) postOnAnimation(this);
        }
    };

    /** The editor's "Тест": the selected element drawn pressed. */
    boolean testDown;

    private boolean shownDown() {
        return pressed || on || (e.type.equals("CUSTOM_MENU") && rootOpen) || (c.editing && testDown);
    }

    private float pressTarget() {
        return shownDown() ? 1f : 0f;
    }

    void setTest(boolean down) {
        testDown = down;
        pressLook();
        invalidate();
    }

    private void pressLook() {
        if (!looked()) return;
        pressAt = android.os.SystemClock.uptimeMillis();
        removeCallbacks(pressAnim);
        postOnAnimation(pressAnim);
    }

    private final java.util.Map<Integer, android.graphics.BlurMaskFilter> blurs = new java.util.HashMap<>();

    private android.graphics.BlurMaskFilter blur(float radius, android.graphics.BlurMaskFilter.Blur kind) {
        int key = Math.max(1, Math.round(radius)) * 4 + kind.ordinal();
        android.graphics.BlurMaskFilter f = blurs.get(key);
        if (f == null) blurs.put(key, f = new android.graphics.BlurMaskFilter(Math.max(1, Math.round(radius)), kind));
        return f;
    }

    /** Neon along the path: only the glow (a blurred wide line); the line itself is the "Контур" one. */
    private void neon(Canvas cv, Path path, V v) {
        if (v.neonA <= 0.01f) return;
        float s = Math.max(0.05f, Math.min(1, v.neonSize));
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(argb(v.neonColor, v.neonA));
        p.setStrokeWidth(u * (0.4f + s * 1.2f));
        p.setMaskFilter(blur(u * (0.6f + s * 2.6f), android.graphics.BlurMaskFilter.Blur.NORMAL));
        cv.drawPath(path, p);
        cv.drawPath(path, p);
        p.setMaskFilter(null);
        p.setStrokeWidth(u * 0.25f);
    }

    /** An effect at weight w: bloom (a soft light around the shape) or a gradient fill. */
    private void effect(Canvas cv, Path path, String fx, float w, float strength, float size, int fxColor, V v, float k) {
        if (w <= 0.01f || fx.equals("NONE")) return;
        float s = Math.max(0, Math.min(1, strength));
        if (fx.equals("BLOOM")) {  // light inside the shape: bright in the middle, fading to the edges, added as light
            RectF b = new RectF();
            path.computeBounds(b, true);
            float a = Math.min(1f, w * (0.45f + 0.45f * k) * (0.4f + 0.6f * s));
            float reach = Math.max(1, Math.max(b.width(), b.height()) / 2 * (0.55f + 0.65f * s));
            int c0 = argb(fxColor, a), c1 = argb(fxColor, a * 0.45f), c2 = fxColor & 0xFFFFFF;
            cv.save();
            cv.clipPath(path);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFFFFFFF);
            p.setShader(new android.graphics.RadialGradient(b.centerX(), b.centerY(), reach, new int[] {c0, c1, c2},
                    new float[] {0f, 0.45f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            p.setBlendMode(android.graphics.BlendMode.SCREEN);
            cv.drawPath(path, p);
            p.setBlendMode(null);
            p.setShader(null);
            cv.restore();
        } else if (fx.equals("BEVEL") || fx.equals("INSET")) {
            // the game's button edge along the form (gui-new.png's button: light top rows, sides darker towards the
            // edge, a dark bottom; pressed: dark top and sides): blurred lines of the outline inside it, moved
            RectF b = new RectF();
            path.computeBounds(b, true);
            float d = Math.max(1f, Math.min(b.width(), b.height()) * (0.015f + 0.125f * Math.max(0, Math.min(1, size)))), a = Math.min(1f, w * (0.35f + 0.65f * s));
            boolean raised = fx.equals("BEVEL");
            float oldW = p.getStrokeWidth();
            cv.save();
            cv.clipPath(path);
            p.setStyle(Paint.Style.STROKE);
            p.setShader(null);
            // the top: light (raised) or shade (pressed in) — the outline moved down, its top line comes inside
            p.setStrokeWidth(d * 1.6f);
            p.setMaskFilter(blur(d * 0.7f, android.graphics.BlurMaskFilter.Blur.NORMAL));
            p.setColor(raised ? argb(0xFFFFFF, a * 0.5f) : argb(0x000000, a * 0.6f));
            cv.save();
            cv.translate(0, d * 1.1f);
            cv.drawPath(path, p);
            cv.restore();
            if (raised) {  // the bottom: dark (the outline moved up)
                p.setColor(argb(0x000000, a * 0.75f));
                cv.save();
                cv.translate(0, -d * 1.1f);
                cv.drawPath(path, p);
                cv.restore();
            }
            // all round: darker towards the edge
            p.setStrokeWidth(d * 3f);
            p.setMaskFilter(blur(d * 1.4f, android.graphics.BlurMaskFilter.Blur.NORMAL));
            p.setColor(argb(0x000000, a * (raised ? 0.35f : 0.5f)));
            cv.drawPath(path, p);
            p.setMaskFilter(null);
            p.setStrokeWidth(oldW);
            p.setStyle(Paint.Style.FILL);
            cv.restore();
        } else if (fx.startsWith("GRADIENT")) {
            RectF b = new RectF();
            path.computeBounds(b, true);
            float fa = Math.max(v.alpha, 0.25f + 0.5f * k) * w;
            int c0 = argb(v.color, fa), c1 = argb(fxColor, fa * (0.4f + 0.6f * s));
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFFFFFFF);
            p.setShader(fx.equals("GRADIENT_R")
                    ? new android.graphics.RadialGradient(b.centerX(), b.centerY(), Math.max(1, Math.max(b.width(), b.height()) / 2),
                            c0, c1, android.graphics.Shader.TileMode.CLAMP)
                    : new android.graphics.LinearGradient(0, b.top, 0, b.bottom, c0, c1, android.graphics.Shader.TileMode.CLAMP));
            cv.drawPath(path, p);
            p.setShader(null);
        }
    }

    /** Effects drawn over the fill (light or shade on it); the gradients are the fill. */
    private static boolean over(String fx) {
        return fx.equals("BLOOM") || fx.equals("BEVEL") || fx.equals("INSET");
    }

    /** A state drawn: neon under, a gradient fill or the fill, the bloom, the line, neon over. */
    private void drawState(Canvas cv, V v, float k) {
        Path fp = form(v, new Path());
        if (!v.neonOver) neon(cv, fp, v);
        // gradients are the fill (under), the bloom is light inside it (over the fill)
        if (!over(v.fx)) effect(cv, fp, v.fx, v.fxA, v.fxStrength, v.fxSize, v.fxColor, v, k);
        if (!over(v.fx2)) effect(cv, fp, v.fx2, v.fx2A, v.fx2Strength, v.fx2Size, v.fx2Color, v, k);
        boolean gradient = (v.fx.startsWith("GRADIENT") && v.fxA > 0.5f) || (v.fx2.startsWith("GRADIENT") && v.fx2A > 0.5f);
        if ((v.alpha > 0 || v.alpha2 > 0) && !gradient) {
            fill(argb(v.color, v.alpha));
            int c1 = argb(v.color, v.alpha), c2 = argb(v.color2, v.alpha2);
            if (c1 != c2) {  // from the centre (colour 1) out to the edge (colour 2): rings stretched to the form
                float hw = halfW(v), hh = halfH(v);
                // the centre colour solid out to gradIn, the edge colour solid in from 1 - gradOut, a blend between
                float in = Math.max(0, Math.min(1, v.gradIn)), out = Math.max(in, Math.min(1, 1 - v.gradOut));
                android.graphics.RadialGradient g = new android.graphics.RadialGradient(0, 0, 1, new int[] {c1, c1, c2, c2},
                        new float[] {0, in, out, 1}, android.graphics.Shader.TileMode.CLAMP);
                android.graphics.Matrix m = new android.graphics.Matrix();
                m.setScale(Math.max(1, hw), Math.max(1, hh));
                m.postRotate(v.rot);
                m.postTranslate(ox, oy);
                g.setLocalMatrix(m);
                p.setColor(0xFFFFFFFF);
                p.setShader(g);
            }
            cv.drawPath(fp, p);
            p.setShader(null);
        }
        if (over(v.fx)) effect(cv, fp, v.fx, v.fxA, v.fxStrength, v.fxSize, v.fxColor, v, k);
        if (over(v.fx2)) effect(cv, fp, v.fx2, v.fx2A, v.fx2Strength, v.fx2Size, v.fx2Color, v, k);
        if (v.line && (v.lineA > 0.01f || v.lineA2 > 0.01f)) {
            stroke(argb(v.lineColor, v.lineA));
            p.setStrokeWidth(u * 0.25f);
            int c1 = argb(v.lineColor, v.lineA), c2 = argb(v.lineColor2, v.lineA2);
            if (c1 != c2) {  // round the shape: colour 1 at the top, colour 2 at the bottom, and back (no seam)
                android.graphics.SweepGradient g = new android.graphics.SweepGradient(ox, oy, new int[] {c1, c2, c1}, null);
                turn.setRotate(v.rot - 90, ox, oy);
                g.setLocalMatrix(turn);
                p.setColor(0xFFFFFFFF);
                p.setShader(g);
            }
            cv.drawPath(fp, p);
            p.setShader(null);
        }
        if (v.wave >= 0 && v.wave <= 1 && v.waveA > 0) {  // a band of light across the shape, moving
            RectF b = new RectF();
            fp.computeBounds(b, true);
            float x = b.left - b.width() * 0.3f + b.width() * 1.6f * v.wave;
            int mid = Math.round(0xCC * v.waveA) << 24 | 0xFFFFFF;
            cv.save();
            cv.clipPath(fp);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFFFFFFF);
            p.setShader(new android.graphics.LinearGradient(x - b.width() * 0.25f, b.top, x + b.width() * 0.25f, b.bottom,
                    new int[] {0x00FFFFFF, mid, 0x00FFFFFF}, null, android.graphics.Shader.TileMode.CLAMP));
            cv.drawPath(fp, p);
            p.setShader(null);
            cv.restore();
        }
        if (v.neonOver) neon(cv, fp, v);
    }

    /** The element as a button: its look at its place, its label. */
    private void drawLooked(Canvas cv, float sw, boolean down) {
        drawFace(cv, e, getWidth() / 2f, getHeight() / 2f, e.look.base * u * e.scale, pressK, sw);
    }

    /** The two states of a part (rest into pressed by k) drawn at (cx, cy) with base half size b. */
    private V drawPart(Canvas cv, PadProfile.Layer rest, PadProfile.Layer pressed, float k, float cx, float cy, float b) {
        at(cx, cy, b);
        V r = state(rest), v = k <= 0 ? r : morph(r, state(pressed), k);
        drawState(cv, v, k);
        return v;
    }

    /** A button face (an element, or a button of an own menu): background, form, its label, at (cx, cy), base b. */
    private void drawFace(Canvas cv, PadProfile.Element f, float cx, float cy, float b, float k, float sw) {
        PadProfile.Look l = f.look;
        drawPart(cv, l.bgRest, l.bgPressed, k, cx, cy, b);  // the background shape behind the button
        V v = drawPart(cv, l.rest, l.pressed, k, cx, cy, b);
        at(cx, cy, b);
        V rest = state(l.rest);
        float hw = halfW(rest), hh = halfH(rest);
        if (f == e) glow(cv, cx, cy, Math.min(hw, hh));
        // on a light fill the text and icon go dark (as a pressed key always did)
        int fill = mixColor(v.color, v.color2, 0.5f);
        boolean dark = (v.alpha + v.alpha2) / 2 > 0.5f && !v.fx.startsWith("GRADIENT")
                && (((fill >> 16) & 0xFF) * 299 + ((fill >> 8) & 0xFF) * 587 + (fill & 0xFF) * 114) / 1000 > 140;
        float grow = rest.scale > 0 ? v.scale / rest.scale : 1f;
        cv.save();
        cv.scale(grow, grow, cx, cy);  // the text and icon change size with the button
        // and turn with it when bound to it (its form's turn now, a press's turn too), plus their own turn
        float turnBy = (f.iconBound ? v.rot : 0) + f.iconRotation;
        if (turnBy != 0) cv.rotate(turnBy, cx, cy);
        PadProfile.Element was = face;
        face = f;
        // a quick bar slot, a shortcut, a button by the minimap without an own label: the game's picture of it
        String special = f.type.equals("BUTTON") && (f.text == null || f.text.isEmpty()) && f.iconId == 0 ? special(f) : null;
        if (special == null || !drawPicture(cv, 0, special, cx, cy, Math.min(hw, hh) * 2 * 0.72f * f.iconScale))
            drawContent(cv, cx, cy, hw * 2 - sw * 2, hh * 2 - sw * 2, dark ? DARK : contentOf(f), labelOf(f), f.iconId,
                    Math.abs(rest.aspect - 1) < 0.2f, f == e ? e.scale : b / (3 * u), f.iconScale);
        face = was;
        cv.restore();
    }

    /** The face's first quick bar slot, shortcut or button by the minimap, or null. */
    static String special(PadProfile.Element f) {
        for (String k : f.bindings) if (PadBinding.isShortcut(k) || PadBinding.isQuickBar(k) || PadBinding.isSide(k)) return k;
        return null;
    }

    /** The face whose label drawContent draws now (its icon filter and strength). */
    private PadProfile.Element face;

    /** A face's text colour: its own, else the element's. */
    private int contentOf(PadProfile.Element f) {
        if (f == e || (f.style.contentColor == null && f.style.contentAlpha == null)) return content();
        PadProfile.Style s = PadProfile.Style.resolve(c.profile.style, f.style);
        return argb(s.contentColor, s.contentAlpha);
    }

    /** Whether the point (view coordinates) is on the element's shape (a round one is round to touch). */
    boolean hit(float x, float y) {
        if (x < 0 || y < 0 || x > getWidth() || y > getHeight()) return false;
        if (e.type.equals("SIDE_DRAWER")) return handleR.contains(x, y) || (drawerOpen && panelR.contains(x, y));
        if (e.type.equals("STICK")) return true;  // all its zone
        if (looked()) return onForm(x, y);
        boolean round = ((e.type.equals("BUTTON") || e.type.equals("CUSTOM_MENU")) && e.shape.equals("CIRCLE")) || e.type.equals("STICK") || e.type.equals("RADIAL_MENU")
                || e.type.equals("VEHICLE") || (e.type.equals("SCROLL_WHEEL") && e.scrollStyle.equals("DIAL"));
        if (!round) return true;
        float dx = x - getWidth() / 2f, dy = y - getHeight() / 2f, rr = Math.min(getWidth(), getHeight()) / 2f;
        return dx * dx + dy * dy <= rr * rr * 1.1f;
    }

    // ---- touches

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (c.editing) return false;
        // the stick lets the next touch go while a right click is armed (as FNative's own stick): it is for the game
        if (e.type.equals("STICK") && pointer < 0 && c.a.rightClickArmed
                && (ev.getActionMasked() == MotionEvent.ACTION_DOWN || ev.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN)) return false;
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
                knobX = x;
                knobY = y;
                steer(x, y);
                break;
            case "STICK":
                scx = skx = x;
                scy = sky = y;
                sMoved = false;
                sK = 0;
                postInvalidateDelayed(100);  // shown after 100 ms: a quick tap does not flash it
                break;
            case "TRACKPAD":
                pressed = true;
                break;
            case "VEHICLE":  // the finger drive's circle: the car goes after the finger once it leaves the circle
                c.a.driveSteer(this, x - getWidth() / 2f, y - getHeight() / 2f, getWidth() / 2f);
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
                wheelAcc = 0;  // a strip: the finger drags it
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
            case "SIDE_DRAWER":
                drawerCell = -1;
                if (handleR.contains(x, y)) setDrawerOpen(!drawerOpen, true);
                else if (drawerOpen) {
                    drawerCell = cellAt(x, y);
                    if (drawerCell >= 0) c.binds(e.itemKeys(drawerCell), true);
                }
                break;
            case "CUSTOM_MENU":
                rootDown(t);
                break;
            default:
                pressed = true;
                break;
        }
        pressLook();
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
                steer(x, y);
                break;
            case "STICK":
                stickSteer(x, y);
                break;
            case "VEHICLE":
                c.a.driveSteer(this, x - getWidth() / 2f, y - getHeight() / 2f, getWidth() / 2f);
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
                {
                    float d = -(e.orientation == 1 ? dy : -dx);  // finger up (or right) = up
                    long dt = Math.max(1, t - lastMoveTime);
                    flingV = d * 16f / dt;
                    lastMoveTime = t;
                    wheelMove(d);
                }
                break;
            case "CUSTOM_MENU":
                if (menuHoldOpened && !e.trigger.equals("TAP")) {
                    PadProfile.Node n = nodeAt(x, y);
                    if (n != hoverNode) {
                        hoverNode = n;
                        invalidate();
                    }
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
                letGo();
                break;
            case "STICK":
                letGo();
                if (ok && !sMoved && t - downTime < 300 && PadBinding.padStick(e.binding(0)) < 0 && e.vehiclePart == null)  // a tap: a left click there
                    c.clickAt(getLeft() + x, getTop() + y);
                sK = 0;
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
                if (ok && t - lastMoveTime < 60) postOnAnimation(fling);
                break;
            case "RADIAL_MENU":
                if (ok) radialUp(x, y, t);
                break;
            case "SIDE_DRAWER":
                if (drawerCell >= 0) {
                    c.binds(e.itemKeys(drawerCell), false);
                    if (e.autoClose) setDrawerOpen(false, true);
                }
                drawerCell = -1;
                break;
            case "CUSTOM_MENU":
                rootUp(ok, t);
                break;
            case "VEHICLE":
                c.a.driveSteerStop(this);
                break;
            default:
                pressed = false;
                break;
        }
        pressLook();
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
        if (drawerCell >= 0) c.binds(e.itemKeys(drawerCell), false);
        drawerCell = -1;
        if (e.type.equals("SIDE_DRAWER")) setDrawerOpen(false, false);
        if (e.type.equals("CUSTOM_MENU")) {
            removeCallbacks(holdOpen);
            if (outsideNode != null) c.binds(outsideNode.face.bindings, false);
            outsideNode = null;
            closeAll(false);
        }
        letGo();
        pressed = on = rangeDown = false;
        half = -1;
        if (open) setOpen(false);
        pointer = -1;
        removeCallbacks(pressAnim);
        pressK = 0;
        invalidate();
    }

    private boolean sAnalog;  // a gamepad stick sends its axes now

    private void letGo() {
        if (e.vehiclePart != null || e.type.equals("VEHICLE")) c.a.driveSteerStop(this);
        if (sAnalog) {
            sAnalog = false;
            c.stick(e.binding(0), 0, 0, false);
        }
        for (int i = 0; i < 4; i++) {
            if (states[i]) c.bind(e.binding(i), false);
            states[i] = false;
        }
        valX = valY = 0;
        removeCallbacks(mouseLoop);
    }

    // ---- the stick: in its zone, where the finger lands; on a leash; 8 ways (0 up, 1 right, 2 down, 3 left)

    private float scx, scy, skx, sky, sK;  // its centre, its knob, how far it is pushed (0..1)
    private boolean sMoved;

    /**
     * A gamepad stick's travel to full tilt: the old fixed gamepad's (0.3 of its 180 dp block, times the screen's size:
     * 0.7..1.2 of a 400 dp high screen), so it answers as it did, whatever its look.
     */
    private float analogRadius() {
        View parent = (View) getParent();
        float density = getResources().getDisplayMetrics().density, h = parent != null ? parent.getHeight() : 400 * density;
        float s = Math.max(0.7f, Math.min(1.2f, h / (400 * density)));
        return 54 * density * s;
    }

    /** The ring's radius: the look's background ("Окружность") at rest. */
    private float stickRadius() {
        return e.look.base * u * e.scale * e.look.bgRest.scale;
    }

    private void stickSteer(float x, float y) {
        float dx = x - scx, dy = y - scy, r = Math.max(u, stickRadius()), dead = c.a.dp(14f);
        String analog = PadBinding.padStick(e.binding(0)) >= 0 ? e.binding(0) : null;  // the gamepad's stick
        if (analog != null) {  // as the old fixed gamepad: centre where the finger landed, the knob stops at the edge
            r = analogRadius();
            float len = (float) Math.hypot(dx, dy);
            if (len > r && e.stickFollow) {  // "Режим следования": on a leash, the centre one radius behind the finger
                scx += dx / len * (len - r);
                scy += dy / len * (len - r);
                dx = x - scx;
                dy = y - scy;
            } else if (len > r) {
                dx *= r / len;
                dy *= r / len;
            }
            boolean start = !sAnalog;
            sAnalog = true;
            sMoved |= len > c.a.dp(4f);
            skx = scx + dx;
            sky = scy + dy;
            sK = Math.min(1f, (float) Math.hypot(dx, dy) / r);
            c.stick(analog, dx / r, dy / r, start);  // no dead zone of ours: the game has its own
            invalidate();
            return;
        }
        float len = (float) Math.hypot(dx, dy);
        if (len > r) {  // on a leash: the centre follows, one radius behind the finger
            scx += dx / len * (len - r);
            scy += dy / len * (len - r);
            dx = x - scx;
            dy = y - scy;
            len = r;
        }
        if (len > dead) sMoved = true;
        skx = scx + dx;
        sky = scy + dy;
        sK = Math.min(1f, len / r);
        if ("STICK".equals(e.vehiclePart)) {  // the transport element's stick: the car goes where it points (DriveKeys)
            c.a.driveSteer(this, dx, dy, dead);
            invalidate();
            return;
        }
        boolean[] want = new boolean[4];
        if (len >= dead) {
            double ang = Math.atan2(dy, dx), cos = Math.cos(ang), sin = Math.sin(ang);
            want[0] = sin < -0.38;  // up: within 67.5 degrees of its axis, so diagonals hold two
            want[2] = sin > 0.38;
            want[3] = cos < -0.38;
            want[1] = cos > 0.38;
        }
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
            valX = len >= dead ? moveSign(dx > 0 ? 1 : 3) * Math.abs(dx / r) : 0;
            valY = len >= dead ? moveSign(dy > 0 ? 2 : 0) * Math.abs(dy / r) : 0;
            if (!was && (valX != 0 || valY != 0)) postOnAnimation(mouseLoop);
        }
        invalidate();
    }

    /** The stick: in the editor its zone and a stick in the middle; in the game the stick under the finger. */
    private void drawStickZone(Canvas cv, float sw) {
        float b = e.look.base * u * e.scale;
        if (c.editing) {
            stroke(0x99FFFFFF);
            p.setStrokeWidth(Math.max(2, u * 0.15f));
            p.setPathEffect(new android.graphics.DashPathEffect(new float[] {u, u * 0.6f}, 0));
            cv.drawRect(sw, sw, getWidth() - sw, getHeight() - sw, p);
            p.setPathEffect(null);
            fill(0xCCFFFFFF);
            p.setTextSize(u * 1.6f);
            cv.drawText(Tr.t("Зона стика"), getWidth() / 2f, u * 2.4f, p);
            float k = testDown ? 1f : 0f, cx = getWidth() / 2f, cy = getHeight() / 2f;
            drawPart(cv, e.look.bgRest, e.look.bgPressed, k, cx, cy, b);  // the ring
            float push = testDown ? stickRadius() * 0.7f : 0;  // "Тест": the knob pushed up and right
            drawPart(cv, e.look.rest, e.look.pressed, k, cx + push * 0.7f, cy - push * 0.7f, b);  // the knob
            return;
        }
        if (pointer < 0 || (!sMoved && android.os.SystemClock.uptimeMillis() - downTime < 100)) {
            if (e.stickShown) {  // "Показывать стик": at rest in the middle of its zone while no finger is on it
                float cx = getWidth() / 2f, cy = getHeight() / 2f;
                drawPart(cv, e.look.bgRest, e.look.bgPressed, 0, cx, cy, b);
                drawPart(cv, e.look.rest, e.look.pressed, 0, cx, cy, b);
            }
            return;
        }
        drawPart(cv, e.look.bgRest, e.look.bgPressed, sK, scx, scy, b);
        drawPart(cv, e.look.rest, e.look.pressed, sK, skx, sky, b);
    }

    // ---- the d-pad: four directions (0 up, 1 right, 2 down, 3 left)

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
                for (int j = 0; j < n; j++)  // a hidden one keeps its place: the others stay where they are
                    if ((offset + j) >= 32 || (e.radialHidden & (1 << (offset + j))) == 0) l.add(new float[] {start + j * sweep, sweep, offset + j});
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

    /**
     * A finger down beside the view while the menu is open (PadControls' catcher), view coordinates: true when the
     * menu takes it (its move and up come to outsideUp), false: the menu closes and the touch goes on to the game.
     */
    boolean outsideDown(float x, float y) {
        if (e.type.equals("CUSTOM_MENU")) {
            PadProfile.Node n = nodeAt(x, y);
            if (n == null) {
                closeAll(true);
                return false;
            }
            outsideNode = n;
            pressedNode = n;
            c.binds(n.face.bindings, true);  // all its keys, as a button
            if (!n.children.isEmpty()) setNodeOpen(n, !openNodes.contains(n));
            invalidate();
            return true;
        }
        int s = sectorAt(x, y);
        if (s >= 0 && !e.binding(s).equals(PadBinding.NONE)) {
            fire(s);
            return true;
        }
        setOpen(false);
        return false;
    }

    void outsideUp(float x, float y) {
        PadProfile.Node n = outsideNode;
        outsideNode = null;
        pressedNode = null;
        if (n == null) return;
        c.binds(n.face.bindings, false);
        if (e.autoClose && n.children.isEmpty()) closeAll(true);
        invalidate();
    }

    private void fire(int s) {
        setOpen(false);
        c.tapAll(e.itemKeys(s));  // all its keys together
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

    // ---- the side drawer: a panel of buttons at a screen edge; closed, only its handle is on the screen

    private final RectF panelR = new RectF(), handleR = new RectF();
    private float dCell, dGap, dPad;
    private int dCols = 1;
    boolean drawerOpen;
    private int drawerCell = -1;

    private boolean edgeTopBottom() {
        return e.drawerSide == PadProfile.SIDE_TOP || e.drawerSide == PadProfile.SIDE_BOTTOM;
    }

    /** How far the drawer's handle can go along its edge (px): the panel longer than the handle; 0: no room. */
    float handleRoom;

    private void measureDrawer(int sw, int sh) {
        float s = e.scale;
        int[] g = e.grid();
        dCols = g[0];
        int rows = g[1];
        dGap = u * 0.5f * s;
        dPad = u * 0.75f * s;
        dCell = u * 5f * s;
        boolean tb = edgeTopBottom();
        float maxH = tb ? sh * 0.7f : sh - u * 2, maxW = tb ? sw - u * 2 : sw * 0.7f;  // the panel always fits
        dCell = Math.min(dCell, (maxH - dPad * 2 - dGap * (rows - 1)) / rows);
        dCell = Math.min(dCell, (maxW - dPad * 2 - dGap * (dCols - 1)) / dCols);
        dCell = Math.max(dCell, u * 2);
        float pw = dCols * dCell + (dCols - 1) * dGap + dPad * 2, ph = rows * dCell + (rows - 1) * dGap + dPad * 2;
        float ht = u * 2.4f * s, hl = Math.max(u * 7 * s, u * 4);
        float vw, vh;
        if (tb) {
            vw = Math.max(pw, hl);
            vh = ph + ht;
            boolean top = e.drawerSide == PadProfile.SIDE_TOP;
            panelR.set((vw - pw) / 2, top ? 0 : ht, (vw + pw) / 2, top ? ph : ht + ph);
            handleRoom = Math.max(0, pw - hl);
            float hx = (vw - hl) / 2 + e.handleAt * handleRoom / 2;  // moved along the panel ("Ручка вдоль края")
            handleR.set(hx, top ? ph : 0, hx + hl, top ? ph + ht : ht);
        } else {
            vw = pw + ht;
            vh = Math.max(ph, hl);
            boolean left = e.drawerSide == PadProfile.SIDE_LEFT;
            panelR.set(left ? 0 : ht, (vh - ph) / 2, left ? pw : ht + pw, (vh + ph) / 2);
            handleRoom = Math.max(0, ph - hl);
            float hy = (vh - hl) / 2 + e.handleAt * handleRoom / 2;
            handleR.set(left ? pw : 0, hy, left ? pw + ht : ht, hy + hl);
        }
        halfW = vw / 2;
        halfH = vh / 2;
        setDrawerOpen(drawerOpen || c.editing, false);  // the editor shows the panel
    }

    /** Closes this view's open menu, radial or own (another menu opened). */
    void closeMenu() {
        if (e.type.equals("RADIAL_MENU")) setOpen(false);
        else closeAll(true);
    }

    /** The drawer's top-left in the parent: at its edge, along it at the element's x (top, bottom) or y (sides). */
    float[] origin(int sw, int sh) {
        float vw = halfW * 2, vh = halfH * 2;
        if (e.type.equals("STICK"))  // the zone stays on the screen
            return new float[] {clamp(e.x * sw - halfW, 0, sw - vw), clamp(e.y * sh - halfH, 0, sh - vh)};
        if (!e.type.equals("SIDE_DRAWER")) return new float[] {e.x * sw - halfW, e.y * sh - halfH};
        switch (e.drawerSide) {
            case PadProfile.SIDE_RIGHT: return new float[] {sw - vw, clamp(e.y * sh - halfH, u, sh - vh - u)};
            case PadProfile.SIDE_TOP: return new float[] {clamp(e.x * sw - halfW, u, sw - vw - u), 0};
            case PadProfile.SIDE_BOTTOM: return new float[] {clamp(e.x * sw - halfW, u, sw - vw - u), sh - vh};
            default: return new float[] {0, clamp(e.y * sh - halfH, u, sh - vh - u)};
        }
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(Math.max(lo, hi), v));
    }

    /** Opens (slides out) or closes (slides back past the edge) the drawer. */
    void setDrawerOpen(boolean o, boolean animate) {
        drawerOpen = o;
        float pw = panelR.width(), ph = panelR.height(), tx = 0, ty = 0;
        if (!o) switch (e.drawerSide) {
            case PadProfile.SIDE_RIGHT: tx = pw; break;
            case PadProfile.SIDE_TOP: ty = -ph; break;
            case PadProfile.SIDE_BOTTOM: ty = ph; break;
            default: tx = -pw; break;
        }
        animate().cancel();
        if (animate) {
            animate().translationX(tx).translationY(ty).setDuration(o ? 260 : 200)
                    .setInterpolator(o ? new android.view.animation.DecelerateInterpolator(1.8f)
                            : new android.view.animation.AccelerateInterpolator(1.4f)).start();
        } else {
            setTranslationX(tx);
            setTranslationY(ty);
        }
    }

    private int cellAt(float x, float y) {
        float slop = dGap / 2;
        for (int i = 0; i < e.bindings.length; i++) {
            cellRect(i, r);
            r.inset(-slop, -slop);
            if (r.contains(x, y)) return i;
        }
        return -1;
    }

    private void cellRect(int i, RectF out) {
        int col = e.drawerLayout.equals("HORIZONTAL") ? i : e.drawerLayout.equals("GRID") ? i % dCols : 0;
        int row = e.drawerLayout.equals("HORIZONTAL") ? 0 : e.drawerLayout.equals("GRID") ? i / dCols : i;
        float l = panelR.left + dPad + col * (dCell + dGap), t = panelR.top + dPad + row * (dCell + dGap);
        out.set(l, t, l + dCell, t + dCell);
    }

    /**
     * The drawer in its look: the panel is the background ("Фон формы", none at first) stretched to the panel; each
     * button and the handle are the form ("Форма"), a held button pressed; the labels are the keys.
     */
    /** The editor sets the drawer's panel now ("Слои" → "Панель"): its frame shows where it is. */
    boolean showPanel;

    private void drawDrawer(Canvas cv, float sw) {
        PadProfile.Look l = e.look;
        // the panel: the background's state at the panel's own proportions (no turn); "pressed" while a button is held
        at(panelR.centerX(), panelR.centerY(), (float) Math.sqrt(panelR.width() * panelR.height()) / 2f);
        oAspect = panelR.width() / Math.max(1, panelR.height());
        float pk = drawerCell >= 0 || (c.editing && testDown) ? 1f : 0f;
        V pv = pk <= 0 ? state(l.bgRest) : morph(state(l.bgRest), state(l.bgPressed), pk);
        pv.rot = 0;
        pv.scale = 1;
        drawState(cv, pv, pk);
        oAspect = Float.NaN;
        if (c.editing && marked && showPanel) {  // the editor sets the panel now: a running frame round it
            stroke(0xFFFF9F1C);
            p.setStrokeWidth(Math.max(2, u * 0.18f));
            float dash = u * 0.8f, gap = u * 0.5f;
            p.setPathEffect(new android.graphics.DashPathEffect(new float[] {dash, gap},
                    -((android.os.SystemClock.uptimeMillis() % 1000) / 1000f) * (dash + gap) * 2));
            cv.drawRect(panelR, p);
            p.setPathEffect(null);
            p.setStrokeWidth(sw);
            postInvalidateOnAnimation();
        }
        RectF cell = new RectF();
        for (int i = 0; i < e.bindings.length; i++) {
            cellRect(i, cell);
            boolean down = i == drawerCell;
            V v = drawPart(cv, l.rest, l.pressed, down ? 1f : 0f, cell.centerX(), cell.centerY(), dCell / 2f);
            if (drawPicture(cv, e.itemIcon(i), e.binding(i), cell.centerX(), cell.centerY(), Math.min(cell.width(), cell.height()) * 0.72f)) continue;
            String t = PadBinding.label(e.binding(i));
            if (t.isEmpty()) continue;
            int fillc = mixColor(v.color, v.color2, 0.5f);
            boolean dark = (v.alpha + v.alpha2) / 2 > 0.5f
                    && (((fillc >> 16) & 0xFF) * 299 + ((fillc >> 8) & 0xFF) * 587 + (fillc & 0xFF) * 114) / 1000 > 140;
            fill(dark ? DARK : content());
            p.setTextSize(48);
            p.setTextSize(Math.min(48 * (cell.width() - sw * 3) / Math.max(1, p.measureText(t)), dCell * 0.42f));
            cv.drawText(t, cell.centerX(), cell.centerY() - (p.descent() + p.ascent()) / 2f, p);
        }
        // the handle: the form at its rest, stretched to the handle, with a chevron to where the panel goes
        at(handleR.centerX(), handleR.centerY(), (float) Math.sqrt(handleR.width() * handleR.height()) / 2f);
        oAspect = handleR.width() / Math.max(1, handleR.height());
        V hv = state(l.rest);
        hv.rot = 0;
        hv.scale = 1;
        drawState(cv, hv, 0);
        oAspect = Float.NaN;
        float cx = handleR.centerX(), cy = handleR.centerY(), a = Math.min(handleR.width(), handleR.height()) * 0.22f;
        int dir;  // where the chevron points: 0 up 1 right 2 down 3 left
        switch (e.drawerSide) {
            case PadProfile.SIDE_RIGHT: dir = drawerOpen ? 1 : 3; break;
            case PadProfile.SIDE_TOP: dir = drawerOpen ? 0 : 2; break;
            case PadProfile.SIDE_BOTTOM: dir = drawerOpen ? 2 : 0; break;
            default: dir = drawerOpen ? 3 : 1; break;
        }
        path.reset();
        float[][] pts = {{-a, a / 2, 0, -a / 2, a, a / 2}, {-a / 2, -a, a / 2, 0, -a / 2, a}, {-a, -a / 2, 0, a / 2, a, -a / 2},
            {a / 2, -a, -a / 2, 0, a / 2, a}};
        float[] q = pts[dir];
        path.moveTo(cx + q[0], cy + q[1]);
        path.lineTo(cx + q[2], cy + q[3]);
        path.lineTo(cx + q[4], cy + q[5]);
        stroke(content());
        p.setStrokeWidth(Math.max(2, u * 0.3f));
        p.setStrokeCap(Paint.Cap.ROUND);
        cv.drawPath(path, p);
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setStrokeWidth(sw);
    }

    // ---- the own menu: the root button; its buttons fly out to where the editor put them, each may have its own

    private final java.util.Set<PadProfile.Node> openNodes = new java.util.HashSet<>();
    private final java.util.Map<PadProfile.Node, Float> progress = new java.util.HashMap<>();
    private boolean rootOpen, menuHoldOpened, menuClosedNow, holdPending;
    private PadProfile.Node hoverNode, pressedNode, outsideNode;
    private long animAt;
    private final Runnable holdOpen = new Runnable() {
        @Override public void run() {
            if (!holdPending) return;
            holdPending = false;
            setNodeOpen(null, true);
            menuHoldOpened = true;
        }
    };
    private final Runnable animate = new Runnable() {
        @Override public void run() {
            long now = android.os.SystemClock.uptimeMillis();
            float step = Math.min(1f, (now - animAt) / 220f);
            animAt = now;
            boolean busy = false;
            for (java.util.Map.Entry<PadProfile.Node, Float> en : progress.entrySet()) {
                float target = shownNode(en.getKey()) ? 1f : 0f, v = en.getValue();
                if (v == target) continue;
                v = target > v ? Math.min(target, v + step) : Math.max(target, v - step);
                en.setValue(v);
                busy = true;
            }
            invalidate();
            if (busy) postOnAnimation(this);
        }
    };

    float unit() {
        return u * e.scale;
    }

    /** Whether the node is out: its parent (the root: null) is open. */
    private boolean shownNode(PadProfile.Node n) {
        return n.parent == null ? rootOpen : openNodes.contains(n.parent) && shownNode(n.parent);
    }

    private float prog(PadProfile.Node n) {
        if (c.editing) return 1f;
        Float v = progress.get(n);
        return v != null ? v : 0f;
    }

    /** Opens or closes the node's buttons (null: the root's). */
    void setNodeOpen(PadProfile.Node n, boolean o) {
        if (n == null) {
            rootOpen = o;
            if (!o) openNodes.clear();
        } else if (o) openNodes.add(n);
        else openNodes.remove(n);
        collect(e.nodes);
        boolean any = rootOpen;
        c.menuOpened(this, any);
        animAt = android.os.SystemClock.uptimeMillis();
        removeCallbacks(animate);
        postOnAnimation(animate);
    }

    private void collect(java.util.List<PadProfile.Node> l) {
        for (PadProfile.Node n : l) {
            if (!progress.containsKey(n)) progress.put(n, 0f);
            collect(n.children);
        }
    }

    void closeAll(boolean animated) {
        hoverNode = null;
        if (!rootOpen && openNodes.isEmpty()) return;
        setNodeOpen(null, false);
        if (!animated) {
            for (java.util.Map.Entry<PadProfile.Node, Float> en : progress.entrySet()) en.setValue(0f);
            invalidate();
        }
    }

    /** Where the node's centre is now (view coordinates): its parent's plus its place times the fly-out. */
    private void centre(PadProfile.Node n, float[] out) {
        if (n == null) {
            out[0] = getWidth() / 2f;
            out[1] = getHeight() / 2f;
            return;
        }
        centre(n.parent, out);
        float k = easeOutBack(prog(n));
        out[0] += n.dx * unit() * k;
        out[1] += n.dy * unit() * k;
    }

    private static float easeOutBack(float t) {
        float c1 = 1.70158f, c3 = c1 + 1;
        return 1 + c3 * (float) Math.pow(t - 1, 3) + c1 * (float) Math.pow(t - 1, 2);
    }

    /** A node's base half size now (it grows as it flies out). */
    private float nodeBase(PadProfile.Node n) {
        return n.size * unit() * Math.min(1, prog(n));
    }

    private float nodeHalfW(PadProfile.Node n) {
        PadProfile.Layer r = n.face.look.rest;
        return nodeBase(n) * (float) Math.sqrt(Math.max(0.25f, Math.min(4f, r.aspect))) * r.scale;
    }

    private float nodeHalfH(PadProfile.Node n) {
        PadProfile.Layer r = n.face.look.rest;
        return nodeBase(n) / (float) Math.sqrt(Math.max(0.25f, Math.min(4f, r.aspect))) * r.scale;
    }

    /** The editor's chosen button of this own menu (its frame, its "Тест"), or null. */
    PadProfile.Node markedNode;

    /** A node's centre in view coordinates (the editor moves it). */
    float[] nodeCentre(PadProfile.Node n) {
        float[] out = new float[2];
        centre(n, out);
        return out;
    }

    /** The topmost shown node under the point (view coordinates), or null. */
    PadProfile.Node nodeAt(float x, float y) {
        java.util.List<PadProfile.Node> all = new java.util.ArrayList<>();
        flat(e.nodes, all);
        float[] cpt = new float[2];
        for (int i = all.size() - 1; i >= 0; i--) {
            PadProfile.Node n = all.get(i);
            if (!c.editing && (!shownNode(n) || prog(n) < 0.5f)) continue;
            centre(n, cpt);
            float slop = u * 0.3f;
            if (Math.abs(x - cpt[0]) <= nodeHalfW(n) + slop && Math.abs(y - cpt[1]) <= nodeHalfH(n) + slop) return n;
        }
        return null;
    }

    static void flat(java.util.List<PadProfile.Node> l, java.util.List<PadProfile.Node> out) {
        for (PadProfile.Node n : l) {
            out.add(n);
            flat(n.children, out);
        }
    }

    private void rootDown(long t) {
        pressed = true;
        menuHoldOpened = menuClosedNow = false;
        hoverNode = null;
        boolean rootKey = e.rootAsButton && e.trigger.equals("HOLD") && !e.binding(0).equals(PadBinding.NONE);
        if (e.trigger.equals("TAP")) {
            if (rootOpen) {
                closeAll(true);
                menuClosedNow = true;
            } else setNodeOpen(null, true);
        } else if (rootKey && !rootOpen) {
            holdPending = true;  // a tap = the root's own key, a hold = the menu
            postDelayed(holdOpen, 200);
        } else if (rootOpen) {
            closeAll(true);
            menuClosedNow = true;
        } else {
            setNodeOpen(null, true);
            menuHoldOpened = true;
        }
    }

    private void rootUp(boolean ok, long t) {
        pressed = false;
        if (holdPending) {
            holdPending = false;
            removeCallbacks(holdOpen);
            if (ok) c.tap(e.binding(0));
            return;
        }
        if (!e.trigger.equals("TAP") && menuHoldOpened && !menuClosedNow) {
            PadProfile.Node chosen = hoverNode;
            hoverNode = null;
            if (ok && chosen != null) {
                for (String b : chosen.face.bindings) c.tap(b);
                closeAll(true);
            } else if (!(e.trigger.equals("HYBRID") && t - downTime < HYBRID_TAP_MS)) closeAll(true);
        }
        menuHoldOpened = false;
    }

    private void drawMenu(Canvas cv, float sw) {
        java.util.List<PadProfile.Node> all = new java.util.ArrayList<>();
        flat(e.nodes, all);
        float[] a0 = new float[2], b0 = new float[2];
        if (c.editing) {  // the threads between a button and its parent
            stroke(argb(st.outlineColor, st.outlineAlpha * 0.6f));
            p.setStrokeWidth(Math.max(2, u * 0.12f));
            for (PadProfile.Node n : all) {
                centre(n.parent, a0);
                centre(n, b0);
                cv.drawLine(a0[0], a0[1], b0[0], b0[1], p);
            }
            p.setStrokeWidth(sw);
        }
        for (PadProfile.Node n : all) {
            float pr = prog(n);
            if (pr <= 0.01f) continue;
            centre(n, a0);
            boolean down = n == pressedNode || n == hoverNode || openNodes.contains(n)
                    || (c.editing && n == markedNode && testDown);
            int alpha = Math.round(Math.min(1, pr) * 255);
            if (alpha < 255) cv.saveLayerAlpha(null, alpha);
            drawFace(cv, n.face, a0[0], a0[1], nodeBase(n), down ? 1f : 0f, sw);  // as a button: its own look and label
            if (alpha < 255) cv.restore();
            if (c.editing && n == markedNode) {  // the editor's choice: the running dashed frame round it
                float hw = nodeHalfW(n), hh = nodeHalfH(n);
                stroke(0xFFFF9F1C);
                p.setStrokeWidth(Math.max(2, u * 0.18f));
                float dash = u * 0.8f, gap = u * 0.5f;
                p.setPathEffect(new android.graphics.DashPathEffect(new float[] {dash, gap},
                        -((android.os.SystemClock.uptimeMillis() % 1000) / 1000f) * (dash + gap) * 2));
                cv.drawRect(a0[0] - hw - u * 0.4f, a0[1] - hh - u * 0.4f, a0[0] + hw + u * 0.4f, a0[1] + hh + u * 0.4f, p);
                p.setPathEffect(null);
                p.setStrokeWidth(sw);
                postInvalidateOnAnimation();
            }
        }
    }

    // ---- drawing

    private static int argb(int rgb, float a) {
        return (Math.round(Math.max(0, Math.min(1, a)) * 255) << 24) | (rgb & 0xFFFFFF);
    }

    private int outline() {
        return argb(st.outlineColor, st.outlineAlpha);
    }

    private int content() {
        return argb(st.contentColor, st.contentAlpha);
    }

    private static final int DARK = 0xFF1E1E1E;

    /**
     * How much the element is seen (the gear menu's see-through buttons times its own opacity). Not the view's alpha:
     * Android draws a see-through view into a layer cut to the view's box, and what is drawn past the box (a big
     * circle, the neon, a turned form) would be cut square. draw() makes its own layer, wide enough.
     */
    private float seen = 1f;
    android.animation.ValueAnimator fading;  // PadControls.fade under way

    void seen(float al) {
        if (seen == al) return;
        seen = al;
        invalidate();
    }

    float seen() {
        return seen;
    }

    @Override
    public void draw(Canvas cv) {
        if (seen >= 1f) {
            super.draw(cv);
            return;
        }
        float w = getWidth(), h = getHeight(), m = Math.max(w, h) * 2;
        int s = cv.saveLayerAlpha(-m, -m, w + m, h + m, Math.round(Math.max(0f, seen) * 255));
        super.draw(cv);
        cv.restoreToCount(s);
    }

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
            case "STICK": drawStickZone(cv, sw); break;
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
            case "SCROLL_WHEEL": drawStrip(cv, sw); break;
            case "VEHICLE": {  // in the editor a dashed square (the finger's way: circle) with its label; unseen in the game
                if (!c.editing) break;
                boolean circle = e.drive.equals("FINGER");
                float rr = circle ? Math.min(w, h) / 2f : u;
                r.set(sw / 2, sw / 2, w - sw / 2, h - sw / 2);
                fill(argb(st.outlineColor, st.outlineAlpha * 0.15f));
                cv.drawRoundRect(r, rr, rr, p);
                stroke(outline());
                p.setPathEffect(new android.graphics.DashPathEffect(new float[] {u * 0.6f, u * 0.4f}, 0));
                cv.drawRoundRect(r, rr, rr, p);
                p.setPathEffect(null);
                float lw = circle ? Math.min(w, h) * 0.3f : w * 0.6f;
                drawContent(cv, cx, cy, lw, lw, content(), label());
                break;
            }
            case "RADIAL_MENU": {
                // the editor shows the chosen one open (its sectors to see and set), "Тест" too
                boolean show = open || (c.editing && marked);
                if (show) drawRadial(cv, sw);
                drawLooked(cv, sw, shownDown());  // the middle button: a look of its own ("Слои: центр"), its label turned too
                break;
            }
            case "SIDE_DRAWER": drawDrawer(cv, sw); break;
            case "CUSTOM_MENU":
                drawMenu(cv, sw);
                drawLooked(cv, sw, shownDown());
                break;
            default: drawLooked(cv, sw, shownDown()); break;
        }
        if (marked) {  // the editor's selection: a dashed frame that runs round, the element keeps its own colours
            stroke(0xFFFF9F1C);
            p.setStrokeWidth(Math.max(2, u * 0.18f));
            float dash = u * 0.8f, gap = u * 0.5f;
            float phase = -((android.os.SystemClock.uptimeMillis() % 1000) / 1000f) * (dash + gap) * 2;
            p.setPathEffect(new android.graphics.DashPathEffect(new float[] {dash, gap}, phase));
            cv.drawRect(1, 1, w - 1, h - 1, p);
            p.setPathEffect(null);
            p.setStrokeWidth(sw);
            postInvalidateOnAnimation();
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
        return labelOf(e);
    }

    private static String labelOf(PadProfile.Element f) {
        if (f.text != null && !f.text.isEmpty()) return f.text;
        StringBuilder sb = new StringBuilder();
        if (f.type.equals("BUTTON")) {
            for (String b : f.bindings) {
                if (b.equals(PadBinding.NONE)) continue;
                if (sb.length() > 0) sb.append('+');
                sb.append(PadBinding.label(b));
            }
        }
        return f.type.equals("BUTTON") ? sb.toString() : f.type.equals("RADIAL_MENU") ? "◎" : f.type.equals("CUSTOM_MENU") ? "☰" : "";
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
        boolean square = e.shape.equals("CIRCLE") || e.shape.equals("SQUARE") || !e.type.equals("BUTTON");
        drawContent(cv, cx, cy, w, h, ink, text, e.iconId, square, e.scale, e.iconScale);
    }

    private void drawContent(Canvas cv, float cx, float cy, float w, float h, int ink, String text, int id, boolean square,
            float scale, float iconScale) {
        float margin = u * (square ? 1.3f : 0.7f) * scale;
        float half = Math.max(1, (Math.min(w, h) - margin) * 0.5f * iconScale);
        if (id > 0 && PadIcons.isSign(id)) {
            drawSign(cv, id, cx, cy, half, ink);
            return;
        }
        // the filter: the element's own choice (the icon in the text colour, or as the game has it), else as before
        // 0.242 (a one-colour interface icon tinted, a coloured item icon as it is)
        PadProfile.Element fc = face != null ? face : e;
        Boolean own = fc.style.iconFilter;
        boolean tintIt = own != null ? own : st.iconFilter && !c.icons.keepsColors(id);
        Bitmap b = id <= 0 ? null : own != null && !own ? c.icons.raw(id) : c.icons.get(id);
        if (b != null) {
            float hw = half, hh = half;
            if (b.getWidth() > b.getHeight()) hh = half * b.getHeight() / b.getWidth();
            else if (b.getHeight() > b.getWidth()) hw = half * b.getWidth() / b.getHeight();
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFFFFFFF);
            if (ink == DARK && tintIt) p.setColorFilter(new android.graphics.PorterDuffColorFilter(DARK, android.graphics.PorterDuff.Mode.SRC_IN));
            else if (own == null && st.iconGray) p.setColorFilter(gray());
            else if (tintIt) p.setColorFilter(tint(ink));
            r.set(cx - hw, cy - hh, cx + hw, cy + hh);
            // pixelation: the picture of few blocks, drawn without smoothing (the filter works on it as on the picture)
            float px = Math.max(0, Math.min(1, fc.iconPixel));
            int blocks = px > 0 ? Math.max(3, Math.round(48 * (1 - 0.94f * px))) : 0;
            if (blocks > 0) {
                b = c.icons.pixelated(b, blocks);
                p.setFilterBitmap(false);
            }
            float mixK = Math.max(0, Math.min(1, fc.iconTint));
            if (tintIt && mixK < 1f) {  // part way: the original picture under, the tinted one over it at the strength
                android.graphics.ColorFilter f = p.getColorFilter();
                Bitmap orig = c.icons.raw(id);
                if (orig != null && blocks > 0) orig = c.icons.pixelated(orig, blocks);
                p.setColorFilter(null);
                p.setAlpha(ink >>> 24);
                if (orig != null) cv.drawBitmap(orig, null, r, p);
                p.setColorFilter(f);
                p.setAlpha(Math.round((ink >>> 24) * mixK));
            } else p.setAlpha(ink >>> 24);
            cv.drawBitmap(b, null, r, p);
            p.setColorFilter(null);
            p.setAlpha(255);
            p.setFilterBitmap(true);
            return;
        }
        if (text == null || text.isEmpty()) return;
        fill(ink);
        p.setTextSize(48);
        float fit = 48 * Math.max(1, w - u * 0.6f) / Math.max(1, p.measureText(text));
        p.setTextSize(Math.min(fit, u * 2f * scale));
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
    /** A drawn sign (PadIcons.SIGNS) as a picture px wide, white: the icon picker shows it. */
    android.graphics.Bitmap signPicture(int id, int px) {
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        float keep = p.getStrokeWidth();
        drawSign(cv, id, px / 2f, px / 2f, px * 0.4f, 0xFFFFFFFF);
        p.setStrokeWidth(keep);
        p.setStyle(Paint.Style.FILL);
        return b;
    }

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

    /** The wheel: its look (lit while the finger is on it), notches that run with the finger, clipped to its form. */
    private void drawStrip(Canvas cv, float sw) {
        PadProfile.Look l = e.look;
        float b = l.base * u * e.scale, cx = getWidth() / 2f, cy = getHeight() / 2f;
        drawPart(cv, l.bgRest, l.bgPressed, pressK, cx, cy, b);
        V v = drawPart(cv, l.rest, l.pressed, pressK, cx, cy, b);
        Path fp = form(v, new Path());
        RectF bd = new RectF();
        fp.computeBounds(bd, true);
        boolean vert = e.orientation == 1;
        int ink = v.line && v.lineA > 0.01f ? v.lineColor : st.contentColor;
        float inkA = v.line && v.lineA > 0.01f ? v.lineA : st.contentAlpha;
        cv.save();
        cv.clipPath(fp);
        p.setStrokeWidth(Math.max(1, u * 0.2f));
        float step = u * 2f, len = vert ? bd.height() : bd.width(), across = vert ? bd.width() : bd.height();
        float shift = ((vert ? -wheelShift : wheelShift) % step + step) % step;
        for (float at2 = shift - step; at2 < len + step; at2 += step) {
            float edge = Math.abs(at2 - len / 2f) / (len / 2f);  // fainter to the ends: a drum
            stroke(argb(ink, inkA * Math.max(0.15f, 1f - edge)));
            if (vert) cv.drawLine(bd.left + across * 0.25f, bd.top + at2, bd.left + across * 0.75f, bd.top + at2, p);
            else cv.drawLine(bd.left + at2, bd.top + across * 0.25f, bd.left + at2, bd.top + across * 0.75f, p);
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

    private final Paint picPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

    /**
     * A binding's picture, side wide at (x, y): a quick bar slot's item (grey with none in the inventory), a shortcut
     * (on its blue / red / green button, orange when a switch is on), a side menu button. False: it has none.
     */
    private boolean drawPicture(Canvas cv, int icon, String b, float x, float y, float side) {
        int slot = PadBinding.quickBarSlot(b);
        android.graphics.Bitmap pic = slot >= 0 ? c.a.qb.slotPicture(slot) : null;
        if (PadBinding.isShortcut(b)) pic = c.a.qb.shortcutIcon(PadBinding.shortcutName(b));
        if (PadBinding.isSide(b)) pic = c.a.qb.sideIcon(PadBinding.sideName(b));
        boolean ownIcon = false;
        if (icon != 0) {  // the button's own icon over the slot's / shortcut's picture
            android.graphics.Bitmap own = c.icons.get(icon);
            if (own != null) {
                pic = own;
                slot = -1;  // not greyed: it is not the slot's item
                ownIcon = true;
            }
        }
        if (pic == null) return false;
        // the shortcut's blue / red / green button only under its own picture; a switch that is on stays orange
        int colour = PadBinding.isShortcut(b) && !ownIcon ? c.a.qb.shortcutColour(PadBinding.shortcutName(b)) : 0;
        if (PadBinding.isShortcut(b) && c.a.qb.shortcutOn(PadBinding.shortcutName(b))) colour = 0xFFE8A13A;  // a switch on
        RectF at = new RectF(x - side / 2, y - side / 2, x + side / 2, y + side / 2);
        if (colour != 0) {
            fill(colour);
            cv.drawRoundRect(at, side * 0.12f, side * 0.12f, p);
        }
        boolean none = slot >= 0 && c.a.qb.slotNone(slot);
        picPaint.setColorFilter(none ? QuickBarPanel.GREY_FILTER : null);
        picPaint.setAlpha(none ? 110 : 255);
        cv.drawBitmap(pic, null, at, picPaint);
        return true;
    }

    /**
     * path = a ring's sector from angle a0 to a1 (degrees, 0 = right, clockwise) between radii in and out, its four
     * corners rounded by corner (0..1 of half its thickness, no more than its arcs allow): the sector stays a sector.
     */
    private void roundedSector(float cx, float cy, float in, float out, float a0, float a1, float corner) {
        path.reset();
        float rc = Math.max(0, Math.min(1, corner)) * (out - in) / 2f;
        float sweepRad = (float) Math.toRadians(a1 - a0);
        rc = Math.min(rc, Math.min(out * sweepRad / 2f, in * sweepRad / 2f));
        double r0 = Math.toRadians(a0), r1 = Math.toRadians(a1);
        float dOut = (float) Math.toDegrees(rc / out), dIn = in > 0 ? (float) Math.toDegrees(rc / in) : 0;
        RectF ro = new RectF(cx - out, cy - out, cx + out, cy + out), ri = new RectF(cx - in, cy - in, cx + in, cy + in);
        path.moveTo(px(cx, r0, in + rc), py(cy, r0, in + rc));
        path.lineTo(px(cx, r0, out - rc), py(cy, r0, out - rc));
        path.quadTo(px(cx, r0, out), py(cy, r0, out), px(cx, Math.toRadians(a0 + dOut), out), py(cy, Math.toRadians(a0 + dOut), out));
        path.arcTo(ro, a0 + dOut, Math.max(0, (a1 - dOut) - (a0 + dOut)));
        path.quadTo(px(cx, r1, out), py(cy, r1, out), px(cx, r1, out - rc), py(cy, r1, out - rc));
        path.lineTo(px(cx, r1, in + rc), py(cy, r1, in + rc));
        path.quadTo(px(cx, r1, in), py(cy, r1, in), px(cx, Math.toRadians(a1 - dIn), in), py(cy, Math.toRadians(a1 - dIn), in));
        path.arcTo(ri, a1 - dIn, -Math.max(0, (a1 - dIn) - (a0 + dIn)));
        path.quadTo(px(cx, r0, in), py(cy, r0, in), px(cx, r0, in + rc), py(cy, r0, in + rc));
        path.close();
    }

    private static float px(float cx, double rad, float r) {
        return cx + (float) Math.cos(rad) * r;
    }

    private static float py(float cy, double rad, float r) {
        return cy + (float) Math.sin(rad) * r;
    }

    private void drawRadial(Canvas cv, float sw) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f, in = innerR(), out = outerR();
        boolean bubbles = e.radialStyle.equals("BUBBLES");
        for (float[] s : sectors()) {
            int idx = (int) s[2];
            boolean hov = idx == hover;
            float mid = (float) Math.toRadians(s[0] + s[1] / 2 - 90), ring = (in + out) / 2f;
            float lx = cx + (float) Math.cos(mid) * ring, ly = cy + (float) Math.sin(mid) * ring, room;
            if (e.sectorLook != null && !bubbles) {  // "Слои: кнопки" with "Сектора": the arcs as before, their corners rounded
                PadProfile.Layer ly0 = hov ? e.sectorLook.pressed : e.sectorLook.rest;
                float start = s[0] - 90, margin = Math.min(2f, s[1] * 0.2f);
                roundedSector(cx, cy, in, out, start + margin, start + s[1] - margin, ly0.corner);
                // its effect as a button's: a gradient is the fill; bloom and the edge (BEVEL, INSET) over the fill
                Path sp = new Path(path);
                V sv = state(ly0);
                boolean grad = ly0.fx.startsWith("GRADIENT");
                if (grad) effect(cv, sp, ly0.fx, 1f, ly0.fxStrength, ly0.fxSize, ly0.fxColor, sv, hov ? 1f : 0f);
                if (ly0.alpha > 0 && !grad) {
                    fill(argb(ly0.color, ly0.alpha));
                    cv.drawPath(sp, p);
                }
                if (over(ly0.fx)) effect(cv, sp, ly0.fx, 1f, ly0.fxStrength, ly0.fxSize, ly0.fxColor, sv, hov ? 1f : 0f);
                path.set(sp);
                if (ly0.line) {
                    stroke(ly0.lineColor < 0 ? outline() : argb(ly0.lineColor, ly0.lineAlpha));
                    cv.drawPath(path, p);
                }
                room = Math.min(out - in, (float) (ring * Math.toRadians(s[1]))) * 0.85f;
            } else if (e.sectorLook != null) {  // "Слои: кнопки" with "Пузыри": every button of the ring in that one look
                PadProfile.Look sl = e.sectorLook;
                float b = sl.base * u * e.scale, k = hov ? 1f : 0f;
                drawPart(cv, sl.bgRest, sl.bgPressed, k, lx, ly, b);
                drawPart(cv, sl.rest, sl.pressed, k, lx, ly, b);
                room = b * 1.4f;
            } else if (bubbles) {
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
            if (drawPicture(cv, e.itemIcon(idx), e.binding(idx), lx, ly, room * 0.8f)) continue;
            String t = PadBinding.label(e.binding(idx));
            if (t.isEmpty()) t = "—";  // an empty sector shows it is there
            fill(hov ? DARK : content());
            p.setTextSize(48);
            p.setTextSize(Math.min(48 * room / Math.max(1, p.measureText(t)), u * 2f * e.scale));
            cv.drawText(t, lx, ly - (p.descent() + p.ascent()) / 2f, p);
        }
    }
}
