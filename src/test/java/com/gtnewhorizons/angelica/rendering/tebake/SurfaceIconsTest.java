package com.gtnewhorizons.angelica.rendering.tebake;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks the placing of icons against a plain re-run of the GL calls StorageDrawers and JABBA make. */
class SurfaceIconsTest {
    private static final float EPS = 1e-4f;
    private static final float RAD = (float) (Math.PI / 180);
    /** StorageDrawers' and JABBA's own table, degrees by Forge ordinal of the side. */
    private static final int[] SIDE_DEGREES = {0, 0, 0, 180, 270, 90};

    private static BakedQuads flat(Matrix4f place, int side) {
        final BakedQuads out = new BakedQuads(1);
        SurfaceIcons.add(out, BakedIcon.flat().placed(new float[] {.1f, .2f, .3f, .4f}), place, side);
        return out;
    }

    private static BakedQuads quadOf(net.minecraft.block.Block block, int meta) {
        final BakedQuads out = new BakedQuads(1);
        out.commit(-1, 3, block, meta);
        return out;
    }

    /** Two blocks can have the same picture and still be lit differently by a shader pack. */
    @Test
    void sameLookingIconsOfDifferentBlocksAreNotTheSame() {
        final net.minecraft.block.Block a = Reflect.allocate(net.minecraft.block.Block.class), b = Reflect.allocate(net.minecraft.block.Block.class);
        assertEquals(quadOf(a, 2), quadOf(a, 2));
        assertNotEquals(quadOf(a, 2), quadOf(b, 2));
        assertNotEquals(quadOf(a, 2), quadOf(a, 3));
        assertNotEquals(quadOf(a, 0), quadOf(null, 0));
    }

    private static float[] box(BakedQuads q) {
        final float[] b = {9, 9, 9, -9, -9, -9};
        for (int i = 0; i < 4; i++) {
            for (int a = 0; a < 3; a++) {
                b[a] = Math.min(b[a], q.vertices()[i * 5 + a]);
                b[a + 3] = Math.max(b[a + 3], q.vertices()[i * 5 + a]);
            }
        }
        return b;
    }

    private static Vector3f normal(float[] v, int at) {
        final Vector3f a = new Vector3f(v[at], v[at + 1], v[at + 2]), b = new Vector3f(v[at + 5], v[at + 6], v[at + 7]), c = new Vector3f(v[at + 10], v[at + 11], v[at + 12]);
        return b.sub(a, new Vector3f()).cross(c.sub(a, new Vector3f())).normalize();
    }

    @Test
    void aSingleDrawerFacingSouth() {
        assertArrayEquals(new float[] {.25f, .25f, .947f, .75f, .75f, .947f}, box(flat(SurfaceIcons.drawer(3, 0, 1, 0, 1, .0625f), 3)), EPS);
    }

    @Test
    void aHalfDrawerSitsInTheMiddle() {
        final BakedQuads full = flat(SurfaceIcons.drawer(3, 0, 1, 0, 1, .0625f), 3), half = flat(SurfaceIcons.drawer(3, 0, 1, 0, .5f, .0625f), 3);
        assertEquals(box(full)[2] - .5f, box(half)[2], EPS);
        assertTrue(full.isAtFace(0));
        assertTrue(!half.isAtFace(0));
    }

    @Test
    void slotsOfFourAreTopLeftBottomLeftTopRightBottomRight() {
        final float[][] centre = new float[4][];
        for (int slot = 0; slot < 4; slot++) {
            final float[] b = box(flat(SurfaceIcons.drawer(3, 0, 4, slot, 1, .0625f), 3));
            centre[slot] = new float[] {(b[0] + b[3]) / 2, (b[1] + b[4]) / 2};
            assertEquals(.25f, b[3] - b[0], EPS);
        }
        // Seen from the south, x grows to the right.
        assertTrue(centre[0][0] < .5f && centre[1][0] < .5f && centre[2][0] > .5f && centre[3][0] > .5f);
        assertTrue(centre[0][1] > .5f && centre[1][1] < .5f && centre[2][1] > .5f && centre[3][1] < .5f);
    }

