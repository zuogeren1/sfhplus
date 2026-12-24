package me.zuogeren.slimefunhelperplus.module.litematica.fetch;

import fi.dy.masa.litematica.materials.MaterialListBase;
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
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialBuyScreen;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopBaritoneCollector;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopShulkerPacker;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopAutoCrafter;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipePlanner.CraftStep;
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
        EXTRACT_BREAK_SHULKER,
        EXTRACT_PICKUP_SHULKER,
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
    private int depositedShulkerCount;
    private int totalCollectedItems;
    private int totalCraftedItems;

    // 二期：递归合成与仍缺跳转商店
    private final List<CraftStep> pendingCraftSteps = new ArrayList<>();
    @Nullable
    private CraftStep activeCraftStep;
    private int activeCraftRemaining;
    private boolean craftingReturnAfterPack;
    @Nullable
    private BlockPos placedCraftTablePos;
    private final Set<BlockPos> badCraftTablePositions = new HashSet<>();
    private boolean hadMissingOnStart;
    @Nullable
    private MaterialListBase sourceMaterialList;

    // 二期：从随身非空潜影盒取出合成原料
    @Nullable
    private String extractTargetKey;
    private int extractNeededCount;
    private boolean extractUsingQuickShulker;
    @Nullable
    private BlockPos extractShulkerPos;
    private int extractMovedCount;
    private final Set<Integer> exhaustedExtractSlots = new HashSet<>();

    // 二期：指定卸货容器
    @Nullable
    private ContainerPosition dumpTargetPos;
    private int dumpMovedCount;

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
        return startFetch(requests, List.of(), false, null, radius);
    }

    public boolean startFetch(
            List<FetchGoalRequest> requests,
            List<CraftStep> craftSteps,
            boolean hasMissing,
            @Nullable MaterialListBase materialList,
            double radius) {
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
        resetTransientState();
        this.mode = Mode.FETCHING;
        this.lockedAnchorPos = mc.player.position();
        this.lockedRadius = Math.max(0.0D, radius);
        this.goals.clear();
        this.goals.putAll(nextGoals);
        this.pendingCraftSteps.clear();
        this.pendingCraftSteps.addAll(nextSteps);
        this.hadMissingOnStart = hasMissing;
        this.sourceMaterialList = materialList;
        this.depletedOrFailed.clear();
        this.collectedItemKeys.clear();
        this.packedShulkerCount = 0;
        this.depositedShulkerCount = 0;
        this.totalCollectedItems = 0;
        this.totalCraftedItems = 0;
        this.phase = nextGoals.isEmpty() ? Phase.CRAFT_START : Phase.PICK_NEXT;
        Debug.chat(String.format(
                "§b[LitematicaHelper] 开始自动收集 %d 种原料%s（锁定起点 %.0f, %.0f, %.0f | 半径 %s | 移动: %s）",
                goals.size(),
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
            case EXTRACT_BREAK_SHULKER -> tickExtractBreakShulker();
            case EXTRACT_PICKUP_SHULKER -> tickExtractPickupShulker();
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
                    EXTRACT_CLOSE_WAIT -> true;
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
            if (!pendingCraftSteps.isEmpty() || activeCraftStep != null) {
                phase = Phase.CRAFT_START;
                return;
            }
            beginReturnHome();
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
            continueAfterPackOrDump();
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
        continueAfterPackOrDump();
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
            continueAfterPackOrDump();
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
            continueAfterPackOrDump();
            return;
        }
        if (mc.level.getGameTime() >= deadlineTick) {
            cancelBaritone();
            placedShulkerPos = null;
            continueAfterPackOrDump();
            return;
        }
        setBaritoneGoal(new GoalBlockPos(drop.blockPosition()));
    }

    private void continueAfterPackOrDump() {
        if (module.fetchDumpEnabled.get() && hasPackedShulkerToDump()) {
            ContainerPosition dumpPos = module.getWhitelist().getDumpChest(mc.level.dimension());
            if (dumpPos != null && SelectionChestFinder.isValidOpenableContainer(mc, dumpPos)) {
                beginDumpToChest(dumpPos);
                return;
            }
        }
        resumePostPackPhase();
    }

    private void resumePostPackPhase() {
        if (craftingReturnAfterPack) {
            craftingReturnAfterPack = false;
            phase = Phase.CRAFT_START;
        } else {
            phase = Phase.PICK_NEXT;
        }
    }

    // ==================== 指定卸货容器存入已装箱潜影盒 ====================

    private boolean hasPackedShulkerToDump() {
        if (mc.player == null || collectedItemKeys.isEmpty()) {
            return false;
        }
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            if (isPackedCollectedShulker(inv.getItem(i))) {
                return true;
            }
        }
        return false;
    }

    private boolean isPackedCollectedShulker(ItemStack stack) {
        if (!ShopShulkerPacker.isNonEmptyShulkerBox(stack)) {
            return false;
        }
        List<ItemStack> contents = ShopShulkerPacker.readShulkerContents(stack);
        if (contents.isEmpty()) {
            return false;
        }
        for (ItemStack inside : contents) {
            if (inside == null || inside.isEmpty()) {
                continue;
            }
            if (!collectedItemKeys.contains(ShopItemMatcher.toCacheKey(inside))) {
                return false;
            }
        }
        return true;
    }

    private void beginDumpToChest(ContainerPosition dumpPos) {
        dumpTargetPos = dumpPos;
        dumpMovedCount = 0;
        BlockPos blockPos = dumpPos.getFirst().getPos();
        currentTargetBlock = blockPos;
        double eyeDistSqr = mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(blockPos));
        if (eyeDistSqr <= 16.0D) {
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
        if (ShopBaritoneCollector.isBaritoneAvailable()) {
            long now = mc.level.getGameTime();
            double dist = Math.sqrt(dumpPos.getCenterPosition().distanceToSqr(curPos));
            phaseStartTick = now;
            deadlineTick = now + Math.max(200L, (long) (dist * 14.0D));
            setBaritoneGoal(new GoalNear(blockPos, 3.0D));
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
        if (mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(currentTargetBlock)) <= 16.0D) {
            cancelBaritone();
            beginOpenDumpChest(currentTargetBlock);
            return;
        }
        long now = mc.level.getGameTime();
        boolean stalled = now - phaseStartTick >= 6L
                && !BaritoneHooks.getInstance().isBaritoneGoalPathingActive()
                && !BaritoneHooks.getInstance().isBaritoneControllingMovement();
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
        for (int slotIdx = topSize; slotIdx < menu.slots.size(); slotIdx++) {
            ItemStack st = menu.getSlot(slotIdx).getItem();
            if (!isPackedCollectedShulker(st)) {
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

    // ==================== 二期：工作台 / 2×2 自动递归合成 ====================

    private void tickCraftStart() {
        if (activeCraftStep == null) {
            if (pendingCraftSteps.isEmpty()) {
                beginReturnHome();
                return;
            }
            activeCraftStep = pendingCraftSteps.removeFirst();
            activeCraftRemaining = Math.max(0, activeCraftStep.craftTimes());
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
        // 需要 3×3 工作台：先找附近工作台，找不到再从背包放置
        BlockPos table = ShopAutoCrafter.findNearbyCraftingTable(mc, badCraftTablePositions);
        if (table == null) {
            int tableSlot = ShopAutoCrafter.findCraftingTableInInventory(mc);
            if (tableSlot < 0) {
                Debug.chat("§e[LitematicaHelper] 附近无工作台且背包中也没有工作台，跳过剩余 3×3 合成步骤");
                pendingCraftSteps.clear();
                activeCraftStep = null;
                beginReturnHome();
                return;
            }
            BlockHitResult hit = ShopAutoCrafter.findTablePlacement(mc, badCraftTablePositions);
            if (hit == null) {
                Debug.chat("§e[LitematicaHelper] 附近找不到可放置工作台的空间，跳过剩余 3×3 合成步骤");
                pendingCraftSteps.clear();
                activeCraftStep = null;
                beginReturnHome();
                return;
            }
            BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
            if (!ShopAutoCrafter.placeCraftingTable(mc, tableSlot, hit)) {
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
        waitTicksLeft = module.fetchResponseTimeoutTicks.get();
        phase = Phase.CRAFT_OPEN_TABLE_WAIT;
        ShopAutoCrafter.openCraftingTable(mc, table);
    }

    private void tickCraftOpenTableWait() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (sawContentPacket && menu != null && menu != mc.player.inventoryMenu) {
            phase = Phase.CRAFT_FILL_STEP;
            return;
        }
        if (--waitTicksLeft <= 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            if (placedCraftTablePos != null) {
                badCraftTablePositions.add(placedCraftTablePos);
            }
            Debug.chat("§e[LitematicaHelper] 打开工作台超时，跳过剩余 3×3 合成步骤");
            pendingCraftSteps.clear();
            activeCraftStep = null;
            beginReturnHome();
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
        if (ShopAutoCrafter.countOutputCapacity(menu, outSample) < outPerCraft) {
            ShopAutoCrafter.clearCraftingGrid(mc, menu, gridSize);
            if (!activeCraftStep.recipe().fits2x2()) {
                RemoteContainerOps.closeSilentContainerIfOpen(mc);
            }
            if (module.fetchAutoPackEmptyShulker.get() && hasPackableCollectedItemsInInv()) {
                craftingReturnAfterPack = true;
                phase = Phase.PACK_START;
                return;
            }
            pauseDueToFullInventory("合成产物时背包已满且无法装箱");
            return;
        }
        int batch = ShopAutoCrafter.maxCraftableBatches(menu, activeCraftStep, activeCraftRemaining);
        if (batch <= 0) {
            // 若随身潜影盒里有缺少的合成原料，先开盒提取再回来继续合成
            String missingKey = findFirstMissingIngredientKey(menu, activeCraftStep);
            if (missingKey != null && findCarriedShulkerSlotWithKey(missingKey) >= 0) {
                ShopAutoCrafter.clearCraftingGrid(mc, menu, gridSize);
                if (!activeCraftStep.recipe().fits2x2()) {
                    RemoteContainerOps.closeSilentContainerIfOpen(mc);
                }
                startExtractFromCarriedShulker(missingKey, findCarriedShulkerSlotWithKey(missingKey));
                return;
            }
            ShopAutoCrafter.clearCraftingGrid(mc, menu, gridSize);
            activeCraftStep = null;
            phase = Phase.CRAFT_START;
            return;
        }
        ShopAutoCrafter.fillCraftingGrid(mc, menu, activeCraftStep, batch);
        waitTicksLeft = 2;
        phase = Phase.CRAFT_WAIT_OUTPUT;
        updateProgress("§b[LitematicaHelper] §a合成 §f"
                + ShopItemMatcher.displayLabel(outSample)
                + " §7(本轮 " + (batch * outPerCraft) + " 个)");
    }

    private void tickCraftWaitOutput() {
        if (activeCraftStep == null) {
            phase = Phase.CRAFT_START;
            return;
        }
        if (waitTicksLeft > 0) {
            waitTicksLeft--;
            return;
        }
        AbstractContainerMenu menu = activeCraftStep.recipe().fits2x2()
                ? mc.player.inventoryMenu
                : mc.player.containerMenu;
        int gridSize = activeCraftStep.recipe().fits2x2() ? 4 : 9;
        ItemStack result = menu.getSlot(0).getItem();
        if (!result.isEmpty()) {
            String outKey = ShopItemMatcher.toCacheKey(result);
            int before = countPlayerItemInMenu(menu, gridSize + 1, outKey);
            mc.gameMode.handleContainerInput(
                    menu.containerId, 0, 0, ContainerInput.QUICK_MOVE, mc.player);
            int after = countPlayerItemInMenu(menu, gridSize + 1, outKey);
            int gained = Math.max(0, after - before);
            int perCraft = Math.max(1, activeCraftStep.recipe().output().getCount());
            int craftedNow = gained > 0 ? gained : perCraft;
            totalCraftedItems += craftedNow;
            collectedItemKeys.add(outKey);
            activeCraftRemaining = Math.max(0, activeCraftRemaining - Math.max(1, craftedNow / perCraft));
        } else {
            ShopAutoCrafter.clearCraftingGrid(mc, menu, gridSize);
            activeCraftStep = null;
            phase = Phase.CRAFT_START;
            return;
        }
        ShopAutoCrafter.clearCraftingGrid(mc, menu, gridSize);
        if (activeCraftRemaining <= 0) {
            activeCraftStep = null;
            if (pendingCraftSteps.isEmpty() && !activeCraftStepMatchesOpenMenu()) {
                RemoteContainerOps.closeSilentContainerIfOpen(mc);
            }
            phase = Phase.CRAFT_START;
            return;
        }
        actionCooldown = Math.max(1, module.fetchClickDelayTicks.get());
        phase = Phase.CRAFT_FILL_STEP;
    }

    private boolean activeCraftStepMatchesOpenMenu() {
        return !pendingCraftSteps.isEmpty() && !pendingCraftSteps.getFirst().recipe().fits2x2();
    }

    @Nullable
    private String findFirstMissingIngredientKey(AbstractContainerMenu menu, CraftStep step) {
        List<ItemStack> pattern = step.gridPattern();
        for (int i = 0; i < pattern.size(); i++) {
            ItemStack req = pattern.get(i);
            if (req == null || req.isEmpty()) {
                continue;
            }
            int occ = 0;
            for (ItemStack other : pattern) {
                if (other != null && !other.isEmpty() && ShopItemMatcher.sameTradeItem(other, req)) {
                    occ++;
                }
            }
            if (ShopAutoCrafter.countMatchingInPlayerSlots(menu, req) < occ) {
                return ShopItemMatcher.toCacheKey(req);
            }
        }
        return null;
    }

    private int findCarriedShulkerSlotWithKey(String targetKey) {
        if (mc.player == null || targetKey == null || targetKey.isEmpty()) {
            return -1;
        }
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            if (exhaustedExtractSlots.contains(i)) {
                continue;
            }
            ItemStack st = inv.getItem(i);
            if (!ShopShulkerPacker.isNonEmptyShulkerBox(st)) {
                continue;
            }
            for (ItemStack inside : ShopShulkerPacker.readShulkerContents(st)) {
                if (inside != null && !inside.isEmpty() && targetKey.equals(ShopItemMatcher.toCacheKey(inside))) {
                    return i;
                }
            }
        }
        return -1;
    }

    private void startExtractFromCarriedShulker(String targetKey, int invSlot) {
        extractTargetKey = targetKey;
        extractNeededCount = 64;
        extractMovedCount = 0;
        exhaustedExtractSlots.add(invSlot);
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
        BlockHitResult hit = ShopShulkerPacker.findPlacementTarget(mc, badPlacePositions);
        if (hit == null) {
            phase = Phase.CRAFT_START;
            return;
        }
        BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
        if (!ShopShulkerPacker.placeFromSlot(mc, invSlot, hit, ShopShulkerPacker::isNonEmptyShulkerBox)) {
            badPlacePositions.add(placePos);
            phase = Phase.CRAFT_START;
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
            phase = Phase.CRAFT_START;
        }
    }

    private void tickExtractPlaceWait() {
        if (extractShulkerPos == null) {
            phase = Phase.CRAFT_START;
            return;
        }
        if (ShopShulkerPacker.isShulkerBlockAt(mc, extractShulkerPos)) {
            sawOpenPacket = false;
            sawContentPacket = false;
            waitTicksLeft = module.fetchResponseTimeoutTicks.get();
            phase = Phase.EXTRACT_OPEN_WAIT;
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, ShopShulkerPacker.openHitResult(extractShulkerPos));
            return;
        }
        if (--waitTicksLeft <= 0) {
            badPlacePositions.add(extractShulkerPos);
            extractShulkerPos = null;
            phase = Phase.CRAFT_START;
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
            shulkerBreakStarted = false;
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
            if (st.isEmpty() || !extractTargetKey.equals(ShopItemMatcher.toCacheKey(st))) {
                continue;
            }
            if (!playerMenuCanAccept(menu, topSize, st) || extractMovedCount >= extractNeededCount) {
                break;
            }
            mc.gameMode.handleContainerInput(
                    menu.containerId, slotIdx, 0, ContainerInput.QUICK_MOVE, mc.player);
            extractMovedCount += st.getCount();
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
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        if (extractUsingQuickShulker) {
            extractUsingQuickShulker = false;
            phase = Phase.CRAFT_START;
            return;
        }
        if (extractShulkerPos != null && ShopShulkerPacker.isShulkerBlockAt(mc, extractShulkerPos)) {
            shulkerBreakStarted = false;
            phaseStartTick = mc.level.getGameTime();
            deadlineTick = phaseStartTick + 160L;
            phase = Phase.EXTRACT_BREAK_SHULKER;
            return;
        }
        extractShulkerPos = null;
        phase = Phase.CRAFT_START;
    }

    private void tickExtractBreakShulker() {
        if (extractShulkerPos == null || !ShopShulkerPacker.isShulkerBlockAt(mc, extractShulkerPos)) {
            if (extractShulkerPos != null && ShopBaritoneCollector.isBaritoneAvailable()) {
                phaseStartTick = mc.level.getGameTime();
                deadlineTick = phaseStartTick + 120L;
                phase = Phase.EXTRACT_PICKUP_SHULKER;
                return;
            }
            extractShulkerPos = null;
            phase = Phase.CRAFT_START;
            return;
        }
        if (mc.level.getGameTime() >= deadlineTick) {
            extractShulkerPos = null;
            phase = Phase.CRAFT_START;
            return;
        }
        ShopBaritoneCollector.selectAndEquipBestTool(mc, extractShulkerPos);
        Direction face = ShopBaritoneCollector.bestBreakFace(mc.player, extractShulkerPos);
        if (!shulkerBreakStarted) {
            shulkerBreakStarted = mc.gameMode.startDestroyBlock(extractShulkerPos, face);
        } else if (!mc.gameMode.continueDestroyBlock(extractShulkerPos, face)) {
            shulkerBreakStarted = mc.gameMode.startDestroyBlock(extractShulkerPos, face);
        }
        ClientUtils.swing(mc.player, InteractionHand.MAIN_HAND);
    }

    private void tickExtractPickupShulker() {
        BlockPos anchor = extractShulkerPos != null ? extractShulkerPos : mc.player.blockPosition();
        ItemEntity drop = ShopBaritoneCollector.findDroppedShulker(mc.level, anchor, 6.0D);
        if (drop == null || mc.level.getGameTime() >= deadlineTick) {
            cancelBaritone();
            extractShulkerPos = null;
            phase = Phase.CRAFT_START;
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
                "§a[LitematicaHelper] 自动收集完成：收齐 %d 种 / 取出 %d 个%s，装箱 %d 盒%s%s（锁定起点半径 %s）",
                satisfiedTypes,
                totalCollectedItems,
                totalCraftedItems > 0 ? String.format("，自动合成 %d 个", totalCraftedItems) : "",
                packedShulkerCount,
                depositedShulkerCount > 0 ? String.format("（存入卸货容器 %d 盒）", depositedShulkerCount) : "",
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
        pendingCraftSteps.clear();
        activeCraftStep = null;
        activeCraftRemaining = 0;
        craftingReturnAfterPack = false;
        placedCraftTablePos = null;
        badCraftTablePositions.clear();
        hadMissingOnStart = false;
        sourceMaterialList = null;
        extractTargetKey = null;
        extractUsingQuickShulker = false;
        extractShulkerPos = null;
        extractMovedCount = 0;
        exhaustedExtractSlots.clear();
        dumpTargetPos = null;
        dumpMovedCount = 0;
    }

    public static String formatRadius(double radius) {
        if (radius <= 0.0D) {
            return "不限";
        }
        return ((int) Math.round(radius)) + "格";
    }
}
