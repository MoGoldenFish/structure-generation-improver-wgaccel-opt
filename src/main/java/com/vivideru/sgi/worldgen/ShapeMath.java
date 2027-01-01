package com.vivideru.sgi.worldgen;

import java.util.function.DoubleToIntFunction;

public final class ShapeMath {
    public static final int SALT_PROFILE = 4;
    public static final int SALT_EDGE = 11;
    public static final int SALT_LOBE = 12;
    public static final int SALT_FLAT = 13;
    public static final int SALT_WINDOW = 14;
    public static final int SALT_WATER = 19;
    private static final double WINDOW_SOFTNESS = 8.0;
    private static final double WINDOW_GUARD = 1.0;
    private static final double NORMAL_BLEND = 8.0;
    private static final double EMB_RAMP = 12.0;
    private static final double EMB_SHOULDER = 0.8;
    private static final double EMB_FOOT = 0.65;
    private static final double EMB_SPUR_WAVELENGTH = 70.0;
    private static final double EMB_DISP = 8.0;
    private static final double EMB_DMAX = 0.16;
    private static final double EMB_MAX_SLOPE = 1.3;
    private static final double EMB_FOOT_SHIFT = 8.0;
    private static final double EMB_FOOT_FRAC = 0.24;
    private static final double EMB_FOOT_WAVELENGTH = 55.0;
    private static final double EMB_FOOT_DETAIL = 0.4;
    private static final double EMB_FOOT_DETAIL_WAVELENGTH = 20.0;
    private static final double EMB_FOOT_CORR = 0.8;
    private static final double EMB_NOISE_GAIN = 1.4;
    private static final int SPUR_K = 12;
    private static final int FOOT_K = 13;
    private static final int FOOT_DETAIL_K = 14;
    private static final double DETAIL_BLOCKS = 12.0;
    private static final double DETAIL_MIN_BLOCKS = 3.0;
    private static final double DETAIL_PER_HALF_WIDTH = 1.5;
    private static final double DETAIL_CORE_BLOCKS = 2.0;
    private static final double DETAIL_PER_CORE = 0.5;
    private static final double ROUNDING_PER_CORE = 0.25;
    private static final double ROUNDING_MIN_BLOCKS = 2.0;
    private static final double SIZE_SCALE_SMALL = 0.55;
    private static final double SIZE_SCALE_LARGE = 0.9;
    private static final double SIZE_RC_SMALL = 4.0;
    private static final double SIZE_RC_LARGE = 30.0;
    private static final double FLAT_SCALE_SMALL = 0.5;
    private static final double FLAT_RC_LARGE = 20.0;
    private static final double PRECEDENCE_BLOCKS = 6.0;
    private static final double PRECEDENCE_ROUNDING = 4.0;
    private static final double PRECEDENCE_FADE = 0.25;
    private static final double SOFT_CLAMP_BLOCKS = 2.0;
    private static final double MAX_MEAN_SLOPE = 1.6;
    private static final double MIN_BUDGET = 0.12;
    private static final double MAX_BUDGET = 0.6;
    private static final double MAX_TEXTURE_SLOPE = 1.5;
    private static final double DETAIL_MOVE_MIN = 0.5;
    private static final double DETAIL_MOVE_RAMP = 1.5;
    private static final double SPUR_T = 0.12;
    private static final double SPUR_SPAN_MIN = 28.0;
    private static final double SPUR_SPAN_RAMP = 32.0;
    private static final double SPUR_WAVELENGTH = 42.0;
    private static final double SPUR_DETAIL_WAVELENGTH = 17.0;
    private static final double SPUR_DETAIL = 0.45;
    private static final double SPUR_GAIN = 1.3;
    private static final int SPUR_RAY_K = 20;
    private static final int SPUR_DETAIL_K = 21;
    private static final double DIP_KEEP = 3.0;
    private static final double DIP_CLOSE = 8.0;
    private static final double DIP_MOVE_MIN = 2.0;
    private static final double DIP_MOVE_RAMP = 3.0;
    public static final int[][] DIP_AXES;
    private static final int[] DIP_RING;
    private static final double[] TEX_WL;
    private static final double[] TEX_INV_WL;
    private static final double[] TEX_W;
    private static final double[] TEX_ST;
    private static final double[] TEX_RS;
    private static final double[] TEX_RS_INV_WL;
    private static final double[] TEX_INV_RS_WL;
    private static final double[] TEX_ROT;
    private static final double TEX_WARP_WL = 23.0;
    private static final double TEX_INV_WARP_WL = 1.0 / 23.0;
    private static final double TEX_WARP = 4.5;
    private static final double TEX_RMS = 0.55;
    private static final double SIMPLEX_RMS = 0.4416;
    private static final int TEX_ORIENT = 8;
    private static final double TEX_NORM;
    private static final double[] ROT_C;
    private static final double[] ROT_S;
    private static final double[] ORI_C;
    private static final double[] ORI_S;
    private static final double ORI_STEP = Math.PI / 8.0;
    private static final double INV_ORI_STEP = 8.0 / Math.PI;
    private static final double ORI_COS2;
    private static final double WATER_RELEASE = 28.0;
    private static final double WATER_PRESENCE_DEPTH = 0.75;
    private static final double WATER_PRESENCE_DEPTH_STEEP = 2.5;
    private static final double WATER_EDGE_BLOCKS = 80.0;
    private static final double WATER_EDGE_BLOCKS_STEEP = 40.0;
    private static final double WATER_GENTLE_SLOPE = 1.2;
    private static final double WATER_GENTLE_WIDTH = 0.6;
    private static final double WATER_SNAP = 3.0;
    public static final double WATER_KEPT_BLOCKS = 2.0;
    private static final double WATER_START_T = 0.25;
    private static final double WATER_START_SLOPE = 0.5;
    private static final double WATER_ROUNDING = 0.7;
    private static final double WATER_WAVELENGTH = 36.0;
    private static final double WATER_NOISE_CONTRAST = 2.0;
    private static final double WATER_NOISE_MIN = 0.4;
    private static final double WATER_NOISE_MIN_STEEP = 0.15;

    private ShapeMath() {
    }

    public static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    public static double smin(double a, double b, double k) {
        double h = Math.max(k - Math.abs(a - b), 0.0);
        return Math.min(a, b) - h * h / (4.0 * k);
    }

