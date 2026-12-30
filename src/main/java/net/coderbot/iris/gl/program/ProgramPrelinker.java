package net.coderbot.iris.gl.program;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.ParallelShaderCompile;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.shader.GlShader;
import net.coderbot.iris.gl.shader.ProgramCreator;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pipelined program linking. {@link #submit} compiles the stage shaders and links the program without querying any
 * status, so with GL_KHR/ARB_parallel_shader_compile the driver can work on many programs at once. {@link #resolve}
 * (called from {@link ProgramBuilder#begin}) then does the status checks and the binary-cache save, i.e. the second half
 * of {@link ProgramCreator#create}. A program that fails to link is deleted and the old synchronous path runs, so error
 * messages stay identical. {@link #drain} deletes anything never resolved and logs one summary line.
 * <p>
 * Everything here runs on the client (GL) thread. With {@link #ENABLED} false nothing in this class is reached.
 */
public final class ProgramPrelinker {
	private static final Logger LOGGER = LogManager.getLogger("ProgramPrelinker");

	/** Initialised from -Diris.prelink (default false); may be flipped at run time between reloads. */
	public static volatile boolean ENABLED = Boolean.getBoolean("iris.prelink");

	private record Pending(String name, ProgramCreator.PendingLink link, GlShader[] shaders) {
		int program() {
			return link.program();
		}
	}

	private static final Map<RetainedPrograms.Sources, Pending> pending = new LinkedHashMap<>();
	private static boolean active;
	private static long startNanos;
	private static int submitted;
	private static int resolved;
	private static int fallback;

	private ProgramPrelinker() {}

	/** Marks the start of one pipeline build; resets the counters behind the summary line. */
	public static void startPipeline() {
		if (!ENABLED) return;
		drainPending();
		active = true;
		startNanos = System.nanoTime();
		submitted = 0;
		resolved = 0;
		fallback = 0;
	}

	/**
	 * Submits one graphics program. The sources must be exactly the ones later passed to ProgramBuilder.begin for it.
	 */
	public static void submit(String name, @Nullable String vertex, @Nullable String geometry, @Nullable String tessControl,
							  @Nullable String tessEval, @Nullable String fragment) {
		if (!ENABLED || vertex == null || fragment == null) return;
		// Without the capability a prelink would just be the serial path in two halves: leave it to ProgramBuilder.begin.
		if (!ParallelShaderCompile.enable()) return;
		final RetainedPrograms.Sources sources = new RetainedPrograms.Sources(vertex, geometry, tessControl, tessEval, fragment, null);
		if (pending.containsKey(sources) || RetainedPrograms.has(sources)) return;

		// Same key ProgramBuilder.begin builds; a binary already on disk is loaded there, so nothing to link.
		final ProgramBinaryCache.Key cacheKey = ProgramCreator.cacheKey();
		if (cacheKey != null) {
			cacheKey.stage(ShaderType.VERTEX.id, vertex);
			if (geometry != null) cacheKey.stage(ShaderType.GEOMETRY.id, geometry);
			if (tessControl != null) cacheKey.stage(ShaderType.TESSELATION_CONTROL.id, tessControl);
			if (tessEval != null) cacheKey.stage(ShaderType.TESSELATION_EVAL.id, tessEval);
			cacheKey.stage(ShaderType.FRAGMENT.id, fragment);
			if (ProgramBinaryCache.isCached(cacheKey)) return;
		}

		final List<GlShader> shaders = new ArrayList<>(5);
		final boolean previous = GlShader.DEFER_STATUS;
		ProgramCreator.PendingLink link = null;
		GlShader.DEFER_STATUS = true;
		try {
			shaders.add(new GlShader(ShaderType.VERTEX, name + ".vsh", vertex));
			if (geometry != null) shaders.add(new GlShader(ShaderType.GEOMETRY, name + ".gsh", geometry));
			if (tessControl != null) shaders.add(new GlShader(ShaderType.TESSELATION_CONTROL, name + ".tcs", tessControl));
			if (tessEval != null) shaders.add(new GlShader(ShaderType.TESSELATION_EVAL, name + ".tes", tessEval));
			shaders.add(new GlShader(ShaderType.FRAGMENT, name + ".fsh", fragment));
			final GlShader[] array = shaders.toArray(new GlShader[0]);
			link = ProgramCreator.beginLink(name, array);
			pending.put(sources, new Pending(name, link, array));
			link = null;
			submitted++;
		} catch (Throwable t) {
			if (link != null) {
				try {
					GLSMPrograms.glDeleteProgram(link.program());
				} catch (Throwable t2) {
					LOGGER.warn("Could not delete program of failed prelink {}: {}", name, t2.toString());
				}
			}
			LOGGER.warn("Could not prelink {}; it will be built synchronously: {}", name, t.toString());
			destroyAll(shaders.toArray(new GlShader[0]));
		} finally {
			GlShader.DEFER_STATUS = previous;
		}
	}

	/**
	 * Returns the finished program for these sources, or 0 when none was submitted or it failed to link (the caller then
	 * takes the synchronous path).
	 */
	static int resolve(RetainedPrograms.Sources sources, @Nullable ProgramBinaryCache.Key cacheKey) {
		final Pending p = pending.remove(sources);
		if (p == null) return 0;
		boolean ok = false;
		try {
			ok = ProgramCreator.endLink(p.name(), cacheKey, p.link(), p.shaders());
			if (ok) {
				for (GlShader shader : p.shaders()) {
					final String log = RenderSystem.getShaderInfoLog(shader.getHandle());
					if (!log.isEmpty()) {
						LOGGER.warn("Shader compilation log for " + shader.getName() + ": " + log);
					}
				}
			}
		} catch (Throwable t) {
			LOGGER.warn("Prelinked program {} could not be finished: {}", p.name(), t.toString());
		}
		destroyAll(p.shaders());
		if (ok) {
			resolved++;
			return p.program();
		}
		GLSMPrograms.glDeleteProgram(p.program());
		fallback++;
		return 0;
	}

	public static int submittedCount() {
		return submitted;
	}

	/** Deletes anything submitted but never resolved and logs the per-pipeline summary line. */
	public static void drain() {
		final int unresolved = drainPending();
		if (!active) return;
		active = false;
		final double wall = (System.nanoTime() - startNanos) / 1_000_000.0;
		Iris.logger.info(String.format("Prelink: submitted=%d resolved=%d fallback=%d unresolved=%d wall=%.1f ms",
			submitted, resolved, fallback, unresolved, wall));
	}

	private static int drainPending() {
		int count = 0;
		for (Pending p : pending.values()) {
			try {
				GLSMPrograms.glDeleteProgram(p.program());
				destroyAll(p.shaders());
			} catch (Throwable t) {
				LOGGER.warn("Could not delete unresolved prelinked program {}: {}", p.name(), t.toString());
			}
			count++;
		}
		pending.clear();
		return count;
	}

	private static void destroyAll(GlShader[] shaders) {
		for (GlShader shader : shaders) {
			try {
				shader.destroy();
			} catch (Throwable ignored) {
			}
		}
	}
}
