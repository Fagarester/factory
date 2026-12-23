package com.factorynative;

import static com.factorynative.BenchWorks.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * The scene of the first start's GPU test (GpuBench): a small factory of the game's own sprites on a meadow with a pond.
 * Construction robots build it piece by piece, it works, they take it down; engineers run about in it: they fell trees,
 * break rocks, fish, carry plates and science packs. No Android here: a scene makes lists of sprites (Sheet.batch) for a
 * moment, GpuBench draws them in OpenGL ES, tests/bench draws the same lists on a PC (a preview).
 */
final class BenchScene {
    /** The game's pictures. */
    interface Pictures {
        /** A sheet of the game's sprites (path under base/graphics); its rows y ... y + h only when h > 0. */
        Sheet sheet(String path, int y, int h);

        /** A 1 x 1 white sheet. */
        Sheet solid();

        /** Its pixels (ARGB, alpha not multiplied): {w, h, pixels...}; rows y ... y + h only when h > 0. */
        int[] pixels(String path, int y, int h);

        /** Its pixels at half its size, as pixels(). Any thread. */
        int[] half(String path);

        /** A sheet of these pixels (ARGB). */
        Sheet make(int w, int h, int[] px);
    }

    /** A sheet of the game's sprites: its GL texture and size. */
    static final class Sheet {
        int tex, w, h, first;  // first: its sprites' place in this frame's instance buffer
        final List<float[]> batch = new ArrayList<>();

        /** The same picture drawn at another place of the order. */
        Sheet twin(List<Sheet> all) {
            Sheet t = new Sheet();
            t.tex = tex;
            t.w = w;
            t.h = h;
            all.add(t);
            return t;
        }
    }

    // about 48 s: the ground, the ore and 4 roboports; from BUILD_GO construction robots come out (the doors open)
    // and place the factory piece by piece in the order of its chain, then fly home; it works; at ROAM_AT they all come
    // out again and fly over it while it is timed (GpuBench); at DECON_AT they take it down and fly home
    static final double BUILD_GO = 3, ROAM_AT = 29, DECON_AT = 38, PACE = 2;

    // what is heard (tell): GpuBench plays it
    static final int PLACED = 0, TAKEN = 1, DOOR = 2, HIT_TREE = 3, HIT_ROCK = 4, TREE_DOWN = 5, ROCK_DOWN = 6, SPLASH = 7, EAT = 8,
            PUT = 9, REPAIR = 10, SENT = 11, SHOT = 12, THROW = 13,
            BLAST = 14, ROAR = 15, BITE = 16, DEATH = 17, EVENTS = 18;  // SENT: a robot got something to do

    interface Ear {
        /** An event at x tiles from the factory's left edge. */
        void hear(int event, float x);
    }

    Ear ear;

    void tell(int event, float x) {
        if (ear != null) ear.hear(event, x);
    }

    // the factory's size in tiles; the camera shows 28 tiles high (twice as far as the game's usual view on a phone)
    static final float WORLD_W = 68, WORLD_H = 28;

    /** A kind of tree: its sheets, the sizes and shifts of the trunk, the leaves (the full ones first), the shadow and
     * the stump (the game's trees.lua, 32 pixels a tile), some of its leaf colours. */
    private static final class Kind {
        Sheet trunk, leaves, shadow, stump;
        final String name;
        final float[] g;  // trunk w h x y, leaves w h x y, shadow w h x y, stump w h x y
        final int[] colours;

        Kind(String name, float[] g, int... colours) {
            this.name = name;
            this.g = g;
            this.colours = colours;
        }
    }

    private final Kind[] kinds = {
            new Kind("01", new float[] {140, 340, 2, -69, 184, 306, -1, -74, 324, 134, 61, -2, 76, 68, -1, -1}, 0x76C858, 0x83D25A, 0x53A95A, 0x90B850),
            new Kind("02", new float[] {162, 324, 1, -65, 184, 310, 0, -74, 384, 130, 92, -2, 88, 70, 2, -2}, 0xA9D860, 0x96B95C, 0xBECD62, 0x8CC060),
            new Kind("04", new float[] {174, 316, -4, -58, 216, 314, -3, -67, 318, 130, 65, -5, 112, 94, 3, -2}, 0x8FD070, 0x9AC468, 0x78BC6C),
            new Kind("05", new float[] {144, 242, 13, -45, 234, 258, 5, -60, 322, 150, 62, -8, 88, 64, -1, 0}, 0xB4C85A, 0xC8B850, 0x98C85C),
            new Kind("07", new float[] {174, 320, -2, -60, 244, 336, 2, -67, 350, 190, 64, -10, 88, 88, 0, -2}, 0x88C458, 0xA6CC5E, 0xD0A050),
    };
    private Sheet ground, coalTiles, ore, belt, drillN, drillS, drillSFront, drillAnim, drillShadowN,
            drillShadowS, furnace, furnaceShadow, fire, asmBase, asmAnim, lab, labShadow, platform, armBase,
            handOpen, handClosed, pole, wire, roboport, roboportShadow, robot, robotShadow,
            doorUp, doorDown, smoke;
    private final Sheet[] icons = new Sheet[9], rock = new Sheet[4];  // icons: the KINDS, then fish, wood, stone
    final List<Sheet> sheets = new ArrayList<>();
    final List<Sheet> order = new ArrayList<>();  // as they are drawn
    private Pictures pics;
    private BenchCrew crew;
    final BenchFight fight = new BenchFight(this);
    private BenchCrew.Look behind, front;
    int w, h;
    float tilesW, tilesH, ox, oy;  // the view in tiles; the factory placed in its middle
    boolean allHome;
    final List<Belt> belts = new ArrayList<>();
    final List<Machine> machines = new ArrayList<>();
    private final List<Inserter> inserters = new ArrayList<>();
    private final List<float[]> oreTiles = new ArrayList<>(), poles = new ArrayList<>(), puffs = new ArrayList<>();
    // trees: {x, y, size, comes up at, kind, leaf colour, felled at (-1), someone's job, falls to (-1 left, 1 right)};
    // rocks: {x, y, picture, broken at (-1), someone's job}; puffs: smoke {x, y, from, size}
    final List<float[]> trees = new ArrayList<>(), rocks = new ArrayList<>();
    double simT;
    // 4 roboports; 60 construction robots leave each (8.1 tiles/s: the game's 3.6 with speed research), flying between the machines, then
    // taking the factory down; targets: {kind 0 machine 1 inserter 2 belt tile 3 pole, index, tile, x, y, taken}
    private final List<float[]> ports = new ArrayList<>(), robots = new ArrayList<>();
    private final Random fly = new Random(5);
    private List<float[]> targets;
    private final List<float[]> jobs = new ArrayList<>();
    private int nextJob;
    private final Random jitter = new Random(11);
    private Belt copperBelt;
    private float copperTimer;

    // ---- the pictures

