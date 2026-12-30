package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ProgramSource;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.StringPair;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Runs {@link TerrainPrepassInjector} on real shader packs and writes what it decided, plus the generated shaders, for
 * a GLSL compiler to check. Set PREPASS_SURVEY_LIST to a file with one "name|path to shaders folder|options file or
 * empty" per line, and PREPASS_SURVEY_OUT to an output folder. Skipped otherwise; no pack files belong in this repo.
 */
@GLCoreTest
@EnabledIfEnvironmentVariable(named = "PREPASS_SURVEY_LIST", matches = ".+")
class TerrainPrepassPackSurveyTest {

    @Test
    void surveyPacks() throws IOException {
        Reflect.setStatic(RenderSystem.class, "supportsImageLoadStore", true);
        Reflect.setStatic(RenderSystem.class, "supportsSSBO", true);
        if (net.minecraft.launchwrapper.Launch.blackboard == null) net.minecraft.launchwrapper.Launch.blackboard = new HashMap<>();
        net.minecraft.launchwrapper.Launch.blackboard.putIfAbsent("fml.deobfuscatedEnvironment", Boolean.FALSE);
        final int savedMaxGlsl = TransformTestSupport.pinGlslVersion(460);
        final Path out = Files.createDirectories(Paths.get(System.getenv("PREPASS_SURVEY_OUT")));
        final List<String> report = new ArrayList<>();
        try {
            for (final String line : Files.readAllLines(Paths.get(System.getenv("PREPASS_SURVEY_LIST")))) {
                if (line.trim().isEmpty()) continue;
                final String[] parts = line.split("\\|", -1);
                try {
                    final Map<String, String> options = parts.length > 2 ? readOptions(parts[2]) : new HashMap<>();
                    final ShaderPack pack = survey(parts[0], Paths.get(parts[1]), options, out, report);
                    final int mixes = Integer.parseInt(System.getenv().getOrDefault("PREPASS_SURVEY_MIXES", "0"));
                    final Random random = new Random(parts[0].hashCode());
                    for (int i = 0; i < mixes; i++) {
                        final String name = parts[0] + ".mix" + i;
                        try {
                            survey(name, Paths.get(parts[1]), mixOptions(pack, random), out, report);
                        } catch (Exception | Error e) {
                            report.add(name + "|-|ERROR|" + e + " at " + java.util.Arrays.stream(e.getStackTrace()).filter(f -> f.getClassName().contains("iris")).findFirst().orElse(null));
                        }
                    }
                } catch (Exception | Error e) {
                    report.add(parts[0] + "|-|ERROR|" + e);
                    e.printStackTrace();
                }
            }
        } finally {
            TransformTestSupport.restoreGlslVersion(savedMaxGlsl);
        }
        Files.write(out.resolve("report.txt"), report);
    }

    private static Map<String, String> readOptions(String file) throws IOException {
        final Map<String, String> options = new HashMap<>();
        if (file.isEmpty()) return options;
        for (final String line : Files.readAllLines(Paths.get(file))) {
            final int eq = line.indexOf('=');
            if (eq > 0 && !line.startsWith("#")) options.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
        }
        return options;
    }

    /** A quarter of the pack's options moved off their defaults, to reach code paths the defaults leave out. */
    private static Map<String, String> mixOptions(ShaderPack pack, Random random) {
        final Map<String, String> options = new HashMap<>();
        final var set = pack.getShaderPackOptions().getOptionSet();
        set.getBooleanOptions().forEach((name, option) -> {
            if (random.nextInt(4) == 0) options.put(name, String.valueOf(!option.getOption().getDefaultValue()));
        });
        set.getStringOptions().forEach((name, option) -> {
            final List<String> values = option.getOption().getAllowedValues();
            if (random.nextInt(4) == 0) options.put(name, values.get(random.nextInt(values.size())));
        });
        return options;
    }

