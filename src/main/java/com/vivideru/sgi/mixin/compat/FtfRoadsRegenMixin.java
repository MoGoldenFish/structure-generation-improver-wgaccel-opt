package com.vivideru.sgi.mixin.compat;

import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Safeguard for {@code ftfroads} ({@code rwheight.Regen}):
 * in C2ME environments, {@code ServerLevel.hasChunk(cx, cz)} can return {@code true} for chunks
 * that are only partially upgraded (or marked broken) and not yet {@code ChunkStatus.FULL}.
 *
 * <p>Calling {@code getChunk(cx, cz)} / {@code RoadBanks.strip -> getBlockState()} on {@code Server thread}
 * for a non-FULL chunk blocks in {@code ServerChunkCache.managedBlock()} and deadlocks the server.
 * Redirecting {@code hasChunk} inside {@code Regen.inPlace} to {@code getChunkNow != null} guarantees
 * all 3x3 neighbor chunks are already {@code FULL} in memory before in-place road paving begins.
 */
@Pseudo
@Mixin(targets = "rwheight.Regen", remap = false)
public abstract class FtfRoadsRegenMixin {
    @Redirect(
            method = "inPlace",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;hasChunk(II)Z"),
            require = 0
    )
    private static boolean sgi$requireFullChunkInPlace(ServerLevel level, int chunkX, int chunkZ) {
        return level.getChunkSource().getChunkNow(chunkX, chunkZ) != null;
    }
}
