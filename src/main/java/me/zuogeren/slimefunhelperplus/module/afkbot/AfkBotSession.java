package me.zuogeren.slimefunhelperplus.module.afkbot;

import com.mojang.authlib.GameProfile;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
//#if MC >= 260400
//$$ import javax.crypto.spec.IvParameterSpec;
//#else
import java.math.BigInteger;
import java.security.PublicKey;
import javax.crypto.Cipher;
//#endif
import java.time.Instant;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.SecretKey;
import me.matl114.utils.Debug;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ClientRegistryLayer;
import net.minecraft.client.multiplayer.KnownPacksManager;
import net.minecraft.client.multiplayer.RegistryDataCollector;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ResolvedServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerNameResolver;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.LastSeenMessages;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.network.protocol.Packet;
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
import net.minecraft.network.protocol.common.ClientboundClearDialogPacket;
import net.minecraft.network.protocol.common.ServerboundClientInformationPacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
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
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.login.ClientLoginPacketListener;
import net.minecraft.network.protocol.login.ClientboundCustomQueryPacket;
//#if MC >= 260400
//$$ import net.minecraft.SharedConstants;
//$$ import net.minecraft.network.QueryProperties;
//$$ import net.minecraft.network.ServerConnectionDetails;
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
//#else
import net.minecraft.network.protocol.login.ClientboundHelloPacket;
import net.minecraft.network.protocol.login.ClientboundLoginCompressionPacket;
import net.minecraft.util.Crypt;
//#endif
import net.minecraft.network.protocol.login.ClientboundLoginDisconnectPacket;
import net.minecraft.network.protocol.login.ClientboundLoginFinishedPacket;
import net.minecraft.network.protocol.login.ServerboundCustomQueryAnswerPacket;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.network.protocol.login.ServerboundKeyPacket;
import net.minecraft.network.protocol.login.ServerboundLoginAcknowledgedPacket;
import net.minecraft.server.dialog.Dialog;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.network.EventLoopGroupHolder;
import net.minecraft.server.packs.resources.CloseableResourceManager;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 独立于主客户端玩家/世界的无界面后台挂机连接：自行管理 Netty 通道、协议切换、保活、传送确认、聊天缓存与自动重连。
 */
public final class AfkBotSession {
    public enum State {
        IDLE("未启动"),
        QUEUED("排队连接中"),
        CONNECTING("连接中"),
        LOGIN("登录中"),
        CONFIGURING("配置同步中"),
        ONLINE("在线挂机中"),
        RECONNECTING("等待重连");

        private final String label;

