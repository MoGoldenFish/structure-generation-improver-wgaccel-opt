package com.vivideru.sgi.mixin;

import com.vivideru.sgi.worldgen.TerrainShaper;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "net.minecraft.world.level.levelgen.SurfaceRules$Context")
public abstract class SurfaceRulesContextMixin {
    @Shadow
    @Final
    private NoiseChunk noiseChunk;
    @Shadow
    int blockX;
    @Shadow
    int blockZ;
    @Shadow
    private int minSurfaceLevel;

    @Inject(method = "getMinSurfaceLevel", at = @At(value = "FIELD", target = "Lnet/minecraft/world/level/levelgen/SurfaceRules$Context;minSurfaceLevel:I", opcode = Opcodes.PUTFIELD, shift = At.Shift.AFTER), require = 0)
    private void sgi$followShapedSurface(CallbackInfoReturnable<Integer> cir) {
        if (this.noiseChunk != null && ((NoiseChunkAccessor) this.noiseChunk).sgi$getBeardifier() instanceof TerrainShaper.ShapedSurface shaped) {
            this.minSurfaceLevel -= shaped.surfaceDrop(this.blockX, this.blockZ);
        }
    }
}
