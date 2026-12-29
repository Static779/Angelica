package com.gtnewhorizons.angelica.mixins.late.client.storagedrawers;

import com.gtnewhorizons.angelica.rendering.tebake.TeBaking;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A click changes the drawer on the client at once, without asking for a new mesh. */
@Pseudo
@Mixin(targets = "com.jaquadro.minecraft.storagedrawers.block.BlockDrawers", remap = false)
public abstract class MixinBlockDrawers_Baking {

    @Inject(method = {"onBlockActivated", "func_149727_a"}, at = @At("RETURN"))
    private void angelica$itemMayHaveChanged(CallbackInfoReturnable<Boolean> cir, @Local(argsOnly = true) World world, @Local(argsOnly = true, ordinal = 0) int x, @Local(argsOnly = true, ordinal = 1) int y, @Local(argsOnly = true, ordinal = 2) int z) {
        if (!world.isRemote || !TeBaking.bakesStorage()) return;
        final TileEntity te = world.getTileEntity(x, y, z);
        if (te != null) TeBaking.itemMayHaveChanged(te);
    }
}
