package com.gtnewhorizons.angelica.rendering.tebake;

import com.gtnewhorizons.angelica.AngelicaMod;
import com.gtnewhorizons.angelica.rendering.celeritas.BakedVertexSink;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import logisticspipes.pipes.PipeBlockRequestTable;
import logisticspipes.pipes.basic.CoreRoutedPipe;
import logisticspipes.pipes.basic.LogisticsTileGenericPipe;
import logisticspipes.proxy.SimpleServiceLocator;
import logisticspipes.proxy.object3d.interfaces.I3DOperation;
import logisticspipes.proxy.object3d.interfaces.IModel3D;
import logisticspipes.renderer.LogisticsRenderPipe;
import logisticspipes.renderer.newpipe.LogisticsNewRenderPipe;
import logisticspipes.renderer.state.PipeRenderState;
import logisticspipes.utils.tuples.Pair;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Puts Logistics Pipes' pipe bodies into the chunk mesh. The mod models a body itself and draws it from its own buffer
 * every frame; here the same model goes into the mesh instead. Items on their way, fluids, signs and gates still come
 * from its renderer. Client thread only, like the mod's own block renderer that calls this.
 */
public final class LogisticsPipeBaker {

    /** Mixed into the mod's body renderer, which keeps this to itself. */
    public interface BodyModel {
        void angelica$model(List<Pair<IModel3D, I3DOperation[]>> parts, LogisticsTileGenericPipe pipe, PipeRenderState state);
    }

    /**
     * Everything the body's model is made from. {@code flags} holds, six bits each: connected, to a BuildCraft pipe, to a
     * Thermal Dynamics duct, routed exit, sub-powered exit, solid wall next door; then the single yes and no answers.
     * {@code ends} is how far the block at each connected side reaches, which the arm is stretched to.
     */
    private record Look(long flags, int texture, int pointed, double[] ends) {
        @Override
        public boolean equals(Object o) {
            return o instanceof Look other && flags == other.flags && texture == other.texture && pointed == other.pointed
                && Arrays.equals(ends, other.ends);
        }

        @Override
        public int hashCode() {
            return (31 * Long.hashCode(flags) + texture) * 31 + pointed * 7 + Arrays.hashCode(ends);
        }
    }

    private static boolean failed;

    private LogisticsPipeBaker() {}

    /** Whether the pipe's body belongs in the mesh at all. */
    public static boolean applies(LogisticsTileGenericPipe pipe) {
        return TeBaking.bakesPipes() && !failed && pipe.pipe != null && !(pipe.pipe instanceof PipeBlockRequestTable)
            && LogisticsRenderPipe.secondRenderer != null && TessellatorManager.isOnMainThread();
    }

    /** Adds the body to the mesh being built. Changes nothing if it cannot. */
    public static void mesh(LogisticsTileGenericPipe pipe, IBlockAccess world, int x, int y, int z, Block block) {
        final Tessellator tess = Tessellator.instance;
        final BakedVertexSink sink = (BakedVertexSink) tess;
        try {
            final Look look = lookOf(pipe);
            int[] body = PipeBodies.get(look);
            if (body == null) {
                TeBaking.pipeBodiesModelled++;
                body = PipeBodies.put(look, model(pipe, tess, sink));
            } else {
                TeBaking.pipeBodiesReused++;
            }
            TeBaking.pipeQuads += body.length / (4 * PipeBodies.INTS_PER_VERTEX);
            final int from = tess.rawBufferIndex;
            sink.angelica$appendVertices(body);
            PipeBodies.place(tess.rawBuffer, from, tess.rawBufferIndex, (float) (x + tess.xOffset), (float) (y + tess.yOffset),
                (float) (z + tess.zOffset), block.getMixedBrightnessForBlock(world, x, y, z));
            ((MeshedPipeBody) (Object) pipe).angelica$setBodyCaptured(true);
        } catch (RuntimeException | LinkageError e) {
            failed = true;
            AngelicaMod.LOGGER.warn("Tile entity baking: modelling a pipe failed, pipes stay with their own renderer", e);
        }
    }

