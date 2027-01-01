package me.zuogeren.slimefunhelperplus.module.shophelper.engine;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import me.matl114.hacks.utils.move.goal.IPathGoal;
import me.matl114.managers.Tasks;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopHelperModule;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerProfile;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerStore;
import me.zuogeren.slimefunhelperplus.module.shophelper.SilentShopEngine;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.DynamicShopAdapter;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.ShopAdapter;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.ShopScreenKind;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipePlanner;
import me.zuogeren.slimefunhelperplus.util.BaritoneContainerHelper;
import me.zuogeren.slimefunhelperplus.util.BaritonePathGuard;
import me.zuogeren.slimefunhelperplus.util.ChatProgressBar;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import me.zuogeren.slimefunhelperplus.util.SilentContainerUtils;
import me.zuogeren.slimefunhelperplus.util.craft.AutoCrafter;
import me.zuogeren.slimefunhelperplus.util.craft.CraftStep;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 静默商店引擎的共享任务状态上下文与宿主原语回调契约。
 *
 * <p>各子状态机（装箱、Baritone 回收、取料、合成、周围容器扫描等）围绕同一上下文协作，
 * 避免状态字段分散以及子类与主引擎之间的循环依赖。
 */
public final class ShopTaskContext {
    public static final int SEARCH_NO_RESPONSE_TICKS = 14;
    public static final int IN_PLACE_QUIET_TICKS = 2;
    public static final int COOLDOWN_BACKOFF_TICKS = 10;

    public enum State {
        IDLE,
        EXTRACTING_PLACE,
        EXTRACTING_PLACE_WAIT,
        EXTRACTING_TAKE,
        OPENING_ENTRY,
        LOCATING_ITEM,
        TRADING,
        PACKING_PLACE,
        PACKING_WAIT_DROP_FREE,
        PACKING_PLACE_WAIT,
        PACKING_WAIT_DROPPED_PICKUP,
        PACKING_DEPOSIT,
        PACKING_RESUME_SHOP,
        COLLECTING_BREAK,
        COLLECTING_FIND_DROP,
        COLLECTING_FIND_CHEST,
        COLLECTING_MOVE_TO_CHEST,
        COLLECTING_OPEN_CHEST,
        COLLECTING_STORE_CHEST,
        COLLECTING_RETURN,
        SCAN_CHEST_NEXT,
        SCAN_CHEST_MOVE,
        SCAN_CHEST_OPEN,
        SCAN_CHEST_READ,
        SCAN_CHEST_RETURN,
        CRAFTING_PREPARE,
        CRAFTING_TABLE_PLACE_WAIT,
        CRAFTING_OPEN_TABLE,
        CRAFTING_FILL,
        CRAFTING_TAKE,
        CLOSING
    }

    public enum TaskMode {
        SELL,
        BUY,
        SCAN_CATALOG,
        PROBE_PRICE,
        SCAN_NEARBY_CHESTS
    }

    public enum WaitKind {
        NONE,
        OPEN_AND_CONTENT,
        IN_PLACE_REFRESH
    }

    public static final class ExtractTarget {
        public final ItemStack sample;
        public final String label;
        public int remainingCount;

        public ExtractTarget(ItemStack sample, int amount) {
            this.sample = sample.copyWithCount(1);
            this.label = ShopItemMatcher.displayLabel(sample);
            this.remainingCount = Math.max(0, amount);
        }
    }

    public static final class TradeTarget {
        public final boolean buy;
        public final boolean fillInventory;
        public final ItemStack sample;
        @Nullable public final ShopServerProfile.CachedShopItem cachedHint;
        public final String label;
        public final int initialTarget;
        public int remainingTarget;
        public int batchBoughtCount;
        public boolean keepForShulkerPrep;

        public TradeTarget(
                boolean buy,
                boolean fillInventory,
                ItemStack sample,
                @Nullable ShopServerProfile.CachedShopItem cachedHint,
                int targetAmount) {
            this.buy = buy;
            this.fillInventory = fillInventory;
            this.sample = sample.copyWithCount(1);
            this.cachedHint = cachedHint;
            String baseLabel = cachedHint != null
                            && cachedHint.displayName != null
                            && !cachedHint.displayName.isBlank()
                    ? cachedHint.displayName
                    : ShopItemMatcher.displayLabel(sample);
            this.label = baseLabel;
            this.initialTarget = targetAmount;
            this.remainingTarget = targetAmount;
        }
    }

