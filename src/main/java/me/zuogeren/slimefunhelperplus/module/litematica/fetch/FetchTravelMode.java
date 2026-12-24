package me.zuogeren.slimefunhelperplus.module.litematica.fetch;

import me.matl114.managers.config.ConfigEnum;

/** 自动收集前往白名单箱子取货与扫描未记录容器时的移动方式。 */
public enum FetchTravelMode implements ConfigEnum {
    BARITONE,
    TELEPORT_THEN_BARITONE;

    @Override
    public String getConfigEnumType() {
        return "sfhplus_litematica_fetch_travel_mode";
    }
}
