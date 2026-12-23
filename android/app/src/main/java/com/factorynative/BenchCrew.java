package com.factorynative;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * The engineers of the GPU test's scene (BenchScene): five of the game's characters in their own colours. Each picks a job,
 * runs there round the machines and the pond, does it: fells a tree, breaks a rock, fishes and gives the fish to another,
 * carries plates and science packs from a belt into a machine, looks after a machine. At the end they line up.
 */
final class BenchCrew {
    static final int COUNT = 5;
    private static final int[] COLOURS = {0xF09030, 0x40A0F0, 0x60C860, 0xD868D0, 0xF0D850};
    private static final float SPEED = 5.2f;  // tiles a second
    private static final float LINE_UP = 39.5f;  // s: all to their places in the line
    private static final int IDLE = 0, RUN = 1, WORK = 2;
    private static final int NONE = 0, TREE = 1, ROCK = 2, FISH = 3, GIVE = 4, FETCH = 5, BRING = 6, LOOK = 7, LAST = 8, TAKE = 9, FIGHT = 10;
    // where they hold the biters off: before the roboports, a half circle to the right
    private static final float[][] POSTS = {{37.5f, 14.5f}, {39.5f, 12.5f}, {43.5f, 14.5f}, {41.5f, 13.5f}, {34.5f, 13.5f}};

    final class Man {
        boolean fires;
        int threw;  // grenades
        float gun;  // s to the next shot
        float x, y, clock, wait;  // clock: his animation; wait: s left of what he does here
        int dir = 4, doing = IDLE, job, colour;  // dir: 0 north, clockwise (8)
        int carry = -1;  // an item kind over his head, or 6 a fish, 7 wood, 8 stone
        float[] thing;   // the tree or rock of his job
        BenchWorks.Machine to;
        BenchWorks.Belt from;
        Man friend;
        float beltP, faceX, faceY;
        final ArrayDeque<int[]> path = new ArrayDeque<>();
        double from0;  // comes in at

        boolean armed() {
            return job == FIGHT && path.isEmpty();
        }

        void look(float tx, float ty) {
            dir = direction(tx - x, ty - y);
        }

        float[] muzzle() {
            return new float[] {x + STEP[dir][0] * 0.75f, y - 0.95f + STEP[dir][1] * 0.55f};
        }
    }

    private static final int X0 = -4, Y0 = -3, GW = 78, GH = 38;  // the map of cells walked on

    private final BenchScene s;
    final List<Man> men = new ArrayList<>();
    private final boolean[] blocked = new boolean[GW * GH];
    private final Random rnd = new Random(23);
    final List<float[]> pops = new ArrayList<>();  // what was got, rising and fading: {icon, x, y, at}
    private int felled;

    BenchCrew(BenchScene s) {
        this.s = s;
    }

    private static int cell(float x, float y) {
        int i = (int) Math.floor(x) - X0, j = (int) Math.floor(y) - Y0;
        return i < 0 || j < 0 || i >= GW || j >= GH ? -1 : j * GW + i;
    }

    void block(float x0, float y0, float x1, float y1, boolean on) {
        for (float y = y0 + 0.5f; y < y1; y++)
            for (float x = x0 + 0.5f; x < x1; x++) {
                int c = cell(x, y);
                if (c >= 0) blocked[c] = on;
            }
    }

    boolean free(float x, float y) {
        int c = cell(x, y);
        return c >= 0 && !blocked[c];
    }

    /** The factory, the pond, the trees and rocks are laid out: who walks where. */
    void start(float left) {
        men.clear();
        pops.clear();
        felled = 0;
        for (int i = 0; i < COUNT; i++) {
            Man m = new Man();
            m.colour = COLOURS[i];
            m.x = left - 2 - i * 1.2f;
            m.y = 12.5f + i;
            m.from0 = 1.0 + 0.5 * i;
            men.add(m);
        }
    }

    void clear() {
        Arrays.fill(blocked, false);
    }

    // ---------------------------------------------------------------- ways

