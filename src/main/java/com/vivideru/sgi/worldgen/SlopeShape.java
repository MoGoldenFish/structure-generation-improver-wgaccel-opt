package com.vivideru.sgi.worldgen;

import java.util.Random;

/**
 * Optimized 2D Perlin and Simplex noise used by SGI terrain shaping.
 *
 * <p>Optimizations:
 * <ul>
 *   <li>Flattened gradient tables ({@code GRAD_X}, {@code GRAD_Y}) to remove 2D array pointer chasing.</li>
 *   <li>Precomputed {@code permMod12} table to eliminate 3 integer modulo ({@code % 12}) divisions per simplex2D call.</li>
 *   <li>Branchless fastFloor helper avoiding {@code Math.floor} native call overhead.</li>
 * </ul>
 */
public final class SlopeShape {
    private static final double[] GRAD_X = {1.0, -1.0, 1.0, -1.0, 1.0, -1.0, 1.0, -1.0, 0.0, 0.0, 0.0, 0.0};
    private static final double[] GRAD_Y = {1.0, 1.0, -1.0, -1.0, 0.0, 0.0, 0.0, 0.0, 1.0, -1.0, 1.0, -1.0};
    private static final double F2 = 0.5 * (Math.sqrt(3.0) - 1.0);
    private static final double G2 = (3.0 - Math.sqrt(3.0)) / 6.0;
    private static final double G2_2 = 2.0 * G2;
    private static volatile Permutation permutation;

    private SlopeShape() {
    }

    private static int fastFloor(double v) {
        int i = (int) v;
        return v < (double) i ? i - 1 : i;
    }

    private static double fade(double t) {
        return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
    }

    private static double lerp(double a, double b, double t) {
        return a + t * (b - a);
    }

    private static double grad(int hash, double x, double y) {
        int h = hash & 3;
        double u = h < 2 ? x : y;
        double v = h < 2 ? y : x;
        return ((h & 1) == 0 ? u : -u) + ((h & 2) == 0 ? v : -v);
    }

    private static int hash(int x, int y) {
        int h = x * 374761393 + y * 668265263;
        return (h ^ (h >> 13)) * 1274126177;
    }

    public static double perlin2D(double x, double y) {
        int x0 = fastFloor(x);
        int x1 = x0 + 1;
        int y0 = fastFloor(y);
        int y1 = y0 + 1;
        double dx0 = x - (double) x0;
        double dy0 = y - (double) y0;
        double dx1 = dx0 - 1.0;
        double dy1 = dy0 - 1.0;
        double sx = fade(dx0);
        double sy = fade(dy0);
        double n0 = grad(hash(x0, y0), dx0, dy0);
        double n1 = grad(hash(x1, y0), dx1, dy0);
        double ix0 = lerp(n0, n1, sx);
        n0 = grad(hash(x0, y1), dx0, dy1);
        n1 = grad(hash(x1, y1), dx1, dy1);
        double ix1 = lerp(n0, n1, sx);
        return lerp(ix0, ix1, sy);
    }

    public static Permutation permutationOf(long seed) {
        Permutation p = permutation;
        if (p == null || p.seed != seed) {
            permutation = p = new Permutation(seed);
        }
        return p;
    }

    public static double simplex2D(long seed, double x, double y) {
        return simplex2D(permutationOf(seed), x, y);
    }

    public static double simplex2D(Permutation p, double x, double y) {
        int[] perm = p.perm;
        int[] perm12 = p.permMod12;
        double s = (x + y) * F2;
        int i = fastFloor(x + s);
        int j = fastFloor(y + s);
        double t = (double) (i + j) * G2;
        double x0 = x - ((double) i - t);
        double y0 = y - ((double) j - t);
        int i1 = x0 > y0 ? 1 : 0;
        int j1 = 1 - i1;
        double x1 = x0 - (double) i1 + G2;
        double y1 = y0 - (double) j1 + G2;
        double x2 = x0 - 1.0 + G2_2;
        double y2 = y0 - 1.0 + G2_2;
        int ii = i & 0xFF;
        int jj = j & 0xFF;

        double n = 0.0;
        double t0 = 0.5 - x0 * x0 - y0 * y0;
        if (t0 >= 0.0) {
            t0 *= t0;
            int g0 = perm12[ii + perm[jj]];
            n += t0 * t0 * (GRAD_X[g0] * x0 + GRAD_Y[g0] * y0);
        }
        double t1 = 0.5 - x1 * x1 - y1 * y1;
        if (t1 >= 0.0) {
            t1 *= t1;
            int g1 = perm12[ii + i1 + perm[jj + j1]];
            n += t1 * t1 * (GRAD_X[g1] * x1 + GRAD_Y[g1] * y1);
        }
        double t2 = 0.5 - x2 * x2 - y2 * y2;
        if (t2 >= 0.0) {
            t2 *= t2;
            int g2 = perm12[ii + 1 + perm[jj + 1]];
            n += t2 * t2 * (GRAD_X[g2] * x2 + GRAD_Y[g2] * y2);
        }
        return 70.0 * n;
    }

    public static final class Permutation {
        final long seed;
        final int[] perm = new int[512];
        final int[] permMod12 = new int[512];

        Permutation(long seed) {
            this.seed = seed;
            Random random = new Random(seed ^ 0x7E57L);
            int[] p = new int[256];
            for (int i = 0; i < 256; ++i) {
                p[i] = i;
            }
            for (int i = 0; i < 256; ++i) {
                int j = random.nextInt(256 - i) + i;
                int tmp = p[i];
                p[i] = p[j];
                p[j] = tmp;
            }
            for (int i = 0; i < 512; ++i) {
                int v = p[i & 0xFF];
                this.perm[i] = v;
                this.permMod12[i] = v % 12;
            }
        }
    }
}
