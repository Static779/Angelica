package com.gtnewhorizons.angelica.rendering.celeritas.iris;

public class BlockRenderContext {
    /**
     * Render types of quads in the baked item pass, read by EntityPatcher.patchBakedItemIds. A cube's block id is
     * that of the block it shows, a flat icon's is that of the block it is drawn on.
     */
    public static final short FLAT_ICON = 0, CUBE_ICON = 1;

    public int localPosX, localPosY, localPosZ;
    public short blockId = -1;
    public short renderType = -1;
    public byte lightValue;
    /** True while the quad wears another block's material through Iris.setShaderMaterialOverride (LittleTiles tiles).
     * Such geometry is smaller than its block space; shaders read it as mc_Entity.z = 1. */
    public boolean materialOverride;

    public void set(int localX, int localY, int localZ, short blockId, short renderType, byte lightValue) {
        this.localPosX = localX;
        this.localPosY = localY;
        this.localPosZ = localZ;
        this.blockId = blockId;
        this.renderType = renderType;
        this.lightValue = lightValue;
        this.materialOverride = false;
    }

    public void reset() {
        blockId = -1;
        renderType = -1;
        lightValue = 0;
        materialOverride = false;
    }
}
