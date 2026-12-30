package com.gtnewhorizons.angelica.rendering.upscale;

import com.gtnewhorizons.angelica.AngelicaMod;
import com.gtnewhorizons.angelica.api.upscale.UpscaleFrame;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.StateSet;
import com.gtnewhorizons.angelica.render.PanoramaRenderer;
import org.embeddedt.embeddium.impl.gl.shader.GlProgram;
import org.embeddedt.embeddium.impl.gl.shader.ShaderBindingContext;
import org.embeddedt.embeddium.impl.gl.shader.uniform.GlUniform;
import org.embeddedt.embeddium.impl.gl.shader.uniform.GlUniformFloat;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

/**
 * AMD FidelityFX Super Resolution 1.0: EASU upscales the low-resolution world to the window size, then
 * RCAS sharpens it. The shaders are ports of AMD's MIT-licensed ffx_fsr1.h; see LICENSE-FSR1.md.
 * With sharpening at 0, EASU writes straight to the output and RCAS is skipped.
 */
public final class Fsr1Upscaler {

    public static final Fsr1Upscaler INSTANCE = new Fsr1Upscaler();

    /** RCAS sharpness in stops at a setting of 1%; 100% is 0 stops, AMD's maximum. */
    private static final float MAX_SHARPNESS_STOPS = 2.0F;

    private GlProgram<EasuUniforms> easuProgram;
    private GlProgram<RcasUniforms> rcasProgram;
    private StateSet allState;
    private int emptyVao;
    private int midTexture, midFbo, midWidth = -1, midHeight = -1;
    private boolean broken;

    private Fsr1Upscaler() {}

    public boolean isUsable() {
        return !broken;
    }

    /** Draws the upscaled world into the frame's output. Returns false, and stops being usable, if it fails. */
    public boolean upscale(UpscaleFrame frame) {
        try {
            draw(frame);
            return true;
        } catch (RuntimeException e) {
            AngelicaMod.LOGGER.error("FSR 1 upscaling failed; using the linear filter until the game restarts", e);
            broken = true;
            return false;
        }
    }

    private void draw(UpscaleFrame frame) {
        if (easuProgram == null) init();
        final boolean sharpen = AngelicaConfig.fsrSharpness > 0;
        if (sharpen) ensureIntermediate(frame.outputWidth, frame.outputHeight);

        final int previousProgram = GLSMPrograms.getActiveProgram();
        final int previousVao = GLSMQueries.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        final int stateDepth = GLSMAttribStack.pushState(allState);
        try {
            GLSMBlend.disableBlend();
            GLSMDepthStencilAlpha.disableDepthTest();
            GLSMDepthStencilAlpha.glDepthMask(false);
            GLSMBlend.glColorMask(true, true, true, true);
            GLSMRasterizer.disableCull();
            GLSMRasterizer.disableScissorTest();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMVertexInput.glBindVertexArray(emptyVao);

            // EASU: low resolution world -> window size
            if (sharpen) {
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, midFbo);
                GLSMRasterizer.glViewport(0, 0, frame.outputWidth, frame.outputHeight);
            } else {
                frame.outputFramebuffer.bindFramebuffer(true);
            }
            easuProgram.bind();
            final EasuUniforms easu = easuProgram.getInterface();
            // FsrEasuCon con0: output pixel -> input pixel scale, and the offset that lines up pixel centers
            final float scaleX = (float) frame.inputWidth / frame.outputWidth;
            final float scaleY = (float) frame.inputHeight / frame.outputHeight;
            easu.con0.set(scaleX, scaleY, 0.5F * scaleX - 0.5F, 0.5F * scaleY - 0.5F);
            easu.inputMax.set(frame.inputWidth - 1, frame.inputHeight - 1);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, frame.inputColorTexture);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

            // RCAS: sharpen into the output
            if (sharpen) {
                frame.outputFramebuffer.bindFramebuffer(true);
                rcasProgram.bind();
                final RcasUniforms rcas = rcasProgram.getInterface();
                final float stops = MAX_SHARPNESS_STOPS * (1.0F - Math.min(AngelicaConfig.fsrSharpness, 100) / 100.0F);
                rcas.sharpness.setFloat((float) Math.pow(2.0, -stops));
                rcas.inputMax.set(frame.outputWidth - 1, frame.outputHeight - 1);
                GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, midTexture);
                GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            }
        } finally {
            GLSMVertexInput.glBindVertexArray(previousVao);
            GLSMPrograms.glUseProgram(previousProgram);
            GLSMAttribStack.popStateTo(stateDepth);
            frame.outputFramebuffer.bindFramebuffer(true);
        }
    }

    private void init() {
        easuProgram = PanoramaRenderer.loadProgram("angelica:upscale_fsr1_easu", "angelica:panorama_blur", "angelica:upscale_fsr1_easu", EasuUniforms::new);
        rcasProgram = PanoramaRenderer.loadProgram("angelica:upscale_fsr1_rcas", "angelica:panorama_blur", "angelica:upscale_fsr1_rcas", RcasUniforms::new);
        allState = StateSet.forMask(GL11.GL_ALL_ATTRIB_BITS);
        emptyVao = GLSMVertexInput.glGenVertexArrays();
    }

    private void ensureIntermediate(int width, int height) {
        if (midFbo != 0 && width == midWidth && height == midHeight) return;

        // Make the new objects before freeing the old ones, so GLSM's bind cache never sees a reused name
        final int texture = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, width, height, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);

        final int fbo = GLSMFramebuffer.glGenFramebuffers();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
        final int status = GLSMFramebuffer.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
        if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
            GLSMFramebuffer.glDeleteFramebuffers(fbo);
            GLSMTextures.glDeleteTextures(texture);
            throw new IllegalStateException("FSR 1 intermediate framebuffer incomplete: 0x" + Integer.toHexString(status));
        }

        if (midFbo != 0) {
            GLSMFramebuffer.glDeleteFramebuffers(midFbo);
            GLSMTextures.glDeleteTextures(midTexture);
        }
        midFbo = fbo;
        midTexture = texture;
        midWidth = width;
        midHeight = height;
    }

    private static final class EasuUniforms {
        final GlUniformFloat4v con0;
        final GlUniformInt2v inputMax;

        EasuUniforms(ShaderBindingContext ctx) {
            con0 = ctx.bindUniform("u_Con0", GlUniformFloat4v::new);
            inputMax = ctx.bindUniform("u_InputMax", GlUniformInt2v::new);
        }
    }

    private static final class RcasUniforms {
        final GlUniformFloat sharpness;
        final GlUniformInt2v inputMax;

        RcasUniforms(ShaderBindingContext ctx) {
            sharpness = ctx.bindUniform("u_Sharpness", GlUniformFloat::new);
            inputMax = ctx.bindUniform("u_InputMax", GlUniformInt2v::new);
        }
    }

    private static final class GlUniformFloat4v extends GlUniform<float[]> {
        GlUniformFloat4v(int index) {
            super(index);
        }

        @Override
        public void set(float[] value) {
            set(value[0], value[1], value[2], value[3]);
        }

        void set(float x, float y, float z, float w) {
            GLSMPrograms.glUniform4f(this.index, x, y, z, w);
        }
    }

    private static final class GlUniformInt2v extends GlUniform<int[]> {
        GlUniformInt2v(int index) {
            super(index);
        }

        @Override
        public void set(int[] value) {
            set(value[0], value[1]);
        }

        void set(int x, int y) {
            GLSMPrograms.glUniform2i(this.index, x, y);
        }
    }
}
