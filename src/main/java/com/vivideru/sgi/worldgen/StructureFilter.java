package com.vivideru.sgi.worldgen;

import com.mojang.datafixers.util.Either;
import com.vivideru.sgi.StructureGenerationImprover;
import com.vivideru.sgi.config.StructureConfigManager;
import com.vivideru.sgi.mixin.JigsawStructureAccessor;
import com.vivideru.sgi.mixin.SinglePoolElementInvoker;
import com.vivideru.sgi.mixin.TemplateStructurePieceAccessor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TemplateStructurePiece;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

/**
 * Optimized structure plan evaluator and cache.
 *
 * <p>Optimizations over original SGI 2.1.3:
 * <ol>
 *   <li><b>Incremental FIFO eviction</b> (cap 16,384 entries, evicts oldest 1-by-1 instead of {@code CACHE.clear()}
 *       avalanche that forced re-planning every in-flight structure across 19+ C2ME worker threads).</li>
 *   <li><b>Zero-allocation early skip for blacklisted/underground/BURY structures</b> BEFORE touching
 *       {@link #CACHE} or allocating {@link CompletableFuture}: skips vanilla/underground structures in O(1).</li>
 *   <li><b>Early height/step/terrainAdjustment checks</b> before {@link DecorationFilter} and height sampling.</li>
 * </ol>
 */
public final class StructureFilter {
    private static final int MAX_CACHE = 16384;
    private static final int MAX_SAMPLES_PER_AXIS = 6;
    private static final double UNDERGROUND_RATIO = 0.6;
    private static final int CLUSTER_GAP_EXTRA = 4;
    private static final int CLUSTER_MAX_DY = 3;
    private static final double CLUSTER_MIN_COVERAGE = 0.4;
    private static final int RESTING_TOLERANCE = 4;

    private static final ConcurrentHashMap<Key, CompletableFuture<Plan>> CACHE = new ConcurrentHashMap<>(4096);
    private static final ConcurrentLinkedQueue<Key> EVICT_ORDER = new ConcurrentLinkedQueue<>();
    private static final AtomicInteger CACHE_SIZE = new AtomicInteger();

    private static final Plan SKIP_BLACKLISTED = skipped(Verdict.BLACKLISTED, null);
    private static final Plan SKIP_UNDERGROUND = skipped(Verdict.UNDERGROUND, null);

    private StructureFilter() {
    }

    public static void clearCache() {
        CACHE.clear();
        EVICT_ORDER.clear();
        CACHE_SIZE.set(0);
    }

    /**
     * Ultra-fast pre-check before touching the plan cache or sampling any terrain.
     * Returns {@code true} if this structure can be immediately ignored (e.g. blacklisted by ID without tags,
     * or underground/stronghold/BURY when not force-listed).
     */
    public static boolean fastSkip(Registry<Structure> registry, Structure structure, StructureConfigManager.Settings settings) {
        if (!settings.forceList().isEmpty()) {
            return false;
        }
        ResourceLocation id = registry.getKey(structure);
        if (id == null) {
            return true;
        }
        if (settings.structureBlacklist().matchesId(id)) {
            return true;
        }
        GenerationStep.Decoration step = structure.step();
        return step == GenerationStep.Decoration.UNDERGROUND_STRUCTURES
                || step == GenerationStep.Decoration.STRONGHOLDS
                || structure.terrainAdaptation() == TerrainAdjustment.BURY;
    }

