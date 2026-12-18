package com.factorynative;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * "Сжатие звука игры" (libsndcompress.so, fntex/sndcompress.c): the Ogg Vorbis files of the game's data/ encoded
 * again with fewer bits, in place: light ×2 (same rate) or strong ×5 (half the rate). Saves disk space only. No way
 * back but a new copy of the game; the level done is kept in the game folder (MARKER). The same runner as the
 * textures' (TextureCompressor.run).
 */
final class SoundCompressor {
    static final String MARKER = "fnative-sound-compression.txt";
    private static boolean tried, loaded;

    private SoundCompressor() {}

    static synchronized boolean available() {
        if (!tried) {
            tried = true;
            try {
                System.loadLibrary("sndcompress");
                loaded = true;
            } catch (Throwable e) {
                loaded = false;
            }
        }
        return loaded;
    }

    /** TextureCompressor.OK: dst written; SKIP_FORMAT / SKIP_SMALL / SKIP_GAIN: kept; < 0: error. */
    static native int shrinkOgg(String src, String dst, boolean strong);

    /** The level the game's sounds have been shrunk to (TextureCompressor.ORIGINAL when never). */
    static int level(File gameDir) {
        try {
            String s = new String(Files.readAllBytes(new File(gameDir, MARKER).toPath()), StandardCharsets.UTF_8).trim();
            return s.startsWith("strong") ? TextureCompressor.STRONG : s.startsWith("light") ? TextureCompressor.LIGHT
                    : TextureCompressor.ORIGINAL;
        } catch (Exception e) {
            return TextureCompressor.ORIGINAL;
        }
    }

    private static void collect(File dir, List<File> out) {
        File[] l = dir.listFiles();
        if (l == null) return;
        for (File f : l) {
            if (f.isDirectory()) collect(f, out);
            else if (f.getName().toLowerCase(Locale.ROOT).endsWith(".ogg")) out.add(f);
            else if (f.getName().endsWith(".shrinking")) f.delete();  // left by a stopped run (run())
        }
    }

    static TextureCompressor.Result compressInPlace(File gameDir, int level, IntConsumer progress) {
        TextureCompressor.Result r = new TextureCompressor.Result();
        List<File> oggs = new ArrayList<>();
        collect(new File(gameDir, "data"), oggs);
        Map<File, Long> sizes = new HashMap<>();
        for (File f : oggs) {
            long size = f.length();
            sizes.put(f, size);
            r.inBytes += size;
        }
        r.total = oggs.size();
        if (!available() || oggs.isEmpty()) {
            r.ok = false;
            return r;
        }
        boolean strong = level == TextureCompressor.STRONG;
        // a sound file is decoded whole (the longest music ~3 min: ~130 MB of float samples)
        TextureCompressor.run(oggs, sizes, TextureCompressor.workerThreads(200), r,
                (src, tmp) -> shrinkOgg(src.getPath(), tmp.getPath(), strong), progress);
        String name = strong ? "strong x5" : "light x2";
        try {  // the level only goes up: strong after light stays strong
            if (r.shrunk > 0 || level(gameDir) < level)
                Files.write(new File(gameDir, MARKER).toPath(), (name + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            // the marker is only for the screen
        }
        r.report = String.format(Locale.ROOT, "Sound compression in place: %s\nOGG files in data/: %d, shrunk %d, kept (no gain/format) %d,"
                        + " errors %d\nOGG: %d MB -> %d MB\n", name, r.total, r.shrunk, r.kept, r.errors, r.inBytes >> 20, r.outBytes >> 20);
        return r;
    }
}
