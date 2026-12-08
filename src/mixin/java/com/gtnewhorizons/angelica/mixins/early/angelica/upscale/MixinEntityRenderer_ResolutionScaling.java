package com.gtnewhorizons.angelica.mixins.early.angelica.upscale;

import com.gtnewhorizons.angelica.rendering.upscale.ResolutionScaling;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Renders the world at the scaled resolution and upscales it before the HUD and GUI draw. */
@Mixin(EntityRenderer.class)
public class MixinEntityRenderer_ResolutionScaling {

    @WrapOperation(
        method = "updateCameraAndRender",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/EntityRenderer;renderWorld(FJ)V"))
    private void angelica$renderWorldScaled(EntityRenderer instance, float partialTicks, long finishTimeNano, Operation<Void> original) {
        final Minecraft mc = Minecraft.getMinecraft();
        ResolutionScaling.beginWorldRender(mc);
        try {
            original.call(instance, partialTicks, finishTimeNano);
        } finally {
            ResolutionScaling.endWorldRender(mc, partialTicks);
        }
    }
}