    public static Plan plan(ChunkGenerator generator, RandomState randomState, LevelHeightAccessor heights, RegistryAccess registries, StructureStart start, StructureConfigManager.Settings settings) {
        Registry<Structure> registry = registries.registryOrThrow(Registries.STRUCTURE);
        Structure structure = start.getStructure();
        ResourceLocation id = registry.getKey(structure);
        if (id == null) {
            return SKIP_BLACKLISTED;
        }

        // Fast-path skip without allocating Key/CompletableFuture when force list is empty
        if (settings.forceList().isEmpty()) {
            if (settings.structureBlacklist().matchesId(id)) {
                return SKIP_BLACKLISTED;
            }
            GenerationStep.Decoration step = structure.step();
            if (step == GenerationStep.Decoration.UNDERGROUND_STRUCTURES
                    || step == GenerationStep.Decoration.STRONGHOLDS
                    || structure.terrainAdaptation() == TerrainAdjustment.BURY) {
                return SKIP_UNDERGROUND;
            }
        }

        Key key = new Key(start.getChunkPos().toLong(), id, randomState);
        CompletableFuture<Plan> future = CACHE.get(key);
        if (future == null) {
            CompletableFuture<Plan> mine = new CompletableFuture<>();
            future = CACHE.putIfAbsent(key, mine);
            if (future == null) {
                EVICT_ORDER.add(key);
                if (CACHE_SIZE.incrementAndGet() > MAX_CACHE) {
                    Key old = EVICT_ORDER.poll();
                    if (old != null && CACHE.remove(old) != null) {
                        CACHE_SIZE.decrementAndGet();
                    }
                }
                Plan plan;
                try {
                    long t0 = Timing.start();
                    Holder<Structure> holder = registry.getResourceKey(structure).flatMap(registry::getHolder).orElse(null);
                    plan = evaluate(generator, randomState, heights, start, id, holder, settings);
                    Timing.stop(Timing.Step.PLAN, t0);
                } catch (Throwable t) {
                    if (CACHE.remove(key, mine)) {
                        CACHE_SIZE.decrementAndGet();
                    }
                    mine.completeExceptionally(t);
                    throw t;
                }
                mine.complete(plan);
                if (StructureGenerationImprover.LOGGER.isDebugEnabled()) {
                    if (plan.process()) {
                        StructureGenerationImprover.LOGGER.debug("SGI processes {} at {} (anchor {}): {}", id, start.getChunkPos(), plan.anchorY(), describe(plan));
                    } else {
                        StructureGenerationImprover.LOGGER.debug("SGI skips {} at {}: {}", id, start.getChunkPos(), plan.verdict());
                    }
                }
                return plan;
            }
        }
        return future.join();
    }

    public static String describe(Plan plan) {
        TerrainShaper.Site site = plan.site();
        if (site == null) {
            return "no terrain shaping";
        }
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (TerrainShaper.Outline outline : site.outlines()) {
            minX = Math.min(minX, outline.minX);
            minZ = Math.min(minZ, outline.minZ);
            maxX = Math.max(maxX, outline.maxX);
            maxZ = Math.max(maxZ, outline.maxZ);
        }
        StringBuilder sb = new StringBuilder();
        sb.append("window x[").append(site.winX0).append("..").append(site.winX1 - 1)
                .append("] z[").append(site.winZ0).append("..").append(site.winZ1 - 1)
                .append("] room W").append(minX - site.winX0).append(" E").append(site.winX1 - maxX)
                .append(" N").append(minZ - site.winZ0).append(" S").append(site.winZ1 - maxZ)
                .append(", ").append(site.outlines().size()).append(site.outlines().size() == 1 ? " outline" : " outlines")
                .append(", ").append(site.buriedCount()).append(" buried");
        int shown = 0;
        for (TerrainShaper.Outline outline : site.outlines()) {
            if (shown == 8) {
                sb.append("; ...");
                break;
            }
            sb.append("; #").append(shown++).append(' ').append(outline.describe());
        }
        return sb.toString();
    }

    private static Plan skipped(Verdict verdict, ResourceLocation id) {
        return new Plan(verdict, id, 0, List.of(), null);
    }

