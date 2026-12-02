package com.factorynative;

import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.libsdl.app.SDLActivity;

/**
 * The own controls ("Управление" → "Редактор с помощью кода"): keys from a CustomLayout, each run by its Lua code
 * (assets controls/api.lua = what scripts may call, controls/mech.lua = our mechanics in Lua). Touches go to Lua as
 * events; Lua answers through host(name, ...) (call below). A script error stops nothing else: what the scripts
 * hold is let go, the error goes to the editor's console and the key gets a red frame.
 */
final class CustomKeys implements Lua.Host {
    private final GameActivity a;
    final FrameLayout layer;
    CustomLayout layout;
    private long state;
    final Map<String, MarkedKey> views = new LinkedHashMap<>();
    final Map<String, String> errors = new HashMap<>();  // ID ("lib", "api", a key's) -> the last error
    private final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Map<Integer, Runnable> timers = new HashMap<>();
    private final Set<Integer> heldKeys = new HashSet<>();
    private boolean mouseHeld, rmbAtGame, stickShown, ringOpen;
    private final List<String> console = new ArrayList<>();
    Runnable onConsole;  // the editor's console listens
    private long lastToast;

    CustomKeys(GameActivity a) {
        this.a = a;
        layer = new FrameLayout(a);
        layer.setClipChildren(false);  // a dragged key may leave its place
    }

    static boolean available() {
        return Lua.ok();
    }

    // ---- building

    /** Builds the keys and their Lua anew from l (what the old ones held is let go first). */
    void apply(CustomLayout l) {
        releaseAll();
        Lua.close(state);
        state = 0;
        for (MarkedKey v : views.values()) a.forgetKey(v);
        layer.removeAllViews();
        views.clear();
        errors.clear();
        layout = l;
        for (CustomLayout.Spec s : l.keys) {
            MarkedKey k = new MarkedKey(a);
            k.setText(s.label);
            k.setContentDescription(s.label);
            k.setGravity(android.view.Gravity.CENTER);
            a.paintKey(k, false);
            final String id = s.id;
            k.setOnTouchListener((v, e) -> touch(id, e));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(a.dp((int) s.w), a.dp((int) s.h));
            lp.leftMargin = a.dp((int) s.x);
            lp.topMargin = a.dp((int) s.y);
            layer.addView(k, lp);
            views.put(id, k);
        }
        state = Lua.open(this);
        if (state == 0) {
            log("Lua не запустился (нет libfnlua.so)");
            return;
        }
        String err = Lua.run(state, "api", CustomLayout.asset(a, "api.lua"));
        if (err != null) errors.put("api", err);
        err = err == null ? Lua.run(state, "mech", l.libCode(a)) : err;
        if (err != null && !errors.containsKey("api")) errors.put("lib", err);
        for (CustomLayout.Spec s : l.keys) {
            String e = Lua.call(state, "__load", s.id, 0, 0, 0);
            if (e != null) errors.put(s.id, e);
            MarkedKey k = views.get(s.id);
            k.broken = e != null;
            k.invalidate();
        }
        for (Map.Entry<String, String> e : errors.entrySet()) log(e.getKey() + ": " + e.getValue());
        if (errors.isEmpty()) log("загружено кнопок: " + l.keys.size() + ", память Lua " + Lua.memory(state) / 1024 + " КБ");
    }

    void close() {
        releaseAll();
        Lua.close(state);
        state = 0;
    }

    /** A chunk compiles (the editor's check before applying): the error or null. */
    String check(String name, String code) {
        long s = state != 0 ? state : Lua.open(this);
        if (s == 0) return "Lua не запустился";
        String e = Lua.check(s, name, code);
        if (s != state) Lua.close(s);
        return e;
    }

    // ---- touches → Lua

