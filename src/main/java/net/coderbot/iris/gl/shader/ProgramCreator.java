// This file is based on code from Sodium by JellySquid, licensed under the LGPLv3 license.

package net.coderbot.iris.gl.shader;

import com.gtnewhorizons.angelica.glsm.GLDebug;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.KHRDebug;

public class ProgramCreator {

	private static final Logger LOGGER = LogManager.getLogger("ProgramCreator");

	public static final int MC_ENTITY = ImmediateExtendedAttribHandler.LOC_MC_ENTITY;
	public static final int MC_MID_TEX_COORD = ImmediateExtendedAttribHandler.LOC_MID_TEX;
	public static final int AT_TANGENT = ImmediateExtendedAttribHandler.LOC_TANGENT;
	public static final int AT_MIDBLOCK = ImmediateExtendedAttribHandler.LOC_MIDBLOCK;

	// TODO: This is *really* hardcoded, we need to refactor this to support external calls to glBindAttribLocation
	private static final String[] ATTRIBUTE_NAMES = { "iris_InstEntity", "mc_Entity", "mc_midTexCoord", "iris_CubeTangent", "at_tangent", "at_midBlock" };
	private static final int[] ATTRIBUTE_LOCATIONS = { InstancedAttribs.LOC_ENTITY, MC_ENTITY, MC_MID_TEX_COORD, AT_TANGENT, AT_TANGENT, AT_MIDBLOCK };

	@Nullable
	public static ProgramBinaryCache.Key cacheKey() {
		if (!ProgramBinaryCache.isEnabled()) return null;
		final ProgramBinaryCache.Key key = ProgramBinaryCache.key();
		for (int i = 0; i < ATTRIBUTE_NAMES.length; i++) {
			key.attribute(ATTRIBUTE_NAMES[i], ATTRIBUTE_LOCATIONS[i]);
		}
		return key;
	}

	public static int load(String name, ProgramBinaryCache.Key cacheKey) {
		final int program = ProgramBinaryCache.load(cacheKey);
		if (program != 0) {
			GLDebug.nameObject(KHRDebug.GL_PROGRAM, program, name);
		}
		return program;
	}

	/**
	 * First half of {@link #create}: create, bind the attributes, attach and link, without any query so the driver can
	 * link in the background. Used only by ProgramPrelinker; must be paired with {@link #endLink}.
	 * If anything here throws, the new program is deleted, because the caller never receives its id.
	 */
	public static int beginLink(String name, GlShader... shaders) {
		final int program = GLSMPrograms.glCreateProgram();
		try {
			for (int i = 0; i < ATTRIBUTE_NAMES.length; i++) {
				RenderSystem.bindAttributeLocation(program, ATTRIBUTE_LOCATIONS[i], ATTRIBUTE_NAMES[i]);
			}

			for (GlShader shader : shaders) {
				GLSMPrograms.glAttachShader(program, shader.getHandle());
			}

			// Raw link only: the status and uniform-location queries live in endLink so this call does not block on the driver.
			GLSMPrograms.glLinkProgramBegin(program);

			GLDebug.nameObject(KHRDebug.GL_PROGRAM, program, name);
			return program;
		} catch (Throwable t) {
			try {
				GLSMPrograms.glDeleteProgram(program);
			} catch (Throwable cleanupFailure) {
				t.addSuppressed(cleanupFailure);
			}
			throw t;
		}
	}

	/**
	 * Second half of {@link #create}: detach, log, check GL_LINK_STATUS, save the binary. Returns false instead of
	 * throwing on a failed link; the caller deletes the program and takes the synchronous path, which reports the error.
	 */
	public static boolean endLink(String name, @Nullable ProgramBinaryCache.Key cacheKey, int program, GlShader... shaders) {
		// Same order as create(): link status warning + compat uniform locations first (blocks until the driver is done), then detach.
		GLSMPrograms.glLinkProgramFinish(program);

		for (GlShader shader : shaders) {
			RenderSystem.detachShader(program, shader.getHandle());
		}

		String log = RenderSystem.getProgramInfoLog(program);

		if (!log.isEmpty()) {
			LOGGER.warn("Program link log for " + name + ": " + log);
		}

		int result = GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS);

		if (result != GL11.GL_TRUE) {
			return false;
		}

		if (cacheKey != null) {
			ProgramBinaryCache.save(cacheKey, program);
		}

		return true;
	}

	public static int create(String name, GlShader... shaders) {
		return create(name, null, shaders);
	}

	public static int create(String name, @Nullable ProgramBinaryCache.Key cacheKey, GlShader... shaders) {
		int program = GLSMPrograms.glCreateProgram();

		for (int i = 0; i < ATTRIBUTE_NAMES.length; i++) {
			RenderSystem.bindAttributeLocation(program, ATTRIBUTE_LOCATIONS[i], ATTRIBUTE_NAMES[i]);
		}

		for (GlShader shader : shaders) {
            GLSMPrograms.glAttachShader(program, shader.getHandle());
		}

        GLSMPrograms.glLinkProgram(program);

		GLDebug.nameObject(KHRDebug.GL_PROGRAM, program, name);

		//Always detach shaders according to https://www.khronos.org/opengl/wiki/Shader_Compilation#Cleanup
        for (GlShader shader : shaders) {
            RenderSystem.detachShader(program, shader.getHandle());
        }

		String log = RenderSystem.getProgramInfoLog(program);

		if (!log.isEmpty()) {
			LOGGER.warn("Program link log for " + name + ": " + log);
		}

		int result = GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS);

		if (result != GL11.GL_TRUE) {
			throw new RuntimeException("Shader program linking failed, see log for details");
		}

		if (cacheKey != null) {
			ProgramBinaryCache.save(cacheKey, program);
		}

		return program;
	}
}
