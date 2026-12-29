package com.gtnewhorizons.angelica.mixins.late.client.storagedrawers;

import com.gtnewhorizons.angelica.rendering.tebake.BakedTileEntity;
import com.gtnewhorizons.angelica.rendering.tebake.TeBaking;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.minecraftforge.common.util.ForgeDirection;

/** Leaves out the slots the chunk mesh already shows, and the amounts while they are hidden. */
@Pseudo
@Mixin(targets = "com.jaquadro.minecraft.storagedrawers.client.renderer.TileEntityDrawersRenderer", remap = false)
public abstract class MixinTileEntityDrawersRenderer_Baking {

    @Inject(method = "renderFastItem(Lnet/minecraft/item/ItemStack;Lcom/jaquadro/minecraft/storagedrawers/block/tile/TileEntityDrawers;ILnet/minecraftforge/common/util/ForgeDirection;FF)V", at = @At("HEAD"), cancellable = true)
    private void angelica$skipMeshedSlot(ItemStack stack, @Coerce Object tile, int slot, ForgeDirection side, float depth, float partialTicks, CallbackInfo ci) {
        if (tile instanceof BakedTileEntity baked && (baked.angelica$meshed() >> slot & 1) != 0) ci.cancel();
    }

    @Inject(method = "drawDrawerTexts(Lcom/jaquadro/minecraft/storagedrawers/block/tile/TileEntityDrawers;ILnet/minecraftforge/common/util/ForgeDirection;FF)V", at = @At("HEAD"), cancellable = true)
    private void angelica$hideAmount(CallbackInfo ci) {
        if (TeBaking.hidesAmounts()) ci.cancel();
    }
}
