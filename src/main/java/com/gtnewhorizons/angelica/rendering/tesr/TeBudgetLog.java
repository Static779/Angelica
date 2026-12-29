package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.mixins.interfaces.ITileEntityBoundingBoxCache;
import com.gtnewhorizons.angelica.rendering.TileEntityRenderBoundsRegistry;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import com.gtnewhorizons.angelica.rendering.tebake.BakeReport;
import com.gtnewhorizons.angelica.rendering.teculling.TeVisibility;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.coderbot.iris.Iris;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.AxisAlignedBB;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GLContext;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.security.CodeSource;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Tile entity budget log: logs/angelica-te-budget.log. Measures where tile entity rendering time goes at one base,
 * one block per second, so each theory about the base FPS dip has its own number.
 *
 * <p>Per tile entity class: its bounds class (STATIC, INFINITE, DYNAMIC), how many instances sit on the global list
 * (never section-culled) and on visible sections, dispatches per frame in main pass 0, main pass 1, the shadow pass and
 * the glow replay, how many of those dispatches emitted no work at all, CPU time, GL draw calls and GL state calls.
 * Per phase: CPU and GPU time (GPU from GL_TIMESTAMP queries read four frames late, so it never stalls the pipeline).
 * A sampled probe compares each tile entity's cached render box with a fresh one to catch stale or misclassified boxes.
 *
 * <p>Off by default and free when off: every hook is one static boolean read. Switches live. The file starts fresh
 * each launch and stops at 16 MB. Nothing here touches the game's main log.
 */
public final class TeBudgetLog {

    public static final int MAIN_0 = 0, MAIN_1 = 1, SHADOW = 2, GLOW = 3;
    private static final int PASSES = 4;
    private static final String[] PASS_NAMES = {"main pass 0", "main pass 1", "shadow pass", "glow replay"};

    /** Phases timed on CPU and GPU. FLUSH_0 is the batched-draw flush at the end of main pass 0, nested inside it. */
    public static final int PH_MAIN_0 = 0, PH_MAIN_1 = 1, PH_SHADOW = 2, PH_GLOW = 3, PH_FLUSH_0 = 4, PH_COLLECT_0 = 5, PH_WALLS = 6, PH_BAKED_ICONS = 7;
    private static final int PHASES = 8;
    private static final String[] PHASE_NAMES = {"main pass 0 (all)", "main pass 1", "shadow TEs", "glow replay",
        "  batched flush (pass 0)", "  collect + sort (pass 0)", "  wall test (render thread)", "baked icons (terrain)"};
    private static final boolean[] PHASE_GPU = {true, true, true, true, true, false, false, true};

    private static final long MAX_BYTES = 16L * 1024 * 1024;
    private static final long WINDOW_NANOS = 1_000_000_000L;
    private static final int TOP_CLASSES = 25;
    private static final int PROBE_PER_SAMPLE = 400;
    private static final int GPU_RING = 4;

    /** True while the log is on. Every hook checks this first. */
    public static boolean active;
    /** True on the one frame per window that counts the lists and runs the box probe. */
    public static boolean sampleFrame;

    /** Work counters this class owns, incremented by the batching paths that defer a draw. */
    public static long queued;
    private static long excluded;
    /** Set by a dispatch that drew a section-built mesh, which counts as work. */
    public static boolean builtDraw;
    /** Raised by the shadow pass each time it skips a tile entity before the renderer, so the skip is not a dispatch. */
    public static int shadowCulled;

    private static final Reference2ObjectOpenHashMap<Class<?>, ClassStats> classes = new Reference2ObjectOpenHashMap<>();
    private static final long[] phaseCpu = new long[PHASES];
    private static final long[] phaseStart = new long[PHASES];
    private static final long[] phaseGpu = new long[PHASES];
    private static final int[] phaseGpuFrames = new int[PHASES];
    private static final int[] phaseGpuDropped = new int[PHASES];
    private static final int[][] gpuStart = new int[PHASES][GPU_RING];
    private static final int[][] gpuEnd = new int[PHASES][GPU_RING];
    private static final boolean[][] gpuPending = new boolean[PHASES][GPU_RING];
    private static final int[] gpuSlot = new int[PHASES];
    private static boolean gpuChecked, gpuSupported;