    /** The way from the man to the cell of (x, y), eight directions, not through corners; false: there is none. */
    private boolean go(Man m, float x, float y) {
        int start = cell(m.x, m.y), goal = cell(x, y);
        m.path.clear();
        if (start < 0) {  // from outside the map: straight in
            m.path.add(new int[] {0, 12});
            start = cell(0.5f, 12.5f);
        }
        if (goal < 0 || blocked[goal]) return false;
        float[] cost = new float[GW * GH];
        int[] back = new int[GW * GH];
        Arrays.fill(cost, Float.MAX_VALUE);
        java.util.PriorityQueue<float[]> open = new java.util.PriorityQueue<>((a, b) -> Float.compare(a[0], b[0]));
        cost[start] = 0;
        back[start] = -1;
        open.add(new float[] {0, start});
        int gx = goal % GW, gy = goal / GW;
        while (!open.isEmpty()) {
            int c = (int) open.poll()[1];
            if (c == goal) break;
            int cx = c % GW, cy = c / GW;
            for (int d = 0; d < 8; d++) {
                int dx = STEP[d][0], dy = STEP[d][1], nx = cx + dx, ny = cy + dy;
                if (nx < 0 || ny < 0 || nx >= GW || ny >= GH) continue;
                int n = ny * GW + nx;
                if (blocked[n] || (dx != 0 && dy != 0 && (blocked[cy * GW + nx] || blocked[ny * GW + cx]))) continue;
                float k = cost[c] + (dx != 0 && dy != 0 ? 1.414f : 1);
                if (k >= cost[n]) continue;
                cost[n] = k;
                back[n] = c;
                open.add(new float[] {k + (float) Math.hypot(nx - gx, ny - gy), n});
            }
        }
        if (cost[goal] == Float.MAX_VALUE) return false;
        ArrayDeque<int[]> way = new ArrayDeque<>();
        for (int c = goal; c != start; c = back[c]) way.addFirst(new int[] {c % GW + X0, c / GW + Y0});
        m.path.addAll(way);
        return true;
    }

    private static final int[][] STEP = {{0, -1}, {1, -1}, {1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}};

    private static int direction(float dx, float dy) {
        return (int) Math.round(Math.atan2(dx, -dy) / (2 * Math.PI) * 8) & 7;
    }

    // ---------------------------------------------------------------- jobs

    /** To a free cell beside (x, y), `left` or right of it first; the work faces it. */
    private boolean beside(Man m, float x, float y, float away) {
        float side = m.x < x ? -1 : 1;
        for (int k = 0; k < 2; k++, side = -side)
            if (go(m, x + side * away, y)) {
                m.faceX = x;
                m.faceY = y;
                return true;
            }
        return false;
    }

