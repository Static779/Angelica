package com.gtnewhorizons.angelica.mixins.late.client.logisticspipes;

import com.gtnewhorizons.angelica.rendering.tebake.LogisticsPipeBaker;
import com.gtnewhorizons.angelica.rendering.tebake.MeshedPipeBody;
import logisticspipes.pipes.basic.LogisticsTileGenericPipe;
import net.minecraft.world.IBlockAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(value = LogisticsTileGenericPipe.class, remap = false)
public abstract class MixinLogisticsTileGenericPipe_Baking implements MeshedPipeBody {
    @Unique
    private boolean angelica$captured;
    @Unique
    private boolean angelica$meshed;

    @Override
    public void angelica$setBodyCaptured(boolean captured) {
        angelica$captured = captured;
    }

    @Override
    public boolean angelica$isBodyCaptured() {
        return angelica$captured;
    }

    @Override
    public boolean angelica$isBodyMeshed() {
        return angelica$meshed;
    }

    @Override
    public int angelica$prepareFromSection(IBlockAccess world) {
        // The body goes in later, on the client thread; MeshedPipeBody.collect fills this in then.
        return 0;
    }

    @Override
    public void angelica$applySectionResult(int prepared) {
        angelica$meshed = prepared != 0;
    }

    @Override
    public boolean angelica$drawBuilt(double x, double y, double z) {
        return angelica$meshed && LogisticsPipeBaker.nothingElseToDraw((LogisticsTileGenericPipe) (Object) this);
    }
}
