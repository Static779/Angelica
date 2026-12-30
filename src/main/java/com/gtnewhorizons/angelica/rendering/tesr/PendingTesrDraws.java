package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.DepthEcho;
import net.minecraft.tileentity.TileEntity;

/**
 * Lets a block entity renderer keep geometry pending across consecutive block entities of its own kind during the
 * block entity pass.
 */
public final class PendingTesrDraws {

    private static Pending pending;
    private static boolean inPass;

    private PendingTesrDraws() {
    }

    public static boolean canDefer() {
        return inPass;
    }

    public static void hold(Pending owner) {
        if (pending != owner) flush();
        pending = owner;
        TeBudgetLog.queued++;
    }

    public static void beforeTileEntity(TileEntity next) {
        if (pending != null && !pending.canWaitFor(next)) flush();
    }

    public static void beginPass() {
        inPass = true;
    }

    public static void endPass() {
        inPass = false;
        flush();
    }

    public static void flush() {
        final Pending owner = pending;
        if (owner == null) return;
        pending = null;
        // The held geometry belongs to an earlier tile entity, so the budget log must not charge it to the current one.
        final long work0 = TeBudgetLog.active ? TeBudgetLog.work() : 0L;
        DepthEcho.beginImmediate();
        try {
            owner.flush();
        } finally {
            DepthEcho.endImmediate();
            if (TeBudgetLog.active) TeBudgetLog.excludeSince(work0);
        }
    }

    public interface Pending {
        boolean canWaitFor(TileEntity next);

        void flush();
    }
}
