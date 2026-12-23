package com.factorynative;

import java.util.List;

/**
 * The ground of the GPU test's scene (BenchScene), painted once into one picture of the screen's size: the game's grass in
 * three kinds by soft noise, trodden earth round the factory, a pond with a sandy shore, small plants and pebbles. The
 * 4 x 4 tile pieces of the game's sheets are picked by a hash of their place — no row or diagonal repeats.
 */
final class BenchGround {
    private BenchGround() {}

    static final float POND_X = 33, POND_Y = 1.4f;

    /** The pond: > 0 water (1 deep in its middle), < 0 land. */
    static float pond(float x, float y) {
        float dx = (x - POND_X) / 8.2f, dy = (y - POND_Y) / 3.3f;
        return 1 - dx * dx - dy * dy + 0.75f * (fbm(x * 0.33f + 7, y * 0.33f + 3) - 0.5f);
    }

    private static int hash(int x, int y, int seed) {
        int h = x * 0x27d4eb2d ^ y * 0x165667b1 ^ seed * 0x9e3779b9;
        h = (h ^ (h >>> 15)) * 0x85ebca6b;
        h = (h ^ (h >>> 13)) * 0xc2b2ae35;
        return (h ^ (h >>> 16)) & 0x7fffffff;
    }

    private static float cell(int x, int y) {
        return (hash(x, y, 91) & 0xffff) / 65535f;
    }

