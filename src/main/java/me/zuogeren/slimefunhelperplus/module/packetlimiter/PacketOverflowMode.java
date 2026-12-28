package me.zuogeren.slimefunhelperplus.module.packetlimiter;

import me.matl114.managers.config.ConfigEnum;

/** 超出速率上限时的数据包处理策略。 */
public enum PacketOverflowMode implements ConfigEnum {
    /** 普通包排队平滑放出，保活/聊天等非顺序依赖包优先插队（照常计入总配额）。 */
    QUEUE_PRIORITY,
    /** 所有数据包严格按原始顺序排队平滑放出，不插队。 */
    QUEUE_STRICT,
    /** 达到上限后直接丢弃多出的普通包（无排队延迟，保活包优先保留）。 */
    DROP;

    @Override
    public String getConfigEnumType() {
        return "sfhplus-packet-limiter-overflow";
    }
}
