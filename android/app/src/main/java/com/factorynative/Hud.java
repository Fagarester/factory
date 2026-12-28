package com.factorynative;

import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * The HUD strip at the top: FPS, UPS (libfnative) and battery watts twice a second, then CPU, RAM, GPU and the
 * multiplayer ping; panels open under it (frame time graph, CPU per core, GPU clock) by the gear menu's
 * "Производительность" switches. Hidden, it reads nothing.
 */
final class Hud {
    private final GameActivity act;
    private final DeviceStats dev;
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final float[] stats = new float[2 + 120];
    private final float[] graphFrames = new float[120];
    private final int[] gamePing = new int[5];
    private View root;
    private TextView fpsT, upsT, wattT, cpuLoad, ramLoad, gpuLoad, pingLoad;
    // the GPU's name: at the strip's left, outside its centring (the strip stays centred on its own items)
    private TextView gpuNameT;
    private View column;
    private LinearLayout row;
    private FrameGraph graph;
    // the gear menu's switch of the frame-time graph (made here: it acts on the graph)
    CheckBox graphBox;
    /** The strip's items in their order: the pref of each (shown or not), its name in the gear menu. */
    static final String[][] ITEMS = {
        {"hudFps", "FPS"}, {"hudUps", "UPS"}, {"hudWatts", "Ватты"}, {"hudCpu", "ЦП, %"}, {"hudGpu", "ГП, %"},
        {"hudRam", "RAM"}, {"hudPing", "Пинг"},
    };
    private TextView[] items;
    // the multiplayer ping (loader/netping.c), off until switched on
    private boolean pingOn;
    // "RAM в HUD": the game process's memory (in RAM and swapped out: processKb), every 5 s on a thread of its own
    private volatile boolean ramOn;
    private volatile String ramText;
    private Thread ramThread;

    Hud(GameActivity act, DeviceStats dev) {
        this.act = act;
        this.dev = dev;
    }

    private int dp(int v) {
        return act.dp(v);
    }

    private CheckBox box(String label) {
        CheckBox b = new CheckBox(act);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(13);
        b.setTypeface(android.graphics.Typeface.MONOSPACE);
        return b;
    }

