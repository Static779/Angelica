package net.coderbot.iris.shadows;

import com.gtnewhorizons.angelica.config.AngelicaConfig;
import net.minecraft.launchwrapper.Launch;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * Own log file for why shadow terrain is redrawn: logs/angelica-shadow-relay.log.
 *
 * <p>Counts each shadow pass's redraw triggers on the render thread and writes one summary line per second, plus a
 * state line whenever the pack or a toggle changes what is allowed. The file starts fresh each launch and stops at
 * 4 MB. Nothing here touches the game's main log.
 */
public final class ShadowRelayLog {

    /** Why every pass must redraw, checked in this order. NONE means the cached snapshot may be reused. */
    public enum Always {
        NONE("none"),
        PACK_DISABLES_TERRAIN("packDisablesTerrain"),
        VOXEL_COMPUTE_NO_PACK_OPT_IN("voxelCompute:packNotOptedIn"),
        VOXEL_COMPUTE_REUSE_OFF("voxelCompute:reuseToggleOff"),
        VOXEL_COMPUTE_TOGGLE_OFF("voxelCompute:voxelToggleOff"),
        IMAGES_NO_PACK_OPT_IN("shadowImages:packNotOptedIn"),
        IMAGES_REUSE_OFF("shadowImages:reuseToggleOff");

        final String label;

        Always(String label) {
            this.label = label;
        }
    }

    public static final int S_TERRAIN = 1, S_IMAGES = 2, S_PACK_OPT_IN = 4, S_VOXEL_COMPUTE = 8, S_SDL_GPU = 16,
        S_REUSE_TOGGLE = 32, S_VOXEL_TOGGLE = 64, S_EXTERNAL_GATE = 128;

    private static final long SUMMARY_NANOS = 1_000_000_000L;
    private static final long MAX_BYTES = 4L * 1024 * 1024;

    private static final int[] alwaysCounts = new int[Always.values().length];
    private static int passes, redraws, chunk, snapshot, lists, graph, age;
    private static long windowStart = System.nanoTime();
    private static int lastState = -1;
    private static long written;
    private static boolean capped, failed;
    private static BufferedWriter out;

    private ShadowRelayLog() {}

    /** Called once per shadow pass, only while logging is on. Each flag says whether that trigger fired. */
    public static void pass(int state, Always always, boolean chunkRebuilt, boolean snapshotInvalid, boolean newLists,
                            boolean graphDirty, boolean ageExpired, boolean redrawn) {
        if (state != lastState) {
            write("State: terrain=" + yn(state, S_TERRAIN) + " shadowImages=" + yn(state, S_IMAGES)
                + " packOptIn=" + yn(state, S_PACK_OPT_IN) + " voxelCompute=" + yn(state, S_VOXEL_COMPUTE)
                + " sdlGpu=" + yn(state, S_SDL_GPU) + " reuseToggle=" + yn(state, S_REUSE_TOGGLE)
                + " voxelComputeToggle=" + yn(state, S_VOXEL_TOGGLE) + " externalGate=" + yn(state, S_EXTERNAL_GATE)
                + " -> always=" + always.label);
            lastState = state;
        }

        passes++;
        if (redrawn) redraws++;
        alwaysCounts[always.ordinal()]++;
        if (chunkRebuilt) chunk++;
        if (snapshotInvalid) snapshot++;
        if (newLists) lists++;
        if (graphDirty) graph++;
        if (ageExpired) age++;

        final long now = System.nanoTime();
        if (now - windowStart < SUMMARY_NANOS) return;

        final StringBuilder line = new StringBuilder(160);
        line.append(String.format("%.1fs: passes=%d redraws=%d | always:", (now - windowStart) / 1e9, passes, redraws));
        boolean anyAlways = false;
        for (Always a : Always.values()) {
            if (a == Always.NONE || alwaysCounts[a.ordinal()] == 0) continue;
            line.append(' ').append(a.label).append('=').append(alwaysCounts[a.ordinal()]);
            anyAlways = true;
        }
        if (!anyAlways) line.append(" none");
        line.append(" | chunkRebuilt=").append(chunk)
            .append(" snapshotInvalid=").append(snapshot)
            .append(" newShadowLists=").append(lists)
            .append(" shadowGraphDirty=").append(graph)
            .append(" age250ms=").append(age);
        write(line.toString());

        java.util.Arrays.fill(alwaysCounts, 0);
        passes = redraws = chunk = snapshot = lists = graph = age = 0;
        windowStart = now;
    }

    private static String yn(int state, int bit) {
        return (state & bit) != 0 ? "yes" : "no";
    }

    private static void write(String line) {
        if (capped || failed || !AngelicaConfig.shadowRelayLogging) return;
        try {
            if (out == null) out = open();
            final String stamped = new SimpleDateFormat("HH:mm:ss.SSS").format(new Date()) + " " + line + "\n";
            written += stamped.length();
            if (written > MAX_BYTES) {
                out.write("Log reached 4 MB; no more lines this launch.\n");
                capped = true;
            } else {
                out.write(stamped);
            }
            out.flush();
        } catch (IOException | RuntimeException e) {
            failed = true; // never let logging break rendering
        }
    }

    private static BufferedWriter open() throws IOException {
        final File home = Launch.minecraftHome != null ? Launch.minecraftHome : new File(".");
        final File dir = new File(home, "logs");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        return new BufferedWriter(new OutputStreamWriter(
            new FileOutputStream(new File(dir, "angelica-shadow-relay.log"), false), StandardCharsets.UTF_8));
    }
}
