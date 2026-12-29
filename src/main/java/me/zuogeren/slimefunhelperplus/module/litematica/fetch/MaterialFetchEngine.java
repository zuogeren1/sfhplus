package me.zuogeren.slimefunhelperplus.module.litematica.fetch;

import fi.dy.masa.litematica.materials.MaterialListBase;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import me.matl114.events.Event;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.modules.inv.ChestHistory;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.hacks.utils.move.goal.GoalBlockPos;
import me.matl114.hacks.utils.move.goal.GoalNear;
import me.matl114.hacks.utils.move.goal.IPathGoal;
import me.matl114.utils.Debug;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.litematica.LitematicaHelperModule;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.ContainerSource;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.ItemStock;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.MatchKind;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.WarehouseEmptyShulker;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.RemoteContainerOps;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.SelectionChestFinder;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.TeleportRoute;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialBuyScreen;
import me.zuogeren.slimefunhelperplus.util.BaritoneContainerHelper;
import me.zuogeren.slimefunhelperplus.util.BaritonePathGuard;
import me.zuogeren.slimefunhelperplus.util.ChatProgressBar;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import me.zuogeren.slimefunhelperplus.util.SilentContainerUtils;
import me.zuogeren.slimefunhelperplus.util.craft.AutoCrafter;
import me.zuogeren.slimefunhelperplus.util.craft.CraftRecipeDef;
import me.zuogeren.slimefunhelperplus.util.craft.CraftStep;
import me.zuogeren.slimefunhelperplus.util.craft.CraftingRecipeIndex;
import me.zuogeren.slimefunhelperplus.util.craft.OnSpotShulkerPlanner;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 投影助手 核心状态机：负责白名单未记录容器扫描、锁定起点的半径内取货、
 * 满包空潜影盒装箱（支持 QuickShulker 双模式或放地装完挖回兜底）以及暂停/恢复控制。
 */
public final class MaterialFetchEngine {
    private static final double BARITONE_CONTAINER_REACH_SQR = 20.25D;
    private static final double BARITONE_CONTAINER_GOAL_RADIUS = 2.0D;
    private static final int WITHDRAW_STARTED_UNPACK = Integer.MIN_VALUE;

    public record FetchGoalRequest(String cacheKey, ItemStack sample, String displayName, int amount) {}

    private static final class ActiveGoal {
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

    private enum Phase {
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

    private record StashedSlotRecord(int originalInvSlot, int dumpChestSlot, ItemStack expectedStack) {}

    private final Minecraft mc = Minecraft.getInstance();
    private final LitematicaHelperModule module;
    private final ChatProgressBar progressBar = new ChatProgressBar("sfhplus:litematica_fetch");
    private final BaritonePathGuard baritoneGuard = new BaritonePathGuard();
    private final QuickShulkerController quickShulker = new QuickShulkerController();

    private Mode mode = Mode.IDLE;
    private Phase phase = Phase.IDLE;

    // 任务开始瞬间锁定的圆心坐标与半径，运行过程中永不跟随玩家移动
    @Nullable
    private Vec3 lockedAnchorPos;
    private double lockedRadius;

    private final List<ContainerPosition> scanQueue = new ArrayList<>();
    private int scanTotal;
    private int scanDone;
    private int scanSkipped;

    private final Map<String, ActiveGoal> goals = new LinkedHashMap<>();
    private final Map<String, ActiveGoal> prepGoals = new LinkedHashMap<>();
    private final Map<String, Integer> shulkerPrepReserved = new HashMap<>();
    private final Map<String, Integer> schematicShulkerReserved = new HashMap<>();
    private final Set<ContainerPosition> depletedOrFailed = new HashSet<>();
    private final Set<ContainerPosition> failedContainers = new HashSet<>();
    private final Set<String> collectedItemKeys = new HashSet<>();
    private int packedShulkerCount;
    private int depositedShulkerCount;
    private int totalCollectedItems;
    private int totalCraftedItems;

    // 二期：递归合成与仍缺跳转商店
    private final List<CraftStep> pendingCraftSteps = new ArrayList<>();
    @Nullable
    private CraftStep activeCraftStep;
    private int activeCraftRemaining;
    private int activeCraftBatch;
    private int activeCraftBeforeCount;
    private boolean craftingReturnAfterPack;
    @Nullable
    private BlockPos placedCraftTablePos;
    @Nullable
    private BlockPos openingCraftTablePos;
    private final Set<BlockPos> badCraftTablePositions = new HashSet<>();
    private boolean hadMissingOnStart;
    @Nullable
    private MaterialListBase sourceMaterialList;

    // 二期：从随身非空潜影盒取出合成原料
    @Nullable
    private String extractTargetKey;
    private int extractTargetSlot = -1;
    private int extractNeededCount;
    private boolean extractUsingQuickShulker;
    @Nullable
    private BlockPos extractShulkerPos;
    private int extractMovedCount;
    private boolean extractBlockedByFull;
    private boolean extractSawRemainingInBox;
    private boolean extractReturnToPack;
    private int craftPackRetriesForStep;
    private int extractZeroMoveRetriesForStep;
    private boolean finalDumpAttempted;
    private boolean returnedHomeForCraftTable;
    private boolean returnHomeForCraftTable;
    private final Set<String> exhaustedExtractSlots = new HashSet<>();
    private final Set<String> exhaustedPrepExtractSlots = new HashSet<>();
    private final Set<Integer> exhaustedPartialPackSlots = new HashSet<>();

    // 二期：指定卸货容器与任务前后暂存/还原原背包
    @Nullable
    private ContainerPosition dumpTargetPos;
    private boolean dumpAllowPartial;
    private boolean emergencyDumpAttempted;
    private int dumpMovedCount;
    @Nullable
    private ContainerPosition stashDumpPos;
    private final List<StashedSlotRecord> stashedSlots = new ArrayList<>();
    private final List<StashedSlotRecord> pendingRestoreSlots = new ArrayList<>();
    private int stashedItemCount;
    private int restoredItemCount;
    private int stashOverflowToDumpCount;
    private int stashUnrestoredCount;
    private boolean stashRestoreAttempted;
    private boolean finalPackingMode;
    private boolean finalPackBlocked;
    private int finalPackAttempts;

    @Nullable
    private ContainerPosition currentTarget;
    @Nullable
    private BlockPos currentTargetBlock;
    @Nullable
    private TeleportRoute activeRoute;
    private long phaseStartTick;
    private long deadlineTick;
    private int waitTicksLeft;
    private int actionCooldown;
    private boolean sawOpenPacket;
    private boolean sawContentPacket;
    @Nullable
    private Component openedScreenTitle;

    // 潜影盒装箱子状态
    private boolean packUsingQuickShulker;
    private int packTargetSlot = -1;
    private boolean packTargetIsPartial;
    @Nullable
    private ItemContainerContents qsCloseBeforeContents;
    private int qsPostCloseTicksLeft;
    private int qsPostCloseElapsed;
    @Nullable
    private BlockPos placedShulkerPos;
    private final Set<BlockPos> badPlacePositions = new HashSet<>();
    private boolean shulkerBreakStarted;
    private int shulkerCountBeforeBreak;
    private boolean sawDroppedShulkerEntity;
    private int packMovedInCurrentBox;
    private int consecutiveZeroMovePartialPacks;
    private int packClosePendingTicks;

    // 箱内潜影盒借出拆取精确数量再放回原箱子状态
    @Nullable
    private ContainerPosition unpackOriginChest;
    @Nullable
    private BlockPos unpackOriginBlock;
    private int unpackOriginChestSlot = -1;
    private int unpackBoxInvSlot = -1;
    private int unpackReturnMenuSlot = -1;
    private ItemStack unpackOriginalBoxSnapshot = ItemStack.EMPTY;
    @Nullable
    private ItemStack[] unpackInvSnapshotBeforeBorrow;
    @Nullable
    private ItemStack[] unpackInvSnapshotBeforeBreak;
    @Nullable
    private List<ItemStack> unpackExpectedRemaining;
    private boolean unpackUsingQuickShulker;
    @Nullable
    private BlockPos unpackShulkerPos;
    private int unpackMovedTotal;
    private boolean unpackBlockedByFull;
    private int unpackReturnWaitTicks;
    private boolean packNeededAfterWithdraw;
    private final Set<String> failedUnpackChestSlots = new HashSet<>();

