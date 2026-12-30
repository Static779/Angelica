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
 * Own log file for the chunk-update shadow refresh: logs/angelica-shadow-refresh.log.
 *
 * <p>Counts events on the render thread and writes one summary line per second that had any activity, plus a line
 * whenever a toggle flips or a listener is installed. The file starts fresh each launch and stops at 4 MB.
 * Nothing here touches the game's main log.
 */
public final class ShadowRefreshLog {

    private static final long SUMMARY_NANOS = 1_000_000_000L;
    private static final long MAX_BYTES = 4L * 1024 * 1024;

    private static int rebuilds, inRange, outOfRange;
    private static int passes, chunkOnlyRedraws, chunkWithOther, otherRedraws;
    private static long windowStart = System.nanoTime();
    private static long written;
    private static boolean capped, failed;
    private static Boolean lastRefresh, lastLogging;
    private static BufferedWriter out;

    private ShadowRefreshLog() {}

    public static void sectionRebuilt() {
        if (AngelicaConfig.shadowRefreshLogging) rebuilds++;
    }

    public static void inRange() {
        if (AngelicaConfig.shadowRefreshLogging) inRange++;
    }

    public static void outOfRange() {
        if (AngelicaConfig.shadowRefreshLogging) outOfRange++;
    }

    /** Called once per shadow pass with what made it redraw terrain, if anything. */
    public static void pass(boolean chunkRebuilt, boolean otherTrigger) {
        final boolean logging = AngelicaConfig.shadowRefreshLogging;
        final boolean refresh = AngelicaConfig.shadowRefreshOnChunkUpdate;
        if (lastRefresh == null || lastRefresh != refresh || lastLogging == null || lastLogging != logging) {
            if (logging || (lastLogging != null && lastLogging)) {
                write("Settings: refresh on chunk update " + onOff(refresh) + ", logging " + onOff(logging));
            }
            lastRefresh = refresh;
            lastLogging = logging;
        }
        if (!logging) return;

        passes++;
        if (chunkRebuilt && !otherTrigger) chunkOnlyRedraws++;
        else if (chunkRebuilt) chunkWithOther++;
        else if (otherTrigger) otherRedraws++;

        final long now = System.nanoTime();
        if (now - windowStart < SUMMARY_NANOS) return;
        if (rebuilds > 0 || chunkOnlyRedraws > 0 || chunkWithOther > 0) {
            write(String.format(
                "%.1fs: passes=%d sectionRebuilds=%d inRange=%d outOfRange=%d redrawsFromChunks=%d"
                    + " chunkAlongsideOtherTrigger=%d otherRedraws=%d externalListener=%s",
                (now - windowStart) / 1e9, passes, rebuilds, inRange, outOfRange, chunkOnlyRedraws,
                chunkWithOther, otherRedraws,
                com.gtnewhorizons.angelica.api.ShadowTerrainInvalidation.isExternallyGated() ? "yes" : "no"));
        }
        rebuilds = inRange = outOfRange = passes = chunkOnlyRedraws = chunkWithOther = otherRedraws = 0;
        windowStart = now;
    }

    /** A one-off line, written only while logging is on. */
    public static void note(String message) {
        if (AngelicaConfig.shadowRefreshLogging) write(message);
    }

    private static String onOff(boolean value) {
        return value ? "ON" : "OFF";
    }

    private static void write(String line) {
        if (capped || failed) return;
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
            new FileOutputStream(new File(dir, "angelica-shadow-refresh.log"), false), StandardCharsets.UTF_8));
    }
}
