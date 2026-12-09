package net.coderbot.iris.rendertarget;

import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.texture.DepthBufferFormat;
import com.gtnewhorizons.angelica.glsm.texture.InternalTextureFormat;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.image.GlImage;
import net.coderbot.iris.shaderpack.RenderTargetUsage;
import net.coderbot.iris.shadows.ShadowRenderTargets;
import net.minecraft.launchwrapper.Launch;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.List;

/**
 * Own log file for the shader pipeline's VRAM use: logs/angelica-vram.log.
 *
 * <p>Writes one report when a pipeline is built (pack load, every shader reload, first entry into a dimension) and on
 * every resize: each colortex target (index, format, size, main+alt bytes), the depthtex1/depthtex2 copies, the shadow
 * maps and shadowcolor targets, every custom image, a total, and the driver's free-VRAM reading from
 * GL_NVX_gpu_memory_info. With lazy render targets on, each colortex line also says whether the target is full size
 * (and the first thing that references it) or a 1x1 placeholder (and the bytes that saves). Drivers may commit texture memory only on first use, so the driver reading is taken again
 * {@value #SETTLE_FRAMES} frames after each report. Byte counts are nominal (texels x format size); a driver may pad
 * 3-channel formats to 4 channels and add alignment, so the driver reading is the ground truth.
 *
 * <p>Writes nothing per frame apart from that one delayed line. The file starts fresh each launch and stops at 4 MB.
 * Nothing here touches the game's main log.
 */
public final class VramLog {

    private static final long MAX_BYTES = 4L * 1024 * 1024;
    private static final long MIB = 1024L * 1024L;
    private static final long BIG_IMAGE_BYTES = 512L * MIB;
    private static final int SETTLE_FRAMES = 120;

    // GL_NVX_gpu_memory_info. Memory values are in KiB.
    private static final int GPU_MEMORY_INFO_DEDICATED_VIDMEM_NVX = 0x9047;
    private static final int GPU_MEMORY_INFO_TOTAL_AVAILABLE_MEMORY_NVX = 0x9048;
    private static final int GPU_MEMORY_INFO_CURRENT_AVAILABLE_VIDMEM_NVX = 0x9049;
    private static final int GPU_MEMORY_INFO_EVICTION_COUNT_NVX = 0x904A;
    private static final int GPU_MEMORY_INFO_EVICTED_MEMORY_NVX = 0x904B;

    private static long written;
    private static boolean capped, failed;
    private static BufferedWriter out;
    private static int settleFramesLeft = -1;
    private static String settleLabel = "";

    private VramLog() {}

    /**
     * Writes a full report. Call on the render thread with a current GL context.
     *
     * @param reason  what happened, e.g. "Pipeline built" or "Resize"
     * @param targets the colortex targets
     * @param shadow  the shadow targets, or null when the pipeline has none (yet)
     * @param images  the pack's custom images
     */
    public static void report(String reason, RenderTargets targets, ShadowRenderTargets shadow, Collection<GlImage> images) {
        if (!AngelicaConfig.vramLog) return;
        try {
            final List<String> lines = new ArrayList<>();
            lines.add(String.format("=== %s: pack \"%s\", dimension \"%s\", shader load #%d, screen %dx%d ===",
                reason, Iris.getCurrentPackName(), Iris.getCurrentDimensionName(), Iris.getShaderPackLoadId(),
                targets.getCurrentWidth(), targets.getCurrentHeight()));

            final RenderTargetUsage usage = targets.getUsage();
            lines.add("  lazy render targets: " + (usage == null ? "OFF (every colortex target full size)"
                : "ON, " + RenderTargetUsage.describe(usage)));

            long total = 0;
            long colorTotal = 0;
            long savedTotal = 0;
            int placeholders = 0;
            for (int i = 0; i < targets.getRenderTargetCount(); i++) {
                final RenderTarget target = targets.get(i);
                final long bytes = 2 * texelBytes(target.getInternalFormat(), target.getWidth(), target.getHeight(), 1);
                colorTotal += bytes;
                final String state;
                if (targets.isPlaceholder(i)) {
                    final long full = 2 * texelBytes(target.getInternalFormat(), targets.getFullWidth(i), targets.getFullHeight(i), 1);
                    savedTotal += full - bytes;
                    placeholders++;
                    state = String.format("placeholder 1x1, saves %s (full %dx%d)", mib(full - bytes),
                        targets.getFullWidth(i), targets.getFullHeight(i));
                } else if (usage != null) {
                    state = "full (" + usage.getReason(i) + ")";
                } else {
                    state = "full";
                }
                lines.add(String.format("  colortex%-2d %-16s %5dx%-5d main+alt %9s  %s", i, target.getInternalFormat(),
                    target.getWidth(), target.getHeight(), mib(bytes), state));
            }
            lines.add(String.format("  colortex total (%d targets): %s", targets.getRenderTargetCount(), mib(colorTotal)));
            if (usage != null) {
                lines.add(String.format("  lazy render targets: %d placeholders, saved %s", placeholders, mib(savedTotal)));
            }
            total += colorTotal;

            final DepthBufferFormat copyFormat = targets.getDepthCopyFormat();
            final long depthCopies = 2 * (long) targets.getCurrentWidth() * targets.getCurrentHeight() * depthBytes(copyFormat);
            lines.add(String.format("  depthtex1 + depthtex2 copies: %s %dx%d each, %s", copyFormat,
                targets.getCurrentWidth(), targets.getCurrentHeight(), mib(depthCopies)));
            total += depthCopies;

            total += reportShadow(lines, shadow);
            total += reportImages(lines, images);

            lines.add(String.format("  TOTAL tracked: %s (nominal bytes; the driver may pad 3-channel formats)", mib(total)));
            lines.add("  driver: " + driverReading());
            for (String line : lines) write(line);

            settleFramesLeft = SETTLE_FRAMES;
            settleLabel = reason;
        } catch (RuntimeException e) {
            write("VRAM report failed: " + e);
        }
    }