    private void pick(Man m, boolean work) {
        m.thing = null;
        m.to = null;
        m.friend = null;
        if (m.carry == 6) {  // a fish: to the nearest friend who is not at work
            Man best = null;
            for (Man o : men)
                if (o != m && o.carry < 0 && o.job != TAKE && o.job != GIVE && s.simT > o.from0 + 1
                        && (best == null || Math.hypot(o.x - m.x, o.y - m.y) < Math.hypot(best.x - m.x, best.y - m.y))) best = o;
            if (best != null) {
                float bx = best.x, by = best.y;
                for (int d = 0; d < 8; d += 2)
                    if (free(bx + STEP[d][0], by + STEP[d][1]) && go(m, bx + STEP[d][0], by + STEP[d][1])) {
                        m.job = GIVE;
                        m.friend = best;
                        best.path.clear();
                        best.job = TAKE;
                        best.wait = 30;
                        best.doing = IDLE;
                        return;
                    }
            }
            m.carry = -1;
        }
        for (int tries = 0; tries < 12; tries++) {
            int k = rnd.nextInt(100);
            if (k < 26 && felled < 9) {
                float[] t = s.trees.get(rnd.nextInt(s.trees.size()));
                if (t[6] >= 0 || t[7] != 0 || !s.seen(t[0], t[1])) continue;
                if (!beside(m, t[0], t[1], 1.1f)) continue;
                t[7] = 1;  // his
                m.thing = t;
                m.job = TREE;
                felled++;
                return;
            } else if (k < 44) {
                float[] r = s.rocks.get(rnd.nextInt(s.rocks.size()));
                if (r[3] >= 0 || r[4] != 0 || !s.seen(r[0], r[1])) continue;
                if (!beside(m, r[0], r[1], 1.7f)) continue;
                r[4] = 1;
                m.thing = r;
                m.job = ROCK;
                return;
            } else if (k < 56) {
                boolean taken = false;
                for (Man o : men) taken |= o != m && o.job == FISH;
                if (taken || !fish(m)) continue;
                m.job = FISH;
                return;
            } else if (work && k < 84) {
                if (fetch(m, k < 74)) return;
            } else if (work) {
                BenchWorks.Machine a = s.machines.get(rnd.nextInt(s.machines.size()));
                if (a.placed < 0 || a.gone >= 0) continue;
                float half = a.size() / 2f + 0.5f;
                int d = rnd.nextInt(4) * 2;
                if (!go(m, a.x + STEP[d][0] * half, a.y + STEP[d][1] * half)) continue;
                m.faceX = a.x;
                m.faceY = a.y;
                m.job = LOOK;
                return;
            }
        }
        m.job = NONE;
        m.wait = 0.6f;
    }

    /** To the shore, from the pond's left or right end inwards: the first dry cell. */
    private boolean fish(Man m) {
        boolean left = rnd.nextBoolean();
        for (int row = 0; row < 3; row++) {
            float y = 3.5f - row;
            for (float x = left ? BenchGround.POND_X : BenchGround.POND_X + 1; x > 18 && x < 50; x += left ? -1 : 1)
                if (free(x - 0.5f, y)) {
                    if (!go(m, x - 0.5f, y)) break;
                    m.faceX = x - 0.5f + (left ? 2 : -2);
                    m.faceY = y;
                    return true;
                }
        }
        return false;
    }

    /** Science packs from the packs' belt to a lab, or plates from the furnaces' belt to a gear assembler. */
    private boolean fetch(Man m, boolean packs) {
        BenchWorks.Belt b = s.belts.get(packs ? 7 : 3);
        float bx = packs ? 54.5f : 30.5f + 3 * rnd.nextInt(3), by = packs ? 17.5f : 7.5f;
        if (!b.done() || b.items.isEmpty() || !go(m, bx, packs ? by + 1 : by - 1)) return false;
        m.from = b;
        m.beltP = b.p(bx, by);
        m.faceX = bx;
        m.faceY = by;
        for (BenchWorks.Machine a : s.machines)
            if (a.kind == (packs ? BenchWorks.LAB : BenchWorks.GEARS) && a.placed >= 0 && a.gone < 0 && (m.to == null || rnd.nextInt(2) == 0)) m.to = a;
        if (m.to == null) return false;
        m.job = FETCH;
        return true;
    }

    private void arrived(Man m) {
        if (m.job != NONE && m.job != LAST && m.job != TAKE) m.dir = direction(m.faceX - m.x, m.faceY - m.y);
        switch (m.job) {
            case TREE: work(m, 2.1f); break;
            case ROCK: work(m, 1.7f); break;
            case FISH: work(m, 1.6f); break;
            case GIVE:
                m.dir = direction(m.friend.x - m.x, m.friend.y - m.y);
                m.friend.dir = m.dir + 4 & 7;
                m.friend.wait = 1.6f;
                m.wait = 1.5f;
                break;
            case FETCH: m.wait = 4; break;  // until something comes by
            case BRING: m.wait = 0.5f; break;
            case LOOK:
                m.wait = 1.0f + rnd.nextFloat();
                s.tell(BenchScene.REPAIR, m.x);
                break;
            case LAST:
                m.dir = 4;
                m.wait = 1000;
                break;
            default: m.wait = 0.3f + 0.8f * rnd.nextFloat();
        }
    }

