package com.gtnewhorizons.angelica.rendering.tebake;

import com.gtnewhorizons.angelica.AngelicaMod;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.IIcon;
import net.minecraftforge.client.IItemRenderer;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * GregTech draws its ingots, dusts, plates and circuits with its own item renderer, but two of those renderers only
 * stack plain pictures: GeneratedMaterialRenderer (tinted icon, then overlay) and GeneratedItemRenderer (one icon). For
 * exactly these two classes the same pictures are read straight from the item. Every other GregTech renderer (cosmic
 * and rainbow materials, filled cells, data sticks) stays with the tile entity's renderer.
 *
 * <p>Found by name, because GregTech is not a dependency. If a version names something differently, nothing GregTech is
 * baked and the log says so.
 */
final class GregTechIcons {
    private static final String PKG = "gregtech.common.render.items.";

    private static boolean ready, failed;
    private static Class<?> dispatcher, materialRenderer, itemRenderer, materialItem, metaItem;
    private static MethodHandle rendererFor, icon, overlay, rgba, fluidIn, largeCell;
    private static MethodHandle iconList, offset, electricStats;
    private static Object invisible;

    private GregTechIcons() {}

    private static void load() {
        if (ready || failed) return;
        try {
            final MethodHandles.Lookup lookup = MethodHandles.lookup();
            dispatcher = Class.forName(PKG + "MetaGeneratedItemRenderer");
            materialRenderer = Class.forName(PKG + "GeneratedMaterialRenderer");
            itemRenderer = Class.forName(PKG + "GeneratedItemRenderer");
            materialItem = Class.forName("gregtech.api.interfaces.IGT_ItemWithMaterialRenderer");
            metaItem = Class.forName("gregtech.api.items.MetaGeneratedItem");
            rendererFor = privateMethod(lookup, dispatcher, "getRendererForItemStack", ItemStack.class);
            icon = lookup.unreflect(materialItem.getMethod("getIcon", int.class, int.class));
            overlay = lookup.unreflect(materialItem.getMethod("getOverlayIcon", int.class, int.class));
            rgba = lookup.unreflect(materialItem.getMethod("getRGBa", ItemStack.class));
            fluidIn = lookup.unreflect(Class.forName("gregtech.api.util.GTUtility").getMethod("getFluidForFilledItem", ItemStack.class, boolean.class));
            largeCell = privateMethod(lookup, itemRenderer, "getLargeFluidCell", ItemStack.class);
            iconList = lookup.unreflectGetter(metaItem.getField("mIconList"));
            offset = lookup.unreflectGetter(metaItem.getField("mOffset"));
            electricStats = lookup.unreflectGetter(metaItem.getField("mElectricStats"));
            invisible = Class.forName("gregtech.api.enums.Textures$InvisibleIcon").getField("INVISIBLE_ICON").get(null);
            ready = true;
        } catch (ReflectiveOperationException | LinkageError e) {
            failed = true;
            AngelicaMod.LOGGER.warn("Tile entity baking: this GregTech version is not the one the item icons were read from, its items stay unbaked ({})", e.toString());
        }
    }

    private static MethodHandle privateMethod(MethodHandles.Lookup lookup, Class<?> owner, String name, Class<?>... args) throws ReflectiveOperationException {
        final Method m = owner.getDeclaredMethod(name, args);
        m.setAccessible(true);
        return lookup.unreflect(m);
    }

    static BakedIcon resolve(IItemRenderer custom, ItemStack stack) {
        final String unknown = "drawn by " + custom.getClass().getSimpleName();
        if (!custom.getClass().getName().equals(PKG + "MetaGeneratedItemRenderer")) return BakedIcon.refused(unknown);
        load();
        if (failed) return BakedIcon.refused("unknown GregTech version");
        try {
            final Object renderer = rendererFor.invoke(custom, stack);
            if (renderer.getClass() == materialRenderer) return material(stack);
            if (renderer.getClass() == itemRenderer) return single(stack);
            return BakedIcon.refused("drawn by " + renderer.getClass().getSimpleName());
        } catch (Throwable t) {
            return BakedIcon.refused("its icon code failed: " + t.getClass().getSimpleName());
        }
    }