    private static long windowStart, lastFrame, frameNanos;
    private static int frames;
    private static int sampleGlobal, sampleVisible;
    private static int probed, probeOffset, probeSeen;
    private static long solids, solidNanos;
    private static int wallTestsSkipped;
    private static String wallTestSkipReason;
    private static boolean wasActive, headerWritten;

    private static long written;
    private static boolean capped, failed;
    private static BufferedWriter out;

    private TeBudgetLog() {}

    private static final class ClassStats {
        final String name;
        final String renderer;
        final String mod;
        byte bounds;
        final long[] dispatches = new long[PASSES];
        final long[] empty = new long[PASSES];
        final long[] cpu = new long[PASSES];
        long draws, stateCalls;
        /** Wall test outcomes, indexed by the TeVisibility constants, and section test hits (drawn anyway, skipped). */
        final long[] walls = new long[4];
        long hiddenSectionDrawn, hiddenSectionSkipped;
        int globalCount, visibleCount;
        int probed, infiniteClassFiniteBox, staticClassInfiniteBox, staleBox;

        ClassStats(TileEntity te) {
            final Class<?> c = te.getClass();
            this.name = c.getName();
            final TileEntitySpecialRenderer r = TileEntityRendererDispatcher.instance.getSpecialRenderer(te);
            this.renderer = r != null ? r.getClass().getSimpleName() : "-";
            this.mod = modOf(c);
            this.bounds = ((ITileEntityBoundingBoxCache) te).angelica$boundsClass();
        }

        long hidden() {
            return hiddenSectionDrawn + hiddenSectionSkipped + walls[TeVisibility.HIDDEN_DRAWN] + walls[TeVisibility.HIDDEN_SKIPPED];
        }

        long totalCpu() {
            long t = 0;
            for (long v : cpu) t += v;
            return t;
        }
    }

    /** Called once per frame at the start of main pass 0. Applies the toggle and closes a finished window. */
    public static void frame() {
        final boolean on = AngelicaConfig.teBudgetLog;
        final long now = System.nanoTime();
        if (!on) {
            if (wasActive) {
                write("Logging switched off.");
                reset();
            }
            active = false;
            sampleFrame = false;
            wasActive = false;
            return;
        }
        if (!wasActive) {
            reset();
            windowStart = now;
            lastFrame = now;
            wasActive = true;
            active = true;
            sampleFrame = true;
            header();
            BakeReport.begin();
            return;
        }
        frames++;
        frameNanos += now - lastFrame;
        lastFrame = now;
        sampleFrame = false;
        if (now - windowStart >= WINDOW_NANOS) {
            report(now - windowStart);
            reset();
            // Writing the report must not count as frame time of the window it opens.
            lastFrame = windowStart = System.nanoTime();
            sampleFrame = true;
        }
    }

    private static void reset() {
        classes.clear();
        for (int p = 0; p < PHASES; p++) {
            phaseCpu[p] = 0;
            phaseGpu[p] = 0;
            phaseGpuFrames[p] = 0;
            phaseGpuDropped[p] = 0;
        }
        frames = 0;
        frameNanos = 0;
        solids = 0;
        solidNanos = 0;
        wallTestsSkipped = 0;
        sampleGlobal = 0;
        sampleVisible = 0;
        probed = 0;
        // Each sample probes the next PROBE_PER_SAMPLE tile entities, so a big base is covered over several seconds.
        probeOffset = probeSeen > PROBE_PER_SAMPLE ? (probeOffset + PROBE_PER_SAMPLE) % probeSeen : 0;
        probeSeen = 0;
    }

    /** Sum of every counter that rises when a renderer emits geometry, now or deferred. */
    public static long work() {
        return GLSMDraws.drawCalls + GLSMDraws.otherWork + queued + ModelPartBatcher.INSTANCE.statParts() - excluded;
    }

    /** Removes work done since {@code work0} from the count, for a flush of geometry an earlier tile entity held. */
    public static void excludeSince(long work0) {
        excluded += work() - work0;
    }

