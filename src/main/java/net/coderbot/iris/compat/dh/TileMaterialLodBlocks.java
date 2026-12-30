package net.coderbot.iris.compat.dh;

import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBlockStateWrapper;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiChunkProcessingEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import net.coderbot.iris.Iris;
import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.gen.ChunkProviderServer;

/**
 * Distant Horizons keeps one block + metadata per LOD entry and never reads tile entities. Blocks that keep what they
 * are made of in a tile entity (ArchitectureCraft shapes) therefore get the look of the bare carrier block in LODs.
 * While DH turns a chunk into LOD data this swaps in the block the shape is made of.
 */
final class TileMaterialLodBlocks {
    /** Registry names of ArchitectureCraft's shape blocks ("shape" and "shapeSE") as DH serialises them. */
    private static final String SHAPE_PREFIX = "ArchitectureCraft:shape";
    private static final String BASE_NAME_KEY = "BaseName";
    private static final String BASE_META_KEY = "BaseData";

    private static volatile boolean loggedFirstSwap;
    private static volatile boolean loggedFailure;

    private TileMaterialLodBlocks() {}

    /**
     * Runs from Iris' early start, before Forge has its mod list, so this cannot ask whether ArchitectureCraft is
     * installed. The handler tells a shape by its registry name instead, which costs one string compare per block change.
     */
    static void bind() {
        DhApi.events.bind(DhApiChunkProcessingEvent.class, new DhApiChunkProcessingEvent() {
            @Override
            public void blockOrBiomeChangedDuringChunkProcessing(DhApiEventParam<EventParam> event) {
                if (AngelicaConfig.dhArchitectureBlocks) {
                    swapInMaterial(event.value);
                }
            }
        });
        Iris.logger.info("Distant Horizons: ArchitectureCraft shapes will use their material in LODs (hook bound).");
        if (AngelicaConfig.dhArchitectureLog) {
            DhArchitectureLog.bound();
        }
    }

    static boolean isShapeBlock(String dhSerial) {
        return dhSerial != null && dhSerial.regionMatches(true, 0, SHAPE_PREFIX, 0, SHAPE_PREFIX.length());
    }

    /** Called from DH's worker threads for every block change in every processed chunk, so the common path must stay cheap. */
    private static void swapInMaterial(DhApiChunkProcessingEvent.EventParam param) {
        final IDhApiBlockStateWrapper current = param.currentBlock;
        final String serial = current == null ? null : current.getSerialString();
        final boolean log = AngelicaConfig.dhArchitectureLog;
        if (log) {
            DhArchitectureLog.block(serial);
        }
        if (!isShapeBlock(serial)) {
            return;
        }
        final DhArchitectureLog.DhShapeEvent event = log ? new DhArchitectureLog.DhShapeEvent(serial, param.chunkX,
            param.chunkZ, param.relativeBlockPosX & 15, param.blockPosY, param.relativeBlockPosZ & 15) : null;
        if (param.getBlockOverride() != null) {
            note(event, DhArchitectureLog.Step.ALREADY_REPLACED, null);
            return;
        }
        try {
            final Object level = param.levelWrapper.getWrappedMcObject();
            if (!(level instanceof World world)) {
                note(event, DhArchitectureLog.Step.NOT_A_WORLD, "level=" + (level == null ? "null" : level.getClass().getName()));
                return;
            }
            final Chunk chunk = loadedChunk(world, param.chunkX, param.chunkZ);
            if (chunk == null) {
                note(event, DhArchitectureLog.Step.CHUNK_NOT_LOADED,
                    "world=" + world.getClass().getSimpleName() + " provider=" + world.getChunkProvider().getClass().getSimpleName());
                return;
            }
            // Read the map directly: Chunk's own getter would create a missing tile entity from this thread.
            final Object tile = chunk.chunkTileEntityMap.get(
                new ChunkPosition(param.relativeBlockPosX & 15, param.blockPosY, param.relativeBlockPosZ & 15));
            if (!(tile instanceof TileEntity tileEntity)) {
                note(event, DhArchitectureLog.Step.NO_TILE_ENTITY, "world=" + world.getClass().getSimpleName()
                    + " tileEntitiesInChunk=" + chunk.chunkTileEntityMap.size()
                    + " found=" + (tile == null ? "null" : tile.getClass().getName()));
                return;
            }
            final NBTTagCompound tag = new NBTTagCompound();
            tileEntity.writeToNBT(tag);
            final String baseName = tag.getString(BASE_NAME_KEY);
            if (baseName.isEmpty()) {
                note(event, DhArchitectureLog.Step.NO_MATERIAL, "tile=" + tileEntity.getClass().getName() + " saved=" + tag);
                return;
            }
            final Block base = Block.getBlockFromName(baseName);
            if (base == null || base == Blocks.air) {
                note(event, DhArchitectureLog.Step.MATERIAL_UNKNOWN, "material=\"" + baseName + "\"");
                return;
            }
            final int meta = tag.getInteger(BASE_META_KEY) & 15;
            param.setBlockOverride(DhApi.Delayed.wrapperFactory.getBlockStateWrapper(
                new Object[] { base, meta, Block.getIdFromBlock(base) }, param.levelWrapper));
            note(event, DhArchitectureLog.Step.SWAPPED, "material=\"" + baseName + "\":" + meta);
            if (!loggedFirstSwap) {
                loggedFirstSwap = true;
                Iris.logger.info("Distant Horizons: first ArchitectureCraft shape stored in a LOD as its material ({}:{}).", baseName, meta);
            }
        } catch (Throwable t) {
            note(event, DhArchitectureLog.Step.FAILED, t.toString());
            if (!loggedFailure) {
                loggedFailure = true;
                Iris.logger.warn("Distant Horizons: could not read an ArchitectureCraft shape's material for a LOD; it keeps the old look.", t);
            }
        }
    }

    private static void note(DhArchitectureLog.DhShapeEvent event, DhArchitectureLog.Step step, String detail) {
        if (event != null) {
            DhArchitectureLog.shape(step, event, detail);
        }
    }

    /** The chunk only if it is already loaded; never loads or generates one from DH's threads. */
    private static Chunk loadedChunk(World world, int chunkX, int chunkZ) {
        final IChunkProvider provider = world.getChunkProvider();
        if (provider instanceof ChunkProviderServer server) {
            return (Chunk) server.loadedChunkHashMap.getValueByKey(ChunkCoordIntPair.chunkXZ2Int(chunkX, chunkZ));
        }
        if (world.isRemote) {
            // the client provider hands back its empty chunk when the chunk is absent
            return provider.provideChunk(chunkX, chunkZ);
        }
        return null;
    }
}
