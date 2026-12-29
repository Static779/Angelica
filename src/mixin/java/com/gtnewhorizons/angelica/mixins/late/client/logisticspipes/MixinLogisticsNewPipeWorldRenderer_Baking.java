package com.gtnewhorizons.angelica.mixins.late.client.logisticspipes;

import com.gtnewhorizons.angelica.rendering.tebake.LogisticsPipeBaker;
import logisticspipes.pipes.basic.LogisticsTileGenericPipe;
import logisticspipes.renderer.newpipe.LogisticsNewPipeWorldRenderer;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.client.ForgeHooksClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = LogisticsNewPipeWorldRenderer.class, remap = false)
public abstract class MixinLogisticsNewPipeWorldRenderer_Baking {

    @Inject(method = "renderWorldBlock", at = @At("RETURN"))
    private void angelica$addBody(IBlockAccess world, int x, int y, int z, Block block, int modelId, RenderBlocks renderer, CallbackInfoReturnable<Boolean> cir) {
        if (ForgeHooksClient.getWorldRenderPass() == 0 && world.getTileEntity(x, y, z) instanceof LogisticsTileGenericPipe pipe && LogisticsPipeBaker.applies(pipe)) {
            LogisticsPipeBaker.mesh(pipe, world, x, y, z, block);
        }
    }
}
