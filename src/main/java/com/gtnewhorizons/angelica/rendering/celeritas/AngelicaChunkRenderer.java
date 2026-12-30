package com.gtnewhorizons.angelica.rendering.celeritas;

import com.gtnewhorizons.angelica.AngelicaMod;
import com.gtnewhorizons.angelica.client.rendering.AngelicaFogService;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.rendering.culling.GpuTerrainCuller;
import com.gtnewhorizons.angelica.glsm.profiling.Tracy;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import com.gtnewhorizons.angelica.rendering.TextureSamplers;
import com.gtnewhorizons.angelica.rendering.celeritas.api.IrisShaderProvider;
import com.gtnewhorizons.angelica.rendering.celeritas.api.IrisShaderProviderHolder;
import com.gtnewhorizons.angelica.rendering.culling.GpuCulling;
import com.gtnewhorizons.angelica.rendering.tebake.IconSheet;
import com.gtnewhorizons.angelica.rendering.translucency.TranslucencyLayers;
import me.jellysquid.mods.sodium.client.gui.SodiumGameOptions;
import me.jellysquid.mods.sodium.client.gui.options.named.MultiDrawMode;
import com.gtnewhorizons.angelica.rendering.voxelization.SdlShadowVoxelizationSink;
import com.gtnewhorizons.angelica.rendering.voxelization.ShadowVoxelizer;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.coderbot.iris.Iris;
import net.coderbot.iris.celeritas.IrisCeleritasChunkShaderInterface;
import net.coderbot.iris.gl.program.ComputeProgram;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.samplers.IrisSamplers;
import net.coderbot.iris.shadows.ShadowRenderingState;
import net.minecraft.client.Minecraft;
import net.coderbot.iris.uniforms.SystemTimeUniforms;
import org.embeddedt.embeddium.impl.gl.device.CommandList;
import org.embeddedt.embeddium.impl.gl.device.DirectMultiDrawBatch;
import org.embeddedt.embeddium.impl.gl.device.MultiDrawBatch;
import org.embeddedt.embeddium.impl.gl.device.RenderDevice;
import org.embeddedt.embeddium.impl.gl.shader.GlProgram;
import org.embeddedt.embeddium.impl.gl.shader.GlShader;
import org.embeddedt.embeddium.impl.gl.shader.ShaderConstants;
import org.embeddedt.embeddium.impl.gl.shader.ShaderType;
import org.embeddedt.embeddium.impl.gl.tessellation.GlPrimitiveType;
import org.embeddedt.embeddium.impl.gl.tessellation.GlTessellation;
import org.embeddedt.embeddium.impl.render.chunk.ChunkRenderMatrices;
import org.embeddedt.embeddium.impl.render.chunk.DefaultChunkRenderer;
import org.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import org.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage;
import org.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderList;
import org.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderListIterable;
import org.embeddedt.embeddium.impl.render.chunk.multidraw.BatchAssembler;
import org.embeddedt.embeddium.impl.render.chunk.multidraw.CachedBatch;
import org.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkFogMode;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderBindingPoints;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderComponent;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderOptions;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderTextureSlot;
import org.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import org.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import org.embeddedt.embeddium.impl.render.viewport.CameraTransform;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

class AngelicaChunkRenderer extends DefaultChunkRenderer {
    private static final int BLOCK_TEXTURE_UNIT = 0;
    private static final boolean GRAPHICS_STAGE_STORAGE_WRITES = RenderSystem.supportsGraphicsStageStorageWrites();
    private static final Tracy.ZoneId Z_CHUNK_BEGIN = Tracy.zoneId("chunkBegin", Tracy.COLOR_TERRAIN);
    private static final Tracy.ZoneId Z_CHUNK_ASSEMBLE_REGION = Tracy.zoneId("chunkAssembleRegion", Tracy.COLOR_TERRAIN);

    private GlProgram<ChunkShaderInterface> irisProgram;
    private boolean terrainSamplerBound;
    private final GpuTerrainCuller culler;
    private final SdlShadowVoxelizationSink shadowVoxelSink = new SdlShadowVoxelizationSink();
    private final ReusableCachedBatch gpuBatch = new ReusableCachedBatch();
    private final Reference2ObjectOpenHashMap<TerrainRenderPass, GlProgram<ChunkShaderInterface>[]> programsByPass = new Reference2ObjectOpenHashMap<>();

