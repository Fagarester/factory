package com.factorynative;

import android.graphics.Color;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The benchmark of the test screen: wait for the map (game ticks), 10 s warm-up, then N seconds of one-second samples
 * (FPS, UPS, watts, CPU, GPU, clocks); writes the report (a "#lab" line for the lab run's summary) and ends the game
 * process.
 */
final class Benchmark {
    private static final int WARMUP = 10;
    private final GameActivity act;
    private final DeviceStats dev;
    private final int seconds;
    private final String out, info;
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final long[] counters = new long[2], prev = new long[2];
    // CPU time per game tick over the measurement (loader/tick.c): {ticks, update thread ns, game ns}
    private final long[] tickCpu0 = new long[3], tickCpu1 = new long[3];
    private final List<float[]> samples = new ArrayList<>();
    private int phase, clock;  // phase 0 wait for ticks, 1 warm-up, 2 measuring
    private TextView label;
    // the menu scenes' benchmark (MenuScenes): each sample tagged by the scene running; the first SCENE_SKIP seconds of
    // each scene (its loading) are not counted; done when every chosen scene has its seconds, or after `seconds`
    private static final int SCENE_SKIP = 3;
    private final List<String> scenes;
    private final int sceneSeconds;
    private final List<String> tags = new ArrayList<>();
    private final java.util.Map<String, Integer> sceneCount = new java.util.HashMap<>();
    private String lastScene = "";
    private int sceneAge;

    Benchmark(GameActivity act, DeviceStats dev, int seconds, String out, String info, List<String> scenes,
              int sceneSeconds) {
        this.act = act;
        this.dev = dev;
        this.seconds = seconds;
        this.out = out;
        this.info = info;
        this.scenes = scenes != null && !scenes.isEmpty() ? scenes : null;
        this.sceneSeconds = sceneSeconds;
    }

    /** A scene benchmark's step: the scene now; true when every chosen scene has been measured long enough. */
    private boolean sceneStep() {
        java.io.File gd = act.gameDir();
        String now = gd != null ? MenuScenes.current(gd) : "";
        if (!now.equals(lastScene)) {
            lastScene = now;
            sceneAge = 0;
        }
        sceneAge++;
        boolean counted = sceneAge > SCENE_SKIP && !now.isEmpty();
        tags.add(counted ? now : null);
        if (counted) sceneCount.merge(now, 1, Integer::sum);
        int need = Math.max(1, sceneSeconds - SCENE_SKIP - 1);
        for (String sc : scenes)
            if (sceneCount.getOrDefault(sc, 0) < need) return false;
        return true;
    }

    void start(android.view.ViewGroup layout) {
        label = new TextView(act);
        label.setTextColor(Color.WHITE);
        label.setTextSize(14);
        label.setBackgroundColor(0x99000000);
        label.setPadding(act.dp(10), act.dp(4), act.dp(10), act.dp(4));
        label.setText(Tr.t("Замер: ждём загрузку карты…"));
        FrameLayout overlay = new FrameLayout(act);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        p.setMargins(0, 0, 0, act.dp(60));
        overlay.addView(label, p);
        layout.addView(overlay, new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT,
                RelativeLayout.LayoutParams.MATCH_PARENT));
        AppLog.i("benchmark: " + seconds + " s after " + WARMUP + " s of warm-up -> " + out);
        handler.postDelayed(tick, 1000);
    }

    void stop() {
        handler.removeCallbacksAndMessages(null);
    }

    private static void tickCpuRead(long[] v) {
        try {
            GameActivity.nativeTickCpu(v);
        } catch (UnsatisfiedLinkError e) {
            java.util.Arrays.fill(v, 0);
        }
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            try {
                GameActivity.nativeCounters(counters);
            } catch (UnsatisfiedLinkError e) {
                return;
            }
            long ticks = counters[0] - prev[0], frames = counters[1] - prev[1];
            boolean first = prev[1] == 0;
            prev[0] = counters[0];
            prev[1] = counters[1];
            if (!first) {
                if (phase == 0 && ticks > 10) {
                    phase = 1;
                    clock = 0;
                }
                if (phase == 1 && ++clock >= WARMUP) {
                    phase = 2;
                    clock = 0;
                    tickCpuRead(tickCpu0);  // CPU time per tick from here
                } else if (phase == 2) {
                    long cur = DeviceStats.firstNumber(DeviceStats.GPU_FREQ);
                    samples.add(new float[] {frames, ticks, dev.wattsNow(), dev.cpuNow(),
                            DeviceStats.firstNumber(DeviceStats.GPU_BUSY), cur > 0 ? DeviceStats.toMhz(cur) : -1,
                            dev.maxCoreMhz()});
                    boolean scenesDone = scenes != null && sceneStep();
                    if (++clock >= seconds || scenesDone) {
                        finish();
                        return;
                    }
                }
                label.setText(phase == 0 ? Tr.t("Замер: ждём загрузку карты…")
                        : phase == 1 ? Tr.t("Замер: прогрев ") + (WARMUP - clock) + Tr.t(" с")
                        : scenes != null ? Tr.t("Замер: ") + MenuScenes.label(lastScene) + ", " + sceneCount.size() + " / "
                                + scenes.size() + " сцен"
                        : Tr.t("Замер: ") + clock + " / " + seconds + Tr.t(" с"));
            }
            handler.postDelayed(this, 1000);
        }
    };

    private float avg(int i) {
        float s = 0;
        int n = 0;
        for (float[] v : samples)
            if (v[i] >= 0) {
                s += v[i];
                n++;
            }
        return n > 0 ? s / n : -1;
    }

    private void finish() {
        int n = samples.size();
        float[] sorted = new float[n];
        for (int i = 0; i < n; i++) sorted[i] = samples.get(i)[0];
        java.util.Arrays.sort(sorted);
        float minUps = Float.MAX_VALUE;
        for (float[] v : samples) minUps = Math.min(minUps, v[1]);
        StringBuilder r = new StringBuilder();
        Locale L = Locale.ROOT;
        r.append(Tr.t("Factorio Native — замер\n"));
        r.append(info).append('\n');
        r.append(String.format(L, Tr.t("Устройство: %s %s, Android %s"), android.os.Build.MANUFACTURER, android.os.Build.MODEL,
                android.os.Build.VERSION.RELEASE));
        if (android.os.Build.VERSION.SDK_INT >= 31)
            r.append(String.format(L, ", SoC %s %s", android.os.Build.SOC_MANUFACTURER, android.os.Build.SOC_MODEL));
        r.append(String.format(L, Tr.t("\nЗамер: %d с после %d с прогрева\n\n"), n, WARMUP));
        r.append(String.format(L, Tr.t("FPS   среднее %.1f, медиана %.0f, минимум %.0f, максимум %.0f\n"),
                avg(0), sorted[n / 2], sorted[0], sorted[n - 1]));
        r.append(String.format(L, Tr.t("UPS   среднее %.1f, минимум %.0f\n"), avg(1), minUps));
        r.append(String.format(L, Tr.t("Ватты среднее %.1f W (весь телефон, по батарее; на зарядке не считается)\n"), avg(2)));
        r.append(String.format(L, Tr.t("ЦП    среднее %.0f%%   макс. частота ядра среднее %.0f МГц\n"), avg(3), avg(6)));
        r.append(String.format(L, Tr.t("ГП    среднее %.0f%%   частота среднее %.0f МГц\n\n"), avg(4), avg(5)));
        // CPU time per tick (the update thread's; the whole game's), then one machine line for the lab run's summary
        tickCpuRead(tickCpu1);
        long dTicks = tickCpu1[0] - tickCpu0[0];
        double tickMs = dTicks > 0 ? (tickCpu1[1] - tickCpu0[1]) / 1e6 / dTicks : 0;
        double gameMs = dTicks > 0 ? (tickCpu1[2] - tickCpu0[2]) / 1e6 / dTicks : 0;
        r.append(String.format(L, Tr.t("Шаг   ЦП потока симуляции %.2f мс, ЦП всей игры %.2f мс на шаг (%d шагов)\n\n"), tickMs, gameMs, dTicks));
        r.append(String.format(L, "#lab fps=%.2f ups=%.2f w=%.3f cpu=%.1f gpu=%.1f cpumhz=%.0f tickms=%.3f gamems=%.3f\n\n",
                avg(0), avg(1), avg(2), avg(3), avg(4), avg(6), tickMs, gameMs));
        if (scenes != null) {  // per scene: its counted seconds only
            r.append("Сцены меню (по ").append(sceneSeconds).append(" с, первые ").append(SCENE_SKIP)
                    .append(" с каждой — загрузка, не считаются):\n");
            r.append("сцена,сек,fps_ср,fps_мин,ups_ср,ватты,цп_%,гп_%\n");
            for (String sc : scenes) {
                float f = 0, fmin = Float.MAX_VALUE, u = 0, w = 0, c = 0, g = 0;
                int k = 0;
                for (int i = 0; i < n; i++) {
                    if (!sc.equals(tags.get(i))) continue;
                    float[] v = samples.get(i);
                    f += v[0];
                    fmin = Math.min(fmin, v[0]);
                    u += v[1];
                    w += v[2];
                    c += v[3];
                    g += v[4];
                    k++;
                }
                if (k == 0) r.append(sc).append(",0,не встретилась\n");
                else r.append(String.format(L, "%s,%d,%.1f,%.0f,%.1f,%.2f,%.0f,%.0f\n", sc, k, f / k, fmin, u / k, w / k,
                        c / k, g / k));
            }
            r.append('\n');
        }
        r.append(Tr.t("сек,fps,ups,ватты,цп_%,гп_%,гп_мгц,цп_макс_мгц\n"));
        for (int i = 0; i < n; i++) {
            float[] v = samples.get(i);
            r.append(String.format(L, "%d,%.0f,%.0f,%.2f,%.0f,%.0f,%.0f,%.0f", i + 1, v[0], v[1], v[2], v[3], v[4], v[5], v[6]));
            if (scenes != null && tags.get(i) != null) r.append(',').append(tags.get(i));
            r.append('\n');
        }
        try (java.io.FileOutputStream f = new java.io.FileOutputStream(out)) {
            f.write(r.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            label.setText(Tr.t("Замер готов: ") + new java.io.File(out).getName());
        } catch (java.io.IOException e) {
            label.setText(Tr.t("Замер: не удалось записать ") + out + ": " + e);
            return;
        }
        AppLog.i("benchmark written: " + out);
        // the game process ends with the benchmark (nothing to save), its task too: a kept task would come back with
        // the benchmark's start (GameActivity.restartThroughLauncher)
        handler.postDelayed(() -> {
            act.finishAndRemoveTask();
            android.os.Process.killProcess(android.os.Process.myPid());
        }, 3000);
    }
}
