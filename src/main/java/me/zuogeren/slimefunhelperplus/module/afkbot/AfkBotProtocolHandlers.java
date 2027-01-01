package me.zuogeren.slimefunhelperplus.module.afkbot;

import com.mojang.authlib.GameProfile;
//#if MC >= 260400
//$$ import javax.crypto.spec.IvParameterSpec;
//#else
import java.math.BigInteger;
import java.security.PublicKey;
import javax.crypto.Cipher;
//#endif
import javax.crypto.SecretKey;
import me.matl114.utils.Debug;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientRegistryLayer;
import net.minecraft.client.multiplayer.KnownPacksManager;
import net.minecraft.client.multiplayer.RegistryDataCollector;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.common.ClientboundClearDialogPacket;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPopPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ClientboundServerLinksPacket;
import net.minecraft.network.protocol.common.ClientboundShowDialogPacket;
import net.minecraft.network.protocol.common.ClientboundStoreCookiePacket;
import net.minecraft.network.protocol.common.ClientboundTransferPacket;
import net.minecraft.network.protocol.common.ClientboundUpdateTagsPacket;
import net.minecraft.network.protocol.common.ServerboundClientInformationPacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.configuration.ClientConfigurationPacketListener;
import net.minecraft.network.protocol.configuration.ClientboundCodeOfConductPacket;
import net.minecraft.network.protocol.configuration.ClientboundFinishConfigurationPacket;
import net.minecraft.network.protocol.configuration.ClientboundRegistryDataPacket;
import net.minecraft.network.protocol.configuration.ClientboundResetChatPacket;
import net.minecraft.network.protocol.configuration.ClientboundSelectKnownPacks;
import net.minecraft.network.protocol.configuration.ClientboundUpdateEnabledFeaturesPacket;
import net.minecraft.network.protocol.configuration.ConfigurationProtocols;
import net.minecraft.network.protocol.configuration.ServerboundAcceptCodeOfConductPacket;
import net.minecraft.network.protocol.configuration.ServerboundFinishConfigurationPacket;
import net.minecraft.network.protocol.configuration.ServerboundSelectKnownPacks;
import net.minecraft.network.protocol.cookie.ClientboundCookieRequestPacket;
import net.minecraft.network.protocol.cookie.ServerboundCookieResponsePacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.login.ClientLoginPacketListener;
import net.minecraft.network.protocol.login.ClientboundCustomQueryPacket;
//#if MC >= 260400
//$$ import net.minecraft.SharedConstants;
//$$ import net.minecraft.network.protocol.Packet;
//$$ import net.minecraft.network.protocol.login.ClientboundApplyOptionsPacket;
//$$ import net.minecraft.network.protocol.login.ClientboundKeyPacket;
//$$ import net.minecraft.network.protocol.login.ClientboundSetupCompressionPacket;
//$$ import net.minecraft.network.protocol.login.ConnectionOptionsPacket;
//$$ import net.minecraft.network.protocol.login.ServerLoginPacketListener;
//$$ import net.minecraft.network.protocol.login.ServerboundOptionsAppliedPacket;
//$$ import net.minecraft.util.crypto.CryptException;
//$$ import net.minecraft.util.crypto.PublicPeerInfo;
//$$ import net.minecraft.util.crypto.SessionKeyExchange;
//$$ import net.minecraft.util.crypto.SessionKeys;
//$$ import net.minecraft.util.crypto.StreamCryptoUtils;
//$$ import org.jetbrains.annotations.Nullable;
//#else
import net.minecraft.network.protocol.login.ClientboundHelloPacket;
import net.minecraft.network.protocol.login.ClientboundLoginCompressionPacket;
import net.minecraft.util.Crypt;
//#endif
import net.minecraft.network.protocol.login.ClientboundLoginDisconnectPacket;
import net.minecraft.network.protocol.login.ClientboundLoginFinishedPacket;
import net.minecraft.network.protocol.login.ServerboundCustomQueryAnswerPacket;
import net.minecraft.network.protocol.login.ServerboundKeyPacket;
import net.minecraft.network.protocol.login.ServerboundLoginAcknowledgedPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.packs.resources.CloseableResourceManager;

/**
 * 挂机小号 LOGIN 与 CONFIG 阶段的包监听器，与 {@link AfkBotSession} 的生命周期状态通过代次回调协同。
 */
