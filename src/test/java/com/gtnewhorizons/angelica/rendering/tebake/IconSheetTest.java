package com.gtnewhorizons.angelica.rendering.tebake;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class IconSheetTest {
    private static final int WHITE = 0xFFFFFF;

    /** ABGR, as read back from the atlas. */
    private static int px(int a, int r, int g, int b) {
        return a << 24 | b << 16 | g << 8 | r;
    }

    private static int[] compose(int size, int[] tints, int[]... layers) {
        final int[] widths = new int[layers.length];
        for (int i = 0; i < layers.length; i++) widths[i] = (int) Math.sqrt(layers[i].length);
        return IconSheet.compose(layers, widths, tints, size);
    }

    @Test
    void tintsTheBottomLayer() {
        assertArrayEquals(new int[] {px(255, 200, 50, 0)}, compose(1, new int[] {0xFF8000}, new int[] {px(255, 200, 100, 80)}));
    }

    @Test
    void mixesASoftHighlightWithWhatIsBelow() {
        assertArrayEquals(new int[] {px(255, 151, 101, 101)},
            compose(1, new int[] {WHITE, WHITE}, new int[] {px(255, 100, 0, 0)}, new int[] {px(101, 228, 255, 255)}));
    }

    @Test
    void dropsWhatTheRendererDrops() {
        assertArrayEquals(new int[] {0, px(255, 9, 9, 9), 0, 0}, compose(2, new int[] {WHITE, WHITE},
            new int[] {0, px(255, 9, 9, 9), px(25, 255, 255, 255), 0}, new int[] {0, px(25, 255, 255, 255), 0, 0}));
    }

    @Test
    void refusesAnIconYouCanSeeThrough() {
        assertNull(compose(1, new int[] {WHITE}, new int[] {px(128, 1, 2, 3)}));
        assertNull(compose(2, new int[] {WHITE, WHITE}, new int[] {px(255, 1, 1, 1), 0, 0, 0}, new int[] {0, px(200, 1, 1, 1), 0, 0}));
    }

    @Test
    void stretchesASmallerLayer() {
        final int red = px(255, 255, 0, 0), blue = px(255, 0, 0, 255);
        assertArrayEquals(new int[] {red, red, red, blue}, compose(2, new int[] {WHITE, WHITE}, new int[] {red}, new int[] {0, 0, 0, blue}));
        assertNotNull(compose(4, new int[] {WHITE, WHITE}, new int[] {red, red, red, red}, new int[16]));
    }
}
