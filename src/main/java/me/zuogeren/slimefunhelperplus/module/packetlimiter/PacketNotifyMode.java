package me.zuogeren.slimefunhelperplus.module.packetlimiter;

import me.matl114.managers.config.ConfigEnum;

/** 触发限流或满队丢包时的提示输出方式。 */
public enum PacketNotifyMode implements ConfigEnum {
    OFF,
    ACTION_BAR,
    CHAT;

    @Override
    public String getConfigEnumType() {
        return "sfhplus-packet-limiter-notify";
    }
}
