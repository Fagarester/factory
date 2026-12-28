package com.factorynative;

import android.os.Build;
import android.view.Display;
import android.view.Surface;
import android.view.SurfaceControl;
import android.view.SurfaceView;
import android.view.WindowManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TreeSet;

/**
 * Frame generation needs a screen of twice the game's frames. Android has several ways to ask for one and the makers' systems
 * heed different ones (RedMagic 11, outside its game mode: a window's mode and a surface's rate of 120 both gave 60). They are
 * tried one after another until the screen is fast enough; the one that worked is the first the next time. RedMagic at the start of
 * the game answers to none of them alone, but to way 0 right after way 8 (four times, 2026-12-26): so that pair first. Asked for more
 * than the player has set in the system it gives 60 (144 at a setting of 120, 2026-12-28): the rate the screen had at the start, before
 * the game's window, is asked for, others only when that does not help. What came of each is in Download/FactorioNative/screen.txt.
 */
final class ScreenRate {
    private static final int WAYS = 9;
    private static final long SETTLE = 2500, QUICK = 700, AGAIN = 10000, LONG = 60000;  // ms for the screen to follow; between rounds that did not help, when it is no use to hurry

    private final GameActivity a;
    private int asked = -1;     // frames a second wished for, 0: none
    private int target;         // the screen's, that is asked for
    private int own;            // the most it has had by itself: the player's setting
    private int seen;
    private long since;
    private Surface surface;    // asked for; a new one (back from the background) knows nothing yet
    private int way, tried;
    private long at;
    private boolean good, ever;  // ever: since the start
    private String was;
    private int lines;

    ScreenRate(GameActivity a) {
        this.a = a;
        way = a.gamePrefs().getInt("screenWay", 0) % WAYS;
    }

    private Display display() {
        return a.getWindowManager().getDefaultDisplay();
    }

    /** Its frames a second for this app. A game may be held to a lower rate than the mode's (Android's limits for games): that one. */
    int hz() {
        return Math.round(Math.min(display().getRefreshRate(), display().getMode().getRefreshRate()));
    }

    /** The most this screen can. */
    int most() {
        float m = 60;
        for (Display.Mode x : display().getSupportedModes()) m = Math.max(m, x.getRefreshRate());
        return Math.round(m);
    }

    /** "60", "144 (60)": the mode's, and what the app is told, when it is another; the modes there are. */
    String text() {
        TreeSet<Integer> all = new TreeSet<>();
        for (Display.Mode m : display().getSupportedModes()) all.add(Math.round(m.getRefreshRate()));
        int mode = Math.round(display().getMode().getRefreshRate()), told = Math.round(display().getRefreshRate());
        return String.format(Tr.t("Экран сейчас: %d Гц"), mode) + (told != mode ? " (" + told + ")" : "") + " · " + android.text.TextUtils.join(" / ", all);
    }

    /** Often, from the menu's thread: view: the game's; rate: the frames a second that are made; generated: with those between. */
    void tick(SurfaceView view, int rate, boolean generated) {
        if (Build.VERSION.SDK_INT < 30 || view == null) return;
        Surface s = view.getHolder().getSurface();
        if (s == null || !s.isValid()) return;
        long now = android.os.SystemClock.uptimeMillis();
        int want = generated ? rate : 0;
        if (!generated) {
            if (rate == -asked && s == surface) return;
            ask(view, s, 0, 0);
            try {
                s.setFrameRate(rate, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE);
            } catch (RuntimeException e) {
                AppLog.i("surface frame rate refused: " + e);
            }
            asked = -rate;
            surface = s;
            return;
        }
        int hz = hz();
        if (hz != seen) {  // the player changed it, or one of the ways helped
            seen = hz;
            own = Math.max(own, hz);
        }
        String text = text();
        if (!text.equals(was)) note(was = text);
        if (want != asked || s != surface) {
            asked = want;
            since = now;
            target = target(want, 0);
            surface = s;
            tried = 0;
            good = false;
            if (hz * 10 < target * 9) way = WAYS - 1;  // then 0
            ask(view, s, way, target);
            at = now;
            return;
        }
        // a rate between is enough: asked on it would only be disturbed
        boolean fast = hz * 10 >= target * 9 || hz >= 110 && hz >= own;
        if (now - at < (ever || tried >= WAYS ? SETTLE : QUICK)) return;
        if (fast) {
            if (!good) {
                good = ever = true;
                note("way " + way + ", " + target + " asked for: good, " + hz);
                a.gamePrefs().edit().putInt("screenWay", way).apply();
            }
            return;
        }
        if (good) {  // it was, and is not any more: the round from this one on
            good = false;
            tried = 0;
            at = since = now;
            ask(view, s, way, target);
            return;
        }
        if (tried >= WAYS) {  // held at that rate by the system (a recording of the screen): asked again now and then
            if (now - at < (now - since < LONG ? SETTLE : AGAIN)) return;
            // the pair that has helped most often, for each rate in turn; way 1 between: no wish at all, the system does as it is set
            int step = tried++ - WAYS;
            way = new int[] {WAYS - 1, 0, 1}[step % 3];
            target = target(want, step / 3);
            if (step < 12) note("again, way " + way + ", " + target + " asked for: " + hz);
            ask(view, s, way, target);
            at = now;
            return;
        }
        note("way " + way + ", " + target + " asked for: " + hz);
        if (++tried == WAYS) note("none of the ways helps");
        way = (way + 1) % WAYS;
        ask(view, s, way, target);
        at = now;
    }

