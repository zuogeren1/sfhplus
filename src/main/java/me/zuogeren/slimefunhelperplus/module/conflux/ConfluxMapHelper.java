package me.zuogeren.slimefunhelperplus.module.conflux;

import com.google.common.collect.ImmutableMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.chat.InGuiChatBox;
import me.matl114.hacks.utils.config.NBTTypes;
import me.matl114.hacks.utils.config.PrimitiveList;
import me.matl114.hacks.utils.config.StringFormat;
import me.matl114.hacks.utils.config.WrapColor;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxCompletedStructures;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxMenuContext;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxMenuTarget;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxStructureTarget;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxTravelWaypointSyncHolder;
import me.zuogeren.slimefunhelperplus.module.conflux.markers.ConfluxMarkerSource;
import me.zuogeren.slimefunhelperplus.module.conflux.waypoints.ConfluxWaypointManager;
import me.zuogeren.slimefunhelperplus.module.conflux.waypoints.SfhWaypointPersistence;
import me.zuogeren.slimefunhelperplus.module.conflux.probe.WaypointCaptureProbe;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.DoubleRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.plugins.api.PluginHosts;
import me.matl114.utils.ChatUtils;
import me.matl114.utils.Debug;
import me.matl114.utils.ScreenUtils;
import me.zuogeren.slimefunhelperplus.config.PluginConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * 与 conflux-map 联动的功能模块：提供全屏地图右键位置菜单、已加载区块边界、小地图缩放覆盖、
 * 地图聊天输入框、旅行目标路径点同步以及宿主临时点的标记/路径点桥接。
 *
 * <p>模块本身负责配置、数据收集与生命周期管理；渲染与交互由 {@code ConfluxMapScreenMixin}
 * 及 {@code hooks/} 下的覆盖层工具完成。
 */
public class ConfluxMapHelper extends BaseModule {
    public static ConfluxMapHelper INSTANCE;

    public ConfluxMapHelper() {
        super("ConfluxMapHelper");
        INSTANCE = this;
        // 构造期主动触发一次 Holder 探测，使自检节奏与 ConfluxMapHooks 对齐
        ConfluxTravelWaypointSyncHolder.init();
    }

    /** 插件自有配置（与定位栏共用一份，见 {@link PluginConfig}）：{@code config/slimefunhelper-plus/config.yml}。 */
    private static final Config CONFLUX_CONFIG = PluginConfig.get();

    public final ModulePath root = makePath(CONFLUX_CONFIG, "conflux-map-extra.conflux-map-helper");

    public final FlagRef enableRightClickCommand =
            flagBuilder(root.add("enable-right-click-command")).build();

    private static final List<String> LIST_FORMATS = List.of("world", "pos", "pos_str", "x", "y", "z");

    public final NBTRef<PrimitiveList<StringFormat>> rightClickCommand = builder(
                    root.add("right-click-command-list"), PrimitiveList.type(StringFormat.class))
            .defaultValue(new PrimitiveList<>(
                    NBTTypes.STRING_FORMAT_TYPE,
                    List.of(new StringFormat(LIST_FORMATS, "/tp {pos}")),
                    new StringFormat(LIST_FORMATS, "")))
            .build();

    public final NBTRef<PrimitiveList<StringFormat>> rightClickSuggest = builder(
                    root.add("right-click-suggest-list"), PrimitiveList.type(StringFormat.class))
            .defaultValue(
                    new PrimitiveList<>(NBTTypes.STRING_FORMAT_TYPE, List.of(), new StringFormat(LIST_FORMATS, "")))
            .build();

    public final FlagRef enableCopyCoords = flagBuilder(root.add("enable-copy-coords"))
            .defaultValue(true)
            .build();

    /** 右键菜单里那条固定的 {@code /!!travel to <坐标>}（对齐 XaeroHelper 默认指令列表里的同一条） */
    public final FlagRef enableTravelCommand =
            flagBuilder(root.add("enable-travel-command")).defaultValue(true).build();

    /** 在全屏地图上画客户端已加载区块的边界线 */
    public final FlagRef loadedChunkRender =
            flagBuilder(root.add("loaded-chunk-render")).build();

