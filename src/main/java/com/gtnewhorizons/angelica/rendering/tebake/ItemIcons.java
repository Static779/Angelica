package com.gtnewhorizons.angelica.rendering.tebake;

import com.gtnewhorizons.angelica.rendering.celeritas.SpriteExtension;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.init.Blocks;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.IIcon;
import net.minecraftforge.client.IItemRenderer;
import net.minecraftforge.client.MinecraftForgeClient;
import org.embeddedt.embeddium.impl.render.chunk.sprite.SpriteTransparencyLevel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns an item into a {@link BakedIcon}, once per different item. Two items are the same only if item, damage and NBT
 * all match, because that is everything the icon can depend on; items that merely share an ore dictionary name can look
 * different. Client thread only: this calls into other mods' item code.
 *
 * <p>An item is refused, and stays with the tile entity's own renderer, whenever its look is not known to be a stack of
 * plain pictures: an unknown item renderer, the moving enchantment glint, see-through or animated pictures, fluids.
 */
final class ItemIcons {

    private static final int FULL_CHECK_TICKS = 20;

    private record Key(Item item, int damage, NBTTagCompound tag) {}

    private static final class Entry {
        final ItemStack stack;
        BakedIcon icon;

        Entry(ItemStack stack, BakedIcon icon) {
            this.stack = stack;
            this.icon = icon;
        }
    }

    private static final Map<Key, Entry> icons = new HashMap<>();
    private static final List<Entry> checking = new ArrayList<>();

    private ItemIcons() {}

    static BakedIcon of(ItemStack stack) {
        final Item item = stack.getItem();
        if (item == null) return BakedIcon.refused("item is missing");
        final NBTTagCompound tag = stack.getTagCompound();
        Entry entry = icons.get(new Key(item, stack.getItemDamage(), tag));
        if (entry == null) {
            // The stack belongs to the drawer, which may change it, so key and entry keep their own copy.
            final ItemStack own = stack.copy();
            // Copied again before any item code sees it: a key must not change once it is in the map.
            final Key key = new Key(item, own.getItemDamage(), own.hasTagCompound() ? (NBTTagCompound) own.getTagCompound().copy() : null);
            entry = new Entry(own, placeSafely(resolveSafely(own)));
            icons.put(key, entry);
        }
        return entry.icon;
    }

    static void clear() {
        IconSheet.clear();
        icons.clear();
        checking.clear();
    }

    static int size() {
        return icons.size();
    }

    /** Refused items and why, for the log. */
    static Map<String, String> refusals() {
        final Map<String, String> out = new HashMap<>();
        for (Entry e : icons.values()) {
            if (!e.icon.bakeable()) out.put(Item.itemRegistry.getNameForObject(e.stack.getItem()) + ":" + e.stack.getItemDamage(), e.icon.refusal());
        }
        return out;
    }

    /**
     * Asks again for a few items each tick, so every item is asked about once a second. No event tells us that an item's
     * code answers differently from one moment to the next (a colour that cycles, say), so an item caught doing that is
     * refused from then on.
     *
     * @return true if an item was refused, so whatever was baked with it has to go
     */
    static boolean recheck() {
        if (checking.isEmpty()) checking.addAll(icons.values());
        boolean changed = false;
        final int share = Math.max(1, (icons.size() + FULL_CHECK_TICKS - 1) / FULL_CHECK_TICKS);
        for (int i = 0; i < share && !checking.isEmpty(); i++) {
            final Entry entry = checking.remove(checking.size() - 1);
            if (!entry.icon.bakeable()) continue;
            final BakedIcon now = resolveSafely(entry.stack);
            if (now.looksLike(entry.icon)) continue;
            entry.icon = BakedIcon.refused("its icon changes by itself");
            changed = true;
        }
        return changed;
    }

    private static BakedIcon placeSafely(BakedIcon icon) {
        if (!icon.bakeable() || icon.cube()) return icon;
        try {
            return IconSheet.place(icon);
        } catch (RuntimeException | LinkageError e) {
            return BakedIcon.refused("its picture could not be read: " + e.getClass().getSimpleName());
        }
    }

    private static BakedIcon resolveSafely(ItemStack stack) {
        try {
            return resolve(stack);
        } catch (Throwable t) {
            return BakedIcon.refused("its icon code failed: " + t.getClass().getSimpleName());
        }
    }