    private static ShaderPack survey(String name, Path shaders, Map<String, String> changed, Path out, List<String> report) throws IOException {
        final ShaderPack pack = new ShaderPack(shaders, changed, defines());
        final ProgramSet programs = overworld(pack);
        final Optional<ProgramSource> terrain = Stream.of(programs.getGbuffersTerrain(), programs.getGbuffersTexturedLit(), programs.getGbuffersTextured(), programs.getGbuffersBasic())
            .filter(Optional::isPresent).findFirst().orElse(Optional.empty());
        layer(name, "solid", programs.getGbuffersTerrainSolid().isPresent() ? programs.getGbuffersTerrainSolid() : terrain, out, report);
        layer(name, "cutout", programs.getGbuffersTerrainCutout().isPresent() ? programs.getGbuffersTerrainCutout() : terrain, out, report);
        bakedItems(name, new net.coderbot.iris.shaderpack.ProgramFallbackResolver(programs).resolve(net.coderbot.iris.shaderpack.loading.ProgramId.Block), report);
        return pack;
    }

    /** The pack's block entity program drawing baked item icons has to compile and link in every terrain vertex format. */
    private static void bakedItems(String name, Optional<ProgramSource> source, List<String> report) {
        if (source.isEmpty()) {
            report.add(name + "|items|NO PROGRAM|");
            return;
        }
        final ProgramSource program = source.get();
        for (final VertexFetchMode mode : new VertexFetchMode[] {VertexFetchMode.ATTRIBUTES, VertexFetchMode.PULLED}) {
            String result;
            try {
                final Map<PatchShaderType, String> patched = TransformPatcher.patchBakedItems(program.getVertexSource().orElse(null), program.getGeometrySource().orElse(null),
                    program.getFragmentSource().orElse(null), mode == VertexFetchMode.PULLED ? new com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType()
                        : new com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisExtendedChunkVertexType(), mode);
                final boolean reads = program.getFragmentSource().orElse("").contains("currentRenderedItemId");
                final List<net.coderbot.iris.gl.shader.GlShader> shaders = new ArrayList<>();
                patched.forEach((type, text) -> {
                    if (text != null && type != PatchShaderType.COMPUTE) shaders.add(new net.coderbot.iris.gl.shader.GlShader(type.glShaderType, name + "_items", text));
                });
                final int linked = net.coderbot.iris.gl.shader.ProgramCreator.create(name + "_items", shaders.toArray(new net.coderbot.iris.gl.shader.GlShader[0]));
                com.gtnewhorizons.angelica.glsm.GLSMPrograms.glDeleteProgram(linked);
                result = "LINKED" + (reads ? " (mentions the item id)" : "");
            } catch (RuntimeException e) {
                result = "FAILED " + e;
            }
            report.add(name + "|items " + mode + "|" + result + "|" + program.getName());
        }
    }

