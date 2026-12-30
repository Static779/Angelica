package com.gtnewhorizons.angelica.mixins.late.client.storagedrawers;

import com.gtnewhorizons.angelica.rendering.tebake.TeBaking;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalLongRef;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A click changes the drawer on the client at once: the item without asking for a new mesh, and the amount with asking
 * for one. The other way round is right.
 */
@Pseudo
@Mixin(targets = "com.jaquadro.minecraft.storagedrawers.block.BlockDrawers", remap = false)
public abstract class MixinBlockDrawers_Baking {

    @Inject(method = {"onBlockActivated", "func_149727_a"}, at = @At("HEAD"))
    private void angelica$rememberFill(CallbackInfoReturnable<Boolean> cir, @Local(argsOnly = true) World world, @Local(argsOnly = true, ordinal = 0) int x, @Local(argsOnly = true, ordinal = 1) int y, @Local(argsOnly = true, ordinal = 2) int z, @Share("fill") LocalLongRef fill) {
        final TileEntity te = world.isRemote ? world.getTileEntity(x, y, z) : null;
        if (te != null) fill.set(TeBaking.fillBefore(te));
    }

    /** The second mark is the one after putting items in; the first follows an upgrade. */
    @WrapWithCondition(method = {"onBlockActivated", "func_149727_a"}, at = @At(value = "INVOKE", ordinal = 1, remap = true, target = "Lnet/minecraft/world/World;markBlockForUpdate(III)V"))
    private boolean angelica$onlyWhenVisible(World world, int x, int y, int z, @Share("fill") LocalLongRef fill) {
        final TileEntity te = world.isRemote ? world.getTileEntity(x, y, z) : null;
        return te == null || TeBaking.fillLooksDifferent(te, fill.get());
    }

    @Inject(method = {"onBlockActivated", "func_149727_a"}, at = @At("RETURN"))
    private void angelica$itemMayHaveChanged(CallbackInfoReturnable<Boolean> cir, @Local(argsOnly = true) World world, @Local(argsOnly = true, ordinal = 0) int x, @Local(argsOnly = true, ordinal = 1) int y, @Local(argsOnly = true, ordinal = 2) int z) {
        if (!world.isRemote || !TeBaking.bakesStorage()) return;
        final TileEntity te = world.getTileEntity(x, y, z);
        if (te != null) TeBaking.itemMayHaveChanged(te);
    }
}