    void load(Pictures from) {
        pics = from;
        sheets.clear();
        Pictures p = new Pictures() {  // each goes into the list of all
            @Override
            public Sheet sheet(String path, int y, int h) {
                Sheet s = from.sheet(path, y, h);
                sheets.add(s);
                return s;
            }

            @Override
            public Sheet solid() {
                Sheet s = from.solid();
                sheets.add(s);
                return s;
            }

            @Override
            public int[] pixels(String path, int y, int h) {
                return from.pixels(path, y, h);
            }

            @Override
            public int[] half(String path) {
                return from.half(path);
            }

            @Override
            public Sheet make(int w, int h, int[] px) {
                return from.make(w, h, px);
            }
        };
        String e = "entity/", d = "entity/electric-mining-drill/electric-mining-drill";
        ground = p.solid();  // its texture: paint()
        coalTiles = p.sheet(e + "coal/coal.png", 0, 0);
        ore = p.sheet(e + "iron-ore/iron-ore.png", 0, 0);
        belt = p.sheet(e + "express-transport-belt/express-transport-belt.png", 0, 0);
        drillShadowN = p.sheet(d + "-N-shadow.png", 0, 0);
        drillShadowS = p.sheet(d + "-S-shadow.png", 0, 0);
        drillN = p.sheet(d + "-N.png", 0, 0);
        drillS = p.sheet(d + "-S.png", 0, 0);
        drillAnim = p.sheet(d + ".png", 0, 0);
        drillSFront = p.sheet(d + "-S-front.png", 0, 0);
        furnace = p.sheet(e + "stone-furnace/stone-furnace.png", 0, 0);
        furnaceShadow = p.sheet(e + "stone-furnace/stone-furnace-shadow.png", 0, 0);
        fire = p.sheet(e + "stone-furnace/stone-furnace-fire.png", 0, 0);
        asmBase = p.sheet(e + "assembling-machine-1/assembling-machine-1-base.png", 0, 0);
        asmAnim = p.sheet(e + "assembling-machine-1/assembling-machine-1-anim.png", 0, 0);
        lab = p.sheet(e + "lab/lab.png", 0, 0);
        labShadow = p.sheet(e + "lab/lab-shadow.png", 0, 0);
        pole = p.sheet(e + "medium-electric-pole/medium-electric-pole.png", 0, 0);
        wire = p.solid();
        roboport = p.sheet(e + "roboport/roboport-base.png", 0, 0);
        roboportShadow = p.sheet(e + "roboport/roboport-shadow.png", 0, 0);
        doorUp = p.sheet(e + "roboport/roboport-door-up.png", 0, 0);
        doorDown = p.sheet(e + "roboport/roboport-door-down.png", 0, 0);
        robot = p.sheet(e + "construction-robot/construction-robot.png", 0, 0);
        robotShadow = p.sheet(e + "construction-robot/construction-robot-shadow.png", 0, 0);
        platform = p.sheet(e + "fast-inserter/fast-inserter-platform.png", 0, 0);
        armBase = p.sheet(e + "fast-inserter/fast-inserter-hand-base.png", 0, 0);
        handOpen = p.sheet(e + "fast-inserter/fast-inserter-hand-open.png", 0, 0);
        handClosed = p.sheet(e + "fast-inserter/fast-inserter-hand-closed.png", 0, 0);
        smoke = p.sheet(e + "smoke-fast/smoke-fast.png", 0, 0);
        String[] ic = {"coal", "iron-ore", "iron-plate", "iron-gear-wheel", "automation-science-pack", "copper-plate", "fish", "wood", "stone"};
        for (int i = 0; i < ic.length; i++) icons[i] = p.sheet("icons/" + ic[i] + ".png", 0, 0);
        for (int i = 0; i < rock.length; i++) rock[i] = p.sheet("decorative/big-rock/big-rock-0" + (i * 2 + 1) + ".png", 0, 0);
        for (Kind k : kinds) {
            String t = e + "tree/" + k.name + "/tree-" + k.name + "-a-";
            k.trunk = p.sheet(t + "trunk.png", 0, 0);
            k.leaves = p.sheet(t + "leaves.png", 0, 0);
            k.shadow = p.sheet(t + "shadow.png", 0, 0);
            k.stump = p.sheet(t + "stump.png", 0, 0);
        }
        fight.load(p, sheets);
        behind = new BenchCrew.Look(p);
        front = new BenchCrew.Look(behind, sheets);
        order.clear();
        order.addAll(Arrays.asList(ground, coalTiles, ore));
        for (Kind k : kinds) order.addAll(Arrays.asList(k.shadow, k.stump));
        fight.ground(order);
        order.addAll(Arrays.asList(rock));
        order.addAll(Arrays.asList(roboportShadow, drillShadowN, drillShadowS, furnaceShadow, labShadow, asmBase, roboport, doorUp,
                doorDown, belt));
        order.addAll(Arrays.asList(icons).subList(0, KINDS));
        behind.shadows(order);
        order.addAll(Arrays.asList(drillN, drillS, drillAnim, drillSFront, furnace, fire, asmAnim, lab, platform, armBase, handOpen,
                handClosed));
        fight.bodies(order);
        behind.bodies(order);
        for (Kind k : kinds) order.addAll(Arrays.asList(k.trunk, k.leaves));
        front.bodies(order);
        order.addAll(Arrays.asList(pole, wire, smoke));
        fight.fire(order);
        order.addAll(Arrays.asList(robotShadow, robot));
        for (int i = 0; i < icons.length; i++) over[i] = icons[i].twin(sheets);
        order.addAll(Arrays.asList(over));
    }

    private final Sheet[] over = new Sheet[9];  // the icons over the engineers' heads

    /** The screen's size (pixels): the view and everything laid out anew, at the start of its time. */
    void resize(int width, int height) {
        w = width;
        h = height;
        if (WORLD_H * w / h >= WORLD_W) {
            tilesH = WORLD_H;
            tilesW = tilesH * w / h;
        } else {
            tilesW = WORLD_W;
            tilesH = tilesW * h / w;
        }
        ox = (tilesW - WORLD_W) / 2;
        oy = (tilesH - WORLD_H) / 2;
        layout();
    }

    boolean seen(float x, float y) {
        return x > -ox + 0.5f && x < tilesW - ox - 0.5f && y > -oy + 1.5f && y < tilesH - oy - 0.3f;
    }

    /** The ground's picture (w x h, ARGB); its texture goes into groundSheet(). */
    int[] paint() {
        int fw = (int) Math.ceil(tilesW * 2) + 2, fh = (int) Math.ceil(tilesH * 2) + 2;
        float[] far = new float[fw * fh];
        for (int j = 0; j < fh; j++)
            for (int i = 0; i < fw; i++) far[j * fw + i] = far(i / 2f - ox, j / 2f - oy);
        return BenchGround.paint(pics, w, h, tilesW, ox, oy, far, fw, bits(new Random(31)));
    }

    Sheet groundSheet() {
        return ground;
    }

    private final List<float[]> built = new ArrayList<>();  // what the factory covers: {x0, y0, x1, y1}

    /** The distance (tiles) from a point to the nearest piece of the factory. */
    private float far(float x, float y) {
        float best = 100;
        for (float[] r : built) {
            float dx = Math.max(0, Math.max(r[0] - x, x - r[2])), dy = Math.max(0, Math.max(r[1] - y, y - r[3]));
            best = Math.min(best, dx * dx + dy * dy);
        }
        return (float) Math.sqrt(best);
    }

