package com.gtnewhorizons.angelica.mixins.late.client.storagedrawers;

import com.gtnewhorizons.angelica.rendering.tebake.BakeSnapshot;
import com.gtnewhorizons.angelica.rendering.tebake.BakedTileEntity;
import com.gtnewhorizons.angelica.rendering.tebake.StorageDrawersBaker;
import com.gtnewhorizons.angelica.rendering.tebake.TeBaking;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.play.server.S35PacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps the snapshot of what the drawer shows, and which slots the mesh on screen already contains. */
@Pseudo
@Mixin(targets = "com.jaquadro.minecraft.storagedrawers.block.tile.TileEntityDrawers", remap = false)
public abstract class MixinTileEntityDrawers_Baking implements BakedTileEntity {
    @Unique
    private volatile BakeSnapshot angelica$snapshot;
    @Unique
    private int angelica$meshed;

    @Unique
    private long angelica$fillBefore;

    @Inject(method = "clientUpdateCount(II)V", at = @At("HEAD"))
    private void angelica$rememberFill(CallbackInfo ci) {
        angelica$fillBefore = TeBaking.fillBefore((TileEntity) (Object) this);
    }

    /** A status upgrade's lamp or bar is part of the block, but most single items do not move it. */
    @WrapWithCondition(method = "clientUpdateCount(II)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;func_147479_m(III)V"))
    private boolean angelica$onlyWhenVisible(World world, int x, int y, int z) {
        return TeBaking.fillLooksDifferent((TileEntity) (Object) this, angelica$fillBefore);
    }

    @Unique
    private NBTTagCompound angelica$lastPacket, angelica$beforePacket;

    @Inject(method = "onDataPacket", at = @At("HEAD"))
    private void angelica$rememberBeforePacket(CallbackInfo ci) {
        if (!TeBaking.bakesStorage()) return;
        final TileEntity self = (TileEntity) (Object) this;
        angelica$fillBefore = TeBaking.fillBefore(self);
        final NBTTagCompound tag = new NBTTagCompound();
        self.writeToNBT(tag);
        angelica$beforePacket = StorageDrawersBaker.withoutAmounts(tag);
    }

    @WrapWithCondition(method = "onDataPacket", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;func_147479_m(III)V"))
    private boolean angelica$onlyWhenPacketIsVisible(World world, int x, int y, int z, @Local(argsOnly = true) S35PacketUpdateTileEntity packet) {
        final NBTTagCompound last = angelica$lastPacket, before = angelica$beforePacket;
        angelica$beforePacket = null;
        angelica$lastPacket = TeBaking.bakesStorage() ? StorageDrawersBaker.withoutAmounts(packet.func_148857_g()) : null;
        return TeBaking.packetLooksDifferent((TileEntity) (Object) this, last, before, angelica$lastPacket, angelica$fillBefore);
    }

    @Override
    public BakeSnapshot angelica$bake() {
        return StorageDrawersBaker.bake((TileEntity) (Object) this);
    }

    @Override
    public BakeSnapshot angelica$snapshot() {
        return angelica$snapshot;
    }

    @Override
    public void angelica$publish(BakeSnapshot snapshot) {
        angelica$snapshot = snapshot;
    }

    @Override
    public int angelica$meshed() {
        return angelica$meshed;
    }

    @Override
    public boolean angelica$leavesList() {
        return true;
    }

    @Override
    public void angelica$applySectionResult(int prepared) {
        angelica$meshed = prepared;
    }

    @Override
    public boolean angelica$drawBuilt(double x, double y, double z) {
        return (angelica$meshed & BakeSnapshot.COMPLETE) != 0;
    }
}
