package com.vivideru.sgi.mixin;

import com.vivideru.sgi.worldgen.TerrainConformUtil;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChunkGenerator.class)
public abstract class ChunkGeneratorMixin {
    @Inject(method = "createReferences", at = @At("RETURN"))
    private void sgi$expandReferences(WorldGenLevel level, StructureManager structureManager, ChunkAccess chunk, CallbackInfo ci) {
        TerrainConformUtil.expandReferences(level, structureManager, chunk);
    }
}
