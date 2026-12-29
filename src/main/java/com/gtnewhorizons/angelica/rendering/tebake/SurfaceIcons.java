package com.gtnewhorizons.angelica.rendering.tebake;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Where an item icon sits on a drawer or barrel, as vertex positions. The matrices repeat, step by step, what
 * StorageDrawers' and JABBA's renderers do with the GL matrix, except that the icon is flat and slightly further in
 * front: they hold it off the surface with a polygon offset, which a chunk mesh does not have.
 */
final class SurfaceIcons {
    private static final float RAD = (float) (Math.PI / 180);

    private static final float[] SLOT2_Y = {10.25f, 2.25f};
    private static final float[] SLOT3_X = {.5f, .25f, .75f}, SLOT3_Y = {9.75f, 2.25f, 2.25f};
    private static final float[] SLOT4_X = {.25f, .25f, .75f, .75f}, SLOT4_Y = {10.25f, 2.25f, 10.25f, 2.25f};
    /** Quarter turns about Y that bring a side to the front, by Forge ordinal. */
    private static final int[] TURNS = {0, 0, 0, 2, 3, 1};

    /** Distance in front of the drawer's panel. The renderer uses 0.005, too little for the depth buffer far away. */
    private static final float DRAWER_GAP = .0095f;
    /** Distance in front of the barrel. The renderer uses 0.001. */
    private static final float BARREL_GAP = .006f;

    /** Corners of a flat icon: x, y in icon pixels, then which end of u and v. */
    private static final float[][] FLAT = {{0, 16, 0, 1}, {16, 16, 1, 1}, {16, 0, 1, 0}, {0, 0, 0, 0}};

    private SurfaceIcons() {}

    /** Icon pixels (y down, 16 to a side) to block coordinates, for one slot of a drawer. */
    static Matrix4f drawer(int side, int rotation, int slots, int slot, float depth, float trim) {
        final Matrix4f m = new Matrix4f();
        int face = side;
        if (side < 2) {
            m.translate(.5f, .5f, .5f).rotateY(rotation * 90 * RAD).rotateX((side == 1 ? -90 : 90) * RAD).translate(-.5f, -.5f, -.5f);
            face = 3;
        }
        final float size = slots == 1 ? .5f : .25f;
        final float x = switch (slots) {
            case 3 -> SLOT3_X[slot];
            case 4 -> SLOT4_X[slot];
            default -> .5f;
        };
        final float y = switch (slots) {
            case 2 -> SLOT2_Y[slot];
            case 3 -> SLOT3_Y[slot];
            case 4 -> SLOT4_Y[slot];
            default -> 8.25f;
        };
        return m.translate(.5f, .5f, .5f).rotateZ(180 * RAD).rotateY(TURNS[face] * 90 * RAD).translate(-.5f, -.5f, -.5f)
            .translate(0, 0, 1 - depth + trim - DRAWER_GAP)
            .scale(1 / 16f, 1 / 16f, 1)
            .translate(x * 16 - 8 * size, 12.25f - y, 0)
            .scale(size, size, 1);
    }

    /** Icon pixels to block coordinates, for the label on one side of a JABBA barrel. */
    static Matrix4f barrel(int side, int orientation) {
        final int turns = side < 2 ? barrelTurns(orientation) : TURNS[side];
        final int tilt = side == 0 ? 1 : side == 1 ? 3 : 0;
        return new Matrix4f().translate(.5f, .5f, .5f).rotateZ(180 * RAD).rotateY(turns * 90 * RAD).rotateX(tilt * 90 * RAD)
            .translate(-.5f, -.5f, -.5f)
            .translate(0, 0, -BARREL_GAP)
            .scale(1 / 256f, 1 / 256f, 1)
            .translate(65, side < 2 ? 64 : 75, 0)
            .scale(8, 8, 1);
    }

    private static int barrelTurns(int orientation) {
        return orientation >= 0 && orientation < 6 ? TURNS[orientation] : 0;
    }

    static int quadsFor(BakedIcon icon) {
        return icon.cube() ? icon.layers().length : icon.sheetUv() != null ? 1 : 0;
    }

    static void add(BakedQuads out, BakedIcon icon, Matrix4f place, int side) {
        if (!icon.cube()) {
            final float[] uv = icon.sheetUv();
            if (uv != null) addQuad(out, null, uv[0], uv[1], uv[2], uv[3], 0xFFFFFFFF, FLAT, place, side);
            return;
        }
        for (int i = 0; i < icon.layers().length; i++) {
            final BakedIcon.Layer layer = icon.layers()[i];
            final TextureAtlasSprite sprite = layer.sprite();
            addQuad(out, sprite, sprite.getMinU(), sprite.getMinV(), sprite.getMaxU(), sprite.getMaxV(),
                abgr(layer.rgb(), BakedIcon.CUBE_SHADE[i]), CUBE[i], place, side);
        }
    }