final class AfkBotProtocolHandlers {
    private AfkBotProtocolHandlers() {}

    static final class LoginListener implements ClientLoginPacketListener, AfkBotConnections.BotPacketListener {
        private final AfkBotSession session;
        private final int gen;
        private final Connection conn;
        private final AfkBotIasHelper.BotCredentials credentials;

        LoginListener(
                AfkBotSession session,
                int gen,
                Connection conn,
                AfkBotIasHelper.BotCredentials credentials) {
            this.session = session;
            this.gen = gen;
            this.conn = conn;
            this.credentials = credentials;
        }

        //#if MC >= 260400
        //$$ private @Nullable SessionKeys pendingSessionKeys;
        //$$ private StreamCryptoUtils.@Nullable IVPair pendingIvSeeds;
        //$$ private int pendingCompressionThreshold;
        //$$
        //$$ @Override
        //$$ public void handleKey(ClientboundKeyPacket packet) {
        //$$     try {
        //$$         int protocolVersion = SharedConstants.getCurrentVersion().protocolVersion();
        //$$         SessionKeyExchange exchange = SessionKeyExchange.createClientSide(
        //$$                 credentials.name(), protocolVersion, packet.salt(), packet.shouldAuthenticate());
        //$$         PublicPeerInfo serverInfo = new PublicPeerInfo(packet.serverKey(), packet.serverId());
        //$$         SessionKeys sessionKeys = exchange.createSessionKeys(serverInfo);
        //$$         byte[] signature = sessionKeys.computeIntegrityDigest();
        //$$         this.pendingIvSeeds = new StreamCryptoUtils.IVGenerator(signature).generatePair();
        //$$         if (packet.shouldAuthenticate()) {
        //$$             if (!credentials.online() || credentials.accessToken().isEmpty()) {
        //$$                 throw new IllegalStateException("该服务器为正版验证服，请切换到 IAS 正版账号");
        //$$             }
        //$$             String authDigest = sessionKeys.computeKeysAuthenticationDigest();
        //$$             Thread authThread = new Thread(
        //$$                     () -> {
        //$$                         try {
        //$$                             Minecraft.getInstance()
        //$$                                     .services()
        //$$                                     .sessionService()
        //$$                                     .joinServer(
        //$$                                             credentials.uuid(),
        //$$                                             credentials.accessToken(),
        //$$                                             authDigest);
        //$$                             if (!session.isCurrentGen(gen)) {
        //$$                                 return;
        //$$                             }
        //$$                             sendKeys(sessionKeys, signature);
        //$$                         } catch (Throwable t) {
        //$$                             String err = "正版会话校验失败: " + t.getMessage();
        //$$                             session.failConnect(gen, conn, err);
        //$$                         }
        //$$                     },
        //$$                     "SFH+-AfkBot-Auth-" + session.botId());
        //$$             authThread.setDaemon(true);
        //$$             authThread.start();
        //$$         } else {
        //$$             sendKeys(sessionKeys, signature);
        //$$         }
        //$$     } catch (Throwable t) {
        //$$         String err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        //$$         session.failConnect(gen, conn, err);
        //$$     }
        //$$ }
        //$$
        //$$ private void sendKeys(SessionKeys sessionKeys, byte[] signature) {
        //$$     this.pendingSessionKeys = sessionKeys;
        //$$     PublicPeerInfo clientPeerInfo = sessionKeys.peerInfo(SessionKeyExchange.DEFAULT_CLIENT_SIDE);
        //$$     conn.send(new ServerboundKeyPacket(clientPeerInfo.publicKey(), signature));
        //$$ }
        //$$
        //$$ @Override
        //$$ public void handleLoginFinished(ClientboundLoginFinishedPacket packet) {
        //$$     if (!session.enterConfiguringState(gen)) {
        //$$         return;
        //$$     }
        //$$     GameProfile profile = packet.gameProfile();
        //$$     ConfigListener configListener = new ConfigListener(session, gen, conn, profile);
        //$$     conn.setupInboundProtocol(ConfigurationProtocols.CLIENTBOUND, configListener);
        //$$     applyConnectionOptions(packet.options(), ServerboundLoginAcknowledgedPacket.INSTANCE);
        //$$     conn.setupOutboundProtocol(ConfigurationProtocols.SERVERBOUND);
        //$$     conn.send(new ServerboundClientInformationPacket(ClientInformation.createDefault()));
        //$$ }
        //$$
        //$$ @Override
        //$$ public void handleDisconnect(ClientboundLoginDisconnectPacket packet) {
        //$$     session.onRemoteDisconnect(gen, packet.reason());
        //$$ }
        //$$
        //$$ @Override
        //$$ public void handleCompression(ClientboundSetupCompressionPacket packet) {
        //$$     this.pendingCompressionThreshold = packet.compressionThreshold();
        //$$ }
        //$$
        //$$ @Override
        //$$ public void handleEnableOptions(ClientboundApplyOptionsPacket packet) {
        //$$     applyConnectionOptions(packet.options(), ServerboundOptionsAppliedPacket.INSTANCE);
        //$$ }
        //$$
        //$$ private void applyConnectionOptions(
        //$$         @ConnectionOptionsPacket.Flags byte options,
        //$$         Packet<? extends ServerLoginPacketListener> response) {
        //$$     if (ConnectionOptionsPacket.isEncryption(options)) {
        //$$         SessionKeys sessionKeys = this.pendingSessionKeys;
        //$$         StreamCryptoUtils.IVPair ivs = this.pendingIvSeeds;
        //$$         if (sessionKeys == null || ivs == null) {
        //$$             throw new IllegalStateException("Key not initialized");
        //$$         }
        //$$         SecretKey inKey = sessionKeys.inboundStreamKey(SessionKeyExchange.DEFAULT_CLIENT_SIDE);
        //$$         IvParameterSpec inIv = ivs.serverToClient();
        //$$         try {
        //$$             conn.setInboundEncryptionKey(StreamCryptoUtils.getCipher(2, inKey, inIv));
        //$$         } catch (CryptException e) {
        //$$             throw new IllegalStateException("Failed to setup inbound key", e);
        //$$         }
        //$$     }
        //$$     if (ConnectionOptionsPacket.isCompression(options) && !conn.isMemoryConnection()) {
        //$$         conn.setupInboundCompression(this.pendingCompressionThreshold, false);
        //$$     }
        //$$     conn.send(response);
        //$$     if (ConnectionOptionsPacket.isEncryption(options)) {
        //$$         SessionKeys sessionKeys = this.pendingSessionKeys;
        //$$         StreamCryptoUtils.IVPair ivs = this.pendingIvSeeds;
        //$$         SecretKey outKey = sessionKeys.outboundStreamKey(SessionKeyExchange.DEFAULT_CLIENT_SIDE);
        //$$         IvParameterSpec outIv = ivs.clientToServer();
        //$$         try {
        //$$             conn.setOutboundEncryptionKey(StreamCryptoUtils.getCipher(1, outKey, outIv));
        //$$         } catch (CryptException e) {
        //$$             throw new IllegalStateException("Failed to setup outbound key", e);
        //$$         }
        //$$         this.pendingSessionKeys = null;
        //$$     }
        //$$     if (ConnectionOptionsPacket.isCompression(options) && !conn.isMemoryConnection()) {
        //$$         conn.setupOutboundCompression(this.pendingCompressionThreshold);
        //$$     }
        //$$ }
        //#else
        @Override
        public void handleHello(ClientboundHelloPacket packet) {
            try {
                SecretKey secretKey = Crypt.generateSecretKey();
                PublicKey publicKey = packet.getPublicKey();
                String serverHash = new BigInteger(
                                Crypt.digestData(packet.getServerId(), publicKey, secretKey))
                        .toString(16);
                Cipher decryptCipher = Crypt.getCipher(Cipher.DECRYPT_MODE, secretKey);
                Cipher encryptCipher = Crypt.getCipher(Cipher.ENCRYPT_MODE, secretKey);
                ServerboundKeyPacket keyPacket =
                        new ServerboundKeyPacket(secretKey, publicKey, packet.getChallenge());

                if (packet.shouldAuthenticate()) {
                    if (!credentials.online() || credentials.accessToken().isEmpty()) {
                        throw new IllegalStateException("该服务器为正版验证服，请切换到 IAS 正版账号");
                    }
                    Thread authThread = new Thread(
                            () -> {
                                try {
                                    Minecraft.getInstance()
                                            .services()
                                            .sessionService()
                                            .joinServer(
                                                    credentials.uuid(),
                                                    credentials.accessToken(),
                                                    serverHash);
                                    if (!session.isCurrentGen(gen)) {
                                        return;
                                    }
                                    conn.send(
                                            keyPacket,
                                            f -> conn.setEncryptionKey(decryptCipher, encryptCipher));
                                } catch (Throwable t) {
                                    String err = "正版会话校验失败: " + t.getMessage();
                                    session.failConnect(gen, conn, err);
                                }
                            },
                            "SFH+-AfkBot-Auth-" + session.botId());
                    authThread.setDaemon(true);
                    authThread.start();
                } else {
                    conn.send(keyPacket, f -> conn.setEncryptionKey(decryptCipher, encryptCipher));
                }
            } catch (Throwable t) {
                String err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                session.failConnect(gen, conn, err);
            }
        }

