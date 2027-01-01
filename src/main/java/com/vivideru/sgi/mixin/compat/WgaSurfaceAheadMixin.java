package com.vivideru.sgi.mixin.compat;

import com.vivideru.sgi.mixin.NoiseChunkAccessor;
import com.vivideru.sgi.worldgen.TerrainShaper;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * WGAccel compatibility bridge for {@code com.wgaccel.gen.SurfaceAhead}.
 *
 * <p>Critical fix #5: prevents {@code SurfaceAhead} from scheduling speculative GPU surface work
 * for SGI-shaped chunks (which are routed to CPU surface by {@link WgaGpuSurfaceMixin}).
 */
@Pseudo
@Mixin(targets = "com.wgaccel.gen.SurfaceAhead", remap = false)
public abstract class WgaSurfaceAheadMixin {
    @Inject(method = "filled", at = @At("HEAD"), cancellable = true, require = 0)
    private static void sgi$skipSurfaceAheadOnShapedChunk(
            ChunkAccess chunk,
            NoiseChunk noise,
            byte[] codes,
            BlockState[] table,
            int minCellY,
            int cellCountY,
            int cellHeight,
            String origin,
            CallbackInfo ci) {
        if (noise != null && ((NoiseChunkAccessor) noise).sgi$getBeardifier() instanceof TerrainShaper.ShapedSurface) {
            ci.cancel();
        }
    }
}
