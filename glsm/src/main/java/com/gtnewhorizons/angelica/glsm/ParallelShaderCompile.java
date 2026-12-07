package com.gtnewhorizons.angelica.glsm;

import org.lwjgl.opengl.GL30;

import java.lang.reflect.Method;

/**
 * Opts the driver in to compiling and linking on its own worker threads (GL_KHR/ARB_parallel_shader_compile).
 * The hint is gated on the extension being advertised and the LWJGL3 binding class being present, not on the
 * render backend. The LWJGL2 API has no binding, so it is called reflectively on the LWJGL3 class (lwjgl3ify or Lwjgl3 backend). Safe to call repeatedly; the hint is only sent once. Must run on the GL thread.
 */
public final class ParallelShaderCompile {
    private static boolean attempted;
    private static boolean enabled;

    private ParallelShaderCompile() {}

    /** True when -Diris.prelink=true was given, i.e. the hint should be sent at GL init. */
    public static boolean requested() {
        return Boolean.getBoolean("iris.prelink");
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static boolean enable() {
        if (attempted) return enabled;
        try {
            // No usable GL context / capabilities yet: do not latch, a later call (on the GL thread) retries.
            if (GLSMQueries.glGetInteger(GL30.GL_NUM_EXTENSIONS) <= 0) return false;
            attempted = true;
            if (RenderSystem.hasExtension("GL_KHR_parallel_shader_compile") && call("org.lwjgl.opengl.KHRParallelShaderCompile", "glMaxShaderCompilerThreadsKHR")) {
                enabled = true;
                GLStateManager.LOGGER.info("Parallel shader compile: glMaxShaderCompilerThreadsKHR(0xFFFFFFFF) sent");
            } else if (RenderSystem.hasExtension("GL_ARB_parallel_shader_compile") && call("org.lwjgl.opengl.ARBParallelShaderCompile", "glMaxShaderCompilerThreadsARB")) {
                enabled = true;
                GLStateManager.LOGGER.info("Parallel shader compile: glMaxShaderCompilerThreadsARB(0xFFFFFFFF) sent");
            } else {
                GLStateManager.LOGGER.info("Parallel shader compile: extension or binding unavailable, hint not sent");
            }
        } catch (Throwable t) {
            // attempted stays false when the failure happened before the capability query completed
            GLStateManager.LOGGER.warn("Parallel shader compile: could not send the hint: {}", t.toString());
        }
        return enabled;
    }

    private static boolean call(String className, String method) {
        try {
            final Method m = Class.forName(className).getMethod(method, int.class);
            m.invoke(null, 0xFFFFFFFF);
            return true;
        } catch (ReflectiveOperationException | LinkageError e) {
            GLStateManager.LOGGER.debug("Parallel shader compile: {}.{} failed: {}", className, method, e.toString());
            return false;
        }
    }
}
