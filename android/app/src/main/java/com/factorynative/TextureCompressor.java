package com.factorynative;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;

/**
 * "Производительность" → "Сжатие внутренних файлов" → "Сжатие текстур игры" (ported from the Factory app: GameCompression, GameCopier,
 * cpp/texcompress → fntex/, libtexcompress.so). The PNG files of the game's data/ become palette PNGs with fewer
 * colors, in place: light ×2 (≥ 128 colors, dithering) or strong ×5 (≥ 32 colors). Saves disk space only — the game
 * decodes every PNG to full color and compresses it for the GPU itself, so video memory and FPS stay the same.
 * There is no way back but a new copy of the game. The level done is kept in the game folder (MARKER).
 */
final class TextureCompressor {
    static final int ORIGINAL = 0, LIGHT = 1, STRONG = 2;
    static final String MARKER = "fnative-texture-compression.txt";
    private static boolean tried, loaded;

    static final int OK = 0, SKIP_FORMAT = 1, SKIP_SMALL = 2, SKIP_GAIN = 3;  // < 0: error, nothing written

    private TextureCompressor() {}

    static synchronized boolean available() {
        if (!tried) {
            tried = true;
            try {
                System.loadLibrary("texcompress");
                loaded = true;
            } catch (Throwable e) {
                loaded = false;
            }
        }
        return loaded;
    }

    /** ratio: wanted old/new size; minColors: palette floor; kmeans: refinement passes; dither 0..100. */
    static native int shrinkPng(String src, String dst, int ratio, int minColors, int kmeans, int dither);

    /** The level the game folder has been shrunk to (ORIGINAL when never). */
    static int level(File gameDir) {
        try {
            String s = new String(Files.readAllBytes(new File(gameDir, MARKER).toPath()), StandardCharsets.UTF_8).trim();
            return s.startsWith("strong") ? STRONG : s.startsWith("light") ? LIGHT : ORIGINAL;
        } catch (Exception e) {
            return ORIGINAL;
        }
    }

    private static final Pattern LUT_NAME = Pattern.compile("(^|[-_/])lut([-_.]|$)");

    /** Never shrunk: menu / GUI atlases, color lookup tables (must stay exact), menu / logo / background images,
     * icons and technology pictures (as in the Factory app). path: from the game folder, with "/". */
    static boolean isProtected(String path) {
        path = path.toLowerCase(Locale.ROOT).replace('\\', '/');
        if (!path.startsWith("/")) path = "/" + path;
        String name = path.substring(path.lastIndexOf('/') + 1);
        if (path.contains("/core/graphics/")) return true;
        if (path.contains("/color_luts/") || LUT_NAME.matcher(path).find()) return true;
        if (path.contains("/gui") || name.contains("gui")) return true;
        if (name.contains("menu") || name.contains("background") || name.contains("logo")) return true;
        return path.contains("/graphics/icons/") || path.contains("/graphics/technology/");
    }

    /** Shrinks one file into tmp: OK (tmp is the new file), SKIP_* (kept), < 0 error. */
    interface FileShrink {
        int shrink(File src, File tmp);
    }