    /** GL state calls: texture binds that missed the cache, program switches, and state restored by attrib pops. */
    public static long stateCalls() {
        return GLSMTextures.texBindMisses + GLSMPrograms.programSwitches + GLSMAttribStack.attribBackendCalls;
    }

    /**
     * Records one dispatch. Callers snapshot {@link System#nanoTime()}, {@link #work()}, {@link GLSMDraws#drawCalls}
     * and {@link #stateCalls()} before the dispatch and pass them here after it.
     */
    public static void record(TileEntity te, int pass, long startNanos, long work0, long draws0, long state0) {
        final long ns = System.nanoTime() - startNanos;
        final ClassStats s = stats(te);
        s.dispatches[pass]++;
        s.cpu[pass] += ns;
        s.draws += GLSMDraws.drawCalls - draws0;
        s.stateCalls += stateCalls() - state0;
        if (!builtDraw && work() == work0) s.empty[pass]++;
        builtDraw = false;
    }

    private static ClassStats stats(TileEntity te) {
        final Class<?> c = te.getClass();
        ClassStats s = classes.get(c);
        if (s == null) {
            s = new ClassStats(te);
            classes.put(c, s);
        }
        return s;
    }

    /** Counts a tile entity on the global list that no visible section contains. */
    public static void hiddenSection(TileEntity te, boolean skipped) {
        final ClassStats s = stats(te);
        if (skipped) s.hiddenSectionSkipped++;
        else s.hiddenSectionDrawn++;
    }

    /** Counts one outcome of the wall test, a TeVisibility constant. */
    public static void wallTest(TileEntity te, int outcome) {
        stats(te).walls[outcome]++;
    }

    /** Counts the solid boxes a frame's wall test used and the worker time to draw them. */
    public static void solidsDrawn(int count, long nanos) {
        solids += count;
        solidNanos += nanos;
    }

    /** Counts a frame on which the wall test could not run. */
    public static void wallTestSkipped(String reason) {
        wallTestsSkipped++;
        wallTestSkipReason = reason;
    }

    public static void phaseBegin(int phase) {
        phaseStart[phase] = System.nanoTime();
        if (PHASE_GPU[phase]) gpuMark(phase, true);
    }

    public static void phaseEnd(int phase) {
        phaseCpu[phase] += System.nanoTime() - phaseStart[phase];
        if (PHASE_GPU[phase]) gpuMark(phase, false);
    }

    /**
     * Counts the tile entities handed to the renderer for one section on the sample frame (before frustum and
     * distance culling), and probes their render boxes.
     */
    public static void countSection(List<TileEntity> blockEntities, boolean culled) {
        for (int i = 0, n = blockEntities.size(); i < n; i++) {
            final TileEntity te = blockEntities.get(i);
            final ClassStats s = stats(te);
            if (culled) {
                s.visibleCount++;
                sampleVisible++;
            } else {
                s.globalCount++;
                sampleGlobal++;
            }
            if (probeSeen++ >= probeOffset && probed < PROBE_PER_SAMPLE) probe(te, s);
        }
    }

    private static void probe(TileEntity te, ClassStats s) {
        probed++;
        s.probed++;
        final ITileEntityBoundingBoxCache cache = (ITileEntityBoundingBoxCache) te;
        final byte bounds = cache.angelica$boundsClass();
        final AxisAlignedBB fresh;
        try {
            fresh = te.getRenderBoundingBox();
        } catch (RuntimeException e) {
            return;
        }
        final boolean freshInfinite = TileEntityRenderBoundsRegistry.isInfiniteExtentsBox(fresh);
        if (bounds == TileEntityRenderBoundsRegistry.INFINITE) {
            if (!freshInfinite) s.infiniteClassFiniteBox++;
        } else if (bounds == TileEntityRenderBoundsRegistry.STATIC) {
            if (freshInfinite) {
                s.staticClassInfiniteBox++;
            } else if (!sameBox(cache.angelica$getCachedRenderBoundingBox(), fresh)) {
                s.staleBox++;
            }
        }
    }

