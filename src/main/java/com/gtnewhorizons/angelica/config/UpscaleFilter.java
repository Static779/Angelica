package com.gtnewhorizons.angelica.config;

import me.jellysquid.mods.sodium.client.gui.options.named.NamedState;

/** Built-in filters for upscaling the world when the render scale is below 100%. */
public enum UpscaleFilter implements NamedState {
    LINEAR("options.angelica.upscaleFilter.linear"),
    FSR1  ("options.angelica.upscaleFilter.fsr1");

    private final String key;

    UpscaleFilter(String key) {
        this.key = key;
    }

    @Override
    public String getKey() {
        return key;
    }
}
