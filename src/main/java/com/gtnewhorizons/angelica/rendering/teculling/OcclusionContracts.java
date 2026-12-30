package com.gtnewhorizons.angelica.rendering.teculling;

import com.gtnewhorizons.angelica.config.AngelicaConfig;
import it.unimi.dsi.fastutil.objects.Object2FloatOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2FloatOpenHashMap;

/**
 * Which tile entity classes may be skipped when walls hide them, and how far each draws outside its own block.
 *
 * <p>Forge only promises that {@code getRenderBoundingBox()} is good enough to skip a tile entity that is off screen.
 * Skipping one behind a wall needs two more promises, which no Forge method makes and many mods break: everything the
 * renderer draws stays within a known distance of its block, and all of it is depth tested, so nothing is meant to show
 * through walls (Thaumcraft nodes and EnderIO travel anchors do). So a class is only skipped once its renderer's source
 * has been read and both hold. The rest are drawn as before; the tile entity budget log counts what they would save.
 */
public final class OcclusionContracts {

    /** Returned for a class with no contract. */
    static final float NONE = -1f;

    private static final Reference2FloatOpenHashMap<Class<?>> byClass = new Reference2FloatOpenHashMap<>();
    private static final Object2FloatOpenHashMap<String> byName = new Object2FloatOpenHashMap<>();
    private static String[] parsed;

    static {
        byClass.defaultReturnValue(Float.NaN);
        byName.defaultReturnValue(NONE);
    }

    private OcclusionContracts() {}

    /** Blocks the class may draw outside its own block, or {@link #NONE}. Subclasses need their own entry. */
    static float marginOf(Class<?> type) {
        if (parsed != AngelicaConfig.tileEntityOcclusionClasses) parse(AngelicaConfig.tileEntityOcclusionClasses);
        float margin = byClass.getFloat(type);
        if (margin != margin) {
            margin = byName.getFloat(type.getName());
            byClass.put(type, margin);
        }
        return margin;
    }

    private static void parse(String[] entries) {
        parsed = entries;
        byClass.clear();
        byName.clear();
        for (String entry : entries) {
            final int split = entry.indexOf('=');
            if (split <= 0) continue;
            try {
                final float margin = Float.parseFloat(entry.substring(split + 1).trim());
                if (margin >= 0) byName.put(entry.substring(0, split).trim(), margin);
            } catch (NumberFormatException ignored) {
                // A malformed entry leaves its class without a contract, so it is always drawn.
            }
        }
    }
}