    private boolean touch(String id, MotionEvent e) {
        int kind;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: kind = 0; break;
            case MotionEvent.ACTION_MOVE: kind = 1; break;
            case MotionEvent.ACTION_UP: kind = 2; break;
            case MotionEvent.ACTION_CANCEL: kind = 3; break;
            default: return true;
        }
        if (state == 0 || errors.containsKey(id)) return true;
        String err = Lua.call(state, "__event", id, kind, e.getRawX(), e.getRawY());
        if (err != null) fail(id, err);
        return true;
    }

    private void fail(String id, String err) {
        errors.put(id, err);
        MarkedKey k = views.get(id);
        if (k != null) {
            k.broken = true;
            k.invalidate();
        }
        log(id + ": " + err);
        releaseAll();
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastToast > 3000) {
            lastToast = now;
            android.widget.Toast.makeText(a, Tr.t("Ошибка в коде кнопки ") + id + Tr.t(" — подробности в редакторе"),
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /** Everything the scripts hold is let go: keys, the mouse, the stick, the ring, the card, timers, key moves. */
    void releaseAll() {
        for (Runnable r : timers.values()) h.removeCallbacks(r);
        timers.clear();
        for (int code : heldKeys) SDLActivity.onNativeKeyUp(code);
        heldKeys.clear();
        if (mouseHeld) a.mouseAtGame(0, false);
        mouseHeld = false;
        if (rmbAtGame) a.rightAtGame(false);
        rmbAtGame = false;
        if (stickShown && a.stickView != null) a.stickView.external(false, 0, 0, 0, 0);
        stickShown = false;
        if (ringOpen) a.radialMenu().close();
        ringOpen = false;
        a.hideComboCard();
        a.wheelShown(false);
        for (MarkedKey k : views.values()) {
            k.animate().cancel();
            k.setTranslationX(0);
            k.setTranslationY(0);
            k.setTranslationZ(0);
            k.setScaleX(1);
            k.setScaleY(1);
            k.setAlpha(1);
            if (k != a.rmbButtonView() || !a.rightClickArmed) a.paintKey(k, false);
        }
    }

    // ---- the console (the editor shows it)

    void log(String line) {
        console.add(line);
        while (console.size() > 80) console.remove(0);
        if (onConsole != null) onConsole.run();
    }

    String consoleText() {
        return String.join("\n", console);
    }

    void clearConsole() {
        console.clear();
        if (onConsole != null) onConsole.run();
    }

    // ---- Lua → the app

    private static String str(Object[] a, int i) {
        if (i >= a.length || a[i] == null) throw new IllegalArgumentException("argument " + (i + 1) + " missing");
        return a[i].toString();
    }

    private static double num(Object[] a, int i) {
        if (i < a.length && a[i] instanceof Double) return (Double) a[i];
        throw new IllegalArgumentException("argument " + (i + 1) + " is not a number");
    }

    private static boolean bool(Object[] a, int i) {
        return i < a.length && Boolean.TRUE.equals(a[i]);
    }

    private MarkedKey view(Object[] args) {
        MarkedKey k = views.get(str(args, 0));
        if (k == null) throw new IllegalArgumentException("no key " + args[0]);
        return k;
    }

    @Override
    public Object call(String name, Object[] args) {
        switch (name) {
            case "code": {
                CustomLayout.Spec s = layout.find(str(args, 0));
                return s != null ? s.code : "";
            }
            case "key": {
                int code = keyCode(str(args, 0));
                if (bool(args, 1)) {
                    if (heldKeys.add(code)) SDLActivity.onNativeKeyDown(code);
                } else if (heldKeys.remove(code)) {
                    SDLActivity.onNativeKeyUp(code);
                }
                return null;
            }
            case "mouse": {
                String b = str(args, 0);
                int button = b.equals("right") ? MotionEvent.BUTTON_SECONDARY : b.equals("middle") ? MotionEvent.BUTTON_TERTIARY
                        : b.equals("left") ? MotionEvent.BUTTON_PRIMARY : -1;
                if (button < 0) throw new IllegalArgumentException("mouse button: left, right or middle, not " + b);
                boolean down = bool(args, 1);
                if (down == mouseHeld) return null;
                mouseHeld = down;
                a.mouseAtGame(down ? button : 0, down);
                return null;
            }
            case "rmb_game": {
                boolean down = bool(args, 0);
                if (down != rmbAtGame) a.rightAtGame(down);
                rmbAtGame = down;
                return null;
            }
            case "wheel":
                GameActivity.wheelNotch((float) num(args, 0));
                return null;
            case "mode":
                return a.cursorMode ? "cursor" : "touch";
            case "now":
                return (double) android.os.SystemClock.uptimeMillis();
            case "dp":
                return (double) a.dp((float) num(args, 0));
            case "after": {
                final int id = (int) num(args, 0);
                Runnable r = () -> {
                    timers.remove(id);
                    if (state == 0) return;
                    String err = Lua.call(state, "__timer", null, id, 0, 0);
                    if (err != null) fail("timer", err);
                };
                timers.put(id, r);
                h.postDelayed(r, Math.max(0, (long) num(args, 1)));
                return null;
            }
            case "cancel": {
                Runnable r = timers.remove((int) num(args, 0));
                if (r != null) h.removeCallbacks(r);
                return null;
            }
            case "stick":
                if (a.stickView == null) return null;
                if (args.length >= 4 && args[0] != null) {
                    a.stickView.external(true, (float) num(args, 0), (float) num(args, 1), (float) num(args, 2), (float) num(args, 3));
                    stickShown = true;
                } else if (stickShown) {
                    a.stickView.external(false, 0, 0, 0, 0);
                    stickShown = false;
                }
                return null;
            case "ring_open":
                a.radialMenu().open((float) num(args, 0), (float) num(args, 1));
                ringOpen = true;
                return null;
            case "ring_move":
                if (ringOpen) a.radialMenu().move((float) num(args, 0), (float) num(args, 1));
                return null;
            case "ring_close": {
                if (!ringOpen) return -1.0;
                int chosen = bool(args, 0) ? a.radialMenu().selected() : -1;
                a.radialMenu().close();
                ringOpen = false;
                return (double) chosen;
            }
            case "quickbar":
                a.qb.openQuickBar();
                return null;
            case "card":
                if (args.length >= 2 && args[0] != null && args[1] != null) a.showComboCard(view(args), args[1].toString());
                else a.hideComboCard();
                return null;
            case "arm":
                a.rightClickArmed = !a.rightClickArmed;
                return a.rightClickArmed;
            case "armed":
                return a.rightClickArmed;
            case "log":
                log(args.length > 0 && args[0] != null ? args[0].toString() : "nil");
                return null;
            default:
                return keyCall(name, args);
        }
    }

    /** k_*: a key's own look and place. */
    private Object keyCall(String name, Object[] args) {
        MarkedKey k = view(args);
        switch (name) {
            case "k_paint":
                a.paintKey(k, bool(args, 1));
                return null;
            case "k_move":
                k.setTranslationX((float) num(args, 1));
                k.setTranslationY((float) num(args, 2));
                return null;
            case "k_offset":
                return new double[] {k.getTranslationX(), k.getTranslationY()};
            case "k_back":
                k.animate().translationX(0).translationY(0).translationZ(0).scaleX(1f).scaleY(1f).alpha(1f)
                        .setDuration((long) num(args, 1)).setInterpolator(new android.view.animation.OvershootInterpolator(1.6f)).start();
                return null;
            case "k_stop":
                k.animate().cancel();
                return null;
            case "k_scale":
                k.setScaleX((float) num(args, 1));
                k.setScaleY((float) num(args, 1));
                return null;
            case "k_alpha":
                k.setAlpha((float) num(args, 1));
                return null;
            case "k_raise":
                k.setTranslationZ(bool(args, 1) ? a.dp(8f) : 0);
                return null;
            case "k_shrink":
                k.animate().scaleX(0f).scaleY(0f).alpha(0f).setDuration(150).start();
                return null;
            case "k_rect": {
                int[] at = new int[2];
                layer.getLocationOnScreen(at);
                return new double[] {at[0] + k.getLeft(), at[1] + k.getTop(), k.getWidth(), k.getHeight()};
            }
            case "k_text":
                k.setContentDescription(str(args, 1));
                a.paintKey(k, Boolean.TRUE.equals(k.getTag()));
                return null;
            case "k_corner":
                k.corner = args.length > 1 && args[1] != null ? args[1].toString() : null;
                k.invalidate();
                return null;
            case "k_marks": {
                int m = 0;
                for (String s : (args.length > 1 && args[1] != null ? args[1].toString() : "").split(" ")) {
                    switch (s) {
                        case "up": m |= GameActivity.MARK_UP; break;
                        case "down": m |= GameActivity.MARK_DOWN; break;
                        case "right": m |= GameActivity.MARK_RIGHT; break;
                        case "cross": m |= GameActivity.MARK_CROSS; break;
                        case "drum": m |= GameActivity.MARK_DRUM; break;
                        case "plusminus": m |= GameActivity.MARK_PLUSMINUS; break;
                        case "": break;
                        default: throw new IllegalArgumentException("unknown mark " + s);
                    }
                }
                k.marks = m;
                k.invalidate();
                return null;
            }
            case "k_wheel":
                a.wheelNextTo(k, bool(args, 1));
                return null;
            case "k_wheel_scroll":
                a.wheelScroll((float) num(args, 1));
                return null;
            case "k_rmb":
                a.setRmbKey(k);
                return null;
            default:
                throw new IllegalArgumentException("unknown call " + name);
        }
    }

    private static final Map<String, Integer> NAMES = new HashMap<>();

    static {
        String[][] alias = {
            {"shift", "SHIFT_LEFT"}, {"ctrl", "CTRL_LEFT"}, {"alt", "ALT_LEFT"}, {"esc", "ESCAPE"}, {"escape", "ESCAPE"},
            {"backspace", "DEL"}, {"delete", "FORWARD_DEL"}, {"up", "DPAD_UP"}, {"down", "DPAD_DOWN"},
            {"left", "DPAD_LEFT"}, {"right", "DPAD_RIGHT"}, {"home", "MOVE_HOME"}, {"end", "MOVE_END"},
            {"pageup", "PAGE_UP"}, {"pagedown", "PAGE_DOWN"}, {"insert", "INSERT"}, {"grave", "GRAVE"},
            {"minus", "MINUS"}, {"equals", "EQUALS"}, {"comma", "COMMA"}, {"period", "PERIOD"}, {"slash", "SLASH"},
            {"rshift", "SHIFT_RIGHT"}, {"rctrl", "CTRL_RIGHT"}, {"ralt", "ALT_RIGHT"}};
        for (String[] p : alias) NAMES.put(p[0], KeyEvent.keyCodeFromString("KEYCODE_" + p[1]));
    }

    /** A key's name in scripts → its Android key code (a…z, 0…9, f1…f12, enter, tab, space and the aliases above). */
    static int keyCode(String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        Integer c = NAMES.get(n);
        if (c != null) return c;
        int code = KeyEvent.keyCodeFromString("KEYCODE_" + n.toUpperCase(java.util.Locale.ROOT));
        if (code == KeyEvent.KEYCODE_UNKNOWN) throw new IllegalArgumentException("unknown key \"" + name + "\"");
        return code;
    }

    /** Whether the raw screen point is on one of the keys (a touch of the game is not then). */
    boolean onKey(float rawX, float rawY) {
        if (layer.getVisibility() != View.VISIBLE) return false;
        int[] at = new int[2];
        for (MarkedKey k : views.values()) {
            k.getLocationOnScreen(at);
            if (rawX >= at[0] && rawX < at[0] + k.getWidth() && rawY >= at[1] && rawY < at[1] + k.getHeight()) return true;
        }
        return false;
    }
}