    public final NBTRef<WrapColor> loadedChunkColor = builder(root.add("loaded-chunk-render-color"), WrapColor.class)
            .defaultValue(new WrapColor((ChatFormatting.RED)))
            .build();

    /**
     * 同步旅行目标：在 conflux 路径点存储中维护临时旅行路径点（{@code [SFH] Travel}）；
     * 当路径点 API 不可用时自动退回覆盖层标记（见 {@link #shouldDrawTravelMarker()}）。
     */
    public final FlagRef travelGoalSync =
            flagBuilder(root.add("travel-goal-sync")).build();

    /**
     * HUD 小地图每像素对应的方块数（0 表示跟随 conflux 默认档位；正值夹紧在 0.1~8 之间）。
     * 缩放统一经由 {@code ConfluxMinimapZoom} 同时作用于小地图本体与覆盖层，不影响全屏地图。
     */
    public final DoubleRef minimapBlocksPerPixel = builder(root.add("minimap-blocks-per-pixel"), Double.class)
            .defaultValue(0.0)
            .build();

    /**
     * 在 conflux 全屏地图界面附加宿主 {@code InGuiChatBox} 聊天输入框。
     * 当 {@code InGuiChatBox#enableOther} 已开启时跳过，避免重复添加。
     */
    public final FlagRef addChatInGuiMap = flagBuilder(root.add("add-chat-input-in-gui-map")).build();

    /** 启用宿主 Xaero 路径点捕获探针的周期性汇总日志（实现见 {@link WaypointCaptureProbe}）。 */
    public final FlagRef waypointCapture = flagBuilder(root.add("xaero-waypoint-capture")).build();

    /** 将捕获的宿主临时点以 conflux 自定义标记（拉取式、不落盘）形式绘制到地图上。 */
    public final FlagRef waypointMarkers = flagBuilder(root.add("waypoint-markers")).build();

    /**
     * 将捕获的宿主点写入 conflux 路径点存储（统一归入 {@link ConfluxWaypointManager#GROUP} 组）。
     * 启用时优先于 {@link #waypointMarkers}。
     */
    public final FlagRef waypointMode = flagBuilder(root.add("waypoint-mode"), true).build();

    /**
     * 临时路径点模式：不落盘，且在离开世界、关闭开关或下次进入世界时清空 {@link ConfluxWaypointManager#GROUP} 组。
     */
    public final FlagRef waypointTemp = flagBuilder(root.add("waypoint-temp"), true).build();

    /** 路径点写入器；{@code null} 表示尚未接入 */
    private ConfluxWaypointManager waypointManager;

    /** 路径点写入器重试冷却（tick） */
    private int waypointAttachCooldown;

    /** 路径点写入器接入失败日志去重标记 */
    private boolean waypointAttachWarned;

    /** 宿主 Xaero 路径点捕获器；停用时还原 hooks 并清空缓存 */
    private final WaypointCaptureProbe waypointProbe = new WaypointCaptureProbe();

    /** 标记取样源；{@code null} 表示尚未接入 */
    private ConfluxMarkerSource markerSource;

    /** 标记源重试间隔（tick）：conflux API 在其客户端初始化阶段注册，可能晚于本模块 */
    private int markerAttachCooldown;

    /** 标记源接入失败日志去重标记 */
    private boolean markerAttachWarned;

    /** 已加载区块的边界边缓存：数据在这里按 tick 刷新，绘制在 ConfluxMapScreenMixin 里读 */
    private final LoadedChunkEdgeCache loadedChunkEdges = new LoadedChunkEdgeCache();

    public LoadedChunkEdgeCache loadedChunkEdges() {
        return loadedChunkEdges;
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(ConfluxMapHooks.getLocationMenuOption(), this::onConfluxMenuCollect);
        registerListener(Listener.getPostGameTick(), this::onPostGameTick);
        // 断开连接（含进 reconfiguration）：我们的路径点属于某个存档，不能跨会话留着
        registerListener(Listener.getServerLeavePoint(), this::onServerLeave);
        // 界面初始化之后：按开关决定要不要往 conflux 的全屏地图里挂聊天输入框
        registerListener(Listener.getPostInitializeScreen(), this::onScreenSetup);
    }

