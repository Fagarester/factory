package com.factorynative;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.opengl.GLSurfaceView;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * The first start's GPU test (before the game's first load): a small factory of the game's own sprites builds itself
 * on screen — ground, grass and rocks, the ore, the belt, furnaces, assemblers, inserters — and starts working. Its
 * last seconds draw the whole scene at the display's own resolution several times a frame (the GPU kept busy, its
 * clocks up) and time it; the resolution and the upscaler are set from that (apply): the display's own on fast GPUs,
 * about 720p on a Snapdragon 865 / 888, lower with the upscaler below. A GPU too slow even so is offered to start the
 * game without sound. Only on a first start with the resolution never set (needed); BuildConfig.DEBUG: the launcher's
 * extra "gpu_bench" runs it anyway.
 */
final class GpuBench {
    interface Done {
        void done(Result r);
    }

    /** What was measured and chosen. */
    static final class Result {
        double msNative;      // one pass of the scene at the display's own size, ms
        int nativeW, nativeH;  // that size (landscape)
        int outputScale = 100, renderScale = 100;  // the "Графика" sliders: output % of the display, render % (upscaler)
        boolean upscale, suggestMute, failed;
    }

    // the scene's times: BenchScene. At BUILD_S the timing starts (1.5 s to settle the clocks), at MEASURE_END it is over;
    // the result shows once the robots all are in their ports, at END at the latest
    private static final double BUILD_S = 30, MEASURE_END = 38, END = 48;

    // the budget: one pass of this scene that fits a frame of the game. Calibrated on Snapdragon 888 (Adreno 660,
    // 2400x1080): its pass at the display's size took MS_888 ms (0.448, adb, the 40 s test timed over the full factory: 5.9 and 6.3); it runs the game well at 1600x720.
    private static final double MS_888 = 6.0, BUDGET_MS = MS_888 * (1600.0 * 720) / (2400.0 * 1080);

    static boolean needed(SharedPreferences p) {
        return !p.contains("gpuBench") && !p.contains("outputScale") && !p.contains("upscaleOn");
    }

    /** The data folder of the game has the sprites the scene draws. */
    static boolean possible(File game) {
        return new File(game, "data/base/graphics/entity/assembling-machine-1/assembling-machine-1-anim.png").isFile();
    }

    /** The settings from a result into the launcher's preferences (the game reads them at its start). */
    static void apply(SharedPreferences p, Result r) {
        SharedPreferences.Editor e = p.edit();
        e.putString("gpuBench", r.failed ? "failed" : String.format(java.util.Locale.ROOT, "%.2f ms %dx%d -> %d%% %s%d%%",
                r.msNative, r.nativeW, r.nativeH, r.outputScale, r.upscale ? "upscale " : "", r.renderScale));
        if (!r.failed) {
            e.putInt("outputScale", r.outputScale);
            e.putBoolean("upscaleOn", r.upscale);
            if (r.upscale) e.putInt("renderScale", r.renderScale).putString("upscaler", "gsr");
        }
        e.commit();
    }

    /** The choice from a measured pass (ms at the display's size w x h). */
    static Result choose(double ms, int w, int h) {
        Result r = new Result();
        r.msNative = ms;
        r.nativeW = w;
        r.nativeH = h;
        double nativePx = (double) w * h, fitPx = nativePx * BUDGET_MS / ms;  // the pixels a frame can afford
        if (fitPx >= nativePx * 0.8) return r;  // close to the display's own: that
        double px600 = 600.0 * 600 * w / h;  // 600 lines with the display's shape
        if (fitPx >= px600) {
            r.outputScale = (int) Math.max(25, Math.min(100, Math.round(100 * Math.sqrt(fitPx / nativePx))));
            return r;
        }
        // below 600 lines: 600 shown, drawn smaller and scaled up (50 ... 95 % a side, by 5)
        r.outputScale = (int) Math.max(25, Math.min(100, Math.round(100 * 600.0 / h)));
        double side = Math.sqrt(fitPx / px600);
        r.upscale = true;
        r.renderScale = (int) Math.max(50, Math.min(95, Math.floor(side * 20) * 5));
        r.suggestMute = side < 0.5;  // even half a side is too much: every bit of the CPU and memory counts
        return r;
    }

