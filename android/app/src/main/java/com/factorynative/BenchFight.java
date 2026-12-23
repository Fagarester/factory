package com.factorynative;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The last 12 seconds of the GPU test's scene (BenchScene): biters pour in from the right, bite what is left of the factory,
 * the engineers (BenchCrew) hold them off with submachine guns and grenades. The biters' sheets are big: they are made
 * ready beside the scene while the factory is built (prepare, on a thread of its own; then take, on the drawing one), at
 * half size, in five directions; a device not done with them by the timing has a peaceful end.
 */
final class BenchFight {
    static final double START = 36;
    private static final int RUN = 0, BITE = 1, DIE = 2;
    private static final int[] DIRS = {8, 10, 12, 14, 0};  // of the game's 16 (0 north, clockwise): they come from the right
    private static final int BODIES = 2;  // colours: the medium biter's, the big one's

    // the game's sheets (biter/*.lua): frame w h, shift x y (32 pixels a tile), frames a row, frames a direction, rows a file
    private static final class Layer {
        final String name;
        final int w, h, row, frames, rows;
        final float x, y;

        Layer(String name, int w, int h, float x, float y, int row, int frames, int rows) {
            this.name = name;
            this.w = w;
            this.h = h;
            this.x = x;
            this.y = y;
            this.row = row;
            this.frames = frames;
            this.rows = rows;
        }
    }

    private static final Layer[][] LAYERS = {
            {new Layer("run", 398, 310, -1, -5, 8, 16, 8), new Layer("run-mask1", 238, 182, -1, -37, 8, 16, 8),
                    new Layer("run-mask2", 232, 184, 0, -38, 8, 16, 8), new Layer("run-shadow", 432, 292, 8, -1, 8, 16, 8)},
            {new Layer("attack", 356, 348, 0, -25, 11, 11, 4), new Layer("attack-mask1", 360, 282, -1, -41, 11, 11, 4),
                    new Layer("attack-mask2", 358, 282, -1, -41, 11, 11, 4), new Layer("attack-shadow", 476, 258, 31, -1, 11, 11, 4)},
            {new Layer("die", 490, 384, 0, -9, 8, 17, 9), new Layer("die-mask1", 424, 320, 0, -20, 8, 17, 12),
                    new Layer("die-mask2", 424, 318, 0, -20, 8, 17, 12)}};
    private static final float[][] TINT1 = {{0.49f, 0.46f, 0.51f}, {0.37f, 0.40f, 0.72f}}, TINT2 = {{0.60f, 0.36f, 0.36f}, {0.15f, 0.55f, 0.50f}};

    /** A picture made ready: what it is (its place among the sheets) and its pixels. */
    private static final class Made {
        int sheet, w, h;
        int[] px;
    }

    private final BenchScene s;
    private final java.util.concurrent.ConcurrentLinkedQueue<Made> made = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private volatile boolean stop, failed;
    // the sheets: [action * DIRS * (BODIES + 1)]: each direction's bodies, then its shadow (none for the dead)
    private final BenchScene.Sheet[] sheets = new BenchScene.Sheet[3 * DIRS.length * (BODIES + 1)];
    private int have;
    private static final int NEED = (2 * (BODIES + 1) + BODIES) * DIRS.length;
    BenchScene.Sheet puddle, flash, boom, grenade, spark;

    private static final class Biter {
        float x, y, clock, hp, size, bite;  // bite: s left at what he bites
        int state, dir, body;
        BenchCrew.Man prey;
    }

    private final List<Biter> biters = new ArrayList<>();
    private final List<float[]> shots = new ArrayList<>();  // {x0, y0, x1, y1, at}
    private final List<float[]> booms = new ArrayList<>();  // {x, y, at, size}
    private final List<float[]> bombs = new ArrayList<>();  // grenades in the air: {x0, y0, x1, y1, at, flies s}
    private final List<float[]> puddles = new ArrayList<>();  // {x, y, picture, size, at}
    private Random rnd = new Random(41);
    private int toCome, killed;
    private float nextCome;
    boolean on, won;

    BenchFight(BenchScene s) {
        this.s = s;
    }

    private static int at(int action, int dir, int body) {
        return (action * DIRS.length + dir) * (BODIES + 1) + body;
    }

