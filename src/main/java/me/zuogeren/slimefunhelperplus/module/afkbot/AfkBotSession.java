package me.zuogeren.slimefunhelperplus.module.afkbot;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import me.matl114.utils.Debug;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ResolvedServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerNameResolver;
import net.minecraft.core.Holder;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
//#if MC >= 260400
//$$ import net.minecraft.network.QueryProperties;
//$$ import net.minecraft.network.ServerConnectionDetails;
//#endif
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.LastSeenMessages;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.server.dialog.Dialog;
import net.minecraft.server.network.EventLoopGroupHolder;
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

    private static final AtomicInteger THREAD_SEQ = new AtomicInteger();

    private record PositionSnapshot(double x, double y, double z, float yRot, float xRot) {}

    private final AfkBotModule module;
    private final AfkBotChatTracker chatTracker;
    private volatile AfkBotProfile profile;
    private final Object lock = new Object();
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
    private static final int MAX_CONSECUTIVE_FAILURES = 5;

    private final AtomicInteger queuedStartTicksLeft = new AtomicInteger();
    private int consecutiveFailures = 0;
    private volatile @Nullable PositionSnapshot position;
    private volatile float lastHealth = 20.0F;
    private volatile int entityId;

    AfkBotSession(AfkBotModule module, AfkBotProfile profile) {
        this.module = module;
        this.chatTracker = new AfkBotChatTracker(this, module);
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
        PositionSnapshot snap = position;
        if (snap == null) {
            return "未知";
        }
        return String.format("%.1f, %.1f, %.1f", snap.x(), snap.y(), snap.z());
    }

    public float lastHealth() {
        return lastHealth;
    }

    public int entityId() {
        return entityId;
    }

    public List<ChatLine> recentChat(int limit) {
        return chatTracker.recentChat(limit);
    }

    public List<ChatLine> allChat() {
        return chatTracker.allChat();
    }

    public long chatVersion() {
        return chatTracker.chatVersion();
    }

    public int chatSize() {
        return chatTracker.chatSize();
    }

    public void clearChatLog() {
        chatTracker.clearChatLog();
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
            consecutiveFailures = 0;
            reconnectTicksLeft.set(0);
            queuedStartTicksLeft.set(clampedDelay);
            pendingJoinCommands.clear();
            position = null;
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
        String text = rawText.replace("\r", "").replace("\n", "").replace("§", "").trim();
        if (text.isEmpty()) {
            return false;
        }
        if (text.length() > 256) {
            text = text.substring(0, 256);
        }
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
                        if (!wantRunning || state != State.RECONNECTING) {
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
            if (parsed.getHost() == null
                    || parsed.getHost().isBlank()
                    || parsed.getPort() <= 0
                    || parsed.getPort() > 65535) {
                throw new IllegalArgumentException("无效的服务器地址: " + rawAddress);
            }
            Optional<ResolvedServerAddress> resolvedOpt = ServerNameResolver.DEFAULT.resolveAddress(parsed);
            if (resolvedOpt.isEmpty()) {
                throw new IllegalArgumentException("无法解析服务器地址: " + rawAddress);
            }
            InetSocketAddress socketAddr = resolvedOpt.get().asInetSocketAddress();
            if (!isCurrentGen(gen)) {
                return;
            }

            notifyMainChat("§b" + prefix() + " 正在以 §f" + credentials.name() + "§b 连接 §e" + rawAddress + "§b ...");
            Connection conn = Connection.connectToServer(socketAddr, EventLoopGroupHolder.remote(false), null);
            synchronized (lock) {
                if (!isCurrentGen(gen)) {
                    safeDisconnect(conn, Component.literal("AfkBot cancelled"));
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
                //$$         new AfkBotProtocolHandlers.LoginListener(this, gen, conn, credentials));
                //#else
                conn.initiateServerboundPlayConnection(
                        parsed.getHost(),
                        parsed.getPort(),
                        new AfkBotProtocolHandlers.LoginListener(this, gen, conn, credentials));
                //#endif
                conn.send(new ServerboundHelloPacket(credentials.name(), credentials.uuid()));
            } catch (Throwable inner) {
                AfkBotConnections.unregister(conn);
                synchronized (lock) {
                    if (connection == conn) {
                        connection = null;
                    }
                }
                safeDisconnect(conn, Component.literal("AfkBot connect failed"));
                throw inner;
            }
        } catch (Throwable t) {
            String msg = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            boolean nonRetryable = isNonRetryableConnectError(t);
            boolean current;
            synchronized (lock) {
                current = isCurrentGen(gen);
                if (current) {
                    lastError = msg;
                }
            }
            if (current) {
                notifyMainChat("§c" + prefix() + " 连接失败: " + msg);
                scheduleReconnectOrIdle(gen, msg, !nonRetryable);
            }
        }
    }

    private static boolean isNonRetryableConnectError(Throwable t) {
        return t instanceof IllegalArgumentException || t instanceof IllegalStateException;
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

    boolean isCurrentGen(int gen) {
        return wantRunning && generation == gen;
    }

    boolean enterConfiguringState(int gen) {
        synchronized (lock) {
            if (!isCurrentGen(gen)) {
                return false;
            }
            state = State.CONFIGURING;
            return true;
        }
    }

    private void safeDisconnect(@Nullable Connection conn, @Nullable Component reason) {
        if (conn != null && conn.isConnected()) {
            try {
                conn.disconnect(reason != null ? reason : Component.literal("AfkBot disconnected"));
            } catch (Throwable ignored) {
                // 断开过程中的网络异常无需向上抛出
            }
        }
    }

    private void disconnectLocked(@Nullable Component reason) {
        Connection conn = connection;
        connection = null;
        AfkBotConnections.unregister(conn);
        safeDisconnect(conn, reason);
    }

    void failConnect(int gen, @Nullable Connection conn, String err) {
        synchronized (lock) {
            if (!isCurrentGen(gen)) {
                safeDisconnect(conn, Component.literal(err));
                return;
            }
            lastError = err;
        }
        safeDisconnect(conn, Component.literal(err));
        scheduleReconnectOrIdle(gen, err);
    }

    private void scheduleReconnectOrIdle(int gen, @Nullable String reason) {
        scheduleReconnectOrIdle(gen, reason, true);
    }

    private void scheduleReconnectOrIdle(int gen, @Nullable String reason, boolean allowRetry) {
        Connection prev;
        synchronized (lock) {
            if (generation != gen) {
                return;
            }
            prev = connection;
            connection = null;
            AfkBotConnections.unregister(prev);
            onlineSinceMillis = 0L;
            pendingJoinCommands.clear();
            position = null;
            String reasonSuffix = reason != null && !reason.isBlank() ? "（" + reason + "）" : "";
            if (!allowRetry) {
                wantRunning = false;
                state = State.IDLE;
                notifyMainChat("§e" + prefix() + " 已停止自动重连" + reasonSuffix);
            } else if (wantRunning && module.autoReconnect.get()) {
                consecutiveFailures++;
                if (consecutiveFailures > MAX_CONSECUTIVE_FAILURES) {
                    wantRunning = false;
                    state = State.IDLE;
                    notifyMainChat("§e" + prefix() + " 连续失败已达 " + MAX_CONSECUTIVE_FAILURES
                            + " 次，已停止自动重连" + reasonSuffix);
                } else {
                    int baseDelay = Math.max(3, module.reconnectDelaySeconds.get());
                    int delaySec = baseDelay * Math.min(4, consecutiveFailures);
                    reconnectTicksLeft.set(delaySec * 20);
                    state = State.RECONNECTING;
                    notifyMainChat("§e" + prefix() + " 已断开" + reasonSuffix
                            + "，" + delaySec + " 秒后自动重连（第 "
                            + consecutiveFailures + "/" + MAX_CONSECUTIVE_FAILURES + " 次）");
                }
            } else {
                wantRunning = false;
                state = State.IDLE;
                notifyMainChat("§e" + prefix() + " 已断开" + reasonSuffix);
            }
        }
        safeDisconnect(
                prev,
                reason != null && !reason.isBlank()
                        ? Component.literal(reason)
                        : Component.literal("AfkBot disconnected"));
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

    void onPlayLogin(int gen, int id) {
        synchronized (lock) {
            if (!isCurrentGen(gen)) {
                return;
            }
            entityId = id;
            onlineSinceMillis = System.currentTimeMillis();
            state = State.ONLINE;
            lastError = null;
            consecutiveFailures = 0;
        }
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
        PositionSnapshot prev = position;
        PositionMoveRotation current = prev != null
                ? new PositionMoveRotation(new Vec3(prev.x(), prev.y(), prev.z()), Vec3.ZERO, prev.yRot(), prev.xRot())
                : new PositionMoveRotation(Vec3.ZERO, Vec3.ZERO, 0.0F, 0.0F);
        PositionMoveRotation next =
                PositionMoveRotation.calculateAbsolute(current, packet.change(), packet.relatives());
        double nx = Double.isFinite(next.position().x) ? next.position().x : 0.0D;
        double ny = Double.isFinite(next.position().y) ? next.position().y : 0.0D;
        double nz = Double.isFinite(next.position().z) ? next.position().z : 0.0D;
        float nyRot = Float.isFinite(next.yRot()) ? next.yRot() : 0.0F;
        float nxRot = Float.isFinite(next.xRot()) ? next.xRot() : 0.0F;
        position = new PositionSnapshot(nx, ny, nz, nyRot, nxRot);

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
        chatTracker.onSystemChat(content, overlay);
    }

    void onPlayerChat(ClientboundPlayerChatPacket packet) {
        chatTracker.onPlayerChat(packet);
    }

    void onDisguisedChat(Component message, ChatType.Bound chatType) {
        chatTracker.onDisguisedChat(message, chatType);
    }

    void onRemoteDisconnect(int gen, Component reason) {
        String msg = reason != null ? reason.getString() : "服务器断开连接";
        Connection conn;
        synchronized (lock) {
            if (!isCurrentGen(gen)) {
                return;
            }
            lastError = msg;
            conn = connection;
        }
        safeDisconnect(conn, reason != null ? reason : Component.literal(msg));
        scheduleReconnectOrIdle(gen, msg);
    }

    void onConnectionClosed(int gen, DisconnectionDetails details) {
        String msg = details != null && details.reason() != null ? details.reason().getString() : "连接已关闭";
        synchronized (lock) {
            if (!isCurrentGen(gen)) {
                return;
            }
            lastError = msg;
        }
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

    void notifyMainChat(Component message) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null) {
                Debug.chat(message);
            } else {
                Debug.info("[SFH+]" + message.getString());
            }
        });
    }
}
