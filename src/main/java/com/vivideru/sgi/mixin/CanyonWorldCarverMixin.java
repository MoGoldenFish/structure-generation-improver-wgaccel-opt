package com.vivideru.sgi.mixin;

import com.vivideru.sgi.worldgen.CarverGuard;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.carver.CanyonCarverConfiguration;
import net.minecraft.world.level.levelgen.carver.CanyonWorldCarver;
import net.minecraft.world.level.levelgen.carver.CarvingContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(CanyonWorldCarver.class)
public abstract class CanyonWorldCarverMixin {
    private static final String CARVE = "carve(Lnet/minecraft/world/level/levelgen/carver/CarvingContext;Lnet/minecraft/world/level/levelgen/carver/CanyonCarverConfiguration;Lnet/minecraft/world/level/chunk/ChunkAccess;Ljava/util/function/Function;Lnet/minecraft/util/RandomSource;Lnet/minecraft/world/level/levelgen/Aquifer;Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/world/level/chunk/CarvingMask;)Z";

    @Inject(method = CARVE, at = @At("HEAD"))
    private void sgi$canyonStarts(CarvingContext context, CanyonCarverConfiguration config, ChunkAccess chunk, Function<BlockPos, Holder<Biome>> biomes, RandomSource random, Aquifer aquifer, ChunkPos start, CarvingMask mask, CallbackInfoReturnable<Boolean> cir) {
        CarverGuard.canyonStarts(mask);
    }

    @Inject(method = CARVE, at = @At("RETURN"))
    private void sgi$canyonEnds(CarvingContext context, CanyonCarverConfiguration config, ChunkAccess chunk, Function<BlockPos, Holder<Biome>> biomes, RandomSource random, Aquifer aquifer, ChunkPos start, CarvingMask mask, CallbackInfoReturnable<Boolean> cir) {
        if (!CarverGuard.guarded(mask)) {
            return;
        }
        WorldCarverInvoker carver = (WorldCarverInvoker) this;
        CarverGuard.canyonEnds(mask, chunk, (pos, below, reachedSurface) -> carver.sgi$carveBlock(context, config, chunk, biomes, mask, pos, below, aquifer, reachedSurface));
    }
}