    /**
     * The strip: the items shown (FPS, UPS, watts, ЦП, RAM, ГП, ping, each switched in the gear menu), as wide as they
     * are; the frame-time graph under it, as wide as the strip.
     */
    void addTo(android.view.ViewGroup layout, boolean on) {
        LinearLayout column = new LinearLayout(act);
        column.setOrientation(LinearLayout.VERTICAL);
        row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundColor(0x77000000);
        row.setPadding(dp(8), 0, dp(8), 0);
        fpsT = new TextView(act);
        upsT = new TextView(act);
        wattT = new TextView(act);
        cpuLoad = new TextView(act);
        gpuLoad = new TextView(act);
        ramLoad = new TextView(act);  // after ЦП and ГП (the user's choice, 2026-12-02)
        pingLoad = new TextView(act);  // last; only in a network game
        items = new TextView[] {fpsT, upsT, wattT, cpuLoad, gpuLoad, ramLoad, pingLoad};
        for (TextView t : items) {
            t.setTextColor(Color.WHITE);
            t.setTextSize(14);
            t.setTypeface(android.graphics.Typeface.MONOSPACE);
            row.addView(t, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        fpsT.setText("FPS –");
        upsT.setText("UPS –");
        wattT.setText("– W");
        cpuLoad.setText(Tr.t("ЦП –"));
        ramLoad.setText("RAM –");
        gpuLoad.setText(Tr.t("ГП –"));
        ramOn = act.gamePrefs().getBoolean("hudRam", false);
        startRamSampler();
        column.addView(row);

        graphBox = box(Tr.t("График времени кадра"));
        graph = new FrameGraph(act);
        graph.setVisibility(View.GONE);
        // as wide as the strip, under its middle: the strip's width given to it each time the strip changes size
        // (a MATCH_PARENT graph took the whole screen)
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(dp(160), dp(90));
        gp.gravity = Gravity.CENTER_HORIZONTAL;
        column.addView(graph, gp);
        row.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int w = Math.max(dp(120), r - l);
            if (gp.width != w) {
                gp.width = w;
                graph.post(() -> graph.setLayoutParams(gp));
            }
        });

        graphBox.setOnCheckedChangeListener((b, show) -> {
            graph.setVisibility(show ? View.VISIBLE : View.GONE);
            handler.removeCallbacks(graphTick);
            if (show && root != null && root.getVisibility() == View.VISIBLE) handler.post(graphTick);
        });
        shownItems();

        FrameLayout overlay = new FrameLayout(act);
        overlay.addView(column, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        this.column = column;
        gpuNameT = new TextView(act);
        gpuNameT.setTextColor(Color.WHITE);
        gpuNameT.setTextSize(14);
        gpuNameT.setTypeface(android.graphics.Typeface.MONOSPACE);
        gpuNameT.setBackgroundColor(0x77000000);  // as the strip
        gpuNameT.setGravity(Gravity.CENTER_VERTICAL);
        gpuNameT.setPadding(dp(8), 0, dp(8), 0);
        gpuNameT.setText(gpuName(act));
        overlay.addView(gpuNameT, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START));
        // right against the strip's left edge, as high as it, wherever the centred strip is
        View.OnLayoutChangeListener follow = (v, l, t, r, b, ol, ot, or, ob) -> v.post(this::placeGpuName);
        column.addOnLayoutChangeListener(follow);
        gpuNameT.addOnLayoutChangeListener(follow);
        gpuNameT.setVisibility(act.gamePrefs().getBoolean("hudGpuName", false) ? View.VISIBLE : View.GONE);
        layout.addView(overlay, new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT,
                RelativeLayout.LayoutParams.WRAP_CONTENT));
        root = overlay;
        show(on);
    }

    private void placeGpuName() {
        if (gpuNameT == null || row == null) return;
        int h = row.getHeight();
        if (h > 0 && gpuNameT.getHeight() != h) {
            android.view.ViewGroup.LayoutParams lp = gpuNameT.getLayoutParams();
            lp.height = h;
            gpuNameT.setLayoutParams(lp);
        }
        gpuNameT.setX(column.getLeft() - gpuNameT.getWidth());
        gpuNameT.setY(column.getTop());
    }

    boolean gpuNameOn() {
        return act.gamePrefs().getBoolean("hudGpuName", false);
    }

    /** "Название ГП" (gear menu): the GPU's name at the strip's left; remembered. */
    void setGpuName(boolean on) {
        act.gamePrefs().edit().putBoolean("hudGpuName", on).apply();
        if (gpuNameT != null) gpuNameT.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    /**
     * The GPU's name as its driver gives it (GL_RENDERER: "Adreno (TM) 740", "Mali-G715"), asked once from a 1 x 1
     * EGL context of our own on a thread and kept; until then the kind the device's files tell (Adreno, Mali).
     */
    private static String gpuName(GameActivity act) {
        String kept = act.gamePrefs().getString("gpuRenderer", null);
        if (kept != null) return kept;
        new Thread(() -> {
            String r = glRenderer();
            if (r == null || r.isEmpty()) return;
            act.gamePrefs().edit().putString("gpuRenderer", r).apply();
            act.runOnUiThread(() -> {
                Hud h = act.hud();
                if (h != null && h.gpuNameT != null) h.gpuNameT.setText(r);
            });
        }, "fnative-gpuname").start();
        return DeviceStats.gpuName();
    }

    private static String glRenderer() {
        android.opengl.EGLDisplay d = android.opengl.EGL14.eglGetDisplay(android.opengl.EGL14.EGL_DEFAULT_DISPLAY);
        if (d == android.opengl.EGL14.EGL_NO_DISPLAY) return null;
        int[] v = new int[2];
        if (!android.opengl.EGL14.eglInitialize(d, v, 0, v, 1)) return null;
        android.opengl.EGLConfig[] cfg = new android.opengl.EGLConfig[1];
        int[] n = new int[1];
        int[] attrs = {android.opengl.EGL14.EGL_RENDERABLE_TYPE, android.opengl.EGL14.EGL_OPENGL_ES2_BIT,
            android.opengl.EGL14.EGL_SURFACE_TYPE, android.opengl.EGL14.EGL_PBUFFER_BIT, android.opengl.EGL14.EGL_NONE};
        if (!android.opengl.EGL14.eglChooseConfig(d, attrs, 0, cfg, 0, 1, n, 0) || n[0] == 0) return null;
        android.opengl.EGLContext c = android.opengl.EGL14.eglCreateContext(d, cfg[0], android.opengl.EGL14.EGL_NO_CONTEXT,
                new int[] {android.opengl.EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, android.opengl.EGL14.EGL_NONE}, 0);
        android.opengl.EGLSurface s = android.opengl.EGL14.eglCreatePbufferSurface(d, cfg[0],
                new int[] {android.opengl.EGL14.EGL_WIDTH, 1, android.opengl.EGL14.EGL_HEIGHT, 1, android.opengl.EGL14.EGL_NONE}, 0);
        String r = null;
        if (c != android.opengl.EGL14.EGL_NO_CONTEXT && s != android.opengl.EGL14.EGL_NO_SURFACE
                && android.opengl.EGL14.eglMakeCurrent(d, s, s, c)) {
            r = android.opengl.GLES20.glGetString(android.opengl.GLES20.GL_RENDERER);
            android.opengl.EGL14.eglMakeCurrent(d, android.opengl.EGL14.EGL_NO_SURFACE, android.opengl.EGL14.EGL_NO_SURFACE,
                    android.opengl.EGL14.EGL_NO_CONTEXT);
        }
        if (s != android.opengl.EGL14.EGL_NO_SURFACE) android.opengl.EGL14.eglDestroySurface(d, s);
        if (c != android.opengl.EGL14.EGL_NO_CONTEXT) android.opengl.EGL14.eglDestroyContext(d, c);
        return r;
    }

    /** On or off (the gear menu); remembered. */
    void show(boolean on) {
        act.gamePrefs().edit().putBoolean("hud", on).apply();
        if (root == null) return;
        root.setVisibility(on ? View.VISIBLE : View.GONE);
        handler.removeCallbacks(tick);
        handler.removeCallbacks(graphTick);
        if (on) {
            handler.post(tick);
            if (graph.getVisibility() == View.VISIBLE) handler.post(graphTick);
        }
    }

    void setPing(boolean on) {
        pingOn = on;
        try {
            GameActivity.nativeSetGamePing(on);
        } catch (UnsatisfiedLinkError ignored) {
            // the loader is not there yet: set again with the next change
        }
        shownItems();
    }

    boolean pingOn() {
        return pingOn;
    }

    void setRam(boolean on) {
        ramOn = on;
        shownItems();
    }

    /** Whether the strip shows item i (ITEMS); FPS, UPS, watts, ЦП and ГП on by default, RAM and ping off. */
    boolean itemOn(int i) {
        String key = ITEMS[i][0];
        if (key.equals("hudRam")) return ramOn;
        if (key.equals("hudPing")) return pingOn;
        return act.gamePrefs().getBoolean(key, true);
    }

    /** Item i (ITEMS) shown or not; remembered. */
    void setItem(int i, boolean on) {
        String key = ITEMS[i][0];
        act.gamePrefs().edit().putBoolean(key, on).apply();
        if (key.equals("hudRam")) setRam(on);
        else if (key.equals("hudPing")) setPing(on);
        shownItems();
        if (on && root != null && root.getVisibility() == View.VISIBLE) update();
    }

    /** The items shown as chosen (ping: only while there is one), a gap between them, none before the first. */
    private void shownItems() {
        if (items == null) return;
        boolean first = true;
        for (int i = 0; i < items.length; i++) {
            boolean on = itemOn(i) && (items[i] != pingLoad || pingShown);
            items[i].setVisibility(on ? View.VISIBLE : View.GONE);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) items[i].getLayoutParams();
            lp.setMargins(on && !first ? dp(10) : 0, dp(2), 0, dp(2));
            items[i].setLayoutParams(lp);
            if (on) first = false;
        }
    }

    private boolean pingShown;  // a network game: the ping has something to show

    boolean ramOn() {
        return ramOn;
    }

    void stop() {
        handler.removeCallbacksAndMessages(null);
        if (ramThread != null) ramThread.interrupt();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            update();
            handler.postDelayed(this, 500);
        }
    };

    // ~30 updates a second while the graph is shown (smooth scrolling, cheap)
    private final Runnable graphTick = new Runnable() {
        @Override public void run() {
            try {
                GameActivity.nativeFrames(graphFrames);
            } catch (UnsatisfiedLinkError e) {
                return;
            }
            graph.setFrames(graphFrames);
            handler.postDelayed(this, 33);
        }
    };

    private int madeLast, seenLast;
    private long madeAt;

    private void update() {
        try {
            GameActivity.nativeStats(stats);
        } catch (UnsatisfiedLinkError e) {
            return;
        }
        // the game's frames, and with those made between them (nvk_fg.h)
        long now = android.os.SystemClock.uptimeMillis();
        int made = GameActivity.nativeGenerated();
        int seen = GameActivity.nativeShown();
        float more = madeAt > 0 && now > madeAt ? (made - madeLast) * 1000f / (now - madeAt) : 0, all = stats[0] + more;
        if (seen != 0 && now > madeAt) all = (seen - seenLast) * 1000f / (now - madeAt);  // what the screen has shown of them
        madeLast = made;
        seenLast = seen;
        madeAt = now;
        int limit = act.getSharedPreferences("game", android.content.Context.MODE_PRIVATE).getInt("fpsLimit", 0);
        String fps = String.format(Locale.ROOT, "FPS %2.0f", stats[0]) + (limit > 0 ? "/" + limit : "");  // held by the player's own limit
        fpsT.setText(more >= 1 ? fps + String.format(Locale.ROOT, "→%.0f", all) : fps);
        upsT.setText(String.format(Locale.ROOT, "UPS %2.0f", stats[1]));
        if (itemOn(2)) wattT.setText(dev.batteryWatts());
        if (ramOn) ramLoad.setText(ramText != null ? ramText : "RAM –");
        String ping = pingText();
        if (pingShown != (ping != null)) {
            pingShown = ping != null;
            shownItems();
        }
        if (ping != null) pingLoad.setText(ping);
        if (itemOn(3)) updateCpu();
        if (itemOn(4)) updateGpu();
    }

    private void updateCpu() {
        int[] loads = dev.coreLoads();
        int avg = -1;
        if (loads != null) {
            int sum = 0;
            for (int v : loads) sum += v;
            avg = sum / dev.cores;
        }
        int game = dev.processLoad();
        cpuLoad.setText(avg >= 0 ? Tr.t("ЦП ") + avg + "%" : game >= 0 ? Tr.t("ЦП ") + game + "%" : Tr.t("ЦП –"));
    }

    private void updateGpu() {
        long busy = DeviceStats.firstNumber(DeviceStats.GPU_BUSY);
        gpuLoad.setText(busy >= 0 ? Tr.t("ГП ") + busy + "%" : Tr.t("ГП –"));
    }

    /** The network ping, or null when not in a network game: the game's own peers and our tunnel (NetPage). */
    private String pingText() {
        if (!pingOn) return null;
        try {
            GameActivity.nativeGamePing(gamePing);
        } catch (UnsatisfiedLinkError e) {
            gamePing[0] = 0;
        }
        int lo = -1, hi = -1;
        if (gamePing[1] > 0) {  // the game's servers (Factorio's ping) or its clients (ICMP)
            lo = gamePing[2];
            hi = gamePing[3];
        }
        NetPage net = act.netPage();
        int[] tun = net != null ? net.tunnelPing() : null;  // our network: players behind the host's loopback
        boolean tunnelOn = net != null && net.tunnelActive();
        if (tun != null && (gamePing[4] > 0 || gamePing[1] == 0)) {
            lo = lo < 0 ? tun[0] : Math.min(lo, tun[0]);
            hi = Math.max(hi, tun[1]);
        }
        if (hi < 0) return gamePing[0] > 0 || tunnelOn && !net.tunnelHostAlone() ? Tr.t("пинг –") : null;
        return Tr.t("пинг ") + (lo == hi ? String.valueOf(hi) : lo + "–" + hi) + Tr.t(" мс");
    }

    /**
     * The game process's memory in KB: in RAM plus swapped out (VmRSS + VmSwap of /proc/self/status: kernel counters,
     * no walk). Debug.getMemoryInfo read /proc/self/smaps (92k lines on a megabase) every 5 s, walking the page tables
     * of gigabytes under the process's memory lock while the game and the GPU driver waited for it (Mali phone,
     * 2026-12-12). The GPU driver's memory (textures) is not in this count.
     */
    static long processKb() {
        long rss = 0, swap = 0;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/self/status"))) {
            for (String l; (l = r.readLine()) != null; ) {
                if (l.startsWith("VmRSS:")) rss = Long.parseLong(l.replaceAll("[^0-9]", ""));
                else if (l.startsWith("VmSwap:")) swap = Long.parseLong(l.replaceAll("[^0-9]", ""));
            }
        } catch (java.io.IOException | NumberFormatException e) {
            return 0;
        }
        return rss + swap;
    }

    private void startRamSampler() {
        if (ramThread != null) return;
        ramThread = new Thread(() -> {
            for (;;) {
                try {
                    if (!ramOn) {
                        Thread.sleep(1000);
                        continue;
                    }
                    long kb = processKb();
                    if (kb > 0) ramText = "RAM " + String.format(Locale.ROOT, "%.1f", kb / 1048576.0) + Tr.t(" ГБ");
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    return;
                } catch (Throwable ignored) {
                    // diagnostics only
                }
            }
        }, "fn-hud-ram");
        ramThread.setDaemon(true);
        ramThread.setPriority(Thread.MIN_PRIORITY);
        ramThread.start();
    }

    /** Frame times as bars; lines at 16.7 ms (60 FPS) and 33.3 ms (30 FPS). */
    private static final class FrameGraph extends View {
        private final android.graphics.Paint bar = new android.graphics.Paint(), line = new android.graphics.Paint(),
                label = new android.graphics.Paint();
        private float[] frames = new float[0];
        private static final float[] GUIDES = {16.7f, 33.3f};

        FrameGraph(android.content.Context c) {
            super(c);
            setBackgroundColor(0x55000000);
            line.setColor(0x88FFFFFF);
            line.setStrokeWidth(2);
            label.setColor(0xCCFFFFFF);
            label.setTextSize(22);
            label.setAntiAlias(true);
        }

        void setFrames(float[] src) {
            if (frames.length != src.length) frames = new float[src.length];
            System.arraycopy(src, 0, frames, 0, frames.length);
            invalidate();
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), h = getHeight(), max = 50f;  // ms at the top
            int n = frames.length;
            if (n == 0) return;
            float bw = w / n;
            for (int i = 0; i < n; i++) {
                float ms = frames[i];
                if (ms <= 0) continue;
                bar.setColor(ms <= 17.5f ? 0xAA44DD44 : ms <= 34f ? 0xAAFFCC00 : 0xAAFF4444);
                float top = h - Math.min(ms, max) / max * h;
                c.drawRect(i * bw, top, (i + 1) * bw - 1, h, bar);
            }
            for (float ms : GUIDES) {
                float y = h - ms / max * h;
                c.drawLine(0, y, w, y, line);
                c.drawText(ms < 20 ? "16.7" : "33.3", 4, y - 4, label);
            }
            c.drawText(String.format(Locale.ROOT, "%.1f ms", frames[n - 1]), w - 110, 24, label);
        }
    }
}
