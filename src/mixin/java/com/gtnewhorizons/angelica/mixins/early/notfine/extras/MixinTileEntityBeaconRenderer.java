package com.gtnewhorizons.angelica.mixins.early.notfine.extras;

import jss.notfine.core.Settings;
import net.minecraft.client.renderer.tileentity.TileEntityBeaconRenderer;
import net.minecraft.tileentity.TileEntityBeacon;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The vanilla beacon renderer only draws the beam; the beacon block itself is drawn with the terrain. */
@Mixin(TileEntityBeaconRenderer.class)
public abstract class MixinTileEntityBeaconRenderer {

    @Inject(method = "renderTileEntityAt(Lnet/minecraft/tileentity/TileEntityBeacon;DDDF)V", at = @At("HEAD"), cancellable = true)
    private void notfine$toggleBeaconBeams(TileEntityBeacon beacon, double x, double y, double z, float partialTicks, CallbackInfo ci) {
        if (!Settings.RENDER_BEACON_BEAMS.isEnabled()) {
            ci.cancel();
        }
    }
}
