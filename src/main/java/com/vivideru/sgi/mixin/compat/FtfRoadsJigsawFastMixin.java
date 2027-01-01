package com.vivideru.sgi.mixin.compat;

import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Safeguard for {@code ftfroads} ({@code rwheight.JigsawFast}):
 * prevents {@code UnsupportedOperationException: No bounds for empty shape} when
 * {@code free} or {@code piece} {@link VoxelShape} is empty during village jigsaw placement.
 *
 * <p>Without this guard, C2ME marks the chunk {@code MARK_BROKEN}, which later causes
 * {@code Server thread} to deadlock permanently inside {@code ServerChunkCache.getChunk()}.
 */
@Pseudo
@Mixin(targets = "rwheight.JigsawFast", remap = false)
public abstract class FtfRoadsJigsawFastMixin {
    @Inject(method = "blocked", at = @At("HEAD"), cancellable = true, require = 0)
    private static void sgi$guardEmptyShapesInBlocked(
            VoxelShape freeShape,
            VoxelShape pieceShape,
            StructurePoolElement element,
            CallbackInfoReturnable<Boolean> cir) {
        if (pieceShape == null || pieceShape.isEmpty()) {
            cir.setReturnValue(Boolean.FALSE);
            return;
        }
        if (freeShape == null || freeShape.isEmpty()) {
            cir.setReturnValue(Boolean.TRUE);
        }
    }

    @Inject(method = "take", at = @At("HEAD"), cancellable = true, require = 0)
    private static void sgi$guardEmptyShapesInTake(
            VoxelShape freeShape,
            VoxelShape pieceShape,
            CallbackInfo ci) {
        if (freeShape == null || freeShape.isEmpty() || pieceShape == null || pieceShape.isEmpty()) {
            ci.cancel();
        }
    }
}
