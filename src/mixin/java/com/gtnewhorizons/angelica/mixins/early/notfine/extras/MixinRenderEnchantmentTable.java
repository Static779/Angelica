package com.gtnewhorizons.angelica.mixins.early.notfine.extras;

import jss.notfine.core.Settings;
import net.minecraft.client.renderer.entity.RenderEnchantmentTable;
import net.minecraft.tileentity.TileEntityEnchantmentTable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** This renderer only draws the floating book; the table block is drawn with the terrain. */
@Mixin(RenderEnchantmentTable.class)
public abstract class MixinRenderEnchantmentTable {

    @Inject(method = "renderTileEntityAt(Lnet/minecraft/tileentity/TileEntityEnchantmentTable;DDDF)V", at = @At("HEAD"), cancellable = true)
    private void notfine$toggleEnchantingBook(TileEntityEnchantmentTable table, double x, double y, double z, float partialTicks, CallbackInfo ci) {
        if (!Settings.RENDER_ENCHANTING_BOOK.isEnabled()) {
            ci.cancel();
        }
    }
}
