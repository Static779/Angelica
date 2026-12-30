package com.gtnewhorizons.angelica.mixins.interfaces;

import net.minecraft.client.shader.Framebuffer;

/** Lets resolution scaling swap Minecraft's main framebuffer for the duration of the world render. */
public interface IMinecraftMainFramebuffer {
    Framebuffer angelica$getMainFramebuffer();

    void angelica$setMainFramebuffer(Framebuffer framebuffer);
}
