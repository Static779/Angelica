package com.gtnewhorizons.angelica.mixins.early.angelica.animation;

import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.mixins.interfaces.IPatchedTextureAtlasSprite;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import jss.notfine.util.AnimationToggles;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

import java.util.List;

@Mixin(value = TextureMap.class, priority = 999)
@SuppressWarnings("ForLoopReplaceableByForEach")
public abstract class MixinTextureMap extends AbstractTexture {

    @Shadow
    @Final
    private List<TextureAtlasSprite> listAnimatedSprites;

    /**
     * @author laetansky, jss2a98aj
     * @reason Only update visible animations; use UV auto-marking via IPatchedTextureAtlasSprite
     */
    @Overwrite
    public void updateAnimations() {
        final boolean renderVisible = ClientProxy.options().performance.animateOnlyVisibleTextures;

        Minecraft.getMinecraft().mcProfiler.startSection("updateAnimations");
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, this.getGlTextureId());

        AnimationToggles.refresh();
        final boolean filter = !AnimationToggles.allEnabled();
        final int size = listAnimatedSprites.size();
        for (int i = 0; i < size; i++) {
            final TextureAtlasSprite sprite = listAnimatedSprites.get(i);
            if (filter && !AnimationToggles.shouldAnimate(sprite)) {
                continue;
            }
            ((IPatchedTextureAtlasSprite) sprite).angelica$tickAnimation(renderVisible);
        }
        Minecraft.getMinecraft().mcProfiler.endSection();
    }
}
