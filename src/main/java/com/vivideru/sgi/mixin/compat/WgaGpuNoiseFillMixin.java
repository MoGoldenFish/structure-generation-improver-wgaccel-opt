package com.vivideru.sgi.mixin.compat;

import com.vivideru.sgi.worldgen.TerrainConformUtil;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * WGAccel compatibility bridge for {@code com.wgaccel.gen.GpuNoiseFill}.
 *
 * <p>Critical fix #3 (Zero wasted GPU look-ahead on SGI-shaped chunks):
 * At the end of {@code STRUCTURE_REFERENCES}, WGAccel calls {@code GpuNoiseFill.structureTerrain(chunk)}
 * to decide whether the background GPU look-ahead thread should speculatively compute a stand-in chunk.
 * Vanilla WGAccel only checks {@code structure.terrainAdaptation() != NONE}, which misses structures
 * whose {@code terrainAdaptation == NONE} that SGI still shapes!
 *
 * <p>Returning {@code true} when {@link TerrainConformUtil#chunkMayBeShaped(ChunkAccess)} is true ensures
 * the GPU look-ahead worker never wastes GPU bandwidth or memory building stand-in results for chunks
 * that SGI will shape on CPU.
 */
@Pseudo
@Mixin(targets = "com.wgaccel.gen.GpuNoiseFill", remap = false)
public abstract class WgaGpuNoiseFillMixin {
    @Inject(method = "structureTerrain", at = @At("RETURN"), cancellable = true, require = 0)
    private static void sgi$markSgiChunksForLookAhead(ChunkAccess chunk, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ() && TerrainConformUtil.chunkMayBeShaped(chunk)) {
            cir.setReturnValue(Boolean.TRUE);
        }
    }
}
