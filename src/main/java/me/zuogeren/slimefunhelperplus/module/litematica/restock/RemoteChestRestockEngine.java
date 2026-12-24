package me.zuogeren.slimefunhelperplus.module.litematica.restock;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import me.aleksilassila.litematica.printer.config.Configs;
import me.aleksilassila.litematica.printer.core.action.ResourceLease;
import me.aleksilassila.litematica.printer.integration.inventory.MaterialRequest;
import me.aleksilassila.litematica.printer.integration.inventory.MaterialReservation;
import me.aleksilassila.litematica.printer.printer.action.ActionPort;
import me.matl114.events.Event;
import me.matl114.hacks.MovTasks;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.litematica.LitematicaHelperModule;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.SelectionChestFinder.FetchCandidate;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.SelectionChestFinder.IntBox;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.SelectionChestFinder.ReturnCandidate;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopBaritoneCollector;
import me.zuogeren.slimefunhelperplus.util.ChatProgressBar;
import me.zuogeren.slimefunhelperplus.util.RestockCameraLock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 远程箱子补货状态机：负责租约仲裁、背包满时 LRU 归还腾空位、分刻包传送与静默开箱同步。
 */
public final class RemoteChestRestockEngine {
    public static final String LEASE_OWNER = "sfhplus_remote_chest";
    private static final EnumSet<ResourceLease> LEASES = EnumSet.of(
            ResourceLease.LOOK,
            ResourceLease.MAIN_HAND,
            ResourceLease.INVENTORY,
            ResourceLease.CONTAINER,
            ResourceLease.INTERACTION);
    private static final long LEASE_TTL_NANOS = 10_000_000_000L;
    private static final int MAX_CHEST_TRIES_PER_REQUEST = 3;
    private static final int NOTICE_COOLDOWN_TICKS = 60;
    private static final int NOTICE_TTL_TICKS = 80;

    private enum Phase {
        IDLE,
        RETURNING_WAIT_CONTENT,
        COOLDOWN_NEXT_LEG,
        TRAVEL_TO_CONTAINER,
        FETCH_WAIT_CONTENT
    }

    private enum LegKind {
        FETCH,
        RETURN
    }

    private enum TeleportOutcome {
        ALREADY_AT_STAND,
        TELEPORTED,
        FAILED
    }

    private final Minecraft mc = Minecraft.getInstance();
    private final LitematicaHelperModule module;
    private final RestockRuntime runtime;
    private final WithdrawnItemLedger ledger = new WithdrawnItemLedger();
    private final Map<ContainerPosition, Long> chestCooldowns = new HashMap<>();
    private final ChatProgressBar progressBar = new ChatProgressBar("sfhplus:printer_remote_restock");

    private Phase phase = Phase.IDLE;
    @Nullable
    private ActionPort boundActionBroker;
    @Nullable
    private MaterialRequest activeRequest;
    @Nullable
    private MaterialReservation finishedReservation;

    @Nullable
    private Vec3 anchorPos;
    private boolean departedFromAnchor;
    private int attemptsRemaining;
    private int waitTicksLeft;
    private int cooldownTicksLeft;

    @Nullable
    private TeleportRoute route;
    @Nullable
    private TeleportRoute homeRoute;
    @Nullable
    private Vec3 homeRouteTarget;
    private int homeDelayTicks;
    @Nullable
    private Vec3 currentStandPos;
    private LegKind currentLegKind = LegKind.FETCH;
    private int standRetries;

    @Nullable
    private ContainerPosition currentTargetChest;
    @Nullable
    private BlockPos currentInteractPos;
    @Nullable
    private WithdrawnItemLedger.Entry pendingReturnEntry;

    private List<IntBox> activeSelectionBoxes = List.of();
    private final List<FetchCandidate> fetchQueue = new ArrayList<>();
    private final List<ReturnCandidate> returnQueue = new ArrayList<>();

    private boolean sawOpenScreen;
    private boolean sawContent;
    private int openedContainerId = -1;
    @Nullable
    private Component openedScreenTitle;

    private long lastNoticeTick = Long.MIN_VALUE;
    private long progressBarExpireTick = Long.MIN_VALUE;
    private long lastAdvancementTick = Long.MIN_VALUE;

    public RemoteChestRestockEngine(LitematicaHelperModule module, RestockRuntime runtime) {
        this.module = module;
        this.runtime = runtime;
    }

    public boolean isBusy() {
        return phase != Phase.IDLE || isHoming();
    }

    public void clearCacheState() {
        chestCooldowns.clear();
        if (!isBusy()) {
            fetchQueue.clear();
            returnQueue.clear();
        }
    }

    public boolean shouldSuppressScreen() {
        return phase == Phase.RETURNING_WAIT_CONTENT || phase == Phase.FETCH_WAIT_CONTENT;
    }

    private long currentGameTick() {
        return mc.level != null ? mc.level.getGameTime() : 0L;
    }

    // ---------- 外部事件回调 ----------

    public void onPreSetScreen(Event<Screen> event) {
        if (!shouldSuppressScreen()) {
            return;
        }
        if (event.context() instanceof AbstractContainerScreen<?>) {
            event.cancel();
        }
    }