    /** 模块关闭时立即清理旅行点、路径点写入器、标记源与捕获探针 */
    @Override
    public void onDisableModule() {
        super.onDisableModule();
        ConfluxTravelWaypointSyncHolder.removeNow();
        detachWaypointWriter();
        detachMarkers();
        waypointProbe.uninstall();
    }

    @Override
    public void unregisterAll() {
        super.unregisterAll();
        loadedChunkEdges.clear();
        ConfluxTravelWaypointSyncHolder.removeNow();
        detachWaypointWriter();
        detachMarkers();
        waypointProbe.uninstall();
    }

    /**
     * 离开服务器或进入配置阶段时清理旅行点，并在临时模式下尝试清空 {@code SFH} 组。
     * conflux 可能先于本监听清空会话存储，残留由下次进入世界时的启动清扫兜底。
     */
    public void onServerLeave(Event<Void> event) {
        ConfluxTravelWaypointSyncHolder.removeNow();
        if (waypointManager != null && waypointTemp.get()) {
            waypointManager.clearGroup();
        }
    }

    /**
     * 全屏地图初始化后按开关附加宿主聊天输入框；若 {@code InGuiChatBox#enableOther} 已启用则跳过。
     * 捕获全部异常以防影响地图界面打开。
     */
    public void onScreenSetup(Event<Screen> event) {
        if (!addChatInGuiMap.get()) {
            return;
        }
        try {
            Screen screen = event.context;
            if (!ConfluxMapHooks.isMapScreen(screen)) {
                return;
            }
            InGuiChatBox chatBox = InGuiChatBox.INSTANCE;
            if (chatBox == null || chatBox.enableOther.get()) {
                return;
            }
            HostScreens.addChild(screen, chatBox.createDefaultInputWidget());
        } catch (Throwable e) {
            Debug.getLogger().warn("[ConfluxMapHelper] could not add the chat input to the conflux map screen", e);
        }
    }

    /**
     * 每客户端 tick 同步捕获探针、路径点/标记源、旅行目标及已加载区块边界缓存。
     * {@code mc.level == null} 时提前返回，避免区块迭代器解引用空世界。
     */
    public void onPostGameTick(Event<LocalPlayer> event) {
        // 探针为日志/标记/路径点共用数据源，须在 loadedChunkRender 提前返回前维护；
        // 路径点模式仅在 conflux 可用时启用探针，避免无 conflux 时抢占 Xaero 路径点
        boolean wantCapture = waypointCapture.get()
                || waypointMarkers.get()
                || (waypointMode.get() && ConfluxMapHooks.getInstance().isEnabled());
        if (wantCapture) {
            waypointProbe.install();
        } else {
            detachMarkers();
            waypointProbe.uninstall();
        }
        // 汇总日志仅由 waypointCapture 开关控制
        waypointProbe.tick(waypointCapture.get());
        syncWaypointWriter();
        syncMarkers();
        syncTravelWaypoint();
        if (!loadedChunkRender.get()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) {
            return;
        }
        try {
            loadedChunkEdges.update(PluginHosts.context().world().chunks(false));
        } catch (Throwable ignored) {
            // 切换世界瞬间区块存储可能正在替换，跳过当前 tick
        }
    }

    /** API 尚未就绪时的重试间隔（40 tick ≈ 2 秒） */
    private static final int MARKER_ATTACH_RETRY_TICKS = 40;

    /** 按需接入 conflux 标记取样源；API 尚未注册时按冷却重试。 */
    private void syncMarkers() {
        if (!waypointMarkers.get() || waypointMode.get() || !ConfluxMapHooks.getInstance().isEnabled()) {
            // conflux 不可用时不触发标记类加载，避免反复 NoClassDefFoundError
            detachMarkers();
            return;
        }
        if (markerSource != null) {
            return;
        }
        if (markerAttachCooldown > 0) {
            --markerAttachCooldown;
            return;
        }
        markerAttachCooldown = MARKER_ATTACH_RETRY_TICKS;
        try {
            markerSource = ConfluxMarkerSource.create(waypointProbe);
            markerAttachWarned = false;
            Debug.getLogger().info("[ConfluxMapHelper] conflux markers attached: the SFH points now show on the conflux map");
        } catch (Throwable e) {
            if (!markerAttachWarned) {
                markerAttachWarned = true;
                Debug.getLogger().debug("[ConfluxMapHelper] conflux markers are not available yet", e);
            }
        }
    }

