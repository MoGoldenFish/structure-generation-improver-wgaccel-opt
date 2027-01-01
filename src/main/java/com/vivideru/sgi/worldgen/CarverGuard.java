package com.vivideru.sgi.worldgen;

import com.vivideru.sgi.mixin.CarvingMaskAccessor;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.DensityFunctions;
import org.apache.commons.lang3.mutable.MutableBoolean;

public final class CarverGuard {
    private CarverGuard() {
    }

    public static void install(CarvingMask mask, DensityFunctions.BeardifierOrMarker beardifier) {
        if (!(beardifier instanceof TerrainShaper.CarveGuard guard)) {
            return;
        }
        CarvingMask.Mask previous = ((CarvingMaskAccessor) mask).sgi$getAdditionalMask();
        if (previous instanceof Chained chained && chained.guard == guard) {
            return;
        }
        mask.setAdditionalMask(new Chained(guard, previous));
    }

    public static boolean guarded(CarvingMask mask) {
        return ((CarvingMaskAccessor) mask).sgi$getAdditionalMask() instanceof Chained;
    }

    public static void canyonStarts(CarvingMask mask) {
        if (((CarvingMaskAccessor) mask).sgi$getAdditionalMask() instanceof Chained chained) {
            chained.canyon = true;
        }
    }

    public static void canyonEnds(CarvingMask mask, ChunkAccess chunk, BlockCarver carver) {
        if (((CarvingMaskAccessor) mask).sgi$getAdditionalMask() instanceof Chained chained) {
            chained.canyon = false;
            chained.openReached(mask, chunk, carver);
        }
    }

    private static final class Chained implements CarvingMask.Mask {
        final TerrainShaper.CarveGuard guard;
        final CarvingMask.Mask previous;
        boolean canyon;
        private final int[] canyonTop = new int[256];
        private final long[] opened = new long[4];
        private boolean pending;

        Chained(TerrainShaper.CarveGuard guard, CarvingMask.Mask previous) {
            this.guard = guard;
            this.previous = previous;
            Arrays.fill(this.canyonTop, Integer.MIN_VALUE);
        }

        @Override
        public boolean test(int x, int y, int z) {
            if (this.canyon && ((x | z) & 0xFFFFFFF0) == 0) {
                int i = z << 4 | x;
                if (y > this.canyonTop[i]) {
                    this.canyonTop[i] = y;
                }
                this.pending = true;
            }
            return this.guard.protects(x, y, z, this.canyon) || this.previous.test(x, y, z);
        }

        void openReached(CarvingMask mask, ChunkAccess chunk, BlockCarver carver) {
            if (!this.pending) {
                return;
            }
            this.pending = false;
            int minX = chunk.getPos().getMinBlockX();
            int minZ = chunk.getPos().getMinBlockZ();
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
            BlockPos.MutableBlockPos below = new BlockPos.MutableBlockPos();
            long[] open = this.opened.clone();
            for (int i = 0; i < 256; ++i) {
                if (this.canyonTop[i] == Integer.MIN_VALUE || (open[i >> 6] & (1L << i)) != 0L) continue;
                int lx = i & 0xF;
                int lz = i >> 4;
                int row = this.guard.canyonRow(lx, lz);
                if (row == Integer.MIN_VALUE || this.canyonTop[i] <= row) continue;
                BlockState atRow = chunk.getBlockState(pos.set(minX + lx, row, minZ + lz));
                if (!atRow.isAir() && atRow.getFluidState().isEmpty()) continue;
                open[i >> 6] |= 1L << i;
            }
            for (int i = 0; i < 256; ++i) {
                long bit = 1L << i;
                if ((open[i >> 6] & bit) == 0L || (this.opened[i >> 6] & bit) != 0L) continue;
                int lx = i & 0xF;
                int lz = i >> 4;
                int neighbours = openAt(open, lx - 1, lz) + openAt(open, lx + 1, lz) + openAt(open, lx, lz - 1) + openAt(open, lx, lz + 1);
                if (neighbours < 2) continue;
                this.opened[i >> 6] |= bit;
                int row = this.guard.canyonRow(lx, lz);
                MutableBoolean reachedSurface = new MutableBoolean(false);
                for (int y = this.guard.fillTop(lx, lz); y > row; --y) {
                    mask.set(lx, y, lz);
                    carver.carve(pos.set(minX + lx, y, minZ + lz), below, reachedSurface);
                }
            }
        }

        private static int openAt(long[] open, int lx, int lz) {
            if (((lx | lz) & 0xFFFFFFF0) != 0) {
                return 1;
            }
            int i = lz << 4 | lx;
            return (open[i >> 6] & (1L << i)) != 0L ? 1 : 0;
        }
    }

    @FunctionalInterface
    public interface BlockCarver {
        boolean carve(BlockPos.MutableBlockPos pos, BlockPos.MutableBlockPos below, MutableBoolean reachedSurface);
    }
}
