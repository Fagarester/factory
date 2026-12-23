package com.factorynative;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** What the factory of the GPU test's scene (BenchScene) is made of: belts with their items, machines, inserters. */
final class BenchWorks {
    private BenchWorks() {}

    static final int COAL = 0, ORE = 1, PLATE = 2, GEAR = 3, SCIENCE = 4, COPPER = 5, KINDS = 6;
    static final float GAP = 0.25f;  // items on a lane at least this far apart (tiles)
    static final float[] DX = {1, -1, 0, 0}, DY = {0, 0, -1, 1};  // east, west, north, south
    static final int E = 0, W = 1, N = 2, S = 3;

    /** The sheet row of a belt tile entered moving `in` and left moving `out`. The game's curves are named by the
     * sides they join, entered through and left through (east_to_north 4, north_to_east 5, west_to_north 6,
     * north_to_west 7, south_to_east 8, east_to_south 9, south_to_west 10, west_to_south 11: read from the sheet's
     * alpha); a belt moving east comes in through its west side. */
    static int beltRow(int in, int out) {
        if (in == out) return in;
        int from = in == E ? W : in == W ? E : in == N ? S : N;  // the side it comes in through
        if (from == E) return out == N ? 4 : 9;
        if (from == N) return out == E ? 5 : 7;
        if (from == W) return out == N ? 6 : 11;
        return out == E ? 8 : 10;  // through the south side
    }

    /** A belt: a path of tiles, each entered moving in[i] and left moving out[i]; items {p, kind, lane} with p
     * along the path (a tile each), lane 0 left / 1 right of the way; at its end it side-loads into next. */
    static final class Belt {
        final float[] cx, cy;
        final int[] in, out;
        final float[] gone, placed;  // a tile placed / taken down by a robot at, or -1
        final int n;
        final double at;
        Belt next;
        float nextP;
        int nextLane;
        final List<float[]> items = new ArrayList<>();

        /** From tile (x, y) moving dir, then steps: {dir, tiles}... (the first step's tiles include the first). */
        Belt(float x, float y, double at, int... steps) {
            int total = 0;
            for (int i = 1; i < steps.length; i += 2) total += steps[i];
            n = total;
            cx = new float[n];
            cy = new float[n];
            in = new int[n];
            gone = new float[n];
            Arrays.fill(gone, -1);
            placed = new float[n];
            Arrays.fill(placed, -1);
            out = new int[n];
            this.at = at;
            int k = 0;
            for (int i = 0; i < steps.length; i += 2)
                for (int j = 0; j < steps[i + 1]; j++, k++) {
                    int d = steps[i];
                    if (k > 0) {
                        x += DX[d];
                        y += DY[d];
                    }
                    cx[k] = x;
                    cy[k] = y;
                    in[k] = d;
                    out[k] = d;
                    if (k > 0 && in[k - 1] != d) out[k - 1] = d;  // the tile before turns
                }
            for (int i = 1; i < n; i++) in[i] = out[i - 1];
        }

        /** The tile index and position (x, y) of a point p, with the lane's offset. */
        float[] at(float p, int lane) {
            int i = Math.max(0, Math.min(n - 1, (int) Math.floor(p)));
            float f = Math.max(0, Math.min(1, p - i));
            float ex = cx[i] - DX[in[i]] * 0.5f, ey = cy[i] - DY[in[i]] * 0.5f;
            float ox = cx[i] + DX[out[i]] * 0.5f, oy = cy[i] + DY[out[i]] * 0.5f;
            float a = (1 - f) * (1 - f), b = 2 * f * (1 - f), c = f * f;  // a quarter turn as a curve through the centre
            float x = a * ex + b * cx[i] + c * ox, y = a * ey + b * cy[i] + c * oy;
            float tx = 2 * (1 - f) * (cx[i] - ex) + 2 * f * (ox - cx[i]), ty = 2 * (1 - f) * (cy[i] - ey) + 2 * f * (oy - cy[i]);
            float len = (float) Math.max(1e-4, Math.hypot(tx, ty)), side = lane == 0 ? -0.23f : 0.23f;
            return new float[] {x - ty / len * side, y + tx / len * side};
        }

        /** p of the tile at (x, y) (its centre), or -1. */
        float p(float x, float y) {
            for (int i = 0; i < n; i++)
                if (Math.abs(cx[i] - x) < 0.01f && Math.abs(cy[i] - y) < 0.01f) return i + 0.5f;
            return -1;
        }

        /** The lane on the side of point (x, y) at tile p (0 left, 1 right of the way). */
        int laneOf(float p, float x, float y) {
            int i = Math.max(0, Math.min(n - 1, (int) p));
            float dx = DX[out[i]], dy = DY[out[i]], rx = x - cx[i], ry = y - cy[i];
            return dx * ry - dy * rx > 0 ? 1 : 0;  // y down: a positive cross is to the right
        }

        boolean done() {  // all its tiles placed: it runs
            for (float v : placed)
                if (v < 0) return false;
            return true;
        }

        boolean free(float p, int lane) {
            for (float[] it : items)
                if ((int) it[2] == lane && Math.abs(it[0] - p) < GAP) return false;
            return p >= 0 && p <= n;
        }

        void add(float p, int kind, int lane) {
            items.add(new float[] {p, kind, lane});
            items.sort((a, b) -> Float.compare(b[0], a[0]));
        }
    }

    static final int DRILL = 0, FURNACE = 1, GEARS = 2, PACKS = 3, LAB = 4;

    /** A machine: its inputs by kind, what it made (out), its work timer; a drill puts its ore onto a belt. */
    static final class Machine {
        final int kind;
        final float x, y;
        final double at;
        final int[] in = new int[KINDS];
        int out, dir, ore;  // dir: a drill's facing; ore: what it mines
        float timer, frame, fuel, period = 0.6f, gone = -1, placed = -1;  // placed / taken down by a robot at, or -1
        boolean working;
        Belt belt;
        float beltP;
        int beltLane;

        Machine(int kind, float x, float y, double at) {
            this.kind = kind;
            this.x = x;
            this.y = y;
            this.at = at;
        }

        int size() {
            return kind == FURNACE ? 2 : 3;
        }

        boolean accepts(int k) {
            switch (kind) {
                case FURNACE: return k == ORE ? in[ORE] < 4 : k == COAL && in[COAL] < 2;
                case GEARS: return k == PLATE && in[PLATE] < 6;
                case PACKS: return (k == GEAR || k == COPPER) && in[k] < 4;
                case LAB: return k == SCIENCE && in[SCIENCE] < 3;
                default: return false;
            }
        }

        int product() {
            return kind == FURNACE ? PLATE : kind == GEARS ? GEAR : SCIENCE;
        }
    }

    /** An inserter at (x, y), taking from 1 tile behind (-u) and putting 1 tile ahead (+u). */
    static final class Inserter {
        final float x, y, ux, uy;
        final double at;
        Belt fromBelt, toBelt;
        float fromP, toP;
        int toLane;
        Machine from, to;
        int state, carry = -1;  // 0 at the pick-up, 1 carrying to the drop, 2 back
        float gone = -1, placed = -1;  // placed / taken down by a robot at (s of the simulation), or -1
        float phase;

        Inserter(float x, float y, float ux, float uy, double at) {
            this.x = x;
            this.y = y;
            this.ux = ux;
            this.uy = uy;
            this.at = at;
        }

        double angle() {  // the hand's direction from the base: 0 up, clockwise
            double pick = Math.atan2(-ux, uy);
            return state == 1 ? pick + Math.PI * phase : state == 2 ? pick + Math.PI * (1 - phase) : pick;
        }
    }
}