    /** Small things painted onto the ground: tufts and bushes on the grass, reeds at the pond, dry plants on the earth. */
    private List<BenchGround.Bit> bits(Random r) {
        List<BenchGround.Bit> out = new ArrayList<>();
        for (int i = 0; i < tilesW * tilesH * 0.75f; i++) {
            float x = r.nextFloat() * tilesW - ox, y = r.nextFloat() * tilesH - oy, d = far(x, y), lake = BenchGround.pond(x, y);
            float lush = BenchGround.fbm(x * 0.22f + 90, y * 0.22f + 14), p = r.nextFloat();
            if (lake > -0.03f) continue;
            String n = String.format(java.util.Locale.ROOT, "%02d.png", r.nextInt(12));
            String four = "0" + r.nextInt(4) + ".png";
            if (lake > -0.42f) {
                if (p < 0.40f) out.add(new BenchGround.Bit("decorative/green-pita/green-pita-" + four, x, y, 0.55f + 0.3f * r.nextFloat(), 1));
                else if (p < 0.75f) out.add(new BenchGround.Bit("decorative/green-hairy-grass/green-hairy-grass-" + n, x, y, 0.9f, 0.9f));
            } else if (d < 0.9f) {
                if (p < 0.05f) out.add(new BenchGround.Bit("decorative/brown-fluff/brown-fluff-" + n, x, y, 0.6f, 0.9f));
                else if (p < 0.16f) out.add(new BenchGround.Bit("decorative/small-rock/small-rock-0" + (1 + r.nextInt(8)) + ".png", x, y, 0.6f, 1));
            } else if (p < (lush - 0.30f) * 1.5f) {
                float k = r.nextFloat();
                if (k < 0.14f) out.add(new BenchGround.Bit("decorative/green-carpet-grass/green-carpet-grass-" + n, x, y, 0.9f, 0.75f));
                else if (k < 0.62f) out.add(new BenchGround.Bit("decorative/green-hairy-grass/green-hairy-grass-" + n, x, y, 0.75f + 0.35f * r.nextFloat(), 0.9f));
                else if (k < 0.90f) out.add(new BenchGround.Bit("decorative/green-small-grass/green-small-grass-" + n, x, y, 0.8f, 0.9f));
                else if (k < 0.95f) out.add(new BenchGround.Bit("decorative/green-croton/green-croton-" + four, x, y, 0.8f, 1));
                else out.add(new BenchGround.Bit("decorative/green-asterisk/green-asterisk-" + four, x, y, 0.6f, 1));
            } else if (p > 0.965f) {
                out.add(new BenchGround.Bit("decorative/small-rock/small-rock-0" + (1 + r.nextInt(8)) + ".png", x, y, 0.8f, 1));
            } else if (p > 0.95f) {
                out.add(new BenchGround.Bit("decorative/brown-hairy-grass/brown-hairy-grass-" + n, x, y, 0.8f, 0.9f));
            }
        }
        out.sort((a, b) -> Float.compare(a.y, b.y));
        return out;
    }

    /** Trees in groups where the noise is high, and rocks: clear of the factory, the pond and each other. */
    private void woods(Random r) {
        List<float[]> spots = new ArrayList<>();
        for (int i = 0; i < 4000 && spots.size() < 46; i++) {
            float x = r.nextFloat() * (tilesW + 2) - ox - 1, y = r.nextFloat() * (tilesH + 4) - oy;
            boolean isRock = spots.size() % 5 == 4;
            if (BenchGround.pond(x, y) > -0.45f) continue;
            if (!isRock && BenchGround.fbm(x * 0.24f + 33, y * 0.24f + 71) < 0.50f - i * 0.00004f) continue;
            if (far(x, y) < (isRock ? 1.7f : 1.3f)) continue;
            // a crown is about 4 tiles high over the trunk: not over the machines
            if (!isRock && (far(x, y - 2) < 1.2f || far(x, y - 3.6f) < 0.9f)) continue;
            boolean near = false;
            for (float[] o : spots) near |= Math.hypot(o[0] - x, (o[1] - y) * 1.3) < (isRock || o[2] == 1 ? 2.6 : 1.7);
            if (near) continue;
            spots.add(new float[] {x, y, isRock ? 1 : 0});
        }
        for (float[] o : spots) {
            float x = o[0], y = o[1];
            if (o[2] == 1) {
                rocks.add(new float[] {x, y, r.nextInt(rock.length), -1, 0});
                crew.block(x - 1, y - 0.8f, x + 1, y + 0.8f, true);
                continue;
            }
            // one kind rules a group, others among it
            int k = r.nextFloat() < 0.7f ? (int) (BenchGround.fbm(x * 0.1f + 5, y * 0.1f + 50) * 11) % kinds.length : r.nextInt(kinds.length);
            trees.add(new float[] {x, y, 0.80f + 0.30f * r.nextFloat(), 0.4f + 0.8f * r.nextFloat(), k,
                    kinds[k].colours[r.nextInt(kinds[k].colours.length)], -1, 0, 1});
            crew.block(x - 0.5f, y - 0.5f, x + 0.5f, y + 0.5f, true);
        }
        trees.sort((a, b) -> Float.compare(a[1], b[1]));
        rocks.sort((a, b) -> Float.compare(a[1], b[1]));
    }

    /** What the factory covers, for the ground, the woods and the engineers' ways. */
    private void footprints() {
        built.clear();
        crew = new BenchCrew(this);
        for (Machine m : machines) cover(m.x, m.y, m.size() / 2f, true);
        for (Inserter i : inserters) cover(i.x, i.y, 0.5f, true);
        for (float[] p : poles) cover(p[0], p[1], 0.5f, true);
        for (float[] p : ports) cover(p[0], p[1], 2, true);
        for (Belt b : belts)
            for (int i = 0; i < b.n; i++) cover(b.cx[i], b.cy[i], 0.5f, false);
        for (float[] o : oreTiles) built.add(new float[] {o[0] - 0.2f, o[1] - 0.2f, o[0] + 0.2f, o[1] + 0.2f});
        for (float y = -oy + 0.5f; y < WORLD_H; y++)
            for (float x = 16.5f; x < 52; x++)
                if (BenchGround.pond((float) Math.floor(x) + 0.5f, (float) Math.floor(y) + 0.5f) > -0.12f)
                    crew.block((float) Math.floor(x), (float) Math.floor(y), (float) Math.floor(x) + 1, (float) Math.floor(y) + 1, true);
    }

    private void cover(float x, float y, float half, boolean solid) {
        built.add(new float[] {x - half, y - half, x + half, y + half});
        if (solid) crew.block(x - half, y - half, x + half, y + half, true);
    }

    // ---- the factory: coal (top left) and iron ore (bottom left) mined by electric drills, both belts side-load
    // into one (coal on one lane, ore on the other) along a row of stone furnaces; plates down a belt past gear
    // assemblers; gears and plates into a science pack assembler; packs to two labs. Built in that order.