    public void onOpenScreenPacket(Event<ClientboundOpenScreenPacket> event) {
        if (!shouldSuppressScreen()) {
            return;
        }
        ClientboundOpenScreenPacket packet = event.context();
        openedContainerId = packet.getContainerId();
        openedScreenTitle = packet.getTitle();
        sawOpenScreen = true;
    }

    public void onSetContentPacket(Event<ClientboundContainerSetContentPacket> event) {
        if (!shouldSuppressScreen() || mc.player == null) {
            return;
        }
        ClientboundContainerSetContentPacket packet = event.context();
        int containerId = packet.containerId();
        if (containerId == 0) {
            return;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu != null && menu != mc.player.inventoryMenu && menu.containerId == containerId) {
            openedContainerId = containerId;
            sawContent = true;
        }
    }

    public void onClosePacket(Event<ClientboundContainerClosePacket> event) {
        if (!shouldSuppressScreen()) {
            return;
        }
        // 服务端主动关闭了窗口：清掉等待标记以便下一拍清理并回锚点
        sawOpenScreen = false;
        sawContent = false;
        openedContainerId = -1;
        waitTicksLeft = 0;
    }

    public void onPreTick() {
        if (mc.player == null || mc.level == null) {
            if (phase != Phase.IDLE || departedFromAnchor || isHoming()) {
                forceResetWithoutTeleport();
            }
            return;
        }
        long now = currentGameTick();
        tickHomeRoute();
        if (phase == Phase.IDLE && !isHoming() && !departedFromAnchor && RestockCameraLock.isLocked()) {
            RestockCameraLock.requestUnlockAfterTicks(1);
        }
        RestockCameraLock.tickAutoUnlock();
        ledger.tickUsage(mc, now);
        pruneExpiredCooldowns(now);

        if (phase != Phase.IDLE) {
            if (!runtime.isActive() || !isPrinterWorkSwitchOn()) {
                abortAndReturnHome();
                return;
            }
            if (departedFromAnchor) {
                RemoteContainerOps.keepAnchoredAtStandPos(mc);
            }
            if (lastAdvancementTick != now) {
                advanceActivePhase(now);
            }
        } else if (progressBarExpireTick != Long.MIN_VALUE && now >= progressBarExpireTick) {
            progressBarExpireTick = Long.MIN_VALUE;
            progressBar.clear();
        }
    }

    public void onLeaveOrWorldSwitch() {
        forceResetWithoutTeleport();
        progressBar.clear();
        progressBarExpireTick = Long.MIN_VALUE;
        ledger.clear();
        chestCooldowns.clear();
    }

    public void onModuleDisabled() {
        if (phase != Phase.IDLE || departedFromAnchor) {
            abortAndReturnHome();
        }
        progressBar.clear();
        progressBarExpireTick = Long.MIN_VALUE;
        ledger.clear();
        chestCooldowns.clear();
    }

    // ---------- InventoryProvider 接口适配 ----------

