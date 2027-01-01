package com.vivideru.sgi.mixin.compat;

import com.vivideru.sgi.worldgen.TerrainShaper;
import net.minecraft.world.level.levelgen.DensityFunctions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * WGAccel compatibility bridge for {@code com.wgaccel.gen.ModTerrain}.
 *
 * <p>Critical fix #1 (Prevents GPU NoiseFill global kill-switch):
 * WGAccel's {@code GpuNoiseFill.prepare()} only knows about vanilla {@code Beardifier}, No Man's Land altars,
 * and RoadWeaver roads. When SGI wraps {@code Beardifier} in {@code TerrainShaper.Function}, WGAccel saw
 * {@code ModTerrain.shapes(beardifier) == false} and {@code DensityTap.hasStructures(beardifier) == false},
 * ran the chunk on the GPU WITHOUT SGI's shaping, and when the 1-in-64 live parity check compared GPU vs CPU,
 * the mismatch tripped {@code GpuNoiseFill.failed = true} — permanently shutting off GPU noise fill for the
 * ENTIRE world!
 *
 * <p>By returning {@code true} from {@code ModTerrain.shapes()} for SGI-shaped chunks only, WGAccel cleanly
 * routes ONLY those rare SGI-shaped chunks to CPU while keeping 100% of the rest of the world on the GPU
 * with zero parity failures!
 *
 * <p>Critical fix #2 (Prevents FillToGround global kill-switch):
 * By reporting {@code shaped.maxShapedY()} from {@code ModTerrain.top()}, WGAccel's {@code FillToGround.trim()}
 * automatically includes SGI's raised foundation height in the chunk cell ceiling, preventing terrain cutoff
 * and preventing {@code FillToGround} from disabling itself globally.
 */
@Pseudo
@Mixin(targets = "com.wgaccel.gen.ModTerrain", remap = false)
public abstract class WgaModTerrainMixin {
    @Inject(method = "shapes", at = @At("HEAD"), cancellable = true, require = 0)
    private static void sgi$reportShapedTerrain(DensityFunctions.BeardifierOrMarker beardifier, CallbackInfoReturnable<Boolean> cir) {
        if (beardifier instanceof TerrainShaper.ShapedSurface) {
            cir.setReturnValue(Boolean.TRUE);
        }
    }

    @Inject(method = "top", at = @At("HEAD"), cancellable = true, require = 0)
    private static void sgi$reportShapedTop(DensityFunctions.BeardifierOrMarker beardifier, CallbackInfoReturnable<Integer> cir) {
        if (beardifier instanceof TerrainShaper.ShapedSurface shaped) {
            int maxY = shaped.maxShapedY();
            if (maxY != Integer.MIN_VALUE) {
                cir.setReturnValue(maxY);
            }
        }
    }
}