    private static boolean sameBox(AxisAlignedBB a, AxisAlignedBB b) {
        if (a == null || b == null) return a == b;
        return Math.abs(a.minX - b.minX) < 1e-3 && Math.abs(a.minY - b.minY) < 1e-3 && Math.abs(a.minZ - b.minZ) < 1e-3
            && Math.abs(a.maxX - b.maxX) < 1e-3 && Math.abs(a.maxY - b.maxY) < 1e-3 && Math.abs(a.maxZ - b.maxZ) < 1e-3;
    }

    private static boolean gpuSupported() {
        if (!gpuChecked) {
            gpuChecked = true;
            try {
                final ContextCapabilities caps = GLContext.getCapabilities();
                gpuSupported = (caps.OpenGL33 || caps.GL_ARB_timer_query)
                    && GL15.glGetQuery(GL33.GL_TIMESTAMP, GL15.GL_QUERY_COUNTER_BITS) > 0;
                if (gpuSupported) {
                    for (int p = 0; p < PHASES; p++) {
                        if (!PHASE_GPU[p]) continue;
                        for (int i = 0; i < GPU_RING; i++) {
                            gpuStart[p][i] = GLSMQueries.glGenQueries();
                            gpuEnd[p][i] = GLSMQueries.glGenQueries();
                        }
                    }
                }
            } catch (RuntimeException e) {
                gpuSupported = false;
            }
        }
        return gpuSupported;
    }

    /**
     * Timestamps, not GL_TIME_ELAPSED: timestamps can nest and never collide with another timer query. Each phase
     * has a ring of four start/end pairs; a pair is read when its slot comes round again, four uses later.
     */
    private static void gpuMark(int phase, boolean begin) {
        if (!gpuSupported()) return;
        if (begin) {
            final int slot = (gpuSlot[phase] + 1) % GPU_RING;
            gpuSlot[phase] = slot;
            if (gpuPending[phase][slot]) {
                gpuPending[phase][slot] = false;
                final int qs = gpuStart[phase][slot], qe = gpuEnd[phase][slot];
                if (GLSMQueries.glGetQueryObjecti(qe, GL15.GL_QUERY_RESULT_AVAILABLE) != 0
                    && GLSMQueries.glGetQueryObjecti(qs, GL15.GL_QUERY_RESULT_AVAILABLE) != 0) {
                    phaseGpu[phase] += GLSMQueries.glGetQueryObjectui64(qe, GL15.GL_QUERY_RESULT)
                        - GLSMQueries.glGetQueryObjectui64(qs, GL15.GL_QUERY_RESULT);
                    phaseGpuFrames[phase]++;
                } else {
                    phaseGpuDropped[phase]++;
                }
            }
            GLSMQueries.glQueryCounter(gpuStart[phase][slot], GL33.GL_TIMESTAMP);
        } else {
            final int slot = gpuSlot[phase];
            GLSMQueries.glQueryCounter(gpuEnd[phase][slot], GL33.GL_TIMESTAMP);
            gpuPending[phase][slot] = true;
        }
    }

    private static void header() {
        if (headerWritten) {
            write("Logging switched on.");
            return;
        }
        headerWritten = true;
        write("=== Tile entity budget log. One block per second while the option is on. ===");
        write("Settings: shaders " + (Iris.enabled && Iris.getCurrentPack().isPresent() ? "on" : "off")
            + ", cullShadowTileEntities " + AngelicaConfig.cullShadowTileEntities
            + ", shadowTileEntityMaxDistance " + AngelicaConfig.shadowTileEntityMaxDistance
            + ", shadowSkipInMeshTileEntities " + AngelicaConfig.shadowSkipInMeshTileEntities
            + ", sectionGatedTesrCulling " + ClientProxy.options().performance.sectionGatedTesrCulling
            + ", GPU timers " + (gpuSupported() ? "yes" : "no (CPU only)"));
        write("Columns, per frame averaged over the block: disp = dispatches in main pass 0 / main pass 1 / shadow / glow,");
        write("empty = dispatches that emitted no draw, display list, tessellator draw or batched part, cpu = ms spent in");
        write("the renderer, draws and state = GL draw calls and GL state calls issued inside the dispatch, global and");
        write("visible = instances on the never-culled global list and on visible sections (counted on one frame, before");
        write("frustum and distance culling). Box probe: cached render box checked against a fresh one.");
        write("Culling table, per frame: hidden area = in no section that can be seen, behind walls = render box fully");
        write("behind solid blocks. 'drawn' ones were only counted, 'skipped' ones were culled. Counts for a class without");
        write("a wall culling entry trust the box its mod reports, which can be too small, so read them as an upper limit.");
    }

