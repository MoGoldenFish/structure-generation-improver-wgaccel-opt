package com.vivideru.sgi.worldgen;

import com.vivideru.sgi.mixin.JigsawStructureAccessor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.heightproviders.HeightProvider;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;

/**
 * Lock-free sunk-start height detector.
 */
final class SunkStart {
    private static final double BURIED_SHARE = 0.75;
    private static final int SAMPLES_PER_AXIS = 4;
    private static final int HEIGHT_SAMPLES = 32;
    private static final ConcurrentHashMap<PieceFloor.IdentityWeakKey<Structure>, Boolean> LOWERED = new ConcurrentHashMap<>();

    private SunkStart() {
    }

    static void clearCache() {
        LOWERED.clear();
    }

    static int surface(Structure structure, Underground.Piece start, ChunkGenerator generator, LevelHeightAccessor heights, Underground.Natural natural) {
        if (!lowered(structure, generator, heights)) {
            return Integer.MIN_VALUE;
        }
        int floor = start.ground();
        int[] ground = new int[16];
        int n = 0;
        int buried = 0;
        for (int i = 0; i < SAMPLES_PER_AXIS; ++i) {
            for (int k = 0; k < SAMPLES_PER_AXIS; ++k) {
                int x = start.minX() + (int) ((double) (start.maxX() - start.minX()) * ((double) i + 0.5) / 4.0);
                int z = start.minZ() + (int) ((double) (start.maxZ() - start.minZ()) * ((double) k + 0.5) / 4.0);
                int g = natural.ground(x, z);
                ground[n++] = g;
                if (g < floor + 6) continue;
                ++buried;
            }
        }
        if ((double) buried < BURIED_SHARE * (double) n) {
            return Integer.MIN_VALUE;
        }
        Arrays.sort(ground, 0, n);
        return ground[n / 2];
    }

    private static boolean lowered(Structure structure, ChunkGenerator generator, LevelHeightAccessor heights) {
        PieceFloor.IdentityWeakKey<Structure> key = new PieceFloor.IdentityWeakKey<>(structure);
        Boolean cached = LOWERED.get(key);
        if (cached != null) {
            return cached;
        }
        boolean lowered;
        try {
            lowered = computeLowered(structure, generator, heights);
        } catch (ReflectiveOperationException | RuntimeException e) {
            lowered = false;
        }
        LOWERED.putIfAbsent(key, lowered);
        return lowered;
    }

    private static boolean computeLowered(Structure structure, ChunkGenerator generator, LevelHeightAccessor heights) throws ReflectiveOperationException {
        Optional<?> projection = null;
        HeightProvider startHeight = null;
        if (structure instanceof JigsawStructure jigsaw) {
            JigsawStructureAccessor accessor = (JigsawStructureAccessor) (Object) jigsaw;
            projection = accessor.sgi$getProjectStartToHeightmap();
            startHeight = accessor.sgi$getStartHeight();
        } else {
            for (Class<?> k = structure.getClass(); k != null && k != Structure.class; k = k.getSuperclass()) {
                for (Field f : k.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers())) continue;
                    if (startHeight == null && HeightProvider.class.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        startHeight = (HeightProvider) f.get(structure);
                        continue;
                    }
                    if (projection != null || f.getType() != Optional.class) continue;
                    f.setAccessible(true);
                    Object object = f.get(structure);
                    if (object instanceof Optional<?> o && o.isPresent() && o.get() instanceof Heightmap.Types) {
                        projection = o;
                    }
                }
            }
        }
        if (projection == null || projection.isEmpty() || startHeight == null) {
            return false;
        }
        WorldGenerationContext context = new WorldGenerationContext(generator, heights);
        RandomSource random = RandomSource.create(357678264915L);
        int min = Integer.MAX_VALUE;
        for (int i = 0; i < HEIGHT_SAMPLES; ++i) {
            min = Math.min(min, startHeight.sample(random, context));
        }
        return min <= -6;
    }
}
