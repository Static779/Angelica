package com.gtnewhorizons.angelica.rendering.celeritas;

import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.states.ColorMask;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import net.coderbot.iris.pipeline.transform.TerrainPrepassInjector;
import net.coderbot.iris.uniforms.SystemTimeUniforms;
import net.minecraft.launchwrapper.Launch;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

/**
 * Terrain depth prepass for shader packs that opt in with a {@code uniform int nhTerrainPrepass}.
 *
 * <p>The solid and cutout terrain layers are drawn twice with the same program, so both draws produce the same
 * depth for every pixel:
 * <ol>
 *   <li>{@link #DEPTH_ONLY}: colour writes off, depth writes on. The pack takes a cheap path that only decides
 *       coverage (alpha, dither) and skips all lighting.</li>
 *   <li>{@link #COLOR}: depth test EQUAL, depth writes off, alpha test kept as the layer set it. Only the front-most surface of each
 *       pixel passes, so the pack's full lighting runs once per visible pixel instead of once per drawn layer.</li>
 * </ol>
 *
 * <p>The colour draw must keep the alpha test. EQUAL cannot tell coplanar faces apart: a cutout overlay drawn on
 * top of its base face (the grass side fringe, taint crust sides, any second-pass overlay quad) has exactly the base
 * face's depth, so with the alpha test off its transparent texels pass EQUAL and get painted opaque over the base
 * face. Both draws compute the same alpha, so the test keeps or drops the same pixels in each; and with depth writes
 * off the discard does not stop the GPU from testing depth before shading.
 *
 * <p>Two live switches: {@link AngelicaConfig#terrainDepthPrepass} for packs that declare the uniform, and
 * {@link AngelicaConfig#terrainDepthPrepassAuto} for every pack, where {@link TerrainPrepassInjector} adds the cheap path.
 * State changes and a ten-second summary go to logs/angelica-terrain-prepass.log, never to the main game log. Once the
 * automatic one has been on, the summary has the measured GPU time, also after a switch-off, so the same spot can be
 * compared both ways.
 */
public final class TerrainDepthPrepass {

    public static final String UNIFORM = "nhTerrainPrepass";
    public static final int OFF = 0;
    public static final int DEPTH_ONLY = 1;
    public static final int COLOR = 2;

    private static int phase = OFF;

    private static boolean applied;
    private static boolean savedRed, savedGreen, savedBlue, savedAlpha;
    private static int savedDepthFunc;
    private static boolean savedDepthMask;

    private TerrainDepthPrepass() {}

    /** The phase the terrain renderer is drawing right now; packs read it through {@link #UNIFORM}. */
    public static int phase() {
        return phase;
    }

    static void setPhase(int newPhase) {
        phase = newPhase;
    }

    private static int fadeFrame = -1;
    private static long fadeNanos;

    /**
     * The time to fade new chunks in with. A pack can move a chunk by how far it has faded in, so both draws of a layer
     * need the same time or the colour draw misses the depth the first one stored.
     */
    public static long fadeTime(long now, int frame) {
        if (phase == OFF) return now;
        if (frame != fadeFrame) {
            fadeFrame = frame;
            fadeNanos = now;
        }
        return fadeNanos;
    }

