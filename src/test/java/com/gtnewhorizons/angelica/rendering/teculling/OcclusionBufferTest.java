package com.gtnewhorizons.angelica.rendering.teculling;

import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class OcclusionBufferTest {

    private static final int WIDTH = 256, HEIGHT = 107;

    /** A block world two sections wide, tall and deep, with everything outside it empty. */
    static final class Blocks {
        static final int SIZE = 32;
        final boolean[] solid = new boolean[SIZE * SIZE * SIZE];

        boolean at(int x, int y, int z) {
            return x >= 0 && y >= 0 && z >= 0 && x < SIZE && y < SIZE && z < SIZE && solid[(y * SIZE + z) * SIZE + x];
        }

        void set(int x, int y, int z, boolean value) {
            if (x >= 0 && y >= 0 && z >= 0 && x < SIZE && y < SIZE && z < SIZE) solid[(y * SIZE + z) * SIZE + x] = value;
        }

        void fill(int x0, int y0, int z0, int x1, int y1, int z1, boolean value) {
            for (int y = y0; y < y1; y++) for (int z = z0; z < z1; z++) for (int x = x0; x < x1; x++) set(x, y, z, value);
        }

        int[] section(int sx, int sy, int sz) {
            final SectionOccluders occluders = new SectionOccluders();
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) occluders.load(dx, dy, dz, rows(sx + dx, sy + dy, sz + dz));
            }
            return occluders.build();
        }

        short[] rows(int sx, int sy, int sz) {
            final short[] rows = new short[256];
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) if (at(sx * 16 + x, sy * 16 + y, sz * 16 + z)) rows[SectionOccluders.rowIndex(y, z)] |= (short) (1 << x);
                }
            }
            return rows;
        }

        int drawInto(OcclusionBuffer buffer) {
            int count = 0;
            for (int sx = 0; sx < 2; sx++) {
                for (int sy = 0; sy < 2; sy++) {
                    for (int sz = 0; sz < 2; sz++) {
                        for (int box : section(sx, sy, sz)) {
                            buffer.addSolid(
                                sx * 16 + SectionOccluders.min(box, 0), sy * 16 + SectionOccluders.min(box, 1), sz * 16 + SectionOccluders.min(box, 2),
                                sx * 16 + SectionOccluders.max(box, 0), sy * 16 + SectionOccluders.max(box, 1), sz * 16 + SectionOccluders.max(box, 2));
                            count++;
                        }
                    }
                }
            }
            return count;
        }

        /** Walks the cells between two points exactly. True if none of them is solid. */
        boolean clear(double x0, double y0, double z0, double x1, double y1, double z1) {
            int x = (int) Math.floor(x0), y = (int) Math.floor(y0), z = (int) Math.floor(z0);
            final double dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
            final int sx = dx > 0 ? 1 : -1, sy = dy > 0 ? 1 : -1, sz = dz > 0 ? 1 : -1;
            double tx = next(x0, dx, x), ty = next(y0, dy, y), tz = next(z0, dz, z);
            while (true) {
                if (at(x, y, z)) return false;
                final double t = Math.min(tx, Math.min(ty, tz));
                if (t >= 1) return true;
                if (t == tx) {
                    x += sx;
                    tx = next(x0, dx, x);
                } else if (t == ty) {
                    y += sy;
                    ty = next(y0, dy, y);
                } else {
                    z += sz;
                    tz = next(z0, dz, z);
                }
            }
        }

        private static double next(double from, double delta, int cell) {
            return delta == 0 ? Double.POSITIVE_INFINITY : ((delta > 0 ? cell + 1 : cell) - from) / delta;
        }

        static Blocks random(Random rng) {
            final Blocks b = new Blocks();
            switch (rng.nextInt(4)) {
                case 0 -> { // rooms with one-block walls, doors and windows
                    final int room = 5 + rng.nextInt(6);
                    for (int y = 0; y < SIZE; y++) {
                        for (int z = 0; z < SIZE; z++) {
                            for (int x = 0; x < SIZE; x++) b.set(x, y, z, x % room == 0 || z % room == 0 || y % room == 0);
                        }
                    }
                    for (int i = 0; i < 40; i++) {
                        final int x = rng.nextInt(SIZE), y = rng.nextInt(SIZE), z = rng.nextInt(SIZE);
                        b.fill(x, y, z, x + 1 + rng.nextInt(2), y + 1 + rng.nextInt(3), z + 1 + rng.nextInt(2), false);
                    }
                }
                case 1 -> { // rolling ground with caves
                    for (int z = 0; z < SIZE; z++) {
                        for (int x = 0; x < SIZE; x++) b.fill(x, 0, z, x + 1, (int) (14 + 5 * Math.sin(x * 0.3) + 4 * Math.cos(z * 0.4)), z + 1, true);
                    }
                    for (int i = 0; i < 12; i++) {
                        final int x = rng.nextInt(SIZE), y = rng.nextInt(16), z = rng.nextInt(SIZE);
                        b.fill(x - 3, y - 2, z - 3, x + 3, y + 2, z + 3, false);
                    }
                }
                case 2 -> { // loose blocks and pillars, all gaps
                    for (int i = 0; i < b.solid.length; i++) b.solid[i] = rng.nextInt(5) == 0;
                }
                default -> { // big slabs with slits one block wide
                    for (int i = 0; i < 6; i++) {
                        final int at = rng.nextInt(SIZE);
                        if (rng.nextBoolean()) b.fill(at, 0, 0, at + 1, SIZE, SIZE, true);
                        else b.fill(0, 0, at, SIZE, SIZE, at + 1, true);
                    }
                    for (int i = 0; i < 6; i++) {
                        final int at = rng.nextInt(SIZE);
                        if (rng.nextBoolean()) b.fill(at, 0, 0, at + 1, SIZE, SIZE, false);
                        else b.fill(0, at, 0, SIZE, at + 1, SIZE, false);
                    }
                }
            }
            return b;
        }
    }

    /** Never calls a box hidden if any sampled point of it can be seen, checked by walking the blocks exactly. */
    @Test
    void neverHidesAnythingVisible() {
        final Random rng = new Random(0x7E0CC1);
        final OcclusionBuffer buffer = new OcclusionBuffer();
        int claimed = 0, trulyHidden = 0, tested = 0;

        for (int world = 0; world < 160; world++) {
            final Blocks blocks = Blocks.random(rng);
            for (int view = 0; view < 6; view++) {
                final double ex = rng.nextDouble() * 32, ey = rng.nextDouble() * 32, ez = rng.nextDouble() * 32;
                if (blocks.at((int) ex, (int) ey, (int) ez)) continue;
                final Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(30 + rng.nextInt(80)), 1 + rng.nextFloat() * 1.6f, 0.05f, 400);
                // View bobbing and third person put a translation and a roll in front of the look rotation.
                final Matrix4f modelView = new Matrix4f()
                    .translate(rng.nextFloat() * 0.1f, rng.nextFloat() * 0.1f, 0).rotateZ(rng.nextFloat() * 0.05f)
                    .rotateX((rng.nextFloat() - 0.5f) * 3.1f).rotateY(rng.nextFloat() * 6.3f)
                    .translate((float) -ex, (float) -ey, (float) -ez);
                final Matrix4f clip = projection.mul(modelView, new Matrix4f());
                assertTrue(buffer.begin(modelView, projection, WIDTH, HEIGHT));
                final double vx = buffer.eye(0), vy = buffer.eye(1), vz = buffer.eye(2);
                if (blocks.at((int) Math.floor(vx), (int) Math.floor(vy), (int) Math.floor(vz))) continue;
                blocks.drawInto(buffer);

                for (int i = 0; i < 250; i++) {
                    // Half are thin slivers over a wall, where only an exact depth tells them apart.
                    final double margin = rng.nextBoolean() ? rng.nextDouble() * 0.5 : 0.002;
                    final int x = rng.nextInt(32), y = rng.nextInt(32), z = rng.nextInt(32);
                    final boolean hidden = buffer.hidden(x - margin, y - margin, z - margin, x + 1 + margin, y + 1 + margin, z + 1 + margin);
                    boolean seen = false, onScreen = false;
                    for (int s = 0; s < 120 && !seen; s++) {
                        final double size = 1 + 2 * margin;
                        double px = x - margin + rng.nextDouble() * size, py = y - margin + rng.nextDouble() * size, pz = z - margin + rng.nextDouble() * size;
                        // Half the samples on the faces, where a sliver shows first.
                        if ((s & 1) == 0) {
                            final double face = rng.nextBoolean() ? 1e-6 : size - 1e-6;
                            switch (rng.nextInt(3)) {
                                case 0 -> px = x - margin + face;
                                case 1 -> py = y - margin + face;
                                default -> pz = z - margin + face;
                            }
                        }
                        final Vector4f c = clip.transform(new Vector4f((float) px, (float) py, (float) pz, 1));
                        if (c.w < 0.05f || Math.abs(c.x) > c.w || Math.abs(c.y) > c.w) continue;
                        onScreen = true;
                        seen = blocks.clear(vx, vy, vz, px, py, pz);
                        if (seen && hidden) fail("world " + world + " view " + view + ": box at " + x + "," + y + "," + z + " margin " + margin + " is visible at " + px + "," + py + "," + pz);
                    }
                    if (!onScreen) continue;
                    tested++;
                    if (!seen) trulyHidden++;
                    if (hidden) claimed++;
                }
            }
        }
        System.out.printf("tested %d, hidden by sampling %d, claimed hidden %d (%.0f%%)%n", tested, trulyHidden, claimed, 100.0 * claimed / trulyHidden);
        assertTrue(claimed > trulyHidden / 2, "finds too little: " + claimed + " of " + trulyHidden);
    }

    @Test
    void boxesOnlyCoverSolidBlocks() {
        final Random rng = new Random(11);
        for (int i = 0; i < 200; i++) {
            final Blocks blocks = Blocks.random(rng);
            for (int box : blocks.section(1, 0, 1)) {
                for (int y = SectionOccluders.min(box, 1); y < SectionOccluders.max(box, 1); y++) {
                    for (int z = SectionOccluders.min(box, 2); z < SectionOccluders.max(box, 2); z++) {
                        for (int x = SectionOccluders.min(box, 0); x < SectionOccluders.max(box, 0); x++) {
                            assertTrue(blocks.at(16 + x, y, 16 + z), "box covers an empty cell");
                        }
                    }
                }
            }
        }
    }

    private static OcclusionBuffer lookingNorthFrom(double x, double y, double z) {
        final OcclusionBuffer buffer = new OcclusionBuffer();
        assertTrue(buffer.begin(new Matrix4f().translate((float) -x, (float) -y, (float) -z),
            new Matrix4f().perspective((float) Math.toRadians(70), 2.39f, 0.05f, 400), WIDTH, HEIGHT));
        return buffer;
    }

    @Test
    void wallAcrossASectionBorderHasNoSeam() {
        final Blocks blocks = new Blocks();
        blocks.fill(0, 0, 10, 32, 32, 11, true);
        final OcclusionBuffer buffer = lookingNorthFrom(16, 16, 25);
        blocks.drawInto(buffer);
        for (int x = 8; x < 24; x++) {
            for (int y = 10; y < 22; y++) assertTrue(buffer.hidden(x, y, 5, x + 1, y + 1, 6), "seen through the wall at " + x + "," + y);
        }
        assertFalse(buffer.hidden(16, 16, 12, 17, 17, 13), "in front of the wall");
    }

    /** A block on the border is broken and only its own section has been uploaded: the neighbour must not fill the hole. */
    @Test
    void holeInABorderWallIsSeenAtOnce() {
        final Blocks blocks = new Blocks();
        blocks.fill(0, 0, 10, 32, 32, 11, true);
        blocks.set(16, 8, 10, false);
        final OcclusionBuffer buffer = lookingNorthFrom(16.5, 8.5, 14);
        blocks.drawInto(buffer);
        assertFalse(buffer.hidden(15.75, 7.75, 6.75, 17.25, 9.25, 8.25));
    }

    @Test
    void boxesReachExactlyOneBlockIntoEveryNeighbour() {
        // Every cell of the 3x3x3 sections is solid except one touching cell, so a box covering it means a wrong offset.
        for (int i = 0; i < 27; i++) {
            final int dx = i % 3 - 1, dy = i / 3 % 3 - 1, dz = i / 9 - 1;
            if (dx == 0 && dy == 0 && dz == 0) continue;
            final int cx = dx < 0 ? -1 : dx > 0 ? 16 : 5, cy = dy < 0 ? -1 : dy > 0 ? 16 : 6, cz = dz < 0 ? -1 : dz > 0 ? 16 : 7;
            final SectionOccluders occluders = new SectionOccluders();
            for (int j = 0; j < 27; j++) {
                final short[] rows = new short[256];
                java.util.Arrays.fill(rows, (short) -1);
                if (j == i) rows[SectionOccluders.rowIndex(cy & 15, cz & 15)] &= (short) ~(1 << (cx & 15));
                occluders.load(j % 3 - 1, j / 3 % 3 - 1, j / 9 - 1, rows);
            }
            boolean reaches = false;
            for (int box : occluders.build()) {
                boolean covers = true;
                final int[] cell = {cx, cy, cz};
                for (int a = 0; a < 3; a++) {
                    covers &= SectionOccluders.min(box, a) <= cell[a] && cell[a] < SectionOccluders.max(box, a);
                    reaches |= SectionOccluders.min(box, a) == -1;
                }
                assertFalse(covers, "covers the open cell " + cx + "," + cy + "," + cz);
            }
            assertTrue(reaches);
        }
    }

    @Test
    void labelOnAWallIsSeen() {
        final Blocks blocks = new Blocks();
        blocks.fill(0, 0, 10, 32, 32, 11, true);
        final OcclusionBuffer buffer = lookingNorthFrom(16, 16, 25);
        blocks.drawInto(buffer);
        assertFalse(buffer.hidden(16 - 0.1, 16 - 0.1, 10 - 0.1, 17.1, 17.1, 11.1), "a block in the wall itself");
    }

    @Test
    void floorUnderTheCameraHidesWhatIsBelowIt() {
        final Blocks blocks = new Blocks();
        blocks.fill(0, 7, 0, 32, 8, 32, true);
        final OcclusionBuffer buffer = lookingNorthFrom(16, 9.62, 25);
        blocks.drawInto(buffer);
        assertTrue(buffer.hidden(15, 3, 12, 16, 4, 13), "the floor reaches behind the camera and must still count");
        assertFalse(buffer.hidden(15, 8, 12, 16, 9, 13), "standing on the floor");
    }

    @Test
    void refusesAViewWithoutPerspective() {
        assertFalse(new OcclusionBuffer().begin(new Matrix4f(), new Matrix4f().ortho(-10, 10, -10, 10, 0, 100), WIDTH, HEIGHT));
    }

    /** A change matters to a neighbour exactly when it changes what that neighbour loads. */
    @Test
    void knowsWhichNeighboursAChangeReaches() {
        final Random rng = new Random(3);
        for (int n = 0; n < 2000; n++) {
            final short[] before = new short[256], after = new short[256];
            final int x = rng.nextInt(4) * 5, y = rng.nextInt(4) * 5, z = rng.nextInt(4) * 5;
            after[SectionOccluders.rowIndex(y, z)] = (short) (1 << x);
            for (int i = 0; i < 27; i++) {
                final int dx = i % 3 - 1, dy = i / 3 % 3 - 1, dz = i / 9 - 1;
                final boolean touches = (dx == 0 || x == (dx < 0 ? 0 : 15)) && (dy == 0 || y == (dy < 0 ? 0 : 15)) && (dz == 0 || z == (dz < 0 ? 0 : 15));
                assertEquals(!touches, SectionOccluders.sameTouching(dx, dy, dz, before, after));
                assertEquals(!touches, SectionOccluders.sameTouching(dx, dy, dz, null, after));
            }
        }
    }

    @Test
    void packsTheFullRange() {
        final Blocks blocks = new Blocks();
        blocks.fill(0, 0, 0, 32, 32, 32, true);
        final int[] boxes = blocks.section(1, 1, 1);
        assertEquals(1, boxes.length);
        assertEquals(-1, SectionOccluders.min(boxes[0], 0));
        assertEquals(16, SectionOccluders.max(boxes[0], 2));
    }
}