    /** 供各子协作类调用主引擎公共原语的回调接口。 */
    public interface ShopEngineHost {
        ShopAdapter currentAdapter();

        ShopScreenKind classifyForNavigation(
                ShopAdapter adapter, String rawTitle, AbstractContainerMenu menu);

        void beginWait(WaitKind kind, int timeoutTicks);

        void sendClick(
                AbstractContainerMenu menu, int slotIndex, int button, ContainerInput inputType);

        void launchCurrentTradeQueueIntoShop();

        void transitionToCraftChunk(int chunkIdx);

        void loadCraftChunkIntoQueue(int chunkIdx);

        boolean populateTradeQueueForBuyRequests(List<SilentShopEngine.BuyRequest> requests);

        void finishTask();

        void abort(String message);

        void trace(String message);

        void resetItemNavigation();

        void clearPendingSlotSettle();

        void beginShulkerPackingNow();

        void openPlacedShulker(BlockPos pos);

        void beginTempDropForShulkerCraft();

        void beginBaritoneCollect(BlockPos shulkerPos, boolean finishAfter);

        void startOnSpotShulkerCraft();
    }

    public final Minecraft mc;
    public final ShopHelperModule module;
    public final ShopServerStore store;
    public final ChatProgressBar progressBar =
            new ChatProgressBar("slimefunhelperplus:shophelper_progress");
    public final BaritonePathGuard baritoneGuard = new BaritonePathGuard();

    // 静默任务状态
    public State state = State.IDLE;
    public TaskMode taskMode = TaskMode.SELL;
    public WaitKind waitKind = WaitKind.NONE;
    public int waitStartTick = 0;
    public int waitTimeoutTicks = 40;
    public boolean sawOpenScreenInWait = false;
    public int lastSyncedTick = -100;
    public int lastClickTick = -100;
    public int adaptiveMinClickTicks = 0;
    public int lastSlotPacketTick = -100;
    public boolean sawAnySlotPacket = false;

    public int activeContainerId = -1;
    public String activeScreenTitle = "";
    public boolean silentInterceptEnabled = true;

    public final List<TradeTarget> tradeQueue = new ArrayList<>();
    public final Set<String> scanVisitedPages = new HashSet<>();
    @Nullable public Runnable scanCompleteCallback = null;
    public int currentTargetIndex = 0;
    public int entryStepIndex = 0;
    public boolean triedStartPageSearch = false;
    public boolean triedShopPageSearch = false;
    public int pageFlipCount = 0;
    @Nullable public String firstPageFingerprint = null;
    @Nullable public String lastPageFingerprint = null;
    public boolean scanningBackward = false;
    public boolean directionInitialized = false;
    public boolean reversedFromEnd = false;
    public boolean retriedCurrentPageWall = false;
    public boolean pendingOpenTradeClick = false;
    public boolean retriedOpenTradeClick = false;

    // 交易点击回包校验
    public boolean pendingTradeCheck = false;
    public boolean retriedTradeClick = false;
    public boolean lastTradeWasBuyAll = false;
    public int invCountBeforeTrade = 0;
    public int totalTradedCount = 0;
    public int tradedItemKinds = 0;
    public boolean currentKindTradedAny = false;
    public final List<String> skippedLabels = new ArrayList<>();

    // 空潜影盒自动暂存状态
    public final Set<BlockPos> fullOrFailedShulkers = new HashSet<>();
    @Nullable public BlockPos activeShulkerPos = null;
    @Nullable public BlockPos pendingShulkerPos = null;
    public int packCooldownUntilTick = -1;
    public int packDeadlineTick = -1;
    public int packPlaceRetries = 0;
    public int lastDepositClickTick = -100;
    public int depositSettleUntilTick = -1;
    public boolean depositWaitingFinalSettle = false;
    public boolean depositBoxFullDetected = false;
    public boolean clickedInCurrentShulker = false;

    // 背包无空位时暂丢 1 组物品到脚下合成空潜影盒再捡回存入
    public boolean tempDropActive = false;
    public boolean tempDropThrown = false;
    public int tempDropTargetSlot = -1;
    @Nullable public ItemStack tempDroppedSample = null;
    public int tempDroppedCountBefore = 0;
    public int tempDroppedThrowTick = -1;
    public int tempDropDeadlineTick = -1;