    private void layout() {
        Random rnd = new Random(7);
        belts.clear();
        machines.clear();
        inserters.clear();
        oreTiles.clear();
        trees.clear();
        rocks.clear();
        poles.clear();
        puffs.clear();
        ports.clear();
        robots.clear();
        targets = null;
        allHome = false;
        simT = 0;
        for (int f = 0; f < 2; f++)  // the coal field and the iron field
            for (int y = 0; y < 10; y++)
                for (int x = 0; x < 16; x++) {
                    double d = Math.hypot((x + 0.5 - 8) / 8.2, (y + 0.5 - 5) / 5.2) + 0.12 * rnd.nextGaussian();
                    if (d < 1) oreTiles.add(new float[] {x + 0.5f, y + 0.5f + (f == 0 ? 0 : 16), Math.min(7, (int) ((1 - d) * 11)), rnd.nextInt(8), f});
                }
        // belts: coal east then down, ore east then up, both into the main belt's first tile from its sides
        Belt coal = new Belt(1.5f, 4.5f, 3.2, E, 17, S, 7), iron = new Belt(1.5f, 20.5f, 3.4, E, 17, N, 7),
                main = new Belt(17.5f, 12.5f, 4.3, E, 26), plates = new Belt(18.5f, 7.5f, 6.3, E, 28, S, 13),
                gears = new Belt(51.5f, 20.5f, 7.4, N, 20, E, 6), copper = new Belt(WORLD_W + 8.5f, 1.5f, 7.0, W, 18),  // from beyond the right edge
                feed = new Belt(58.5f, 1.5f, 7.6, S, 14), left = new Belt(52.5f, 4.5f, 8.3, S, 14, E, 5),
                right = new Belt(64.5f, 4.5f, 8.4, S, 14, W, 5), packs = new Belt(58.5f, 17.5f, 8.6, S, 10);
        link(coal, main);
        link(iron, main);
        link(gears, feed);   // gears on one lane of the feed belt
        link(copper, feed);  // copper on the other
        link(left, packs);   // the packs of both sides joined into one line
        link(right, packs);
        copperBelt = copper;  // copper plates come from beyond the edge
        for (int j = 0; j < copper.n; j++)
            if (copper.cx[j] > WORLD_W - 0.5f) copper.placed[j] = 0;  // its part out of sight is there from the start
        belts.add(coal);
        belts.add(iron);
        belts.add(main);
        belts.add(plates);
        belts.add(gears);
        belts.add(copper);
        belts.add(feed);
        belts.add(left);
        belts.add(right);
        belts.add(packs);
        for (int r = 0; r < 4; r++)  // electric drills: two rows on each field facing its belt
            for (int i = 0; i < 4; i++) {
                boolean top = r % 2 == 0;
                float y = (r < 2 ? 0 : 16) + (top ? 2.5f : 6.5f), x = 3.5f + 3 * i + (i >= 2 ? 1 : 0);  // a gap for a pole
                Machine d = new Machine(DRILL, x, y, 2.2 + 0.15 * (i + 4 * r));
                d.dir = top ? S : N;
                d.ore = r < 2 ? COAL : ORE;
                d.belt = r < 2 ? coal : iron;
                d.beltP = d.belt.p(x, y + (top ? 2 : -2));
                d.beltLane = d.belt.laneOf(d.beltP, x, y);
                d.timer = 0.6f * rnd.nextFloat();
                d.period = 0.45f + 0.3f * rnd.nextFloat();
                machines.add(d);
            }
        for (int i = 0; i < 12; i++) {  // the furnace row along the main belt
            float x = 19 + 2 * i;
            double at = 4.8 + 0.12 * i;
            Machine f = new Machine(FURNACE, x, 10, at);
            machines.add(f);
            Inserter a = new Inserter(x - 0.5f, 11.5f, 0, -1, at + 0.3), b = new Inserter(x - 0.5f, 8.5f, 0, -1, at + 0.4);
            a.fromBelt = main;
            a.fromP = main.p(x - 0.5f, 12.5f);
            a.to = f;
            b.from = f;
            b.toBelt = plates;
            b.toP = plates.p(x - 0.5f, 7.5f);
            b.toLane = plates.laneOf(b.toP, x - 0.5f, 6.5f);  // the far lane
            inserters.add(a);
            inserters.add(b);
        }
        for (int i = 0; i < 3; i++) {  // gear assemblers beside the plate belt going down
            float y = 11.5f + 4 * i;
            double at = 7.0 + 0.25 * i;
            Machine m = new Machine(GEARS, 48.5f, y, at);
            machines.add(m);
            Inserter a = new Inserter(46.5f, y, 1, 0, at + 0.2), b = new Inserter(50.5f, y, 1, 0, at + 0.3);
            a.fromBelt = plates;
            a.fromP = plates.p(45.5f, y);
            a.to = m;
            b.from = m;
            b.toBelt = gears;
            b.toP = gears.p(51.5f, y);
            b.toLane = gears.laneOf(b.toP, 52.5f, y);
            inserters.add(a);
            inserters.add(b);
        }
        for (int side = 0; side < 2; side++)  // red pack assemblers: 3 each side of the feed, packs out to the sides
            for (int i = 0; i < 3; i++) {
                float x = side == 0 ? 55.5f : 61.5f, y = 5.5f + 4 * i, u = side == 0 ? -1 : 1;
                double at = 7.8 + 0.2 * i + 0.1 * side;
                Machine pk = new Machine(PACKS, x, y, at);
                machines.add(pk);
                Inserter in = new Inserter(58.5f + u, y, u, 0, at + 0.2), out = new Inserter(x + 2 * u, y, u, 0, at + 0.3);
                in.fromBelt = feed;
                in.fromP = feed.p(58.5f, y);
                in.to = pk;
                Belt side_ = side == 0 ? left : right;
                out.from = pk;
                out.toBelt = side_;
                out.toP = side_.p(x + 3 * u, y);
                out.toLane = side_.laneOf(out.toP, x + 4 * u, y);
                inserters.add(in);
                inserters.add(out);
            }
        for (int i = 0; i < 4; i++) {  // labs both sides of the pack line
            float y = i < 2 ? 22.5f : 26.5f, u = i % 2 == 0 ? -1 : 1;
            Machine l = new Machine(LAB, 58.5f + 3 * u, y, 8.9 + 0.15 * i);
            machines.add(l);
            Inserter a = new Inserter(58.5f + u, y, u, 0, 9.1 + 0.15 * i);
            a.fromBelt = packs;
            a.fromP = packs.p(58.5f, y);
            a.to = l;
            inserters.add(a);
        }
        for (int i = 0; i < 4; i++) {
            ports.add(new float[] {24 + 6 * i, 20, 0, 0, -1});  // {x, y, -, door 0 shut ... 1 open, placed at}
            // {x, y, target x, y, port, mode (0 in the port 1 placing 2 home 3 over the factory 4 taking down
            // 5 not here yet), job, comes / may leave at, has flown over the factory}: the swarm comes in from the left
            for (int k = 0; k < 60; k++) {
                float x = -ox - 1.5f - 6 * fly.nextFloat(), y = fly.nextFloat() * WORLD_H;
                robots.add(new float[] {x, y, x, y, i, 5, -1, (float) BUILD_GO + 0.012f * (k * 4 + i), 0});
            }
        }
        // medium poles (supply 7 x 7 tiles, wires up to 9): every drill, inserter, assembler and lab in reach;
        // {x, y, the pole it is wired to (-1: none)}
        float[][] pl = {{1.5f, 2.5f, -1}, {8.5f, 2.5f, 0}, {15.5f, 2.5f, 1}, {21.5f, 8.5f, 2}, {29.5f, 8.5f, 3},
                {37.5f, 8.5f, 4}, {19.5f, 15.5f, 3}, {15.5f, 18.5f, 6}, {8.5f, 18.5f, 7}, {1.5f, 18.5f, 8},
                {43.5f, 9.5f, 5}, {46.5f, 13.5f, 10}, {46.5f, 17.5f, 11}, {53.5f, 15.5f, 11}, {53.5f, 7.5f, 13},
                {57.5f, 3.5f, 14}, {57.5f, 11.5f, 15}, {63.5f, 7.5f, 16}, {63.5f, 15.5f, 17}, {57.5f, 19.5f, 13},
                {57.5f, 24.5f, 19}, {27.5f, 18.5f, 6}, {33.5f, 18.5f, 21}, {39.5f, 18.5f, 22}};
        for (int i = 0; i < pl.length; i++) poles.add(new float[] {pl[i][0], pl[i][1], 9.0f + 0.04f * i, pl[i][2], -1, -1});  // + taken down, placed
        footprints();
        woods(new Random(19));
        crew.start(-ox);
        fight.reset();
        // what the robots place, in the order of the chain (the plan's times): {kind, index, tile, x, y, at}
        jobs.clear();
        nextJob = 0;
        for (int i = 0; i < machines.size(); i++) jobs.add(new float[] {0, i, 0, machines.get(i).x, machines.get(i).y, (float) machines.get(i).at});
        for (int i = 0; i < inserters.size(); i++) jobs.add(new float[] {1, i, 0, inserters.get(i).x, inserters.get(i).y, (float) inserters.get(i).at});
        for (int i = 0; i < belts.size(); i++)
            for (int j = 0; j < belts.get(i).n; j++)
                if (belts.get(i).placed[j] < 0)
                    jobs.add(new float[] {2, i, j, belts.get(i).cx[j], belts.get(i).cy[j], (float) belts.get(i).at + 0.05f * j});
        for (int i = 0; i < poles.size(); i++) jobs.add(new float[] {3, i, 0, poles.get(i)[0], poles.get(i)[1], poles.get(i)[2]});
        for (int i = 0; i < ports.size(); i++) jobs.add(new float[] {4, i, 0, ports.get(i)[0], ports.get(i)[1], 100 + i});  // last: their ports
        jobs.sort((x, y) -> Float.compare(x[5], y[5]));
    }