    /** Runs the mod's own modelling into the tessellator, takes the vertices and leaves the tessellator as it was. */
    private static int[] model(LogisticsTileGenericPipe pipe, Tessellator tess, BakedVertexSink sink) {
        final List<Pair<IModel3D, I3DOperation[]>> parts = new ArrayList<>();
        ((BodyModel) LogisticsRenderPipe.secondRenderer).angelica$model(parts, pipe, pipe.renderState);

        final double offsetX = tess.xOffset, offsetY = tess.yOffset, offsetZ = tess.zOffset;
        final int start = tess.rawBufferIndex, startVertices = tess.vertexCount;
        tess.setTranslation(0, 0, 0);
        try {
            SimpleServiceLocator.cclProxy.getRenderState().reset();
            SimpleServiceLocator.cclProxy.getRenderState().setUseNormals(true);
            SimpleServiceLocator.cclProxy.getRenderState().setAlphaOverride(0xff);
            tess.setColorOpaque_F(1F, 1F, 1F);
            tess.setBrightness(0);
            for (Pair<IModel3D, I3DOperation[]> part : parts) {
                if (part != null) part.getValue1().render(part.getValue2());
            }
            return Arrays.copyOfRange(tess.rawBuffer, start, tess.rawBufferIndex);
        } finally {
            tess.setTranslation(offsetX, offsetY, offsetZ);
            sink.angelica$truncate(startVertices);
        }
    }

    private static Look lookOf(LogisticsTileGenericPipe pipe) {
        final PipeRenderState state = pipe.renderState;
        // Through its superclass: some interfaces of the pipe's own class belong to mods that are not on the classpath.
        final TileEntity te = (TileEntity) (Object) pipe;
        final World world = te.getWorldObj();
        final double[] ends = new double[6];
        long flags = 0;
        for (ForgeDirection dir : ForgeDirection.VALID_DIRECTIONS) {
            final int i = dir.ordinal();
            final boolean connected = state.pipeConnectionMatrix.isConnected(dir);
            final boolean other = state.pipeConnectionMatrix.isBCConnected(dir), duct = state.pipeConnectionMatrix.isTDConnected(dir);
            final int nx = te.xCoord + dir.offsetX, ny = te.yCoord + dir.offsetY, nz = te.zCoord + dir.offsetZ;
            final Block next = world.getBlock(nx, ny, nz);
            if (connected) flags |= 1L << i;
            if (other) flags |= 1L << 6 + i;
            if (duct) flags |= 1L << 12 + i;
            if (state.textureMatrix.isRoutedInDir(dir)) flags |= 1L << 18 + i;
            if (state.textureMatrix.isSubPowerInDir(dir)) flags |= 1L << 24 + i;
            if (!connected && next.isSideSolid(world, nx, ny, nz, dir.getOpposite())) flags |= 1L << 30 + i;
            if (connected && !other && !duct) ends[i] = end(next, i);
        }
        if (state.textureMatrix.isRouted()) flags |= 1L << 36;
        if (state.textureMatrix.isHasPowerUpgrade()) flags |= 1L << 37;
        if (state.textureMatrix.isHasPower()) flags |= 1L << 38;
        if (state.textureMatrix.isFluid()) flags |= 1L << 39;
        final ForgeDirection pointed = state.textureMatrix.getPointedOrientation();
        return new Look(flags, state.textureMatrix.getTextureIndex(), pointed == null ? -1 : pointed.ordinal(), ends);
    }

    private static double end(Block next, int side) {
        return switch (side) {
            case 0 -> next.getBlockBoundsMaxY();
            case 1 -> next.getBlockBoundsMinY();
            case 2 -> next.getBlockBoundsMaxZ();
            case 3 -> next.getBlockBoundsMinZ();
            case 4 -> next.getBlockBoundsMaxX();
            default -> next.getBlockBoundsMinX();
        };
    }

    /**
     * Whether the mod's renderer would draw nothing now that the body is in the mesh: past the distance at which it
     * stops drawing contents, only signs are left.
     */
    public static boolean nothingElseToDraw(LogisticsTileGenericPipe pipe) {
        if (!LogisticsRenderPipe.config.isUseNewRenderer()) return false;
        if (pipe.pipe instanceof CoreRoutedPipe routed && !routed.getPipeSigns().isEmpty()) return false;
        final EntityLivingBase viewer = Minecraft.getMinecraft().renderViewEntity;
        if (viewer == null) return false;
        final TileEntity te = (TileEntity) (Object) pipe;
        final double dx = viewer.lastTickPosX - te.xCoord, dy = viewer.lastTickPosY - te.yCoord, dz = viewer.lastTickPosZ - te.zCoord;
        final double content = LogisticsRenderPipe.config.getRenderPipeContentDistance();
        return content * content < dx * dx + dy * dy + dz * dz;
    }
}