    // ---------------------------------------------------------------- the pictures

    /** On a thread of its own: all biters' pictures, one after another (stop: no more). */
    void prepare(BenchScene.Pictures pic) {
        try {
            for (int a = 0; a < LAYERS.length; a++) {
                Layer base = LAYERS[a][0];
                int step = a == DIE ? 2 : 1, n = (base.frames + step - 1) / step, row = Math.min(n, 8);
                if (a == BITE) row = n;
                int cw = base.w / 2, ch = base.h / 2;
                String had = null;  // the file read last (a file holds several directions)
                int[][] files = new int[LAYERS[a].length][];
                String[] names = new String[LAYERS[a].length];
                for (int d = 0; d < DIRS.length; d++) {
                    int[][] out = new int[BODIES][row * cw * ((n + row - 1) / row) * ch];
                    int[] shade = null;
                    for (int l = 0; l < LAYERS[a].length; l++) {
                        Layer y = LAYERS[a][l];
                        int lw = y.w / 2, lh = y.h / 2;
                        if (l == 3) shade = new int[row * lw * ((n + row - 1) / row) * lh];
                        for (int f = 0; f < n; f++) {
                            if (stop) return;
                            int k = DIRS[d] * y.frames + f * step, r = k / y.row, file = r / y.rows;
                            String name = "entity/biter/biter-" + y.name + "-" + (file + 1) + ".png";
                            if (!name.equals(names[l])) {
                                files[l] = null;
                                files[l] = pic.half(name);
                                names[l] = name;
                            }
                            int[] src = files[l];
                            int sx = k % y.row * y.w / 2, sy = r % y.rows * y.h / 2, dx = f % row, dy = f / row;
                            if (l == 3) {
                                copy(src, sx, sy, lw, lh, shade, row * lw, dx * lw, dy * lh);
                                continue;
                            }
                            // the mask's frame lies in the body's by the difference of their middles
                            int mx = Math.round((cw - lw) / 2f + (y.x - base.x)), my = Math.round((ch - lh) / 2f + (y.y - base.y));
                            for (int b = 0; b < BODIES; b++)
                                lay(src, sx, sy, lw, lh, out[b], row * cw, dx * cw, dy * ch, mx, my, cw, ch, l, b);
                        }
                    }
                    for (int b = 0; b < BODIES; b++) give(at(a, d, b), row * cw, out[b]);
                    if (shade != null) give(at(a, d, BODIES), row * (LAYERS[a][3].w / 2), shade);
                }
            }
        } catch (Exception | OutOfMemoryError e) {
            failed = true;
        }
    }

    private void give(int sheet, int w, int[] px) {
        Made m = new Made();
        m.sheet = sheet;
        m.w = w;
        m.h = px.length / w;
        m.px = px;
        made.add(m);
    }

    private static void copy(int[] src, int sx, int sy, int w, int h, int[] out, int ow, int ox, int oy) {
        for (int j = 0; j < h && sy + j < src[1]; j++)
            for (int i = 0; i < w && sx + i < src[0]; i++) out[(oy + j) * ow + ox + i] = src[2 + (sy + j) * src[0] + sx + i];
    }

    /** One frame of a layer onto the body's: 0 as it is, 1 the mask times its colour, 2 the mask overlaid with its colour. */
    private static void lay(int[] src, int sx, int sy, int w, int h, int[] out, int ow, int ox, int oy, int mx, int my, int cw, int ch, int layer, int body) {
        float[] t = layer == 1 ? TINT1[body] : TINT2[body];
        for (int j = Math.max(0, -my); j < h && j + my < ch && sy + j < src[1]; j++)
            for (int i = Math.max(0, -mx); i < w && i + mx < cw && sx + i < src[0]; i++) {
                int p = src[2 + (sy + j) * src[0] + sx + i], a = p >>> 24, o = (oy + my + j) * ow + ox + mx + i;
                if (a == 0) continue;
                if (layer == 0) {
                    out[o] = p;
                    continue;
                }
                float k = a / 255f * (layer == 2 ? 0.7f : 1);
                int q = out[o], r = 0;
                for (int c = 0; c < 3; c++) {
                    float v = (p >> (16 - 8 * c) & 255) / 255f, was = (q >> (16 - 8 * c) & 255) / 255f;
                    v = layer == 1 ? v * t[c] : v < 0.5f ? 2 * v * t[c] : 1 - 2 * (1 - v) * (1 - t[c]);
                    r = r << 8 | Math.max(0, Math.min(255, Math.round(255 * (was + (v - was) * k))));
                }
                out[o] = Math.max(q >>> 24, a) << 24 | r;
            }
    }

