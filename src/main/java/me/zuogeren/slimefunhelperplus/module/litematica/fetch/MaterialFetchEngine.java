package me.zuogeren.slimefunhelperplus.module.litematica.fetch;

import me.zuogeren.slimefunhelperplus.module.litematica.LitematicaHelperModule;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.matl114.events.Event;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.hacks.utils.move.goal.GoalBlockPos;
import me.matl114.hacks.utils.move.goal.GoalNear;
import me.matl114.hooks.BaritoneHooks;
import me.matl114.utils.Debug;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.ContainerSource;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.ItemStock;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.MatchKind;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.RemoteContainerOps;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.SelectionChestFinder;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.TeleportRoute;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopBaritoneCollector;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopShulkerPacker;
import me.zuogeren.slimefunhelperplus.util.BaritonePathGuard;
import me.zuogeren.slimefunhelperplus.util.ChatProgressBar;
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
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 投影助手 核心状态机：负责白名单未记录容器扫描、锁定起点的半径内取货、
 * 满包空潜影盒装箱（支持 QuickShulker 双模式或放地装完挖回兜底）以及暂停/恢复控制。
 */
public final class MaterialFetchEngine {
    public record FetchGoalRequest(String cacheKey, ItemStack sample, String displayName, int amount) {}

    private static final class ActiveGoal {
        final String cacheKey;
        final ItemStack sample;
        final String displayName;
        final int requested;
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
        PACK_BREAK_SHULKER,
        PACK_PICKUP_SHULKER,
        RETURN_HOME_BARITONE,
        RETURN_HOME_ROUTE,
        PAUSED_FULL
    }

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
    private final Set<ContainerPosition> depletedOrFailed = new HashSet<>();
    private final Set<String> collectedItemKeys = new HashSet<>();
    private int packedShulkerCount;
    private int totalCollectedItems;

