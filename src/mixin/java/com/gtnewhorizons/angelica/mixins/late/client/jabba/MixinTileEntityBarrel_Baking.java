package com.gtnewhorizons.angelica.mixins.late.client.jabba;

import com.gtnewhorizons.angelica.rendering.tebake.BakeSnapshot;
import com.gtnewhorizons.angelica.rendering.tebake.BakedTileEntity;
import com.gtnewhorizons.angelica.rendering.tebake.JabbaBaker;
import com.gtnewhorizons.angelica.rendering.tebake.TeBaking;
import net.minecraft.tileentity.TileEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;

/**
 * Keeps the snapshot of what the barrel shows and whether the mesh on screen contains it. Barrels stay on the render
 * lists: with a hammer or an upgrade in hand every one of them shows more than its item.
 */
@Pseudo
@Mixin(targets = "mcp.mobius.betterbarrels.common.blocks.TileEntityBarrel", remap = false)
public abstract class MixinTileEntityBarrel_Baking implements BakedTileEntity {
    @Unique
    private volatile BakeSnapshot angelica$snapshot;
    @Unique
    private int angelica$meshed;

    @Override
    public BakeSnapshot angelica$bake() {
        return JabbaBaker.bake((TileEntity) (Object) this);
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
        return false;
    }

    @Override
    public void angelica$applySectionResult(int prepared) {
        angelica$meshed = prepared;
    }

    @Override
    public boolean angelica$drawBuilt(double x, double y, double z) {
        return (angelica$meshed & BakeSnapshot.COMPLETE) != 0 && !TeBaking.barrelOverlayShown();
    }
}
