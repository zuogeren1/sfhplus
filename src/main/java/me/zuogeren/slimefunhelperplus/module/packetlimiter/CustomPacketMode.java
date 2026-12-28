package me.zuogeren.slimefunhelperplus.module.packetlimiter;

import me.matl114.managers.config.ConfigEnum;

/** 自定义优先/豁免包名列表命中时的生效方式。 */
public enum CustomPacketMode implements ConfigEnum {
    /** 优先插队发出，但仍计入 1 秒总配额（防止总包数超标被踢）。 */
    PRIORITY_COUNTED,
    /** 直接豁免：不进入队列且不计入速率配额。 */
    BYPASS_UNCOUNTED;

    @Override
    public String getConfigEnumType() {
        return "sfhplus-packet-limiter-custom-mode";
    }
}