    public static double sminWeight(double a, double b, double k) {
        return clamp(0.5 - (a - b) / (2.0 * k), 0.0, 1.0);
    }

    public static double catmullRom(double t, int i) {
        double t2 = t * t;
        double t3 = t2 * t;
        return switch (i) {
            case 0 -> 0.5 * (-t3 + 2.0 * t2 - t);
            case 1 -> 0.5 * (3.0 * t3 - 5.0 * t2 + 2.0);
            case 2 -> 0.5 * (-3.0 * t3 + 4.0 * t2 + t);
            default -> 0.5 * (t3 - t2);
        };
    }

    public static double catmullRomEnveloped(int[] t, double fx, double fz) {
        double[] d = new double[16];
        for (int i = 0; i < 16; ++i) {
            d[i] = t[i];
        }
        return catmullRomEnveloped(d, fx, fz);
    }

    public static double catmullRomEnveloped(double[] t, double fx, double fz) {
        double fx2 = fx * fx, fx3 = fx2 * fx;
        double wx0 = 0.5 * (-fx3 + 2.0 * fx2 - fx);
        double wx1 = 0.5 * (3.0 * fx3 - 5.0 * fx2 + 2.0);
        double wx2 = 0.5 * (-3.0 * fx3 + 4.0 * fx2 + fx);
        double wx3 = 0.5 * (fx3 - fx2);

        double fz2 = fz * fz, fz3 = fz2 * fz;
        double wz0 = 0.5 * (-fz3 + 2.0 * fz2 - fz);
        double wz1 = 0.5 * (3.0 * fz3 - 5.0 * fz2 + 2.0);
        double wz2 = 0.5 * (-3.0 * fz3 + 4.0 * fz2 + fz);
        double wz3 = 0.5 * (fz3 - fz2);

        double sum = wz0 * (wx0 * t[0] + wx1 * t[1] + wx2 * t[2] + wx3 * t[3])
                + wz1 * (wx0 * t[4] + wx1 * t[5] + wx2 * t[6] + wx3 * t[7])
                + wz2 * (wx0 * t[8] + wx1 * t[9] + wx2 * t[10] + wx3 * t[11])
                + wz3 * (wx0 * t[12] + wx1 * t[13] + wx2 * t[14] + wx3 * t[15]);

        double lo00 = Double.POSITIVE_INFINITY, lo10 = Double.POSITIVE_INFINITY, lo01 = Double.POSITIVE_INFINITY, lo11 = Double.POSITIVE_INFINITY;
        double hi00 = Double.NEGATIVE_INFINITY, hi10 = Double.NEGATIVE_INFINITY, hi01 = Double.NEGATIVE_INFINITY, hi11 = Double.NEGATIVE_INFINITY;
        for (int j = 0; j < 4; ++j) {
            int row = j << 2;
            boolean jLe2 = j <= 2;
            boolean jGe1 = j >= 1;
            for (int i = 0; i < 4; ++i) {
                double v = t[row + i];
                if (i <= 2 && jLe2) {
                    if (v < lo00) lo00 = v;
                    if (v > hi00) hi00 = v;
                }
                if (i >= 1 && jLe2) {
                    if (v < lo10) lo10 = v;
                    if (v > hi10) hi10 = v;
                }
                if (i <= 2 && jGe1) {
                    if (v < lo01) lo01 = v;
                    if (v > hi01) hi01 = v;
                }
                if (i >= 1 && jGe1) {
                    if (v < lo11) lo11 = v;
                    if (v > hi11) hi11 = v;
                }
            }
        }
        double lo = (lo00 + (lo10 - lo00) * fx) * (1.0 - fz) + (lo01 + (lo11 - lo01) * fx) * fz;
        double hi = (hi00 + (hi10 - hi00) * fx) * (1.0 - fz) + (hi01 + (hi11 - hi01) * fx) * fz;
        return clamp(sum, lo, hi);
    }

    public static double closeDip(int h, int[] nb) {
        double lo = Double.NEGATIVE_INFINITY;
        double mid = h;
        for (int a = 0; a < 4; ++a) {
            int n0 = nb[2 * a];
            int n1 = nb[2 * a + 1];
            double l = Math.min(n0, n1);
            if (!(l > lo)) continue;
            lo = l;
            mid = 0.5 * (double) (n0 + n1);
        }
        double dip = lo - (double) h;
        if (dip <= 3.0) {
            return h;
        }
        return (double) h + smoothstep((dip - 3.0) * 0.2) * (mid - (double) h);
    }

    public static double closeDipNoDam(int h, int[] nb, double[] closedNb) {
        double c = closeDip(h, nb);
        if (c <= (double) h) {
            return c;
        }
        double floor = (double) h + 3.0;
        int start = -1;
        for (int k = 0; k < 8; ++k) {
            if (closedNb[DIP_RING[k]] <= floor) continue;
            start = k;
            break;
        }
        if (start < 0) {
            return c;
        }
        int groups = 0;
        boolean in = false;
        double lowest = Double.POSITIVE_INFINITY;
        for (int s = 1; s <= 8; ++s) {
            double v = closedNb[DIP_RING[(start + s) & 7]];
            if (v <= floor) {
                if (!in) {
                    ++groups;
                }
                in = true;
                if (v < lowest) lowest = v;
                continue;
            }
            in = false;
        }
        return groups < 2 ? c : Math.min(c, Math.max((double) h, lowest));
    }

    public static double unit(double n) {
        return clamp(0.5 + 0.5 * n, 0.0, 1.0);
    }

    public static double smoothstep(double t) {
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        return t * t * (3.0 - 2.0 * t);
    }

    public static double noise(long seed, double x, double z, double wavelength, int salt) {
        long s = seed + (long) salt * -7046029254386353131L;
        double ox = (double) (s & 0xFFFFL) * 0.731;
        double oz = (double) (s >>> 16 & 0xFFFFL) * 0.419;
        return SlopeShape.perlin2D(x / wavelength + ox, z / wavelength + oz);
    }

    static double snoise(SlopeShape.Permutation perm, double x, double z, double invWavelength, int k) {
        return SlopeShape.simplex2D(perm, x * invWavelength + (double) k * 17.13, z * invWavelength + (double) k * 31.71);
    }

    static double snoise(long seed, double x, double z, double wavelength, int k) {
        return SlopeShape.simplex2D(seed, x / wavelength + (double) k * 17.13, z / wavelength + (double) k * 31.71);
    }

