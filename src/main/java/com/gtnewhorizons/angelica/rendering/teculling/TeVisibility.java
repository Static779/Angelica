package com.gtnewhorizons.angelica.rendering.teculling;

import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.mixins.interfaces.ITileEntityBoundingBoxCache;
import com.gtnewhorizons.angelica.rendering.RenderingState;
import com.gtnewhorizons.angelica.rendering.TileEntityRenderBoundsRegistry;
import com.gtnewhorizons.angelica.rendering.celeritas.AngelicaBuiltRenderSectionData;
import com.gtnewhorizons.angelica.rendering.celeritas.AngelicaRenderSectionManager;
import com.gtnewhorizons.angelica.rendering.celeritas.CeleritasWorldRenderer;
import com.gtnewhorizons.angelica.rendering.tesr.TeBudgetLog;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ByteOpenHashMap;
import net.coderbot.iris.Iris;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import org.embeddedt.embeddium.impl.render.chunk.RenderSection;
import org.embeddedt.embeddium.impl.render.chunk.lists.ChunkRenderList;
import org.embeddedt.embeddium.impl.util.iterator.ByteIterator;
import org.joml.Matrix4f;

import java.util.Arrays;
import java.util.Iterator;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Decides which tile entities can be seen, for the main pass. Called from the render
 * thread only.
 *
 * <p>Two tests, each behind its own live option, on top of the existing distance and frustum tests:
 * <ol>
 *   <li>{@link #inVisibleSection}: a tile entity whose box crosses a section border sits on the renderer's global list,
 *       which skipped the terrain's own visibility search. This asks that search about every section the box touches,
 *       which is the test entities already get.</li>
 *   <li>{@link #beginWalls} and {@link #removeHidden}: the search only knows whole 16-block sections. This tests each tile entity's own box
 *       against the walls drawn this frame, for classes with an {@linkplain OcclusionContracts occlusion contract}.</li>
 * </ol>
 *
 * <p>While the tile entity budget log is on, both tests also run for tile entities they may not skip, and only count.
 */
public final class TeVisibility {

    /** Outcomes of the wall test, as counted by the budget log. */
    public static final int SEEN = 0, HIDDEN_DRAWN = 1, HIDDEN_SKIPPED = 2, NO_BOX = 3;

    private static final int WIDTH = 256, MIN_HEIGHT = 64, MAX_HEIGHT = 256;
    /** Solid boxes drawn per frame at most. Stopping early only leaves more tile entities drawn. */
    private static final int MAX_SOLIDS = 2000;
    /** Slack for boxes the log measures without a contract. */
    private static final float MEASURE_MARGIN = 0.1f;

    /** Sections whose wall boxes the worker makes per frame at most, nearest first. Until then their walls hide nothing. */
    private static final int MAX_BUILDS = 16;

    /** How a class answers for its render box. */
    private static final byte UNKNOWN = 0, DEFAULT = 1, DECLARED = 2, THROWS = 3;

    private static final OcclusionBuffer buffer = new OcclusionBuffer();
    private static final SectionOccluders occluders = new SectionOccluders();
    private static final Reference2ByteOpenHashMap<Class<?>> boxSource = new Reference2ByteOpenHashMap<>();
    /** Six bounds per tile entity, relative to the camera; the first is NaN if it is not to be tested. */
    private static double[] bounds = new double[6 * 256];
    private static boolean[] contracted = new boolean[256];
    /** Scratch for {@link #collectWalls}; an order entry has the distance in its high half and the index in its low. */
    private static RenderSection[] found = new RenderSection[256];
    private static long[] order = new long[256];

    /** Input of the worker: each section's boxes and its origin relative to the camera. */
    private static int[][] wallBoxes = new int[256][];
    /** Sections whose boxes the worker has to make first: where they go, their input, and their slot in the lists above. */
    private static final AngelicaBuiltRenderSectionData[] builds = new AngelicaBuiltRenderSectionData[MAX_BUILDS];
    private static final short[][][] buildRows = new short[MAX_BUILDS][27][];
    private static final int[] buildSlots = new int[MAX_BUILDS];
    private static int buildCount;
    private static double[] wallOrigins = new double[3 * 256];
    private static final Matrix4f wallModelView = new Matrix4f(), wallProjection = new Matrix4f();
    private static double wallCamX, wallCamY, wallCamZ;
    private static AngelicaRenderSectionManager wallManager;
    private static int solidsDrawn;
    private static long drawNanos;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
        final Thread thread = new Thread(task, "Angelica Tile Entity Wall Test");
        thread.setDaemon(true);
        return thread;
    });
    private static Future<?> job;
    private static String skipReason;

    /**
     * How far away walls are drawn: to the farthest tile entity of the last frame, since this frame's are not known
     * yet. Too short only leaves a tile entity drawn that could have been skipped.
     */
    private static double reach = 64;
    /** Whether the last frame had anything to test. If not, this one draws no walls. */
    private static boolean hadCandidates;
    private static final double REACH_SLACK = 16;

    private TeVisibility() {}

    /** Whether either test has to run at all this frame. */
    public static boolean sectionTestActive() {
        return AngelicaConfig.tileEntitySectionCulling || TeBudgetLog.active;
    }

    /**
     * Section test for a tile entity on the global list.
     *
     * @return false if it should be skipped
     */
    public static boolean inVisibleSection(CeleritasWorldRenderer renderer, TileEntity te) {
        final AxisAlignedBB box = currentBox(te);
        if (!isUsable(box)) return true; // the mod asked to always be drawn, or its box means nothing
        // The block itself counts too: a box that misses its own block is a mod bug, not a reason to hide the block.
        if (renderer.isBoxVisible(
            Math.min(box.minX, te.xCoord), Math.min(box.minY, te.yCoord), Math.min(box.minZ, te.zCoord),
            Math.max(box.maxX, te.xCoord + 1), Math.max(box.maxY, te.yCoord + 1), Math.max(box.maxZ, te.zCoord + 1))) {
            return true;
        }
        final boolean skip = AngelicaConfig.tileEntitySectionCulling;
        if (TeBudgetLog.active) TeBudgetLog.hiddenSection(te, skip);
        return !skip;
    }

    /**
     * The box the tile entity reports right now. Classes that compute their own are asked every time, since their
     * answer can follow state that changes without the block changing; the default box only depends on the block.
     *
     * @return null if there is none, in which case the tile entity has to be drawn
     */
    private static AxisAlignedBB currentBox(TileEntity te) {
        final Class<?> type = te.getClass();
        byte source = boxSource.getByte(type);
        if (source == UNKNOWN) boxSource.put(type, source = declaresOwnBox(type) ? DECLARED : DEFAULT);
        if (source == THROWS) return null;
        try {
            return source == DECLARED ? te.getRenderBoundingBox() : ((ITileEntityBoundingBoxCache) te).angelica$getCachedRenderBoundingBox();
        } catch (Throwable t) {
            // The mesher puts these on the always drawn list too, so nothing had asked again until now.
            boxSource.put(type, THROWS);
            return null;
        }
    }

    private static boolean declaresOwnBox(Class<?> type) {
        try {
            return type.getMethod("getRenderBoundingBox").getDeclaringClass() != TileEntity.class;
        } catch (NoSuchMethodException | LinkageError e) {
            return true;
        }
    }

    private static boolean isUsable(AxisAlignedBB box) {
        return !TileEntityRenderBoundsRegistry.isInfiniteExtentsBox(box)
            && box.minX <= box.maxX && box.minY <= box.maxY && box.minZ <= box.maxZ;
    }

    /**
     * First half of the wall test: starts drawing the walls of the sections about to be drawn, on a worker, while the
     * render thread draws the terrain. Called with the matrices and camera the terrain uses.
     */
    public static void beginWalls(AngelicaRenderSectionManager manager, double camX, double camY, double camZ) {
        finishWalls();
        skipReason = "terrain was not drawn first";
        if (!(AngelicaConfig.tileEntityOcclusion || TeBudgetLog.active)) return;

        if (!hadCandidates) {
            skipReason = "nothing to test on the last frame";
            return;
        }

        final Minecraft mc = Minecraft.getMinecraft();
        final int height = Math.max(MIN_HEIGHT, Math.min(MAX_HEIGHT, WIDTH * mc.displayHeight / Math.max(1, mc.displayWidth)));
        wallModelView.set(RenderingState.INSTANCE.getModelViewMatrix());
        wallProjection.set(RenderingState.INSTANCE.getProjectionMatrix());
        if (!buffer.begin(wallModelView, wallProjection, WIDTH, height)) {
            skipReason = "not a perspective view";
            return;
        }
        if (Iris.enabled && Iris.getPipelineManager().getPipelineNullable() instanceof WorldRenderingPipeline pipeline && pipeline.shouldDisableOcclusionCulling()) {
            skipReason = "the shader pack asks for hidden things to be drawn";
            return;
        }
        // Inside a solid block its faces are not drawn, so the walls around the eye are see-through.
        final World world = mc.theWorld;
        if (world == null || world.getBlock(
            MathHelper.floor_double(camX + buffer.eye(0)),
            MathHelper.floor_double(camY + buffer.eye(1)),
            MathHelper.floor_double(camZ + buffer.eye(2))).isOpaqueCube()) {
            skipReason = "camera inside a solid block";
            return;
        }
        wallManager = manager;
        wallCamX = camX;
        wallCamY = camY;
        wallCamZ = camZ;
        final int sections = collectWalls(manager, camX, camY, camZ);
        job = WORKER.submit(() -> drawWalls(sections));
    }

    /** Waits for the worker, so the buffer and wall arrays are safe to touch. @return whether walls were drawn */
    private static boolean finishWalls() {
        final Future<?> started = job;
        if (started == null) return false;
        job = null;
        boolean interrupted = false, succeeded = false;
        while (true) {
            try {
                started.get();
                succeeded = true;
                break;
            } catch (InterruptedException e) {
                interrupted = true; // the worker still writes the shared arrays, so keep waiting
            } catch (ExecutionException e) {
                skipReason = "failed: " + e.getCause();
                break;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
        for (int i = 0; i < buildCount; i++) {
            // Anything else than PENDING means the walls changed since, so these boxes are already outdated.
            if (builds[i].solidBoxes == SectionOccluders.PENDING) builds[i].solidBoxes = succeeded ? wallBoxes[buildSlots[i]] : null;
            builds[i] = null;
        }
        buildCount = 0;
        return succeeded;
    }

    /**
     * Second half of the wall test. Removes the tile entities that are hidden behind solid blocks from the list,
     * keeping its order.
     *
     * @param camX camera origin the tile entities are drawn relative to
     */
    public static void removeHidden(ObjectArrayList<TileEntity> tileEntities, AngelicaRenderSectionManager manager, double camX, double camY, double camZ) {
        final boolean drawn = finishWalls();
        final boolean skip = AngelicaConfig.tileEntityOcclusion, count = TeBudgetLog.active;
        final AngelicaRenderSectionManager drawnBy = wallManager;
        wallManager = null;
        final int n = tileEntities.size();
        if (!(skip || count)) return;
        hadCandidates = n != 0 && collectBounds(tileEntities, camX, camY, camZ, count);
        if (!hadCandidates) return;
        reach = farthest(n) + REACH_SLACK;
        // The walls have their own camera. Only if it is the same one can the two be compared.
        if (!drawn || drawnBy != manager
            || !(Math.abs(wallCamX - camX) < 1e-3 && Math.abs(wallCamY - camY) < 1e-3 && Math.abs(wallCamZ - camZ) < 1e-3)
            || !wallModelView.equals(GLSMMatrices.getModelViewMatrix(), 1e-4f)
            || !wallProjection.equals(GLSMMatrices.getProjectionMatrix(), 1e-4f)) {
            if (count) TeBudgetLog.wallTestSkipped(drawn ? "tile entities use another camera than the terrain" : skipReason);
            return;
        }
        if (count) TeBudgetLog.solidsDrawn(solidsDrawn, drawNanos);

        int kept = 0;
        for (int i = 0; i < n; i++) {
            final TileEntity te = tileEntities.get(i);
            final double[] b = bounds;
            final int o = i * 6;
            final int outcome;
            if (b[o] != b[o]) outcome = NO_BOX;
            else if (!buffer.hidden(b[o], b[o + 1], b[o + 2], b[o + 3], b[o + 4], b[o + 5])) outcome = SEEN;
            else outcome = skip && contracted[i] ? HIDDEN_SKIPPED : HIDDEN_DRAWN;
            if (count) TeBudgetLog.wallTest(te, outcome);
            if (outcome != HIDDEN_SKIPPED) tileEntities.set(kept++, te);
        }
        tileEntities.size(kept);
    }

    private static boolean collectBounds(ObjectArrayList<TileEntity> tileEntities, double camX, double camY, double camZ, boolean measureAll) {
        final int n = tileEntities.size();
        if (contracted.length < n) {
            contracted = new boolean[Math.max(n, contracted.length * 2)];
            bounds = new double[contracted.length * 6];
        }
        boolean any = false;
        for (int i = 0; i < n; i++) {
            final TileEntity te = tileEntities.get(i);
            final int o = i * 6;
            float margin = OcclusionContracts.marginOf(te.getClass());
            contracted[i] = margin != OcclusionContracts.NONE;
            bounds[o] = Double.NaN;
            double x0 = te.xCoord, y0 = te.yCoord, z0 = te.zCoord, x1 = x0 + 1, y1 = y0 + 1, z1 = z0 + 1;
            if (!contracted[i]) {
                if (!measureAll) continue;
                final AxisAlignedBB box = currentBox(te);
                if (!isUsable(box)) continue;
                margin = MEASURE_MARGIN;
                x0 = Math.min(x0, box.minX); y0 = Math.min(y0, box.minY); z0 = Math.min(z0, box.minZ);
                x1 = Math.max(x1, box.maxX); y1 = Math.max(y1, box.maxY); z1 = Math.max(z1, box.maxZ);
            }
            bounds[o] = x0 - camX - margin;
            bounds[o + 1] = y0 - camY - margin;
            bounds[o + 2] = z0 - camZ - margin;
            bounds[o + 3] = x1 - camX + margin;
            bounds[o + 4] = y1 - camY + margin;
            bounds[o + 5] = z1 - camZ + margin;
            any = true;
        }
        return any;
    }

    /** Distance from the eye to the near side of the farthest box, past which a wall cannot hide anything. */
    private static double farthest(int n) {
        double farthest = 0;
        for (int i = 0; i < n; i++) {
            final int o = i * 6;
            if (bounds[o] != bounds[o]) continue;
            double distSq = 0;
            for (int a = 0; a < 3; a++) {
                final double d = Math.max(0, Math.max(bounds[o + a] - buffer.eye(a), buffer.eye(a) - bounds[o + a + 3]));
                distSq += d * d;
            }
            farthest = Math.max(farthest, distSq);
        }
        return Math.sqrt(farthest);
    }

    /** Lists the wall boxes of the sections being drawn, nearest first, and the ones the worker has to make. */
    private static int collectWalls(AngelicaRenderSectionManager manager, double camX, double camY, double camZ) {
        int n = 0;
        final Iterator<ChunkRenderList> lists = manager.getRenderLists().iterator();
        while (lists.hasNext()) {
            final ChunkRenderList list = lists.next();
            final ByteIterator ids = list.sectionsWithGeometryIterator();
            if (ids == null) continue;
            while (ids.hasNext()) {
                final RenderSection section = list.getRegion().getSection(ids.nextByteAsInt());
                if (section == null || !(section.getBuiltContext() instanceof AngelicaBuiltRenderSectionData data)) continue;
                if (data.solidRows == null || data.solidBoxes == SectionOccluders.NONE) continue;
                final double distance = Math.sqrt(distanceSq(section.getOriginX() - camX, section.getOriginY() - camY, section.getOriginZ() - camZ));
                if (distance > reach) continue;
                if (n == found.length) {
                    found = Arrays.copyOf(found, n * 2);
                    order = Arrays.copyOf(order, n * 2);
                }
                order[n] = (long) (distance * 16) << 32 | n;
                found[n++] = section;
            }
        }
        Arrays.sort(order, 0, n);
        if (wallBoxes.length < n) {
            wallBoxes = new int[found.length][];
            wallOrigins = new double[found.length * 3];
        }
        int kept = 0;
        for (int i = 0; i < n; i++) {
            final RenderSection section = found[(int) order[i]];
            final AngelicaBuiltRenderSectionData data = (AngelicaBuiltRenderSectionData) section.getBuiltContext();
            if (data.solidBoxes == null) {
                if (buildCount == MAX_BUILDS) continue;
                manager.getSolidRows(section, buildRows[buildCount]);
                buildSlots[buildCount] = kept;
                builds[buildCount++] = data;
                data.solidBoxes = SectionOccluders.PENDING;
            }
            wallBoxes[kept] = data.solidBoxes;
            wallOrigins[kept * 3] = section.getOriginX() - camX;
            wallOrigins[kept * 3 + 1] = section.getOriginY() - camY;
            wallOrigins[kept * 3 + 2] = section.getOriginZ() - camZ;
            kept++;
        }
        Arrays.fill(found, 0, n, null);
        return kept;
    }

    /** Runs on the worker. The render thread touches none of this until {@link #finishWalls}. */
    private static void drawWalls(int sections) {
        final long start = System.nanoTime();
        for (int i = 0; i < buildCount; i++) {
            occluders.clear();
            occluders.loadAll(buildRows[i]);
            wallBoxes[buildSlots[i]] = occluders.build();
        }
        int drawn = 0;
        for (int i = 0; i < sections && drawn < MAX_SOLIDS; i++) {
            final double ox = wallOrigins[i * 3], oy = wallOrigins[i * 3 + 1], oz = wallOrigins[i * 3 + 2];
            // Behind nearer walls altogether, so its own can hide nothing more.
            if (buffer.hidden(ox - 1, oy - 1, oz - 1, ox + 17, oy + 17, oz + 17)) continue;
            for (int box : wallBoxes[i]) {
                buffer.addSolid(
                    ox + SectionOccluders.min(box, 0), oy + SectionOccluders.min(box, 1), oz + SectionOccluders.min(box, 2),
                    ox + SectionOccluders.max(box, 0), oy + SectionOccluders.max(box, 1), oz + SectionOccluders.max(box, 2));
            }
            drawn += wallBoxes[i].length;
        }
        solidsDrawn = drawn;
        drawNanos = System.nanoTime() - start;
    }

    /** Squared distance from the eye to a section, counting the block its solid boxes may reach past each side. */
    private static double distanceSq(double ox, double oy, double oz) {
        final double dx = axisDistance(ox - buffer.eye(0)), dy = axisDistance(oy - buffer.eye(1)), dz = axisDistance(oz - buffer.eye(2));
        return dx * dx + dy * dy + dz * dz;
    }

    private static double axisDistance(double from) {
        return Math.max(0, Math.max(from - 1, -from - 17));
    }
}
