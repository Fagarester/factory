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
    private TextView text, cpuLoad, ramLoad, gpuLoad, pingLoad, cpuPanel, gpuPanel;
    private FrameGraph graph;
    // the gear menu's switches of the panels (made here: they act on the panels)
    CheckBox graphBox, cpuBox, gpuBox;
    // the multiplayer ping (loader/netping.c), off until switched on
    private boolean pingOn;
    // "RAM в HUD": the game process's memory as Android counts it (total PSS: Java, native, graphics), sampled every
    // 5 s on a thread of its own (Debug.getMemoryInfo reads /proc/self/smaps: slow for a big process)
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

    private TextView panel() {
        TextView t = new TextView(act);
        t.setTextColor(Color.WHITE);
        t.setTextSize(12);
        t.setTypeface(android.graphics.Typeface.MONOSPACE);
        t.setBackgroundColor(0x55000000);
        t.setPadding(dp(6), dp(2), dp(6), dp(4));
        t.setVisibility(View.GONE);
        return t;
    }

    /** One strip that never changes size; panels open under it, side by side, flush with the strip. */
    void addTo(android.view.ViewGroup layout, boolean on) {
        LinearLayout column = new LinearLayout(act);
        column.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundColor(0x77000000);
        row.setPadding(dp(8), 0, dp(4), 0);
        text = new TextView(act);
        text.setTextColor(Color.WHITE);
        text.setTextSize(14);
        text.setTypeface(android.graphics.Typeface.MONOSPACE);
        text.setText("FPS – · UPS – · – W");
        row.addView(text);

        graphBox = box(Tr.t("График времени кадра"));
        cpuBox = box(Tr.t("ЦП по ядрам"));
        gpuBox = box(Tr.t("Частота ГП"));
        cpuLoad = new TextView(act);
        ramLoad = new TextView(act);  // right after ЦП (the user's choice, 2026-11-26)
        gpuLoad = new TextView(act);
        pingLoad = new TextView(act);  // after ЦП and ГП; only in a network game
        for (TextView t : new TextView[] {cpuLoad, ramLoad, gpuLoad, pingLoad}) {
            t.setTextColor(Color.WHITE);
            t.setTextSize(14);
            t.setTypeface(android.graphics.Typeface.MONOSPACE);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tp.setMargins(dp(10), dp(2), 0, dp(2));
            row.addView(t, tp);
        }
        cpuLoad.setText(Tr.t("ЦП –"));
        ramLoad.setText("RAM –");
        ramOn = act.gamePrefs().getBoolean("hudRam", false);
        ramLoad.setVisibility(ramOn ? View.VISIBLE : View.GONE);
        startRamSampler();
        gpuLoad.setText(Tr.t("ГП –"));
        pingLoad.setVisibility(View.GONE);
        column.addView(row);

        LinearLayout panels = new LinearLayout(act);
        panels.setOrientation(LinearLayout.HORIZONTAL);
        graph = new FrameGraph(act);
        graph.setVisibility(View.GONE);
        panels.addView(graph, new LinearLayout.LayoutParams(dp(260), dp(90)));
        cpuPanel = panel();
        panels.addView(cpuPanel);
        gpuPanel = panel();
        panels.addView(gpuPanel);
        column.addView(panels);

        graphBox.setOnCheckedChangeListener((b, show) -> {
            graph.setVisibility(show ? View.VISIBLE : View.GONE);
            handler.removeCallbacks(graphTick);
            if (show) handler.post(graphTick);
        });
        cpuBox.setOnCheckedChangeListener((b, show) -> cpuPanel.setVisibility(show ? View.VISIBLE : View.GONE));
        gpuBox.setOnCheckedChangeListener((b, show) -> gpuPanel.setVisibility(show ? View.VISIBLE : View.GONE));

        FrameLayout overlay = new FrameLayout(act);
        overlay.addView(column, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        layout.addView(overlay, new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT,
                RelativeLayout.LayoutParams.WRAP_CONTENT));
        root = overlay;
        show(on);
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
    }

    boolean pingOn() {
        return pingOn;
    }

    void setRam(boolean on) {
        ramOn = on;
        if (ramLoad != null) ramLoad.setVisibility(on ? View.VISIBLE : View.GONE);
    }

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

    private void update() {
        try {
            GameActivity.nativeStats(stats);
        } catch (UnsatisfiedLinkError e) {
            return;
        }
        text.setText(String.format(Locale.ROOT, "FPS %2.0f · UPS %2.0f · %s", stats[0], stats[1], dev.batteryWatts()));
        ramLoad.setVisibility(ramOn ? View.VISIBLE : View.GONE);
        if (ramOn) ramLoad.setText(ramText != null ? ramText : "RAM –");
        String ping = pingText();
        pingLoad.setVisibility(ping != null ? View.VISIBLE : View.GONE);
        if (ping != null) pingLoad.setText(ping);
        updateCpu();
        updateGpu();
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
        if (cpuPanel.getVisibility() != View.VISIBLE) return;
        StringBuilder sb = new StringBuilder();
        for (int c = 0; c < dev.cores; c++) {
            String cur = DeviceStats.coreMhz(c, "scaling_cur_freq"), max = DeviceStats.coreMhz(c, "cpuinfo_max_freq");
            sb.append(String.format(Locale.ROOT, Tr.t("cpu%d %5s/%-5s МГц %4s"), c, cur != null ? cur : "–",
                    max != null ? max : "–", loads != null ? loads[c] + "%" : "–"));
            if (c < dev.cores - 1) sb.append('\n');
        }
        if (game >= 0) sb.append(String.format(Locale.ROOT, Tr.t("\nигра  %d%% всех ядер"), game));
        cpuPanel.setText(sb);
    }

    private void updateGpu() {
        long busy = DeviceStats.firstNumber(DeviceStats.GPU_BUSY);
        gpuLoad.setText(busy >= 0 ? Tr.t("ГП ") + busy + "%" : Tr.t("ГП –"));
        if (gpuPanel.getVisibility() != View.VISIBLE) return;
        long cur = DeviceStats.firstNumber(DeviceStats.GPU_FREQ), max = DeviceStats.firstNumber(DeviceStats.GPU_MAX);
        gpuPanel.setText(String.format(Locale.ROOT, Tr.t("%s\nчастота %s/%s МГц\nзагрузка %s"), DeviceStats.gpuName(),
                cur > 0 ? DeviceStats.toMhz(cur) : "–", max > 0 ? DeviceStats.toMhz(max) : "–", busy >= 0 ? busy + "%" : "–"));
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

    private void startRamSampler() {
        if (ramThread != null) return;
        ramThread = new Thread(() -> {
            for (;;) {
                try {
                    if (!ramOn) {
                        Thread.sleep(1000);
                        continue;
                    }
                    android.os.Debug.MemoryInfo mi = new android.os.Debug.MemoryInfo();
                    android.os.Debug.getMemoryInfo(mi);
                    ramText = "RAM " + String.format(Locale.ROOT, "%.1f", mi.getTotalPss() / 1048576.0) + Tr.t(" ГБ");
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
