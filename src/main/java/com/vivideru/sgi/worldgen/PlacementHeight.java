package com.vivideru.sgi.worldgen;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.ScatteredFeaturePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.structures.IglooPieces;

final class PlacementHeight {
    private static final int SAMPLES_PER_AXIS = 8;
    private static final int IGLOO_Y = 90;

    private PlacementHeight() {
    }

    static int[] shifts(List<StructurePiece> pieces, ChunkGenerator generator, RandomState randomState, LevelHeightAccessor heights) {
        int[] shifts = null;
        int iglooTop = Integer.MIN_VALUE;
        for (int i = 0; i < pieces.size(); ++i) {
            StructurePiece piece = pieces.get(i);
            BoundingBox box = piece.getBoundingBox();
            if (box == null) continue;
            int dy;
            if (piece instanceof IglooPieces.IglooPiece igloo) {
                if (iglooTop == Integer.MIN_VALUE) {
                    iglooTop = iglooTop(pieces, generator, randomState, heights);
                }
                dy = igloo.templatePosition().getY() + (iglooTop - IGLOO_Y) - box.minY();
            } else if (piece instanceof ScatteredFeaturePiece) {
                dy = averageTop(box, generator, randomState, heights) - box.minY();
            } else {
                continue;
            }
            if (shifts == null) {
                shifts = new int[pieces.size()];
            }
            shifts[i] = dy;
        }
        return shifts;
    }

    static int of(int[] shifts, int i) {
        return shifts == null || i >= shifts.length ? 0 : shifts[i];
    }

    static int floorShift(StructurePiece piece, int boxShift) {
        BoundingBox box = piece.getBoundingBox();
        if (piece instanceof IglooPieces.IglooPiece igloo && box != null) {
            return boxShift + box.minY() - igloo.templatePosition().getY();
        }
        return boxShift;
    }

    static BoundingBox startBox(List<StructurePiece> pieces, int[] shifts, BoundingBox fallback) {
        ArrayList<BoundingBox> boxes = new ArrayList<>(pieces.size());
        for (int i = 0; i < pieces.size(); ++i) {
            BoundingBox box = pieces.get(i).getBoundingBox();
            if (box == null) continue;
            int dy = of(shifts, i);
            boxes.add(dy == 0 ? box : box.moved(0, dy, 0));
        }
        return BoundingBox.encapsulatingBoxes(boxes).orElse(fallback);
    }

    private static int iglooTop(List<StructurePiece> pieces, ChunkGenerator generator, RandomState randomState, LevelHeightAccessor heights) {
        IglooPieces.IglooPiece dome = null;
        for (StructurePiece piece : pieces) {
            if (!(piece instanceof IglooPieces.IglooPiece igloo)) continue;
            if (piece.getBoundingBox() == null || (dome != null && igloo.templatePosition().getY() <= dome.templatePosition().getY())) continue;
            dome = igloo;
        }
        if (dome == null) {
            return IGLOO_Y;
        }
        BoundingBox box = dome.getBoundingBox();
        return NaturalHeights.top(generator, randomState, heights, ((box.minX() + box.maxX()) >> 1) & ~3, ((box.minZ() + box.maxZ()) >> 1) & ~3);
    }

    private static int averageTop(BoundingBox box, ChunkGenerator generator, RandomState randomState, LevelHeightAccessor heights) {
        int span = Math.max(box.getXSpan(), box.getZSpan());
        // Snap step to 4-block grid to hit NaturalHeights cache without redundant probes
        int step = Math.max(4, (((int) Math.ceil((double) span / (double) SAMPLES_PER_AXIS)) + 3) & ~3);
        long sum = 0L;
        int n = 0;
        for (int x = (box.minX() + step / 2) & ~3; x <= box.maxX(); x += step) {
            for (int z = (box.minZ() + step / 2) & ~3; z <= box.maxZ(); z += step) {
                sum += NaturalHeights.top(generator, randomState, heights, x, z);
                ++n;
            }
        }
        return n == 0 ? box.minY() : (int) Math.floorDiv(sum, n);
    }
}
