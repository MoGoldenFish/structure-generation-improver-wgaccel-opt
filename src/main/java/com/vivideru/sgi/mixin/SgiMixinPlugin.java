package com.vivideru.sgi.mixin;

import java.util.List;
import java.util.Set;
import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Mixin config plugin that conditionally enables WGAccel compatibility mixins
 * only when {@code wgaccel} is actually loaded in the mod list.
 */
public final class SgiMixinPlugin implements IMixinConfigPlugin {
    private boolean wgaccelLoaded;
    private boolean ftfroadsLoaded;

    @Override
    public void onLoad(String mixinPackage) {
        try {
            LoadingModList mods = LoadingModList.get();
            this.wgaccelLoaded = mods != null && mods.getModFileById("wgaccel") != null;
            this.ftfroadsLoaded = mods != null && mods.getModFileById("ftfroads") != null;
        } catch (Throwable t) {
            this.wgaccelLoaded = false;
            this.ftfroadsLoaded = false;
        }
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.contains(".mixin.compat.Wga")) {
            return this.wgaccelLoaded;
        }
        if (mixinClassName.contains(".mixin.compat.FtfRoads")) {
            return this.ftfroadsLoaded;
        }
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