    /** a's end side-loads into the tile of b it points at, onto the lane on a's side. */
    private void link(Belt a, Belt b) {
        int last = a.n - 1;
        float x = a.cx[last] + DX[a.out[last]], y = a.cy[last] + DY[a.out[last]];
        a.next = b;
        a.nextP = b.p(x, y);
        a.nextLane = b.laneOf(a.nextP, a.cx[last], a.cy[last]);
    }

    /** 0 ... 1 over 0.3 s from when a robot placed it (-1: not yet). */
    private float placedA(float placed) {
        return placed < 0 ? 0 : (float) Math.min(1, (simT - placed) / 0.3);
    }

    /** Where one of the robots in the air is (x, tiles), any of them; -1: none flies. */
    float flying(Random rnd) {
        int first = rnd.nextInt(Math.max(1, robots.size()));
        for (int i = 0; i < robots.size(); i++) {
            float[] r = robots.get((first + i) % robots.size());
            if (r[5] != 0 && r[5] != 5) return Math.max(0, r[0]);
        }
        return -1;
    }

    /** All of the factory is placed or on its way. */
    boolean ready() {
        return nextJob >= jobs.size();
    }

    /** What works now: {drills, furnaces, assemblers, labs, robots in the air}, for the sound. */
    int[] working() {
        int[] n = new int[5];
        for (Machine m : machines)
            if (m.working && m.placed >= 0 && m.gone < 0) n[m.kind == DRILL ? 0 : m.kind == FURNACE ? 1 : m.kind == LAB ? 3 : 2]++;
        for (float[] r : robots)
            if (r[5] != 0 && r[5] != 5) n[4]++;
        return n;
    }

    // ---- the simulation, in steps of a tick (1/60 s): express belts (7.5 tiles/s), fast inserters

    void step(float dt) {
        simT += dt;
        boolean decon = simT >= DECON_AT;
        if (decon && targets == null) targets();
        boolean home = decon && !robots.isEmpty();
        boolean[] want = new boolean[ports.size()];  // a port whose door must open: a robot leaves or comes in
        for (int k = 0; k < robots.size(); k++) {
            float[] r = robots.get(k);
            int port = (int) r[4];
            float[] pt = ports.get(port);
            if (r[5] == 5) {  // not here yet: in from the left at its time
                if (simT < r[7]) continue;
                if (nextJob < jobs.size()) job(r);
                else homeward(r);
            }
            if (r[5] == 0) {  // in its port: out to place the next piece, or out over the factory before the test
                boolean place = simT < ROAM_AT && nextJob < jobs.size() && simT >= r[7];
                boolean roam = simT >= ROAM_AT + 0.02 * k && simT < DECON_AT && r[8] == 0;
                if (!place && !roam) continue;
                home = false;
                want[port] = true;
                if (pt[3] < 0.9f) continue;  // waits for the door
                r[0] = pt[0];
                r[1] = pt[1] - 0.5f;
                if (place) job(r);
                else {
                    r[5] = 3;
                    tell(SENT, r[0]);
                    r[8] = 1;
                    r[2] = r[0];
                    r[3] = r[1];
                }
            }
            home = false;
            if (r[5] == 3 && decon && simT >= DECON_AT + 0.004 * k) next(r);
            float dx = r[2] - r[0], dy = r[3] - r[1], d = (float) Math.hypot(dx, dy), v = 8.1f * dt;  // with much worker robot speed research
            if (r[5] == 2 && d < 1.5f && pt[4] >= 0) want[port] = true;
            if (d > v) {
                r[0] += dx / d * v;
                r[1] += dy / d * v;
                continue;
            }
            r[0] = r[2];
            r[1] = r[3];
            if (r[5] == 1) {  // a piece placed
                place(jobs.get((int) r[6]));
                if (simT < ROAM_AT && nextJob < jobs.size()) job(r);
                else homeward(r);
            } else if (r[5] == 3) {  // over the factory: on to another machine
                Machine m = machines.get(fly.nextInt(machines.size()));
                r[2] = m.x + fly.nextFloat() - 0.5f;
                r[3] = m.y + fly.nextFloat() - 0.5f;
            } else if (r[5] == 4) {
                takeDown(targets.get((int) r[6]));
                next(r);
            } else if (pt[4] < 0) {
                // its port not placed yet: it waits there
            } else if (pt[3] >= 0.9f) {
                r[5] = 0;  // in through the open door
                r[7] = Float.MAX_VALUE;
            } else {
                want[port] = true;
            }
        }
        for (int i = 0; i < ports.size(); i++) {  // the doors: open while robots pass, shut again
            float[] pt = ports.get(i);
            if (want[i] && pt[3] == 0) tell(DOOR, pt[0]);
            pt[3] = Math.max(0, Math.min(1, pt[3] + (want[i] ? dt : -dt) / 0.4f));
        }
        allHome = home;
        crew.step(dt);
        fight.step(dt, crew.men);
        if (copperBelt != null && copperBelt.done() && (copperTimer += dt) >= 0.4f) {  // from beyond the edge
            int lane = (int) (simT * 2.5) % 2;
            if (copperBelt.free(0.3f, lane)) copperBelt.add(0.3f, COPPER, lane);
            copperTimer = 0;
        }
        for (int k = belts.size() - 1; k >= 0; k--) {  // downstream first: room frees before items arrive
            Belt b = belts.get(k);
            if (!b.done() || b.items.isEmpty()) continue;
            float[] limit = {b.n, b.n};
            for (int i = 0; i < b.items.size(); i++) {
                float[] it = b.items.get(i);
                int lane = (int) it[2];
                float to = Math.min(it[0] + 7.5f * dt, limit[lane]);
                if (to >= b.n - 0.001f && b.next != null && b.next.done() && b.next.free(b.nextP, b.nextLane)) {
                    b.items.remove(i);
                    b.next.add(b.nextP, (int) it[1], b.nextLane);
                    i--;
                    continue;
                }
                it[0] = Math.max(it[0], to);
                limit[lane] = it[0] - GAP;
            }
        }
        for (Machine m : machines) {
            if (m.placed < 0 || m.gone >= 0) continue;
            m.working = false;
            switch (m.kind) {
                case DRILL:
                    if (!m.belt.done()) break;
                    if (m.timer < m.period) {  // each drill its own pace around 0.6 s, not all at once
                        m.timer += dt;
                        m.working = true;
                    } else if (m.belt.free(m.beltP, m.beltLane)) {
                        m.belt.add(m.beltP, m.ore, m.beltLane);
                        m.timer = 0;
                        m.period = 0.45f + 0.3f * jitter.nextFloat();
                    }
                    break;
                case FURNACE:
                    if (m.in[ORE] > 0 && m.out < 4 && (m.fuel > 0 || m.in[COAL] > 0)) {
                        if (m.fuel <= 0) {
                            m.in[COAL]--;
                            m.fuel = 4;  // plates a coal smelts
                        }
                        m.working = true;
                        if ((int) ((m.frame + dt) * 3.5f) != (int) (m.frame * 3.5f))
                            puffs.add(new float[] {m.x - 0.05f, m.y - 1.0f, (float) simT, 0.8f + 0.5f * jitter.nextFloat()});
                        if ((m.timer += dt) >= 1.6f) {
                            m.in[ORE]--;
                            m.fuel--;
                            m.out++;
                            m.timer = 0;
                        }
                    }
                    break;
                case GEARS:
                    if (m.in[PLATE] >= 2 && m.out < 4) {
                        m.working = true;
                        if ((m.timer += dt) >= 1.0f) {
                            m.in[PLATE] -= 2;
                            m.out++;
                            m.timer = 0;
                        }
                    }
                    break;
                case PACKS:
                    if (m.in[GEAR] > 0 && m.in[COPPER] > 0 && m.out < 4) {  // a red pack: a gear, a copper plate
                        m.working = true;
                        if ((m.timer += dt) >= 1.5f) {
                            m.in[GEAR]--;
                            m.in[COPPER]--;
                            m.out++;
                            m.timer = 0;
                        }
                    }
                    break;
                default:  // a lab
                    if (m.in[SCIENCE] > 0) {
                        m.working = true;
                        if ((m.timer += dt) >= 2.5f) {
                            m.in[SCIENCE]--;
                            m.timer = 0;
                        }
                    }
            }
            if (m.working) m.frame += dt;
        }
        for (Inserter s : inserters) {
            if (s.placed < 0 || s.gone >= 0 || (s.from != null && s.from.placed < 0) || (s.to != null && s.to.placed < 0)) continue;
            if (s.state == 0) {
                if (s.toBelt != null && !s.toBelt.done()) continue;
                if (s.fromBelt != null && !s.fromBelt.done()) continue;
                if (s.fromBelt != null) {
                    for (int i = 0; i < s.fromBelt.items.size(); i++) {
                        float[] it = s.fromBelt.items.get(i);
                        if (Math.abs(it[0] - s.fromP) < 0.4f && (s.to == null || s.to.accepts((int) it[1]))) {
                            s.carry = (int) it[1];
                            s.fromBelt.items.remove(i);
                            break;
                        }
                    }
                } else if (s.from != null && s.from.out > 0) {
                    s.from.out--;
                    s.carry = s.from.product();
                }
                if (s.carry >= 0) {
                    s.state = 1;
                    s.phase = 0;
                }
            } else if (s.state == 1) {
                s.phase = Math.min(1, s.phase + dt / 0.3f);
                if (s.phase >= 1) {
                    if (s.to != null && s.to.accepts(s.carry)) {
                        s.to.in[s.carry]++;
                        s.carry = -1;
                    } else if (s.toBelt != null && s.toBelt.free(s.toP, s.toLane)) {
                        s.toBelt.add(s.toP, s.carry, s.toLane);
                        s.carry = -1;
                    }
                    if (s.carry < 0) {
                        s.state = 2;
                        s.phase = 0;
                    }
                }
            } else {
                s.phase = Math.min(1, s.phase + dt / 0.3f);
                if (s.phase >= 1) s.state = 0;
            }
        }
    }

