package com.vivideru.sgi.mixin;

import com.vivideru.sgi.worldgen.TerrainShaper;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(ChunkAccess.class)
public abstract class ChunkAccessMixin {
    @Shadow
    protected NoiseChunk noiseChunk;

    @ModifyVariable(method = "fillBiomesFromNoise", at = @At("HEAD"), argsOnly = true)
    private BiomeResolver sgi$biomesFollowCuts(BiomeResolver resolver) {
        if (this.noiseChunk != null && ((NoiseChunkAccessor) this.noiseChunk).sgi$getBeardifier() instanceof TerrainShaper.ShapedSurface shaped) {
            return shaped.followCuts(resolver);
        }
        return resolver;
    }
}
