package com.gtnewhorizons.angelica.mixins.late.client.logisticspipes;

import com.gtnewhorizons.angelica.rendering.tebake.LogisticsPipeBaker;
import com.gtnewhorizons.angelica.rendering.tebake.MeshedPipeBody;
import logisticspipes.pipes.basic.LogisticsTileGenericPipe;
import logisticspipes.renderer.LogisticsPipeWorldRenderer;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.client.ForgeHooksClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The mod swaps to a simpler pipe in the mesh once the pipe is far from the viewer, because its real body is drawn
 * separately. With the body itself in the mesh there is nothing to swap.
 */
@Mixin(value = LogisticsPipeWorldRenderer.class, remap = false)
public abstract class MixinLogisticsPipeWorldRenderer_Baking {

    @Inject(method = "renderWorldBlock", at = @At("HEAD"))
    private void angelica$startPipe(IBlockAccess world, int x, int y, int z, Block block, int modelId, RenderBlocks renderer, CallbackInfoReturnable<Boolean> cir) {
        if (ForgeHooksClient.getWorldRenderPass() != 0 || !(world.getTileEntity(x, y, z) instanceof LogisticsTileGenericPipe pipe)) return;
        ((MeshedPipeBody) (Object) pipe).angelica$setBodyCaptured(false);
        if (LogisticsPipeBaker.applies(pipe)) pipe.renderState.forceRenderOldPipe = false;
    }
}
