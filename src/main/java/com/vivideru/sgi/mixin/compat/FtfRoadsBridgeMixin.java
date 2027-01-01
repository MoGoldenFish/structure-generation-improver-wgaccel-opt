package com.vivideru.sgi.mixin.compat;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Safeguard for {@code ftfroads} ({@code rwheight.Bridge}):
 * ensures {@code Bridge.reshape} never reads blocks from non-FULL chunks on {@code ServerLevel}
 * or out-of-region chunks in {@code WorldGenRegion}.
 */
@Pseudo
@Mixin(targets = "rwheight.Bridge", remap = false)
public abstract class FtfRoadsBridgeMixin {
    @Redirect(
            method = "reshape",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/WorldGenLevel;hasChunk(II)Z"),
            require = 0
    )
    private static boolean sgi$requireReadyChunkInReshape(WorldGenLevel level, int chunkX, int chunkZ) {
        if (level instanceof ServerLevel sl) {
            return sl.getChunkSource().getChunkNow(chunkX, chunkZ) != null;
        }
        if (level instanceof WorldGenRegion region) {
            ChunkPos center = region.getCenter();
            return Math.abs(chunkX - center.x) <= 1 && Math.abs(chunkZ - center.z) <= 1 && level.hasChunk(chunkX, chunkZ);
        }
        return level.hasChunk(chunkX, chunkZ);
    }
}