    @Test
    void everyIconFacesOutIsUprightAndNotMirrored() {
        final Vector3f[] out = {new Vector3f(0, -1, 0), new Vector3f(0, 1, 0), new Vector3f(0, 0, -1), new Vector3f(0, 0, 1), new Vector3f(-1, 0, 0), new Vector3f(1, 0, 0)};
        for (int side = 0; side < 6; side++) {
            for (int kind = 0; kind < 2; kind++) {
                final BakedQuads q = flat(kind == 0 ? SurfaceIcons.drawer(side, 0, 1, 0, 1, .0625f) : SurfaceIcons.barrel(side, 3), side);
                final float[] v = q.vertices();
                assertEquals(1, normal(v, 0).dot(out[side]), 1e-3f, "winding of side " + side);
                // Directions in which u and v grow, from the corners' texture coordinates.
                final Vector3f right = new Vector3f(), down = new Vector3f();
                for (int i = 0; i < 4; i++) {
                    final Vector3f p = new Vector3f(v[i * 5], v[i * 5 + 1], v[i * 5 + 2]);
                    if (v[i * 5 + 3] > .2f) right.add(p); else right.sub(p);
                    if (v[i * 5 + 4] > .3f) down.add(p); else down.sub(p);
                }
                // For a viewer looking at the side, right x down points into the block.
                assertEquals(-1, right.normalize().cross(down.normalize(new Vector3f()), new Vector3f()).dot(out[side]), 1e-3f, "mirroring of side " + side);
                if (side > 1) assertEquals(-1, down.normalize().y, 1e-3f, "up on side " + side);
            }
        }
    }

    @Test
    void drawersMatchTheRenderersOwnCalls() {
        for (int side = 2; side < 6; side++) {
            for (int slots : new int[] {1, 2, 3, 4}) {
                for (int slot = 0; slot < slots; slot++) {
                    final float size = slots == 1 ? .5f : .25f;
                    final float x = slots == 4 ? new float[] {.25f, .25f, .75f, .75f}[slot] : slots == 3 ? new float[] {.5f, .25f, .75f}[slot] : .5f;
                    final float y = slots == 1 ? 8.25f : slots == 2 ? new float[] {10.25f, 2.25f}[slot]
                        : slots == 3 ? new float[] {9.75f, 2.25f, 2.25f}[slot] : new float[] {10.25f, 2.25f, 10.25f, 2.25f}[slot];
                    // alignRendering, then moveRendering(size, x * 16 - 8 * size, 12.25 - y, 1 - depth + trim - .005)
                    final Matrix4f gl = new Matrix4f().translate(.5f, .5f, .5f).rotateZ(180 * RAD).rotateY(SIDE_DEGREES[side] * RAD).translate(-.5f, -.5f, -.5f)
                        .translate(0, 0, .0625f - .005f).scale(1 / 16f, 1 / 16f, -.0001f).translate(x * 16 - 8 * size, 12.25f - y, 0).scale(size, size, 1);
                    final Vector3f want = gl.transformPosition(new Vector3f(3, 5, 0)), got = SurfaceIcons.drawer(side, 0, slots, slot, 1, .0625f).transformPosition(new Vector3f(3, 5, 0));
                    assertTrue(want.distance(got) < .0046f, side + "/" + slots + "/" + slot + " " + want + " " + got);
                }
            }
        }
    }

    @Test
    void barrelsMatchTheRenderersOwnCalls() {
        for (int side = 0; side < 6; side++) {
            for (int orientation = 2; orientation < 6; orientation++) {
                final Matrix4f gl = new Matrix4f().translate(.5f, .5f, .5f).rotateZ(180 * RAD).rotateY(SIDE_DEGREES[side < 2 ? orientation : side] * RAD);
                if (side == 0) gl.rotateX(90 * RAD);
                if (side == 1) gl.rotateX(270 * RAD);
                gl.translate(-.5f, -.5f, -.5f).translate(0, 0, -.001f).scale(1 / 256f, 1 / 256f, -.0001f).translate(65, side < 2 ? 64 : 75, 0).scale(8, 8, 1);
                final Vector3f want = gl.transformPosition(new Vector3f(3, 5, 0)), got = SurfaceIcons.barrel(side, orientation).transformPosition(new Vector3f(3, 5, 0));
                assertTrue(want.distance(got) < .0051f, side + "/" + orientation + " " + want + " " + got);
            }
        }
    }

    @Test
    void aBlockIconShowsItsTopAndTwoSidesInsideTheSlot() {
        assertEquals(1, SurfaceIcons.CUBE_SIDES[0]);
        assertTrue(SurfaceIcons.CUBE_SIDES[1] > 1 && SurfaceIcons.CUBE_SIDES[2] > 1);
        assertNotEquals(SurfaceIcons.CUBE_SIDES[1], SurfaceIcons.CUBE_SIDES[2]);
    }

    @Test
    void quadsCompareByValue() {
        final Matrix4f place = SurfaceIcons.drawer(3, 0, 1, 0, 1, .0625f);
        assertEquals(flat(place, 3), flat(place, 3));
        assertNotEquals(flat(place, 3), flat(SurfaceIcons.drawer(2, 0, 1, 0, 1, .0625f), 2));
    }
}