    private static Plan evaluate(ChunkGenerator generator, RandomState randomState, LevelHeightAccessor heights, StructureStart start, ResourceLocation id, Holder<Structure> holder, StructureConfigManager.Settings s) {
        boolean forced = s.forceList().matches(id, holder);
        if (!forced) {
            if (s.structureBlacklist().matches(id, holder)) {
                return skipped(Verdict.BLACKLISTED, id);
            }
            Structure structure = start.getStructure();
            GenerationStep.Decoration step = structure.step();
            if (step == GenerationStep.Decoration.UNDERGROUND_STRUCTURES
                    || step == GenerationStep.Decoration.STRONGHOLDS
                    || structure.terrainAdaptation() == TerrainAdjustment.BURY) {
                return skipped(Verdict.UNDERGROUND, id);
            }
            if (DecorationFilter.isDecoration(start)) {
                return skipped(Verdict.DECORATION, id);
            }
        }
        int[] shifts = PlacementHeight.shifts(start.getPieces(), generator, randomState, heights);
        BoundingBox box = start.getBoundingBox();
        if (shifts != null) {
            box = PlacementHeight.startBox(start.getPieces(), shifts, box);
        }
        if (box.minY() < s.minHeight() || box.minY() > s.maxHeight()) {
            return skipped(Verdict.OUT_OF_HEIGHT_RANGE, id);
        }
        Verdict verdict = forced ? Verdict.PROCESS : terrainVerdict(generator, randomState, heights, start, shifts, box, s);
        if (verdict != Verdict.PROCESS) {
            return skipped(verdict, id);
        }
        Underground.Piece[] parts = undergroundPieces(start, shifts);
        Underground.Natural natural = (x, z) -> NaturalHeights.at(generator, randomState, heights, x, z);
        int anchorY = Underground.surfaceLevel(parts, box.minY(), natural);
        boolean sunk = false;
        int surface;
        if (parts.length > 0 && (anchorY == parts[0].ground() || anchorY == box.minY())
                && (surface = SunkStart.surface(start.getStructure(), parts[0], generator, heights, natural)) != Integer.MIN_VALUE
                && surface > anchorY) {
            anchorY = surface;
            sunk = true;
        }
        List<BoundingBox> pieceBoxes = floorAdjustedBoxes(start, shifts, anchorY);
        if (pieceBoxes.isEmpty()) {
            return skipped(Verdict.OUT_OF_HEIGHT_RANGE, id);
        }
        return new Plan(Verdict.PROCESS, id, anchorY, pieceBoxes, site(generator, randomState, heights, start, shifts, sunk, id, anchorY, parts, natural, s));
    }

    private static Verdict terrainVerdict(ChunkGenerator generator, RandomState randomState, LevelHeightAccessor heights, StructureStart start, int[] shifts, BoundingBox box, StructureConfigManager.Settings s) {
        List<StructurePiece> startPieces = start.getPieces();
        ArrayList<BoundingBox> pieces = new ArrayList<>(startPieces.size());
        for (int i = 0; i < startPieces.size(); ++i) {
            BoundingBox pb = startPieces.get(i).getBoundingBox();
            if (pb == null) continue;
            int dy = PlacementHeight.of(shifts, i);
            pieces.add(dy == 0 ? pb : pb.moved(0, dy, 0));
        }
        if (pieces.isEmpty()) {
            return Verdict.PROCESS;
        }
        int span = Math.max(box.getXSpan(), box.getZSpan());
        // Snap step and sample coordinates to the 4-block grid so samples reuse the exact same cache slots as TerrainShaper!
        int step = Math.max(4, (((int) Math.ceil((double) span / (double) MAX_SAMPLES_PER_AXIS)) + 3) & ~3);
        int samples = 0;
        int underground = 0;
        int water = 0;
        int gapHits = 0;
        for (int x = snap(box.minX() + step / 2); x <= box.maxX(); x += step) {
            for (int z = snap(box.minZ() + step / 2); z <= box.maxZ(); z += step) {
                int pieceMinY = Integer.MAX_VALUE;
                for (int i = 0; i < pieces.size(); ++i) {
                    BoundingBox pb = pieces.get(i);
                    if (x < pb.minX() || x > pb.maxX() || z < pb.minZ() || z > pb.maxZ() || pb.minY() >= pieceMinY) continue;
                    pieceMinY = pb.minY();
                }
                if (pieceMinY == Integer.MAX_VALUE) continue;
                long column = NaturalHeights.column(generator, randomState, heights, x, z);
                int surface = NaturalHeights.topOf(column) + 1;
                int floor = NaturalHeights.groundOf(column) + 1;
                ++samples;
                if (box.maxY() < surface - 2) {
                    ++underground;
                }
                if (surface - floor > 2) {
                    ++water;
                }
                if (pieceMinY - surface > s.floatingAirGap()) {
                    ++gapHits;
                }
            }
        }
        if (samples == 0) {
            return Verdict.PROCESS;
        }
        if ((double) underground >= (double) samples * UNDERGROUND_RATIO) {
            return Verdict.UNDERGROUND;
        }
        if (!s.autoSkipFloating()) {
            return Verdict.PROCESS;
        }
        if ((double) water / (double) samples >= s.waterColumnRatio()) {
            return Verdict.ON_WATER;
        }
        int score = 0;
        double gapRatio = (double) gapHits / (double) samples;
        if (gapRatio >= s.floatingColumnRatio()) {
            score += 2;
        } else if (gapRatio >= s.floatingColumnRatio() * 0.5) {
            ++score;
        }
        Structure structure = start.getStructure();
        if (structure instanceof JigsawStructure jigsaw && ((JigsawStructureAccessor) (Object) jigsaw).sgi$getProjectStartToHeightmap().isEmpty()) {
            ++score;
        }
        if (s.terrainAdaptationNoneHint() && structure.terrainAdaptation() == TerrainAdjustment.NONE) {
            ++score;
        }
        return score >= 2 ? Verdict.FLOATING : Verdict.PROCESS;
    }

