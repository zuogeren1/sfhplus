package me.zuogeren.slimefunhelperplus.module.packetlimiter;

import io.netty.channel.Channel;
import org.jetbrains.annotations.Nullable;

/** 位于业务包内的连接通道读取接口，由 {@code ConnectionChannelAccessor} 混入 {@code Connection} 实现。 */
public interface ConnectionChannelAccess {
    @Nullable
    Channel sfhplus$getChannel();
}
