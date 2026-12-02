package com.factorynative;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.SparseArray;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * The icons of profile elements, by id (the ids of Factory's profiles):
 *   1..63      the app's drawn signs (PadView draws them: Enter, the mouse buttons, the menu); others show the text
 *   64..999    the game's icons, read from the game folder by assets pads/game-icons.txt (the app carries no game art)
 *   1000..1025 the user's letters A..Z, 1030.. the key words of them (assets pads/letters, pads/words)
 */
final class PadIcons {
    static final int FIRST_GAME = 64, FIRST_LETTER = 1000, FIRST_WORD = 1030;
    static final String[] WORDS = {"ALT", "CTRL", "SHIFT", "ENTER", "ESC"};  // never reorder: ids are saved
    /** The drawn signs (PadView.drawSign): ids of Factory's own icons with the same meaning. */
    static final int SIGN_ENTER = 1, SIGN_MOUSE_LEFT = 12, SIGN_MOUSE_RIGHT = 13, SIGN_MOUSE_MIDDLE = 14, SIGN_MENU = 15;
    static final int[] SIGNS = {SIGN_ENTER, SIGN_MOUSE_LEFT, SIGN_MOUSE_RIGHT, SIGN_MOUSE_MIDDLE, SIGN_MENU};
    static final String[] ROW_NAMES = {"Знаки", "Интерфейс", "Сигналы", "Бой", "Предметы", "Ещё предметы",
        "Жидкости, боеприпасы", "Интерфейс игры", "Тревоги", "Технологии", "Геймпад", "Враги, природа", "Буквы"};
    static final int LETTERS_ROW = ROW_NAMES.length - 1;

    private static final class Entry {
        final String path;
        final int row;
        final boolean colored;

        Entry(String path, int row, boolean colored) {
            this.path = path;
            this.row = row;
            this.colored = colored;
        }
    }

    private final GameActivity a;
    private final SparseArray<Entry> game = new SparseArray<>();
    private final SparseArray<Bitmap> cache = new SparseArray<>();
    private final java.util.Set<Integer> missing = new java.util.HashSet<>();

    PadIcons(GameActivity a) {
        this.a = a;
        for (String line : text(a, "pads/game-icons.txt").split("\n")) {
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] f = line.split(" ", 4);
            if (f.length < 4) continue;
            try {
                game.put(Integer.parseInt(f[0]), new Entry(f[3], Integer.parseInt(f[1]), f[2].equals("1")));
            } catch (NumberFormatException ignored) {
                // a broken line: that icon is missing
            }
        }
    }

    static String text(android.content.Context c, String name) {
        try (java.io.InputStream in = c.getAssets().open(name)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return out.toString("UTF-8");
        } catch (java.io.IOException e) {
            return "";
        }
    }

    static boolean isSign(int id) {
        for (int s : SIGNS) if (s == id) return true;
        return false;
    }

    static boolean isWide(int id) {
        return id >= FIRST_WORD && id < FIRST_WORD + WORDS.length;
    }

    /** The game's items keep their colours, as the letters; the rest takes the button's colour. */
    boolean keepsColors(int id) {
        Entry e = game.get(id);
        return e != null ? e.colored : id >= FIRST_LETTER;
    }

    /** The picture of an id, or null (a sign: drawn, not a picture; no game file; no such id). */
    Bitmap get(int id) {
        if (id <= 0 || isSign(id) || missing.contains(id)) return null;
        Bitmap b = cache.get(id);
        if (b != null) return b;
        b = load(id, false);
        if (b == null) missing.add(id);
        else cache.put(id, b);
        return b;
    }

    private final SparseArray<Bitmap> rawCache = new SparseArray<>();

    /** The picture as the game has it (a one-colour interface icon not made white): for an icon without the filter. */
    Bitmap raw(int id) {
        if (id <= 0 || isSign(id) || missing.contains(id)) return null;
        Bitmap b = rawCache.get(id);
        if (b != null) return b;
        b = load(id, true);
        if (b == null) missing.add(id);
        else rawCache.put(id, b);
        return b;
    }

    private final java.util.HashMap<Long, Bitmap> pixels = new java.util.HashMap<>();

    /** The picture made of n blocks across (kept per picture and n); drawn without smoothing it stays blocky. */
    Bitmap pixelated(Bitmap src, int n) {
        long key = ((long) System.identityHashCode(src) << 8) | (n & 0xFF);
        Bitmap b = pixels.get(key);
        if (b != null) return b;
        int w = Math.max(1, n), h = Math.max(1, Math.round(n * (float) src.getHeight() / Math.max(1, src.getWidth())));
        b = Bitmap.createScaledBitmap(src, w, h, true);  // each block the mean of its pixels
        if (pixels.size() > 256) pixels.clear();
        pixels.put(key, b);
        return b;
    }

    /** A known id: a sign, a picture that loads. */
    boolean has(int id) {
        return isSign(id) || get(id) != null;
    }

    private Bitmap load(int id, boolean raw) {
        try {
            if (id >= FIRST_LETTER && id < FIRST_LETTER + 26) return asset("pads/letters/" + (char) ('A' + id - FIRST_LETTER) + ".png");
            if (isWide(id)) return asset("pads/words/" + WORDS[id - FIRST_WORD] + ".png");
            Entry e = game.get(id);
            if (e == null) return null;
            File gd = a.gameDir(), f = gd != null ? new File(gd, e.path) : null;
            if (f == null || !f.isFile()) return null;
            Bitmap b = BitmapFactory.decodeFile(f.getPath());
            if (b == null) return null;
            int s = b.getHeight();
            if (b.getWidth() > s) b = Bitmap.createBitmap(b, 0, 0, s, s);  // the big mip level only (they lie to its right)
            return e.colored || raw ? b : whiten(b);
        } catch (Throwable t) {
            return null;
        }
    }

    private Bitmap asset(String name) throws java.io.IOException {
        try (java.io.InputStream in = a.getAssets().open(name)) {
            return BitmapFactory.decodeStream(in);
        }
    }

    /**
     * The game's one-colour interface icons are dark (the game tints them): their shape becomes white, so the
     * button's colour shows on them. Icons of several shades stay as they are.
     */
    private static Bitmap whiten(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        int min = 255, max = 0;
        for (int p : px) {
            if ((p >>> 24) <= 128) continue;
            int lum = (((p >> 16) & 0xFF) * 299 + ((p >> 8) & 0xFF) * 587 + (p & 0xFF) * 114) / 1000;
            min = Math.min(min, lum);
            max = Math.max(max, lum);
        }
        if (max < min || max - min > 12 || min > 200) return b;
        for (int i = 0; i < px.length; i++) px[i] = (px[i] & 0xFF000000) | 0xFFFFFF;
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(px, 0, w, 0, 0, w, h);
        return out;
    }

    /** The ids of a picker row (0 signs, 1..11 the game's that have a file, the last: words and letters). */
    List<Integer> row(int row) {
        List<Integer> l = new ArrayList<>();
        if (row == 0) {
            for (int s : SIGNS) l.add(s);
        } else if (row == LETTERS_ROW) {
            for (int i = 0; i < WORDS.length; i++) l.add(FIRST_WORD + i);
            for (int i = 0; i < 26; i++) l.add(FIRST_LETTER + i);
        } else if (a.gameDir() != null) {
            for (int i = 0; i < game.size(); i++) {
                Entry e = game.valueAt(i);
                if (e.row == row && new File(a.gameDir(), e.path).isFile()) l.add(game.keyAt(i));
            }
        }
        return l;
    }
}