    private static Underground.Piece[] undergroundPieces(StructureStart start, int[] shifts) {
        List<StructurePiece> pieces = start.getPieces();
        Underground.Piece[] parts = new Underground.Piece[pieces.size()];
        for (int i = 0; i < parts.length; ++i) {
            StructurePiece piece = pieces.get(i);
            BoundingBox pb = piece.getBoundingBox();
            if (pb == null) {
                parts[i] = new Underground.Piece(0, 0, 0, 0, 0, 0, Integer.MIN_VALUE, false);
                continue;
            }
            int dy = PlacementHeight.of(shifts, i);
            boolean rigid = !(piece instanceof PoolElementStructurePiece pool && pool.getElement().getProjection() == StructureTemplatePool.Projection.TERRAIN_MATCHING);
            int floorY = PieceFloor.floorY(piece);
            parts[i] = new Underground.Piece(pb.minX(), pb.minY() + dy, pb.minZ(), pb.maxX(), pb.maxY() + dy, pb.maxZ(),
                    floorY == Integer.MIN_VALUE ? Integer.MIN_VALUE : floorY + PlacementHeight.floorShift(piece, dy), rigid);
        }
        return parts;
    }

    private static List<BoundingBox> floorAdjustedBoxes(StructureStart start, int[] shifts, int anchorY) {
        List<StructurePiece> pieces = start.getPieces();
        ArrayList<BoundingBox> boxes = new ArrayList<>(pieces.size());
        for (int i = 0; i < pieces.size(); ++i) {
            BoundingBox pb = floorAdjustedBox(pieces.get(i), PlacementHeight.of(shifts, i), anchorY);
            if (pb == null) continue;
            boxes.add(pb);
        }
        return boxes;
    }

    public static BoundingBox floorAdjustedBox(StructurePiece piece, int anchorY) {
        return floorAdjustedBox(piece, 0, anchorY);
    }

    private static BoundingBox floorAdjustedBox(StructurePiece piece, int dy, int anchorY) {
        BoundingBox pb = piece.getBoundingBox();
        if (pb == null) {
            return null;
        }
        if (dy != 0) {
            pb = pb.moved(0, dy, 0);
        }
        int floorY = PieceFloor.floorY(piece);
        if (floorY != Integer.MIN_VALUE) {
            floorY += PlacementHeight.floorShift(piece, dy);
            if (floorY > anchorY + PieceFloor.MAX_FLOOR_ABOVE_ANCHOR) {
                return null;
            }
            if (floorY > pb.minY() && floorY <= pb.maxY()) {
                pb = new BoundingBox(pb.minX(), floorY, pb.minZ(), pb.maxX(), pb.maxY(), pb.maxZ());
            }
        }
        return pb;
    }

    private static BoundingBox restingOnGround(StructurePiece piece, int dy, Underground.Natural natural) {
        BoundingBox pb = piece.getBoundingBox();
        if (pb == null) {
            return null;
        }
        if (dy != 0) {
            pb = pb.moved(0, dy, 0);
        }
        int floorY = PieceFloor.floorY(piece);
        if (floorY == Integer.MIN_VALUE) {
            return null;
        }
        floorY += PlacementHeight.floorShift(piece, dy);
        int ground = floorY > pb.minY() && floorY <= pb.maxY() ? floorY : pb.minY();
        int x0 = pb.minX() + 1;
        int x1 = pb.maxX() - 1;
        int z0 = pb.minZ() + 1;
        int z1 = pb.maxZ() - 1;
        int[] g = new int[]{
                natural.ground(snap((x0 + x1) / 2), snap((z0 + z1) / 2)),
                natural.ground(snap(x0), snap(z0)),
                natural.ground(snap(x1), snap(z0)),
                natural.ground(snap(x0), snap(z1)),
                natural.ground(snap(x1), snap(z1))
        };
        Arrays.sort(g);
        if (ground - g[2] > RESTING_TOLERANCE) {
            return null;
        }
        return new BoundingBox(pb.minX(), ground, pb.minZ(), pb.maxX(), pb.maxY(), pb.maxZ());
    }