    private static void report(long windowNanos) {
        if (frames == 0) return;
        final double f = frames;
        final List<String> lines = new ArrayList<>();
        lines.add(String.format("--- %.2f s, %d frames, %.2f ms/frame CPU frame time (%.0f FPS) ---",
            windowNanos / 1e9, frames, frameNanos / f / 1e6, frames / (windowNanos / 1e9)));

        lines.add("phase                         cpu ms/frame   gpu ms/frame");
        for (int p = 0; p < PHASES; p++) {
            final String gpu;
            if (!PHASE_GPU[p] || !gpuSupported) gpu = "-";
            else if (phaseGpuFrames[p] == 0) gpu = phaseGpuDropped[p] > 0 ? "not ready" : "not run";
            else gpu = String.format("%.3f", phaseGpu[p] / (double) phaseGpuFrames[p] / 1e6);
            lines.add(String.format("  %-27s %10.3f   %12s", PHASE_NAMES[p], phaseCpu[p] / f / 1e6, gpu));
        }

        final long[] passDisp = new long[PASSES], passEmpty = new long[PASSES], passCpu = new long[PASSES];
        for (ClassStats s : classes.values()) {
            for (int p = 0; p < PASSES; p++) {
                passDisp[p] += s.dispatches[p];
                passEmpty[p] += s.empty[p];
                passCpu[p] += s.cpu[p];
            }
        }
        lines.add("pass             disp/frame   empty/frame   empty %   renderer cpu ms/frame");
        for (int p = 0; p < PASSES; p++) {
            lines.add(String.format("  %-14s %10.0f   %11.0f   %6.1f%%   %10.3f", PASS_NAMES[p], passDisp[p] / f,
                passEmpty[p] / f, passDisp[p] == 0 ? 0 : 100.0 * passEmpty[p] / passDisp[p], passCpu[p] / f / 1e6));
        }
        lines.add(String.format("lists on the sample frame: %d on the global list, %d on visible sections",
            sampleGlobal, sampleVisible));

        final List<ClassStats> sorted = new ArrayList<>(classes.values());
        sorted.sort((a, b) -> Long.compare(b.totalCpu(), a.totalCpu()));
        lines.add("top classes by renderer cpu:");
        lines.add("   cpu ms  disp p0/p1/sh/gl        empty p0/p1/sh/gl       draws  state  bounds    global visible  mod  class (renderer)");
        for (int i = 0; i < Math.min(TOP_CLASSES, sorted.size()); i++) {
            final ClassStats s = sorted.get(i);
            lines.add(String.format("  %7.3f  %-22s  %-22s %6.0f %6.0f  %-8s %6d %7d  %s  %s (%s)",
                s.totalCpu() / f / 1e6, quad(s.dispatches, f), quad(s.empty, f), s.draws / f, s.stateCalls / f,
                boundsName(s.bounds), s.globalCount, s.visibleCount, s.mod, s.name, s.renderer));
        }

        lines.add(String.format("culling: hidden area %s, walls %s, %.0f solid boxes/frame, %.3f ms/frame on the wall worker",
            AngelicaConfig.tileEntitySectionCulling ? "ON" : "off (counting)",
            AngelicaConfig.tileEntityOcclusion ? "ON" : "off (counting)", solids / f, solidNanos / 1e6 / f));
        if (wallTestsSkipped > 0) lines.add("  wall test did not run on " + wallTestsSkipped + " of " + frames + " frames: " + wallTestSkipReason);
        lines.add("   hidden area drawn/skipped   behind walls drawn/skipped   seen  no box  class");
        sorted.sort((a, b) -> Long.compare(b.hidden(), a.hidden()));
        for (int i = 0; i < Math.min(TOP_CLASSES, sorted.size()) && sorted.get(i).hidden() > 0; i++) {
            final ClassStats s = sorted.get(i);
            lines.add(String.format("  %12.0f %13.0f  %13.0f %13.0f  %6.0f  %6.0f  %s", s.hiddenSectionDrawn / f, s.hiddenSectionSkipped / f,
                s.walls[TeVisibility.HIDDEN_DRAWN] / f, s.walls[TeVisibility.HIDDEN_SKIPPED] / f,
                s.walls[TeVisibility.SEEN] / f, s.walls[TeVisibility.NO_BOX] / f, s.name));
        }

        BakeReport.write(lines, windowNanos / 1e9);

        final Map<String, long[]> mods = new TreeMap<>();
        for (ClassStats s : classes.values()) {
            final long[] m = mods.computeIfAbsent(s.mod, k -> new long[4]);
            m[0] += s.totalCpu();
            for (int p = 0; p < PASSES; p++) {
                m[1] += s.dispatches[p];
                m[2] += s.empty[p];
            }
            m[3] += s.draws;
        }
        final List<Map.Entry<String, long[]>> modList = new ArrayList<>(mods.entrySet());
        modList.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
        lines.add("per mod:   cpu ms   disp   empty   draws  mod");
        for (Map.Entry<String, long[]> e : modList) {
            final long[] m = e.getValue();
            if (m[1] == 0) continue;
            lines.add(String.format("        %8.3f %6.0f %7.0f %7.0f  %s", m[0] / f / 1e6, m[1] / f, m[2] / f, m[3] / f, e.getKey()));
        }

        if (probed > 0) {
            int inf = 0, stat = 0, stale = 0;
            final StringBuilder flagged = new StringBuilder();
            for (ClassStats s : sorted) {
                inf += s.infiniteClassFiniteBox;
                stat += s.staticClassInfiniteBox;
                stale += s.staleBox;
                if (s.infiniteClassFiniteBox + s.staticClassInfiniteBox + s.staleBox > 0) {
                    flagged.append(String.format("%n    %s: %d probed, %d INFINITE-class with a finite box, %d STATIC-class with an infinite box, %d stale cached box",
                        s.name, s.probed, s.infiniteClassFiniteBox, s.staticClassInfiniteBox, s.staleBox));
                }
            }
            lines.add(String.format("box probe: %d probed, %d INFINITE-class with a finite box, %d STATIC-class with an infinite box, %d stale cached box%s",
                probed, inf, stat, stale, flagged));
        }
        for (String l : lines) write(l);
    }