    /** On the drawing thread: one ready picture into its sheet; true: something was done. */
    boolean take(BenchScene.Pictures pic) {
        Made m = made.poll();
        if (m == null) return false;
        BenchScene.Sheet t = pic.make(m.w, m.h, m.px);
        BenchScene.Sheet have0 = sheets[m.sheet];
        have0.tex = t.tex;
        have0.w = t.w;
        have0.h = t.h;
        have++;
        return true;
    }

    /** No more pictures from now on. */
    void stop() {
        stop = true;
    }

    boolean ready() {
        return have == NEED && !failed;
    }

    void load(BenchScene.Pictures p, List<BenchScene.Sheet> all) {
        for (int i = 0; i < sheets.length; i++) {
            sheets[i] = new BenchScene.Sheet();
            sheets[i].w = sheets[i].h = 1;
            all.add(sheets[i]);
        }
        puddle = p.sheet("entity/biter/blood-puddle-var-main.png", 0, 0);
        flash = p.sheet("entity/explosion-gunshot/explosion-gunshot.png", 0, 0);
        boom = p.sheet("entity/medium-explosion/medium-explosion-1.png", 0, 0);
        grenade = p.sheet("entity/grenade/grenade.png", 0, 0);
        spark = p.solid();
    }

    void ground(List<BenchScene.Sheet> order) {  // under the machines: puddles, the dead
        order.add(puddle);
        for (int d = 0; d < DIRS.length; d++)
            for (int b = 0; b < BODIES; b++) order.add(sheets[at(DIE, d, b)]);
    }

    void bodies(List<BenchScene.Sheet> order) {
        for (int a = RUN; a <= BITE; a++)
            for (int d = 0; d < DIRS.length; d++) order.add(sheets[at(a, d, BODIES)]);
        for (int a = RUN; a <= BITE; a++)
            for (int d = 0; d < DIRS.length; d++)
                for (int b = 0; b < BODIES; b++) order.add(sheets[at(a, d, b)]);
    }

    void fire(List<BenchScene.Sheet> order) {
        order.add(spark);
        order.add(flash);
        order.add(grenade);
        order.add(boom);
    }

    // ---------------------------------------------------------------- the fight

    void reset() {
        biters.clear();
        shots.clear();
        booms.clear();
        bombs.clear();
        puddles.clear();
        rnd = new Random(41);
        toCome = 100;
        killed = 0;
        nextCome = 0;
        on = won = false;
    }

    void step(float dt, List<BenchCrew.Man> men) {
        double t = s.simT;
        if (!on) {
            if (t < START || won || !ready()) return;
            on = true;
            s.tell(BenchScene.ROAR, BenchScene.WORLD_W);
        }
        nextCome -= dt;
        while (toCome > 0 && nextCome <= 0) {  // thick at first, the last at about START + 6.5
            come();
            toCome--;
            nextCome += toCome > 60 ? 0.05f : 0.105f;
        }
        for (Biter b : biters) move(b, dt, men);
        for (int i = 0; i < biters.size(); i++)  // not one in another
            for (int j = i + 1; j < biters.size(); j++) {
                Biter a = biters.get(i), b = biters.get(j);
                if (a.state == DIE || b.state == DIE) continue;
                float dx = b.x - a.x, dy = b.y - a.y, d = (float) Math.hypot(dx, dy), near = 0.75f * (a.size + b.size);
                if (d >= near || d < 0.001f) continue;
                float k = (near - d) / d * 0.25f;
                a.x -= dx * k;
                a.y -= dy * k;
                b.x += dx * k;
                b.y += dy * k;
            }
        for (int i = 0; i < men.size(); i++) shoot(men.get(i), i, dt);
        for (int i = bombs.size() - 1; i >= 0; i--) {
            float[] g = bombs.get(i);
            if (t - g[4] < g[5]) continue;
            bombs.remove(i);
            blast(g[2], g[3], 1.5f);
            for (Biter b : biters)
                if (b.state != DIE && Math.hypot(b.x - g[2], (b.y - g[3]) * 1.2) < 3.6) hurt(b, 14);
        }
        if (toCome == 0 && !won) {
            boolean left = false;
            for (Biter b : biters) left |= b.state != DIE;
            if (!left) won = true;
        }
    }

