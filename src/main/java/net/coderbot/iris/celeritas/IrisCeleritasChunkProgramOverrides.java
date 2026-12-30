package net.coderbot.iris.celeritas;

import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLDebug;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import com.gtnewhorizons.angelica.rendering.celeritas.TerrainDepthPrepass;
import com.gtnewhorizons.angelica.rendering.celeritas.TerrainVertexFormats;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.gl.blending.BufferBlendOverride;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.TerrainPrepassInjector;
import net.coderbot.iris.shadows.ShadowRenderingState;
import org.embeddedt.embeddium.impl.gl.GlObject;
import org.embeddedt.embeddium.impl.gl.shader.GlProgram;
import org.embeddedt.embeddium.impl.gl.shader.GlShader;
import org.embeddedt.embeddium.impl.gl.shader.ShaderType;
import org.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import org.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import org.embeddedt.embeddium.impl.gl.shader.ShaderBindingContext;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.KHRDebug;

import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public class IrisCeleritasChunkProgramOverrides {
    private final EnumMap<IrisTerrainPass, GlProgram<ChunkShaderInterface>> programs = new EnumMap<>(IrisTerrainPass.class);
    private final EnumMap<IrisTerrainPass, DepthPrepassProgram> depthPrepassPrograms = new EnumMap<>(IrisTerrainPass.class);
    private boolean shadersCreated = false;
    private int versionCounterForShaderReload = -1;

    @Nullable
    private static GlShader createVertexShader(CeleritasTerrainPipeline.PassInfo info, Optional<String> source) {
        return source.map(s -> new GlShader(ShaderType.VERTEX,
            info.sourceName() + ".vsh", s))
            .orElse(null);
    }

    @Nullable
    private GlShader createGeometryShader(IrisTerrainPass pass, CeleritasTerrainPipeline pipeline) {
        final CeleritasTerrainPipeline.PassInfo info = pipeline.getPassInfo(pass);
        final Optional<String> source = info.sources().get(PatchShaderType.GEOMETRY);

        return source.map(s -> new GlShader(ShaderType.GEOM,
            info.sourceName() + ".gsh", s))
            .orElse(null);
    }

    @Nullable
    private static GlShader createFragmentShader(CeleritasTerrainPipeline.PassInfo info, Optional<String> source) {
        return source.map(s -> new GlShader(ShaderType.FRAGMENT,
            info.sourceName() + ".fsh", s))
            .orElse(null);
    }

    @Nullable
    private static ProgramBinaryCache.Key cacheKey(CeleritasTerrainPipeline.PassInfo passInfo, Optional<String> vertexSource, Optional<String> fragmentSource, ChunkVertexType vertexType) {
        if (!ProgramBinaryCache.isEnabled()) return null;
        final String vertex = vertexSource.orElse(null);
        final String geometry = passInfo.sources().get(PatchShaderType.GEOMETRY).orElse(null);
        final String fragment = fragmentSource.orElse(null);
        if (vertex == null || fragment == null) return null;

        final ProgramBinaryCache.Key key = ProgramBinaryCache.key();
        int attrIndex = 0;
        for (var attr : vertexType.getLayout().vertex().getAttributes()) {
            key.attribute(attr.getName(), attrIndex++);
        }
        key.stage(ShaderType.VERTEX.id, vertex);
        if (geometry != null) key.stage(ShaderType.GEOM.id, geometry);
        key.stage(ShaderType.FRAGMENT.id, fragment);
        return key;
    }

    private static final class SavedProgram extends GlProgram<ChunkShaderInterface> {
        SavedProgram(int program, Function<ShaderBindingContext, ChunkShaderInterface> factory) {
            super(program, factory);
        }
    }

    @Nullable
    private GlProgram<ChunkShaderInterface> createShader(IrisTerrainPass pass, CeleritasTerrainPipeline pipeline, ChunkVertexType vertexType) {
        final var sources = pipeline.getPassInfo(pass).sources();
        return createShader("iris:celeritas-chunk-" + pass.getName(), pass, pipeline, vertexType, sources.get(PatchShaderType.VERTEX), sources.get(PatchShaderType.FRAGMENT));
    }

    @Nullable
    private GlProgram<ChunkShaderInterface> createShader(String name, IrisTerrainPass pass, CeleritasTerrainPipeline pipeline, ChunkVertexType vertexType,
                                                         Optional<String> vertexSource, Optional<String> fragmentSource) {
        final VertexFetchMode fetchMode = VertexFetchMode.select(vertexType.getLayout());
        final CeleritasTerrainPipeline.PassInfo passInfo = pipeline.getPassInfo(pass);
        final BlendModeOverride blendOverride = passInfo.blendModeOverride();
        final List<BufferBlendOverride> bufferOverrides = passInfo.bufferBlendOverrides();
        final Function<ShaderBindingContext, ChunkShaderInterface> factory = context -> {
            final GlObject program = (GlObject) context;
            try {
                return new IrisCeleritasChunkShaderInterface(program.handle(), context, pipeline, pass.isShadow(), blendOverride, bufferOverrides, pipeline.getCustomUniforms());
            } catch (RuntimeException e) {
                program.delete();
                throw e;
            }
        };

        final ProgramBinaryCache.Key cacheKey = cacheKey(passInfo, vertexSource, fragmentSource, vertexType);
        if (cacheKey != null) {
            final int saved = ProgramBinaryCache.load(cacheKey);
            if (saved != 0) {
                GLDebug.nameObject(KHRDebug.GL_PROGRAM, saved, name);
                return new SavedProgram(saved, factory);
            }
        }

        GlShader vertShader = null;
        GlShader geomShader = null;
        GlShader fragShader = null;
        try {
            vertShader = createVertexShader(passInfo, vertexSource);
            geomShader = createGeometryShader(pass, pipeline);
            fragShader = createFragmentShader(passInfo, fragmentSource);
            if (vertShader == null || fragShader == null) return null;

            final GlProgram.Builder builder = GlProgram.builder(name);

            builder.attachShader(vertShader);
            if (geomShader != null) {
                builder.attachShader(geomShader);
            }
            builder.attachShader(fragShader);

            if (fetchMode == VertexFetchMode.ATTRIBUTES) {
                builder.bindAttributes(vertexType.getLayout().vertex(), 0);
            }

            final GlProgram<ChunkShaderInterface> program = builder.link(factory);
            if (cacheKey != null) {
                ProgramBinaryCache.save(cacheKey, program.handle());
            }
            return program;
        } finally {
            if (vertShader != null) vertShader.delete();
            if (geomShader != null) geomShader.delete();
            if (fragShader != null) fragShader.delete();
        }
    }

    @Nullable
    private GlProgram<ChunkShaderInterface> createShaderOrFallBack(IrisTerrainPass pass, CeleritasTerrainPipeline pipeline, ChunkVertexType vertexType) {
        try {
            return createShader(pass, pipeline, vertexType);
        } catch (ProgramSamplers.OutOfTextureUnitsException e) {
            // Icons alone are no reason to give up vertex pulling for the terrain
            if (pass == IrisTerrainPass.GBUFFER_ITEMS || VertexFetchMode.select(vertexType.getLayout()) != VertexFetchMode.PULLED) throw e;
            TerrainVertexFormats.useAttributesForCurrentPack();
            return null;
        }
    }

    /**
     * Create shaders for all Iris terrain passes.
     */
    public void createShaders(CeleritasTerrainPipeline pipeline, RenderPassConfiguration<?> configuration) {
        createShaders(pipeline, pass -> createShaderOrFallBack(pass, pipeline, pass.toTerrainPass(configuration).vertexType()));
    }

    public void createShaders(CeleritasTerrainPipeline pipeline, ChunkVertexType vertexType) {
        createShaders(pipeline, pass -> createShader(pass, pipeline, vertexType));
        createDepthPrepasses(pipeline, vertexType);
    }

    /**
     * Whether the pack can draw baked item icons, which takes a block entity program that can read the chunk mesh. No
     * other program will do: this is the one a pack lights icons with. Asked before any icon is baked.
     */
    public boolean canDrawItems(RenderPassConfiguration<?> configuration) {
        dropShadersAfterReload();
        final CeleritasTerrainPipeline pipeline = currentTerrainPipeline();
        // Not known yet: the program is built along with the others
        if (pipeline == null || !shadersCreated) return true;
        createItemsProgram(pass -> createShaderOrFallBack(pass, pipeline, pass.toTerrainPass(configuration).vertexType()));
        return programs.get(IrisTerrainPass.GBUFFER_ITEMS) != null;
    }

    private void createItemsProgram(Function<IrisTerrainPass, GlProgram<ChunkShaderInterface>> create) {
        if (programs.containsKey(IrisTerrainPass.GBUFFER_ITEMS)) return;
        GlProgram<ChunkShaderInterface> program = null;
        try {
            program = create.apply(IrisTerrainPass.GBUFFER_ITEMS);
        } catch (RuntimeException e) {
            Iris.logger.error("The pack's block entity program can't draw baked item icons, so icons stay live with this pack", e);
        }
        programs.put(IrisTerrainPass.GBUFFER_ITEMS, program);
    }

    /** Built with the pack's other programs, so the wait lands on the pack load and not on a frame in game. */
    private void createDepthPrepasses(CeleritasTerrainPipeline pipeline, ChunkVertexType vertexType) {
        if (!AngelicaConfig.terrainDepthPrepassAuto || pipeline == null) return;
        depthPrepass(IrisTerrainPass.GBUFFER_SOLID, pipeline, vertexType);
        depthPrepass(IrisTerrainPass.GBUFFER_CUTOUT, pipeline, vertexType);
    }

    private void createShaders(CeleritasTerrainPipeline pipeline, Function<IrisTerrainPass, GlProgram<ChunkShaderInterface>> create) {
        if (pipeline != null) {
            for (IrisTerrainPass pass : IrisTerrainPass.VALUES) {
                if (pass == IrisTerrainPass.GBUFFER_ITEMS) continue;
                if (pass.isShadow() && !pipeline.hasShadowPass()) {
                    this.programs.put(pass, null);
                    continue;
                }
                try {
                    this.programs.put(pass, create.apply(pass));
                } catch (RuntimeException e) {
                    throw new ShaderCompileException(pipeline.getPassInfo(pass).sourceName(), e);
                }
            }
            if (AngelicaConfig.bakeStorageIcons) createItemsProgram(create);
        } else {
            deleteShaders();
        }
        shadersCreated = true;
    }

    public void prepareShaders(CeleritasTerrainPipeline pipeline) {
        versionCounterForShaderReload = Iris.getPipelineManager().getVersionCounterForSodiumShaderReload();
        deleteShaders();
        final long start = System.nanoTime();
        final ChunkVertexType vertexType = TerrainVertexFormats.forShaders();
        try {
            createShaders(pipeline, pass -> createShaderOrFallBack(pass, pipeline, vertexType));
            createDepthPrepasses(pipeline, vertexType);
        } catch (RuntimeException e) {
            deleteShaders();
            Iris.logger.warn("Failed to build the terrain programs, trying again at the first terrain draw", e);
            return;
        }
        // A texture unit fallback changes the format the renderer is built with, so these no longer match it
        if (TerrainVertexFormats.forShaders() != vertexType) deleteShaders();
        Iris.logger.info("[Load #{}] DWRP phase=terrain elapsed_ms={}", Iris.getShaderPackLoadId(), String.format("%.1f", (System.nanoTime() - start) / 1_000_000.0));
    }

    @Nullable
    public GlProgram<ChunkShaderInterface> getProgramOverride(TerrainRenderPass pass, RenderPassConfiguration<?> configuration) {
        dropShadersAfterReload();
        final CeleritasTerrainPipeline celeritasPipeline = currentTerrainPipeline();

        if (!shadersCreated) {
            try {
                createShaders(celeritasPipeline, configuration);
            } catch (RuntimeException e) {
                deleteShaders();
                shadersCreated = true;
                Iris.terrainFailed(e);
            }
        }

        final boolean isShadow = ShadowRenderingState.areShadowsCurrentlyBeingRendered();
        if (isShadow) {
            if (celeritasPipeline != null && !celeritasPipeline.hasShadowPass()) {
                throw new IllegalStateException("Shadow program requested, but shader pack has no shadow pass");
            }
        }
        return programs.get(IrisTerrainPass.fromTerrainPass(pass, isShadow));
    }

    private void dropShadersAfterReload() {
        final int current = Iris.getPipelineManager().getVersionCounterForSodiumShaderReload();
        if (versionCounterForShaderReload != current) {
            versionCounterForShaderReload = current;
            deleteShaders();
        }
    }

    private static @Nullable CeleritasTerrainPipeline currentTerrainPipeline() {
        final WorldRenderingPipeline worldPipeline = Iris.getPipelineManager().getPipelineNullable();
        return worldPipeline == null ? null : worldPipeline.getCeleritasTerrainPipeline();
    }

    /** The main-view program of this layer with a depth-only path added. Built the first time it's asked for. */
    public DepthPrepassProgram getDepthPrepass(TerrainRenderPass pass, RenderPassConfiguration<?> configuration) {
        dropShadersAfterReload();
        return depthPrepass(IrisTerrainPass.fromTerrainPass(pass, false), currentTerrainPipeline(), pass.vertexType());
    }

    private DepthPrepassProgram depthPrepass(IrisTerrainPass pass, @Nullable CeleritasTerrainPipeline pipeline, ChunkVertexType vertexType) {
        return depthPrepassPrograms.computeIfAbsent(pass, p -> {
            final DepthPrepassProgram built = buildDepthPrepass(p, pipeline, vertexType);
            TerrainDepthPrepass.logBuilt(p.getName(), built.refusal());
            return built;
        });
    }

    /**
     * Whether every colour target the solid layer writes is also written by the cutout layer. Only then can hidden
     * solid blocks go unlit: a target that leaves don't write keeps the value of the block behind them.
     */
    public boolean cutoutCoversSolidTargets() {
        final CeleritasTerrainPipeline pipeline = currentTerrainPipeline();
        if (pipeline == null) return false;
        return IntStream.of(pipeline.getPassInfo(IrisTerrainPass.GBUFFER_CUTOUT).drawBuffers()).boxed().collect(Collectors.toSet())
            .containsAll(IntStream.of(pipeline.getPassInfo(IrisTerrainPass.GBUFFER_SOLID).drawBuffers()).boxed().collect(Collectors.toSet()));
    }

    private DepthPrepassProgram buildDepthPrepass(IrisTerrainPass pass, @Nullable CeleritasTerrainPipeline pipeline, ChunkVertexType vertexType) {
        if (pipeline == null) return DepthPrepassProgram.refused("the pack has no terrain pipeline");
        if (!RenderSystem.isOpenGL()) return DepthPrepassProgram.refused("only the OpenGL backend is supported");
        try {
            final CeleritasTerrainPipeline.PassInfo info = pipeline.getPassInfo(pass);
            final TerrainPrepassInjector.Result result = TerrainPrepassInjector.inject(
                info.sources().get(PatchShaderType.VERTEX).orElse(null), info.sources().get(PatchShaderType.GEOMETRY).orElse(null),
                info.sources().get(PatchShaderType.FRAGMENT).orElse(null), info.drawBuffers());
            if (result.fragment() == null) return DepthPrepassProgram.refused(result.refusal());

            final GlProgram<ChunkShaderInterface> program = createShader("iris:celeritas-chunk-" + pass.getName() + "-prepass", pass, pipeline, vertexType,
                Optional.of(result.vertex()), Optional.of(result.fragment()));
            return program == null ? DepthPrepassProgram.refused("the pack has no terrain program for this layer") : new DepthPrepassProgram(program, null);
        } catch (RuntimeException e) {
            // The pack's own program is still there and draws the layer the normal way.
            Iris.logger.warn("Could not add a depth-only path to the shader pack's {} program", pass.getName(), e);
            return DepthPrepassProgram.refused("the depth-only path did not compile: " + e.getMessage());
        }
    }

    /** Exactly one of the two is set. */
    public record DepthPrepassProgram(@Nullable GlProgram<ChunkShaderInterface> program, @Nullable String refusal) {
        static DepthPrepassProgram refused(String why) {
            return new DepthPrepassProgram(null, why);
        }
    }

    public void deleteShaders() {
        for (DepthPrepassProgram prepass : depthPrepassPrograms.values()) {
            if (prepass.program() != null) prepass.program().delete();
        }
        depthPrepassPrograms.clear();
        for (GlProgram<?> program : programs.values()) {
            if (program != null) {
                program.delete();
            }
        }
        programs.clear();
        shadersCreated = false;
    }
}
