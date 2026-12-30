package com.gtnewhorizons.angelica.api.upscale;

/**
 * An upscaler that an addon (for example a DLSS or FSR 2+ bridge) can register to replace Angelica's
 * built-in upscale filter.
 * <p>
 * Each frame, before the world renders, Angelica asks the registered upscalers in priority order and
 * uses the first one whose {@link #isActive()} returns true. That upscaler may pick the render scale for
 * the frame. Angelica then renders the world into a smaller framebuffer and, once the world, the hand and
 * any shader pack passes are done, calls {@link #upscale(UpscaleFrame)} so the upscaler can write the
 * full-size image. The HUD and GUI draw afterwards at full resolution.
 * <p>
 * While the world renders at the lower resolution, {@code Minecraft.displayWidth/displayHeight} report
 * the lower size. Use {@link WorldUpscaling#getDisplayWidth()} and {@link WorldUpscaling#getDisplayHeight()}
 * for the real window size.
 */
public interface WorldUpscaler {

    /** Short name for logs. */
    String getName();

    /** Whether this upscaler wants to run this frame. Called once per frame on the render thread. */
    boolean isActive();

    /**
     * The fraction of the window size to render the world at for this frame, in (0, 1]. Return 0 or less to
     * use the player's Render Scale setting. Values are clamped to Angelica's supported range. A value of 1
     * still routes the frame through {@link #upscale(UpscaleFrame)}, for anti-aliasing at native size.
     */
    default float getRenderScale(int displayWidth, int displayHeight) {
        return 0.0F;
    }

    /** Higher runs first when several upscalers are active. */
    default int getPriority() {
        return 0;
    }

    /**
     * Writes the full-size image into {@link UpscaleFrame#outputFramebuffer}, which is bound with its
     * viewport set when this is called. GL state other than the framebuffer binding may be changed freely;
     * Angelica restores it afterwards.
     *
     * @return true if the output was written; false makes Angelica use its built-in filter for this frame.
     */
    boolean upscale(UpscaleFrame frame);
}