    private static final ShadowVoxelizer shadowVoxelizer = new ShadowVoxelizer();
    private static final Object SHADOW_VIEW = new Object();
    private static int loggedVoxelizationSkips;

    private final boolean individualDraws;

    public AngelicaChunkRenderer(RenderDevice device, RenderPassConfiguration<?> renderPassConfiguration) {
        this(device, renderPassConfiguration, resolveBatchMode());
    }

    private AngelicaChunkRenderer(RenderDevice device, RenderPassConfiguration<?> renderPassConfiguration, MultiDrawMode mode) {
        super(device, renderPassConfiguration, AngelicaFogService.INSTANCE, GLSMGlStateService.INSTANCE, new BatchAssembler(mode == MultiDrawMode.INDIRECT));
        this.individualDraws = mode == MultiDrawMode.INDIVIDUAL;
        this.culler = createCuller();

        final IrisShaderProvider provider = IrisShaderProviderHolder.getProvider();
        if (provider != null) {
            provider.setRenderPassConfiguration(renderPassConfiguration);
        }
        if (!IrisShaderProviderHolder.isActive()) {
            renderPassConfiguration.getAllKnownRenderPasses().forEach(pass -> defaultProgram(pass, ChunkFogMode.SMOOTH));
        }
    }

    private static MultiDrawMode resolveBatchMode() {
        final MultiDrawMode configured = ClientProxy.options().advanced.multiDrawMode;
        final MultiDrawMode mode = MultiDrawModeResolver.resolve();

        if (BackendManager.RENDER_BACKEND.isIndirectRequired() && mode != MultiDrawMode.INDIRECT) {
            throw new IllegalStateException(
                "Indirect multi-draw was required by the backend but resolved mode is " + mode);
        }

        if (configured == MultiDrawMode.AUTO) {
            AngelicaMod.LOGGER.info("Multi-draw mode AUTO -> {}", mode);
        } else if (mode != configured) {
            if (mode == MultiDrawMode.INDIRECT) {
                AngelicaMod.LOGGER.info("Backend requires indirect draw; {} -> INDIRECT", configured);
            } else {
                AngelicaMod.LOGGER.warn("Indirect multi-draw not supported (requires GL 4.3 / ARB_multi_draw_indirect), falling back to Direct");
            }
        }

        return mode;
    }

    private enum VoxelizationSkip {
        NO_RENDER_LISTS("pass has no render lists"),
        NO_DEFERRED_PIPELINE("no deferred pipeline"),
        NO_VOXELIZATION_COMPUTE("pack declares no shadow voxelization");

        private final String message;

        VoxelizationSkip(String message) {
            this.message = message;
        }
    }

    private static void logVoxelizationSkipOnce(VoxelizationSkip reason) {
        final int bit = 1 << reason.ordinal();
        if ((loggedVoxelizationSkips & bit) != 0) return;
        loggedVoxelizationSkips |= bit;
        AngelicaMod.LOGGER.info("shadow voxelization skipped: {}", reason.message);
    }

    private static GpuTerrainCuller createCuller() {
        final GpuCulling.Availability availability = GpuCulling.availability();
        if (availability == GpuCulling.Availability.AVAILABLE) {
            AngelicaMod.LOGGER.info("Compute-driven chunk culling available, mode={}", GpuCulling.mode());
            return new GpuTerrainCuller(GpuCulling.culler(), GpuCulling.sectionMeta());
        }
        AngelicaMod.LOGGER.warn("GPU culling unavailable ({}); terrain will use CPU culling", availability);
        return null;
    }