    /** What to ask the screen for: what it had by itself, if that is enough for twice the game's frames; in later rounds the others. */
    private int target(int want, int round) {
        if (want < 120) return want;
        int first = own >= 110 ? Math.min(own, want) : 120;
        return round % 2 == 0 ? first : first == want ? 120 : want;
    }

    /** The mode (the size as it is) with at least that many frames a second: the slowest such, or the fastest there is. */
    private Display.Mode mode(int hz, boolean fastest) {
        Display.Mode now = display().getMode(), best = null;
        for (Display.Mode m : display().getSupportedModes()) {
            if (m.getPhysicalWidth() != now.getPhysicalWidth() || m.getPhysicalHeight() != now.getPhysicalHeight() || m.getRefreshRate() < hz - 1) continue;
            if (best == null || (fastest ? m.getRefreshRate() > best.getRefreshRate() : m.getRefreshRate() < best.getRefreshRate())) best = m;
        }
        return best;
    }

    private void ask(SurfaceView view, Surface s, int way, int hz) {
        Display.Mode slow = hz > 0 ? mode(hz, false) : null, fast = hz >= most() ? mode(hz, true) : slow;  // never more than asked for: 144 at a setting of 120 gives 60
        int id = 0;
        float window = 0, surf = 0, control = 0, views = 0;
        if (slow != null) switch (way) {
            case 0: id = slow.getModeId(); window = slow.getRefreshRate(); surf = hz; break;
            case 1: break;  // nothing: the player's own setting of the screen, without a wish in its way
            case 2: id = fast.getModeId(); window = surf = fast.getRefreshRate(); break;
            case 3: window = slow.getRefreshRate(); break;
            case 4: window = fast.getRefreshRate(); break;
            case 5: id = fast.getModeId(); break;
            case 6: surf = fast.getRefreshRate(); break;
            case 7: control = fast.getRefreshRate(); id = fast.getModeId(); break;
            default: views = fast.getRefreshRate(); window = views; break;
        }
        try {
            WindowManager.LayoutParams w = a.getWindow().getAttributes();
            w.preferredDisplayModeId = id;
            w.preferredRefreshRate = window;
            a.getWindow().setAttributes(w);
            if (Build.VERSION.SDK_INT >= 31) s.setFrameRate(surf, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, Surface.CHANGE_FRAME_RATE_ALWAYS);
            else s.setFrameRate(surf, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
            SurfaceControl c = view.getSurfaceControl();
            if (control > 0 && c != null && c.isValid())
                try (SurfaceControl.Transaction t = new SurfaceControl.Transaction()) {
                    if (Build.VERSION.SDK_INT >= 31) t.setFrameRate(c, control, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, Surface.CHANGE_FRAME_RATE_ALWAYS);
                    else t.setFrameRate(c, control, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
                    t.apply();
                }
            if (Build.VERSION.SDK_INT >= 35) {
                view.setRequestedFrameRate(views);
                a.getWindow().getDecorView().setRequestedFrameRate(views);
            }
        } catch (RuntimeException e) {
            if (hz > 0) note("way " + way + " refused: " + e);
        }
    }

    private void note(String s) {
        AppLog.i("screen: " + s);
        if (lines++ > 300) return;
        try {
            Files.write(Dirs.work("screen.txt").toPath(), (new SimpleDateFormat("HH:mm:ss ", Locale.ROOT).format(new Date()) + s + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, lines == 1 ? StandardOpenOption.TRUNCATE_EXISTING : StandardOpenOption.APPEND);
        } catch (IOException ignored) {
            // the note only
        }
    }
}
