package com.gtnewhorizons.angelica.mixins.interfaces;

import net.minecraft.world.chunk.Chunk;

import java.util.Collection;

public interface ClientChunkList {
    /** Every chunk the client has loaded. Client thread only. */
    Collection<Chunk> angelica$loadedChunks();
}
