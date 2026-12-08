package com.gtnewhorizons.angelica.mixins.early.notfine.extras;

import jss.notfine.core.Settings;
import net.minecraft.client.renderer.entity.RenderPainting;
import net.minecraft.entity.item.EntityPainting;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(RenderPainting.class)
public abstract class MixinRenderPainting {

    @Inject(method = "doRender(Lnet/minecraft/entity/item/EntityPainting;DDDFF)V", at = @At("HEAD"), cancellable = true)
    private void notfine$togglePaintings(EntityPainting painting, double x, double y, double z, float yaw, float partialTicks, CallbackInfo ci) {
        if (!Settings.RENDER_PAINTINGS.isEnabled()) {
            ci.cancel();
        }
    }
}
