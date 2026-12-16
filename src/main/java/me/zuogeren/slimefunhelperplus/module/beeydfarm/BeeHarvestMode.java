package me.zuogeren.slimefunhelperplus.module.beeydfarm;

import me.matl114.managers.config.ConfigEnum;

/** 自动蜂场的采集产物模式。 */
public enum BeeHarvestMode implements ConfigEnum {
    HONEYCOMB,
    HONEY_BOTTLE;

    @Override
    public String getConfigEnumType() {
        return "sfhplus_bee_harvest_mode";
    }
}
