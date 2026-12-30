package jss.notfine.gui.options.named;

import me.jellysquid.mods.sodium.client.gui.options.named.NamedState;

public enum OverlayCorner implements NamedState {
    OFF("options.off"),
    TOP_LEFT("options.overlay_corner.top_left"),
    TOP_RIGHT("options.overlay_corner.top_right"),
    BOTTOM_LEFT("options.overlay_corner.bottom_left"),
    BOTTOM_RIGHT("options.overlay_corner.bottom_right");

    private final String name;

    OverlayCorner(String name) {
        this.name = name;
    }

    @Override
    public String getKey() {
        return this.name;
    }

}
