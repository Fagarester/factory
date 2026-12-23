package com.factorynative;

import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.SoundPool;

import java.io.File;
import java.util.Random;

/**
 * The sound of the GPU test's scene (BenchScene): the game's own files. One of its tunes softly, the hum of the machines by
 * how many work, and what robots and engineers do. A file that is not there is silent.
 */
final class BenchSound implements BenchScene.Ear {
    private static final float LOUD = 0.7f;
    // the game's files of each event (BenchScene.PLACED ...) under data: "a|b" several, "name-#5" its numbers 1 ... 5; the
    // volume; not again for so many ms
    private static final String[] NAMES = {"core/sound/build-small|core/sound/build-medium|core/sound/build-large",
            "core/sound/deconstruct-small|core/sound/deconstruct-medium|core/sound/deconstruct-large", "base/sound/roboport-door",
            "core/sound/mining-wood-#5", "core/sound/axe-mining-stone-#6", "base/sound/particles/tree-mined-#5",
            "base/sound/small-explosion-#3", "base/sound/walking/shallow-water-#5", "base/sound/eat-#4", "base/sound/item-open",
            "base/sound/manual-repair-simple-#5", "base/sound/flying-robot-#5",
            "base/sound/fight/submachine-gunshot-#3|base/sound/fight/light-gunshot-#7", "base/sound/fight/throw-grenade-#5",
            "base/sound/explosions/medium-explosion-#5", "base/sound/creatures/biter-roar-#6|base/sound/creatures/biter-roar-mid-#7",
            "base/sound/creatures/biter-call-#6", "base/sound/creatures/biter-death-#5", "base/sound/construction-robot-#9"};
    private static final int CLACK = BenchScene.EVENTS;  // a robot on its way: the game's short clacks, now one, now another
    private static final float[] VOLUME = {0.28f, 0.26f, 0.35f, 0.55f, 0.5f, 0.6f, 0.25f, 0.5f, 0.6f, 0.4f, 0.4f, 0.30f, 0.30f, 0.5f, 0.6f, 0.7f, 0.4f,
            0.45f, 0.42f};
    private static final int[] REST = {80, 80, 250, 60, 60, 100, 100, 100, 100, 100, 100, 260, 45, 80, 120, 300, 180, 70, 40};
    // the hum: drills, furnaces, assemblers, labs; how many of each make it full
    private static final String[] HUM = {"base/sound/electric-mining-drill", "base/sound/furnace", "base/sound/assembling-machine-t1-1",
            "base/sound/lab"};
    private static final float[] HUM_VOLUME = {0.30f, 0.30f, 0.35f, 0.25f}, FULL = {16, 12, 9, 4};