    private static int snap(int v) {
        return v & ~3;
    }

    private static TerrainShaper.Site site(ChunkGenerator generator, RandomState randomState, LevelHeightAccessor heights, StructureStart start, int[] shifts, boolean sunk, ResourceLocation id, int anchorY, Underground.Piece[] parts, Underground.Natural natural, StructureConfigManager.Settings s) {
        if (!s.terrainShaping()) {
            return null;
        }
        Structure structure = start.getStructure();
        GenerationStep.Decoration step = structure.step();
        if (step == GenerationStep.Decoration.UNDERGROUND_STRUCTURES || step == GenerationStep.Decoration.STRONGHOLDS) {
            return null;
        }
        if (structure.terrainAdaptation() == TerrainAdjustment.BURY) {
            return null;
        }
        int[] why = Underground.classify(parts, anchorY, natural);
        List<StructurePiece> pieces = start.getPieces();
        ArrayList<TerrainShaper.Member> members = new ArrayList<>();
        for (int i = 0; i < pieces.size(); ++i) {
            StructurePiece piece = pieces.get(i);
            if (Underground.underground(why[i]) || Underground.insideSurfacePiece(parts, why, i)
                    || (piece instanceof PoolElementStructurePiece pool && pool.getElement().getProjection() == StructureTemplatePool.Projection.TERRAIN_MATCHING)) {
                continue;
            }
            BoundingBox pb = floorAdjustedBox(piece, PlacementHeight.of(shifts, i), anchorY);
            if (pb == null) {
                pb = restingOnGround(piece, PlacementHeight.of(shifts, i), natural);
            }
            if (pb == null || (sunk && Underground.groundRow(why[i], pb.minY(), anchorY) <= anchorY - 6)) continue;
            members.add(new TerrainShaper.Member(pb.minX(), pb.minZ(), pb.maxX() + 1, pb.maxZ() + 1,
                    Underground.groundRow(why[i], pb.minY(), anchorY), !isFoundationBlacklisted(piece, s)));
        }
        if (members.isEmpty()) {
            return null;
        }
        ChunkPos sc = start.getChunkPos();
        int reach = TerrainConformUtil.MAX_REFERENCE_DISTANCE;
        int winX0 = SectionPos.sectionToBlockCoord(sc.x - reach);
        int winZ0 = SectionPos.sectionToBlockCoord(sc.z - reach);
        int winX1 = SectionPos.sectionToBlockCoord(sc.x + reach + 1);
        int winZ1 = SectionPos.sectionToBlockCoord(sc.z + reach + 1);
        int margin = s.flatMargin();
        int[] mask = new int[members.size() * 4];
        for (int i = 0; i < members.size(); ++i) {
            TerrainShaper.Member m = members.get(i);
            mask[i * 4] = m.x0() - margin;
            mask[i * 4 + 1] = m.z0() - margin;
            mask[i * 4 + 2] = m.x1() + margin;
            mask[i * 4 + 3] = m.z1() + margin;
        }
        TerrainShaper.Site site = new TerrainShaper.Site(id, winX0, winZ0, winX1, winZ1, mask, Underground.buriedBoxes(parts, why, anchorY));
        for (List<TerrainShaper.Member> group : outlineGroups(members, margin)) {
            TerrainShaper.Outline outline = new TerrainShaper.Outline(site, group.toArray(new TerrainShaper.Member[0]));
            int[] ring = new int[8];
            for (int j = 0; j < 8; ++j) {
                int[] p = outline.ringSample(j, margin, s.blendRadius());
                ring[j] = NaturalHeights.top(generator, randomState, heights, p[0], p[1]);
            }
            outline.setBlend(outline.meanGround(), ring, s::blendRadiusFor);
            outline.setBounds(margin, s.shapeIrregularity(), s.shapeExtraWidth());
            site.add(outline);
        }
        return site;
    }

