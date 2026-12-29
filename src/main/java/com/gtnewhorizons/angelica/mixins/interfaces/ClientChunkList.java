package com.gtnewhorizons.angelica.mixins.interfaces;

import net.minecraft.world.chunk.Chunk;

import java.util.List;

public interface ClientChunkList {
    /** Every chunk the client has loaded. Client thread only. */
    List<Chunk> angelica$loadedChunks();
}
