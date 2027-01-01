package com.vivideru.sgi.worldgen;

import com.vivideru.sgi.mixin.PoolElementStructurePieceAccessor;
import com.vivideru.sgi.mixin.SinglePoolElementInvoker;
import com.vivideru.sgi.mixin.StructureTemplateAccessor;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TemplateStructurePiece;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

/**
 * Lock-free template floor profile cache.
 * Replaces {@code Collections.synchronizedMap(new WeakHashMap<>())} which serialized all C2ME worker threads
 * on a global monitor every time any structure piece was inspected.
 */
public final class PieceFloor {
    public static final int UNKNOWN = Integer.MIN_VALUE;
    public static final int MAX_FLOOR_ABOVE_ANCHOR = 11;
    private static final int MAX_CANDIDATE_LAYERS = 8;
    private static final int CONE_MIN_AREA = 64;
    private static final double CONE_FIRST_SHARE = 0.25;
    private static final int CONE_MIN_RISES = 4;
    private static final double CONE_NESTED = 0.85;
    private static final double CONE_MAX_STEP = 2.0;
    private static final double CONE_MIN_GROWTH = 2.5;
    private static final double CONE_PEAK_SHARE = 0.45;
    private static final double CONE_TERRAIN = 0.6;
    private static final double CONE_TOP_SHARE = 0.75;
    private static final int CONE_MAX_LAYERS = 24;
    private static final double FLOOR_COVERAGE = 0.12;
    private static final int FLOOR_MIN_BLOCKS = 4;
    private static final int FLOOR_MAX_BLOCKS = 48;

    private static final int CLEANUP_THRESHOLD = 4096;
    private static final ConcurrentHashMap<IdentityWeakKey<StructureTemplate>, Profile> PROFILES = new ConcurrentHashMap<>();
    private static final AtomicInteger INSERT_COUNT = new AtomicInteger();

    private PieceFloor() {
    }

    public static void clearCache() {
        PROFILES.clear();
    }

    public static StructureTemplate templateOf(StructurePiece piece) {
        if (piece instanceof PoolElementStructurePiece pool) {
            if (pool.getElement().getProjection() != StructureTemplatePool.Projection.RIGID) {
                return null;
            }
            try {
                StructureTemplateManager templates = ((PoolElementStructurePieceAccessor) pool).sgi$getTemplateManager();
                if (templates == null) {
                    return null;
                }
                StructurePoolElement element = pool.getElement();
                if (element instanceof SinglePoolElement single) {
                    return ((SinglePoolElementInvoker) single).sgi$getTemplate(templates);
                }
                return ForeignPoolElements.template(element, templates);
            } catch (RuntimeException e) {
                return null;
            }
        }
        if (piece instanceof TemplateStructurePiece classic) {
            return classic.template();
        }
        return null;
    }

    public static int floorY(StructurePiece piece) {
        StructureTemplate template = templateOf(piece);
        if (template == null) {
            return UNKNOWN;
        }
        Profile profile = profile(template);
        if (profile.layer() < 0) {
            return UNKNOWN;
        }
        return originOf(piece).getY() + Math.max(profile.layer() - 1, 0);
    }

    public static int anchorY(StructureStart start, int fallback) {
        for (StructurePiece piece : start.getPieces()) {
            int y = floorY(piece);
            if (y == UNKNOWN) continue;
            return y;
        }
        return fallback;
    }

    private static BlockPos originOf(StructurePiece piece) {
        if (piece instanceof PoolElementStructurePiece pool) {
            return pool.getPosition();
        }
        return ((TemplateStructurePiece) piece).templatePosition();
    }

    private static Profile profile(StructureTemplate template) {
        IdentityWeakKey<StructureTemplate> lookup = new IdentityWeakKey<>(template);
        Profile cached = PROFILES.get(lookup);
        if (cached != null) {
            return cached;
        }
        Profile computed = computeProfile(template);
        if (PROFILES.putIfAbsent(lookup, computed) == null && (INSERT_COUNT.incrementAndGet() & (CLEANUP_THRESHOLD - 1)) == 0) {
            PROFILES.keySet().removeIf(k -> k.get() == null);
        }
        return computed;
    }

    private static Profile computeProfile(StructureTemplate template) {
        Vec3i size = template.getSize();
        if (size.getX() < 2 || size.getZ() < 2 || size.getY() < 1) {
            return Profile.NONE;
        }
        List<StructureTemplate.Palette> palettes = ((StructureTemplateAccessor) template).sgi$getPalettes();
        if (palettes.isEmpty()) {
            return Profile.NONE;
        }
        List<StructureTemplate.StructureBlockInfo> blocks = palettes.get(0).blocks();
        int layers = Math.min(size.getY(), MAX_CANDIDATE_LAYERS);
        int scanned = Math.min(size.getY(), CONE_MAX_LAYERS);
        int[] solidPerLayer = new int[scanned];
        int[] terrainPerLayer = new int[scanned];
        BitSet[] solidCells = new BitSet[scanned];
        for (int y2 = 0; y2 < scanned; ++y2) {
            solidCells[y2] = new BitSet();
        }
        int sizeX = size.getX();
        int sizeZ = size.getZ();
        for (StructureTemplate.StructureBlockInfo info : blocks) {
            BlockPos pos = info.pos();
            int y = pos.getY();
            if (y < 0 || y >= scanned || !info.state().blocksMotion()) continue;
            solidPerLayer[y]++;
            if (isTerrain(info.state())) {
                terrainPerLayer[y]++;
            }
            int px = pos.getX();
            int pz = pos.getZ();
            if (px < 0 || px >= sizeX || pz < 0 || pz >= sizeZ) continue;
            solidCells[y].set(pz * sizeX + px);
        }
        int area = sizeX * sizeZ;
        int needed = Math.max(FLOOR_MIN_BLOCKS, Math.min(FLOOR_MAX_BLOCKS, (int) Math.ceil((double) area * FLOOR_COVERAGE)));
        int layer = -1;
        for (int y = 0; y < layers; ++y) {
            if (solidPerLayer[y] < needed) continue;
            layer = y;
            break;
        }
        if (layer < 0) {
            return Profile.NONE;
        }
        int top = coneTop(solidPerLayer, terrainPerLayer, solidCells, sizeX, sizeZ, layer);
        return new Profile(top >= 0 ? top + 1 : layer);
    }