    private static float noise(float x, float y) {
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y);
        float fx = x - ix, fy = y - iy;
        fx = fx * fx * (3 - 2 * fx);
        fy = fy * fy * (3 - 2 * fy);
        float a = cell(ix, iy) + (cell(ix + 1, iy) - cell(ix, iy)) * fx;
        float b = cell(ix, iy + 1) + (cell(ix + 1, iy + 1) - cell(ix, iy + 1)) * fx;
        return a + (b - a) * fy;
    }

    /** Soft noise, 0 ... 1, about 0.5 in the mean. */
    static float fbm(float x, float y) {
        return (noise(x, y) * 4 + noise(x * 2.1f + 17, y * 2.1f + 5) * 2 + noise(x * 4.3f + 3, y * 4.3f + 29)) / 7;
    }

    private static float smooth(float a, float b, float v) {
        float t = Math.max(0, Math.min(1, (v - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }

    /** A sheet's row of 16 pieces, 256 x 256 pixels (4 x 4 tiles) each. */
    private static final class Pieces {
        final int[] px;
        final int w, seed, plain;  // plain: the first pieces, without big spots: picked more often

        Pieces(BenchScene.Pictures pic, String path, int seed, int plain) {
            px = pic.pixels(path, 320, 256);
            w = px[0];
            this.seed = seed;
            this.plain = plain;
        }

        /** Adds the colour at the tile (x, y) x k to c (four samples: the screen shows the sheet smaller). */
        void add(float x, float y, float step, float k, float[] c) {
            int bx = (int) Math.floor(x / 4), by = (int) Math.floor(y / 4), h = hash(bx, by, seed);
            int v = (h & 255) < 165 ? (h >> 8) % plain : (h >> 8) % 16;
            float u0 = (x - bx * 4) * 64, v0 = (y - by * 4) * 64, d = step * 16;  // a quarter of a screen pixel
            for (int s = 0; s < 4; s++) {
                float u = Math.max(1, Math.min(254, u0 + (s % 2 == 0 ? -d : d) - 0.5f));
                float t = Math.max(1, Math.min(254, v0 + (s < 2 ? -d : d) - 0.5f));
                int iu = (int) u, it = (int) t;
                float fu = u - iu, ft = t - it;
                int at = 2 + it * w + v * 256 + iu;
                mix(px[at], (1 - fu) * (1 - ft) * k / 4, c);
                mix(px[at + 1], fu * (1 - ft) * k / 4, c);
                mix(px[at + w], (1 - fu) * ft * k / 4, c);
                mix(px[at + w + 1], fu * ft * k / 4, c);
            }
        }
    }

    private static void mix(int p, float k, float[] c) {
        c[0] += (p >> 16 & 255) * k;
        c[1] += (p >> 8 & 255) * k;
        c[2] += (p & 255) * k;
    }

    /** One thing painted onto the ground: a small picture at (x, y), its size and alpha. */
    static final class Bit {
        final String path;
        final float x, y, scale, alpha;

        Bit(String path, float x, float y, float scale, float alpha) {
            this.path = path;
            this.x = x;
            this.y = y;
            this.scale = scale;
            this.alpha = alpha;
        }
    }

    /** The picture: w x h, tilesW tiles wide, the tile (0, 0) at (ox, oy); far: the distance to the factory (tiles) at
     * half-tile steps from (-ox, -oy), fw a row. */
    static int[] paint(BenchScene.Pictures pic, int w, int h, float tilesW, float ox, float oy, float[] far, int fw, List<Bit> bits) {
        final Pieces g1 = new Pieces(pic, "terrain/grass-1.png", 1, 5), g2 = new Pieces(pic, "terrain/grass-2.png", 2, 8),
                g3 = new Pieces(pic, "terrain/grass-3.png", 3, 4), dirt = new Pieces(pic, "terrain/dirt-6.png", 4, 12),
                sand = new Pieces(pic, "terrain/dirt-3.png", 5, 12);
        final int[] water = pic.pixels("terrain/water/water4.png", 0, 0);
        final int[] out = new int[w * h];
        final float step = tilesW / w;
        final int fh = far.length / fw, n = Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors()));
        Thread[] th = new Thread[n];
        for (int k = 0; k < n; k++) {
            final int first = k;
            th[k] = new Thread(() -> {
                float[] c = new float[3];
                for (int j = first; j < h; j += n)
                    for (int i = 0; i < w; i++) {
                        float sx = (i + 0.5f) * step, sy = (j + 0.5f) * step, x = sx - ox, y = sy - oy;
                        // the distance is read at a place moved by noise: the earth's edge wanders, not along the belts
                        float mx = sx + 3.4f * (fbm(x * 0.37f + 11, y * 0.37f + 2) - 0.5f), my = sy + 3.4f * (fbm(x * 0.37f + 51, y * 0.37f + 32) - 0.5f);
                        float fx = Math.max(0, Math.min(fw - 1.001f, mx * 2)), fy = Math.max(0, Math.min(fh - 1.001f, my * 2));
                        int ix = (int) fx, iy = (int) fy;
                        fx -= ix;
                        fy -= iy;
                        float d = (far[iy * fw + ix] * (1 - fx) + far[iy * fw + ix + 1] * fx) * (1 - fy)
                                + (far[(iy + 1) * fw + ix] * (1 - fx) + far[(iy + 1) * fw + ix + 1] * fx) * fy;
                        float grain = noise(x * 5, y * 5) - 0.5f, wide = fbm(x * 0.16f + 40, y * 0.16f);
                        float lake = pond(x, y) + 0.05f * grain;
                        c[0] = c[1] = c[2] = 0;
                        if (lake > 0.02f) {  // water: darker in the middle, a light line and a shadow at the shore
                            float deep = smooth(0, 0.75f, lake), edge = 1 - smooth(0.02f, 0.10f, lake);
                            // the ripples of two pieces, one turned a quarter, in changing shares: no lines of repeats
                            int a = 2 + Math.floorMod((int) (y * 52 + 9 * grain), 256) * water[0] + Math.floorMod((int) (x * 52), 2048);
                            int b = 2 + Math.floorMod((int) (x * 45 + 31), 256) * water[0] + Math.floorMod((int) (y * 45 + 700), 2048);
                            float k1 = 1.0f - 0.42f * deep, share = smooth(0.35f, 0.65f, fbm(x * 0.6f + 3, y * 0.6f + 44));
                            mix(water[a], k1 * share, c);
                            mix(water[b], k1 * (1 - share), c);
                            c[0] += edge * 40 + (1 - deep) * 14;
                            c[1] += edge * 42 + (1 - deep) * 16;
                            c[2] += edge * 26;
                        } else {
                            float kSand = smooth(-0.34f, -0.10f, lake + 0.25f * grain);
                            float kDirt = 0.88f * smooth(1.9f, 0.25f, d + 3.2f * (fbm(x * 0.45f, y * 0.45f + 60) - 0.5f) + 0.9f * grain);
                            float k2 = smooth(0.50f, 0.62f, wide + 0.10f * grain);
                            float k3 = smooth(0.55f, 0.68f, fbm(x * 0.2f + 9, y * 0.2f + 80) + 0.10f * grain);
                            float rest = 1 - kSand;
                            if (kSand > 0) sand.add(x, y, step, kSand, c);
                            if (kDirt > 0 && rest > 0) dirt.add(x, y, step, rest * kDirt, c);
                            rest *= 1 - kDirt;
                            if (k3 > 0 && rest > 0) g3.add(x, y, step, rest * k3, c);
                            rest *= 1 - k3;
                            if (k2 > 0 && rest > 0) g2.add(x, y, step, rest * k2, c);
                            rest *= 1 - k2;
                            if (rest > 0) g1.add(x, y, step, rest, c);
                            // big soft light and shade, wet earth at the water
                            float light = 0.90f + 0.32f * (fbm(x * 0.11f + 70, y * 0.11f + 20) - 0.5f) + 0.10f;
                            light *= 1 - 0.30f * smooth(-0.10f, 0.02f, lake);
                            c[0] *= light;
                            c[1] *= light;
                            c[2] *= light;
                        }
                        out[j * w + i] = 0xFF000000 | clamp(c[0]) << 16 | clamp(c[1]) << 8 | clamp(c[2]);
                    }
            });
            th[k].start();
        }
        for (Thread t : th)
            try {
                t.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        java.util.HashMap<String, int[]> seen = new java.util.HashMap<>();
        for (Bit b : bits) {
            int[] p = seen.get(b.path);
            if (p == null) seen.put(b.path, p = pic.pixels(b.path, 0, 0));
            stamp(out, w, h, 1 / step, (b.x + ox) / step, (b.y + oy) / step, p, b.scale, b.alpha);
        }
        return out;
    }

    private static int clamp(float v) {
        return v <= 0 ? 0 : v >= 255 ? 255 : (int) (v + 0.5f);
    }

    /** A picture (64 pixels a tile) onto the ground, its middle at (cx, cy); ppt: the ground's pixels a tile. */
    private static void stamp(int[] out, int w, int h, float ppt, float cx, float cy, int[] p, float scale, float alpha) {
        float k = ppt * scale / 64, pw = p[0] * k, ph = p[1] * k;
        int box = Math.max(1, Math.round(1 / k));  // source pixels under one of the ground's
        for (int j = Math.max(0, (int) (cy - ph / 2)); j < Math.min(h, cy + ph / 2); j++)
            for (int i = Math.max(0, (int) (cx - pw / 2)); i < Math.min(w, cx + pw / 2); i++) {
                int u = (int) ((i + 0.5f - cx + pw / 2) / k), v = (int) ((j + 0.5f - cy + ph / 2) / k);
                float a = 0, r = 0, g = 0, b = 0;
                for (int y = 0; y < box; y++)
                    for (int x = 0; x < box; x++) {
                        int su = Math.max(0, Math.min(p[0] - 1, u + x)), sv = Math.max(0, Math.min(p[1] - 1, v + y));
                        int s = p[2 + sv * p[0] + su];
                        float sa = (s >>> 24) / 255f;
                        a += sa;
                        r += sa * (s >> 16 & 255);
                        g += sa * (s >> 8 & 255);
                        b += sa * (s & 255);
                    }
                float n = alpha / (box * box), keep = 1 - a * n;
                if (a <= 0) continue;
                int o = out[j * w + i];
                out[j * w + i] = 0xFF000000 | clamp((o >> 16 & 255) * keep + r * n) << 16 | clamp((o >> 8 & 255) * keep + g * n) << 8
                        | clamp((o & 255) * keep + b * n);
            }
    }
}