    private void come() {
        Biter b = new Biter();
        float p = rnd.nextFloat(), y = rnd.nextFloat();
        b.size = p < 0.45f ? 0.5f : p < 0.88f ? 0.7f : 1;
        b.body = b.size == 1 ? 1 : 0;
        b.hp = b.size == 0.5f ? 3 : b.size == 0.7f ? 6 : 16;
        b.x = BenchScene.WORLD_W + s.ox + 0.5f + 2.5f * rnd.nextFloat();
        b.y = 1 + 22 * y;
        b.clock = rnd.nextFloat();
        b.dir = 2;
        biters.add(b);
    }

    private void move(Biter b, float dt, List<BenchCrew.Man> men) {
        b.clock += dt;
        if (b.state == DIE) return;
        if (b.prey == null || rnd.nextInt(90) == 0)
            for (BenchCrew.Man m : men)
                if (b.prey == null || Math.hypot(m.x - b.x, m.y - b.y) < Math.hypot(b.prey.x - b.x, b.prey.y - b.y)) b.prey = m;
        if (b.prey == null) return;
        float dx = b.prey.x + 0.9f - b.x, dy = b.prey.y - b.y, d = (float) Math.hypot(dx, dy);
        b.dir = turn(dx, dy);
        if (b.bite > 0) {  // at a machine or a belt
            b.state = BITE;
            if ((b.bite -= dt) <= 0) {
                if (s.bitten(b.x - 0.8f, b.y)) blast(b.x - 1, b.y, 0.8f);
                b.state = RUN;
            }
            return;
        }
        if (d < 0.5f + b.size) {
            if (b.state != BITE) s.tell(BenchScene.BITE, b.x);
            b.state = BITE;
            return;
        }
        b.state = RUN;
        float v = (b.size == 1 ? 6.2f : 7.4f) * dt;
        b.x += dx / d * v;
        b.y += dy / d * v;
        if (s.stands(b.x - 0.8f, b.y) && rnd.nextInt(3) > 0) {
            b.bite = 0.25f + 0.35f * rnd.nextFloat();
            b.clock = 0;
        }
    }

