package com.gtnewhorizons.angelica.rendering.tebake;

import com.gtnewhorizons.angelica.config.AngelicaConfig;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The baking part of the tile entity budget log: what is in the mesh, what it saves and what it costs. */
public final class BakeReport {
    private static final int REFRESHES = 0, UNCHANGED = 1, SAVED = 2, REUSED = 3, MODELLED = 4, QUADS = 5, LEFT_OFF = 6, MACHINES = 7,
        SECTIONS = 8, WORKER_NANOS = 9, CAPTURE_NANOS = 10, PIPE_QUADS = 11;

    private static long[] last;
    private static int reasonsWrittenFor = -1;

    private BakeReport() {}

    private static long[] counters() {
        return new long[] {TeBaking.refreshes, TeBaking.refreshesUnchanged, TeBaking.amountRebuildsSaved, TeBaking.pipeBodiesReused,
            TeBaking.pipeBodiesModelled, TeBaking.quadsMeshed.get(), TeBaking.leftOffLists.get(), TeBaking.emptyMachines.get(),
            TeBaking.sectionsMeshed.get(), TeBaking.meshNanos.get(), TeBaking.captureNanos, TeBaking.pipeQuads};
    }

    /** Called when a measuring window starts. */
    public static void begin() {
        last = counters();
    }

    /** Adds the lines for the window that just ended. */
    public static void write(List<String> lines, double seconds) {
        final long[] now = counters();
        if (last == null) last = now;
        final double[] d = new double[now.length];
        for (int i = 0; i < now.length; i++) d[i] = (now[i] - last[i]) / seconds;

        lines.add(String.format("baking: drawer and barrel icons %s, amounts %s, pipe bodies %s, empty machine renderers %s",
            onOff(TeBaking.bakesStorage()), TeBaking.hidesAmounts() ? "hidden" : "shown", onOff(TeBaking.bakesPipes()),
            AngelicaConfig.skipEmptyMachineRenderers ? "skipped" : "called"));
        lines.add(String.format("  chunk mesh, per second: %.1f sections built, %.2f ms on workers, %.2f ms on the client thread for mods' block renderers",
            d[SECTIONS], d[WORKER_NANOS] / 1e6, d[CAPTURE_NANOS] / 1e6));
        lines.add(String.format("  put in those meshes, per second: %.0f icon quads, %.0f pipe bodies (%.0f of them modelled new, %.0f faces each); left off the render lists: %.0f drawers, %.0f machines",
            d[QUADS], d[REUSED] + d[MODELLED], d[MODELLED], d[PIPE_QUADS] / Math.max(1e-9, d[REUSED] + d[MODELLED]), d[LEFT_OFF], d[MACHINES]));
        lines.add(String.format("  drawers and barrels looked at again, per second: %.1f, of which %.1f looked the same; rebuilds saved because only an amount changed: %.1f",
            d[REFRESHES], d[UNCHANGED], d[SAVED]));
        if (TeBaking.bakesStorage()) {
            final int[] audit = TeBaking.audit();
            lines.add(String.format("  loaded now: %d with baked icons, %d that need no renderer, %d not meshed yet, %d STALE (must be 0); %d different items, %d pipe looks",
                audit[0], audit[1], audit[3], audit[2], TeBaking.knownItems(), PipeBodies.size()));
            reasons(lines);
        }
        last = counters();
    }

    /** Which items keep their renderer and why, written again only when there are more of them. */
    private static void reasons(List<String> lines) {
        final Map<String, String> refused = TeBaking.refusedItems();
        if (refused.size() == reasonsWrittenFor) return;
        reasonsWrittenFor = refused.size();
        final Map<String, StringBuilder> byReason = new TreeMap<>();
        for (Map.Entry<String, String> e : refused.entrySet()) {
            final StringBuilder items = byReason.computeIfAbsent(e.getValue(), k -> new StringBuilder());
            if (items.length() < 400) items.append(items.length() == 0 ? "" : ", ").append(e.getKey());
            else if (!items.toString().endsWith("...")) items.append(", ...");
        }
        lines.add("  items that keep their renderer:" + (byReason.isEmpty() ? " none" : ""));
        for (Map.Entry<String, StringBuilder> e : byReason.entrySet()) lines.add("    " + e.getKey() + ": " + e.getValue());
    }

    private static String onOff(boolean on) {
        return on ? "ON" : "off";
    }
}
