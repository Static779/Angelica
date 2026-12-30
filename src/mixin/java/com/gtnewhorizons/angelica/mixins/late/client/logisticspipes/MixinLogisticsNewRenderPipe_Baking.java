package com.gtnewhorizons.angelica.mixins.late.client.logisticspipes;

import com.gtnewhorizons.angelica.rendering.tebake.LogisticsPipeBaker;
import com.gtnewhorizons.angelica.rendering.tebake.MeshedPipeBody;
import logisticspipes.pipes.basic.LogisticsTileGenericPipe;
import logisticspipes.proxy.object3d.interfaces.I3DOperation;
import logisticspipes.proxy.object3d.interfaces.IModel3D;
import logisticspipes.renderer.newpipe.LogisticsNewRenderPipe;
import logisticspipes.renderer.state.PipeRenderState;
import logisticspipes.utils.tuples.Pair;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/** Leaves the body out while the chunk mesh on screen has it. */
@Mixin(value = LogisticsNewRenderPipe.class, remap = false)
public abstract class MixinLogisticsNewRenderPipe_Baking implements LogisticsPipeBaker.BodyModel {

    @Shadow
    private void fillObjectsToRenderList(List<Pair<IModel3D, I3DOperation[]>> objectsToRender, LogisticsTileGenericPipe pipeTile, PipeRenderState renderState) {}

    @Override
    public void angelica$model(List<Pair<IModel3D, I3DOperation[]>> parts, LogisticsTileGenericPipe pipe, PipeRenderState state) {
        fillObjectsToRenderList(parts, pipe, state);
    }

    @Inject(method = "renderTileEntityAt", at = @At("HEAD"), cancellable = true)
    private void angelica$bodyIsInMesh(LogisticsTileGenericPipe pipe, double x, double y, double z, float partialTicks, double distance, CallbackInfo ci) {
        if (!((MeshedPipeBody) (Object) pipe).angelica$isBodyMeshed()) return;
        // What draws the contents afterwards counts on the texture this method binds.
        Minecraft.getMinecraft().getTextureManager().bindTexture(TextureMap.locationBlocksTexture);
        if (pipe.renderState.renderList != null) {
            // Its own buffer is not needed while the mesh has the body. The mod frees one nothing refers to any more.
            pipe.renderState.renderList = null;
            pipe.renderState.cachedRenderer = null;
        }
        ci.cancel();
    }
}