        @Override
        public void handleLoginFinished(ClientboundLoginFinishedPacket packet) {
            if (!session.enterConfiguringState(gen)) {
                return;
            }
            GameProfile profile = packet.gameProfile();
            ConfigListener configListener = new ConfigListener(session, gen, conn, profile);
            conn.send(ServerboundLoginAcknowledgedPacket.INSTANCE);
            conn.setupOutboundProtocol(ConfigurationProtocols.SERVERBOUND);
            conn.setupInboundProtocol(ConfigurationProtocols.CLIENTBOUND, configListener);
            conn.send(new ServerboundClientInformationPacket(ClientInformation.createDefault()));
        }

        @Override
        public void handleDisconnect(ClientboundLoginDisconnectPacket packet) {
            session.onRemoteDisconnect(gen, packet.reason());
        }

        @Override
        public void handleCompression(ClientboundLoginCompressionPacket packet) {
            if (!conn.isMemoryConnection()) {
                conn.setupCompression(packet.getCompressionThreshold(), false);
            }
        }
        //#endif

        @Override
        public void handleCustomQuery(ClientboundCustomQueryPacket packet) {
            conn.send(new ServerboundCustomQueryAnswerPacket(packet.transactionId(), null));
        }

        @Override
        public void handleRequestCookie(ClientboundCookieRequestPacket packet) {
            conn.send(new ServerboundCookieResponsePacket(packet.key(), null));
        }

