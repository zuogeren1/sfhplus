package me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine;

import fi.dy.masa.litematica.materials.MaterialListBase;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.matl114.events.Event;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.modules.inv.ChestHistory;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.matl114.hacks.utils.move.goal.GoalNear;
import me.matl114.hacks.utils.move.goal.IPathGoal;
import me.matl114.utils.Debug;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.litematica.LitematicaHelperModule;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.ContainerSource;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.ItemStock;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.MatchKind;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchTravelMode;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchWhitelistStore;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.QuickShulkerController;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.RemoteContainerOps;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.SelectionChestFinder;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.TeleportRoute;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialBuyScreen;
import me.zuogeren.slimefunhelperplus.util.BaritoneContainerHelper;
import me.zuogeren.slimefunhelperplus.util.BaritonePathGuard;
import me.zuogeren.slimefunhelperplus.util.ChatProgressBar;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import me.zuogeren.slimefunhelperplus.util.craft.CraftStep;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 投影助手核心状态机总控：负责对外生命周期入口、发包监听、白名单容器扫描、
 * 锁定起点半径内取货调度与收尾流程协调；具体装箱、卸货/暂存、递归合成与箱内潜影盒拆取
 * 由同包下的专职控制器承担。
 */
public final class MaterialFetchEngine {
    static final double BARITONE_CONTAINER_REACH_SQR = 20.25D;
    private static final double BARITONE_CONTAINER_GOAL_RADIUS = 2.0D;
    private static final int WITHDRAW_STARTED_UNPACK = Integer.MIN_VALUE;

    public record FetchGoalRequest(String cacheKey, ItemStack sample, String displayName, int amount) {}

    static final class ActiveGoal {
        final String cacheKey;
        final ItemStack sample;
        final String displayName;
        int requested;
        int remaining;
        int collected;

        ActiveGoal(FetchGoalRequest req) {
            this.cacheKey = req.cacheKey();
            this.sample = req.sample().copyWithCount(1);
            this.displayName = req.displayName();
            this.requested = Math.max(0, req.amount());
            this.remaining = this.requested;
            this.collected = 0;
        }
    }

    public enum Mode {
        IDLE,
        SCANNING,
        FETCHING,
        PAUSED_FULL
    }

    enum Phase {
        IDLE,
        PICK_NEXT,
        BARITONE_APPROACH,
        ROUTE_APPROACH,
        OPEN_WAIT_CONTENT,
        WITHDRAW_ITEMS,
        CLOSE_SYNC,
        PACK_START,
        PACK_QS_WAIT_OPEN,
        PACK_PLACE_WAIT,
        PACK_OPEN_WAIT,
        PACK_MOVE_ITEMS,
        PACK_CLOSE_WAIT,
        PACK_QS_POST_CLOSE_SYNC,
        PACK_BREAK_SHULKER,
        PACK_PICKUP_SHULKER,
        PACK_TEMP_DROP_FREE,
        PACK_TEMP_DROP_PICKUP,
        DUMP_BARITONE_APPROACH,
        DUMP_ROUTE_APPROACH,
        DUMP_OPEN_WAIT,
        DUMP_DEPOSIT_ITEMS,
        DUMP_CLOSE_WAIT,
        CRAFT_START,
        CRAFT_OPEN_TABLE_WAIT,
        CRAFT_FILL_STEP,
        CRAFT_WAIT_OUTPUT,
        EXTRACT_QS_WAIT_OPEN,
        EXTRACT_PLACE_WAIT,
        EXTRACT_OPEN_WAIT,
        EXTRACT_MOVE_ITEMS,
        EXTRACT_CLOSE_WAIT,
        EXTRACT_QS_POST_CLOSE_SYNC,
        EXTRACT_BREAK_SHULKER,
        EXTRACT_PICKUP_SHULKER,
        UNPACK_CHEST_CLOSE_WAIT,
        UNPACK_START,
        UNPACK_QS_WAIT_OPEN,
        UNPACK_PLACE_WAIT,
        UNPACK_OPEN_WAIT,
        UNPACK_MOVE_ITEMS,
        UNPACK_CLOSE_WAIT,
        UNPACK_QS_POST_CLOSE_SYNC,
        UNPACK_BREAK_SHULKER,
        UNPACK_PICKUP_SHULKER,
        UNPACK_RETURN_BARITONE,
        UNPACK_RETURN_ROUTE,
        UNPACK_RETURN_OPEN_WAIT,
        UNPACK_RETURN_DEPOSIT,
        UNPACK_RETURN_CLOSE_SYNC,
        STASH_BARITONE_APPROACH,
        STASH_ROUTE_APPROACH,
        STASH_OPEN_WAIT,
        STASH_DEPOSIT_ITEMS,
        STASH_CLOSE_WAIT,
        RESTORE_BARITONE_APPROACH,
        RESTORE_ROUTE_APPROACH,
        RESTORE_OPEN_WAIT,
        RESTORE_TAKE_ITEMS,
        RESTORE_CLOSE_WAIT,
        RETURN_HOME_BARITONE,
        RETURN_HOME_ROUTE,
        PAUSED_FULL
    }

    final Minecraft mc = Minecraft.getInstance();
    final LitematicaHelperModule module;
    private final ChatProgressBar progressBar = new ChatProgressBar("sfhplus:litematica_fetch");
    private final BaritonePathGuard baritoneGuard = new BaritonePathGuard();
    final QuickShulkerController quickShulker = new QuickShulkerController();
    final ChestShulkerUnpackController unpackController = new ChestShulkerUnpackController(this);
    final DumpAndStashController dumpAndStashController = new DumpAndStashController(this);
    final WarehouseCraftController craftController = new WarehouseCraftController(this);
    final ShulkerPackController packController = new ShulkerPackController(this);

    Mode mode = Mode.IDLE;
    Phase phase = Phase.IDLE;

    // 任务开始瞬间锁定的圆心坐标与半径，运行过程中永不跟随玩家移动
    @Nullable
    Vec3 lockedAnchorPos;
    double lockedRadius;

    private final List<ContainerPosition> scanQueue = new ArrayList<>();
    private int scanTotal;
    private int scanDone;
    private int scanSkipped;

    final Map<String, ActiveGoal> goals = new LinkedHashMap<>();
    final Map<String, ActiveGoal> prepGoals = new LinkedHashMap<>();
    final Map<String, Integer> shulkerPrepReserved = new HashMap<>();
    final Map<String, Integer> schematicShulkerReserved = new HashMap<>();
    final Set<ContainerPosition> depletedOrFailed = new HashSet<>();
    final Set<ContainerPosition> failedContainers = new HashSet<>();
    final Set<String> collectedItemKeys = new HashSet<>();
    int packedShulkerCount;
    int depositedShulkerCount;
    int totalCollectedItems;
    int totalCraftedItems;

    // 二期：递归合成与仍缺跳转商店
    boolean craftingReturnAfterPack;
    private boolean hadMissingOnStart;
    @Nullable
    private MaterialListBase sourceMaterialList;

    // 收尾全装箱状态
    boolean finalPackingMode;
    boolean finalPackBlocked;
    int finalPackAttempts;

    @Nullable
    ContainerPosition currentTarget;
    @Nullable
    BlockPos currentTargetBlock;
    @Nullable
    TeleportRoute activeRoute;
    long phaseStartTick;
    long deadlineTick;
    int waitTicksLeft;
    int actionCooldown;
    boolean sawOpenPacket;
    boolean sawContentPacket;
    @Nullable
    Component openedScreenTitle;

    // 潜影盒跨控制器共用同步状态
    @Nullable
    ItemContainerContents qsCloseBeforeContents;
    int qsPostCloseTicksLeft;
    int qsPostCloseElapsed;
    final Set<BlockPos> badPlacePositions = new HashSet<>();
    boolean shulkerBreakStarted;
    int shulkerCountBeforeBreak;
    boolean sawDroppedShulkerEntity;
    int packClosePendingTicks;

    boolean packNeededAfterWithdraw;
    boolean packAfterPrepGoals;

    public MaterialFetchEngine(LitematicaHelperModule module) {
        this.module = module;
    }

    public Mode getMode() {
        return mode;
    }

    public boolean isRunning() {
        return mode == Mode.SCANNING || mode == Mode.FETCHING;
    }