    // Baritone 自动挖起、捡取、存箱与返回原位状态
    public final Set<BlockPos> fullOrFailedChests = new HashSet<>();
    public final List<ItemStack> preBreakNonEmptyShulkers = new ArrayList<>();
    public final List<ItemStack> preBreakAllShulkers = new ArrayList<>();
    @Nullable public BlockPos collectReturnPos = null;
    @Nullable public BlockPos collectTargetShulkerPos = null;
    @Nullable public BlockPos targetChestPos = null;
    @Nullable public ItemStack collectedShulkerSample = null;
    @Nullable public Vec3 lastBaritoneGoalVec = null;
    public boolean collectFinishAfter = false;
    public boolean collectFinalDone = false;
    public boolean collectBreakStarted = false;
    public boolean collectPickupDetected = false;
    public boolean collectAllowFallbackEmpty = false;
    public int shulkerCountBeforeBreak = 0;
    public int collectStartTick = 0;
    public int collectDeadlineTick = -1;
    public int collectSettleUntilTick = -1;
    public int collectStoreSlotIndex = -1;
    public boolean collectStoreWaitingSettle = false;
    public int totalShulkersCollected = 0;
    public int totalShulkersStoredInChest = 0;

    // 断点续购：周围箱子/木桶/潜影盒内容物扫描状态
    public final List<BlockPos> nearbyScanQueue = new ArrayList<>();
    public final Map<String, Integer> nearbyScannedCounts = new LinkedHashMap<>();
    @Nullable public BlockPos currentNearbyScanPos = null;
    @Nullable public BiConsumer<Map<String, Integer>, Integer> nearbyScanCallback = null;
    public int nearbyScanContainerCount = 0;
    public int nearbyScanItemCount = 0;

    // 背包内非空潜影盒材料取出状态
    public final List<ExtractTarget> extractQueue = new ArrayList<>();
    public final Map<BlockPos, List<ItemStack>> placedSourceShulkers = new LinkedHashMap<>();
    public final Set<BlockPos> failedSourceShulkers = new HashSet<>();
    @Nullable public BlockPos activeExtractShulkerPos = null;
    @Nullable public BlockPos pendingExtractShulkerPos = null;
    public List<ItemStack> pendingSourceContents = List.of();
    public int extractPlaceRetries = 0;
    public int extractCooldownUntilTick = -1;
    public int extractDeadlineTick = -1;
    public int lastExtractClickTick = -100;
    public boolean extractWaitingFinalSettle = false;
    public int extractSettleUntilTick = -1;
    public int extractNoMoveRetries = 0;
    public boolean clickedInExtractShulker = false;
    public boolean pendingLaunchShopAfterExtract = false;
    public boolean pendingOpenCraftAfterExtract = false;
    public int totalExtractedCount = 0;

    // 投影自动买料合成状态
    public final List<ShopRecipePlanner.CraftPlan> craftChunks = new ArrayList<>();
    public final Set<BlockPos> failedCraftTables = new HashSet<>();
    public boolean runningDirectBeforeCraft = false;
    public int nextCraftChunkIndex = 0;
    public int activeCraftChunkIndex = -1;
    public int craftStepIndex = 0;
    public int remainingStepCrafts = -1;
    public int expectedCraftBatch = 0;
    public int craftOutputCountBeforeTake = 0;
    public int craftCooldownUntilTick = -1;
    public int craftDeadlineTick = -1;
    public int totalCraftedOutputs = 0;
    public boolean skipThreeByThreeSteps = false;
    public boolean pendingCraftChunkLoadOnResume = false;
    public boolean pendingResumeCraftFromPack = false;
    public boolean runningShulkerPrepBeforeDirect = false;
    public final List<SilentShopEngine.BuyRequest> deferredDirectBuys = new ArrayList<>();
    public final List<SilentShopEngine.ExtractRequest> deferredDirectExtracts = new ArrayList<>();
    /** 备盒采购保留量：防止把为后续现场合空盒买来的箱子/潜影壳/木料误存进前一个潜影盒里。 */
    public final Map<String, Integer> shulkerPrepReserved = new HashMap<>();
    public boolean craftingShulkerOnSpot = false;
    public boolean shulkerCraftBlockedInTask = false;
    @Nullable public ShopRecipePlanner.CraftPlan onSpotShulkerPlan = null;
    @Nullable public BlockPos pendingTablePos = null;
    @Nullable public BlockPos activeTablePos = null;
    public int craftTablePlaceRetries = 0;

