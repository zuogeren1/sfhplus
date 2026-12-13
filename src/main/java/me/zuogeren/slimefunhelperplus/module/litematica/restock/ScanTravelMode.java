package me.zuogeren.slimefunhelperplus.module.litematica.restock;

import me.matl114.managers.config.ConfigEnum;

/** 选区自动扫盒时的移动方式。 */
public enum ScanTravelMode implements ConfigEnum {
    BARITONE,
    TELEPORT_THEN_BARITONE;

    @Override
    public String getConfigEnumType() {
        return "sfhplus_scan_travel_mode";
    }
}
