package com.gtnewhorizons.angelica.mixins.early.notfine.extras;

import jss.notfine.core.Settings;
import net.minecraft.client.particle.EffectRenderer;
import net.minecraft.client.particle.EntityFX;
import net.minecraft.client.particle.EntityRainFX;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EffectRenderer.class)
public abstract class MixinEffectRenderer {

    @Inject(method = "addBlockDestroyEffects(IIILnet/minecraft/block/Block;I)V", at = @At("HEAD"), cancellable = true)
    private void notfine$toggleBlockBreakParticles(CallbackInfo ci) {
        if (!Settings.PARTICLES_BLOCK_BREAK.isEnabled()) {
            ci.cancel();
        }
    }

    @Inject(method = "addBlockHitEffects(IIII)V", at = @At("HEAD"), cancellable = true)
    private void notfine$toggleBlockHitParticles(CallbackInfo ci) {
        if (!Settings.PARTICLES_BLOCK_HIT.isEnabled()) {
            ci.cancel();
        }
    }

    /** Exact class check: EntitySplashFX (fish and mob water splashes) extends EntityRainFX and stays visible. */
    @Inject(method = "addEffect(Lnet/minecraft/client/particle/EntityFX;)V", at = @At("HEAD"), cancellable = true)
    private void notfine$toggleRainSplashParticles(EntityFX effect, CallbackInfo ci) {
        if (effect != null && effect.getClass() == EntityRainFX.class && !Settings.PARTICLES_RAIN_SPLASH.isEnabled()) {
            ci.cancel();
        }
    }
}