    @Nullable
    private ContainerPosition currentTarget;
    @Nullable
    private BlockPos currentTargetBlock;
    @Nullable
    private TeleportRoute activeRoute;
    private boolean baritoneGoalActive;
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
    @Nullable
    private BlockPos placedShulkerPos;
    private final Set<BlockPos> badPlacePositions = new HashSet<>();
    private boolean shulkerBreakStarted;
    private int packMovedInCurrentBox;
    private int packClosePendingTicks;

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
        List<ContainerPosition> targets = module.getWhitelist().collectUnrecorded(
                mc.level.dimension(), anchor, Math.max(0.0D, radius), includeRecorded);
        if (targets.isEmpty()) {
            Debug.chat(includeRecorded
                    ? "§e[LitematicaHelper] 当前范围内没有白名单容器可扫描"
                    : "§a[LitematicaHelper] 当前范围内所有白名单容器均已记录在 ChestHistory 中");
            return false;
        }
        resetTransientState();
        this.mode = Mode.SCANNING;
        this.lockedAnchorPos = anchor;
        this.lockedRadius = Math.max(0.0D, radius);
        this.scanQueue.clear();
        this.scanQueue.addAll(targets);
        this.scanTotal = targets.size();
        this.scanDone = 0;
        this.scanSkipped = 0;
        this.phase = Phase.PICK_NEXT;
        Debug.chat(String.format(
                "§b[LitematicaHelper] 开始扫描 %d 个白名单容器（锁定起点 %.0f, %.0f, %.0f | 半径 %s）",
                scanTotal, anchor.x, anchor.y, anchor.z, formatRadius(lockedRadius)));
        return true;
    }

    public boolean startFetch(List<FetchGoalRequest> requests, double radius) {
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
        if (nextGoals.isEmpty()) {
            Debug.chat("§e[LitematicaHelper] 没有勾选需要收集的材料");
            return false;
        }
        resetTransientState();
        this.mode = Mode.FETCHING;
        this.lockedAnchorPos = mc.player.position();
        this.lockedRadius = Math.max(0.0D, radius);
        this.goals.clear();
        this.goals.putAll(nextGoals);
        this.depletedOrFailed.clear();
        this.collectedItemKeys.clear();
        this.packedShulkerCount = 0;
        this.totalCollectedItems = 0;
        this.phase = Phase.PICK_NEXT;
        Debug.chat(String.format(
                "§b[LitematicaHelper] 开始自动收集 %d 种材料（锁定起点 %.0f, %.0f, %.0f | 半径 %s | 移动: %s）",
                goals.size(),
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
        clearAllState();
        if (wasRunning && reason != null && !reason.isBlank()) {
            progressBar.finish("§e[LitematicaHelper] " + reason);
        } else if (wasRunning) {
            progressBar.finish("§e[LitematicaHelper] 任务已停止");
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
        if (phase == Phase.PACK_QS_WAIT_OPEN) {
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
            case PACK_BREAK_SHULKER -> tickPackBreakShulker();
            case PACK_PICKUP_SHULKER -> tickPackPickupShulker();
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
                    PACK_CLOSE_WAIT -> true;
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
        if (!hasRemainingGoals()) {
            beginReturnHome();
            return;
        }
        if (module.fetchAutoPackEmptyShulker.get()
                && countEmptyMainSlots() <= module.fetchReserveEmptySlots.get()
                && hasPackableCollectedItemsInInv()) {
            phase = Phase.PACK_START;
            return;
        }
        if (countEmptyMainSlots() == 0) {
            if (module.fetchAutoPackEmptyShulker.get() && hasPackableCollectedItemsInInv()) {
                phase = Phase.PACK_START;
                return;
            }
            pauseDueToFullInventory("背包已满且没有可装入空潜影盒的已收集材料");
            return;
        }
        ContainerPosition nextChest = findBestNextChest();
        if (nextChest == null) {
            beginReturnHome();
            return;
        }
        if (!beginMoveToContainer(nextChest, "取货")) {
            depletedOrFailed.add(nextChest);
            actionCooldown = 1;
        }
    }

    @Nullable
    private ContainerPosition findBestNextChest() {
        if (mc.level == null || mc.player == null || lockedAnchorPos == null) {
            return null;
        }
        Map<String, ItemStock> index = FetchInventoryIndex.buildStockIndex(
                mc,
                module.getWhitelist(),
                lockedAnchorPos,
                lockedRadius,
                module.fetchShulkerBoxes.get(),
                depletedOrFailed);
        Vec3 playerPos = mc.player.position();
        ContainerPosition bestPos = null;
        int bestTier = Integer.MAX_VALUE;
        double bestDistSqr = Double.MAX_VALUE;
        for (ActiveGoal goal : goals.values()) {
            if (goal.remaining <= 0) {
                continue;
            }
            ItemStock stock = index.get(goal.cacheKey);
            if (stock == null || stock.totalCount() <= 0) {
                continue;
            }
            for (ContainerSource src : stock.sources()) {
                ContainerPosition pos = src.position();
                if (depletedOrFailed.contains(pos) || !SelectionChestFinder.isValidOpenableContainer(mc, pos)) {
                    continue;
                }
                int tier = src.kind() == MatchKind.LOOSE ? 0 : 1;
                double d = pos.getCenterPosition().distanceToSqr(playerPos);
                if (tier < bestTier || (tier == bestTier && d < bestDistSqr)) {
                    bestTier = tier;
                    bestDistSqr = d;
                    bestPos = pos;
                }
            }
        }
        return bestPos;
    }

    private boolean beginMoveToContainer(ContainerPosition target, String label) {
        BlockPos blockPos = target.getFirst().getPos();
        currentTarget = target;
        currentTargetBlock = blockPos;
        double eyeDistSqr = mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(blockPos));
        if (eyeDistSqr <= 16.0D) {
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
        if (!ShopBaritoneCollector.isBaritoneAvailable()) {
            Debug.chat("§e[LitematicaHelper] 目标超出传送距离且未安装 Baritone，跳过容器 " + blockPos.toShortString());
            currentTarget = null;
            currentTargetBlock = null;
            return false;
        }
        long now = mc.level.getGameTime();
        double dist = Math.sqrt(target.getCenterPosition().distanceToSqr(curPos));
        phaseStartTick = now;
        deadlineTick = now + Math.max(200L, (long) (dist * 14.0D));
        setBaritoneGoal(new GoalNear(blockPos, 3.0D));
        phase = Phase.BARITONE_APPROACH;
        updateProgress("§b[LitematicaHelper] §3" + label + " (Baritone) → §e" + blockPos.toShortString());
        return true;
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
        double distSqr = mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(currentTargetBlock));
        if (distSqr <= 16.0D) {
            cancelBaritone();
            beginOpenContainer(currentTarget, currentTargetBlock);
            return;
        }
        long now = mc.level.getGameTime();
        boolean stalled = now - phaseStartTick >= 6L
                && !BaritoneHooks.getInstance().isBaritoneGoalPathingActive()
                && !BaritoneHooks.getInstance().isBaritoneControllingMovement();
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
            if (ShopBaritoneCollector.isBaritoneAvailable()) {
                long now = mc.level.getGameTime();
                double dist = Math.sqrt(currentTarget.getCenterPosition().distanceToSqr(mc.player.position()));
                phaseStartTick = now;
                deadlineTick = now + Math.max(200L, (long) (dist * 14.0D));
                setBaritoneGoal(new GoalNear(currentTargetBlock, 3.0D));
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
        if (clicked > 0) {
            actionCooldown = module.fetchClickDelayTicks.get();
            if (module.fetchAutoPackEmptyShulker.get()
                    && countEmptyMainSlots() <= module.fetchReserveEmptySlots.get()
                    && hasPackableCollectedItemsInInv()) {
                packClosePendingTicks = 1;
                phase = Phase.CLOSE_SYNC;
            }
            return;
        }
        // 本箱当前已无可取目标（或背包放不下更多），回写最新快照后关闭并标记已穷尽
        depletedOrFailed.add(currentTarget);
        packClosePendingTicks = 1;
        phase = Phase.CLOSE_SYNC;
    }

    private int withdrawOneMatchingSlot(AbstractContainerMenu menu, int topSize) {
        // 先取散装，散装无命中且允许整盒取走时再取含目标材料的潜影盒
        for (int pass = 0; pass < (module.fetchShulkerBoxes.get() ? 2 : 1); pass++) {
            for (int slotIdx = 0; slotIdx < topSize && slotIdx < menu.slots.size(); slotIdx++) {
                ItemStack stack = menu.getSlot(slotIdx).getItem();
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                if (pass == 0) {
                    String key = ShopItemMatcher.toCacheKey(stack);
                    ActiveGoal goal = goals.get(key);
                    if (goal == null || goal.remaining <= 0) {
                        continue;
                    }
                    if (!playerMenuCanAccept(menu, topSize, stack)) {
                        continue;
                    }
                    int before = countPlayerItemInMenu(menu, topSize, key);
                    mc.gameMode.handleContainerInput(
                            menu.containerId, slotIdx, 0, ContainerInput.QUICK_MOVE, mc.player);
                    int after = countPlayerItemInMenu(menu, topSize, key);
                    int moved = Math.max(0, after - before);
                    if (moved <= 0) {
                        // 服务端尚未回包时按原格数量估记，下一轮仍以真实背包为准
                        moved = stack.getCount();
                    }
                    goal.collected += moved;
                    goal.remaining = Math.max(0, goal.remaining - moved);
                    totalCollectedItems += moved;
                    collectedItemKeys.add(key);
                    updateProgress("§b[LitematicaHelper] §3收集 §f" + goal.displayName + " §7(已收 " + totalCollectedItems + ")");
                    return moved;
                } else if (ShopShulkerPacker.isNonEmptyShulkerBox(stack)) {
                    if (!playerMenuCanAccept(menu, topSize, stack)) {
                        continue;
                    }
                    Map<String, Integer> insideNeeds = new LinkedHashMap<>();
                    for (ItemStack inside : ShopShulkerPacker.readShulkerContents(stack)) {
                        if (inside == null || inside.isEmpty()) {
                            continue;
                        }
                        String ik = ShopItemMatcher.toCacheKey(inside);
                        ActiveGoal goal = goals.get(ik);
                        if (goal != null && goal.remaining > 0) {
                            insideNeeds.merge(ik, inside.getCount(), Integer::sum);
                        }
                    }
                    if (insideNeeds.isEmpty()) {
                        continue;
                    }
                    mc.gameMode.handleContainerInput(
                            menu.containerId, slotIdx, 0, ContainerInput.QUICK_MOVE, mc.player);
                    int counted = 0;
                    for (Map.Entry<String, Integer> e : insideNeeds.entrySet()) {
                        ActiveGoal goal = goals.get(e.getKey());
                        if (goal == null) {
                            continue;
                        }
                        int take = Math.min(goal.remaining, e.getValue());
                        goal.collected += take;
                        goal.remaining = Math.max(0, goal.remaining - take);
                        counted += take;
                        totalCollectedItems += take;
                    }
                    updateProgress("§b[LitematicaHelper] §3整盒取走潜影盒 §7(折合 " + counted + " 个)");
                    return Math.max(1, counted);
                }
            }
        }
        return 0;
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
        int emptyBoxSlot = ShopShulkerPacker.findEmptyShulkerSlot(mc);
        if (emptyBoxSlot < 0) {
            pauseDueToFullInventory("随身空潜影盒已用完，请放入空盒或清空背包后继续");
            return;
        }
        if (module.fetchQuickShulkerEnabled.get()) {
            QuickShulkerMode qsMode = module.fetchQuickShulkerMode.get();
            if (quickShulker.canUseMode(qsMode) && quickShulker.tryOpenCarriedShulker(mc, emptyBoxSlot, qsMode)) {
                packUsingQuickShulker = true;
                sawOpenPacket = false;
                sawContentPacket = false;
                waitTicksLeft = module.fetchResponseTimeoutTicks.get();
                phase = Phase.PACK_QS_WAIT_OPEN;
                updateProgress("§b[LitematicaHelper] §d快捷潜影盒打开空盒装箱...");
                return;
            }
        }
        // 回退模式：放在附近地面 -> 打开装入 -> 挖回并 Baritone 捡起
        packUsingQuickShulker = false;
        BlockHitResult hit = ShopShulkerPacker.findPlacementTarget(mc, badPlacePositions);
        if (hit == null) {
            pauseDueToFullInventory("附近找不到可放置空潜影盒的空间，请换个宽敞位置后继续");
            return;
        }
        BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
        if (!ShopShulkerPacker.placeEmptyShulker(mc, emptyBoxSlot, hit)) {
            badPlacePositions.add(placePos);
            actionCooldown = 2;
            return;
        }
        placedShulkerPos = placePos;
        waitTicksLeft = 15;
        phase = Phase.PACK_PLACE_WAIT;
        updateProgress("§b[LitematicaHelper] §d放置空潜影盒中...");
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
            int emptyBoxSlot = ShopShulkerPacker.findEmptyShulkerSlot(mc);
            if (emptyBoxSlot < 0) {
                pauseDueToFullInventory("随身空潜影盒已用完");
                return;
            }
            BlockHitResult hit = ShopShulkerPacker.findPlacementTarget(mc, badPlacePositions);
            if (hit == null) {
                pauseDueToFullInventory("快捷开盒未响应且附近无可放空盒空间");
                return;
            }
            BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
            if (!ShopShulkerPacker.placeEmptyShulker(mc, emptyBoxSlot, hit)) {
                badPlacePositions.add(placePos);
                pauseDueToFullInventory("放置空潜影盒失败");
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
        if (ShopShulkerPacker.isShulkerBlockAt(mc, placedShulkerPos)) {
            sawOpenPacket = false;
            sawContentPacket = false;
            waitTicksLeft = module.fetchResponseTimeoutTicks.get();
            phase = Phase.PACK_OPEN_WAIT;
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, ShopShulkerPacker.openHitResult(placedShulkerPos));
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
                shulkerBreakStarted = false;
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
        for (int slotIdx = topSize; slotIdx < menu.slots.size(); slotIdx++) {
            ItemStack stack = menu.getSlot(slotIdx).getItem();
            if (stack == null || stack.isEmpty() || ShopShulkerPacker.isShulkerBox(stack)) {
                continue;
            }
            String key = ShopItemMatcher.toCacheKey(stack);
            if (!collectedItemKeys.contains(key)) {
                continue;
            }
            if (!ShopShulkerPacker.hasSpaceFor(menu, stack)) {
                continue;
            }
            mc.gameMode.handleContainerInput(
                    menu.containerId, slotIdx, 0, ContainerInput.QUICK_MOVE, mc.player);
            packMovedInCurrentBox++;
            actionCooldown = module.fetchPackDelayTicks.get();
            return;
        }
        packClosePendingTicks = 1;
        phase = Phase.PACK_CLOSE_WAIT;
    }

    private void tickPackCloseWait() {
        if (packClosePendingTicks > 0) {
            packClosePendingTicks--;
            return;
        }
        finishPackingClose();
    }

    private void finishPackingClose() {
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        if (packMovedInCurrentBox > 0) {
            packedShulkerCount++;
            updateProgress("§b[LitematicaHelper] §d已装箱 §a" + packedShulkerCount + " §d盒");
        }
        if (packUsingQuickShulker) {
            packUsingQuickShulker = false;
            if (countEmptyMainSlots() <= module.fetchReserveEmptySlots.get() && packMovedInCurrentBox == 0) {
                pauseDueToFullInventory("空潜影盒装箱后仍无空余槽位，请手动整理背包");
                return;
            }
            phase = Phase.PICK_NEXT;
            return;
        }
        if (placedShulkerPos != null && ShopShulkerPacker.isShulkerBlockAt(mc, placedShulkerPos)) {
            shulkerBreakStarted = false;
            phaseStartTick = mc.level.getGameTime();
            deadlineTick = phaseStartTick + 160L;
            phase = Phase.PACK_BREAK_SHULKER;
            updateProgress("§b[LitematicaHelper] §d正在挖回潜影盒...");
            return;
        }
        placedShulkerPos = null;
        phase = Phase.PICK_NEXT;
    }

    private void tickPackBreakShulker() {
        if (placedShulkerPos == null || !ShopShulkerPacker.isShulkerBlockAt(mc, placedShulkerPos)) {
            beginPickupDroppedShulker();
            return;
        }
        if (mc.level.getGameTime() >= deadlineTick) {
            placedShulkerPos = null;
            pauseDueToFullInventory("挖回已装箱潜影盒超时，请手动检查坐标后继续");
            return;
        }
        ShopBaritoneCollector.selectAndEquipBestTool(mc, placedShulkerPos);
        Direction face = ShopBaritoneCollector.bestBreakFace(mc.player, placedShulkerPos);
        if (!shulkerBreakStarted) {
            shulkerBreakStarted = mc.gameMode.startDestroyBlock(placedShulkerPos, face);
        } else if (!mc.gameMode.continueDestroyBlock(placedShulkerPos, face)) {
            shulkerBreakStarted = mc.gameMode.startDestroyBlock(placedShulkerPos, face);
        }
        ClientUtils.swing(mc.player, InteractionHand.MAIN_HAND);
    }

    private void beginPickupDroppedShulker() {
        if (placedShulkerPos == null || !ShopBaritoneCollector.isBaritoneAvailable()) {
            placedShulkerPos = null;
            phase = Phase.PICK_NEXT;
            return;
        }
        phaseStartTick = mc.level.getGameTime();
        deadlineTick = phaseStartTick + 120L;
        phase = Phase.PACK_PICKUP_SHULKER;
        updateProgress("§b[LitematicaHelper] §d捡取已装箱潜影盒...");
    }

    private void tickPackPickupShulker() {
        BlockPos anchor = placedShulkerPos != null ? placedShulkerPos : mc.player.blockPosition();
        ItemEntity drop = ShopBaritoneCollector.findDroppedShulker(mc.level, anchor, 6.0D);
        if (drop == null) {
            cancelBaritone();
            placedShulkerPos = null;
            phase = Phase.PICK_NEXT;
            return;
        }
        if (mc.level.getGameTime() >= deadlineTick) {
            cancelBaritone();
            placedShulkerPos = null;
            phase = Phase.PICK_NEXT;
            return;
        }
        setBaritoneGoal(new GoalBlockPos(drop.blockPosition()));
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
            finishRun();
            return;
        }
        Vec3 cur = mc.player.position();
        if (module.fetchTravelMode.get() == FetchTravelMode.TELEPORT_THEN_BARITONE) {
            double maxDist = module.fetchMaxTeleportDistance.get();
            if (cur.distanceToSqr(lockedAnchorPos) <= (maxDist + 6.0D) * (maxDist + 6.0D)) {
                if (RemoteContainerOps.executeDirectTeleport(mc, cur, lockedAnchorPos, maxDist)) {
                    RemoteContainerOps.alignAndAnchor(mc, lockedAnchorPos);
                    finishRun();
                    return;
                }
                TeleportRoute planned = TeleportRoute.plan(mc, cur, lockedAnchorPos, maxDist);
                if (planned != null) {
                    setActiveRoute(planned);
                    phase = Phase.RETURN_HOME_ROUTE;
                    updateProgress("§b[LitematicaHelper] §3返回锁定起点...");
                    return;
                }
            }
        }
        if (ShopBaritoneCollector.isBaritoneAvailable()) {
            long now = mc.level.getGameTime();
            double dist = Math.sqrt(cur.distanceToSqr(lockedAnchorPos));
            phaseStartTick = now;
            deadlineTick = now + Math.max(200L, (long) (dist * 14.0D));
            setBaritoneGoal(new GoalNear(BlockPos.containing(lockedAnchorPos), 2.0D));
            phase = Phase.RETURN_HOME_BARITONE;
            updateProgress("§b[LitematicaHelper] §3Baritone 返回锁定起点...");
            return;
        }
        finishRun();
    }

    private void tickReturnHomeBaritone() {
        if (lockedAnchorPos == null || mc.player.position().distanceToSqr(lockedAnchorPos) <= 9.0D) {
            cancelBaritone();
            finishRun();
            return;
        }
        long now = mc.level.getGameTime();
        boolean stalled = now - phaseStartTick >= 6L
                && !BaritoneHooks.getInstance().isBaritoneGoalPathingActive()
                && !BaritoneHooks.getInstance().isBaritoneControllingMovement();
        if (now >= deadlineTick || stalled) {
            cancelBaritone();
            finishRun();
        }
    }

    private void tickReturnHomeRoute() {
        if (activeRoute == null) {
            finishRun();
            return;
        }
        TeleportRoute.State state = activeRoute.tick();
        if (state == TeleportRoute.State.RUNNING) {
            return;
        }
        cancelRoute();
        finishRun();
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
                "§a[LitematicaHelper] 自动收集完成：收齐 %d 种 / 共取出 %d 个，装箱 %d 盒%s（锁定起点半径 %s）",
                satisfiedTypes,
                totalCollectedItems,
                packedShulkerCount,
                shortfallTypes > 0 ? String.format(" | §e仍缺 %d 种 / %d 个", shortfallTypes, shortfallTotal) : "",
                formatRadius(lockedRadius));
        clearAllState();
        progressBar.finish(summary);
    }

    // ==================== 辅助方法 ====================

    private boolean hasRemainingGoals() {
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
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty()
                    && !ShopShulkerPacker.isShulkerBox(st)
                    && collectedItemKeys.contains(ShopItemMatcher.toCacheKey(st))) {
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
            if (!cur.isEmpty() && cacheKey.equals(ShopItemMatcher.toCacheKey(cur))) {
                count += cur.getCount();
            }
        }
        return count;
    }

    private void setBaritoneGoal(me.matl114.hacks.utils.move.goal.IPathGoal goal) {
        try {
            baritoneGuard.engage();
            BaritoneHooks.getInstance().setBaritoneCurrentGoal(goal);
            baritoneGoalActive = true;
        } catch (Throwable ignored) {
            baritoneGoalActive = false;
            baritoneGuard.release();
        }
    }

    private void cancelBaritone() {
        if (baritoneGoalActive) {
            try {
                BaritoneHooks.getInstance().cancelBaritone();
            } catch (Throwable ignored) {
            }
            baritoneGoalActive = false;
        }
        baritoneGuard.release();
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
        placedShulkerPos = null;
        badPlacePositions.clear();
        shulkerBreakStarted = false;
        packMovedInCurrentBox = 0;
        packClosePendingTicks = 0;
    }

    private void clearAllState() {
        resetTransientState();
        mode = Mode.IDLE;
        phase = Phase.IDLE;
        lockedAnchorPos = null;
        lockedRadius = 0.0D;
        scanQueue.clear();
        goals.clear();
        depletedOrFailed.clear();
        collectedItemKeys.clear();
    }

    public static String formatRadius(double radius) {
        if (radius <= 0.0D) {
            return "不限";
        }
        return ((int) Math.round(radius)) + "格";
    }
}