        @Override
        public void onDisconnect(DisconnectionDetails details) {
            AfkBotConnections.unregister(conn);
            session.onConnectionClosed(gen, details);
        }

        @Override
        public boolean isAcceptingMessages() {
            return conn.isConnected();
        }
    }

    static final class ConfigListener implements ClientConfigurationPacketListener, AfkBotConnections.BotPacketListener {
        private final AfkBotSession session;
        private final int gen;
        private final Connection conn;
        private final GameProfile profile;
        private final RegistryDataCollector registryDataCollector = new RegistryDataCollector();
        private final RegistryAccess.Frozen initialRegistries =
                ClientRegistryLayer.createRegistryAccess().compositeAccess();
        private KnownPacksManager knownPacks;

        ConfigListener(AfkBotSession session, int gen, Connection conn, GameProfile profile) {
            this.session = session;
            this.gen = gen;
            this.conn = conn;
            this.profile = profile;
        }

        @Override
        public void handleCodeOfConduct(ClientboundCodeOfConductPacket packet) {
            conn.send(ServerboundAcceptCodeOfConductPacket.INSTANCE);
        }

        @Override
        public void handleRegistryData(ClientboundRegistryDataPacket packet) {
            registryDataCollector.appendContents(packet.registry(), packet.entries());
        }

        @Override
        public void handleUpdateTags(ClientboundUpdateTagsPacket packet) {
            //#if MC >= 260300
            //$$ registryDataCollector.appendTags(packet.tags());
            //#else
            registryDataCollector.appendTags(packet.getTags());
            //#endif
        }

        @Override
        public void handleEnabledFeatures(ClientboundUpdateEnabledFeaturesPacket packet) {}

        @Override
        public void handleSelectKnownPacks(ClientboundSelectKnownPacks packet) {
            if (knownPacks == null) {
                knownPacks = new KnownPacksManager();
            }
            conn.send(new ServerboundSelectKnownPacks(knownPacks.trySelectingPacks(packet.knownPacks())));
        }

