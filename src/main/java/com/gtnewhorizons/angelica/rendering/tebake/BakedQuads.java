package com.gtnewhorizons.angelica.rendering.tebake;

import net.minecraft.block.Block;

import java.util.Arrays;

/**
 * Finished quads for one tile entity, relative to its block, all with pictures from the {@link IconSheet}. Built on the client thread and never changed afterwards;
 * the mesh worker only copies them.
 */
public final class BakedQuads {
    /** x, y, z, u, v for each of the four corners. */
    public static final int FLOATS_PER_QUAD = 20;
    public static final BakedQuads EMPTY = new BakedQuads(0);

    final float[] vertices;
    /** ABGR, one per quad. */
    final int[] colors;
    /** Direction the quad faces, as a Forge ordinal. Its light comes from the block on that side. */
    final byte[] sides;
    /** The block a quad belongs to the icon of, or null where the icon is flat. See {@link BakedIcon#block()}. */
    final Block[] blocks;
    final int[] metas;
    private int count;

    BakedQuads(int capacity) {
        vertices = new float[capacity * FLOATS_PER_QUAD];
        colors = new int[capacity];
        sides = new byte[capacity];
        blocks = new Block[capacity];
        metas = new int[capacity];
    }

    public int count() {
        return count;
    }

    public float[] vertices() {
        return vertices;
    }

    public int color(int quad) {
        return colors[quad];
    }

    /** Whether the quad lies on, or just inside or outside, the side of the block it faces. */
    public boolean isAtFace(int quad) {
        final int side = sides[quad];
        final float at = vertices[quad * FLOATS_PER_QUAD + (side < 2 ? 1 : side < 4 ? 2 : 0)];
        return Math.abs(at - (side & 1)) < 0.25f;
    }

    public int side(int quad) {
        return sides[quad];
    }

    public Block block(int quad) {
        return blocks[quad];
    }

    public int meta(int quad) {
        return metas[quad];
    }

    /** Adds the quad whose twenty floats were just written at {@link #cursor()}. */
    void commit(int abgr, int side, Block block, int meta) {
        colors[count] = abgr;
        sides[count] = (byte) side;
        blocks[count] = block;
        metas[count] = meta;
        count++;
    }

    int cursor() {
        return count * FLOATS_PER_QUAD;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof BakedQuads other) || count != other.count) return false;
        for (int i = 0; i < count; i++) {
            if (colors[i] != other.colors[i] || sides[i] != other.sides[i] || blocks[i] != other.blocks[i] || metas[i] != other.metas[i]) return false;
        }
        for (int i = 0; i < count * FLOATS_PER_QUAD; i++) {
            if (Float.floatToIntBits(vertices[i]) != Float.floatToIntBits(other.vertices[i])) return false;
        }
        return true;
    }

    @Override
    public int hashCode() {
        return 31 * count + Arrays.hashCode(colors);
    }
}