    private static String quad(long[] v, double f) {
        return String.format("%.0f/%.0f/%.0f/%.0f", v[0] / f, v[1] / f, v[2] / f, v[3] / f);
    }

    private static String boundsName(byte b) {
        return switch (b) {
            case TileEntityRenderBoundsRegistry.STATIC -> "STATIC";
            case TileEntityRenderBoundsRegistry.INFINITE -> "INFINITE";
            case TileEntityRenderBoundsRegistry.DYNAMIC -> "DYNAMIC";
            default -> "UNKNOWN";
        };
    }

    private static String modOf(Class<?> c) {
        try {
            final CodeSource src = c.getProtectionDomain().getCodeSource();
            if (src == null || src.getLocation() == null) return "minecraft";
            String path = src.getLocation().getPath();
            final int bang = path.indexOf('!');
            if (bang >= 0) path = path.substring(0, bang);
            final int slash = path.lastIndexOf('/');
            final String file = slash >= 0 ? path.substring(slash + 1) : path;
            return file.isEmpty() ? "minecraft" : file;
        } catch (RuntimeException e) {
            return "?";
        }
    }

    private static void write(String line) {
        if (capped || failed) return;
        try {
            if (out == null) out = open();
            final String stamped = new SimpleDateFormat("HH:mm:ss.SSS").format(new Date()) + " " + line + "\n";
            written += stamped.length();
            if (written > MAX_BYTES) {
                out.write("Log reached 16 MB; no more lines this launch.\n");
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
            new FileOutputStream(new File(dir, "angelica-te-budget.log"), false), StandardCharsets.UTF_8));
    }
}
