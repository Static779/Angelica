package com.gtnewhorizons.angelica.rendering.tebake;

import com.gtnewhorizons.angelica.AngelicaMod;
import net.minecraft.block.Block;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.util.List;

/**
 * Reads a Storage Drawers tile entity. Bound by name, since the mod is not a dependency; if anything it needs is
 * missing, drawers are left to their own renderer. Client thread only.
 */
public final class StorageDrawersBaker {
    private static final String PKG = "com.jaquadro.minecraft.storagedrawers.";

    private static boolean ready, failed;
    private static Class<?> drawersBlock;
    private static MethodHandle count, enabled, drawer, direction, rotation, shrouded, sealed, quantified, statusLevel;
    private static MethodHandle prototype, extendedData, storedStackSize, remainingCapacity;
    private static MethodHandle halfDepth, trimDepth, labelHandlers, fancy;

    private StorageDrawersBaker() {}

    private static boolean load() {
        if (ready || failed) return ready;
        try {
            final MethodHandles.Lookup lookup = MethodHandles.lookup();
            final Class<?> tile = Class.forName(PKG + "block.tile.TileEntityDrawers");
            count = lookup.unreflect(tile.getMethod("getDrawerCount"));
            enabled = lookup.unreflect(tile.getMethod("isDrawerEnabled", int.class));
            drawer = lookup.unreflect(tile.getMethod("getDrawer", int.class));
            direction = lookup.unreflect(tile.getMethod("getDirection"));
            rotation = lookup.unreflect(tile.getMethod("getRotation"));
            shrouded = lookup.unreflect(tile.getMethod("isShrouded"));
            sealed = lookup.unreflect(tile.getMethod("isSealed"));
            quantified = lookup.unreflect(tile.getMethod("isQuantified"));
            statusLevel = lookup.unreflect(tile.getMethod("getEffectiveStatusLevel"));
            final Class<?> slot = Class.forName(PKG + "api.storage.IDrawer");
            prototype = lookup.unreflect(slot.getMethod("getStoredItemPrototype"));
            extendedData = lookup.unreflect(slot.getMethod("getExtendedData", String.class));
            storedStackSize = lookup.unreflect(slot.getMethod("getStoredItemStackSize"));
            remainingCapacity = lookup.unreflect(slot.getMethod("getRemainingCapacity"));
            drawersBlock = Class.forName(PKG + "block.BlockDrawers");
            halfDepth = lookup.unreflectGetter(drawersBlock.getField("halfDepth"));
            trimDepth = lookup.unreflect(drawersBlock.getMethod("getTrimDepth"));
            final Class<?> mod = Class.forName(PKG + "StorageDrawers");
            final Object registry = mod.getField("renderRegistry").get(null);
            labelHandlers = lookup.unreflect(registry.getClass().getMethod("getRenderHandlers")).bindTo(registry);
            final Object config = mod.getField("config").get(null);
            fancy = lookup.unreflect(config.getClass().getMethod("isFancyItemRenderEnabled")).bindTo(config);
            ready = true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed = true;
            AngelicaMod.LOGGER.warn("Tile entity baking: this Storage Drawers version is not supported, drawers stay unbaked ({})", e.toString());
        }
        return ready;
    }

    /** Settings a snapshot depends on that no block update announces. */
    static boolean fancyIcons() {
        if (!load()) return false;
        try {
            return (boolean) fancy.invoke();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Label drawers other mods add. Thaumcraft's draws an aspect that depends on the player, and only on slots that carry
     * one, so those slots are left out. Any other handler could draw on every slot, so then nothing is baked.
     */
    private static boolean unknownLabels() throws Throwable {
        for (Object handler : (List<?>) labelHandlers.invoke()) {
            if (!handler.getClass().getName().startsWith(PKG + "integration.Thaumcraft")) return true;
        }
        return false;
    }

    public static BakeSnapshot bake(TileEntity te) {
        if (!load() || te.getWorldObj() == null) return BakeSnapshot.nothing();
        try {
            if (fancyIcons() || unknownLabels()) return BakeSnapshot.nothing();
            // Not te.getBlockType(): that caches, and this can run while the block is being swapped.
            final Block block = te.getWorldObj().getBlock(te.xCoord, te.yCoord, te.zCoord);
            if (!drawersBlock.isInstance(block)) return BakeSnapshot.nothing();
            if ((boolean) shrouded.invoke(te) || (boolean) sealed.invoke(te)) return new BakeSnapshot(BakedQuads.EMPTY, 0, true, TeBaking.epoch());

            final int side = (int) direction.invoke(te), slots = (int) count.invoke(te);
            if (side < 0 || side > 5 || slots < 1 || slots > 4) return BakeSnapshot.nothing();
            final BakedIcon[] icons = new BakedIcon[slots];
            int quads = 0, mask = 0;
            boolean complete = !(TeBaking.keepsAmounts() && (boolean) quantified.invoke(te));
            for (int i = 0; i < slots; i++) {
                if (!(boolean) enabled.invoke(te, i)) continue;
                final Object slot = drawer.invoke(te, i);
                final ItemStack stack = slot == null ? null : (ItemStack) prototype.invoke(slot);
                if (stack == null) continue;
                final BakedIcon icon = extendedData.invoke(slot, "aspect") != null ? null : ItemIcons.of(stack);
                if (icon == null || !icon.bakeable()) {
                    complete = false;
                    continue;
                }
                icons[i] = icon;
                quads += SurfaceIcons.quadsFor(icon);
                mask |= 1 << i;
            }
            final BakedQuads out = quads == 0 ? BakedQuads.EMPTY : new BakedQuads(quads);
            final float depth = (boolean) halfDepth.invoke(block) ? .5f : 1, trim = (float) trimDepth.invoke(block);
            final int turn = (int) rotation.invoke(te);
            for (int i = 0; i < slots; i++) {
                if (icons[i] != null) SurfaceIcons.add(out, icons[i], SurfaceIcons.drawer(side, turn, slots, i, depth, trim), side);
            }
            return new BakeSnapshot(out, mask, complete, TeBaking.epoch());
        } catch (Throwable t) {
            TeBaking.warnOnce("Storage Drawers", t);
            return BakeSnapshot.nothing();
        }
    }

    /**
     * What the drawer block's own model shows of the amounts inside a compacting drawer: which slots hold something
     * and which are full. Compacting drawers rebuild their chunk section on every single item in or out; this tells
     * whether that rebuild could change a pixel.
     *
     * @return -1 when a fill bar is shown, so that any change can
     */
    public static int visibleFill(TileEntity te) {
        if (!load()) return -1;
        try {
            if ((int) statusLevel.invoke(te) >= 2) return -1;
            int out = 0;
            for (int i = 0, n = (int) count.invoke(te); i < n; i++) {
                final Object slot = drawer.invoke(te, i);
                if (slot == null) continue;
                if ((boolean) enabled.invoke(te, i) && (int) storedStackSize.invoke(slot) > 0) out |= 1 << i;
                if ((int) remainingCapacity.invoke(slot) == 0) out |= 16 << i;
            }
            return out;
        } catch (Throwable t) {
            TeBaking.warnOnce("Storage Drawers", t);
            return -1;
        }
    }
}
