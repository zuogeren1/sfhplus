package me.zuogeren.slimefunhelperplus.module.hotbar;

import me.matl114.managers.config.ConfigEnum;

/** 扩展快捷栏的排版方式。 */
public enum HotbarLayoutMode implements ConfigEnum {
    VERTICAL,
    HORIZONTAL;

    @Override
    public String getConfigEnumType() {
        return "sfhplus_hotbar_layout";
    }
}