    public ShopTaskContext(Minecraft mc, ShopHelperModule module, ShopServerStore store) {
        this.mc = mc;
        this.module = module;
        this.store = store;
    }

    public boolean isRunning() {
        return state != State.IDLE;
    }

    public boolean requiresOpenScreenInWait() {
        return pendingOpenTradeClick
                || state == State.EXTRACTING_TAKE
                || state == State.PACKING_DEPOSIT
                || state == State.COLLECTING_OPEN_CHEST
                || state == State.SCAN_CHEST_OPEN
                || state == State.CRAFTING_OPEN_TABLE;
    }

    public boolean isNonShopContainerState() {
        return state == State.EXTRACTING_PLACE
                || state == State.EXTRACTING_PLACE_WAIT
                || state == State.EXTRACTING_TAKE
                || state == State.PACKING_PLACE
                || state == State.PACKING_PLACE_WAIT
                || state == State.PACKING_DEPOSIT
                || state == State.PACKING_RESUME_SHOP
                || state == State.CRAFTING_PREPARE
                || state == State.CRAFTING_TABLE_PLACE_WAIT
                || state == State.CRAFTING_OPEN_TABLE
                || state == State.CRAFTING_FILL
                || state == State.CRAFTING_TAKE
                || isTempDropState()
                || isCollectingState()
                || isNearbyScanState();
    }

    public boolean isTempDropState() {
        return state == State.PACKING_WAIT_DROP_FREE || state == State.PACKING_WAIT_DROPPED_PICKUP;
    }

    public boolean isNearbyScanState() {
        return state == State.SCAN_CHEST_NEXT
                || state == State.SCAN_CHEST_MOVE
                || state == State.SCAN_CHEST_OPEN
                || state == State.SCAN_CHEST_READ
                || state == State.SCAN_CHEST_RETURN;
    }

    public boolean isCollectingState() {
        return state == State.COLLECTING_BREAK
                || state == State.COLLECTING_FIND_DROP
                || state == State.COLLECTING_FIND_CHEST
                || state == State.COLLECTING_MOVE_TO_CHEST
                || state == State.COLLECTING_OPEN_CHEST
                || state == State.COLLECTING_STORE_CHEST
                || state == State.COLLECTING_RETURN;
    }

    public boolean isCatalogScanCaptureState() {
        return isRunning() && state == State.LOCATING_ITEM && taskMode == TaskMode.SCAN_CATALOG;
    }

    public boolean isTradePriceCaptureState() {
        return isRunning()
                && ((state == State.LOCATING_ITEM && taskMode == TaskMode.PROBE_PRICE)
                        || ((state == State.LOCATING_ITEM || state == State.TRADING)
                                && (taskMode == TaskMode.BUY || taskMode == TaskMode.SELL)));
    }

    public boolean isBaritoneShulkerCollectEnabled() {
        return module.autoPackShulker.get()
                && module.autoCollectFullShulker.get()
                && BaritoneContainerHelper.isBaritoneAvailable();
    }

    @Nullable
    public TradeTarget currentTarget() {
        return currentTargetIndex >= 0 && currentTargetIndex < tradeQueue.size()
                ? tradeQueue.get(currentTargetIndex)
                : null;
    }

    @Nullable
    public ShopRecipePlanner.CraftPlan currentCraftPlan() {
        if (craftingShulkerOnSpot) {
            return onSpotShulkerPlan;
        }
        if (activeCraftChunkIndex < 0 || activeCraftChunkIndex >= craftChunks.size()) {
            return null;
        }
        return craftChunks.get(activeCraftChunkIndex);
    }

    @Nullable
    public CraftStep currentCraftStep() {
        ShopRecipePlanner.CraftPlan plan = currentCraftPlan();
        if (plan == null) {
            return null;
        }
        if (craftStepIndex < 0 || craftStepIndex >= plan.steps().size()) {
            return null;
        }
        return plan.steps().get(craftStepIndex);
    }

    public void closeSilentContainerIfOpen() {
        SilentContainerUtils.closeSilentContainerIfOpen(mc);
    }

    public void beginWait(WaitKind kind, int timeoutTicks) {
        this.waitKind = kind;
        this.waitStartTick = Tasks.getTick();
        this.waitTimeoutTicks = Math.max(5, timeoutTicks);
        this.sawOpenScreenInWait = false;
        this.sawAnySlotPacket = false;
    }

