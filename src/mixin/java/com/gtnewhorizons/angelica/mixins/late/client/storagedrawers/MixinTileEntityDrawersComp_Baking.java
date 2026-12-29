package com.gtnewhorizons.angelica.mixins.late.client.storagedrawers;

import com.gtnewhorizons.angelica.rendering.tebake.TeBaking;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A compacting drawer rebuilds its chunk section for every item that goes in or out. Its block shows which slots hold
 * something and which are full, and a fill bar with the right upgrade; when none of that changed, the rebuild would
 * give the same mesh and is left out.
 */
@Pseudo
@Mixin(targets = "com.jaquadro.minecraft.storagedrawers.block.tile.TileEntityDrawersComp", remap = false)
public abstract class MixinTileEntityDrawersComp_Baking {
    @Unique
    private long angelica$compactingFillBefore;

    @Inject(method = "clientUpdateCount(II)V", at = @At("HEAD"))
    private void angelica$rememberFill(CallbackInfo ci) {
        angelica$compactingFillBefore = TeBaking.fillBefore((TileEntity) (Object) this);
    }

    @WrapWithCondition(method = "clientUpdateCount(II)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;func_147479_m(III)V"))
    private boolean angelica$onlyWhenVisible(World world, int x, int y, int z) {
        return TeBaking.fillLooksDifferent((TileEntity) (Object) this, angelica$compactingFillBefore);
    }
}
