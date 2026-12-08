package com.gtnewhorizons.angelica.api.upscale;

import com.gtnewhorizons.angelica.rendering.upscale.ResolutionScaling;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Entry point for addons: register an upscaler and ask about the current frame's resolution. */
public final class WorldUpscaling {

    private static final List<WorldUpscaler> UPSCALERS = new CopyOnWriteArrayList<>();

    private WorldUpscaling() {}

    public static void register(WorldUpscaler upscaler) {
        if (upscaler == null || UPSCALERS.contains(upscaler)) return;
        UPSCALERS.add(upscaler);
        UPSCALERS.sort(Comparator.comparingInt(WorldUpscaler::getPriority).reversed());
    }

    public static void unregister(WorldUpscaler upscaler) {
        UPSCALERS.remove(upscaler);
    }

    /** The highest-priority registered upscaler that is active this frame, or null. */
    public static WorldUpscaler findActive() {
        for (WorldUpscaler upscaler : UPSCALERS) {
            if (upscaler.isActive()) return upscaler;
        }
        return null;
    }

    /** True while the world is being rendered at the lower resolution. */
    public static boolean isRenderingScaled() {
        return ResolutionScaling.isRenderingScaled();
    }

    /** Width the world is rendered at this frame (equals the display width when not scaling). */
    public static int getRenderWidth() {
        return ResolutionScaling.getRenderWidth();
    }

    public static int getRenderHeight() {
        return ResolutionScaling.getRenderHeight();
    }

    /** The real window width, even while {@code Minecraft.displayWidth} reports the lower render size. */
    public static int getDisplayWidth() {
        return ResolutionScaling.getDisplayWidth();
    }

    public static int getDisplayHeight() {
        return ResolutionScaling.getDisplayHeight();
    }
}
