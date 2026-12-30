package com.gtnewhorizons.angelica.rendering.tebake;

import com.gtnewhorizons.angelica.AngelicaMod;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.mixins.interfaces.ClientChunkList;
import com.gtnewhorizons.angelica.rendering.celeritas.api.IrisShaderProvider;
import com.gtnewhorizons.angelica.rendering.celeritas.api.IrisShaderProviderHolder;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.client.event.TextureStitchEvent;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Puts the parts of tile entities that do not move into the chunk mesh, so their renderers no longer draw them again
 * every frame.
 *
 * <p>Two rules keep it correct. The client thread works out what a tile entity looks like at the moment it asks for its
 * chunk section to be rebuilt, and hands the mesh worker a finished, unchanging {@link BakeSnapshot}; the worker never
 * reads the tile entity itself. And a renderer leaves a part out only while the mesh on screen contains it, which the
 * section tells the tile entity when it is uploaded, so there is no frame with the part missing or drawn twice.
 *
 * <p>Client thread, except where a method says otherwise.
 */
public final class TeBaking {
    private static final String EMPTY_MACHINE_RENDERER = "gregtech.common.render.BaseMetaTileEntityRenderer";

    /** What is baked right now. Follows the config once a tick; mesh workers read it. */
    private static volatile boolean storage, pipes, skipEmptyMachines;
    private static volatile int epoch;
    private static boolean keepAmounts, fancyDrawers, barrelsShowItems;
    private static boolean barrelOverlay;
    /** Which kinds of tile entity have to be looked at again, wherever they are loaded. */
    private static boolean refreshStorage, remeshPipes, remeshMachines;

    /** Boxes of blocks, least corner then greatest, whose snapshots are missing or outdated. From any thread. */
    private static final ConcurrentLinkedQueue<int[]> wanted = new ConcurrentLinkedQueue<>();
    private static final Set<String> warned = new HashSet<>();

    /** Counters for the budget log, all since launch. Those written by workers are atomic. */
    public static long refreshes, refreshesUnchanged, amountRebuildsSaved, pipeBodiesReused, pipeBodiesModelled, pipeQuads, captureNanos;
    public static final AtomicLong quadsMeshed = new AtomicLong(), leftOffLists = new AtomicLong(), emptyMachines = new AtomicLong(),
        sectionsMeshed = new AtomicLong(), meshNanos = new AtomicLong();

    private TeBaking() {}

    /** Any thread. */
    public static boolean bakesStorage() {
        return storage;
    }

    /** Any thread. */
    public static boolean bakesPipes() {
        return pipes;
    }

    /** Goes up when texture coordinates become invalid. Any thread. */
    public static int epoch() {
        return epoch;
    }

    static boolean keepsAmounts() {
        return keepAmounts;
    }

    /** Whether the amounts on drawers and barrels are left out. */
    public static boolean hidesAmounts() {
        return storage && !keepAmounts;
    }

    /** Whether barrels show more than their item because of what the player holds. */
    public static boolean barrelOverlayShown() {
        return barrelOverlay;
    }

    public static void onClientTick() {
        final Minecraft mc = Minecraft.getMinecraft();
        final boolean wasStorage = storage, wasPipes = pipes, wasSkipping = skipEmptyMachines, wasKeeping = keepAmounts;
        storage = AngelicaConfig.bakeStorageIcons && packCanDrawIcons();
        pipes = AngelicaConfig.bakePipeBodies;
        skipEmptyMachines = AngelicaConfig.skipEmptyMachineRenderers;
        keepAmounts = AngelicaConfig.bakeKeepsAmounts;
        if (storage != wasStorage || storage && keepAmounts != wasKeeping) refreshStorage = true;
        if (pipes != wasPipes) remeshPipes = true;
        if (skipEmptyMachines != wasSkipping) remeshMachines = true;
        if (storage) {
            // Settings of the two mods that change what is drawn without any block update.
            final boolean fancy = StorageDrawersBaker.fancyIcons(), items = JabbaBaker.showsItems();
            if (fancy != fancyDrawers || items != barrelsShowItems) refreshStorage = true;
            fancyDrawers = fancy;
            barrelsShowItems = items;
            if (ItemIcons.recheck()) refreshStorage = true;
        }
        barrelOverlay = storage && JabbaBaker.overlayShown();

        final WorldClient world = mc.theWorld;
        if (world == null) {
            wanted.clear();
            ItemIcons.clear();
            refreshStorage = remeshPipes = remeshMachines = false;
            return;
        }
        if (refreshStorage || remeshPipes || remeshMachines) {
            final boolean forStorage = refreshStorage, forPipes = remeshPipes, forMachines = remeshMachines;
            refreshStorage = remeshPipes = remeshMachines = false;
            forEachLoaded(world, te -> {
                final boolean changed = te instanceof BakedTileEntity baked ? forStorage && refresh(baked)
                    : te instanceof MeshedPipeBody ? forPipes : forMachines && hasEmptyMachineRenderer(te);
                if (changed) remesh(mc.renderGlobal, te.xCoord, te.yCoord, te.zCoord);
            });
        }
        for (int[] box = wanted.poll(); box != null; box = wanted.poll()) {
            if (storage) refreshBox(world, box[0], box[1], box[2], box[3], box[4], box[5], mc.renderGlobal);
        }
    }