    /** The nearest of DIRS to a way. */
    private static int turn(float dx, float dy) {
        double a = Math.atan2(dx, -dy) / (2 * Math.PI) * 16;  // 0 north, clockwise
        int best = 0;
        double bd = 99;
        for (int i = 0; i < DIRS.length; i++) {
            double d = Math.abs(Math.IEEEremainder(a - DIRS[i], 16));
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        return best;
    }

    private void shoot(BenchCrew.Man m, int i, float dt) {
        if (!m.armed()) return;
        Biter b = null;
        float best = 24;
        for (Biter o : biters) {
            if (o.state == DIE || o.x > BenchScene.WORLD_W + s.ox) continue;
            float d = (float) Math.hypot(o.x - m.x, o.y - m.y);
            if (d < best) {
                best = d;
                b = o;
            }
        }
        m.fires = b != null;
        if (b == null) return;
        m.look(b.x, b.y);
        double t = s.simT;
        if (m.threw < 2 && t > START + 3.2 + 0.55 * i + 3.6 * m.threw && best > 3 && best < 17) {  // a grenade
            m.threw++;
            bombs.add(new float[] {m.x, m.y - 1, b.x - 1, b.y, (float) t, 0.45f + best * 0.03f});
            s.tell(BenchScene.THROW, m.x);
        }
        if ((m.gun -= dt) > 0) return;
        m.gun = 0.10f + 0.03f * rnd.nextFloat();
        float[] h = m.muzzle();
        shots.add(new float[] {h[0], h[1], b.x + 0.5f * (rnd.nextFloat() - 0.5f), b.y - 0.7f * b.size + 0.4f * (rnd.nextFloat() - 0.5f), (float) t});
        s.tell(BenchScene.SHOT, m.x);
        hurt(b, t > START + 9 ? 5 : 1);  // the end is near: the last ones fall quickly
    }

    private void hurt(Biter b, float k) {
        if (b.state == DIE || (b.hp -= k) > 0) return;
        b.state = DIE;
        b.clock = 0;
        killed++;
        puddles.add(new float[] {b.x, b.y, rnd.nextInt(4), b.size, (float) s.simT});
        s.tell(BenchScene.DEATH, b.x);
    }

    private void blast(float x, float y, float size) {
        booms.add(new float[] {x, y, (float) s.simT, size});
        s.tell(size > 1 ? BenchScene.BLAST : BenchScene.ROCK_DOWN, x);
    }

    // ---------------------------------------------------------------- drawing

    void draw() {
        double t = s.simT;
        for (float[] p : puddles) {
            float a = (float) Math.min(1, (t - p[4]) / 0.8);
            s.tinted(puddle, p[2] * puddle.w / 4, 0, puddle.w / 4f, puddle.h, p[0], p[1], 0, 0, 0.75f * a, p[3] * (0.5f + 0.5f * a), 0x8A178A);
        }
        for (Biter b : biters) {
            Layer l = LAYERS[b.state][0];
            int n = b.state == DIE ? 9 : l.frames, row = b.state == BITE ? n : 8, f = (int) (b.clock * (b.state == DIE ? 18 : b.state == BITE ? 24 : 22 / (0.4f + b.size)));
            f = b.state == DIE ? Math.min(n - 1, f) : f % n;
            int w = l.w / 2, h = l.h / 2;
            BenchScene.Sheet body = sheets[at(b.state, b.dir, b.body)];
            float k = b.size;
            if (b.state != DIE) {
                Layer y = LAYERS[b.state][3];
                s.put(sheets[at(b.state, b.dir, BODIES)], f % row * (y.w / 2), f / row * (y.h / 2), y.w / 2, y.h / 2, b.x, b.y, y.x * k, y.y * k, 1, 2 * k, 1);
            }
            s.put(body, f % row * w, f / row * h, w, h, b.x, b.y, l.x * k, l.y * k, 1, 2 * k, 0);
        }
        for (int i = shots.size() - 1; i >= 0; i--) {  // a tracer: a short bright line on its way, a flash at the muzzle
            float[] g = shots.get(i);
            float age = (float) (t - g[4]), dx = g[2] - g[0], dy = g[3] - g[1], d = (float) Math.hypot(dx, dy);
            float at = age * 90, len = Math.min(3, d);
            if (at > d) {
                shots.remove(i);
                continue;
            }
            float from = Math.max(0, at - len * 0.2f), to = Math.min(d, at + len), mid = (from + to) / 2;
            float turn = (float) Math.atan2(dx, -dy);
            s.line(spark, g[0] + dx / d * mid, g[1] + dy / d * mid, 0.07f, to - from, turn, 0.9f, 0xFFE070);
            if (age < 0.05f) s.put(flash, 34 * (i % 13), 0, 34, 38, g[0], g[1], 0, 0, 1, 1.7f, 0);
        }
        for (float[] g : bombs) {
            float k = (float) (t - g[4]) / g[5];
            s.put(grenade, (int) (k * 24) % 8 * 48, 0, 48, 54, g[0] + (g[2] - g[0]) * k, g[1] + (g[3] - g[1]) * k - 3 * (float) Math.sin(k * Math.PI), 0, 0, 1, 1, 0);
        }
        for (int i = booms.size() - 1; i >= 0; i--) {
            float[] b = booms.get(i);
            int f = (int) ((t - b[2]) * 30);
            if (f >= 30) booms.remove(i);
            else s.put(boom, f % 6 * 124, f / 6 * 224, 124, 224, b[0], b[1], -1 * b[3], -36 * b[3], 1, b[3], 0);
        }
    }

    String count() {
        return killed + " of " + biters.size();
    }
}