    static double hermite(double t, double s0, double s1) {
        double t2 = t * t;
        double t3 = t2 * t;
        return s0 * (t3 - 2.0 * t2 + t) + (3.0 * t2 - 2.0 * t3) + s1 * (t3 - t2);
    }

    static double hermiteMaxSlope(double s0, double s1) {
        double qa = 3.0 * s0 - 6.0 + 3.0 * s1;
        double qb = 6.0 - 4.0 * s0 - 2.0 * s1;
        double best = Math.max(s0, s1);
        double tm;
        if (qa < 0.0 && (tm = -qb / (2.0 * qa)) > 0.0 && tm < 1.0) {
            best = Math.max(best, s0 - qb * qb / (4.0 * qa));
        }
        return best;
    }

    public static double texture(long seed, double x, double z) {
        return texture(seed, x, z, 0.0, 0.0);
    }

    public static double texture(long seed, double x, double z, double dirC, double dirS) {
        SlopeShape.Permutation perm = SlopeShape.permutationOf(seed);
        double xw = x * TEX_INV_WARP_WL;
        double zw = z * TEX_INV_WARP_WL;
        double wx = x + 4.5 * SlopeShape.simplex2D(perm, xw + 41.7, zw + 12.9);
        double wz = z + 4.5 * SlopeShape.simplex2D(perm, xw + 87.3, zw + 63.1);
        double strength = Math.min(1.0, Math.sqrt(dirC * dirC + dirS * dirS));
        int i0 = 0;
        int i1 = 0;
        double w0 = 0.0;
        double w1 = 0.0;
        if (strength > 0.0) {
            double idx = 0.5 * Math.atan2(dirS, dirC) * INV_ORI_STEP;
            int fl = (int) Math.floor(idx);
            double f = idx - (double) fl;
            w0 = Math.cos(2.0 * f * ORI_STEP) - ORI_COS2;
            w1 = Math.cos(2.0 * (1.0 - f) * ORI_STEP) - ORI_COS2;
            double invNorm = 1.0 / Math.sqrt(w0 * w0 + w1 * w1);
            w0 *= invNorm;
            w1 *= invNorm;
            i0 = fl & 7;
            i1 = (fl + 1) & 7;
        }
        double invMixNorm = strength > 0.0 && strength < 1.0
                ? 1.0 / Math.sqrt(strength * strength + (1.0 - strength) * (1.0 - strength))
                : 1.0;
        double sum = 0.0;
        for (int o = 0; o < TEX_WL.length; ++o) {
            double invWl = TEX_INV_WL[o];
            double ox = 17.13 * (double) (o + 3);
            double oz = 31.71 * (double) (o + 3);
            boolean stretched = TEX_ST[o] != 1.0 && strength > 0.0;
            double iso = 0.0;
            if (!stretched || strength < 1.0) {
                iso = SlopeShape.simplex2D(perm, (wx * ROT_C[o] - wz * ROT_S[o]) * invWl + ox, (wx * ROT_S[o] + wz * ROT_C[o]) * invWl + oz);
            }
            double n = iso;
            if (stretched) {
                double rsInvWl = TEX_RS_INV_WL[o];
                double invRsWl = TEX_INV_RS_WL[o];
                double an = 0.0;
                if (w0 > 0.0) {
                    double a = (wx * ORI_C[i0] + wz * ORI_S[i0]) * rsInvWl;
                    double c = (wz * ORI_C[i0] - wx * ORI_S[i0]) * invRsWl;
                    an += w0 * SlopeShape.simplex2D(perm, a + ox + 7.7 * (double) i0, c + oz + 3.3 * (double) i0);
                }
                if (w1 > 0.0) {
                    double a = (wx * ORI_C[i1] + wz * ORI_S[i1]) * rsInvWl;
                    double c = (wz * ORI_C[i1] - wx * ORI_S[i1]) * invRsWl;
                    an += w1 * SlopeShape.simplex2D(perm, a + ox + 7.7 * (double) i1, c + oz + 3.3 * (double) i1);
                }
                n = strength >= 1.0 ? an : (strength * an + (1.0 - strength) * iso) * invMixNorm;
            }
            sum += TEX_W[o] * n;
        }
        return sum * TEX_NORM;
    }

    public static double dirInterp(double[] bDir, double phi) {
        double twoPi = Math.PI * 2.0;
        double m = phi < 0.0 ? phi + twoPi : phi;
        if (m >= twoPi) m %= twoPi;
        double s = m * (4.0 / Math.PI);
        int i = (int) s;
        double w = smoothstep(s - (double) i);
        i &= 7;
        return (1.0 - w) * bDir[i] + w * bDir[(i + 1) & 7];
    }

    public static double ease(double t, double c0, double c1, double v) {
        if (t < c0) {
            return v * t * t / (2.0 * c0);
        }
        if (t < 1.0 - c1) {
            return v * (t - c0 * 0.5);
        }
        double u = 1.0 - t;
        return 1.0 - v * u * u / (2.0 * c1);
    }

    public static double easeSlope(double t, double c0, double c1, double v) {
        if (t < c0) {
            return v * t / c0;
        }
        if (t < 1.0 - c1) {
            return v;
        }
        return v * (1.0 - t) / c1;
    }

    public static double sitePrecedence(double nearest, double past) {
        return sitePrecedenceOf(nearest, smin(Math.max(0.0, past), 6.0, 4.0));
    }

    public static double sitePrecedenceOf(double nearest, double p) {
        double a = 1.0 + Math.max(0.0, nearest);
        double b = 1.0 + Math.max(0.0, p);
        return 1.0 / (a * a * b * b);
    }

    public static double precedencePast(double e, double t) {
        double p = smin(Math.max(0.0, e), 6.0, 4.0);
        double u = clamp((1.0 - t) * 4.0, 0.0, 1.0);
        return 6.0 - u * (6.0 - p);
    }

    public static double boxDistance(double px, double pz, int x0, int z0, int x1, int z1) {
        double dx = px < (double) x0 ? (double) x0 - px : (px > (double) x1 ? px - (double) x1 : 0.0);
        double dz = pz < (double) z0 ? (double) z0 - pz : (pz > (double) z1 ? pz - (double) z1 : 0.0);
        if (dx == 0.0 && dz == 0.0) {
            return 0.0;
        }
        return Math.sqrt(dx * dx + dz * dz);
    }