    /** 按需接入路径点写入器，并同步落盘过滤开关。 */
    private void syncWaypointWriter() {
        // 仅在临时路径点模式下过滤落盘，关闭后允许作为普通路径点保留
        SfhWaypointPersistence.setFiltering(waypointMode.get() && waypointTemp.get());
        if (!waypointMode.get() || !ConfluxMapHooks.getInstance().isEnabled()) {
            detachWaypointWriter();
            return;
        }
        if (waypointManager != null) {
            waypointManager.sync(waypointTemp.get());
            return;
        }
        if (waypointAttachCooldown > 0) {
            --waypointAttachCooldown;
            return;
        }
        waypointAttachCooldown = MARKER_ATTACH_RETRY_TICKS;
        try {
            // 启动清扫在 manager.sync() 等待 store 就绪后执行，避免刚接入时漏扫
            ConfluxWaypointManager manager = ConfluxWaypointManager.create(waypointProbe);
            waypointManager = manager;
            waypointAttachWarned = false;
            Debug.getLogger().info("[ConfluxMapHelper] conflux waypoint writer attached, group="
                    + ConfluxWaypointManager.GROUP + " temporary=" + waypointTemp.get());
        } catch (Throwable e) {
            if (!waypointAttachWarned) {
                waypointAttachWarned = true;
                Debug.getLogger().debug("[ConfluxMapHelper] conflux waypoint writer is not available yet", e);
            }
        }
    }

    /** 摘下写入器；「临时」开着时把整组删掉，否则留着让玩家自己管 */
    private void detachWaypointWriter() {
        if (waypointManager == null) {
            return;
        }
        if (waypointTemp.get()) {
            waypointManager.clearGroup();
        }
        waypointManager = null;
        waypointAttachCooldown = 0;
        Debug.getLogger().info("[ConfluxMapHelper] conflux waypoint writer detached");
    }

    /** 摘下标记源：conflux 会在调用线程上重建一次快照，所以关掉之后点会立刻消失 */
    private void detachMarkers() {
        if (markerSource == null) {
            return;
        }
        markerSource.close();
        markerSource = null;
        markerAttachCooldown = 0;
        Debug.getLogger().info("[ConfluxMapHelper] conflux markers detached");
    }

