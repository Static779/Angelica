package com.gtnewhorizons.angelica.rendering.celeritas;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TerrainDepthPrepassFadeTest {

    @AfterEach
    void off() {
        TerrainDepthPrepass.setPhase(TerrainDepthPrepass.OFF);
    }

    @Test
    void depthAndColourFadeWithTheSameTime() {
        TerrainDepthPrepass.setPhase(TerrainDepthPrepass.DEPTH_ONLY);
        assertEquals(100, TerrainDepthPrepass.fadeTime(100, 7));
        TerrainDepthPrepass.setPhase(TerrainDepthPrepass.COLOR);
        assertEquals(100, TerrainDepthPrepass.fadeTime(250, 7));
        assertEquals(300, TerrainDepthPrepass.fadeTime(300, 8));
    }

    @Test
    void aSingleDrawKeepsItsOwnTime() {
        assertEquals(1, TerrainDepthPrepass.fadeTime(1, 9));
        assertEquals(2, TerrainDepthPrepass.fadeTime(2, 9));
    }
}
