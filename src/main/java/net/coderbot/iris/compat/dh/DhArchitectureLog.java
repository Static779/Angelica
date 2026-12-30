package net.coderbot.iris.compat.dh;

import net.minecraft.launchwrapper.Launch;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * Own log file for the ArchitectureCraft LOD swap: logs/angelica-dh-architecture.log (dhArchitectureLog toggle).
 *
 * <p>Says how far each shape got on its way into a LOD: one line for each of the first {@value #MAX_DETAIL_LINES}
 * shapes Distant Horizons hands over, with the step it stopped at, and a totals line at most every
 * {@value #SUMMARY_EVERY_MS} ms while the totals move. The totals also count every block Distant Horizons hands over,
 * so a file with no totals line means the hook was never called. Starts fresh each launch. Nothing here touches the
 * game's main log.
 */
final class DhArchitectureLog {
    enum Step {
        /** Another mod already replaced this block. */
        ALREADY_REPLACED,
        /** Distant Horizons' level is not a Minecraft world object. */
        NOT_A_WORLD,
        /** The chunk is not loaded on the side Distant Horizons reads from. */
        CHUNK_NOT_LOADED,
        /** The chunk has no tile entity at the shape's position. */
        NO_TILE_ENTITY,
        /** The tile entity saves no material (BaseName missing or empty). */
        NO_MATERIAL,
        /** The saved material is not a registered block. */
        MATERIAL_UNKNOWN,
        /** Stored in the LOD as its material. */
        SWAPPED,
        /** An exception; the first one also goes to the main log. */
        FAILED
    }

    private static final int MAX_DETAIL_LINES = 60;
    private static final int MAX_NEAR_MISS_LINES = 10;
    private static final long SUMMARY_EVERY_MS = 10_000L;

    private static final LongAdder blocksSeen = new LongAdder();
    private static final LongAdder shapesSeen = new LongAdder();
    private static final LongAdder[] steps = new LongAdder[Step.values().length];
    private static final AtomicInteger detailLines = new AtomicInteger();
    private static final AtomicInteger nearMissLines = new AtomicInteger();

    private static volatile long nextSummaryAt;
    private static long summarisedBlocks = -1, summarisedShapes = -1;
    private static BufferedWriter out;
    private static boolean failed;

    static {
        for (int i = 0; i < steps.length; i++) {
            steps[i] = new LongAdder();
        }
    }

    private DhArchitectureLog() {}

    static void bound() {
        write("Hook bound. Distant Horizons calls it for each block change while it turns a chunk into LOD data.");
    }

    /** Every block Distant Horizons hands over, shape or not. */
    static void block(String serial) {
        blocksSeen.increment();
        if (serial != null && nearMissLines.get() < MAX_NEAR_MISS_LINES && !TileMaterialLodBlocks.isShapeBlock(serial)
            && serial.toLowerCase().contains("architect") && nearMissLines.incrementAndGet() <= MAX_NEAR_MISS_LINES) {
            write("NOT TREATED AS A SHAPE: block \"" + serial + "\"");
        }
        summaryIfDue();
    }

    static void shape(Step step, DhShapeEvent event, String detail) {
        shapesSeen.increment();
        steps[step.ordinal()].increment();
        if (detailLines.get() < MAX_DETAIL_LINES && detailLines.incrementAndGet() <= MAX_DETAIL_LINES) {
            write("SHAPE " + step + " block=\"" + event.serial + "\" chunk=" + event.chunkX + "," + event.chunkZ
                + " pos=" + ((event.chunkX << 4) + event.relX) + "," + event.y + "," + ((event.chunkZ << 4) + event.relZ)
                + (detail == null || detail.isEmpty() ? "" : " " + detail));
        }
    }

    private static void summaryIfDue() {
        final long now = System.currentTimeMillis();
        if (now < nextSummaryAt) {
            return;
        }
        synchronized (DhArchitectureLog.class) {
            if (now < nextSummaryAt) {
                return;
            }
            nextSummaryAt = now + SUMMARY_EVERY_MS;
            final long blocks = blocksSeen.sum(), shapes = shapesSeen.sum();
            if (blocks == summarisedBlocks && shapes == summarisedShapes) {
                return;
            }
            summarisedBlocks = blocks;
            summarisedShapes = shapes;
            final StringBuilder line = new StringBuilder("TOTALS blocks=").append(blocks).append(" shapes=").append(shapes);
            for (Step step : Step.values()) {
                line.append(' ').append(step).append('=').append(steps[step.ordinal()].sum());
            }
            write(line.toString());
        }
    }

    /** What the detail line needs from one event; filled by the caller so this class knows nothing of the DH API. */
    static final class DhShapeEvent {
        final String serial;
        final int chunkX, chunkZ, relX, y, relZ;

        DhShapeEvent(String serial, int chunkX, int chunkZ, int relX, int y, int relZ) {
            this.serial = serial;
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.relX = relX;
            this.y = y;
            this.relZ = relZ;
        }
    }

    private static synchronized void write(String line) {
        if (failed) {
            return;
        }
        try {
            if (out == null) {
                out = open();
            }
            out.write(new SimpleDateFormat("HH:mm:ss.SSS").format(new Date()) + " " + line + "\n");
            out.flush();
        } catch (IOException | RuntimeException e) {
            failed = true; // never let logging break LOD building
        }
    }

    private static BufferedWriter open() throws IOException {
        final File home = Launch.minecraftHome != null ? Launch.minecraftHome : new File(".");
        final File dir = new File(home, "logs");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        return new BufferedWriter(new OutputStreamWriter(
            new FileOutputStream(new File(dir, "angelica-dh-architecture.log"), false), StandardCharsets.UTF_8));
    }
}
