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
        if (s == 2) env.add("FN_ASTC_DIAG_SPOOL=0");
    }

    /** The game: waits for the atlases (libfnsdl's "idle" line), then restarts (start 1) or shows the result (start 2). */
    static void watch(GameActivity a, File cache) {
        if (!ON) return;
        int s = step();
        if (s != 1 && s != 2) return;
        Thread t = new Thread(() -> {
            long lastSize = -1;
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
                    Dirs.work("astc-spool.bin").delete();
                    a.runOnUiThread(a::restartThroughLauncher);
                } else {
                    setStep(3);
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

    /** The lines that say the most: the two "idle" summaries and the first differing levels. */
    private static String summary(String r) {
        StringBuilder sb = new StringBuilder();
        int bad = 0;
        for (String l : r.split("\n")) {
            if (l.startsWith("idle:") || l.startsWith("start:")) sb.append(l).append('\n');
            else if (l.contains("differ") && bad++ < 5) sb.append(l).append('\n');
        }
        // checked: any level compared at all (its line comes after the first "idle", once the game saves the cache)
        boolean checked = r.contains(" written blocks right") || r.contains(" differ (");
        String head = r.contains(" differ (")
                ? "Кэш читается из видеочипа с ошибками (подробности ниже). В кэш записаны верные блоки — посмотрите, "
                  + "правильная ли сейчас картинка.\n\n"
                : checked
                ? "Чтение кэша из видеочипа совпало с тем, что было загружено. Если картинка сейчас неправильная, "
                  + "ошибка при загрузке из кэша, а не при записи.\n\n"
                : "Кэш не проверен: игра не читала атласы из видеочипа (нет строк проверки).\n\n";
        return head + sb;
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
