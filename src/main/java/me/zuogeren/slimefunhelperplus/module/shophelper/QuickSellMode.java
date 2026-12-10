package me.zuogeren.slimefunhelperplus.module.shophelper;

import me.matl114.managers.config.ConfigEnum;

/** 快捷出售热键触发时的目标选取模式。 */
public enum QuickSellMode implements ConfigEnum {
    CUSTOM_LIST,
    HAND_MATCHING,
    MAIN_HAND;

    @Override
    public String getConfigEnumType() {
        return "sfhplus_quick_sell_mode";
    }
}
