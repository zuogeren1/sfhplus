package me.zuogeren.slimefunhelperplus.module.beeydfarm;

import me.matl114.managers.config.ConfigEnum;

/** 自动蜂场的工作区域来源模式。 */
public enum BeeAreaMode implements ConfigEnum {
    ENCLOSED_ROOM,
    LITEMATICA_SELECTION;

    @Override
    public String getConfigEnumType() {
        return "sfhplus_bee_area_mode";
    }
}