    private static boolean packCanDrawIcons() {
        final IrisShaderProvider provider = IrisShaderProviderHolder.getProvider();
        return provider == null || provider.canDrawBakedItems();
    }

    /**
     * Every tile entity in every loaded chunk. The world's own list will not do: it only has the ones that tick, and
     * drawers and barrels do not on the client.
     */
    private static void forEachLoaded(WorldClient world, Consumer<TileEntity> action) {
        if (!(world.getChunkProvider() instanceof ClientChunkList provider)) return;
        for (Chunk chunk : provider.angelica$loadedChunks()) {
            for (Object o : chunk.chunkTileEntityMap.values()) {
                final TileEntity te = (TileEntity) o;
                if (te.hasWorldObj() && !te.isInvalid()) action.accept(te);
            }
        }
    }

    /** Only the section the block is in: nothing here changes a neighbour. */
    private static void remesh(RenderGlobal global, int x, int y, int z) {
        global.markBlocksForUpdate(x, y, z, x, y, z);
    }

    /**
     * Called for every block about to have its section rebuilt, before the rebuild is asked for. Any thread. This is
     * the one place snapshots go stale: whatever makes a mod ask for a new mesh also makes the snapshot in it new.
     */
    public static void beforeRemesh(WorldClient world, int x, int y, int z) {
        if (!storage || world == null) return;
        if (Minecraft.getMinecraft().func_152345_ab()) refreshAt(world, x, y, z);
        else want(x, y, z);
    }

    /** The same for a box of blocks. Looks at the tile entities in it rather than at every block. */
    public static void beforeRemesh(WorldClient world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (!storage || world == null) return;
        if (Minecraft.getMinecraft().func_152345_ab()) refreshBox(world, minX, minY, minZ, maxX, maxY, maxZ, null);
        else wanted.add(new int[] {minX, minY, minZ, maxX, maxY, maxZ});
    }

