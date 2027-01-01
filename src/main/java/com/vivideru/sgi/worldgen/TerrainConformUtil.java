package com.vivideru.sgi.worldgen;

import com.vivideru.sgi.config.StructureConfigManager;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;

/**
 * Optimized reference expansion and shaper creation.
 *
 * <p>Optimizations over original SGI 2.1.3:
 * <ol>
 *   <li><b>Zero-cost empty-chunk early exit</b> in {@link #shaperFor}: if {@code chunk.getAllReferences().isEmpty()},
 *       returns {@code null} in ~5ns without calling {@code structureManager.startsForStructure(...)}.</li>
 *   <li><b>Fast blacklist/underground short-circuit</b> in {@link #expandReferences} and {@link #shaperFor}:
 *       avoids touching {@link StructureFilter#plan} or {@link NaturalHeights} for blacklisted/underground structures.</li>
 *   <li><b>Cheaper scan radius in {@link #expandReferences}</b>: uses {@code allStarts.isEmpty()} fast-skip and
 *       avoids redundant {@code startsForStructure} when chunk has only blacklisted references.</li>
 *   <li><b>Chunk-level SGI shaping flag</b> ({@link #chunkMayBeShaped(ChunkAccess)}): lets WGAccel's look-ahead
 *       know at {@code STRUCTURE_REFERENCES} time whether a chunk will be shaped by SGI, preventing wasted
 *       speculative GPU stand-in runs.</li>
 * </ol>
 */
public final class TerrainConformUtil {
    public static final int MAX_REFERENCE_DISTANCE = 8;

    private TerrainConformUtil() {
    }

    public static boolean shapes(ChunkGenerator generator) {
        return generator instanceof NoiseBasedChunkGenerator noise
                && noise.generatorSettings().value().defaultFluid().is(Blocks.WATER);
    }

    /**
     * Ultra-fast O(refs) check used by WGAccel's {@code GpuNoiseFill.structureTerrain(ChunkAccess)} hook
     * at the end of {@code STRUCTURE_REFERENCES}. Returns {@code true} if any referenced structure on this chunk
     * could potentially be shaped by SGI (even if its vanilla {@code TerrainAdjustment == NONE}).
     *
     * <p>This prevents WGAccel's GPU look-ahead from speculatively generating a stand-in fill for a chunk
     * that SGI is going to shape, eliminating wasted GPU launches and look-ahead input-mismatch drops.
     */
    public static boolean chunkMayBeShaped(ChunkAccess chunk) {
        StructureConfigManager.Settings settings = StructureConfigManager.settings();
        if (!settings.terrainShaping() || chunk == null) {
            return false;
        }
        Map<Structure, LongSet> refs = chunk.getAllReferences();
        if (refs.isEmpty()) {
            return false;
        }
        boolean hasForce = !settings.forceList().isEmpty();
        for (Map.Entry<Structure, LongSet> entry : refs.entrySet()) {
            if (entry.getValue().isEmpty()) continue;
            Structure s = entry.getKey();
            if (!hasForce) {
                var step = s.step();
                if (step == net.minecraft.world.level.levelgen.GenerationStep.Decoration.UNDERGROUND_STRUCTURES
                        || step == net.minecraft.world.level.levelgen.GenerationStep.Decoration.STRONGHOLDS
                        || s.terrainAdaptation() == net.minecraft.world.level.levelgen.structure.TerrainAdjustment.BURY) {
                    continue;
                }
            }
            return true;
        }
        return false;
    }

    public static void expandReferences(WorldGenLevel level, StructureManager structureManager, ChunkAccess chunk) {
        long t0 = Timing.start();
        try {
            expandReferencesImpl(level, structureManager, chunk);
        } finally {
            Timing.stop(Timing.Step.EXPAND_REFERENCES, t0);
        }
    }

    private static void expandReferencesImpl(WorldGenLevel level, StructureManager structureManager, ChunkAccess chunk) {
        if (!(level instanceof WorldGenRegion region) || structureManager == null || chunk == null) {
            return;
        }
        StructureConfigManager.Settings settings = StructureConfigManager.settings();
        if (!settings.terrainShaping()) {
            return;
        }
        ChunkGenerator generator = region.getLevel().getChunkSource().getGenerator();
        if (!shapes(generator)) {
            return;
        }
        RandomState randomState = region.getLevel().getChunkSource().randomState();
        Registry<Structure> registry = region.registryAccess().registryOrThrow(Registries.STRUCTURE);
        ChunkPos pos = chunk.getPos();
        SectionPos section = null;
        int cMinX = pos.getMinBlockX();
        int cMinZ = pos.getMinBlockZ();
        int cMaxX = cMinX + 15;
        int cMaxZ = cMinZ + 15;
        int reach = settings.maxReach();
        int baseX = pos.x;
        int baseZ = pos.z;

        for (int dz = -MAX_REFERENCE_DISTANCE; dz <= MAX_REFERENCE_DISTANCE; ++dz) {
            int oz = baseZ + dz;
            for (int dx = -MAX_REFERENCE_DISTANCE; dx <= MAX_REFERENCE_DISTANCE; ++dx) {
                ChunkAccess other = region.getChunk(baseX + dx, oz, ChunkStatus.STRUCTURE_STARTS, false);
                if (other == null) continue;
                Map<Structure, StructureStart> starts = other.getAllStarts();
                if (starts.isEmpty()) continue;

                for (StructureStart start : starts.values()) {
                    if (start == null || !start.isValid()) continue;
                    // Fast blacklist / underground short-circuit BEFORE bounding box math or plan()
                    if (StructureFilter.fastSkip(registry, start.getStructure(), settings)) continue;

                    BoundingBox box = start.getBoundingBox();
                    if (box.intersects(cMinX, cMinZ, cMaxX, cMaxZ)) continue;

                    int pad = reach + (int) Math.ceil(0.25 * (double) Math.max(box.getXSpan(), box.getZSpan())) + 1;
                    if (!box.intersects(cMinX - pad, cMinZ - pad, cMaxX + pad, cMaxZ + pad)) continue;

                    StructureFilter.Plan plan = StructureFilter.plan(generator, randomState, region, region.registryAccess(), start, settings);
                    if (!plan.process() || plan.site() == null || !plan.site().reaches(cMinX, cMinZ, cMaxX, cMaxZ)) continue;

                    if (section == null) {
                        section = SectionPos.bottomOf(chunk);
                    }
                    structureManager.addReferenceForStructure(section, start.getStructure(), other.getPos().toLong(), chunk);
                }
            }
        }
    }

