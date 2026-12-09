package net.coderbot.iris.compat.dh;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TileMaterialLodBlocksTest {
    @Test
    void onlyArchitectureCraftShapesAreSwapped() {
        assertTrue(TileMaterialLodBlocks.isShapeBlock("ArchitectureCraft:shape_STATE_3"));
        assertTrue(TileMaterialLodBlocks.isShapeBlock("ArchitectureCraft:shapeSE:0"));
        assertTrue(TileMaterialLodBlocks.isShapeBlock("architecturecraft:shape"));
        assertFalse(TileMaterialLodBlocks.isShapeBlock("ArchitectureCraft:sawbench"));
        assertFalse(TileMaterialLodBlocks.isShapeBlock("minecraft:stone"));
        assertFalse(TileMaterialLodBlocks.isShapeBlock(null));
    }
}