    public boolean isPausedFull() {
        return mode == Mode.PAUSED_FULL;
    }

    @Nullable
    public Vec3 getLockedAnchorPos() {
        return lockedAnchorPos;
    }

    public double getLockedRadius() {
        return lockedRadius;
    }

    @Nullable
    public BlockPos getCurrentTargetBlock() {
        return currentTargetBlock;
    }

    public boolean startScan(double radius, boolean includeRecorded) {
        if (mc.player == null || mc.level == null) {
            return false;
        }
        if (isRunning()) {
            Debug.chat("§e[LitematicaHelper] 当前已有任务正在运行，请先执行 /!!lh stop");
            return false;
        }
        Vec3 anchor = mc.player.position();
        double effectiveRadius = Math.max(0.0D, radius);
        module.getWhitelist().pruneLoadedContainers(mc);
        List<ContainerPosition> targets = module.getWhitelist().collectUnrecorded(
                mc.level.dimension(), anchor, effectiveRadius, includeRecorded);
        boolean includedDumpChest = false;
        if (module.fetchDumpEnabled.get()) {
            ContainerPosition dumpPos = module.getWhitelist().getDumpChest(mc.level.dimension());
            if (dumpPos != null
                    && (effectiveRadius <= 0.0D
                            || dumpPos.getCenterPosition().distanceToSqr(anchor)
                                    <= effectiveRadius * effectiveRadius)
                    && (includeRecorded || !FetchWhitelistStore.isRecordedInChestHistory(dumpPos))) {
                if (!targets.contains(dumpPos)) {
                    targets.add(dumpPos);
                }
                includedDumpChest = true;
            }
        }
        if (targets.isEmpty()) {
            Debug.chat(includeRecorded
                    ? "§e[LitematicaHelper] 当前范围内没有白名单或卸货容器可扫描"
                    : "§a[LitematicaHelper] 当前范围内所有白名单及卸货容器均已记录在 ChestHistory 中");
            return false;
        }
        resetTransientState();
        this.mode = Mode.SCANNING;
        this.lockedAnchorPos = anchor;
        this.lockedRadius = effectiveRadius;
        this.scanQueue.clear();
        this.scanQueue.addAll(targets);
        this.scanTotal = targets.size();
        this.scanDone = 0;
        this.scanSkipped = 0;
        this.phase = Phase.PICK_NEXT;
        Debug.chat(String.format(
                "§b[LitematicaHelper] 开始扫描 %d 个容器%s（锁定起点 %.0f, %.0f, %.0f | 半径 %s）",
                scanTotal,
                includedDumpChest ? "（含卸货容器）" : "",
                anchor.x,
                anchor.y,
                anchor.z,
                formatRadius(lockedRadius)));
        return true;
    }

    public boolean startFetch(List<FetchGoalRequest> requests, double radius) {
        return startFetch(requests, List.of(), false, null, radius);
    }

    public boolean startFetch(
            List<FetchGoalRequest> requests,
            List<CraftStep> craftSteps,
            boolean hasMissing,
            @Nullable MaterialListBase materialList,
            double radius) {
        return startFetch(requests, craftSteps, hasMissing, materialList, radius, List.of(), Map.of());
    }

    public boolean startFetch(
            List<FetchGoalRequest> requests,
            List<CraftStep> craftSteps,
            boolean hasMissing,
            @Nullable MaterialListBase materialList,
            double radius,
            List<FetchGoalRequest> shulkerPrepRequests,
            Map<String, Integer> shulkerPrepReservedCounts) {
        return startFetch(
                requests,
                craftSteps,
                hasMissing,
                materialList,
                radius,
                shulkerPrepRequests,
                shulkerPrepReservedCounts,
                Map.of());
    }

    public boolean startFetch(
            List<FetchGoalRequest> requests,
            List<CraftStep> craftSteps,
            boolean hasMissing,
            @Nullable MaterialListBase materialList,
            double radius,
            List<FetchGoalRequest> shulkerPrepRequests,
            Map<String, Integer> shulkerPrepReservedCounts,
            Map<String, Integer> schematicShulkerReservedCounts) {
        if (mc.player == null || mc.level == null) {
            return false;
        }
        if (isRunning()) {
            Debug.chat("§e[LitematicaHelper] 当前已有任务正在运行，请先执行 /!!lh stop");
            return false;
        }
        Map<String, ActiveGoal> nextGoals = new LinkedHashMap<>();
        for (FetchGoalRequest req : requests) {
            if (req == null || req.cacheKey() == null || req.cacheKey().isEmpty() || req.amount() <= 0) {
                continue;
            }
            ActiveGoal existing = nextGoals.get(req.cacheKey());
            if (existing != null) {
                nextGoals.put(req.cacheKey(), new ActiveGoal(new FetchGoalRequest(
                        req.cacheKey(), req.sample(), req.displayName(), existing.requested + req.amount())));
            } else {
                nextGoals.put(req.cacheKey(), new ActiveGoal(req));
            }
        }
        List<CraftStep> nextSteps = craftSteps == null ? List.of() : craftSteps;
        if (nextGoals.isEmpty() && nextSteps.isEmpty()) {
            if (hasMissing && module.fetchOpenShopOnShortfall.get() && materialList != null) {
                HostScreens.set(mc, new LitematicaMaterialBuyScreen(HostScreens.current(mc), materialList));
                return true;
            }
            Debug.chat("§e[LitematicaHelper] 没有勾选需要收集或合成的材料");
            return false;
        }
        Map<String, ActiveGoal> nextPrepGoals = new LinkedHashMap<>();
        if (shulkerPrepRequests != null) {
            for (FetchGoalRequest req : shulkerPrepRequests) {
                if (req == null || req.cacheKey() == null || req.cacheKey().isEmpty() || req.amount() <= 0) {
                    continue;
                }
                ActiveGoal existing = nextPrepGoals.get(req.cacheKey());
                if (existing != null) {
                    nextPrepGoals.put(req.cacheKey(), new ActiveGoal(new FetchGoalRequest(
                            req.cacheKey(), req.sample(), req.displayName(), existing.requested + req.amount())));
                } else {
                    nextPrepGoals.put(req.cacheKey(), new ActiveGoal(req));
                }
            }
        }
        resetTransientState();
        this.mode = Mode.FETCHING;
        this.lockedAnchorPos = mc.player.position();
        this.lockedRadius = Math.max(0.0D, radius);
        this.goals.clear();
        this.goals.putAll(nextGoals);
        this.prepGoals.clear();
        this.prepGoals.putAll(nextPrepGoals);
        this.shulkerPrepReserved.clear();
        if (shulkerPrepReservedCounts != null) {
            for (Map.Entry<String, Integer> e : shulkerPrepReservedCounts.entrySet()) {
                if (e.getKey() != null && !e.getKey().isEmpty() && e.getValue() != null && e.getValue() > 0) {
                    this.shulkerPrepReserved.put(e.getKey(), e.getValue());
                }
            }
        }
        this.schematicShulkerReserved.clear();
        if (schematicShulkerReservedCounts != null) {
            for (Map.Entry<String, Integer> e : schematicShulkerReservedCounts.entrySet()) {
                if (e.getKey() != null && !e.getKey().isEmpty() && e.getValue() != null && e.getValue() > 0) {
                    this.schematicShulkerReserved.put(e.getKey(), e.getValue());
                }
            }
        }
        this.packAfterPrepGoals = false;
        this.packController.resetForNewFetch();
        this.dumpAndStashController.clearAll();
        this.finalPackingMode = false;
        this.finalPackBlocked = false;
        this.finalPackAttempts = 0;
        this.craftController.resetForNewFetch(nextSteps);
        this.hadMissingOnStart = hasMissing;
        this.sourceMaterialList = materialList;
        this.depletedOrFailed.clear();
        this.failedContainers.clear();
        this.collectedItemKeys.clear();
        this.packedShulkerCount = 0;
        this.depositedShulkerCount = 0;
        this.totalCollectedItems = 0;
        this.totalCraftedItems = 0;
        this.phase = (nextGoals.isEmpty() && nextPrepGoals.isEmpty()) ? Phase.CRAFT_START : Phase.PICK_NEXT;
        if (module.fetchStashInventoryInDump.get()) {
            ContainerPosition dumpPos = module.getWhitelist().getDumpChest(mc.level.dimension());
            if (dumpPos == null || !SelectionChestFinder.isValidOpenableContainer(mc, dumpPos)) {
                Debug.chat("§e[LitematicaHelper] 已开启「开始前暂存背包到卸货箱」，但当前维度未设置可用卸货容器，本次跳过暂存");
            } else if (FetchInventoryHelper.hasAnyItemInMainInv(mc)) {
                dumpAndStashController.beginStashInventoryToDump(dumpPos);
            }
        }
        int prepEmptyBoxCount = 0;
        int prepMaterialTypes = 0;
        for (ActiveGoal pg : nextPrepGoals.values()) {
            if (ShulkerBoxUtils.isShulkerBox(pg.sample)) {
                prepEmptyBoxCount += pg.requested;
            } else {
                prepMaterialTypes++;
            }
        }
        StringBuilder prepPart = new StringBuilder();
        if (prepEmptyBoxCount > 0) {
            prepPart.append(" + ").append(prepEmptyBoxCount).append(" 个空盒");
        }
        if (prepMaterialTypes > 0) {
            prepPart.append(" + ").append(prepMaterialTypes).append(" 种合盒材料");
        }
        Debug.chat(String.format(
                "§b[LitematicaHelper] 开始自动收集 %d 种原料%s%s（锁定起点 %.0f, %.0f, %.0f | 半径 %s | 移动: %s）",
                goals.size(),
                prepPart.toString(),
                nextSteps.isEmpty() ? "" : String.format(" + %d 步自动合成", nextSteps.size()),
                lockedAnchorPos.x,
                lockedAnchorPos.y,
                lockedAnchorPos.z,
                formatRadius(lockedRadius),
                module.fetchTravelMode.get() == FetchTravelMode.BARITONE ? "Baritone寻路" : "包传送优先"));
        return true;
    }