    private void work(Man m, float seconds) {
        m.doing = WORK;
        m.dir = m.faceX > m.x ? 2 : 6;
        m.clock = 0;
        m.wait = seconds;
    }

    private void done(Man m) {
        float now = (float) s.simT;
        switch (m.job) {
            case TREE:
                m.thing[6] = now;
                m.thing[8] = m.dir == 2 ? 1 : -1;  // falls away from him
                block(m.thing[0] - 0.5f, m.thing[1] - 0.5f, m.thing[0] + 0.5f, m.thing[1] + 0.5f, false);
                pops.add(new float[] {7, m.x, m.y - 2, now});
                s.tell(BenchScene.TREE_DOWN, m.x);
                break;
            case ROCK:
                m.thing[3] = now;
                block(m.thing[0] - 1, m.thing[1] - 1, m.thing[0] + 1, m.thing[1] + 1, false);
                pops.add(new float[] {8, m.x, m.y - 2, now});
                s.tell(BenchScene.ROCK_DOWN, m.x);
                break;
            case FISH:
                m.carry = 6;
                break;
            case GIVE:
                m.carry = -1;
                m.friend.carry = -1;
                pops.add(new float[] {6, m.friend.x, m.friend.y - 2, now});
                s.tell(BenchScene.EAT, m.x);
                break;
            case BRING:
                if (m.to.gone < 0 && m.carry >= 0) {
                    m.to.in[m.carry]++;
                    s.tell(BenchScene.PUT, m.x);
                }
                m.carry = -1;
                break;
            default:
        }
        m.doing = IDLE;
        m.job = NONE;
    }

    // ---------------------------------------------------------------- a step of the simulation

    void step(float dt) {
        double t = s.simT;
        for (int i = 0; i < men.size(); i++) {
            Man m = men.get(i);
            if (t < m.from0) continue;
            m.clock += dt;
            if (s.fight.on && !s.fight.won) {
                if (m.job != FIGHT) {  // the alarm: all dropped, to his post
                    m.job = FIGHT;
                    m.carry = -1;
                    m.wait = 0;
                    m.doing = IDLE;
                    m.dir = 2;
                    go(m, POSTS[i][0], POSTS[i][1]);  // (no way there: he fights where he is)
                    continue;
                } else if (m.path.isEmpty()) {
                    m.doing = IDLE;
                    continue;
                }
            } else if (s.fight.won ? m.job != LAST : t > LINE_UP && !s.fight.ready() && m.job != LAST) {  // the end: to his place in the line, whatever he does
                m.job = LAST;
                m.carry = -1;
                m.wait = 0;
                m.doing = IDLE;
                if (!go(m, 28.5f + 2.5f * i, 15.5f)) m.wait = 1000;
                else if (m.path.isEmpty()) arrived(m);
            }
            if (!m.path.isEmpty()) {
                m.doing = RUN;
                int[] c = m.path.peek();
                float dx = c[0] + 0.5f - m.x, dy = c[1] + 0.5f - m.y, d = (float) Math.hypot(dx, dy), v = SPEED * (m.job == FIGHT ? 1.5f : 1) * dt;
                if (d > 0.05f) m.dir = direction(dx, dy);
                if (d > v) {
                    m.x += dx / d * v;
                    m.y += dy / d * v;
                    continue;
                }
                m.x = c[0] + 0.5f;
                m.y = c[1] + 0.5f;
                m.path.poll();
                if (m.path.isEmpty()) {
                    m.doing = IDLE;
                    arrived(m);
                }
                continue;
            }
            if (m.doing == WORK) {  // a blow each half second
                int blow = (int) (m.clock * 2), before = (int) ((m.clock - dt) * 2);
                if (blow != before) s.tell(m.job == ROCK ? BenchScene.HIT_ROCK : m.job == TREE ? BenchScene.HIT_TREE : BenchScene.SPLASH, m.x);
            }
            if (m.job == FETCH && take(m)) continue;
            if ((m.wait -= dt) > 0) continue;
            if (m.job == FETCH) m.job = NONE;
            if (m.job != NONE && m.job != TAKE) {
                done(m);
                if (m.carry != 6) {
                    m.wait = 0.25f;
                    continue;
                }
            }
            m.job = NONE;
            pick(m, t > 16 && t < BenchScene.DECON_AT);
            if (m.job != NONE && m.path.isEmpty()) arrived(m);
        }
        for (int i = pops.size() - 1; i >= 0; i--)
            if (t - pops.get(i)[3] > 1.2) pops.remove(i);
    }

