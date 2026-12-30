package com.gtnewhorizons.angelica.rendering.celeritas.iris;

import net.minecraft.block.Block;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;

public interface ContextAwareChunkVertexEncoder extends ChunkVertexEncoder {

    void prepareToRenderBlock(BlockRenderContext ctx, Block block, int metadata, short renderType, byte lightValue);

    void prepareToRenderFluid(BlockRenderContext ctx, Block block, int metadata, byte lightValue);

    /**
     * Gives the next quads the ids an item renderer has while it draws an icon on a tile entity.
     *
     * @param block the block that a cube icon shows, or for a flat icon the block it is drawn on
     */
    void prepareToRenderIcon(BlockRenderContext ctx, Block block, int metadata, boolean cube);

    void finishRenderingBlock();

    void setContext(BlockRenderContext ctx);
}
