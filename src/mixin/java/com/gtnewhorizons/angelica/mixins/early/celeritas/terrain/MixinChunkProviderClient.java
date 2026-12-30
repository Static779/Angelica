package com.gtnewhorizons.angelica.mixins.early.celeritas.terrain;

import com.gtnewhorizons.angelica.mixins.interfaces.ClientChunkList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import org.embeddedt.embeddium.impl.render.chunk.map.ChunkStatus;
import org.embeddedt.embeddium.impl.render.chunk.map.ChunkTrackerHolder;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collection;

@Mixin(ChunkProviderClient.class)
public abstract class MixinChunkProviderClient implements ClientChunkList {
    /** Not the game's own list of chunks: Hodgepodge removes that one. */
    @Unique
    private final Long2ObjectOpenHashMap<Chunk> angelica$loadedChunks = new Long2ObjectOpenHashMap<>();

    @Override
    public Collection<Chunk> angelica$loadedChunks() {
        return angelica$loadedChunks.values();
    }

    @Shadow @Final private World worldObj;

    @Inject(method = "loadChunk", at = @At("RETURN"))
    private void celeritas$afterLoadChunk(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        angelica$loadedChunks.put(ChunkCoordIntPair.chunkXZ2Int(x, z), cir.getReturnValue());
        ChunkTrackerHolder.get(this.worldObj).onChunkStatusAdded(x, z, ChunkStatus.FLAG_ALL);
    }

    @Inject(method = "unloadChunk", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/chunk/Chunk;onChunkUnload()V", shift = At.Shift.AFTER))
    private void celeritas$afterUnloadChunk(int x, int z, CallbackInfo ci) {
        angelica$loadedChunks.remove(ChunkCoordIntPair.chunkXZ2Int(x, z));
        ChunkTrackerHolder.get(this.worldObj).onChunkStatusRemoved(x, z, ChunkStatus.FLAG_ALL);
    }
}
