package com.gtnewhorizons.angelica.rendering.tebake;

import com.gtnewhorizons.angelica.rendering.tesr.SectionBuiltBlockEntity;
import net.minecraft.world.IBlockAccess;

/** Mixed into tile entities whose still parts can be baked into the chunk mesh. */
public interface BakedTileEntity extends SectionBuiltBlockEntity {

    /** Works out what the tile entity looks like now, as far as it can be baked. Client thread only. */
    BakeSnapshot angelica$bake();

    /** The published snapshot. Read once by a mesh worker. */
    BakeSnapshot angelica$snapshot();

    void angelica$publish(BakeSnapshot snapshot);

    /** Parts of this tile entity that are in the mesh on screen. The renderer must not draw those. */
    int angelica$meshed();

    /** Whether the tile entity can be left off the render lists once complete, rather than checked each frame. */
    boolean angelica$leavesList();

    @Override
    default int angelica$prepareFromSection(IBlockAccess world) {
        throw new IllegalStateException("Baked tile entities are meshed from their snapshot");
    }
}
