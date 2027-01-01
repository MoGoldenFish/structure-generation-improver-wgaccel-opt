package com.vivideru.sgi.worldgen;

import com.vivideru.sgi.mixin.StructureTemplateAccessor;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.Vec3i;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

/**
 * Lock-free decoration template classifier.
 */
public final class DecorationFilter {
    private static final int MAX_FOOTPRINT = 16;
    private static final int MAX_HEIGHT = 32;
    private static final int CLEANUP_THRESHOLD = 4096;
    private static final ConcurrentHashMap<PieceFloor.IdentityWeakKey<StructureTemplate>, Boolean> CACHE = new ConcurrentHashMap<>();
    private static final AtomicInteger INSERT_COUNT = new AtomicInteger();

    private DecorationFilter() {
    }

    public static void clearCache() {
        CACHE.clear();
    }

    public static boolean isDecoration(StructureStart start) {
        int templated = 0;
        for (StructurePiece piece : start.getPieces()) {
            StructureTemplate template = PieceFloor.templateOf(piece);
            if (template == null) continue;
            ++templated;
            if (isDecoration(template)) continue;
            return false;
        }
        return templated > 0;
    }

    public static boolean isDecoration(StructureTemplate template) {
        PieceFloor.IdentityWeakKey<StructureTemplate> lookup = new PieceFloor.IdentityWeakKey<>(template);
        Boolean cached = CACHE.get(lookup);
        if (cached != null) {
            return cached;
        }
        Boolean result = classify(template);
        if (CACHE.putIfAbsent(lookup, result) == null && (INSERT_COUNT.incrementAndGet() & (CLEANUP_THRESHOLD - 1)) == 0) {
            CACHE.keySet().removeIf(k -> k.get() == null);
        }
        return result;
    }

    private static boolean classify(StructureTemplate template) {
        Vec3i size = template.getSize();
        if (size.getX() > MAX_FOOTPRINT || size.getZ() > MAX_FOOTPRINT || size.getY() > MAX_HEIGHT) {
            return false;
        }
        StructureTemplateAccessor accessor = (StructureTemplateAccessor) template;
        if (!accessor.sgi$getEntities().isEmpty()) {
            return false;
        }
        List<StructureTemplate.Palette> palettes = accessor.sgi$getPalettes();
        if (palettes.isEmpty()) {
            return false;
        }
        for (StructureTemplate.Palette palette : palettes) {
            for (StructureTemplate.StructureBlockInfo info : palette.blocks()) {
                BlockState state = info.state();
                if (info.nbt() != null || state.hasBlockEntity()) {
                    return false;
                }
                if (isLandscapeBlock(state)) continue;
                return false;
            }
        }
        return true;
    }

    private static boolean isLandscapeBlock(BlockState s) {
        if (s.isAir() || !s.getFluidState().isEmpty()) {
            return true;
        }
        if (s.is(Blocks.STRUCTURE_VOID) || s.is(Blocks.JIGSAW)) {
            return true;
        }
        if (s.canBeReplaced()) {
            return true;
        }
        if (s.is(BlockTags.DIRT) || s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(BlockTags.SAND)
                || s.is(BlockTags.TERRACOTTA) || s.is(BlockTags.SNOW) || s.is(BlockTags.ICE)) {
            return true;
        }
        if (s.is(Blocks.GRAVEL) || s.is(Blocks.CLAY) || s.is(Blocks.MUD) || s.is(Blocks.MOSS_BLOCK)
                || s.is(Blocks.MOSS_CARPET) || s.is(Blocks.PACKED_MUD) || s.is(Blocks.CALCITE)
                || s.is(Blocks.DRIPSTONE_BLOCK) || s.is(Blocks.POINTED_DRIPSTONE) || s.is(Blocks.MAGMA_BLOCK)
                || s.is(Blocks.OBSIDIAN) || s.is(Blocks.MOSSY_COBBLESTONE) || s.is(Blocks.COBBLESTONE)) {
            return true;
        }
        if (s.is(BlockTags.LOGS) || s.is(BlockTags.LEAVES) || s.is(BlockTags.SAPLINGS) || s.is(BlockTags.FLOWERS)) {
            return true;
        }
        return s.is(Blocks.MANGROVE_ROOTS) || s.is(Blocks.MUDDY_MANGROVE_ROOTS) || s.is(Blocks.BAMBOO)
                || s.is(Blocks.CACTUS) || s.is(Blocks.SUGAR_CANE) || s.is(Blocks.PUMPKIN) || s.is(Blocks.MELON)
                || s.is(Blocks.LILY_PAD) || s.is(Blocks.CHORUS_PLANT) || s.is(Blocks.CHORUS_FLOWER)
                || s.is(Blocks.BROWN_MUSHROOM_BLOCK) || s.is(Blocks.RED_MUSHROOM_BLOCK) || s.is(Blocks.MUSHROOM_STEM)
                || s.is(Blocks.SHROOMLIGHT) || s.is(Blocks.AZALEA) || s.is(Blocks.FLOWERING_AZALEA)
                || s.is(Blocks.SPORE_BLOSSOM) || s.is(Blocks.HANGING_ROOTS) || s.is(Blocks.ROOTED_DIRT)
                || s.is(Blocks.CAVE_VINES) || s.is(Blocks.CAVE_VINES_PLANT) || s.is(Blocks.GLOW_LICHEN)
                || s.is(Blocks.COCOA) || s.is(Blocks.SWEET_BERRY_BUSH) || s.is(Blocks.SNOW_BLOCK)
                || s.is(Blocks.POWDER_SNOW) || s.is(Blocks.BEE_NEST);
    }
}