        State(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record ChatLine(String time, Component component) {
        public String text() {
            return component != null ? component.getString() : "";
        }
    }

    private enum ChatKind {
        SYSTEM,
        PUBLIC_PLAYER,
        PRIVATE_MESSAGE
    }

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final AtomicInteger THREAD_SEQ = new AtomicInteger();
    private static final Pattern LEGACY_CODE_PATTERN = Pattern.compile("§.");
    private static final Pattern PRIVATE_TAG_PATTERN =
            Pattern.compile("\\[(?:私聊|密语|私信|msg|pm|whisper)\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern PRIVATE_ARROW_PATTERN = Pattern.compile(
            "\\[(?:我|你|me|you)\\s*(?:->|→|»)\\s*[^\\]\\r\\n]{1,40}\\]|\\[[^\\]\\r\\n]{1,40}\\s*(?:->|→|»)\\s*(?:我|你|me|you)\\]",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PLAYER_ANGLE_CHAT_PATTERN =
            Pattern.compile("^(?:\\[[^\\]\\r\\n]{1,16}\\]\\s*){0,4}<([A-Za-z0-9_]{2,16})>\\s+\\S");
    private static final Pattern PLAYER_COLON_CHAT_PATTERN =
            Pattern.compile("^(?:\\[[^\\]\\r\\n]{1,16}\\]\\s*){0,4}([A-Za-z0-9_]{3,16})\\s*(?:»|›|:|：)\\s*\\S");
    private static final Set<String> SYSTEM_SENDERS = Set.of(
            "server", "system", "info", "warn", "warning", "error", "tip", "tips", "notice", "hint",
            "help", "admin", "console", "broadcast", "announcement", "debug", "usage", "note", "alert",
            "status", "discord", "qq", "auth", "login", "register", "pvp", "npc", "bot", "http", "https",
            "mail", "shop", "afkbot");

    private final AfkBotModule module;
    private volatile AfkBotProfile profile;
    private final Object lock = new Object();
    private final Deque<ChatLine> chatLog = new ArrayDeque<>();
    private final Deque<String> pendingJoinCommands = new ArrayDeque<>();

    private volatile State state = State.IDLE;
    private volatile boolean wantRunning;
    private volatile int generation;
    private volatile @Nullable Connection connection;
    private volatile @Nullable String activeAddress;
    private volatile @Nullable AfkBotIasHelper.BotCredentials activeCredentials;
    private volatile @Nullable String lastError;
    private volatile long onlineSinceMillis;
    private final AtomicInteger joinCommandCooldownTicks = new AtomicInteger();
    private final AtomicInteger reconnectTicksLeft = new AtomicInteger();
    private final AtomicInteger queuedStartTicksLeft = new AtomicInteger();
    private volatile boolean positionInitialized;
    private volatile double posX;
    private volatile double posY;
    private volatile double posZ;
    private volatile float yRot;
    private volatile float xRot;
    private volatile float lastHealth = 20.0F;
    private volatile int entityId;

    AfkBotSession(AfkBotModule module, AfkBotProfile profile) {
        this.module = module;
        this.profile = profile.normalized();
    }

    public String botId() {
        return profile.id;
    }

    public AfkBotProfile profile() {
        return profile.copy();
    }

    public void updateProfile(AfkBotProfile updated) {
        if (updated != null) {
            this.profile = updated.normalized();
        }
    }

    public String prefix() {
        return "[AfkBot:" + botId() + "]";
    }

    public State state() {
        return state;
    }

    public boolean isWantRunning() {
        return wantRunning;
    }

    public boolean isActiveOrQueued() {
        return wantRunning || state != State.IDLE || connection != null;
    }

    int currentGeneration() {
        return generation;
    }

    public @Nullable String activeAddress() {
        return activeAddress;
    }

    public @Nullable String previewResolvedAddress(@Nullable String override) {
        return resolveServerAddress(override);
    }

    public @Nullable String activeUsername() {
        AfkBotIasHelper.BotCredentials creds = activeCredentials;
        return creds != null ? creds.name() : null;
    }

    public String accountSummary() {
        AfkBotIasHelper.BotCredentials creds = activeCredentials;
        if (creds != null) {
            return AfkBotIasHelper.safeSummary(creds);
        }
        return profile.accountDisplay();
    }

    public @Nullable String lastError() {
        return lastError;
    }

    public long onlineSeconds() {
        long start = onlineSinceMillis;
        return state == State.ONLINE && start > 0L ? Math.max(0L, (System.currentTimeMillis() - start) / 1000L) : 0L;
    }

    public int reconnectSecondsLeft() {
        return Math.max(0, (reconnectTicksLeft.get() + 19) / 20);
    }

    public int queuedSecondsLeft() {
        return Math.max(0, (queuedStartTicksLeft.get() + 19) / 20);
    }

    public String positionText() {
        if (!positionInitialized) {
            return "未知";
        }
        return String.format("%.1f, %.1f, %.1f", posX, posY, posZ);
    }

    public float lastHealth() {
        return lastHealth;
    }

    public int entityId() {
        return entityId;
    }

    public List<ChatLine> recentChat(int limit) {
        synchronized (lock) {
            int count = Math.min(Math.max(1, limit), chatLog.size());
            List<ChatLine> all = new ArrayList<>(chatLog);
            return all.subList(all.size() - count, all.size());
        }
    }

    public List<ChatLine> allChat() {
        synchronized (lock) {
            return new ArrayList<>(chatLog);
        }
    }

    public void clearChatLog() {
        synchronized (lock) {
            chatLog.clear();
        }
    }

    public @Nullable Connection connection() {
        return connection;
    }

    public void start(@Nullable String overrideAddress) {
        startDelayed(overrideAddress, 0);
    }

    public void startDelayed(@Nullable String overrideAddress, int delayTicks) {
        String address = resolveServerAddress(overrideAddress);
        if (address == null || address.isBlank()) {
            notifyMainChat("§c" + prefix() + " 未指定服务器地址，且当前未连接任何多人服务器。");
            lastError = "未指定服务器地址";
            return;
        }
        int clampedDelay = Math.max(0, delayTicks);
        int gen;
        synchronized (lock) {
            disconnectLocked(null);
            wantRunning = true;
            gen = ++generation;
            activeAddress = address.trim();
            lastError = null;
            reconnectTicksLeft.set(0);
            queuedStartTicksLeft.set(clampedDelay);
            pendingJoinCommands.clear();
            positionInitialized = false;
            state = clampedDelay > 0 ? State.QUEUED : State.CONNECTING;
        }
        if (clampedDelay > 0) {
            notifyMainChat("§b" + prefix() + " 已加入启动队列，" + queuedSecondsLeft() + " 秒后连接 §e" + address.trim());
        } else {
            connectAsync(gen, address.trim());
        }
    }

    public boolean stop(boolean silent) {
        boolean wasActive;
        synchronized (lock) {
            wasActive = wantRunning || state != State.IDLE || connection != null;
            wantRunning = false;
            generation++;
            reconnectTicksLeft.set(0);
            queuedStartTicksLeft.set(0);
            pendingJoinCommands.clear();
            disconnectLocked(Component.literal("AfkBot stopped"));
            state = State.IDLE;
            onlineSinceMillis = 0L;
        }
        if (wasActive && !silent) {
            notifyMainChat("§e" + prefix() + " 后台挂机小号已断开并停止。");
        }
        onClearDialog();
        return wasActive;
    }

    public boolean sendChat(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return false;
        }
        Connection conn = connection;
        if (state != State.ONLINE || conn == null || !conn.isConnected()) {
            return false;
        }
        String text = rawText.trim();
        if (text.startsWith("/")) {
            String cmd = text.substring(1).trim();
            if (cmd.isEmpty()) {
                return false;
            }
            conn.send(new ServerboundChatCommandPacket(cmd));
            return true;
        }
        long salt = ThreadLocalRandom.current().nextLong();
        LastSeenMessages.Update emptyUpdate = new LastSeenMessages.Update(0, new BitSet(20), (byte) 0);
        //#if MC >= 260300
        //$$ conn.send(new ServerboundChatPacket(text, Instant.now(), salt, Optional.empty(), emptyUpdate));
        //#else
        conn.send(new ServerboundChatPacket(text, Instant.now(), salt, null, emptyUpdate));
        //#endif
        return true;
    }

    public void tick() {
        Connection conn = connection;
        if (conn != null) {
            try {
                if (conn.isConnected()) {
                    conn.tick();
                } else {
                    conn.handleDisconnection();
                }
            } catch (Throwable t) {
                Debug.info("[SFH+]" + prefix() + " tick 异常: " + t.getMessage());
            }
        }
        if (state == State.ONLINE) {
            tickJoinCommands();
        } else if (state == State.QUEUED && wantRunning) {
            int left = queuedStartTicksLeft.decrementAndGet();
            if (left <= 0) {
                String addr = activeAddress;
                if (addr != null && !addr.isBlank()) {
                    int gen;
                    synchronized (lock) {
                        if (!wantRunning || state != State.QUEUED) {
                            return;
                        }
                        disconnectLocked(null);
                        gen = ++generation;
                        state = State.CONNECTING;
                    }
                    connectAsync(gen, addr);
                }
            }
        } else if (state == State.RECONNECTING && wantRunning) {
            int left = reconnectTicksLeft.decrementAndGet();
            if (left <= 0) {
                String addr = activeAddress;
                if (addr != null && !addr.isBlank()) {
                    int gen;
                    synchronized (lock) {
                        if (!wantRunning) {
                            return;
                        }
                        disconnectLocked(null);
                        gen = ++generation;
                        state = State.CONNECTING;
                    }
                    connectAsync(gen, addr);
                }
            }
        }
    }

    private void tickJoinCommands() {
        if (joinCommandCooldownTicks.get() > 0) {
            joinCommandCooldownTicks.decrementAndGet();
            return;
        }
        String next;
        synchronized (lock) {
            next = pendingJoinCommands.pollFirst();
        }
        if (next != null && !next.isBlank()) {
            sendChat(next);
            joinCommandCooldownTicks.set(15);
        }
    }

    private void connectAsync(int gen, String address) {
        Thread worker = new Thread(
                () -> doConnect(gen, address), "SFH+-AfkBot-" + botId() + "-" + THREAD_SEQ.incrementAndGet());
        worker.setDaemon(true);
        worker.start();
    }

    private void doConnect(int gen, String rawAddress) {
        try {
            AfkBotIasHelper.BotCredentials credentials = resolveCredentials();
            if (!isCurrentGen(gen)) {
                return;
            }
            activeCredentials = credentials;

            ServerAddress parsed = ServerAddress.parseString(rawAddress);
            Optional<ResolvedServerAddress> resolvedOpt = ServerNameResolver.DEFAULT.resolveAddress(parsed);
            if (resolvedOpt.isEmpty()) {
                throw new IllegalStateException("无法解析服务器地址: " + rawAddress);
            }
            InetSocketAddress socketAddr = resolvedOpt.get().asInetSocketAddress();
            if (!isCurrentGen(gen)) {
                return;
            }

            notifyMainChat("§b" + prefix() + " 正在以 §f" + credentials.name() + "§b 连接 §e" + rawAddress + "§b ...");
            Connection conn = Connection.connectToServer(socketAddr, EventLoopGroupHolder.remote(false), null);
            synchronized (lock) {
                if (!isCurrentGen(gen)) {
                    conn.disconnect(Component.literal("AfkBot cancelled"));
                    return;
                }
                connection = conn;
                state = State.LOGIN;
                AfkBotConnections.register(conn);
            }
            try {
                //#if MC >= 260400
                //$$ conn.initiateServerboundPlayConnection(
                //$$         ServerConnectionDetails.remoteConnection(
                //$$                 parsed.getHost(), parsed.getPort(), socketAddr, QueryProperties.EMPTY),
                //$$         new LoginListener(gen, conn, credentials));
                //#else
                conn.initiateServerboundPlayConnection(
                        parsed.getHost(), parsed.getPort(), new LoginListener(gen, conn, credentials));
                //#endif
                conn.send(new ServerboundHelloPacket(credentials.name(), credentials.uuid()));
            } catch (Throwable inner) {
                AfkBotConnections.unregister(conn);
                throw inner;
            }
        } catch (Throwable t) {
            if (isCurrentGen(gen)) {
                String msg = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                lastError = msg;
                notifyMainChat("§c" + prefix() + " 连接失败: " + msg);
                scheduleReconnectOrIdle(gen, msg);
            }
        }
    }

    private AfkBotIasHelper.BotCredentials resolveCredentials() throws Exception {
        AfkBotProfile snap = this.profile;
        if (snap.accountMode == AfkBotModule.AccountMode.IAS) {
            return AfkBotIasHelper.resolveIasAccount(snap.iasAccount, snap.iasPassword, 30_000L);
        }
        return AfkBotIasHelper.offline(snap.offlineUsername);
    }

    private @Nullable String resolveServerAddress(@Nullable String override) {
        if (override != null && !override.isBlank()) {
            return override.trim();
        }
        String botAddr = profile.serverAddress;
        if (botAddr != null && !botAddr.isBlank()) {
            return botAddr.trim();
        }
        String cfg = module.serverAddress.get();
        if (cfg != null && !cfg.isBlank()) {
            return cfg.trim();
        }
        Minecraft mc = Minecraft.getInstance();
        ServerData current = mc.getCurrentServer();
        if (current != null && current.ip != null && !current.ip.isBlank()) {
            return current.ip.trim();
        }
        // 直连或代理环境下 getCurrentServer() 可能为空，退回主连接的远端地址（排除单人 LocalAddress）
        ClientPacketListener connListener = mc.getConnection();
        if (connListener != null && connListener.getConnection() != null) {
            SocketAddress remote = connListener.getConnection().getRemoteAddress();
            if (remote instanceof InetSocketAddress inet) {
                String host = inet.getHostString();
                if (host != null && !host.isBlank()) {
                    return host + ":" + inet.getPort();
                }
            }
        }
        return null;
    }

    private boolean isCurrentGen(int gen) {
        return wantRunning && generation == gen;
    }

    private void disconnectLocked(@Nullable Component reason) {
        Connection conn = connection;
        connection = null;
        AfkBotConnections.unregister(conn);
        if (conn != null && conn.isConnected()) {
            try {
                conn.disconnect(reason != null ? reason : Component.literal("AfkBot disconnected"));
            } catch (Throwable ignored) {
                // 断开过程中的网络异常无需向上抛出
            }
        }
    }

    private void scheduleReconnectOrIdle(int gen, @Nullable String reason) {
        synchronized (lock) {
            if (generation != gen) {
                return;
            }
            Connection prev = connection;
            connection = null;
            AfkBotConnections.unregister(prev);
            onlineSinceMillis = 0L;
            pendingJoinCommands.clear();
            positionInitialized = false;
            if (wantRunning && module.autoReconnect.get()) {
                int delaySec = Math.max(3, module.reconnectDelaySeconds.get());
                reconnectTicksLeft.set(delaySec * 20);
                state = State.RECONNECTING;
                notifyMainChat("§e" + prefix() + " 已断开"
                        + (reason != null && !reason.isBlank() ? "（" + reason + "）" : "")
                        + "，" + delaySec + " 秒后自动重连");
            } else {
                wantRunning = false;
                state = State.IDLE;
                notifyMainChat("§e" + prefix() + " 已断开"
                        + (reason != null && !reason.isBlank() ? "（" + reason + "）" : ""));
            }
        }
        onClearDialog();
    }

    void send(Packet<?> packet) {
        Connection conn = connection;
        if (conn != null && conn.isConnected()) {
            conn.send(packet);
        }
    }

    void sendKeepAlive(long id) {
        send(new ServerboundKeepAlivePacket(id));
    }

    void sendPong(int id) {
        send(new ServerboundPongPacket(id));
    }

    void onResourcePackPush(UUID id) {
        send(new ServerboundResourcePackPacket(id, ServerboundResourcePackPacket.Action.DECLINED));
    }

    void onShowDialog(Holder<Dialog> dialogHolder) {
        AfkBotDialogRouter.showDialog(this, dialogHolder, null);
    }

    void onClearDialog() {
        AfkBotDialogRouter.clearForSession(this);
    }

    void onPlayLogin(int id) {
        entityId = id;
        onlineSinceMillis = System.currentTimeMillis();
        state = State.ONLINE;
        lastError = null;
        queueJoinCommands();
        notifyMainChat("§a" + prefix() + " 小号已上线并开始挂机（" + accountSummary() + "）");
    }

    private void queueJoinCommands() {
        String perBot = profile.joinCommands;
        String raw = (perBot != null && !perBot.isBlank()) ? perBot : module.joinCommands.get();
        synchronized (lock) {
            pendingJoinCommands.clear();
            if (raw != null && !raw.isBlank()) {
                for (String part : raw.split("[;\\r\\n]+")) {
                    String cmd = part.trim();
                    if (!cmd.isEmpty()) {
                        pendingJoinCommands.addLast(cmd);
                    }
                }
            }
        }
        joinCommandCooldownTicks.set(Math.max(0, module.joinCommandDelayTicks.get()));
    }

    void onPlayerPosition(ClientboundPlayerPositionPacket packet) {
        PositionMoveRotation current = positionInitialized
                ? new PositionMoveRotation(new Vec3(posX, posY, posZ), Vec3.ZERO, yRot, xRot)
                : new PositionMoveRotation(Vec3.ZERO, Vec3.ZERO, 0.0F, 0.0F);
        PositionMoveRotation next =
                PositionMoveRotation.calculateAbsolute(current, packet.change(), packet.relatives());
        double nx = Double.isFinite(next.position().x) ? next.position().x : 0.0D;
        double ny = Double.isFinite(next.position().y) ? next.position().y : 0.0D;
        double nz = Double.isFinite(next.position().z) ? next.position().z : 0.0D;
        float nyRot = Float.isFinite(next.yRot()) ? next.yRot() : 0.0F;
        float nxRot = Float.isFinite(next.xRot()) ? next.xRot() : 0.0F;
        posX = nx;
        posY = ny;
        posZ = nz;
        yRot = nyRot;
        xRot = nxRot;
        positionInitialized = true;

        //#if MC >= 260300
        //$$ // 26.3 起原版只在收到传送包时回 AcceptTeleportationPacket（服务端已内含位置确认），再补发 PosRot 会触发同 tick 双位置包被踢
        //$$ send(new ServerboundAcceptTeleportationPacket(packet.id(), nx, ny, nz, nyRot, nxRot));
        //#else
        send(new ServerboundAcceptTeleportationPacket(packet.id()));
        send(new ServerboundMovePlayerPacket.PosRot(nx, ny, nz, nyRot, nxRot, false, false));
        //#endif
    }

    void onChunkBatchFinished() {
        send(new ServerboundChunkBatchReceivedPacket(25.0F));
    }

    void onHealthUpdate(float health) {
        lastHealth = health;
        if (health <= 0.0F && module.autoRespawn.get()) {
            send(new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
        }
    }

    void onSystemChat(Component content, boolean overlay) {
        if (overlay || content == null) {
            return;
        }
        recordChat(content, classifyComponent(content, 0));
    }

    void onPlayerChat(ClientboundPlayerChatPacket packet) {
        if (packet == null) {
            return;
        }
        Component text = null;
        //#if MC >= 260300
        //$$ Optional<Component> unsigned = packet.unsignedContent();
        //$$ if (unsigned != null && unsigned.isPresent()) {
        //$$     text = unsigned.get();
        //$$ }
        //#else
        text = packet.unsignedContent();
        //#endif
        Component body = text != null ? text : Component.literal(packet.body().content());
        Component decorated = packet.chatType().decorate(body);
        recordChat(decorated, classifyChatType(packet.chatType(), decorated));
    }

    void onDisguisedChat(Component message, ChatType.Bound chatType) {
        if (message == null) {
            return;
        }
        Component decorated = chatType != null ? chatType.decorate(message) : message;
        recordChat(decorated, classifyChatType(chatType, decorated));
    }

    private ChatKind classifyChatType(@Nullable ChatType.Bound bound, Component decorated) {
        if (bound != null && bound.chatType() != null) {
            Optional<ResourceKey<ChatType>> keyOpt = bound.chatType().unwrapKey();
            if (keyOpt.isPresent()) {
                ResourceKey<ChatType> key = keyOpt.get();
                if (ChatType.MSG_COMMAND_INCOMING.equals(key) || ChatType.MSG_COMMAND_OUTGOING.equals(key)) {
                    return ChatKind.PRIVATE_MESSAGE;
                }
                if (ChatType.CHAT.equals(key)
                        || ChatType.EMOTE_COMMAND.equals(key)
                        || ChatType.TEAM_MSG_COMMAND_INCOMING.equals(key)
                        || ChatType.TEAM_MSG_COMMAND_OUTGOING.equals(key)) {
                    return ChatKind.PUBLIC_PLAYER;
                }
            }
        }
        return classifyComponent(decorated, 0);
    }

    private ChatKind classifyComponent(Component content, int depth) {
        if (content == null || depth > 4) {
            return ChatKind.SYSTEM;
        }
        if (content.getContents() instanceof TranslatableContents translatable) {
            String key = translatable.getKey();
            if ("commands.message.display.incoming".equals(key)
                    || "commands.message.display.outgoing".equals(key)) {
                return ChatKind.PRIVATE_MESSAGE;
            }
            if ("chat.type.text".equals(key)
                    || "chat.type.emote".equals(key)
                    || "chat.type.team.text".equals(key)
                    || "chat.type.team.sent".equals(key)) {
                return ChatKind.PUBLIC_PLAYER;
            }
        }
        String plain = LEGACY_CODE_PATTERN.matcher(content.getString()).replaceAll("").trim();
        if (plain.isEmpty()) {
            return ChatKind.SYSTEM;
        }
        if (isPrivateMessageText(plain)) {
            return ChatKind.PRIVATE_MESSAGE;
        }
        if (isPublicPlayerChatText(plain)) {
            return ChatKind.PUBLIC_PLAYER;
        }
        for (Component sibling : content.getSiblings()) {
            ChatKind childKind = classifyComponent(sibling, depth + 1);
            if (childKind == ChatKind.PRIVATE_MESSAGE) {
                return ChatKind.PRIVATE_MESSAGE;
            }
        }
        return ChatKind.SYSTEM;
    }

    private boolean isPrivateMessageText(String plain) {
        String lower = plain.toLowerCase(Locale.ROOT);
        if (lower.contains("whispers to you")
                || lower.contains("whisper to you")
                || lower.contains("you whisper to")
                || plain.contains("悄悄地对你说")
                || plain.contains("对你悄悄说")
                || plain.contains("你悄悄地对")
                || plain.contains("悄悄对你说")) {
            return true;
        }
        if (PRIVATE_TAG_PATTERN.matcher(plain).find() || PRIVATE_ARROW_PATTERN.matcher(plain).find()) {
            return true;
        }
        AfkBotIasHelper.BotCredentials creds = activeCredentials;
        if (creds != null && creds.name() != null && !creds.name().isBlank()) {
            String botName = Pattern.quote(creds.name());
            Pattern botArrow = Pattern.compile(
                    "\\[" + botName + "\\s*(?:->|→|»)\\s*[^\\]\\r\\n]{1,40}\\]|\\[[^\\]\\r\\n]{1,40}\\s*(?:->|→|»)\\s*"
                            + botName + "\\]",
                    Pattern.CASE_INSENSITIVE);
            if (botArrow.matcher(plain).find()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPublicPlayerChatText(String plain) {
        Matcher angleMatcher = PLAYER_ANGLE_CHAT_PATTERN.matcher(plain);
        if (angleMatcher.find() && !SYSTEM_SENDERS.contains(angleMatcher.group(1).toLowerCase(Locale.ROOT))) {
            return true;
        }
        Matcher colonMatcher = PLAYER_COLON_CHAT_PATTERN.matcher(plain);
        return colonMatcher.find() && !SYSTEM_SENDERS.contains(colonMatcher.group(1).toLowerCase(Locale.ROOT));
    }

    private void recordChat(Component content, ChatKind kind) {
        if (content == null || content.getString().isBlank()) {
            return;
        }
        Component copy = content.copy();
        int maxLines = Math.max(10, module.chatLogSize.get());
        String time = LocalTime.now().format(TIME_FMT);
        synchronized (lock) {
            chatLog.addLast(new ChatLine(time, copy));
            while (chatLog.size() > maxLines) {
                chatLog.removeFirst();
            }
        }
        if (module.forwardChat.get() && !(module.ignoreOtherPlayerChat.get() && kind == ChatKind.PUBLIC_PLAYER)) {
            Component formatted = Component.literal(prefix() + " ")
                    .withStyle(ChatFormatting.GRAY)
                    .append(Component.empty().withStyle(ChatFormatting.WHITE).append(copy.copy()));
            notifyMainChat(formatted);
        }
    }

    void onRemoteDisconnect(int gen, Component reason) {
        if (gen != generation) {
            return;
        }
        String msg = reason != null ? reason.getString() : "服务器断开连接";
        lastError = msg;
        Connection conn = connection;
        if (conn != null) {
            conn.disconnect(reason != null ? reason : Component.literal(msg));
        }
        scheduleReconnectOrIdle(gen, msg);
    }

    void onConnectionClosed(int gen, DisconnectionDetails details) {
        if (gen != generation) {
            return;
        }
        String msg = details != null && details.reason() != null ? details.reason().getString() : "连接已关闭";
        lastError = msg;
        scheduleReconnectOrIdle(gen, msg);
    }

    void notifyMainChat(String message) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null) {
                Debug.chat(message);
            } else {
                Debug.info("[SFH+]" + message);
            }
        });
    }

    private void notifyMainChat(Component message) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null) {
                Debug.chat(message);
            } else {
                Debug.info("[SFH+]" + message.getString());
            }
        });
    }

    private final class LoginListener implements ClientLoginPacketListener, AfkBotConnections.BotPacketListener {
        private final int gen;
        private final Connection conn;
        private final AfkBotIasHelper.BotCredentials credentials;

        LoginListener(int gen, Connection conn, AfkBotIasHelper.BotCredentials credentials) {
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
        //$$                             if (!isCurrentGen(gen)) {
        //$$                                 return;
        //$$                             }
        //$$                             sendKeys(sessionKeys, signature);
        //$$                         } catch (Throwable t) {
        //$$                             String err = "正版会话校验失败: " + t.getMessage();
        //$$                             lastError = err;
        //$$                             conn.disconnect(Component.literal(err));
        //$$                             scheduleReconnectOrIdle(gen, err);
        //$$                         }
        //$$                     },
        //$$                     "SFH+-AfkBot-Auth-" + botId());
        //$$             authThread.setDaemon(true);
        //$$             authThread.start();
        //$$         } else {
        //$$             sendKeys(sessionKeys, signature);
        //$$         }
        //$$     } catch (Throwable t) {
        //$$         String err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        //$$         lastError = err;
        //$$         conn.disconnect(Component.literal(err));
        //$$         scheduleReconnectOrIdle(gen, err);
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
        //$$     if (!isCurrentGen(gen)) {
        //$$         return;
        //$$     }
        //$$     GameProfile profile = packet.gameProfile();
        //$$     ConfigListener configListener = new ConfigListener(gen, conn, profile);
        //$$     state = State.CONFIGURING;
        //$$     conn.setupInboundProtocol(ConfigurationProtocols.CLIENTBOUND, configListener);
        //$$     applyConnectionOptions(packet.options(), ServerboundLoginAcknowledgedPacket.INSTANCE);
        //$$     conn.setupOutboundProtocol(ConfigurationProtocols.SERVERBOUND);
        //$$     conn.send(new ServerboundClientInformationPacket(ClientInformation.createDefault()));
        //$$ }
        //$$
        //$$ @Override
        //$$ public void handleDisconnect(ClientboundLoginDisconnectPacket packet) {
        //$$     onRemoteDisconnect(gen, packet.reason());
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
                                    if (!isCurrentGen(gen)) {
                                        return;
                                    }
                                    conn.send(
                                            keyPacket,
                                            f -> conn.setEncryptionKey(decryptCipher, encryptCipher));
                                } catch (Throwable t) {
                                    String err = "正版会话校验失败: " + t.getMessage();
                                    lastError = err;
                                    conn.disconnect(Component.literal(err));
                                    scheduleReconnectOrIdle(gen, err);
                                }
                            },
                            "SFH+-AfkBot-Auth-" + botId());
                    authThread.setDaemon(true);
                    authThread.start();
                } else {
                    conn.send(keyPacket, f -> conn.setEncryptionKey(decryptCipher, encryptCipher));
                }
            } catch (Throwable t) {
                String err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                lastError = err;
                conn.disconnect(Component.literal(err));
                scheduleReconnectOrIdle(gen, err);
            }
        }

        @Override
        public void handleLoginFinished(ClientboundLoginFinishedPacket packet) {
            if (!isCurrentGen(gen)) {
                return;
            }
            GameProfile profile = packet.gameProfile();
            ConfigListener configListener = new ConfigListener(gen, conn, profile);
            state = State.CONFIGURING;
            conn.send(ServerboundLoginAcknowledgedPacket.INSTANCE);
            conn.setupOutboundProtocol(ConfigurationProtocols.SERVERBOUND);
            conn.setupInboundProtocol(ConfigurationProtocols.CLIENTBOUND, configListener);
            conn.send(new ServerboundClientInformationPacket(ClientInformation.createDefault()));
        }

        @Override
        public void handleDisconnect(ClientboundLoginDisconnectPacket packet) {
            onRemoteDisconnect(gen, packet.reason());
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
            onConnectionClosed(gen, details);
        }

        @Override
        public boolean isAcceptingMessages() {
            return conn.isConnected();
        }
    }

    private final class ConfigListener implements ClientConfigurationPacketListener, AfkBotConnections.BotPacketListener {
        private final int gen;
        private final Connection conn;
        private final GameProfile profile;
        private final RegistryDataCollector registryDataCollector = new RegistryDataCollector();
        private final RegistryAccess.Frozen initialRegistries =
                ClientRegistryLayer.createRegistryAccess().compositeAccess();
        private KnownPacksManager knownPacks;

        ConfigListener(int gen, Connection conn, GameProfile profile) {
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
            if (!isCurrentGen(gen)) {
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
                AfkBotGameListener gameListener = new AfkBotGameListener(AfkBotSession.this, gen);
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
                Debug.info("[SFH+]" + prefix() + " 配置同步完成，进入 PLAY（profile=" + profile.name() + "）");
            } catch (Throwable t) {
                String err = "配置阶段切换失败: " + t.getMessage();
                lastError = err;
                conn.disconnect(Component.literal(err));
                scheduleReconnectOrIdle(gen, err);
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
            onRemoteDisconnect(gen, packet.reason());
        }

        @Override
        public void handleResourcePackPush(ClientboundResourcePackPushPacket packet) {
            onResourcePackPush(packet.id());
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
            onShowDialog(packet.dialog());
        }

        @Override
        public void handleClearDialog(ClientboundClearDialogPacket packet) {
            onClearDialog();
        }

        //#if MC >= 260300
        //$$ @Override
        //$$ public void handlePostEffects(net.minecraft.network.protocol.common.ClientboundPostEffectsPacket packet) {}
        //#endif
        //#if MC >= 260400
        //$$ @Override
        //$$ public void handleCommands(net.minecraft.network.protocol.game.ClientboundCommandsPacket packet) {}
        //$$ @Override
        //$$ public void onPacketError(Packet<?> packet, Exception exception) {}
        //#endif

        @Override
        public void handleRequestCookie(ClientboundCookieRequestPacket packet) {
            conn.send(new ServerboundCookieResponsePacket(packet.key(), null));
        }

        @Override
        public void onDisconnect(DisconnectionDetails details) {
            AfkBotConnections.unregister(conn);
            onConnectionClosed(gen, details);
        }

        @Override
        public boolean isAcceptingMessages() {
            return conn.isConnected();
        }
    }
}
