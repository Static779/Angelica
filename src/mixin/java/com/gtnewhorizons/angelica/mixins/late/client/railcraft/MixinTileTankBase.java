package com.gtnewhorizons.angelica.mixins.late.client.railcraft;

import com.gtnewhorizons.angelica.config.AngelicaConfig;
import mods.railcraft.common.blocks.machine.beta.TileTankBase;
import mods.railcraft.common.blocks.machine.beta.TileTankIronValve;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Railcraft binds its tank renderer (RenderIronTank) to every wall, gauge and valve class, and
 * {@code TileTankBase.shouldRenderInPass} answers "pass 1" for every block that is not the tank's master. The renderer
 * only draws for the master (the fluid) and for valves (the stream into a tank below); for walls and gauges it returns
 * at once. So a base with a few large tanks dispatches thousands of empty renderer calls per frame. Keep the master
 * and the valves, drop the rest.
 */
@Mixin(value = TileTankBase.class, remap = false)
public abstract class MixinTileTankBase {

    @Inject(method = "shouldRenderInPass", at = @At("HEAD"), cancellable = true, remap = false)
    private void angelica$onlyMasterAndValves(int pass, CallbackInfoReturnable<Boolean> cir) {
        if (!AngelicaConfig.railcraftTankRenderPassFix) return;
        final TileTankBase self = (TileTankBase) (Object) this;
        if (!self.isMaster() && !(self instanceof TileTankIronValve)) {
            cir.setReturnValue(false);
        }
    }
}
