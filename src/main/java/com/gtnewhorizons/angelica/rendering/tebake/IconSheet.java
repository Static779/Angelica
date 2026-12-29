package com.gtnewhorizons.angelica.rendering.tebake;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.states.PixelStoreState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A texture of finished item pictures, one tile per different item, or one for each different side of a block: all
 * layers already tinted and laid over each other. The chunk mesh can only draw a pixel or not draw it, while the soft highlights GregTech lays over
 * its ingots, dusts and plates have to be mixed with the picture below. Mixing them once, here, gives the same pixels
 * the item renderer would. It has no smaller copies for far away, as the item renderer uses none: they would fill the
 * holes in glass and leaves. Render thread only.
 */
public final class IconSheet {
    private static final int SIZE = 2048;
    /** The item renderer drops pixels with an alpha of 0.1 or less. */
    private static final int DROPPED_ALPHA = 25;

    private static final class Shelf {
        final int y, height;
        int x;

        Shelf(int y, int height) {
            this.y = y;
            this.height = height;
        }
    }

    private static int texture, reader;
    private static final List<Shelf> shelves = new ArrayList<>();
    private static int shelvesEnd;
    /** Where each picture is, by what it is made of. Many blocks and items share one. */
    private static final Map<List<BakedIcon.Layer>, float[]> tiles = new HashMap<>();

    private IconSheet() {}

    /** The texture, or 0 before the first picture. */
    public static int texture() {
        return texture;
    }

    /** Forgets every tile. Only for when no mesh using one will be drawn again. */
    static void clear() {
        shelves.clear();
        tiles.clear();
        shelvesEnd = 0;
    }

    /** Puts an item's pictures on the sheet. @return the same icon with their places, or a refusal */
    static BakedIcon place(BakedIcon icon) {
        final BakedIcon.Layer[] layers = icon.layers();
        if (layers.length == 0) return icon;
        final float[] uv = new float[icon.cube() ? layers.length * 4 : 4];
        for (int i = 0; i * 4 < uv.length; i++) {
            final String problem = placePicture(icon.cube() ? List.of(layers[i]) : List.of(layers), uv, i * 4);
            if (problem != null) return BakedIcon.refused(problem);
        }
        return icon.placed(uv);
    }

    /** @return what is wrong with it, or null */
    private static String placePicture(List<BakedIcon.Layer> layers, float[] uv, int to) {
        final float[] known = tiles.get(layers);
        if (known != null) {
            System.arraycopy(known, 0, uv, to, 4);
            return null;
        }
        final int count = layers.size();
        final int[][] pixels = new int[count][];
        final int[] widths = new int[count], tints = new int[count];
        for (int i = 0; i < count; i++) {
            final TextureAtlasSprite sprite = layers.get(i).sprite();
            if (sprite.getIconWidth() != sprite.getIconHeight()) return "its picture is not square";
            widths[i] = sprite.getIconWidth();
            tints[i] = layers.get(i).rgb();
            pixels[i] = read(sprite, layers.get(i).itemsAtlas());
        }
        int size = 0;
        for (int w : widths) size = Math.max(size, w);
        for (int w : widths) if (size % w != 0) return "its pictures do not fit on each other";
        final int[] picture = compose(pixels, widths, tints, size);
        if (picture == null) return "see-through picture";
        final int[] at = allocate(size + 2);
        if (at == null) return "no room left for more pictures";
        upload(picture, size, at[0], at[1]);
        final float x = at[0] + 1, y = at[1] + 1;
        final float[] tile = {x / SIZE, y / SIZE, (x + size) / SIZE, (y + size) / SIZE};
        tiles.put(layers, tile);
        System.arraycopy(tile, 0, uv, to, 4);
        return null;
    }

