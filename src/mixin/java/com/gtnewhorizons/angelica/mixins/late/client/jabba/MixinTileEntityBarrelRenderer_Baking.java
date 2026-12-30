package com.gtnewhorizons.angelica.mixins.late.client.jabba;

import com.gtnewhorizons.angelica.rendering.tebake.BakedTileEntity;
import com.gtnewhorizons.angelica.rendering.tebake.TeBaking;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

/** Leaves out the item the chunk mesh already shows, and the amount while amounts are hidden. */
@Pseudo
@Mixin(targets = "mcp.mobius.betterbarrels.client.render.TileEntityBarrelRenderer", remap = false)
public abstract class MixinTileEntityBarrelRenderer_Baking {

    @WrapWithCondition(method = {"renderTileEntityAt", "func_147500_a"}, at = @At(value = "INVOKE", ordinal = 0,
        target = "Lmcp/mobius/betterbarrels/client/render/TileEntityBarrelRenderer;renderStackOnBlock(Lnet/minecraft/item/ItemStack;Lnet/minecraftforge/common/util/ForgeDirection;Lnet/minecraftforge/common/util/ForgeDirection;Lmcp/mobius/betterbarrels/common/blocks/logic/Coordinates;FDD)V"))
    private boolean angelica$skipMeshedItem(@Coerce Object renderer, ItemStack stack, ForgeDirection side, ForgeDirection orientation, @Coerce Object at, float size, double x, double y, @Local(argsOnly = true) TileEntity barrel) {
        return !(barrel instanceof BakedTileEntity baked) || (baked.angelica$meshed() & 1) == 0;
    }

    @WrapWithCondition(method = {"renderTileEntityAt", "func_147500_a"}, at = @At(value = "INVOKE", ordinal = 0,
        target = "Lmcp/mobius/betterbarrels/client/render/TileEntityBarrelRenderer;renderTextOnBlock(Ljava/lang/String;Lnet/minecraftforge/common/util/ForgeDirection;Lnet/minecraftforge/common/util/ForgeDirection;Lmcp/mobius/betterbarrels/common/blocks/logic/Coordinates;FDDIB)V"))
    private boolean angelica$hideAmount(@Coerce Object renderer, String text, ForgeDirection side, ForgeDirection orientation, @Coerce Object at, float size, double x, double y, int color, byte align) {
        return !TeBaking.hidesAmounts();
    }
}
