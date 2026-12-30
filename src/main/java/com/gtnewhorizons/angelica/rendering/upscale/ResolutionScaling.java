package com.gtnewhorizons.angelica.rendering.upscale;

import com.gtnewhorizons.angelica.AngelicaMod;
import com.gtnewhorizons.angelica.api.upscale.UpscaleFrame;
import com.gtnewhorizons.angelica.api.upscale.WorldUpscaler;
import com.gtnewhorizons.angelica.api.upscale.WorldUpscaling;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.config.UpscaleFilter;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.mixins.interfaces.IMinecraftMainFramebuffer;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.shader.Framebuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/**
 * Renders the world below the window resolution and upscales it before the HUD draws (upstream issue #489).
 * <p>
 * For the duration of {@code EntityRenderer.renderWorld}, Minecraft's main framebuffer is swapped for a
 * smaller one and {@code displayWidth/displayHeight} are set to its size. Everything that sizes itself
 * from those (the vanilla viewport, the hand projection, Iris render targets and shader pack view size
 * uniforms, translucency layers) then renders consistently at the lower resolution. Afterwards the real
 * framebuffer is put back and the world is upscaled into it, by a registered addon upscaler or by the
 * built-in filter. The HUD and GUI then draw on top at full resolution.
 */
public final class ResolutionScaling {

    /** Lowest fraction of the window size the world may render at. */
    public static final float MIN_SCALE = 0.25F;

    private static Framebuffer scaledFramebuffer;
    private static Framebuffer savedMainFramebuffer;
    private static WorldUpscaler frameUpscaler;

    private static boolean renderingScaled;
    private static boolean disabledForSession;
    private static int displayWidth, displayHeight, renderWidth, renderHeight;

    private ResolutionScaling() {}

    public static boolean isRenderingScaled() {
        return renderingScaled;
    }

    public static int getRenderWidth() {
        return renderingScaled ? renderWidth : Minecraft.getMinecraft().displayWidth;
    }

    public static int getRenderHeight() {
        return renderingScaled ? renderHeight : Minecraft.getMinecraft().displayHeight;
    }

    public static int getDisplayWidth() {
        return renderingScaled ? displayWidth : Minecraft.getMinecraft().displayWidth;
    }

    public static int getDisplayHeight() {
        return renderingScaled ? displayHeight : Minecraft.getMinecraft().displayHeight;
    }

    /** Called just before {@code renderWorld}. Swaps in the smaller framebuffer when scaling applies this frame. */
    public static void beginWorldRender(Minecraft mc) {
        if (renderingScaled || disabledForSession) return;
        if (mc.theWorld == null || !OpenGlHelper.isFramebufferEnabled() || SDLGPUGate.isActive()) return;

        final WorldUpscaler upscaler = findActiveUpscaler();
        final int nativeWidth = mc.displayWidth;
        final int nativeHeight = mc.displayHeight;

        float scale = upscaler != null ? upscaler.getRenderScale(nativeWidth, nativeHeight) : 0.0F;
        if (!(scale > 0.0F)) scale = AngelicaConfig.renderScale / 100.0F;
        scale = Math.max(MIN_SCALE, Math.min(1.0F, scale));

        final int width = Math.max(1, Math.round(nativeWidth * scale));
        final int height = Math.max(1, Math.round(nativeHeight * scale));
        // At full size only an addon upscaler has a reason to take the frame (anti-aliasing at native size)
        if (upscaler == null && width >= nativeWidth && height >= nativeHeight) return;

        try {
            ensureScaledFramebuffer(width, height);
        } catch (RuntimeException e) {
            disable("could not create the scaled framebuffer", e);
            return;
        }

        final IMinecraftMainFramebuffer accessor = (IMinecraftMainFramebuffer) mc;
        savedMainFramebuffer = accessor.angelica$getMainFramebuffer();
        accessor.angelica$setMainFramebuffer(scaledFramebuffer);
        displayWidth = nativeWidth;
        displayHeight = nativeHeight;
        renderWidth = width;
        renderHeight = height;
        mc.displayWidth = width;
        mc.displayHeight = height;
        frameUpscaler = upscaler;
        renderingScaled = true;
        scaledFramebuffer.bindFramebuffer(true);
    }

