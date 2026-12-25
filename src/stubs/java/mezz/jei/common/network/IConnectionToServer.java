package mezz.jei.common.network;

import mezz.jei.common.network.packets.PlayToServerPacket;

/**
 * JEI 编译期空桩（仅用于 {@code compileStubs}，不会打进插件 jar）。
 */
public interface IConnectionToServer {
    boolean isJeiOnServer();

    <T extends PlayToServerPacket<T>> void sendPacketToServer(T packet);
}