    @Override
    protected void begin(TerrainRenderPass pass) {
        if (Tracy.ENABLED) Tracy.beginZone(Z_CHUNK_BEGIN);
        try {
            final IrisShaderProvider provider = IrisShaderProviderHolder.getProvider();

            // Check if Iris shaders are active and we have an override
            if (provider != null && provider.isShadersEnabled()) {
                final GlProgram<ChunkShaderInterface> packProgram = provider.getShaderOverride(pass);
                if (packProgram != null) {
                    final GlProgram<ChunkShaderInterface> override = TerrainDepthPrepass.phase() == TerrainDepthPrepass.OFF
                        ? packProgram : depthPrepassProgram(provider, pass, packProgram);
                    pass.startDrawing();
                    this.irisProgram = override;
                    this.activeProgram = override;
                    TerrainDepthPrepass.applyState();
                    override.bind();
                    override.getInterface().setupState(pass);
                    if (pass != AngelicaRenderPassConfiguration.ITEMS_PASS) bindPackTerrainSampler();
                    return;
                }
            }

            // Fall back to default shader
            this.irisProgram = null;
            beginDefault(pass);
            // No sampler for the icons: the terrain ones expect mipmaps, which the icon sheet does not have.
            if (pass == AngelicaRenderPassConfiguration.ITEMS_PASS) bindTerrainTexture(IconSheet.texture());
            else bindTerrainSampler();
        } finally {
            if (Tracy.ENABLED) Tracy.endZone();
        }
    }

    @SuppressWarnings("unchecked")
    private GlProgram<ChunkShaderInterface> defaultProgram(TerrainRenderPass pass, ChunkFogMode mode) {
        GlProgram<ChunkShaderInterface>[] programs = this.programsByPass.get(pass);
        if (programs == null) {
            programs = (GlProgram<ChunkShaderInterface>[]) new GlProgram[ChunkFogMode.values().length];
            this.programsByPass.put(pass, programs);
        }
        GlProgram<ChunkShaderInterface> program = programs[mode.ordinal()];
        if (program == null) {
            program = compileProgram(new ChunkShaderOptions(List.of(mode), pass, this.renderPassConfiguration.terrainSampling()));
            programs[mode.ordinal()] = program;
        }
        return program;
    }

    private void beginDefault(TerrainRenderPass pass) {
        final ChunkShaderComponent.Factory<?> fog = this.environment.fogService().getFogMode();
        if (!(fog instanceof ChunkFogMode mode)) {
            super.begin(pass);
            return;
        }
        final GlProgram<ChunkShaderInterface> program = defaultProgram(pass, mode);
        pass.startDrawing();
        this.activeProgram = program;
        if (program != null) {
            program.bind();
            program.getInterface().setupState(pass);
            if (pass == AngelicaRenderPassConfiguration.TRANSLUCENT_PASS) TranslucencyLayers.INSTANCE.beginTerrainSplit(program.handle());
        }
    }

    @Override
    protected void end(TerrainRenderPass pass) {
        if (irisProgram != null) {
            endIrisPass(pass);
        } else {
            if (pass == AngelicaRenderPassConfiguration.TRANSLUCENT_PASS) TranslucencyLayers.INSTANCE.endTerrainSplit();
            super.end(pass);
        }
    }

    private void endIrisPass(TerrainRenderPass pass) {
        final GlProgram<ChunkShaderInterface> program = irisProgram;
        irisProgram = null;
        activeProgram = null;
        try {
            TerrainDepthPrepass.restoreState();
            program.getInterface().restoreState();
        } finally {
            try {
                program.unbind();
            } finally {
                pass.endDrawing();
            }
        }
    }

