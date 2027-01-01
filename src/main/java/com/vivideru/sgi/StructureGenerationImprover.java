package com.vivideru.sgi;

import com.mojang.logging.LogUtils;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

@Mod("structure_generation_improver")
public final class StructureGenerationImprover {
    public static final String MOD_ID = "structure_generation_improver";
    public static final Logger LOGGER = LogUtils.getLogger();

    public StructureGenerationImprover() {
        LOGGER.info("Structure Generation Improver loaded (WGAccel zero-stall optimized build)");
    }
}
