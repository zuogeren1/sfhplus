package me.zuogeren.slimefunhelperplus.module.hotbar;

import me.matl114.managers.config.ConfigEnum;

/** 纵向堆叠模式下，滚轮与切栏键跨越各快捷栏的顺序方向。 */
public enum HotbarVerticalDirection implements ConfigEnum {
    TOP_TO_BOTTOM,
    BOTTOM_TO_TOP;

    @Override
    public String getConfigEnumType() {
        return "sfhplus_hotbar_vertical_direction";
    }
}
