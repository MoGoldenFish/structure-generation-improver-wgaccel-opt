package com.vivideru.sgi.mixin.compat;

import com.vivideru.sgi.mixin.NoiseChunkAccessor;
import com.vivideru.sgi.worldgen.TerrainShaper;
import net.minecraft.core.Registry;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.SurfaceRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * WGAccel compatibility bridge for {@code com.wgaccel.gen.GpuSurface}.
 *
 * <p>Critical fix #4 (Prevents GPU Surface global kill-switch on SGI-cut terrain):
 * SGI's {@code SurfaceRulesContextMixin} subtracts {@code shaped.surfaceDrop(x, z)} from
 * {@code SurfaceRules.Context.minSurfaceLevel} so grass/dirt/sand still covers deeply excavated cuts.
 * WGAccel's GPU surface computes {@code job.minBase[t]} purely from {@code noise.preliminarySurfaceLevel()}
 * without SGI's {@code surfaceDrop}. When a 1-in-64 parity check hits an SGI-cut chunk, GPU Surface sees
 * mismatched surface blocks and sets {@code GpuSurface.failed = true} — permanently shutting off GPU
 * surface generation for the ENTIRE world!
 *
 * <p>Skipping {@code GpuSurface.begin()} ONLY for chunks whose {@code noiseChunk} has an active SGI
 * {@link TerrainShaper.ShapedSurface} keeps 99%+ of chunks on GPU Surface with zero parity failures,
 * while guaranteeing SGI-cut chunks get exact SGI surface-drop rules on CPU.
 */
@Pseudo
@Mixin(targets = "com.wgaccel.gen.GpuSurface", remap = false)
public abstract class WgaGpuSurfaceMixin {
    @Inject(method = "begin", at = @At("HEAD"), cancellable = true, require = 0)
    private static void sgi$skipGpuSurfaceOnShapedChunk(
            RandomState random,
            BiomeManager biomeManager,
            Registry<Biome> biomes,
            boolean legacy,
            ChunkAccess chunk,
            NoiseChunk noise,
            SurfaceRules.RuleSource rules,
            Object system,
            CallbackInfo ci) {
        if (noise != null && ((NoiseChunkAccessor) noise).sgi$getBeardifier() instanceof TerrainShaper.ShapedSurface) {
            // Leave Current.active = false (reset on previous end() or initial state) so rulesMade() / end() are no-ops
            // and the chunk runs vanilla SurfaceSystem with SGI's SurfaceRulesContextMixin intact.
            ci.cancel();
        }
    }
}
