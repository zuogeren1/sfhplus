package me.zuogeren.slimefunhelperplus.module.packetlimiter;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import org.jetbrains.annotations.Nullable;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.PacketManager;
import me.matl114.events.RenderListener;
import me.matl114.events.impl.LeaveWorld;
import me.matl114.events.impl.Render2D;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.utils.CommonUtils;
import me.matl114.managers.Configs;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.ListRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.config.PluginConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;

/**
 * 数据包限流器（PacketLimiter）：将客户端 Play 阶段出站包速率控制在服务器安全上限以内，
 * 自动跳过单人存档，支持按服覆盖上限、三种超限策略、自定义优先/豁免包名与黑色半透明实时 HUD。
 */
public final class PacketLimiterModule extends BaseModule {
    public static PacketLimiterModule INSTANCE;

    /** 跨 {@code /sfh reload module} 保留的共享限流引擎，避免重载瞬间丢弃队列中的在途数据包。 */
    public static final PacketLimiterEngine SHARED_ENGINE = new PacketLimiterEngine();

    private static final Config CONFIG = PluginConfig.get();
    private static final long ACTION_BAR_COOLDOWN_MS = 500L;
    private static final long CHAT_COOLDOWN_MS = 5000L;

    public final ModulePath root = makePath(CONFIG, "packet-limiter");

    public final FlagRef enable = flagBuilder(root.addEnable()).defaultValue(false).build();

    public final KeyBindRef hotkey = moduleEntry(
                    root.addHotkey(), new MultiKeyBind(), root.addEnable(), this::buildModuleTag)
            .build();

    /** 全局默认每秒最大发包数（建议略低于服务器 rate-limit，例如服限 500 填 450）。 */
    public final IntRef maxPacketsPerSecond = intBuilder(root.add("max-packets-per-second"))
            .defaultValue(450)
            .validator(Configs.intRange(20, 5000))
            .build();

    /** 单刻（50ms）最多一口气放出的包数，防止 1ms 内耗尽整秒配额造成卡顿。 */
    public final IntRef burstPerTick = intBuilder(root.add("burst-per-tick"))
            .defaultValue(35)
            .validator(Configs.intRange(5, 500))
            .build();

    /** 超出速率上限时的处理方式：排队+保活优先 / 严格顺序排队 / 直接丢弃超限包。 */
    public final EnumRef<PacketOverflowMode> overflowMode = builder(
                    root.add("overflow-mode"), PacketOverflowMode.class)
            .defaultValue(PacketOverflowMode.QUEUE_PRIORITY)
            .build();

    /** 排队模式下的最大待发队列长度（0 表示不限制）；满队时丢弃新进入的普通包。 */
    public final IntRef maxQueueSize = intBuilder(root.add("max-queue-size"))
            .defaultValue(500)
            .validator(Configs.intRange(0, 10000))
            .build();

    /** 自定义包名列表命中时的生效方式：优先插队但计入配额 / 直接豁免不排队不计配额。 */
    public final EnumRef<CustomPacketMode> customPacketMode = builder(
                    root.add("custom-packet-mode"), CustomPacketMode.class)
            .defaultValue(CustomPacketMode.PRIORITY_COUNTED)
            .build();

    /** 自定义优先/豁免包名列表（支持如 {@code keep_alive} 或 {@code minecraft:keep_alive}）。 */
    public final ListRef priorityPackets = builder(root.add("priority-packets"), ListRef.TYPE)
            .defaultValue(List.of())
            .build();

    /** 按服务器地址覆盖上限，每行格式 {@code 地址=上限}（设为 {@code 0} 表示该服豁免不限流，支持 {@code *.域名=上限}）。 */
    public final ListRef serverOverrides = builder(root.add("server-overrides"), ListRef.TYPE)
            .defaultValue(List.of())
            .build();

    /** 触发限流或满队丢包时的提示方式。 */
    public final EnumRef<PacketNotifyMode> notifyMode = builder(root.add("notify-mode"), PacketNotifyMode.class)
            .defaultValue(PacketNotifyMode.ACTION_BAR)
            .build();

    // ==================== 折叠分类：实时 HUD ====================

    public final ModulePath hudSection = root.add("hud");

    public final EnumRef<HudDisplayMode> hudMode = builder(hudSection.add("mode"), HudDisplayMode.class)
            .defaultValue(HudDisplayMode.ALWAYS)
            .build();

    public final EnumRef<HudAnchor> hudAnchor = builder(hudSection.add("anchor"), HudAnchor.class)
            .defaultValue(HudAnchor.TOP_LEFT)
            .build();

    public final IntRef hudOffsetX = intBuilder(hudSection.add("offset-x"))
            .defaultValue(8)
            .validator(Configs.intRange(0, 2000))
            .build();