    private static List<List<TerrainShaper.Member>> outlineGroups(List<TerrainShaper.Member> members, int flatMargin) {
        int n = members.size();
        ArrayList<List<TerrainShaper.Member>> groups = new ArrayList<>();
        if (n == 1) {
            groups.add(List.of(members.get(0)));
            return groups;
        }
        int[] parent = new int[n];
        for (int i = 0; i < n; ++i) {
            parent[i] = i;
        }
        double maxGap = 2.0 * (double) flatMargin + CLUSTER_GAP_EXTRA;
        double maxGapSq = maxGap * maxGap;
        for (int i = 0; i < n; ++i) {
            TerrainShaper.Member a = members.get(i);
            for (int j = i + 1; j < n; ++j) {
                TerrainShaper.Member b = members.get(j);
                if (Math.abs(a.groundY() - b.groundY()) > CLUSTER_MAX_DY) continue;
                int gx = Math.max(0, Math.max(b.x0() - a.x1(), a.x0() - b.x1()));
                int gz = Math.max(0, Math.max(b.z0() - a.z1(), a.z0() - b.z1()));
                if ((double) gx * (double) gx + (double) gz * (double) gz > maxGapSq) continue;
                int ra = find(parent, i);
                int rb = find(parent, j);
                if (ra != rb) {
                    parent[rb] = ra;
                }
            }
        }
        LinkedHashMap<Integer, List<TerrainShaper.Member>> components = new LinkedHashMap<>();
        for (int i = 0; i < n; ++i) {
            components.computeIfAbsent(find(parent, i), k -> new ArrayList<>()).add(members.get(i));
        }
        for (List<TerrainShaper.Member> component : components.values()) {
            if (component.size() == 1) {
                groups.add(component);
                continue;
            }
            int x0 = Integer.MAX_VALUE;
            int z0 = Integer.MAX_VALUE;
            int x1 = Integer.MIN_VALUE;
            int z1 = Integer.MIN_VALUE;
            double area = 0.0;
            for (TerrainShaper.Member m : component) {
                x0 = Math.min(x0, m.x0());
                z0 = Math.min(z0, m.z0());
                x1 = Math.max(x1, m.x1());
                z1 = Math.max(z1, m.z1());
                area += (double) m.area();
            }
            double coverage = Math.min(1.0, area / ((double) (x1 - x0) * (double) (z1 - z0)));
            if (coverage >= CLUSTER_MIN_COVERAGE) {
                groups.add(component);
            } else {
                for (TerrainShaper.Member m : component) {
                    groups.add(List.of(m));
                }
            }
        }
        return groups;
    }

    private static int find(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }

    private static boolean isFoundationBlacklisted(StructurePiece piece, StructureConfigManager.Settings s) {
        if (s.foundationBlacklist().isEmpty()) {
            return false;
        }
        ResourceLocation template = templateId(piece);
        return template != null && s.foundationBlacklist().matchesId(template);
    }

    static ResourceLocation templateId(StructurePiece piece) {
        if (piece instanceof TemplateStructurePiece) {
            String templateName = ((TemplateStructurePieceAccessor) piece).sgi$getTemplateName();
            return templateName == null ? null : ResourceLocation.tryParse(templateName);
        }
        if (piece instanceof PoolElementStructurePiece pool) {
            StructurePoolElement element = pool.getElement();
            if (element instanceof SinglePoolElement single) {
                Either<ResourceLocation, StructureTemplate> template = ((SinglePoolElementInvoker) single).sgi$getTemplateLocation();
                return template == null ? null : template.left().orElse(null);
            }
            return ForeignPoolElements.location(element);
        }
        return null;
    }

    public enum Verdict {
        PROCESS,
        BLACKLISTED,
        DECORATION,
        OUT_OF_HEIGHT_RANGE,
        UNDERGROUND,
        FLOATING,
        ON_WATER;
    }

    public record Plan(Verdict verdict, ResourceLocation id, int anchorY, List<BoundingBox> pieceBoxes, TerrainShaper.Site site) {
        public boolean process() {
            return this.verdict == Verdict.PROCESS;
        }
    }

    private record Key(long startChunk, ResourceLocation id, RandomState world) {
    }
}
