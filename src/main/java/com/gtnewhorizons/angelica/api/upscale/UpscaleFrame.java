package com.gtnewhorizons.angelica.api.upscale;

import net.minecraft.client.shader.Framebuffer;

/** What an upscaler gets for one frame: the low-resolution world and where to write the full-size image. */
public final class UpscaleFrame {

    /** The framebuffer the world was rendered into, at {@link #inputWidth} x {@link #inputHeight}. */
    public final Framebuffer inputFramebuffer;
    /** GL color texture of the low-resolution world. */
    public final int inputColorTexture;
    /** GL depth texture of the low-resolution world, or 0 when none is available (Iris disabled). */
    public final int inputDepthTexture;
    public final int inputWidth;
    public final int inputHeight;

    /** The real main framebuffer, at {@link #outputWidth} x {@link #outputHeight}. */
    public final Framebuffer outputFramebuffer;
    public final int outputWidth;
    public final int outputHeight;

    public final float partialTicks;

    public UpscaleFrame(Framebuffer inputFramebuffer, int inputDepthTexture, Framebuffer outputFramebuffer, float partialTicks) {
        this.inputFramebuffer = inputFramebuffer;
        this.inputColorTexture = inputFramebuffer.framebufferTexture;
        this.inputDepthTexture = inputDepthTexture;
        this.inputWidth = inputFramebuffer.framebufferWidth;
        this.inputHeight = inputFramebuffer.framebufferHeight;
        this.outputFramebuffer = outputFramebuffer;
        this.outputWidth = outputFramebuffer.framebufferWidth;
        this.outputHeight = outputFramebuffer.framebufferHeight;
        this.partialTicks = partialTicks;
    }
}