    private static int coneTop(int[] solid, int[] terrain, BitSet[] cells, int sizeX, int sizeZ, int first) {
        int area = sizeX * sizeZ;
        if (area < CONE_MIN_AREA) {
            return -1;
        }
        BitSet[] outline = new BitSet[cells.length];
        for (int y = first; y < cells.length; ++y) {
            outline[y] = outline(cells[y], sizeX, sizeZ);
        }
        if ((double) outline[first].cardinality() > (double) area * CONE_FIRST_SHARE) {
            return -1;
        }
        int peak = first;
        int rises = 0;
        while (peak + 1 < cells.length) {
            int below = outline[peak].cardinality();
            int above = outline[peak + 1].cardinality();
            if (above <= below || (double) above > (double) below * CONE_MAX_STEP) break;
            BitSet covered = (BitSet) outline[peak].clone();
            covered.and(outline[peak + 1]);
            if ((double) covered.cardinality() < CONE_NESTED * (double) below) break;
            ++peak;
            ++rises;
        }
        int widestOutline = outline[peak].cardinality();
        if (rises < CONE_MIN_RISES || (double) widestOutline < (double) outline[first].cardinality() * CONE_MIN_GROWTH || (double) widestOutline < (double) area * CONE_PEAK_SHARE) {
            return -1;
        }
        int bodySolid = 0;
        int bodyTerrain = 0;
        for (int y = first; y <= peak; ++y) {
            bodySolid += solid[y];
            bodyTerrain += terrain[y];
        }
        if ((double) bodyTerrain < (double) bodySolid * CONE_TERRAIN) {
            return -1;
        }
        int widest = solid[peak];
        int top = peak;
        while (top + 1 < solid.length && (double) solid[top + 1] >= (double) widest * CONE_TOP_SHARE) {
            widest = Math.max(widest, solid[++top]);
        }
        return top + 1 < solid.length ? top : -1;
    }

    private static BitSet outline(BitSet cells, int sizeX, int sizeZ) {
        int[] rowMin = new int[sizeZ];
        int[] rowMax = new int[sizeZ];
        int[] colMin = new int[sizeX];
        int[] colMax = new int[sizeX];
        Arrays.fill(rowMin, Integer.MAX_VALUE);
        Arrays.fill(rowMax, -1);
        Arrays.fill(colMin, Integer.MAX_VALUE);
        Arrays.fill(colMax, -1);
        int i = cells.nextSetBit(0);
        while (i >= 0) {
            int x = i % sizeX;
            int z = i / sizeX;
            if (x < rowMin[z]) rowMin[z] = x;
            if (x > rowMax[z]) rowMax[z] = x;
            if (z < colMin[x]) colMin[x] = z;
            if (z > colMax[x]) colMax[x] = z;
            i = cells.nextSetBit(i + 1);
        }
        BitSet out = (BitSet) cells.clone();
        for (int z = 0; z < sizeZ; ++z) {
            for (int x = rowMin[z]; x <= rowMax[z]; ++x) {
                if (z < colMin[x] || z > colMax[x]) continue;
                out.set(z * sizeX + x);
            }
        }
        return out;
    }

    private static boolean isTerrain(BlockState state) {
        return state.is(BlockTags.DIRT) || state.is(BlockTags.SAND) || state.is(BlockTags.BASE_STONE_OVERWORLD)
                || state.is(BlockTags.BASE_STONE_NETHER) || state.is(BlockTags.TERRACOTTA) || state.is(BlockTags.ICE)
                || state.is(BlockTags.NYLIUM) || state.is(Blocks.GRAVEL) || state.is(Blocks.CLAY)
                || state.is(Blocks.SANDSTONE) || state.is(Blocks.RED_SANDSTONE) || state.is(Blocks.COBBLESTONE)
                || state.is(Blocks.MOSSY_COBBLESTONE) || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.MAGMA_BLOCK)
                || state.is(Blocks.END_STONE) || state.is(Blocks.CALCITE) || state.is(Blocks.OBSIDIAN)
                || state.is(Blocks.SOUL_SAND) || state.is(Blocks.SOUL_SOIL) || state.is(Blocks.DRIPSTONE_BLOCK)
                || state.is(Blocks.FARMLAND) || state.is(Blocks.DIRT_PATH) || state.is(Blocks.STONE_BRICKS)
                || state.is(Blocks.MOSSY_STONE_BRICKS) || state.is(Blocks.CRACKED_STONE_BRICKS);
    }

    private record Profile(int layer) {
        static final Profile NONE = new Profile(-1);
    }

    static final class IdentityWeakKey<T> extends WeakReference<T> {
        private final int hash;

        IdentityWeakKey(T referent) {
            super(referent);
            this.hash = System.identityHashCode(referent);
        }

        @Override
        public int hashCode() {
            return this.hash;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof IdentityWeakKey<?> other)) return false;
            Object a = this.get();
            return a != null && a == other.get();
        }
    }
}
