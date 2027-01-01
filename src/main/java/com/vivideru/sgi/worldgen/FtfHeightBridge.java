package com.vivideru.sgi.worldgen;

import com.vivideru.sgi.StructureGenerationImprover;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * Ultra-fast {@link MethodHandle}-backed bridge to FreeTerraForged (FTF).
 *
 * <p>Upgrades over the initial bridge:
 * <ul>
 *   <li>Uses {@code FilteredChunkCache.getExistingFilteredCell(x, z)} directly (which correctly indexes
 *       FTF 1.0.0094's 580-element padded {@code Cell[]} arrays and hits FTF's thread-local {@code ChunkMru}).</li>
 *   <li>Falls back to {@code CellSampler.getCachedOrLookup(lookup, x, z, false)} (skips climate noise and
 *       hits FTF's thread-local {@code CellSampler.Cache2d}).</li>
 *   <li>Caches per-{@code RandomState} context ({@code terrainScaleFactor}, {@code waterLevel}, {@code lookup},
 *       {@code filteredChunkCache}) so hot-path calls don't re-traverse {@code FTFRandomState -> GeneratorContext}.</li>
 *   <li>Matches {@code TerraForgedChunkGenerator.resolveBaseHeight} for elevated rivers/lakes/wetlands
 *       ({@code cell.riverWaterLevel}).</li>
 * </ul>
 */
public final class FtfHeightBridge {
    public static final long UNKNOWN = Long.MIN_VALUE;

    private static volatile boolean initialized;
    private static volatile boolean available;

    private static Class<?> ftfRandomStateClass;
    private static MethodHandle mhIsTerraForged;
    private static MethodHandle mhGeneratorContext;
    private static MethodHandle mhLevelsGetter;
    private static MethodHandle mhScaleFactorGetter;
    private static MethodHandle mhFilteredCacheGetter;
    private static MethodHandle mhLookupGetter;

    private static MethodHandle mhGetExistingFilteredCell;
    private static MethodHandle mhCellSamplerLookup;
    private static MethodHandle mhCellReset;
    private static MethodHandle mhLookupApplyCell;
    private static int applyCellArgCount;
    private static MethodHandle mhNewCell;

    private static MethodHandle mhCellHeightGetter;
    private static MethodHandle mhCellRiverWaterGetter;
    private static MethodHandle mhCellTerrainGetter;
    private static MethodHandle mhTerrainIsRiver;
    private static MethodHandle mhTerrainIsLake;
    private static MethodHandle mhTerrainIsWetland;

    private static final Map<RandomState, BoundWorld> WORLDS = Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile BoundWorld lastWorld = BoundWorld.NONE;
    private static final ThreadLocal<Object> SCRATCH_CELL = new ThreadLocal<>();

    private FtfHeightBridge() {
    }

    private static void init() {
        if (initialized) {
            return;
        }
        synchronized (FtfHeightBridge.class) {
            if (initialized) {
                return;
            }
            try {
                ClassLoader cl = FtfHeightBridge.class.getClassLoader();
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                MethodHandles.Lookup priv = MethodHandles.lookup();

                ftfRandomStateClass = Class.forName("etcodehome.freeterraforged.world.worldgen.FTFRandomState", false, cl);
                mhIsTerraForged = lookup.unreflect(ftfRandomStateClass.getMethod("isTerraForged"))
                        .asType(MethodType.methodType(boolean.class, Object.class));
                mhGeneratorContext = lookup.unreflect(ftfRandomStateClass.getMethod("generatorContext"))
                        .asType(MethodType.methodType(Object.class, Object.class));

                Class<?> ctxClass = Class.forName("etcodehome.freeterraforged.world.worldgen.GeneratorContext", false, cl);
                Field levelsField = ctxClass.getField("levels");
                mhLevelsGetter = lookup.unreflectGetter(levelsField)
                        .asType(MethodType.methodType(Object.class, Object.class));
                Class<?> levelsClass = levelsField.getType();
                mhScaleFactorGetter = lookup.unreflectGetter(levelsClass.getField("terrainScaleFactor"))
                        .asType(MethodType.methodType(int.class, Object.class));

                Class<?> cellClass = Class.forName("etcodehome.freeterraforged.world.worldgen.cell.Cell", false, cl);
                mhCellHeightGetter = lookup.unreflectGetter(cellClass.getField("height"))
                        .asType(MethodType.methodType(float.class, Object.class));
                try {
                    mhCellRiverWaterGetter = lookup.unreflectGetter(cellClass.getField("riverWaterLevel"))
                            .asType(MethodType.methodType(float.class, Object.class));
                } catch (Throwable ignored) {
                    mhCellRiverWaterGetter = null;
                }
                try {
                    mhCellTerrainGetter = lookup.unreflectGetter(cellClass.getField("terrain"))
                            .asType(MethodType.methodType(Object.class, Object.class));
                    Class<?> terrainClass = Class.forName("etcodehome.freeterraforged.world.worldgen.cell.terrain.Terrain", false, cl);
                    mhTerrainIsRiver = lookup.unreflect(terrainClass.getMethod("isRiver"))
                            .asType(MethodType.methodType(boolean.class, Object.class));
                    mhTerrainIsLake = lookup.unreflect(terrainClass.getMethod("isLake"))
                            .asType(MethodType.methodType(boolean.class, Object.class));
                    mhTerrainIsWetland = lookup.unreflect(terrainClass.getMethod("isWetland"))
                            .asType(MethodType.methodType(boolean.class, Object.class));
                } catch (Throwable ignored) {
                    mhCellTerrainGetter = null;
                }
                mhCellReset = lookup.unreflect(cellClass.getMethod("reset"))
                        .asType(MethodType.methodType(void.class, Object.class));
                mhNewCell = lookup.unreflectConstructor(cellClass.getDeclaredConstructor())
                        .asType(MethodType.methodType(Object.class));

                try {
                    Field fccField = ctxClass.getDeclaredField("filteredChunkCache");
                    fccField.setAccessible(true);
                    mhFilteredCacheGetter = priv.unreflectGetter(fccField)
                            .asType(MethodType.methodType(Object.class, Object.class));
                    Class<?> fccClass = fccField.getType();
                    mhGetExistingFilteredCell = lookup.unreflect(fccClass.getMethod("getExistingFilteredCell", int.class, int.class))
                            .asType(MethodType.methodType(Object.class, Object.class, int.class, int.class));
                } catch (Throwable ignored) {
                    mhFilteredCacheGetter = null;
                    mhGetExistingFilteredCell = null;
                }

                Field lookupField = ctxClass.getField("lookup");
                mhLookupGetter = lookup.unreflectGetter(lookupField)
                        .asType(MethodType.methodType(Object.class, Object.class));
                Class<?> lookupClass = lookupField.getType();

                try {
                    Class<?> samplerClass = Class.forName("etcodehome.freeterraforged.world.worldgen.densityfunction.CellSampler", false, cl);
                    mhCellSamplerLookup = lookup.unreflect(samplerClass.getMethod("getCachedOrLookup", lookupClass, int.class, int.class, boolean.class))
                            .asType(MethodType.methodType(Object.class, Object.class, int.class, int.class, boolean.class));
                } catch (Throwable ignored) {
                    mhCellSamplerLookup = null;
                }

                if (mhCellSamplerLookup == null) {
                    try {
                        var m = lookupClass.getMethod("applyCell", cellClass, int.class, int.class, boolean.class, boolean.class);
                        applyCellArgCount = 5;
                        mhLookupApplyCell = lookup.unreflect(m)
                                .asType(MethodType.methodType(boolean.class, Object.class, Object.class, int.class, int.class, boolean.class, boolean.class));
                    } catch (NoSuchMethodException e) {
                        var m = lookupClass.getMethod("applyCell", cellClass, int.class, int.class);
                        applyCellArgCount = 3;
                        mhLookupApplyCell = lookup.unreflect(m)
                                .asType(MethodType.methodType(boolean.class, Object.class, Object.class, int.class, int.class));
                    }
                }

                available = (mhGetExistingFilteredCell != null || mhCellSamplerLookup != null || mhLookupApplyCell != null);
                if (available) {
                    StructureGenerationImprover.LOGGER.info("SGI FreeTerraForged fast height bridge v2 active (filtered={}, sampler2d={})",
                            mhGetExistingFilteredCell != null, mhCellSamplerLookup != null);
                }
            } catch (Throwable ignored) {
                available = false;
            } finally {
                initialized = true;
            }
        }
    }

    public static boolean isAvailable() {
        if (!initialized) {
            init();
        }
        return available;
    }

    private static BoundWorld bind(RandomState randomState) {
        BoundWorld cached = lastWorld;
        if (cached.owner == randomState) {
            return cached;
        }
        synchronized (WORLDS) {
            cached = WORLDS.get(randomState);
            if (cached != null) {
                lastWorld = cached;
                return cached;
            }
            BoundWorld created = resolveWorld(randomState);
            WORLDS.put(randomState, created);
            lastWorld = created;
            return created;
        }
    }

    private static BoundWorld resolveWorld(RandomState randomState) {
        if (!ftfRandomStateClass.isInstance(randomState)) {
            return BoundWorld.notFtf(randomState);
        }
        try {
            if (!(boolean) mhIsTerraForged.invokeExact((Object) randomState)) {
                return BoundWorld.notFtf(randomState);
            }
            Object ctx = mhGeneratorContext.invokeExact((Object) randomState);
            if (ctx == null) {
                return BoundWorld.notFtf(randomState);
            }
            Object levels = mhLevelsGetter.invokeExact(ctx);
            if (levels == null) {
                return BoundWorld.notFtf(randomState);
            }
            int scaleFactor = (int) mhScaleFactorGetter.invokeExact(levels);
            Object filteredCache = mhFilteredCacheGetter != null ? mhFilteredCacheGetter.invokeExact(ctx) : null;
            Object worldLookup = mhLookupGetter != null ? mhLookupGetter.invokeExact(ctx) : null;
            return new BoundWorld(randomState, true, scaleFactor, filteredCache, worldLookup);
        } catch (Throwable t) {
            return BoundWorld.notFtf(randomState);
        }
    }

    /**
     * Queries FreeTerraForged for the packed natural column {@code (top << 32) | (ground & 0xFFFFFFFFL)}
     * at world block {@code (x, z)}, or {@link #UNKNOWN} if not a TerraForged world or unavailable.
     */
    public static long queryColumn(RandomState randomState, int seaLevel, int x, int z) {
        if (!isAvailable() || randomState == null) {
            return UNKNOWN;
        }
        BoundWorld bw = bind(randomState);
        if (!bw.isFtf) {
            return UNKNOWN;
        }
        try {
            Object cell = null;
            // Fast path 1: FTF's FilteredChunkCache (handles Cell[580] padded arrays & thread-local ChunkMru)
            if (bw.filteredCache != null && mhGetExistingFilteredCell != null) {
                cell = mhGetExistingFilteredCell.invokeExact(bw.filteredCache, x, z);
            }

            // Fast path 2: FTF's CellSampler.getCachedOrLookup(lookup, x, z, false) (thread-local 2D cache, skips climate)
            if (cell == null && bw.worldLookup != null) {
                if (mhCellSamplerLookup != null) {
                    cell = mhCellSamplerLookup.invokeExact(bw.worldLookup, x, z, false);
                } else if (mhLookupApplyCell != null) {
                    cell = SCRATCH_CELL.get();
                    if (cell == null) {
                        cell = mhNewCell.invokeExact();
                        SCRATCH_CELL.set(cell);
                    } else {
                        mhCellReset.invokeExact(cell);
                    }
                    if (applyCellArgCount == 5) {
                        boolean ignored = (boolean) mhLookupApplyCell.invokeExact(bw.worldLookup, cell, x, z, false, false);
                    } else {
                        boolean ignored = (boolean) mhLookupApplyCell.invokeExact(bw.worldLookup, cell, x, z);
                    }
                }
            }

            if (cell == null) {
                return UNKNOWN;
            }

            float h = (float) mhCellHeightGetter.invokeExact(cell);
            if (!Float.isFinite(h)) {
                return UNKNOWN;
            }

            int terrainY = (int) (h * (float) bw.scaleFactor);
            int ground = terrainY - 1;
            int surfaceY = Math.max(terrainY, seaLevel);

            if (mhCellRiverWaterGetter != null && mhCellTerrainGetter != null) {
                float riverWater = (float) mhCellRiverWaterGetter.invokeExact(cell);
                if (riverWater > 0.0f) {
                    Object terrain = mhCellTerrainGetter.invokeExact(cell);
                    if (terrain != null && ((boolean) mhTerrainIsRiver.invokeExact(terrain)
                            || (boolean) mhTerrainIsLake.invokeExact(terrain)
                            || (boolean) mhTerrainIsWetland.invokeExact(terrain))) {
                        int waterY = (int) (riverWater * (float) bw.scaleFactor);
                        if (waterY > terrainY) {
                            surfaceY = Math.max(surfaceY, waterY + 1);
                        }
                    }
                }
            }

            int top = Math.max(ground, surfaceY - 1);
            return ((long) top << 32) | (ground & 0xFFFFFFFFL);
        } catch (Throwable t) {
            available = false;
            StructureGenerationImprover.LOGGER.warn("SGI FreeTerraForged fast height bridge disabled: {}", t.toString());
            return UNKNOWN;
        }
    }

    private record BoundWorld(RandomState owner, boolean isFtf, int scaleFactor, Object filteredCache, Object worldLookup) {
        static final BoundWorld NONE = new BoundWorld(null, false, 0, null, null);

        static BoundWorld notFtf(RandomState owner) {
            return new BoundWorld(owner, false, 0, null, null);
        }
    }
}
