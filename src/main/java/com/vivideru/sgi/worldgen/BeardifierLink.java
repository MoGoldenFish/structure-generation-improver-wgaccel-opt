package com.vivideru.sgi.worldgen;

import java.lang.reflect.Method;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.NoiseChunk;

public final class BeardifierLink {
    private static final Method GET;
    private static final Method SET;

    private BeardifierLink() {
    }

    public static void attach(Beardifier beardifier, NoiseChunk noiseChunk) {
        if (SET == null) {
            return;
        }
        try {
            if (GET.invoke(beardifier) == null) {
                SET.invoke(beardifier, noiseChunk);
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
    }

    static {
        Method set;
        Method get;
        try {
            get = Beardifier.class.getMethod("yungsapi_getNoiseChunk");
            set = Beardifier.class.getMethod("yungsapi_setNoiseChunk", NoiseChunk.class);
        } catch (NoSuchMethodException | RuntimeException e) {
            get = null;
            set = null;
        }
        GET = get;
        SET = set;
    }
}