    public static double geo(Params p, Geometry g, double px, double pz, double[] out) {
        double f0 = p.flatMargin() * g.flatScale;
        double irr = p.irregularity();
        double extra = p.extraWidth() * g.scale;
        double bMin = p.blendMin() * g.scale;

        // Pass 1: find nearest box distance AND signed vector (nx, nz) simultaneously, avoiding redundant loop!
        int[] b = g.boxes;
        double bestD2 = Double.MAX_VALUE;
        double bestNx = 0.0;
        double bestNz = 0.0;
        for (int i = 0; i < b.length; i += 4) {
            double dx = px < (double) b[i] ? px - (double) b[i] : (px > (double) b[i + 2] ? px - (double) b[i + 2] : 0.0);
            double dz = pz < (double) b[i + 1] ? pz - (double) b[i + 1] : (pz > (double) b[i + 3] ? pz - (double) b[i + 3] : 0.0);
            double d2 = dx * dx + dz * dz;
            if (d2 < bestD2) {
                bestD2 = d2;
                bestNx = dx;
                bestNz = dz;
                if (d2 == 0.0) break;
            }
        }
        double dPlat = bestD2 == 0.0 ? 0.0 : Math.sqrt(bestD2);

        double dWinX0 = px - (double) g.winX0;
        double dWinX1 = (double) g.winX1 - px;
        double dWinZ0 = pz - (double) g.winZ0;
        double dWinZ1 = (double) g.winZ1 - pz;
        double dXWin = smin(dWinX0, dWinX1, 8.0);
        double dZWin = smin(dWinZ0, dWinZ1, 8.0);
        double dWin = smin(dXWin, dZWin, 8.0);
        double dWinEff = dWin - 1.0 - irr * 3.0 * unit(noise(p.seed(), px, pz, 13.0, 14));

        if (dPlat == 0.0) {
            double t = dWinEff <= 0.0 ? 1.0 : 0.0;
            out[0] = t;
            out[1] = 0.0;
            out[2] = 1.0;
            if (out.length >= 5) {
                out[3] = 0.0;
                out[4] = 0.0;
            }
            return t;
        }

        double qx = px - g.cx;
        double qz = pz - g.cz;
        double sL = clamp(g.longX ? qx : qz, -g.a, g.a);
        double vx = g.longX ? qx - sL : qx;
        double vz = g.longX ? qz : qz - sL;
        double rv = Math.sqrt(vx * vx + vz * vz);
        double ux, uz;
        if (rv > 1.0E-9) {
            double invRv = 1.0 / rv;
            ux = vx * invRv;
            uz = vz * invRv;
        } else {
            ux = 1.0;
            uz = 0.0;
        }
        double dCore = rv - g.rc;
        if (dCore >= f0 + g.bMax * (1.0 + 0.6 * irr) + irr * extra || dWinEff <= 0.0) {
            out[0] = 1.0;
            out[1] = dPlat;
            out[2] = 0.0;
            if (out.length >= 5) {
                out[3] = 0.0;
                out[4] = 0.0;
            }
            return 1.0;
        }

        double blend = Math.max(bMin, 0.5 * g.bBase + 0.5 * dirInterp(g.bDir, Math.atan2(uz, ux)));
        double projX = g.cx + (g.longX ? sL : 0.0);
        double projZ = g.cz + (g.longX ? 0.0 : sL);
        double r = g.rc + f0 + blend;
        double ox = projX + r * ux;
        double oz = projZ + r * uz;
        double nEdge = unit(noise(p.seed(), ox, oz, 18.0, 11));
        double nLobe = unit(noise(p.seed(), projX + 20.0 * ux, projZ + 20.0 * uz, 24.0, 12));
        double nFlat = unit(noise(p.seed(), ox, oz, 9.0, 13));
        double flat = f0 + irr * 3.0 * g.flatScale * nFlat;
        double bEff = blend * (1.0 + 0.6 * irr * nLobe) + irr * extra * nEdge;
        double hOut = f0 + bEff - dCore;
        double hWin = dWinEff;
        double rOut = g.rc + f0 + bEff;
        double oxOut = projX + rOut * ux;
        double ozOut = projZ + rOut * uz;
        double dWinOut = smin(smin(oxOut - (double) g.winX0, (double) g.winX1 - oxOut, 8.0),
                smin(ozOut - (double) g.winZ0, (double) g.winZ1 - ozOut, 8.0), 8.0);
        double emb = smoothstep((1.0 + 1.5 * irr - dWinOut) / 12.0);
        double nSpur = 0.0;
        double shorten = 1.0;
        SlopeShape.Permutation perm = null;
        if (emb > 0.0) {
            perm = SlopeShape.permutationOf(p.seed());
            double rn = g.rc + f0 + bMin;
            double nx = projX + rn * ux;
            double nz = projZ + rn * uz;
            nSpur = clamp(1.4 * snoise(perm, nx, nz, 1.0 / 70.0, 12), -1.0, 1.0);
            double nF = snoise(perm, nx, nz, 1.0 / 55.0, 13) + 0.4 * snoise(perm, nx, nz, 1.0 / 20.0, 14);
            double nFoot = unit(1.4 * nF - 0.8 * nSpur);
            double span0 = Math.max(0.0, dPlat - Math.min(flat, Math.max(1.0, dPlat + dWinEff - bMin))) + Math.max(0.0, smin(hOut, hWin, 8.0));
            double shift = Math.min(emb * irr * 8.0 * nFoot * nFoot, 0.24 * span0);
            hWin -= shift;
            shorten = span0 / Math.max(1.0, span0 - shift);
        }
        double fEff = Math.min(flat, Math.max(1.0, dPlat + dWinEff - bMin));
        double e = dPlat - fEff;
        double h = smin(hOut, hWin, 8.0);
        double t = h <= 0.0 ? 1.0 : (e <= 0.0 ? 0.0 : e / (e + h));
        if (emb > 0.0 && t > 0.0 && t < 1.0) {
            double s0 = 1.0 + emb * -0.19999999999999996;
            double s1 = 1.0 + emb * -0.35;
            double dLim = Math.min(0.16, Math.max(0.0, (1.3 / shorten - hermiteMaxSlope(s0, s1)) / Math.PI));
            double d = clamp(emb * irr * 8.0 * nSpur / Math.max(1.0, e + h), -dLim, dLim);
            double sn = Math.sin(Math.PI * t);
            t = clamp(hermite(t, s0, s1) - d * sn * sn, 0.0, 1.0);
        }
        double spur;
        if ((spur = (1.0 - emb) * irr * smoothstep((f0 + bEff - 28.0) / 32.0)) > 0.0 && t > 0.0 && t < 1.0) {
            if (perm == null) perm = SlopeShape.permutationOf(p.seed());
            double rn = g.rc + f0 + bMin;
            double nx = projX + rn * ux;
            double nz = projZ + rn * uz;
            double ns = clamp(1.3 * (snoise(perm, nx, nz, 1.0 / 42.0, 20) + 0.45 * snoise(perm, nx, nz, 1.0 / 17.0, 21)), -1.0, 1.0);
            double sn = Math.sin(Math.PI * t);
            t = clamp(t - spur * 0.12 * ns * sn * sn, 0.0, 1.0);
        }
        out[0] = t;
        out[1] = e;
        out[2] = h;
        if (out.length >= 5) {
            // Skip expensive normal/texture-direction computation if outside the slope (t >= 1.0)
            if (t >= 1.0) {
                out[3] = 0.0;
                out[4] = 0.0;
                return t;
            }
            double nl = dPlat;
            boolean blended = false;
            double bnx = 0.0;
            double bnz = 0.0;
            double coherence = 1.0;
            if (b.length > 4 && nl > 0.0) {
                double sw = 0.0;
                double sx = 0.0;
                double sz = 0.0;
                double sc = 0.0;
                double ss = 0.0;
                double reach2 = (nl + 8.0) * (nl + 8.0);
                int used = 0;
                for (int i = 0; i < b.length; i += 4) {
                    double dx = px < (double) b[i] ? px - (double) b[i] : (px > (double) b[i + 2] ? px - (double) b[i + 2] : 0.0);
                    double dz = pz < (double) b[i + 1] ? pz - (double) b[i + 1] : (pz > (double) b[i + 3] ? pz - (double) b[i + 3] : 0.0);
                    double d22 = dx * dx + dz * dz;
                    if (d22 >= reach2 || d22 <= 0.0) continue;
                    double d = Math.sqrt(d22);
                    double rw = 1.0 - (d - nl) * 0.125;
                    if (rw <= 0.0) continue;
                    double w = rw * rw;
                    double invD = 1.0 / d;
                    double cx = dx * invD;
                    double cz = dz * invD;
                    sw += w;
                    sx += w * cx;
                    sz += w * cz;
                    sc += w * (cx * cx - cz * cz);
                    ss += w * 2.0 * cx * cz;
                    ++used;
                }
                if (used > 1) {
                    blended = true;
                    double invSw = 1.0 / sw;
                    bnx = sx * invSw;
                    bnz = sz * invSw;
                    coherence = Math.min(1.0, Math.sqrt(sc * sc + ss * ss) * invSw);
                }
            }
            double wOutline = sminWeight(hOut, hWin, 8.0);
            double wXZ = sminWeight(dXWin, dZWin, 8.0);
            double gWinX = wXZ * (2.0 * sminWeight(dWinX0, dWinX1, 8.0) - 1.0);
            double gWinZ = (1.0 - wXZ) * (2.0 * sminWeight(dWinZ0, dWinZ1, 8.0) - 1.0);
            double ghx = -wOutline * ux + (1.0 - wOutline) * gWinX;
            double ghz = -wOutline * uz + (1.0 - wOutline) * gWinZ;
            double he = Math.max(h, 0.0);
            double ee = Math.max(e, 0.0);
            double gx, gz;
            if (blended) {
                gx = he * bnx - ee * ghx;
                gz = he * bnz - ee * ghz;
            } else {
                double invNl = nl > 0.0 ? he / nl : 0.0;
                gx = invNl * bestNx - ee * ghx;
                gz = invNl * bestNz - ee * ghz;
            }
            double gl = Math.sqrt(gx * gx + gz * gz);
            if (gl > 0.0) {
                double invGl = 1.0 / gl;
                out[3] = gx * invGl;
                out[4] = gz * invGl;
            } else {
                out[3] = ux;
                out[4] = uz;
            }
            if (coherence < 1.0) {
                double footShare = he + ee > 0.0 ? he / (he + ee) : 1.0;
                double k = Math.sqrt(1.0 - (1.0 - coherence) * footShare);
                out[3] *= k;
                out[4] *= k;
            }
        }
        return t;
    }