    /** GeneratedMaterialRenderer.renderItem */
    private static BakedIcon material(ItemStack stack) throws Throwable {
        final Object item = stack.getItem();
        if (!materialItem.isInstance(item)) return BakedIcon.refused("not a GregTech material");
        if (fluidIn.invoke(stack, true) != null) return BakedIcon.refused("holds a fluid");
        final int meta = (short) stack.getItemDamage();
        final int count = stack.getItem().requiresMultipleRenderPasses() ? stack.getItem().getRenderPasses(meta) : 1;
        final List<BakedIcon.Layer> layers = new ArrayList<>(count * 2);
        for (int pass = 0; pass < count; pass++) {
            final IIcon base = (IIcon) icon.invoke(item, meta, pass);
            if (base != null) {
                final short[] tint = (short[]) rgba.invoke(item, stack);
                final String problem = ItemIcons.addFlatLayer(layers, base, true, rgb(tint));
                if (problem != null) return BakedIcon.refused(problem);
            }
            final IIcon top = (IIcon) overlay.invoke(item, meta, pass);
            if (top != null && top != invisible) {
                final boolean itemsAtlas = stack.getItem().getSpriteNumber() == 1;
                final String problem = ItemIcons.addFlatLayer(layers, top, itemsAtlas, 0xFFFFFF);
                if (problem != null) return BakedIcon.refused(problem);
            }
        }
        return BakedIcon.flat(layers.toArray(new BakedIcon.Layer[0]));
    }

    /** GeneratedItemRenderer.renderItem */
    private static BakedIcon single(ItemStack stack) throws Throwable {
        final Object item = stack.getItem();
        if (!metaItem.isInstance(item)) return BakedIcon.refused("not a GregTech item");
        if (largeCell.invoke(stack) != null) return BakedIcon.refused("large fluid cell");
        final short meta = (short) stack.getItemDamage();
        final Object icons = Array.get(iconList.invoke(item), meta - ((Number) offset.invoke(item)).intValue());
        if (Array.getLength(icons) > 1) {
            final Long[] stats = (Long[]) ((Map<?, ?>) electricStats.invoke(item)).get(meta);
            if (stats != null && stats[3] < 0) return BakedIcon.refused("shows its charge");
        }
        final IIcon only = (IIcon) Array.get(icons, 0);
        if (only == null) return BakedIcon.refused("has no icon");
        final List<BakedIcon.Layer> layers = new ArrayList<>(1);
        final String problem = ItemIcons.addFlatLayer(layers, only, true, 0xFFFFFF);
        return problem != null ? BakedIcon.refused(problem) : BakedIcon.flat(layers.toArray(new BakedIcon.Layer[0]));
    }

    private static int rgb(short[] tint) {
        return channel(tint[0]) << 16 | channel(tint[1]) << 8 | channel(tint[2]);
    }

    private static int channel(short v) {
        return Math.max(0, Math.min(255, v));
    }

    /** Set up once by whichever mesh worker asks first. */
    private static final class Machines {
        static final Class<?> DRAWS_ITSELF;
        static final MethodHandle MACHINE;

        static {
            Class<?> drawsItself = null;
            MethodHandle machine = null;
            try {
                drawsItself = Class.forName("gregtech.common.render.IMTERenderer");
                machine = MethodHandles.lookup().unreflect(Class.forName("gregtech.api.metatileentity.BaseMetaTileEntity").getMethod("getMetaTileEntity"));
            } catch (ReflectiveOperationException | LinkageError e) {
                AngelicaMod.LOGGER.warn("Tile entity baking: this GregTech version is not supported, every machine keeps its renderer call ({})", e.toString());
            }
            DRAWS_ITSELF = drawsItself;
            MACHINE = machine;
        }
    }

    /** For a tile entity that uses GregTech's machine renderer. False while the machine is not known yet. Any thread. */
    static boolean machineDrawsNothing(TileEntity te) {
        if (Machines.MACHINE == null) return false;
        try {
            final Object machine = Machines.MACHINE.invoke(te);
            return machine != null && !Machines.DRAWS_ITSELF.isInstance(machine);
        } catch (Throwable t) {
            return false;
        }
    }
}
