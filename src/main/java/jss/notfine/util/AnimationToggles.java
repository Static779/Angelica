package jss.notfine.util;

import jss.notfine.core.Settings;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/**
 * Decides whether an animated sprite may advance a frame, from the Extras page toggles.
 * Only the vanilla icon names are matched, so mod textures follow the "All Animations" toggle alone.
 */
public final class AnimationToggles {

    // Start enabled so callers that run before the first refresh (or without the animation mixins) filter nothing.
    private static boolean all = true, water = true, lava = true, fire = true, portal = true;

    private AnimationToggles() {}

    /** Read the toggles once per animation tick instead of once per sprite. */
    public static void refresh() {
        all = Settings.ANIMATIONS_ALL.isEnabled();
        water = Settings.ANIMATIONS_WATER.isEnabled();
        lava = Settings.ANIMATIONS_LAVA.isEnabled();
        fire = Settings.ANIMATIONS_FIRE.isEnabled();
        portal = Settings.ANIMATIONS_PORTAL.isEnabled();
    }

    /** True when every toggle is on, so callers can skip the per-sprite check. */
    public static boolean allEnabled() {
        return all && water && lava && fire && portal;
    }

    public static boolean shouldAnimate(TextureAtlasSprite sprite) {
        if (!all) {
            return false;
        }
        final String name = sprite.getIconName();
        if (name == null) {
            return true;
        }
        return switch (name) {
            case "water_still", "water_flow" -> water;
            case "lava_still", "lava_flow" -> lava;
            case "fire_layer_0", "fire_layer_1" -> fire;
            case "portal" -> portal;
            default -> true;
        };
    }
}
