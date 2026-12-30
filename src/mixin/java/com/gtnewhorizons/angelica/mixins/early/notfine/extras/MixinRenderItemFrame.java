package com.gtnewhorizons.angelica.mixins.early.notfine.extras;

import jss.notfine.core.Settings;
import net.minecraft.client.renderer.tileentity.RenderItemFrame;
import net.minecraft.entity.item.EntityItemFrame;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(RenderItemFrame.class)
public abstract class MixinRenderItemFrame {

    @Inject(method = "doRender(Lnet/minecraft/entity/item/EntityItemFrame;DDDFF)V", at = @At("HEAD"), cancellable = true)
    private void notfine$toggleItemFrames(EntityItemFrame frame, double x, double y, double z, float yaw, float partialTicks, CallbackInfo ci) {
        if (!Settings.RENDER_ITEM_FRAMES.isEnabled()) {
            ci.cancel();
        }
    }
}