    /** Everything a robot may take down, once the taking down starts. */
    private void targets() {
        targets = new ArrayList<>();
        for (int i = 0; i < machines.size(); i++) targets.add(new float[] {0, i, 0, machines.get(i).x, machines.get(i).y, 0});
        for (int i = 0; i < inserters.size(); i++) targets.add(new float[] {1, i, 0, inserters.get(i).x, inserters.get(i).y, 0});
        for (int i = 0; i < belts.size(); i++)
            for (int j = 0; j < belts.get(i).n; j++)
                if (belts.get(i).cx[j] < WORLD_W - 0.5f) targets.add(new float[] {2, i, j, belts.get(i).cx[j], belts.get(i).cy[j], 0});
        for (int i = 0; i < poles.size(); i++) targets.add(new float[] {3, i, 0, poles.get(i)[0], poles.get(i)[1], 0});
    }

    /** The robot's next job: the nearest thing nobody takes yet, or home to its port when none is left. */
    private void next(float[] r) {
        int best = -1;
        float bd = Float.MAX_VALUE;
        for (int i = 0; i < targets.size(); i++) {
            float[] g = targets.get(i);
            if (g[5] != 0 || lost(g)) continue;
            float d = (g[3] - r[0]) * (g[3] - r[0]) + (g[4] - r[1]) * (g[4] - r[1]);
            if (d < bd) {
                bd = d;
                best = i;
            }
        }
        if (best >= 0) {
            float[] g = targets.get(best);
            g[5] = 1;
            tell(SENT, r[0]);
            r[5] = 4;
            r[6] = best;
            r[2] = g[3];
            r[3] = g[4];
        } else homeward(r);
    }

    private void homeward(float[] r) {
        float[] port = ports.get((int) r[4]);
        r[5] = 2;
        r[2] = port[0];
        r[3] = port[1] - 0.5f;
    }

    /** The next piece to place, in the chain's order. */
    private void job(float[] r) {
        float[] j = jobs.get(nextJob);
        tell(SENT, r[0]);
        r[5] = 1;
        r[6] = nextJob++;
        r[2] = j[3];
        r[3] = j[4];
    }

    private void place(float[] j) {
        float now = (float) simT;
        tell(PLACED, j[3]);
        switch ((int) j[0]) {
            case 0: machines.get((int) j[1]).placed = now; break;
            case 1: inserters.get((int) j[1]).placed = now; break;
            case 2: belts.get((int) j[1]).placed[(int) j[2]] = now; break;
            case 3: poles.get((int) j[1])[5] = now; break;
            default: ports.get((int) j[1])[4] = now;
        }
    }

    /** The machine, inserter or pole standing at (x, y), as a target of the taking down: {kind, index}; null: none. */
    private int[] what(float x, float y) {
        for (int i = 0; i < machines.size(); i++) {
            Machine m = machines.get(i);
            if (m.placed >= 0 && m.gone < 0 && Math.abs(m.x - x) < m.size() / 2f && Math.abs(m.y - y) < m.size() / 2f) return new int[] {0, i};
        }
        for (int i = 0; i < inserters.size(); i++) {
            Inserter n = inserters.get(i);
            if (n.placed >= 0 && n.gone < 0 && Math.abs(n.x - x) < 0.5f && Math.abs(n.y - y) < 0.5f) return new int[] {1, i};
        }
        return null;
    }

    boolean stands(float x, float y) {
        return what(x, y) != null;
    }

    /** What stands at (x, y) is bitten to pieces; true: it was a machine. */
    boolean bitten(float x, float y) {
        int[] w = what(x, y);
        if (w == null) return false;
        if (w[0] == 0) machines.get(w[1]).gone = (float) simT;
        else inserters.get(w[1]).gone = (float) simT;
        return w[0] == 0;
    }

    /** Something a biter has destroyed is not there to be taken down. */
    private boolean lost(float[] g) {
        return g[0] == 0 ? machines.get((int) g[1]).gone >= 0 : g[0] == 1 && inserters.get((int) g[1]).gone >= 0;
    }

