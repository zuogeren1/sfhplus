package me.zuogeren.slimefunhelperplus.module.hotbar;

import me.matl114.managers.config.ConfigEnum;

/** 选中非第一栏物品时，将其换到手上的同步策略。 */
public enum HotbarSwitchMode implements ConfigEnum {
    ROW_SWAP,
    SINGLE_RESTORE,
    SINGLE_KEEP,
    ON_USE_CONFIRM;

    @Override
    public String getConfigEnumType() {
        return "sfhplus_hotbar_switch";
    }
}