    /** Call once per frame; writes the delayed driver reading after a report, otherwise does nothing. */
    public static void onFrame() {
        if (settleFramesLeft < 0) return;
        if (--settleFramesLeft > 0) return;
        settleFramesLeft = -1;
        if (!AngelicaConfig.vramLog) return;
        try {
            write("  driver " + SETTLE_FRAMES + " frames after \"" + settleLabel + "\": " + driverReading());
        } catch (RuntimeException e) {
            write("Driver reading failed: " + e);
        }
    }

    /**
     * Call after a pipeline freed its textures. The free-VRAM reading here, compared with the settled reading after the
     * next build, shows what the new pipeline really costs. Drivers may release freed memory a little later.
     */
    public static void pipelineDestroyed() {
        settleFramesLeft = -1;
        if (!AngelicaConfig.vramLog) return;
        try {
            write("=== Pipeline destroyed; driver: " + driverReading());
        } catch (RuntimeException e) {
            write("Driver reading failed: " + e);
        }
    }

    private static long reportShadow(List<String> lines, ShadowRenderTargets shadow) {
        if (shadow == null) {
            lines.add("  shadow: no shadow targets allocated");
            return 0;
        }
        final int res = shadow.getResolution();
        long sum = 0;
        final long depthTex = (long) res * res * depthBytes(DepthBufferFormat.DEPTH);
        sum += 2 * depthTex;
        lines.add(String.format("  shadowtex0 + shadowtex1: %s %dx%d each, %s", DepthBufferFormat.DEPTH, res, res, mib(2 * depthTex)));
        for (int i = 0; i < shadow.getRenderTargetCount(); i++) {
            final RenderTarget target = shadow.get(i);
            if (target == null) continue;
            final long bytes = 2 * texelBytes(target.getInternalFormat(), target.getWidth(), target.getHeight(), 1);
            sum += bytes;
            lines.add(String.format("  shadowcolor%d %-16s %5dx%-5d main+alt %9s", i, target.getInternalFormat(),
                target.getWidth(), target.getHeight(), mib(bytes)));
        }
        long cache = 0;
        if (shadow.hasTerrainDepthCache()) cache += depthTex;
        for (int i = 0; i < shadow.getRenderTargetCount(); i++) {
            if (shadow.hasTerrainColorCache(i)) cache += texelBytes(shadow.getColorTextureFormat(i), res, res, 1);
        }
        if (cache > 0) {
            lines.add("  shadow terrain reuse cache: " + mib(cache));
        } else {
            lines.add("  shadow terrain reuse cache: not allocated (it is made on the first reused shadow frame)");
        }
        sum += cache;
        lines.add(String.format("  shadow total (resolution %d): %s", res, mib(sum)));
        return sum;
    }

    private static long reportImages(List<String> lines, Collection<GlImage> images) {
        if (images == null || images.isEmpty()) {
            lines.add("  custom images: none");
            return 0;
        }
        final List<GlImage> sorted = new ArrayList<>(images);
        sorted.sort(Comparator.comparing(GlImage::getName));
        long sum = 0;
        for (GlImage image : sorted) {
            final long bytes = texelBytes(image.getInternalFormat(), image.getWidth(), image.getHeight(), image.getDepth());
            sum += bytes;
            lines.add(String.format("  image %s (sampler %s) %s %s %s %9s", image.getName(), image.getSamplerName(),
                image.getTarget(), image.getInternalFormat(), dims(image), mib(bytes)));
            if (bytes > BIG_IMAGE_BYTES) {
                lines.add(String.format("  WARNING: custom image %s is %s, over 512 MiB", image.getName(), mib(bytes)));
            }
        }
        lines.add(String.format("  custom images total (%d): %s", sorted.size(), mib(sum)));
        return sum;
    }