    /**
     * 每 tick 将当前旅行目标同步至 conflux 路径点（无目标时传 {@code null} 以移除）。
     * 不在世界时跳过，断线清理由 {@link #onServerLeave(Event)} 处理。
     */
    private void syncTravelWaypoint() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) {
            return;
        }
        ConfluxTravelWaypointSyncHolder.tick(travelGoalSync.get(), currentTravelTarget(), currentDimensionId());
    }

    /** 返回当前维度的完整标识（{@code namespace:path}），与 conflux {@code DimensionId#toString()} 一致。 */
    private static String currentDimensionId() {
        try {
            Minecraft mc = Minecraft.getInstance();
            return mc == null || mc.level == null
                    ? null
                    : mc.level.dimension().identifier().toString();
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 是否应在覆盖层绘制旅行目标标记。
     * 仅当旅行目标已成功写入 conflux 路径点并存活时隐藏覆盖层标记，避免重复显示。
     */
    public boolean shouldDrawTravelMarker() {
        return !ConfluxTravelWaypointSyncHolder.shouldHideOwnMarker();
    }

    /** 获取当前旅行目标坐标；无任务或不可用时返回 {@code null}。 */
    public Vec3 currentTravelTarget() {
        try {
            return PluginHosts.context().travel().currentFlyingTarget();
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 与 {@code XaeroHelper} 的右键菜单完全一致的占位符说明 */
    private static final Map<String, Object> formatMap = ImmutableMap.<String, Object>builder()
            .put("pos", Component.translatable("message.module.conflux-map-helper.right-click-command.pos"))
            .put("pos_str", Component.translatable("message.module.conflux-map-helper.right-click-command.pos_str"))
            .put("x", Component.translatable("message.module.conflux-map-helper.right-click-command.pos_x"))
            .put("y", Component.translatable("message.module.conflux-map-helper.right-click-command.pos_y"))
            .put("z", Component.translatable("message.module.conflux-map-helper.right-click-command.pos_z"))
            .build();

    private static String formatPosition(ConfluxMenuTarget target) {
        return "%d %d %d".formatted(target.x(), target.y(), target.z());
    }

    public void onConfluxMenuCollect(Event<ArrayList<ConfluxMenuContext>> event) {
        if (!ConfluxMapHooks.getInstance().isEnabled()) {
            return;
        }
        ConfluxMenuTarget target = event.getArgs(0);
        if (target == null) {
            return;
        }
        Map<String, String> map = ImmutableMap.<String, String>builder()
                .put("world", target.worldPath())
                .put("pos", formatPosition(target))
                .put("pos_str", "%d,%d,%d".formatted(target.x(), target.y(), target.z()))
                .put("x", String.valueOf(target.x()))
                .put("y", String.valueOf(target.y()))
                .put("z", String.valueOf(target.z()))
                .build();
        // 固定条目放在最前，避免排在用户自定义指令后被 MAX_ENTRIES 截断
        ConfluxStructureTarget structure = target.structure();
        if (structure != null) {
            boolean completed = ConfluxCompletedStructures.isCompleted(structure);
            String markKey = completed
                    ? "message.module.conflux-map-helper.right-click-command.structure-unmark-done"
                    : "message.module.conflux-map-helper.right-click-command.structure-mark-done";
            String markName = ChatUtils.textToPlainString(Component.translatable(markKey));
            event.context.add(new ConfluxMenuContext(markName, (clicked) -> {
                ConfluxStructureTarget clickedStructure = clicked != null && clicked.structure() != null
                        ? clicked.structure()
                        : structure;
                ConfluxCompletedStructures.toggleCompleted(clickedStructure);
            }));
        }
        if (enableTravelCommand.get()) {
            String travelName = ChatUtils.textToPlainString(Component.translatable(
                    "message.module.conflux-map-helper.right-click-command.travel",
                    Component.translatable("message.module.conflux-map-helper.right-click-command.pos")));
            event.context.add(new ConfluxMenuContext(travelName, (clicked) -> {
                PluginHosts.context().chat().say("/!!travel to " + formatPosition(clicked), false);
            }));
        }
        if (enableRightClickCommand.get()) {
            for (var format : rightClickCommand.get().list()) {
                String name = ChatUtils.textToPlainString(Component.translatable(
                        "message.module.conflux-map-helper.right-click-command.command", format.formatText(formatMap)));
                event.context.add(new ConfluxMenuContext(name, (clicked) -> {
                    String formatted = format.format(map);
                    PluginHosts.context().chat().say(formatted, false);
                }));
            }
            for (var format : rightClickSuggest.get().list()) {
                String name = ChatUtils.textToPlainString(Component.translatable(
                        "message.module.conflux-map-helper.right-click-command.suggest", format.formatText(formatMap)));
                event.context.add(new ConfluxMenuContext(name, (clicked) -> {
                    String formatted = format.format(map);
                    ScreenUtils.openChatScreen(formatted);
                }));
            }
        }
        if (enableCopyCoords.get()) {
            String name = ChatUtils.textToPlainString(
                    Component.translatable("message.module.conflux-map-helper.right-click-command.copy-coords"));
            event.context.add(new ConfluxMenuContext(name, (clicked) -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc != null && mc.keyboardHandler != null) {
                    mc.keyboardHandler.setClipboard(formatPosition(clicked));
                }
            }));
        }
    }

    @Override
    public void addCustomWidgets(
            Consumer<DrawableWidget> acceptor, int dx, int dy, int dblank, ElementFactory factory) {
        super.addCustomWidgets(acceptor, dx, dy, dblank, factory);
        acceptor.accept(createTitle(
                ConfluxMapHooks.getInstance().isEnabled()
                        ? "widget.conflux-map-helper.conflux-map-enable"
                        : "widget.conflux-map-helper.conflux-map-not-support",
                0,
                dblank,
                dx,
                dy));
    }
}
