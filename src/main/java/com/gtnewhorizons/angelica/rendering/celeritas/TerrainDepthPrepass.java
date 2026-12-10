package com.gtnewhorizons.angelica.rendering.celeritas;

import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.states.ColorMask;
import net.minecraft.launchwrapper.Launch;
import org.lwjgl.opengl.GL11;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;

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
 * <p>Switched live by {@link AngelicaConfig#terrainDepthPrepass}. State changes and a ten-second summary go to
 * logs/angelica-terrain-prepass.log, never to the main game log.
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

    // ---- dedicated log ----

    private static final long SUMMARY_NANOS = 10_000_000_000L;
    private static final long MAX_BYTES = 4L * 1024 * 1024;

    private static String lastState;
    private static int prepassDraws, plainDraws;
    private static long windowStart = System.nanoTime();
    private static long written;
    private static boolean capped, failed;
    private static BufferedWriter out;

    /**
     * Called once per opaque terrain layer in the main (non-shadow) view.
     *
     * @param ran whether the layer was drawn with the prepass
     * @param why short reason when it was not
     */
    static void record(String layer, boolean ran, String why) {
        final boolean wanted = AngelicaConfig.terrainDepthPrepass;
        final String state = !wanted ? "OFF (toggle off)" : ran ? "ON" : "OFF (" + why + ")";
        if (!state.equals(lastState)) {
            // Stay silent until the toggle has been on at least once.
            if (wanted || lastState != null) write("Terrain depth prepass " + state + " [first seen on layer " + layer + "]");
            lastState = wanted || lastState != null ? state : null;
        }
        if (!wanted) return;
        if (ran) prepassDraws++;
        else plainDraws++;

        final long now = System.nanoTime();
        if (now - windowStart < SUMMARY_NANOS) return;
        write(String.format("%.0fs: layers drawn with prepass=%d, without=%d", (now - windowStart) / 1e9,
            prepassDraws, plainDraws));
        prepassDraws = plainDraws = 0;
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