    public void setBaritoneGoal(IPathGoal goal, @Nullable Vec3 goalVec) {
        if (baritoneGuard.setGoal(goal)) {
            lastBaritoneGoalVec = goalVec;
        } else {
            lastBaritoneGoalVec = null;
        }
    }

    public void cancelBaritone() {
        baritoneGuard.cancel();
        lastBaritoneGoalVec = null;
    }

    public void resetItemNavigation() {
        triedStartPageSearch = false;
        triedShopPageSearch = false;
        pageFlipCount = 0;
        firstPageFingerprint = null;
        lastPageFingerprint = null;
        scanningBackward = false;
        directionInitialized = false;
        reversedFromEnd = false;
        retriedCurrentPageWall = false;
        pendingOpenTradeClick = false;
        retriedOpenTradeClick = false;
        pendingTradeCheck = false;
        retriedTradeClick = false;
        lastTradeWasBuyAll = false;
        currentKindTradedAny = false;
    }

    public void resetTaskState(ShopEngineHost host) {
        if (tempDropActive && tempDropThrown && tempDroppedSample != null && mc.player != null) {
            int curCount = countMatchingInLocalInventory(tempDroppedSample);
            if (curCount < tempDroppedCountBefore) {
                int missing = tempDroppedCountBefore - curCount;
                Debug.chat("§c[ShopHelper] 任务已中止：先前临时丢在脚下的「"
                        + ShopItemMatcher.displayLabel(tempDroppedSample)
                        + "」仍有 " + missing + " 个未捡回，请立即查看脚下拾取！");
            }
        }
        if (collectBreakStarted && mc.gameMode != null) {
            mc.gameMode.stopDestroyBlock();
        }
        state = State.IDLE;
        taskMode = TaskMode.SELL;
        waitKind = WaitKind.NONE;
        waitStartTick = 0;
        waitTimeoutTicks = 40;
        sawOpenScreenInWait = false;
        lastSyncedTick = -100;
        lastClickTick = -100;
        lastSlotPacketTick = -100;
        sawAnySlotPacket = false;
        host.clearPendingSlotSettle();
        tradeQueue.clear();
        scanVisitedPages.clear();
        scanCompleteCallback = null;
        currentTargetIndex = 0;
        entryStepIndex = 0;
        pendingTradeCheck = false;
        invCountBeforeTrade = 0;
        totalTradedCount = 0;
        tradedItemKinds = 0;
        adaptiveMinClickTicks = 0;
        skippedLabels.clear();
        fullOrFailedShulkers.clear();
        activeShulkerPos = null;
        pendingShulkerPos = null;
        packCooldownUntilTick = -1;
        packDeadlineTick = -1;
        packPlaceRetries = 0;
        lastDepositClickTick = -100;
        depositSettleUntilTick = -1;
        depositWaitingFinalSettle = false;
        depositBoxFullDetected = false;
        clickedInCurrentShulker = false;
        tempDropActive = false;
        tempDropThrown = false;
        tempDropTargetSlot = -1;
        tempDroppedSample = null;
        tempDroppedCountBefore = 0;
        tempDroppedThrowTick = -1;
        tempDropDeadlineTick = -1;
        progressBar.clear();
        extractQueue.clear();
        placedSourceShulkers.clear();
        failedSourceShulkers.clear();
        activeExtractShulkerPos = null;
        pendingExtractShulkerPos = null;
        pendingSourceContents = List.of();
        extractPlaceRetries = 0;
        extractCooldownUntilTick = -1;
        extractDeadlineTick = -1;
        lastExtractClickTick = -100;
        extractWaitingFinalSettle = false;
        extractSettleUntilTick = -1;
        extractNoMoveRetries = 0;
        clickedInExtractShulker = false;
        pendingLaunchShopAfterExtract = false;
        pendingOpenCraftAfterExtract = false;
        totalExtractedCount = 0;
        craftChunks.clear();
        failedCraftTables.clear();
        runningDirectBeforeCraft = false;
        nextCraftChunkIndex = 0;
        activeCraftChunkIndex = -1;
        craftStepIndex = 0;
        remainingStepCrafts = -1;
        expectedCraftBatch = 0;
        craftOutputCountBeforeTake = 0;
        craftCooldownUntilTick = -1;
        craftDeadlineTick = -1;
        totalCraftedOutputs = 0;
        skipThreeByThreeSteps = false;
        pendingCraftChunkLoadOnResume = false;
        pendingResumeCraftFromPack = false;
        cancelBaritone();
        fullOrFailedChests.clear();
        preBreakNonEmptyShulkers.clear();
        preBreakAllShulkers.clear();
        collectReturnPos = null;
        collectTargetShulkerPos = null;
        targetChestPos = null;
        collectedShulkerSample = null;
        lastBaritoneGoalVec = null;
        collectFinishAfter = false;
        collectFinalDone = false;
        collectBreakStarted = false;
        collectPickupDetected = false;
        collectAllowFallbackEmpty = false;
        shulkerCountBeforeBreak = 0;
        collectStartTick = 0;
        collectDeadlineTick = -1;
        collectSettleUntilTick = -1;
        collectStoreSlotIndex = -1;
        collectStoreWaitingSettle = false;
        totalShulkersCollected = 0;
        totalShulkersStoredInChest = 0;
        nearbyScanQueue.clear();
        nearbyScannedCounts.clear();
        currentNearbyScanPos = null;
        nearbyScanCallback = null;
        nearbyScanContainerCount = 0;
        nearbyScanItemCount = 0;
        runningShulkerPrepBeforeDirect = false;
        deferredDirectBuys.clear();
        deferredDirectExtracts.clear();
        shulkerPrepReserved.clear();
        craftingShulkerOnSpot = false;
        shulkerCraftBlockedInTask = false;
        onSpotShulkerPlan = null;
        pendingTablePos = null;
        activeTablePos = null;
        craftTablePlaceRetries = 0;
        resetItemNavigation();
    }

