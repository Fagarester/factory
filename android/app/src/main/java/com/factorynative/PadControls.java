package com.factorynative;

import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.libsdl.app.SDLActivity;

/**
 * The profile controls ("Управление" → "Профили"): the elements of a PadProfile, each its own PadView placed straight
 * into the keys' overlay (no full-screen layer: a layer that holds one finger would take every further finger off
 * the game). Holds what the elements press, counted, so two elements on one key let it go only when both let go.
 */
final class PadControls {
    final GameActivity a;
    private final FrameLayout parent;
    private final View anchor;  // where the elements go in the parent: right above it
    PadProfile profile;
    final List<PadView> views = new ArrayList<>();
    final PadIcons icons;
    boolean editing;  // the editor is open: the elements are pictures only
    private boolean shown;
    private float alpha = 1f;
    private final Map<Integer, Integer> keys = new HashMap<>();
    private final Map<Integer, Integer> buttons = new HashMap<>();
    private final Map<Integer, Integer> padKeys = new HashMap<>(), triggers = new HashMap<>();
    GamepadView gamepad;  // the on-screen gamepad's layout: its GAMEPAD_ bindings go to this virtual gamepad
    private View catcher;  // over everything while a radial menu is open: taps beside its view
    private PadView openMenu, catcherMenu;  // the open menu; the one that took the catcher's finger
    private final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());

    PadControls(GameActivity a, FrameLayout parent, View anchor) {
        this.a = a;
        this.parent = parent;
        this.anchor = anchor;
        icons = new PadIcons(a);
        parent.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) v.post(this::place);
        });
    }

    static String chosen(android.content.Context c) {
        return c.getSharedPreferences("game", android.content.Context.MODE_PRIVATE).getString("padProfile", "controls-2" + PadProfile.EXT);  // new installs: the game-styled one
    }

    static void choose(android.content.Context c, String file) {
        c.getSharedPreferences("game", android.content.Context.MODE_PRIVATE).edit().putString("padProfile", file).apply();
    }

    /** The elements of p, made anew (what the old ones held is let go first). */
    void apply(PadProfile p) {
        releaseAll();
        for (PadView v : views) parent.removeView(v);
        views.clear();
        profile = p;
        int at = parent.indexOfChild(anchor) + 1;
        // sticks first, lowest: their zones are big, the keys in them must stay on top (to touch and to edit)
        java.util.List<PadProfile.Element> order = new java.util.ArrayList<>();
        for (PadProfile.Element e : p.elements) if (e.type.equals("STICK")) order.add(e);
        for (PadProfile.Element e : p.elements) if (!e.type.equals("STICK")) order.add(e);
        for (PadProfile.Element e : order) {
            PadView v = new PadView(this, e);
            v.setVisibility(shown && !hiddenNow(v) ? View.VISIBLE : View.GONE);
            v.seen(alpha * e.opacity);
            parent.addView(v, at++, new FrameLayout.LayoutParams(1, 1));
            views.add(v);
        }
        place();
        h.removeCallbacks(pictures);
        if (shown) h.post(pictures);
    }

    /** The elements' sizes and places for the parent's size now. */
    void place() {
        int w = parent.getWidth(), hh = parent.getHeight();
        if (w == 0 || hh == 0) return;
        float u = Math.max(1, w / 100);
        for (PadView v : views) {
            v.measure(u, w, hh);
            float[] at = v.origin(w, hh);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
            lp.width = Math.max(1, Math.round(v.halfW * 2));
            lp.height = Math.max(1, Math.round(v.halfH * 2));
            lp.leftMargin = Math.round(at[0]);
            lp.topMargin = Math.round(at[1]);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
            v.setLayoutParams(lp);
            v.invalidate();
        }
    }

    /**
     * Not on the screen even when the controls are. The transport element's parts: in the editor those of its way now
     * (the keys, the stick), in the game those of the way driving now; the element itself (the finger's circle, unseen)
     * only while the finger drives; the profile's other sticks hide while driving (as the standard stick does).
     */
    private boolean hiddenNow(PadView v) {
        String part = v.e.vehiclePart;
        if (editing) {
            if (part == null) return false;
            PadProfile.Element ve = vehicle();
            return !part.equals(ve != null ? ve.drive : "KEYS");
        }
        if (v.e.type.equals("VEHICLE")) return riding != 3;
        if (part != null) return part.equals("KEYS") ? riding != 1 : riding != 2;
        return riding != 0 && v.e.type.equals("STICK");
    }

    /** The profile's transport element (the first), or null: the driving ways of DriveKeys go with it. */
    PadProfile.Element vehicle() {
        if (profile == null) return null;
        for (PadProfile.Element e : profile.elements) if (e.type.equals("VEHICLE")) return e;
        return null;
    }

    private int riding;  // DriveKeys.riding with the transport element: 0 not driving, 1 keys, 2 stick, 3 finger

    /** How the transport element drives now: its parts for that way show, the rest as hiddenNow says. */
    void setDriving(int way) {
        if (riding == way) return;
        riding = way;
        for (PadView v : views) {
            boolean hide = hiddenNow(v);
            if (hide == (v.getVisibility() != View.VISIBLE) || !shown) continue;
            if (hide) v.cancel();
            stopFade(v);
            v.setVisibility(hide ? View.GONE : View.VISIBLE);
            v.seen(alpha * v.e.opacity);
        }
    }

    /** Whether the element shows a picture of the game's: 1 a shortcut (a switch's state), 2 a slot or a side button. */
    private static int pictured(PadProfile.Element e) {
        int r = 0;
        for (String k : e.bindings) {
            if (PadBinding.isShortcut(k)) r |= 1;
            else if (PadBinding.isQuickBar(k) || PadBinding.isSide(k)) r |= 2;
        }
        for (PadProfile.Node n : e.nodes) r |= pictured(n.face);
        return r;
    }

    /**
     * The pictures follow the game: the switch shortcuts' states asked 7 times a second, their elements redrawn only
     * when one changed; the slots' items and counts redrawn every 0.6 s.
     */
    private int pictureTicks;
    private final Runnable pictures = new Runnable() {
        @Override public void run() {
            int kinds = 0;
            for (PadView v : views) kinds |= pictured(v.e);
            if (kinds == 0 || !shown) return;
            boolean states = (kinds & 1) != 0 && newStates(), slots = (kinds & 2) != 0 && ++pictureTicks % 4 == 0;
            if (states || slots)
                for (PadView v : views) {
                    int k = pictured(v.e);
                    if (v.getVisibility() == View.VISIBLE && ((states && (k & 1) != 0) || (slots && (k & 2) != 0))) v.invalidate();
                }
            h.postDelayed(this, 150);
        }
    };

    private int statesDrawn = -1;  // the shortcuts' states version the elements show

    private boolean newStates() {
        int v = a.qb.refreshShortcutStates();
        boolean changed = v != statesDrawn;
        statesDrawn = v;
        return changed;
    }

    /** A shortcut was used: its switch's state asked again soon (the game changes it within a frame or two). */
    private final Runnable shortcutKick = new Runnable() {
        @Override public void run() {
            if (newStates())
                for (PadView v : views) if ((pictured(v.e) & 1) != 0 && v.getVisibility() == View.VISIBLE) v.invalidate();
        }
    };

    void show(boolean on) {
        h.removeCallbacks(pictures);
        if (on) h.post(pictures);
        shown = on;
        if (!on) releaseAll();
        for (PadView v : views) {
            stopFade(v);
            v.setVisibility(on && !hiddenNow(v) ? View.VISIBLE : View.GONE);
            v.seen(alpha * v.e.opacity);
        }
    }

    /** Shows (fading in) or hides (fading out) as the keys of the game do. */
    void fade(boolean on) {
        h.removeCallbacks(pictures);
        if (on) h.post(pictures);
        shown = on;
        if (!on) releaseAll();
        for (PadView v : views) {
            stopFade(v);
            if (hiddenNow(v)) {
                v.setVisibility(View.GONE);
                continue;
            }
            if (on) v.setVisibility(View.VISIBLE);
            android.animation.ValueAnimator an = android.animation.ValueAnimator.ofFloat(v.seen(), on ? alpha * v.e.opacity : 0f);
            an.setDuration(200);
            an.addUpdateListener(x -> v.seen((Float) x.getAnimatedValue()));
            if (!on) an.addListener(new android.animation.AnimatorListenerAdapter() {
                private boolean cancelled;
                @Override public void onAnimationCancel(android.animation.Animator x) { cancelled = true; }
                @Override public void onAnimationEnd(android.animation.Animator x) { if (!cancelled) v.setVisibility(View.GONE); }
            });
            v.fading = an;
            an.start();
        }
    }

    /** A fade of v under way stopped where it is (the element's own seen(), not the view's alpha: see PadView). */
    private static void stopFade(PadView v) {
        if (v.fading != null) v.fading.cancel();
        v.fading = null;
    }

    boolean shown() {
        return shown;
    }

    void setAlpha(float al) {
        alpha = al;
        if (shown) for (PadView v : views) {
            stopFade(v);
            v.seen(al * v.e.opacity);
        }
    }

    void remove() {
        releaseAll();
        for (PadView v : views) parent.removeView(v);
        views.clear();
    }

    /** Everything the elements hold is let go (a profile change, hiding, the menu, the editor). */
    void releaseAll() {
        for (PadView v : views) v.cancel();
        for (int code : keys.keySet()) SDLActivity.onNativeKeyUp(code);
        keys.clear();
        if (!buttons.isEmpty()) a.mouseAtGame(0, false);
        buttons.clear();
        if (gamepad != null) {
            for (int k : padKeys.keySet()) gamepad.button(k, false);
            for (int t : triggers.keySet()) gamepad.trigger(t, false);
        }
        padKeys.clear();
        triggers.clear();
        h.removeCallbacksAndMessages(null);
    }

    /** Whether the raw screen point is on a shown element (a touch of the game is not then). */
    boolean onElement(float rawX, float rawY) {
        if (!shown) return false;
        int[] at = new int[2];
        for (PadView v : views) {
            if (v.getVisibility() != View.VISIBLE) continue;
            v.getLocationOnScreen(at);
            if (v.hit(rawX - at[0], rawY - at[1])) return true;
        }
        return false;
    }

    // ---- what the elements send

    void binds(String[] bs, boolean down) {
        for (String b : bs) bind(b, down);
    }

    /** A binding pressed or let go (counted: the game gets the first press and the last release). */
    void bind(String b, boolean down) {
        if (b == null || b.equals(PadBinding.NONE)) return;
        if (PadBinding.isSide(b)) {  // a button by the minimap: clicked on the press
            if (down) a.qb.pressSide(PadBinding.sideName(b));
            return;
        }
        if (PadBinding.isShortcut(b)) {  // a shortcut of the game's bar: used on the press (as a click on it)
            if (down) try {
                GameActivity.nativeShortcut(PadBinding.shortcutName(b));
                for (long ms : new long[] {30, 100, 250}) h.postDelayed(shortcutKick, ms);
            } catch (UnsatisfiedLinkError ignored) {
                // an older libfnative
            }
            return;
        }
        if (PadBinding.isQuickBar(b)) {  // a slot of the game's quick bar: picked on the press
            if (down) QuickBarPanel.pressSlot(PadBinding.quickBarSlot(b));
            return;
        }
        if (PadBinding.isPad(b)) {  // the on-screen gamepad's (elsewhere: nothing)
            if (gamepad == null) return;
            int k = PadBinding.padKey(b), t = PadBinding.padTrigger(b);
            if (k != 0 && count(padKeys, k, down)) gamepad.button(k, down);
            if (t >= 0 && count(triggers, t, down)) gamepad.trigger(t, down);
            return;
        }
        int code = PadBinding.keyCode(b);
        if (code != 0) {
            if (count(keys, code, down)) {
                if (down) SDLActivity.onNativeKeyDown(code);
                else SDLActivity.onNativeKeyUp(code);
            }
            return;
        }
        int mb = PadBinding.mouseButton(b);
        if (mb != 0) {
            if (count(buttons, mb, down)) a.mouseAtGame(down ? mb : 0, down);
            return;
        }
        if (PadBinding.isWheel(b) && down) GameActivity.wheelNotch(b.equals("MOUSE_SCROLL_UP") ? 1 : -1);
        if (PadBinding.isMouseMove(b) && down) {
            float s = a.dp(12f) * profile.cursorSpeed;
            switch (b) {
                case "MOUSE_MOVE_UP": moveMouse(0, -s); break;
                case "MOUSE_MOVE_DOWN": moveMouse(0, s); break;
                case "MOUSE_MOVE_LEFT": moveMouse(-s, 0); break;
                default: moveMouse(s, 0); break;
            }
        }
    }

    /** Counts a press; true when the game must hear it (the first down, the last up). */
    private static boolean count(Map<Integer, Integer> m, int k, boolean down) {
        int n = m.containsKey(k) ? m.get(k) : 0;
        if (down) {
            m.put(k, n + 1);
            return n == 0;
        }
        if (n == 0) return false;
        if (n == 1) m.remove(k);
        else m.put(k, n - 1);
        return n == 1;
    }

    /** Pressed and let go a moment later (a tap of the radial menu, a row of keys, a wheel step that is a key). */
    void tap(String b) {
        if (b == null || b.equals(PadBinding.NONE)) return;
        if (PadBinding.isWheel(b) || PadBinding.isMouseMove(b)) {
            bind(b, true);
            return;
        }
        bind(b, true);
        h.postDelayed(() -> bind(b, false), 30);
    }

    /** A gamepad stick (GAMEPAD_LSTICK / RSTICK) pushed to x, y (-1..1, y down); start: a new touch (rest first). */
    void stick(String b, float x, float y, boolean start) {
        int ax = PadBinding.padStick(b);
        if (gamepad == null || ax < 0) return;
        if (start) {
            gamepad.axis(ax, 0f);
            gamepad.axis(ax + 1, 0f);
        }
        gamepad.axis(ax, x);
        gamepad.axis(ax + 1, y);
    }

    /** Keys pressed together and let go a moment later (a radial menu's button with its keys). */
    void tapAll(String[] keys) {
        for (String k : keys) bind(k, true);
        h.postDelayed(() -> {
            for (int i = keys.length - 1; i >= 0; i--) bind(keys[i], false);
        }, 30);
    }

    void click(String b) {
        tap(b);
    }

    private float c(float dp) {
        return a.dp(dp);
    }

    private View backdrop;

    /** A black backdrop under the elements, over the game (the editor's switch), or none. */
    void backdrop(boolean on) {
        if (on && backdrop == null) {
            backdrop = new View(a);
            backdrop.setBackgroundColor(0xFF000000);
            parent.addView(backdrop, parent.indexOfChild(anchor),  // below the anchor: below every element
                    new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        } else if (!on && backdrop != null) {
            parent.removeView(backdrop);
            backdrop = null;
        }
    }

    /** A left click at a point of the keys' overlay (the game's place there), or at the cursor in cursor mode. */
    void clickAt(float x, float y) {
        if (a.cursorMode) {
            a.mouseButton(MotionEvent.BUTTON_PRIMARY, true);
            a.mouseButton(0, false);
            return;
        }
        org.libsdl.app.SDLSurface sf = a.surface();
        float bx = sf != null ? sf.toBufferX(x) : x, by = sf != null ? sf.toBufferY(a.surfaceY(y)) : y;
        SDLActivity.onNativeMouse(0, MotionEvent.ACTION_MOVE, bx, by, false);
        SDLActivity.onNativeMouse(MotionEvent.BUTTON_PRIMARY, MotionEvent.ACTION_DOWN, bx, by, false);
        SDLActivity.onNativeMouse(0, MotionEvent.ACTION_UP, bx, by, false);
    }

    void moveMouse(float dx, float dy) {
        a.moveCursorBy(dx, dy);
    }

    // ---- a radial menu open: taps beside its view go to it (a tap on a button fires it, elsewhere closes it)

    void menuOpened(PadView v, boolean open) {
        if (open) {
            if (openMenu != null && openMenu != v) openMenu.closeMenu();
            openMenu = v;
            v.setTranslationZ(c(8));  // over the other elements while open (no reordering of the views mid-touch)
            if (catcher == null) {
                catcher = new View(a);
                catcher.setOnTouchListener((cv, ev) -> {
                    PadView m = catcherMenu != null ? catcherMenu : openMenu;
                    if (m == null) return false;
                    int[] at = new int[2];
                    m.getLocationOnScreen(at);
                    float x = ev.getRawX() - at[0], y = ev.getRawY() - at[1];
                    switch (ev.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            if (m.hit(x, y)) return false;  // the menu's own button takes it
                            // a button of the menu: taken; beside it: the menu closes, the touch goes on to what is under
                            if (!m.outsideDown(x, y)) return false;
                            catcherMenu = m;
                            return true;
                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL:
                            catcherMenu = null;
                            m.outsideUp(x, y);
                            return true;
                        default:
                            return true;
                    }
                });
            }
            if (catcher.getParent() == null) parent.addView(catcher, parent.indexOfChild(v),
                    new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        } else if (openMenu == v) {
            openMenu = null;
            v.setTranslationZ(0);
            // a finger the catcher holds keeps it until that finger is up (its up lets the menu's key go)
            if (catcher != null && catcher.getParent() != null && catcherMenu == null) parent.removeView(catcher);
            else if (catcher != null) catcher.post(() -> {
                if (openMenu == null && catcherMenu == null && catcher.getParent() != null) parent.removeView(catcher);
            });
        }
    }
}
