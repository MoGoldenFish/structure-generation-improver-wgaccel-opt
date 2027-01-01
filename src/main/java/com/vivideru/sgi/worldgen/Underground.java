package com.vivideru.sgi.worldgen;

import java.util.Arrays;

public final class Underground {
    public static final int UNKNOWN = Integer.MIN_VALUE;
    static final int STOREY = 4;
    static final int DEEP = 6;
    static final int SURFACE_TOL = 3;
    static final int ANCHOR_TOL = 6;
    static final int ABOVE_GROUND = 2;
    static final int TOUCH = 1;
    static final int SAME_LEVEL = 3;
    static final int COVER = 3;
    static final int COVER_MIN = 3;
    static final int ROOM_HEIGHT = 3;
    static final int SAMPLES_PER_AXIS = 3;
    static final int SAMPLE_PAD = 2;
    static final int GRID = 4;
    static final int MAX_ANCHOR_TESTS = 16;
    public static final int SURFACE = 0;
    public static final int STACKED = 1;
    public static final int INSIDE = 2;
    public static final int ATTACHED = 3;
    public static final int NATURAL = 4;
    public static final int BURIED = 5;
    public static final int SUNK = 6;

    private Underground() {
    }

    public static boolean underground(int why) {
        return why != SURFACE && why != SUNK;
    }

    public static int groundRow(int why, int ownGround, int surface) {
        return why == SUNK ? surface : ownGround;
    }

    public static int surfaceLevel(Piece[] p, int fallback, Natural natural) {
        int start = -1;
        for (int i = 0; i < p.length && start < 0; ++i) {
            if (p[i].floorY() == UNKNOWN) continue;
            start = i;
        }
        if (start < 0) {
            return fallback;
        }
        Piece s = p[start];
        boolean under = false;
        for (Piece q : p) {
            if (q == s || !q.rigid() || !s.overlapsXZ(q) || s.maxY() >= q.ground() || q.ground() - s.ground() < STOREY) continue;
            under = true;
            break;
        }
        int cx = snap((s.minX() + s.maxX()) / 2);
        int cz = snap((s.minZ() + s.maxZ()) / 2);
        if (under) {
            int nat = natural.ground(cx, cz);
            if (Math.abs(s.floorY() - nat) <= ANCHOR_TOL) {
                return s.floorY();
            }
            int best = Integer.MIN_VALUE;
            for (Piece q : p) {
                if (!q.rigid() || q.floorY() == UNKNOWN || (q != s && !s.overlapsXZ(q)) || q.floorY() > nat + ABOVE_GROUND || q.floorY() <= best) continue;
                best = q.floorY();
            }
            return best == Integer.MIN_VALUE ? s.floorY() : best;
        }
        if (p.length < 2) {
            return s.floorY();
        }
        if (s.maxY() + COVER > natural.ground(cx, cz)) {
            return s.floorY();
        }
        if (!buriedIn(s, lowGround(s, natural))) {
            return s.floorY();
        }
        int tested = 0;
        for (int i = 0; i < p.length && tested < MAX_ANCHOR_TESTS; ++i) {
            Piece q = p[i];
            if (i == start || !q.rigid() || q.floorY() == UNKNOWN || q.insideOf(s)) continue;
            ++tested;
            int t = lowGround(q, natural);
            if (buriedIn(q, t) || q.ground() + DEEP <= t) continue;
            return q.floorY();
        }
        return s.floorY();
    }

