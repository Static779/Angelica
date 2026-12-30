package net.coderbot.iris.celeritas;

import com.gtnewhorizons.angelica.rendering.celeritas.AngelicaRenderPassConfiguration;
import org.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import org.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;

public enum IrisTerrainPass {
    SHADOW("shadow"),
    SHADOW_CUTOUT("shadow"),
    SHADOW_TRANSLUCENT("shadow_water"),
    GBUFFER_SOLID("gbuffers_terrain"),
    GBUFFER_CUTOUT("gbuffers_terrain_cutout"),
    GBUFFER_TRANSLUCENT("gbuffers_water"),
    /** Item icons baked into the chunk mesh, drawn with the program the pack has for the tile entities they belong to. */
    GBUFFER_ITEMS("gbuffers_block");

    public static final IrisTerrainPass[] VALUES = values();

    private final String name;

    IrisTerrainPass(String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }

    public boolean isShadow() {
        return this == SHADOW || this == SHADOW_CUTOUT || this == SHADOW_TRANSLUCENT;
    }

    public TerrainRenderPass toTerrainPass(RenderPassConfiguration<?> config) {
        return switch (this) {
            case SHADOW, GBUFFER_SOLID -> config.defaultSolidMaterial().pass;
            case SHADOW_CUTOUT, GBUFFER_CUTOUT -> config.defaultCutoutMippedMaterial().pass;
            case SHADOW_TRANSLUCENT, GBUFFER_TRANSLUCENT -> config.defaultTranslucentMaterial().pass;
            case GBUFFER_ITEMS -> AngelicaRenderPassConfiguration.ITEMS_PASS;
        };
    }

    public static IrisTerrainPass fromTerrainPass(TerrainRenderPass pass, boolean isShadow) {
        if (isShadow) {
            if (pass.isReverseOrder()) {
                return SHADOW_TRANSLUCENT;
            }
            return pass.supportsFragmentDiscard() ? SHADOW_CUTOUT : SHADOW;
        } else if (pass == AngelicaRenderPassConfiguration.ITEMS_PASS) {
            return GBUFFER_ITEMS;
        } else if (pass.isReverseOrder()) {
            return GBUFFER_TRANSLUCENT;
        } else if (pass.supportsFragmentDiscard()) {
            return GBUFFER_CUTOUT;
        } else {
            return GBUFFER_SOLID;
        }
    }
}
