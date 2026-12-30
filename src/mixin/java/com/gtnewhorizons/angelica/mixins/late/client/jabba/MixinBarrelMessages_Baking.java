package com.gtnewhorizons.angelica.mixins.late.client.jabba;

import com.gtnewhorizons.angelica.rendering.tebake.TeBaking;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.tileentity.TileEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The two messages that can change a barrel's item without asking for a new mesh, because the renderer used to look
 * every frame. The first arrives for every amount as well; only a different item leads to a rebuild.
 */
@Pseudo
@Mixin(targets = {"mcp.mobius.betterbarrels.network.Message0x01ContentUpdate", "mcp.mobius.betterbarrels.network.Message0x06FullStorage"}, remap = false)
public abstract class MixinBarrelMessages_Baking {
    @ModifyExpressionValue(method = "channelRead0*", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/WorldClient;getTileEntity(III)Lnet/minecraft/tileentity/TileEntity;", remap = true))
    private TileEntity angelica$rememberBarrel(TileEntity te, @Share("barrel") LocalRef<TileEntity> barrel) {
        barrel.set(te);
        return te;
    }

    @Inject(method = "channelRead0*", at = @At("RETURN"))
    private void angelica$itemMayHaveChanged(CallbackInfo ci, @Share("barrel") LocalRef<TileEntity> barrel) {
        final TileEntity te = barrel.get();
        if (te != null) TeBaking.itemMayHaveChanged(te);
    }
}
