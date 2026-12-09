package net.coderbot.iris.shaderpack;

import com.gtnewhorizons.angelica.config.AngelicaConfig;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.blending.BufferBlendInformation;

import java.io.IOException;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which colortex targets a program set can touch, for lazy render targets (irisLazyRenderTargets).
 *
 * <p>Built from the preprocessed sources Angelica compiles, so code inside a pack's disabled #ifdef blocks does not
 * count. An index is referenced when any of these name it:
 * <ul>
 *   <li>a sampler or image name in any stage of any program or compute source: colortexN, colorimgN, gaux1-4, and
 *       the legacy gcolor / gdepth / gnormal / composite (as whole words, comments included);</li>
 *   <li>a clear or mipmap directive (colortexNClear, colortexNClearColor, colortexNMipmapEnabled and legacy forms);</li>
 *   <li>the DRAWBUFFERS / RENDERTARGETS outputs of any non-shadow program (shadow programs write shadowcolor);</li>
 *   <li>shaders.properties: size.buffer, flip and blend entries, and per-program mipmap and flip settings.</li>
 * </ul>
 * colortex0 is always referenced: Angelica itself copies it to the screen and attaches it to depth-only framebuffers.
 * When anything goes wrong the scan marks every index referenced, so it can over-allocate but never under-allocate.
 */
public final class RenderTargetUsage {

    /**
     * One match per sampler, image or directive name. Group 1/2: colortex|colorimg and its number; group 3: gaux number;
     * group 4: a legacy name. The optional directive suffix is part of the word, so colortex5Format does not match.
     */
    private static final Pattern NAME = Pattern.compile(
        "\\b(?:(colortex|colorimg)(\\d{1,2})|gaux([1-4])|(gcolor|gdepth|gnormal|composite))(?:Clear|ClearColor|MipmapEnabled)?\\b");

    private static volatile boolean reloadPending;

    private final boolean[] referenced;
    private final String[] reasons;
    private final boolean complete;

    private RenderTargetUsage(int count, boolean complete) {
        this.referenced = new boolean[count];
        this.reasons = new String[count];
        this.complete = complete;
    }

    /** Scans a program set. Never throws: on failure every index is referenced. */
    public static RenderTargetUsage scan(ProgramSet programs, int targetCount) {
        try {
            final RenderTargetUsage usage = new RenderTargetUsage(targetCount, true);
            usage.mark(0, "always kept (final copy and depth-only framebuffers)");

            for (ProgramSource source : programs.getAllProgramSources()) {
                final String name = source.getName();
                usage.scanText(source.getVertexSource(), name + ".vsh");
                usage.scanText(source.getGeometrySource(), name + ".gsh");
                usage.scanText(source.getTessControlSource(), name + ".tcs");
                usage.scanText(source.getTessEvalSource(), name + ".tes");
                usage.scanText(source.getFragmentSource(), name + ".fsh");

                final ProgramDirectives directives = source.getDirectives();
                if (directives == null) continue;
                if (!isShadowProgram(name) && source.isValid()) {
                    for (int buffer : directives.getDrawBuffers()) usage.mark(buffer, "drawn by " + name);
                }
                for (int buffer : directives.getMipmappedBuffers()) usage.mark(buffer, "mipmapped in " + name);
                for (int buffer : directives.getExplicitFlips().keySet()) usage.mark(buffer, "flip in " + name);
                for (BufferBlendInformation blend : directives.getBufferBlendOverrides()) usage.mark(blend.getIndex(), "blend in " + name);
            }

            for (ComputeSource source : programs.getAllComputeSources()) {
                usage.scanText(source.getSource(), source.getName() + ".csh");
            }

            final PackDirectives packDirectives = programs.getPackDirectives();
            for (String buffer : packDirectives.getTextureScaleOverrideNames()) usage.markName(buffer, "size.buffer." + buffer);
            for (String buffer : packDirectives.getExplicitFlipBufferNames()) usage.markName(buffer, "flip.*." + buffer);
            return usage;
        } catch (RuntimeException e) {
            Iris.logger.warn("Lazy render targets: scanning the pack failed, keeping every colortex target full size", e);
            final RenderTargetUsage all = new RenderTargetUsage(targetCount, false);
            for (int i = 0; i < targetCount; i++) all.mark(i, "scan failed, see the main log");
            return all;
        }
    }

    private static boolean isShadowProgram(String name) {
        return name.startsWith("shadow") || name.equals("dh_shadow");
    }

    private void scanText(Optional<String> text, String where) {
        if (!text.isPresent()) return;
        final Matcher matcher = NAME.matcher(text.get());
        while (matcher.find()) {
            final int index;
            if (matcher.group(2) != null) {
                index = Integer.parseInt(matcher.group(2));
            } else if (matcher.group(3) != null) {
                index = 3 + Integer.parseInt(matcher.group(3));
            } else {
                index = PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.indexOf(matcher.group(4));
            }
            mark(index, matcher.group() + " in " + where);
        }
    }

    private void markName(String buffer, String reason) {
        int index = PackRenderTargetDirectives.LEGACY_RENDER_TARGETS.indexOf(buffer);
        if (index < 0 && buffer.startsWith("colortex")) {
            try {
                index = Integer.parseInt(buffer.substring("colortex".length()));
            } catch (NumberFormatException ignored) {
                // not a colortex name
            }
        }
        mark(index, reason);
    }

    private void mark(int index, String reason) {
        if (index < 0 || index >= referenced.length || referenced[index]) return;
        referenced[index] = true;
        reasons[index] = reason;
    }

    public int getTargetCount() {
        return referenced.length;
    }

    public boolean isReferenced(int index) {
        return index < 0 || index >= referenced.length || referenced[index];
    }

    /** The first thing found that references the index, or null when nothing does. */
    public String getReason(int index) {
        return index >= 0 && index < reasons.length ? reasons[index] : null;
    }

    /** False when the scan failed and every index was marked referenced. */
    public boolean isComplete() {
        return complete;
    }

    /**
     * Called by the irisLazyRenderTargets tick box when its value changes: the shader pack is reloaded on the next
     * client tick, so the new setting applies without a restart.
     */
    public static void requestReload() {
        reloadPending = true;
    }

    /** Called once per client tick. */
    public static void reloadPackIfPending() {
        if (!reloadPending) return;
        reloadPending = false;
        if (!Iris.getCurrentPack().isPresent()) return;
        try {
            Iris.logger.info("Reloading shaders: lazy render targets turned {}", AngelicaConfig.irisLazyRenderTargets ? "on" : "off");
            Iris.reload();
        } catch (IOException e) {
            Iris.logger.error("Error reloading shader pack after toggling lazy render targets", e);
        }
    }

    /** For tests and logs: the referenced indices as a compact list, e.g. "0-8, 12-14". */
    public String describeReferenced() {
        final StringBuilder sb = new StringBuilder();
        int start = -1;
        for (int i = 0; i <= referenced.length; i++) {
            final boolean ref = i < referenced.length && referenced[i];
            if (ref && start < 0) start = i;
            if (!ref && start >= 0) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(start);
                if (i - 1 > start) sb.append('-').append(i - 1);
                start = -1;
            }
        }
        return sb.length() == 0 ? "none" : sb.toString();
    }

    /** One line for logs: the referenced indices, or "not scanned". */
    public static String describe(RenderTargetUsage usage) {
        if (usage == null) return "not scanned";
        return "referenced " + usage.describeReferenced() + (usage.isComplete() ? "" : " (scan failed)");
    }
}