        @Override
        public void handleResetChat(ClientboundResetChatPacket packet) {}

        @Override
        public void handleConfigurationFinished(ClientboundFinishConfigurationPacket packet) {
            if (!session.isCurrentGen(gen)) {
                return;
            }
            try {
                if (knownPacks == null) {
                    knownPacks = new KnownPacksManager();
                }
                RegistryAccess.Frozen frozen;
                try (CloseableResourceManager rm = knownPacks.createResourceManager()) {
                    frozen = registryDataCollector.collectGameRegistries(rm, initialRegistries, false);
                }
                AfkBotGameListener gameListener = new AfkBotGameListener(session, gen);
                GameProtocols.Context gameContext = new GameProtocols.Context() {
                    @Override
                    public boolean hasInfiniteMaterials() {
                        return false;
                    }

                    //#if MC >= 260300
                    //$$ @Override
                    //$$ public boolean canUseCommandBlocks() {
                    //$$     return false;
                    //$$ }
                    //#endif
                };
                conn.setupInboundProtocol(
                        GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(frozen)),
                        gameListener);
                conn.send(ServerboundFinishConfigurationPacket.INSTANCE);
                conn.setupOutboundProtocol(
                        GameProtocols.SERVERBOUND_TEMPLATE.bind(
                                RegistryFriendlyByteBuf.decorator(frozen), gameContext));
                Debug.info("[SFH+]" + session.prefix() + " 配置同步完成，进入 PLAY（profile=" + profile.name() + "）");
            } catch (Throwable t) {
                String err = "配置阶段切换失败: " + t.getMessage();
                session.failConnect(gen, conn, err);
            }
        }

        @Override
        public void handleKeepAlive(ClientboundKeepAlivePacket packet) {
            conn.send(new ServerboundKeepAlivePacket(packet.getId()));
        }

        @Override
        public void handlePing(ClientboundPingPacket packet) {
            conn.send(new ServerboundPongPacket(packet.getId()));
        }

        @Override
        public void handleCustomPayload(ClientboundCustomPayloadPacket packet) {}

        @Override
        public void handleDisconnect(ClientboundDisconnectPacket packet) {
            session.onRemoteDisconnect(gen, packet.reason());
        }

        @Override
        public void handleResourcePackPush(ClientboundResourcePackPushPacket packet) {
            session.onResourcePackPush(packet.id());
        }

        @Override
        public void handleResourcePackPop(ClientboundResourcePackPopPacket packet) {}

        @Override
        public void handleStoreCookie(ClientboundStoreCookiePacket packet) {}

        @Override
        public void handleTransfer(ClientboundTransferPacket packet) {}

        @Override
        public void handleCustomReportDetails(
                net.minecraft.network.protocol.common.ClientboundCustomReportDetailsPacket packet) {}

        @Override
        public void handleServerLinks(ClientboundServerLinksPacket packet) {}

        @Override
        public void handleShowDialog(ClientboundShowDialogPacket packet) {
            session.onShowDialog(packet.dialog());
        }

        @Override
        public void handleClearDialog(ClientboundClearDialogPacket packet) {
            session.onClearDialog();
        }

        //#if MC >= 260300
        //$$ @Override
        //$$ public void handlePostEffects(net.minecraft.network.protocol.common.ClientboundPostEffectsPacket packet) {}
        //#endif
        //#if MC >= 260400
        //$$ @Override
        //$$ public void handleCommands(net.minecraft.network.protocol.game.ClientboundCommandsPacket packet) {}
        //$$ @Override
        //$$ public void onPacketError(Packet<?> packet, Exception exception) {
        //$$     Debug.info("[SFH+]" + session.prefix() + " 配置阶段包处理异常("
        //$$             + (packet == null ? "null" : packet.getClass().getSimpleName()) + "): "
        //$$             + (exception == null ? "null" : exception.getMessage()));
        //$$ }
        //#endif

        @Override
        public void handleRequestCookie(ClientboundCookieRequestPacket packet) {
            conn.send(new ServerboundCookieResponsePacket(packet.key(), null));
        }

        @Override
        public void onDisconnect(DisconnectionDetails details) {
            AfkBotConnections.unregister(conn);
            session.onConnectionClosed(gen, details);
        }

        @Override
        public boolean isAcceptingMessages() {
            return conn.isConnected();
        }
    }
}