    public static int bspline2(double u, double[] w) {
        int j = (int) Math.floor(u + 0.5);
        double s = u - (double) j;
        double a = 0.5 - s;
        double b = 0.5 + s;
        w[0] = 0.5 * a * a;
        w[1] = 0.75 - s * s;
        w[2] = 0.5 * b * b;
        return j - 1;
    }

    static double gentleness(double meanSlope) {
        return 1.0 - smoothstep((meanSlope - 1.2) / 0.6);
    }

    public static double waterNoise(long seed, double x, double z) {
        return unit(noise(seed, x, z, 36.0, 19));
    }

    public static double release(double d, double r) {
        if (d <= 0.0 || r <= 1.0E-6) {
            return d;
        }
        return d - smin(d, r, 0.7 * r);
    }

    static double snap(double d, double w) {
        if (d <= 0.0 || w <= 0.0) {
            return d;
        }
        double s = 3.0 * (1.0 - smoothstep((d - 3.0) / 3.0));
        return d - w * Math.min(d, s);
    }

    static double softExcess(double x, double c) {
        return c <= 0.0 ? 0.0 : c * (1.0 - Math.exp(-x / c));
    }

    static {
        DIP_AXES = new int[][]{{4, 0}, {0, 4}, {4, 4}, {4, -4}};
        DIP_RING = new int[]{0, 4, 2, 7, 1, 5, 3, 6};
        TEX_WL = new double[]{40.0, 6.0, 12.0, 24.0};
        TEX_INV_WL = new double[TEX_WL.length];
        TEX_W = new double[]{0.8, 0.12, 0.4, 0.6};
        TEX_ST = new double[]{1.0, 2.0, 3.0, 2.0};
        TEX_RS = new double[TEX_ST.length];
        TEX_RS_INV_WL = new double[TEX_ST.length];
        TEX_INV_RS_WL = new double[TEX_ST.length];
        TEX_ROT = new double[]{0.61, -0.37, 1.13, 2.29};
        ROT_C = new double[TEX_ROT.length];
        ROT_S = new double[TEX_ROT.length];
        ORI_C = new double[8];
        ORI_S = new double[8];
        ORI_COS2 = Math.cos(Math.PI / 4.0);
        double s = 0.0;
        for (double w : TEX_W) {
            s += w * w;
        }
        TEX_NORM = 0.55 / (Math.sqrt(s) * 0.4416);
        for (int i = 0; i < TEX_ROT.length; ++i) {
            ROT_C[i] = Math.cos(TEX_ROT[i]);
            ROT_S[i] = Math.sin(TEX_ROT[i]);
            TEX_INV_WL[i] = 1.0 / TEX_WL[i];
            TEX_RS[i] = Math.sqrt(TEX_ST[i]);
            TEX_RS_INV_WL[i] = TEX_RS[i] / TEX_WL[i];
            TEX_INV_RS_WL[i] = 1.0 / (TEX_RS[i] * TEX_WL[i]);
        }
        for (int i = 0; i < 8; ++i) {
            ORI_C[i] = Math.cos((double) i * ORI_STEP);
            ORI_S[i] = Math.sin((double) i * ORI_STEP);
        }
    }