    /** What comes by on the belt before him, into his hands; then with it to the machine. */
    private boolean take(Man m) {
        for (int i = 0; i < m.from.items.size(); i++) {
            float[] it = m.from.items.get(i);
            if (Math.abs(it[0] - m.beltP) > 0.5f) continue;
            float half = m.to.size() / 2f + 0.5f;
            for (int k = 0; k < 4; k++) {
                int d = (k * 2 + 4) & 7;
                if (!go(m, m.to.x + STEP[d][0] * half, m.to.y + STEP[d][1] * half)) continue;
                m.carry = (int) it[1];
                m.from.items.remove(i);
                m.faceX = m.to.x;
                m.faceY = m.to.y;
                m.job = BRING;
                m.wait = 0;
                s.tell(BenchScene.PUT, m.x);
                if (m.path.isEmpty()) arrived(m);
                return true;
            }
            return false;
        }
        return false;
    }

    // ---------------------------------------------------------------- drawing

    /** His sheets once: the men behind trees and the men before them are drawn at two places of the order. */
    static final class Look {
        final BenchScene.Sheet run, runMask, run1, run2, idle, idleMask, idleShadow, gun, gunMask, gunShadow;
        final BenchScene.Sheet[] work = new BenchScene.Sheet[4], workMask = new BenchScene.Sheet[2], workShadow = new BenchScene.Sheet[4];

        Look(BenchScene.Pictures p) {
            String c = "entity/character/level1_";
            run = p.sheet(c + "running.png", 0, 0);
            runMask = p.sheet(c + "running_mask.png", 0, 0);
            run1 = p.sheet(c + "running_shadow-1.png", 0, 0);
            run2 = p.sheet(c + "running_shadow-2.png", 0, 0);
            idle = p.sheet(c + "idle.png", 0, 0);
            idleMask = p.sheet(c + "idle_mask.png", 0, 0);
            idleShadow = p.sheet(c + "idle_shadow.png", 0, 0);
            gun = p.sheet(c + "idle_gun.png", 0, 0);
            gunMask = p.sheet(c + "idle_gun_mask.png", 0, 0);
            gunShadow = p.sheet(c + "idle_gun_shadow.png", 0, 0);
            for (int i = 0; i < 2; i++) {  // at work: facing east (row 2) and west (row 6) only
                int row = 2 + 4 * i;
                for (int k = 0; k < 2; k++) {
                    work[i * 2 + k] = p.sheet(c + "mining_tool-" + (k + 1) + ".png", row * 194, 194);
                    workShadow[i * 2 + k] = p.sheet(c + "mining_tool_shadow-" + (k + 1) + ".png", row * 142, 142);
                }
                workMask[i] = p.sheet(c + "mining_tool_mask.png", row * 138, 138);
            }
        }

        Look(Look o, List<BenchScene.Sheet> all) {  // the same textures, their own sprites
            run = o.run.twin(all);
            runMask = o.runMask.twin(all);
            run1 = o.run1;
            run2 = o.run2;
            idle = o.idle.twin(all);
            idleMask = o.idleMask.twin(all);
            idleShadow = o.idleShadow;
            gun = o.gun.twin(all);
            gunMask = o.gunMask.twin(all);
            gunShadow = o.gunShadow;
            for (int i = 0; i < 4; i++) {
                work[i] = o.work[i].twin(all);
                workShadow[i] = o.workShadow[i];
            }
            for (int i = 0; i < 2; i++) workMask[i] = o.workMask[i].twin(all);
        }