    private void takeDown(float[] g) {
        if (lost(g)) return;
        float now = (float) simT;
        tell(TAKEN, g[3]);
        switch ((int) g[0]) {
            case 0: machines.get((int) g[1]).gone = now; break;
            case 1: inserters.get((int) g[1]).gone = now; break;
            case 2: {
                Belt b = belts.get((int) g[1]);
                b.gone[(int) g[2]] = now;
                b.items.clear();  // what was on it is picked up
                break;
            }
            default: poles.get((int) g[1])[4] = now;
        }
    }

    /** Alpha left of a thing taken down at `gone` (it fades out over 0.3 s). */
    private float kept(float gone) {
        return gone < 0 ? 1 : (float) Math.max(0, 1 - (simT - gone) / 0.3);
    }

    // ---- drawing; x right, y down, in tiles of the factory

    private float appear(double t, double at) {  // 0 ... 1 over 0.5 s from `at` of the plan (PACE times slower)
        return (float) Math.max(0, Math.min(1, (t - at * PACE) / 0.5));
    }

    /** A sprite: frame (fx, fy, fw, fh) of the sheet at the game's high resolution (64 px a tile), centred at
     * (cx, cy) moved by the game's shift (px, py: pixels of 32 a tile), scaled by grow; flag 1 shadow, 2 leaves. */
    void put(Sheet s, float fx, float fy, float fw, float fh, float cx, float cy, float px, float py,
                     float alpha, float grow, int flag) {
        putSized(s, fx, fy, fw, fh, cx + px / 32, cy + py / 32, fw / 64f * grow, fh / 64f * grow, 0, alpha, flag);
    }

    private void putSized(Sheet s, float fx, float fy, float fw, float fh, float cx, float cy, float sw, float sh,
                          float rot, float alpha, int flag) {
        if (alpha <= 0) return;
        cx += ox;
        cy += oy;
        s.batch.add(new float[] {cx - sw / 2, cy - sh / 2, sw, sh, fx / s.w, fy / s.h, (fx + fw) / s.w,
                (fy + fh) / s.h, rot, alpha, flag, 0});
    }

    /** A straight bright line about (x, y), turned clockwise from up. */
    void line(Sheet s, float x, float y, float wide, float len, float turn, float alpha, int colour) {
        int n = s.batch.size();
        putSized(s, 0, 0, 1, 1, x, y, wide, len, turn, alpha, 2);
        if (s.batch.size() > n) s.batch.get(n)[11] = colour;
    }

    /** put() of a grey sprite in a colour (0xRRGGBB): leaves, the engineers' clothes. */
    void tinted(Sheet s, float fx, float fy, float fw, float fh, float cx, float cy, float px, float py, float alpha, float grow, int colour) {
        int n = s.batch.size();
        put(s, fx, fy, fw, fh, cx, cy, px, py, alpha, grow, 2);
        if (s.batch.size() > n) s.batch.get(n)[11] = colour;
    }

    /** An icon over an engineer's head: a kind of item, 6 a fish, 7 wood, 8 stone. */
    void icon(int kind, float x, float y, float size, float alpha) {
        putSized(over[kind], 0, 0, 64, 64, x, y, size, size, 0, alpha, 0);
    }

    private void icon(int kind, float x, float y, float size) {
        putSized(icons[kind], 0, 0, 64, 64, x, y, size, size, 0, 1, 0);
    }