    /** Called right after {@code renderWorld}, even if it threw. Restores the real framebuffer and upscales into it. */
    public static void endWorldRender(Minecraft mc, float partialTicks) {
        if (!renderingScaled) return;
        renderingScaled = false;

        ((IMinecraftMainFramebuffer) mc).angelica$setMainFramebuffer(savedMainFramebuffer);
        mc.displayWidth = displayWidth;
        mc.displayHeight = displayHeight;

        final Framebuffer output = savedMainFramebuffer;
        final WorldUpscaler upscaler = frameUpscaler;
        frameUpscaler = null;
        savedMainFramebuffer = null;

        final UpscaleFrame frame = new UpscaleFrame(scaledFramebuffer, depthTextureOf(scaledFramebuffer), output, partialTicks);
        output.bindFramebuffer(true);

        boolean written = false;
        if (upscaler != null) {
            try {
                written = upscaler.upscale(frame);
            } catch (Throwable t) {
                AngelicaMod.LOGGER.error("Upscaler '{}' failed; unregistering it and using Angelica's filter", upscaler.getName(), t);
                WorldUpscaling.unregister(upscaler);
            }
            output.bindFramebuffer(true);
        }

        if (!written) {
            if (AngelicaConfig.upscaleFilter == UpscaleFilter.FSR1 && Fsr1Upscaler.INSTANCE.isUsable()) {
                written = Fsr1Upscaler.INSTANCE.upscale(frame);
            }
            if (!written) blit(frame, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
        }

        // Carry the world's depth over too, for anything drawn after the world that tests against it
        blit(frame, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
        output.bindFramebuffer(true);
    }

    private static WorldUpscaler findActiveUpscaler() {
        try {
            return WorldUpscaling.findActive();
        } catch (Throwable t) {
            AngelicaMod.LOGGER.error("An addon upscaler threw while being asked whether it is active", t);
            return null;
        }
    }

    private static void ensureScaledFramebuffer(int width, int height) {
        if (scaledFramebuffer != null && scaledFramebuffer.framebufferWidth == width && scaledFramebuffer.framebufferHeight == height) {
            return;
        }
        // Create the new framebuffer before deleting the old one. GL reuses freed object names, and a reused
        // name that GLSM's bind cache still thinks is bound would make GLSM skip the next real bind.
        final Framebuffer old = scaledFramebuffer;
        final Framebuffer created = new Framebuffer(width, height, true);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, created.framebufferObject);
        final int status = GLSMFramebuffer.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
        if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
            created.deleteFramebuffer();
            throw new IllegalStateException("scaled framebuffer incomplete: 0x" + Integer.toHexString(status));
        }
        scaledFramebuffer = created;
        if (old != null) old.deleteFramebuffer();
    }

    private static int depthTextureOf(Framebuffer framebuffer) {
        if (framebuffer instanceof IRenderTargetExt) {
            final int id = ((IRenderTargetExt) framebuffer).iris$getDepthTextureId();
            return Math.max(id, 0);
        }
        return 0;
    }

    private static void blit(UpscaleFrame frame, int mask, int filter) {
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, frame.inputFramebuffer.framebufferObject);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, frame.outputFramebuffer.framebufferObject);
        GLSMFramebuffer.glBlitFramebuffer(0, 0, frame.inputWidth, frame.inputHeight, 0, 0, frame.outputWidth, frame.outputHeight, mask, filter);
        frame.outputFramebuffer.bindFramebuffer(true);
    }

    private static void disable(String reason, Throwable cause) {
        AngelicaMod.LOGGER.error("Resolution scaling: {}; turning it off until the game restarts", reason, cause);
        disabledForSession = true;
    }
}