    // ---------------------------------------------------------------- the screen

    private final Activity a;
    private final File gfx;
    private final Done done;
    private final FrameLayout root;
    private final GLSurfaceView view;
    private final TextView title, line;
    private final FactorioSkin skin;
    private final LinearLayout inner, buttons;
    private final android.widget.ProgressBar bar;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean finished;
    private final BenchSound sound;
    private boolean quiet;

    GpuBench(Activity a, File game, Done done) {
        this.a = a;
        this.gfx = new File(game, "data/base/graphics");
        this.done = done;
        sound = new BenchSound(new File(game, "data"));
        root = new FrameLayout(a);
        root.setBackgroundColor(0xFF000000);
        view = new GLSurfaceView(a);
        view.setEGLContextClientVersion(3);
        view.setEGLConfigChooser(8, 8, 8, 8, 0, 0);
        view.setRenderer(new Scene());
        view.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        root.addView(view, new FrameLayout.LayoutParams(-1, -1));
        // the window in the game's look, as the gear menu's (FactorioSkin: the game's own frames, bar, buttons, fonts)
        skin = FactorioSkin.load(a, game);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        if (skin != null) {
            box.setBackground(skin.frame());
            int p = skin.px(10);
            box.setPadding(p, p, p, p);
        } else {
            box.setBackgroundColor(0xAA000000);
            box.setPadding(dp(18), dp(10), dp(18), dp(10));
        }
        title = text(box, 15, skin != null ? FactorioSkin.CAPTION : 0xFFF29A1F);
        title.setTypeface(skin != null ? skin.bold : android.graphics.Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.START);
        title.setPadding(dp(2), 0, dp(2), dp(4));
        title.setText(Tr.t("Тест производительности"));
        inner = new LinearLayout(a);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setGravity(Gravity.CENTER_HORIZONTAL);
        if (skin != null) inner.setBackground(skin.inner());
        inner.setPadding(dp(10), dp(6), dp(10), dp(8));
        box.addView(inner, new LinearLayout.LayoutParams(dp(290), LinearLayout.LayoutParams.WRAP_CONTENT));
        line = text(inner, 12, skin != null ? 0xFFFFFFFF : 0xFFFFE6C0);
        if (skin != null) line.setTypeface(skin.regular);
        line.setText(Tr.t("Строим завод…"));
        bar = new android.widget.ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        if (skin != null) bar.setProgressDrawable(skin.progressBar());
        else bar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFF29A1F));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, skin != null ? skin.px(16) : -2);
        blp.topMargin = dp(5);
        inner.addView(bar, blp);
        buttons = new LinearLayout(a);
        buttons.setGravity(Gravity.END);
        buttons.setPadding(0, dp(6), 0, 0);
        box.addView(buttons, new LinearLayout.LayoutParams(-1, -2));
        TextView[] ear = new TextView[1];
        ear[0] = button(Tr.t("Без звука"), () -> {  // the test's own sound
            quiet = !quiet;
            sound.mute(quiet);
            ear[0].setText(Tr.t(quiet ? "Со звуком" : "Без звука"));
        });
        button(Tr.t("Пропустить"), () -> {
            Result r = new Result();
            r.failed = true;
            finish(r);
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = dp(8);  // over the trees at the bottom, the factory stays seen
        root.addView(box, lp);
    }

    /** A button of the window's row (the game's button when its look is there). */
    private TextView button(String name, Runnable r) {
        TextView b = new TextView(a);
        b.setText(name);
        b.setTextSize(13);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(dp(80));
        b.setPadding(dp(12), dp(4), dp(12), dp(4));
        if (skin != null) {
            b.setBackground(skin.button());
            b.setTypeface(skin.semibold);
            b.setTextColor(0xFF000000);
        } else {
            b.setBackgroundColor(0xFFB8B0A8);
            b.setTextColor(0xFF000000);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMarginStart(dp(8));
        buttons.addView(b, lp);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    View view() {
        return root;
    }

    /** The activity's pause and resume (the test starts over after a pause: the GPU's clocks were let down). */
    void pause() {
        if (finished) return;
        view.onPause();
        sound.pause();
    }

    void resume() {
        if (finished) return;
        view.onResume();
        sound.resume();
    }

    private int dp(int v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }

    private TextView text(LinearLayout box, int sp, int color) {
        TextView t = new TextView(a);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        box.addView(t, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return t;
    }

    private void finish(Result r) {
        if (finished) return;
        finished = true;
        view.onPause();
        sound.close();
        done.done(r);
    }

    /** The result on screen for a moment (or the question about the sound), then done. */
    private void show(Result r) {
        if (finished) return;
        view.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        int ow = Math.round(r.nativeW * r.outputScale / 100f), oh = Math.round(r.nativeH * r.outputScale / 100f);
        String s = r.failed ? Tr.t("Не удалось измерить: настройки остаются обычными.")
                : r.outputScale == 100 && !r.upscale ? Tr.t("Мощный видеочип: родное разрешение ") + ow + "×" + oh
                : Tr.t("Разрешение ") + ow + "×" + oh + (r.upscale ? Tr.t(", апскейл ") + r.renderScale + "%" : "");
        title.setText(Tr.t("Готово"));
        line.setText(s + "\n" + Tr.t("Изменить можно в «Графика»."));
        bar.setProgress(1000);
        if (!r.suggestMute) {
            buttons.removeAllViews();
            ui.postDelayed(() -> finish(r), 3000);
            return;
        }
        TextView q = text(inner, 12, skin != null ? FactorioSkin.CAPTION : 0xFFFFB050);
        if (skin != null) q.setTypeface(skin.semibold);
        q.setText(Tr.t("Слабое устройство: запускать игру без звука? Так быстрее и меньше памяти (включить снова — «Производительность»)."));
        q.setPadding(0, dp(10), 0, 0);
        buttons.removeAllViews();
        button(Tr.t("Со звуком"), () -> finish(r));
        TextView mute = button(Tr.t("Без звука"), () -> {
            a.getSharedPreferences("launcher", Activity.MODE_MULTI_PROCESS).edit().putBoolean("disableAudio", true).commit();
            finish(r);
        });
        mute.setSelected(true);  // the game's highlighted action: orange
    }

    // ---------------------------------------------------------------- drawing

    private final class Scene implements GLSurfaceView.Renderer {
        private final BenchPainter painter = new BenchPainter(gfx);
        private int w, h;
        private BenchScene scene;
        private boolean asked;  // the biters' pictures of this scene
        private long t0;
        private int passes = 1;
        private final List<Double> perPass = new ArrayList<>();
        private boolean reported, shown;
        private Result result;

        @Override
        public void onSurfaceCreated(GL10 unused, EGLConfig config) {
            try {
                painter.start();
                BenchScene n = new BenchScene();  // a new context: the old textures are gone with the old one
                n.load(painter);
                n.ear = sound;
                scene = n;
                asked = false;
            } catch (Exception ex) {
                android.util.Log.w("FNative", "GPU test: " + ex);
                fail();
            }
            t0 = System.nanoTime();  // a new context (the first, or after a pause): the test from the start
            perPass.clear();
            passes = 1;
        }

        private void fail() {
            Result r = new Result();
            r.failed = true;
            ui.post(() -> show(r));
        }

        /** The biters' pictures made ready on a thread of low priority while the factory is built (BenchFight). */
        private void biters() {
            BenchScene sc = scene;
            Thread t = new Thread(() -> {
                long from = System.nanoTime();
                sc.fight.prepare(painter);
                android.util.Log.i("FNative", "GPU test: the biters took " + (System.nanoTime() - from) / 1000000 + " ms");
            }, "bench-biters");
            t.setPriority(Thread.MIN_PRIORITY);
            t.start();
        }

        @Override
        public void onSurfaceChanged(GL10 unused, int width, int height) {
            w = width;
            h = height;
            if (scene == null) return;  // failed
            painter.resize(w, h);
            scene.resize(w, h);
            try {
                int[] px = scene.paint();
                Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                bm.setPixels(px, 0, w, 0, 0, w, h);
                painter.texture(scene.groundSheet(), bm, false);
            } catch (Exception | OutOfMemoryError ex) {
                android.util.Log.w("FNative", "GPU test: " + ex);
                scene = null;
                fail();
                return;
            }
            reported = shown = false;
            perPass.clear();
            passes = 1;
            t0 = System.nanoTime();  // all made: the test from the start
            if (!asked) biters();
            asked = true;
        }

        @Override
        public void onDrawFrame(GL10 unused) {
            if (scene == null || w == 0) return;
            double t = (System.nanoTime() - t0) / 1e9;
            for (int i = 0; i < 12 && scene.simT + 1 / 60.0 <= t; i++) scene.step(1 / 60f);  // the factory up to now
            if (scene.simT + 1 / 60.0 < t) scene.simT = t - 1 / 60.0;  // a long frame: the rest skipped
            boolean measuring = t > BUILD_S && t < MEASURE_END;
            if (t < BUILD_S - 0.5) scene.fight.take(painter);  // one of the biters' pictures a frame
            else scene.fight.stop();
            int[] works = scene.working();
            sound.work(works);
            sound.robots(works[4], scene);
            long from = System.nanoTime();
            scene.scene(t);
            painter.draw(scene, measuring ? passes : 1);
            double ms = (System.nanoTime() - from) / 1e6;
            painter.show();
            if (measuring) {
                if (t > BUILD_S + 1.5) perPass.add(ms / passes);  // the first 1.5 s: the clocks go up, passes settle
                passes = (int) Math.max(1, Math.min(96, Math.round(passes * 40 / Math.max(1, ms))));  // ~40 ms a frame
            }
            float progress = (float) Math.min(1, t / END);
            boolean ready = scene.ready(), attack = scene.fight.on && !scene.fight.won && t > MEASURE_END;
            ui.post(() -> {
                bar.setProgress(Math.round(progress * 1000));
                if (attack) line.setText(Tr.t("Жуки атакуют!"));
                else if (t > MEASURE_END) line.setText(Tr.t("Дроны разбирают завод…"));
                else if (ready) line.setText(Tr.t("Завод работает, измеряю…"));  // built: it works, then is timed
            });
            if (t > MEASURE_END && !reported) {
                reported = true;
                result = measured();
            }
            if (reported && !shown && (t >= END || scene.allHome && !scene.fight.ready())) {  // the bar full (or all robots in): the result
                shown = true;
                Result fr = result;
                ui.post(() -> show(fr));
            }
        }

        /** The choice from the median of the timed frames. */
        private Result measured() {
            Result r;
            if (perPass.size() < 5) {
                r = new Result();
                r.failed = true;
            } else {
                Double[] v = perPass.toArray(new Double[0]);
                Arrays.sort(v);
                r = choose(v[v.length / 2], Math.max(w, h), Math.min(w, h));
            }
            android.util.Log.i("FNative", "GPU test: " + perPass.size() + " frames, passes " + passes + ", median "
                    + (r.failed ? "-" : String.format(java.util.Locale.ROOT, "%.2f ms", r.msNative)));
            return r;
        }
    }
}
