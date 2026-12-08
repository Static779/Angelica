package com.gtnewhorizons.angelica.client.gui;

import com.google.common.collect.ImmutableList;
import jss.notfine.core.Settings;
import me.jellysquid.mods.sodium.client.gui.options.OptionGroup;
import me.jellysquid.mods.sodium.client.gui.options.OptionPage;
import net.minecraft.client.resources.I18n;

/**
 * Sodium Extra style toggles (GTNewHorizons/Angelica#938). Every option defaults to vanilla behaviour.
 */
public class ExtrasOptionPages {

    public static OptionPage extras() {
        return new OptionPage(I18n.format("options.angelica.extras.page"), ImmutableList.of(
            OptionGroup.createBuilder()
                .add(Settings.ANIMATIONS_ALL.option)
                .add(Settings.ANIMATIONS_WATER.option)
                .add(Settings.ANIMATIONS_LAVA.option)
                .add(Settings.ANIMATIONS_FIRE.option)
                .add(Settings.ANIMATIONS_PORTAL.option)
                .build(),
            OptionGroup.createBuilder()
                .add(Settings.PARTICLES_RAIN_SPLASH.option)
                .add(Settings.PARTICLES_BLOCK_BREAK.option)
                .add(Settings.PARTICLES_BLOCK_HIT.option)
                .build(),
            OptionGroup.createBuilder()
                .add(Settings.RENDER_ITEM_FRAMES.option)
                .add(Settings.RENDER_PAINTINGS.option)
                .add(Settings.RENDER_BEACON_BEAMS.option)
                .add(Settings.RENDER_ENCHANTING_BOOK.option)
                .add(Settings.RENDER_PLAYER_NAME_TAGS.option)
                .build(),
            OptionGroup.createBuilder()
                .add(Settings.OVERLAY_FPS_CORNER.option)
                .add(Settings.ACHIEVEMENT_POPUPS.option)
                .build()
        ));
    }
}