    public boolean hasUsableCraftingTableNow() {
        return AutoCrafter.hasUsableCraftingTable(mc, failedCraftTables);
    }

    public boolean canCraftShulkerBoxOnSpot() {
        if (shulkerCraftBlockedInTask || mc.player == null) {
            return false;
        }
        boolean needTable = !hasUsableCraftingTableNow();
        return ShulkerBoxUtils.canCraftShulkerWithTempDrop(mc, collectPriorityBuyKeys(), needTable);
    }

    public String diagnoseOnSpotShulkerUnavailable() {
        return ShulkerBoxUtils.diagnoseOnSpotShulkerUnavailable(
                mc, shulkerCraftBlockedInTask, !hasUsableCraftingTableNow(), "");
    }

    public void consumeShulkerPrepReservation() {
        decrementPrepReserved("minecraft:shulker_shell", 2);
        decrementPrepReserved("minecraft:chest", 1);
    }

    private void decrementPrepReserved(String key, int used) {
        Integer cur = shulkerPrepReserved.get(key);
        if (cur == null || cur <= 0) {
            return;
        }
        int next = cur - used;
        if (next <= 0) {
            shulkerPrepReserved.remove(key);
        } else {
            shulkerPrepReserved.put(key, next);
        }
    }

    public Set<String> collectPriorityBuyKeys() {
        Set<String> keys = new HashSet<>();
        for (TradeTarget t : tradeQueue) {
            if (t.buy && t.batchBoughtCount > 0) {
                String k = ShopItemMatcher.toCacheKey(t.sample);
                if (!k.isEmpty()) {
                    keys.add(k);
                }
            }
        }
        return keys;
    }

    public boolean hasAnyPackableBatchBought() {
        for (TradeTarget t : tradeQueue) {
            if (t.buy && t.batchBoughtCount > 0 && !ShulkerBoxUtils.isShulkerBox(t.sample)) {
                return true;
            }
        }
        return false;
    }

    public boolean hasPendingExtracts() {
        for (ExtractTarget t : extractQueue) {
            if (t.remainingCount > 0) {
                return true;
            }
        }
        return false;
    }

    public void enqueueExtracts(@Nullable List<SilentShopEngine.ExtractRequest> requests) {
        if (requests == null) {
            return;
        }
        for (SilentShopEngine.ExtractRequest req : requests) {
            if (req == null || req.sample() == null || req.sample().isEmpty() || req.amount() <= 0) {
                continue;
            }
            boolean merged = false;
            for (ExtractTarget existing : extractQueue) {
                if (ShopItemMatcher.sameTradeItem(existing.sample, req.sample())) {
                    existing.remainingCount += req.amount();
                    merged = true;
                    break;
                }
            }
            if (!merged) {
                extractQueue.add(new ExtractTarget(req.sample(), req.amount()));
            }
        }
    }

