package com.gtnewhorizons.angelica.rendering.tebake;

import com.gtnewhorizons.angelica.AngelicaMod;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;
import org.joml.Matrix4f;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.util.List;

/** Reads a JABBA barrel. Bound by name, like {@link StorageDrawersBaker}. Client thread only. */
public final class JabbaBaker {
    private static final String PKG = "mcp.mobius.betterbarrels.";

    private static boolean ready, failed;
    private static MethodHandle storage, itemForRender, sideUpgrades, rotation, showItems;
    private static Class<?> overlayItem;
    private static int front, sticker;

    private JabbaBaker() {}

    private static boolean load() {
        if (ready || failed) return ready;
        try {
            final MethodHandles.Lookup lookup = MethodHandles.lookup();
            final Class<?> tile = Class.forName(PKG + "common.blocks.TileEntityBarrel");
            storage = lookup.unreflect(tile.getMethod("getStorage"));
            itemForRender = lookup.unreflect(Class.forName(PKG + "common.blocks.IBarrelStorage").getMethod("getItemForRender"));
            sideUpgrades = lookup.unreflectGetter(tile.getField("sideUpgrades"));
            rotation = lookup.unreflectGetter(tile.getField("rotation"));
            showItems = lookup.unreflectGetter(Class.forName(PKG + "BetterBarrels").getField("renderStackAndText"));
            overlayItem = Class.forName(PKG + "common.items.IOverlayItem");
            final Class<?> upgrades = Class.forName(PKG + "common.items.upgrades.UpgradeSide");
            front = upgrades.getField("FRONT").getInt(null);
            sticker = upgrades.getField("STICKER").getInt(null);
            // The mixins that leave out what is baked, and notice a new item, only attach to methods like these.
            final Class<?> at = Class.forName(PKG + "common.blocks.logic.Coordinates"), renderer = Class.forName(PKG + "client.render.TileEntityBaseRenderer");
            renderer.getDeclaredMethod("renderStackOnBlock", ItemStack.class, ForgeDirection.class, ForgeDirection.class, at, float.class, double.class, double.class);
            renderer.getDeclaredMethod("renderTextOnBlock", String.class, ForgeDirection.class, ForgeDirection.class, at, float.class, double.class, double.class, int.class, byte.class);
            CallSites.require(PKG + "client.render.TileEntityBarrelRenderer", List.of("renderTileEntityAt", "func_147500_a"), List.of("renderStackOnBlock"));
            CallSites.require(PKG + "client.render.TileEntityBarrelRenderer", List.of("renderTileEntityAt", "func_147500_a"), List.of("renderTextOnBlock"));
            CallSites.require(PKG + "network.Message0x01ContentUpdate", "channelRead0", "getTileEntity", "func_147438_o");
            CallSites.require(PKG + "network.Message0x06FullStorage", "channelRead0", "getTileEntity", "func_147438_o");
            ready = true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed = true;
            AngelicaMod.LOGGER.warn("Tile entity baking: this JABBA version is not supported, barrels stay unbaked ({})", e.toString());
        }
        return ready;
    }

    /** With a hammer or upgrade in hand the renderer adds an overlay to every barrel, so it has to run. */
    static boolean overlayShown() {
        if (!ready) return false;
        final Minecraft mc = Minecraft.getMinecraft();
        final ItemStack held = mc.thePlayer == null ? null : mc.thePlayer.getHeldItem();
        return held != null && overlayItem.isInstance(held.getItem());
    }

    static boolean showsItems() {
        if (!load()) return false;
        try {
            return (boolean) showItems.invoke();
        } catch (Throwable t) {
            return false;
        }
    }

    public static BakeSnapshot bake(TileEntity te) {
        if (!load() || te.getWorldObj() == null) return BakeSnapshot.nothing();
        try {
            if (!(boolean) showItems.invoke()) return new BakeSnapshot(BakedQuads.EMPTY, 0, true, TeBaking.epoch());
            final Object store = storage.invoke(te);
            final ItemStack stack = store == null ? null : (ItemStack) itemForRender.invoke(store);
            if (stack == null) return new BakeSnapshot(BakedQuads.EMPTY, 0, true, TeBaking.epoch());
            final BakedIcon icon = ItemIcons.of(stack);
            if (!icon.bakeable()) return BakeSnapshot.nothing();

            final int[] upgrades = (int[]) sideUpgrades.invoke(te);
            int labels = 0;
            for (int side = 0; side < 6; side++) if (shown(upgrades, side)) labels++;
            final BakedQuads out = new BakedQuads(labels * SurfaceIcons.quadsFor(icon));
            final int turned = ((ForgeDirection) rotation.invoke(te)).ordinal();
            for (int side = 0; side < 6; side++) {
                if (!shown(upgrades, side)) continue;
                final Matrix4f place = SurfaceIcons.barrel(side, turned);
                SurfaceIcons.add(out, icon, place, side);
            }
            // The amount is written under every item, so keeping amounts means the renderer still runs for them.
            return new BakeSnapshot(out, 1, !TeBaking.keepsAmounts(), TeBaking.epoch());
        } catch (Throwable t) {
            TeBaking.warnOnce("JABBA", t);
            return BakeSnapshot.nothing();
        }
    }

    private static boolean shown(int[] upgrades, int side) {
        return side < upgrades.length && (upgrades[side] == front || upgrades[side] == sticker);
    }
}