    public static int[] classify(Piece[] p, int surface, Natural natural) {
        int n = p.length;
        int[] why = new int[n];
        boolean[] storeyUnder = new boolean[n];
        boolean[] covered = new boolean[n];
        for (int i = 0; i < n; ++i) {
            if (!p[i].rigid()) continue;
            int gi = p[i].ground();
            long coveredArea = 0L;
            for (int j = 0; j < n; ++j) {
                if (j == i || !p[j].rigid() || !p[i].overlapsXZ(p[j])) continue;
                int gj = p[j].ground();
                if (p[i].maxY() >= gj) continue;
                boolean groundFloor = Math.abs(gj - surface) <= SURFACE_TOL;
                if (groundFloor && p[i].maxY() <= surface) {
                    coveredArea += p[i].overlapArea(p[j]);
                }
                if (gj - gi < STOREY) continue;
                storeyUnder[i] = true;
                if (gj - gi < DEEP || !groundFloor || p[i].maxY() > surface) continue;
                why[i] = STACKED;
                break;
            }
            covered[i] = 2L * coveredArea >= p[i].area();
        }
        int[] median = new int[n];
        int[] low = new int[n];
        boolean[] medianDone = new boolean[n];
        boolean[] lowDone = new boolean[n];
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = 0; i < n; ++i) {
                if (why[i] != SURFACE || !p[i].rigid()) continue;
                boolean attached = false;
                for (int j = 0; j < n && why[i] == SURFACE; ++j) {
                    if (j == i || !underground(why[j])) continue;
                    if (p[i].insideOf(p[j])) {
                        why[i] = INSIDE;
                        changed = true;
                        continue;
                    }
                    if (!p[i].touches(p[j]) || Math.abs(p[i].ground() - p[j].ground()) > SAME_LEVEL) continue;
                    attached = true;
                }
                if (why[i] != SURFACE || p[i].ground() > surface - STOREY) continue;
                if (attached && covered[i]) {
                    why[i] = ATTACHED;
                    changed = true;
                    continue;
                }
                if (storeyUnder[i] || (attached && p[i].maxY() <= surface)) {
                    if (!medianDone[i]) {
                        median[i] = naturalGround(p[i], natural);
                        medianDone[i] = true;
                    }
                    if (p[i].maxY() < median[i]) {
                        why[i] = NATURAL;
                        changed = true;
                        continue;
                    }
                }
                if (p[i].ground() > surface - DEEP) continue;
                if (!lowDone[i]) {
                    low[i] = lowGround(p[i], natural);
                    lowDone[i] = true;
                }
                if (buriedIn(p[i], low[i])) {
                    why[i] = BURIED;
                    changed = true;
                    continue;
                }
                if (attached && p[i].ground() + DEEP <= low[i]) {
                    why[i] = SUNK;
                    continue;
                }
                if (!medianDone[i]) {
                    median[i] = naturalGround(p[i], natural);
                    medianDone[i] = true;
                }
                if (p[i].maxY() - p[i].ground() >= ROOM_HEIGHT && p[i].maxY() + COVER <= median[i]) {
                    why[i] = BURIED;
                    changed = true;
                    continue;
                }
                if (!attached) continue;
                why[i] = ATTACHED;
                changed = true;
            }
        }
        return why;
    }

    public static int[] buriedBoxes(Piece[] p, int[] why, int surface) {
        int[] out = new int[0];
        int k = 0;
        for (int i = 0; i < p.length; ++i) {
            if (!underground(why[i])) continue;
            boolean nested = false;
            for (int j = 0; j < p.length && !nested; ++j) {
                if (j == i || !underground(why[j]) || !p[i].insideOf(p[j]) || (p[j].insideOf(p[i]) && j > i)) continue;
                nested = true;
            }
            if (nested) continue;
            out = Arrays.copyOf(out, k + 5);
            out[k++] = p[i].minX();
            out[k++] = p[i].minZ();
            out[k++] = p[i].maxX() + 1;
            out[k++] = p[i].maxZ() + 1;
            out[k++] = Math.min(p[i].maxY() + COVER, Math.max(p[i].maxY() + 1, surface));
        }
        return out;
    }

    public static boolean insideSurfacePiece(Piece[] p, int[] why, int i) {
        if (p[i].floorY() != UNKNOWN || !p[i].rigid()) {
            return false;
        }
        for (int j = 0; j < p.length; ++j) {
            if (j == i || underground(why[j]) || !p[j].rigid() || !p[i].insideOf(p[j]) || (p[j].insideOf(p[i]) && j > i)) continue;
            return true;
        }
        return false;
    }

    public static int count(int[] why) {
        int c = 0;
        for (int w : why) {
            if (underground(w)) ++c;
        }
        return c;
    }

    public static int countSunk(int[] why) {
        int c = 0;
        for (int w : why) {
            if (w == SUNK) ++c;
        }
        return c;
    }

    static boolean buriedIn(Piece b, int tLow) {
        return b.maxY() - b.ground() >= ROOM_HEIGHT && b.maxY() + COVER <= tLow;
    }

    static int snap(int v) {
        return v & ~3;
    }

    static int naturalGround(Piece b, Natural natural) {
        int[] v = new int[5];
        double[] fx = new double[]{0.5, 0.25, 0.75, 0.25, 0.75};
        double[] fz = new double[]{0.5, 0.25, 0.25, 0.75, 0.75};
        for (int s = 0; s < 5; ++s) {
            int x = snap((int) Math.round((double) b.minX() + fx[s] * (double) (b.maxX() - b.minX())));
            int z = snap((int) Math.round((double) b.minZ() + fz[s] * (double) (b.maxZ() - b.minZ())));
            v[s] = natural.ground(x, z);
        }
        Arrays.sort(v);
        return v[2];
    }

    static int lowGround(Piece b, Natural natural) {
        int min = Integer.MAX_VALUE;
        int[] xs = gridPoints(b.minX() - SAMPLE_PAD, b.maxX() + SAMPLE_PAD);
        int[] zs = gridPoints(b.minZ() - SAMPLE_PAD, b.maxZ() + SAMPLE_PAD);
        for (int x : xs) {
            for (int z : zs) {
                int g = natural.ground(x, z);
                if (g < min) min = g;
            }
        }
        return min;
    }

    static int[] gridPoints(int lo, int hi) {
        int first = Math.floorDiv(lo + GRID - 1, GRID) * GRID;
        int last = Math.floorDiv(hi, GRID) * GRID;
        if (first > last) {
            return new int[]{Math.floorDiv(Math.floorDiv(lo + hi, 2) + 2, GRID) * GRID};
        }
        int count = (last - first) / GRID + 1;
        if (count <= SAMPLES_PER_AXIS) {
            int[] r = new int[count];
            for (int k = 0; k < count; ++k) {
                r[k] = first + k * GRID;
            }
            return r;
        }
        int[] r = new int[SAMPLES_PER_AXIS];
        for (int k = 0; k < SAMPLES_PER_AXIS; ++k) {
            int idx = (int) Math.round((double) (k * (count - 1)) / 2.0);
            r[k] = first + idx * GRID;
        }
        return r;
    }

    public record Piece(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, int floorY, boolean rigid) {
        int ground() {
            return this.floorY != UNKNOWN && this.floorY > this.minY && this.floorY <= this.maxY ? this.floorY : this.minY;
        }

        long area() {
            return (long) (this.maxX - this.minX + 1) * (long) (this.maxZ - this.minZ + 1);
        }

        long overlapArea(Piece o) {
            long dx = Math.min(this.maxX, o.maxX) - Math.max(this.minX, o.minX) + 1;
            long dz = Math.min(this.maxZ, o.maxZ) - Math.max(this.minZ, o.minZ) + 1;
            return dx > 0L && dz > 0L ? dx * dz : 0L;
        }

        boolean overlapsXZ(Piece o) {
            return this.minX <= o.maxX && o.minX <= this.maxX && this.minZ <= o.maxZ && o.minZ <= this.maxZ;
        }

        public boolean insideOf(Piece o) {
            return this.minX >= o.minX && this.maxX <= o.maxX && this.minY >= o.minY && this.maxY <= o.maxY && this.minZ >= o.minZ && this.maxZ <= o.maxZ;
        }

        boolean touches(Piece o) {
            int g = 2;
            return this.minX <= o.maxX + g && o.minX <= this.maxX + g
                    && this.minY <= o.maxY + g && o.minY <= this.maxY + g
                    && this.minZ <= o.maxZ + g && o.minZ <= this.maxZ + g;
        }
    }

    @FunctionalInterface
    public interface Natural {
        int ground(int x, int z);
    }
}
