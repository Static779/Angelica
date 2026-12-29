package com.gtnewhorizons.angelica.rendering.tebake;

import com.gtnewhorizons.angelica.rendering.celeritas.light.VanillaDiffuseProvider;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;

import java.util.HashMap;
import java.util.Map;

/**
 * Finished pipe bodies, one per different look. A base has thousands of pipes but few looks (straight runs, corners,
 * the lit and unlit end), and modelling one takes far longer than copying it. Client thread only.
 */
public final class PipeBodies {
    private static final int INTS_PER_VERTEX = 8, COLOR = 5, LIGHT = 7;
    /** Far more looks than a base has. Only a mod that makes every pipe different would reach it. */
    private static final int MAX_LOOKS = 4096;

    private static final Map<Object, int[]> bodies = new HashMap<>();

    private PipeBodies() {}

    public static int[] get(Object look) {
        return bodies.get(look);
    }

    /**
     * Keeps a modelled body. The model comes with plain white corners; each side gets the shade every other block's
     * side has, because the mesh has no lamp to light it.
     */
    public static int[] put(Object look, int[] vertices) {
        shade(vertices);
        if (bodies.size() >= MAX_LOOKS) bodies.clear();
        bodies.put(look, vertices);
        return vertices;
    }

    public static void clear() {
        bodies.clear();
    }

    public static int size() {
        return bodies.size();
    }

    static void shade(int[] v) {
        for (int quad = 0; quad + 4 * INTS_PER_VERTEX <= v.length; quad += 4 * INTS_PER_VERTEX) {
            // From the diagonals, as the mesh does, so a quad with two corners in one place still has a direction.
            final float ax = x(v, quad, 2) - x(v, quad, 0), ay = y(v, quad, 2) - y(v, quad, 0), az = z(v, quad, 2) - z(v, quad, 0);
            final float bx = x(v, quad, 3) - x(v, quad, 1), by = y(v, quad, 3) - y(v, quad, 1), bz = z(v, quad, 3) - z(v, quad, 1);
            final float nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
            final float length = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (length < 1e-9f) continue;
            final float shade = VanillaDiffuseProvider.INSTANCE.getDiffuse(nx / length, ny / length, nz / length, true);
            for (int i = 0; i < 4; i++) {
                final int at = quad + i * INTS_PER_VERTEX + COLOR;
                v[at] = VanillaDiffuseProvider.multiplyColor(v[at], shade);
            }
        }
    }

    private static float x(int[] v, int quad, int corner) {
        return Float.intBitsToFloat(v[quad + corner * INTS_PER_VERTEX]);
    }

    private static float y(int[] v, int quad, int corner) {
        return Float.intBitsToFloat(v[quad + corner * INTS_PER_VERTEX + 1]);
    }

    private static float z(int[] v, int quad, int corner) {
        return Float.intBitsToFloat(v[quad + corner * INTS_PER_VERTEX + 2]);
    }

    /** Moves copied vertices to their block and sets their light. */
    public static void place(int[] raw, int from, int to, float dx, float dy, float dz, int brightness) {
        // A shader pack that lights the world itself wants no shade in the colour. White survives the mesh undoing one.
        final boolean plain = BlockRenderingSettings.INSTANCE.shouldDisableDirectionalShading();
        for (int i = from; i < to; i += INTS_PER_VERTEX) {
            raw[i] = Float.floatToRawIntBits(Float.intBitsToFloat(raw[i]) + dx);
            raw[i + 1] = Float.floatToRawIntBits(Float.intBitsToFloat(raw[i + 1]) + dy);
            raw[i + 2] = Float.floatToRawIntBits(Float.intBitsToFloat(raw[i + 2]) + dz);
            if (plain) raw[i + COLOR] = 0xFFFFFFFF;
            raw[i + LIGHT] = brightness;
        }
    }
}