    private static BakedIcon resolve(ItemStack stack) {
        final IItemRenderer custom = MinecraftForgeClient.getItemRenderer(stack, IItemRenderer.ItemRenderType.INVENTORY);
        if (custom != null) return GregTechIcons.resolve(custom, stack);

        final Item item = stack.getItem();
        if (stack.getItemSpriteNumber() == 0) {
            final Block block = Block.getBlockFromItem(item);
            // The same order RenderItem asks in: anything drawn as a block never reaches the flat path.
            if (RenderBlocks.renderItemIn3d(block.getRenderType())) return resolveBlock(stack, block);
        }

        final boolean multi = item.requiresMultipleRenderPasses();
        final int atlas = multi ? item.getSpriteNumber() : stack.getItemSpriteNumber();
        if (atlas != 0 && atlas != 1) return BakedIcon.refused("its icon is on an unknown texture");
        final int passes = item.getRenderPasses(stack.getItemDamage());
        final List<BakedIcon.Layer> layers = new ArrayList<>(passes);
        for (int pass = 0; pass < passes; pass++) {
            final IIcon icon = multi ? item.getIcon(stack, pass) : stack.getIconIndex();
            if (icon == null) continue;
            if (stack.hasEffect(pass)) return BakedIcon.refused("enchantment glint moves");
            final String problem = addFlatLayer(layers, icon, atlas == 1, item.getColorFromItemStack(stack, pass));
            if (problem != null) return BakedIcon.refused(problem);
        }
        return BakedIcon.flat(layers.toArray(new BakedIcon.Layer[0]));
    }

    private static BakedIcon resolveBlock(ItemStack stack, Block block) {
        final int type = block.getRenderType();
        if (type != 0 && type != 31) return BakedIcon.refused("block with its own shape");
        if (!(stack.getItem() instanceof ItemBlock)) return BakedIcon.refused("block with its own shape");
        // RenderBlocks treats these by name: grass has its own tint rules, the others are turned to face the viewer.
        if (block == Blocks.grass) return BakedIcon.refused("grass block");
        if (block.getRenderBlockPass() != 0) return BakedIcon.refused("see-through block");
        int damage = stack.getItemDamage();
        if (block == Blocks.dispenser || block == Blocks.dropper || block == Blocks.furnace) damage = 3;

        block.setBlockBoundsForItemRender();
        if (block.getBlockBoundsMinX() != 0 || block.getBlockBoundsMinY() != 0 || block.getBlockBoundsMinZ() != 0
            || block.getBlockBoundsMaxX() != 1 || block.getBlockBoundsMaxY() != 1 || block.getBlockBoundsMaxZ() != 1) {
            return BakedIcon.refused("block with its own shape");
        }
        final int tint = block.getRenderColor(damage);
        final List<BakedIcon.Layer> sides = new ArrayList<>(3);
        for (int side : SurfaceIcons.CUBE_SIDES) {
            final IIcon icon = block.getIcon(side, damage);
            if (icon == null) return BakedIcon.refused("block without an icon");
            final String problem = addLayer(sides, icon, false, tint);
            if (problem != null) return BakedIcon.refused(problem);
            // The mesh draws a pixel or leaves it out, so there is no half see-through.
            if (((SpriteExtension) icon).celeritas$getTransparencyLevel() == SpriteTransparencyLevel.TRANSLUCENT) return BakedIcon.refused("see-through block");
        }
        return BakedIcon.cube(sides.toArray(new BakedIcon.Layer[0]));
    }

    /** @return what is wrong with it, or null */
    static String addFlatLayer(List<BakedIcon.Layer> layers, IIcon icon, boolean itemsAtlas, int rgb) {
        // Its finished picture is made once, so one with frames would stand still.
        if (icon instanceof TextureAtlasSprite sprite && sprite.hasAnimationMetadata()) return "animated picture";
        return addLayer(layers, icon, itemsAtlas, rgb);
    }

    /**
     * Adds one picture of a flat icon, or one side of a block.
     *
     * @return what is wrong with it, or null
     */
    static String addLayer(List<BakedIcon.Layer> layers, IIcon icon, boolean itemsAtlas, int rgb) {
        if (!(icon instanceof TextureAtlasSprite sprite)) return "its icon is not a plain picture";
        layers.add(new BakedIcon.Layer(sprite, itemsAtlas, rgb & 0xFFFFFF));
        return null;
    }
}
