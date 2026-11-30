package com.factorynative;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The app's own logs, each switched on in the test screen (LauncherActivity, the "Журналы" check boxes) and off by
 * default: nothing is written then.
 *   APP     app.log: the game screen's life (start, pause, back), controls and input devices, keyboard, settings
 *   EXITS   exits.log: how this app's processes ended before (Android 11+ keeps it; ANRs with their thread dumps)
 *   ANR     anr.log: a watchdog of the UI thread (stuck for 2 s: its stack and the other threads, every 2 s)
 *   LOGCAT  logcat.txt: this app's Android log (GPU driver, ART, SDL), at most two files of 8 MB
 * Writes go to one background thread: the UI thread never waits for the storage.
 */
final class AppLog {
    static final int APP = 1, EXITS = 2, ANR = 4, LOGCAT = 8;
    static final String EXTRA = "appLogs";  // the flags, from the launcher to the game screen
    private static final long MAX_BYTES = 32L << 20;

    private static volatile int flags;
    private static ExecutorService writer;
    private static long written;
    private static Process logcat;
    private static Thread watchdog;

    private AppLog() {}

    /** In the game process, from the launcher's flags: starts what is switched on. */
    static synchronized void start(Context c, int f) {
        flags = f;
        if (f == 0) return;
        writer = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "fn-applog");
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        if (on(APP)) i("game screen: " + version(c) + ", " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                + ", Android " + android.os.Build.VERSION.RELEASE);
        if (on(EXITS)) writer.execute(() -> exitReasons(c));
        if (on(ANR)) startWatchdog();
        if (on(LOGCAT)) startLogcat();
    }

    static synchronized void stop() {
        if (watchdog != null) watchdog.interrupt();
        watchdog = null;
        if (logcat != null) logcat.destroy();
        logcat = null;
        if (writer != null) writer.shutdown();
    }

    static boolean on(int f) {
        return (flags & f) != 0;
    }

    /** A line of app.log (when on). */
    static void i(String text) {
        if (!on(APP)) return;
        String line = stamp() + " " + text + "\n";
        writer.execute(() -> append(Dirs.work("app.log"), line, true));
    }

    private static String stamp() {
        return new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(new Date());
    }

    private static void append(File f, String text, boolean counted) {
        if (counted) {
            if (written > MAX_BYTES) return;
            written += text.length();
        }
        try (FileOutputStream o = new FileOutputStream(f, true)) {
            o.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            // diagnostics only
        }
    }

    private static String version(Context c) {
        try {
            return c.getPackageName() + " " + c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return c.getPackageName();
        }
    }

    // ---- exits.log
    private static void exitReasons(Context c) {
        if (android.os.Build.VERSION.SDK_INT < 30) return;
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            java.util.List<android.app.ApplicationExitInfo> list = am.getHistoricalProcessExitReasons(c.getPackageName(), 0, 16);
            android.content.SharedPreferences p = c.getSharedPreferences("game", Context.MODE_PRIVATE);
            long seen = p.getLong("exitReasonsSeen", 0), newest = seen;
            StringBuilder sb = new StringBuilder();
            SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT);
            for (int i = list.size() - 1; i >= 0; i--) {  // oldest first
                android.app.ApplicationExitInfo e = list.get(i);
                if (e.getTimestamp() <= seen) continue;
                newest = Math.max(newest, e.getTimestamp());
                sb.append(df.format(new Date(e.getTimestamp()))).append(' ').append(e.getProcessName()).append(" pid ")
                        .append(e.getPid()).append(": ").append(exitReason(e.getReason())).append(", status ")
                        .append(e.getStatus()).append(", importance ").append(e.getImportance()).append(", pss ")
                        .append(e.getPss() / 1024).append(" MB, rss ").append(e.getRss() / 1024).append(" MB");
                if (e.getDescription() != null) sb.append(", \"").append(e.getDescription()).append('"');
                sb.append('\n');
                if (e.getReason() == android.app.ApplicationExitInfo.REASON_ANR) {
                    try (java.io.InputStream in = e.getTraceInputStream()) {
                        if (in != null) {
                            byte[] buf = new byte[8192];
                            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                            int n;
                            while (o.size() < 2 * 1024 * 1024 && (n = in.read(buf)) > 0) o.write(buf, 0, n);
                            sb.append("---- ANR traces ----\n").append(o.toString("UTF-8")).append("\n---- end ----\n");
                        }
                    } catch (Exception ignored) {
                        sb.append("(no traces)\n");
                    }
                }
            }
            if (sb.length() == 0) return;
            File f = Dirs.work("exits.log");
            if (f.length() > 8 * 1024 * 1024) f.delete();
            append(f, sb.toString(), false);
            p.edit().putLong("exitReasonsSeen", newest).apply();
        } catch (Throwable ignored) {
            // diagnostics only
        }
    }

    private static String exitReason(int r) {
        String[] names = {"unknown", "exit self", "signaled", "low memory", "crash (Java)", "crash (native)", "ANR",
                "initialization failure", "permission change", "excessive resource usage", "user requested",
                "user stopped", "dependency died", "other", "freezer", "package state change", "package updated"};
        return r >= 0 && r < names.length ? names[r] : "reason " + r;
    }

    // ---- anr.log: Android shows "the app is not responding" when the UI thread does not take a touch for ~5 s. A
    // watchdog posts to it every 0.5 s and, when the post has waited 2 s, writes where the UI thread is and the other
    // Java threads, then again every 2 s of the stall (at most 200 times).
    private static void startWatchdog() {
        android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
        Thread ut = android.os.Looper.getMainLooper().getThread();
        File f = Dirs.work("anr.log");
        if (f.length() > 4 * 1024 * 1024) f.delete();
        append(f, stamp() + " watchdog on\n", false);
        watchdog = new Thread(() -> {
            long[] ran = {System.nanoTime()};
            boolean[] posted = {false};
            long stallStart = 0, lastDump = 0;
            int dumps = 0;
            for (;;) {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    return;
                }
                synchronized (posted) {
                    if (!posted[0]) {
                        posted[0] = true;
                        ui.post(() -> {
                            synchronized (posted) {
                                posted[0] = false;
                                ran[0] = System.nanoTime();
                            }
                        });
                    }
                }
                long now = System.nanoTime(), late;
                synchronized (posted) {
                    late = posted[0] ? now - ran[0] : 0;
                }
                if (late < 2_000_000_000L) {
                    if (stallStart != 0)
                        append(f, String.format(Locale.ROOT, "%s UI thread free again after %.1f s\n", stamp(), (now - stallStart) / 1e9), false);
                    stallStart = 0;
                    continue;
                }
                if (stallStart == 0) stallStart = ran[0];
                if (now - lastDump < 2_000_000_000L || dumps >= 200) continue;
                lastDump = now;
                dumps++;
                StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "%s UI thread stuck for %.1f s:\n", stamp(), (now - stallStart) / 1e9));
                for (StackTraceElement e : ut.getStackTrace()) sb.append("    at ").append(e).append('\n');
                for (java.util.Map.Entry<Thread, StackTraceElement[]> t : Thread.getAllStackTraces().entrySet()) {
                    if (t.getKey() == ut || t.getValue().length == 0) continue;
                    sb.append("  thread ").append(t.getKey().getName()).append(" (").append(t.getKey().getState()).append(")\n");
                    for (int i = 0; i < Math.min(8, t.getValue().length); i++) sb.append("    at ").append(t.getValue()[i]).append('\n');
                }
                append(f, sb.toString(), false);
            }
        }, "fn-ui-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    // ---- logcat.txt: Android lets an app read only its own lines; from now on (-T 1), rotated at 8 MB
    private static void startLogcat() {
        try {
            File f = Dirs.work("logcat.txt");
            logcat = new ProcessBuilder("logcat", "-v", "threadtime", "-T", "1", "-f", f.getAbsolutePath(), "-r", "8192", "-n", "1")
                    .redirectErrorStream(true).start();
        } catch (Exception e) {
            i("logcat not started: " + e);
        }
    }
}
