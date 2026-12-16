package dev.autosuite.addon.util;

import dev.autosuite.addon.AutoSuiteAddon;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.level.Level;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Reflection bridge to Litematica so the addon needs no compile-time dependency on it.
 * We only need the loaded schematic "world", which is a regular Level: getBlockState(pos) tells us
 * what the schematic wants at that position.
 */
public final class SchematicBridge {
    private static final String HANDLER = "fi.dy.masa.litematica.world.SchematicWorldHandler";

    private static boolean resolved;
    private static Method method;
    private static Object instance;

    private SchematicBridge() {}

    public static boolean isLitematicaLoaded() {
        return FabricLoader.getInstance().isModLoaded("litematica");
    }

    /** @return the Litematica schematic world, or null if Litematica is missing / nothing is loaded / API changed. */
    public static Level getSchematicWorld() {
        if (!isLitematicaLoaded()) return null;

        try {
            if (!resolved) resolve();
            if (method == null) return null;

            Object result = method.invoke(instance);
            return result instanceof Level level ? level : null;
        } catch (Throwable t) {
            AutoSuiteAddon.LOG.error("Litematica bridge failed, disabling it for this session", t);
            method = null;
            return null;
        }
    }

    private static void resolve() {
        resolved = true;

        try {
            Class<?> handler = Class.forName(HANDLER);

            for (String name : new String[]{"getSchematicWorld", "getWorld"}) {
                Method m;
                try {
                    m = handler.getMethod(name);
                } catch (NoSuchMethodException e) {
                    continue;
                }

                if (!Level.class.isAssignableFrom(m.getReturnType())) continue;

                if (Modifier.isStatic(m.getModifiers())) {
                    method = m;
                    instance = null;
                    return;
                }

                Object singleton = findSingleton(handler);
                if (singleton != null) {
                    method = m;
                    instance = singleton;
                    return;
                }
            }

            AutoSuiteAddon.LOG.warn("Litematica is loaded but SchematicWorldHandler has no known accessor; update SchematicBridge.");
        } catch (Throwable t) {
            AutoSuiteAddon.LOG.warn("Could not resolve Litematica's SchematicWorldHandler", t);
        }
    }

    private static Object findSingleton(Class<?> c) {
        try {
            Method getInstance = c.getMethod("getInstance");
            if (Modifier.isStatic(getInstance.getModifiers())) return getInstance.invoke(null);
        } catch (Throwable ignored) {}

        try {
            return c.getField("INSTANCE").get(null);
        } catch (Throwable ignored) {}

        return null;
    }
}