    private static void bindTerrainTexture(int texture) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + BLOCK_TEXTURE_UNIT);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
    }

    private void bindTerrainSampler() {
        if (SodiumGameOptions.usesTerrainTexelSnap()) {
            bindBlockSampler(TextureSamplers.getTerrainSampler(!ClientProxy.options().quality.texelSampling.isNearest(),
                SodiumGameOptions.resolvedAnisotropicFiltering()).getId());
        }
    }

    private void bindPackTerrainSampler() {
        bindBlockSampler(IrisSamplers.getTerrainSampler(SodiumGameOptions.resolvedAnisotropicFiltering()).getId());
    }

    private void bindBlockSampler(int id) {
        if (id != 0) {
            RenderSystem.bindSamplerToUnit(BLOCK_TEXTURE_UNIT, id);
            terrainSamplerBound = true;
        }
    }

    private void unbindTerrainSampler() {
        if (terrainSamplerBound) {
            RenderSystem.bindSamplerToUnit(BLOCK_TEXTURE_UNIT, 0);
            terrainSamplerBound = false;
        }
    }

    @Override
    public void delete(CommandList commandList) {
        super.delete(commandList);
        programsByPass.clear();

        if (culler != null) {
            culler.delete();
        }
        shadowVoxelSink.delete();

        unbindTerrainSampler();
    }

    @Override
    protected GlProgram<ChunkShaderInterface> createShader(String path, ChunkShaderOptions options) {
        final ShaderConstants constants = options.constants();
        final TerrainRenderPass pass = options.pass();
        final Map<String, String> generatedSources = VertexFetchGenerator.sources(pass.vertexType(), pass.primitiveType().getVerticesPerPrimitive(), pass.vertexFetchMode(), this.enableLegacyGLPatches);
        final List<GlShader> loadedShaders = new ArrayList<>();

        try {
            loadedShaders.add(ShaderLoader.loadShader(ShaderType.VERTEX, "sodium:" + path + ".vsh", constants, generatedSources));
            loadedShaders.add(ShaderLoader.loadShader(ShaderType.FRAGMENT, "angelica:" + path + ".fsh", constants, generatedSources));

            final var builder = GlProgram.builder("sodium:chunk_shader");
            loadedShaders.forEach(builder::attachShader);
            if (pass.vertexFetchMode() == VertexFetchMode.ATTRIBUTES) {
                builder.bindAttributes(pass.vertexType().getLayout().vertex(), 0);
            }
            if (!this.enableLegacyGLPatches) {
                builder.bindFragmentData("fragColor", ChunkShaderBindingPoints.FRAG_COLOR);
            }
            return builder.link((shader) -> new TerrainShaderInterface(shader, options, this.environment));
        } finally {
            loadedShaders.forEach(GlShader::delete);
        }
    }

    @Override
    public void render(ChunkRenderMatrices matrices, CommandList commandList, ChunkRenderListIterable renderLists,
                       TerrainRenderPass renderPass, CameraTransform occlusionCamera, CameraTransform camera) {
        if (culler != null) {
            culler.beginRenderPass(matrices, renderLists, renderPass, occlusionCamera, camera, useBlockFaceCulling());
        }

        final int provokingVertex = GLSMQueries.glGetInteger(GL32.GL_PROVOKING_VERTEX);
        if (renderPass.primitiveType() == FirstVertexQuads.INSTANCE) GLSMDraws.glProvokingVertex(GL32.GL_FIRST_VERTEX_CONVENTION);
        try {
            voxelizeShadowTerrain(matrices, renderLists, renderPass, occlusionCamera, camera);
            if (isOpaqueMainViewLayer(renderLists, renderPass) && TerrainDepthPrepass.isWatching()) {
                renderOpaqueLayer(matrices, commandList, renderLists, renderPass, occlusionCamera, camera);
            } else {
                super.render(matrices, commandList, renderLists, renderPass, occlusionCamera, camera);
            }
        } finally {
            TerrainDepthPrepass.setPhase(TerrainDepthPrepass.OFF);
            try {
                if (irisProgram != null) endIrisPass(renderPass);
                if (renderPass == AngelicaRenderPassConfiguration.ITEMS_PASS) {
                    bindTerrainTexture(Minecraft.getMinecraft().getTextureMapBlocks().getGlTextureId());
                }
            } finally {
                GLSMDraws.glProvokingVertex(provokingVertex);
                TerrainDepthPrepass.restoreState();
                unbindTerrainSampler();
                if (culler != null) culler.endPass();
            }
        }
    }

    private static boolean isOpaqueMainViewLayer(ChunkRenderListIterable renderLists, TerrainRenderPass renderPass) {
        return (renderPass == AngelicaRenderPassConfiguration.SOLID_PASS || renderPass == AngelicaRenderPassConfiguration.CUTOUT_MIPPED_PASS)
            && !ShadowRenderingState.areShadowsCurrentlyBeingRendered()
            && renderLists.hasPass(renderPass);
    }

    /** The cutout layer's depth, drawn together with the solid layer's. Its colour draw has to use the same camera. */
    private record DepthDrawnAhead(int frame, ChunkRenderMatrices matrices, ChunkRenderListIterable renderLists, CameraTransform occlusionCamera, CameraTransform camera) {}

    private @Nullable DepthDrawnAhead cutoutDepth;

    /**
     * Draws a solid or cutout layer of the main view, depth-first when it can be. Both draws use the same program and
     * the same vertices, so the second one can ask for exactly the depth the first one stored.
     *
     * <p>Solid blocks behind leaves and grass aren't lit either when the cutout layer's depth is there before the solid
     * layer's colour. The two switches get there in a different order:
     * <ul>
     *   <li>Automatic: depth of the solid layer, depth of the cutout layer, then the colour of each.</li>
     *   <li>The pack's own support: depth of the cutout layer, then the solid layer drawn once (or depth and colour, with
     *       {@link AngelicaConfig#terrainDepthPrepassSolid}), then the cutout layer's colour.</li>
     * </ul>
     */
    private void renderOpaqueLayer(ChunkRenderMatrices matrices, CommandList commandList, ChunkRenderListIterable renderLists,
                                   TerrainRenderPass renderPass, CameraTransform occlusionCamera, CameraTransform camera) {
        final TerrainRenderPass cutout = AngelicaRenderPassConfiguration.CUTOUT_MIPPED_PASS;
        final int frame = SystemTimeUniforms.COUNTER.getAsInt();
        final DepthDrawnAhead ahead = cutoutDepth;
        cutoutDepth = null;
        if (ahead != null && ahead.frame == frame && ahead.renderLists == renderLists && renderPass == cutout) {
            TerrainDepthPrepass.record(renderPass.name(), null, usesExtendedProgram(renderPass));
            drawPhase(TerrainDepthPrepass.COLOR, ahead.matrices, commandList, renderLists, renderPass, ahead.occlusionCamera, ahead.camera);
            return;
        }

        final boolean solid = renderPass == AngelicaRenderPassConfiguration.SOLID_PASS;
        final boolean automatic = usesExtendedProgram(renderPass) || solid && renderLists.hasPass(cutout) && usesExtendedProgram(cutout);
        final boolean cutoutCanGoAhead = solid && renderLists.hasPass(cutout) && depthPrepassBlocker(cutout) == null
            && (automatic ? IrisShaderProviderHolder.getProvider().cutoutCoversSolidTargets() : AngelicaConfig.terrainDepthPrepassCutoutFirst);
        if (cutoutCanGoAhead && !automatic) drawCutoutDepth(frame, matrices, commandList, renderLists, occlusionCamera, camera);

        String why = depthPrepassBlocker(renderPass);
        if (why == null && solid && !automatic && !AngelicaConfig.terrainDepthPrepassSolid) why = "solid blocks are drawn once, terrainDepthPrepassSolid is off";
        TerrainDepthPrepass.record(renderPass.name(), why, usesExtendedProgram(renderPass));
        if (why != null) {
            drawPhase(TerrainDepthPrepass.OFF, matrices, commandList, renderLists, renderPass, occlusionCamera, camera);
            return;
        }

        drawPhase(TerrainDepthPrepass.DEPTH_ONLY, matrices, commandList, renderLists, renderPass, occlusionCamera, camera);

        if (cutoutCanGoAhead && automatic) drawCutoutDepth(frame, matrices, commandList, renderLists, occlusionCamera, camera);

        drawPhase(TerrainDepthPrepass.COLOR, matrices, commandList, renderLists, renderPass, occlusionCamera, camera);
    }

    /** Draws the cutout layer's depth while the solid layer is being drawn. Its colour follows in its own turn. */
    private void drawCutoutDepth(int frame, ChunkRenderMatrices matrices, CommandList commandList, ChunkRenderListIterable renderLists,
                                 CameraTransform occlusionCamera, CameraTransform camera) {
        // Packs can read the render stage, and NH Upscale picks its shading rate by it, so both draws have to get the same.
        setTerrainPhase(WorldRenderingPhase.TERRAIN_CUTOUT_MIPPED);
        drawPhase(TerrainDepthPrepass.DEPTH_ONLY, matrices, commandList, renderLists, AngelicaRenderPassConfiguration.CUTOUT_MIPPED_PASS, occlusionCamera, camera);
        setTerrainPhase(WorldRenderingPhase.TERRAIN_SOLID);
        cutoutDepth = new DepthDrawnAhead(frame, matrices, renderLists, occlusionCamera, camera);
    }

    /** Whether a depth-first draw of this layer would use the program Angelica extended, not the pack's own support. */
    private static boolean usesExtendedProgram(TerrainRenderPass pass) {
        if (!AngelicaConfig.terrainDepthPrepassAuto) return false;
        final IrisShaderProvider provider = IrisShaderProviderHolder.getProvider();
        return provider != null && provider.isShadersEnabled() && provider.getDepthPrepassOverride(pass) != null;
    }

    private void drawPhase(int phase, ChunkRenderMatrices matrices, CommandList commandList, ChunkRenderListIterable renderLists,
                           TerrainRenderPass renderPass, CameraTransform occlusionCamera, CameraTransform camera) {
        TerrainDepthPrepass.setPhase(phase);
        TerrainDepthPrepass.beginTimer();
        super.render(matrices, commandList, renderLists, renderPass, occlusionCamera, camera);
        TerrainDepthPrepass.endTimer();
    }

    private static void setTerrainPhase(WorldRenderingPhase phase) {
        final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
        if (pipeline != null) pipeline.setPhase(phase);
    }

    /** The program for a prepass draw: the one Angelica extended when the automatic prepass has one, else the pack's own. */
    private static GlProgram<ChunkShaderInterface> depthPrepassProgram(IrisShaderProvider provider, TerrainRenderPass pass, GlProgram<ChunkShaderInterface> packProgram) {
        if (AngelicaConfig.terrainDepthPrepassAuto) {
            final GlProgram<ChunkShaderInterface> extended = provider.getDepthPrepassOverride(pass);
            if (extended != null) return extended;
        }
        if (!supportsDepthPrepass(packProgram)) throw new IllegalStateException("Depth prepass phase set for a layer that has no prepass program: " + pass.name());
        return packProgram;
    }

    private static boolean supportsDepthPrepass(GlProgram<ChunkShaderInterface> program) {
        return program.getInterface() instanceof IrisCeleritasChunkShaderInterface iris && iris.supportsDepthPrepass();
    }

    /**
     * Why this layer can't be drawn depth-first right now, or null when it can. The compute culler builds its draw list
     * once per pass, so layers it draws are left alone.
     */
    private @Nullable String depthPrepassBlocker(TerrainRenderPass renderPass) {
        if (!TerrainDepthPrepass.isWanted()) return TerrainDepthPrepass.TOGGLE_OFF;
        final IrisShaderProvider provider = IrisShaderProviderHolder.getProvider();
        if (provider == null || !provider.isShadersEnabled()) return "no shader pack active";
        final GlProgram<ChunkShaderInterface> packProgram = provider.getShaderOverride(renderPass);
        if (packProgram == null) return "shader pack has no terrain program for this layer";
        if (culler != null && culler.isComputeActiveThisPass()) return "GPU compute culling is drawing this layer";

        final boolean packSupport = AngelicaConfig.terrainDepthPrepass && supportsDepthPrepass(packProgram);
        if (AngelicaConfig.terrainDepthPrepassAuto) {
            final GlProgram<ChunkShaderInterface> extended = provider.getDepthPrepassOverride(renderPass);
            if (extended == null) return packSupport ? null : provider.getDepthPrepassRefusal(renderPass);
            if (extended.getInterface() instanceof IrisCeleritasChunkShaderInterface iris && iris.blendsTerrain()) return "terrain is drawn with blending on";
            return null;
        }
        return packSupport ? null : "shader pack does not declare uniform int " + TerrainDepthPrepass.UNIFORM
            + " (turn its Terrain Depth Prepass Support option on, or use Terrain Depth Prepass (Any Pack))";
    }

    @Override
    protected Object getRenderView() {
        return ShadowRenderingState.areShadowsCurrentlyBeingRendered() ? SHADOW_VIEW : DEFAULT_VIEW;
    }

    @Override
    protected @Nullable CachedBatch getRegionBatch(CommandList commandList, RenderRegion region,
                                                   SectionRenderDataStorage storage, ChunkRenderList renderList,
                                                   CameraTransform occlusionCamera, TerrainRenderPass renderPass,
                                                   boolean useBlockFaceCulling,
                                                   SectionRenderDataStorage.BatchCacheParams cacheParams) {
        if (culler != null && culler.isComputeActiveThisPass()) {
            if (!GpuTerrainCuller.isPaged(region)) {
                final MultiDrawBatch batch = culler.batchForRegion(region);
                if (batch == null) return null;
                return this.gpuBatch.wrap(batch, prepareTessellation(commandList, region, renderPass, 0));
            }
            culler.unbindIndirectBuffer();
        }

        if (!Tracy.ENABLED) {
            return super.getRegionBatch(commandList, region, storage, renderList, occlusionCamera, renderPass,
                useBlockFaceCulling, cacheParams);
        }

        final CachedBatch before = storage.getCachedMultiDrawBatch(commandList, cacheParams);
        Tracy.beginZone(Z_CHUNK_ASSEMBLE_REGION);
        try {
            final CachedBatch cached = super.getRegionBatch(commandList, region, storage, renderList, occlusionCamera,
                renderPass, useBlockFaceCulling, cacheParams);
            if (cached != before) TerrainDrawStats.recordRebuild(renderPass.isSorted());
            for (CachedBatch page = cached; page != null; page = page.getNext()) {
                final MultiDrawBatch batch = page.getBatch();
                if (batch != null && !batch.isEmpty()) TerrainDrawStats.recordBatch(batch.size());
            }
            return cached;
        } finally {
            Tracy.endZone();
        }
    }

    @Override
    protected void executeBatch(CommandList commandList, MultiDrawBatch batch, GlTessellation tessellation, GlPrimitiveType primitiveType) {
        TerrainDrawStats.beginExecuteZone();
        try {
            if (individualDraws && batch instanceof DirectMultiDrawBatch direct) {
                IndividualDraws.execute(commandList, direct, tessellation, primitiveType);
            } else {
                super.executeBatch(commandList, batch, tessellation, primitiveType);
            }
        } finally {
            TerrainDrawStats.endExecuteZone();
        }
    }

    private static final class ReusableCachedBatch extends CachedBatch {
        private static final byte[] NO_SECTIONS = new byte[0];

        private MultiDrawBatch batch;
        private GlTessellation tessellation;

        ReusableCachedBatch() {
            super(null, null, NO_SECTIONS, 0, 0, 0, 0, 0, 0, 0);
        }

        CachedBatch wrap(MultiDrawBatch batch, GlTessellation tessellation) {
            this.batch = batch;
            this.tessellation = tessellation;
            return this;
        }

        @Override
        public MultiDrawBatch getBatch() {
            return this.batch;
        }

        @Override
        public GlTessellation getTessellation() {
            return this.tessellation;
        }
    }

    private void voxelizeShadowTerrain(ChunkRenderMatrices matrices, ChunkRenderListIterable renderLists, TerrainRenderPass renderPass, CameraTransform occlusionCamera, CameraTransform camera) {
        if (GRAPHICS_STAGE_STORAGE_WRITES) return;
        if (!ShadowRenderingState.areShadowsCurrentlyBeingRendered()) return;
        if (!renderLists.hasPass(renderPass)) {
            logVoxelizationSkipOnce(VoxelizationSkip.NO_RENDER_LISTS);
            return;
        }

        final WorldRenderingPipeline pipeline = Iris.getPipelineManager().getPipelineNullable();
        if (!(pipeline instanceof DeferredWorldRenderingPipeline deferred)) {
            logVoxelizationSkipOnce(VoxelizationSkip.NO_DEFERRED_PIPELINE);
            return;
        }
        final ComputeProgram voxelCompute = deferred.getShadowVoxelizationCompute();
        if (voxelCompute == null) {
            logVoxelizationSkipOnce(VoxelizationSkip.NO_VOXELIZATION_COMPUTE);
            return;
        }

        final int prevProgram = GLSMQueries.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        voxelCompute.use();
        deferred.prepareShadowVoxelizationCompute(matrices.modelView());
        try {
            shadowVoxelizer.walkPass(renderLists, renderPass, renderPass.vertexType().getLayout().vertex(), camera, occlusionCamera, useBlockFaceCulling(), shadowVoxelSink);
            shadowVoxelSink.flush();
        } finally {
            shadowVoxelSink.discard();
            if (prevProgram != 0) GLSMPrograms.glUseProgram(prevProgram);
        }
    }

    @Override
    protected boolean useBlockFaceCulling() {
        return IrisShaderProviderHolder.shouldUseFaceCulling();
    }

    @Override
    protected void configureShaderInterface(ChunkShaderInterface shader) {
        if (irisProgram == null) {
            shader.setTextureSlot(ChunkShaderTextureSlot.BLOCK, 0);
            shader.setTextureSlot(ChunkShaderTextureSlot.LIGHT, 1);
        }
    }
}
