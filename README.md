# Structure Generation Improver (WGAccel & FTF Optimized Fork)

**[简体中文](README.zh-CN.md)** | **English**

A performance-optimized and multi-mod-compatible fork of **Structure Generation Improver (SGI) 2.1.3** for **Minecraft 1.21.1 (NeoForge)**.

This fork eliminates GPU pipeline kill-switches, high-altitude 3D density raymarching stalls, global lock contention, and main-thread chunk-loading deadlocks when running SGI alongside **WGAccel (GPU Worldgen Accelerator)**, **FreeTerraForged (FTF)**, **C2ME**, and **FTF Roads (`rwheight`)**.

---

## Table of Contents

- [1. WGAccel (`wgaccel`) Compatibility & GPU Kill-Switch Fixes](#1-wgaccel-wgaccel-compatibility--gpu-kill-switch-fixes)
- [2. FreeTerraForged (`freeterraforged`) O(1) Analytical Height Bridge](#2-freeterraforged-freeterraforged-o1-analytical-height-bridge)
- [3. FTF Roads (`ftfroads` / `rwheight`) Crash & Main-Thread Deadlock Fixes](#3-ftf-roads-ftfroads--rwheight-crash--main-thread-deadlock-fixes)
- [4. Structure Generation Improver (`structure_generation_improver`) Core Optimizations](#4-structure-generation-improver-structure_generation_improver-core-optimizations)
- [5. Verification & Benchmarks](#5-verification--benchmarks)
- [6. Build & Installation](#6-build--installation)

---

## 1. WGAccel (`wgaccel`) Compatibility & GPU Kill-Switch Fixes

Implementation: `com.vivideru.sgi.mixin.compat.Wga*` (conditionally applied by `SgiMixinPlugin` only when `wgaccel` is loaded; `@Pseudo` with zero hard dependency).

| Target Class | Target Method | Root Cause | Fix |
| :--- | :--- | :--- | :--- |
| `com.wgaccel.gen.ModTerrain` | `shapes(BeardifierOrMarker)` | SGI wraps vanilla `Beardifier` inside `TerrainShaper.Function`. WGAccel only recognizes vanilla `Beardifier`, No Man's Land, and RoadWeaver, causing `ModTerrain.shapes()` to return `false`. WGAccel therefore runs SGI-shaped chunks on the GPU as unshaped terrain; its 1-in-64 live parity check detects the block mismatch and sets `GpuNoiseFill.failed = true`, **permanently disabling GPU noise fill for the entire world**. | `WgaModTerrainMixin`: returns `true` when `beardifier instanceof TerrainShaper.ShapedSurface`, cleanly routing only the small fraction of SGI-shaped chunks to CPU while keeping 99%+ of chunks on GPU with zero parity failures. |
| `com.wgaccel.gen.ModTerrain` | `top(BeardifierOrMarker)` | WGAccel's `FillToGround.trim()` relies on `ModTerrain.top()` to determine the raised terrain ceiling. Without SGI's maximum shaped Y, `FillToGround` can clip raised foundations or trip its global fallback. | `WgaModTerrainMixin`: returns `TerrainShaper.ShapedSurface.maxShapedY()`, giving `FillToGround` an exact safe upper Y bound. |
| `com.wgaccel.gen.GpuNoiseFill` | `structureTerrain(ChunkAccess)` | During `STRUCTURE_REFERENCES`, WGAccel's background Look-Ahead thread only checks vanilla `terrainAdaptation != NONE`, missing structures with `NONE` adaptation that SGI still shapes—wasting GPU bandwidth and memory on speculative stand-ins that get discarded. | `WgaGpuNoiseFillMixin`: ORs with `TerrainConformUtil.chunkMayBeShaped(chunk)` so Look-Ahead skips chunks that SGI will shape. |
| `com.wgaccel.gen.GpuSurface` | `begin(...)` | SGI's `SurfaceRulesContextMixin` subtracts `surfaceDrop(x, z)` from `minSurfaceLevel` so grass/dirt/sand cover deeply excavated cuts. `GpuSurface` computes surface rules without `surfaceDrop`, so its 1-in-64 parity check trips `GpuSurface.failed = true` and **permanently disables GPU surface generation for the entire world**. | `WgaGpuSurfaceMixin`: cancels `GpuSurface.begin()` only when the chunk's `NoiseChunk` contains a `TerrainShaper.ShapedSurface`, preserving GPU surface generation for all non-SGI chunks. |
| `com.wgaccel.gen.SurfaceAhead` | `filled(...)` | Speculative GPU surface pre-scheduling for chunks already routed to CPU surface wastes GPU queue capacity. | `WgaSurfaceAheadMixin`: cancels `SurfaceAhead.filled()` when `NoiseChunk` holds a `TerrainShaper.ShapedSurface`. |

---

## 2. FreeTerraForged (`freeterraforged`) O(1) Analytical Height Bridge

Implementation: `com.vivideru.sgi.worldgen.FtfHeightBridge` & `NaturalHeights.probe(...)`

| Target Class | Target Method / Field | Root Cause | Fix |
| :--- | :--- | :--- | :--- |
| `etcodehome.freeterraforged.world.worldgen.FTFRandomState`<br>`etcodehome.freeterraforged.world.worldgen.GeneratorContext`<br>`etcodehome.freeterraforged.world.worldgen.cell.heightmap.FilteredChunkCache`<br>`etcodehome.freeterraforged.world.worldgen.densityfunction.CellSampler` | `isTerraForged()`<br>`generatorContext()`<br>`filteredChunkCache.getExistingFilteredCell(int, int)`<br>`CellSampler.getCachedOrLookup(WorldLookup, int, int, boolean)` | `TerraForgedChunkGenerator` extends `NoiseBasedChunkGenerator`, so original SGI's `NaturalHeights.probe()` hits `iterateNoiseColumn()` and walks 3D density cells top-to-bottom across 384–2000 block tall FTF worlds. Sampling hundreds of columns per structure causes severe chunk generation stalls. | `MethodHandles` (`invokeExact`) zero-dependency bridge:<br>1. Queries `FilteredChunkCache.getExistingFilteredCell(x, z)` first (correctly indexing FTF 1.0.0094's padded `Cell[580]` layout and hitting FTF's thread-local `ChunkMru`);<br>2. Falls back to `CellSampler.getCachedOrLookup(lookup, x, z, false)` (skips climate noise and hits FTF's `Cache2d`);<br>3. Mirrors `TerraForgedChunkGenerator.resolveBaseHeight` with `cell.riverWaterLevel` for accurate elevated river/lake/wetland water surfaces. |

---

## 3. FTF Roads (`ftfroads` / `rwheight`) Crash & Main-Thread Deadlock Fixes

Implementation: `com.vivideru.sgi.mixin.compat.FtfRoads*` (conditionally applied by `SgiMixinPlugin` only when `ftfroads` is loaded; `@Pseudo` with zero hard dependency).

> **Deadlock Chain**: `JigsawFast` throws on an empty `VoxelShape` → C2ME marks the chunk `MARK_BROKEN` (its upgrade future never completes) → `Regen.inPlace` / `RoadBanks.strip` later misuses `hasChunk()` on `Server thread`, calls `getBlockState()` on a non-`FULL` / broken chunk, and parks forever inside `ServerChunkCache.managedBlock()`.

| Target Class | Target Method | Root Cause | Fix |
| :--- | :--- | :--- | :--- |
| `rwheight.JigsawFast` | `blocked(VoxelShape, VoxelShape, StructurePoolElement)`<br>`take(VoxelShape, VoxelShape)` | Calls `voxelShape.bounds()` unconditionally during jigsaw placement. When `free` or `piece` is an empty `VoxelShape`, `VoxelShape.bounds()` throws `UnsupportedOperationException: No bounds for empty shape.`. Even `VillageBuild`'s catch fallback re-enters `JigsawFast.RUN`, causing a second uncaught exception that forces C2ME to mark the chunk `MARK_BROKEN`. | `FtfRoadsJigsawFastMixin`: handles empty shapes in `blocked()` with exact `Shapes.joinIsNotEmpty(..., ONLY_SECOND)` boolean semantics (`false` if `piece` is empty, `true` if `free` is empty) and no-ops `take()` on empty shapes so affected villages finish placing normally. |
| `rwheight.Regen` | `inPlace(ServerLevel, long)` | Checks 3×3 neighbor readiness via `serverLevel.hasChunk(x, z)`. Under C2ME, `hasChunk()` returns `true` for chunks that are only at `STRUCTURE_STARTS` or `MARK_BROKEN`, causing `getChunk` / `RoadBanks.strip -> getBlockState()` on `Server thread` to deadlock in `managedBlock()`. | `FtfRoadsRegenMixin`: redirects `ServerLevel.hasChunk` to `level.getChunkSource().getChunkNow(x, z) != null`, ensuring all 3×3 neighbors are already `ChunkStatus.FULL` in memory; unready chunks are cleanly deferred via FTF Roads' existing `LATER` retry queue. |
| `rwheight.RoadBanks` | `strip(WorldGenLevel, ...)` | Road embankment/cut stripping reaches across chunk boundaries and checks `WorldGenLevel.hasChunk()` before calling `getBlockState()`, which blocks `Server thread` on `ServerLevel` if an outer chunk is not yet `FULL`. | `FtfRoadsRoadBanksMixin`: enforces `getChunkNow != null` on `ServerLevel` and ±1 chunk bounds on `WorldGenRegion`. |
| `rwheight.Bridge` | `reshape(WorldGenLevel, BlockPos)` | Bridge end reshaping similarly relies on `WorldGenLevel.hasChunk()` before reading adjacent blocks. | `FtfRoadsBridgeMixin`: enforces `getChunkNow != null` on `ServerLevel` and ±1 chunk bounds on `WorldGenRegion`. |

---

## 4. Structure Generation Improver (`structure_generation_improver`) Core Optimizations

| Target Class | Target Method | Root Cause | Optimization |
| :--- | :--- | :--- | :--- |
| `com.vivideru.sgi.worldgen.NaturalHeights` | `column(...)`<br>`smoothTop(...)`<br>`closedTop(...)`<br>`lowPass(...)` | 1. Boxed `HashMap<Long, Long>` with full `clear()` on cap caused GC churn and periodic cache stampedes under C2ME;<br>2. Concurrent threads probed identical `(x, z)` columns simultaneously;<br>3. Per-column `int[]`/`double[]` scratch allocations. | 1. Replaced with a **64-stripe × 4096-set × 2-way associative primitive `long[]` cache** (524,288 slots, pseudo-LRU per-set eviction, zero boxing, never globally cleared);<br>2. Added `IN_FLIGHT` **single-flight deduplication**;<br>3. Reuses `ThreadLocal<Scratch>` buffers on all hot paths. |
| `com.vivideru.sgi.worldgen.PieceFloor`<br>`com.vivideru.sgi.worldgen.DecorationFilter`<br>`com.vivideru.sgi.worldgen.SunkStart` | `profile(...)`<br>`isDecoration(...)`<br>`lowered(...)` | Used `Collections.synchronizedMap(new WeakHashMap<>())` global monitors, serializing all C2ME worker threads during structure analysis. | Replaced with lock-free read `ConcurrentHashMap` + `IdentityWeakKey` and periodic stale-entry pruning. |
| `com.vivideru.sgi.worldgen.StructureFilter` | `plan(...)`<br>`fastSkip(...)`<br>`terrainVerdict(...)` | 1. Global `CACHE.clear()` caused re-planning spikes;<br>2. Blacklisted/underground structures allocated `Key` and `CompletableFuture` entries unnecessarily;<br>3. Verdict probe step was unaligned with the 4-block cache grid. | 1. Incremental FIFO eviction (16,384 cap);<br>2. Added `fastSkip()` O(1) short-circuit for ID-blacklisted, `UNDERGROUND_STRUCTURES`, `STRONGHOLDS`, and `BURY` structures before touching the cache;<br>3. Snapped sample coordinates to the 4-block grid to share cache entries with `TerrainShaper`. |
| `com.vivideru.sgi.worldgen.TerrainShaper` | `Function.compute(...)`<br>`Function.desiredSurface(...)`<br>`Site.reaches(...)` | 1. Column cache only covered local `0..15` (256 entries), forcing `NoiseChunk` border queries at `lx=16 / lz=16` to recompute every Y slice;<br>2. `Site` lacked an aggregate bounding box check;<br>3. Full per-column evaluation on smooth outer blend rings. | 1. Expanded cache to **17×17 (289 entries)** to eliminate border recomputation;<br>2. Added O(1) `Site` AABB rejection;<br>3. Added lazy adaptive 2×2 bilinear interpolation (`fastOuterSlope`) for per-block outer-slope chunks while keeping 25-corner efficiency on `cellWidth=4` chunks. |
| `com.vivideru.sgi.worldgen.ShapeMath`<br>`com.vivideru.sgi.worldgen.SlopeShape` | `geo(...)`<br>`simplex2D(...)` | 1. `geo()` scanned platform boxes twice and computed texture directions even when `t >= 1.0`;<br>2. `simplex2D()` executed three `% 12` modulo ops and 2D array lookups per call. | 1. `geo()` fuses distance + nearest-normal calculation in a single pass and exits early at `t >= 1.0`;<br>2. `SlopeShape` precomputes `permMod12`, flattens `GRAD_X`/`GRAD_Y`, and uses branchless `fastFloor`. |
| `com.vivideru.sgi.mixin.NoiseBasedChunkGeneratorMixin`<br>`com.vivideru.sgi.worldgen.TerrainConformUtil` | `createNoiseChunk(...)`<br>`doCreateBiomes(...)`<br>`applyCarvers(...)`<br>`expandReferences(...)` | `doCreateBiomes` eagerly created `NoiseChunk` even on empty chunks, blocking WGAccel's GPU biome/noise path; `expandReferences` scanned blacklisted structures unnecessarily. | Early-out at `HEAD` when `chunk.getAllReferences().isEmpty()` or all references pass `fastSkip()`. |
| `com.vivideru.sgi.config.StructureConfigManager` | `generateOrUpdateConfig(...)`<br>`loadConfig(...)` | Needed toggles for the new fast paths while staying 100% compatible with existing configs. | Preserves all original config keys and adds `"FreeTerraForged fast height lookup"` and `"Fast outer slope interpolation"` (both `true` by default). |

---

## 5. Verification & Benchmarks

- **Live Server/Client Profiling (FreeTerraForged + WGAccel + C2ME + FTF Roads)**:
  - `WGA GPU noise fill`: **Stayed ON permanently** (previously tripped `WGA GPU noise fill off` within seconds under original SGI 2.1.3)
  - `WGA GPU tile noise`: 101,376 live checks — **100% `IDENTICAL`**
  - `fill-to-ground`: 2,749 chunks trimmed, `0 warnings`
  - `structure refs` step time: `55.90 ms/chunk` → **`0.83 ms/chunk`**
  - `carvers` step time: `2096.74 ms/chunk` → **`0.78 ms/chunk`**
- **Numerical Parity & Throughput Verification (3,721 points vs. original 2.1.3 bytecode)**:
  - `SlopeShape.perlin2D` max error: `0.00e+00`
  - `SlopeShape.simplex2D` max error: `0.00e+00`
  - `ShapeMath.texture` max error: `1.70e-14`
  - `ShapeMath.catmullRomEnveloped` max error: `2.13e-14`
  - `ShapeMath.geo` (including texture directions) max error: `1.35e-13`
  - `geo + texture` throughput (1,440 chunks): `110.97 ms` (`~0.077 ms/chunk`)

---

## 6. Build & Installation

### Requirements
- Java 21
- Minecraft 1.21.1 / NeoForge 21.1+

### Build
```bash
gradle clean build
```
Output JAR: `build/libs/structure_generation_improver-2.1.3-wgaccel-opt.jar`

### Installation
Replace the original `structure_generation_improver-2.1.3-neoforge-1.21.1.jar` in your `mods/` folder with `structure_generation_improver-2.1.3-neoforge-1.21.1-wgaccel-opt.jar`. Existing `config/structure_generation_improver.json` files are fully compatible.

---

## License

This fork's modifications and repository documentation are licensed under [Creative Commons Attribution 4.0 International (CC BY 4.0)](LICENSE).
Original mod **Structure Generation Improver** by Vivideru retains its original rights (`All Rights Reserved` in upstream `neoforge.mods.toml`).