    /** ShaderPack.getProgramSet without the running world it asks for. */
    private static ProgramSet overworld(ShaderPack pack) {
        final java.util.Set<String> folders = Reflect.get(pack, "foldersWithShaderFiles");
        for (final String folder : new String[] {"world0", "overworld"}) {
            if (!folders.contains(folder)) continue;
            try {
                final java.lang.reflect.Method method = ShaderPack.class.getDeclaredMethod("getFolderProgramSet", String.class);
                method.setAccessible(true);
                final ProgramSet set = (ProgramSet) method.invoke(pack, folder);
                if (set != null) return set;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        return Reflect.get(pack, "base");
    }

    private static void layer(String name, String layer, Optional<ProgramSource> source, Path out, List<String> report) throws IOException {
        if (source.isEmpty()) {
            report.add(name + "|" + layer + "|NO PROGRAM|");
            return;
        }
        final ProgramSource program = source.get();
        final Map<PatchShaderType, String> patched = TransformPatcher.patchCeleritasTerrain(program.getVertexSource().orElse(null),
            program.getGeometrySource().orElse(null), program.getFragmentSource().orElse(null),
            new com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisExtendedChunkVertexType(), VertexFetchMode.ATTRIBUTES, true);
        final String vertex = patched.get(PatchShaderType.VERTEX);
        final String fragment = patched.get(PatchShaderType.FRAGMENT);
        final int[] drawBuffers = program.getDirectives().getDrawBuffers();
        final long start = System.nanoTime();
        final TerrainPrepassInjector.Result result = TerrainPrepassInjector.inject(vertex, patched.get(PatchShaderType.GEOMETRY), fragment, drawBuffers);
        for (final VertexFetchMode pulled : new VertexFetchMode[] {VertexFetchMode.PULLED, VertexFetchMode.PULLED_STORAGE}) {
            // The game picks one of these where it can; the decision must not depend on it.
            final Map<PatchShaderType, String> other = TransformPatcher.patchCeleritasTerrain(program.getVertexSource().orElse(null), program.getGeometrySource().orElse(null),
                program.getFragmentSource().orElse(null), new com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType(), pulled, true);
            final TerrainPrepassInjector.Result same = TerrainPrepassInjector.inject(other.get(PatchShaderType.VERTEX), other.get(PatchShaderType.GEOMETRY), other.get(PatchShaderType.FRAGMENT), drawBuffers);
            if (!java.util.Objects.equals(same.refusal(), result.refusal())) report.add(name + "|" + layer + "|MODE DIFFERS " + pulled + "|" + same.refusal());
        }
        final long ms = (System.nanoTime() - start) / 1_000_000;
        final String base = name + "." + layer;
        write(out.resolve(base + ".vert"), vertex);
        write(out.resolve(base + ".orig.frag"), fragment);
        if (result.vertex() != null) write(out.resolve(base + ".prepass.vert"), result.vertex());
        if (patched.get(PatchShaderType.GEOMETRY) != null) write(out.resolve(base + ".geom"), patched.get(PatchShaderType.GEOMETRY));
        if (result.fragment() != null) write(out.resolve(base + ".prepass.frag"), result.fragment());
        final String own = fragment.contains("nhTerrainPrepass") ? " [has its own prepass uniform]" : "";
        final String buffers = java.util.Arrays.stream(drawBuffers).mapToObj(String::valueOf).collect(Collectors.joining(","));
        report.add(name + "|" + layer + "|" + (result.fragment() != null ? "OK" : "FALLBACK") + "|" + (result.refusal() == null ? "" : result.refusal()) + own + "|draws " + buffers + "|" + program.getName() + "|" + ms + " ms|alphaTest " + fragment.contains("iris_alphaTestPass("));
    }

    private static void write(Path path, String text) throws IOException {
        if (text != null) Files.write(path, text.getBytes(StandardCharsets.UTF_8));
    }

    /** The defines Angelica gives packs on an NVIDIA card under Linux; see StandardMacros. */
    private static List<StringPair> defines() {
        final List<StringPair> defines = new ArrayList<>();
        final String[] flags = {"MC_OS_LINUX", "MC_GL_VENDOR_NVIDIA", "MC_GL_RENDERER_GEFORCE", "MC_NORMAL_MAP", "MC_SPECULAR_MAP", "IS_ANGELICA",
            "ANGELICA_SHADOW_TERRAIN_GEN", "IS_IRIS", "IRIS_HAS_TRANSLUCENCY_SORTING", "DISTANT_HORIZONS", "MC_GL_ARB_shader_image_load_store",
            "MC_GL_ARB_compute_shader", "MC_GL_ARB_shader_storage_buffer_object", "MC_GL_ARB_gpu_shader5", "MC_GL_ARB_derivative_control"};
        for (final String flag : flags) defines.add(new StringPair(flag, ""));
        final String[][] values = {{"MC_VERSION", "10710"}, {"MC_GL_VERSION", "460"}, {"MC_GLSL_VERSION", "460"}, {"MC_RENDER_QUALITY", "1.0"},
            {"MC_SHADOW_QUALITY", "1.0"}, {"IRIS_VERSION", "10803"}, {"MAX_COLOR_BUFFERS", "16"}, {"ANGELICA_VERSION", "20252"}};
        for (final String[] value : values) defines.add(new StringPair(value[0], value[1]));
        defines.add(new StringPair("MC_HAND_DEPTH", "0.125"));
        final String[] dhBlocks = {"UNKNOWN", "LEAVES", "STONE", "WOOD", "METAL", "DIRT", "LAVA", "DEEPSLATE", "SNOW", "SAND", "TERRACOTTA", "NETHER_STONE", "WATER", "GRASS", "AIR", "ILLUMINATED"};
        for (int i = 0; i < dhBlocks.length; i++) defines.add(new StringPair("DH_BLOCK_" + dhBlocks[i], String.valueOf(i)));
        for (final net.coderbot.iris.pipeline.WorldRenderingPhase phase : net.coderbot.iris.pipeline.WorldRenderingPhase.values()) {
            defines.add(new StringPair("MC_RENDER_STAGE_" + phase.name(), String.valueOf(phase.ordinal())));
        }
        return defines;
    }
}