    public final IntRef hudOffsetY = intBuilder(hudSection.add("offset-y"))
            .defaultValue(8)
            .validator(Configs.intRange(0, 2000))
            .build();

    private volatile List<ServerOverrideRule> parsedOverrides = Collections.emptyList();
    private volatile Set<String> parsedCustomPackets = Collections.emptySet();
    private String lastObservedServer = "";
    private volatile long lastActionBarNotifyMs = 0L;
    private volatile long lastChatNotifyMs = 0L;

    public PacketLimiterModule() {
        super("PacketLimiter");
        INSTANCE = this;
        bindFlag(enable);
        bindConfigListeners();
        rebuildParsedCustomPackets();
        rebuildParsedOverrides();
        SHARED_ENGINE.setAlertCallback(this::onEngineAlert);
        syncEngineConfig();
    }

    public PacketLimiterEngine engine() {
        return SHARED_ENGINE;
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPostTick(), this::onPostTick);
        registerListener(PacketManager.getWorldShutdownEvent(), this::onWorldShutdown);
        registerListener(
                Listener.getPacketPreHandlePoint().getChannel(ClientboundDisconnectPacket.class),
                this::onDisconnectPacket);
        registerListener(RenderListener.getRender2DEvent(), this::onRender2D);
        SHARED_ENGINE.setAlertCallback(this::onEngineAlert);
        syncEngineConfig();
    }

    @Override
    public void unregisterAll() {
        super.unregisterAll();
        if (INSTANCE == this) {
            SHARED_ENGINE.setAlertCallback(null);
        }
    }

    @Override
    public void onEnableModule() {
        super.onEnableModule();
        syncEngineConfig();
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        syncEngineConfig();
    }

    private void bindConfigListeners() {
        enable.addUpdateListener(ignored -> syncEngineConfig());
        maxPacketsPerSecond.addUpdateListener(ignored -> syncEngineConfig());
        burstPerTick.addUpdateListener(ignored -> syncEngineConfig());
        overflowMode.addUpdateListener(ignored -> syncEngineConfig());
        maxQueueSize.addUpdateListener(ignored -> syncEngineConfig());
        customPacketMode.addUpdateListener(ignored -> syncEngineConfig());
        priorityPackets.addUpdateListener(ignored -> {
            rebuildParsedCustomPackets();
            syncEngineConfig();
        });
        serverOverrides.addUpdateListener(ignored -> {
            rebuildParsedOverrides();
            syncEngineConfig();
        });
    }

    private void onPostTick(Event<Void> ignored) {
        String currentServer = resolveCurrentServerAddress();
        if (!Objects.equals(currentServer, lastObservedServer)) {
            lastObservedServer = currentServer;
            syncEngineConfig();
        }
        SHARED_ENGINE.onClientTick();
    }

    private void onWorldShutdown(Event<LeaveWorld> event) {
        LeaveWorld leave = event.context();
        if (leave.isDisconnect() || leave.isReconfiguration()) {
            SHARED_ENGINE.onConnectionReset();
        } else if (leave.isDimensionChange()) {
            SHARED_ENGINE.onDimensionChange();
        }
    }

    private void onDisconnectPacket(Event<ClientboundDisconnectPacket> event) {
        ClientboundDisconnectPacket packet = event.context();
        if (packet == null || packet.reason() == null) {
            return;
        }
        if (!isRateLimitDisconnect(packet.reason())) {
            return;
        }
        PacketLimiterEngine.TelemetrySnapshot snap = SHARED_ENGINE.snapshot();
        String server = resolveCurrentServerAddress();
        Debug.info("[PacketLimiter] 检测到服务器超速踢出（server="
                + (server.isEmpty() ? "unknown" : server)
                + ", 当前速率="
                + snap.currentPps()
                + ", 近期峰值="
                + snap.peakPps()
                + ", 生效上限="
                + snap.effectiveLimit()
                + ", 模块启用="
                + enable.get()
                + "）建议适当调低每秒上限。");
    }

    private void onRender2D(Event<Render2D> event) {
        if (checkNull()) {
            return;
        }
        PacketLimiterHud.render(event.context().drawContext(), this, event.context().hudHidden());
    }

    private Component buildModuleTag() {
        PacketLimiterEngine.TelemetrySnapshot snap = SHARED_ENGINE.snapshot();
        if (snap.singleplayerBypassed()) {
            return Component.literal("SP");
        }
        if (snap.serverExempt()) {
            return Component.literal("OFF");
        }
        if (snap.queuedTotal() > 0) {
            return Component.literal(snap.currentPps() + "/" + snap.effectiveLimit() + " Q:" + snap.queuedTotal());
        }
        return Component.literal(snap.currentPps() + "/" + snap.effectiveLimit());
    }

    private void onEngineAlert(
            PacketLimiterEngine.AlertType type, int currentPps, int limit, int queued, long totalDropped) {
        PacketNotifyMode mode = notifyMode.get();
        if (mode == PacketNotifyMode.OFF) {
            return;
        }
        long nowMs = System.currentTimeMillis();
        if (mode == PacketNotifyMode.ACTION_BAR) {
            if (nowMs - lastActionBarNotifyMs < ACTION_BAR_COOLDOWN_MS) {
                return;
            }
            lastActionBarNotifyMs = nowMs;
            Component msg = buildAlertMessage(type, currentPps, limit, queued, totalDropped);
            Minecraft client = Minecraft.getInstance();
            client.execute(() -> showActionBar(client, msg));
        } else if (mode == PacketNotifyMode.CHAT) {
            // 聊天栏模式仅对丢包或较长积压做低频提醒，避免高频刷屏
            if (type == PacketLimiterEngine.AlertType.THROTTLED && queued < Math.max(20, limit / 8)) {
                return;
            }
            if (nowMs - lastChatNotifyMs < CHAT_COOLDOWN_MS) {
                return;
            }
            lastChatNotifyMs = nowMs;
            Component msg = buildAlertMessage(type, currentPps, limit, queued, totalDropped);
            Minecraft client = Minecraft.getInstance();
            client.execute(() -> Debug.sendPlayer(msg));
        }
    }

    private static Component buildAlertMessage(
            PacketLimiterEngine.AlertType type, int currentPps, int limit, int queued, long totalDropped) {
        return switch (type) {
            case QUEUE_DROPPED -> Component.literal(
                    "§c[限流器] 队列已满(" + queued + ")，已丢弃新普通包 | " + currentPps + "/" + limit + " pps (累计丢:" + totalDropped + ")");
            case MODE_DROPPED -> Component.literal(
                    "§e[限流器] 触发丢弃限流 | " + currentPps + "/" + limit + " pps (累计丢:" + totalDropped + ")");
            case THROTTLED -> Component.literal(
                    "§6[限流器] 限流排队中 | " + currentPps + "/" + limit + " pps | 积压:" + queued);
        };
    }

    private static void showActionBar(Minecraft client, Component message) {
        if (client.player == null || client.gui == null) {
            return;
        }
        //#if MC >= 260200
        client.gui.hud.setOverlayMessage(message, false);
        //#else
        //$$ client.gui.setOverlayMessage(message, false);
        //#endif
    }

    private void syncEngineConfig() {
        int effectiveLimit = resolveEffectiveLimit(resolveCurrentServerAddress());
        SHARED_ENGINE.updateConfig(new PacketLimiterEngine.LimiterConfig(
                enable.get(),
                effectiveLimit,
                burstPerTick.get(),
                overflowMode.get(),
                maxQueueSize.get(),
                customPacketMode.get(),
                parsedCustomPackets));
    }

    private int resolveEffectiveLimit(String serverAddress) {
        int globalLimit = maxPacketsPerSecond.get();
        List<ServerOverrideRule> rules = this.parsedOverrides;
        if (serverAddress == null || serverAddress.isEmpty() || rules.isEmpty()) {
            return globalLimit;
        }

        String normalized = normalizeHostPort(serverAddress);
        String hostOnly = stripPort(normalized);
        int port = extractPort(normalized);

        ServerOverrideRule exactMatch = null;
        ServerOverrideRule hostMatch = null;
        ServerOverrideRule wildcardMatch = null;

        for (ServerOverrideRule rule : rules) {
            if (rule.wildcard) {
                if (hostOnly.equals(rule.host) || hostOnly.endsWith("." + rule.host)) {
                    if (wildcardMatch == null || rule.host.length() > wildcardMatch.host.length()) {
                        wildcardMatch = rule;
                    }
                }
            } else if (rule.port > 0) {
                if (hostOnly.equals(rule.host) && port == rule.port) {
                    exactMatch = rule;
                }
            } else if (hostOnly.equals(rule.host)) {
                hostMatch = rule;
            }
        }

        if (exactMatch != null) {
            return exactMatch.limit;
        }
        if (hostMatch != null) {
            return hostMatch.limit;
        }
        if (wildcardMatch != null) {
            return wildcardMatch.limit;
        }
        return globalLimit;
    }

    private void rebuildParsedCustomPackets() {
        List<String> raw = priorityPackets.get();
        if (raw == null || raw.isEmpty()) {
            this.parsedCustomPackets = Collections.emptySet();
            return;
        }
        Set<String> set = new HashSet<>();
        for (String entry : raw) {
            if (entry == null) {
                continue;
            }
            String trimmed = entry.trim().toLowerCase(Locale.ROOT);
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            set.add(trimmed);
            if (trimmed.startsWith("minecraft:")) {
                String path = trimmed.substring("minecraft:".length());
                if (!path.isEmpty()) {
                    set.add(path);
                }
            }
        }
        this.parsedCustomPackets = set.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(set);
    }

    private void rebuildParsedOverrides() {
        List<String> raw = serverOverrides.get();
        if (raw == null || raw.isEmpty()) {
            this.parsedOverrides = Collections.emptyList();
            return;
        }
        List<ServerOverrideRule> rules = new ArrayList<>();
        for (String entry : raw) {
            ServerOverrideRule rule = parseOverrideRule(entry);
            if (rule != null) {
                rules.add(rule);
            }
        }
        this.parsedOverrides = rules.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(rules);
    }

    @Nullable
    private static ServerOverrideRule parseOverrideRule(@Nullable String line) {
        if (line == null) {
            return null;
        }
        String trimmed = line.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("#")) {
            return null;
        }
        int eq = trimmed.lastIndexOf('=');
        if (eq <= 0 || eq >= trimmed.length() - 1) {
            return null;
        }
        String hostPart = trimmed.substring(0, eq).trim().toLowerCase(Locale.ROOT);
        String limitPart = trimmed.substring(eq + 1).trim();
        int limit;
        try {
            limit = Integer.parseInt(limitPart);
        } catch (NumberFormatException ignored) {
            return null;
        }
        if (limit < 0) {
            return null;
        }
        limit = Math.min(5000, limit);
        if (hostPart.startsWith("*.")) {
            String suffix = stripPort(hostPart.substring(2));
            if (suffix.isEmpty()) {
                return null;
            }
            return new ServerOverrideRule(suffix, -1, true, limit);
        }
        String host = stripPort(hostPart);
        if (host.isEmpty()) {
            return null;
        }
        int explicitPort = extractExplicitPort(hostPart);
        return new ServerOverrideRule(host, explicitPort, false, limit);
    }

    private String resolveCurrentServerAddress() {
        if (mc.isLocalServer()) {
            return "";
        }
        String name = CommonUtils.getServerName();
        if (name != null && !name.isBlank()) {
            return name.trim().toLowerCase(Locale.ROOT);
        }
        ClientPacketListener listener = mc.getConnection();
        if (listener != null) {
            Connection conn = listener.getConnection();
            if (conn != null && !conn.isMemoryConnection()) {
                SocketAddress remote = conn.getRemoteAddress();
                if (remote instanceof InetSocketAddress inet) {
                    String host = inet.getHostString();
                    if (host != null && !host.isBlank()) {
                        return (host + ":" + inet.getPort()).toLowerCase(Locale.ROOT);
                    }
                }
            }
        }
        return "";
    }

    private static String normalizeHostPort(String raw) {
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("[") && s.contains("]")) {
            return s;
        }
        return s;
    }

    private static String stripPort(String hostPort) {
        if (hostPort.startsWith("[")) {
            int close = hostPort.indexOf(']');
            return close > 1 ? hostPort.substring(1, close) : hostPort;
        }
        int colon = hostPort.lastIndexOf(':');
        if (colon > 0 && hostPort.indexOf(':') == colon) {
            return hostPort.substring(0, colon);
        }
        return hostPort;
    }

    private static int extractPort(String hostPort) {
        int explicit = extractExplicitPort(hostPort);
        return explicit > 0 ? explicit : 25565;
    }

    private static int extractExplicitPort(String hostPort) {
        int colon;
        if (hostPort.startsWith("[")) {
            int close = hostPort.indexOf(']');
            colon = (close > 0 && close + 1 < hostPort.length() && hostPort.charAt(close + 1) == ':') ? close + 1 : -1;
        } else {
            colon = hostPort.lastIndexOf(':');
            if (colon <= 0 || hostPort.indexOf(':') != colon) {
                colon = -1;
            }
        }
        if (colon < 0 || colon >= hostPort.length() - 1) {
            return -1;
        }
        try {
            int parsed = Integer.parseInt(hostPort.substring(colon + 1));
            return parsed > 0 && parsed <= 65535 ? parsed : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static boolean isRateLimitDisconnect(Component reason) {
        if (reason.getContents() instanceof TranslatableContents translatable
                && "disconnect.exceeded_packet_rate".equals(translatable.getKey())) {
            return true;
        }
        String text = reason.getString().toLowerCase(Locale.ROOT);
        return text.contains("exceeded_packet_rate")
                || text.contains("packet rate")
                || text.contains("too many packets")
                || text.contains("rate-limit")
                || text.contains("rate limit")
                || text.contains("发送了过多的数据包")
                || text.contains("数据包过多");
    }

    private record ServerOverrideRule(String host, int port, boolean wildcard, int limit) {}
}