    /**
     * Lays square pictures over each other the way the item renderer's blending does.
     *
     * @param widths each picture's side, a divisor of {@code size}
     * @param pixels each picture's pixels as ABGR, top row first
     * @param tints a colour to multiply each picture with, as RGB
     * @return the result as ABGR with every pixel either solid or empty, or null if what is behind the item would show
     */
    static int[] compose(int[][] pixels, int[] widths, int[] tints, int size) {
        final int[] out = new int[size * size];
        for (int layer = 0; layer < pixels.length; layer++) {
            final int scale = size / widths[layer], tint = tints[layer];
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    final int c = pixels[layer][y / scale * widths[layer] + x / scale];
                    final int a = c >>> 24, i = y * size + x;
                    if (a <= DROPPED_ALPHA) continue;
                    if (a < 255 && out[i] == 0) return null;
                    final int r = mix((c & 255) * (tint >> 16 & 255) / 255, out[i] & 255, a);
                    final int g = mix((c >> 8 & 255) * (tint >> 8 & 255) / 255, out[i] >> 8 & 255, a);
                    final int b = mix((c >> 16 & 255) * (tint & 255) / 255, out[i] >> 16 & 255, a);
                    out[i] = 0xFF000000 | b << 16 | g << 8 | r;
                }
            }
        }
        return out;
    }

    private static int mix(int over, int under, int alpha) {
        return (over * alpha + under * (255 - alpha) + 127) / 255;
    }

    /** @return the top left corner of a free square, or null */
    private static int[] allocate(int size) {
        for (Shelf s : shelves) {
            if (s.height == size && s.x + size <= SIZE) return take(s, size);
        }
        if (size > SIZE || shelvesEnd + size > SIZE) return null;
        final Shelf s = new Shelf(shelvesEnd, size);
        shelvesEnd += size;
        shelves.add(s);
        return take(s, size);
    }

    private static int[] take(Shelf s, int size) {
        final int[] at = {s.x, s.y};
        s.x += size;
        return at;
    }

    /** Reads a picture back from its atlas, because the game drops its own copy once an atlas is uploaded. */
    private static int[] read(TextureAtlasSprite sprite, boolean itemsAtlas) {
        final ResourceLocation name = itemsAtlas ? TextureMap.locationItemsTexture : TextureMap.locationBlocksTexture;
        final ITextureObject atlas = Minecraft.getMinecraft().getTextureManager().getTexture(name);
        final int size = sprite.getIconWidth();
        final ByteBuffer bytes = BufferUtils.createByteBuffer(size * size * 4);
        final int previousRead = GLSMFramebuffer.getReadFramebuffer();
        final int previousPack = GLStateManager.ctx().boundPixelPackBuffer;
        if (reader == 0) reader = GLSMFramebuffer.glGenFramebuffers();
        BatchStateGuard.suspend();
        try {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, reader);
            GLSMFramebuffer.attachTextureForReading(GL30.GL_COLOR_ATTACHMENT0, atlas.getGlTextureId());
            if (GLSMFramebuffer.glCheckFramebufferStatus(GL30.GL_READ_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("the atlas cannot be read");
            }
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            GLSMTextures.forcePixelPackState(PixelStoreState.DEFAULT);
            GLSMFramebuffer.glReadPixels(sprite.getOriginX(), sprite.getOriginY(), size, size, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, bytes);
        } finally {
            // An atlas still attached would stay in video memory after a resource pack change.
            GLSMFramebuffer.attachTextureForReading(GL30.GL_COLOR_ATTACHMENT0, 0);
            GLSMTextures.restorePixelPackState(PixelStoreState.DEFAULT);
            GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, previousPack);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousRead);
            BatchStateGuard.resume();
        }
        final int[] out = new int[size * size];
        bytes.asIntBuffer().get(out);
        return out;
    }

    /** Writes the picture with its outer pixels repeated once around it, so no rounding can reach a neighbour. */
    private static void upload(int[] picture, int size, int x, int y) {
        final int outer = size + 2;
        final ByteBuffer bytes = BufferUtils.createByteBuffer(outer * outer * 4);
        for (int row = 0; row < outer; row++) {
            for (int column = 0; column < outer; column++) {
                final int px = Math.min(Math.max(column - 1, 0), size - 1), py = Math.min(Math.max(row - 1, 0), size - 1);
                bytes.putInt(picture[py * size + px]);
            }
        }
        bytes.flip();
        final int previous = GLSMTextures.getBoundTextureForServerState();
        try {
            if (texture == 0) create();
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
            GLSMTextures.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, x, y, outer, outer, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, bytes);
        } finally {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previous);
        }
    }

    private static void create() {
        texture = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
    }
}
