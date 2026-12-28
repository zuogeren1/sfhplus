package me.zuogeren.slimefunhelperplus.module.packetlimiter;

import me.matl114.managers.config.ConfigEnum;

/** 实时速率 HUD 小面板的显示时机。 */
public enum HudDisplayMode implements ConfigEnum {
    OFF,
    ALWAYS,
    ACTIVE_ONLY;

    @Override
    public String getConfigEnumType() {
        return "sfhplus-packet-limiter-hud-mode";
    }
}
