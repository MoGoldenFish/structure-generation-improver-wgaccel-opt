package com.vivideru.sgi.mixin;

import com.vivideru.sgi.worldgen.BeardifierLink;
import com.vivideru.sgi.worldgen.CarverGuard;
import com.vivideru.sgi.worldgen.TerrainConformUtil;
import com.vivideru.sgi.worldgen.TerrainShaper;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(NoiseBasedChunkGenerator.class)
public abstract class NoiseBasedChunkGeneratorMixin {
    @Inject(method = "createNoiseChunk", at = @At("HEAD"), cancellable = true)
    private void sgi$createNoiseChunk(ChunkAccess chunk, StructureManager structureManager, Blender blender, RandomState randomState, CallbackInfoReturnable<NoiseChunk> cir) {
        if (chunk == null || structureManager == null || chunk.getAllReferences().isEmpty()) {
            return;
        }
        NoiseBasedChunkGenerator generator = (NoiseBasedChunkGenerator) (Object) this;
        NoiseGeneratorSettings generatorSettings = generator.generatorSettings().value();
        TerrainShaper shaper = TerrainConformUtil.shaperFor(chunk, structureManager, generator, generatorSettings, randomState);
        if (shaper == null) {
            return;
        }
        Beardifier vanilla = Beardifier.forStructuresInChunk(structureManager, chunk.getPos());
        NoiseBasedChunkGeneratorAccessor accessor = (NoiseBasedChunkGeneratorAccessor) generator;
        NoiseChunk noiseChunk = NoiseChunk.forChunk(chunk, randomState, shaper.wrapping(vanilla), generatorSettings, accessor.sgi$getGlobalFluidPicker().get(), blender);
        BeardifierLink.attach(vanilla, noiseChunk);
        cir.setReturnValue(noiseChunk);
    }

    @ModifyVariable(method = "doCreateBiomes", at = @At("STORE"), ordinal = 0)
    private BiomeResolver sgi$biomesFollowCuts(BiomeResolver resolver, Blender blender, RandomState randomState, StructureManager structureManager, ChunkAccess chunk) {
        // CRITICAL OPTIMIZATION: Never eagerly allocate/initialize NoiseChunk on the >95% of chunks
        // that have zero structure references! This keeps WGAccel's GPU biome path & FreeTerraForged fast path unblocked.
        if (chunk.getAllReferences().isEmpty()) {
            return resolver;
        }
        NoiseBasedChunkGeneratorInvoker self = (NoiseBasedChunkGeneratorInvoker) this;
        NoiseChunk noiseChunk = chunk.getOrCreateNoiseChunk(c -> self.sgi$createNoiseChunk(c, structureManager, blender, randomState));
        DensityFunctions.BeardifierOrMarker beardifierOrMarker = ((NoiseChunkAccessor) noiseChunk).sgi$getBeardifier();
        if (beardifierOrMarker instanceof TerrainShaper.ShapedSurface shaped) {
            return shaped.followCuts(resolver);
        }
        return resolver;
    }

    @Inject(method = "applyCarvers", at = @At("HEAD"))
    private void sgi$guardRaisedGround(WorldGenRegion level, long seed, RandomState randomState, BiomeManager biomeManager, StructureManager structureManager, ChunkAccess chunk, GenerationStep.Carving step, CallbackInfo ci) {
        if (!(chunk instanceof ProtoChunk proto) || chunk.getAllReferences().isEmpty()) {
            return;
        }
        NoiseBasedChunkGeneratorInvoker self = (NoiseBasedChunkGeneratorInvoker) this;
        NoiseChunk noiseChunk = chunk.getOrCreateNoiseChunk(c -> self.sgi$createNoiseChunk(c, structureManager, Blender.of(level), randomState));
        CarverGuard.install(proto.getOrCreateCarvingMask(step), ((NoiseChunkAccessor) noiseChunk).sgi$getBeardifier());
    }

    @Inject(method = "applyCarvers", at = @At("RETURN"))
    private void sgi$stripExpandedReferences(WorldGenRegion level, long seed, RandomState randomState, BiomeManager biomeManager, StructureManager structureManager, ChunkAccess chunk, GenerationStep.Carving step, CallbackInfo ci) {
        if (!chunk.getAllReferences().isEmpty()) {
            TerrainConformUtil.stripExpandedReferences(level, chunk);
        }
    }
}