    // 缺盒现场合成与满包暂丢腾位子状态
    private boolean craftingShulkerOnSpot;
    private boolean shulkerCraftBlockedInTask;
    private boolean packAfterPrepGoals;
    private int shulkerPrepFindRetries;
    private final List<CraftStep> savedCraftSteps = new ArrayList<>();
    @Nullable
    private CraftStep savedActiveCraftStep;
    private int savedActiveCraftRemaining;
    private boolean savedCraftingReturnAfterPack;
    private boolean tempDropActive;
    private boolean tempDropThrown;
    private boolean tempDropForPrepExtract;
    private int tempDropTargetSlot = -1;
    @Nullable
    private ItemStack tempDroppedSample;
    private int tempDroppedCountBefore;
    private long tempDroppedThrowTick = -1L;
    private long tempDropDeadlineTick;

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
                ClientUtils.setScreen(mc, new LitematicaMaterialBuyScreen(ClientUtils.getScreen(mc), materialList));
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
        this.shulkerCraftBlockedInTask = false;
        this.packAfterPrepGoals = false;
        this.shulkerPrepFindRetries = 0;
        this.extractReturnToPack = false;
        this.craftPackRetriesForStep = 0;
        this.extractZeroMoveRetriesForStep = 0;
        this.finalDumpAttempted = false;
        this.dumpAllowPartial = false;
        this.emergencyDumpAttempted = false;
        this.consecutiveZeroMovePartialPacks = 0;
        this.stashDumpPos = null;
        this.stashedSlots.clear();
        this.pendingRestoreSlots.clear();
        this.stashedItemCount = 0;
        this.restoredItemCount = 0;
        this.stashOverflowToDumpCount = 0;
        this.stashUnrestoredCount = 0;
        this.stashRestoreAttempted = false;
        this.finalPackingMode = false;
        this.finalPackBlocked = false;
        this.finalPackAttempts = 0;
        this.pendingCraftSteps.clear();
        this.pendingCraftSteps.addAll(nextSteps);
        this.hadMissingOnStart = hasMissing;
        this.sourceMaterialList = materialList;
        this.depletedOrFailed.clear();
        this.failedContainers.clear();
        this.exhaustedPrepExtractSlots.clear();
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
            } else if (hasAnyItemInMainInv()) {
                beginStashInventoryToDump(dumpPos);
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
        this.shulkerCraftBlockedInTask = false;
        this.packAfterPrepGoals = false;
        this.shulkerPrepFindRetries = 0;
        this.extractReturnToPack = false;
        this.craftPackRetriesForStep = 0;
        this.extractZeroMoveRetriesForStep = 0;
        this.finalDumpAttempted = false;
        this.dumpAllowPartial = false;
        this.emergencyDumpAttempted = false;
        this.consecutiveZeroMovePartialPacks = 0;
        this.stashRestoreAttempted = false;
        this.finalPackingMode = false;
        this.finalPackBlocked = false;
        this.finalPackAttempts = 0;
        this.returnedHomeForCraftTable = false;
        this.returnHomeForCraftTable = false;
        this.exhaustedExtractSlots.clear();
        this.exhaustedPrepExtractSlots.clear();
        this.exhaustedPartialPackSlots.clear();
        this.badCraftTablePositions.clear();
        this.failedUnpackChestSlots.clear();
        this.packNeededAfterWithdraw = false;
        clearUnpackState();
        clearTempDropState();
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
        int remainingStashCount = stashedSlots.size();
        String stashPosText = stashDumpPos != null
                ? stashDumpPos.getFirst().getPos().toShortString()
                : "";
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
            case PACK_START -> tickPackStart();
            case PACK_QS_WAIT_OPEN -> tickPackQsWaitOpen();
            case PACK_PLACE_WAIT -> tickPackPlaceWait();
            case PACK_OPEN_WAIT -> tickPackOpenWait();
            case PACK_MOVE_ITEMS -> tickPackMoveItems();
            case PACK_CLOSE_WAIT -> tickPackCloseWait();
            case PACK_QS_POST_CLOSE_SYNC -> tickPackQsPostCloseSync();
            case PACK_BREAK_SHULKER -> tickPackBreakShulker();
            case PACK_PICKUP_SHULKER -> tickPackPickupShulker();
            case PACK_TEMP_DROP_FREE -> tickPackTempDropFree();
            case PACK_TEMP_DROP_PICKUP -> tickPackTempDropPickup();
            case DUMP_BARITONE_APPROACH -> tickDumpBaritoneApproach();
            case DUMP_ROUTE_APPROACH -> tickDumpRouteApproach();
            case DUMP_OPEN_WAIT -> tickDumpOpenWait();
            case DUMP_DEPOSIT_ITEMS -> tickDumpDepositItems();
            case DUMP_CLOSE_WAIT -> tickDumpCloseWait();
            case CRAFT_START -> tickCraftStart();
            case CRAFT_OPEN_TABLE_WAIT -> tickCraftOpenTableWait();
            case CRAFT_FILL_STEP -> tickCraftFillStep();
            case CRAFT_WAIT_OUTPUT -> tickCraftWaitOutput();
            case EXTRACT_QS_WAIT_OPEN -> tickExtractQsWaitOpen();
            case EXTRACT_PLACE_WAIT -> tickExtractPlaceWait();
            case EXTRACT_OPEN_WAIT -> tickExtractOpenWait();
            case EXTRACT_MOVE_ITEMS -> tickExtractMoveItems();
            case EXTRACT_CLOSE_WAIT -> tickExtractCloseWait();
            case EXTRACT_QS_POST_CLOSE_SYNC -> tickExtractQsPostCloseSync();
            case EXTRACT_BREAK_SHULKER -> tickExtractBreakShulker();
            case EXTRACT_PICKUP_SHULKER -> tickExtractPickupShulker();
            case UNPACK_CHEST_CLOSE_WAIT -> tickUnpackChestCloseWait();
            case UNPACK_START -> tickUnpackStart();
            case UNPACK_QS_WAIT_OPEN -> tickUnpackQsWaitOpen();
            case UNPACK_PLACE_WAIT -> tickUnpackPlaceWait();
            case UNPACK_OPEN_WAIT -> tickUnpackOpenWait();
            case UNPACK_MOVE_ITEMS -> tickUnpackMoveItems();
            case UNPACK_CLOSE_WAIT -> tickUnpackCloseWait();
            case UNPACK_QS_POST_CLOSE_SYNC -> tickUnpackQsPostCloseSync();
            case UNPACK_BREAK_SHULKER -> tickUnpackBreakShulker();
            case UNPACK_PICKUP_SHULKER -> tickUnpackPickupShulker();
            case UNPACK_RETURN_BARITONE -> tickUnpackReturnBaritone();
            case UNPACK_RETURN_ROUTE -> tickUnpackReturnRoute();
            case UNPACK_RETURN_OPEN_WAIT -> tickUnpackReturnOpenWait();
            case UNPACK_RETURN_DEPOSIT -> tickUnpackReturnDeposit();
            case UNPACK_RETURN_CLOSE_SYNC -> tickUnpackReturnCloseSync();
            case STASH_BARITONE_APPROACH -> tickStashBaritoneApproach();
            case STASH_ROUTE_APPROACH -> tickStashRouteApproach();
            case STASH_OPEN_WAIT -> tickStashOpenWait();
            case STASH_DEPOSIT_ITEMS -> tickStashDepositItems();
            case STASH_CLOSE_WAIT -> tickStashCloseWait();
            case RESTORE_BARITONE_APPROACH -> tickRestoreBaritoneApproach();
            case RESTORE_ROUTE_APPROACH -> tickRestoreRouteApproach();
            case RESTORE_OPEN_WAIT -> tickRestoreOpenWait();
            case RESTORE_TAKE_ITEMS -> tickRestoreTakeItems();
            case RESTORE_CLOSE_WAIT -> tickRestoreCloseWait();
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
                shulkerCraftBlockedInTask = true;
                phase = Phase.PACK_START;
                return;
            }
            ContainerPosition nextPrepChest = findBestNextChest();
            if (nextPrepChest == null) {
                boolean wasEmptyBoxOnly = isPrepGoalsEmptyShulkerOnly();
                prepGoals.clear();
                packAfterPrepGoals = false;
                if (!wasEmptyBoxOnly) {
                    shulkerCraftBlockedInTask = true;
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
            if (!pendingCraftSteps.isEmpty() || activeCraftStep != null) {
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
            if (!pendingCraftSteps.isEmpty() || activeCraftStep != null) {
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

    private BlockPos pickCloserBlock(ContainerPosition pos) {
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

    private IPathGoal buildContainerBaritoneGoal(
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
                    if (!playerMenuCanAccept(menu, topSize, stack)) {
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
                        if (failedUnpackChestSlots.contains(unpackSlotKey(currentTarget, slotIdx))) {
                            continue;
                        }
                        if (!canBorrowAndExtractFromShulker(menu, topSize, matchingSamples)) {
                            blockedByFull = true;
                            continue;
                        }
                        if (!module.fetchQuickShulkerEnabled.get()
                                && ShulkerBoxUtils.findPlacementTarget(mc, badPlacePositions) == null) {
                            failedUnpackChestSlots.add(unpackSlotKey(currentTarget, slotIdx));
                            Debug.chat("§e[LitematicaHelper] 附近找不到可放置潜影盒的空位，跳过拆盒");
                            continue;
                        }
                        beginBorrowShulkerForUnpack(menu, slotIdx, stack);
                        return WITHDRAW_STARTED_UNPACK;
                    }
                    if (!playerMenuCanAccept(menu, topSize, stack)) {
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

    private void recordWithdrawnAmount(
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

    // ==================== 空潜影盒自动装箱 ====================

    private void tickPackStart() {
        // 优先续装背包里已有同类或尚未装满的本次收集盒，避免把材料分散到多个半空潜影盒
        int packBoxSlot = consecutiveZeroMovePartialPacks < 2
                ? findBestPartiallyFilledCollectedShulkerSlot()
                : -1;
        boolean isPartialBox = packBoxSlot >= 0;
        if (packBoxSlot < 0) {
            packBoxSlot = findUsableEmptyShulkerSlot();
            isPartialBox = false;
        }
        if (packBoxSlot < 0) {
            // 满包且无可用盒时若开启了自动卸货，先卸走现有收集盒腾出 1 个空位，便于后续按需去仓库取空盒
            if (!emergencyDumpAttempted
                    && countEmptyMainSlots() == 0
                    && module.fetchDumpEnabled.get()
                    && hasPackedShulkerToDump(false)) {
                ContainerPosition dumpPos = module.getWhitelist().getDumpChest(mc.level.dimension());
                if (dumpPos != null && SelectionChestFinder.isValidOpenableContainer(mc, dumpPos)) {
                    emergencyDumpAttempted = true;
                    beginDumpToChest(dumpPos, true);
                    return;
                }
            }
            // 若尚未预备专用合盒原料，优先去仓库寻找已有空潜影盒，避免无谓消耗背包里的箱子/木料/潜影壳
            if (shulkerPrepReserved.isEmpty()
                    && module.fetchAutoFindShulkerMaterials.get()
                    && !shulkerCraftBlockedInTask
                    && shulkerPrepFindRetries < 6
                    && tryFetchEmptyShulkerFromWarehouse()) {
                return;
            }
            if (canCraftShulkerBoxOnSpot()) {
                exhaustedExtractSlots.clear();
                exhaustedPrepExtractSlots.clear();
                boolean needTable = !hasUsableCraftingTableNow();
                if (ShulkerBoxUtils.canCraftShulkerFromInventory(mc, needTable)) {
                    startOnSpotShulkerCraft();
                } else {
                    beginTempDropForShulkerCraft(false);
                }
                return;
            }
            if (tryAutoFindShulkerMaterialsForPack()) {
                return;
            }
            if (finalPackingMode) {
                finalPackBlocked = true;
                finalPackingMode = false;
                Debug.chat("§e[LitematicaHelper] 备货已完成，但无可用潜影盒，剩余散装材料保留在背包");
                resumePostPackPhase();
                return;
            }
            pauseDueToFullInventory(
                    "随身可用空潜影盒已用完且无法现场合成（" + diagnoseOnSpotShulkerUnavailable() + "），请放入空盒或清空背包后继续");
            return;
        }
        shulkerPrepFindRetries = 0;
        exhaustedExtractSlots.clear();
        exhaustedPrepExtractSlots.clear();
        packTargetSlot = packBoxSlot;
        packTargetIsPartial = isPartialBox;
        if (module.fetchQuickShulkerEnabled.get()) {
            QuickShulkerMode qsMode = module.fetchQuickShulkerMode.get();
            if (quickShulker.canUseMode(qsMode) && quickShulker.tryOpenCarriedShulker(mc, packBoxSlot, qsMode)) {
                packUsingQuickShulker = true;
                sawOpenPacket = false;
                sawContentPacket = false;
                waitTicksLeft = module.fetchResponseTimeoutTicks.get();
                phase = Phase.PACK_QS_WAIT_OPEN;
                updateProgress(isPartialBox
                        ? "§b[LitematicaHelper] §d快捷潜影盒续装未满收集盒..."
                        : "§b[LitematicaHelper] §d快捷潜影盒打开空盒装箱...");
                return;
            }
        }
        // 回退模式：放在附近地面 -> 打开装入 -> 挖回并 Baritone 捡起
        packUsingQuickShulker = false;
        BlockHitResult hit = ShulkerBoxUtils.findPlacementTarget(mc, badPlacePositions);
        if (hit == null) {
            if (finalPackingMode) {
                finalPackBlocked = true;
                finalPackingMode = false;
                Debug.chat("§e[LitematicaHelper] 备货已完成，但附近无可放盒空间，剩余散装材料保留在背包");
                resumePostPackPhase();
                return;
            }
            pauseDueToFullInventory("附近找不到可放置潜影盒的空间，请换个宽敞位置后继续");
            return;
        }
        BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
        boolean placed = isPartialBox
                ? ShulkerBoxUtils.placeFromSlot(mc, packBoxSlot, hit, ShulkerBoxUtils::isNonEmptyShulkerBox)
                : ShulkerBoxUtils.placeEmptyShulker(mc, packBoxSlot, hit);
        if (!placed) {
            badPlacePositions.add(placePos);
            actionCooldown = 2;
            return;
        }
        placedShulkerPos = placePos;
        waitTicksLeft = 15;
        phase = Phase.PACK_PLACE_WAIT;
        updateProgress(isPartialBox ? "§b[LitematicaHelper] §d放置未满收集盒中..." : "§b[LitematicaHelper] §d放置空潜影盒中...");
    }

    private void tickPackQsWaitOpen() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (sawContentPacket && menu != null && menu != mc.player.inventoryMenu) {
            packMovedInCurrentBox = 0;
            phase = Phase.PACK_MOVE_ITEMS;
            return;
        }
        if (--waitTicksLeft <= 0) {
            quickShulker.recoverIfOpenFailed(mc);
            // 快捷打开失败时自动退回地面放盒方式
            packUsingQuickShulker = false;
            int boxSlot = packTargetSlot;
            boolean isPartial = packTargetIsPartial;
            if (boxSlot < 0 || boxSlot >= 36) {
                boxSlot = consecutiveZeroMovePartialPacks < 2
                        ? findBestPartiallyFilledCollectedShulkerSlot()
                        : -1;
                isPartial = boxSlot >= 0;
                if (boxSlot < 0) {
                    boxSlot = findUsableEmptyShulkerSlot();
                    isPartial = false;
                }
            }
            if (boxSlot < 0) {
                phase = Phase.PACK_START;
                return;
            }
            BlockHitResult hit = ShulkerBoxUtils.findPlacementTarget(mc, badPlacePositions);
            if (hit == null) {
                if (finalPackingMode) {
                    finalPackBlocked = true;
                    finalPackingMode = false;
                    Debug.chat("§e[LitematicaHelper] 备货已完成，但快捷开盒未响应且附近无可放盒空间，剩余散装材料保留在背包");
                    resumePostPackPhase();
                    return;
                }
                pauseDueToFullInventory("快捷开盒未响应且附近无可放盒空间");
                return;
            }
            BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
            boolean placed = isPartial
                    ? ShulkerBoxUtils.placeFromSlot(mc, boxSlot, hit, ShulkerBoxUtils::isNonEmptyShulkerBox)
                    : ShulkerBoxUtils.placeEmptyShulker(mc, boxSlot, hit);
            if (!placed) {
                badPlacePositions.add(placePos);
                pauseDueToFullInventory("放置潜影盒失败");
                return;
            }
            placedShulkerPos = placePos;
            waitTicksLeft = 15;
            phase = Phase.PACK_PLACE_WAIT;
        }
    }

    private void tickPackPlaceWait() {
        if (placedShulkerPos == null) {
            phase = Phase.PACK_START;
            return;
        }
        if (ShulkerBoxUtils.isShulkerBlockAt(mc, placedShulkerPos)) {
            sawOpenPacket = false;
            sawContentPacket = false;
            waitTicksLeft = module.fetchResponseTimeoutTicks.get();
            phase = Phase.PACK_OPEN_WAIT;
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, ShulkerBoxUtils.openHitResult(placedShulkerPos));
            return;
        }
        if (--waitTicksLeft <= 0) {
            badPlacePositions.add(placedShulkerPos);
            placedShulkerPos = null;
            phase = Phase.PACK_START;
        }
    }

    private void tickPackOpenWait() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (sawContentPacket && menu != null && menu != mc.player.inventoryMenu) {
            packMovedInCurrentBox = 0;
            phase = Phase.PACK_MOVE_ITEMS;
            return;
        }
        if (--waitTicksLeft <= 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            if (placedShulkerPos != null) {
                badPlacePositions.add(placedShulkerPos);
                shulkerBreakStarted = false;
                shulkerCountBeforeBreak = ShulkerBoxUtils.countAllShulkerBoxes(mc);
                phaseStartTick = mc.level.getGameTime();
                deadlineTick = phaseStartTick + 160L;
                phase = Phase.PACK_BREAK_SHULKER;
            } else {
                phase = Phase.PICK_NEXT;
            }
        }
    }

    private void tickPackMoveItems() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu) {
            finishPackingClose();
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        Set<String> deferKeys = (craftingReturnAfterPack && activeCraftStep != null)
                ? collectStepIngredientKeys(activeCraftStep)
                : Set.of();
        Set<String> existingInBoxKeys = collectTopContainerItemKeys(menu, topSize);
        // 先优先移入盒内已有的同类材料（聚合不分散），再填充同盒剩余空位，最后在无其他可移物品时才碰当前合成步原料
        boolean[] passAllowDefer = deferKeys.isEmpty()
                ? new boolean[] {false, false}
                : new boolean[] {false, false, true, true};
        boolean[] passOnlyMatching = deferKeys.isEmpty()
                ? new boolean[] {true, false}
                : new boolean[] {true, false, true, false};
        for (int pass = 0; pass < passAllowDefer.length; pass++) {
            boolean allowDefer = passAllowDefer[pass];
            boolean onlyMatching = passOnlyMatching[pass];
            if (allowDefer && packMovedInCurrentBox > 0) {
                break;
            }
            if (onlyMatching && existingInBoxKeys.isEmpty()) {
                continue;
            }
            for (int slotIdx = topSize; slotIdx < menu.slots.size(); slotIdx++) {
                ItemStack stack = menu.getSlot(slotIdx).getItem();
                if (stack == null || stack.isEmpty() || ShulkerBoxUtils.isShulkerBox(stack)) {
                    continue;
                }
                String key = ItemMatchUtils.toCacheKey(stack);
                if (!collectedItemKeys.contains(key)) {
                    continue;
                }
                if (!allowDefer && deferKeys.contains(key)) {
                    continue;
                }
                if (onlyMatching && !existingInBoxKeys.contains(key)) {
                    continue;
                }
                int reserved = shulkerPrepReserved.getOrDefault(key, 0);
                if (reserved > 0 && countPlayerItemInMenu(menu, topSize, key) - stack.getCount() < reserved) {
                    continue;
                }
                if (!ShulkerBoxUtils.hasSpaceFor(menu, stack)) {
                    continue;
                }
                mc.gameMode.handleContainerInput(
                        menu.containerId, slotIdx, 0, ContainerInput.QUICK_MOVE, mc.player);
                packMovedInCurrentBox++;
                actionCooldown = module.fetchPackDelayTicks.get();
                return;
            }
        }
        packClosePendingTicks = 1;
        phase = Phase.PACK_CLOSE_WAIT;
    }

    private static Set<String> collectTopContainerItemKeys(AbstractContainerMenu menu, int topSize) {
        Set<String> keys = new HashSet<>();
        int limit = Math.min(topSize, menu.slots.size());
        for (int i = 0; i < limit; i++) {
            ItemStack st = menu.getSlot(i).getItem();
            if (st != null && !st.isEmpty()) {
                String k = ItemMatchUtils.toCacheKey(st);
                if (!k.isEmpty()) {
                    keys.add(k);
                }
            }
        }
        return keys;
    }

    private void tickPackCloseWait() {
        if (packClosePendingTicks > 0) {
            packClosePendingTicks--;
            return;
        }
        finishPackingClose();
    }

    private void finishPackingClose() {
        if (packUsingQuickShulker && packTargetSlot >= 0 && packTargetSlot < 36) {
            ItemStack targetBox = mc.player.getInventory().getItem(packTargetSlot);
            qsCloseBeforeContents = targetBox.isEmpty() ? null : targetBox.get(DataComponents.CONTAINER);
        } else {
            qsCloseBeforeContents = null;
        }
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        if (packMovedInCurrentBox > 0) {
            if (!packTargetIsPartial) {
                packedShulkerCount++;
            }
            consecutiveZeroMovePartialPacks = 0;
            emergencyDumpAttempted = false;
            exhaustedExtractSlots.clear();
            exhaustedPrepExtractSlots.clear();
            exhaustedPartialPackSlots.clear();
            updateProgress(packTargetIsPartial
                    ? "§b[LitematicaHelper] §d已续装收集盒 §7(共 " + packedShulkerCount + " 盒)"
                    : "§b[LitematicaHelper] §d已装箱 §a" + packedShulkerCount + " §d盒");
        } else if (packTargetIsPartial) {
            consecutiveZeroMovePartialPacks++;
        } else if (finalPackingMode) {
            finalPackBlocked = true;
        }
        if (packUsingQuickShulker) {
            packUsingQuickShulker = false;
            if (packMovedInCurrentBox == 0) {
                if (packTargetIsPartial && packTargetSlot >= 0) {
                    exhaustedPartialPackSlots.add(packTargetSlot);
                    packTargetSlot = -1;
                    packTargetIsPartial = false;
                    phase = Phase.PACK_START;
                    return;
                }
                if (finalPackingMode) {
                    finalPackBlocked = true;
                    finalPackingMode = false;
                    packTargetSlot = -1;
                    packTargetIsPartial = false;
                    continueAfterPackOrDump();
                    return;
                }
                if (countEmptyMainSlots() <= module.fetchReserveEmptySlots.get()) {
                    packTargetSlot = -1;
                    packTargetIsPartial = false;
                    pauseDueToFullInventory("空潜影盒装箱后仍无空余槽位，请手动整理背包");
                    return;
                }
                packTargetSlot = -1;
                packTargetIsPartial = false;
                continueAfterPackOrDump();
                return;
            }
            // 等待服务端 QuickShulker/AxShulkers 关盒后把最新 CONTAINER 组件同步回客户端，避免下一步立即提取时读到旧空盒
            qsPostCloseTicksLeft = 14;
            qsPostCloseElapsed = 0;
            phase = Phase.PACK_QS_POST_CLOSE_SYNC;
            return;
        }
        packTargetSlot = -1;
        packTargetIsPartial = false;
        if (placedShulkerPos != null && ShulkerBoxUtils.isShulkerBlockAt(mc, placedShulkerPos)) {
            shulkerBreakStarted = false;
            shulkerCountBeforeBreak = ShulkerBoxUtils.countAllShulkerBoxes(mc);
            phaseStartTick = mc.level.getGameTime();
            deadlineTick = phaseStartTick + 160L;
            phase = Phase.PACK_BREAK_SHULKER;
            updateProgress("§b[LitematicaHelper] §d正在挖回潜影盒...");
            return;
        }
        placedShulkerPos = null;
        continueAfterPackOrDump();
    }

    private void tickPackQsPostCloseSync() {
        qsPostCloseElapsed++;
        boolean synced = false;
        if (packTargetSlot >= 0 && packTargetSlot < 36) {
            ItemStack st = mc.player.getInventory().getItem(packTargetSlot);
            ItemContainerContents nowContents = st.isEmpty() ? null : st.get(DataComponents.CONTAINER);
            if (!Objects.equals(nowContents, qsCloseBeforeContents)) {
                synced = true;
            }
        }
        if ((synced && qsPostCloseElapsed >= 2) || --qsPostCloseTicksLeft <= 0) {
            packTargetSlot = -1;
            packTargetIsPartial = false;
            qsCloseBeforeContents = null;
            continueAfterPackOrDump();
        }
    }

    private void tickPackBreakShulker() {
        if (placedShulkerPos == null || !ShulkerBoxUtils.isShulkerBlockAt(mc, placedShulkerPos)) {
            beginPickupDroppedShulker();
            return;
        }
        if (mc.level.getGameTime() >= deadlineTick) {
            placedShulkerPos = null;
            pauseDueToFullInventory("挖回已装箱潜影盒超时，请手动检查坐标后继续");
            return;
        }
        BaritoneContainerHelper.selectAndEquipBestTool(mc, placedShulkerPos);
        Direction face = BaritoneContainerHelper.bestBreakFace(mc.player, placedShulkerPos);
        if (!shulkerBreakStarted) {
            shulkerBreakStarted = mc.gameMode.startDestroyBlock(placedShulkerPos, face);
        } else if (!mc.gameMode.continueDestroyBlock(placedShulkerPos, face)) {
            shulkerBreakStarted = mc.gameMode.startDestroyBlock(placedShulkerPos, face);
        }
        ClientUtils.swing(mc.player, InteractionHand.MAIN_HAND);
    }

    private void beginPickupDroppedShulker() {
        if (placedShulkerPos == null) {
            continueAfterPackOrDump();
            return;
        }
        sawDroppedShulkerEntity = false;
        phaseStartTick = mc.level.getGameTime();
        deadlineTick = phaseStartTick + (BaritoneContainerHelper.isBaritoneAvailable() ? 120L : 25L);
        phase = Phase.PACK_PICKUP_SHULKER;
        updateProgress("§b[LitematicaHelper] §d捡取已装箱潜影盒...");
    }

    private void tickPackPickupShulker() {
        BlockPos anchor = placedShulkerPos != null ? placedShulkerPos : mc.player.blockPosition();
        ItemEntity drop = BaritoneContainerHelper.findDroppedShulker(mc.level, anchor, 6.0D);
        if (drop != null) {
            sawDroppedShulkerEntity = true;
            if (BaritoneContainerHelper.isBaritoneAvailable()) {
                setBaritoneGoal(new GoalBlockPos(drop.blockPosition()));
            }
            if (mc.level.getGameTime() < deadlineTick) {
                return;
            }
        }
        long now = mc.level.getGameTime();
        boolean pickedUp = ShulkerBoxUtils.countAllShulkerBoxes(mc) > shulkerCountBeforeBreak;
        boolean spawnWindowPassed = now - phaseStartTick >= 15L;
        if (pickedUp || (drop == null && (sawDroppedShulkerEntity || spawnWindowPassed)) || now >= deadlineTick) {
            cancelBaritone();
            placedShulkerPos = null;
            continueAfterPackOrDump();
        }
    }

    private void continueAfterPackOrDump() {
        if (tempDropActive && tempDroppedSample != null) {
            tempDropDeadlineTick = mc.level.getGameTime() + 100L;
            phase = Phase.PACK_TEMP_DROP_PICKUP;
            updateProgress("§b[LitematicaHelper] §d捡回暂丢物品...");
            return;
        }
        proceedToDumpOrResume();
    }

    private void proceedToDumpOrResume() {
        // 收集途中仅在盒子已装满 27 格时才送入卸货容器，未满收集盒留在背包继续续装，避免半空盒分散占格
        if (module.fetchDumpEnabled.get() && hasPackedShulkerToDump(true)) {
            ContainerPosition dumpPos = module.getWhitelist().getDumpChest(mc.level.dimension());
            if (dumpPos != null && SelectionChestFinder.isValidOpenableContainer(mc, dumpPos)) {
                beginDumpToChest(dumpPos, false);
                return;
            }
        }
        resumePostPackPhase();
    }

    // ==================== 缺盒现场合成与满包暂丢腾位 ====================

    private boolean hasUsableCraftingTableNow() {
        return AutoCrafter.hasUsableCraftingTable(mc, badCraftTablePositions);
    }

    private boolean canCraftShulkerBoxOnSpot() {
        if (shulkerCraftBlockedInTask || mc.player == null) {
            return false;
        }
        boolean needTable = !hasUsableCraftingTableNow();
        return ShulkerBoxUtils.canCraftShulkerWithTempDrop(mc, collectedItemKeys, needTable);
    }

    private String diagnoseOnSpotShulkerUnavailable() {
        String suffix = module.fetchAutoFindShulkerMaterials.get() ? "" : "，且已关闭自动寻找";
        return ShulkerBoxUtils.diagnoseOnSpotShulkerUnavailable(
                mc, shulkerCraftBlockedInTask, !hasUsableCraftingTableNow(), suffix);
    }

    /**
     * 查找背包中可用于装箱的空潜影盒槽位，自动避开属于投影材料本身的潜影盒数量；
     * 优先选择完全不在投影预留表中的颜色，其次选择超出预留量的富余空盒。
     */
    private int findUsableEmptyShulkerSlot() {
        if (mc.player == null) {
            return -1;
        }
        Inventory inv = mc.player.getInventory();
        Map<String, Integer> emptyCountsByKey = new HashMap<>();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty()
                    && ItemMatchUtils.getSlimefunId(st) == null
                    && ShulkerBoxUtils.isEmptyShulkerBox(st)) {
                String k = ItemMatchUtils.toCacheKey(st);
                if (!k.isEmpty()) {
                    emptyCountsByKey.merge(k, Math.max(1, st.getCount()), Integer::sum);
                }
            }
        }
        if (emptyCountsByKey.isEmpty()) {
            return -1;
        }
        int selected = inv.getSelectedSlot();
        for (int pass = 0; pass < 2; pass++) {
            if (selected >= 0 && selected < 9 && isSlotUsableEmptyShulker(inv.getItem(selected), emptyCountsByKey, pass)) {
                return selected;
            }
            for (int i = 0; i < 9; i++) {
                if (isSlotUsableEmptyShulker(inv.getItem(i), emptyCountsByKey, pass)) {
                    return i;
                }
            }
            for (int i = 9; i < 36; i++) {
                if (isSlotUsableEmptyShulker(inv.getItem(i), emptyCountsByKey, pass)) {
                    return i;
                }
            }
        }
        return -1;
    }

    /**
     * 在背包中寻找最适合续装的已存收集盒（仅限纯收集材料盒，绝不碰玩家私人物品盒）：
     * 优先选择已存有当前待装箱同类材料的盒子（同类里优先含未满堆叠、已用格数更高的盒），
     * 其次选择已用格数最高且仍有空余格位的未满收集盒，尽量把单盒装满到 27/27 再开新盒。
     */
    private int findBestPartiallyFilledCollectedShulkerSlot() {
        if (mc.player == null || collectedItemKeys.isEmpty()) {
            return -1;
        }
        Set<String> deferKeys = (craftingReturnAfterPack && activeCraftStep != null)
                ? collectStepIngredientKeys(activeCraftStep)
                : Set.of();
        List<ItemStack> packableStacks = collectPackableStacksInMainInv(deferKeys);
        if (packableStacks.isEmpty()) {
            return -1;
        }
        Set<String> packableKeys = new HashSet<>();
        for (ItemStack ps : packableStacks) {
            String k = ItemMatchUtils.toCacheKey(ps);
            if (!k.isEmpty()) {
                packableKeys.add(k);
            }
        }

        Inventory inv = mc.player.getInventory();
        int bestSlot = -1;
        boolean bestHasSameType = false;
        boolean bestHasIncompleteMatch = false;
        int bestUsedSlots = -1;
        int bestSameItemSlots = -1;

        for (int i = 0; i < 36; i++) {
            if (exhaustedPartialPackSlots.contains(i)) {
                continue;
            }
            ItemStack st = inv.getItem(i);
            if (!isPackedCollectedShulker(st)) {
                continue;
            }
            List<ItemStack> contents = ShulkerBoxUtils.readShulkerContents(st);
            int usedSlots = contents.size();
            boolean hasEmptySlot = usedSlots < 27;
            int sameItemSlots = 0;
            boolean hasIncompleteMatch = false;
            for (ItemStack inside : contents) {
                if (inside == null || inside.isEmpty()) {
                    continue;
                }
                String ik = ItemMatchUtils.toCacheKey(inside);
                if (packableKeys.contains(ik)) {
                    sameItemSlots++;
                    if (inside.getCount() < inside.getMaxStackSize()
                            && matchesAnyStack(packableStacks, inside)) {
                        hasIncompleteMatch = true;
                    }
                }
            }
            if (!hasEmptySlot && !hasIncompleteMatch) {
                continue;
            }
            boolean hasSameType = sameItemSlots > 0;
            if (bestSlot < 0
                    || (hasSameType != bestHasSameType && hasSameType)
                    || (hasSameType == bestHasSameType
                            && hasIncompleteMatch != bestHasIncompleteMatch
                            && hasIncompleteMatch)
                    || (hasSameType == bestHasSameType
                            && hasIncompleteMatch == bestHasIncompleteMatch
                            && (usedSlots > bestUsedSlots
                                    || (usedSlots == bestUsedSlots && sameItemSlots > bestSameItemSlots)))) {
                bestSlot = i;
                bestHasSameType = hasSameType;
                bestHasIncompleteMatch = hasIncompleteMatch;
                bestUsedSlots = usedSlots;
                bestSameItemSlots = sameItemSlots;
            }
        }
        return bestSlot;
    }

    private List<ItemStack> collectPackableStacksInMainInv(Set<String> deferKeys) {
        if (mc.player == null || collectedItemKeys.isEmpty()) {
            return List.of();
        }
        Inventory inv = mc.player.getInventory();
        Map<String, Integer> totals = new HashMap<>();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && !ShulkerBoxUtils.isShulkerBox(st)) {
                String k = ItemMatchUtils.toCacheKey(st);
                if (collectedItemKeys.contains(k)) {
                    totals.merge(k, st.getCount(), Integer::sum);
                }
            }
        }
        if (totals.isEmpty()) {
            return List.of();
        }
        List<ItemStack> primary = new ArrayList<>();
        List<ItemStack> deferred = new ArrayList<>();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty() || ShulkerBoxUtils.isShulkerBox(st)) {
                continue;
            }
            String key = ItemMatchUtils.toCacheKey(st);
            Integer total = totals.get(key);
            if (total == null) {
                continue;
            }
            int reserved = shulkerPrepReserved.getOrDefault(key, 0);
            if (total - st.getCount() < reserved) {
                continue;
            }
            if (deferKeys.contains(key)) {
                deferred.add(st);
            } else {
                primary.add(st);
            }
        }
        return primary.isEmpty() ? deferred : primary;
    }

    private static boolean matchesAnyStack(List<ItemStack> candidates, ItemStack target) {
        for (ItemStack c : candidates) {
            if (ItemStack.isSameItemSameComponents(c, target)) {
                return true;
            }
        }
        return false;
    }

    private boolean isSlotUsableEmptyShulker(ItemStack stack, Map<String, Integer> emptyCountsByKey, int pass) {
        if (stack.isEmpty()
                || ItemMatchUtils.getSlimefunId(stack) != null
                || !ShulkerBoxUtils.isEmptyShulkerBox(stack)) {
            return false;
        }
        String key = ItemMatchUtils.toCacheKey(stack);
        if (key.isEmpty()) {
            return false;
        }
        int reserved = schematicShulkerReserved.getOrDefault(key, 0);
        if (pass == 0) {
            return reserved <= 0;
        }
        return emptyCountsByKey.getOrDefault(key, 0) > reserved;
    }

    /**
     * 途中可用空潜影盒耗尽且随身散装材料不足时，按「仓库已有空盒 → 随身非空潜影盒合盒材料 → 仓库合盒材料」顺序自动寻找。
     */
    private boolean tryAutoFindShulkerMaterialsForPack() {
        if (!module.fetchAutoFindShulkerMaterials.get()
                || shulkerCraftBlockedInTask
                || shulkerPrepFindRetries >= 6
                || mc.player == null
                || mc.level == null) {
            return false;
        }
        // 优先级 1：先在锁定半径内白名单仓库寻找不与投影材料冲突的已有空潜影盒
        if (tryFetchEmptyShulkerFromWarehouse()) {
            return true;
        }
        boolean needTable = !hasUsableCraftingTableNow();
        int shellsMissing = Math.max(0, 2 - ShulkerBoxUtils.countShulkerShells(mc));
        int chestsHave = ShulkerBoxUtils.countChests(mc);
        boolean needChest = chestsHave < 1;
        int plankEquiv = ShulkerBoxUtils.countPlanks(mc) + ShulkerBoxUtils.countLogs(mc) * 4;
        int planksTotalNeed = (needChest ? 8 : 0) + (needTable ? 4 : 0);
        int planksDeficit = Math.max(0, planksTotalNeed - plankEquiv);
        if (shellsMissing == 0 && planksDeficit == 0) {
            return false;
        }
        if (tryExtractShulkerPrepFromCarried(shellsMissing, needChest, needTable, planksDeficit)) {
            return true;
        }
        return tryFetchShulkerPrepFromWarehouse(shellsMissing, needChest, needTable, plankEquiv);
    }

    private boolean tryFetchEmptyShulkerFromWarehouse() {
        if (mc.level == null
                || mc.player == null
                || lockedAnchorPos == null
                || ChestHistory.INSTANCE == null
                || countEmptyMainSlots() < 1) {
            return false;
        }
        ContainerPosition dumpPos = getExcludedDumpChest();
        List<ContainerPosition> candidates =
                module.getWhitelist().queryInRadius(mc.level.dimension(), lockedAnchorPos, lockedRadius);
        List<WarehouseEmptyShulker> emptyList = FetchInventoryIndex.collectWarehouseEmptyShulkers(
                mc,
                candidates,
                pos -> !failedContainers.contains(pos)
                        && (dumpPos == null || !dumpPos.equals(pos))
                        && SelectionChestFinder.isValidOpenableContainer(mc, pos));
        if (emptyList.isEmpty()) {
            return false;
        }

        // 扣除尚未取完的投影潜影盒目标数量，并优先挑选投影未使用的潜影盒颜色
        WarehouseEmptyShulker best = null;
        boolean bestIsSchematicColor = true;
        int bestSpareCount = 0;
        for (WarehouseEmptyShulker item : emptyList) {
            String key = item.cacheKey();
            ActiveGoal mainGoal = goals.get(key);
            int remainingMainNeed = mainGoal != null ? Math.max(0, mainGoal.remaining) : 0;
            int spare = item.count() - remainingMainNeed;
            if (spare <= 0) {
                continue;
            }
            boolean isSchematicColor = mainGoal != null || schematicShulkerReserved.containsKey(key);
            if (best == null
                    || (bestIsSchematicColor && !isSchematicColor)
                    || (bestIsSchematicColor == isSchematicColor && spare > bestSpareCount)) {
                best = item;
                bestIsSchematicColor = isSchematicColor;
                bestSpareCount = spare;
            }
        }
        if (best == null || best.sample() == null) {
            return false;
        }
        String bestKey = best.cacheKey();
        ItemStack sample = best.sample();
        ActiveGoal existing = prepGoals.get(bestKey);
        if (existing != null) {
            existing.requested += 1;
            existing.remaining += 1;
        } else {
            prepGoals.put(
                    bestKey,
                    new ActiveGoal(new FetchGoalRequest(bestKey, sample, ItemMatchUtils.displayLabel(sample), 1)));
        }
        for (ContainerPosition pos : best.containers()) {
            if (!failedContainers.contains(pos) && (dumpPos == null || !dumpPos.equals(pos))) {
                depletedOrFailed.remove(pos);
            }
        }
        packAfterPrepGoals = true;
        shulkerPrepFindRetries++;
        phase = Phase.PICK_NEXT;
        updateProgress("§b[LitematicaHelper] §d空盒不足，前往仓库寻找已有空潜影盒：" + ItemMatchUtils.displayLabel(sample));
        return true;
    }

    private boolean tryExtractShulkerPrepFromCarried(
            int shellsMissing, boolean needChest, boolean needTable, int planksDeficit) {
        if (mc.player == null) {
            return false;
        }
        CarriedPrepMatch found = findBestCarriedPrep(shellsMissing, needChest, needTable, planksDeficit, true);
        if (found == null) {
            // 满包但随身潜影盒里有合盒材料时，先暂丢 1 格腾出空位再提取
            if (countEmptyMainSlots() == 0
                    && !tempDropActive
                    && findBestCarriedPrep(shellsMissing, needChest, needTable, planksDeficit, false) != null
                    && ShulkerBoxUtils.findTempDropSlotForCraft(mc, collectedItemKeys, needTable) >= 0) {
                beginTempDropForShulkerCraft(true);
                return true;
            }
            return false;
        }
        shulkerPrepFindRetries++;
        extractReturnToPack = true;
        int targetReserve = countMainInvByKey(found.key()) + found.neededCount();
        shulkerPrepReserved.merge(found.key(), targetReserve, Math::max);
        startExtractFromCarriedShulker(found.key(), found.invSlot(), found.neededCount());
        updateProgress("§b[LitematicaHelper] §d从随身潜影盒提取合盒材料：" + ItemMatchUtils.displayLabel(found.sample()));
        return true;
    }

    @Nullable
    private CarriedPrepMatch findBestCarriedPrep(
            int shellsMissing,
            boolean needChest,
            boolean needTable,
            int planksDeficit,
            boolean requireInvSpace) {
        CarriedPrepMatch found = null;
        if (shellsMissing > 0) {
            found = findCarriedPrepCandidate(stack -> stack.is(Items.SHULKER_SHELL), shellsMissing, requireInvSpace);
        }
        if (found == null && needChest) {
            found = findCarriedPrepCandidate(stack -> stack.is(Items.CHEST), 1, requireInvSpace);
        }
        if (found == null && needTable) {
            found = findCarriedPrepCandidate(stack -> stack.is(Items.CRAFTING_TABLE), 1, requireInvSpace);
        }
        if (found == null && planksDeficit > 0) {
            found = findCarriedPrepCandidate(stack -> stack.is(ItemTags.PLANKS), planksDeficit, requireInvSpace);
        }
        if (found == null && planksDeficit > 0) {
            found = findCarriedPrepCandidate(
                    stack -> stack.is(ItemTags.LOGS), (planksDeficit + 3) / 4, requireInvSpace);
        }
        return found;
    }

    @Nullable
    private CarriedPrepMatch findCarriedPrepCandidate(
            Predicate<ItemStack> predicate, int neededCount, boolean requireInvSpace) {
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!ShulkerBoxUtils.isNonEmptyShulkerBox(st)) {
                continue;
            }
            for (ItemStack inside : ShulkerBoxUtils.readShulkerContents(st)) {
                if (inside == null
                        || inside.isEmpty()
                        || ItemMatchUtils.getSlimefunId(inside) != null
                        || !predicate.test(inside)) {
                    continue;
                }
                if (requireInvSpace && countEmptyMainSlots() == 0 && !canMergeIntoMainInv(inside)) {
                    continue;
                }
                String key = ItemMatchUtils.toCacheKey(inside);
                if (!key.isEmpty() && !exhaustedPrepExtractSlots.contains(extractExhaustKey(i, key))) {
                    return new CarriedPrepMatch(i, key, inside.copyWithCount(1), Math.max(1, neededCount));
                }
            }
        }
        return null;
    }

    private record CarriedPrepMatch(int invSlot, String key, ItemStack sample, int neededCount) {}

    private boolean tryFetchShulkerPrepFromWarehouse(
            int shellsMissing, boolean needChest, boolean needTable, int plankEquiv) {
        if (mc.level == null || mc.player == null || lockedAnchorPos == null || ChestHistory.INSTANCE == null) {
            return false;
        }
        ContainerPosition dumpPos = getExcludedDumpChest();
        List<ContainerPosition> candidates =
                module.getWhitelist().queryInRadius(mc.level.dimension(), lockedAnchorPos, lockedRadius);

        record LooseEntry(String key, ItemStack sample, int count, Set<ContainerPosition> containers) {}
        Map<String, LooseEntry> looseMap = new LinkedHashMap<>();
        Map<String, Integer> looseCounts = new LinkedHashMap<>();
        Map<String, ItemStack> looseSamples = new LinkedHashMap<>();
        Map<String, Set<ContainerPosition>> looseContainers = new LinkedHashMap<>();

        for (ContainerPosition pos : candidates) {
            if (failedContainers.contains(pos)
                    || (dumpPos != null && dumpPos.equals(pos))
                    || !SelectionChestFinder.isValidOpenableContainer(mc, pos)) {
                continue;
            }
            ChestHistory.Entry entry = ChestHistory.INSTANCE.getEntry(pos);
            if (entry == null || entry.getInventory() == null) {
                continue;
            }
            Container inv = entry.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack stack = inv.getItem(i);
                if (stack == null || stack.isEmpty() || ItemMatchUtils.getSlimefunId(stack) != null) {
                    continue;
                }
                if (!(stack.is(Items.SHULKER_SHELL)
                        || stack.is(Items.CHEST)
                        || stack.is(Items.CRAFTING_TABLE)
                        || stack.is(ItemTags.PLANKS)
                        || stack.is(ItemTags.LOGS))) {
                    continue;
                }
                String key = ItemMatchUtils.toCacheKey(stack);
                if (key.isEmpty()) {
                    continue;
                }
                looseCounts.merge(key, stack.getCount(), Integer::sum);
                looseSamples.putIfAbsent(key, stack.copyWithCount(1));
                looseContainers.computeIfAbsent(key, k -> new HashSet<>()).add(pos);
            }
        }
        for (Map.Entry<String, Integer> e : looseCounts.entrySet()) {
            looseMap.put(
                    e.getKey(),
                    new LooseEntry(
                            e.getKey(),
                            looseSamples.get(e.getKey()),
                            e.getValue(),
                            looseContainers.getOrDefault(e.getKey(), Set.of())));
        }
        if (looseMap.isEmpty()) {
            return false;
        }

        // 先尝试优先复用仓库现成箱子/工作台，若空槽不足再退化为纯木板/原木方案以减少占用格子数
        Map<String, FetchGoalRequest> chosenPlan = planSingleBoxWarehouseFetch(
                shellsMissing, needChest, needTable, plankEquiv, looseCounts, looseSamples, true);
        if (chosenPlan == null || countNewSlotsNeeded(chosenPlan) > countEmptyMainSlots()) {
            Map<String, FetchGoalRequest> woodOnlyPlan = planSingleBoxWarehouseFetch(
                    shellsMissing, needChest, needTable, plankEquiv, looseCounts, looseSamples, false);
            if (woodOnlyPlan != null && countNewSlotsNeeded(woodOnlyPlan) <= countEmptyMainSlots()) {
                chosenPlan = woodOnlyPlan;
            } else {
                return false;
            }
        }
        if (chosenPlan.isEmpty()) {
            return false;
        }

        for (FetchGoalRequest req : chosenPlan.values()) {
            ActiveGoal existing = prepGoals.get(req.cacheKey());
            if (existing != null) {
                existing.requested += req.amount();
                existing.remaining += req.amount();
            } else {
                prepGoals.put(req.cacheKey(), new ActiveGoal(req));
            }
            int reserveTarget = countMainInvByKey(req.cacheKey()) + req.amount();
            shulkerPrepReserved.merge(req.cacheKey(), reserveTarget, Math::max);
            LooseEntry le = looseMap.get(req.cacheKey());
            if (le != null) {
                for (ContainerPosition pos : le.containers()) {
                    if (!failedContainers.contains(pos) && (dumpPos == null || !dumpPos.equals(pos))) {
                        depletedOrFailed.remove(pos);
                    }
                }
            }
        }
        packAfterPrepGoals = true;
        shulkerPrepFindRetries++;
        phase = Phase.PICK_NEXT;
        updateProgress("§b[LitematicaHelper] §d空盒不足，前往仓库寻找合盒材料...");
        return true;
    }

    @Nullable
    private Map<String, FetchGoalRequest> planSingleBoxWarehouseFetch(
            int shellsMissing,
            boolean needChest,
            boolean needTable,
            int plankEquiv,
            Map<String, Integer> looseCounts,
            Map<String, ItemStack> looseSamples,
            boolean allowDirectChestAndTable) {
        Map<String, FetchGoalRequest> plan = new LinkedHashMap<>();
        if (shellsMissing > 0) {
            String shellKey = ItemMatchUtils.toCacheKey(new ItemStack(Items.SHULKER_SHELL));
            if (looseCounts.getOrDefault(shellKey, 0) < shellsMissing) {
                return null;
            }
            ItemStack sample = looseSamples.getOrDefault(shellKey, new ItemStack(Items.SHULKER_SHELL));
            plan.put(shellKey, new FetchGoalRequest(
                    shellKey, sample, ItemMatchUtils.displayLabel(sample), shellsMissing));
        }

        boolean stillNeedChest = needChest;
        boolean stillNeedTable = needTable;
        if (allowDirectChestAndTable) {
            if (stillNeedTable) {
                String tableKey = ItemMatchUtils.toCacheKey(new ItemStack(Items.CRAFTING_TABLE));
                if (looseCounts.getOrDefault(tableKey, 0) >= 1) {
                    ItemStack sample = looseSamples.getOrDefault(tableKey, new ItemStack(Items.CRAFTING_TABLE));
                    plan.put(tableKey, new FetchGoalRequest(
                            tableKey, sample, ItemMatchUtils.displayLabel(sample), 1));
                    stillNeedTable = false;
                }
            }
            if (stillNeedChest) {
                String chestKey = ItemMatchUtils.toCacheKey(new ItemStack(Items.CHEST));
                if (looseCounts.getOrDefault(chestKey, 0) >= 1) {
                    ItemStack sample = looseSamples.getOrDefault(chestKey, new ItemStack(Items.CHEST));
                    plan.put(chestKey, new FetchGoalRequest(
                            chestKey, sample, ItemMatchUtils.displayLabel(sample), 1));
                    stillNeedChest = false;
                }
            }
        }

        int woodNeed = (stillNeedChest ? 8 : 0) + (stillNeedTable ? 4 : 0);
        int woodMissing = Math.max(0, woodNeed - plankEquiv);
        if (woodMissing > 0) {
            List<Map.Entry<String, Integer>> plankEntries = new ArrayList<>();
            List<Map.Entry<String, Integer>> logEntries = new ArrayList<>();
            for (Map.Entry<String, Integer> e : looseCounts.entrySet()) {
                ItemStack s = looseSamples.get(e.getKey());
                if (s == null || e.getValue() <= 0) {
                    continue;
                }
                if (s.is(ItemTags.PLANKS)) {
                    plankEntries.add(e);
                } else if (s.is(ItemTags.LOGS)) {
                    logEntries.add(e);
                }
            }
            // 按库存从多到少优先选同一种木板或原木，尽量只占 1 个背包槽位
            plankEntries.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
            logEntries.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
            for (Map.Entry<String, Integer> e : plankEntries) {
                if (woodMissing <= 0) {
                    break;
                }
                int take = Math.min(e.getValue(), woodMissing);
                ItemStack s = looseSamples.get(e.getKey());
                plan.put(e.getKey(), new FetchGoalRequest(
                        e.getKey(), s, ItemMatchUtils.displayLabel(s), take));
                woodMissing -= take;
            }
            for (Map.Entry<String, Integer> e : logEntries) {
                if (woodMissing <= 0) {
                    break;
                }
                int logsNeeded = (woodMissing + 3) / 4;
                int takeLogs = Math.min(e.getValue(), logsNeeded);
                ItemStack s = looseSamples.get(e.getKey());
                plan.put(e.getKey(), new FetchGoalRequest(
                        e.getKey(), s, ItemMatchUtils.displayLabel(s), takeLogs));
                woodMissing = Math.max(0, woodMissing - takeLogs * 4);
            }
            if (woodMissing > 0) {
                return null;
            }
        }
        return plan;
    }

    private int countNewSlotsNeeded(Map<String, FetchGoalRequest> reqs) {
        int slots = 0;
        for (FetchGoalRequest req : reqs.values()) {
            if (req.amount() <= 0) {
                continue;
            }
            if (!canMergeIntoMainInv(req.sample())) {
                slots++;
            }
        }
        return slots;
    }

    private boolean canMergeIntoMainInv(ItemStack sample) {
        if (mc.player == null || sample == null || sample.isEmpty()) {
            return false;
        }
        int maxStack = Math.max(1, sample.getMaxStackSize());
        if (maxStack <= 1) {
            return false;
        }
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack cur = inv.getItem(i);
            if (!cur.isEmpty()
                    && ItemStack.isSameItemSameComponents(cur, sample)
                    && cur.getCount() < maxStack) {
                return true;
            }
        }
        return false;
    }

    private int countMainInvByKey(String cacheKey) {
        if (mc.player == null || cacheKey == null || cacheKey.isEmpty()) {
            return 0;
        }
        int total = 0;
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack cur = inv.getItem(i);
            if (!cur.isEmpty() && cacheKey.equals(ItemMatchUtils.toCacheKey(cur))) {
                total += cur.getCount();
            }
        }
        return total;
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
            if (g.remaining > 0 && canMergeIntoMainInv(g.sample)) {
                return true;
            }
        }
        return false;
    }

    private void startOnSpotShulkerCraft() {
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        boolean needTable = !hasUsableCraftingTableNow();
        List<CraftStep> steps = OnSpotShulkerPlanner.buildSingleBoxSteps(
                mc, CraftingRecipeIndex.collectCraftingRecipes(mc), needTable);
        if (steps == null || steps.isEmpty()) {
            shulkerCraftBlockedInTask = true;
            if (tempDropActive && tempDroppedSample != null) {
                tempDropDeadlineTick = mc.level.getGameTime() + 100L;
                phase = Phase.PACK_TEMP_DROP_PICKUP;
                return;
            }
            pauseDueToFullInventory("无法构建现场合成空潜影盒方案（" + diagnoseOnSpotShulkerUnavailable() + "）");
            return;
        }
        savedCraftSteps.clear();
        savedCraftSteps.addAll(pendingCraftSteps);
        savedActiveCraftStep = activeCraftStep;
        savedActiveCraftRemaining = activeCraftRemaining;
        savedCraftingReturnAfterPack = craftingReturnAfterPack;
        craftingShulkerOnSpot = true;
        pendingCraftSteps.clear();
        pendingCraftSteps.addAll(steps);
        activeCraftStep = null;
        activeCraftRemaining = 0;
        craftingReturnAfterPack = false;
        actionCooldown = 1;
        phase = Phase.CRAFT_START;
        updateProgress("§b[LitematicaHelper] §d现场合成空潜影盒...");
    }

    private void finishOnSpotShulkerCraft() {
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        craftingShulkerOnSpot = false;
        pendingCraftSteps.clear();
        pendingCraftSteps.addAll(savedCraftSteps);
        savedCraftSteps.clear();
        activeCraftStep = savedActiveCraftStep;
        savedActiveCraftStep = null;
        activeCraftRemaining = savedActiveCraftRemaining;
        savedActiveCraftRemaining = 0;
        craftingReturnAfterPack = savedCraftingReturnAfterPack;
        savedCraftingReturnAfterPack = false;

        if (findUsableEmptyShulkerSlot() >= 0) {
            updateProgress("§b[LitematicaHelper] §d空潜影盒已合出，继续装箱...");
            phase = Phase.PACK_START;
            return;
        }
        shulkerCraftBlockedInTask = true;
        if (tempDropActive && tempDroppedSample != null) {
            tempDropDeadlineTick = mc.level.getGameTime() + 100L;
            phase = Phase.PACK_TEMP_DROP_PICKUP;
            return;
        }
        pauseDueToFullInventory("现场合成空潜影盒失败，请放入空盒或清空背包后继续");
    }

    private void consumeShulkerPrepStep(CraftStep step, int times) {
        if (step == null || times <= 0 || shulkerPrepReserved.isEmpty()) {
            return;
        }
        for (ItemStack req : step.gridPattern()) {
            if (req == null || req.isEmpty()) {
                continue;
            }
            String key = ItemMatchUtils.toCacheKey(req);
            Integer cur = shulkerPrepReserved.get(key);
            if (cur == null || cur <= 0) {
                continue;
            }
            int next = cur - times;
            if (next <= 0) {
                shulkerPrepReserved.remove(key);
            } else {
                shulkerPrepReserved.put(key, next);
            }
        }
    }

    private void updateSchematicShulkerReservationOnCraft(
            CraftStep step, ItemStack outputStack, String outKey, int stepsDone, int craftedNow) {
        if (step != null && stepsDone > 0 && !schematicShulkerReserved.isEmpty()) {
            for (ItemStack req : step.gridPattern()) {
                if (req == null || req.isEmpty() || !ShulkerBoxUtils.isShulkerBox(req)) {
                    continue;
                }
                String reqKey = ItemMatchUtils.toCacheKey(req);
                Integer cur = schematicShulkerReserved.get(reqKey);
                if (cur == null || cur <= 0) {
                    continue;
                }
                int next = cur - stepsDone;
                if (next <= 0) {
                    schematicShulkerReserved.remove(reqKey);
                } else {
                    schematicShulkerReserved.put(reqKey, next);
                }
            }
        }
        if (craftedNow > 0 && ShulkerBoxUtils.isShulkerBox(outputStack) && !outKey.isEmpty()) {
            schematicShulkerReserved.merge(outKey, craftedNow, Integer::sum);
        }
    }

    private void beginTempDropForShulkerCraft(boolean forPrepExtract) {
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        boolean needTable = !hasUsableCraftingTableNow();
        int dropSlot = ShulkerBoxUtils.findTempDropSlotForCraft(mc, collectedItemKeys, needTable);
        if (dropSlot < 0) {
            pauseDueToFullInventory("背包已满且没有可临时丢弃腾位的物品");
            return;
        }
        ItemStack stack = mc.player.getInventory().getItem(dropSlot);
        tempDropActive = true;
        tempDropThrown = false;
        tempDropForPrepExtract = forPrepExtract;
        tempDropTargetSlot = dropSlot;
        tempDroppedSample = stack.copyWithCount(1);
        tempDroppedCountBefore = countMatchingInMainInv(tempDroppedSample);
        tempDroppedThrowTick = -1L;
        tempDropDeadlineTick = mc.level.getGameTime() + 25L;
        // 先朝脚下低头并等 1 tick，确保服务端收到朝下视角后再丢出物品使其正好落在脚底
        mc.player.setXRot(85.0F);
        phase = Phase.PACK_TEMP_DROP_FREE;
        updateProgress(forPrepExtract
                ? "§b[LitematicaHelper] §d暂丢 1 格物品以从潜影盒提取合盒材料..."
                : "§b[LitematicaHelper] §d暂丢 1 格物品以合成空潜影盒...");
    }

    private void tickPackTempDropFree() {
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            return;
        }
        long now = mc.level.getGameTime();
        if (!tempDropThrown) {
            mc.player.setXRot(85.0F);
            int dropSlot = tempDropTargetSlot;
            if (dropSlot < 0 || dropSlot >= 36 || mc.player.getInventory().getItem(dropSlot).isEmpty()) {
                dropSlot = ShulkerBoxUtils.findTempDropSlotForCraft(
                        mc, collectedItemKeys, !hasUsableCraftingTableNow());
            }
            if (dropSlot < 0) {
                clearTempDropState();
                pauseDueToFullInventory("背包已满且没有可用的空潜影盒");
                return;
            }
            int menuSlot = dropSlot < 9 ? (36 + dropSlot) : dropSlot;
            mc.gameMode.handleContainerInput(
                    mc.player.inventoryMenu.containerId,
                    menuSlot,
                    1,
                    ContainerInput.THROW,
                    mc.player);
            tempDropThrown = true;
            tempDroppedThrowTick = now;
            tempDropDeadlineTick = now + 20L;
            return;
        }
        if (countEmptyMainSlots() > 0) {
            if (tempDropForPrepExtract) {
                tempDropForPrepExtract = false;
                phase = Phase.PACK_START;
            } else {
                startOnSpotShulkerCraft();
            }
            return;
        }
        if (now >= tempDropDeadlineTick) {
            clearTempDropState();
            pauseDueToFullInventory("暂丢物品腾出空位超时");
        }
    }

    private void tickPackTempDropPickup() {
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            return;
        }
        long now = mc.level.getGameTime();
        ItemEntity drop = tempDroppedSample == null
                ? null
                : BaritoneContainerHelper.findDroppedMatchingItem(
                        mc.level, mc.player.blockPosition(), 4.5D, tempDroppedSample);
        int curCount = tempDroppedSample == null ? 0 : countMatchingInMainInv(tempDroppedSample);
        boolean minDelayPassed = tempDroppedThrowTick < 0L || now - tempDroppedThrowTick >= 42L;
        if ((drop == null && (curCount >= tempDroppedCountBefore || minDelayPassed)) || now >= tempDropDeadlineTick) {
            cancelBaritone();
            clearTempDropState();
            if (shulkerCraftBlockedInTask) {
                pauseDueToFullInventory("现场合成空潜影盒失败，请放入空盒或清空背包后继续");
                return;
            }
            proceedToDumpOrResume();
            return;
        }
        if (drop != null && minDelayPassed && BaritoneContainerHelper.isBaritoneAvailable()) {
            setBaritoneGoal(new GoalNear(drop.position(), 0.95D));
        }
    }

    private int countMatchingInMainInv(@Nullable ItemStack sample) {
        if (mc.player == null || sample == null || sample.isEmpty()) {
            return 0;
        }
        int total = 0;
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && ItemMatchUtils.sameItem(st, sample)) {
                total += st.getCount();
            }
        }
        return total;
    }

    private void clearTempDropState() {
        tempDropActive = false;
        tempDropThrown = false;
        tempDropForPrepExtract = false;
        tempDropTargetSlot = -1;
        tempDroppedSample = null;
        tempDroppedCountBefore = 0;
        tempDroppedThrowTick = -1L;
        tempDropDeadlineTick = 0L;
    }

    private void resumePostPackPhase() {
        if (craftingReturnAfterPack) {
            craftingReturnAfterPack = false;
            phase = Phase.CRAFT_START;
        } else {
            phase = Phase.PICK_NEXT;
        }
    }

    // ==================== 指定卸货容器存入已装箱潜影盒与原背包暂存/还原 ====================

    @Nullable
    private ContainerPosition getExcludedDumpChest() {
        if (stashDumpPos != null) {
            return stashDumpPos;
        }
        if (mc.level != null && (module.fetchDumpEnabled.get() || module.fetchStashInventoryInDump.get())) {
            return module.getWhitelist().getDumpChest(mc.level.dimension());
        }
        return null;
    }

    private boolean hasAnyItemInMainInv() {
        if (mc.player == null) {
            return false;
        }
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            if (!inv.getItem(i).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private void finishFetchingOrFinalDump(boolean fromCraft) {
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
        if (!finalDumpAttempted
                && module.fetchDumpEnabled.get()
                && hasPackedShulkerToDump(false)) {
            ContainerPosition dumpPos = module.getWhitelist().getDumpChest(mc.level.dimension());
            if (dumpPos != null && SelectionChestFinder.isValidOpenableContainer(mc, dumpPos)) {
                finalDumpAttempted = true;
                craftingReturnAfterPack = fromCraft;
                beginDumpToChest(dumpPos, true);
                return;
            }
        }

        // 3. 若开局暂存了原背包物品，前往卸货容器逐格取回原位
        if (!stashRestoreAttempted && !stashedSlots.isEmpty() && stashDumpPos != null) {
            stashRestoreAttempted = true;
            craftingReturnAfterPack = fromCraft;
            beginRestoreStashedInventory();
            return;
        }

        beginReturnHome();
    }

    private boolean hasPackedShulkerToDump(boolean fullOnly) {
        if (mc.player == null || collectedItemKeys.isEmpty()) {
            return false;
        }
        Set<String> protectedCraftKeys = collectPendingCraftIngredientKeys();
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            if (isDumpableShulker(inv.getItem(i), protectedCraftKeys, fullOnly)) {
                return true;
            }
        }
        return false;
    }

    private boolean isDumpableShulker(ItemStack stack, Set<String> protectedCraftKeys, boolean fullOnly) {
        if (!isPackedCollectedShulker(stack)) {
            return false;
        }
        if (fullOnly && !isFullShulkerBox(stack)) {
            return false;
        }
        if (protectedCraftKeys.isEmpty()) {
            return true;
        }
        for (ItemStack inside : ShulkerBoxUtils.readShulkerContents(stack)) {
            if (inside == null || inside.isEmpty()) {
                continue;
            }
            if (protectedCraftKeys.contains(ItemMatchUtils.toCacheKey(inside))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isFullShulkerBox(ItemStack stack) {
        return ShulkerBoxUtils.readShulkerContents(stack).size() >= 27;
    }

    private Set<String> collectPendingCraftIngredientKeys() {
        Set<String> keys = new HashSet<>();
        if (craftingShulkerOnSpot) {
            addStepIngredientKeys(savedActiveCraftStep, keys);
            for (CraftStep step : savedCraftSteps) {
                addStepIngredientKeys(step, keys);
            }
        } else {
            addStepIngredientKeys(activeCraftStep, keys);
            for (CraftStep step : pendingCraftSteps) {
                addStepIngredientKeys(step, keys);
            }
        }
        return keys;
    }

    private static Set<String> collectStepIngredientKeys(@Nullable CraftStep step) {
        Set<String> keys = new HashSet<>();
        addStepIngredientKeys(step, keys);
        return keys;
    }

    private static void addStepIngredientKeys(@Nullable CraftStep step, Set<String> out) {
        if (step == null) {
            return;
        }
        for (ItemStack req : step.gridPattern()) {
            if (req == null || req.isEmpty()) {
                continue;
            }
            String key = ItemMatchUtils.toCacheKey(req);
            if (!key.isEmpty()) {
                out.add(key);
            }
        }
    }

    private boolean isPackedCollectedShulker(ItemStack stack) {
        if (!ShulkerBoxUtils.isNonEmptyShulkerBox(stack) || ItemMatchUtils.getSlimefunId(stack) != null) {
            return false;
        }
        List<ItemStack> contents = ShulkerBoxUtils.readShulkerContents(stack);
        if (contents.isEmpty()) {
            return false;
        }
        for (ItemStack inside : contents) {
            if (inside == null || inside.isEmpty()) {
                continue;
            }
            if (!collectedItemKeys.contains(ItemMatchUtils.toCacheKey(inside))) {
                return false;
            }
        }
        return true;
    }

    private void beginDumpToChest(ContainerPosition dumpPos, boolean allowPartial) {
        dumpTargetPos = dumpPos;
        dumpAllowPartial = allowPartial;
        dumpMovedCount = 0;
        BlockPos blockPos = pickCloserBlock(dumpPos);
        currentTargetBlock = blockPos;
        double eyeDistSqr = mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(blockPos));
        if (eyeDistSqr <= BARITONE_CONTAINER_REACH_SQR) {
            beginOpenDumpChest(blockPos);
            return;
        }
        Vec3 curPos = mc.player.position();
        if (module.fetchTravelMode.get() == FetchTravelMode.TELEPORT_THEN_BARITONE) {
            double maxDist = module.fetchMaxTeleportDistance.get();
            if (dumpPos.getCenterPosition().distanceToSqr(curPos) <= (maxDist + 6.0D) * (maxDist + 6.0D)) {
                Vec3 standPos = SelectionChestFinder.findHoverStandPos(mc, blockPos, curPos);
                if (standPos != null) {
                    if (RemoteContainerOps.executeDirectTeleport(mc, curPos, standPos, maxDist)) {
                        RemoteContainerOps.keepAnchoredAtStandPos(mc);
                        setActiveRoute(TeleportRoute.verifying(mc, standPos, maxDist));
                        phase = Phase.DUMP_ROUTE_APPROACH;
                        return;
                    }
                    TeleportRoute planned = TeleportRoute.plan(mc, curPos, standPos, maxDist);
                    if (planned != null) {
                        setActiveRoute(planned);
                        phase = Phase.DUMP_ROUTE_APPROACH;
                        return;
                    }
                }
            }
        }
        if (BaritoneContainerHelper.isBaritoneAvailable()) {
            long now = mc.level.getGameTime();
            double dist = Math.sqrt(dumpPos.getCenterPosition().distanceToSqr(curPos));
            phaseStartTick = now;
            deadlineTick = now + Math.max(200L, (long) (dist * 14.0D));
            setBaritoneGoal(buildContainerBaritoneGoal(dumpPos, blockPos));
            phase = Phase.DUMP_BARITONE_APPROACH;
            updateProgress("§b[LitematicaHelper] §d前往卸货容器存入潜影盒...");
            return;
        }
        dumpTargetPos = null;
        currentTargetBlock = null;
        resumePostPackPhase();
    }

    private void tickDumpBaritoneApproach() {
        if (dumpTargetPos == null || currentTargetBlock == null) {
            cancelBaritone();
            resumePostPackPhase();
            return;
        }
        BlockPos closer = pickCloserBlock(dumpTargetPos);
        if (mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(closer)) <= BARITONE_CONTAINER_REACH_SQR) {
            currentTargetBlock = closer;
            cancelBaritone();
            beginOpenDumpChest(closer);
            return;
        }
        long now = mc.level.getGameTime();
        boolean stalled = now - phaseStartTick >= 6L && !BaritonePathGuard.isPathingActive();
        if (now >= deadlineTick || stalled) {
            cancelBaritone();
            dumpTargetPos = null;
            currentTargetBlock = null;
            resumePostPackPhase();
        }
    }

    private void tickDumpRouteApproach() {
        if (activeRoute == null || dumpTargetPos == null || currentTargetBlock == null) {
            cancelRoute();
            dumpTargetPos = null;
            currentTargetBlock = null;
            resumePostPackPhase();
            return;
        }
        TeleportRoute.State state = activeRoute.tick();
        if (state == TeleportRoute.State.RUNNING) {
            return;
        }
        cancelRoute();
        if (state == TeleportRoute.State.FAILED) {
            dumpTargetPos = null;
            currentTargetBlock = null;
            resumePostPackPhase();
            return;
        }
        beginOpenDumpChest(currentTargetBlock);
    }

    private void beginOpenDumpChest(BlockPos blockPos) {
        sawOpenPacket = false;
        sawContentPacket = false;
        openedScreenTitle = null;
        waitTicksLeft = module.fetchResponseTimeoutTicks.get();
        phase = Phase.DUMP_OPEN_WAIT;
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(blockPos), Direction.UP, blockPos, false);
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
    }

    private void tickDumpOpenWait() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (sawContentPacket && menu != null && menu != mc.player.inventoryMenu) {
            phase = Phase.DUMP_DEPOSIT_ITEMS;
            return;
        }
        if (--waitTicksLeft <= 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            dumpTargetPos = null;
            currentTargetBlock = null;
            resumePostPackPhase();
        }
    }

    private void tickDumpDepositItems() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu) {
            packClosePendingTicks = 0;
            phase = Phase.DUMP_CLOSE_WAIT;
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        Set<String> protectedCraftKeys = collectPendingCraftIngredientKeys();
        for (int slotIdx = topSize; slotIdx < menu.slots.size(); slotIdx++) {
            ItemStack st = menu.getSlot(slotIdx).getItem();
            if (!isDumpableShulker(st, protectedCraftKeys, !dumpAllowPartial)) {
                continue;
            }
            if (!containerHasEmptySlot(menu, topSize)) {
                break;
            }
            mc.gameMode.handleContainerInput(
                    menu.containerId, slotIdx, 0, ContainerInput.QUICK_MOVE, mc.player);
            dumpMovedCount++;
            depositedShulkerCount++;
            actionCooldown = module.fetchPackDelayTicks.get();
            return;
        }
        packClosePendingTicks = 1;
        phase = Phase.DUMP_CLOSE_WAIT;
    }

    private void tickDumpCloseWait() {
        if (packClosePendingTicks > 0) {
            packClosePendingTicks--;
            return;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (dumpTargetPos != null && menu != null && menu != mc.player.inventoryMenu) {
            int topSize = RemoteContainerOps.countTopSlots(menu);
            if (topSize > 0) {
                FetchWhitelistStore.writeToChestHistory(mc, dumpTargetPos, menu, topSize, openedScreenTitle);
            }
        }
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        if (dumpMovedCount > 0) {
            emergencyDumpAttempted = false;
            updateProgress("§b[LitematicaHelper] §d已存入卸货容器 §a" + depositedShulkerCount + " §d盒");
        }
        dumpTargetPos = null;
        currentTargetBlock = null;
        resumePostPackPhase();
    }

    private static boolean containerHasEmptySlot(AbstractContainerMenu menu, int topSize) {
        for (int i = 0; i < topSize && i < menu.slots.size(); i++) {
            if (menu.getSlot(i).getItem().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    // ==================== 开始前暂存原背包至卸货箱 / 结束后取回原位 ====================

    private void beginStashInventoryToDump(ContainerPosition dumpPos) {
        stashDumpPos = dumpPos;
        stashedSlots.clear();
        stashedItemCount = 0;
        BlockPos blockPos = pickCloserBlock(dumpPos);
        currentTargetBlock = blockPos;
        double eyeDistSqr = mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(blockPos));
        if (eyeDistSqr <= BARITONE_CONTAINER_REACH_SQR) {
            beginOpenStashChest(blockPos);
            return;
        }
        Vec3 curPos = mc.player.position();
        if (module.fetchTravelMode.get() == FetchTravelMode.TELEPORT_THEN_BARITONE) {
            double maxDist = module.fetchMaxTeleportDistance.get();
            if (dumpPos.getCenterPosition().distanceToSqr(curPos) <= (maxDist + 6.0D) * (maxDist + 6.0D)) {
                Vec3 standPos = SelectionChestFinder.findHoverStandPos(mc, blockPos, curPos);
                if (standPos != null) {
                    if (RemoteContainerOps.executeDirectTeleport(mc, curPos, standPos, maxDist)) {
                        RemoteContainerOps.keepAnchoredAtStandPos(mc);
                        setActiveRoute(TeleportRoute.verifying(mc, standPos, maxDist));
                        phase = Phase.STASH_ROUTE_APPROACH;
                        return;
                    }
                    TeleportRoute planned = TeleportRoute.plan(mc, curPos, standPos, maxDist);
                    if (planned != null) {
                        setActiveRoute(planned);
                        phase = Phase.STASH_ROUTE_APPROACH;
                        return;
                    }
                }
            }
        }
        if (BaritoneContainerHelper.isBaritoneAvailable()) {
            long now = mc.level.getGameTime();
            double dist = Math.sqrt(dumpPos.getCenterPosition().distanceToSqr(curPos));
            phaseStartTick = now;
            deadlineTick = now + Math.max(200L, (long) (dist * 14.0D));
            setBaritoneGoal(buildContainerBaritoneGoal(dumpPos, blockPos));
            phase = Phase.STASH_BARITONE_APPROACH;
            updateProgress("§b[LitematicaHelper] §d前往卸货容器暂存原背包物品...");
            return;
        }
        stashDumpPos = null;
        currentTargetBlock = null;
        Debug.chat("§e[LitematicaHelper] 卸货容器超出交互距离且无法前往，本次跳过暂存背包");
    }

    private void tickStashBaritoneApproach() {
        if (stashDumpPos == null || currentTargetBlock == null) {
            cancelBaritone();
            finishStashAndBeginFetch();
            return;
        }
        BlockPos closer = pickCloserBlock(stashDumpPos);
        if (mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(closer)) <= BARITONE_CONTAINER_REACH_SQR) {
            currentTargetBlock = closer;
            cancelBaritone();
            beginOpenStashChest(closer);
            return;
        }
        long now = mc.level.getGameTime();
        boolean stalled = now - phaseStartTick >= 6L && !BaritonePathGuard.isPathingActive();
        if (now >= deadlineTick || stalled) {
            cancelBaritone();
            stashDumpPos = null;
            currentTargetBlock = null;
            Debug.chat("§e[LitematicaHelper] 前往卸货容器暂存背包超时，跳过暂存继续收集");
            finishStashAndBeginFetch();
        }
    }

    private void tickStashRouteApproach() {
        if (activeRoute == null || stashDumpPos == null || currentTargetBlock == null) {
            cancelRoute();
            stashDumpPos = null;
            currentTargetBlock = null;
            finishStashAndBeginFetch();
            return;
        }
        TeleportRoute.State state = activeRoute.tick();
        if (state == TeleportRoute.State.RUNNING) {
            return;
        }
        cancelRoute();
        if (state == TeleportRoute.State.FAILED) {
            stashDumpPos = null;
            currentTargetBlock = null;
            Debug.chat("§e[LitematicaHelper] 传送至卸货容器暂存背包失败，跳过暂存继续收集");
            finishStashAndBeginFetch();
            return;
        }
        beginOpenStashChest(currentTargetBlock);
    }

    private void beginOpenStashChest(BlockPos blockPos) {
        sawOpenPacket = false;
        sawContentPacket = false;
        openedScreenTitle = null;
        waitTicksLeft = module.fetchResponseTimeoutTicks.get();
        phase = Phase.STASH_OPEN_WAIT;
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(blockPos), Direction.UP, blockPos, false);
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
    }

    private void tickStashOpenWait() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (sawContentPacket && menu != null && menu != mc.player.inventoryMenu) {
            phase = Phase.STASH_DEPOSIT_ITEMS;
            return;
        }
        if (--waitTicksLeft <= 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            stashDumpPos = null;
            currentTargetBlock = null;
            Debug.chat("§e[LitematicaHelper] 打开卸货容器暂存背包超时，跳过暂存继续收集");
            finishStashAndBeginFetch();
        }
    }

    private void tickStashDepositItems() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu || stashDumpPos == null) {
            packClosePendingTicks = 0;
            phase = Phase.STASH_CLOSE_WAIT;
            return;
        }
        if (!menu.getCarried().isEmpty()) {
            packClosePendingTicks = 1;
            phase = Phase.STASH_CLOSE_WAIT;
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        // 先暂存主背包（9..35），再暂存快捷栏（0..8）；卸货容器空间有限时优先保留快捷栏常用物品
        for (int pass = 0; pass < 2; pass++) {
            int start = pass == 0 ? 9 : 0;
            int end = pass == 0 ? 36 : 9;
            for (int invSlot = start; invSlot < end; invSlot++) {
                int playerMenuSlot = findPlayerMenuSlotForInvIndex(menu, topSize, invSlot);
                if (playerMenuSlot < 0) {
                    continue;
                }
                ItemStack stack = menu.getSlot(playerMenuSlot).getItem();
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                int chestSlot = findEmptyChestSlotForStash(menu, topSize, stack);
                if (chestSlot < 0) {
                    if (!containerHasEmptySlot(menu, topSize)) {
                        packClosePendingTicks = 1;
                        phase = Phase.STASH_CLOSE_WAIT;
                        return;
                    }
                    continue;
                }
                ItemStack expected = stack.copy();
                // 使用精确 PICKUP 点放至独立空箱格，避免 QUICK_MOVE 与卸货箱已有同名物品合并而无法无损还原
                mc.gameMode.handleContainerInput(
                        menu.containerId, playerMenuSlot, 0, ContainerInput.PICKUP, mc.player);
                mc.gameMode.handleContainerInput(
                        menu.containerId, chestSlot, 0, ContainerInput.PICKUP, mc.player);
                if (!menu.getCarried().isEmpty()) {
                    mc.gameMode.handleContainerInput(
                            menu.containerId, playerMenuSlot, 0, ContainerInput.PICKUP, mc.player);
                    continue;
                }
                stashedSlots.add(new StashedSlotRecord(invSlot, chestSlot, expected));
                stashedItemCount++;
                if (ShulkerBoxUtils.isShulkerBox(expected)) {
                    decrementSchematicShulkerReservation(
                            ItemMatchUtils.toCacheKey(expected), Math.max(1, expected.getCount()));
                }
                actionCooldown = module.fetchPackDelayTicks.get();
                updateProgress("§b[LitematicaHelper] §d暂存原背包至卸货容器 §7(" + stashedItemCount + " 格)");
                return;
            }
        }
        packClosePendingTicks = 1;
        phase = Phase.STASH_CLOSE_WAIT;
    }

    private int findEmptyChestSlotForStash(AbstractContainerMenu menu, int topSize, ItemStack stack) {
        int limit = Math.min(topSize, menu.slots.size());
        for (int i = 0; i < limit; i++) {
            if (!menu.getSlot(i).getItem().isEmpty()) {
                continue;
            }
            if (!menu.getSlot(i).mayPlace(stack)) {
                continue;
            }
            boolean alreadyUsed = false;
            for (StashedSlotRecord rec : stashedSlots) {
                if (rec.dumpChestSlot() == i) {
                    alreadyUsed = true;
                    break;
                }
            }
            if (!alreadyUsed) {
                return i;
            }
        }
        return -1;
    }

    private void decrementSchematicShulkerReservation(String key, int amount) {
        if (key == null || key.isEmpty() || amount <= 0 || schematicShulkerReserved.isEmpty()) {
            return;
        }
        Integer cur = schematicShulkerReserved.get(key);
        if (cur == null || cur <= 0) {
            return;
        }
        int next = cur - amount;
        if (next <= 0) {
            schematicShulkerReserved.remove(key);
        } else {
            schematicShulkerReserved.put(key, next);
        }
    }

    private void tickStashCloseWait() {
        if (packClosePendingTicks > 0) {
            packClosePendingTicks--;
            return;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (stashDumpPos != null && menu != null && menu != mc.player.inventoryMenu) {
            int topSize = RemoteContainerOps.countTopSlots(menu);
            if (topSize > 0) {
                FetchWhitelistStore.writeToChestHistory(mc, stashDumpPos, menu, topSize, openedScreenTitle);
            }
        }
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        currentTargetBlock = null;
        if (stashedSlots.isEmpty()) {
            stashDumpPos = null;
        } else if (hasAnyItemInMainInv()) {
            Debug.chat("§e[LitematicaHelper] 卸货容器空间有限，已暂存 " + stashedItemCount + " 格背包物品，其余保留在背包");
        }
        finishStashAndBeginFetch();
    }

    private void finishStashAndBeginFetch() {
        phase = (goals.isEmpty() && prepGoals.isEmpty()) ? Phase.CRAFT_START : Phase.PICK_NEXT;
    }

    private void beginRestoreStashedInventory() {
        if (stashDumpPos == null || stashedSlots.isEmpty()) {
            resumePostPackPhase();
            return;
        }
        if (!SelectionChestFinder.isValidOpenableContainer(mc, stashDumpPos)) {
            Debug.chat(String.format(
                    "§e[LitematicaHelper] 卸货容器（%s）当前不可打开，原有 %d 格暂存物品仍在其中，请手动取回",
                    stashDumpPos.getFirst().getPos().toShortString(),
                    stashedSlots.size()));
            stashedSlots.clear();
            resumePostPackPhase();
            return;
        }
        pendingRestoreSlots.clear();
        pendingRestoreSlots.addAll(stashedSlots);
        restoredItemCount = 0;
        stashOverflowToDumpCount = 0;
        stashUnrestoredCount = 0;
        BlockPos blockPos = pickCloserBlock(stashDumpPos);
        currentTargetBlock = blockPos;
        double eyeDistSqr = mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(blockPos));
        if (eyeDistSqr <= BARITONE_CONTAINER_REACH_SQR) {
            beginOpenRestoreChest(blockPos);
            return;
        }
        Vec3 curPos = mc.player.position();
        if (module.fetchTravelMode.get() == FetchTravelMode.TELEPORT_THEN_BARITONE) {
            double maxDist = module.fetchMaxTeleportDistance.get();
            if (stashDumpPos.getCenterPosition().distanceToSqr(curPos) <= (maxDist + 6.0D) * (maxDist + 6.0D)) {
                Vec3 standPos = SelectionChestFinder.findHoverStandPos(mc, blockPos, curPos);
                if (standPos != null) {
                    if (RemoteContainerOps.executeDirectTeleport(mc, curPos, standPos, maxDist)) {
                        RemoteContainerOps.keepAnchoredAtStandPos(mc);
                        setActiveRoute(TeleportRoute.verifying(mc, standPos, maxDist));
                        phase = Phase.RESTORE_ROUTE_APPROACH;
                        return;
                    }
                    TeleportRoute planned = TeleportRoute.plan(mc, curPos, standPos, maxDist);
                    if (planned != null) {
                        setActiveRoute(planned);
                        phase = Phase.RESTORE_ROUTE_APPROACH;
                        return;
                    }
                }
            }
        }
        if (BaritoneContainerHelper.isBaritoneAvailable()) {
            long now = mc.level.getGameTime();
            double dist = Math.sqrt(stashDumpPos.getCenterPosition().distanceToSqr(curPos));
            phaseStartTick = now;
            deadlineTick = now + Math.max(200L, (long) (dist * 14.0D));
            setBaritoneGoal(buildContainerBaritoneGoal(stashDumpPos, blockPos));
            phase = Phase.RESTORE_BARITONE_APPROACH;
            updateProgress("§b[LitematicaHelper] §d前往卸货容器取回原背包物品...");
            return;
        }
        Debug.chat(String.format(
                "§e[LitematicaHelper] 无法返回卸货容器（%s）取回原背包物品，共 %d 格仍在容器内，请手动取回",
                stashDumpPos.getFirst().getPos().toShortString(),
                stashedSlots.size()));
        stashedSlots.clear();
        currentTargetBlock = null;
        resumePostPackPhase();
    }

    private void tickRestoreBaritoneApproach() {
        if (stashDumpPos == null || currentTargetBlock == null) {
            cancelBaritone();
            resumePostPackPhase();
            return;
        }
        BlockPos closer = pickCloserBlock(stashDumpPos);
        if (mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(closer)) <= BARITONE_CONTAINER_REACH_SQR) {
            currentTargetBlock = closer;
            cancelBaritone();
            beginOpenRestoreChest(closer);
            return;
        }
        long now = mc.level.getGameTime();
        boolean stalled = now - phaseStartTick >= 6L && !BaritonePathGuard.isPathingActive();
        if (now >= deadlineTick || stalled) {
            cancelBaritone();
            Debug.chat(String.format(
                    "§e[LitematicaHelper] 返回卸货容器（%s）超时，原有 %d 格暂存物品仍在其中，请手动取回",
                    stashDumpPos.getFirst().getPos().toShortString(),
                    stashedSlots.size()));
            stashedSlots.clear();
            currentTargetBlock = null;
            resumePostPackPhase();
        }
    }

    private void tickRestoreRouteApproach() {
        if (activeRoute == null || stashDumpPos == null || currentTargetBlock == null) {
            cancelRoute();
            resumePostPackPhase();
            return;
        }
        TeleportRoute.State state = activeRoute.tick();
        if (state == TeleportRoute.State.RUNNING) {
            return;
        }
        cancelRoute();
        if (state == TeleportRoute.State.FAILED) {
            Debug.chat(String.format(
                    "§e[LitematicaHelper] 传送回卸货容器（%s）失败，原有 %d 格暂存物品仍在其中，请手动取回",
                    stashDumpPos.getFirst().getPos().toShortString(),
                    stashedSlots.size()));
            stashedSlots.clear();
            currentTargetBlock = null;
            resumePostPackPhase();
            return;
        }
        beginOpenRestoreChest(currentTargetBlock);
    }

    private void beginOpenRestoreChest(BlockPos blockPos) {
        sawOpenPacket = false;
        sawContentPacket = false;
        openedScreenTitle = null;
        waitTicksLeft = module.fetchResponseTimeoutTicks.get();
        phase = Phase.RESTORE_OPEN_WAIT;
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(blockPos), Direction.UP, blockPos, false);
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
    }

    private void tickRestoreOpenWait() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (sawContentPacket && menu != null && menu != mc.player.inventoryMenu) {
            phase = Phase.RESTORE_TAKE_ITEMS;
            return;
        }
        if (--waitTicksLeft <= 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            if (stashDumpPos != null && !stashedSlots.isEmpty()) {
                Debug.chat(String.format(
                        "§e[LitematicaHelper] 打开卸货容器（%s）取回原背包超时，共 %d 格仍在容器内，请手动取回",
                        stashDumpPos.getFirst().getPos().toShortString(),
                        stashedSlots.size()));
            }
            stashedSlots.clear();
            pendingRestoreSlots.clear();
            currentTargetBlock = null;
            resumePostPackPhase();
        }
    }

    private void tickRestoreTakeItems() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu) {
            packClosePendingTicks = 0;
            phase = Phase.RESTORE_CLOSE_WAIT;
            return;
        }
        if (!menu.getCarried().isEmpty() || pendingRestoreSlots.isEmpty()) {
            packClosePendingTicks = 1;
            phase = Phase.RESTORE_CLOSE_WAIT;
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        Set<Integer> pendingOrigSlots = new HashSet<>();
        for (StashedSlotRecord rec : pendingRestoreSlots) {
            pendingOrigSlots.add(rec.originalInvSlot());
        }

        // 1. 先把占着待还原原位的收集盒/收集物挪到非原位空槽，让原位腾空便于精准归位
        int freeUnreservedMenuSlot = findEmptyPlayerMenuSlot(menu, topSize, pendingOrigSlots, false);
        if (freeUnreservedMenuSlot >= 0) {
            for (StashedSlotRecord rec : pendingRestoreSlots) {
                int origMenuSlot = findPlayerMenuSlotForInvIndex(menu, topSize, rec.originalInvSlot());
                if (origMenuSlot >= 0 && !menu.getSlot(origMenuSlot).getItem().isEmpty()) {
                    mc.gameMode.handleContainerInput(
                            menu.containerId, origMenuSlot, 0, ContainerInput.PICKUP, mc.player);
                    mc.gameMode.handleContainerInput(
                            menu.containerId, freeUnreservedMenuSlot, 0, ContainerInput.PICKUP, mc.player);
                    actionCooldown = module.fetchPackDelayTicks.get();
                    return;
                }
            }
        }

        // 2. 将原位已空的暂存物品直接精准放回原本槽位
        for (int idx = 0; idx < pendingRestoreSlots.size(); idx++) {
            StashedSlotRecord rec = pendingRestoreSlots.get(idx);
            int origMenuSlot = findPlayerMenuSlotForInvIndex(menu, topSize, rec.originalInvSlot());
            if (origMenuSlot < 0 || !menu.getSlot(origMenuSlot).getItem().isEmpty()) {
                continue;
            }
            int chestSlot = resolveStashedChestSlot(menu, topSize, rec);
            pendingRestoreSlots.remove(idx);
            if (chestSlot < 0) {
                stashUnrestoredCount++;
                return;
            }
            mc.gameMode.handleContainerInput(
                    menu.containerId, chestSlot, 0, ContainerInput.PICKUP, mc.player);
            mc.gameMode.handleContainerInput(
                    menu.containerId, origMenuSlot, 0, ContainerInput.PICKUP, mc.player);
            if (!menu.getCarried().isEmpty()) {
                mc.gameMode.handleContainerInput(
                        menu.containerId, chestSlot, 0, ContainerInput.PICKUP, mc.player);
                stashUnrestoredCount++;
                return;
            }
            restoredItemCount++;
            actionCooldown = module.fetchPackDelayTicks.get();
            updateProgress("§b[LitematicaHelper] §d取回原背包物品归位 §7("
                    + restoredItemCount + "/" + stashedItemCount + ")");
            return;
        }

        // 3. 此时背包 36 格已全满且待还原项原位均被占用：若占位物为本次收集盒/收集物，则与卸货槽互换以保证原物归位
        StashedSlotRecord rec = pendingRestoreSlots.removeFirst();
        int origMenuSlot = findPlayerMenuSlotForInvIndex(menu, topSize, rec.originalInvSlot());
        int chestSlot = resolveStashedChestSlot(menu, topSize, rec);
        if (origMenuSlot < 0 || chestSlot < 0) {
            stashUnrestoredCount++;
            return;
        }
        ItemStack occupant = menu.getSlot(origMenuSlot).getItem();
        boolean occupantCanSwapToDump = (isPackedCollectedShulker(occupant)
                        || (!ShulkerBoxUtils.isShulkerBox(occupant)
                                && collectedItemKeys.contains(ItemMatchUtils.toCacheKey(occupant))))
                && menu.getSlot(chestSlot).mayPlace(occupant);
        if (!occupantCanSwapToDump) {
            stashUnrestoredCount++;
            return;
        }
        mc.gameMode.handleContainerInput(
                menu.containerId, chestSlot, 0, ContainerInput.PICKUP, mc.player);
        mc.gameMode.handleContainerInput(
                menu.containerId, origMenuSlot, 0, ContainerInput.PICKUP, mc.player);
        if (!menu.getCarried().isEmpty()) {
            mc.gameMode.handleContainerInput(
                    menu.containerId, chestSlot, 0, ContainerInput.PICKUP, mc.player);
        }
        restoredItemCount++;
        stashOverflowToDumpCount++;
        actionCooldown = module.fetchPackDelayTicks.get();
        updateProgress("§b[LitematicaHelper] §d取回原背包物品归位 §7("
                + restoredItemCount + "/" + stashedItemCount + ")");
    }

    private int resolveStashedChestSlot(
            AbstractContainerMenu menu, int topSize, StashedSlotRecord rec) {
        int limit = Math.min(topSize, menu.slots.size());
        ItemStack expected = rec.expectedStack();
        int preferred = rec.dumpChestSlot();
        if (preferred >= 0 && preferred < limit) {
            ItemStack cur = menu.getSlot(preferred).getItem();
            if (!cur.isEmpty()
                    && ItemStack.isSameItemSameComponents(cur, expected)
                    && cur.getCount() == expected.getCount()) {
                return preferred;
            }
        }
        Set<Integer> claimedByOthers = new HashSet<>();
        for (StashedSlotRecord other : pendingRestoreSlots) {
            if (other != rec && other.dumpChestSlot() >= 0 && other.dumpChestSlot() < limit) {
                ItemStack cur = menu.getSlot(other.dumpChestSlot()).getItem();
                if (!cur.isEmpty() && ItemStack.isSameItemSameComponents(cur, other.expectedStack())) {
                    claimedByOthers.add(other.dumpChestSlot());
                }
            }
        }
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < limit; i++) {
                if (claimedByOthers.contains(i)) {
                    continue;
                }
                ItemStack cur = menu.getSlot(i).getItem();
                if (cur.isEmpty() || !ItemStack.isSameItemSameComponents(cur, expected)) {
                    continue;
                }
                if (pass == 0 && cur.getCount() != expected.getCount()) {
                    continue;
                }
                return i;
            }
        }
        return -1;
    }

    private static int findEmptyPlayerMenuSlot(
            AbstractContainerMenu menu, int topSize, Set<Integer> reservedInvSlots, boolean allowReserved) {
        // 优先使用主背包空槽（9..35），尽量保持快捷栏整洁
        for (int pass = 0; pass < 2; pass++) {
            int start = pass == 0 ? 9 : 0;
            int end = pass == 0 ? 36 : 9;
            for (int invSlot = start; invSlot < end; invSlot++) {
                if (!allowReserved && reservedInvSlots.contains(invSlot)) {
                    continue;
                }
                int menuSlot = findPlayerMenuSlotForInvIndex(menu, topSize, invSlot);
                if (menuSlot >= 0 && menu.getSlot(menuSlot).getItem().isEmpty()) {
                    return menuSlot;
                }
            }
        }
        return -1;
    }

    private void tickRestoreCloseWait() {
        if (packClosePendingTicks > 0) {
            packClosePendingTicks--;
            return;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (stashDumpPos != null && menu != null && menu != mc.player.inventoryMenu) {
            int topSize = RemoteContainerOps.countTopSlots(menu);
            if (topSize > 0) {
                FetchWhitelistStore.writeToChestHistory(mc, stashDumpPos, menu, topSize, openedScreenTitle);
            }
        }
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        stashedSlots.clear();
        pendingRestoreSlots.clear();
        currentTargetBlock = null;
        if (stashOverflowToDumpCount > 0) {
            Debug.chat("§e[LitematicaHelper] 原背包已归位，因背包空间不足有 "
                    + stashOverflowToDumpCount + " 格已收集物品/潜影盒暂存在卸货容器内");
        }
        if (stashUnrestoredCount > 0) {
            Debug.chat("§e[LitematicaHelper] 有 " + stashUnrestoredCount + " 格原暂存物品未能自动取回，请检查卸货容器");
        }
        resumePostPackPhase();
    }

    // ==================== 二期：工作台 / 2×2 自动递归合成 ====================

    private void tickCraftStart() {
        if (activeCraftStep == null) {
            if (pendingCraftSteps.isEmpty()) {
                if (craftingShulkerOnSpot) {
                    finishOnSpotShulkerCraft();
                    return;
                }
                RemoteContainerOps.closeSilentContainerIfOpen(mc);
                finishFetchingOrFinalDump(true);
                return;
            }
            activeCraftStep = pendingCraftSteps.removeFirst();
            activeCraftRemaining = Math.max(0, activeCraftStep.craftTimes());
            craftPackRetriesForStep = 0;
            extractZeroMoveRetriesForStep = 0;
            exhaustedExtractSlots.clear();
        }
        if (activeCraftRemaining <= 0) {
            activeCraftStep = null;
            return;
        }
        if (activeCraftStep.recipe().fits2x2()) {
            if (mc.player.containerMenu != mc.player.inventoryMenu) {
                RemoteContainerOps.closeSilentContainerIfOpen(mc);
                actionCooldown = 1;
                return;
            }
            phase = Phase.CRAFT_FILL_STEP;
            return;
        }
        // 需要 3×3 工作台：先找附近工作台，其次主背包，其次随身潜影盒、多余木板自合、返回起点查找，最后暂停保留步骤
        BlockPos table = AutoCrafter.findNearbyCraftingTable(mc, badCraftTablePositions);
        if (table == null) {
            int tableSlot = AutoCrafter.findCraftingTableInInventory(mc);
            if (tableSlot < 0) {
                if (craftingShulkerOnSpot) {
                    shulkerCraftBlockedInTask = true;
                    finishOnSpotShulkerCraft();
                    return;
                }
                String tableKey = ItemMatchUtils.toCacheKey(new ItemStack(Items.CRAFTING_TABLE));
                int tableShulkerSlot = findCarriedShulkerSlotWithKey(tableKey);
                if (tableShulkerSlot >= 0) {
                    if (countEmptyMainSlots() == 0) {
                        if (module.fetchAutoPackEmptyShulker.get()
                                && hasPackableCollectedItemsInInv()
                                && craftPackRetriesForStep < 4) {
                            craftPackRetriesForStep++;
                            craftingReturnAfterPack = true;
                            phase = Phase.PACK_START;
                            updateProgress("§b[LitematicaHelper] §d提取工作台无空位，准备装箱腾位...");
                            return;
                        }
                        pauseDueToFullInventory("从潜影盒提取工作台时背包已满且无法装箱腾位");
                        return;
                    }
                    startExtractFromCarriedShulker(tableKey, tableShulkerSlot, 1);
                    updateProgress("§b[LitematicaHelper] §d从随身潜影盒提取工作台...");
                    return;
                }
                CraftStep spareTableStep = tryBuildSpareCraftingTableStep();
                if (spareTableStep != null) {
                    int perOut = Math.max(1, activeCraftStep.recipe().output().getCount());
                    pendingCraftSteps.addFirst(new CraftStep(
                            activeCraftStep.recipe(),
                            activeCraftStep.gridPattern(),
                            activeCraftRemaining,
                            activeCraftRemaining * perOut));
                    activeCraftStep = spareTableStep;
                    activeCraftRemaining = 1;
                    phase = Phase.CRAFT_START;
                    updateProgress("§b[LitematicaHelper] §d利用富余木板先合成工作台...");
                    return;
                }
                if (!returnedHomeForCraftTable
                        && lockedAnchorPos != null
                        && mc.player.position().distanceToSqr(lockedAnchorPos) > 25.0D) {
                    returnedHomeForCraftTable = true;
                    returnHomeForCraftTable = true;
                    beginReturnHome();
                    return;
                }
                pauseDueToFullInventory("附近与背包均无工作台，无法执行 3×3 合成，请放置或携带工作台后继续");
                return;
            }
            BlockHitResult hit = AutoCrafter.findTablePlacement(mc, badCraftTablePositions);
            if (hit == null) {
                if (craftingShulkerOnSpot) {
                    shulkerCraftBlockedInTask = true;
                    finishOnSpotShulkerCraft();
                    return;
                }
                pauseDueToFullInventory("附近找不到可放置工作台的空间，请换个宽敞位置后继续");
                return;
            }
            BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
            if (!AutoCrafter.placeCraftingTable(mc, tableSlot, hit)) {
                badCraftTablePositions.add(placePos);
                actionCooldown = 2;
                return;
            }
            placedCraftTablePos = placePos;
            actionCooldown = 3;
            return;
        }
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            actionCooldown = 1;
            return;
        }
        sawOpenPacket = false;
        sawContentPacket = false;
        openingCraftTablePos = table;
        waitTicksLeft = module.fetchResponseTimeoutTicks.get();
        phase = Phase.CRAFT_OPEN_TABLE_WAIT;
        AutoCrafter.openCraftingTable(mc, table);
    }

    private void tickCraftOpenTableWait() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (sawContentPacket && menu != null && menu != mc.player.inventoryMenu) {
            openingCraftTablePos = null;
            phase = Phase.CRAFT_FILL_STEP;
            return;
        }
        if (--waitTicksLeft <= 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            if (openingCraftTablePos != null) {
                badCraftTablePositions.add(openingCraftTablePos);
                openingCraftTablePos = null;
            }
            if (placedCraftTablePos != null) {
                badCraftTablePositions.add(placedCraftTablePos);
                placedCraftTablePos = null;
            }
            if (craftingShulkerOnSpot) {
                shulkerCraftBlockedInTask = true;
                finishOnSpotShulkerCraft();
                return;
            }
            if (badCraftTablePositions.size() < 6) {
                phase = Phase.CRAFT_START;
                return;
            }
            pauseDueToFullInventory("打开工作台多次超时，已保留剩余 3×3 合成步骤，请靠近工作台后继续");
        }
    }

    private void tickCraftFillStep() {
        if (activeCraftStep == null || activeCraftRemaining <= 0) {
            activeCraftStep = null;
            phase = Phase.CRAFT_START;
            return;
        }
        AbstractContainerMenu menu = activeCraftStep.recipe().fits2x2()
                ? mc.player.inventoryMenu
                : mc.player.containerMenu;
        if (!activeCraftStep.recipe().fits2x2() && (menu == null || menu == mc.player.inventoryMenu)) {
            phase = Phase.CRAFT_START;
            return;
        }
        int gridSize = activeCraftStep.recipe().fits2x2() ? 4 : 9;
        ItemStack outSample = activeCraftStep.recipe().output();
        int outPerCraft = Math.max(1, outSample.getCount());
        int craftable = AutoCrafter.maxCraftableBatches(menu, activeCraftStep, activeCraftRemaining);
        if (craftable <= 0) {
            if (craftingShulkerOnSpot) {
                AutoCrafter.clearCraftingGrid(mc, menu, gridSize);
                shulkerCraftBlockedInTask = true;
                finishOnSpotShulkerCraft();
                return;
            }
            // 若随身潜影盒里有缺少的合成原料，先开盒提取再回来继续合成；无空位时先装箱腾位（缺盒则现场多合 1 盒）
            ItemStack missingSample = findFirstMissingIngredientSample(menu, activeCraftStep);
            String missingKey = missingSample == null ? null : ItemMatchUtils.toCacheKey(missingSample);
            int shulkerSlot = (missingKey == null || extractZeroMoveRetriesForStep >= 4)
                    ? -1
                    : findCarriedShulkerSlotWithKey(missingKey);
            if (shulkerSlot >= 0) {
                AutoCrafter.clearCraftingGrid(mc, menu, gridSize);
                if (!activeCraftStep.recipe().fits2x2()) {
                    RemoteContainerOps.closeSilentContainerIfOpen(mc);
                }
                if (countEmptyMainSlots() == 0 && !canMergeIntoMainInv(missingSample)) {
                    if (module.fetchAutoPackEmptyShulker.get()
                            && hasPackableCollectedItemsInInv()
                            && craftPackRetriesForStep < 4) {
                        craftPackRetriesForStep++;
                        craftingReturnAfterPack = true;
                        phase = Phase.PACK_START;
                        updateProgress("§b[LitematicaHelper] §d提取合成原料无空位，准备装箱腾位...");
                        return;
                    }
                    pauseDueToFullInventory("提取合成原料时背包已满且无法装箱腾位");
                    return;
                }
                int neededCount = computeMissingIngredientCount(menu, activeCraftStep, activeCraftRemaining, missingSample);
                startExtractFromCarriedShulker(missingKey, shulkerSlot, neededCount);
                return;
            }
            String itemLabel = missingSample != null ? ItemMatchUtils.displayLabel(missingSample) : "原料";
            String outLabel = ItemMatchUtils.displayLabel(activeCraftStep.recipe().output());
            Debug.chat("§e[LitematicaHelper] 跳过合成 §f"
                    + outLabel
                    + "§e（缺少 "
                    + itemLabel
                    + "，剩余 "
                    + activeCraftRemaining
                    + " 次）");
            AutoCrafter.clearCraftingGrid(mc, menu, gridSize);
            activeCraftStep = null;
            phase = Phase.CRAFT_START;
            return;
        }
        int batch = AutoCrafter.maxBatchesFittingOutputSpace(menu, activeCraftStep, craftable);
        if (batch <= 0) {
            AutoCrafter.clearCraftingGrid(mc, menu, gridSize);
            if (!activeCraftStep.recipe().fits2x2()) {
                RemoteContainerOps.closeSilentContainerIfOpen(mc);
            }
            if (craftingShulkerOnSpot) {
                shulkerCraftBlockedInTask = true;
                finishOnSpotShulkerCraft();
                return;
            }
            if (module.fetchAutoPackEmptyShulker.get() && hasPackableCollectedItemsInInv()) {
                craftingReturnAfterPack = true;
                phase = Phase.PACK_START;
                return;
            }
            pauseDueToFullInventory("合成产物时背包已满且无法装箱");
            return;
        }
        activeCraftBatch = batch;
        activeCraftBeforeCount = AutoCrafter.countMatchingInPlayerSlots(menu, outSample);
        AutoCrafter.fillCraftingGrid(mc, menu, activeCraftStep, batch);
        waitTicksLeft = 1;
        deadlineTick = mc.level.getGameTime() + Math.max(25L, module.fetchResponseTimeoutTicks.get());
        phase = Phase.CRAFT_WAIT_OUTPUT;
        updateProgress("§b[LitematicaHelper] §a合成 §f"
                + ItemMatchUtils.displayLabel(outSample)
                + " §7(本轮 " + (batch * outPerCraft) + " 个)");
    }

    private void tickCraftWaitOutput() {
        if (activeCraftStep == null) {
            phase = Phase.CRAFT_START;
            return;
        }
        AbstractContainerMenu menu = activeCraftStep.recipe().fits2x2()
                ? mc.player.inventoryMenu
                : mc.player.containerMenu;
        if (!activeCraftStep.recipe().fits2x2() && (menu == null || menu == mc.player.inventoryMenu)) {
            phase = Phase.CRAFT_START;
            return;
        }
        if (waitTicksLeft > 0) {
            waitTicksLeft--;
            return;
        }
        int gridSize = activeCraftStep.recipe().fits2x2() ? 4 : 9;
        ItemStack result = menu.getSlot(0).getItem();
        if (!result.isEmpty()) {
            String outKey = ItemMatchUtils.toCacheKey(result);
            int perCraft = Math.max(1, activeCraftStep.recipe().output().getCount());
            mc.gameMode.handleContainerInput(
                    menu.containerId, 0, 0, ContainerInput.QUICK_MOVE, mc.player);
            if (menu.getSlot(0).getItem().isEmpty()) {
                // 服务端会按已限批的 activeCraftBatch 一次结算全部合成；等待 2 tick 同步后再继续，不提前清空合成格
                int stepsDone = Math.max(1, activeCraftBatch);
                int craftedNow = stepsDone * perCraft;
                if (craftingShulkerOnSpot) {
                    consumeShulkerPrepStep(activeCraftStep, stepsDone);
                } else {
                    totalCraftedItems += craftedNow;
                    collectedItemKeys.add(outKey);
                    updateSchematicShulkerReservationOnCraft(activeCraftStep, result, outKey, stepsDone, craftedNow);
                    craftPackRetriesForStep = 0;
                    extractZeroMoveRetriesForStep = 0;
                }
                activeCraftRemaining = Math.max(0, activeCraftRemaining - stepsDone);
                actionCooldown = Math.max(2, module.fetchClickDelayTicks.get());
                if (activeCraftRemaining <= 0) {
                    activeCraftStep = null;
                    phase = Phase.CRAFT_START;
                } else {
                    phase = Phase.CRAFT_FILL_STEP;
                }
                return;
            }
            // 产物格未一次性清空（例如背包空间突发不足），按实际入包数量结算并清空残留后重新检查空间
            int afterCount = AutoCrafter.countMatchingInPlayerSlots(menu, activeCraftStep.recipe().output());
            int gained = Math.max(0, afterCount - activeCraftBeforeCount);
            int stepsDone = gained / perCraft;
            if (stepsDone > 0) {
                if (craftingShulkerOnSpot) {
                    consumeShulkerPrepStep(activeCraftStep, stepsDone);
                } else {
                    int craftedNow = stepsDone * perCraft;
                    totalCraftedItems += craftedNow;
                    collectedItemKeys.add(outKey);
                    updateSchematicShulkerReservationOnCraft(activeCraftStep, result, outKey, stepsDone, craftedNow);
                    craftPackRetriesForStep = 0;
                    extractZeroMoveRetriesForStep = 0;
                }
                activeCraftRemaining = Math.max(0, activeCraftRemaining - stepsDone);
            }
            AutoCrafter.clearCraftingGrid(mc, menu, gridSize);
            actionCooldown = Math.max(2, module.fetchClickDelayTicks.get());
            if (activeCraftRemaining <= 0) {
                activeCraftStep = null;
                phase = Phase.CRAFT_START;
            } else {
                phase = Phase.CRAFT_FILL_STEP;
            }
            return;
        }
        if (mc.level.getGameTime() < deadlineTick) {
            return;
        }
        AutoCrafter.clearCraftingGrid(mc, menu, gridSize);
        if (craftingShulkerOnSpot) {
            shulkerCraftBlockedInTask = true;
            finishOnSpotShulkerCraft();
            return;
        }
        Debug.chat("§e[LitematicaHelper] 跳过合成 §f"
                + ItemMatchUtils.displayLabel(activeCraftStep.recipe().output())
                + "§e（产物格同步超时，剩余 "
                + activeCraftRemaining
                + " 次）");
        activeCraftStep = null;
        phase = Phase.CRAFT_START;
    }

    @Nullable
    private ItemStack findFirstMissingIngredientSample(AbstractContainerMenu menu, CraftStep step) {
        List<ItemStack> pattern = step.gridPattern();
        for (int i = 0; i < pattern.size(); i++) {
            ItemStack req = pattern.get(i);
            if (req == null || req.isEmpty()) {
                continue;
            }
            int occ = 0;
            for (ItemStack other : pattern) {
                if (other != null && !other.isEmpty() && ItemMatchUtils.sameItem(other, req)) {
                    occ++;
                }
            }
            if (AutoCrafter.countMatchingInPlayerSlots(menu, req) < occ) {
                return req;
            }
        }
        return null;
    }

    private int computeMissingIngredientCount(
            AbstractContainerMenu menu, CraftStep step, int remainingCrafts, ItemStack sample) {
        int occPerCraft = 0;
        for (ItemStack req : step.gridPattern()) {
            if (req != null && !req.isEmpty() && ItemMatchUtils.sameItem(req, sample)) {
                occPerCraft++;
            }
        }
        int totalNeed = occPerCraft * Math.max(1, remainingCrafts);
        int have = AutoCrafter.countMatchingInPlayerSlots(menu, sample);
        return Math.max(1, totalNeed - have);
    }

    private int findCarriedShulkerSlotWithKey(String targetKey) {
        if (mc.player == null || targetKey == null || targetKey.isEmpty()) {
            return -1;
        }
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            if (exhaustedExtractSlots.contains(extractExhaustKey(i, targetKey))) {
                continue;
            }
            ItemStack st = inv.getItem(i);
            if (!ShulkerBoxUtils.isNonEmptyShulkerBox(st)) {
                continue;
            }
            for (ItemStack inside : ShulkerBoxUtils.readShulkerContents(st)) {
                if (inside != null && !inside.isEmpty() && targetKey.equals(ItemMatchUtils.toCacheKey(inside))) {
                    return i;
                }
            }
        }
        return -1;
    }

    private void startExtractFromCarriedShulker(String targetKey, int invSlot, int neededCount) {
        extractTargetKey = targetKey;
        extractTargetSlot = invSlot;
        extractNeededCount = Math.max(1, neededCount);
        extractMovedCount = 0;
        extractBlockedByFull = false;
        extractSawRemainingInBox = false;
        if (module.fetchQuickShulkerEnabled.get()) {
            QuickShulkerMode qsMode = module.fetchQuickShulkerMode.get();
            if (quickShulker.canUseMode(qsMode) && quickShulker.tryOpenCarriedShulker(mc, invSlot, qsMode)) {
                extractUsingQuickShulker = true;
                sawOpenPacket = false;
                sawContentPacket = false;
                waitTicksLeft = module.fetchResponseTimeoutTicks.get();
                phase = Phase.EXTRACT_QS_WAIT_OPEN;
                updateProgress("§b[LitematicaHelper] §d快捷开盒提取合成原料...");
                return;
            }
        }
        extractUsingQuickShulker = false;
        BlockHitResult hit = ShulkerBoxUtils.findPlacementTarget(mc, badPlacePositions);
        if (hit == null) {
            markExtractSlotExhausted(invSlot, targetKey);
            finishExtractCycle();
            return;
        }
        BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
        if (!ShulkerBoxUtils.placeFromSlot(mc, invSlot, hit, ShulkerBoxUtils::isNonEmptyShulkerBox)) {
            badPlacePositions.add(placePos);
            markExtractSlotExhausted(invSlot, targetKey);
            finishExtractCycle();
            return;
        }
        extractShulkerPos = placePos;
        waitTicksLeft = 15;
        phase = Phase.EXTRACT_PLACE_WAIT;
    }

    private void tickExtractQsWaitOpen() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (sawContentPacket && menu != null && menu != mc.player.inventoryMenu) {
            phase = Phase.EXTRACT_MOVE_ITEMS;
            return;
        }
        if (--waitTicksLeft <= 0) {
            quickShulker.recoverIfOpenFailed(mc);
            extractUsingQuickShulker = false;
            // 快捷开盒未响应时与装箱一致，自动回退放地开盒模式
            int invSlot = extractTargetSlot;
            if (invSlot >= 0 && invSlot < 36
                    && ShulkerBoxUtils.isNonEmptyShulkerBox(mc.player.getInventory().getItem(invSlot))) {
                BlockHitResult hit = ShulkerBoxUtils.findPlacementTarget(mc, badPlacePositions);
                if (hit != null) {
                    BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
                    if (ShulkerBoxUtils.placeFromSlot(
                            mc, invSlot, hit, ShulkerBoxUtils::isNonEmptyShulkerBox)) {
                        extractShulkerPos = placePos;
                        waitTicksLeft = 15;
                        phase = Phase.EXTRACT_PLACE_WAIT;
                        return;
                    }
                    badPlacePositions.add(placePos);
                }
            }
            markExtractSlotExhausted(extractTargetSlot, extractTargetKey);
            if (!extractReturnToPack) {
                extractZeroMoveRetriesForStep++;
            }
            finishExtractCycle();
        }
    }

    private void tickExtractPlaceWait() {
        if (extractShulkerPos == null) {
            finishExtractCycle();
            return;
        }
        if (ShulkerBoxUtils.isShulkerBlockAt(mc, extractShulkerPos)) {
            sawOpenPacket = false;
            sawContentPacket = false;
            waitTicksLeft = module.fetchResponseTimeoutTicks.get();
            phase = Phase.EXTRACT_OPEN_WAIT;
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, ShulkerBoxUtils.openHitResult(extractShulkerPos));
            return;
        }
        if (--waitTicksLeft <= 0) {
            badPlacePositions.add(extractShulkerPos);
            extractShulkerPos = null;
            if (!extractReturnToPack) {
                extractZeroMoveRetriesForStep++;
            }
            finishExtractCycle();
        }
    }

    private void tickExtractOpenWait() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (sawContentPacket && menu != null && menu != mc.player.inventoryMenu) {
            phase = Phase.EXTRACT_MOVE_ITEMS;
            return;
        }
        if (--waitTicksLeft <= 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            if (extractShulkerPos != null) {
                badPlacePositions.add(extractShulkerPos);
            }
            if (!extractReturnToPack) {
                extractZeroMoveRetriesForStep++;
            }
            shulkerBreakStarted = false;
            shulkerCountBeforeBreak = ShulkerBoxUtils.countAllShulkerBoxes(mc);
            phaseStartTick = mc.level.getGameTime();
            deadlineTick = phaseStartTick + 160L;
            phase = Phase.EXTRACT_BREAK_SHULKER;
        }
    }

    private void tickExtractMoveItems() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu || extractTargetKey == null) {
            packClosePendingTicks = 0;
            phase = Phase.EXTRACT_CLOSE_WAIT;
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        for (int slotIdx = 0; slotIdx < topSize && slotIdx < menu.slots.size(); slotIdx++) {
            ItemStack st = menu.getSlot(slotIdx).getItem();
            if (st.isEmpty() || !extractTargetKey.equals(ItemMatchUtils.toCacheKey(st))) {
                continue;
            }
            if (!playerMenuCanAccept(menu, topSize, st)) {
                extractBlockedByFull = true;
                extractSawRemainingInBox = true;
                break;
            }
            int remainingNeed = extractNeededCount - extractMovedCount;
            if (remainingNeed <= 0) {
                extractSawRemainingInBox = true;
                break;
            }
            int moved = transferUpToAmount(menu, topSize, slotIdx, st, remainingNeed, extractTargetKey);
            if (moved <= 0) {
                extractBlockedByFull = true;
                extractSawRemainingInBox = true;
                break;
            }
            extractMovedCount += moved;
            if (extractMovedCount >= extractNeededCount) {
                if (containerStillHasKey(menu, topSize, extractTargetKey)) {
                    extractSawRemainingInBox = true;
                }
                packClosePendingTicks = 1;
                phase = Phase.EXTRACT_CLOSE_WAIT;
                return;
            }
            actionCooldown = module.fetchClickDelayTicks.get();
            return;
        }
        packClosePendingTicks = 1;
        phase = Phase.EXTRACT_CLOSE_WAIT;
    }

    private void tickExtractCloseWait() {
        if (packClosePendingTicks > 0) {
            packClosePendingTicks--;
            return;
        }
        if (extractUsingQuickShulker && extractTargetSlot >= 0 && extractTargetSlot < 36) {
            ItemStack box = mc.player.getInventory().getItem(extractTargetSlot);
            qsCloseBeforeContents = box.isEmpty() ? null : box.get(DataComponents.CONTAINER);
        } else {
            qsCloseBeforeContents = null;
        }
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        if (extractMovedCount > 0) {
            exhaustedPartialPackSlots.clear();
        }
        if (extractUsingQuickShulker) {
            if (extractTargetSlot >= 0
                    && (!extractSawRemainingInBox || (extractMovedCount == 0 && !extractBlockedByFull))) {
                markExtractSlotExhausted(extractTargetSlot, extractTargetKey);
            }
            if (!extractReturnToPack) {
                if (extractMovedCount > 0) {
                    extractZeroMoveRetriesForStep = 0;
                } else if (!extractBlockedByFull) {
                    extractZeroMoveRetriesForStep++;
                }
            }
            extractUsingQuickShulker = false;
            if (extractMovedCount > 0) {
                qsPostCloseTicksLeft = 10;
                qsPostCloseElapsed = 0;
                phase = Phase.EXTRACT_QS_POST_CLOSE_SYNC;
                return;
            }
            qsCloseBeforeContents = null;
            finishExtractCycle();
            return;
        }
        // 放地提取挖回后盒子可能落入任意空槽，不按旧槽位号拉黑，改用零进展重试上限防止死循环
        if (!extractReturnToPack) {
            if (extractMovedCount > 0) {
                extractZeroMoveRetriesForStep = 0;
            } else if (!extractBlockedByFull) {
                extractZeroMoveRetriesForStep++;
            }
        }
        if (extractShulkerPos != null && ShulkerBoxUtils.isShulkerBlockAt(mc, extractShulkerPos)) {
            shulkerBreakStarted = false;
            shulkerCountBeforeBreak = ShulkerBoxUtils.countAllShulkerBoxes(mc);
            phaseStartTick = mc.level.getGameTime();
            deadlineTick = phaseStartTick + 160L;
            phase = Phase.EXTRACT_BREAK_SHULKER;
            return;
        }
        extractShulkerPos = null;
        finishExtractCycle();
    }

    private void tickExtractQsPostCloseSync() {
        qsPostCloseElapsed++;
        boolean synced = false;
        if (extractTargetSlot >= 0 && extractTargetSlot < 36) {
            ItemStack st = mc.player.getInventory().getItem(extractTargetSlot);
            ItemContainerContents nowContents = st.isEmpty() ? null : st.get(DataComponents.CONTAINER);
            if (!Objects.equals(nowContents, qsCloseBeforeContents)) {
                synced = true;
            }
        }
        if ((synced && qsPostCloseElapsed >= 2) || --qsPostCloseTicksLeft <= 0) {
            qsCloseBeforeContents = null;
            finishExtractCycle();
        }
    }

    /** 检查主背包内扣除剩余合成步骤所需后的富余木板是否足够在 2×2 中先合成 1 个工作台。 */
    @Nullable
    private CraftStep tryBuildSpareCraftingTableStep() {
        if (mc.player == null) {
            return null;
        }
        Map<String, Integer> neededPlanks = new HashMap<>();
        addRemainingStepPlankNeeds(activeCraftStep, activeCraftRemaining, neededPlanks);
        for (CraftStep step : pendingCraftSteps) {
            addRemainingStepPlankNeeds(step, step.craftTimes(), neededPlanks);
        }
        Map<String, Integer> invPlanks = new LinkedHashMap<>();
        Map<String, ItemStack> samples = new LinkedHashMap<>();
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!ItemMatchUtils.isPlainVanillaItem(st) || !st.is(ItemTags.PLANKS)) {
                continue;
            }
            String k = ItemMatchUtils.toCacheKey(st);
            if (!k.isEmpty()) {
                invPlanks.merge(k, st.getCount(), Integer::sum);
                samples.putIfAbsent(k, st.copyWithCount(1));
            }
        }
        List<ItemStack> chosen = new ArrayList<>(4);
        for (Map.Entry<String, Integer> e : invPlanks.entrySet()) {
            int spare = e.getValue() - neededPlanks.getOrDefault(e.getKey(), 0);
            if (spare <= 0) {
                continue;
            }
            ItemStack sample = samples.get(e.getKey());
            int take = Math.min(spare, 4 - chosen.size());
            for (int t = 0; t < take; t++) {
                chosen.add(sample);
            }
            if (chosen.size() >= 4) {
                break;
            }
        }
        if (chosen.size() < 4) {
            return null;
        }
        ItemStack table = new ItemStack(Items.CRAFTING_TABLE);
        List<List<ItemStack>> slots = new ArrayList<>(4);
        for (ItemStack p : chosen) {
            slots.add(List.of(p));
        }
        CraftRecipeDef tableDef = new CraftRecipeDef(table, ItemMatchUtils.toCacheKey(table), true, slots);
        return new CraftStep(tableDef, List.copyOf(chosen), 1, 1);
    }

    private static void addRemainingStepPlankNeeds(
            @Nullable CraftStep step, int times, Map<String, Integer> acc) {
        if (step == null || times <= 0) {
            return;
        }
        for (ItemStack req : step.gridPattern()) {
            if (req != null && !req.isEmpty() && req.is(ItemTags.PLANKS)) {
                String k = ItemMatchUtils.toCacheKey(req);
                if (!k.isEmpty()) {
                    acc.merge(k, times, Integer::sum);
                }
            }
        }
    }

    private void tickExtractBreakShulker() {
        if (extractShulkerPos == null || !ShulkerBoxUtils.isShulkerBlockAt(mc, extractShulkerPos)) {
            if (extractShulkerPos != null) {
                sawDroppedShulkerEntity = false;
                phaseStartTick = mc.level.getGameTime();
                deadlineTick = phaseStartTick + (BaritoneContainerHelper.isBaritoneAvailable() ? 120L : 25L);
                phase = Phase.EXTRACT_PICKUP_SHULKER;
                return;
            }
            extractShulkerPos = null;
            finishExtractCycle();
            return;
        }
        if (mc.level.getGameTime() >= deadlineTick) {
            extractShulkerPos = null;
            finishExtractCycle();
            return;
        }
        BaritoneContainerHelper.selectAndEquipBestTool(mc, extractShulkerPos);
        Direction face = BaritoneContainerHelper.bestBreakFace(mc.player, extractShulkerPos);
        if (!shulkerBreakStarted) {
            shulkerBreakStarted = mc.gameMode.startDestroyBlock(extractShulkerPos, face);
        } else if (!mc.gameMode.continueDestroyBlock(extractShulkerPos, face)) {
            shulkerBreakStarted = mc.gameMode.startDestroyBlock(extractShulkerPos, face);
        }
        ClientUtils.swing(mc.player, InteractionHand.MAIN_HAND);
    }

    private void tickExtractPickupShulker() {
        BlockPos anchor = extractShulkerPos != null ? extractShulkerPos : mc.player.blockPosition();
        ItemEntity drop = BaritoneContainerHelper.findDroppedShulker(mc.level, anchor, 6.0D);
        if (drop != null) {
            sawDroppedShulkerEntity = true;
            if (BaritoneContainerHelper.isBaritoneAvailable()) {
                setBaritoneGoal(new GoalBlockPos(drop.blockPosition()));
            }
            if (mc.level.getGameTime() < deadlineTick) {
                return;
            }
        }
        long now = mc.level.getGameTime();
        boolean pickedUp = ShulkerBoxUtils.countAllShulkerBoxes(mc) > shulkerCountBeforeBreak;
        boolean spawnWindowPassed = now - phaseStartTick >= 15L;
        if (pickedUp || (drop == null && (sawDroppedShulkerEntity || spawnWindowPassed)) || now >= deadlineTick) {
            cancelBaritone();
            extractShulkerPos = null;
            finishExtractCycle();
        }
    }

    private static String extractExhaustKey(int invSlot, @Nullable String targetKey) {
        return invSlot + ":" + (targetKey == null ? "" : targetKey);
    }

    private void markExtractSlotExhausted(int invSlot, @Nullable String targetKey) {
        if (invSlot < 0) {
            return;
        }
        // 按「槽位 + 物品键」标记已取空，避免取空盒内某一种原料后把同一盒子里其余原料也一并跳过
        String exhaustKey = extractExhaustKey(invSlot, targetKey);
        if (extractReturnToPack) {
            exhaustedPrepExtractSlots.add(exhaustKey);
        } else {
            exhaustedExtractSlots.add(exhaustKey);
        }
    }

    private void finishExtractCycle() {
        if (extractReturnToPack) {
            extractReturnToPack = false;
            extractBlockedByFull = false;
            extractSawRemainingInBox = false;
            phase = Phase.PACK_START;
            return;
        }
        boolean needPack = extractBlockedByFull
                && extractMovedCount == 0
                && module.fetchAutoPackEmptyShulker.get()
                && hasPackableCollectedItemsInInv()
                && craftPackRetriesForStep < 4;
        extractBlockedByFull = false;
        extractSawRemainingInBox = false;
        if (needPack) {
            craftPackRetriesForStep++;
            craftingReturnAfterPack = true;
            phase = Phase.PACK_START;
            updateProgress("§b[LitematicaHelper] §d提取合成原料无空位，准备装箱腾位...");
            return;
        }
        phase = Phase.CRAFT_START;
    }

    // ==================== 箱内潜影盒借出拆取精确数量再放回原箱 ====================

    private static String unpackSlotKey(@Nullable ContainerPosition pos, int slotIdx) {
        long blockKey = pos == null ? 0L : pos.getFirst().getPos().asLong();
        return blockKey + ":" + slotIdx;
    }

    private static ItemStack[] snapshotMainInventory(Inventory inv) {
        ItemStack[] snap = new ItemStack[36];
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            snap[i] = st.isEmpty() ? ItemStack.EMPTY : st.copy();
        }
        return snap;
    }

    private static List<ItemStack> snapshotNonEmptyTopStacks(AbstractContainerMenu menu, int topSize) {
        List<ItemStack> list = new ArrayList<>();
        for (int i = 0; i < topSize && i < menu.slots.size(); i++) {
            ItemStack st = menu.getSlot(i).getItem();
            if (!st.isEmpty()) {
                list.add(st.copy());
            }
        }
        return list;
    }

    private static boolean sameShulkerContentList(List<ItemStack> a, List<ItemStack> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            ItemStack sa = a.get(i);
            ItemStack sb = b.get(i);
            if (sa.getCount() != sb.getCount() || !ItemStack.isSameItemSameComponents(sa, sb)) {
                return false;
            }
        }
        return true;
    }

    private static boolean canBorrowAndExtractFromShulker(
            AbstractContainerMenu menu, int topSize, List<ItemStack> matchingSamples) {
        int emptyMainSlots = 0;
        for (int i = topSize; i < menu.slots.size(); i++) {
            var slot = menu.getSlot(i);
            if (!(slot.container instanceof Inventory)
                    || slot.getContainerSlot() < 0
                    || slot.getContainerSlot() >= 36) {
                continue;
            }
            if (slot.getItem().isEmpty()) {
                emptyMainSlots++;
            }
        }
        // 至少留 1 个空位存放借出的潜影盒本体；若有第 2 个空位可直接拆出任意物品
        if (emptyMainSlots <= 0) {
            return false;
        }
        if (emptyMainSlots >= 2) {
            return true;
        }
        // 仅剩 1 个空位（用于拿盒）时，必须能往背包已有同类未满堆叠里继续叠放至少 1 种盒内所需物品
        for (int i = topSize; i < menu.slots.size(); i++) {
            var slot = menu.getSlot(i);
            if (!(slot.container instanceof Inventory)
                    || slot.getContainerSlot() < 0
                    || slot.getContainerSlot() >= 36) {
                continue;
            }
            ItemStack cur = slot.getItem();
            if (cur.isEmpty() || cur.getCount() >= cur.getMaxStackSize()) {
                continue;
            }
            for (ItemStack sample : matchingSamples) {
                if (ItemStack.isSameItemSameComponents(cur, sample)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void beginBorrowShulkerForUnpack(AbstractContainerMenu menu, int slotIdx, ItemStack boxStack) {
        clearUnpackState();
        unpackOriginChest = currentTarget;
        unpackOriginBlock = currentTargetBlock;
        unpackOriginChestSlot = slotIdx;
        unpackOriginalBoxSnapshot = boxStack.copy();
        unpackInvSnapshotBeforeBorrow = snapshotMainInventory(mc.player.getInventory());
        mc.gameMode.handleContainerInput(menu.containerId, slotIdx, 0, ContainerInput.QUICK_MOVE, mc.player);
        waitTicksLeft = 10;
        phase = Phase.UNPACK_CHEST_CLOSE_WAIT;
        updateProgress("§b[LitematicaHelper] §d借出箱内潜影盒准备拆取...");
    }

    private int findNewlyBorrowedBoxSlot() {
        if (mc.player == null || unpackOriginalBoxSnapshot.isEmpty()) {
            return -1;
        }
        Inventory inv = mc.player.getInventory();
        // 优先匹配借出前为空、借出后出现完全相同组件潜影盒的槽位
        if (unpackInvSnapshotBeforeBorrow != null) {
            for (int i = 0; i < 36; i++) {
                ItemStack cur = inv.getItem(i);
                if (unpackInvSnapshotBeforeBorrow[i].isEmpty()
                        && !cur.isEmpty()
                        && ItemStack.isSameItemSameComponents(cur, unpackOriginalBoxSnapshot)) {
                    return i;
                }
            }
            for (int i = 0; i < 36; i++) {
                ItemStack cur = inv.getItem(i);
                if (!ShulkerBoxUtils.isShulkerBox(unpackInvSnapshotBeforeBorrow[i])
                        && ShulkerBoxUtils.isShulkerBox(cur)
                        && cur.getItem() == unpackOriginalBoxSnapshot.getItem()) {
                    return i;
                }
            }
        }
        for (int i = 0; i < 36; i++) {
            ItemStack cur = inv.getItem(i);
            if (!cur.isEmpty() && ItemStack.isSameItemSameComponents(cur, unpackOriginalBoxSnapshot)) {
                return i;
            }
        }
        return -1;
    }

    private int findReturnedUnpackBoxSlot() {
        if (mc.player == null || unpackOriginalBoxSnapshot.isEmpty()) {
            return -1;
        }
        Inventory inv = mc.player.getInventory();
        // 1. 优先用放地破坏前的 36 格快照做差：刚捡回的潜影盒是唯一新出现的同色潜影盒槽位
        if (unpackInvSnapshotBeforeBreak != null) {
            List<Integer> candidates = new ArrayList<>();
            for (int i = 0; i < 36; i++) {
                ItemStack cur = inv.getItem(i);
                if (!ShulkerBoxUtils.isShulkerBox(unpackInvSnapshotBeforeBreak[i])
                        && ShulkerBoxUtils.isShulkerBox(cur)
                        && cur.getItem() == unpackOriginalBoxSnapshot.getItem()) {
                    candidates.add(i);
                }
            }
            if (candidates.size() == 1) {
                return candidates.getFirst();
            }
            if (candidates.size() > 1 && unpackExpectedRemaining != null) {
                for (int idx : candidates) {
                    if (sameShulkerContentList(
                            ShulkerBoxUtils.readShulkerContents(inv.getItem(idx)), unpackExpectedRemaining)) {
                        return idx;
                    }
                }
                return candidates.getFirst();
            }
        }
        // 2. 快捷潜影盒模式未离开过背包：优先检查原槽位
        if (unpackBoxInvSlot >= 0 && unpackBoxInvSlot < 36) {
            ItemStack cur = inv.getItem(unpackBoxInvSlot);
            if (ShulkerBoxUtils.isShulkerBox(cur) && cur.getItem() == unpackOriginalBoxSnapshot.getItem()) {
                return unpackBoxInvSlot;
            }
        }
        // 3. 兜底按盒内剩余内容精确比对
        if (unpackExpectedRemaining != null) {
            for (int i = 0; i < 36; i++) {
                ItemStack cur = inv.getItem(i);
                if (ShulkerBoxUtils.isShulkerBox(cur)
                        && cur.getItem() == unpackOriginalBoxSnapshot.getItem()
                        && sameShulkerContentList(
                                ShulkerBoxUtils.readShulkerContents(cur), unpackExpectedRemaining)) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static int findPlayerMenuSlotForInvIndex(
            AbstractContainerMenu menu, int topSize, int playerInvIndex) {
        if (menu == null || playerInvIndex < 0 || playerInvIndex >= 36) {
            return -1;
        }
        for (int i = topSize; i < menu.slots.size(); i++) {
            var slot = menu.getSlot(i);
            if (slot.container instanceof Inventory && slot.getContainerSlot() == playerInvIndex) {
                return i;
            }
        }
        return -1;
    }

    private void tickUnpackChestCloseWait() {
        if (unpackBoxInvSlot < 0) {
            unpackBoxInvSlot = findNewlyBorrowedBoxSlot();
        }
        if (unpackBoxInvSlot < 0) {
            if (--waitTicksLeft > 0) {
                return;
            }
            // 服务器未把潜影盒移入背包（原盒仍在箱内），拉黑该槽位避免反复尝试
            failedUnpackChestSlots.add(unpackSlotKey(unpackOriginChest, unpackOriginChestSlot));
            ContainerPosition chest = unpackOriginChest;
            BlockPos blk = unpackOriginBlock;
            clearUnpackState();
            AbstractContainerMenu menu = mc.player.containerMenu;
            if (chest != null && menu != null && menu != mc.player.inventoryMenu) {
                currentTarget = chest;
                currentTargetBlock = blk;
                phase = Phase.WITHDRAW_ITEMS;
            } else {
                phase = Phase.PICK_NEXT;
            }
            return;
        }
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        actionCooldown = Math.max(2, module.fetchPackDelayTicks.get());
        phase = Phase.UNPACK_START;
    }

    private void tickUnpackStart() {
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            actionCooldown = 1;
            return;
        }
        if (unpackBoxInvSlot < 0
                || unpackBoxInvSlot >= 36
                || !ShulkerBoxUtils.isNonEmptyShulkerBox(mc.player.getInventory().getItem(unpackBoxInvSlot))) {
            unpackBoxInvSlot = findNewlyBorrowedBoxSlot();
        }
        if (unpackBoxInvSlot < 0) {
            clearUnpackState();
            phase = Phase.PICK_NEXT;
            return;
        }
        if (module.fetchQuickShulkerEnabled.get()) {
            QuickShulkerMode qsMode = module.fetchQuickShulkerMode.get();
            if (quickShulker.canUseMode(qsMode) && quickShulker.tryOpenCarriedShulker(mc, unpackBoxInvSlot, qsMode)) {
                unpackUsingQuickShulker = true;
                sawOpenPacket = false;
                sawContentPacket = false;
                waitTicksLeft = module.fetchResponseTimeoutTicks.get();
                phase = Phase.UNPACK_QS_WAIT_OPEN;
                updateProgress("§b[LitematicaHelper] §d快捷开盒拆取精确材料...");
                return;
            }
        }
        tryPlaceBorrowedShulkerForUnpack();
    }

    private void tryPlaceBorrowedShulkerForUnpack() {
        unpackUsingQuickShulker = false;
        BlockHitResult hit = ShulkerBoxUtils.findPlacementTarget(mc, badPlacePositions);
        if (hit == null) {
            failedUnpackChestSlots.add(unpackSlotKey(unpackOriginChest, unpackOriginChestSlot));
            Debug.chat("§e[LitematicaHelper] 附近找不到可放置潜影盒的空位，正在把潜影盒放回原箱...");
            beginReturnUnpackedShulkerToChest();
            return;
        }
        BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
        if (!ShulkerBoxUtils.placeFromSlot(mc, unpackBoxInvSlot, hit, ShulkerBoxUtils::isNonEmptyShulkerBox)) {
            badPlacePositions.add(placePos);
            failedUnpackChestSlots.add(unpackSlotKey(unpackOriginChest, unpackOriginChestSlot));
            beginReturnUnpackedShulkerToChest();
            return;
        }
        unpackShulkerPos = placePos;
        waitTicksLeft = 15;
        phase = Phase.UNPACK_PLACE_WAIT;
        updateProgress("§b[LitematicaHelper] §d放置潜影盒拆取精确材料...");
    }

    private void tickUnpackQsWaitOpen() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (sawContentPacket && menu != null && menu != mc.player.inventoryMenu) {
            phase = Phase.UNPACK_MOVE_ITEMS;
            return;
        }
        if (--waitTicksLeft <= 0) {
            quickShulker.recoverIfOpenFailed(mc);
            unpackUsingQuickShulker = false;
            tryPlaceBorrowedShulkerForUnpack();
        }
    }

    private void tickUnpackPlaceWait() {
        if (unpackShulkerPos == null) {
            beginReturnUnpackedShulkerToChest();
            return;
        }
        if (ShulkerBoxUtils.isShulkerBlockAt(mc, unpackShulkerPos)) {
            sawOpenPacket = false;
            sawContentPacket = false;
            waitTicksLeft = module.fetchResponseTimeoutTicks.get();
            phase = Phase.UNPACK_OPEN_WAIT;
            mc.gameMode.useItemOn(
                    mc.player, InteractionHand.MAIN_HAND, ShulkerBoxUtils.openHitResult(unpackShulkerPos));
            return;
        }
        if (--waitTicksLeft <= 0) {
            badPlacePositions.add(unpackShulkerPos);
            unpackShulkerPos = null;
            failedUnpackChestSlots.add(unpackSlotKey(unpackOriginChest, unpackOriginChestSlot));
            beginReturnUnpackedShulkerToChest();
        }
    }

    private void tickUnpackOpenWait() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (sawContentPacket && menu != null && menu != mc.player.inventoryMenu) {
            phase = Phase.UNPACK_MOVE_ITEMS;
            return;
        }
        if (--waitTicksLeft <= 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            if (unpackShulkerPos != null) {
                badPlacePositions.add(unpackShulkerPos);
            }
            failedUnpackChestSlots.add(unpackSlotKey(unpackOriginChest, unpackOriginChestSlot));
            startBreakUnpackShulker();
        }
    }

    private void tickUnpackMoveItems() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu) {
            packClosePendingTicks = 0;
            phase = Phase.UNPACK_CLOSE_WAIT;
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        for (int slotIdx = 0; slotIdx < topSize && slotIdx < menu.slots.size(); slotIdx++) {
            ItemStack st = menu.getSlot(slotIdx).getItem();
            if (st.isEmpty() || ShulkerBoxUtils.isShulkerBox(st)) {
                continue;
            }
            String key = ItemMatchUtils.toCacheKey(st);
            ActiveGoal prepGoal = prepGoals.get(key);
            ActiveGoal goal = packAfterPrepGoals ? null : goals.get(key);
            int prepNeed = prepGoal != null ? Math.max(0, prepGoal.remaining) : 0;
            int mainNeed = goal != null ? Math.max(0, goal.remaining) : 0;
            int totalNeed = prepNeed + mainNeed;
            if (totalNeed <= 0) {
                continue;
            }
            if (!playerMenuCanAccept(menu, topSize, st)) {
                unpackBlockedByFull = true;
                continue;
            }
            int moved = transferUpToAmount(menu, topSize, slotIdx, st, totalNeed, key);
            if (moved <= 0) {
                unpackBlockedByFull = true;
                continue;
            }
            unpackMovedTotal += moved;
            recordWithdrawnAmount(key, moved, prepGoal, prepNeed, goal, mainNeed);
            actionCooldown = module.fetchClickDelayTicks.get();
            return;
        }
        unpackExpectedRemaining = snapshotNonEmptyTopStacks(menu, topSize);
        packClosePendingTicks = 1;
        phase = Phase.UNPACK_CLOSE_WAIT;
    }

    private void tickUnpackCloseWait() {
        if (packClosePendingTicks > 0) {
            packClosePendingTicks--;
            return;
        }
        if (unpackUsingQuickShulker && unpackBoxInvSlot >= 0 && unpackBoxInvSlot < 36) {
            ItemStack box = mc.player.getInventory().getItem(unpackBoxInvSlot);
            qsCloseBeforeContents = box.isEmpty() ? null : box.get(DataComponents.CONTAINER);
        } else {
            qsCloseBeforeContents = null;
        }
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        if (unpackUsingQuickShulker) {
            unpackUsingQuickShulker = false;
            if (unpackMovedTotal > 0) {
                qsPostCloseTicksLeft = 10;
                qsPostCloseElapsed = 0;
                phase = Phase.UNPACK_QS_POST_CLOSE_SYNC;
                return;
            }
            qsCloseBeforeContents = null;
            beginReturnUnpackedShulkerToChest();
            return;
        }
        if (unpackShulkerPos != null && ShulkerBoxUtils.isShulkerBlockAt(mc, unpackShulkerPos)) {
            startBreakUnpackShulker();
            return;
        }
        unpackShulkerPos = null;
        beginReturnUnpackedShulkerToChest();
    }

    private void tickUnpackQsPostCloseSync() {
        qsPostCloseElapsed++;
        boolean synced = false;
        if (unpackBoxInvSlot >= 0 && unpackBoxInvSlot < 36) {
            ItemStack st = mc.player.getInventory().getItem(unpackBoxInvSlot);
            ItemContainerContents nowContents = st.isEmpty() ? null : st.get(DataComponents.CONTAINER);
            if (!Objects.equals(nowContents, qsCloseBeforeContents)) {
                synced = true;
            }
        }
        if ((synced && qsPostCloseElapsed >= 2) || --qsPostCloseTicksLeft <= 0) {
            qsCloseBeforeContents = null;
            beginReturnUnpackedShulkerToChest();
        }
    }

    private void startBreakUnpackShulker() {
        // 破坏前快照 36 格背包（此时已拆出的散装材料都在背包内，唯一缺少的就是地上的潜影盒），便于回收后精准定位
        unpackInvSnapshotBeforeBreak = snapshotMainInventory(mc.player.getInventory());
        shulkerBreakStarted = false;
        shulkerCountBeforeBreak = ShulkerBoxUtils.countAllShulkerBoxes(mc);
        phaseStartTick = mc.level.getGameTime();
        deadlineTick = phaseStartTick + 160L;
        phase = Phase.UNPACK_BREAK_SHULKER;
        updateProgress("§b[LitematicaHelper] §d正在挖起潜影盒准备放回原箱...");
    }

    private void tickUnpackBreakShulker() {
        if (unpackShulkerPos == null || !ShulkerBoxUtils.isShulkerBlockAt(mc, unpackShulkerPos)) {
            if (unpackShulkerPos != null) {
                sawDroppedShulkerEntity = false;
                phaseStartTick = mc.level.getGameTime();
                deadlineTick = phaseStartTick + (BaritoneContainerHelper.isBaritoneAvailable() ? 120L : 25L);
                phase = Phase.UNPACK_PICKUP_SHULKER;
                return;
            }
            unpackShulkerPos = null;
            beginReturnUnpackedShulkerToChest();
            return;
        }
        if (mc.level.getGameTime() >= deadlineTick) {
            BlockPos pos = unpackShulkerPos;
            clearUnpackState();
            pauseDueToFullInventory("挖起拆盒潜影盒超时（坐标 " + pos.toShortString() + "），请手动回收后继续");
            return;
        }
        BaritoneContainerHelper.selectAndEquipBestTool(mc, unpackShulkerPos);
        Direction face = BaritoneContainerHelper.bestBreakFace(mc.player, unpackShulkerPos);
        if (!shulkerBreakStarted) {
            shulkerBreakStarted = mc.gameMode.startDestroyBlock(unpackShulkerPos, face);
        } else if (!mc.gameMode.continueDestroyBlock(unpackShulkerPos, face)) {
            shulkerBreakStarted = mc.gameMode.startDestroyBlock(unpackShulkerPos, face);
        }
        ClientUtils.swing(mc.player, InteractionHand.MAIN_HAND);
    }

    private void tickUnpackPickupShulker() {
        BlockPos anchor = unpackShulkerPos != null ? unpackShulkerPos : mc.player.blockPosition();
        ItemEntity drop = BaritoneContainerHelper.findDroppedShulker(mc.level, anchor, 6.0D);
        if (drop != null) {
            sawDroppedShulkerEntity = true;
            if (BaritoneContainerHelper.isBaritoneAvailable()) {
                setBaritoneGoal(new GoalBlockPos(drop.blockPosition()));
            }
            if (mc.level.getGameTime() < deadlineTick) {
                return;
            }
        }
        long now = mc.level.getGameTime();
        boolean pickedUp = ShulkerBoxUtils.countAllShulkerBoxes(mc) > shulkerCountBeforeBreak;
        boolean spawnWindowPassed = now - phaseStartTick >= 15L;
        if (pickedUp || (drop == null && (sawDroppedShulkerEntity || spawnWindowPassed)) || now >= deadlineTick) {
            cancelBaritone();
            unpackShulkerPos = null;
            unpackBoxInvSlot = findReturnedUnpackBoxSlot();
            beginReturnUnpackedShulkerToChest();
        }
    }

    private void beginReturnUnpackedShulkerToChest() {
        int slot = findReturnedUnpackBoxSlot();
        if (slot < 0) {
            clearUnpackState();
            pauseDueToFullInventory("未在背包中定位到拆出的潜影盒，已暂停以免丢失，请检查背包与地面后继续");
            return;
        }
        unpackBoxInvSlot = slot;
        if (unpackOriginChest == null || !SelectionChestFinder.isValidOpenableContainer(mc, unpackOriginChest)) {
            int slotNum = unpackBoxInvSlot + 1;
            clearUnpackState();
            pauseDueToFullInventory("原箱已不可访问，拆出的潜影盒保留在背包第 " + slotNum + " 格，请手动放回后继续");
            return;
        }
        BlockPos closer = pickCloserBlock(unpackOriginChest);
        unpackOriginBlock = closer;
        if (mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(closer)) <= BARITONE_CONTAINER_REACH_SQR) {
            beginOpenUnpackReturnChest(closer);
            return;
        }
        Vec3 curPos = mc.player.position();
        if (module.fetchTravelMode.get() == FetchTravelMode.TELEPORT_THEN_BARITONE) {
            double maxDist = module.fetchMaxTeleportDistance.get();
            if (unpackOriginChest.getCenterPosition().distanceToSqr(curPos) <= (maxDist + 6.0D) * (maxDist + 6.0D)) {
                Vec3 standPos = SelectionChestFinder.findHoverStandPos(mc, closer, curPos);
                if (standPos != null) {
                    if (RemoteContainerOps.executeDirectTeleport(mc, curPos, standPos, maxDist)) {
                        RemoteContainerOps.keepAnchoredAtStandPos(mc);
                        if (standPos.distanceToSqr(curPos) > 1.0E-4D) {
                            setActiveRoute(TeleportRoute.verifying(mc, standPos, maxDist));
                            phase = Phase.UNPACK_RETURN_ROUTE;
                            phaseStartTick = mc.level.getGameTime();
                            updateProgress("§b[LitematicaHelper] §d传送返回原箱放回潜影盒...");
                            return;
                        }
                        beginOpenUnpackReturnChest(closer);
                        return;
                    }
                    TeleportRoute planned = TeleportRoute.plan(mc, curPos, standPos, maxDist);
                    if (planned != null) {
                        setActiveRoute(planned);
                        phase = Phase.UNPACK_RETURN_ROUTE;
                        phaseStartTick = mc.level.getGameTime();
                        updateProgress("§b[LitematicaHelper] §d传送返回原箱放回潜影盒...");
                        return;
                    }
                }
            }
        }
        if (BaritoneContainerHelper.isBaritoneAvailable()) {
            long now = mc.level.getGameTime();
            double dist = Math.sqrt(unpackOriginChest.getCenterPosition().distanceToSqr(curPos));
            phaseStartTick = now;
            deadlineTick = now + Math.max(120L, (long) (dist * 14.0D));
            setBaritoneGoal(buildContainerBaritoneGoal(unpackOriginChest, closer));
            phase = Phase.UNPACK_RETURN_BARITONE;
            updateProgress("§b[LitematicaHelper] §d返回原箱放回潜影盒...");
            return;
        }
        int slotNum = unpackBoxInvSlot + 1;
        clearUnpackState();
        pauseDueToFullInventory("超出原箱交互距离且未安装 Baritone，潜影盒保留在背包第 " + slotNum + " 格，请手动放回后继续");
    }

    private void tickUnpackReturnBaritone() {
        if (unpackOriginChest == null || unpackOriginBlock == null) {
            cancelBaritone();
            clearUnpackState();
            pauseDueToFullInventory("放回潜影盒时原箱状态丢失，已暂停以免丢失物品");
            return;
        }
        BlockPos closer = pickCloserBlock(unpackOriginChest);
        if (mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(closer)) <= BARITONE_CONTAINER_REACH_SQR) {
            unpackOriginBlock = closer;
            cancelBaritone();
            beginOpenUnpackReturnChest(closer);
            return;
        }
        long now = mc.level.getGameTime();
        boolean stalled = now - phaseStartTick >= 6L && !BaritonePathGuard.isPathingActive();
        if (now >= deadlineTick || stalled) {
            cancelBaritone();
            int slotNum = unpackBoxInvSlot + 1;
            clearUnpackState();
            pauseDueToFullInventory("无法走回原箱放回潜影盒，盒子保留在背包第 " + slotNum + " 格，请手动放回后继续");
        }
    }

    private void tickUnpackReturnRoute() {
        if (activeRoute == null || unpackOriginChest == null || unpackOriginBlock == null) {
            cancelRoute();
            clearUnpackState();
            pauseDueToFullInventory("传送返回原箱失败，拆出的潜影盒仍在背包中，请手动放回后继续");
            return;
        }
        TeleportRoute.State state = activeRoute.tick();
        if (state == TeleportRoute.State.RUNNING) {
            return;
        }
        cancelRoute();
        if (state == TeleportRoute.State.FAILED) {
            int slotNum = unpackBoxInvSlot + 1;
            clearUnpackState();
            pauseDueToFullInventory("传送返回原箱失败，拆出的潜影盒保留在背包第 " + slotNum + " 格，请手动放回后继续");
            return;
        }
        beginOpenUnpackReturnChest(unpackOriginBlock);
    }

    private void beginOpenUnpackReturnChest(BlockPos blockPos) {
        sawOpenPacket = false;
        sawContentPacket = false;
        openedScreenTitle = null;
        waitTicksLeft = module.fetchResponseTimeoutTicks.get();
        phase = Phase.UNPACK_RETURN_OPEN_WAIT;
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(blockPos), Direction.UP, blockPos, false);
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
    }

    private void tickUnpackReturnOpenWait() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (sawContentPacket && menu != null && menu != mc.player.inventoryMenu) {
            phase = Phase.UNPACK_RETURN_DEPOSIT;
            return;
        }
        if (--waitTicksLeft <= 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            int slotNum = unpackBoxInvSlot + 1;
            clearUnpackState();
            pauseDueToFullInventory("重新打开原箱超时，拆出的潜影盒保留在背包第 " + slotNum + " 格，请手动放回后继续");
        }
    }

    private void tickUnpackReturnDeposit() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu || unpackOriginChest == null) {
            int slotNum = unpackBoxInvSlot + 1;
            clearUnpackState();
            pauseDueToFullInventory("放回潜影盒时原箱意外关闭，盒子保留在背包第 " + slotNum + " 格，请手动放回后继续");
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        int menuSlot = findPlayerMenuSlotForInvIndex(menu, topSize, unpackBoxInvSlot);
        if (menuSlot < 0
                || !ShulkerBoxUtils.isShulkerBox(menu.getSlot(menuSlot).getItem())
                || menu.getSlot(menuSlot).getItem().getItem() != unpackOriginalBoxSnapshot.getItem()) {
            unpackBoxInvSlot = findReturnedUnpackBoxSlot();
            menuSlot = findPlayerMenuSlotForInvIndex(menu, topSize, unpackBoxInvSlot);
        }
        if (menuSlot < 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            clearUnpackState();
            pauseDueToFullInventory("未在背包中找到待放回原箱的潜影盒，已暂停请核对背包");
            return;
        }
        if (!SilentContainerUtils.hasEmptyTopSlot(menu, topSize)) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            int slotNum = unpackBoxInvSlot + 1;
            clearUnpackState();
            pauseDueToFullInventory("原箱已满无法放回潜影盒，盒子保留在背包第 " + slotNum + " 格，请手动处理后继续");
            return;
        }
        mc.gameMode.handleContainerInput(menu.containerId, menuSlot, 0, ContainerInput.QUICK_MOVE, mc.player);
        unpackReturnMenuSlot = menuSlot;
        unpackReturnWaitTicks = 12;
        packClosePendingTicks = Math.max(2, module.fetchClickDelayTicks.get());
        phase = Phase.UNPACK_RETURN_CLOSE_SYNC;
        updateProgress("§b[LitematicaHelper] §d已将潜影盒放回原箱...");
    }

    private void tickUnpackReturnCloseSync() {
        if (packClosePendingTicks > 0) {
            packClosePendingTicks--;
            return;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu || unpackOriginChest == null) {
            clearUnpackState();
            phase = Phase.PICK_NEXT;
            return;
        }
        if (unpackReturnMenuSlot >= 0
                && unpackReturnMenuSlot < menu.slots.size()
                && !menu.getSlot(unpackReturnMenuSlot).getItem().isEmpty()) {
            if (--unpackReturnWaitTicks > 0) {
                return;
            }
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            int slotNum = unpackBoxInvSlot + 1;
            clearUnpackState();
            pauseDueToFullInventory("服务器未确认潜影盒放回原箱，盒子仍在背包第 " + slotNum + " 格，请手动放回后继续");
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        if (topSize > 0) {
            FetchWhitelistStore.writeToChestHistory(mc, unpackOriginChest, menu, topSize, openedScreenTitle);
        }
        boolean wasBlocked = unpackBlockedByFull;
        int movedTotal = unpackMovedTotal;
        ContainerPosition originChest = unpackOriginChest;
        BlockPos originBlock = unpackOriginBlock;
        int originSlot = unpackOriginChestSlot;
        if (movedTotal == 0 && !wasBlocked) {
            failedUnpackChestSlots.add(unpackSlotKey(originChest, originSlot));
        }
        clearUnpackState();

        boolean needPackNow = wasBlocked
                || (!packAfterPrepGoals
                        && module.fetchAutoPackEmptyShulker.get()
                        && countEmptyMainSlots() <= module.fetchReserveEmptySlots.get()
                        && hasPackableCollectedItemsInInv());
        if (needPackNow) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            if (wasBlocked && !packAfterPrepGoals) {
                packNeededAfterWithdraw = true;
            }
            currentTarget = null;
            currentTargetBlock = null;
            phase = Phase.PICK_NEXT;
            return;
        }
        // 原箱仍处于打开状态且背包尚有空位，直接继续检查该箱其余潜影盒/散装槽位，免去重复开关箱
        currentTarget = originChest;
        currentTargetBlock = originBlock;
        actionCooldown = module.fetchClickDelayTicks.get();
        phase = Phase.WITHDRAW_ITEMS;
    }

    private void pauseDueToFullInventory(String msg) {
        cancelBaritone();
        cancelRoute();
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        mode = Mode.PAUSED_FULL;
        phase = Phase.PAUSED_FULL;
        progressBar.finish("§e[LitematicaHelper] 已暂停：" + msg + "（/!!lh resume 继续，/!!lh stop 结束）");
    }

    // ==================== 返回锁定起点 ====================

    private void beginReturnHome() {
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
                    updateProgress(returnHomeForCraftTable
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
            updateProgress(returnHomeForCraftTable
                    ? "§b[LitematicaHelper] §3Baritone 返回起点寻找工作台..."
                    : "§b[LitematicaHelper] §3Baritone 返回锁定起点...");
            return;
        }
        onArrivedAtHome();
    }

    private void onArrivedAtHome() {
        if (returnHomeForCraftTable) {
            returnHomeForCraftTable = false;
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
        String summary = String.format(
                "§a[LitematicaHelper] 自动收集完成：收齐 %d 种 / 取出 %d 个%s，装箱 %d 盒%s%s%s（锁定起点半径 %s）",
                satisfiedTypes,
                totalCollectedItems,
                totalCraftedItems > 0 ? String.format("，自动合成 %d 个", totalCraftedItems) : "",
                packedShulkerCount,
                depositedShulkerCount > 0 ? String.format("（存入卸货容器 %d 盒）", depositedShulkerCount) : "",
                restoredItemCount > 0 ? String.format("，已取回原背包 %d 格", restoredItemCount) : "",
                shortfallTypes > 0 ? String.format(" | §e仍缺 %d 种 / %d 个", shortfallTypes, shortfallTotal) : "",
                formatRadius(lockedRadius));
        boolean openShop = (shortfallTypes > 0 || hadMissingOnStart)
                && module.fetchOpenShopOnShortfall.get()
                && sourceMaterialList != null;
        MaterialListBase listForShop = sourceMaterialList;
        clearAllState();
        progressBar.finish(summary);
        if (openShop && listForShop != null) {
            ClientUtils.setScreen(mc, new LitematicaMaterialBuyScreen(ClientUtils.getScreen(mc), listForShop));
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

    private int countEmptyMainSlots() {
        if (mc.player == null) {
            return 0;
        }
        Inventory inv = mc.player.getInventory();
        int empty = 0;
        for (int i = 0; i < 36; i++) {
            if (inv.getItem(i).isEmpty()) {
                empty++;
            }
        }
        return empty;
    }

    private boolean hasPackableCollectedItemsInInv() {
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

    private int transferUpToAmount(
            AbstractContainerMenu menu,
            int topSize,
            int fromSlot,
            ItemStack stack,
            int desiredAmount,
            String key) {
        if (desiredAmount <= 0 || stack == null || stack.isEmpty()) {
            return 0;
        }
        int beforeInv = countPlayerItemInMenu(menu, topSize, key);
        int beforeSlotCount = stack.getCount();
        if (beforeSlotCount <= desiredAmount) {
            mc.gameMode.handleContainerInput(
                    menu.containerId, fromSlot, 0, ContainerInput.QUICK_MOVE, mc.player);
        } else {
            if (!menu.getCarried().isEmpty()) {
                return 0;
            }
            int toSlot = findMainInvTargetSlot(menu, topSize, stack);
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
        int afterInv = countPlayerItemInMenu(menu, topSize, key);
        int moved = Math.max(0, afterInv - beforeInv);
        if (moved <= 0) {
            int afterSlotCount = menu.getSlot(fromSlot).getItem().getCount();
            moved = Math.max(0, beforeSlotCount - afterSlotCount);
        }
        return moved;
    }

    private static int findMainInvTargetSlot(AbstractContainerMenu menu, int topSize, ItemStack item) {
        if (menu == null || item == null || item.isEmpty()) {
            return -1;
        }
        int maxStack = Math.max(1, item.getMaxStackSize());
        int totalSlots = menu.slots.size();
        for (int i = topSize; i < totalSlots; i++) {
            var slot = menu.getSlot(i);
            if (!(slot.container instanceof Inventory)
                    || slot.getContainerSlot() < 0
                    || slot.getContainerSlot() >= 36) {
                continue;
            }
            ItemStack cur = slot.getItem();
            if (!cur.isEmpty()
                    && ItemStack.isSameItemSameComponents(cur, item)
                    && cur.getCount() < maxStack) {
                return i;
            }
        }
        for (int i = topSize; i < totalSlots; i++) {
            var slot = menu.getSlot(i);
            if (!(slot.container instanceof Inventory)
                    || slot.getContainerSlot() < 0
                    || slot.getContainerSlot() >= 36) {
                continue;
            }
            if (slot.getItem().isEmpty()) {
                return i;
            }
        }
        return -1;
    }

    private static boolean containerStillHasKey(AbstractContainerMenu menu, int topSize, String key) {
        if (menu == null || key == null || key.isEmpty()) {
            return false;
        }
        for (int i = 0; i < topSize && i < menu.slots.size(); i++) {
            ItemStack st = menu.getSlot(i).getItem();
            if (!st.isEmpty() && key.equals(ItemMatchUtils.toCacheKey(st))) {
                return true;
            }
        }
        return false;
    }

    private static boolean playerMenuCanAccept(AbstractContainerMenu menu, int topSize, ItemStack item) {
        int maxStack = Math.max(1, item.getMaxStackSize());
        for (int i = topSize; i < menu.slots.size(); i++) {
            ItemStack cur = menu.getSlot(i).getItem();
            if (cur.isEmpty()) {
                return true;
            }
            if (ItemStack.isSameItemSameComponents(cur, item) && cur.getCount() < maxStack) {
                return true;
            }
        }
        return false;
    }

    private static int countPlayerItemInMenu(AbstractContainerMenu menu, int topSize, String cacheKey) {
        int count = 0;
        for (int i = topSize; i < menu.slots.size(); i++) {
            ItemStack cur = menu.getSlot(i).getItem();
            if (!cur.isEmpty() && cacheKey.equals(ItemMatchUtils.toCacheKey(cur))) {
                count += cur.getCount();
            }
        }
        return count;
    }

    private void setBaritoneGoal(IPathGoal goal) {
        baritoneGuard.setGoal(goal);
    }

    private void cancelBaritone() {
        baritoneGuard.cancel();
    }

    private void setActiveRoute(TeleportRoute route) {
        cancelRoute();
        this.activeRoute = route;
    }

    private void cancelRoute() {
        if (activeRoute != null) {
            activeRoute.cancel();
            activeRoute = null;
        }
    }

    private void updateProgress(String text) {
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
        packUsingQuickShulker = false;
        packTargetSlot = -1;
        packTargetIsPartial = false;
        qsCloseBeforeContents = null;
        qsPostCloseTicksLeft = 0;
        qsPostCloseElapsed = 0;
        placedShulkerPos = null;
        badPlacePositions.clear();
        shulkerBreakStarted = false;
        shulkerCountBeforeBreak = 0;
        sawDroppedShulkerEntity = false;
        packMovedInCurrentBox = 0;
        packClosePendingTicks = 0;
        clearUnpackState();
    }

    private void clearUnpackState() {
        unpackOriginChest = null;
        unpackOriginBlock = null;
        unpackOriginChestSlot = -1;
        unpackBoxInvSlot = -1;
        unpackReturnMenuSlot = -1;
        unpackOriginalBoxSnapshot = ItemStack.EMPTY;
        unpackInvSnapshotBeforeBorrow = null;
        unpackInvSnapshotBeforeBreak = null;
        unpackExpectedRemaining = null;
        unpackUsingQuickShulker = false;
        unpackShulkerPos = null;
        unpackMovedTotal = 0;
        unpackBlockedByFull = false;
        unpackReturnWaitTicks = 0;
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
        pendingCraftSteps.clear();
        activeCraftStep = null;
        activeCraftRemaining = 0;
        activeCraftBatch = 0;
        activeCraftBeforeCount = 0;
        craftingReturnAfterPack = false;
        craftingShulkerOnSpot = false;
        shulkerCraftBlockedInTask = false;
        packAfterPrepGoals = false;
        shulkerPrepFindRetries = 0;
        savedCraftSteps.clear();
        savedActiveCraftStep = null;
        savedActiveCraftRemaining = 0;
        savedCraftingReturnAfterPack = false;
        clearTempDropState();
        placedCraftTablePos = null;
        openingCraftTablePos = null;
        badCraftTablePositions.clear();
        hadMissingOnStart = false;
        sourceMaterialList = null;
        extractTargetKey = null;
        extractTargetSlot = -1;
        extractUsingQuickShulker = false;
        extractShulkerPos = null;
        extractMovedCount = 0;
        extractBlockedByFull = false;
        extractSawRemainingInBox = false;
        extractReturnToPack = false;
        craftPackRetriesForStep = 0;
        extractZeroMoveRetriesForStep = 0;
        finalDumpAttempted = false;
        returnedHomeForCraftTable = false;
        returnHomeForCraftTable = false;
        exhaustedExtractSlots.clear();
        exhaustedPrepExtractSlots.clear();
        exhaustedPartialPackSlots.clear();
        dumpTargetPos = null;
        dumpAllowPartial = false;
        emergencyDumpAttempted = false;
        dumpMovedCount = 0;
        stashDumpPos = null;
        stashedSlots.clear();
        pendingRestoreSlots.clear();
        stashedItemCount = 0;
        restoredItemCount = 0;
        stashOverflowToDumpCount = 0;
        stashUnrestoredCount = 0;
        stashRestoreAttempted = false;
        finalPackingMode = false;
        finalPackBlocked = false;
        finalPackAttempts = 0;
        consecutiveZeroMovePartialPacks = 0;
        packNeededAfterWithdraw = false;
        failedUnpackChestSlots.clear();
        clearUnpackState();
    }

    public static String formatRadius(double radius) {
        if (radius <= 0.0D) {
            return "不限";
        }
        return ((int) Math.round(radius)) + "格";
    }
}