    /**
     * The driver's own numbers, or why there are none. RenderSystem.getVRAM() falls back to a fixed 4 GiB without
     * the extension; that fallback is not a reading, so it is never used here.
     */
    private static String driverReading() {
        if (BackendManager.RENDER_BACKEND.isSDLGPU()) {
            return "GL_NVX_gpu_memory_info not queryable on the SDL-GPU backend (no reading)";
        }
        if (GLStateManager.capabilities == null || !GLStateManager.capabilities.GL_NVX_gpu_memory_info) {
            return "GL_NVX_gpu_memory_info extension absent (no reading)";
        }
        final long free = BackendManager.RENDER_BACKEND.getInteger(GPU_MEMORY_INFO_CURRENT_AVAILABLE_VIDMEM_NVX) * 1024L;
        final long totalAvail = BackendManager.RENDER_BACKEND.getInteger(GPU_MEMORY_INFO_TOTAL_AVAILABLE_MEMORY_NVX) * 1024L;
        final long dedicated = BackendManager.RENDER_BACKEND.getInteger(GPU_MEMORY_INFO_DEDICATED_VIDMEM_NVX) * 1024L;
        final int evictions = BackendManager.RENDER_BACKEND.getInteger(GPU_MEMORY_INFO_EVICTION_COUNT_NVX);
        final long evicted = BackendManager.RENDER_BACKEND.getInteger(GPU_MEMORY_INFO_EVICTED_MEMORY_NVX) * 1024L;
        return String.format("GL_NVX_gpu_memory_info free %s, total available %s, dedicated %s, evictions %d, evicted %s",
            mib(free), mib(totalAvail), mib(dedicated), evictions, mib(evicted));
    }

    private static String dims(GlImage image) {
        if (image.getDepth() > 0) return image.getWidth() + "x" + image.getHeight() + "x" + image.getDepth();
        if (image.getHeight() > 0) return image.getWidth() + "x" + image.getHeight();
        return Integer.toString(image.getWidth());
    }

    static long texelBytes(InternalTextureFormat format, int width, int height, int depth) {
        return (long) Math.max(width, 1) * Math.max(height, 1) * Math.max(depth, 1) * bytesPerTexel(format);
    }

    static String mib(long bytes) {
        return String.format("%.1f MiB", bytes / (double) MIB);
    }

    /** Nominal size of one texel. GL_RGBA (the default colortex format) is counted as RGBA8, as drivers store it. */
    static int bytesPerTexel(InternalTextureFormat format) {
        if (format == null) return 4;
        return switch (format) {
            case R8, R8_SNORM, R8I, R8UI, RGBA2, R3_G3_B2 -> 1;
            case RG8, RG8_SNORM, RG8I, RG8UI, R16, R16_SNORM, R16F, R16I, R16UI, RGBA4, RGB5_A1, RGB565 -> 2;
            case RGB8, RGB8_SNORM, RGB8I, RGB8UI -> 3;
            case RGBA, RGBA8, RGBA8_SNORM, RGBA8I, RGBA8UI, RG16, RG16_SNORM, RG16F, RG16I, RG16UI, R32F, R32I, R32UI,
                 RGB10_A2, RGB10_A2UI, R11F_G11F_B10F, RGB9_E5 -> 4;
            case RGB16, RGB16_SNORM, RGB16F, RGB16I, RGB16UI -> 6;
            case RGBA16, RGBA16_SNORM, RGBA16F, RGBA16I, RGBA16UI, RG32F, RG32I, RG32UI -> 8;
            case RGB32F, RGB32I, RGB32UI -> 12;
            case RGBA32F, RGBA32I, RGBA32UI -> 16;
            default -> 4;
        };
    }

    private static int depthBytes(DepthBufferFormat format) {
        if (format == null) return 4;
        return switch (format) {
            case DEPTH16 -> 2;
            case DEPTH32F_STENCIL8 -> 8;
            default -> 4;
        };
    }

    private static void write(String line) {
        if (capped || failed) return;
        try {
            if (out == null) out = open();
            final String stamped = new SimpleDateFormat("HH:mm:ss.SSS").format(new Date()) + " " + line + "\n";
            written += stamped.length();
            if (written > MAX_BYTES) {
                out.write("Log reached 4 MB; no more lines this launch.\n");
                capped = true;
            } else {
                out.write(stamped);
            }
            out.flush();
        } catch (IOException | RuntimeException e) {
            failed = true; // never let logging break rendering
        }
    }

    private static BufferedWriter open() throws IOException {
        final File home = Launch.minecraftHome != null ? Launch.minecraftHome : new File(".");
        final File dir = new File(home, "logs");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + dir);
        return new BufferedWriter(new OutputStreamWriter(
            new FileOutputStream(new File(dir, "angelica-vram.log"), false), StandardCharsets.UTF_8));
    }
}
