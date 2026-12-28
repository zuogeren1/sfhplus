package me.zuogeren.slimefunhelperplus.module.packetlimiter;

import me.matl114.managers.config.ConfigEnum;

/** 实时速率 HUD 小面板在屏幕上的对齐角落。 */
public enum HudAnchor implements ConfigEnum {
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT;

    @Override
    public String getConfigEnumType() {
        return "sfhplus-packet-limiter-hud-anchor";
    }
}