    public boolean resumeFromPause() {
        if (mode != Mode.PAUSED_FULL || mc.player == null || mc.level == null) {
            return false;
        }
        this.packAfterPrepGoals = false;
        this.packController.resetForResume();
        this.dumpAndStashController.resetForResume();
        this.finalPackingMode = false;
        this.finalPackBlocked = false;
        this.finalPackAttempts = 0;
        this.craftController.resetForResume();
        this.packNeededAfterWithdraw = false;
        this.unpackController.clearAll();
        this.mode = Mode.FETCHING;
        this.phase = Phase.PICK_NEXT;
        Debug.chat("§b[LitematicaHelper] 已恢复自动收集（沿用锁定起点与剩余清单）");
        return true;
    }

    public void stop(@Nullable String reason) {
        if (mode == Mode.IDLE && phase == Phase.IDLE) {
            return;
        }
        cancelBaritone();
        cancelRoute();
        quickShulker.recoverIfOpenFailed(mc);
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        boolean wasRunning = isRunning() || mode == Mode.PAUSED_FULL;
        int remainingStashCount = dumpAndStashController.getStashedSlotCount();
        String stashPosText = dumpAndStashController.getStashPosText();
        clearAllState();
        if (wasRunning && reason != null && !reason.isBlank()) {
            progressBar.finish("§e[LitematicaHelper] " + reason);
        } else if (wasRunning) {
            progressBar.finish("§e[LitematicaHelper] 任务已停止");
        }
        if (wasRunning && remainingStashCount > 0) {
            Debug.chat(String.format(
                    "§e[LitematicaHelper] 提醒：你原有 %d 格背包物品仍暂存在卸货容器（%s）中，请记得自行取回",
                    remainingStashCount, stashPosText));
        }
    }

    public void onLeaveOrWorldSwitch() {
        if (mode != Mode.IDLE || phase != Phase.IDLE) {
            cancelBaritone();
            cancelRoute();
            quickShulker.clearRecovery();
            clearAllState();
        }
    }

    public void onPreSetScreen(Event<Screen> event) {
        if (!shouldSuppressContainerScreen()) {
            return;
        }
        Screen incoming = event.context();
        if (incoming instanceof AbstractContainerScreen<?>) {
            event.cancel();
        }
    }

    public void onOpenScreenPacket(Event<ClientboundOpenScreenPacket> event) {
        if (!shouldSuppressContainerScreen()) {
            return;
        }
        sawOpenPacket = true;
        openedScreenTitle = event.context().getTitle();
        if (phase == Phase.PACK_QS_WAIT_OPEN
                || phase == Phase.EXTRACT_QS_WAIT_OPEN
                || phase == Phase.UNPACK_QS_WAIT_OPEN) {
            quickShulker.onShulkerOpened();
        }
    }

    public void onSetContentPacket(Event<ClientboundContainerSetContentPacket> event) {
        if (!shouldSuppressContainerScreen() || mc.player == null) {
            return;
        }
        int cid = event.context().containerId();
        if (cid == 0) {
            return;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu != null && menu != mc.player.inventoryMenu && menu.containerId == cid) {
            sawContentPacket = true;
        }
    }

    public void onSetSlotPacket(Event<ClientboundContainerSetSlotPacket> event) {
        // 仅保留钩子占位以便未来扩展细粒度同步
    }

    public void onClosePacket(Event<ClientboundContainerClosePacket> event) {
        if (!shouldSuppressContainerScreen()) {
            return;
        }
        sawOpenPacket = false;
        sawContentPacket = false;
    }