    private final SoundPool pool = new SoundPool.Builder().setMaxStreams(24).setAudioAttributes(new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build();
    private final int[][] ids = new int[NAMES.length][];
    private final int[] hum = new int[HUM.length], humOn = new int[HUM.length];
    private final long[] last = new long[NAMES.length];
    private final int[] before = new int[NAMES.length];
    private long clack;
    private final java.util.Set<Integer> loaded = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private final Random rnd = new Random();
    private MediaPlayer tune;
    private volatile boolean quiet, closed;
    private boolean ready, away;  // the tune can be played; the app is in the background (both: the UI thread)
    private long worked;

    BenchSound(File data) {
        pool.setOnLoadCompleteListener((p, id, status) -> {
            if (status == 0) loaded.add(id);
        });
        for (int e = 0; e < NAMES.length; e++) {
            java.util.ArrayList<String> files = new java.util.ArrayList<>();
            for (String n : NAMES[e].split("\\|")) {
                int k = n.indexOf('#');
                if (k < 0) files.add(n);
                else for (int i = 1; i <= n.charAt(k + 1) - '0'; i++) files.add(n.substring(0, k) + i);
            }
            ids[e] = new int[files.size()];
            for (int i = 0; i < ids[e].length; i++) ids[e][i] = load(new File(data, files.get(i) + ".ogg"));
        }
        for (int i = 0; i < HUM.length; i++) hum[i] = load(new File(data, HUM[i] + ".ogg"));
        try {
            File f = new File(data, "base/sound/ambient/automation.ogg");
            if (f.isFile()) {
                tune = new MediaPlayer();
                tune.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
                tune.setDataSource(f.getPath());
                tune.setVolume(0.35f, 0.35f);
                tune.setOnPreparedListener(m -> {
                    ready = true;
                    if (!closed && !away) m.start();
                });
                tune.prepareAsync();
            }
        } catch (Exception e) {
            android.util.Log.w("FNative", "GPU test, tune: " + e);
            tune = null;
        }
    }

    private int load(File f) {
        return f.isFile() ? pool.load(f.getPath(), 1) : 0;
    }

    @Override
    public void hear(int event, float x) {
        long now = android.os.SystemClock.uptimeMillis();
        if (quiet || closed || now < last[event] + REST[event]) return;
        int n = ids[event].length, i = rnd.nextInt(n);
        if (n > 1 && i == before[event]) i = (i + 1 + rnd.nextInt(n - 1)) % n;  // never the same twice running
        int id = ids[event][i];
        if (!loaded.contains(id)) return;
        before[event] = i;
        last[event] = now + rnd.nextInt(REST[event]);  // no even beat
        boolean robot = event == BenchScene.SENT || event == CLACK;  // robots: near and far, small and big, each its own voice
        float side = Math.max(0, Math.min(1, x / BenchScene.WORLD_W));  // from its place on screen
        float v = VOLUME[event] * LOUD * (robot ? 0.35f + 0.65f * rnd.nextFloat() : 0.8f + 0.2f * rnd.nextFloat());
        float rate = robot ? 0.82f + 0.38f * rnd.nextFloat() : 0.93f + 0.14f * rnd.nextFloat();
        pool.play(id, v * (1 - 0.7f * side), v * (0.3f + 0.7f * side), 1, 0, rate);
    }

    /** The robots in the air (n of them): clacks here and there, more of them when many fly, at no even beat. */
    void robots(int n, BenchScene s) {
        long now = android.os.SystemClock.uptimeMillis();
        if (n == 0 || now < clack) return;
        double mean = 1000 / (0.8 + 0.75 * Math.sqrt(n));  // ms: 1 robot 650, 60 robots 150, 240 robots 80
        clack = now + (long) Math.min(900, -mean * Math.log(1 - rnd.nextDouble()));
        hear(CLACK, s.flying(rnd));
    }

    /** The hum by what works now (BenchScene.working), a few times a second. */
    void work(int[] n) {
        long now = android.os.SystemClock.uptimeMillis();
        if (closed || now - worked < 150) return;
        worked = now;
        for (int i = 0; i < hum.length; i++) {
            float v = quiet ? 0 : HUM_VOLUME[i] * LOUD * (float) Math.sqrt(Math.min(1, n[i] / FULL[i]));
            if (humOn[i] == 0 && v > 0 && loaded.contains(hum[i])) humOn[i] = pool.play(hum[i], v, v, 2, -1, 1);
            else if (humOn[i] != 0) pool.setVolume(humOn[i], v, v);
        }
    }

    void mute(boolean on) {
        quiet = on;
        try {
            if (tune != null) tune.setVolume(on ? 0 : 0.35f, on ? 0 : 0.35f);
        } catch (IllegalStateException ignored) {
        }
    }

    void pause() {
        away = true;
        pool.autoPause();
        try {
            if (tune != null && ready && tune.isPlaying()) tune.pause();
        } catch (IllegalStateException ignored) {
        }
    }

    void resume() {
        if (closed) return;
        away = false;
        pool.autoResume();
        try {
            if (tune != null && ready) tune.start();
        } catch (IllegalStateException ignored) {
        }
    }

    void close() {
        if (closed) return;
        closed = true;
        pool.release();
        if (tune != null) tune.release();
        tune = null;
    }
}
