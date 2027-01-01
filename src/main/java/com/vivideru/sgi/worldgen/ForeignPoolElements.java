package com.vivideru.sgi.worldgen;

import com.mojang.datafixers.util.Either;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

final class ForeignPoolElements {
    private static final Map<Class<?>, Access> ACCESS = new ConcurrentHashMap<>();

    private ForeignPoolElements() {
    }

    static StructureTemplate template(StructurePoolElement element, StructureTemplateManager templates) {
        if (element instanceof SinglePoolElement) {
            return null;
        }
        Access access = ACCESS.computeIfAbsent(element.getClass(), ForeignPoolElements::find);
        try {
            if (access.getTemplate() != null) {
                Object template = access.getTemplate().invoke(element, templates);
                return template instanceof StructureTemplate t ? t : null;
            }
            if (access.location() != null && access.location().get(element) instanceof Either<?, ?> either) {
                Object left = either.left().orElse(null);
                if (left instanceof ResourceLocation id) {
                    return templates.getOrCreate(id);
                }
                Object right = either.right().orElse(null);
                return right instanceof StructureTemplate t ? t : null;
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
        return null;
    }

    static ResourceLocation location(StructurePoolElement element) {
        if (element instanceof SinglePoolElement) {
            return null;
        }
        Access access = ACCESS.computeIfAbsent(element.getClass(), ForeignPoolElements::find);
        try {
            if (access.location() != null && access.location().get(element) instanceof Either<?, ?> either) {
                Object left = either.left().orElse(null);
                if (left instanceof ResourceLocation id) {
                    return id;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
        return null;
    }

    private static Access find(Class<?> type) {
        Method method = null;
        try {
            Method m = type.getMethod("getTemplate", StructureTemplateManager.class);
            if (StructureTemplate.class.isAssignableFrom(m.getReturnType()) && !Modifier.isStatic(m.getModifiers())) {
                method = m;
            }
        } catch (NoSuchMethodException | RuntimeException e) {
            method = null;
        }
        Field field = null;
        outer:
        for (Class<?> k = type; k != null && k != StructurePoolElement.class && field == null; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType() != Either.class) continue;
                try {
                    f.setAccessible(true);
                    field = f;
                    break outer;
                } catch (RuntimeException ignored) {
                }
            }
        }
        return method == null && field == null ? Access.NONE : new Access(method, field);
    }

    private record Access(Method getTemplate, Field location) {
        static final Access NONE = new Access(null, null);
    }
}
