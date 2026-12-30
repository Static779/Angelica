package jss.notfine.render;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import jss.notfine.core.Settings;
import jss.notfine.gui.options.named.OverlayCorner;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.event.RenderLivingEvent;

/**
 * Extras page handlers that need no mixin: the FPS counter and hiding player name tags.
 */
public class ExtrasOverlayHandler {

    private static final int MARGIN = 2;
    private static final int COLOR = 0xFFFFFF;

    private String lastDebug;
    private String fpsText = "";

    /** Forge fires this before any name tag work for a living entity, sneaking players included. */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public void onRenderNameTag(RenderLivingEvent.Specials.Pre event) {
        if (event.entity instanceof EntityPlayer && !Settings.RENDER_PLAYER_NAME_TAGS.isEnabled()) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public void onRenderOverlay(RenderGameOverlayEvent.Post event) {
        if (event.type != RenderGameOverlayEvent.ElementType.ALL) {
            return;
        }
        final OverlayCorner corner = (OverlayCorner) Settings.OVERLAY_FPS_CORNER.option.getStore();
        if (corner == OverlayCorner.OFF) {
            return;
        }
        final Minecraft mc = Minecraft.getMinecraft();
        if (mc.gameSettings.showDebugInfo || mc.gameSettings.hideGUI) {
            return;
        }

        final String text = fpsText(mc.debug);
        if (text.isEmpty()) {
            return;
        }
        final FontRenderer font = mc.fontRenderer;
        final int width = event.resolution.getScaledWidth();
        final int height = event.resolution.getScaledHeight();
        final boolean right = corner == OverlayCorner.TOP_RIGHT || corner == OverlayCorner.BOTTOM_RIGHT;
        final boolean bottom = corner == OverlayCorner.BOTTOM_LEFT || corner == OverlayCorner.BOTTOM_RIGHT;
        final int x = right ? width - MARGIN - font.getStringWidth(text) : MARGIN;
        final int y = bottom ? height - MARGIN - font.FONT_HEIGHT : MARGIN;
        font.drawStringWithShadow(text, x, y, COLOR);
    }

    /** mc.debug reads "N fps, M chunk updates"; it is rebuilt once a second, so only reparse when it changes. */
    private String fpsText(String debug) {
        if (debug == null) {
            return "";
        }
        if (debug != lastDebug) {
            lastDebug = debug;
            final int space = debug.indexOf(' ');
            fpsText = space > 0 ? debug.substring(0, space) + " fps" : "";
        }
        return fpsText;
    }
}