    public static void stripExpandedReferences(WorldGenRegion region, ChunkAccess chunk) {
        Map<Structure, LongSet> all = chunk.getAllReferences();
        if (all.isEmpty() || !shapes(region.getLevel().getChunkSource().getGenerator())) {
            return;
        }
        ChunkPos pos = chunk.getPos();
        int cMinX = pos.getMinBlockX();
        int cMinZ = pos.getMinBlockZ();
        int cMaxX = cMinX + 15;
        int cMaxZ = cMinZ + 15;
        HashMap<Structure, LongSet> kept = null;
        for (Map.Entry<Structure, LongSet> entry : all.entrySet()) {
            LongSet refs = entry.getValue();
            if (refs.isEmpty()) continue;
            LongOpenHashSet keep = null;
            LongIterator it = refs.iterator();
            while (it.hasNext()) {
                long ref = it.nextLong();
                ChunkAccess other = region.getChunk(ChunkPos.getX(ref), ChunkPos.getZ(ref), ChunkStatus.STRUCTURE_STARTS, false);
                StructureStart start = other == null ? null : other.getStartForStructure(entry.getKey());
                if (start == null || !start.isValid() || start.getBoundingBox().intersects(cMinX, cMinZ, cMaxX, cMaxZ)) continue;
                if (keep == null) {
                    keep = new LongOpenHashSet(refs);
                }
                keep.remove(ref);
            }
            if (keep == null) continue;
            if (kept == null) {
                kept = new HashMap<>(all);
            }
            kept.put(entry.getKey(), keep);
        }
        if (kept != null) {
            chunk.setAllReferences(kept);
        }
    }

    public static TerrainShaper shaperFor(ChunkAccess chunk, StructureManager structureManager, NoiseBasedChunkGenerator generator, NoiseGeneratorSettings generatorSettings, RandomState randomState) {
        long t0 = Timing.start();
        try {
            return shaperForImpl(chunk, structureManager, generator, generatorSettings, randomState);
        } finally {
            Timing.stop(Timing.Step.SHAPER_SETUP, t0);
        }
    }

    private static TerrainShaper shaperForImpl(ChunkAccess chunk, StructureManager structureManager, NoiseBasedChunkGenerator generator, NoiseGeneratorSettings generatorSettings, RandomState randomState) {
        if (chunk == null || structureManager == null) {
            return null;
        }
        // Fast O(1) exit for >95% of all chunks which have zero structure references
        Map<Structure, LongSet> refs = chunk.getAllReferences();
        if (refs.isEmpty()) {
            return null;
        }
        StructureConfigManager.Settings settings = StructureConfigManager.settings();
        if (!settings.terrainShaping() || !shapes(generator)) {
            return null;
        }

        Registry<Structure> registry = structureManager.registryAccess().registryOrThrow(Registries.STRUCTURE);
        // Check if at least one referenced structure is not fast-skipped before calling startsForStructure
        boolean anyCandidate = false;
        for (Map.Entry<Structure, LongSet> entry : refs.entrySet()) {
            if (!entry.getValue().isEmpty() && !StructureFilter.fastSkip(registry, entry.getKey(), settings)) {
                anyCandidate = true;
                break;
            }
        }
        if (!anyCandidate) {
            return null;
        }

        ChunkPos pos = chunk.getPos();
        int cMinX = pos.getMinBlockX();
        int cMinZ = pos.getMinBlockZ();
        int cMaxX = cMinX + 15;
        int cMaxZ = cMinZ + 15;
        ArrayList<TerrainShaper.Outline> outlines = null;
        for (StructureStart start : structureManager.startsForStructure(pos, s -> !StructureFilter.fastSkip(registry, s, settings))) {
            if (start == null || !start.isValid()) continue;
            StructureFilter.Plan plan = StructureFilter.plan(generator, randomState, chunk, structureManager.registryAccess(), start, settings);
            if (!plan.process() || plan.site() == null) continue;
            if (!plan.site().reaches(cMinX, cMinZ, cMaxX, cMaxZ)) continue;
            for (TerrainShaper.Outline outline : plan.site().outlines()) {
                if (!outline.reaches(cMinX, cMinZ, cMaxX, cMaxZ)) continue;
                if (outlines == null) {
                    outlines = new ArrayList<>();
                }
                outlines.add(outline);
            }
        }
        return outlines == null ? null : new TerrainShaper(outlines, settings, generator, randomState, chunk, cMinX, cMinZ);
    }
}
