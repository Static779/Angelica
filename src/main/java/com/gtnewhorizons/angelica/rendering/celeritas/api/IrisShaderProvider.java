package com.gtnewhorizons.angelica.rendering.celeritas.api;

import com.gtnewhorizons.angelica.rendering.celeritas.BlockRenderLayer;
import net.minecraft.block.Block;
import org.embeddedt.embeddium.impl.gl.shader.GlProgram;
import org.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import org.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

public interface IrisShaderProvider {

    boolean isShadersEnabled();

    boolean isShadowPass();

    boolean shouldUseFaceCulling();

    @Nullable GlProgram<ChunkShaderInterface> getShaderOverride(TerrainRenderPass pass);

    /** The pack's terrain program with a depth-only path added, or null when it can't have one (see {@link #getDepthPrepassRefusal}). */
    default @Nullable GlProgram<ChunkShaderInterface> getDepthPrepassOverride(TerrainRenderPass pass) {
        return null;
    }

    /** Why {@link #getDepthPrepassOverride} gave no program for this layer. */
    default @Nullable String getDepthPrepassRefusal(TerrainRenderPass pass) {
        return null;
    }

    /** Whether the cutout layer writes every colour target the solid layer writes, so solid blocks hidden behind it can go unlit. */
    default boolean cutoutCoversSolidTargets() {
        return false;
    }

    ChunkVertexType getVertexType(ChunkVertexType defaultType);

    void setRenderPassConfiguration(RenderPassConfiguration<?> configuration);

    /** Block render layer overrides from shader pack */
    @Nullable Map<Block, BlockRenderLayer> getBlockTypeIds();
}