    public int countEmptyLocalInventorySlots() {
        if (mc.player == null) {
            return 0;
        }
        int empty = 0;
        for (int i = 0; i < 36; i++) {
            if (mc.player.getInventory().getItem(i).isEmpty()) {
                empty++;
            }
        }
        return empty;
    }

    public int countMatchingInLocalInventory(@Nullable ItemStack sample) {
        if (mc.player == null || sample == null || sample.isEmpty()) {
            return 0;
        }
        int total = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (!s.isEmpty() && ShopItemMatcher.sameTradeItem(s, sample)) {
                total += s.getCount();
            }
        }
        return total;
    }

    public int countMatchingInLocalInventory(
            ItemStack sample, @Nullable ShopServerProfile.CachedShopItem cachedHint) {
        if (mc.player == null) {
            return 0;
        }
        Inventory inv = mc.player.getInventory();
        int total = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getItem(i);
            if (ShopItemMatcher.matchesCachedTarget(stack, sample, cachedHint)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    public int countFreeBuyCapacityInLocalInventory(
            ItemStack sample, @Nullable ShopServerProfile.CachedShopItem cachedHint) {
        if (mc.player == null || sample == null || sample.isEmpty()) {
            return 0;
        }
        Inventory inv = mc.player.getInventory();
        int maxStack = Math.max(1, sample.getMaxStackSize());
        int capacity = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty()) {
                capacity += maxStack;
            } else if (ShopItemMatcher.matchesCachedTarget(stack, sample, cachedHint)) {
                capacity += Math.max(0, maxStack - stack.getCount());
            }
        }
        return capacity;
    }

    public static int countFreeBuyCapacityInMenuPlayerSlots(
            AbstractContainerMenu menu, TradeTarget target) {
        if (menu == null || target == null || target.sample.isEmpty()) {
            return 0;
        }
        int topSize = DynamicShopAdapter.getTopSize(menu);
        int maxStack = Math.max(1, target.sample.getMaxStackSize());
        int capacity = 0;
        for (int i = topSize; i < menu.slots.size(); i++) {
            Slot slot = menu.getSlot(i);
            if (!(slot.container instanceof Inventory)) {
                continue;
            }
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) {
                capacity += maxStack;
            } else if (ShopItemMatcher.matchesCachedTarget(stack, target.sample, target.cachedHint)) {
                capacity += Math.max(0, maxStack - stack.getCount());
            }
        }
        return capacity;
    }

    public static int countMatchingInMenuPlayerSlots(
            AbstractContainerMenu menu, TradeTarget target) {
        if (menu == null || target == null) {
            return 0;
        }
        int topSize = DynamicShopAdapter.getTopSize(menu);
        int total = 0;
        for (int i = topSize; i < menu.slots.size(); i++) {
            Slot slot = menu.getSlot(i);
            if (slot.container instanceof Inventory) {
                ItemStack stack = slot.getItem();
                if (ShopItemMatcher.matchesCachedTarget(stack, target.sample, target.cachedHint)) {
                    total += stack.getCount();
                }
            }
        }
        return total;
    }

    public void snapshotAllShulkersInto(List<ItemStack> out) {
        if (mc.player == null) {
            return;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (ShulkerBoxUtils.isShulkerBox(s)) {
                out.add(s.copyWithCount(1));
            }
        }
    }

    public static List<ItemStack> snapshotTopSlots(AbstractContainerMenu menu) {
        int topSize = DynamicShopAdapter.getTopSize(menu);
        List<ItemStack> list = new ArrayList<>();
        for (int i = 0; i < topSize; i++) {
            ItemStack s = menu.getSlot(i).getItem();
            if (!s.isEmpty()) {
                list.add(s.copy());
            }
        }
        return list;
    }

    public static String shopPageFingerprint(AbstractContainerMenu menu) {
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(45, menu.slots.size());
        for (int i = 0; i < limit; i++) {
            ItemStack stack = menu.getSlot(i).getItem();
            if (!stack.isEmpty()) {
                sb.append(i).append(':').append(ShopItemMatcher.toCacheKey(stack)).append(';');
            }
        }
        return sb.toString();
    }

    public static int countTopNonEmpty(AbstractContainerMenu menu) {
        int topSize = DynamicShopAdapter.getTopSize(menu);
        int limit = Math.min(topSize, menu.slots.size());
        int count = 0;
        for (int i = 0; i < limit; i++) {
            if (!menu.getSlot(i).getItem().isEmpty()) {
                count++;
            }
        }
        return count;
    }
}
