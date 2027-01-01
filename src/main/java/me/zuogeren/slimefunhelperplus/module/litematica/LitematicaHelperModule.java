package me.zuogeren.slimefunhelperplus.module.litematica;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.RenderListener;
import me.matl114.events.impl.Render3D;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.hacks.utils.RenderUtils;
import me.matl114.managers.Configs;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.Debug;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.config.PluginConfig;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchTravelMode;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchWhitelistStore;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.LitematicaHelperCommand;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.QuickShulkerMode;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.WarehouseCraftPlanner;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.RestockRuntime;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.ScanTravelMode;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialBuyScreen;
import me.zuogeren.slimefunhelperplus.util.ContainerTaskCoordinator;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import me.zuogeren.slimefunhelperplus.util.craft.CraftStep;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 投影助手（LitematicaHelper）：统一托管自动收集（{@code fetch}，基于宿主 {@code ChestHistory} 与选区白名单）、
 * 打印远程补货（{@code restock}，需 {@code litematica-printer}）与投影商店补全（{@code shop}，串联
 * {@link LitematicaMaterialBuyScreen}）三大子功能。
 */
public final class LitematicaHelperModule extends BaseModule {
    public static LitematicaHelperModule INSTANCE;

    private static final Config CONFIG = PluginConfig.get();

    public final ModulePath root = makePath(CONFIG, "litematica-helper");

    public final FlagRef enable = flagBuilder(root.addEnable()).defaultValue(false).build();