    /** Applies the GL state of the current phase. Called after the pass has set its own state up. */
    static void applyState() {
        if (phase == OFF || applied) return;
        final ColorMask mask = GLSMBlend.getColorMask();
        savedRed = mask.red;
        savedGreen = mask.green;
        savedBlue = mask.blue;
        savedAlpha = mask.alpha;
        savedDepthFunc = GLSMDepthStencilAlpha.getDepthState().getFunc();
        savedDepthMask = GLSMDepthStencilAlpha.getDepthState().isEnabled();
        applied = true;

        if (phase == DEPTH_ONLY) {
            GLSMBlend.glColorMask(false, false, false, false);
        } else {
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_EQUAL);
            GLSMDepthStencilAlpha.glDepthMask(false);
            // The alpha test stays as the layer set it: see the class comment (coplanar cutout overlays).
        }
    }

    /** Puts back whatever {@link #applyState()} changed. Safe to call when nothing was applied. */
    static void restoreState() {
        if (!applied) return;
        applied = false;
        GLSMBlend.glColorMask(savedRed, savedGreen, savedBlue, savedAlpha);
        GLSMDepthStencilAlpha.glDepthFunc(savedDepthFunc);
        GLSMDepthStencilAlpha.glDepthMask(savedDepthMask);
    }

    static final String TOGGLE_OFF = "toggle off";

    private static boolean usedThisSession, timedThisSession;

    static boolean isWanted() {
        return AngelicaConfig.terrainDepthPrepass || AngelicaConfig.terrainDepthPrepassAuto;
    }

    /** True once either switch has been on; until then terrain takes the untouched path. */
    static boolean isWatching() {
        if (AngelicaConfig.terrainDepthPrepassAuto) timedThisSession = true;
        if (isWanted()) usedThisSession = true;
        return usedThisSession;
    }

    // ---- GPU time of each step ----

    /** Timestamps, not GL_TIME_ELAPSED: those can't nest, and NH Upscale times the same draws. */
    private record Span(int window, int phase, int startQuery, int endQuery) {}

    private static final int MAX_PENDING_SPANS = 64;
    private static final ArrayDeque<Span> pendingSpans = new ArrayDeque<>();
    private static final ArrayDeque<Integer> freeQueries = new ArrayDeque<>();
    private static final long[] phaseNanos = new long[3];
    private static int window;
    private static long cpuNanos, cpuStart;
    private static @Nullable Span openSpan;
    private static int timedFrames;
    private static int lastTimedFrame = -1;

    private static int query() {
        final Integer free = freeQueries.poll();
        return free != null ? free : GLSMQueries.glGenQueries();
    }

    static void beginTimer() {
        openSpan = null;
        if (!timedThisSession) return; // a pack's own support alone runs without the cost of the queries
        collectTimers();
        cpuStart = System.nanoTime();
        if (pendingSpans.size() >= MAX_PENDING_SPANS) return;
        final int frame = SystemTimeUniforms.COUNTER.getAsInt();
        if (frame != lastTimedFrame) {
            lastTimedFrame = frame;
            timedFrames++;
        }
        openSpan = new Span(window, phase, query(), query());
        GLSMQueries.glQueryCounter(openSpan.startQuery, GL33.GL_TIMESTAMP);
    }

    static void endTimer() {
        if (openSpan == null) return;
        cpuNanos += System.nanoTime() - cpuStart;
        GLSMQueries.glQueryCounter(openSpan.endQuery, GL33.GL_TIMESTAMP);
        pendingSpans.add(openSpan);
        openSpan = null;
    }

    private static void collectTimers() {
        Span span;
        while ((span = pendingSpans.peek()) != null && GLSMQueries.glGetQueryObjecti(span.endQuery, GL15.GL_QUERY_RESULT_AVAILABLE) != 0) {
            pendingSpans.poll();
            // Frames still in flight when the state changed belong to neither window.
            if (span.window == window) {
                phaseNanos[span.phase] += GLSMQueries.glGetQueryObjectui64(span.endQuery, GL15.GL_QUERY_RESULT)
                    - GLSMQueries.glGetQueryObjectui64(span.startQuery, GL15.GL_QUERY_RESULT);
            }
            freeQueries.add(span.startQuery);
            freeQueries.add(span.endQuery);
        }
    }

    private static String timing() {
        if (timedFrames == 0) return "";
        final double frames = timedFrames * 1e6;
        final double plain = phaseNanos[OFF] / frames, depth = phaseNanos[DEPTH_ONLY] / frames, color = phaseNanos[COLOR] / frames;
        return String.format("; GPU per frame: depth step %.2f ms, lighting %.2f ms, drawn normally %.2f ms, total %.2f ms; CPU per frame %.2f ms (%d frames)",
            depth, color, plain, depth + color + plain, cpuNanos / frames, timedFrames);
    }

    // ---- dedicated log ----

    private static final long SUMMARY_NANOS = 10_000_000_000L;
    private static final long MAX_BYTES = 4L * 1024 * 1024;

    private static final Map<String, String> lastStates = new HashMap<>();
    private static int prepassDraws, plainDraws;
    private static long windowStart = System.nanoTime();
    private static long written;
    private static boolean capped, failed;
    private static BufferedWriter out;

    /** Called when a pack's program has been extended, or refused with a reason. */
    public static void logBuilt(String layer, @Nullable String refusal) {
        write("Shader pack " + layer + ": " + (refusal == null ? "depth-only step added" : "drawn normally, " + refusal));
    }

    /**
     * Called once per opaque terrain layer in the main (non-shadow) view, once a switch has been on.
     *
     * @param why short reason when the layer is drawn without the prepass, null when it is drawn with it
     * @param automatic whether the prepass comes from the program Angelica extended
     */
    static void record(String layer, @Nullable String why, boolean automatic) {
        final String state = why != null ? "OFF (" + why + ")" : automatic ? "ON (automatic)" : "ON (the pack's own path)";
        if (!state.equals(lastStates.put(layer, state))) {
            flushWindow(); // so no summary mixes two states
            write("Terrain depth prepass " + state + " [layer " + layer + "]");
        }
        if (!timedThisSession && !isWanted()) return; // switched off and nothing to compare with
        if (why == null) prepassDraws++;
        else plainDraws++;
        if (System.nanoTime() - windowStart >= SUMMARY_NANOS) flushWindow();
    }

    private static void flushWindow() {
        final long now = System.nanoTime();
        if (prepassDraws + plainDraws > 0 && (timedFrames > 1 || !timedThisSession)) {
            write(String.format("%.0fs: layers drawn with prepass=%d, without=%d%s", (now - windowStart) / 1e9, prepassDraws, plainDraws, timing()));
        }
        prepassDraws = plainDraws = timedFrames = 0;
        java.util.Arrays.fill(phaseNanos, 0L);
        cpuNanos = 0L;
        window++;
        windowStart = now;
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
            new FileOutputStream(new File(dir, "angelica-terrain-prepass.log"), false), StandardCharsets.UTF_8));
    }
}