    public MaterialReservation beginRequest(
            ActionPort actionBroker, MaterialRequest request, boolean inventoryChecked) {
        this.boundActionBroker = actionBroker;
        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            return unavailable(request);
        }
        if (!runtime.isActive() || !isPrinterWorkSwitchOn() || runtime.getScanner().isRunning()) {
            return unavailable(request);
        }
        if (request.source() == MaterialRequest.Source.PICK_BLOCK || request.hasCustomComponents()) {
            return unavailable(request);
        }
        if (!inventoryChecked) {
            Item already = request.findAvailableItem(mc.player);
            if (already != null) {
                return MaterialReservation.available(request, already);
            }
        }
        if (isHoming()) {
            return pending(request);
        }
        if (phase != Phase.IDLE) {
            if (activeRequest != null && activeRequest.token() == request.token()) {
                return pollStatus(actionBroker, request);
            }
            return pending(request);
        }
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            return unavailable(request);
        }

        List<IntBox> boxes = SelectionChestFinder.collectWoodenStickSelectionBoxes();
        if (boxes.isEmpty()) {
            return unavailable(request);
        }

        long now = currentGameTick();
        boolean allowShulker = !request.emptyShulkerOnly()
                && module.restockFetchShulkerBoxes.get()
                && isQuickShulkerEnabled();
        if (allowShulker && hasCarriedShulkerContaining(mc.player.getInventory(), request)) {
            // 背包里已经带着含目标材料的潜影盒，不再重复从箱子搬运新盒子
            allowShulker = false;
        }

        double maxDist = module.restockMaxTeleportDistance.get();
        List<FetchCandidate> candidates = SelectionChestFinder.findFetchCandidates(
                mc, runtime.getCache(), request, boxes, maxDist, allowShulker, chestCooldowns, now);
        if (candidates.isEmpty()) {
            if (SelectionChestFinder.hasOutOfRangeMatch(
                    mc, runtime.getCache(), request, boxes, maxDist, allowShulker)) {
                showThrottledNotice(
                        now,
                        "§e[RemoteRestock] §7"
                                + itemName(request.preferredItem())
                                + " 所在选区容器超出最大传送距离（"
                                + (int) maxDist
                                + " 格）");
            }
            return unavailable(request);
        }

        int freeSlots = countEmptyMainSlots(mc.player.getInventory());
        int reserve = module.restockReserveEmptySlots.get();
        boolean needSwapSpace = (freeSlots - reserve) < 1;
        if (needSwapSpace) {
            if (!module.restockSwapWithLruOnFull.get()
                    || !prepareLruReturnPlan(request, boxes, maxDist, now)) {
                showThrottledNotice(
                        now,
                        "§e[RemoteRestock] 背包空位不足（当前 "
                                + freeSlots
                                + " 格 / 预留 "
                                + reserve
                                + " 格）且无可归还材料，等待空出槽位后继续远程补货");
                return unavailable(request);
            }
        }

        if (!acquireLease(actionBroker)) {
            return pending(request);
        }

        this.activeRequest = request;
        this.finishedReservation = null;
        this.activeSelectionBoxes = boxes;
        this.fetchQueue.clear();
        this.fetchQueue.addAll(candidates);
        this.anchorPos = mc.player.position();
        this.departedFromAnchor = false;
        this.attemptsRemaining = MAX_CHEST_TRIES_PER_REQUEST;
        this.cooldownTicksLeft = 0;
        if (module.restockLockCameraOnRestock.get()) {
            RestockCameraLock.lock(mc.player.getEyePosition());
        }

        if (needSwapSpace) {
            if (!startNextReturnLeg(now)) {
                abortAndReturnHome();
                return unavailable(request);
            }
        } else {
            this.pendingReturnEntry = null;
            this.returnQueue.clear();
            if (!startNextFetchLeg(now)) {
                abortAndReturnHome();
                return unavailable(request);
            }
        }
        return pending(request);
    }

    public MaterialReservation pollStatus(ActionPort actionBroker, MaterialRequest request) {
        this.boundActionBroker = actionBroker;
        if (isHoming()) {
            return pending(request);
        }
        if (finishedReservation != null
                && activeRequest != null
                && activeRequest.token() == request.token()) {
            MaterialReservation result = finishedReservation;
            clearTaskState();
            return result;
        }
        if (activeRequest == null || activeRequest.token() != request.token() || phase == Phase.IDLE) {
            return unavailable(request);
        }
        if (mc.player == null || mc.level == null || !runtime.isActive() || !isPrinterWorkSwitchOn()) {
            abortAndReturnHome();
            return new MaterialReservation(request.token(), MaterialReservation.State.CANCELLED);
        }

        long now = currentGameTick();
        if (lastAdvancementTick != now) {
            advanceActivePhase(now);
        }

        if (finishedReservation != null
                && activeRequest != null
                && activeRequest.token() == request.token()) {
            MaterialReservation result = finishedReservation;
            clearTaskState();
            return result;
        }
        return phase == Phase.IDLE ? unavailable(request) : pending(request);
    }

    public void cancelOrReset() {
        if (phase != Phase.IDLE || departedFromAnchor) {
            abortAndReturnHome();
        } else {
            releaseLease();
            clearTaskState();
        }
    }

    // ---------- 状态机推进 ----------

    private void advanceActivePhase(long now) {
        lastAdvancementTick = now;
        if (isHoming()) {
            return;
        }
        switch (phase) {
            case RETURNING_WAIT_CONTENT -> tickReturningWaitContent(now);
            case COOLDOWN_NEXT_LEG -> tickCooldownNextLeg(now);
            case TRAVEL_TO_CONTAINER -> tickTravelToContainer(now);
            case FETCH_WAIT_CONTENT -> tickFetchWaitContent(now);
            case IDLE -> {}
        }
    }

    private void tickCooldownNextLeg(long now) {
        if (cooldownTicksLeft > 0) {
            cooldownTicksLeft--;
            if (cooldownTicksLeft > 0) {
                return;
            }
        }
        if (mc.player == null || activeRequest == null) {
            abortAndReturnHome();
            return;
        }
        int freeSlots = countEmptyMainSlots(mc.player.getInventory());
        int reserve = module.restockReserveEmptySlots.get();
        if ((freeSlots - reserve) < 1) {
            if (!returnQueue.isEmpty() && pendingReturnEntry != null) {
                if (startNextReturnLeg(now)) {
                    return;
                }
            }
            if (module.restockSwapWithLruOnFull.get()
                    && prepareLruReturnPlan(
                            activeRequest,
                            activeSelectionBoxes,
                            module.restockMaxTeleportDistance.get(),
                            now)
                    && startNextReturnLeg(now)) {
                return;
            }
            finishWithUnavailable();
            return;
        }
        if (!startNextFetchLeg(now)) {
            finishWithUnavailable();
        }
    }

    private void tickReturningWaitContent(long now) {
        if (!sawContent) {
            if (isStandPositionLost() && retryTravelToStand()) {
                return;
            }
            if (--waitTicksLeft > 0) {
                return;
            }
            failCurrentLeg(now, "§e[RemoteRestock] 归还开箱等待超时，切换容器或重试");
            return;
        }

        AbstractContainerMenu menu = mc.player != null ? mc.player.containerMenu : null;
        if (menu == null || menu == mc.player.inventoryMenu || pendingReturnEntry == null) {
            markChestCooldown(currentTargetChest, now);
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            enterNextLegCooldown();
            return;
        }

        int topSize = RemoteContainerOps.countTopSlots(menu);
        RemoteContainerOps.updateContainerCache(runtime.getCache(), currentTargetChest, menu, topSize);

        SimpleContainer topSnapshot = RemoteContainerOps.snapshotTop(menu, topSize);
        if (!SelectionChestFinder.hasRoomFor(topSnapshot, pendingReturnEntry.item)) {
            showThrottledNotice(now, "§e[RemoteRestock] 归还容器已无空位，换下一个容器");
            markChestCooldown(currentTargetChest, now);
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            enterNextLegCooldown();
            return;
        }

        int invSlot = WithdrawnItemLedger.findReturnableSlot(mc.player.getInventory(), pendingReturnEntry);
        int menuSlot = findMenuSlotForPlayerInventory(menu, invSlot);
        if (menuSlot < 0) {
            showThrottledNotice(now, "§e[RemoteRestock] 背包中找不到可归还的整组材料（可能已被打印机用掉）");
            pendingReturnEntry = null;
            returnQueue.clear();
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            enterNextLegCooldown();
            return;
        }

        int beforeTotal = WithdrawnItemLedger.countMainInventoryItem(
                mc.player.getInventory(), pendingReturnEntry.item);
        mc.gameMode.handleContainerInput(
                menu.containerId, menuSlot, 0, ContainerInput.QUICK_MOVE, mc.player);
        int afterTotal = WithdrawnItemLedger.countMainInventoryItem(
                mc.player.getInventory(), pendingReturnEntry.item);
        int deposited = Math.max(0, beforeTotal - afterTotal);
        RemoteContainerOps.updateContainerCache(runtime.getCache(), currentTargetChest, menu, topSize);
        if (deposited > 0) {
            ledger.recordReturned(mc, pendingReturnEntry.item, deposited);
        } else {
            showThrottledNotice(now, "§e[RemoteRestock] 归还未成功（容器不接收该物品），换下一个容器");
            markChestCooldown(currentTargetChest, now);
        }

        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        if (deposited > 0) {
            pendingReturnEntry = null;
            returnQueue.clear();
        }
        // 归还后不先回原位置，停 1 刻同步位置后直接衔接前往取物容器或下一个归还容器
        enterNextLegCooldown();
    }

    private void tickFetchWaitContent(long now) {
        if (!sawContent) {
            if (isStandPositionLost() && retryTravelToStand()) {
                return;
            }
            if (--waitTicksLeft > 0) {
                return;
            }
            failCurrentLeg(now, "§e[RemoteRestock] 远程开箱等待超时，切换容器或跳过");
            return;
        }

        AbstractContainerMenu menu = mc.player != null ? mc.player.containerMenu : null;
        if (menu == null || menu == mc.player.inventoryMenu || activeRequest == null) {
            markChestCooldown(currentTargetChest, now);
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            finishWithUnavailable();
            return;
        }

        int topSize = RemoteContainerOps.countTopSlots(menu);
        RemoteContainerOps.updateContainerCache(runtime.getCache(), currentTargetChest, menu, topSize);

        int freeSlots = countEmptyMainSlots(mc.player.getInventory());
        int allowedStacks = computeAllowedFetchStacks(freeSlots, activeRequest);
        if (allowedStacks <= 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            finishWithUnavailable();
            return;
        }

        int takenLooseStacks = 0;
        Map<Item, Integer> beforeCounts = new HashMap<>();
        for (Item item : activeRequest.acceptedItems()) {
            beforeCounts.put(
                    item, WithdrawnItemLedger.countInventoryItem(mc.player.getInventory(), item));
        }

        for (int i = 0; i < topSize && takenLooseStacks < allowedStacks; i++) {
            ItemStack stack = menu.getSlot(i).getItem();
            if (SelectionChestFinder.matchesLoose(stack, activeRequest)) {
                mc.gameMode.handleContainerInput(
                        menu.containerId, i, 0, ContainerInput.QUICK_MOVE, mc.player);
                takenLooseStacks++;
            }
        }

        boolean fetchedAny = false;
        if (takenLooseStacks > 0) {
            for (Item item : activeRequest.acceptedItems()) {
                int before = beforeCounts.getOrDefault(item, 0);
                int after = WithdrawnItemLedger.countInventoryItem(mc.player.getInventory(), item);
                int added = Math.max(0, after - before);
                if (added > 0) {
                    fetchedAny = true;
                    ledger.recordWithdrawal(mc, item, currentTargetChest, added, now);
                }
            }
        } else if (!activeRequest.emptyShulkerOnly()
                && module.restockFetchShulkerBoxes.get()
                && isQuickShulkerEnabled()) {
            for (int i = 0; i < topSize; i++) {
                ItemStack stack = menu.getSlot(i).getItem();
                if (SelectionChestFinder.matchesShulkerContainingItem(stack, activeRequest)) {
                    int beforeBoxes = WithdrawnItemLedger.countInventoryItem(
                            mc.player.getInventory(), stack.getItem());
                    mc.gameMode.handleContainerInput(
                            menu.containerId, i, 0, ContainerInput.QUICK_MOVE, mc.player);
                    int afterBoxes = WithdrawnItemLedger.countInventoryItem(
                            mc.player.getInventory(), stack.getItem());
                    if (afterBoxes > beforeBoxes) {
                        fetchedAny = true;
                    }
                    break;
                }
            }
        }

        RemoteContainerOps.updateContainerCache(runtime.getCache(), currentTargetChest, menu, topSize);
        RemoteContainerOps.closeSilentContainerIfOpen(mc);

        if (!fetchedAny) {
            markChestCooldown(currentTargetChest, now);
            if (attemptsRemaining > 0 && !fetchQueue.isEmpty()) {
                enterNextLegCooldown();
                return;
            }
            finishWithUnavailable();
            return;
        }

        returnToAnchor();

        Item available = activeRequest.findAvailableItem(mc.player);
        releaseLease();
        phase = Phase.IDLE;
        progressBarExpireTick = Long.MIN_VALUE;
        progressBar.clear();
        if (available != null) {
            finishedReservation = MaterialReservation.available(activeRequest, available);
        } else {
            // 刚把含该材料的潜影盒拿进背包，交由下一轮请求里的 QuickShulker 自动开盒提取
            finishedReservation = unavailable(activeRequest);
        }
    }

    // ---------- 起飞 / 归位 / 清理 ----------

    private boolean prepareLruReturnPlan(
            MaterialRequest request, List<IntBox> boxes, double maxDist, long now) {
        // 先即时同步一次背包消耗与主手物品，避免同 tick 刚放完主手方块就因 PreTick 时序差被误选为最久未用
        ledger.tickUsage(mc, now);
        List<WithdrawnItemLedger.Entry> lru = ledger.getLruCandidates(
                mc, item -> request.accepts(item));
        for (WithdrawnItemLedger.Entry entry : lru) {
            List<ReturnCandidate> chests = SelectionChestFinder.findReturnCandidates(
                    mc, runtime.getCache(), entry.item, entry.originChest, boxes, maxDist, chestCooldowns, now);
            if (!chests.isEmpty()) {
                this.pendingReturnEntry = entry;
                this.returnQueue.clear();
                this.returnQueue.addAll(chests);
                return true;
            }
        }
        this.pendingReturnEntry = null;
        this.returnQueue.clear();
        return false;
    }

    private boolean prepareNextLruEntry(long now) {
        if (activeRequest == null) {
            return false;
        }
        return prepareLruReturnPlan(
                activeRequest, activeSelectionBoxes, module.restockMaxTeleportDistance.get(), now);
    }

    private boolean startNextReturnLeg(long now) {
        if (mc.player == null || anchorPos == null) {
            return false;
        }
        double maxDist = module.restockMaxTeleportDistance.get();
        Vec3 fromPos = mc.player.position();
        boolean failedAny = false;
        while (!returnQueue.isEmpty()) {
            ReturnCandidate candidate = returnQueue.removeFirst();
            BlockPos chestBlock = candidate.position().getFirst().getPos();
            Vec3 standPos = SelectionChestFinder.findHoverStandPos(mc, chestBlock, fromPos);
            if (standPos == null) {
                failedAny = true;
                markChestCooldown(candidate.position(), now);
                continue;
            }
            currentTargetChest = candidate.position();
            currentInteractPos = chestBlock;
            currentStandPos = standPos;
            currentLegKind = LegKind.RETURN;
            standRetries = 0;
            TeleportOutcome outcome = teleportToStandPos(standPos, maxDist);
            if (outcome == TeleportOutcome.FAILED) {
                if (!beginRouteToContainer(maxDist)) {
                    failedAny = true;
                    markChestCooldown(candidate.position(), now);
                    continue;
                }
            } else if (outcome == TeleportOutcome.TELEPORTED) {
                beginVerifyArrival(maxDist);
            }
            if (phase != Phase.TRAVEL_TO_CONTAINER) {
                openCurrentContainer();
            }
            return true;
        }
        if (failedAny) {
            showThrottledNotice(now, "§e[RemoteRestock] 无法传送至归还容器上方（容器上方被遮挡或超距）");
        }
        return false;
    }

    private boolean startNextFetchLeg(long now) {
        if (mc.player == null || anchorPos == null) {
            return false;
        }
        double maxDist = module.restockMaxTeleportDistance.get();
        Vec3 fromPos = mc.player.position();
        boolean failedAny = false;
        while (!fetchQueue.isEmpty() && attemptsRemaining > 0) {
            FetchCandidate candidate = fetchQueue.removeFirst();
            attemptsRemaining--;
            BlockPos chestBlock = candidate.position().getFirst().getPos();
            Vec3 standPos = SelectionChestFinder.findHoverStandPos(mc, chestBlock, fromPos);
            if (standPos == null) {
                failedAny = true;
                markChestCooldown(candidate.position(), now);
                continue;
            }
            currentTargetChest = candidate.position();
            currentInteractPos = chestBlock;
            currentStandPos = standPos;
            currentLegKind = LegKind.FETCH;
            standRetries = 0;
            TeleportOutcome outcome = teleportToStandPos(standPos, maxDist);
            if (outcome == TeleportOutcome.FAILED) {
                if (!beginRouteToContainer(maxDist)) {
                    failedAny = true;
                    markChestCooldown(candidate.position(), now);
                    continue;
                }
            } else if (outcome == TeleportOutcome.TELEPORTED) {
                beginVerifyArrival(maxDist);
            }
            if (phase != Phase.TRAVEL_TO_CONTAINER) {
                openCurrentContainer();
            }
            return true;
        }
        if (failedAny) {
            showThrottledNotice(now, "§e[RemoteRestock] 无法传送至取物容器上方（容器上方被遮挡或超距）");
        }
        return false;
    }

    /** 无墙直传失败或遇墙时，规划 3 拍穿墙传送或中转点分段路线，到位后再开箱。 */
    private boolean beginRouteToContainer(double maxDist) {
        if (mc.player == null || currentStandPos == null) {
            return false;
        }
        TeleportRoute planned = TeleportRoute.plan(mc, mc.player.position(), currentStandPos, maxDist);
        if (planned == null) {
            return false;
        }
        cancelRoute();
        route = planned;
        departedFromAnchor = true;
        phase = Phase.TRAVEL_TO_CONTAINER;
        BlockPos chestBlock = currentInteractPos;
        if (planned.isArchRoute()) {
            showActiveProgress(
                    "§b[RemoteRestock] §3穿墙分拍传送中 §7→ §e"
                            + (chestBlock != null ? chestBlock.toShortString() : ""));
        } else {
            showActiveProgress(
                    "§b[RemoteRestock] §3路径规划分段传送中 §7("
                            + planned.remainingHops()
                            + " 跳) §7→ §e"
                            + (chestBlock != null ? chestBlock.toShortString() : ""));
        }
        return true;
    }

    /** 单刻包传送已发出后，等服务端回弹窗口过去并确认真的到位再开箱；被回弹则按分段路线重试。 */
    private void beginVerifyArrival(double maxDist) {
        if (mc.player == null || currentStandPos == null) {
            return;
        }
        cancelRoute();
        route = TeleportRoute.verifying(mc, currentStandPos, maxDist);
        phase = Phase.TRAVEL_TO_CONTAINER;
    }

    private void tickTravelToContainer(long now) {
        TeleportRoute active = route;
        if (active == null) {
            failCurrentLeg(now, "§e[RemoteRestock] 分段传送路线丢失，切换容器");
            return;
        }
        TeleportRoute.State state = active.tick();
        if (state == TeleportRoute.State.RUNNING) {
            return;
        }
        active.cancel();
        route = null;
        if (state == TeleportRoute.State.DONE) {
            openCurrentContainer();
        } else {
            failCurrentLeg(now, "§e[RemoteRestock] 分段传送失败（被遮挡、服务端回弹或区块未加载）");
        }
    }

    private void openCurrentContainer() {
        BlockPos chestBlock = currentInteractPos;
        if (chestBlock == null) {
            return;
        }
        resetWaitFlags();
        waitTicksLeft = module.restockResponseTimeoutTicks.get();
        if (currentLegKind == LegKind.RETURN) {
            phase = Phase.RETURNING_WAIT_CONTENT;
            String returnItemName = pendingReturnEntry != null
                    ? itemName(pendingReturnEntry.item)
                    : "";
            showActiveProgress(
                    "§b[RemoteRestock] §7背包已满，归还 §f"
                            + returnItemName
                            + " §7→ §e"
                            + chestBlock.toShortString());
        } else {
            phase = Phase.FETCH_WAIT_CONTENT;
            String fetchItemName = activeRequest != null
                    ? itemName(activeRequest.preferredItem())
                    : "";
            showActiveProgress(
                    "§b[RemoteRestock] §3远程取货: §f"
                            + fetchItemName
                            + " §7→ §e"
                            + chestBlock.toShortString());
        }
        ShopBaritoneCollector.openContainer(mc, chestBlock);
    }

    /** 服务端把玩家回弹离开了落脚点（水平偏离明显）。 */
    private boolean isStandPositionLost() {
        if (mc.player == null || currentStandPos == null || !departedFromAnchor) {
            return false;
        }
        double dx = mc.player.getX() - currentStandPos.x;
        double dz = mc.player.getZ() - currentStandPos.z;
        return dx * dx + dz * dz > 4.0D;
    }

    /** 落脚点被回弹时，从当前位置重新规划路线再次前往；超过重试次数返回 false。 */
    private boolean retryTravelToStand() {
        if (mc.player == null || currentStandPos == null || standRetries >= 2) {
            return false;
        }
        standRetries++;
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        return beginRouteToContainer(module.restockMaxTeleportDistance.get());
    }

    private void failCurrentLeg(long now, String message) {
        showThrottledNotice(now, message);
        markChestCooldown(currentTargetChest, now);
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        if (currentLegKind == LegKind.RETURN) {
            if (!returnQueue.isEmpty() || prepareNextLruEntry(now)) {
                enterNextLegCooldown();
            } else {
                finishWithUnavailable();
            }
        } else if (attemptsRemaining > 0 && !fetchQueue.isEmpty()) {
            enterNextLegCooldown();
        } else {
            finishWithUnavailable();
        }
    }

    private boolean isHoming() {
        return homeRoute != null || homeDelayTicks > 0;
    }

    /**
     * 拿完物品后不立刻传送回去：先等一刻让服务端收到客户端最新位置（潜影盒盖子推动、玩家自己移动都会造成位置偏差），
     * 再从真实位置起跳，并确认真的回到了起点，被回弹则从服务端给的位置重新规划。
     */
    private void tickHomeRoute() {
        if (mc.player == null) {
            return;
        }
        Vec3 home = homeRouteTarget;
        if (homeRoute == null) {
            if (homeDelayTicks <= 0 || home == null) {
                homeDelayTicks = 0;
                return;
            }
            RemoteContainerOps.keepAnchoredAtStandPos(mc);
            if (--homeDelayTicks > 0) {
                return;
            }
            Vec3 from = mc.player.position();
            double maxDist = Math.max(200.0, module.restockMaxTeleportDistance.get());
            if (from.distanceToSqr(home) <= 1.0E-4) {
                RemoteContainerOps.alignAndAnchor(mc, home);
                homeRouteTarget = null;
            } else if (RemoteContainerOps.executeDirectTeleport(mc, from, home, maxDist)) {
                homeRoute = TeleportRoute.verifying(mc, home, maxDist);
                MovTasks.setupAutoResync(home);
            } else {
                TeleportRoute planned = TeleportRoute.plan(mc, from, home, maxDist);
                if (planned != null) {
                    homeRoute = planned;
                } else {
                    RemoteContainerOps.alignAndAnchor(mc, home);
                    homeRouteTarget = null;
                }
            }
            return;
        }
        RemoteContainerOps.keepAnchoredAtStandPos(mc);
        TeleportRoute.State state = homeRoute.tick();
        if (state == TeleportRoute.State.RUNNING) {
            return;
        }
        cancelHomeRoute();
        homeRouteTarget = null;
        if (home != null) {
            RemoteContainerOps.alignAndAnchor(mc, home);
        }
    }

    private void enterNextLegCooldown() {
        phase = Phase.COOLDOWN_NEXT_LEG;
        cooldownTicksLeft = 1;
    }

    private TeleportOutcome teleportToStandPos(Vec3 targetStandPos, double maxDist) {
        if (mc.player == null) {
            return TeleportOutcome.FAILED;
        }
        Vec3 from = mc.player.position();
        if (from.distanceToSqr(targetStandPos) <= 1.0E-4) {
            // 已在落脚点（同箱或相邻箱直接可交互）时保留 departedFromAnchor，任务结束后仍需传回原位置
            return TeleportOutcome.ALREADY_AT_STAND;
        }
        if (!RemoteContainerOps.executeDirectTeleport(mc, from, targetStandPos, maxDist)) {
            return TeleportOutcome.FAILED;
        }
        departedFromAnchor = true;
        RemoteContainerOps.keepAnchoredAtStandPos(mc);
        MovTasks.setupAutoResync(targetStandPos);
        return TeleportOutcome.TELEPORTED;
    }

    private void returnToAnchor() {
        if (mc.player == null) {
            departedFromAnchor = false;
            return;
        }
        if (departedFromAnchor && anchorPos != null) {
            if (mc.player.position().distanceToSqr(anchorPos) > 1.0E-4) {
                homeRouteTarget = anchorPos;
                homeDelayTicks = 1;
                departedFromAnchor = false;
                return;
            }
            RemoteContainerOps.alignAndAnchor(mc, anchorPos);
        }
        departedFromAnchor = false;
    }

    private int computeAllowedFetchStacks(int freeSlots, MaterialRequest request) {
        int reserve = module.restockReserveEmptySlots.get();
        int usableFreeSlots = Math.max(0, freeSlots - reserve);
        if (usableFreeSlots <= 0) {
            return 0;
        }
        int baseMax = Math.min(module.restockMaxStacksPerFetch.get(), usableFreeSlots);
        if (!module.restockDynamicRenderLayerFetch.get()
                || freeSlots <= 10
                || request.emptyShulkerOnly()
                || request.hasCustomComponents()) {
            return baseMax;
        }
        // 背包空位＞10格时允许最多使用约一半可用空位（至少保留一定缓冲格给其他材料），并按当前渲染层实际缺料决定组数
        int extraCap = Math.min(usableFreeSlots, Math.max(baseMax, (usableFreeSlots + 1) / 2));
        int maxStackSize = Math.max(1, request.preferredItem().getDefaultMaxStackSize());
        int missing = RenderLayerDemandCounter.estimateMissingInRenderLayer(
                mc, request, extraCap * maxStackSize);
        if (missing <= 0) {
            return baseMax;
        }
        int neededStacks = (missing + maxStackSize - 1) / maxStackSize;
        return Math.min(extraCap, Math.max(baseMax, neededStacks));
    }

    private void finishWithUnavailable() {
        MaterialRequest req = activeRequest;
        returnToAnchor();
        releaseLease();
        phase = Phase.IDLE;
        if (req != null) {
            finishedReservation = unavailable(req);
        }
    }

    private void cancelRoute() {
        if (route != null) {
            route.cancel();
            route = null;
        }
    }

    private void cancelHomeRoute() {
        if (homeRoute != null) {
            homeRoute.cancel();
            homeRoute = null;
        }
    }

    private void abortAndReturnHome() {
        cancelRoute();
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        returnToAnchor();
        releaseLease();
        clearTaskState();
    }

    private void forceResetWithoutTeleport() {
        RestockCameraLock.unlockImmediate();
        cancelRoute();
        cancelHomeRoute();
        homeRouteTarget = null;
        homeDelayTicks = 0;
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        releaseLease();
        clearTaskState();
        departedFromAnchor = false;
    }

    private void clearTaskState() {
        cancelRoute();
        phase = Phase.IDLE;
        activeRequest = null;
        finishedReservation = null;
        anchorPos = null;
        departedFromAnchor = false;
        attemptsRemaining = 0;
        waitTicksLeft = 0;
        cooldownTicksLeft = 0;
        currentTargetChest = null;
        currentInteractPos = null;
        currentStandPos = null;
        standRetries = 0;
        pendingReturnEntry = null;
        activeSelectionBoxes = List.of();
        fetchQueue.clear();
        returnQueue.clear();
        resetWaitFlags();
    }

    private void resetWaitFlags() {
        sawOpenScreen = false;
        sawContent = false;
        openedContainerId = -1;
        openedScreenTitle = null;
    }

    private boolean acquireLease(ActionPort actionBroker) {
        return actionBroker != null && actionBroker.tryAcquire(LEASE_OWNER, LEASES, LEASE_TTL_NANOS);
    }

    private void releaseLease() {
        if (boundActionBroker != null) {
            try {
                boundActionBroker.releaseOwner(LEASE_OWNER);
            } catch (Throwable ignored) {
            }
        }
    }

    private void markChestCooldown(@Nullable ContainerPosition pos, long nowTick) {
        if (pos == null) {
            return;
        }
        long ticks = Math.max(20L, module.restockRetryCooldownSeconds.get() * 20L);
        chestCooldowns.put(pos, nowTick + ticks);
    }

    private void pruneExpiredCooldowns(long nowTick) {
        if (!chestCooldowns.isEmpty()) {
            chestCooldowns.entrySet().removeIf(e -> e.getValue() <= nowTick);
        }
    }

    private void showActiveProgress(String text) {
        progressBarExpireTick = Long.MIN_VALUE;
        progressBar.update(text);
    }

    private void showThrottledNotice(long nowTick, String text) {
        if (lastNoticeTick != Long.MIN_VALUE
                && nowTick >= lastNoticeTick
                && nowTick - lastNoticeTick < NOTICE_COOLDOWN_TICKS) {
            return;
        }
        lastNoticeTick = nowTick;
        progressBarExpireTick = nowTick + NOTICE_TTL_TICKS;
        progressBar.update(text, true);
    }

    // ---------- 工具判断 ----------

    private static boolean isPrinterWorkSwitchOn() {
        try {
            return Configs.Core.WORK_SWITCH.getBooleanValue();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isQuickShulkerEnabled() {
        try {
            return Configs.Placement.QUICK_SHULKER.getBooleanValue();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int countEmptyMainSlots(Inventory inv) {
        int empty = 0;
        for (int i = 0; i < 36; i++) {
            if (inv.getItem(i).isEmpty()) {
                empty++;
            }
        }
        return empty;
    }

    private static boolean hasCarriedShulkerContaining(Inventory inv, MaterialRequest request) {
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && SelectionChestFinder.matchesShulkerContainingItem(s, request)) {
                return true;
            }
        }
        return false;
    }

    private static int findMenuSlotForPlayerInventory(AbstractContainerMenu menu, int invSlot) {
        if (menu == null || invSlot < 0) {
            return -1;
        }
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.getSlot(i);
            if (slot.container instanceof Inventory && slot.getContainerSlot() == invSlot) {
                return i;
            }
        }
        return -1;
    }

    private static String itemName(@Nullable Item item) {
        return item == null ? "" : new ItemStack(item).getHoverName().getString();
    }

    private static MaterialReservation pending(MaterialRequest request) {
        return new MaterialReservation(request.token(), MaterialReservation.State.PENDING);
    }

    private static MaterialReservation unavailable(MaterialRequest request) {
        return new MaterialReservation(request.token(), MaterialReservation.State.UNAVAILABLE);
    }
}