        void bodies(List<BenchScene.Sheet> to) {
            to.add(run);
            to.add(runMask);
            to.add(idle);
            to.add(idleMask);
            to.add(gun);
            to.add(gunMask);
            to.addAll(Arrays.asList(work));
            to.addAll(Arrays.asList(workMask));
        }

        void shadows(List<BenchScene.Sheet> to) {
            to.add(run1);
            to.add(run2);
            to.add(idleShadow);
            to.add(gunShadow);
            to.addAll(Arrays.asList(workShadow));
        }
    }

    void draw(Look behind, Look front) {
        for (Man m : men) {
            if (s.simT < m.from0) continue;
            Look l = front;
            for (float[] t : s.trees)
                if (t[6] < 0 && t[1] > m.y && t[1] - m.y < 5 && Math.abs(t[0] - m.x) < 2.2f) l = behind;
            int d = m.dir;
            if (m.doing == RUN) {
                int f = (int) (m.clock * 26) % 22;
                s.put(f < 11 ? l.run1 : l.run2, f % 11 * 190, d * 68, 190, 68, m.x, m.y, 30, 2.5f, 1, 1, 1);
                s.put(l.run, f * 88, d * 132, 88, 132, m.x, m.y, 0, -18, 1, 1, 0);
                s.tinted(l.runMask, f * 78, d * 110, 78, 110, m.x, m.y, 0, -22, 1, 1, m.colour);
            } else if (m.doing == WORK) {
                int f = (int) (m.clock * 52) % 26, i = d == 2 ? 0 : 1, half = f / 13;
                s.put(l.workShadow[i * 2 + half], f % 13 * 292, 0, 292, 142, m.x, m.y, 26, 0, 1, 1, 1);
                s.put(l.work[i * 2 + half], f % 13 * 196, 0, 196, 194, m.x, m.y, 0, -15, 1, 1, 0);
                s.tinted(l.workMask[i], f * 140, 0, 140, 138, m.x, m.y, 0.5f, -19, 1, 1, m.colour);
            } else if (m.job == FIGHT) {
                int f = (int) (m.clock * 9) % 22;
                float kick = m.fires && (int) (m.clock * 18) % 2 == 0 ? 1.2f : 0;  // the gun pushes him back a little
                float px = -STEP[d][0] * kick, py = -STEP[d][1] * kick;
                s.put(l.gunShadow, f * 182, d * 94, 182, 94, m.x, m.y, 33 + px, py, 1, 1, 1);
                s.put(l.gun, f * 110, d * 128, 110, 128, m.x, m.y, px, -22 + py, 1, 1, 0);
                s.tinted(l.gunMask, f * 72, d * 88, 72, 88, m.x, m.y, -0.5f + px, -22 + py, 1, 1, m.colour);
            } else {
                int f = (int) (m.clock * 9) % 22;
                s.put(l.idleShadow, f * 164, d * 78, 164, 78, m.x, m.y, 30.5f, 0.5f, 1, 1, 1);
                s.put(l.idle, f * 92, d * 116, 92, 116, m.x, m.y, 0, -21, 1, 1, 0);
                s.tinted(l.idleMask, f * 56, d * 90, 56, 90, m.x, m.y, 0, -26, 1, 1, m.colour);
            }
            if (m.carry >= 0) {
                float x = m.x, y = m.y - 2.25f + 0.06f * (float) Math.sin(m.clock * 5);
                if (m.job == GIVE && m.path.isEmpty()) {  // over to the friend
                    float k = Math.max(0, Math.min(1, (1.5f - m.wait) / 1.1f));
                    x += (m.friend.x - x) * k;
                    y += (m.friend.y - m.y) * k - (float) Math.sin(k * Math.PI) * 0.6f;
                }
                s.icon(m.carry, x, y, 0.8f, 1);
            }
        }
        for (float[] p : pops) {
            float k = (float) (s.simT - p[3]) / 1.2f;
            s.icon((int) p[0], p[1], p[2] - 1.4f * k, 0.9f, Math.min(1, 2.5f * (1 - k)));
        }
    }
}