    /** @param remesh what to ask for new meshes where something changed, or null if that is about to happen anyway */
    private static void refreshBox(WorldClient world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ, RenderGlobal remesh) {
        if (minX == maxX && minY == maxY && minZ == maxZ) {
            if (refreshAt(world, minX, minY, minZ) && remesh != null) remesh(remesh, minX, minY, minZ);
            return;
        }
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                if (!world.getChunkProvider().chunkExists(cx, cz)) continue;
                for (Object o : world.getChunkFromChunkCoords(cx, cz).chunkTileEntityMap.values()) {
                    final TileEntity te = (TileEntity) o;
                    if (te instanceof BakedTileEntity baked && te.hasWorldObj() && !te.isInvalid() && te.xCoord >= minX && te.xCoord <= maxX
                        && te.yCoord >= minY && te.yCoord <= maxY && te.zCoord >= minZ && te.zCoord <= maxZ && refresh(baked) && remesh != null) remesh(remesh, te.xCoord, te.yCoord, te.zCoord);
                }
            }
        }
    }

    /** Called by a mesh worker that found a tile entity without a usable snapshot. Any thread. */
    public static void want(int x, int y, int z) {
        wanted.add(new int[] {x, y, z, x, y, z});
    }

    /** For events that change an item without asking for a new mesh. Asks for one if the look changed. */
    public static void itemMayHaveChanged(TileEntity te) {
        if (storage && te instanceof BakedTileEntity baked && te.hasWorldObj() && te.getWorldObj().isRemote && refresh(baked)) {
            remesh(Minecraft.getMinecraft().renderGlobal, te.xCoord, te.yCoord, te.zCoord);
        }
    }

    /** What a drawer's block shows of its amounts, before a change to one. */
    public static long fillBefore(TileEntity te) {
        return storage ? StorageDrawersBaker.visibleFill(te) : StorageDrawersBaker.UNKNOWN_FILL;
    }

    /** Whether the change made the block look different, so that the mesh it asks for is needed. */
    public static boolean fillLooksDifferent(TileEntity te, long before) {
        if (before == StorageDrawersBaker.UNKNOWN_FILL || before != StorageDrawersBaker.visibleFill(te)) return true;
        amountRebuildsSaved++;
        return false;
    }

    /**
     * Whether a description packet that was just applied changed how a drawer looks. The server also sends one when a
     * locked drawer runs empty and for every handful put in by hand.
     *
     * @param last what the previous packet said without amounts, or null
     * @param before what the drawer was just before this one: a click changes it ahead of the server, which may refuse
     * @param now what this one says
     */
    public static boolean packetLooksDifferent(TileEntity te, NBTTagCompound last, NBTTagCompound before, NBTTagCompound now, long fillBefore) {
        if (!storage || last == null || !last.equals(now) || !now.equals(before) || te instanceof BakedTileEntity baked && refresh(baked)) return true;
        return fillLooksDifferent(te, fillBefore);
    }

    private static boolean refreshAt(WorldClient world, int x, int y, int z) {
        if (y < 0 || y > 255) return false;
        final Chunk chunk = world.getChunkFromChunkCoords(x >> 4, z >> 4);
        // Not world.getTileEntity, which would create one.
        return chunk.getTileEntityUnsafe(x & 15, y, z & 15) instanceof BakedTileEntity baked && refresh(baked);
    }

    /** @return whether the mesh needs to change */
    private static boolean refresh(BakedTileEntity te) {
        final BakeSnapshot before = te.angelica$snapshot();
        final BakeSnapshot now = storage ? te.angelica$bake() : null;
        refreshes++;
        if (now == null ? before == null : now.equals(before)) {
            refreshesUnchanged++;
            return false;
        }
        te.angelica$publish(now);
        return true;
    }

    /**
     * Whether a tile entity's renderer is known to draw nothing, so it can be left off the render lists. GregTech gives
     * every machine the same renderer, which draws only for the few whose machine draws itself. A machine changing into
     * another one marks its block for a rebuild, which asks again. Any thread.
     */
    public static boolean rendersNothing(TileEntity te) {
        if (!skipEmptyMachines || !hasEmptyMachineRenderer(te)) return false;
        if (!GregTechIcons.machineDrawsNothing(te)) return false;
        emptyMachines.incrementAndGet();
        return true;
    }

    private static boolean hasEmptyMachineRenderer(TileEntity te) {
        final TileEntitySpecialRenderer renderer = TileEntityRendererDispatcher.instance.getSpecialRenderer(te);
        return renderer != null && renderer.getClass().getName().equals(EMPTY_MACHINE_RENDERER);
    }

    /**
     * For the log: how many loaded drawers and barrels have icons in the mesh, need no renderer at all, have a snapshot
     * that no longer matches how they look (should be zero), and have none yet (not meshed so far).
     */
    public static int[] audit() {
        final WorldClient world = Minecraft.getMinecraft().theWorld;
        final int[] found = new int[4];
        if (storage && world != null) {
            forEachLoaded(world, o -> {
                if (!(o instanceof BakedTileEntity te)) return;
                final BakeSnapshot has = te.angelica$snapshot();
                if (has == null) {
                    found[3]++;
                    return;
                }
                if (has.quads().count() > 0) found[0]++;
                if (has.complete()) found[1]++;
                if (!has.equals(te.angelica$bake())) found[2]++;
            });
        }
        return found;
    }

    public static Map<String, String> refusedItems() {
        return new TreeMap<>(ItemIcons.refusals());
    }

    public static int knownItems() {
        return ItemIcons.size();
    }

    static void warnOnce(String mod, Throwable t) {
        if (warned.add(mod)) AngelicaMod.LOGGER.warn("Tile entity baking: reading " + mod + " failed, that block keeps its own renderer", t);
    }


    public static final class Listener {
        @SubscribeEvent
        public void onTexturesStitched(TextureStitchEvent.Post event) {
            epoch++;
            ItemIcons.clear();
            PipeBodies.clear();
            refreshStorage = true;
        }
    }
}