    private static void addQuad(BakedQuads out, TextureAtlasSprite sprite, float minU, float minV, float maxU, float maxV, int abgr, float[][] corners, Matrix4f place, int side) {
        final Vector3f[] p = new Vector3f[4];
        for (int i = 0; i < 4; i++) p[i] = place.transformPosition(corners[i][0], corners[i][1], 0, new Vector3f());
        final Vector3f normal = new Vector3f(p[1]).sub(p[0]).cross(new Vector3f(p[2]).sub(p[0]));
        final boolean flip = normal.dot(SIDE[side]) < 0;

        int at = out.cursor();
        for (int i = 0; i < 4; i++) {
            final int c = flip ? 3 - i : i;
            out.vertices[at++] = p[c].x;
            out.vertices[at++] = p[c].y;
            out.vertices[at++] = p[c].z;
            out.vertices[at++] = corners[c][2] == 0 ? minU : maxU;
            out.vertices[at++] = corners[c][3] == 0 ? minV : maxV;
        }
        out.commit(sprite, sprite == null, abgr, side);
    }

    static int abgr(int rgb, float shade) {
        final int r = Math.round((rgb >> 16 & 255) * shade), g = Math.round((rgb >> 8 & 255) * shade), b = Math.round((rgb & 255) * shade);
        return 0xFF000000 | b << 16 | g << 8 | r;
    }

    private static final Vector3f[] SIDE = {
        new Vector3f(0, -1, 0), new Vector3f(0, 1, 0), new Vector3f(0, 0, -1),
        new Vector3f(0, 0, 1), new Vector3f(-1, 0, 0), new Vector3f(1, 0, 0)};

    /** Block sides (Forge ordinals) that show as the top, left and right of a block icon. */
    static final int[] CUBE_SIDES;
    private static final float[][][] CUBE = new float[3][][];

    /** The matrix RenderItem and both mods' copies of it use for a block in an inventory slot. */
    static Matrix4f inventoryBlock() {
        // renderItemIntoGUI turns by -90 about Y and renderBlockAsItem by 90, which cancel out.
        return new Matrix4f().translate(-2, 3, -3).scale(10).translate(1, .5f, 1).scale(1, 1, -1)
            .rotateX(210 * RAD).rotateY(45 * RAD).translate(-.5f, -.5f, -.5f);
    }

    /**
     * Corners of one block side in block coordinates with the picture RenderBlocks puts there: x, y, z, and which end
     * of u and v.
     */
    static float[][] blockFace(int side) {
        return switch (side) {
            case 0 -> new float[][] {{0, 0, 1, 0, 1}, {0, 0, 0, 0, 0}, {1, 0, 0, 1, 0}, {1, 0, 1, 1, 1}};
            case 1 -> new float[][] {{1, 1, 1, 1, 1}, {1, 1, 0, 1, 0}, {0, 1, 0, 0, 0}, {0, 1, 1, 0, 1}};
            case 2 -> new float[][] {{0, 1, 0, 1, 0}, {1, 1, 0, 0, 0}, {1, 0, 0, 0, 1}, {0, 0, 0, 1, 1}};
            case 3 -> new float[][] {{0, 1, 1, 0, 0}, {0, 0, 1, 0, 1}, {1, 0, 1, 1, 1}, {1, 1, 1, 1, 0}};
            case 4 -> new float[][] {{0, 1, 1, 1, 0}, {0, 1, 0, 0, 0}, {0, 0, 0, 0, 1}, {0, 0, 1, 1, 1}};
            default -> new float[][] {{1, 0, 1, 0, 1}, {1, 0, 0, 1, 1}, {1, 1, 0, 1, 0}, {1, 1, 1, 0, 0}};
        };
    }

    static {
        final Matrix4f m = inventoryBlock();
        final int[] sides = {-1, -1, -1};
        for (int side = 0; side < 6; side++) {
            // The icon's z axis is squashed and negated by the caller, so what the viewer sees has the largest z here.
            final Vector3f towards = m.transformDirection(new Vector3f(SIDE[side]));
            if (towards.z <= 0.01f) continue;
            final Vector3f middle = m.transformPosition(new Vector3f(SIDE[side]).mul(.5f).add(.5f, .5f, .5f));
            final int place = side < 2 ? 0 : middle.x < 8 ? 1 : 2;
            sides[place] = side;
            final float[][] face = blockFace(side);
            final float[][] flat = new float[4][];
            for (int i = 0; i < 4; i++) {
                final Vector3f p = m.transformPosition(new Vector3f(face[i][0], face[i][1], face[i][2]));
                flat[i] = new float[] {p.x, p.y, face[i][3], face[i][4]};
            }
            CUBE[place] = flat;
        }
        CUBE_SIDES = sides;
    }
}