    public record Params(double flatMargin, double irregularity, double extraWidth, double blendMin, long seed) {
    }

    public static class Geometry {
        public final int[] boxes;
        public final int winX0;
        public final int winZ0;
        public final int winX1;
        public final int winZ1;
        public final int minX;
        public final int minZ;
        public final int maxX;
        public final int maxZ;
        public final double cx;
        public final double cz;
        public final double a;
        public final double rc;
        public final boolean longX;
        public final double[] bDir = new double[8];
        public double bBase;
        public double bMax;
        public int outMinX;
        public int outMinZ;
        public int outMaxX;
        public int outMaxZ;
        public final double detailBlocks;
        public final double roundBlocks;
        public final double scale;
        public final double flatScale;

        public Geometry(int[] boxes, int winX0, int winZ0, int winX1, int winZ1) {
            if (boxes.length == 0 || boxes.length % 4 != 0) {
                throw new IllegalArgumentException("boxes");
            }
            this.boxes = boxes;
            this.winX0 = winX0;
            this.winZ0 = winZ0;
            this.winX1 = winX1;
            this.winZ1 = winZ1;
            int x0 = Integer.MAX_VALUE;
            int z0 = Integer.MAX_VALUE;
            int x1 = Integer.MIN_VALUE;
            int z1 = Integer.MIN_VALUE;
            double halfSum = 0.0;
            double areaSum = 0.0;
            for (int i = 0; i < boxes.length; i += 4) {
                x0 = Math.min(x0, boxes[i]);
                z0 = Math.min(z0, boxes[i + 1]);
                x1 = Math.max(x1, boxes[i + 2]);
                z1 = Math.max(z1, boxes[i + 3]);
                double w = boxes[i + 2] - boxes[i];
                double d = boxes[i + 3] - boxes[i + 1];
                halfSum += w * d * Math.min(w, d) / 2.0;
                areaSum += w * d;
            }
            double meanHalf = areaSum > 0.0 ? halfSum / areaSum : 0.0;
            this.minX = x0;
            this.minZ = z0;
            this.maxX = x1;
            this.maxZ = z1;
            this.cx = (double) (x0 + x1) / 2.0;
            this.cz = (double) (z0 + z1) / 2.0;
            double hx = (double) (x1 - x0) / 2.0;
            double hz = (double) (z1 - z0) / 2.0;
            this.longX = hx >= hz;
            double hL = Math.max(hx, hz);
            double hS = Math.max(0.5, Math.min(hx, hz));
            double lambda = clamp((hL / hS - 1.0) / 2.0, 0.0, 1.0);
            this.a = lambda * (hL - hS);
            this.rc = Math.sqrt((hL - this.a) * (hL - this.a) + hS * hS);
            this.detailBlocks = clamp(Math.min(1.5 * meanHalf, 2.0 + 0.5 * this.rc), 3.0, 12.0);
            this.roundBlocks = Math.max(2.0, 0.25 * this.rc);
            this.scale = 0.55 + 0.35 * clamp((this.rc - 4.0) / 26.0, 0.0, 1.0);
            this.flatScale = 0.5 + 0.5 * clamp((this.rc - 4.0) / 16.0, 0.0, 1.0);
            this.outMinX = x0;
            this.outMinZ = z0;
            this.outMaxX = x1 - 1;
            this.outMaxZ = z1 - 1;
        }

        public double rhoCore(double ux, double uz) {
            double uL = Math.abs(this.longX ? ux : uz);
            double uS = Math.abs(this.longX ? uz : ux);
            if (this.rc * uL <= this.a * uS) {
                return this.rc / uS;
            }
            return this.a * uL + Math.sqrt(Math.max(0.0, this.rc * this.rc - this.a * this.a * uS * uS));
        }

        public int[] ringSample(int j, double flatMargin, double blendRadius) {
            double angle = (double) j * Math.PI / 4.0;
            double ux = Math.cos(angle);
            double uz = Math.sin(angle);
            double r = this.rhoCore(ux, uz) + this.flatScale * flatMargin + this.scale * blendRadius / 2.0;
            int x = Math.floorDiv((int) Math.floor(this.cx + r * ux), 4) * 4;
            int z = Math.floorDiv((int) Math.floor(this.cz + r * uz), 4) * 4;
            return new int[]{x, z};
        }

        public void setBlend(double groundY, int[] ringHeights, DoubleToIntFunction blendRadiusFor) {
            double mean = 0.0;
            double worst = 0.0;
            for (int j = 0; j < 8; ++j) {
                double d = Math.abs(groundY - (double) ringHeights[j]);
                this.bDir[j] = this.scale * (double) blendRadiusFor.applyAsInt(d);
                mean += d;
                worst = Math.max(worst, d);
            }
            mean /= 8.0;
            this.bBase = this.scale * (double) blendRadiusFor.applyAsInt((mean + worst) / 2.0);
            this.bMax = this.bBase;
            for (int j = 0; j < 8; ++j) {
                this.bMax = Math.max(this.bMax, 0.5 * this.bBase + 0.5 * this.bDir[j]);
            }
        }

