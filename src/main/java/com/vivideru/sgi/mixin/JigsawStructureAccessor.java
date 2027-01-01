package com.vivideru.sgi.mixin;

import java.util.Optional;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.heightproviders.HeightProvider;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(JigsawStructure.class)
public interface JigsawStructureAccessor {
    @Accessor("projectStartToHeightmap")
    Optional<Heightmap.Types> sgi$getProjectStartToHeightmap();

    @Accessor("startHeight")
    HeightProvider sgi$getStartHeight();
}
