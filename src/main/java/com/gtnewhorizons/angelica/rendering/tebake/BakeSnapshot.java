package com.gtnewhorizons.angelica.rendering.tebake;

/**
 * Everything the mesh needs to know about one tile entity, taken on the client thread when it changed.
 *
 * @param mask which parts are in {@code quads} (bit per drawer slot; bit 0 for a barrel)
 * @param complete nothing is left for the tile entity's own renderer to draw
 * @param epoch {@link TeBaking#epoch()} when it was made. Texture coordinates of an older epoch are worthless.
 */
public record BakeSnapshot(BakedQuads quads, int mask, boolean complete, int epoch) {

    /** Set in a section result next to {@link #mask()} when the snapshot was complete. */
    public static final int COMPLETE = 1 << 30;

    /** Nothing of this tile entity can be baked for now, so its renderer keeps drawing all of it. */
    static BakeSnapshot nothing() {
        return new BakeSnapshot(BakedQuads.EMPTY, 0, false, TeBaking.epoch());
    }

    public int sectionResult() {
        return complete ? mask | COMPLETE : mask;
    }
}
