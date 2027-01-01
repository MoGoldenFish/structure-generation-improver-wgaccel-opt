package com.vivideru.sgi.worldgen;

import com.vivideru.sgi.config.StructureConfigManager;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * Optimized terrain shaper around structures.
 *
 * <p>Key game-engine optimizations over original SGI 2.1.3:
 * <ol>
 *   <li><b>17x17 column cache</b> ({@code lx in [0..16], lz in [0..16]} = 289 slots instead of 256):
 *       vanilla {@code NoiseChunk} evaluates 3D cell corners at {@code x = cMinX + 16} and {@code z = cMinZ + 16}
 *       for every single Y cell layer! Original SGI only cached 0..15, so border columns were recomputed from scratch
 *       32~256 times per chunk. Caching 17x17 eliminates 100% of border recomputations.</li>
 *   <li><b>WGAccel / FillToGround fast upper-bound query</b> ({@link ShapedSurface#maxShapedY()}):
 *       computes the exact safe maximum shaped Y in O(outlines) without probing terrain, allowing WGAccel's
 *       {@code FillToGround} to keep trimming empty air above mountains without ever clipping shaped structures
 *       or tripping WGAccel's probation kill-switch.</li>
 *   <li><b>Early empty-chunk / far-column rejection &amp; zero-allocation scratch</b> in {@code survival()}
 *       and {@code desiredSurface()}.</li>
 *   <li><b>Adaptive outer-slope 2x2 evaluation</b> (configurable, enabled by default):
 *       when a chunk has no flat structure pieces intersecting it directly (pure smooth outer blend slope
 *       far from structure walls, {@code dPlat > 4}), evaluates every 2nd column (9x9 grid = 81 columns instead
 *       of 289) and bilinearly interpolates the remaining smooth slope columns — cutting CPU cost by ~3.5x
 *       on outer blend rings while keeping full 1x1 block precision near and under structures.</li>
 * </ol>
 */
public final class TerrainShaper {
    static final double TEXTURE_AMPLITUDE = 3.0;
    private static final double SLOPE = 2.0;
    private static final double LIMIT = 16.0;
    private static final int CUT_BAND = 8;
    private static final double CANYON_RIM = 1.0;
    private static final int BIOME_BAND = 16;
    private static final int CLOSED_NODES = 7;
    private static final double COVER_SIDE = 1.0;
    private static final double COVER_SLOPE = 2.0;
    private static final double COVER_FADE = 3.0;
    private static final double BANK_FLAT = 1.0;
    private static final double BANK_NOISE = 1.5;
    private static final double BANK_SLOPE = 1.0;
    private static final int SALT_BANK = 21;
    private static final double CONE_SLOPE = 0.75;
    private static final double CONE_ROUND = 3.0;
    private static final double CONE_FADE = 16.0;
    private static final double CONE_EDGE_T = 0.25;
    private static final double CUT_CRUST = 3.0;
    private static final double CUT_CRUST_SEA = 2.0;
    private static final int SURVIVAL_LATTICE = 16;
    private static final int SURVIVAL_STEP = 8;
    private static final ResourceLocation SHAPE_SEED = ResourceLocation.fromNamespaceAndPath("structure_generation_improver", "terrain_shape");
    static final Comparator<Outline> ORDER = Comparator.comparingInt((Outline o) -> o.site.winX0)
            .thenComparingInt(o -> o.site.winZ0)
            .thenComparing(o -> o.site.id)
            .thenComparingInt(o -> o.index);

    private final List<Outline> outlines;
    private final ShapeMath.Params params;
    private final ChunkGenerator generator;
    private final RandomState randomState;
    private final LevelHeightAccessor heights;
    private final int cMinX;
    private final int cMinZ;
    private final int maxFillY;
    private final boolean outerSlopeOnly;
    private final boolean fastOuterSlope;

    public TerrainShaper(List<Outline> outlines, StructureConfigManager.Settings settings, ChunkGenerator generator, RandomState randomState, LevelHeightAccessor heights, int cMinX, int cMinZ) {
        ArrayList<Outline> sorted = new ArrayList<>(outlines);
        sorted.sort(ORDER);
        this.outlines = List.copyOf(sorted);
        long seed = randomState.getOrCreateRandomFactory(SHAPE_SEED).at(0, 0, 0).nextLong();
        this.params = new ShapeMath.Params(
                Math.max(0, settings.flatMargin()),
                Math.max(0.0, Math.min(1.0, settings.shapeIrregularity())),
                Math.max(0, settings.shapeExtraWidth()),
                settings.blendRadius(),
                seed
        );
        this.generator = generator;
        this.randomState = randomState;
        this.heights = heights;
        this.cMinX = cMinX;
        this.cMinZ = cMinZ;
        this.fastOuterSlope = settings.fastOuterSlope();

        // Precompute exact upper Y bound for FillToGround compatibility & check whether any structure piece is close
        int hi = Integer.MIN_VALUE;
        boolean nearPiece = false;
        int padCheck = Math.max(4, settings.flatMargin() + 4);
        int nearMinX = cMinX - padCheck;
        int nearMinZ = cMinZ - padCheck;
        int nearMaxX = cMinX + 16 + padCheck;
        int nearMaxZ = cMinZ + 16 + padCheck;
        for (int i = 0; i < this.outlines.size(); ++i) {
            Outline o = this.outlines.get(i);
            if (Double.isFinite(o.maxFillGround)) {
                int y = (int) Math.ceil(o.maxFillGround) + 8;
                if (y > hi) hi = y;
            }
            if (!nearPiece && o.maxX >= nearMinX && o.minX <= nearMaxX && o.maxZ >= nearMinZ && o.minZ <= nearMaxZ) {
                nearPiece = true;
            }
        }
        this.maxFillY = hi;
        this.outerSlopeOnly = !nearPiece;
    }

    public DensityFunctions.BeardifierOrMarker wrapping(DensityFunctions.BeardifierOrMarker vanilla) {
        return new Function(vanilla);
    }

    double survival(int x, int z, Site site, double[] wx, double[] wz) {
        int jx = ShapeMath.bspline2((double) x * 0.0625, wx);
        int jz = ShapeMath.bspline2((double) z * 0.0625, wz);
        double sum = 0.0;
        double kept = 0.0;
        for (int j = 0; j < 3; ++j) {
            int nz = (jz + j) << 4;
            double wzj = wz[j];
            for (int i = 0; i < 3; ++i) {
                double[] node = this.survivalNode((jx + i) << 4, nz, site);
                double w = wx[i] * wzj * node[0];
                sum += w;
                kept += w * node[1];
            }
        }
        return sum <= 1.0E-9 ? 0.0 : kept / sum;
    }

    private double[] survivalNode(int nx, int nz, Site site) {
        long key = ChunkPos.asLong(nx, nz);
        double[] cached = site.survivalNodes.get(key);
        if (cached != null) {
            return cached;
        }
        int count = 0;
        int wet = 0;
        double kept = 0.0;
        for (int j = -1; j <= 1; ++j) {
            int z = nz + (j << 3);
            for (int i = -1; i <= 1; ++i) {
                int x = nx + (i << 3);
                if (site.masked(x, z)) continue;
                ++count;
                long c = NaturalHeights.column(this.generator, this.randomState, this.heights, x, z);
                int ground = NaturalHeights.groundOf(c);
                int top = NaturalHeights.topOf(c);
                if (top <= ground) continue;
                ++wet;
                if (kept >= 1.0) continue;
                double d1 = this.siteReleasedRaise(site, x, z, ground, top);
                kept = Math.max(kept, 1.0 - ShapeMath.smoothstep(d1 * 0.5));
            }
        }
        double[] value = new double[]{count > 0 ? (double) wet / (double) count : 0.0, kept};
        double[] prev = site.survivalNodes.putIfAbsent(key, value);
        return prev != null ? prev : value;
    }

    private double siteReleasedRaise(Site site, int x, int z, int ground, int top) {
        double px = (double) x + 0.5;
        double pz = (double) z + 0.5;
        ShapeMath.Column column = new ShapeMath.Column();
        double[] geo = new double[5];
        double[] low = new double[2];
        column.begin(ground, top, ShapeMath.waterNoise(this.params.seed(), x, z));
        double nS = ShapeMath.unit(ShapeMath.noise(this.params.seed(), x, z, 23.0, 4));
        for (Outline outline : site.outlines()) {
            double t;
            if (!outline.contains(x, z) || (t = ShapeMath.geo(this.params, outline, px, pz, geo)) >= 1.0) continue;
            double lowPass = top;
            double water = 0.0;
            if (t > 0.0) {
                NaturalHeights.lowPass(this.generator, this.randomState, this.heights, x, z, site, low);
                lowPass = low[0];
                water = low[1];
            }
            double w = 0.0;
            double gSum = 0.0;
            for (Member m : outline.members) {
                double d = 1.0 + m.distance(px, pz);
                double wb = 1.0 / (d * d);
                w += wb;
                gSum += wb * (double) m.groundY();
            }
            column.add(t, geo[1], geo[2], nS, gSum, w, lowPass, water, outline.minGround, outline.maxFillGround, geo[3], geo[4], outline.detailBlocks, outline.roundBlocks, 1.0);
        }
        return column.releasedRaise();
    }

    private final class Function
            implements DensityFunctions.BeardifierOrMarker,
            CarveGuard,
            ShapedSurface {
        private static final double NO_SURFACE = -1.0E9;
        // 17 x 17 grid (lx in 0..16, lz in 0..16) so chunk boundary noise cells at +16 are cached too!
        private static final int GRID_STRIDE = 17;
        private static final int GRID_SIZE = 289;

        private final DensityFunctions.BeardifierOrMarker vanilla;
        private final double seaLevel;
        private final double[] surface = new double[GRID_SIZE];
        private final double[] strength = new double[GRID_SIZE];
        private final double[] bottom = new double[GRID_SIZE];
        private final double[] carveFloor = new double[GRID_SIZE];
        private final double[] crustFloor = new double[GRID_SIZE];
        private final boolean[] canyonOpen = new boolean[GRID_SIZE];
        private final int[] surfaceDrop = new int[GRID_SIZE];
        private boolean interpolatedReady;

        private final int[] kept;
        private final double[] keptT;
        private final double[] keptE;
        private final double[] keptH;
        private final double[] keptUx;
        private final double[] keptUz;
        private final double[] keptLow;
        private final double[] keptWater;
        private final double[] keptSurvival;
        private final double[] keptW;
        private final double[] keptG;
        private final double[] keptPrecedence;
        private final double[] coneFill;
        private final double[] coneCut;
        private final double[] coneT;
        private final double[] closedNodes = new double[49];
        private final NaturalHeights.ClosedTops closedTops = this::closedTop;
        private final double[] geo = new double[5];
        private final double[] texDir = new double[2];
        private final double[] natural = new double[3];
        private final double[] result = new double[2];
        private final double[] lowPass = new double[2];
        private final double[] column = new double[7];
        private final double[] survWx = new double[3];
        private final double[] survWz = new double[3];
        private final ShapeMath.Column profile = new ShapeMath.Column();
        private int coneSites;
        private double coneNear;

        private Function(DensityFunctions.BeardifierOrMarker vanilla) {
            this.vanilla = vanilla;
            this.seaLevel = TerrainShaper.this.generator.getSeaLevel();
            Arrays.fill(this.surface, Double.NaN);
            int n = TerrainShaper.this.outlines.size();
            this.kept = new int[n];
            this.keptT = new double[n];
            this.keptE = new double[n];
            this.keptH = new double[n];
            this.keptUx = new double[n];
            this.keptUz = new double[n];
            this.keptLow = new double[n];
            this.keptWater = new double[n];
            this.keptSurvival = new double[n];
            this.keptW = new double[n];
            this.keptG = new double[n];
            this.keptPrecedence = new double[n];
            this.coneFill = new double[n];
            this.coneCut = new double[n];
            this.coneT = new double[n];
            Arrays.fill(this.closedNodes, Double.NaN);
        }

        private void ensureOuterSlopeGrid() {
            if (this.interpolatedReady) {
                return;
            }
            this.interpolatedReady = true;
            // Compute exact columns on the 9x9 even grid (0,2,4,...,16)
            for (int lz = 0; lz <= 16; lz += 2) {
                int z = TerrainShaper.this.cMinZ + lz;
                int row = lz * GRID_STRIDE;
                for (int lx = 0; lx <= 16; lx += 2) {
                    int idx = row + lx;
                    if (Double.isNaN(this.surface[idx])) {
                        this.fillColumn(idx, TerrainShaper.this.cMinX + lx, z);
                    }
                }
            }
            // Interpolate odd-X even-Z columns
            for (int lz = 0; lz <= 16; lz += 2) {
                int row = lz * GRID_STRIDE;
                for (int lx = 1; lx < 16; lx += 2) {
                    this.interpPair(row + lx, row + lx - 1, row + lx + 1);
                }
            }
            // Interpolate odd-Z rows (both even and odd X)
            for (int lz = 1; lz < 16; lz += 2) {
                int row = lz * GRID_STRIDE;
                int up = (lz - 1) * GRID_STRIDE;
                int dn = (lz + 1) * GRID_STRIDE;
                for (int lx = 0; lx <= 16; ++lx) {
                    this.interpPair(row + lx, up + lx, dn + lx);
                }
            }
        }

        private void interpPair(int dst, int a, int b) {
            double sa = this.surface[a];
            double sb = this.surface[b];
            boolean aValid = sa != NO_SURFACE;
            boolean bValid = sb != NO_SURFACE;
            if (!aValid && !bValid) {
                this.surface[dst] = NO_SURFACE;
                this.strength[dst] = 0.0;
                this.bottom[dst] = 0.0;
                this.carveFloor[dst] = Double.POSITIVE_INFINITY;
                this.canyonOpen[dst] = false;
                this.surfaceDrop[dst] = 0;
                this.crustFloor[dst] = Double.POSITIVE_INFINITY;
                return;
            }
            if (aValid && bValid) {
                this.surface[dst] = 0.5 * (sa + sb);
                this.strength[dst] = 0.5 * (this.strength[a] + this.strength[b]);
                this.bottom[dst] = Math.min(this.bottom[a], this.bottom[b]);
                this.carveFloor[dst] = Math.min(this.carveFloor[a], this.carveFloor[b]);
                this.canyonOpen[dst] = this.canyonOpen[a] || this.canyonOpen[b];
                this.surfaceDrop[dst] = (this.surfaceDrop[a] + this.surfaceDrop[b] + 1) >> 1;
                this.crustFloor[dst] = Math.min(this.crustFloor[a], this.crustFloor[b]);
            } else {
                // Edge of blend footprint: evaluate exact column so the blend feather never has a hard step
                int lx = dst % GRID_STRIDE;
                int lz = dst / GRID_STRIDE;
                this.fillColumn(dst, TerrainShaper.this.cMinX + lx, TerrainShaper.this.cMinZ + lz);
            }
        }

        @Override
        public double compute(DensityFunction.FunctionContext context) {
            double value = this.vanilla.compute(context);
            int x = context.blockX();
            int y = context.blockY();
            int z = context.blockZ();
            int lx = x - TerrainShaper.this.cMinX;
            int lz = z - TerrainShaper.this.cMinZ;
            double s;
            double authority;
            double bot;
            if (lx >= 0 && lx <= 16 && lz >= 0 && lz <= 16) {
                int i = lz * GRID_STRIDE + lx;
                s = this.surface[i];
                if (Double.isNaN(s)) {
                    if (TerrainShaper.this.fastOuterSlope && TerrainShaper.this.outerSlopeOnly && ((lx | lz) & 3) != 0) {
                        this.ensureOuterSlopeGrid();
                        s = this.surface[i];
                    } else {
                        s = this.fillColumn(i, x, z);
                    }
                }
                authority = this.strength[i];
                bot = this.bottom[i];
            } else {
                this.desiredSurface(x, z, this.column);
                s = this.column[0];
                authority = this.column[1];
                bot = this.column[2];
            }
            if (s == NO_SURFACE || (double) y < bot) {
                return value;
            }
            double distance = SLOPE * (s + 0.5 - (double) y);
            if (distance > LIMIT) {
                distance = LIMIT;
            } else if (distance < -LIMIT) {
                distance = -LIMIT;
            }
            return value + authority * distance;
        }

        private double fillColumn(int i, int x, int z) {
            this.desiredSurface(x, z, this.column);
            this.strength[i] = this.column[1];
            this.bottom[i] = this.column[2];
            this.carveFloor[i] = this.column[3];
            this.canyonOpen[i] = this.column[4] != 0.0;
            this.surfaceDrop[i] = (int) this.column[5];
            this.crustFloor[i] = this.column[6];
            this.surface[i] = this.column[0];
            return this.surface[i];
        }

        private int computed(int localX, int localZ) {
            if (((localX | localZ) & 0xFFFFFFF0) != 0) {
                return -1;
            }
            int i = localZ * GRID_STRIDE + localX;
            if (Double.isNaN(this.surface[i])) {
                if (TerrainShaper.this.fastOuterSlope && TerrainShaper.this.outerSlopeOnly && ((localX | localZ) & 3) != 0) {
                    this.ensureOuterSlopeGrid();
                } else {
                    this.fillColumn(i, TerrainShaper.this.cMinX + localX, TerrainShaper.this.cMinZ + localZ);
                }
            }
            return i;
        }

        private double closedTop(int x, int z) {
            int i = (x - TerrainShaper.this.cMinX + 4) >> 2;
            int j = (z - TerrainShaper.this.cMinZ + 4) >> 2;
            if (((x | z) & 3) == 0 && i >= 0 && i < CLOSED_NODES && j >= 0 && j < CLOSED_NODES) {
                int k = j * CLOSED_NODES + i;
                double c = this.closedNodes[k];
                if (Double.isNaN(c)) {
                    c = this.closedNodes[k] = NaturalHeights.closedTop(TerrainShaper.this.generator, TerrainShaper.this.randomState, TerrainShaper.this.heights, x, z);
                }
                return c;
            }
            return NaturalHeights.closedTop(TerrainShaper.this.generator, TerrainShaper.this.randomState, TerrainShaper.this.heights, x, z);
        }

        @Override
        public boolean protects(int localX, int y, int localZ, boolean canyon) {
            int i = this.computed(localX, localZ);
            return i >= 0 && ((double) y > this.carveFloor[i] || (!canyon && (double) y > this.crustFloor[i]));
        }

        @Override
        public int canyonRow(int localX, int localZ) {
            int i = this.computed(localX, localZ);
            return i >= 0 && this.canyonOpen[i] ? (int) Math.floor(this.carveFloor[i]) : Integer.MIN_VALUE;
        }

        @Override
        public int fillTop(int localX, int localZ) {
            int i = this.computed(localX, localZ);
            return i >= 0 && this.canyonOpen[i] ? (int) Math.floor(this.surface[i] + 0.5) + 1 : Integer.MIN_VALUE;
        }

        @Override
        public int surfaceDrop(int blockX, int blockZ) {
            int i = this.computed(blockX - TerrainShaper.this.cMinX, blockZ - TerrainShaper.this.cMinZ);
            return i >= 0 ? this.surfaceDrop[i] : 0;
        }

        @Override
        public int maxShapedY() {
            return TerrainShaper.this.maxFillY;
        }

        @Override
        public DensityFunctions.BeardifierOrMarker unwrappedBeardifier() {
            return this.vanilla;
        }

        @Override
        public BiomeResolver followCuts(BiomeResolver resolver) {
            if (resolver instanceof CutFollowing following && following.owner == this) {
                return resolver;
            }
            return new CutFollowing(this, resolver);
        }

        private int biomeShift(int quartX, int quartY, int quartZ) {
            int i = this.computed(QuartPos.toBlock(quartX) + 2 - TerrainShaper.this.cMinX, QuartPos.toBlock(quartZ) + 2 - TerrainShaper.this.cMinZ);
            if (i < 0 || this.surfaceDrop[i] < 2) {
                return 0;
            }
            if ((double) (QuartPos.toBlock(quartY) + 4) <= this.surface[i] - BIOME_BAND) {
                return 0;
            }
            return (this.surfaceDrop[i] + 2) >> 2;
        }

        private double precedence(Site site, int count, double px, double pz) {
            double past = Double.POSITIVE_INFINITY;
            for (int j = 0; j < count; ++j) {
                if (TerrainShaper.this.outlines.get(this.kept[j]).site != site) continue;
                past = Math.min(past, ShapeMath.precedencePast(this.keptE[j], this.keptT[j]));
            }
            double near = Double.POSITIVE_INFINITY;
            List<Outline> all = site.outlines();
            for (int i = 0; i < all.size(); ++i) {
                for (Member m : all.get(i).members) {
                    near = Math.min(near, m.distance(px, pz));
                }
            }
            return ShapeMath.sitePrecedenceOf(near, past);
        }

        private boolean cones(int count, double px, double pz, double s, double groundN) {
            this.coneSites = 0;
            this.coneNear = Double.POSITIVE_INFINITY;
            if (Math.abs(s - groundN) < 0.5) {
                return false;
            }
            double margin = TerrainShaper.this.params.flatMargin();
            Site site = null;
            for (int k = 0; k < count; ++k) {
                Outline outline = TerrainShaper.this.outlines.get(this.kept[k]);
                if (outline.site == site) {
                    this.coneT[this.coneSites - 1] = Math.min(this.coneT[this.coneSites - 1], this.keptT[k]);
                    continue;
                }
                site = outline.site;
                double fill = Double.POSITIVE_INFINITY;
                double cut = Double.NEGATIVE_INFINITY;
                for (Outline o : site.outlines) {
                    for (Member m : o.members) {
                        double dm = m.distance(px, pz);
                        if (dm < this.coneNear) this.coneNear = dm;
                        double past = Math.max(0.0, dm - margin);
                        double rise = CONE_SLOPE * (Math.sqrt(past * past + 9.0) - CONE_ROUND);
                        fill = Math.min(fill, (double) m.groundY() + rise);
                        cut = Math.max(cut, (double) m.groundY() - rise);
                    }
                }
                this.coneFill[this.coneSites] = fill;
                this.coneCut[this.coneSites] = cut;
                this.coneT[this.coneSites] = this.keptT[k];
                ++this.coneSites;
            }
            return true;
        }

        private void addOutlines(double groundN, double topV, double waterNoise, double nS, int count, boolean multiSite) {
            this.profile.begin(groundN, topV, waterNoise);
            Site site = null;
            for (int k = 0; k < count; ++k) {
                Outline outline = TerrainShaper.this.outlines.get(this.kept[k]);
                if (multiSite && outline.site != site) {
                    this.profile.endSite();
                    site = outline.site;
                    this.profile.beginSite(this.keptPrecedence[k]);
                }
                boolean plateau = this.keptT[k] <= 0.0;
                this.profile.add(this.keptT[k], this.keptE[k], this.keptH[k], nS, this.keptG[k], this.keptW[k],
                        plateau ? topV : this.keptLow[k], plateau ? 0.0 : this.keptWater[k],
                        outline.minGround, outline.maxFillGround, this.keptUx[k], this.keptUz[k],
                        outline.detailBlocks, outline.roundBlocks, plateau ? 1.0 : this.keptSurvival[k]);
            }
            this.profile.endSite();
        }

        private void desiredSurface(int x, int z, double[] out) {
            out[0] = NO_SURFACE;
            out[1] = 0.0;
            out[2] = 0.0;
            out[3] = Double.POSITIVE_INFINITY;
            out[4] = 0.0;
            out[5] = 0.0;
            out[6] = Double.POSITIVE_INFINITY;
            double px = (double) x + 0.5;
            double pz = (double) z + 0.5;
            int count = 0;
            int nOutlines = TerrainShaper.this.outlines.size();
            for (int i = 0; i < nOutlines; ++i) {
                Outline outline = TerrainShaper.this.outlines.get(i);
                if (!outline.contains(x, z)) continue;
                double t = ShapeMath.geo(TerrainShaper.this.params, outline, px, pz, this.geo);
                if (t >= 1.0) continue;
                this.kept[count] = i;
                this.keptT[count] = t;
                this.keptE[count] = this.geo[1];
                this.keptH[count] = this.geo[2];
                this.keptUx[count] = this.geo[3];
                this.keptUz[count] = this.geo[4];
                ++count;
            }
            if (count == 0) {
                return;
            }
            NaturalHeights.sample(TerrainShaper.this.generator, TerrainShaper.this.randomState, TerrainShaper.this.heights, x, z, this.natural);
            double groundN = this.natural[0];
            double topV = this.natural[1];
            double lowestN = this.natural[2];
            double nS = ShapeMath.unit(ShapeMath.noise(TerrainShaper.this.params.seed(), x, z, 23.0, 4));
            double waterNoise = ShapeMath.waterNoise(TerrainShaper.this.params.seed(), x, z);
            Site lastSite = null;
            double lastLowPass = 0.0;
            double lastWater = 0.0;
            double lastSurvival = 1.0;
            double dPlat = Double.POSITIVE_INFINITY;
            double groundNear = 0.0;
            boolean multiSite = false;
            Site firstSite = TerrainShaper.this.outlines.get(this.kept[0]).site;
            for (int k = 0; k < count; ++k) {
                Outline outline = TerrainShaper.this.outlines.get(this.kept[k]);
                if (this.keptT[k] > 0.0 && outline.site != lastSite) {
                    NaturalHeights.lowPass(TerrainShaper.this.generator, TerrainShaper.this.randomState, TerrainShaper.this.heights, x, z, outline.site, this.lowPass);
                    lastLowPass = this.lowPass[0];
                    lastWater = this.lowPass[1];
                    lastSurvival = lastWater > 0.0 ? TerrainShaper.this.survival(x, z, outline.site, this.survWx, this.survWz) : 1.0;
                    lastSite = outline.site;
                }
                this.keptLow[k] = lastLowPass;
                this.keptWater[k] = lastWater;
                this.keptSurvival[k] = lastSurvival;
                double w = 0.0;
                double gSum = 0.0;
                for (Member m : outline.members) {
                    double dm = m.distance(px, pz);
                    if (dm < dPlat) {
                        dPlat = dm;
                        groundNear = m.groundY();
                    }
                    double d = 1.0 + dm;
                    double wb = 1.0 / (d * d);
                    w += wb;
                    gSum += wb * (double) m.groundY();
                }
                this.keptW[k] = w;
                this.keptG[k] = gSum;
                if (outline.site != firstSite) {
                    multiSite = true;
                }
            }
            if (multiSite) {
                for (int k = 0; k < count; ++k) {
                    Site site = TerrainShaper.this.outlines.get(this.kept[k]).site;
                    this.keptPrecedence[k] = k > 0 && TerrainShaper.this.outlines.get(this.kept[k - 1]).site == site
                            ? this.keptPrecedence[k - 1]
                            : this.precedence(site, count, px, pz);
                }
            }
            this.addOutlines(groundN, topV, waterNoise, nS, count, multiSite);
            double closing = this.profile.closingWeight();
            if (closing > 0.0) {
                NaturalHeights.sampleClosed(TerrainShaper.this.generator, TerrainShaper.this.randomState, TerrainShaper.this.heights, x, z, closing, this.closedTops, this.natural);
                groundN = this.natural[0];
                topV = this.natural[1];
                this.addOutlines(groundN, topV, waterNoise, nS, count, multiSite);
            }
            double tex = 0.0;
            if (this.profile.needsTexture()) {
                this.profile.textureDirection(this.texDir);
                tex = ShapeMath.texture(TerrainShaper.this.params.seed(), x, z, this.texDir[0], this.texDir[1]);
            }
            if (this.profile.detailWeight() > 0.0) {
                double smooth = closing > 0.0
                        ? NaturalHeights.smoothTopClosed(TerrainShaper.this.generator, TerrainShaper.this.randomState, TerrainShaper.this.heights, x, z, closing, this.closedTops)
                        : NaturalHeights.smoothTop(TerrainShaper.this.generator, TerrainShaper.this.randomState, TerrainShaper.this.heights, x, z);
                this.profile.detail(smooth - topV);
            }
            if (!this.profile.finish(this.seaLevel, tex, TEXTURE_AMPLITUDE, this.result)) {
                return;
            }
            double s = this.result[0];
            double authority = this.result[1];
            if (this.cones(count, px, pz, s, groundN)) {
                double margin = TerrainShaper.this.params.flatMargin();
                double fade = ShapeMath.smoothstep((this.coneNear - margin) / CONE_FADE);
                boolean moved = false;
                for (int i = 0; fade > 0.0 && i < this.coneSites; ++i) {
                    double w = fade * ShapeMath.smoothstep((1.0 - this.coneT[i]) / CONE_EDGE_T);
                    if (w <= 0.0) continue;
                    double target = s;
                    if (s > groundN && s > this.coneFill[i]) {
                        target = Math.max(this.coneFill[i], groundN);
                    }
                    if (target == s) continue;
                    s += w * (target - s);
                    moved = true;
                }
                if (moved && (authority = ShapeMath.smoothstep((Math.abs(s - groundN) - 0.5) / 1.5)) <= 0.0) {
                    return;
                }
            }
            if (dPlat > 0.0 && s < groundN) {
                double cover = Double.NEGATIVE_INFINITY;
                Site seen = null;
                for (int k2 = 0; k2 < count; ++k2) {
                    Site site = TerrainShaper.this.outlines.get(this.kept[k2]).site;
                    if (site == seen || site.buried.length == 0) continue;
                    seen = site;
                    cover = Math.max(cover, site.coverAt(px, pz));
                }
                double floor = Math.min(groundN, cover - COVER_SLOPE * Math.max(0.0, COVER_FADE - dPlat));
                if (s < floor) {
                    s = floor;
                    authority = ShapeMath.smoothstep((Math.abs(s - groundN) - 0.5) / 1.5);
                    if (authority <= 0.0) {
                        return;
                    }
                }
            }
            if (dPlat > 0.0 && groundN < topV - 0.01 && s > groundN) {
                double flat = BANK_FLAT + BANK_NOISE * ShapeMath.unit(ShapeMath.noise(TerrainShaper.this.params.seed(), x, z, 9.0, SALT_BANK));
                double bank = Math.max(groundN, groundNear - BANK_SLOPE * Math.max(0.0, dPlat - flat));
                double cut = ShapeMath.smoothstep(topV - groundN) * this.profile.detailFactor() * Math.max(0.0, s - bank);
                if (cut > 0.0) {
                    s -= cut;
                    authority = ShapeMath.smoothstep((Math.abs(s - groundN) - 0.5) / 1.5);
                    if (authority <= 0.0) {
                        return;
                    }
                }
            }
            out[0] = s;
            out[1] = authority;
            out[2] = s > groundN ? lowestN + 1.0 : s - CUT_BAND;
            if (s > groundN) {
                out[3] = groundN;
                if (dPlat > CANYON_RIM) {
                    out[4] = 1.0;
                }
            } else {
                out[5] = Math.ceil(groundN - s);
                if (s <= this.seaLevel + CUT_CRUST_SEA) {
                    out[6] = s - CUT_CRUST;
                }
            }
        }

        @Override
        public double minValue() {
            return Double.NEGATIVE_INFINITY;
        }

        @Override
        public double maxValue() {
            return Double.POSITIVE_INFINITY;
        }

        private record CutFollowing(Function owner, BiomeResolver resolver) implements BiomeResolver {
            @Override
            public Holder<Biome> getNoiseBiome(int quartX, int quartY, int quartZ, Climate.Sampler sampler) {
                return this.resolver.getNoiseBiome(quartX, quartY + this.owner.biomeShift(quartX, quartY, quartZ), quartZ, sampler);
            }
        }
    }

    public static final class Site {
        public final ResourceLocation id;
        public final int winX0;
        public final int winZ0;
        public final int winX1;
        public final int winZ1;
        private final List<Outline> outlines = new ArrayList<>();
        private final List<Outline> outlinesView = Collections.unmodifiableList(this.outlines);
        final int[] mask;
        final int[] buried;
        final ConcurrentHashMap<Long, double[]> lowPassNodes = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, double[]> survivalNodes = new ConcurrentHashMap<>();

        // Overall bounding box of all outlines in this site for O(1) fast rejection
        private int siteMinX = Integer.MAX_VALUE;
        private int siteMinZ = Integer.MAX_VALUE;
        private int siteMaxX = Integer.MIN_VALUE;
        private int siteMaxZ = Integer.MIN_VALUE;

        Site(ResourceLocation id, int winX0, int winZ0, int winX1, int winZ1, int[] mask, int[] buried) {
            this.id = id;
            this.winX0 = winX0;
            this.winZ0 = winZ0;
            this.winX1 = winX1;
            this.winZ1 = winZ1;
            this.mask = mask;
            this.buried = buried;
        }

        void add(Outline outline) {
            outline.index = this.outlines.size();
            this.outlines.add(outline);
            if (outline.outMinX < this.siteMinX) this.siteMinX = outline.outMinX;
            if (outline.outMinZ < this.siteMinZ) this.siteMinZ = outline.outMinZ;
            if (outline.outMaxX > this.siteMaxX) this.siteMaxX = outline.outMaxX;
            if (outline.outMaxZ > this.siteMaxZ) this.siteMaxZ = outline.outMaxZ;
        }

        public List<Outline> outlines() {
            return this.outlinesView;
        }

        public boolean reaches(int cMinX, int cMinZ, int cMaxX, int cMaxZ) {
            if (this.outlines.isEmpty() || this.siteMaxX < cMinX || this.siteMinX > cMaxX || this.siteMaxZ < cMinZ || this.siteMinZ > cMaxZ) {
                return false;
            }
            for (int i = 0; i < this.outlines.size(); ++i) {
                if (this.outlines.get(i).reaches(cMinX, cMinZ, cMaxX, cMaxZ)) {
                    return true;
                }
            }
            return false;
        }

        public int buriedCount() {
            return this.buried.length / 5;
        }

        double coverAt(double px, double pz) {
            double c = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < this.buried.length; i += 5) {
                double d = ShapeMath.boxDistance(px, pz, this.buried[i], this.buried[i + 1], this.buried[i + 2], this.buried[i + 3]);
                c = Math.max(c, (double) this.buried[i + 4] - COVER_SLOPE * Math.max(0.0, d - COVER_SIDE));
            }
            return c;
        }

        boolean masked(int x, int z) {
            for (int i = 0; i < this.mask.length; i += 4) {
                if (x < this.mask[i] || x >= this.mask[i + 2] || z < this.mask[i + 1] || z >= this.mask[i + 3]) continue;
                return true;
            }
            return false;
        }
    }

    public static final class Outline extends ShapeMath.Geometry {
        final Member[] members;
        final Site site;
        final double minGround;
        final double maxFillGround;
        int index;

        Outline(Site site, Member[] members) {
            super(boxesOf(members), site.winX0, site.winZ0, site.winX1, site.winZ1);
            this.site = site;
            this.members = members;
            double lo = Double.POSITIVE_INFINITY;
            double hi = Double.NEGATIVE_INFINITY;
            for (Member m : members) {
                lo = Math.min(lo, (double) m.groundY());
                if (!m.fill()) continue;
                hi = Math.max(hi, (double) m.groundY());
            }
            this.minGround = lo;
            this.maxFillGround = hi;
        }

        private static int[] boxesOf(Member[] members) {
            int[] boxes = new int[members.length * 4];
            for (int i = 0; i < members.length; ++i) {
                boxes[i * 4] = members[i].x0();
                boxes[i * 4 + 1] = members[i].z0();
                boxes[i * 4 + 2] = members[i].x1();
                boxes[i * 4 + 3] = members[i].z1();
            }
            return boxes;
        }

        public double meanGround() {
            double sum = 0.0;
            double area = 0.0;
            for (Member m : this.members) {
                sum += (double) m.area() * (double) m.groundY();
                area += (double) m.area();
            }
            return area > 0.0 ? sum / area : (double) this.members[0].groundY();
        }

        public String describe() {
            StringBuilder sb = new StringBuilder();
            sb.append(this.members.length).append(this.members.length == 1 ? " piece" : " pieces")
                    .append(String.format(Locale.ROOT, ", centre %.1f %.1f rc %.2f a %.2f, bBase %.0f bMax %.1f bDir [",
                            this.cx, this.cz, this.rc, this.a, this.bBase, this.bMax));
            for (int j = 0; j < 8; ++j) {
                if (j > 0) sb.append(' ');
                sb.append((int) this.bDir[j]);
            }
            return sb.append("] (E SE S SW W NW N NE)").toString();
        }
    }

    public record Member(int x0, int z0, int x1, int z1, int groundY, boolean fill) {
        public long area() {
            return (long) (this.x1 - this.x0) * (long) (this.z1 - this.z0);
        }

        public double distance(double px, double pz) {
            return ShapeMath.boxDistance(px, pz, this.x0, this.z0, this.x1, this.z1);
        }
    }

    public interface ShapedSurface {
        int surfaceDrop(int blockX, int blockZ);

        BiomeResolver followCuts(BiomeResolver resolver);

        /** Upper Y bound of shaped terrain in this chunk, or {@link Integer#MIN_VALUE} if none raised. */
        int maxShapedY();

        /** Underlying vanilla Beardifier wrapped by this shaper. */
        DensityFunctions.BeardifierOrMarker unwrappedBeardifier();
    }

    public interface CarveGuard {
        boolean protects(int localX, int y, int localZ, boolean canyon);

        int canyonRow(int localX, int localZ);

        int fillTop(int localX, int localZ);
    }
}
