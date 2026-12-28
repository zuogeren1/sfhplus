package me.zuogeren.slimefunhelperplus.mixin;

import io.netty.channel.Channel;
import me.zuogeren.slimefunhelperplus.module.packetlimiter.ConnectionChannelAccess;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 读取 {@link Connection#channel} 字段，供限流引擎在连接所属 Netty EventLoop 上定时排空队列。 */
@Mixin(Connection.class)
public interface ConnectionChannelAccessor extends ConnectionChannelAccess {
    @Override
    @Accessor("channel")
    Channel sfhplus$getChannel();
}