        public static double reach(double b, double flatMargin, double irregularity, double extraWidth) {
            return flatMargin + b * (1.0 + 0.6 * irregularity) + irregularity * extraWidth + 1.0;
        }

        public void setBounds(double flatMargin, double irregularity, double extraWidth) {
            double reach = Geometry.reach(this.bMax, this.flatScale * flatMargin, irregularity, this.scale * extraWidth);
            double extLong = this.a + this.rc + reach;
            double extShort = this.rc + reach;
            double ex = this.longX ? extLong : extShort;
            double ez = this.longX ? extShort : extLong;
            this.outMinX = Math.max(this.winX0, (int) Math.floor(this.cx - ex));
            this.outMaxX = Math.min(this.winX1 - 1, (int) Math.ceil(this.cx + ex));
            this.outMinZ = Math.max(this.winZ0, (int) Math.floor(this.cz - ez));
            this.outMaxZ = Math.min(this.winZ1 - 1, (int) Math.ceil(this.cz + ez));
        }

        public boolean reaches(int cMinX, int cMinZ, int cMaxX, int cMaxZ) {
            return this.outMaxX >= cMinX && this.outMinX <= cMaxX && this.outMaxZ >= cMinZ && this.outMinZ <= cMaxZ;
        }

        public boolean contains(int x, int z) {
            return x >= this.outMinX && x <= this.outMaxX && z >= this.outMinZ && z <= this.outMaxZ;
        }
    }

    public static final class Column {
        private double ground;
        private double top;
        private double waterNoise;
        private double kMax;
        private double raise;
        private double lowerBy;
        private double raiseBed;
        private double lowerBed;
        private double sum8;
        private double gNum;
        private double gDen;
        private double lNum;
        private double lDen;
        private double aPad;
        private double aDet;
        private double slopeNum;
        private double dirC;
        private double dirS;
        private double smoothDetail;
        private double releaseNum;
        private double gentleNum;
        private double survival;
        private boolean inSite;
        private double sitePrecedence;
        private double siteG;
        private double siteW;
        private double siteL;
        private double siteKW;

        public void begin(double n, double v, double waterNoise) {
            this.ground = n;
            this.top = v;
            this.waterNoise = waterNoise;
            this.kMax = 0.0;
            this.raise = 0.0;
            this.lowerBy = 0.0;
            this.raiseBed = 0.0;
            this.lowerBed = 0.0;
            this.sum8 = 0.0;
            this.gNum = 0.0;
            this.gDen = 0.0;
            this.lNum = 0.0;
            this.lDen = 0.0;
            this.slopeNum = 0.0;
            this.dirC = 0.0;
            this.dirS = 0.0;
            this.smoothDetail = 0.0;
            this.releaseNum = 0.0;
            this.gentleNum = 0.0;
            this.survival = 1.0;
            this.inSite = false;
            this.aPad = Double.POSITIVE_INFINITY;
            this.aDet = 0.0;
        }

        public void begin(double n, double v) {
            this.begin(n, v, 0.5);
        }

        public void add(double t, double e, double h, double nS, double gSum, double w, double lowPass, double minG, double maxFillG) {
            this.add(t, e, h, nS, gSum, w, lowPass, 0.0, minG, maxFillG, 0.0, 0.0, 12.0, Double.POSITIVE_INFINITY, 1.0);
        }

        public void add(double t, double e, double h, double nS, double gSum, double w, double lowPass, double water, double minG, double maxFillG) {
            this.add(t, e, h, nS, gSum, w, lowPass, water, minG, maxFillG, 0.0, 0.0, 12.0, Double.POSITIVE_INFINITY, 1.0);
        }

        public void add(double t, double e, double h, double nS, double gSum, double w, double lowPass, double water, double minG, double maxFillG, double ux, double uz, double detailBlocks) {
            this.add(t, e, h, nS, gSum, w, lowPass, water, minG, maxFillG, ux, uz, detailBlocks, Double.POSITIVE_INFINITY, 1.0);
        }

        public void add(double t, double e, double h, double nS, double gSum, double w, double lowPass, double water, double minG, double maxFillG, double ux, double uz, double detailBlocks, double roundBlocks, double survival) {
            double gU = gSum / w;
            double dH = Math.abs(gU - lowPass);
            double span = Math.max(1.0, Math.max(e, 0.0) + h);
            double budget = clamp(2.0 * (1.0 - dH / (1.6 * span)), 0.12, 0.6);
            double c0 = budget * (0.2 + 0.2 * nS);
            double c1 = budget - c0;
            if (c0 * span > roundBlocks) {
                c0 = roundBlocks / span;
                budget = c0 + c1;
            }
            double v = 1.0 / (1.0 - budget * 0.5);
            double k = 1.0 - ease(t, c0, c1, v);
            double k2 = k * k;
            double k4 = k2 * k2;
            double k8 = k4 * k4;
            this.sum8 += k8;
            if (this.inSite) {
                this.siteG += k * gSum;
                this.siteW += k * w;
                this.siteL += k * w * lowPass;
                this.siteKW += k * k * w;
            } else {
                this.gNum += k * gSum;
                this.gDen += k * w;
                this.lNum += k * w * lowPass;
                this.lDen += k * w;
            }
            double ePos = Math.max(0.0, e);
            this.aPad = Math.min(this.aPad, ePos);
            double detail = (1.0 - smoothstep(ePos / detailBlocks)) * (1.0 - smoothstep((t - 0.6) * 2.5));
            this.aDet = Math.max(this.aDet, detail);
            double ramp = k8 * Math.min(1.5, dH * easeSlope(t, c0, c1, v) / span);
            this.slopeNum += ramp;
            this.dirC += ramp * (ux * ux - uz * uz);
            this.dirS += ramp * 2.0 * ux * uz;
            double gentle = gentleness(dH / span);
            this.gentleNum += k8 * gentle;
            if (t > 0.0 && water > 0.0) {
                this.survival = Math.min(this.survival, survival);
            }
            if (t > 0.0 && water > 0.0 && ePos > 0.0) {
                double edgeBlocks = 40.0 + 40.0 * gentle;
                double noiseMin = 0.15 + 0.25 * gentle;
                double presence = 2.5 + -1.75 * gentle;
                double edge = 1.0 - smoothstep(h / edgeBlocks);
                double start = smoothstep(t * 4.0);
                double shore = noiseMin + (1.0 - noiseMin) * smoothstep((this.waterNoise - 0.5) * 2.0 + 0.5);
                double r = 28.0 * edge * start * shore * smoothstep(water / presence);
                this.releaseNum += k8 * Math.min(r, ePos * 0.5);
            }
            this.kMax = Math.max(this.kMax, k);
            this.raise = Math.max(this.raise, k * (Math.max(this.top, maxFillG) - this.top));
            this.lowerBy = Math.max(this.lowerBy, k * (this.top - Math.min(this.top, minG)));
            this.raiseBed = Math.max(this.raiseBed, k * (Math.max(this.ground, maxFillG) - this.ground));
            this.lowerBed = Math.max(this.lowerBed, k * (this.ground - Math.min(this.ground, minG)));
        }