    public final KeyBindRef hotkey = moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable())
            .build();

    // ==================== 折叠分类：自动收集 ====================

    public final ModulePath fetchSection = root.add("fetch");

    public final KeyBindRef fetchAddSelectionHotkey = hotkey(
                    fetchSection.add("add-selection-hotkey"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler((BooleanSupplier) this::onAddSelectionHotkey))
            .build();

    public final KeyBindRef fetchScanWhitelistHotkey = hotkey(
                    fetchSection.add("scan-whitelist-hotkey"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler((BooleanSupplier) this::onScanHotkey))
            .build();

    public final KeyBindRef fetchStartStopHotkey = hotkey(
                    fetchSection.add("start-stop-hotkey"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler((BooleanSupplier) this::onStartStopHotkey))
            .build();

    public final IntRef fetchDefaultRadius = intBuilder(fetchSection.add("default-fetch-radius"))
            .defaultValue(64)
            .validator(Configs.intRange(0, 1024))
            .build();

    public final EnumRef<FetchTravelMode> fetchTravelMode = builder(
                    fetchSection.add("travel-mode"), FetchTravelMode.class)
            .defaultValue(FetchTravelMode.BARITONE)
            .build();

    public final IntRef fetchMaxTeleportDistance = intBuilder(fetchSection.add("max-teleport-distance"))
            .defaultValue(190)
            .validator(Configs.intRange(8, 200))
            .build();

    public final FlagRef fetchShulkerBoxes = flagBuilder(fetchSection.add("fetch-shulker-boxes"))
            .defaultValue(true)
            .build();

    public final FlagRef fetchUnpackShulkerBoxes = flagBuilder(fetchSection.add("unpack-shulker-boxes"))
            .defaultValue(true)
            .build();

    public final FlagRef fetchAutoCraft = flagBuilder(fetchSection.add("auto-craft"))
            .defaultValue(true)
            .build();

    public final FlagRef fetchOpenShopOnShortfall = flagBuilder(fetchSection.add("open-shop-on-shortfall"))
            .defaultValue(false)
            .build();

    public final FlagRef fetchAutoPackEmptyShulker = flagBuilder(fetchSection.add("auto-pack-empty-shulker"))
            .defaultValue(true)
            .build();

    public final FlagRef fetchAutoFindShulkerMaterials = flagBuilder(
                    fetchSection.add("auto-find-shulker-materials"))
            .defaultValue(true)
            .build();

    public final FlagRef fetchShulkerOnDemand = flagBuilder(fetchSection.add("shulker-on-demand"))
            .defaultValue(true)
            .build();

    public final FlagRef fetchDumpEnabled = flagBuilder(fetchSection.add("dump-enabled"))
            .defaultValue(false)
            .build();

    public final KeyBindRef fetchSetDumpChestHotkey = hotkey(
                    fetchSection.add("set-dump-chest-hotkey"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler((BooleanSupplier) this::onSetDumpChestHotkey))
            .build();

    public final KeyBindRef fetchClearDumpChestHotkey = hotkey(
                    fetchSection.add("clear-dump-chest-hotkey"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler((BooleanSupplier) this::onClearDumpChestHotkey))
            .build();

    public final FlagRef fetchStashInventoryInDump = flagBuilder(fetchSection.add("stash-inventory-in-dump"))
            .defaultValue(false)
            .build();

    public final FlagRef fetchQuickShulkerEnabled = flagBuilder(fetchSection.add("quick-shulker-enabled"))
            .defaultValue(false)
            .build();

    public final EnumRef<QuickShulkerMode> fetchQuickShulkerMode = builder(
                    fetchSection.add("quick-shulker-mode"), QuickShulkerMode.class)
            .defaultValue(QuickShulkerMode.CLICK_SLOT)
            .build();

    public final IntRef fetchReserveEmptySlots = intBuilder(fetchSection.add("reserve-empty-slots"))
            .defaultValue(2)
            .validator(Configs.intRange(0, 9))
            .build();

    public final FlagRef fetchHighlightWhitelist = flagBuilder(fetchSection.add("highlight-whitelist"))
            .defaultValue(false)
            .build();

    public final IntRef fetchResponseTimeoutTicks = intBuilder(fetchSection.add("response-timeout-ticks"))
            .defaultValue(40)
            .validator(Configs.intRange(10, 200))
            .build();

    public final IntRef fetchClickDelayTicks = intBuilder(fetchSection.add("click-delay-ticks"))
            .defaultValue(1)
            .validator(Configs.intRange(0, 10))
            .build();

    public final IntRef fetchPackDelayTicks = intBuilder(fetchSection.add("pack-delay-ticks"))
            .defaultValue(1)
            .validator(Configs.intRange(0, 10))
            .build();

    // ==================== 折叠分类：投影商店补全 ====================

    public final ModulePath shopSection = root.add("shop");

    public final KeyBindRef shopOpenBuyScreenHotkey = hotkey(
                    shopSection.add("open-buy-screen-hotkey"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler((BooleanSupplier) this::onOpenShopBuyHotkey))
            .build();

    public final FlagRef shopOnlyMissingDefault = flagBuilder(shopSection.add("only-missing-default"))
            .defaultValue(false)
            .build();

    // ==================== 折叠分类：打印远程补货（仅安装打印机时构建） ====================

    private final boolean printerLoaded;
    @Nullable public final FlagRef restockEnable;
    @Nullable public final IntRef restockMaxStacksPerFetch;
    @Nullable public final IntRef restockReserveEmptySlots;
    @Nullable public final IntRef restockMaxTeleportDistance;
    @Nullable public final IntRef restockRetryCooldownSeconds;
    @Nullable public final IntRef restockResponseTimeoutTicks;
    @Nullable public final FlagRef restockFetchShulkerBoxes;
    @Nullable public final FlagRef restockSwapWithLruOnFull;
    @Nullable public final FlagRef restockDynamicRenderLayerFetch;
    @Nullable public final FlagRef restockLockCameraOnRestock;
    @Nullable public final EnumRef<ScanTravelMode> restockScanTravelMode;
    @Nullable public final FlagRef restockRescanCachedContainers;
    @Nullable public final KeyBindRef restockScanSelectionHotkey;
    @Nullable public final KeyBindRef restockClearCacheHotkey;

    private static final int WHITELIST_PRUNE_INTERVAL_TICKS = 20;
    private static final Color COLOR_TARGET_FILL = new Color(60, 210, 255, 55);
    private static final Color COLOR_TARGET_OUTLINE = new Color(70, 220, 255, 235);
    private static final Color COLOR_RECORDED_OUTLINE = new Color(80, 225, 130, 175);
    private static final Color COLOR_UNRECORDED_OUTLINE = new Color(255, 165, 40, 210);
    private static final Color COLOR_DUMP_FILL = new Color(200, 90, 255, 45);
    private static final Color COLOR_DUMP_OUTLINE = new Color(215, 105, 255, 235);

    private final FetchWhitelistStore whitelist = new FetchWhitelistStore();
    private final MaterialFetchEngine fetchEngine = new MaterialFetchEngine(this);
    @Nullable private final RestockRuntime restockRuntime;
    private int whitelistPruneCooldown = 0;

    public LitematicaHelperModule() {
        super("LitematicaHelper");
        INSTANCE = this;
        bindFlag(enable);
        this.printerLoaded = FabricLoader.getInstance().isModLoaded("litematica-printer");
        if (this.printerLoaded) {
            ModulePath restockSection = root.add("restock");
            this.restockEnable = flagBuilder(restockSection.add("enable")).defaultValue(false).build();
            this.restockMaxStacksPerFetch = intBuilder(restockSection.add("max-stacks-per-fetch"))
                    .defaultValue(1)
                    .validator(Configs.intRange(1, 9))
                    .build();
            this.restockReserveEmptySlots = intBuilder(restockSection.add("reserve-empty-slots"))
                    .defaultValue(1)
                    .validator(Configs.intRange(0, 9))
                    .build();
            this.restockMaxTeleportDistance = intBuilder(restockSection.add("max-teleport-distance"))
                    .defaultValue(190)
                    .validator(Configs.intRange(8, 200))
                    .build();
            this.restockRetryCooldownSeconds = intBuilder(restockSection.add("retry-cooldown-seconds"))
                    .defaultValue(10)
                    .validator(Configs.intRange(1, 120))
                    .build();
            this.restockResponseTimeoutTicks = intBuilder(restockSection.add("response-timeout-ticks"))
                    .defaultValue(30)
                    .validator(Configs.intRange(5, 100))
                    .build();
            this.restockFetchShulkerBoxes = flagBuilder(restockSection.add("fetch-shulker-boxes"))
                    .defaultValue(true)
                    .build();
            this.restockSwapWithLruOnFull = flagBuilder(restockSection.add("swap-with-lru-on-full"))
                    .defaultValue(true)
                    .build();
            this.restockDynamicRenderLayerFetch = flagBuilder(restockSection.add("dynamic-render-layer-fetch"))
                    .defaultValue(true)
                    .build();
            this.restockLockCameraOnRestock = flagBuilder(restockSection.add("lock-camera-on-restock"))
                    .defaultValue(true)
                    .build();
            this.restockScanTravelMode = builder(restockSection.add("scan-travel-mode"), ScanTravelMode.class)
                    .defaultValue(ScanTravelMode.BARITONE)
                    .build();
            this.restockRescanCachedContainers = flagBuilder(restockSection.add("rescan-cached-containers"))
                    .defaultValue(false)
                    .build();
            this.restockScanSelectionHotkey = hotkey(restockSection.add("scan-selection-hotkey"), new MultiKeyBind())
                    .registerHotkey(HotKeyUtils.wrapAsHandler((BooleanSupplier) this::onRestockScanHotkey))
                    .build();
            this.restockClearCacheHotkey = hotkey(restockSection.add("clear-cache-hotkey"), new MultiKeyBind())
                    .registerHotkey(HotKeyUtils.wrapAsHandler((BooleanSupplier) this::onRestockClearCacheHotkey))
                    .build();
            this.restockRuntime = new RestockRuntime(this);
        } else {
            this.restockEnable = null;
            this.restockMaxStacksPerFetch = null;
            this.restockReserveEmptySlots = null;
            this.restockMaxTeleportDistance = null;
            this.restockRetryCooldownSeconds = null;
            this.restockResponseTimeoutTicks = null;
            this.restockFetchShulkerBoxes = null;
            this.restockSwapWithLruOnFull = null;
            this.restockDynamicRenderLayerFetch = null;
            this.restockLockCameraOnRestock = null;
            this.restockScanTravelMode = null;
            this.restockRescanCachedContainers = null;
            this.restockScanSelectionHotkey = null;
            this.restockClearCacheHotkey = null;
            this.restockRuntime = null;
        }
    }

    public boolean isPrinterLoaded() {
        return printerLoaded;
    }

    public FetchWhitelistStore getWhitelist() {
        return whitelist;
    }

    public MaterialFetchEngine getFetchEngine() {
        return fetchEngine;
    }

    @Nullable
    public RestockRuntime getRestockRuntime() {
        return restockRuntime;
    }

    public boolean isRestockActive() {
        return isActive() && restockEnable != null && restockEnable.get() && restockRuntime != null;
    }

    public boolean isAnyContainerTaskBusy() {
        if (fetchEngine.isRunning()) {
            return true;
        }
        return restockRuntime != null && restockRuntime.isBusy();
    }

    public boolean ensureEnabledWithHint() {
        if (isActive()) {
            return true;
        }
        Debug.chat("§e[LitematicaHelper] 模块尚未启用，请先开启投影助手或执行 /!!toggle LitematicaHelper");
        return false;
    }

    public void addCurrentSelectionToWhitelist() {
        Minecraft mc = Minecraft.getInstance();
        FetchWhitelistStore.AddResult res = whitelist.addSelection(mc);
        if (res.added() == 0 && res.alreadyPresent() == 0) {
            Debug.chat("§e[LitematicaHelper] 当前 Litematica 木棍选区内未找到已加载容器");
            return;
        }
        String extra = res.unrecordedInDim() > 0
                ? String.format("，其中 §e%d§a 个尚未被 ChestHistory 记录（可用 /!!lh scan 或面板一键扫描）", res.unrecordedInDim())
                : "，全部已记录在 ChestHistory 中";
        Debug.chat(String.format(
                "§a[LitematicaHelper] 新增白名单 %d 个（已存在 %d 个，当前维度共 %d 个）%s",
                res.added(), res.alreadyPresent(), res.totalInDim(), extra));
    }

    @Nullable
    public MaterialListBase resolveCurrentMaterialList() {
        try {
            SchematicPlacement placement = DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement();
            MaterialListBase list = placement != null ? placement.getMaterialList() : null;
            if (list == null) {
                list = DataManager.getMaterialList();
            }
            return list;
        } catch (Throwable ignored) {
            return null;
        }
    }

    public boolean startFetchForSelectedSchematic(double radius) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return false;
        }
        MaterialListBase list = resolveCurrentMaterialList();
        if (list == null) {
            Debug.chat("§e[LitematicaHelper] 当前没有可用的投影材料列表，请先选中投影或打开一次材料列表界面");
            return false;
        }
        try {
            whitelist.pruneLoadedContainers(mc);
            ContainerPosition dumpChest =
                    fetchDumpEnabled.get() ? whitelist.getDumpChest(mc.level.dimension()) : null;
            java.util.Set<ContainerPosition> excluded =
                    dumpChest != null ? java.util.Set.of(dumpChest) : null;
            FetchInventoryIndex.PlanSnapshot snapshot = FetchInventoryIndex.buildPlan(
                    mc,
                    whitelist,
                    list,
                    mc.player.position(),
                    radius,
                    fetchShulkerBoxes.get(),
                    fetchAutoCraft.get(),
                    excluded);
            List<MaterialFetchEngine.FetchGoalRequest> requests = new ArrayList<>();
            List<CraftStep> craftSteps = new ArrayList<>();
            boolean hasMissing = false;
            for (FetchInventoryIndex.PlanRow row : snapshot.rows()) {
                if (row.kind == FetchInventoryIndex.PlanRowKind.DIRECT_FETCH && row.fetchAmount > 0) {
                    requests.add(new MaterialFetchEngine.FetchGoalRequest(
                            row.cacheKey, row.sample, row.displayName, row.fetchAmount));
                } else if (row.kind == FetchInventoryIndex.PlanRowKind.CRAFT_FROM_WAREHOUSE
                        && row.craftPlan != null
                        && row.craftPlan.fullyCovered()) {
                    for (WarehouseCraftPlanner.RawNeed raw : row.craftPlan.rawNeeds()) {
                        requests.add(new MaterialFetchEngine.FetchGoalRequest(
                                raw.cacheKey(),
                                raw.sample(),
                                ItemMatchUtils.displayLabel(
                                        raw.sample()),
                                raw.count()));
                    }
                    craftSteps.addAll(row.craftPlan.steps());
                } else if (row.kind == FetchInventoryIndex.PlanRowKind.MISSING) {
                    hasMissing = true;
                }
            }
            List<MaterialFetchEngine.FetchGoalRequest> prepReqs = List.of();
            java.util.Map<String, Integer> prepReserved = java.util.Map.of();
            java.util.Map<String, Integer> schematicShulkerReserved = java.util.Map.of();
            if (!requests.isEmpty() || !craftSteps.isEmpty()) {
                int emptyBoxes = ShulkerBoxUtils
                        .countEmptyShulkerBoxes(mc);
                FetchInventoryIndex.ShulkerPrepResult prep = FetchInventoryIndex.computeShulkerPrep(
                        mc,
                        list,
                        snapshot.rows(),
                        snapshot.warehouseCounts(),
                        snapshot.warehouseEmptyShulkers(),
                        emptyBoxes,
                        null,
                        fetchAutoFindShulkerMaterials.get());
                schematicShulkerReserved = prep.invSchematicShulkerReserved();
                if (fetchAutoPackEmptyShulker.get()
                        && !fetchShulkerOnDemand.get()
                        && prep.totalAutoSuppliedBoxes() > 0) {
                    prepReqs = prep.allPrepFetchRequests();
                    prepReserved = prep.reservedCounts();
                }
            }
            return fetchEngine.startFetch(
                    requests,
                    craftSteps,
                    hasMissing,
                    list,
                    radius,
                    prepReqs,
                    prepReserved,
                    schematicShulkerReserved);
        } catch (Throwable t) {
            Debug.chat("§c[LitematicaHelper] 读取选中投影材料失败：" + t.getMessage());
            return false;
        }
    }

    public boolean openShopBuyScreenForSelectedSchematic() {
        MaterialListBase list = resolveCurrentMaterialList();
        if (list == null) {
            Debug.chat("§e[LitematicaHelper] 当前没有可用的投影材料列表，请先选中投影或打开一次材料列表界面");
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        HostScreens.set(mc, new LitematicaMaterialBuyScreen(HostScreens.current(mc), list));
        return true;
    }

    private boolean onAddSelectionHotkey() {
        if (HostScreens.current() != null || !ensureEnabledWithHint()) {
            return false;
        }
        addCurrentSelectionToWhitelist();
        return true;
    }

    private boolean onScanHotkey() {
        if (HostScreens.current() != null || !ensureEnabledWithHint()) {
            return false;
        }
        if (fetchEngine.isRunning()) {
            fetchEngine.stop("已通过快捷键停止扫描");
            return true;
        }
        return fetchEngine.startScan(fetchDefaultRadius.get(), false);
    }

    private boolean onStartStopHotkey() {
        if (HostScreens.current() != null || !ensureEnabledWithHint()) {
            return false;
        }
        if (fetchEngine.isRunning()) {
            fetchEngine.stop("已通过快捷键停止任务");
            return true;
        }
        if (fetchEngine.isPausedFull()) {
            return fetchEngine.resumeFromPause();
        }
        return startFetchForSelectedSchematic(fetchDefaultRadius.get());
    }

    public boolean setDumpChestFromCrosshair() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.hitResult instanceof BlockHitResult hit)) {
            Debug.chat("§e[LitematicaHelper] 请先准星对准一个容器方块再设置卸货容器");
            return false;
        }
        BlockPos pos = hit.getBlockPos();
        BlockEntity be = mc.level.getBlockEntity(pos);
        if (!(be instanceof ChestBlockEntity
                || be instanceof BarrelBlockEntity
                || be instanceof ShulkerBoxBlockEntity
                || be instanceof DispenserBlockEntity
                || be instanceof HopperBlockEntity)) {
            Debug.chat("§e[LitematicaHelper] 准星目标不是可存取的容器：" + pos.toShortString());
            return false;
        }
        ContainerPosition resolved = ContainerPosition.resolve(mc.level, pos);
        whitelist.setDumpChest(resolved);
        Debug.chat("§a[LitematicaHelper] 已设置当前维度卸货容器：" + pos.toShortString());
        return true;
    }

    public boolean clearDumpChest() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return false;
        }
        if (whitelist.clearDumpChest(mc.level.dimension())) {
            Debug.chat("§a[LitematicaHelper] 已清除当前维度的卸货容器");
            return true;
        }
        Debug.chat("§e[LitematicaHelper] 当前维度未设置卸货容器");
        return false;
    }

    private boolean onSetDumpChestHotkey() {
        if (HostScreens.current() != null || !ensureEnabledWithHint()) {
            return false;
        }
        return setDumpChestFromCrosshair();
    }

    private boolean onClearDumpChestHotkey() {
        if (HostScreens.current() != null || !ensureEnabledWithHint()) {
            return false;
        }
        return clearDumpChest();
    }

    private boolean onOpenShopBuyHotkey() {
        if (HostScreens.current() != null || !ensureEnabledWithHint()) {
            return false;
        }
        return openShopBuyScreenForSelectedSchematic();
    }

    private boolean onRestockScanHotkey() {
        if (HostScreens.current() != null || restockRuntime == null) {
            return false;
        }
        return restockRuntime.toggleScan();
    }

    private boolean onRestockClearCacheHotkey() {
        if (HostScreens.current() != null || restockRuntime == null) {
            return false;
        }
        return restockRuntime.clearDimensionCache();
    }

    @Override
    public void registerAll() {
        super.registerAll();
        ContainerTaskCoordinator.register("litematica_helper", this::isAnyContainerTaskBusy);
        registerListener(
                Listener.getPreSetScreen(),
                event -> {
                    fetchEngine.onPreSetScreen(event);
                    if (restockRuntime != null) {
                        restockRuntime.onPreSetScreen(event);
                    }
                },
                Integer.MIN_VALUE);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundOpenScreenPacket.class),
                event -> {
                    fetchEngine.onOpenScreenPacket(event);
                    if (restockRuntime != null) {
                        restockRuntime.onOpenScreenPacket(event);
                    }
                });
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundContainerSetContentPacket.class),
                event -> {
                    fetchEngine.onSetContentPacket(event);
                    if (restockRuntime != null) {
                        restockRuntime.onSetContentPacket(event);
                    }
                });
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundContainerSetSlotPacket.class),
                fetchEngine::onSetSlotPacket);
        registerListener(
                Listener.getPostOpenHandledScreen(),
                event -> {
                    if (restockRuntime != null) {
                        restockRuntime.onManualScreenOpened(event.context());
                    }
                });
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundContainerClosePacket.class),
                event -> {
                    fetchEngine.onClosePacket(event);
                    if (restockRuntime != null) {
                        restockRuntime.onClosePacket(event);
                    }
                });
        registerListener(
                Listener.getPreTick(),
                () -> {
                    tickPruneWhitelist();
                    fetchEngine.onPreTick();
                    if (restockRuntime != null) {
                        restockRuntime.onPreTick();
                    }
                });
        registerListener(RenderListener.getRender3DEvent(), this::onRender3D);
        registerListener(
                Listener.getGameJoinPoint(),
                () -> {
                    whitelistPruneCooldown = 0;
                    if (restockRuntime != null) {
                        restockRuntime.onServerJoin();
                    }
                });
        registerListener(
                Listener.getServerLeavePoint(),
                () -> {
                    whitelistPruneCooldown = 0;
                    fetchEngine.onLeaveOrWorldSwitch();
                    if (restockRuntime != null) {
                        restockRuntime.onLeaveOrWorldSwitch();
                    }
                });
        registerListener(
                Listener.getWorldSwitchPoint(),
                () -> {
                    whitelistPruneCooldown = 0;
                    fetchEngine.onLeaveOrWorldSwitch();
                    if (restockRuntime != null) {
                        restockRuntime.onLeaveOrWorldSwitch();
                    }
                });
        registerCommandBootstrap(mainCommand -> {
            mainCommand.getMainCommand().getSubCommands().removeIf(
                    sub -> "litematicahelper".equals(sub.getName())
                            || "lh".equals(sub.getName())
                            || "litefetch".equals(sub.getName())
                            || "lf".equals(sub.getName()));
            LitematicaHelperCommand command = new LitematicaHelperCommand(this);
            mainCommand.registerAsSubCommand("litematicahelper", command);
            mainCommand.registerAsSubCommand("lh", command);
        });
    }

    private void tickPruneWhitelist() {
        if (!isActive()) {
            return;
        }
        if (whitelistPruneCooldown > 0) {
            whitelistPruneCooldown--;
            return;
        }
        whitelistPruneCooldown = WHITELIST_PRUNE_INTERVAL_TICKS;
        whitelist.pruneLoadedContainers(Minecraft.getInstance());
    }

    private void onRender3D(Event<Render3D> event) {
        if (!isActive() || !fetchHighlightWhitelist.get()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            return;
        }
        var stack = event.context().stack();
        BlockPos currentTarget = fetchEngine.getCurrentTargetBlock();
        Vec3 anchor = fetchEngine.getLockedAnchorPos() != null ? fetchEngine.getLockedAnchorPos() : mc.player.position();
        double radius = fetchEngine.getLockedAnchorPos() != null ? fetchEngine.getLockedRadius() : fetchDefaultRadius.get();
        List<ContainerPosition> positions = whitelist.queryInRadius(mc.level.dimension(), anchor, radius);
        for (ContainerPosition pos : positions) {
            if (!FetchWhitelistStore.isPresentOrUnloaded(mc.level, pos)) {
                continue;
            }
            AABB box = pos.getBoundingBox();
            Vec3 from = new Vec3(box.minX, box.minY, box.minZ);
            Vec3 to = new Vec3(box.maxX, box.maxY, box.maxZ);
            boolean isTarget = currentTarget != null && pos.getFirst().getPos().equals(currentTarget);
            if (isTarget) {
                RenderUtils.drawSolidBox(stack, from, to, COLOR_TARGET_FILL);
                RenderUtils.drawOutlinedBox(stack, from, to, COLOR_TARGET_OUTLINE);
            } else if (FetchWhitelistStore.isRecordedInChestHistory(pos)) {
                RenderUtils.drawOutlinedBox(stack, from, to, COLOR_RECORDED_OUTLINE);
            } else {
                RenderUtils.drawOutlinedBox(stack, from, to, COLOR_UNRECORDED_OUTLINE);
            }
        }
        ContainerPosition dumpChest = whitelist.getDumpChest(mc.level.dimension());
        if (dumpChest != null && FetchWhitelistStore.isPresentOrUnloaded(mc.level, dumpChest)) {
            AABB dumpBox = dumpChest.getBoundingBox();
            Vec3 from = new Vec3(dumpBox.minX, dumpBox.minY, dumpBox.minZ);
            Vec3 to = new Vec3(dumpBox.maxX, dumpBox.maxY, dumpBox.maxZ);
            RenderUtils.drawSolidBox(stack, from, to, COLOR_DUMP_FILL);
            RenderUtils.drawOutlinedBox(stack, from, to, COLOR_DUMP_OUTLINE);
        }
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        whitelistPruneCooldown = 0;
        if (fetchEngine.isRunning() || fetchEngine.isPausedFull()) {
            fetchEngine.stop("模块已关闭");
        }
        if (restockRuntime != null) {
            restockRuntime.onModuleDisabled();
        }
    }
}
