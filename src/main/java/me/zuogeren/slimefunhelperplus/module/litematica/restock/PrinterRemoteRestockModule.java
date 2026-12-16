package me.zuogeren.slimefunhelperplus.module.litematica.restock;

import java.util.function.BooleanSupplier;
import me.matl114.events.Listener;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.managers.Configs;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.input.MultiKeyBind;
import me.zuogeren.slimefunhelperplus.config.PluginConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;

/**
 * 投影打印机选区远程补货模块：在 {@code Litematica-Printer} 缺料且背包及随身潜影盒不足时，
 * 借助模块专属的容器缓存与包传送能力，从投影木棍选区内的容器整组远程取料。
 */
public class PrinterRemoteRestockModule extends BaseModule {
    public static PrinterRemoteRestockModule INSTANCE;

    private static final Config CONFIG = PluginConfig.get();

    public final ModulePath root = makePath(CONFIG, "printer-remote-restock");

    public final FlagRef enable = flagBuilder(root.addEnable()).defaultValue(false).build();

    public final KeyBindRef hotkey = moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable())
            .build();

    /** 单次传送开箱最多拿取的组数。 */
    public final IntRef maxStacksPerFetch = intBuilder(root.add("max-stacks-per-fetch"))
            .defaultValue(1)
            .validator(Configs.intRange(1, 9))
            .build();

    /** 背包至少保留的空槽位数，防止主背包被彻底塞死。 */
    public final IntRef reserveEmptySlots = intBuilder(root.add("reserve-empty-slots"))
            .defaultValue(1)
            .validator(Configs.intRange(0, 9))
            .build();

    /** 远程取物的最大水平/空间包传送距离（受宿主 MovTasks 单 tick 发包额度约束）。 */
    public final IntRef maxTeleportDistance = intBuilder(root.add("max-teleport-distance"))
            .defaultValue(190)
            .validator(Configs.intRange(8, 200))
            .build();

    /** 容器实际已空或开启失败后的重试冷却秒数。 */
    public final IntRef retryCooldownSeconds = intBuilder(root.add("retry-cooldown-seconds"))
            .defaultValue(10)
            .validator(Configs.intRange(1, 120))
            .build();

    /** 等待服务端下发开箱包与容器内容包的超时 tick 数。 */
    public final IntRef responseTimeoutTicks = intBuilder(root.add("response-timeout-ticks"))
            .defaultValue(30)
            .validator(Configs.intRange(5, 100))
            .build();

    /** 箱内无散装材料且打印机开启快捷潜影盒时，是否拿取装有该材料的潜影盒整盒。 */
    public final FlagRef fetchShulkerBoxes = flagBuilder(root.add("fetch-shulker-boxes"))
            .defaultValue(true)
            .build();

    /** 背包空间不足时，优先将本模块之前取出且最久未用的材料整组归还选区箱子腾出空位。 */
    public final FlagRef swapWithLruOnFull = flagBuilder(root.add("swap-with-lru-on-full"))
            .defaultValue(true)
            .build();

    /** 当背包空位大于 10 格时，根据当前投影渲染层缺失方块数量按需多拿取几组，减少往返传送次数。 */
    public final FlagRef dynamicRenderLayerFetch = flagBuilder(root.add("dynamic-render-layer-fetch"))
            .defaultValue(true)
            .build();

    /** 远程取物传送期间将摄像机固定在玩家原位，避免画面来回闪烁。 */
    public final FlagRef lockCameraOnRestock = flagBuilder(root.add("lock-camera-on-restock"))
            .defaultValue(true)
            .build();

    /** 扫盒时的移动方式：默认全程由 Baritone 寻路，也可切换为优先包传送（超距再走 Baritone）。 */
    public final EnumRef<ScanTravelMode> scanTravelMode = builder(
                    root.add("scan-travel-mode"), ScanTravelMode.class)
            .defaultValue(ScanTravelMode.BARITONE)
            .build();

    /** 扫盒时是否连同已缓存的容器也重新扫描刷新；关闭时仅扫描未缓存容器。 */
    public final FlagRef rescanCachedContainers = flagBuilder(root.add("rescan-cached-containers"))
            .defaultValue(false)
            .build();

    /** 一键启动/停止选区自动扫盒的热键。 */
    public final KeyBindRef scanSelectionHotkey = hotkey(
                    root.add("scan-selection-hotkey"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler((BooleanSupplier) this::onScanSelectionHotkey))
            .build();

    /** 清空当前维度下本模块专属容器缓存并重置空箱冷却的热键。 */
    public final KeyBindRef clearCacheHotkey = hotkey(
                    root.add("clear-cache-hotkey"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler((BooleanSupplier) this::onClearCacheHotkey))
            .build();

    private final RemoteContainerCache cache = new RemoteContainerCache();
    private final RemoteChestRestockEngine engine = new RemoteChestRestockEngine(this);
    private final SelectionContainerScanner scanner = new SelectionContainerScanner(this);

    public PrinterRemoteRestockModule() {
        super("PrinterRemoteRestock");
        INSTANCE = this;
        bindFlag(enable);
    }

    public RemoteContainerCache getCache() {
        return cache;
    }

    public RemoteChestRestockEngine getEngine() {
        return engine;
    }

    public SelectionContainerScanner getScanner() {
        return scanner;
    }

    private boolean onScanSelectionHotkey() {
        if (ClientUtils.getScreen() != null) {
            return false;
        }
        return scanner.toggleScan();
    }

    private boolean onClearCacheHotkey() {
        if (ClientUtils.getScreen() != null) {
            return false;
        }
        return scanner.clearDimensionCache();
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(
                Listener.getPreSetScreen(),
                event -> {
                    engine.onPreSetScreen(event);
                    scanner.onPreSetScreen(event);
                },
                Integer.MIN_VALUE);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundOpenScreenPacket.class),
                event -> {
                    engine.onOpenScreenPacket(event);
                    scanner.onOpenScreenPacket(event);
                });
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundContainerSetContentPacket.class),
                event -> {
                    engine.onSetContentPacket(event);
                    scanner.onSetContentPacket(event);
                    if (isActive() && !engine.shouldSuppressScreen() && !scanner.shouldSuppressScreen()) {
                        cache.onSetContentPacket(Minecraft.getInstance(), event.context().containerId());
                    }
                });
        registerListener(
                Listener.getPostOpenHandledScreen(),
                event -> {
                    if (isActive() && !engine.shouldSuppressScreen() && !scanner.shouldSuppressScreen()) {
                        cache.onManualScreenOpened(Minecraft.getInstance(), event.context());
                    }
                });
        registerListener(
                Listener.getPacketPoint().getChannel(ClientboundContainerClosePacket.class),
                event -> {
                    engine.onClosePacket(event);
                    scanner.onClosePacket(event);
                });
        registerListener(
                Listener.getPreTick(),
                () -> {
                    engine.onPreTick();
                    scanner.onPreTick();
                    if (isActive() && !engine.shouldSuppressScreen() && !scanner.shouldSuppressScreen()) {
                        cache.onPreTick(Minecraft.getInstance());
                    }
                });
        registerListener(
                Listener.getGameJoinPoint(),
                cache::onServerJoin);
        registerListener(
                Listener.getServerLeavePoint(),
                () -> {
                    engine.onLeaveOrWorldSwitch();
                    scanner.onLeaveOrWorldSwitch();
                    cache.onLeaveOrWorldSwitch();
                });
        registerListener(
                Listener.getWorldSwitchPoint(),
                () -> {
                    engine.onLeaveOrWorldSwitch();
                    scanner.onLeaveOrWorldSwitch();
                    cache.onLeaveOrWorldSwitch();
                });
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        engine.onModuleDisabled();
    }
}
