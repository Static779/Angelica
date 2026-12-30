package com.gtnewhorizons.angelica.rendering.tebake;

import com.gtnewhorizons.angelica.AngelicaMod;
import net.minecraft.block.Block;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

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
    private static MethodHandle prototype, extendedData, storedStackSize, remainingCapacity, storedCount, maxCapacity;
    private static MethodHandle halfDepth, trimDepth, barSteps, labelHandlers, fancy, showsBars;
    private static Object settings;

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
            storedCount = lookup.unreflect(slot.getMethod("getStoredItemCount"));
            maxCapacity = lookup.unreflect(slot.getMethod("getMaxCapacity"));
            drawersBlock = Class.forName(PKG + "block.BlockDrawers");
            halfDepth = lookup.unreflectGetter(drawersBlock.getField("halfDepth"));
            barSteps = lookup.unreflect(drawersBlock.getMethod("getIndSteps"));
            trimDepth = lookup.unreflect(drawersBlock.getMethod("getTrimDepth"));
            final Class<?> mod = Class.forName(PKG + "StorageDrawers");
            final Object registry = mod.getField("renderRegistry").get(null);
            labelHandlers = lookup.unreflect(registry.getClass().getMethod("getRenderHandlers")).bindTo(registry);
            final Object config = mod.getField("config").get(null);
            fancy = lookup.unreflect(config.getClass().getMethod("isFancyItemRenderEnabled")).bindTo(config);
            // The mixins that leave out what is baked only attach to methods that look exactly like this.
            final Class<?> renderer = Class.forName(PKG + "client.renderer.TileEntityDrawersRenderer");
            renderer.getDeclaredMethod("renderFastItem", ItemStack.class, tile, int.class, ForgeDirection.class, float.class, float.class);
            renderer.getDeclaredMethod("drawDrawerTexts", tile, int.class, ForgeDirection.class, float.class, float.class);
            CallSites.require(tile.getName(), "clientUpdateCount", "func_147479_m");
            CallSites.require(tile.getName(), "onDataPacket", "func_147479_m");
            CallSites.require(tile.getName() + "Comp", "clientUpdateCount", "func_147479_m");
            CallSites.require(drawersBlock.getName(), List.of("onBlockActivated", "func_149727_a"), List.of("markBlockForUpdate", "func_147471_g"), 2);
            settings = config.getClass().getField("cache").get(config);
            showsBars = lookup.unreflectGetter(settings.getClass().getField("enableIndicatorUpgrades"));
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
            // The world's block, not the one the tile entity remembers: this can run while it is being swapped.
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
     * What the drawer block's own model shows of the amounts inside: for a compacting drawer which slots hold something
     * and how far its front is filled, for others the lamp or bar that a status upgrade adds. Drawers ask for a new
     * mesh on every single item in or out; this tells whether it could look different. The bar counts in the steps the
     * block's own settings give it, a fourteenth of its width, so it can trail the amount by less than that.
     */
    public static long visibleFill(TileEntity te) {
        if (!load()) return UNKNOWN_FILL;
        try {
            final int level = (int) statusLevel.invoke(te), slots = (int) count.invoke(te);
            long out = 1;
            if (slots == 3) {
                for (int i = 1; i < 3; i++) out = out << 1 | ((boolean) enabled.invoke(te, i) && (int) storedStackSize.invoke(drawer.invoke(te, i)) > 0 ? 1 : 0);
                return level == 0 ? out : out << 3 | compactingFront(drawer.invoke(te, 0), level);
            }
            if (level == 0 || !(boolean) showsBars.invoke(settings)) return out;
            final Block block = te.getWorldObj().getBlock(te.xCoord, te.yCoord, te.zCoord);
            if (!drawersBlock.isInstance(block)) return UNKNOWN_FILL;
            final int steps = Math.min((int) barSteps.invoke(block), 1000);
            for (int i = 0; i < slots; i++) out = out << 11 | bar(drawer.invoke(te, i), level, steps > 0 ? steps : 1000);
            return out;
        } catch (Throwable t) {
            TeBaking.warnOnce("Storage Drawers", t);
            return UNKNOWN_FILL;
        }
    }

    /**
     * What a drawer's description packet says apart from its amounts. Everything else the block shows (trim, lock,
     * upgrades, tape, items) is in there, so two packets alike in this and in {@link #visibleFill} look the same.
     */
    public static NBTTagCompound withoutAmounts(NBTTagCompound tag) {
        final NBTTagCompound out = (NBTTagCompound) tag.copy();
        out.removeTag("Count");
        final NBTTagList slots = out.getTagList("Slots", 10);
        for (int i = 0; i < slots.tagCount(); i++) {
            final NBTTagCompound slot = slots.getCompoundTagAt(i);
            slot.removeTag("Count");
            // The server can keep the size of the stack that was put in, the client always has 1.
            if (slot.hasKey("ItemStack", 10)) slot.getCompoundTag("ItemStack").removeTag("Count");
        }
        // Once unlocked, the server says "locked by nothing" where the client says nothing.
        if (out.getByte("Lock") == 0) out.removeTag("Lock");
        return out;
    }

    /** Differs from every known fill, and callers treat it as visible. */
    public static final long UNKNOWN_FILL = 0;

    /** BlockCompDrawers.getIcon: one of seven pictures. */
    private static int compactingFront(Object slot, int level) throws Throwable {
        final int most = (int) maxCapacity.invoke(slot);
        if (most <= 0) return 0;
        if (level == 1) return (int) remainingCapacity.invoke(slot) == 0 ? 6 : 0;
        return Math.max(0, Math.min(6, (int) ((float) (int) storedCount.invoke(slot) / most * 6.99)));
    }

    /** DrawersRenderer.renderIndicator, at most 1001. */
    private static int bar(Object slot, int level, int steps) throws Throwable {
        if (slot == null) return 0;
        final int most = (int) maxCapacity.invoke(slot);
        if (most <= 0) return 0;
        if (level == 1) return (int) remainingCapacity.invoke(slot) == 0 ? 1 : 0;
        final int held = (int) storedCount.invoke(slot);
        return held <= 0 ? 0 : 1 + (int) Math.min(steps, (long) held * steps / most);
    }
}
