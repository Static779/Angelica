package com.gtnewhorizons.angelica.rendering.tebake;

import com.gtnewhorizons.angelica.rendering.tesr.SectionBuiltBlockEntity;

/** Mixed into Logistics Pipes' tile entity, whose body can be part of the chunk mesh. Client thread only. */
public interface MeshedPipeBody extends SectionBuiltBlockEntity {

    /** Whether the mesh being built right now got the body. */
    void angelica$setBodyCaptured(boolean captured);

    boolean angelica$isBodyCaptured();

    /** Whether the mesh on screen contains the body, so the renderer must not draw it. */
    boolean angelica$isBodyMeshed();

    /** Writes into a section's results which of its pipes the capture that just ended put in the mesh. */
    static void collect(SectionBuiltBlockEntity[] built, int[] results) {
        for (int i = 0; i < built.length; i++) {
            if (built[i] instanceof MeshedPipeBody pipe) results[i] = pipe.angelica$isBodyCaptured() ? 1 : 0;
        }
    }
}
