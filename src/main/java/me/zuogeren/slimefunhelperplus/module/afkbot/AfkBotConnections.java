package me.zuogeren.slimefunhelperplus.module.afkbot;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import org.jetbrains.annotations.Nullable;

/**
 * 登记挂机小号自建的 {@link Connection} 与监听器，供插件 Mixin 将其隔离在宿主单连接包总线之外。
 */
public final class AfkBotConnections {
    /** 标记挂机小号登录/配置/PLAY 阶段的包监听器，避免依赖运行期集合状态。 */
    public interface BotPacketListener {}

    private static final Set<Connection> CONNECTIONS = ConcurrentHashMap.newKeySet();

    private AfkBotConnections() {}

    public static void register(@Nullable Connection conn) {
        if (conn != null) {
            CONNECTIONS.add(conn);
        }
    }

    public static void unregister(@Nullable Connection conn) {
        if (conn != null) {
            CONNECTIONS.remove(conn);
        }
    }

    public static boolean isBotConnection(@Nullable Connection conn) {
        if (conn == null) {
            return false;
        }
        return CONNECTIONS.contains(conn) || isBotListener(conn.getPacketListener());
    }

    public static boolean isBotListener(@Nullable PacketListener listener) {
        return listener instanceof BotPacketListener;
    }
}
