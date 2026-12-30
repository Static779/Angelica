package com.gtnewhorizons.angelica.api;

import com.gtnewhorizons.angelica.config.AngelicaConfig;
import net.coderbot.iris.shadows.ShadowRefreshLog;

/**
 * Keeps the shadow pass's saved terrain copy in step with chunk rebuilds.
 *
 * <p>The shadow pass redraws solid shadow terrain only when something forces it (camera move, new shadow lists, sun
 * step, the 250 ms max age) and otherwise restores a saved copy. A rebuild that leaves a section's visibility data,
 * occluders and block entities unchanged forces nothing, so the copy could show the old blocks for up to 250 ms.
 * Every full section rebuild (and a section becoming empty or unloading) is reported here; the listener decides when
 * the copy is marked stale, and the next shadow pass then redraws terrain once.
 *
 * <p>The default listener marks it stale at once when the section is near enough to cast into the shadow map. Another
 * mod can replace it (for example to refresh near sections at once and far ones later) and call {@link #invalidate()}
 * when it wants the redraw; while it is installed Angelica never marks the copy stale by itself and skips its 250 ms
 * max-age redraw. All calls come from the render thread.
 */
public final class ShadowTerrainInvalidation {

    @FunctionalInterface
    public interface SectionListener {
        /** Section coordinates (block coordinate >> 4) of a section whose mesh was just rebuilt, emptied or unloaded. */
        void onSectionRebuilt(int sectionX, int sectionY, int sectionZ);
    }

    /** Built-in behaviour: mark the copy stale when the section is within reach of the shadow map. */
    public static final SectionListener DEFAULT = ShadowTerrainInvalidation::invalidateIfInRange;

    /** Range factor over the pack's shadow distance: a tilted sun lets sections outside the flat square cast into it. */
    private static final double RANGE_FACTOR = 1.75;
    /** Extra margin in blocks: one section. */
    private static final double RANGE_MARGIN = 16.0;

    private static volatile SectionListener listener = DEFAULT;
    private static volatile boolean stale;
    /** A section within reach of the shadow map changed since the last terrain redraw; feeds angelica_shadowContentGen. */
    private static volatile boolean contentChanged;

    private static int settingGeneration;

    /** Shadow centre and distance of the last shadow pass; NaN until a pass has run. */
    private static double centerX = Double.NaN, centerY, centerZ, shadowDistance;

    private ShadowTerrainInvalidation() {}

    /** Replace the listener; null restores {@link #DEFAULT}. */
    public static void setListener(SectionListener newListener) {
        listener = newListener == null ? DEFAULT : newListener;
        ShadowRefreshLog.note(listener == DEFAULT
            ? "Built-in listener restored"
            : "External listener installed: " + listener.getClass().getName());
    }

    public static SectionListener getListener() {
        return listener;
    }

    /**
     * True while a listener other than {@link #DEFAULT} is installed. The shadow pass then leaves terrain redraws for
     * chunk rebuilds and the 250 ms max age to that listener: only {@link #invalidate()} (plus Angelica's own camera,
     * sun and shadow-list triggers) redraws terrain.
     */
    public static boolean isExternallyGated() {
        return listener != DEFAULT;
    }

    /** Mark the saved shadow terrain copy stale; the next shadow pass redraws terrain. */
    public static void invalidate() {
        stale = true;
    }

    /**
     * A realtime shader pack setting changed without a reload. Its uniform can change what the shadow programs draw, so
     * every terrain copy saved before this is no longer valid, whoever gates the redraws.
     */
    public static void onShaderSettingChanged() {
        settingGeneration++;
    }

    /** Changes with every realtime shader pack setting; a terrain copy is only good for the value it was saved at. */
    public static int getSettingGeneration() {
        return settingGeneration;
    }

    /** Called by the render section manager after a section's build result is applied. */
    public static void onSectionRebuilt(int sectionX, int sectionY, int sectionZ) {
        // Before the toggle and the listener: whoever decides when terrain redraws, the redraw that follows draws this.
        if (isInRange(sectionX, sectionY, sectionZ)) contentChanged = true;
        final SectionListener current = listener;
        if (current == DEFAULT && !AngelicaConfig.shadowRefreshOnChunkUpdate) return;
        ShadowRefreshLog.sectionRebuilt();
        current.onSectionRebuilt(sectionX, sectionY, sectionZ);
    }

    /** Called by the shadow pass every frame it runs: true once after any {@link #invalidate()}. */
    public static boolean consumeStale() {
        final boolean wasStale = stale;
        stale = false;
        return wasStale;
    }

    /** Called by the shadow pass on each terrain redraw: true once if a section in reach changed since the last redraw. */
    public static boolean consumeContentChanged() {
        final boolean changed = contentChanged;
        contentChanged = false;
        return changed;
    }

    /** Called by the shadow pass with the point the shadow map is centred on and the pack's shadow distance. */
    public static void setShadowCenter(double x, double y, double z, double distance) {
        centerX = x;
        centerY = y;
        centerZ = z;
        shadowDistance = distance;
    }

    /** Whether the section can cast into the shadow map; true before the first shadow pass or without a usable distance. */
    private static boolean isInRange(int sectionX, int sectionY, int sectionZ) {
        if (Double.isNaN(centerX) || !(shadowDistance > 0.0)) return true;
        final double dx = (sectionX << 4) + 8.0 - centerX;
        final double dy = (sectionY << 4) + 8.0 - centerY;
        final double dz = (sectionZ << 4) + 8.0 - centerZ;
        final double reach = shadowDistance * RANGE_FACTOR + RANGE_MARGIN;
        return dx * dx + dy * dy + dz * dz <= reach * reach;
    }

    private static void invalidateIfInRange(int sectionX, int sectionY, int sectionZ) {
        if (isInRange(sectionX, sectionY, sectionZ)) {
            ShadowRefreshLog.inRange();
            invalidate(); // also with no shadow pass yet, or no usable distance: be safe
        } else {
            ShadowRefreshLog.outOfRange();
        }
    }
}
