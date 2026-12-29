package com.gtnewhorizons.angelica.mixins.late.client.storagedrawers;

import com.gtnewhorizons.angelica.rendering.tebake.BakeSnapshot;
import com.gtnewhorizons.angelica.rendering.tebake.BakedTileEntity;
import com.gtnewhorizons.angelica.rendering.tebake.StorageDrawersBaker;
import net.minecraft.tileentity.TileEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;

/** Keeps the snapshot of what the drawer shows, and which slots the mesh on screen already contains. */
@Pseudo
@Mixin(targets = "com.jaquadro.minecraft.storagedrawers.block.tile.TileEntityDrawers", remap = false)
public abstract class MixinTileEntityDrawers_Baking implements BakedTileEntity {
    @Unique
    private volatile BakeSnapshot angelica$snapshot;
    @Unique
    private int angelica$meshed;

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
