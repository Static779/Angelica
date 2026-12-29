package com.gtnewhorizons.angelica.rendering.tebake;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.util.Arrays;

/**
 * Finished quads for one tile entity, relative to its block. Built on the client thread and never changed afterwards;
 * the mesh worker only copies them.
 */
public final class BakedQuads {
    /** x, y, z, u, v for each of the four corners. */
    public static final int FLOATS_PER_QUAD = 20;
    public static final BakedQuads EMPTY = new BakedQuads(0);

    final float[] vertices;
    /** ABGR, one per quad. */
    final int[] colors;
    final TextureAtlasSprite[] sprites;
    final boolean[] itemsAtlas;
    /** Direction the quad faces, as a Forge ordinal. Its light comes from the block on that side. */
    final byte[] sides;
    private int count;

    BakedQuads(int capacity) {
        vertices = new float[capacity * FLOATS_PER_QUAD];
        colors = new int[capacity];
        sprites = new TextureAtlasSprite[capacity];
        itemsAtlas = new boolean[capacity];
        sides = new byte[capacity];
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

    public TextureAtlasSprite sprite(int quad) {
        return sprites[quad];
    }

    public boolean usesItemsAtlas(int quad) {
        return itemsAtlas[quad];
    }

    public int side(int quad) {
        return sides[quad];
    }

    /** Adds the quad whose twenty floats were just written at {@link #cursor()}. */
    void commit(TextureAtlasSprite sprite, boolean fromItems, int abgr, int side) {
        sprites[count] = sprite;
        itemsAtlas[count] = fromItems;
        colors[count] = abgr;
        sides[count] = (byte) side;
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
            if (colors[i] != other.colors[i] || sides[i] != other.sides[i] || itemsAtlas[i] != other.itemsAtlas[i]
                || sprites[i] != other.sprites[i]) return false;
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
