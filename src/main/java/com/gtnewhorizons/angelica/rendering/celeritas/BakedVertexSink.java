package com.gtnewhorizons.angelica.rendering.celeritas;

/** Tessellator that takes and gives back finished vertices while a chunk section is being meshed. */
public interface BakedVertexSink {

    /** Adds vertices in the tessellator's own layout, eight ints each, without shader material overrides. */
    void angelica$appendVertices(int[] vertices);

    /** Drops every vertex after the first {@code vertexCount}. */
    void angelica$truncate(int vertexCount);
}
