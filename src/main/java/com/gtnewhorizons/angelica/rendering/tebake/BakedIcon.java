package com.gtnewhorizons.angelica.rendering.tebake;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/**
 * What an item looks like when it is drawn flat on a surface, as plain data: a stack of pictures from the two texture
 * atlases, or the three visible sides of a block. Made on the client thread, never changed afterwards, so any
 * thread may read it.
 *
 * @param sheetUv where the finished pictures are on the {@link IconSheet}, one for a flat icon and one for each side of a
 *     block: least u and v, then greatest
 * @param refusal why the item cannot be baked, or null if it can
 */
public record BakedIcon(Layer[] layers, boolean cube, float[] sheetUv, String refusal) {

    /** Shade of the top, left and right side of a block icon, the way the inventory draws it. */
    static final float[] CUBE_SHADE = {1.0f, 0.64f, 0.43f};

    /** @param rgb tint, 0xRRGGBB */
    public record Layer(TextureAtlasSprite sprite, boolean itemsAtlas, int rgb) {}

    static BakedIcon flat(Layer... layers) {
        return new BakedIcon(layers, false, null, null);
    }

    /** @param sides top, left and right as seen on screen */
    static BakedIcon cube(Layer... sides) {
        return new BakedIcon(sides, true, null, null);
    }

    static BakedIcon refused(String why) {
        return new BakedIcon(new Layer[0], false, null, why);
    }

    BakedIcon placed(float[] uv) {
        return new BakedIcon(layers, cube, uv, refusal);
    }

    public boolean bakeable() {
        return refusal == null;
    }

    /** Whether two answers for the same item would draw the same pixels. */
    boolean looksLike(BakedIcon other) {
        if (cube != other.cube || bakeable() != other.bakeable() || layers.length != other.layers.length) return false;
        for (int i = 0; i < layers.length; i++) {
            if (!layers[i].equals(other.layers[i])) return false;
        }
        return true;
    }
}
