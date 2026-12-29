package com.gtnewhorizons.angelica.rendering.tebake;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PipeBodiesTest {

    private static int[] quad(float[][] corners, int color) {
        final int[] v = new int[32];
        for (int i = 0; i < 4; i++) {
            for (int a = 0; a < 3; a++) v[i * 8 + a] = Float.floatToRawIntBits(corners[i][a]);
            v[i * 8 + 5] = color;
        }
        return v;
    }

    /** Whatever light the mod's model carries, a side ends up with the shade every block's side has. */
    @Test
    void sidesGetTheShadeOfABlock() {
        final int[] up = quad(new float[][] {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}}, 0xFF123456);
        final int[] down = quad(new float[][] {{0, 0, 0}, {1, 0, 0}, {1, 0, 1}, {0, 0, 1}}, 0xFF123456);
        final int[] east = quad(new float[][] {{1, 0, 0}, {1, 1, 0}, {1, 1, 1}, {1, 0, 1}}, 0xFF123456);
        final int[] south = quad(new float[][] {{0, 0, 1}, {1, 0, 1}, {1, 1, 1}, {0, 1, 1}}, 0xFF123456);
        for (int[] q : new int[][] {up, down, east, south}) PipeBodies.shade(q);
        assertEquals(0xFFFFFFFF, up[5]);
        assertEquals(127, down[5] & 255);
        assertEquals(153, east[5] & 255, 1);
        assertEquals(204, south[5] & 255, 1);
        assertEquals(255, east[5] >>> 24);
    }

    @Test
    void placingMovesAndLights() {
        final int[] v = quad(new float[][] {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}}, 0xFFFFFFFF);
        PipeBodies.place(v, 0, v.length, 3, 4, 5, 0xF000F0);
        assertEquals(4f, Float.intBitsToFloat(v[16]));
        assertEquals(5f, Float.intBitsToFloat(v[17]));
        assertEquals(6f, Float.intBitsToFloat(v[18]));
        assertEquals(0xF000F0, v[31]);
    }
}
