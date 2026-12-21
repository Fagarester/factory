package com.factorynative;

import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;

import java.io.File;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/**
 * The ASTC atlas cache diagnosis (a separate test build, 2026-12-17: a broken picture after a start from the cache on
 * Adreno 610). One round by itself: start 1 drops the atlas cache and builds it with ASTC, libfnsdl (tex/astc.c,
 * FN_ASTC_DIAG) keeps the blocks it gave the GPU and checks what the cache read back against them; when the atlases
 * are done the game restarts; start 2 loads from the cache; then a window shows the result with a share button.
 * Engineering texts: Russian only. The round's step is a file (the launcher and the game are two processes).
 */
final class AstcDiag {
    static final boolean ON = false;  // true only in the diagnostic build (branch astc-diag)

    private AstcDiag() {}

    // per build: a new diagnostic build starts its own round
    private static File stepFile() { return Dirs.work("astc-diag-step-" + BuildConfig.VERSION_CODE); }

    static File report() { return Dirs.work("astc-diag.txt"); }

    static int step() {
        try {
            return Integer.parseInt(new String(Files.readAllBytes(stepFile().toPath()), StandardCharsets.UTF_8).trim());
        } catch (Exception e) {
            return 0;
        }
    }

    static void setStep(int s) {
        try {
            Dirs.work().mkdirs();
            Files.write(stepFile().toPath(), Integer.toString(s).getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            // no step file: the next start begins the round again
        }
    }

    /** ASTC and the atlas cache are forced on while a round runs. */
    static boolean forcing() { return ON && step() < 3; }

    /** The launcher: this start's part of the round (its environment); a new round drops the cache first. */
    static void launch(List<String> env, File cache) {
        if (!ON) return;
        int s = step();
        if (s >= 3) return;
        if (s == 0) {
            if (cache.isFile()) cache.delete();
            report().delete();
            setStep(s = 1);
        }
        env.add("FN_ASTC_DIAG=" + Dirs.work().getAbsolutePath());
        if (s == 2) env.add("FN_ASTC_DIAG_SPOOL=2");  // its own truth, start 1's kept aside
    }

    /** The game: waits for the atlases (libfnsdl's "idle" line), then restarts (start 1) or shows the result (start 2). */
    static void watch(GameActivity a, File cache) {
        if (!ON) return;
        int s = step();
        if (s != 1 && s != 2) return;
        Thread t = new Thread(() -> {
            long lastSize = -1;
            int idles = 0, still = 0;
            for (int i = 0; i < 1800; i++) {  // an hour at most
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    return;
                }
                String r = read(report());
                int start = r.lastIndexOf("start:");
                boolean idle = start >= 0 && r.indexOf("idle:", start) >= 0;
                if (!idle) continue;
                if (s == 1) {
                    long size = cache.isFile() ? cache.length() : -1;
                    if (size <= 0 || size != lastSize) {
                        lastSize = size;
                        continue;
                    }
                    setStep(2);
                    a.runOnUiThread(a::restartThroughLauncher);
                } else {
                    // the game makes the mip levels again after the cache (on the stand 12 s later): the last check
                    // after a minute without new "idle" lines
                    int n = r.split("\nidle:", -1).length;
                    if (n != idles) {
                        idles = n;
                        still = 0;
                        continue;
                    }
                    if (++still < 30) continue;
                    setStep(3);
                    for (String f : new String[] {"astc-spool.bin", "astc-spool2.bin", "astc-spool.idx"})
                        Dirs.work(f).delete();
                    a.runOnUiThread(() -> show(a));
                }
                return;
            }
        }, "fn-astc-diag");
        t.setDaemon(true);
        t.start();
    }

    private static String read(File f) {
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    /** The lines that say the most: the summaries and the first differing levels. */
    private static String summary(String r) {
        StringBuilder sb = new StringBuilder();
        String verify2 = null, lastBad = "";
        boolean upload2 = false, data2 = false, up = false, data = false;
        StringBuilder seg = new StringBuilder();  // the differing levels before a "verify" line
        int start = 0, segBad = 0;
        for (String l : r.split("\n")) {
            if (l.startsWith("start:")) start = l.startsWith("start: 2") ? 2 : 1;
            if (l.startsWith("idle:") || l.startsWith("start") || l.startsWith("verify:")) sb.append(l).append('\n');
            if (l.contains(" differ (")) {
                if (segBad++ < 8) seg.append(l).append('\n');
                if (start == 2 && l.startsWith("GPU now vs start 2")) up = true;
                if (start == 2 && l.startsWith("GPU now vs start 1")) data = true;
            }
            if (l.startsWith("verify:") || l.startsWith("idle:")) {
                if (segBad > 0) lastBad = seg.toString();
                if (l.startsWith("verify: start 2")) {  // the last check counts
                    verify2 = l;
                    upload2 = up;
                    data2 = data;
                    if (segBad == 0) lastBad = "";
                }
                up = data = false;
                seg.setLength(0);
                segBad = 0;
            }
        }
        String head = verify2 == null
                ? "Второй запуск не проверен (нет строки verify: start 2).\n\n"
                : upload2
                ? "После запуска из кэша видеочип хранит не то, что в него загрузили: ошибка заливки в видеочип.\n\n"
                : data2
                ? "Видеочип хранит то, что загрузили, но при запуске из кэша загружено не то же, что при первом "
                  + "запуске: ошибка в данных.\n\n"
                : "Все уровни атласов в видеочипе совпали с первым запуском. Если картинка неправильная, причина не "
                  + "в содержимом атласов.\n\n";
        return head + sb + (lastBad.isEmpty() ? "" : "\nПоследние расхождения:\n" + lastBad);
    }

    private static void show(GameActivity a) {
        String r = read(report());
        new PadDialog(a, "Диагностика кэша ASTC").message(summary(r))
                .button("Закрыть", null)
                .button("Поделиться", () -> share(a, r)).show();
    }

    private static void share(GameActivity a, String r) {
        String text = "FNative " + BuildConfig.VERSION_NAME + ", " + Build.MANUFACTURER + " " + Build.MODEL + " ("
                + Build.HARDWARE + "), Android " + Build.VERSION.RELEASE + "\n"
                + read(Dirs.work("vk-status.txt")) + "\n" + r;
        Uri u = null;
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, "FNative-astc-diag-" + System.currentTimeMillis() / 1000 + ".txt");
            v.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
            u = a.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (u != null)
                try (OutputStream o = a.getContentResolver().openOutputStream(u)) {
                    o.write(text.getBytes(StandardCharsets.UTF_8));
                }
        } catch (Exception e) {
            u = null;
        }
        Intent s = new Intent(Intent.ACTION_SEND);
        s.setType("text/plain");
        s.putExtra(Intent.EXTRA_TEXT, summary(r));
        if (u != null) {
            s.putExtra(Intent.EXTRA_STREAM, u);
            s.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        a.startActivity(Intent.createChooser(s, "Поделиться"));
    }
}