    /** The sprites of this moment into the sheets' batches; t: s since the start. */
    void scene(double t) {
        for (Sheet s : sheets) s.batch.clear();
        // the ground: the painted picture; at first in small pieces that come up in a ragged wave from the left
        float piece = t > 4.5 ? 1000 : 1;
        for (float y = 0; y < tilesH; y += piece)
            for (float x = 0; x < tilesW; x += piece) {
                float pw = Math.min(piece, tilesW - x), ph = Math.min(piece, tilesH - y);
                double at = 1.45 * x / tilesW + 0.5 * BenchGround.fbm(x * 0.35f, y * 0.35f);
                ground.batch.add(new float[] {x, y, pw, ph, x / tilesW, y / tilesH, (x + pw) / tilesW, (y + ph) / tilesH, 0,
                        appear(t, at), 0, 0});
            }
        for (float[] o : oreTiles)
            put(o[4] == 0 ? coalTiles : ore, o[3] * 128, o[2] * 128, 128, 128, o[0], o[1], 0, 0,
                    appear(t, 1.4 + 0.04 * (o[0] + o[1] % 16)), 1, 0);
        for (float[] r : rocks) {
            float a = appear(t, 1.2) * kept(r[3]);
            Sheet k = rock[(int) r[2]];
            put(k, 0, 0, k.w, k.h, r[0], r[1], 0, 0, a, 1, 0);
        }
        for (float[] tr : trees) {
            Kind k = kinds[(int) tr[4]];
            if (tr[6] >= 0) put(k.stump, 0, 0, k.g[12], k.g[13], tr[0], tr[1], k.g[14], k.g[15], 1, tr[2], 0);
            put(k.shadow, 0, 0, k.g[8], k.g[9], tr[0], tr[1], k.g[10] * tr[2], k.g[11] * tr[2],
                    appear(t, 0.6 + tr[3]) * (tr[6] < 0 ? 1 : (float) Math.max(0, 1 - (simT - tr[6]) / 0.5)), tr[2], 1);
        }
        for (float[] p : ports) {  // placed by the robots last, the door shut
            float a = placedA(p[4]), g = 1 + 0.25f * (1 - a);
            put(roboportShadow, 0, 0, 294, 201, p[0], p[1], 28.5f, 9.25f, a, g, 1);
            put(roboport, 0, 0, 228, 277, p[0], p[1], 2, -2.25f, a, g, 0);
            int df = Math.round(p[3] * 15);  // the game's door: 16 frames, shut to open
            put(doorUp, df * 97, 0, 97, 38, p[0], p[1], -0.25f, -39.5f, a, g, 0);
            put(doorDown, df * 97, 0, 97, 41, p[0], p[1], -0.25f, -19.75f, a, g, 0);
        }
        // shadows of the machines
        for (Machine m : machines) {
            float a = placedA(m.placed) * kept(m.gone), g = 1 + 0.25f * (1 - placedA(m.placed));
            if (m.kind == DRILL) {
                if (m.dir == N) put(drillShadowN, 0, 0, 212, 204, m.x, m.y, 6, -3, a, g, 1);
                else put(drillShadowS, 0, 0, 212, 204, m.x, m.y, 6, 2, a, g, 1);
            } else if (m.kind == FURNACE) put(furnaceShadow, 0, 0, 164, 74, m.x, m.y, 14.5f, 13, a, g, 1);
            else if (m.kind == LAB) put(labShadow, 0, 0, 242, 136, m.x, m.y, 13, 11, a, g, 1);
            else put(asmBase, 0, 0, 198, 184, m.x, m.y, 26, 14, a * 0.6f, g, 1);
        }
        // belts, tile by tile as they are laid, then their items
        int bf = (int) (simT * 240) % 32;  // the texture moves 2 px of 64 a frame: 7.5 tiles/s is 240 frames/s
        for (Belt b : belts)
            for (int i = 0; i < b.n; i++) {
                float a = placedA(b.placed[i]) * kept(b.gone[i]);
                put(belt, bf * 128, beltRow(b.in[i], b.out[i]) * 128, 128, 128, b.cx[i], b.cy[i], 0, 0, a, 1, 0);
            }
        for (Belt b : belts)
            for (float[] it : b.items) {
                if (b.gone[Math.max(0, Math.min(b.n - 1, (int) it[0]))] >= 0) continue;  // its tile taken down
                float[] p = b.at(it[0], (int) it[2]);
                icon((int) it[1], p[0], p[1], 0.4f);
            }
        // the machines
        for (Machine m : machines) {
            float a = placedA(m.placed) * kept(m.gone), g = 1 + 0.25f * (1 - placedA(m.placed));
            int f = frame(m);
            switch (m.kind) {
                case DRILL:
                    if (m.dir == N) put(drillN, 0, 0, 190, 208, m.x, m.y, 0, -4, a, g, 0);
                    else put(drillS, 0, 0, 184, 192, m.x, m.y, 0, -1, a, g, 0);
                    put(drillAnim, (f % 6) * 162, (f / 6 % 5) * 156, 162, 156, m.x, m.y, 1, -11, a, g, 0);
                    if (m.dir == S) put(drillSFront, 0, 0, 190, 104, m.x, m.y, 0, 27, a, g, 0);
                    break;
                case FURNACE:
                    put(furnace, 0, 0, 151, 146, m.x, m.y, -0.25f, 6, a, g, 0);
                    if (m.working) put(fire, (f % 8) * 41, (f / 8 % 6) * 100, 41, 100, m.x, m.y, -0.75f, 5.5f, a, 1, 0);
                    break;
                case GEARS:
                case PACKS:
                    put(asmBase, 0, 0, 198, 184, m.x, m.y, 0, 4, a, g, 0);
                    put(asmAnim, (f % 8) * 140, (f / 8 % 8) * 158, 140, 158, m.x, m.y, 0, -13.5f, a, g, 0);
                    break;
                default:
                    put(lab, (f % 11) * 194, (f / 11 % 3) * 174, 194, 174, m.x, m.y, 0, 1.5f, a, g, 0);
            }
        }
        // inserters: platform, arm, hand with what it carries
        for (Inserter s : inserters) {
            float a = placedA(s.placed) * kept(s.gone);
            if (a <= 0) continue;
            int dirFrame = s.uy > 0 ? 2 : s.ux > 0 ? 1 : s.ux < 0 ? 3 : 0;  // the platform faces the drop
            put(platform, dirFrame * 105, 0, 105, 79, s.x, s.y, 1.5f, 6.5f, a, 1, 0);
            double ang = s.angle();
            float hx = s.x + (float) Math.sin(ang) * 0.9f, hy = s.y - 0.15f - (float) Math.cos(ang) * 0.9f;
            putSized(armBase, 0, 0, 32, 136, (s.x + hx) / 2, (s.y - 0.15f + hy) / 2, 0.22f, 0.95f, (float) ang, a, 0);
            Sheet hand = s.carry >= 0 ? handClosed : handOpen;
            putSized(hand, 0, 0, 72, 164, hx, hy, 0.45f, 1.0f, (float) ang, a, 0);
            if (s.carry >= 0 && s.gone < 0) icon(s.carry, hx, hy, 0.32f);
        }
        for (float[] p : poles) put(pole, 0, 0, 84, 252, p[0], p[1], 3.5f, -44, placedA(p[5]) * kept(p[4]), 1, 0);
        for (float[] p : poles) {  // copper wires between the pole tops, sagging
            if (p[3] < 0) continue;
            float[] q = poles.get((int) p[3]);
            float a = Math.min(placedA(p[5]) * kept(p[4]), placedA(q[5]) * kept(q[4]));
            if (a <= 0) continue;
            float x0 = p[0] + 0.3f, y0 = p[1] - 2.45f, x1 = q[0] + 0.3f, y1 = q[1] - 2.45f;
            float sag = 0.25f + 0.04f * (float) Math.hypot(x1 - x0, y1 - y0);
            float px = x0, py = y0;
            for (int k = 1; k <= 12; k++) {
                float f = k / 12f, x = x0 + (x1 - x0) * f, y = y0 + (y1 - y0) * f + sag * 4 * f * (1 - f);
                float len = (float) Math.hypot(x - px, y - py);
                putSized(wire, 0, 0, 1, 1, (px + x) / 2, (py + y) / 2, 0.05f, len + 0.02f,
                        (float) Math.atan2(x - px, -(y - py)), a, 3);
                px = x;
                py = y;
            }
        }
        for (float[] r : robots) {  // in the air: the shadow on the ground, the robot above all
            if (r[5] == 0 || r[5] == 5) continue;  // in its port, or not here yet
            double ang = Math.atan2(r[2] - r[0], -(r[3] - r[1]));
            int dir = (int) Math.round(ang / (2 * Math.PI) * 16) & 15;  // 0 north, clockwise
            put(robotShadow, dir * 104, 49, 104, 49, r[0], r[1], 33.5f, 18.75f, 1, 1, 1);
            put(robot, dir * 66, 76, 66, 76, r[0], r[1] - 1.2f, 0, -4.5f, 1, 1, 0);
        }
        for (float[] tr : trees) tree(tr, appear(t, 0.6 + tr[3]));
        for (int i = puffs.size() - 1; i >= 0; i--) {  // the furnaces' smoke: rises, grows, thins out
            float[] p = puffs.get(i);
            float k = (float) (simT - p[2]) / 1.8f;
            if (k >= 1) {
                puffs.remove(i);
                continue;
            }
            float size = p[3] * (0.7f + 1.5f * k);
            putSized(smoke, 50 * (int) (k * 15.9f), 0, 50, 50, p[0] + 0.7f * k * k, p[1] - 2.4f * k, size, size, 0, 0.85f * (1 - k), 0);
        }
        fight.draw();
        crew.draw(behind, front);
    }

    /** A tree standing, or falling over from its foot and fading. */
    private void tree(float[] tr, float a) {
        Kind k = kinds[(int) tr[4]];
        float[] g = k.g;
        float size = tr[2];
        if (tr[6] < 0) {
            put(k.trunk, 0, 0, g[0], g[1], tr[0], tr[1], g[2] * size, g[3] * size, a, size, 0);
            tinted(k.leaves, 0, 0, g[4], g[5], tr[0], tr[1], g[6] * size, g[7] * size, a, size, (int) tr[5]);
            return;
        }
        float s = (float) (simT - tr[6]), turn = Math.min(1, s / 0.8f);
        turn = turn * turn * 1.45f * tr[8];
        a *= Math.max(0, Math.min(1, (1.7f - s) / 0.6f));
        fallen(k.trunk, g[0], g[1], g[2], g[3], tr, turn, a, 0);
        fallen(k.leaves, g[4], g[5], g[6], g[7], tr, turn, a, (int) tr[5]);
    }

    private void fallen(Sheet s, float w, float h, float px, float py, float[] tr, float turn, float a, int colour) {
        float x = px / 32 * tr[2], y = py / 32 * tr[2], c = (float) Math.cos(turn), n = (float) Math.sin(turn);
        int at = s.batch.size();
        putSized(s, 0, 0, w, h, tr[0] + x * c - y * n, tr[1] + x * n + y * c, w / 64 * tr[2], h / 64 * tr[2], turn, a, colour == 0 ? 0 : 2);
        if (colour != 0 && s.batch.size() > at) s.batch.get(at)[11] = colour;
    }

    private int frame(Machine m) {  // its animation frame: it moves only while working
        switch (m.kind) {
            case DRILL: return (int) (m.frame * 24) % 30;
            case FURNACE: return (int) (m.frame * 30) % 48;
            case GEARS:
            case PACKS: return (int) (m.frame * 30) % 64;
            case LAB: return (int) (m.frame * 30) % 33;
            default: return 0;
        }
    }
}