    /** Shrinks files where they are, the big ones first (no long one left at the end), each through a temporary file
     * (a stop leaves whole files); fills r (shrunk, kept, errors, outBytes, ok); progress gets 0..100 by bytes. */
    static void run(List<File> files, java.util.Map<File, Long> sizes, int threads, Result r, FileShrink job,
                    IntConsumer progress) {
        files.sort((x, y) -> Long.compare(sizes.get(y), sizes.get(x)));
        long total = 0;
        for (File f : files) total += sizes.get(f);
        long all = Math.max(1, total);
        AtomicLong done = new AtomicLong(), out = new AtomicLong();
        AtomicInteger shrunk = new AtomicInteger(), errors = new AtomicInteger(), kept = new AtomicInteger(), last = new AtomicInteger(-1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<?>> jobs = new ArrayList<>();
        for (File file : files) {
            jobs.add(pool.submit(() -> {
                long size = sizes.get(file);
                File tmp = new File(file.getPath() + ".shrinking");
                int rc;
                try {
                    rc = job.shrink(file, tmp);
                } catch (Throwable e) {
                    rc = -1;
                }
                if (rc == OK && tmp.renameTo(file)) shrunk.incrementAndGet();
                else {
                    if (rc < 0) errors.incrementAndGet();
                    else kept.incrementAndGet();
                    tmp.delete();
                }
                out.addAndGet(file.length());
                int p = (int) Math.min(100, done.addAndGet(size) * 100 / all);
                if (p != last.getAndSet(p)) progress.accept(p);
            }));
        }
        pool.shutdown();
        boolean failed = false;
        for (Future<?> j : jobs) {
            try {
                j.get();
            } catch (Exception e) {
                failed = true;
            }
        }
        r.shrunk = shrunk.get();
        r.errors = errors.get();
        r.kept = kept.get();
        r.outBytes = out.get();
        r.ok = !failed && r.errors == 0;
    }

    /** Threads for compressing game files: all cores but one, as many as the free memory holds at perThreadMb each
     * (MemAvailable of /proc/meminfo), at least 2. */
    static int workerThreads(long perThreadMb) {
        int cores = Math.max(2, Runtime.getRuntime().availableProcessors() - 1);
        long freeMb = 0;
        try {
            for (String l : Files.readAllLines(new File("/proc/meminfo").toPath()))
                if (l.startsWith("MemAvailable:")) freeMb = Long.parseLong(l.replaceAll("[^0-9]", "")) >> 10;
        } catch (Exception ignored) {
            // unknown: the old 3
        }
        long byMemory = freeMb > 0 ? (freeMb / 2) / perThreadMb : 3;  // half of what is free
        return (int) Math.max(2, Math.min(cores, byMemory));
    }

    static final class Result {
        boolean ok;
        int total, shrunk, kept, protectedCount, errors;
        long inBytes, outBytes;
        String report = "";
    }

    private static void collect(File dir, List<File> out) {
        File[] l = dir.listFiles();
        if (l == null) return;
        for (File f : l) {
            if (f.isDirectory()) collect(f, out);
            else if (f.getName().toLowerCase(Locale.ROOT).endsWith(".png")) out.add(f);
            else if (f.getName().endsWith(".shrinking")) f.delete();  // left by a stopped run (run())
        }
    }

    /** Shrinks the PNG files of gameDir/data where they are (each through a temporary file: a stop leaves whole
     * files); progress gets 0..100. Only data/ (not mods, saves, screenshots). */
    static Result compressInPlace(File gameDir, int level, IntConsumer progress) {
        Result r = new Result();
        List<File> all = new ArrayList<>(), pngs = new ArrayList<>();
        java.util.Map<File, Long> sizes = new java.util.HashMap<>();
        collect(new File(gameDir, "data"), all);
        String root = gameDir.getPath();
        for (File f : all) {
            if (isProtected(f.getPath().substring(root.length()))) r.protectedCount++;
            else {
                long size = f.length();
                pngs.add(f);
                sizes.put(f, size);
                r.inBytes += size;
            }
        }
        r.total = all.size();
        int ratio = level == STRONG ? 5 : 2, minColors = level == STRONG ? 32 : 128, kmeans = 3, dither = level == STRONG ? 0 : 70;
        if (!available() || pngs.isEmpty()) {
            r.ok = false;
            return r;
        }
        int threads = workerThreads(250);  // a 20 Mpx PNG takes up to ~250 MB while shrunk
        run(pngs, sizes, threads, r, (src, tmp) -> shrinkPng(src.getPath(), tmp.getPath(), ratio, minColors, kmeans, dither),
                progress);
        String name = level == STRONG ? "strong x5" : "light x2";
        try {  // the level only goes up: strong after light stays strong
            if (r.shrunk > 0 || level(gameDir) < level)
                Files.write(new File(gameDir, MARKER).toPath(), (name + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            // the marker is only for the screen
        }
        r.report = String.format(Locale.ROOT, "Texture compression in place: %s\nPNG files in data/: %d, shrunk %d, kept (no gain/format) %d,"
                        + " protected (menu/GUI/LUT/icons) %d, errors %d\nshrinkable PNG: %d MB -> %d MB\n",
                name, r.total, r.shrunk, r.kept, r.protectedCount, r.errors, r.inBytes >> 20, r.outBytes >> 20);
        return r;
    }
}