        public void beginSite(double precedence) {
            this.inSite = true;
            this.sitePrecedence = precedence;
            this.siteG = 0.0;
            this.siteW = 0.0;
            this.siteL = 0.0;
            this.siteKW = 0.0;
        }

        public void endSite() {
            if (!this.inSite) {
                return;
            }
            this.inSite = false;
            if (!(this.siteW > 0.0)) {
                return;
            }
            double f = this.sitePrecedence * (this.siteKW / this.siteW) / this.siteW;
            this.gNum += f * this.siteG;
            this.gDen += f * this.siteW;
            this.lNum += f * this.siteL;
            this.lDen += f * this.siteW;
        }

        public void textureDirection(double[] out) {
            out[0] = this.slopeNum > 0.0 ? this.dirC / this.slopeNum : 0.0;
            out[1] = this.slopeNum > 0.0 ? this.dirS / this.slopeNum : 0.0;
        }

        public boolean needsTexture() {
            return this.slopeNum > 0.0 && this.aDet < 1.0;
        }

        public double detailWeight() {
            if (this.sum8 <= 0.0) {
                return 0.0;
            }
            double influence = Math.min(1.0, Math.sqrt(Math.sqrt(Math.sqrt(this.sum8))));
            if (influence < 1.0E-4) {
                return 0.0;
            }
            double l = this.lNum / this.lDen;
            return this.weightOf(this.top + influence * (this.gNum / this.gDen - l) - this.aDet * (this.top - l));
        }

        private double weightOf(double translated) {
            if (this.aDet >= 1.0) {
                return 0.0;
            }
            return (1.0 - this.aDet) * clamp((Math.abs(translated - this.top) - 0.5) / 1.5, 0.0, 1.0);
        }

        public void detail(double smooth) {
            this.smoothDetail = smooth;
        }

        double releasedRaise(double d) {
            if (this.releaseNum <= 0.0 || this.survival <= 0.0 || d <= 0.0) {
                return d;
            }
            double released = release(d, this.releaseNum / this.sum8 * this.survival);
            double wet = this.ground < this.top - 0.01 ? smoothstep(this.top - this.ground) : 0.0;
            return snap(released, wet * this.gentleNum / this.sum8);
        }

        public double detailFactor() {
            return this.aDet;
        }

        public double releasedRaise() {
            if (this.sum8 <= 0.0) {
                return 0.0;
            }
            double influence = Math.min(1.0, Math.sqrt(Math.sqrt(Math.sqrt(this.sum8))));
            if (influence < 1.0E-4) {
                return 0.0;
            }
            double l = this.lNum / this.lDen;
            return this.releasedRaise(influence * (this.gNum / this.gDen - l) - this.aDet * (this.top - l));
        }

        public double closingWeight() {
            if (this.sum8 <= 0.0 || this.aDet >= 1.0) {
                return 0.0;
            }
            double influence = Math.min(1.0, Math.sqrt(Math.sqrt(Math.sqrt(this.sum8))));
            if (influence < 1.0E-4) {
                return 0.0;
            }
            double l = this.lNum / this.lDen;
            double move = influence * (this.gNum / this.gDen - l) - this.aDet * (this.top - l);
            return smoothstep((Math.abs(move) - 2.0) / 3.0);
        }

        public boolean finish(double seaLevel, double texture, double amplitude, double[] out) {
            double n = this.ground;
            double v = this.top;
            if (this.sum8 <= 0.0) {
                return false;
            }
            double influence = Math.min(1.0, Math.sqrt(Math.sqrt(Math.sqrt(this.sum8))));
            if (influence < 1.0E-4) {
                return false;
            }
            double g = this.gNum / this.gDen;
            double l = this.lNum / this.lDen;
            double sv = v + influence * (g - l) - this.aDet * (v - l);
            boolean padExact = this.aPad <= 0.0 && Math.abs(sv - g) < 0.001;
            if (!padExact) {
                sv = v + this.releasedRaise(sv - v);
            }
            double released = sv;
            if (amplitude != 0.0 && this.aDet < 1.0) {
                double ramp = this.slopeNum / this.sum8;
                sv += amplitude * texture * ramp * Math.min(1.0, Math.abs(sv - v) * 0.25) * (1.0 - this.aDet);
            }
            if (this.smoothDetail != 0.0) {
                sv += this.weightOf(released) * this.smoothDetail;
            }
            double lo = v - this.lowerBy / this.kMax;
            double hi = v + this.raise / this.kMax;
            if (sv > hi) {
                sv = hi + softExcess(sv - hi, Math.min(2.0, hi - v));
            } else if (sv < lo) {
                sv = lo - softExcess(lo - sv, Math.min(2.0, v - lo));
            }
            double guard = Math.min(n, seaLevel - 1.0);
            double s = sv < n ? Math.max(sv, guard) : sv;
            if (n < v - 0.01) {
                double d2 = sv - v;
                double wet = d2 >= 0.0 ? n + d2 + (v - n) * smoothstep(d2 / 3.0) : Math.max(n + d2, guard);
                s += (1.0 - this.aDet) * (wet - s);
                s = clamp(s, n - this.lowerBed / this.kMax, n + this.raiseBed / this.kMax);
            }
            double authority = padExact ? 1.0 : smoothstep((Math.abs(s - n) - 0.5) / 1.5);
            if (authority <= 0.0) {
                return false;
            }
            out[0] = s;
            out[1] = authority;
            return true;
        }
    }
}
