package com.gtnewhorizons.angelica.mixins.early.notfine.extras;

import jss.notfine.core.Settings;
import net.minecraft.client.gui.achievement.GuiAchievement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** func_146256_a queues "achievement get", func_146255_b queues the tutorial hint popup. */
@Mixin(GuiAchievement.class)
public abstract class MixinGuiAchievement {

    @Inject(method = {"func_146256_a", "func_146255_b"}, at = @At("HEAD"), cancellable = true)
    private void notfine$toggleAchievementPopups(CallbackInfo ci) {
        if (!Settings.ACHIEVEMENT_POPUPS.isEnabled()) {
            ci.cancel();
        }
    }
}