    public void onPreTick() {
        if (!isRunning()) {
            return;
        }
        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            onLeaveOrWorldSwitch();
            return;
        }
        if (actionCooldown > 0) {
            actionCooldown--;
            return;
        }
        switch (phase) {
            case PICK_NEXT -> tickPickNext();
            case BARITONE_APPROACH -> tickBaritoneApproach();
            case ROUTE_APPROACH -> tickRouteApproach();
            case OPEN_WAIT_CONTENT -> tickOpenWaitContent();
            case WITHDRAW_ITEMS -> tickWithdrawItems();
            case CLOSE_SYNC -> tickCloseSync();
            case PACK_START -> packController.tickPackStart();
            case PACK_QS_WAIT_OPEN -> packController.tickPackQsWaitOpen();
            case PACK_PLACE_WAIT -> packController.tickPackPlaceWait();
            case PACK_OPEN_WAIT -> packController.tickPackOpenWait();
            case PACK_MOVE_ITEMS -> packController.tickPackMoveItems();
            case PACK_CLOSE_WAIT -> packController.tickPackCloseWait();
            case PACK_QS_POST_CLOSE_SYNC -> packController.tickPackQsPostCloseSync();
            case PACK_BREAK_SHULKER -> packController.tickPackBreakShulker();
            case PACK_PICKUP_SHULKER -> packController.tickPackPickupShulker();
            case PACK_TEMP_DROP_FREE -> packController.tickPackTempDropFree();
            case PACK_TEMP_DROP_PICKUP -> packController.tickPackTempDropPickup();
            case DUMP_BARITONE_APPROACH -> dumpAndStashController.tickDumpBaritoneApproach();
            case DUMP_ROUTE_APPROACH -> dumpAndStashController.tickDumpRouteApproach();
            case DUMP_OPEN_WAIT -> dumpAndStashController.tickDumpOpenWait();
            case DUMP_DEPOSIT_ITEMS -> dumpAndStashController.tickDumpDepositItems();
            case DUMP_CLOSE_WAIT -> dumpAndStashController.tickDumpCloseWait();
            case CRAFT_START -> craftController.tickCraftStart();
            case CRAFT_OPEN_TABLE_WAIT -> craftController.tickCraftOpenTableWait();
            case CRAFT_FILL_STEP -> craftController.tickCraftFillStep();
            case CRAFT_WAIT_OUTPUT -> craftController.tickCraftWaitOutput();
            case EXTRACT_QS_WAIT_OPEN -> craftController.tickExtractQsWaitOpen();
            case EXTRACT_PLACE_WAIT -> craftController.tickExtractPlaceWait();
            case EXTRACT_OPEN_WAIT -> craftController.tickExtractOpenWait();
            case EXTRACT_MOVE_ITEMS -> craftController.tickExtractMoveItems();
            case EXTRACT_CLOSE_WAIT -> craftController.tickExtractCloseWait();
            case EXTRACT_QS_POST_CLOSE_SYNC -> craftController.tickExtractQsPostCloseSync();
            case EXTRACT_BREAK_SHULKER -> craftController.tickExtractBreakShulker();
            case EXTRACT_PICKUP_SHULKER -> craftController.tickExtractPickupShulker();
            case UNPACK_CHEST_CLOSE_WAIT -> unpackController.tickUnpackChestCloseWait();
            case UNPACK_START -> unpackController.tickUnpackStart();
            case UNPACK_QS_WAIT_OPEN -> unpackController.tickUnpackQsWaitOpen();
            case UNPACK_PLACE_WAIT -> unpackController.tickUnpackPlaceWait();
            case UNPACK_OPEN_WAIT -> unpackController.tickUnpackOpenWait();
            case UNPACK_MOVE_ITEMS -> unpackController.tickUnpackMoveItems();
            case UNPACK_CLOSE_WAIT -> unpackController.tickUnpackCloseWait();
            case UNPACK_QS_POST_CLOSE_SYNC -> unpackController.tickUnpackQsPostCloseSync();
            case UNPACK_BREAK_SHULKER -> unpackController.tickUnpackBreakShulker();
            case UNPACK_PICKUP_SHULKER -> unpackController.tickUnpackPickupShulker();
            case UNPACK_RETURN_BARITONE -> unpackController.tickUnpackReturnBaritone();
            case UNPACK_RETURN_ROUTE -> unpackController.tickUnpackReturnRoute();
            case UNPACK_RETURN_OPEN_WAIT -> unpackController.tickUnpackReturnOpenWait();
            case UNPACK_RETURN_DEPOSIT -> unpackController.tickUnpackReturnDeposit();
            case UNPACK_RETURN_CLOSE_SYNC -> unpackController.tickUnpackReturnCloseSync();
            case STASH_BARITONE_APPROACH -> dumpAndStashController.tickStashBaritoneApproach();
            case STASH_ROUTE_APPROACH -> dumpAndStashController.tickStashRouteApproach();
            case STASH_OPEN_WAIT -> dumpAndStashController.tickStashOpenWait();
            case STASH_DEPOSIT_ITEMS -> dumpAndStashController.tickStashDepositItems();
            case STASH_CLOSE_WAIT -> dumpAndStashController.tickStashCloseWait();
            case RESTORE_BARITONE_APPROACH -> dumpAndStashController.tickRestoreBaritoneApproach();
            case RESTORE_ROUTE_APPROACH -> dumpAndStashController.tickRestoreRouteApproach();
            case RESTORE_OPEN_WAIT -> dumpAndStashController.tickRestoreOpenWait();
            case RESTORE_TAKE_ITEMS -> dumpAndStashController.tickRestoreTakeItems();
            case RESTORE_CLOSE_WAIT -> dumpAndStashController.tickRestoreCloseWait();
            case RETURN_HOME_BARITONE -> tickReturnHomeBaritone();
            case RETURN_HOME_ROUTE -> tickReturnHomeRoute();
            case IDLE, PAUSED_FULL -> {}
        }
    }

    private boolean shouldSuppressContainerScreen() {
        return switch (phase) {
            case OPEN_WAIT_CONTENT,
                    WITHDRAW_ITEMS,
                    CLOSE_SYNC,
                    PACK_QS_WAIT_OPEN,
                    PACK_OPEN_WAIT,
                    PACK_MOVE_ITEMS,
                    PACK_CLOSE_WAIT,
                    DUMP_OPEN_WAIT,
                    DUMP_DEPOSIT_ITEMS,
                    DUMP_CLOSE_WAIT,
                    CRAFT_OPEN_TABLE_WAIT,
                    EXTRACT_QS_WAIT_OPEN,
                    EXTRACT_OPEN_WAIT,
                    EXTRACT_MOVE_ITEMS,
                    EXTRACT_CLOSE_WAIT,
                    UNPACK_CHEST_CLOSE_WAIT,
                    UNPACK_QS_WAIT_OPEN,
                    UNPACK_OPEN_WAIT,
                    UNPACK_MOVE_ITEMS,
                    UNPACK_CLOSE_WAIT,
                    UNPACK_RETURN_OPEN_WAIT,
                    UNPACK_RETURN_DEPOSIT,
                    UNPACK_RETURN_CLOSE_SYNC,
                    STASH_OPEN_WAIT,
                    STASH_DEPOSIT_ITEMS,
                    STASH_CLOSE_WAIT,
                    RESTORE_OPEN_WAIT,
                    RESTORE_TAKE_ITEMS,
                    RESTORE_CLOSE_WAIT -> true;
            default -> false;
        };
    }

    private void tickPickNext() {
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            actionCooldown = 1;
            return;
        }
        if (mode == Mode.SCANNING) {
            tickPickNextScan();
            return;
        }
        tickPickNextFetch();
    }

    private void tickPickNextScan() {
        scanQueue.removeIf(pos -> !SelectionChestFinder.isValidOpenableContainer(mc, pos));
        if (scanQueue.isEmpty()) {
            beginReturnHome();
            return;
        }
        Vec3 cur = mc.player.position();
        scanQueue.sort(Comparator.comparingDouble(p -> p.getCenterPosition().distanceToSqr(cur)));
        ContainerPosition next = scanQueue.removeFirst();
        if (!beginMoveToContainer(next, "扫描 " + (scanDone + 1) + "/" + scanTotal)) {
            scanSkipped++;
            actionCooldown = 1;
        }
    }

    private void tickPickNextFetch() {
        if (packAfterPrepGoals) {
            if (!hasRemainingPrepGoals()) {
                packAfterPrepGoals = false;
                phase = Phase.PACK_START;
                return;
            }
            if (!canAcceptAnyRemainingPrepGoal()) {
                prepGoals.clear();
                packAfterPrepGoals = false;
                packController.shulkerCraftBlockedInTask = true;
                phase = Phase.PACK_START;
                return;
            }
            ContainerPosition nextPrepChest = findBestNextChest();
            if (nextPrepChest == null) {
                boolean wasEmptyBoxOnly = isPrepGoalsEmptyShulkerOnly();
                prepGoals.clear();
                packAfterPrepGoals = false;
                if (!wasEmptyBoxOnly) {
                    packController.shulkerCraftBlockedInTask = true;
                }
                phase = Phase.PACK_START;
                return;
            }
            if (!beginMoveToContainer(nextPrepChest, "取合盒材料")) {
                depletedOrFailed.add(nextPrepChest);
                failedContainers.add(nextPrepChest);
                actionCooldown = 1;
            }
            return;
        }
        if (!hasRemainingGoals()) {
            if (craftController.hasPendingOrActiveCraft()) {
                phase = Phase.CRAFT_START;
                return;
            }
            finishFetchingOrFinalDump(false);
            return;
        }
        if (packNeededAfterWithdraw) {
            packNeededAfterWithdraw = false;
            if (module.fetchAutoPackEmptyShulker.get() && hasPackableCollectedItemsInInv()) {
                craftingReturnAfterPack = false;
                phase = Phase.PACK_START;
                return;
            }
            pauseDueToFullInventory("背包空位不足以继续取物或拆盒，请整理背包后继续");
            return;
        }
        if (module.fetchAutoPackEmptyShulker.get()
                && countEmptyMainSlots() <= module.fetchReserveEmptySlots.get()
                && hasPackableCollectedItemsInInv()) {
            craftingReturnAfterPack = false;
            phase = Phase.PACK_START;
            return;
        }
        if (countEmptyMainSlots() == 0) {
            if (module.fetchAutoPackEmptyShulker.get() && hasPackableCollectedItemsInInv()) {
                craftingReturnAfterPack = false;
                phase = Phase.PACK_START;
                return;
            }
            pauseDueToFullInventory("背包已满且没有可装入空潜影盒的已收集材料");
            return;
        }
        ContainerPosition nextChest = findBestNextChest();
        if (nextChest == null) {
            if (craftController.hasPendingOrActiveCraft()) {
                phase = Phase.CRAFT_START;
                return;
            }
            finishFetchingOrFinalDump(false);
            return;
        }
        if (!beginMoveToContainer(nextChest, "取货")) {
            depletedOrFailed.add(nextChest);
            failedContainers.add(nextChest);
            actionCooldown = 1;
        }
    }

    @Nullable
    private ContainerPosition findBestNextChest() {
        if (mc.level == null || mc.player == null || lockedAnchorPos == null) {
            return null;
        }
        Set<ContainerPosition> excluded = new HashSet<>(depletedOrFailed);
        ContainerPosition dumpPos = getExcludedDumpChest();
        if (dumpPos != null) {
            excluded.add(dumpPos);
        }
        Map<String, ItemStock> index = FetchInventoryIndex.buildStockIndex(
                mc,
                module.getWhitelist(),
                lockedAnchorPos,
                lockedRadius,
                module.fetchShulkerBoxes.get(),
                excluded);
        Vec3 playerPos = mc.player.position();
        ContainerPosition bestPos = null;
        int bestTier = Integer.MAX_VALUE;
        double bestDistSqr = Double.MAX_VALUE;
        // 优先取回散装备盒原料，确保中途满包时背包内已有可直接用于现场合盒的潜影壳与箱子/木料；
        // 紧急回仓找合盒材料期间只搜 prepGoals，避免先绕去普通材料箱把仅剩空位占满
        int maxGroup = packAfterPrepGoals ? 1 : 2;
        for (int group = 0; group < maxGroup; group++) {
            Map<String, ActiveGoal> activeMap = group == 0 ? prepGoals : goals;
            int tierOffset = group == 0 ? -2 : 0;
            for (ActiveGoal goal : activeMap.values()) {
                if (goal.remaining <= 0) {
                    continue;
                }
                ItemStock stock = index.get(goal.cacheKey);
                if (stock == null || stock.totalCount() <= 0) {
                    continue;
                }
                for (ContainerSource src : stock.sources()) {
                    if (group == 0
                            && src.kind() != MatchKind.LOOSE
                            && !module.fetchUnpackShulkerBoxes.get()) {
                        continue;
                    }
                    ContainerPosition pos = src.position();
                    if (excluded.contains(pos) || !SelectionChestFinder.isValidOpenableContainer(mc, pos)) {
                        continue;
                    }
                    int tier = tierOffset + (src.kind() == MatchKind.LOOSE ? 0 : 1);
                    double d = pos.getCenterPosition().distanceToSqr(playerPos);
                    if (tier < bestTier || (tier == bestTier && d < bestDistSqr)) {
                        bestTier = tier;
                        bestDistSqr = d;
                        bestPos = pos;
                    }
                }
            }
        }
        return bestPos;
    }

    BlockPos pickCloserBlock(ContainerPosition pos) {
        BlockPos first = pos.getFirst().getPos();
        if (!pos.isDouble() || mc.player == null) {
            return first;
        }
        BlockPos second = pos.getSecond().getPos();
        Vec3 eye = mc.player.getEyePosition();
        return eye.distanceToSqr(Vec3.atCenterOf(second)) < eye.distanceToSqr(Vec3.atCenterOf(first))
                ? second
                : first;
    }

    private boolean beginMoveToContainer(ContainerPosition target, String label) {
        BlockPos blockPos = pickCloserBlock(target);
        currentTarget = target;
        currentTargetBlock = blockPos;
        double eyeDistSqr = mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(blockPos));
        if (eyeDistSqr <= BARITONE_CONTAINER_REACH_SQR) {
            beginOpenContainer(target, blockPos);
            return true;
        }
        Vec3 curPos = mc.player.position();
        if (module.fetchTravelMode.get() == FetchTravelMode.TELEPORT_THEN_BARITONE) {
            double maxDist = module.fetchMaxTeleportDistance.get();
            if (target.getCenterPosition().distanceToSqr(curPos) <= (maxDist + 6.0D) * (maxDist + 6.0D)) {
                Vec3 standPos = SelectionChestFinder.findHoverStandPos(mc, blockPos, curPos);
                if (standPos != null) {
                    if (RemoteContainerOps.executeDirectTeleport(mc, curPos, standPos, maxDist)) {
                        RemoteContainerOps.keepAnchoredAtStandPos(mc);
                        if (standPos.distanceToSqr(curPos) > 1.0E-4D) {
                            setActiveRoute(TeleportRoute.verifying(mc, standPos, maxDist));
                            phase = Phase.ROUTE_APPROACH;
                            phaseStartTick = mc.level.getGameTime();
                            updateProgress("§b[LitematicaHelper] §3" + label + " (传送校验) → §e" + blockPos.toShortString());
                            return true;
                        }
                        beginOpenContainer(target, blockPos);
                        return true;
                    }
                    TeleportRoute planned = TeleportRoute.plan(mc, curPos, standPos, maxDist);
                    if (planned != null) {
                        setActiveRoute(planned);
                        phase = Phase.ROUTE_APPROACH;
                        phaseStartTick = mc.level.getGameTime();
                        updateProgress("§b[LitematicaHelper] §3" + label + " (分段传送) → §e" + blockPos.toShortString());
                        return true;
                    }
                }
            }
        }
        if (!BaritoneContainerHelper.isBaritoneAvailable()) {
            Debug.chat("§e[LitematicaHelper] 目标超出传送距离且未安装 Baritone，跳过容器 " + blockPos.toShortString());
            currentTarget = null;
            currentTargetBlock = null;
            return false;
        }
        long now = mc.level.getGameTime();
        double dist = Math.sqrt(target.getCenterPosition().distanceToSqr(curPos));
        phaseStartTick = now;
        deadlineTick = now + Math.max(200L, (long) (dist * 14.0D));
        setBaritoneGoal(buildContainerBaritoneGoal(target, blockPos));
        phase = Phase.BARITONE_APPROACH;
        updateProgress("§b[LitematicaHelper] §3" + label + " (Baritone) → §e" + blockPos.toShortString());
        return true;
    }

    IPathGoal buildContainerBaritoneGoal(
            @Nullable ContainerPosition target, BlockPos fallbackPos) {
        BlockPos first = target != null ? target.getFirst().getPos() : fallbackPos;
        BlockPos second = (target != null && target.isDouble()) ? target.getSecond().getPos() : null;
        return BaritoneContainerHelper.buildContainerApproachGoal(mc.level, first, second);
    }

    private void tickBaritoneApproach() {
        if (currentTarget == null || currentTargetBlock == null) {
            cancelBaritone();
            phase = Phase.PICK_NEXT;
            return;
        }
        if (!SelectionChestFinder.isValidOpenableContainer(mc, currentTarget)) {
            cancelBaritone();
            handleTargetFailed();
            return;
        }
        BlockPos closer = pickCloserBlock(currentTarget);
        double distSqr = mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(closer));
        if (distSqr <= BARITONE_CONTAINER_REACH_SQR) {
            currentTargetBlock = closer;
            cancelBaritone();
            beginOpenContainer(currentTarget, closer);
            return;
        }
        long now = mc.level.getGameTime();
        boolean stalled = now - phaseStartTick >= 6L && !BaritonePathGuard.isPathingActive();
        if (now >= deadlineTick || stalled) {
            cancelBaritone();
            handleTargetFailed();
        }
    }

    private void tickRouteApproach() {
        if (activeRoute == null || currentTarget == null || currentTargetBlock == null) {
            cancelRoute();
            handleTargetFailed();
            return;
        }
        TeleportRoute.State state = activeRoute.tick();
        if (state == TeleportRoute.State.RUNNING) {
            return;
        }
        cancelRoute();
        if (state == TeleportRoute.State.FAILED) {
            if (BaritoneContainerHelper.isBaritoneAvailable()) {
                long now = mc.level.getGameTime();
                double dist = Math.sqrt(currentTarget.getCenterPosition().distanceToSqr(mc.player.position()));
                phaseStartTick = now;
                deadlineTick = now + Math.max(200L, (long) (dist * 14.0D));
                setBaritoneGoal(buildContainerBaritoneGoal(currentTarget, currentTargetBlock));
                phase = Phase.BARITONE_APPROACH;
                return;
            }
            handleTargetFailed();
            return;
        }
        double distSqr = mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(currentTargetBlock));
        if (distSqr > 25.0D) {
            handleTargetFailed();
            return;
        }
        beginOpenContainer(currentTarget, currentTargetBlock);
    }

    private void handleTargetFailed() {
        if (mode == Mode.SCANNING) {
            scanSkipped++;
        } else if (currentTarget != null) {
            depletedOrFailed.add(currentTarget);
            failedContainers.add(currentTarget);
        }
        currentTarget = null;
        currentTargetBlock = null;
        phase = Phase.PICK_NEXT;
    }

    private void beginOpenContainer(ContainerPosition target, BlockPos blockPos) {
        currentTarget = target;
        currentTargetBlock = blockPos;
        sawOpenPacket = false;
        sawContentPacket = false;
        openedScreenTitle = null;
        waitTicksLeft = module.fetchResponseTimeoutTicks.get();
        phase = Phase.OPEN_WAIT_CONTENT;
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(blockPos), Direction.UP, blockPos, false);
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
    }

    private void tickOpenWaitContent() {
        if (currentTarget == null) {
            phase = Phase.PICK_NEXT;
            return;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (sawContentPacket && menu != null && menu != mc.player.inventoryMenu) {
            int topSize = RemoteContainerOps.countTopSlots(menu);
            if (topSize > 0) {
                FetchWhitelistStore.writeToChestHistory(mc, currentTarget, menu, topSize, openedScreenTitle);
            }
            if (mode == Mode.SCANNING) {
                scanDone++;
                updateProgress("§b[LitematicaHelper] §3扫描完成 §f" + scanDone + "/" + scanTotal);
                RemoteContainerOps.closeSilentContainerIfOpen(mc);
                currentTarget = null;
                currentTargetBlock = null;
                actionCooldown = Math.max(1, module.fetchClickDelayTicks.get());
                phase = Phase.PICK_NEXT;
                return;
            }
            phase = Phase.WITHDRAW_ITEMS;
            return;
        }
        if (--waitTicksLeft <= 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            handleTargetFailed();
        }
    }

    private void tickWithdrawItems() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (currentTarget == null || menu == null || menu == mc.player.inventoryMenu) {
            handleTargetFailed();
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        int clicked = withdrawOneMatchingSlot(menu, topSize);
        if (clicked == WITHDRAW_STARTED_UNPACK) {
            return;
        }
        if (clicked > 0) {
            actionCooldown = module.fetchClickDelayTicks.get();
            if (packAfterPrepGoals && !hasRemainingPrepGoals()) {
                // 按需备盒目标已取足，立刻关箱回装箱阶段，避免多等一拍把仍有余量的仓库箱误标耗尽
                packClosePendingTicks = 1;
                phase = Phase.CLOSE_SYNC;
                return;
            }
            if (!packAfterPrepGoals
                    && module.fetchAutoPackEmptyShulker.get()
                    && countEmptyMainSlots() <= module.fetchReserveEmptySlots.get()
                    && hasPackableCollectedItemsInInv()) {
                packClosePendingTicks = 1;
                phase = Phase.CLOSE_SYNC;
            }
            return;
        }
        // 仅当箱内已无任何需要物品时才标记穷尽；若仅因背包已满装不下或按需备盒已满足，保留该箱供后续取货
        if (clicked == 0 && (!packAfterPrepGoals || hasRemainingPrepGoals())) {
            depletedOrFailed.add(currentTarget);
        } else if (clicked < 0 && !packAfterPrepGoals) {
            packNeededAfterWithdraw = true;
        }
        packClosePendingTicks = 1;
        phase = Phase.CLOSE_SYNC;
    }

    private int withdrawOneMatchingSlot(AbstractContainerMenu menu, int topSize) {
        boolean blockedByFull = false;
        boolean unpackMode = module.fetchShulkerBoxes.get() && module.fetchUnpackShulkerBoxes.get();
        // 先取散装；散装无命中时再处理箱内非空潜影盒（拆盒模式支持普通与备盒材料，整盒取走仅用于普通材料）
        int passCount = (module.fetchShulkerBoxes.get() && (unpackMode || !packAfterPrepGoals)) ? 2 : 1;
        for (int pass = 0; pass < passCount; pass++) {
            for (int slotIdx = 0; slotIdx < topSize && slotIdx < menu.slots.size(); slotIdx++) {
                ItemStack stack = menu.getSlot(slotIdx).getItem();
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                if (pass == 0) {
                    // 散装取物阶段不匹配装有物品的潜影盒或粘液自定义盒，避免误拿非空盒充当空潜影盒/投影潜影盒材料
                    if (ShulkerBoxUtils.isShulkerBox(stack)
                            && (!ShulkerBoxUtils.isEmptyShulkerBox(stack)
                                    || ItemMatchUtils.getSlimefunId(stack) != null)) {
                        continue;
                    }
                    String key = ItemMatchUtils.toCacheKey(stack);
                    ActiveGoal prepGoal = prepGoals.get(key);
                    ActiveGoal goal = packAfterPrepGoals ? null : goals.get(key);
                    int prepNeed = prepGoal != null ? Math.max(0, prepGoal.remaining) : 0;
                    int mainNeed = goal != null ? Math.max(0, goal.remaining) : 0;
                    int totalNeed = prepNeed + mainNeed;
                    if (totalNeed <= 0) {
                        continue;
                    }
                    if (!FetchInventoryHelper.playerMenuCanAccept(menu, topSize, stack)) {
                        blockedByFull = true;
                        continue;
                    }
                    int moved = transferUpToAmount(menu, topSize, slotIdx, stack, totalNeed, key);
                    if (moved <= 0) {
                        blockedByFull = true;
                        continue;
                    }
                    recordWithdrawnAmount(key, moved, prepGoal, prepNeed, goal, mainNeed);
                    return moved;
                } else if (ShulkerBoxUtils.isNonEmptyShulkerBox(stack)
                        && ItemMatchUtils.getSlimefunId(stack) == null) {
                    Map<String, Integer> insideNeeds = new LinkedHashMap<>();
                    List<ItemStack> matchingSamples = new ArrayList<>();
                    for (ItemStack inside : ShulkerBoxUtils.readShulkerContents(stack)) {
                        if (inside == null || inside.isEmpty()) {
                            continue;
                        }
                        String ik = ItemMatchUtils.toCacheKey(inside);
                        ActiveGoal prepGoal = unpackMode ? prepGoals.get(ik) : null;
                        ActiveGoal goal = packAfterPrepGoals ? null : goals.get(ik);
                        int need = (prepGoal != null ? Math.max(0, prepGoal.remaining) : 0)
                                + (goal != null ? Math.max(0, goal.remaining) : 0);
                        if (need > 0) {
                            insideNeeds.merge(ik, inside.getCount(), Integer::sum);
                            matchingSamples.add(inside);
                        }
                    }
                    if (insideNeeds.isEmpty()) {
                        continue;
                    }
                    if (unpackMode) {
                        if (unpackController.isFailedSlot(currentTarget, slotIdx)) {
                            continue;
                        }
                        if (!FetchInventoryHelper.canBorrowAndExtractFromShulker(menu, topSize, matchingSamples)) {
                            blockedByFull = true;
                            continue;
                        }
                        if (!module.fetchQuickShulkerEnabled.get()
                                && ShulkerBoxUtils.findPlacementTarget(mc, badPlacePositions) == null) {
                            unpackController.markFailedSlot(currentTarget, slotIdx);
                            Debug.chat("§e[LitematicaHelper] 附近找不到可放置潜影盒的空位，跳过拆盒");
                            continue;
                        }
                        unpackController.beginBorrowShulkerForUnpack(menu, slotIdx, stack);
                        return WITHDRAW_STARTED_UNPACK;
                    }
                    if (!FetchInventoryHelper.playerMenuCanAccept(menu, topSize, stack)) {
                        blockedByFull = true;
                        continue;
                    }
                    mc.gameMode.handleContainerInput(
                            menu.containerId, slotIdx, 0, ContainerInput.QUICK_MOVE, mc.player);
                    int counted = 0;
                    for (Map.Entry<String, Integer> e : insideNeeds.entrySet()) {
                        ActiveGoal goal = goals.get(e.getKey());
                        if (goal != null && goal.remaining > 0) {
                            int take = Math.min(goal.remaining, e.getValue());
                            goal.collected += take;
                            goal.remaining = Math.max(0, goal.remaining - take);
                            counted += take;
                            totalCollectedItems += take;
                            collectedItemKeys.add(e.getKey());
                        }
                    }
                    updateProgress("§b[LitematicaHelper] §3整盒取走潜影盒 §7(折合 " + counted + " 个)");
                    return Math.max(1, counted);
                }
            }
        }
        return blockedByFull ? -1 : 0;
    }

    void recordWithdrawnAmount(
            String key,
            int moved,
            @Nullable ActiveGoal prepGoal,
            int prepNeed,
            @Nullable ActiveGoal goal,
            int mainNeed) {
        int prepTake = prepNeed > 0 ? Math.min(prepNeed, moved) : 0;
        if (prepTake > 0 && prepGoal != null) {
            prepGoal.collected += prepTake;
            prepGoal.remaining = Math.max(0, prepGoal.remaining - prepTake);
        }
        int goalTake = mainNeed > 0 ? Math.min(mainNeed, Math.max(0, moved - prepTake)) : 0;
        if (goalTake > 0 && goal != null) {
            goal.collected += goalTake;
            goal.remaining = Math.max(0, goal.remaining - goalTake);
            totalCollectedItems += goalTake;
            collectedItemKeys.add(key);
            if (ShulkerBoxUtils.isShulkerBox(goal.sample)) {
                schematicShulkerReserved.merge(key, goalTake, Integer::sum);
            }
        }
        if (goalTake > 0 && goal != null) {
            updateProgress("§b[LitematicaHelper] §3收集 §f" + goal.displayName + " §7(已收 " + totalCollectedItems + ")");
        } else if (prepTake > 0 && prepGoal != null) {
            String prepTag = ShulkerBoxUtils.isShulkerBox(prepGoal.sample) ? "取空潜影盒" : "取合盒材料";
            updateProgress(String.format(
                    "§b[LitematicaHelper] §d%s §f%s §7(%d/%d)",
                    prepTag,
                    prepGoal.displayName,
                    prepGoal.collected,
                    prepGoal.requested));
        }
    }

    private void tickCloseSync() {
        if (packClosePendingTicks > 0) {
            packClosePendingTicks--;
            return;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (currentTarget != null && menu != null && menu != mc.player.inventoryMenu) {
            int topSize = RemoteContainerOps.countTopSlots(menu);
            if (topSize > 0) {
                FetchWhitelistStore.writeToChestHistory(mc, currentTarget, menu, topSize, openedScreenTitle);
            }
        }
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        currentTarget = null;
        currentTargetBlock = null;
        phase = Phase.PICK_NEXT;
    }

    private boolean hasRemainingPrepGoals() {
        for (ActiveGoal g : prepGoals.values()) {
            if (g.remaining > 0) {
                return true;
            }
        }
        return false;
    }

    private boolean isPrepGoalsEmptyShulkerOnly() {
        boolean any = false;
        for (ActiveGoal g : prepGoals.values()) {
            if (g.remaining <= 0) {
                continue;
            }
            if (!ShulkerBoxUtils.isShulkerBox(g.sample)) {
                return false;
            }
            any = true;
        }
        return any;
    }

    private boolean canAcceptAnyRemainingPrepGoal() {
        if (countEmptyMainSlots() > 0) {
            return true;
        }
        for (ActiveGoal g : prepGoals.values()) {
            if (g.remaining > 0 && FetchInventoryHelper.canMergeIntoMainInv(mc, g.sample)) {
                return true;
            }
        }
        return false;
    }

    void resumePostPackPhase() {
        if (craftingReturnAfterPack) {
            craftingReturnAfterPack = false;
            phase = Phase.CRAFT_START;
        } else {
            phase = Phase.PICK_NEXT;
        }
    }

    // ==================== 收尾阶段调度（全装箱 -> 卸货 -> 归位原背包 -> 返回起点） ====================

    @Nullable
    ContainerPosition getExcludedDumpChest() {
        return dumpAndStashController.getExcludedDumpChest();
    }

    void finishFetchingOrFinalDump(boolean fromCraft) {
        // 1. 备货与合成全部结束后，将背包里剩余的已收集散装材料也一并装入潜影盒
        if (!finalPackBlocked
                && finalPackAttempts < 16
                && module.fetchAutoPackEmptyShulker.get()
                && hasPackableCollectedItemsInInv()) {
            finalPackingMode = true;
            finalPackAttempts++;
            craftingReturnAfterPack = fromCraft;
            phase = Phase.PACK_START;
            updateProgress("§b[LitematicaHelper] §d备货完成，正在将背包剩余材料装入潜影盒...");
            return;
        }
        finalPackingMode = false;

        // 2. 开启自动卸货时，把剩余已装收集盒（含最后一个未满盒）存入卸货容器
        if (dumpAndStashController.tryStartFinalDump(fromCraft)) {
            return;
        }

        // 3. 若开局暂存了原背包物品，前往卸货容器逐格取回原位
        if (dumpAndStashController.tryStartStashRestore(fromCraft)) {
            return;
        }

        beginReturnHome();
    }

    Set<String> collectPendingCraftIngredientKeys() {
        Set<String> keys = new HashSet<>();
        if (packController.craftingShulkerOnSpot) {
            packController.addSavedCraftIngredientKeys(keys);
        } else {
            FetchInventoryHelper.addStepIngredientKeys(craftController.activeCraftStep, keys);
            for (CraftStep step : craftController.pendingCraftSteps) {
                FetchInventoryHelper.addStepIngredientKeys(step, keys);
            }
        }
        return keys;
    }

    void pauseDueToFullInventory(String msg) {
        cancelBaritone();
        cancelRoute();
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        mode = Mode.PAUSED_FULL;
        phase = Phase.PAUSED_FULL;
        progressBar.finish("§e[LitematicaHelper] 已暂停：" + msg + "（/!!lh resume 继续，/!!lh stop 结束）");
    }

    // ==================== 返回锁定起点 ====================

    void beginReturnHome() {
        if (lockedAnchorPos == null || mc.player.position().distanceToSqr(lockedAnchorPos) <= 9.0D) {
            onArrivedAtHome();
            return;
        }
        Vec3 cur = mc.player.position();
        if (module.fetchTravelMode.get() == FetchTravelMode.TELEPORT_THEN_BARITONE) {
            double maxDist = module.fetchMaxTeleportDistance.get();
            if (cur.distanceToSqr(lockedAnchorPos) <= (maxDist + 6.0D) * (maxDist + 6.0D)) {
                if (RemoteContainerOps.executeDirectTeleport(mc, cur, lockedAnchorPos, maxDist)) {
                    RemoteContainerOps.alignAndAnchor(mc, lockedAnchorPos);
                    onArrivedAtHome();
                    return;
                }
                TeleportRoute planned = TeleportRoute.plan(mc, cur, lockedAnchorPos, maxDist);
                if (planned != null) {
                    setActiveRoute(planned);
                    phase = Phase.RETURN_HOME_ROUTE;
                    updateProgress(craftController.returnHomeForCraftTable
                            ? "§b[LitematicaHelper] §3返回锁定起点寻找工作台..."
                            : "§b[LitematicaHelper] §3返回锁定起点...");
                    return;
                }
            }
        }
        if (BaritoneContainerHelper.isBaritoneAvailable()) {
            long now = mc.level.getGameTime();
            double dist = Math.sqrt(cur.distanceToSqr(lockedAnchorPos));
            phaseStartTick = now;
            deadlineTick = now + Math.max(200L, (long) (dist * 14.0D));
            setBaritoneGoal(new GoalNear(BlockPos.containing(lockedAnchorPos), 2.0D));
            phase = Phase.RETURN_HOME_BARITONE;
            updateProgress(craftController.returnHomeForCraftTable
                    ? "§b[LitematicaHelper] §3Baritone 返回起点寻找工作台..."
                    : "§b[LitematicaHelper] §3Baritone 返回锁定起点...");
            return;
        }
        onArrivedAtHome();
    }

    private void onArrivedAtHome() {
        if (craftController.returnHomeForCraftTable) {
            craftController.returnHomeForCraftTable = false;
            phase = Phase.CRAFT_START;
            return;
        }
        finishRun();
    }

    private void tickReturnHomeBaritone() {
        if (lockedAnchorPos == null || mc.player.position().distanceToSqr(lockedAnchorPos) <= 9.0D) {
            cancelBaritone();
            onArrivedAtHome();
            return;
        }
        long now = mc.level.getGameTime();
        boolean stalled = now - phaseStartTick >= 6L && !BaritonePathGuard.isPathingActive();
        if (now >= deadlineTick || stalled) {
            cancelBaritone();
            onArrivedAtHome();
        }
    }

    private void tickReturnHomeRoute() {
        if (activeRoute == null) {
            onArrivedAtHome();
            return;
        }
        TeleportRoute.State state = activeRoute.tick();
        if (state == TeleportRoute.State.RUNNING) {
            return;
        }
        cancelRoute();
        onArrivedAtHome();
    }

    private void finishRun() {
        if (mode == Mode.SCANNING) {
            String msg = String.format(
                    "§a[LitematicaHelper] 扫描完成：成功记录 %d 个，跳过 %d 个（共 %d 个）",
                    scanDone, scanSkipped, scanTotal);
            clearAllState();
            progressBar.finish(msg);
            return;
        }
        int shortfallTypes = 0;
        int shortfallTotal = 0;
        int satisfiedTypes = 0;
        for (ActiveGoal goal : goals.values()) {
            if (goal.remaining > 0) {
                shortfallTypes++;
                shortfallTotal += goal.remaining;
            } else {
                satisfiedTypes++;
            }
        }
        int restoredCount = dumpAndStashController.getRestoredItemCount();
        String summary = String.format(
                "§a[LitematicaHelper] 自动收集完成：收齐 %d 种 / 取出 %d 个%s，装箱 %d 盒%s%s%s（锁定起点半径 %s）",
                satisfiedTypes,
                totalCollectedItems,
                totalCraftedItems > 0 ? String.format("，自动合成 %d 个", totalCraftedItems) : "",
                packedShulkerCount,
                depositedShulkerCount > 0 ? String.format("（存入卸货容器 %d 盒）", depositedShulkerCount) : "",
                restoredCount > 0 ? String.format("，已取回原背包 %d 格", restoredCount) : "",
                shortfallTypes > 0 ? String.format(" | §e仍缺 %d 种 / %d 个", shortfallTypes, shortfallTotal) : "",
                formatRadius(lockedRadius));
        boolean openShop = (shortfallTypes > 0 || hadMissingOnStart)
                && module.fetchOpenShopOnShortfall.get()
                && sourceMaterialList != null;
        MaterialListBase listForShop = sourceMaterialList;
        clearAllState();
        progressBar.finish(summary);
        if (openShop && listForShop != null) {
            HostScreens.set(mc, new LitematicaMaterialBuyScreen(HostScreens.current(mc), listForShop));
        }
    }

    // ==================== 辅助方法 ====================

    private boolean hasRemainingGoals() {
        for (ActiveGoal g : prepGoals.values()) {
            if (g.remaining > 0) {
                return true;
            }
        }
        for (ActiveGoal g : goals.values()) {
            if (g.remaining > 0) {
                return true;
            }
        }
        return false;
    }

    int countEmptyMainSlots() {
        return FetchInventoryHelper.countEmptyMainSlots(mc);
    }

    boolean hasPackableCollectedItemsInInv() {
        if (mc.player == null || collectedItemKeys.isEmpty()) {
            return false;
        }
        Inventory inv = mc.player.getInventory();
        Map<String, Integer> totalByKey = new HashMap<>();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && !ShulkerBoxUtils.isShulkerBox(st)) {
                String key = ItemMatchUtils.toCacheKey(st);
                if (collectedItemKeys.contains(key)) {
                    totalByKey.merge(key, st.getCount(), Integer::sum);
                }
            }
        }
        if (totalByKey.isEmpty()) {
            return false;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty() || ShulkerBoxUtils.isShulkerBox(st)) {
                continue;
            }
            String key = ItemMatchUtils.toCacheKey(st);
            Integer total = totalByKey.get(key);
            if (total == null) {
                continue;
            }
            int reserved = shulkerPrepReserved.getOrDefault(key, 0);
            if (total - st.getCount() >= reserved) {
                return true;
            }
        }
        return false;
    }

    int transferUpToAmount(
            AbstractContainerMenu menu,
            int topSize,
            int fromSlot,
            ItemStack stack,
            int desiredAmount,
            String key) {
        if (desiredAmount <= 0 || stack == null || stack.isEmpty()) {
            return 0;
        }
        int beforeInv = FetchInventoryHelper.countPlayerItemInMenu(menu, topSize, key);
        int beforeSlotCount = stack.getCount();
        if (beforeSlotCount <= desiredAmount) {
            mc.gameMode.handleContainerInput(
                    menu.containerId, fromSlot, 0, ContainerInput.QUICK_MOVE, mc.player);
        } else {
            if (!menu.getCarried().isEmpty()) {
                return 0;
            }
            int toSlot = FetchInventoryHelper.findMainInvTargetSlot(menu, topSize, stack);
            if (toSlot < 0) {
                return 0;
            }
            ItemStack toStack = menu.getSlot(toSlot).getItem();
            int maxStack = Math.max(1, stack.getMaxStackSize());
            int spaceInTarget = toStack.isEmpty() ? maxStack : Math.max(0, maxStack - toStack.getCount());
            int moveNow = Math.min(desiredAmount, spaceInTarget);
            if (moveNow <= 0) {
                return 0;
            }
            InvTasks.moveStackFromToAmount(menu, fromSlot, toSlot, moveNow);
            if (!menu.getCarried().isEmpty()) {
                mc.gameMode.handleContainerInput(
                        menu.containerId, fromSlot, 0, ContainerInput.PICKUP, mc.player);
            }
        }
        int afterInv = FetchInventoryHelper.countPlayerItemInMenu(menu, topSize, key);
        int moved = Math.max(0, afterInv - beforeInv);
        if (moved <= 0) {
            int afterSlotCount = menu.getSlot(fromSlot).getItem().getCount();
            moved = Math.max(0, beforeSlotCount - afterSlotCount);
        }
        return moved;
    }

    void setBaritoneGoal(IPathGoal goal) {
        baritoneGuard.setGoal(goal);
    }

    void cancelBaritone() {
        baritoneGuard.cancel();
    }

    void setActiveRoute(TeleportRoute route) {
        cancelRoute();
        this.activeRoute = route;
    }

    void cancelRoute() {
        if (activeRoute != null) {
            activeRoute.cancel();
            activeRoute = null;
        }
    }

    void updateProgress(String text) {
        progressBar.update(text);
    }

    private void resetTransientState() {
        cancelBaritone();
        cancelRoute();
        quickShulker.clearRecovery();
        currentTarget = null;
        currentTargetBlock = null;
        waitTicksLeft = 0;
        actionCooldown = 0;
        sawOpenPacket = false;
        sawContentPacket = false;
        openedScreenTitle = null;
        qsCloseBeforeContents = null;
        qsPostCloseTicksLeft = 0;
        qsPostCloseElapsed = 0;
        badPlacePositions.clear();
        shulkerBreakStarted = false;
        shulkerCountBeforeBreak = 0;
        sawDroppedShulkerEntity = false;
        packClosePendingTicks = 0;
        packController.resetTransient();
        unpackController.clearActiveState();
    }

    private void clearAllState() {
        resetTransientState();
        mode = Mode.IDLE;
        phase = Phase.IDLE;
        lockedAnchorPos = null;
        lockedRadius = 0.0D;
        scanQueue.clear();
        goals.clear();
        prepGoals.clear();
        shulkerPrepReserved.clear();
        schematicShulkerReserved.clear();
        depletedOrFailed.clear();
        failedContainers.clear();
        collectedItemKeys.clear();
        craftingReturnAfterPack = false;
        packAfterPrepGoals = false;
        hadMissingOnStart = false;
        sourceMaterialList = null;
        packController.clearAll();
        craftController.clearAll();
        dumpAndStashController.clearAll();
        finalPackingMode = false;
        finalPackBlocked = false;
        finalPackAttempts = 0;
        packNeededAfterWithdraw = false;
        unpackController.clearAll();
    }

    public static String formatRadius(double radius) {
        if (radius <= 0.0D) {
            return "不限";
        }
        return ((int) Math.round(radius)) + "格";
    }
}
