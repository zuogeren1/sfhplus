package me.zuogeren.slimefunhelperplus.module.shophelper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.impl.SlotClickAction;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.modules.inv.InventoryManager;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.hacks.utils.move.goal.GoalBlockPos;
import me.matl114.hacks.utils.move.goal.GoalNear;
import me.matl114.hacks.utils.move.goal.GoalNearBlockPos;
import me.matl114.hacks.utils.move.goal.IPathGoal;
import me.matl114.hooks.BaritoneHooks;
import me.matl114.managers.Tasks;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.PrinterRemoteRestockModule;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.DynamicShopAdapter;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.ShopAdapter;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.ShopClickStep;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.ShopScreenKind;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.ViewBuySellShopAdapter;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopAutoCrafter;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopMaterialStock;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipeIndex;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipePlanner;
import me.zuogeren.slimefunhelperplus.util.BaritonePathGuard;
import me.zuogeren.slimefunhelperplus.util.ChatProgressBar;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 全静默黑盒交易引擎与服务器菜单入口录制器。
 *
 * <p>核心原理：任务期间在 {@link Listener#getPreSetScreen()} 拦截容器 {@link AbstractContainerScreen}
 * 弹出，而放行底层网络包对 {@code player.containerMenu} 的更新与 {@code handleContainerInput} 发包；
 * 每一次点击后都严格等待服务端下发新的同步包再推进下一阶段，最后自动关闭容器。
 */
public final class SilentShopEngine {
    private static final int SEARCH_NO_RESPONSE_TICKS = 14;
    private static final int IN_PLACE_QUIET_TICKS = 2;
    private static final int COOLDOWN_BACKOFF_TICKS = 10;

    public record BuyRequest(
            ItemStack sample, int amount, @Nullable ShopServerProfile.CachedShopItem cachedHint) {}

    public record ExtractRequest(ItemStack sample, int amount) {}

    private enum State {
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

    private static final class ExtractTarget {
        final ItemStack sample;
        final String label;
        int remainingCount;

        ExtractTarget(ItemStack sample, int amount) {
            this.sample = sample.copyWithCount(1);
            this.label = ShopItemMatcher.displayLabel(sample);
            this.remainingCount = Math.max(0, amount);
        }
    }

    private enum TaskMode {
        SELL,
        BUY,
        SCAN_CATALOG,
        PROBE_PRICE,
        SCAN_NEARBY_CHESTS
    }

    private enum WaitKind {
        NONE,
        OPEN_AND_CONTENT,
        IN_PLACE_REFRESH
    }

    private static final class TradeTarget {
        final boolean buy;
        final boolean fillInventory;
        final ItemStack sample;
        @Nullable final ShopServerProfile.CachedShopItem cachedHint;
        final String label;
        final int initialTarget;
        int remainingTarget;
        int batchBoughtCount;
        boolean keepForShulkerPrep;

        TradeTarget(
                boolean buy,
                boolean fillInventory,
                ItemStack sample,
                @Nullable ShopServerProfile.CachedShopItem cachedHint,
                int targetAmount) {
            this.buy = buy;
            this.fillInventory = fillInventory;
            this.sample = sample.copyWithCount(1);
            this.cachedHint = cachedHint;
            String baseLabel = cachedHint != null && cachedHint.displayName != null && !cachedHint.displayName.isBlank()
                    ? cachedHint.displayName
                    : ShopItemMatcher.displayLabel(sample);
            this.label = baseLabel;
            this.initialTarget = targetAmount;
            this.remainingTarget = targetAmount;
        }
    }

    private final Minecraft mc = Minecraft.getInstance();
    private final ShopHelperModule module;
    private final ShopServerStore store;
    private final Map<ShopPluginType, ShopAdapter> adapters = new EnumMap<>(ShopPluginType.class);
    private final Map<String, Integer> serverCooldowns = new HashMap<>();

    // 静默任务状态
    private State state = State.IDLE;
    private TaskMode taskMode = TaskMode.SELL;
    private WaitKind waitKind = WaitKind.NONE;
    private int waitStartTick = 0;
    private int waitTimeoutTicks = 40;
    private boolean sawOpenScreenInWait = false;
    private int lastSyncedTick = -100;
    private int lastClickTick = -100;
    private int adaptiveMinClickTicks = 0;
    private int lastSlotPacketTick = -100;
    private boolean sawAnySlotPacket = false;

    private int activeContainerId = -1;
    private String activeScreenTitle = "";
    private boolean silentInterceptEnabled = true;

    private final List<TradeTarget> tradeQueue = new ArrayList<>();
    private final Set<String> scanVisitedPages = new HashSet<>();
    @Nullable private Runnable scanCompleteCallback = null;
    private int currentTargetIndex = 0;
    private int entryStepIndex = 0;
    private boolean triedStartPageSearch = false;
    private boolean triedShopPageSearch = false;
    private int pageFlipCount = 0;
    private String firstPageFingerprint = null;
    private String lastPageFingerprint = null;
    private boolean scanningBackward = false;
    private boolean directionInitialized = false;
    private boolean reversedFromEnd = false;
    private boolean retriedCurrentPageWall = false;
    private boolean pendingOpenTradeClick = false;
    private boolean retriedOpenTradeClick = false;

    // 交易点击回包校验
    private boolean pendingTradeCheck = false;
    private boolean retriedTradeClick = false;
    private boolean lastTradeWasBuyAll = false;
    private int invCountBeforeTrade = 0;
    private int totalTradedCount = 0;
    private int tradedItemKinds = 0;
    private boolean currentKindTradedAny = false;
    private final List<String> skippedLabels = new ArrayList<>();

    // 空潜影盒自动暂存状态
    private final Set<BlockPos> fullOrFailedShulkers = new HashSet<>();
    @Nullable private BlockPos activeShulkerPos = null;
    @Nullable private BlockPos pendingShulkerPos = null;
    private int packCooldownUntilTick = -1;
    private int packDeadlineTick = -1;
    private int packPlaceRetries = 0;
    private int lastDepositClickTick = -100;
    private int depositSettleUntilTick = -1;
    private boolean depositWaitingFinalSettle = false;
    private boolean depositBoxFullDetected = false;
    private boolean clickedInCurrentShulker = false;

    // 背包无空位时暂丢 1 组物品到脚下合成空潜影盒再捡回存入
    private boolean tempDropActive = false;
    private boolean tempDropThrown = false;
    private int tempDropTargetSlot = -1;
    @Nullable private ItemStack tempDroppedSample = null;
    private int tempDroppedCountBefore = 0;
    private int tempDroppedThrowTick = -1;
    private int tempDropDeadlineTick = -1;

    // Baritone 自动挖起、捡取、存箱与返回原位状态
    private final Set<BlockPos> fullOrFailedChests = new HashSet<>();
    private final List<ItemStack> preBreakNonEmptyShulkers = new ArrayList<>();
    private final List<ItemStack> preBreakAllShulkers = new ArrayList<>();
    @Nullable private BlockPos collectReturnPos = null;
    @Nullable private BlockPos collectTargetShulkerPos = null;
    @Nullable private BlockPos targetChestPos = null;
    @Nullable private ItemStack collectedShulkerSample = null;
    @Nullable private Vec3 lastBaritoneGoalVec = null;
    private boolean collectFinishAfter = false;
    private boolean collectFinalDone = false;
    private boolean collectBreakStarted = false;
    private boolean collectPickupDetected = false;
    private boolean collectAllowFallbackEmpty = false;
    private boolean baritoneCollectGoalActive = false;
    private int shulkerCountBeforeBreak = 0;
    private int collectStartTick = 0;
    private int collectDeadlineTick = -1;
    private int collectSettleUntilTick = -1;
    private int collectStoreSlotIndex = -1;
    private boolean collectStoreWaitingSettle = false;
    private int totalShulkersCollected = 0;
    private int totalShulkersStoredInChest = 0;

    // 断点续购：周围箱子/木桶/潜影盒内容物扫描状态
    private final List<BlockPos> nearbyScanQueue = new ArrayList<>();
    private final Map<String, Integer> nearbyScannedCounts = new LinkedHashMap<>();
    @Nullable private BlockPos currentNearbyScanPos = null;
    @Nullable private BiConsumer<Map<String, Integer>, Integer> nearbyScanCallback = null;
    private int nearbyScanContainerCount = 0;
    private int nearbyScanItemCount = 0;

    private final ChatProgressBar progressBar = new ChatProgressBar("slimefunhelperplus:shophelper_progress");
    private final BaritonePathGuard baritoneGuard = new BaritonePathGuard();

    // 背包内非空潜影盒材料取出状态
    private final List<ExtractTarget> extractQueue = new ArrayList<>();
    private final Map<BlockPos, List<ItemStack>> placedSourceShulkers = new LinkedHashMap<>();
    private final Set<BlockPos> failedSourceShulkers = new HashSet<>();
    @Nullable private BlockPos activeExtractShulkerPos = null;
    @Nullable private BlockPos pendingExtractShulkerPos = null;
    private List<ItemStack> pendingSourceContents = List.of();
    private int extractPlaceRetries = 0;
    private int extractCooldownUntilTick = -1;
    private int extractDeadlineTick = -1;
    private int lastExtractClickTick = -100;
    private boolean extractWaitingFinalSettle = false;
    private int extractSettleUntilTick = -1;
    private boolean clickedInExtractShulker = false;
    private boolean pendingLaunchShopAfterExtract = false;
    private boolean pendingOpenCraftAfterExtract = false;
    private int totalExtractedCount = 0;

    // 投影自动买料合成状态
    private final List<ShopRecipePlanner.CraftPlan> craftChunks = new ArrayList<>();
    private final Set<BlockPos> failedCraftTables = new HashSet<>();
    private boolean runningDirectBeforeCraft = false;
    private int nextCraftChunkIndex = 0;
    private int activeCraftChunkIndex = -1;
    private int craftStepIndex = 0;
    private int remainingStepCrafts = -1;
    private int expectedCraftBatch = 0;
    private int craftOutputCountBeforeTake = 0;
    private int craftCooldownUntilTick = -1;
    private int craftDeadlineTick = -1;
    private int totalCraftedOutputs = 0;
    private boolean skipThreeByThreeSteps = false;
    private boolean pendingCraftChunkLoadOnResume = false;
    private boolean pendingResumeCraftFromPack = false;
    private boolean runningShulkerPrepBeforeDirect = false;
    private final List<BuyRequest> deferredDirectBuys = new ArrayList<>();
    private final List<ExtractRequest> deferredDirectExtracts = new ArrayList<>();
    /** 备盒采购保留量：防止把为后续现场合空盒买来的箱子/潜影壳/木料误存进前一个潜影盒里。 */
    private final Map<String, Integer> shulkerPrepReserved = new HashMap<>();
    private boolean craftingShulkerOnSpot = false;
    private boolean shulkerCraftBlockedInTask = false;
    @Nullable private ShopRecipePlanner.CraftPlan onSpotShulkerPlan = null;
    @Nullable private BlockPos pendingTablePos = null;
    @Nullable private BlockPos activeTablePos = null;
    private int craftTablePlaceRetries = 0;

    // 入口录制状态
    private boolean recordingEntry = false;
    private String recordedEntryCommand = "";
    private final List<ShopServerProfile.RecordedClickStep> recordedSteps = new ArrayList<>();

    // 调试追踪与容器快照抓包状态
    private boolean debugTrace = false;
    private int inspectUntilTick = -1;
    private boolean pendingSlotSettleCapture = false;
    private int lastManualSlotPacketTick = -100;
    private String lastCapturedFingerprint = "";
    private boolean activeScreenIsVanillaContainer = false;

    private static final Set<String> VANILLA_CONTAINER_TRANSLATION_KEYS = Set.of(
            "container.chest",
            "container.chestDouble",
            "container.enderchest",
            "container.barrel",
            "container.shulkerBox",
            "container.hopper",
            "container.dispenser",
            "container.dropper",
            "container.furnace",
            "container.blast_furnace",
            "container.smoker",
            "container.brewing",
            "container.crafting",
            "container.repair",
            "container.crafter",
            "container.enchant",
            "container.grindstone_title",
            "container.cartography_table",
            "container.loom",
            "container.stonecutter",
            "container.upgrade",
            "container.beacon",
            "container.lectern");

    private static final Set<String> VANILLA_CONTAINER_LITERAL_NAMES = Set.of(
            "箱子",
            "大型箱子",
            "大箱子",
            "陷阱箱",
            "末影箱",
            "木桶",
            "潜影盒",
            "漏斗",
            "投掷器",
            "发射器",
            "熔炉",
            "高炉",
            "烟熏炉",
            "酿造台",
            "工作台",
            "合成",
            "铁砧",
            "附魔台",
            "砂轮",
            "制图台",
            "织布机",
            "切石机",
            "锻造台",
            "信标",
            "合成器",
            "chest",
            "large chest",
            "double chest",
            "trapped chest",
            "ender chest",
            "barrel",
            "shulker box",
            "hopper",
            "dropper",
            "dispenser",
            "furnace",
            "blast furnace",
            "smoker",
            "brewing stand",
            "crafting",
            "anvil",
            "enchant",
            "grindstone",
            "cartography table",
            "loom",
            "stonecutter",
            "smithing table",
            "beacon",
            "crafter");

    public SilentShopEngine(ShopHelperModule module, ShopServerStore store) {
        this.module = module;
        this.store = store;
        registerAdapter(new DynamicShopAdapter());
        registerAdapter(ViewBuySellShopAdapter.INSTANCE);
    }

    private void registerAdapter(ShopAdapter adapter) {
        adapters.put(adapter.pluginType(), adapter);
    }

    public ShopAdapter currentAdapter() {
        ShopPluginType type = module.shopPlugin.get();
        ShopAdapter adapter = adapters.get(type);
        return adapter != null ? adapter : adapters.get(ShopPluginType.DYNAMIC_SHOP);
    }

    public boolean isRunning() {
        return state != State.IDLE;
    }

    public boolean isRecordingEntry() {
        return recordingEntry;
    }

    public int getRecordedStepCount() {
        return recordedSteps.size();
    }

    public boolean setOrToggleDebugTrace(Boolean target) {
        debugTrace = target != null ? target : !debugTrace;
        return debugTrace;
    }

    public void armInspectWindow() {
        inspectUntilTick = Tasks.getTick() + 400;
        Debug.chat("§b[ShopHelper] 已开启 20 秒容器结构抓包：请立即执行 /shop、翻一页并点击任意商品，结果将输出到聊天栏与 latest.log。");
    }

    private boolean isInspectActive() {
        return inspectUntilTick >= 0 && Tasks.getTick() <= inspectUntilTick;
    }

    private void trace(String message) {
        if (debugTrace) {
            Debug.info("[ShopHelper][Trace] " + message);
            Debug.chat("§8[SH] §7" + message);
        }
    }

    // ---------- 入口录制 ----------

    public void toggleRecording(String optionalCommand) {
        if (recordingEntry) {
            stopAndSaveRecording();
            return;
        }
        if (isRunning()) {
            Debug.chat("§e[ShopHelper] 当前有静默任务正在运行，请先 !!shophelper cancel");
            return;
        }
        recordingEntry = true;
        recordedSteps.clear();
        if (optionalCommand != null && !optionalCommand.isBlank()) {
            recordedEntryCommand = normalizeCommand(optionalCommand);
        } else {
            ShopServerProfile profile = store.getCurrentProfile();
            recordedEntryCommand = profile.entryCommand != null && !profile.entryCommand.isBlank()
                    ? profile.entryCommand
                    : module.defaultEntryCommand.get();
        }
        Debug.chat(
                "§a[ShopHelper] 开始录制服务器入口（当前服: "
                        + store.currentServerKey()
                        + "）。请发送打开菜单命令并依次点击到商店首页，完成后再执行 §f!!shophelper record§a 保存。");
    }

    public void stopAndSaveRecording() {
        if (!recordingEntry) {
            return;
        }
        recordingEntry = false;
        ShopServerProfile profile = store.getCurrentProfile();
        profile.entryCommand = normalizeCommand(recordedEntryCommand);
        profile.entrySteps = new ArrayList<>(recordedSteps);
        profile.catalogComplete = false;
        profile.catalogEntrySignature = "";
        store.saveProfile(profile);
        Debug.chat(
                "§a[ShopHelper] 已保存服务器 §f"
                        + profile.serverKey
                        + "§a 的入口路径：命令 §e"
                        + profile.entryCommand
                        + "§a + §e"
                        + profile.entrySteps.size()
                        + "§a 步点击。");
    }

    public void clearRecordedEntry() {
        recordingEntry = false;
        recordedSteps.clear();
        ShopServerProfile profile = store.getCurrentProfile();
        profile.entrySteps.clear();
        profile.entryCommand = "";
        profile.catalogComplete = false;
        profile.catalogEntrySignature = "";
        store.saveProfile(profile);
        Debug.chat("§a[ShopHelper] 已清除服务器 §f" + profile.serverKey + "§a 的入口配置与录制步骤。");
    }

    // ---------- 启动 / 取消静默交易与全店扫描 ----------

    public boolean startQuickSell(QuickSellMode mode) {
        if (!canStartSilentTask()) {
            return false;
        }
        List<TradeTarget> targets = collectSellTargets(mode);
        if (targets.isEmpty()) {
            Debug.chat("§e[ShopHelper] 背包中没有符合条件（" + modeLabel(mode) + "）的待售物品");
            return false;
        }
        return launchTradeQueue(TaskMode.SELL, targets);
    }

    public boolean startQuickSellItem(
            ItemStack sample, int amount, @Nullable ShopServerProfile.CachedShopItem cachedHint) {
        if (!canStartSilentTask()) {
            return false;
        }
        if (sample == null || sample.isEmpty()) {
            Debug.chat("§e[ShopHelper] 无法识别要出售的物品");
            return false;
        }
        int owned = countMatchingInLocalInventory(sample, cachedHint);
        if (owned <= 0) {
            Debug.chat("§e[ShopHelper] 背包中没有「" + ShopItemMatcher.displayLabel(sample) + "」");
            return false;
        }
        int targetCount = amount <= 0 ? owned : Math.min(amount, owned);
        return launchTradeQueue(TaskMode.SELL, List.of(new TradeTarget(false, false, sample, cachedHint, targetCount)));
    }

    public boolean startQuickBuy(
            ItemStack sample, int amount, @Nullable ShopServerProfile.CachedShopItem cachedHint) {
        if (!canStartSilentTask()) {
            return false;
        }
        if (sample == null || sample.isEmpty() || amount <= 0) {
            Debug.chat("§e[ShopHelper] 请指定有效的物品与购买数量（> 0）");
            return false;
        }
        ShopServerProfile.CachedShopItem resolvedHint = cachedHint;
        if (resolvedHint == null) {
            resolvedHint = store.getCurrentProfile().catalog.get(ShopItemMatcher.toCacheKey(sample));
        }
        int freeCap = countFreeBuyCapacityInLocalInventory(sample, resolvedHint);
        if (freeCap <= 0) {
            Debug.chat("§e[ShopHelper] 背包已无空闲格位可购买「" + ShopItemMatcher.displayLabel(sample) + "」");
            return false;
        }
        return launchTradeQueue(
                TaskMode.BUY, List.of(new TradeTarget(true, false, sample, resolvedHint, amount)));
    }

    public boolean startQuickBuyFillInventory(
            ItemStack sample, @Nullable ShopServerProfile.CachedShopItem cachedHint) {
        if (!canStartSilentTask()) {
            return false;
        }
        if (sample == null || sample.isEmpty()) {
            return false;
        }
        ShopServerProfile.CachedShopItem resolvedHint = cachedHint;
        if (resolvedHint == null) {
            resolvedHint = store.getCurrentProfile().catalog.get(ShopItemMatcher.toCacheKey(sample));
        }
        int freeCap = countFreeBuyCapacityInLocalInventory(sample, resolvedHint);
        if (freeCap <= 0) {
            Debug.chat("§e[ShopHelper] 背包已无空闲格位可买满「" + ShopItemMatcher.displayLabel(sample) + "」");
            return false;
        }
        return launchTradeQueue(
                TaskMode.BUY, List.of(new TradeTarget(true, true, sample, resolvedHint, freeCap)));
    }

    public boolean startBatchBuy(List<BuyRequest> requests) {
        if (!canStartSilentTask()) {
            return false;
        }
        if (requests == null || requests.isEmpty()) {
            Debug.chat("§e[ShopHelper] 请先选择要购买的物品");
            return false;
        }
        ShopServerProfile profile = store.getCurrentProfile();
        List<TradeTarget> targets = new ArrayList<>();
        boolean anyHasInitialSpace = false;
        for (BuyRequest req : requests) {
            if (req == null || req.sample() == null || req.sample().isEmpty() || req.amount() <= 0) {
                continue;
            }
            ShopServerProfile.CachedShopItem resolvedHint = req.cachedHint();
            if (resolvedHint == null) {
                resolvedHint = profile.catalog.get(ShopItemMatcher.toCacheKey(req.sample()));
            }
            if (countFreeBuyCapacityInLocalInventory(req.sample(), resolvedHint) > 0) {
                anyHasInitialSpace = true;
            }
            targets.add(new TradeTarget(true, false, req.sample(), resolvedHint, req.amount()));
        }
        if (targets.isEmpty()) {
            Debug.chat("§e[ShopHelper] 没有有效的购买项目（数量须大于 0）");
            return false;
        }
        if (!anyHasInitialSpace) {
            Debug.chat(module.autoPackShulker.get()
                    ? "§e[ShopHelper] 背包至少需要留出 1 个空位用于接收购买的物品"
                    : "§e[ShopHelper] 背包已无空闲格位接收购买的物品，请清理背包或开启「空潜影盒暂存」");
            return false;
        }
        return launchTradeQueue(TaskMode.BUY, targets);
    }

    public boolean startBatchBuyAndCraft(
            List<BuyRequest> directRequests,
            List<ShopRecipePlanner.BatchCraftOrder> craftOrders) {
        return startBatchBuyAndCraft(directRequests, craftOrders, List.of(), null);
    }

    public boolean startBatchBuyAndCraft(
            List<BuyRequest> directRequests,
            List<ShopRecipePlanner.BatchCraftOrder> craftOrders,
            List<ExtractRequest> directExtracts,
            @Nullable ShopMaterialStock stockSnapshot) {
        return startBatchBuyAndCraft(directRequests, craftOrders, directExtracts, stockSnapshot, null);
    }

    public boolean startBatchBuyAndCraft(
            List<BuyRequest> directRequests,
            List<ShopRecipePlanner.BatchCraftOrder> craftOrders,
            List<ExtractRequest> directExtracts,
            @Nullable ShopMaterialStock stockSnapshot,
            @Nullable ShopRecipePlanner.CraftPlan shulkerPrepPlan) {
        if (!canStartSilentTask()) {
            return false;
        }
        ShopServerProfile profile = store.getCurrentProfile();
        List<ShopRecipePlanner.CraftPlan> blueprintChunks = List.of();
        if (craftOrders != null && !craftOrders.isEmpty()) {
            List<ShopRecipeIndex.CraftRecipeDef> recipes = ShopRecipeIndex.collectCraftingRecipes(mc);
            ShopRecipePlanner planner = new ShopRecipePlanner(profile, recipes);
            int chunkSlotLimit = module.autoPackShulker.get()
                    ? Math.max(4, countEmptyLocalInventorySlots() - 3)
                    : 0;
            blueprintChunks = planner.buildChunkedPlans(craftOrders, chunkSlotLimit, stockSnapshot, true);
        }

        List<ExtractRequest> effectiveDirectExtracts =
                directExtracts == null ? new ArrayList<>() : new ArrayList<>(directExtracts);
        List<BuyRequest> effectiveDirectBuys =
                directRequests == null ? new ArrayList<>() : new ArrayList<>(directRequests);

        List<ShopRecipePlanner.CraftPlan> allChunks = new ArrayList<>();
        Map<String, Integer> initialPrepReserved = new HashMap<>();
        boolean prepNeedsCrafting = false;
        if (shulkerPrepPlan != null) {
            int initialCraftCap = ShopShulkerPacker.countEmptyShulkerBoxes(mc) == 0 ? 1 : 0;
            ShopRecipePlanner.CraftPlan trimmedPrep =
                    ShopRecipePlanner.trimShulkerBoxFinalSteps(shulkerPrepPlan, initialCraftCap);
            List<ExtractRequest> prepExtracts = ShopRecipePlanner.toExtractRequests(trimmedPrep);
            List<BuyRequest> prepBuys = ShopRecipePlanner.toBuyRequests(trimmedPrep);
            for (BuyRequest b : prepBuys) {
                String k = ShopItemMatcher.toCacheKey(b.sample());
                if (!k.isEmpty()) {
                    initialPrepReserved.merge(k, b.amount(), Integer::sum);
                }
            }
            for (ExtractRequest e : prepExtracts) {
                String k = ShopItemMatcher.toCacheKey(e.sample());
                if (!k.isEmpty()) {
                    initialPrepReserved.merge(k, e.amount(), Integer::sum);
                }
            }
            if (!trimmedPrep.steps().isEmpty()) {
                prepNeedsCrafting = true;
                allChunks.add(trimmedPrep);
                allChunks.addAll(blueprintChunks);
            } else {
                // 若当前已有至少 1 个空盒且备盒材料无需预先合成，则先取出/买齐箱子与潜影壳即可
                List<ExtractRequest> combinedExtracts = new ArrayList<>(prepExtracts);
                combinedExtracts.addAll(effectiveDirectExtracts);
                effectiveDirectExtracts = combinedExtracts;

                List<BuyRequest> combinedBuys = new ArrayList<>(prepBuys);
                combinedBuys.addAll(effectiveDirectBuys);
                effectiveDirectBuys = combinedBuys;
                allChunks.addAll(blueprintChunks);
            }
        } else {
            allChunks.addAll(blueprintChunks);
        }

        boolean hasDirectBuy = !effectiveDirectBuys.isEmpty();
        boolean hasDirectExtract = !effectiveDirectExtracts.isEmpty();
        if (allChunks.isEmpty() && !hasDirectBuy && !hasDirectExtract) {
            Debug.chat("§c[ShopHelper] 未找到可购买或可复用的原材料方案");
            return false;
        }

        if (prepNeedsCrafting) {
            ShopRecipePlanner.CraftPlan prepChunk = allChunks.get(0);
            List<ExtractRequest> prepExtracts = ShopRecipePlanner.toExtractRequests(prepChunk);
            List<BuyRequest> prepBuys = ShopRecipePlanner.toBuyRequests(prepChunk);

            resetTaskState();
            taskMode = TaskMode.BUY;
            silentInterceptEnabled = module.silentMode.get();
            this.craftChunks.addAll(allChunks);
            this.shulkerPrepReserved.putAll(initialPrepReserved);
            this.runningShulkerPrepBeforeDirect = true;
            this.deferredDirectExtracts.addAll(effectiveDirectExtracts);
            this.deferredDirectBuys.addAll(effectiveDirectBuys);
            this.activeCraftChunkIndex = 0;
            this.nextCraftChunkIndex = 1;
            enqueueExtracts(prepExtracts);
            if (!prepBuys.isEmpty() && !populateTradeQueueForBuyRequests(prepBuys)) {
                resetTaskState();
                return false;
            }
            if (!this.extractQueue.isEmpty()) {
                this.pendingLaunchShopAfterExtract = !this.tradeQueue.isEmpty();
                this.pendingOpenCraftAfterExtract = this.tradeQueue.isEmpty();
                this.state = State.EXTRACTING_PLACE;
                this.extractCooldownUntilTick = Tasks.getTick() + 1;
                updateProgressBar(true);
                return true;
            }
            if (!this.tradeQueue.isEmpty()) {
                launchCurrentTradeQueueIntoShop();
                updateProgressBar(true);
                return true;
            }
            this.state = State.CRAFTING_PREPARE;
            this.craftCooldownUntilTick = Tasks.getTick() + 1;
            updateProgressBar(true);
            return true;
        }

        List<ExtractRequest> initialExtracts = new ArrayList<>();
        if (hasDirectExtract) {
            initialExtracts.addAll(effectiveDirectExtracts);
        }
        List<BuyRequest> initialBuys = new ArrayList<>();
        boolean directFirst = hasDirectBuy || hasDirectExtract;
        if (directFirst) {
            if (hasDirectBuy) {
                initialBuys.addAll(effectiveDirectBuys);
            }
        } else if (!allChunks.isEmpty()) {
            initialExtracts.addAll(ShopRecipePlanner.toExtractRequests(allChunks.get(0)));
            initialBuys.addAll(ShopRecipePlanner.toBuyRequests(allChunks.get(0)));
        }

        if (initialExtracts.isEmpty() && initialBuys.isEmpty()) {
            if (allChunks.isEmpty()) {
                Debug.chat("§c[ShopHelper] 没有可执行的购买或合成项目");
                return false;
            }
            resetTaskState();
            taskMode = TaskMode.BUY;
            silentInterceptEnabled = module.silentMode.get();
            this.craftChunks.addAll(allChunks);
            this.runningDirectBeforeCraft = false;
            this.activeCraftChunkIndex = 0;
            this.nextCraftChunkIndex = 1;
            this.state = State.CRAFTING_PREPARE;
            this.craftCooldownUntilTick = Tasks.getTick() + 1;
            updateProgressBar(true);
            return true;
        }

        if (!initialExtracts.isEmpty()) {
            resetTaskState();
            taskMode = TaskMode.BUY;
            silentInterceptEnabled = module.silentMode.get();
            enqueueExtracts(initialExtracts);
            if (!initialBuys.isEmpty()) {
                if (!populateTradeQueueForBuyRequests(initialBuys)) {
                    resetTaskState();
                    return false;
                }
            }
            this.craftChunks.addAll(allChunks);
            this.shulkerPrepReserved.putAll(initialPrepReserved);
            this.runningDirectBeforeCraft = directFirst && !allChunks.isEmpty();
            this.nextCraftChunkIndex = (directFirst || allChunks.isEmpty()) ? 0 : 1;
            this.activeCraftChunkIndex = (!directFirst && !allChunks.isEmpty()) ? 0 : -1;
            this.pendingLaunchShopAfterExtract = !this.tradeQueue.isEmpty();
            this.pendingOpenCraftAfterExtract = this.tradeQueue.isEmpty() && this.activeCraftChunkIndex >= 0;
            this.state = State.EXTRACTING_PLACE;
            this.extractCooldownUntilTick = Tasks.getTick() + 1;
            updateProgressBar(true);
            return true;
        }

        if (!startBatchBuy(initialBuys)) {
            return false;
        }
        this.craftChunks.addAll(allChunks);
        this.shulkerPrepReserved.putAll(initialPrepReserved);
        this.runningDirectBeforeCraft = directFirst && !allChunks.isEmpty();
        this.nextCraftChunkIndex = (directFirst || allChunks.isEmpty()) ? 0 : 1;
        this.activeCraftChunkIndex = (!directFirst && !allChunks.isEmpty()) ? 0 : -1;
        return true;
    }

    private boolean populateTradeQueueForBuyRequests(List<BuyRequest> requests) {
        ShopServerProfile profile = store.getCurrentProfile();
        String cmd = resolveEntryCommand(profile);
        if (cmd.isBlank()) {
            Debug.chat("§c[ShopHelper] 未配置商店入口命令，请设置默认入口或使用 !!shophelper entry /shop");
            return false;
        }
        for (BuyRequest req : requests) {
            if (req == null || req.sample() == null || req.sample().isEmpty() || req.amount() <= 0) {
                continue;
            }
            ShopServerProfile.CachedShopItem hint = req.cachedHint();
            if (hint == null) {
                hint = profile.catalog.get(ShopItemMatcher.toCacheKey(req.sample()));
            }
            tradeQueue.add(new TradeTarget(true, false, req.sample(), hint, req.amount()));
        }
        return !tradeQueue.isEmpty();
    }

    private void enqueueExtracts(List<ExtractRequest> requests) {
        if (requests == null) {
            return;
        }
        for (ExtractRequest req : requests) {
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

    private int countEmptyLocalInventorySlots() {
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

    public boolean startPriceProbe(
            ItemStack sample,
            @Nullable ShopServerProfile.CachedShopItem cachedHint,
            @Nullable Runnable onComplete) {
        if (!canStartSilentTask()) {
            return false;
        }
        if (sample == null || sample.isEmpty()) {
            return false;
        }
        ShopServerProfile.CachedShopItem resolvedHint = cachedHint;
        if (resolvedHint == null) {
            resolvedHint = store.getCurrentProfile().catalog.get(ShopItemMatcher.toCacheKey(sample));
        }
        if (!launchTradeQueue(TaskMode.PROBE_PRICE, List.of(new TradeTarget(true, false, sample, resolvedHint, 1)))) {
            return false;
        }
        this.scanCompleteCallback = onComplete;
        return true;
    }

    public boolean startBatchPriceProbe(
            List<BuyRequest> requests, @Nullable Runnable onComplete) {
        if (!canStartSilentTask()) {
            return false;
        }
        if (requests == null || requests.isEmpty()) {
            Debug.chat("§e[ShopHelper] 没有需要查价的物品");
            return false;
        }
        ShopServerProfile profile = store.getCurrentProfile();
        Map<String, TradeTarget> deduped = new LinkedHashMap<>();
        for (BuyRequest req : requests) {
            if (req == null || req.sample() == null || req.sample().isEmpty()) {
                continue;
            }
            ShopServerProfile.CachedShopItem resolvedHint = req.cachedHint();
            if (resolvedHint == null) {
                resolvedHint = profile.catalog.get(ShopItemMatcher.toCacheKey(req.sample()));
            }
            String key = resolvedHint != null && !resolvedHint.cacheKey.isEmpty()
                    ? resolvedHint.cacheKey
                    : ShopItemMatcher.toCacheKey(req.sample());
            if (!deduped.containsKey(key)) {
                deduped.put(key, new TradeTarget(true, false, req.sample(), resolvedHint, 1));
            }
        }
        if (deduped.isEmpty()) {
            Debug.chat("§e[ShopHelper] 没有需要查价的物品");
            return false;
        }
        List<TradeTarget> targets = new ArrayList<>(deduped.values());
        targets.sort(Comparator.comparing((TradeTarget t) -> {
                    ShopServerStore.TitlePageInfo info = t.cachedHint == null
                            ? null
                            : ShopServerStore.parseTitlePageInfo(t.cachedHint.shopTitle);
                    return info == null ? "\uffff" : info.prefix();
                })
                .thenComparingInt(t -> {
                    ShopServerStore.TitlePageInfo info = t.cachedHint == null
                            ? null
                            : ShopServerStore.parseTitlePageInfo(t.cachedHint.shopTitle);
                    return info == null ? Integer.MAX_VALUE : info.page();
                })
                .thenComparingInt(t -> t.cachedHint == null ? Integer.MAX_VALUE : t.cachedHint.slotIndex));
        if (!launchTradeQueue(TaskMode.PROBE_PRICE, targets)) {
            return false;
        }
        this.scanCompleteCallback = onComplete;
        Debug.chat("§b[ShopHelper] 开始一键静默查价（共 " + targets.size() + " 项）...");
        return true;
    }

    public boolean startFullCatalogScan(@Nullable Runnable onComplete) {
        if (!canStartSilentTask()) {
            return false;
        }
        ShopServerProfile profile = store.getCurrentProfile();
        String cmd = resolveEntryCommand(profile);
        if (cmd.isBlank()) {
            Debug.chat("§c[ShopHelper] 未配置商店入口命令，请设置默认入口或使用 !!shophelper entry /shop");
            return false;
        }
        resetTaskState();
        taskMode = TaskMode.SCAN_CATALOG;
        scanCompleteCallback = onComplete;
        adaptiveMinClickTicks = serverCooldowns.getOrDefault(store.currentServerKey(), 0);
        silentInterceptEnabled = module.silentMode.get();
        state = State.OPENING_ENTRY;
        Debug.chat("§b[ShopHelper] 开始" + (silentInterceptEnabled ? "静默" : "可视") + "扫描商店完整目录...");
        beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
        sendCommand(cmd);
        updateProgressBar(true);
        return true;
    }

    public boolean startScanNearbyContainers(
            int radius, @Nullable BiConsumer<Map<String, Integer>, Integer> onComplete) {
        if (!canStartSilentTask()) {
            return false;
        }
        BlockPos origin = mc.player.blockPosition();
        List<BlockPos> containers = ShopBaritoneCollector.findAllOpenableContainers(mc, origin, radius);
        if (containers.isEmpty()) {
            Debug.chat("§e[ShopHelper] 周围 " + radius + " 格内未找到可打开的箱子、木桶或潜影盒");
            if (onComplete != null) {
                onComplete.accept(Map.of(), 0);
            }
            return true;
        }
        resetTaskState();
        taskMode = TaskMode.SCAN_NEARBY_CHESTS;
        silentInterceptEnabled = module.silentMode.get();
        collectReturnPos = origin;
        nearbyScanQueue.addAll(containers);
        nearbyScanCallback = onComplete;
        state = State.SCAN_CHEST_NEXT;
        Debug.chat("§b[ShopHelper] 开始扫描周围 " + radius + " 格内 " + containers.size() + " 个容器...");
        updateProgressBar(true);
        return true;
    }

    private boolean canStartSilentTask() {
        if (mc.player == null || mc.gameMode == null || mc.getConnection() == null) {
            return false;
        }
        if (recordingEntry) {
            Debug.chat("§e[ShopHelper] 正在录制入口，请先完成录制（!!shophelper record）");
            return false;
        }
        if (isRunning()) {
            Debug.chat("§e[ShopHelper] 上一笔静默任务尚未完成（可用 !!shophelper cancel 中止）");
            return false;
        }
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            Debug.chat("§e[ShopHelper] 请先关闭当前打开的箱子界面后再触发静默操作");
            return false;
        }
        return true;
    }

    private boolean launchTradeQueue(TaskMode mode, List<TradeTarget> targets) {
        ShopServerProfile profile = store.getCurrentProfile();
        String cmd = resolveEntryCommand(profile);
        if (cmd.isBlank()) {
            Debug.chat("§c[ShopHelper] 未配置商店入口命令，请设置默认入口或使用 !!shophelper entry /shop");
            return false;
        }

        String entrySig = ShopServerStore.buildEntrySignature(profile, cmd);
        List<TradeTarget> queuedTargets = new ArrayList<>();
        List<String> missingFromCache = new ArrayList<>();
        if (store.hasCompleteCatalog(profile, entrySig)) {
            for (TradeTarget target : targets) {
                boolean missing = target.cachedHint != null
                        ? !profile.catalog.containsKey(target.cachedHint.cacheKey)
                        : store.isMissingFromCompleteCatalog(profile, entrySig, target.sample);
                if (missing) {
                    missingFromCache.add(target.label);
                } else {
                    queuedTargets.add(target);
                }
            }
            if (queuedTargets.isEmpty()) {
                Debug.chat(
                        "§c[ShopHelper] 当前商店没有该物品（"
                                + String.join("、", missingFromCache)
                                + "），已依据本地完整缓存（"
                                + profile.catalog.size()
                                + " 项）直接跳过翻页（若服主刚新增商品可执行 !!sh cache clear）");
                return false;
            }
        } else {
            queuedTargets.addAll(targets);
        }

        resetTaskState();
        taskMode = mode;
        adaptiveMinClickTicks = serverCooldowns.getOrDefault(store.currentServerKey(), 0);
        for (String missing : missingFromCache) {
            skippedLabels.add(missing + "（商店没有该物品，未再翻页）");
        }
        tradeQueue.addAll(queuedTargets);
        silentInterceptEnabled = module.silentMode.get();
        state = State.OPENING_ENTRY;

        beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
        sendCommand(cmd);
        updateProgressBar(true);
        return true;
    }

    public void cancelTask(String reason) {
        if (!isRunning()) {
            return;
        }
        clearProgressBar();
        closeSilentContainerIfOpen();
        String suffix = reason == null || reason.isBlank() ? "" : "（" + reason + "）";
        if (taskMode == TaskMode.PROBE_PRICE) {
            Debug.chat("§e[ShopHelper] 已中止查价" + suffix);
        } else if (taskMode == TaskMode.SCAN_CATALOG) {
            Debug.chat("§e[ShopHelper] 已中止目录扫描" + suffix + "，已扫描 " + scanVisitedPages.size() + " 页");
        } else if (taskMode == TaskMode.SCAN_NEARBY_CHESTS) {
            Debug.chat("§e[ShopHelper] 已中止周围容器扫描" + suffix);
        } else {
            String verb = taskMode == TaskMode.BUY ? "已购入 " : "已售出 ";
            Debug.chat("§e[ShopHelper] 已中止静默任务" + suffix + "，" + verb + totalTradedCount + " 个");
        }
        resetTaskState();
    }

    // ---------- 事件回调 ----------

    public void onPreSetScreen(Event<Screen> event) {
        Screen screen = event.context();
        if (screen instanceof AbstractContainerScreen<?> containerScreen) {
            activeContainerId = containerScreen.getMenu().containerId;
            Component title = containerScreen.getTitle();
            activeScreenTitle = title.getString();
            activeScreenIsVanillaContainer = isVanillaContainerTitle(title, activeScreenTitle);
            if (isRunning() && silentInterceptEnabled) {
                event.cancel();
            }
        }
    }

    public void onChatSend(Event<String> event) {
        if (!recordingEntry || mc.player == null) {
            return;
        }
        String text = event.context();
        if (text == null || !text.startsWith("/")) {
            return;
        }
        if (text.startsWith("/!!")) {
            return;
        }
        // 仅当在未打开箱子时输入服务器命令，将其视为新的菜单入口命令
        if (mc.player.containerMenu == mc.player.inventoryMenu) {
            recordedEntryCommand = normalizeCommand(text);
            recordedSteps.clear();
            Debug.chat("§7[ShopHelper] 录制入口命令: §f" + recordedEntryCommand);
        }
    }

    public void onPreClickSlot(Event<SlotClickAction> event) {
        if (mc.player == null) {
            return;
        }
        SlotClickAction action = event.context();
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu || menu.containerId != action.syncId()) {
            return;
        }
        int topSize = DynamicShopAdapter.getTopSize(menu);
        if (isInspectActive() && action.slotId() >= 0 && action.slotId() < menu.slots.size()) {
            ItemStack clicked = menu.getSlot(action.slotId()).getItem();
            String msg = "[Inspect] Click slot="
                    + action.slotId()
                    + " btn="
                    + action.button()
                    + " topSize="
                    + topSize
                    + " item="
                    + BuiltInRegistries.ITEM.getKey(clicked.getItem())
                    + " name="
                    + ShopItemMatcher.stripColor(clicked.getHoverName().getString()).trim();
            Debug.info("[ShopHelper]" + msg);
            Debug.chat("§d[ShopHelper] " + msg);
        }
        if (!recordingEntry) {
            return;
        }
        if (action.slotId() < 0 || action.slotId() >= topSize) {
            return;
        }
        ItemStack stack = menu.getSlot(action.slotId()).getItem();
        String itemId = ShopItemMatcher.getItemId(stack);
        String itemName = ShopItemMatcher.stripColor(stack.getHoverName().getString()).trim();
        recordedSteps.add(new ShopServerProfile.RecordedClickStep(
                action.slotId(), action.button(), topSize, itemId, itemName));
        Debug.chat("§7[ShopHelper] 已记录第 " + recordedSteps.size() + " 步: slot=" + action.slotId());
    }

    public void onOpenScreenPacket(Event<ClientboundOpenScreenPacket> event) {
        ClientboundOpenScreenPacket packet = event.context();
        activeContainerId = packet.getContainerId();
        Component title = packet.getTitle();
        activeScreenTitle = title.getString();
        activeScreenIsVanillaContainer = isVanillaContainerTitle(title, activeScreenTitle);
        lastCapturedFingerprint = "";
        if (isInspectActive() || debugTrace) {
            String msg = "OpenScreen id=" + activeContainerId + " title=\"" + activeScreenTitle + "\"";
            if (isInspectActive()) {
                Debug.chat("§d[ShopHelper][Inspect] " + msg);
            }
            trace(msg);
        }
        if (isRunning() && waitKind == WaitKind.OPEN_AND_CONTENT) {
            sawOpenScreenInWait = true;
        }
    }

    public void onSetContentPacket(Event<ClientboundContainerSetContentPacket> event) {
        if (mc.player == null) {
            return;
        }
        ClientboundContainerSetContentPacket packet = event.context();
        int containerId = packet.containerId();
        if (containerId == 0) {
            return;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu.containerId != containerId) {
            trace("SetContent ignored: pktId=" + containerId + " menuId=" + (menu == null ? -1 : menu.containerId));
            return;
        }
        int nonEmptyTop = countTopNonEmpty(menu);
        lastSyncedTick = Tasks.getTick();
        if (isInspectActive()) {
            dumpContainerSnapshot("SetContent", menu, activeScreenTitle);
        }
        if (isRunning()) {
            trace("SetContent id=" + containerId + " nonEmptyTop=" + nonEmptyTop + " wait=" + waitKind);
            if (waitKind == WaitKind.OPEN_AND_CONTENT
                    && !isNonShopContainerState()
                    && menu instanceof ChestMenu
                    && nonEmptyTop == 0) {
                // 部分商店插件先发空 SetContent 再逐格下发 SetSlot，转入 SetSlot 静默收敛等待
                waitKind = WaitKind.IN_PLACE_REFRESH;
                waitStartTick = lastSyncedTick;
                waitTimeoutTicks = module.responseTimeoutTicks.get();
                sawAnySlotPacket = false;
                sawOpenScreenInWait = false;
            } else {
                waitKind = WaitKind.NONE;
                sawOpenScreenInWait = false;
                pendingOpenTradeClick = false;
                retriedOpenTradeClick = false;
            }
        }
        // 目录缓存只允许在模块主动扫描时写入，避免被动监听普通箱子或其它插件菜单导致误录
        pendingSlotSettleCapture = isInspectActive() && !isNonShopContainerState() && nonEmptyTop == 0;
    }

    private boolean isNonShopContainerState() {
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

    private boolean isTempDropState() {
        return state == State.PACKING_WAIT_DROP_FREE || state == State.PACKING_WAIT_DROPPED_PICKUP;
    }

    private boolean isNearbyScanState() {
        return state == State.SCAN_CHEST_NEXT
                || state == State.SCAN_CHEST_MOVE
                || state == State.SCAN_CHEST_OPEN
                || state == State.SCAN_CHEST_READ
                || state == State.SCAN_CHEST_RETURN;
    }

    private boolean isCollectingState() {
        return state == State.COLLECTING_BREAK
                || state == State.COLLECTING_FIND_DROP
                || state == State.COLLECTING_FIND_CHEST
                || state == State.COLLECTING_MOVE_TO_CHEST
                || state == State.COLLECTING_OPEN_CHEST
                || state == State.COLLECTING_STORE_CHEST
                || state == State.COLLECTING_RETURN;
    }

    public void onSetSlotPacket(Event<ClientboundContainerSetSlotPacket> event) {
        if (mc.player == null) {
            return;
        }
        ClientboundContainerSetSlotPacket packet = event.context();
        if (mc.player.containerMenu != null && packet.getContainerId() == mc.player.containerMenu.containerId) {
            int now = Tasks.getTick();
            lastManualSlotPacketTick = now;
            pendingSlotSettleCapture = true;
            if (isRunning()) {
                sawAnySlotPacket = true;
                lastSlotPacketTick = now;
            }
        }
    }

    public void onClosePacket(Event<ClientboundContainerClosePacket> event) {
        if (!isRunning()) {
            return;
        }
        if (mc.player == null || mc.player.containerMenu == mc.player.inventoryMenu) {
            return;
        }
        if (state == State.COLLECTING_OPEN_CHEST || state == State.COLLECTING_STORE_CHEST) {
            waitKind = WaitKind.NONE;
            collectStoreWaitingSettle = false;
            if (targetChestPos != null && mc.level != null) {
                ShopBaritoneCollector.markChestAndConnectedExcluded(mc.level, targetChestPos, fullOrFailedChests);
            }
            state = State.COLLECTING_FIND_CHEST;
            return;
        }
        if (state == State.SCAN_CHEST_OPEN || state == State.SCAN_CHEST_READ) {
            waitKind = WaitKind.NONE;
            currentNearbyScanPos = null;
            state = State.SCAN_CHEST_NEXT;
            return;
        }
        if (isCollectingState() || isTempDropState() || isNearbyScanState()) {
            return;
        }
        if (state != State.CLOSING
                && state != State.EXTRACTING_PLACE
                && state != State.PACKING_PLACE
                && state != State.PACKING_RESUME_SHOP
                && state != State.CRAFTING_PREPARE) {
            clearProgressBar();
            String verb = taskMode == TaskMode.BUY ? "已购入 " : "已售出 ";
            Debug.chat(
                    "§e[ShopHelper] 服务端关闭了商店窗口，任务结束（"
                            + (taskMode == TaskMode.SCAN_CATALOG
                                    ? "已扫描 " + scanVisitedPages.size() + " 页"
                                    : verb + totalTradedCount + " 个")
                            + "）");
            resetTaskState();
        }
    }

    public void onLeaveOrWorldSwitch() {
        if (recordingEntry) {
            recordingEntry = false;
            recordedSteps.clear();
        }
        clearProgressBar();
        if (isRunning()) {
            resetTaskState();
        }
        activeContainerId = -1;
        activeScreenTitle = "";
        activeScreenIsVanillaContainer = false;
    }

    public void onTick() {
        int now = Tasks.getTick();
        if (pendingSlotSettleCapture
                && mc.player != null
                && mc.player.containerMenu instanceof ChestMenu chestMenu
                && now - lastManualSlotPacketTick >= IN_PLACE_QUIET_TICKS) {
            pendingSlotSettleCapture = false;
            if (isInspectActive()) {
                dumpContainerSnapshot("SetSlotSettle", chestMenu, activeScreenTitle);
            }
        }

        if (!isRunning()) {
            return;
        }
        if (mc.player == null || mc.gameMode == null || mc.getConnection() == null) {
            resetTaskState();
            return;
        }
        if (!module.isActive()) {
            cancelTask("模块已禁用");
            return;
        }

        if (waitKind == WaitKind.OPEN_AND_CONTENT) {
            TradeTarget activeTarget = currentTarget();
            int currentInvCount = activeTarget != null && mc.player.containerMenu != null
                    ? countMatchingInMenuPlayerSlots(mc.player.containerMenu, activeTarget)
                    : 0;
            boolean inventoryChanged = activeTarget != null
                    && (activeTarget.buy
                            ? currentInvCount > invCountBeforeTrade
                            : currentInvCount < invCountBeforeTrade);
            if (state == State.TRADING
                    && pendingTradeCheck
                    && sawAnySlotPacket
                    && now - lastSlotPacketTick >= IN_PLACE_QUIET_TICKS
                    && inventoryChanged) {
                waitKind = WaitKind.NONE;
            } else if (now - waitStartTick < waitTimeoutTicks) {
                updateProgressBar(false);
                return;
            } else {
                onWaitTimeout();
                return;
            }
        }
        if (waitKind == WaitKind.IN_PLACE_REFRESH) {
            if (sawAnySlotPacket && now - lastSlotPacketTick >= IN_PLACE_QUIET_TICKS) {
                waitKind = WaitKind.NONE;
            } else if (now - waitStartTick >= waitTimeoutTicks) {
                trace("IN_PLACE_REFRESH timed out (" + waitTimeoutTicks + "t, sawSlot=" + sawAnySlotPacket + ")");
                waitKind = WaitKind.NONE;
            } else {
                updateProgressBar(false);
                return;
            }
        }

        if (state == State.EXTRACTING_TAKE) {
            int delay = module.shulkerPackDelayTicks.get();
            if (delay > 0 && now - lastExtractClickTick < delay) {
                updateProgressBar(false);
                return;
            }
            tickExtractingTake();
            if (isRunning()) {
                updateProgressBar(false);
            }
            return;
        }

        if (state == State.PACKING_DEPOSIT) {
            int depositDelay = module.shulkerPackDelayTicks.get();
            if (depositDelay > 0 && now - lastDepositClickTick < depositDelay) {
                updateProgressBar(false);
                return;
            }
            tickPackingDeposit();
            if (isRunning()) {
                updateProgressBar(false);
            }
            return;
        }

        if (isCollectingState()) {
            tickCollectingState();
            if (isRunning()) {
                updateProgressBar(false);
            }
            return;
        }

        if (isTempDropState()) {
            tickTempDropState();
            if (isRunning()) {
                updateProgressBar(false);
            }
            return;
        }

        if (isNearbyScanState()) {
            tickNearbyScanState();
            if (isRunning()) {
                updateProgressBar(false);
            }
            return;
        }

        int minClickDelay = Math.max(module.clickDelayTicks.get(), adaptiveMinClickTicks);
        if (now - lastSyncedTick < module.clickDelayTicks.get() || now - lastClickTick < minClickDelay) {
            updateProgressBar(false);
            return;
        }

        switch (state) {
            case EXTRACTING_PLACE -> tickExtractingPlace();
            case EXTRACTING_PLACE_WAIT -> tickExtractingPlaceWait();
            case EXTRACTING_TAKE -> tickExtractingTake();
            case OPENING_ENTRY -> tickOpeningEntry();
            case LOCATING_ITEM -> tickLocatingItem();
            case TRADING -> tickTrading();
            case PACKING_PLACE -> tickPackingPlace();
            case PACKING_WAIT_DROP_FREE -> tickTempDropState();
            case PACKING_PLACE_WAIT -> tickPackingPlaceWait();
            case PACKING_WAIT_DROPPED_PICKUP -> tickTempDropState();
            case PACKING_DEPOSIT -> tickPackingDeposit();
            case PACKING_RESUME_SHOP -> tickPackingResumeShop();
            case COLLECTING_BREAK,
                    COLLECTING_FIND_DROP,
                    COLLECTING_FIND_CHEST,
                    COLLECTING_MOVE_TO_CHEST,
                    COLLECTING_OPEN_CHEST,
                    COLLECTING_STORE_CHEST,
                    COLLECTING_RETURN -> tickCollectingState();
            case SCAN_CHEST_NEXT,
                    SCAN_CHEST_MOVE,
                    SCAN_CHEST_OPEN,
                    SCAN_CHEST_READ,
                    SCAN_CHEST_RETURN -> tickNearbyScanState();
            case CRAFTING_PREPARE -> tickCraftingPrepare();
            case CRAFTING_TABLE_PLACE_WAIT -> tickCraftingTablePlaceWait();
            case CRAFTING_OPEN_TABLE -> tickCraftingOpenTable();
            case CRAFTING_FILL -> tickCraftingFill();
            case CRAFTING_TAKE -> tickCraftingTake();
            case CLOSING -> finishTask();
            case IDLE -> {}
        }
        if (isRunning()) {
            updateProgressBar(false);
        }
    }

    // ---------- 状态机分步执行 ----------

    private void tickOpeningEntry() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu) {
            abort("商店入口未打开任何箱子窗口");
            return;
        }
        ShopServerProfile profile = store.getCurrentProfile();
        if (entryStepIndex < profile.entrySteps.size()) {
            ShopServerProfile.RecordedClickStep step = profile.entrySteps.get(entryStepIndex);
            int targetSlot = resolveRecordedSlot(menu, step);
            if (targetSlot < 0) {
                abort("服务器菜单步骤 #" + (entryStepIndex + 1) + " 找不到目标槽位");
                return;
            }
            entryStepIndex++;
            beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
            sendClick(menu, targetSlot, step.button, ContainerInput.PICKUP);
            return;
        }

        state = State.LOCATING_ITEM;
        resetItemNavigation();
        tickLocatingItem();
    }

    private void tickLocatingItem() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu) {
            abort("商店容器已意外关闭");
            return;
        }

        ShopAdapter adapter = currentAdapter();
        ShopScreenKind kind = classifyForNavigation(adapter, activeScreenTitle, menu);

        if (taskMode == TaskMode.SCAN_CATALOG) {
            tickCatalogScanStep(adapter, menu, kind);
            return;
        }

        TradeTarget target = currentTarget();
        if (target == null) {
            state = State.CLOSING;
            finishTask();
            return;
        }

        int inInv = countMatchingInMenuPlayerSlots(menu, target);
        if (!target.buy) {
            target.remainingTarget = Math.min(target.remainingTarget, inInv);
            if (target.remainingTarget <= 0) {
                advanceToNextTarget();
                return;
            }
        } else if (target.remainingTarget <= 0) {
            advanceToNextTarget();
            return;
        }

        trace("locate target=" + target.label + " buy=" + target.buy + " title=\"" + activeScreenTitle + "\" kind=" + kind + " flip=" + pageFlipCount);

        if (kind == ShopScreenKind.TRADE_WINDOW) {
            if (adapter.isTradingTarget(menu, target.sample, target.cachedHint)) {
                captureTradeWindowPrice(menu, activeScreenTitle);
                if (taskMode == TaskMode.PROBE_PRICE) {
                    tradedItemKinds++;
                    advanceToNextTarget();
                    return;
                }
                pendingTradeCheck = false;
                state = State.TRADING;
                tickTrading();
                return;
            }
            Optional<ShopClickStep> back = adapter.backClick(menu, kind);
            if (back.isEmpty()) {
                skipCurrentTarget("无法退出无关交易窗");
                return;
            }
            beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
            executeClickStep(menu, back.get());
            return;
        }

        if (kind == ShopScreenKind.QUICK_SELL_WINDOW) {
            if (target.buy) {
                skipCurrentTarget("当前窗口仅支持快速出售");
                return;
            }
            Optional<ShopClickStep> click = adapter.findStartPageQuickSearchClick(menu, target.sample, true);
            if (click.isPresent()) {
                int before = countMatchingInMenuPlayerSlots(menu, target);
                beginWait(WaitKind.IN_PLACE_REFRESH, SEARCH_NO_RESPONSE_TICKS);
                executeClickStep(menu, click.get());
                int after = countMatchingInMenuPlayerSlots(menu, target);
                if (after < before) {
                    totalTradedCount += (before - after);
                }
                return;
            }
            advanceToNextTarget();
            return;
        }

        if (kind == ShopScreenKind.SHOP_PAGE) {
            Optional<ShopClickStep> direct = adapter.findOpenTradeClick(menu, target.sample, target.cachedHint);
            if (direct.isPresent()) {
                pendingOpenTradeClick = true;
                beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
                executeClickStep(menu, direct.get());
                return;
            }
            if (!triedShopPageSearch) {
                triedShopPageSearch = true;
                if (!hasCustomPageOverride()) {
                    Optional<ShopClickStep> search = adapter.findShopPageQuickSearchClick(menu, target.sample);
                    if (search.isPresent()) {
                        beginWait(WaitKind.IN_PLACE_REFRESH, SEARCH_NO_RESPONSE_TICKS);
                        executeClickStep(menu, search.get());
                        return;
                    }
                }
            }

            if (!directionInitialized) {
                directionInitialized = true;
                scanningBackward = shouldStartScanningBackward(target, activeScreenTitle);
            }

            PageStepOutcome outcome = stepShopPagePagination(adapter, menu);
            if (outcome == PageStepOutcome.EXHAUSTED_FULL) {
                onNotFoundInShopPage(adapter, menu, true);
            } else if (outcome == PageStepOutcome.EXHAUSTED_BUDGET) {
                onNotFoundInShopPage(adapter, menu, false);
            }
            return;
        }

        if (kind == ShopScreenKind.START_PAGE) {
            if (!triedStartPageSearch) {
                triedStartPageSearch = true;
                Optional<ShopClickStep> quick =
                        adapter.findStartPageQuickSearchClick(menu, target.sample, !target.buy);
                if (quick.isPresent()) {
                    beginWait(WaitKind.OPEN_AND_CONTENT, SEARCH_NO_RESPONSE_TICKS);
                    executeClickStep(menu, quick.get());
                    return;
                }
            }
            skipCurrentTarget(target.buy ? "商店未售卖或未开启首页检索" : "商店不收购或未开启首页检索");
            return;
        }

        if (debugTrace || isInspectActive()) {
            dumpContainerSnapshot("UnknownScreen", menu, activeScreenTitle, false);
        }
        skipCurrentTarget("无法识别当前商店窗口类型");
    }

    private enum PageStepOutcome {
        WAITING_NEXT,
        EXHAUSTED_FULL,
        EXHAUSTED_BUDGET
    }

    private void tickCatalogScanStep(ShopAdapter adapter, AbstractContainerMenu menu, ShopScreenKind kind) {
        if (kind == ShopScreenKind.TRADE_WINDOW) {
            Optional<ShopClickStep> back = adapter.backClick(menu, kind);
            if (back.isPresent()) {
                beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
                executeClickStep(menu, back.get());
                return;
            }
            abort("目录扫描时无法退出交易窗");
            return;
        }
        if (kind != ShopScreenKind.SHOP_PAGE) {
            if (debugTrace || isInspectActive()) {
                dumpContainerSnapshot("ScanUnexpectedScreen", menu, activeScreenTitle, false);
            }
            abort("目录扫描需要处于商品列表页，请先录制入口步骤");
            return;
        }
        captureCatalogDuringScan(menu, activeScreenTitle);
        scanVisitedPages.add(shopPageFingerprint(menu));
        if (!directionInitialized) {
            directionInitialized = true;
            scanningBackward = false;
        }
        PageStepOutcome outcome = stepShopPagePagination(adapter, menu);
        if (outcome == PageStepOutcome.EXHAUSTED_FULL || outcome == PageStepOutcome.EXHAUSTED_BUDGET) {
            if (outcome == PageStepOutcome.EXHAUSTED_FULL) {
                ShopServerProfile profile = store.getCurrentProfile();
                String entrySig = ShopServerStore.buildEntrySignature(profile, resolveEntryCommand(profile));
                store.markCatalogComplete(profile, entrySig);
            }
            state = State.CLOSING;
            finishTask();
        }
    }

    private PageStepOutcome stepShopPagePagination(ShopAdapter adapter, AbstractContainerMenu menu) {
        String fp = shopPageFingerprint(menu);
        if (firstPageFingerprint == null) {
            firstPageFingerprint = fp;
        } else if (pageFlipCount > 0 && fp.equals(lastPageFingerprint)) {
            // 若服务端存在点击冷却导致翻页包被吞，先降速并重按一次；重试后仍停在原地才确认撞墙
            if (!retriedCurrentPageWall) {
                Optional<ShopClickStep> retryStep = scanningBackward
                        ? resolvePrevPageClick(adapter, menu)
                        : resolveNextPageClick(adapter, menu);
                if (retryStep.isPresent()) {
                    bumpAdaptiveCooldown();
                    if (Tasks.getTick() - lastClickTick < adaptiveMinClickTicks) {
                        trace("page unchanged after flip, cooling down to "
                                + adaptiveMinClickTicks
                                + "t before retry");
                        return PageStepOutcome.WAITING_NEXT;
                    }
                    retriedCurrentPageWall = true;
                    trace("page unchanged after flip, retry with cooldown="
                            + adaptiveMinClickTicks
                            + "t step="
                            + retryStep.get().description());
                    beginWait(WaitKind.IN_PLACE_REFRESH, SEARCH_NO_RESPONSE_TICKS);
                    executeClickStep(menu, retryStep.get());
                    return PageStepOutcome.WAITING_NEXT;
                }
            }
            // 当前方向确实撞墙停在原地：若尚未掉头过，自动转向反方向扫描（如初始打开在末页时往回翻）
            if (!reversedFromEnd) {
                Optional<ShopClickStep> opposite = scanningBackward
                        ? resolveNextPageClick(adapter, menu)
                        : resolvePrevPageClick(adapter, menu);
                if (opposite.isPresent() && pageFlipCount < effectiveScanBudget()) {
                    reversedFromEnd = true;
                    retriedCurrentPageWall = false;
                    scanningBackward = !scanningBackward;
                    lastPageFingerprint = fp;
                    pageFlipCount++;
                    trace("hit page wall -> reverse to "
                            + (scanningBackward ? "prev" : "next")
                            + " flip="
                            + pageFlipCount);
                    beginWait(WaitKind.IN_PLACE_REFRESH, SEARCH_NO_RESPONSE_TICKS);
                    executeClickStep(menu, opposite.get());
                    return PageStepOutcome.WAITING_NEXT;
                }
            }
            trace("page wall repeated at flip=" + pageFlipCount);
            return PageStepOutcome.EXHAUSTED_FULL;
        } else {
            retriedCurrentPageWall = false;
            if (!reversedFromEnd && pageFlipCount > 1 && fp.equals(firstPageFingerprint)) {
                trace("wrapped full cycle at flip=" + pageFlipCount);
                return PageStepOutcome.EXHAUSTED_FULL;
            }
        }
        lastPageFingerprint = fp;

        if (pageFlipCount < effectiveScanBudget()) {
            Optional<ShopClickStep> step = scanningBackward
                    ? resolvePrevPageClick(adapter, menu)
                    : resolveNextPageClick(adapter, menu);
            if (step.isPresent()) {
                pageFlipCount++;
                trace("flip("
                        + (scanningBackward ? "prev" : "next")
                        + ") -> pageFlipCount="
                        + pageFlipCount
                        + " step="
                        + step.get().description());
                beginWait(WaitKind.IN_PLACE_REFRESH, SEARCH_NO_RESPONSE_TICKS);
                executeClickStep(menu, step.get());
                return PageStepOutcome.WAITING_NEXT;
            }
        }
        return PageStepOutcome.EXHAUSTED_BUDGET;
    }

    private void onNotFoundInShopPage(
            ShopAdapter adapter, AbstractContainerMenu menu, boolean exhaustedFullShop) {
        if (exhaustedFullShop) {
            ShopServerProfile profile = store.getCurrentProfile();
            String entrySig = ShopServerStore.buildEntrySignature(profile, resolveEntryCommand(profile));
            store.markCatalogComplete(profile, entrySig);
        }
        String cleanTitle = ShopItemMatcher.stripColor(activeScreenTitle).trim();
        String reason = "已扫描 "
                + (pageFlipCount + 1)
                + " 页未找到"
                + (cleanTitle.isEmpty() ? "" : "，末页: " + cleanTitle);
        if (currentTargetIndex + 1 < tradeQueue.size()) {
            Optional<ShopClickStep> back = adapter.backClick(menu, ShopScreenKind.SHOP_PAGE);
            if (back.isPresent()) {
                skipCurrentTarget(reason);
                beginWait(WaitKind.OPEN_AND_CONTENT, SEARCH_NO_RESPONSE_TICKS);
                executeClickStep(menu, back.get());
                return;
            }
        }
        skipCurrentTarget(reason);
    }

    private void tickTrading() {
        TradeTarget target = currentTarget();
        if (target == null) {
            state = State.CLOSING;
            finishTask();
            return;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu) {
            abort("交易窗口已断开");
            return;
        }

        int actualInInv = countMatchingInMenuPlayerSlots(menu, target);
        if (pendingTradeCheck) {
            pendingTradeCheck = false;
            int delta = target.buy
                    ? (actualInInv - invCountBeforeTrade)
                    : (invCountBeforeTrade - actualInInv);
            if (delta > 0) {
                retriedTradeClick = false;
                totalTradedCount += delta;
                if (target.buy) {
                    target.batchBoughtCount += delta;
                }
                target.remainingTarget = (target.fillInventory && lastTradeWasBuyAll)
                        ? 0
                        : Math.max(0, target.remainingTarget - delta);
                lastTradeWasBuyAll = false;
                if (!currentKindTradedAny) {
                    currentKindTradedAny = true;
                    tradedItemKinds++;
                }
            } else if (!retriedTradeClick) {
                retriedTradeClick = true;
                lastTradeWasBuyAll = false;
                bumpAdaptiveCooldown();
                trace("trade click delta=0, retry with cooldown=" + adaptiveMinClickTicks + "t");
                if (Tasks.getTick() - lastClickTick < adaptiveMinClickTicks) {
                    return;
                }
            } else {
                lastTradeWasBuyAll = false;
                skipCurrentTarget(currentKindTradedAny
                        ? null
                        : (target.buy
                                ? "服务端拒绝继续购买（可能余额不足、背包已满或该物品仅收购）"
                                : "服务端拒绝继续出售（可能已达限额或商店仅买）"));
                return;
            }
        }

        ShopAdapter adapter = currentAdapter();
        ShopScreenKind kind = classifyForNavigation(adapter, activeScreenTitle, menu);
        trace("trade target=" + target.label + " buy=" + target.buy + " title=\"" + activeScreenTitle + "\" kind=" + kind + " inv=" + actualInInv);
        if (kind != ShopScreenKind.TRADE_WINDOW) {
            state = State.LOCATING_ITEM;
            tickLocatingItem();
            return;
        }

        int freeBuyCap = target.buy ? countFreeBuyCapacityInMenuPlayerSlots(menu, target) : 0;
        if (target.buy && freeBuyCap <= 0) {
            if (tryBeginShulkerPacking(target)) {
                return;
            }
            advanceToNextTarget();
            return;
        }
        int stepAmount = target.buy
                ? (target.fillInventory ? freeBuyCap : target.remainingTarget)
                : Math.min(target.remainingTarget, actualInInv);
        if (stepAmount <= 0) {
            advanceToNextTarget();
            return;
        }

        boolean allowBuyAll = target.buy && (target.fillInventory || target.remainingTarget > freeBuyCap);
        Optional<ShopClickStep> step = target.buy
                ? adapter.planBuyClick(menu, stepAmount, freeBuyCap, allowBuyAll)
                : adapter.planSellClick(menu, stepAmount, actualInInv);
        if (step.isEmpty()) {
            if (debugTrace || isInspectActive()) {
                dumpContainerSnapshot("NoTradeStep", menu, activeScreenTitle, false);
            }
            skipCurrentTarget(currentKindTradedAny
                    ? null
                    : (target.buy ? "该物品禁止购买或无可匹配数量档位" : "该物品禁止出售或无可匹配数量档位"));
            return;
        }

        lastTradeWasBuyAll = target.buy && allowBuyAll && step.get().slotIndex() == 39;
        invCountBeforeTrade = actualInInv;
        pendingTradeCheck = true;
        beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
        executeClickStep(menu, step.get());
    }

    private void onWaitTimeout() {
        WaitKind expired = waitKind;
        waitKind = WaitKind.NONE;
        if (state == State.OPENING_ENTRY) {
            abort("等待商店入口打开超时，请检查入口命令或录制步骤");
            return;
        }
        if (state == State.TRADING && pendingTradeCheck) {
            pendingTradeCheck = false;
            AbstractContainerMenu menu = mc.player.containerMenu;
            TradeTarget target = currentTarget();
            int after = target != null && menu != null ? countMatchingInMenuPlayerSlots(menu, target) : 0;
            int delta = target == null ? 0 : (target.buy ? (after - invCountBeforeTrade) : (invCountBeforeTrade - after));
            if (delta > 0 && target != null) {
                retriedTradeClick = false;
                totalTradedCount += delta;
                if (target.buy) {
                    target.batchBoughtCount += delta;
                }
                target.remainingTarget = (target.fillInventory && lastTradeWasBuyAll)
                        ? 0
                        : Math.max(0, target.remainingTarget - delta);
                lastTradeWasBuyAll = false;
                if (!currentKindTradedAny) {
                    currentKindTradedAny = true;
                    tradedItemKinds++;
                }
                tickTrading();
            } else if (!retriedTradeClick) {
                retriedTradeClick = true;
                lastTradeWasBuyAll = false;
                bumpAdaptiveCooldown();
                trace("trade click timed out (delta=0), retry with cooldown=" + adaptiveMinClickTicks + "t");
            } else {
                String fallback = (target != null && target.buy) ? "购买无响应或被服务端拦截" : "出售无响应或被服务端拦截";
                skipCurrentTarget(currentKindTradedAny ? null : fallback);
            }
            return;
        }
        if (state == State.LOCATING_ITEM && expired == WaitKind.OPEN_AND_CONTENT && !sawOpenScreenInWait) {
            if (pendingOpenTradeClick) {
                pendingOpenTradeClick = false;
                if (!retriedOpenTradeClick) {
                    retriedOpenTradeClick = true;
                    bumpAdaptiveCooldown();
                    trace("open trade click timed out, retry with cooldown=" + adaptiveMinClickTicks + "t");
                    return;
                }
                skipCurrentTarget("点击商品打开交易窗无响应");
                return;
            }
            skipCurrentTarget("没有商店收购或售卖该物品，或未开启检索跳转");
            return;
        }
        if (state == State.LOCATING_ITEM && expired == WaitKind.IN_PLACE_REFRESH) {
            tickLocatingItem();
            return;
        }
        if (state == State.EXTRACTING_TAKE) {
            abort("打开材料潜影盒超时");
            return;
        }
        if (state == State.PACKING_DEPOSIT) {
            abort("打开潜影盒存入物品超时");
            return;
        }
        if (state == State.COLLECTING_OPEN_CHEST) {
            if (targetChestPos != null && mc.level != null) {
                ShopBaritoneCollector.markChestAndConnectedExcluded(mc.level, targetChestPos, fullOrFailedChests);
            }
            closeSilentContainerIfOpen();
            state = State.COLLECTING_FIND_CHEST;
            return;
        }
        if (state == State.SCAN_CHEST_OPEN) {
            closeSilentContainerIfOpen();
            currentNearbyScanPos = null;
            state = State.SCAN_CHEST_NEXT;
            return;
        }
        if (state == State.CRAFTING_OPEN_TABLE) {
            if (activeTablePos != null) {
                failedCraftTables.add(activeTablePos);
            }
            Debug.chat("§e[ShopHelper] 打开工作台超时，将跳过需要工作台的合成步骤");
            skipThreeByThreeSteps = true;
            state = State.CRAFTING_PREPARE;
            return;
        }
        abort("等待服务端响应超时");
    }

    private void advanceToNextTarget() {
        currentTargetIndex++;
        resetItemNavigation();
        if (currentTargetIndex >= tradeQueue.size()) {
            onCurrentTradeQueueCompleted();
            return;
        }
        state = State.LOCATING_ITEM;
        AbstractContainerMenu menu = mc.player.containerMenu;
        ShopAdapter adapter = currentAdapter();
        ShopScreenKind kind = adapter.classify(activeScreenTitle, menu);
        if (kind == ShopScreenKind.TRADE_WINDOW) {
            Optional<ShopClickStep> back = adapter.backClick(menu, kind);
            if (back.isPresent()) {
                beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
                executeClickStep(menu, back.get());
            }
        }
    }

    private void onCurrentTradeQueueCompleted() {
        if (runningDirectBeforeCraft && nextCraftChunkIndex < craftChunks.size()) {
            runningDirectBeforeCraft = false;
            if (module.autoPackShulker.get()
                    && hasAnyPackableBatchBought()
                    && countEmptyLocalInventorySlots() < 4) {
                pendingCraftChunkLoadOnResume = true;
                beginShulkerPackingNow();
                return;
            }
            transitionToCraftChunk(nextCraftChunkIndex);
            return;
        }
        if (activeCraftChunkIndex >= 0 && activeCraftChunkIndex < craftChunks.size()) {
            closeSilentContainerIfOpen();
            state = State.CRAFTING_PREPARE;
            craftStepIndex = 0;
            remainingStepCrafts = -1;
            craftCooldownUntilTick = Tasks.getTick() + 3;
            skipThreeByThreeSteps = false;
            return;
        }
        state = State.CLOSING;
        finishTask();
    }

    private void transitionToCraftChunk(int chunkIdx) {
        loadCraftChunkIntoQueue(chunkIdx);
        activeCraftChunkIndex = chunkIdx;
        nextCraftChunkIndex = chunkIdx + 1;
        if (!extractQueue.isEmpty()) {
            closeSilentContainerIfOpen();
            pendingLaunchShopAfterExtract = !tradeQueue.isEmpty();
            pendingOpenCraftAfterExtract = tradeQueue.isEmpty();
            state = State.EXTRACTING_PLACE;
            extractCooldownUntilTick = Tasks.getTick() + 1;
            return;
        }
        if (tradeQueue.isEmpty()) {
            closeSilentContainerIfOpen();
            state = State.CRAFTING_PREPARE;
            craftStepIndex = 0;
            remainingStepCrafts = -1;
            craftCooldownUntilTick = Tasks.getTick() + 2;
            skipThreeByThreeSteps = false;
            return;
        }
        if (mc.player.containerMenu == mc.player.inventoryMenu) {
            launchCurrentTradeQueueIntoShop();
            return;
        }
        state = State.LOCATING_ITEM;
        AbstractContainerMenu menu = mc.player.containerMenu;
        ShopAdapter adapter = currentAdapter();
        ShopScreenKind kind = adapter.classify(activeScreenTitle, menu);
        if (kind == ShopScreenKind.TRADE_WINDOW) {
            Optional<ShopClickStep> back = adapter.backClick(menu, kind);
            if (back.isPresent()) {
                beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
                executeClickStep(menu, back.get());
            }
        }
    }

    private void skipCurrentTarget(String reason) {
        TradeTarget target = currentTarget();
        if (target != null && reason != null && !reason.isBlank()) {
            skippedLabels.add(target.label + "（" + reason + "）");
        }
        advanceToNextTarget();
    }

    private void finishTask() {
        clearProgressBar();
        closeSilentContainerIfOpen();
        if (taskMode == TaskMode.BUY
                && !collectFinalDone
                && isBaritoneShulkerCollectEnabled()
                && activeShulkerPos != null
                && ShopShulkerPacker.isShulkerBlockAt(mc, activeShulkerPos)) {
            BlockPos lastBoxPos = activeShulkerPos;
            activeShulkerPos = null;
            collectFinalDone = true;
            beginBaritoneCollect(lastBoxPos, true);
            updateProgressBar(true);
            return;
        }
        if (taskMode == TaskMode.SCAN_NEARBY_CHESTS) {
            Map<String, Integer> resultCounts = new LinkedHashMap<>(nearbyScannedCounts);
            int scannedContainers = nearbyScanContainerCount;
            BiConsumer<Map<String, Integer>, Integer> doneCb = nearbyScanCallback;
            Debug.chat(
                    "§a[ShopHelper] 周围容器扫描完成：共检查 §f"
                            + scannedContainers
                            + "§a 个容器，统计到 §f"
                            + resultCounts.size()
                            + "§a 种 / §e"
                            + nearbyScanItemCount
                            + "§a 个已有物品");
            resetTaskState();
            if (doneCb != null) {
                doneCb.accept(resultCounts, scannedContainers);
            }
            return;
        }
        Runnable callback = scanCompleteCallback;
        if (taskMode == TaskMode.PROBE_PRICE) {
            if (tradeQueue.size() <= 1) {
                TradeTarget probed = tradeQueue.isEmpty() ? null : tradeQueue.get(0);
                ShopServerProfile.CachedShopItem cached = probed == null
                        ? null
                        : store.getCurrentProfile()
                                .catalog
                                .get(probed.cachedHint != null
                                        ? probed.cachedHint.cacheKey
                                        : ShopItemMatcher.toCacheKey(probed.sample));
                if (cached != null) {
                    Debug.chat(
                            "§a[ShopHelper] 已获取「"
                                    + cached.displayName
                                    + "」价格：买 §e$"
                                    + ShopItemMatcher.formatPrice(cached.buyPrice)
                                    + " §a/ 卖 §6$"
                                    + ShopItemMatcher.formatPrice(cached.sellPrice));
                }
            } else {
                StringBuilder msg = new StringBuilder("§a[ShopHelper] 一键查价完成：已获取 §f")
                        .append(tradedItemKinds)
                        .append("§a / ")
                        .append(tradeQueue.size())
                        .append(" 项价格");
                if (!skippedLabels.isEmpty()) {
                    msg.append("；跳过 ")
                            .append(skippedLabels.size())
                            .append(" 项: ")
                            .append(String.join("、", skippedLabels));
                }
                Debug.chat(msg.toString());
            }
        } else if (taskMode == TaskMode.SCAN_CATALOG) {
            ShopServerProfile profile = store.getCurrentProfile();
            Debug.chat(
                    "§a[ShopHelper] 商店目录全扫完成：共扫描 §f"
                            + scanVisitedPages.size()
                            + "§a 页，当前服务器累计缓存 §f"
                            + profile.catalog.size()
                            + "§a 项"
                            + (profile.catalogComplete ? "（已完整）" : ""));
        } else {
            String actionLabel = taskMode == TaskMode.BUY ? "快捷购买完成：共购入 " : "快捷出售完成：共售出 ";
            StringBuilder msg = new StringBuilder("§a[ShopHelper] ")
                    .append(actionLabel)
                    .append(tradedItemKinds)
                    .append(" 种 / ")
                    .append(totalTradedCount)
                    .append(" 个");
            if (totalExtractedCount > 0) {
                msg.append("，从潜影盒取出 ").append(totalExtractedCount).append(" 个");
            }
            if (totalCraftedOutputs > 0) {
                msg.append("，自动合成 ").append(totalCraftedOutputs).append(" 个");
            }
            if (totalShulkersCollected > 0) {
                msg.append("，回收 ").append(totalShulkersCollected).append(" 个潜影盒");
                if (totalShulkersStoredInChest > 0) {
                    msg.append("（").append(totalShulkersStoredInChest).append(" 个已存箱）");
                }
            }
            if (!skippedLabels.isEmpty()) {
                msg.append("；跳过 ").append(skippedLabels.size()).append(" 项: ").append(String.join("、", skippedLabels));
            }
            Debug.chat(msg.toString());
        }
        resetTaskState();
        if (callback != null) {
            callback.run();
        }
    }

    private void abort(String message) {
        clearProgressBar();
        closeSilentContainerIfOpen();
        Debug.chat("§c[ShopHelper] " + message);
        resetTaskState();
    }

    private void closeSilentContainerIfOpen() {
        if (mc.player == null || mc.getConnection() == null) {
            return;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu != null && menu != mc.player.inventoryMenu) {
            int syncId = menu.containerId;
            mc.getConnection().send(new ServerboundContainerClosePacket(syncId));
            mc.player.containerMenu = mc.player.inventoryMenu;
            if (InventoryManager.INSTANCE != null
                    && InventoryManager.INSTANCE.currentOpenScreenHandler != null
                    && InventoryManager.INSTANCE.currentOpenScreenHandler.containerId == syncId) {
                InventoryManager.INSTANCE.currentOpenScreenHandler = null;
                InventoryManager.INSTANCE.currentOpenScreen = null;
            }
            if (ClientUtils.getScreen(mc) instanceof AbstractContainerScreen<?> screen
                    && screen.getMenu().containerId == syncId) {
                ClientUtils.setScreen(mc, null);
            }
        }
    }

    private void resetTaskState() {
        state = State.IDLE;
        taskMode = TaskMode.SELL;
        waitKind = WaitKind.NONE;
        sawOpenScreenInWait = false;
        sawAnySlotPacket = false;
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
        cancelCollectBaritone();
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
        baritoneCollectGoalActive = false;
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

    private boolean hasUsableCraftingTableNow() {
        return ShopAutoCrafter.findNearbyCraftingTable(mc, failedCraftTables) != null
                || ShopAutoCrafter.findCraftingTableInInventory(mc) >= 0;
    }

    private boolean canCraftShulkerBoxOnSpot() {
        if (shulkerCraftBlockedInTask || mc.player == null) {
            return false;
        }
        boolean needTable = !hasUsableCraftingTableNow();
        return ShopShulkerPacker.canCraftShulkerWithTempDrop(mc, collectPriorityBuyKeys(), needTable);
    }

    private String diagnoseOnSpotShulkerUnavailable() {
        if (shulkerCraftBlockedInTask) {
            return "本轮现场合成已中止";
        }
        if (mc.player == null) {
            return "玩家状态无效";
        }
        int shells = ShopShulkerPacker.countShulkerShells(mc);
        int chests = ShopShulkerPacker.countChests(mc);
        int planks = ShopShulkerPacker.countPlanks(mc);
        int logs = ShopShulkerPacker.countLogs(mc);
        boolean needTable = !hasUsableCraftingTableNow();
        if (shells < 2) {
            return "潜影壳不足（当前 " + shells + " 个，需 2 个）";
        }
        int plankEquiv = planks + logs * 4;
        int planksNeed = (chests >= 1 ? 0 : 8) + (needTable ? 4 : 0);
        if (plankEquiv < planksNeed) {
            if (needTable) {
                return "无工作台且木料不足（箱子×" + chests + "，木板等效×" + plankEquiv + "，合工作台+箱子需 " + planksNeed + "）";
            }
            return "缺箱子或木料（箱子×" + chests + "，木板等效×" + plankEquiv + "，需 1 箱子或 8 木板）";
        }
        return "背包无空位且无可临时丢弃腾位的物品";
    }

    private void consumeShulkerPrepReservation() {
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

    private Set<String> collectPriorityBuyKeys() {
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

    private void startOnSpotShulkerCraft() {
        closeSilentContainerIfOpen();
        boolean needTable = !hasUsableCraftingTableNow();
        ShopRecipePlanner.CraftPlan plan = ShopRecipePlanner.buildSingleOnSpotShulkerPlan(
                mc, ShopRecipeIndex.collectCraftingRecipes(mc), needTable);
        if (plan == null) {
            shulkerCraftBlockedInTask = true;
            Debug.chat("§e[ShopHelper] 无法构建现场合成空潜影盒方案（" + diagnoseOnSpotShulkerUnavailable() + "），结束剩余购买");
            finishTask();
            return;
        }
        craftingShulkerOnSpot = true;
        onSpotShulkerPlan = plan;
        craftStepIndex = 0;
        remainingStepCrafts = -1;
        skipThreeByThreeSteps = false;
        craftTablePlaceRetries = 0;
        craftCooldownUntilTick = Tasks.getTick() + 1;
        state = State.CRAFTING_PREPARE;
    }

    private boolean hasAnyBatchBought() {
        for (TradeTarget t : tradeQueue) {
            if (t.buy && t.batchBoughtCount > 0) {
                return true;
            }
        }
        return false;
    }

    private boolean hasAnyPackableBatchBought() {
        for (TradeTarget t : tradeQueue) {
            if (t.buy && t.batchBoughtCount > 0 && !ShopShulkerPacker.isShulkerBox(t.sample)) {
                return true;
            }
        }
        return false;
    }

    private boolean tryBeginShulkerPacking(TradeTarget current) {
        if (!module.autoPackShulker.get()
                || current.fillInventory
                || current.remainingTarget <= 0
                || !hasAnyPackableBatchBought()) {
            return false;
        }
        boolean hasBox = ShopShulkerPacker.isReachableShulker(mc, activeShulkerPos)
                && !fullOrFailedShulkers.contains(activeShulkerPos);
        if (!hasBox
                && ShopShulkerPacker.findEmptyShulkerSlot(mc) < 0
                && !canCraftShulkerBoxOnSpot()) {
            skippedLabels.add(current.label + "（背包已满且无空潜影盒）");
            return false;
        }
        beginShulkerPackingNow();
        trace("begin shulker packing for " + current.label);
        return true;
    }

    private void beginShulkerPackingNow() {
        closeSilentContainerIfOpen();
        state = State.PACKING_PLACE;
        waitKind = WaitKind.NONE;
        packCooldownUntilTick = Tasks.getTick() + 1;
        packPlaceRetries = 0;
        depositWaitingFinalSettle = false;
        depositBoxFullDetected = false;
        clickedInCurrentShulker = false;
    }

    private void tickPackingPlace() {
        if (Tasks.getTick() < packCooldownUntilTick) {
            return;
        }
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            closeSilentContainerIfOpen();
            packCooldownUntilTick = Tasks.getTick() + 2;
            return;
        }
        if (ShopShulkerPacker.isReachableShulker(mc, activeShulkerPos)
                && !fullOrFailedShulkers.contains(activeShulkerPos)) {
            openPlacedShulker(activeShulkerPos);
            return;
        }
        activeShulkerPos = null;
        int shulkerSlot = ShopShulkerPacker.findEmptyShulkerSlot(mc);
        if (shulkerSlot < 0) {
            if (canCraftShulkerBoxOnSpot()) {
                boolean needTable = !hasUsableCraftingTableNow();
                if (ShopShulkerPacker.canCraftShulkerFromInventory(mc, needTable)) {
                    startOnSpotShulkerCraft();
                } else {
                    beginTempDropForShulkerCraft();
                }
                return;
            }
            Debug.chat("§e[ShopHelper] 背包已满且没有可用的空潜影盒（" + diagnoseOnSpotShulkerUnavailable() + "），结束剩余购买");
            finishTask();
            return;
        }
        BlockHitResult hit = ShopShulkerPacker.findPlacementTarget(mc, fullOrFailedShulkers);
        if (hit == null) {
            Debug.chat("§e[ShopHelper] 附近找不到可安全放置潜影盒的位置，结束剩余购买");
            finishTask();
            return;
        }
        BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
        if (!ShopShulkerPacker.placeEmptyShulker(mc, shulkerSlot, hit)) {
            fullOrFailedShulkers.add(placePos);
            packCooldownUntilTick = Tasks.getTick() + 2;
            return;
        }
        pendingShulkerPos = placePos;
        packDeadlineTick = Tasks.getTick() + 20;
        state = State.PACKING_PLACE_WAIT;
    }

    private void tickPackingPlaceWait() {
        if (mc.level != null
                && pendingShulkerPos != null
                && mc.level.getBlockState(pendingShulkerPos).getBlock() instanceof ShulkerBoxBlock) {
            activeShulkerPos = pendingShulkerPos;
            pendingShulkerPos = null;
            if (tempDropActive && tempDroppedSample != null) {
                tempDropDeadlineTick = Math.max(Tasks.getTick() + 80, tempDroppedThrowTick + 100);
                state = State.PACKING_WAIT_DROPPED_PICKUP;
                return;
            }
            openPlacedShulker(activeShulkerPos);
            return;
        }
        if (Tasks.getTick() >= packDeadlineTick) {
            if (pendingShulkerPos != null) {
                fullOrFailedShulkers.add(pendingShulkerPos);
                pendingShulkerPos = null;
            }
            packPlaceRetries++;
            if (packPlaceRetries <= 2) {
                state = State.PACKING_PLACE;
                packCooldownUntilTick = Tasks.getTick() + 2;
            } else {
                Debug.chat("§e[ShopHelper] 放置空潜影盒超时（可能当前区域禁止放置方块），结束剩余购买");
                finishTask();
            }
        }
    }

    private void openPlacedShulker(BlockPos pos) {
        if (mc.gameMode == null || mc.player == null || pos == null) {
            finishTask();
            return;
        }
        state = State.PACKING_DEPOSIT;
        depositWaitingFinalSettle = false;
        depositBoxFullDetected = false;
        clickedInCurrentShulker = false;
        beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, ShopShulkerPacker.openHitResult(pos));
    }

    private void tickPackingDeposit() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu) {
            Debug.chat("§e[ShopHelper] 潜影盒容器意外关闭，尝试继续购买");
            state = State.PACKING_RESUME_SHOP;
            packCooldownUntilTick = Tasks.getTick() + 1;
            return;
        }

        int now = Tasks.getTick();
        if (depositWaitingFinalSettle) {
            if (now < depositSettleUntilTick && !(sawAnySlotPacket && now - lastSlotPacketTick >= 1)) {
                return;
            }
            depositWaitingFinalSettle = false;
            clickedInCurrentShulker = false;
            finishPackingOrRotateBox(menu);
            return;
        }

        int delay = Math.max(0, module.shulkerPackDelayTicks.get());
        int maxMoves = delay == 0 ? 36 : 1;
        boolean sawBoxFull = false;

        for (int move = 0; move < maxMoves; move++) {
            DepositPick pick = findNextDepositSlot(menu);
            if (pick.slotIndex < 0) {
                if (pick.boxFull) {
                    sawBoxFull = true;
                }
                break;
            }
            int beforeInInv = countMatchingInMenuPlayerSlots(menu, pick.target);
            lastDepositClickTick = now;
            sendClick(menu, pick.slotIndex, 0, ContainerInput.QUICK_MOVE);
            clickedInCurrentShulker = true;
            int afterInInv = countMatchingInMenuPlayerSlots(menu, pick.target);
            int moved = Math.max(0, beforeInInv - afterInInv);
            if (moved > 0) {
                pick.target.batchBoughtCount = Math.max(0, pick.target.batchBoughtCount - moved);
            } else {
                sawBoxFull = true;
                break;
            }
        }

        if (sawBoxFull) {
            depositBoxFullDetected = true;
        }
        // 单次节流模式且仍有物品待存且盒子未满时，下一周期继续转下一组
        DepositPick remaining = depositBoxFullDetected ? null : findNextDepositSlot(menu);
        if (delay > 0 && remaining != null && remaining.slotIndex >= 0) {
            return;
        }
        if (remaining != null && remaining.boxFull) {
            depositBoxFullDetected = true;
        }
        if (clickedInCurrentShulker) {
            depositWaitingFinalSettle = true;
            sawAnySlotPacket = false;
            depositSettleUntilTick = now + 2;
            return;
        }
        finishPackingOrRotateBox(menu);
    }

    private record DepositPick(int slotIndex, @Nullable TradeTarget target, boolean boxFull) {}

    private DepositPick findNextDepositSlot(AbstractContainerMenu menu) {
        int topSize = DynamicShopAdapter.getTopSize(menu);
        int totalSlots = menu.slots.size();
        boolean foundTargetButBoxFull = false;
        for (int pass = 0; pass < 2; pass++) {
            int start = pass == 0 ? topSize : topSize + 27;
            int end = pass == 0 ? Math.min(totalSlots, topSize + 27) : totalSlots;
            for (int slotIdx = start; slotIdx < end; slotIdx++) {
                ItemStack stack = menu.getSlot(slotIdx).getItem();
                if (stack.isEmpty() || ShopShulkerPacker.isShulkerBox(stack)) {
                    continue;
                }
                for (TradeTarget t : tradeQueue) {
                    if (!t.buy || t.batchBoughtCount <= 0 || t.keepForShulkerPrep) {
                        continue;
                    }
                    if (!ShopItemMatcher.matchesCachedTarget(stack, t.sample, t.cachedHint)) {
                        continue;
                    }
                    // 保留备盒预购的箱子/潜影壳/木料在背包中，避免误存进前一个潜影盒导致后续无法现合空盒
                    String key = ShopItemMatcher.toCacheKey(stack);
                    int reserved = shulkerPrepReserved.getOrDefault(key, 0);
                    if (reserved > 0) {
                        int totalInInv = countMatchingInMenuPlayerSlots(menu, t);
                        if (totalInInv - stack.getCount() < reserved) {
                            continue;
                        }
                    }
                    if (ShopShulkerPacker.hasSpaceFor(menu, stack)) {
                        return new DepositPick(slotIdx, t, false);
                    }
                    foundTargetButBoxFull = true;
                }
            }
        }
        return new DepositPick(-1, null, foundTargetButBoxFull);
    }

    private void finishPackingOrRotateBox(AbstractContainerMenu menu) {
        if (depositBoxFullDetected) {
            BlockPos fullBoxPos = activeShulkerPos;
            if (isBaritoneShulkerCollectEnabled()
                    && fullBoxPos != null
                    && ShopShulkerPacker.isShulkerBlockAt(mc, fullBoxPos)) {
                activeShulkerPos = null;
                depositBoxFullDetected = false;
                closeSilentContainerIfOpen();
                beginBaritoneCollect(fullBoxPos, false);
                return;
            }
            if (fullBoxPos != null) {
                fullOrFailedShulkers.add(fullBoxPos);
            }
            activeShulkerPos = null;
            depositBoxFullDetected = false;
            closeSilentContainerIfOpen();
            state = State.PACKING_PLACE;
            packCooldownUntilTick = Tasks.getTick() + 1;
            return;
        }
        // 所有本轮购入物品已存入或处理完毕，关闭潜影盒并重开商店继续买
        for (TradeTarget t : tradeQueue) {
            t.batchBoughtCount = 0;
        }
        closeSilentContainerIfOpen();
        state = State.PACKING_RESUME_SHOP;
        packCooldownUntilTick = Tasks.getTick() + 1;
    }

    // ---------- Baritone 自动挖起满潜影盒、寻路捡取、存箱与返回原位 ----------

    private boolean isBaritoneShulkerCollectEnabled() {
        return module.autoPackShulker.get()
                && module.autoCollectFullShulker.get()
                && ShopBaritoneCollector.isBaritoneAvailable();
    }

    private void beginBaritoneCollect(BlockPos shulkerPos, boolean finishAfter) {
        closeSilentContainerIfOpen();
        cancelCollectBaritone();
        if (countEmptyLocalInventorySlots() <= 0) {
            if (!finishAfter) {
                Debug.chat("§e[ShopHelper] 背包已无空位，无法挖起并捡回满潜影盒，已保留在原地");
                fullOrFailedShulkers.add(shulkerPos);
                activeShulkerPos = null;
                state = State.PACKING_PLACE;
                packCooldownUntilTick = Tasks.getTick() + 1;
            } else {
                Debug.chat("§e[ShopHelper] 背包已无空位，最后使用的潜影盒已保留在原地");
                collectFinalDone = true;
                finishTask();
            }
            return;
        }
        if (collectReturnPos == null) {
            collectReturnPos = mc.player.blockPosition();
        }
        collectTargetShulkerPos = shulkerPos;
        activeShulkerPos = null;
        targetChestPos = null;
        collectedShulkerSample = null;
        collectFinishAfter = finishAfter;
        collectBreakStarted = false;
        collectStoreWaitingSettle = false;
        collectStoreSlotIndex = -1;
        shulkerCountBeforeBreak = ShopShulkerPacker.countAllShulkerBoxes(mc);
        preBreakNonEmptyShulkers.clear();
        preBreakNonEmptyShulkers.addAll(ShopShulkerPacker.snapshotNonEmptyShulkers(mc));
        preBreakAllShulkers.clear();
        snapshotAllShulkersInto(preBreakAllShulkers);
        collectPickupDetected = false;
        collectAllowFallbackEmpty = false;
        collectStartTick = Tasks.getTick();
        collectDeadlineTick = collectStartTick + 140;
        state = State.COLLECTING_BREAK;
        trace("begin baritone shulker collect at " + shulkerPos + ", finishAfter=" + finishAfter);
    }

    private void snapshotAllShulkersInto(List<ItemStack> out) {
        if (mc.player == null) {
            return;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (ShopShulkerPacker.isShulkerBox(s)) {
                out.add(s.copyWithCount(1));
            }
        }
    }

    private void beginTempDropForShulkerCraft() {
        closeSilentContainerIfOpen();
        int dropSlot = ShopShulkerPacker.findTempDropSlotForCraft(mc, collectPriorityBuyKeys());
        if (dropSlot < 0) {
            Debug.chat("§e[ShopHelper] 背包已满且没有可临时丢弃腾位的物品，结束剩余购买");
            finishTask();
            return;
        }
        ItemStack stack = mc.player.getInventory().getItem(dropSlot);
        tempDropActive = true;
        tempDropThrown = false;
        tempDropTargetSlot = dropSlot;
        tempDroppedSample = stack.copyWithCount(1);
        tempDroppedCountBefore = countMatchingInLocalInventory(tempDroppedSample);
        tempDroppedThrowTick = -1;
        tempDropDeadlineTick = Tasks.getTick() + 25;
        // 先朝脚下低头并等 1 tick，确保服务端收到朝下视角后再丢出物品使其正好落在脚底
        mc.player.setXRot(85.0F);
        state = State.PACKING_WAIT_DROP_FREE;
    }

    private void tickTempDropState() {
        if (state == State.PACKING_WAIT_DROP_FREE) {
            tickPackingWaitDropFree();
        } else if (state == State.PACKING_WAIT_DROPPED_PICKUP) {
            tickPackingWaitDroppedPickup();
        }
    }

    private void tickPackingWaitDropFree() {
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            closeSilentContainerIfOpen();
            return;
        }
        int now = Tasks.getTick();
        if (!tempDropThrown) {
            mc.player.setXRot(85.0F);
            int dropSlot = tempDropTargetSlot;
            if (dropSlot < 0 || dropSlot >= 36 || mc.player.getInventory().getItem(dropSlot).isEmpty()) {
                dropSlot = ShopShulkerPacker.findTempDropSlotForCraft(mc, collectPriorityBuyKeys());
            }
            if (dropSlot < 0) {
                tempDropActive = false;
                tempDroppedSample = null;
                Debug.chat("§e[ShopHelper] 背包已满且没有可用的空潜影盒，结束剩余购买");
                finishTask();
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
            tempDropDeadlineTick = now + 20;
            return;
        }
        if (countEmptyLocalInventorySlots() > 0) {
            startOnSpotShulkerCraft();
            return;
        }
        if (now >= tempDropDeadlineTick) {
            tempDropActive = false;
            tempDropThrown = false;
            tempDroppedSample = null;
            Debug.chat("§e[ShopHelper] 暂丢物品腾出空位超时，结束剩余购买");
            finishTask();
        }
    }

    private void tickPackingWaitDroppedPickup() {
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            closeSilentContainerIfOpen();
            return;
        }
        int now = Tasks.getTick();
        ItemEntity drop = tempDroppedSample == null
                ? null
                : ShopBaritoneCollector.findDroppedMatchingItem(
                        mc.level, mc.player.blockPosition(), 4.5D, tempDroppedSample);
        int curCount = tempDroppedSample == null ? 0 : countMatchingInLocalInventory(tempDroppedSample);
        boolean minDelayPassed = tempDroppedThrowTick < 0 || now - tempDroppedThrowTick >= 42;
        if (drop == null && (curCount >= tempDroppedCountBefore || minDelayPassed)) {
            cancelCollectBaritone();
            tempDropActive = false;
            tempDropThrown = false;
            tempDroppedSample = null;
            resumeAfterTempDropPickup();
            return;
        }
        if (now >= tempDropDeadlineTick) {
            cancelCollectBaritone();
            tempDropActive = false;
            tempDropThrown = false;
            tempDroppedSample = null;
            resumeAfterTempDropPickup();
            return;
        }
        if (drop != null && minDelayPassed && ShopBaritoneCollector.isBaritoneAvailable()) {
            Vec3 dropPos = drop.position();
            if (dropPos.distanceToSqr(mc.player.position()) > 1.21D
                    && (!baritoneCollectGoalActive
                            || lastBaritoneGoalVec == null
                            || dropPos.distanceToSqr(lastBaritoneGoalVec) > 0.36D)) {
                setCollectBaritoneGoal(new GoalNear(dropPos, 0.95D), dropPos);
            }
        }
    }

    private void resumeAfterTempDropPickup() {
        if (activeShulkerPos != null
                && ShopShulkerPacker.isReachableShulker(mc, activeShulkerPos)
                && !fullOrFailedShulkers.contains(activeShulkerPos)) {
            openPlacedShulker(activeShulkerPos);
            return;
        }
        if (shulkerCraftBlockedInTask) {
            if (pendingCraftChunkLoadOnResume && nextCraftChunkIndex < craftChunks.size()) {
                pendingCraftChunkLoadOnResume = false;
                transitionToCraftChunk(nextCraftChunkIndex);
                return;
            }
            Debug.chat("§e[ShopHelper] 现场合成空潜影盒失败，结束剩余购买");
            finishTask();
            return;
        }
        beginShulkerPackingNow();
    }

    private int countMatchingInLocalInventory(@Nullable ItemStack sample) {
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

    private void tickCollectingState() {
        switch (state) {
            case COLLECTING_BREAK -> tickCollectingBreak();
            case COLLECTING_FIND_DROP -> tickCollectingFindDrop();
            case COLLECTING_FIND_CHEST -> tickCollectingFindChest();
            case COLLECTING_MOVE_TO_CHEST -> tickCollectingMoveToChest();
            case COLLECTING_OPEN_CHEST -> tickCollectingOpenChest();
            case COLLECTING_STORE_CHEST -> tickCollectingStoreChest();
            case COLLECTING_RETURN -> tickCollectingReturn();
            default -> {}
        }
    }

    private void tickCollectingBreak() {
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            closeSilentContainerIfOpen();
            return;
        }
        if (collectTargetShulkerPos == null || !ShopShulkerPacker.isShulkerBlockAt(mc, collectTargetShulkerPos)) {
            cancelCollectBaritone();
            if (mc.gameMode != null) {
                mc.gameMode.stopDestroyBlock();
            }
            collectStartTick = Tasks.getTick();
            collectDeadlineTick = collectStartTick + 30;
            state = State.COLLECTING_FIND_DROP;
            tickCollectingFindDrop();
            return;
        }
        if (Tasks.getTick() >= collectDeadlineTick) {
            cancelCollectBaritone();
            if (mc.gameMode != null) {
                mc.gameMode.stopDestroyBlock();
            }
            Debug.chat("§e[ShopHelper] 挖起潜影盒超时，已保留在原地继续任务");
            fullOrFailedShulkers.add(collectTargetShulkerPos);
            collectTargetShulkerPos = null;
            finishCollectingCycle();
            return;
        }
        if (mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(collectTargetShulkerPos)) > 20.25D) {
            setCollectBaritoneGoal(
                    new GoalNear(Vec3.atCenterOf(collectTargetShulkerPos), 2.5D),
                    Vec3.atCenterOf(collectTargetShulkerPos));
            return;
        }
        cancelCollectBaritone();
        ShopBaritoneCollector.selectAndEquipBestTool(mc, collectTargetShulkerPos);
        Direction face = ShopBaritoneCollector.bestBreakFace(mc.player, collectTargetShulkerPos);
        if (!collectBreakStarted) {
            collectBreakStarted = mc.gameMode.startDestroyBlock(collectTargetShulkerPos, face);
        } else {
            boolean continuing = mc.gameMode.continueDestroyBlock(collectTargetShulkerPos, face);
            if (!continuing) {
                collectBreakStarted = mc.gameMode.startDestroyBlock(collectTargetShulkerPos, face);
            }
        }
        ClientUtils.swing(mc.player, InteractionHand.MAIN_HAND);
    }

    private void tickCollectingFindDrop() {
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            closeSilentContainerIfOpen();
            return;
        }
        int now = Tasks.getTick();
        if (collectPickupDetected || ShopShulkerPacker.countAllShulkerBoxes(mc) > shulkerCountBeforeBreak) {
            if (!collectPickupDetected) {
                collectPickupDetected = true;
                collectSettleUntilTick = now + 3;
                cancelCollectBaritone();
            }
            ItemStack nonEmpty = findNewlyCollectedNonEmptySample();
            if (nonEmpty != null) {
                totalShulkersCollected++;
                if (collectTargetShulkerPos != null) {
                    fullOrFailedShulkers.remove(collectTargetShulkerPos);
                }
                collectedShulkerSample = nonEmpty;
                collectAllowFallbackEmpty = false;
                state = State.COLLECTING_FIND_CHEST;
                tickCollectingFindChest();
                return;
            }
            if (now < collectSettleUntilTick) {
                return;
            }
            totalShulkersCollected++;
            if (collectTargetShulkerPos != null) {
                fullOrFailedShulkers.remove(collectTargetShulkerPos);
            }
            if (!collectFinishAfter) {
                collectedShulkerSample = findNewlyCollectedAnyShulkerSample();
                collectAllowFallbackEmpty = (collectedShulkerSample != null);
                state = State.COLLECTING_FIND_CHEST;
                tickCollectingFindChest();
            } else {
                beginCollectingReturn();
            }
            return;
        }

        BlockPos anchor = collectTargetShulkerPos != null ? collectTargetShulkerPos : mc.player.blockPosition();
        ItemEntity drop = ShopBaritoneCollector.findDroppedShulker(mc.level, anchor, 6.0D);
        if (drop == null) {
            if (now >= collectDeadlineTick) {
                cancelCollectBaritone();
                Debug.chat("§e[ShopHelper] 未检测到掉落的潜影盒，返回原位继续");
                beginCollectingReturn();
            }
            return;
        }

        if (!baritoneCollectGoalActive) {
            collectStartTick = now;
            collectDeadlineTick = now + 180;
        }
        if (now >= collectDeadlineTick) {
            cancelCollectBaritone();
            Debug.chat("§e[ShopHelper] Baritone 寻路捡取潜影盒超时，返回原位继续");
            beginCollectingReturn();
            return;
        }

        Vec3 dropPos = drop.position();
        boolean stalledNearDrop = baritoneCollectGoalActive
                && now - collectStartTick >= 6
                && !BaritoneHooks.getInstance().isBaritoneGoalPathingActive()
                && !BaritoneHooks.getInstance().isBaritoneControllingMovement();
        if (stalledNearDrop) {
            setCollectBaritoneGoal(new GoalBlockPos(drop.blockPosition()), dropPos);
        } else if (!baritoneCollectGoalActive
                || lastBaritoneGoalVec == null
                || dropPos.distanceToSqr(lastBaritoneGoalVec) > 0.36D) {
            setCollectBaritoneGoal(new GoalNear(dropPos, 1.15D), dropPos);
        }
    }

    @Nullable
    private ItemStack findNewlyCollectedAnyShulkerSample() {
        List<ItemStack> current = new ArrayList<>();
        snapshotAllShulkersInto(current);
        List<ItemStack> remainingExisting = new ArrayList<>(preBreakAllShulkers);
        for (ItemStack cur : current) {
            int matched = -1;
            for (int i = 0; i < remainingExisting.size(); i++) {
                if (ItemStack.isSameItemSameComponents(remainingExisting.get(i), cur)) {
                    matched = i;
                    break;
                }
            }
            if (matched >= 0) {
                remainingExisting.remove(matched);
            } else {
                return cur;
            }
        }
        return null;
    }

    @Nullable
    private ItemStack findNewlyCollectedNonEmptySample() {
        List<ItemStack> current = ShopShulkerPacker.snapshotNonEmptyShulkers(mc);
        List<ItemStack> remainingExisting = new ArrayList<>(preBreakNonEmptyShulkers);
        for (ItemStack cur : current) {
            int matched = -1;
            for (int i = 0; i < remainingExisting.size(); i++) {
                if (ItemStack.isSameItemSameComponents(remainingExisting.get(i), cur)) {
                    matched = i;
                    break;
                }
            }
            if (matched >= 0) {
                remainingExisting.remove(matched);
            } else {
                return cur;
            }
        }
        return null;
    }

    private void tickCollectingFindChest() {
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            closeSilentContainerIfOpen();
            return;
        }
        BlockPos origin = collectReturnPos != null ? collectReturnPos : mc.player.blockPosition();
        BlockPos chest = ShopBaritoneCollector.findNearestAvailableChest(mc, origin, 6, fullOrFailedChests);
        if (chest == null) {
            Debug.chat("§e[ShopHelper] 周围 6 格内未找到有空位的箱子/木桶，满潜影盒已保留在背包");
            beginCollectingReturn();
            return;
        }
        targetChestPos = chest;
        if (mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(chest)) > 16.0D) {
            collectStartTick = Tasks.getTick();
            collectDeadlineTick = collectStartTick + 160;
            setCollectBaritoneGoal(new GoalNearBlockPos(chest), Vec3.atCenterOf(chest));
            state = State.COLLECTING_MOVE_TO_CHEST;
            return;
        }
        cancelCollectBaritone();
        openTargetChestNow();
    }

    private void tickCollectingMoveToChest() {
        if (targetChestPos == null || !ShopBaritoneCollector.isOpenableChestOrBarrel(mc.level, targetChestPos)) {
            cancelCollectBaritone();
            if (targetChestPos != null) {
                ShopBaritoneCollector.markChestAndConnectedExcluded(mc.level, targetChestPos, fullOrFailedChests);
            }
            state = State.COLLECTING_FIND_CHEST;
            return;
        }
        double distSqr = mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(targetChestPos));
        if (distSqr <= 16.0D) {
            cancelCollectBaritone();
            openTargetChestNow();
            return;
        }
        int now = Tasks.getTick();
        boolean stalled = now - collectStartTick >= 5
                && !BaritoneHooks.getInstance().isBaritoneGoalPathingActive()
                && !BaritoneHooks.getInstance().isBaritoneControllingMovement();
        if (now >= collectDeadlineTick || stalled) {
            cancelCollectBaritone();
            if (distSqr <= 20.25D) {
                openTargetChestNow();
            } else {
                ShopBaritoneCollector.markChestAndConnectedExcluded(mc.level, targetChestPos, fullOrFailedChests);
                state = State.COLLECTING_FIND_CHEST;
            }
        }
    }

    private void openTargetChestNow() {
        if (targetChestPos == null || mc.gameMode == null || mc.player == null) {
            beginCollectingReturn();
            return;
        }
        closeSilentContainerIfOpen();
        state = State.COLLECTING_OPEN_CHEST;
        collectStoreWaitingSettle = false;
        collectStoreSlotIndex = -1;
        beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
        ShopBaritoneCollector.openContainer(mc, targetChestPos);
    }

    private void tickCollectingOpenChest() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu) {
            ShopBaritoneCollector.markChestAndConnectedExcluded(mc.level, targetChestPos, fullOrFailedChests);
            state = State.COLLECTING_FIND_CHEST;
            return;
        }
        state = State.COLLECTING_STORE_CHEST;
        tickCollectingStoreChest();
    }

    private void tickCollectingStoreChest() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu) {
            ShopBaritoneCollector.markChestAndConnectedExcluded(mc.level, targetChestPos, fullOrFailedChests);
            state = State.COLLECTING_FIND_CHEST;
            return;
        }
        int now = Tasks.getTick();
        if (collectStoreWaitingSettle) {
            boolean moved = collectStoreSlotIndex >= 0
                    && collectStoreSlotIndex < menu.slots.size()
                    && menu.getSlot(collectStoreSlotIndex).getItem().isEmpty();
            if (moved) {
                collectStoreWaitingSettle = false;
                totalShulkersStoredInChest++;
                closeSilentContainerIfOpen();
                beginCollectingReturn();
                return;
            }
            if (now < collectSettleUntilTick && !(sawAnySlotPacket && now - lastSlotPacketTick >= 1)) {
                return;
            }
            collectStoreWaitingSettle = false;
            ShopBaritoneCollector.markChestAndConnectedExcluded(mc.level, targetChestPos, fullOrFailedChests);
            closeSilentContainerIfOpen();
            state = State.COLLECTING_FIND_CHEST;
            return;
        }

        int topSize = DynamicShopAdapter.getTopSize(menu);
        int emptyTop = ShopBaritoneCollector.findEmptyTopSlot(menu, topSize);
        if (emptyTop < 0) {
            ShopBaritoneCollector.markChestAndConnectedExcluded(mc.level, targetChestPos, fullOrFailedChests);
            closeSilentContainerIfOpen();
            state = State.COLLECTING_FIND_CHEST;
            return;
        }

        int invSlot = ShopBaritoneCollector.findCollectedShulkerSlot(
                menu,
                topSize,
                preBreakNonEmptyShulkers,
                collectedShulkerSample,
                collectAllowFallbackEmpty);
        if (invSlot < 0) {
            closeSilentContainerIfOpen();
            beginCollectingReturn();
            return;
        }
        collectStoreSlotIndex = invSlot;
        collectStoreWaitingSettle = true;
        sawAnySlotPacket = false;
        collectSettleUntilTick = now + 4;
        sendClick(menu, invSlot, 0, ContainerInput.QUICK_MOVE);
    }

    private void beginCollectingReturn() {
        closeSilentContainerIfOpen();
        cancelCollectBaritone();
        if (collectReturnPos == null || ShopBaritoneCollector.isAtReturnPosition(mc.player, collectReturnPos)) {
            finishCollectingCycle();
            return;
        }
        collectStartTick = Tasks.getTick();
        collectDeadlineTick = collectStartTick + 160;
        setCollectBaritoneGoal(
                new GoalBlockPos(collectReturnPos),
                Vec3.atBottomCenterOf(collectReturnPos));
        state = State.COLLECTING_RETURN;
    }

    private void tickCollectingReturn() {
        if (ShopBaritoneCollector.isAtReturnPosition(mc.player, collectReturnPos)) {
            cancelCollectBaritone();
            finishCollectingCycle();
            return;
        }
        int now = Tasks.getTick();
        boolean stalled = now - collectStartTick >= 5
                && !BaritoneHooks.getInstance().isBaritoneGoalPathingActive()
                && !BaritoneHooks.getInstance().isBaritoneControllingMovement();
        if (now >= collectDeadlineTick || stalled) {
            cancelCollectBaritone();
            if (!ShopBaritoneCollector.isAtReturnPosition(mc.player, collectReturnPos)) {
                Debug.chat("§e[ShopHelper] Baritone 返回原位未完全到位，继续任务");
            }
            finishCollectingCycle();
        }
    }

    private void finishCollectingCycle() {
        cancelCollectBaritone();
        collectTargetShulkerPos = null;
        targetChestPos = null;
        collectedShulkerSample = null;
        if (collectFinishAfter) {
            collectFinalDone = true;
            finishTask();
            return;
        }
        if (!hasAnyPackableBatchBought()) {
            state = State.PACKING_RESUME_SHOP;
            packCooldownUntilTick = Tasks.getTick() + 1;
            return;
        }
        state = State.PACKING_PLACE;
        packCooldownUntilTick = Tasks.getTick() + 1;
    }

    private void setCollectBaritoneGoal(IPathGoal goal, @Nullable Vec3 goalVec) {
        baritoneGuard.engage();
        BaritoneHooks.getInstance().setBaritoneCurrentGoal(goal);
        baritoneCollectGoalActive = true;
        lastBaritoneGoalVec = goalVec;
    }

    private void cancelCollectBaritone() {
        if (baritoneCollectGoalActive) {
            try {
                BaritoneHooks.getInstance().cancelBaritone();
            } catch (Throwable ignored) {
            }
            baritoneCollectGoalActive = false;
        }
        baritoneGuard.release();
        lastBaritoneGoalVec = null;
    }

    // ---------- 断点续购：静默扫描周围箱子 / 木桶 / 潜影盒已有材料 ----------

    private void tickNearbyScanState() {
        switch (state) {
            case SCAN_CHEST_NEXT -> tickScanChestNext();
            case SCAN_CHEST_MOVE -> tickScanChestMove();
            case SCAN_CHEST_OPEN -> tickScanChestOpen();
            case SCAN_CHEST_READ -> tickScanChestRead();
            case SCAN_CHEST_RETURN -> tickScanChestReturn();
            default -> {}
        }
    }

    private void tickScanChestNext() {
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            closeSilentContainerIfOpen();
            return;
        }
        while (!nearbyScanQueue.isEmpty()) {
            BlockPos pos = nearbyScanQueue.remove(0);
            if (!ShopBaritoneCollector.isOpenableChestOrBarrel(mc.level, pos)
                    && !ShopShulkerPacker.isShulkerBlockAt(mc, pos)) {
                continue;
            }
            currentNearbyScanPos = pos;
            double distSqr = mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos));
            if (distSqr <= 16.0D || (distSqr <= 20.25D && !ShopBaritoneCollector.isBaritoneAvailable())) {
                cancelCollectBaritone();
                openNearbyScanContainer(pos);
                return;
            }
            if (ShopBaritoneCollector.isBaritoneAvailable()) {
                collectStartTick = Tasks.getTick();
                collectDeadlineTick = collectStartTick + 140;
                setCollectBaritoneGoal(new GoalNearBlockPos(pos), Vec3.atCenterOf(pos));
                state = State.SCAN_CHEST_MOVE;
                return;
            }
        }
        currentNearbyScanPos = null;
        beginScanChestReturn();
    }

    private void tickScanChestMove() {
        if (currentNearbyScanPos == null
                || (!ShopBaritoneCollector.isOpenableChestOrBarrel(mc.level, currentNearbyScanPos)
                        && !ShopShulkerPacker.isShulkerBlockAt(mc, currentNearbyScanPos))) {
            cancelCollectBaritone();
            currentNearbyScanPos = null;
            state = State.SCAN_CHEST_NEXT;
            return;
        }
        double distSqr = mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(currentNearbyScanPos));
        if (distSqr <= 16.0D) {
            cancelCollectBaritone();
            openNearbyScanContainer(currentNearbyScanPos);
            return;
        }
        int now = Tasks.getTick();
        boolean stalled = now - collectStartTick >= 5
                && !BaritoneHooks.getInstance().isBaritoneGoalPathingActive()
                && !BaritoneHooks.getInstance().isBaritoneControllingMovement();
        if (now >= collectDeadlineTick || stalled) {
            cancelCollectBaritone();
            if (distSqr <= 20.25D) {
                openNearbyScanContainer(currentNearbyScanPos);
            } else {
                currentNearbyScanPos = null;
                state = State.SCAN_CHEST_NEXT;
            }
        }
    }

    private void openNearbyScanContainer(BlockPos pos) {
        closeSilentContainerIfOpen();
        state = State.SCAN_CHEST_OPEN;
        beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
        ShopBaritoneCollector.openContainer(mc, pos);
    }

    private void tickScanChestOpen() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu) {
            currentNearbyScanPos = null;
            state = State.SCAN_CHEST_NEXT;
            return;
        }
        state = State.SCAN_CHEST_READ;
        tickScanChestRead();
    }

    private void tickScanChestRead() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu != null && menu != mc.player.inventoryMenu) {
            int topSize = Math.min(DynamicShopAdapter.getTopSize(menu), menu.slots.size());
            for (int i = 0; i < topSize; i++) {
                ItemStack stack = menu.getSlot(i).getItem();
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                if (ShopShulkerPacker.isShulkerBox(stack)) {
                    for (ItemStack inside : ShopShulkerPacker.readShulkerContents(stack)) {
                        recordNearbyScannedItem(inside);
                    }
                } else {
                    recordNearbyScannedItem(stack);
                }
            }
            nearbyScanContainerCount++;
        }
        closeSilentContainerIfOpen();
        currentNearbyScanPos = null;
        state = State.SCAN_CHEST_NEXT;
    }

    private void recordNearbyScannedItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        String key = ShopItemMatcher.toCacheKey(stack);
        if (key.isEmpty()) {
            return;
        }
        int cnt = Math.max(1, stack.getCount());
        nearbyScannedCounts.merge(key, cnt, Integer::sum);
        nearbyScanItemCount += cnt;
    }

    private void beginScanChestReturn() {
        closeSilentContainerIfOpen();
        cancelCollectBaritone();
        if (!ShopBaritoneCollector.isBaritoneAvailable()
                || collectReturnPos == null
                || ShopBaritoneCollector.isAtReturnPosition(mc.player, collectReturnPos)) {
            finishTask();
            return;
        }
        collectStartTick = Tasks.getTick();
        collectDeadlineTick = collectStartTick + 140;
        setCollectBaritoneGoal(
                new GoalBlockPos(collectReturnPos),
                Vec3.atBottomCenterOf(collectReturnPos));
        state = State.SCAN_CHEST_RETURN;
    }

    private void tickScanChestReturn() {
        if (ShopBaritoneCollector.isAtReturnPosition(mc.player, collectReturnPos)) {
            cancelCollectBaritone();
            finishTask();
            return;
        }
        int now = Tasks.getTick();
        boolean stalled = now - collectStartTick >= 5
                && !BaritoneHooks.getInstance().isBaritoneGoalPathingActive()
                && !BaritoneHooks.getInstance().isBaritoneControllingMovement();
        if (now >= collectDeadlineTick || stalled) {
            cancelCollectBaritone();
            finishTask();
        }
    }

    private void tickPackingResumeShop() {
        if (Tasks.getTick() < packCooldownUntilTick) {
            return;
        }
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            closeSilentContainerIfOpen();
            packCooldownUntilTick = Tasks.getTick() + 2;
            return;
        }
        if (pendingResumeCraftFromPack) {
            pendingResumeCraftFromPack = false;
            state = State.CRAFTING_PREPARE;
            craftCooldownUntilTick = Tasks.getTick() + 1;
            return;
        }
        if (pendingCraftChunkLoadOnResume) {
            pendingCraftChunkLoadOnResume = false;
            if (nextCraftChunkIndex < craftChunks.size()) {
                loadCraftChunkIntoQueue(nextCraftChunkIndex);
                activeCraftChunkIndex = nextCraftChunkIndex;
                nextCraftChunkIndex++;
                if (!extractQueue.isEmpty()) {
                    pendingLaunchShopAfterExtract = !tradeQueue.isEmpty();
                    pendingOpenCraftAfterExtract = tradeQueue.isEmpty();
                    state = State.EXTRACTING_PLACE;
                    extractCooldownUntilTick = Tasks.getTick() + 1;
                    return;
                }
                if (tradeQueue.isEmpty()) {
                    state = State.CRAFTING_PREPARE;
                    craftStepIndex = 0;
                    remainingStepCrafts = -1;
                    craftCooldownUntilTick = Tasks.getTick() + 2;
                    skipThreeByThreeSteps = false;
                    return;
                }
            } else {
                finishTask();
                return;
            }
        }
        launchCurrentTradeQueueIntoShop();
    }

    private void launchCurrentTradeQueueIntoShop() {
        String cmd = resolveEntryCommand(store.getCurrentProfile());
        if (cmd.isBlank()) {
            abort("恢复商店购买失败：未配置入口命令");
            return;
        }
        entryStepIndex = 0;
        resetItemNavigation();
        state = State.OPENING_ENTRY;
        beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
        sendCommand(cmd);
    }

    private void loadCraftChunkIntoQueue(int chunkIdx) {
        tradeQueue.clear();
        extractQueue.clear();
        currentTargetIndex = 0;
        resetItemNavigation();
        if (chunkIdx < 0 || chunkIdx >= craftChunks.size()) {
            return;
        }
        ShopRecipePlanner.CraftPlan chunk = craftChunks.get(chunkIdx);
        enqueueExtracts(ShopRecipePlanner.toExtractRequests(chunk));
        for (BuyRequest req : ShopRecipePlanner.toBuyRequests(chunk)) {
            ShopServerProfile.CachedShopItem hint = req.cachedHint();
            if (hint == null) {
                hint = store.getCurrentProfile().catalog.get(ShopItemMatcher.toCacheKey(req.sample()));
            }
            tradeQueue.add(new TradeTarget(true, false, req.sample(), hint, req.amount()));
        }
    }

    // ---------- 从背包内非空潜影盒放置并取出材料 ----------

    private boolean hasPendingExtracts() {
        for (ExtractTarget t : extractQueue) {
            if (t.remainingCount > 0) {
                return true;
            }
        }
        return false;
    }

    private void tickExtractingPlace() {
        if (Tasks.getTick() < extractCooldownUntilTick) {
            return;
        }
        if (!hasPendingExtracts()) {
            finishExtractionPhase();
            return;
        }
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            closeSilentContainerIfOpen();
            extractCooldownUntilTick = Tasks.getTick() + 1;
            return;
        }
        // 1) 优先复用本轮已放在地面且可触及的同批材料潜影盒
        for (Map.Entry<BlockPos, List<ItemStack>> entry : placedSourceShulkers.entrySet()) {
            BlockPos pos = entry.getKey();
            if (failedSourceShulkers.contains(pos) || !ShopShulkerPacker.isReachableShulker(mc, pos)) {
                continue;
            }
            if (containsAnyNeededExtract(entry.getValue())) {
                openExtractShulker(pos);
                return;
            }
        }
        // 2) 在背包内寻找装有目标材料的非空潜影盒
        int shulkerSlot = findMatchingSourceShulkerSlot();
        if (shulkerSlot < 0) {
            for (ExtractTarget t : extractQueue) {
                if (t.remainingCount > 0) {
                    skippedLabels.add(t.label + "（潜影盒中未找到足够材料 ×" + t.remainingCount + "）");
                    t.remainingCount = 0;
                }
            }
            finishExtractionPhase();
            return;
        }
        Set<BlockPos> excluded = new HashSet<>(failedSourceShulkers);
        excluded.addAll(placedSourceShulkers.keySet());
        excluded.addAll(fullOrFailedShulkers);
        if (activeShulkerPos != null) {
            excluded.add(activeShulkerPos);
        }
        BlockHitResult hit = ShopShulkerPacker.findPlacementTarget(mc, excluded, true);
        if (hit == null) {
            Debug.chat("§e[ShopHelper] 附近找不到可放置材料潜影盒的位置，跳过取盒继续购买");
            finishExtractionPhase();
            return;
        }
        BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
        List<ItemStack> snapshot = ShopShulkerPacker.readShulkerContents(
                mc.player.getInventory().getItem(shulkerSlot));
        if (!ShopShulkerPacker.placeFromSlot(
                mc, shulkerSlot, hit, ShopShulkerPacker::isNonEmptyShulkerBox)) {
            failedSourceShulkers.add(placePos);
            extractCooldownUntilTick = Tasks.getTick() + 2;
            return;
        }
        pendingExtractShulkerPos = placePos;
        pendingSourceContents = snapshot;
        extractDeadlineTick = Tasks.getTick() + 20;
        state = State.EXTRACTING_PLACE_WAIT;
    }

    private void tickExtractingPlaceWait() {
        if (mc.level != null
                && pendingExtractShulkerPos != null
                && mc.level.getBlockState(pendingExtractShulkerPos).getBlock() instanceof ShulkerBoxBlock) {
            BlockPos pos = pendingExtractShulkerPos;
            pendingExtractShulkerPos = null;
            placedSourceShulkers.put(pos, pendingSourceContents);
            pendingSourceContents = List.of();
            openExtractShulker(pos);
            return;
        }
        if (Tasks.getTick() >= extractDeadlineTick) {
            if (pendingExtractShulkerPos != null) {
                failedSourceShulkers.add(pendingExtractShulkerPos);
                pendingExtractShulkerPos = null;
            }
            pendingSourceContents = List.of();
            extractPlaceRetries++;
            if (extractPlaceRetries <= 2) {
                state = State.EXTRACTING_PLACE;
                extractCooldownUntilTick = Tasks.getTick() + 1;
            } else {
                Debug.chat("§e[ShopHelper] 放置材料潜影盒超时，跳过取盒继续后续流程");
                finishExtractionPhase();
            }
        }
    }

    private void openExtractShulker(BlockPos pos) {
        if (mc.gameMode == null || mc.player == null || pos == null) {
            finishExtractionPhase();
            return;
        }
        activeExtractShulkerPos = pos;
        extractWaitingFinalSettle = false;
        clickedInExtractShulker = false;
        state = State.EXTRACTING_TAKE;
        beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, ShopShulkerPacker.openHitResult(pos));
    }

    private void tickExtractingTake() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu) {
            state = State.EXTRACTING_PLACE;
            extractCooldownUntilTick = Tasks.getTick() + 1;
            return;
        }
        int now = Tasks.getTick();
        if (extractWaitingFinalSettle) {
            if (now < extractSettleUntilTick && !(sawAnySlotPacket && now - lastSlotPacketTick >= 1)) {
                return;
            }
            extractWaitingFinalSettle = false;
            clickedInExtractShulker = false;
            if (activeExtractShulkerPos != null) {
                placedSourceShulkers.put(activeExtractShulkerPos, snapshotTopSlots(menu));
            }
            closeSilentContainerIfOpen();
            if (hasPendingExtracts()) {
                state = State.EXTRACTING_PLACE;
                extractCooldownUntilTick = now + 1;
            } else {
                finishExtractionPhase();
            }
            return;
        }

        int topSize = DynamicShopAdapter.getTopSize(menu);
        int delay = Math.max(0, module.shulkerPackDelayTicks.get());
        int maxMoves = delay == 0 ? 27 : 1;
        boolean invFull = false;

        for (int move = 0; move < maxMoves; move++) {
            int foundSlot = -1;
            ExtractTarget foundTarget = null;
            for (int slotIdx = 0; slotIdx < topSize; slotIdx++) {
                ItemStack slotStack = menu.getSlot(slotIdx).getItem();
                if (slotStack.isEmpty()) {
                    continue;
                }
                for (ExtractTarget t : extractQueue) {
                    if (t.remainingCount > 0 && ShopItemMatcher.sameTradeItem(slotStack, t.sample)) {
                        foundSlot = slotIdx;
                        foundTarget = t;
                        break;
                    }
                }
                if (foundSlot >= 0) {
                    break;
                }
            }
            if (foundSlot < 0 || foundTarget == null) {
                break;
            }
            ItemStack slotStack = menu.getSlot(foundSlot).getItem();
            int destSlot = ShopShulkerPacker.findPlayerExtractTargetSlot(menu, topSize, slotStack);
            if (destSlot < 0) {
                invFull = true;
                break;
            }
            int takeAmount = Math.min(slotStack.getCount(), foundTarget.remainingCount);
            int beforeInInv = countMatchingInMenuPlayerSlots(menu, foundTarget.sample);
            lastExtractClickTick = now;
            if (slotStack.getCount() <= foundTarget.remainingCount) {
                sendClick(menu, foundSlot, 0, ContainerInput.QUICK_MOVE);
            } else {
                InvTasks.moveStackFromToAmount(menu, foundSlot, destSlot, takeAmount);
            }
            clickedInExtractShulker = true;
            int afterInInv = countMatchingInMenuPlayerSlots(menu, foundTarget.sample);
            int moved = Math.max(0, afterInInv - beforeInInv);
            if (moved > 0) {
                foundTarget.remainingCount = Math.max(0, foundTarget.remainingCount - moved);
                totalExtractedCount += moved;
            } else {
                break;
            }
        }

        if (activeExtractShulkerPos != null) {
            placedSourceShulkers.put(activeExtractShulkerPos, snapshotTopSlots(menu));
        }
        if (invFull) {
            Debug.chat("§e[ShopHelper] 背包空间不足，仅取出部分潜影盒材料");
            closeSilentContainerIfOpen();
            finishExtractionPhase();
            return;
        }
        boolean moreInThisBox = false;
        if (hasPendingExtracts()) {
            for (int slotIdx = 0; slotIdx < topSize; slotIdx++) {
                ItemStack s = menu.getSlot(slotIdx).getItem();
                if (!s.isEmpty() && matchesAnyPendingExtract(s)) {
                    moreInThisBox = true;
                    break;
                }
            }
        }
        if (delay > 0 && moreInThisBox) {
            return;
        }
        if (clickedInExtractShulker) {
            extractWaitingFinalSettle = true;
            sawAnySlotPacket = false;
            extractSettleUntilTick = now + 2;
            return;
        }
        closeSilentContainerIfOpen();
        if (hasPendingExtracts()) {
            state = State.EXTRACTING_PLACE;
            extractCooldownUntilTick = now + 1;
        } else {
            finishExtractionPhase();
        }
    }

    private void finishExtractionPhase() {
        closeSilentContainerIfOpen();
        extractQueue.clear();
        activeExtractShulkerPos = null;
        if (pendingLaunchShopAfterExtract && !tradeQueue.isEmpty()) {
            pendingLaunchShopAfterExtract = false;
            pendingOpenCraftAfterExtract = false;
            launchCurrentTradeQueueIntoShop();
            return;
        }
        pendingLaunchShopAfterExtract = false;
        if (pendingOpenCraftAfterExtract) {
            pendingOpenCraftAfterExtract = false;
            if (activeCraftChunkIndex >= 0 && activeCraftChunkIndex < craftChunks.size()) {
                state = State.CRAFTING_PREPARE;
                craftStepIndex = 0;
                remainingStepCrafts = -1;
                craftCooldownUntilTick = Tasks.getTick() + 1;
                skipThreeByThreeSteps = false;
                return;
            }
            if (nextCraftChunkIndex < craftChunks.size()) {
                transitionToCraftChunk(nextCraftChunkIndex);
                return;
            }
        }
        pendingOpenCraftAfterExtract = false;
        finishTask();
    }

    private boolean containsAnyNeededExtract(List<ItemStack> items) {
        if (items == null || items.isEmpty()) {
            return false;
        }
        for (ItemStack s : items) {
            if (!s.isEmpty() && matchesAnyPendingExtract(s)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesAnyPendingExtract(ItemStack stack) {
        for (ExtractTarget t : extractQueue) {
            if (t.remainingCount > 0 && ShopItemMatcher.sameTradeItem(stack, t.sample)) {
                return true;
            }
        }
        return false;
    }

    private int findMatchingSourceShulkerSlot() {
        if (mc.player == null) {
            return -1;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (!ShopShulkerPacker.isNonEmptyShulkerBox(stack)) {
                continue;
            }
            if (containsAnyNeededExtract(ShopShulkerPacker.readShulkerContents(stack))) {
                return i;
            }
        }
        return -1;
    }

    private static List<ItemStack> snapshotTopSlots(AbstractContainerMenu menu) {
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

    private int countMatchingInMenuPlayerSlots(AbstractContainerMenu menu, ItemStack sample) {
        int topSize = DynamicShopAdapter.getTopSize(menu);
        int total = 0;
        for (int i = topSize; i < menu.slots.size(); i++) {
            ItemStack s = menu.getSlot(i).getItem();
            if (!s.isEmpty() && ShopItemMatcher.sameTradeItem(s, sample)) {
                total += s.getCount();
            }
        }
        return total;
    }

    private void tickCraftingPrepare() {
        if (Tasks.getTick() < craftCooldownUntilTick) {
            return;
        }
        ShopRecipePlanner.CraftPlan plan = currentCraftPlan();
        if (plan == null) {
            finishTask();
            return;
        }
        while (craftStepIndex < plan.steps().size()) {
            ShopRecipePlanner.CraftStep step = plan.steps().get(craftStepIndex);
            if (remainingStepCrafts < 0) {
                remainingStepCrafts = step.craftTimes();
            }
            if (remainingStepCrafts <= 0) {
                craftStepIndex++;
                remainingStepCrafts = -1;
                continue;
            }
            if (!step.recipe().fits2x2() && skipThreeByThreeSteps) {
                if (craftingShulkerOnSpot) {
                    shulkerCraftBlockedInTask = true;
                    break;
                }
                skippedLabels.add(ShopItemMatcher.displayLabel(step.recipe().output()) + "（无工作台，已保留原料）");
                craftStepIndex++;
                remainingStepCrafts = -1;
                continue;
            }
            if (step.recipe().fits2x2()) {
                if (mc.player.containerMenu != mc.player.inventoryMenu) {
                    closeSilentContainerIfOpen();
                    craftCooldownUntilTick = Tasks.getTick() + 2;
                    return;
                }
                state = State.CRAFTING_FILL;
                tickCraftingFill();
                return;
            }
            if (mc.player.containerMenu instanceof CraftingMenu) {
                state = State.CRAFTING_FILL;
                tickCraftingFill();
                return;
            }
            if (mc.player.containerMenu != mc.player.inventoryMenu) {
                closeSilentContainerIfOpen();
                craftCooldownUntilTick = Tasks.getTick() + 2;
                return;
            }
            BlockPos nearbyTable = ShopAutoCrafter.findNearbyCraftingTable(mc, failedCraftTables);
            if (nearbyTable != null) {
                activeTablePos = nearbyTable;
                state = State.CRAFTING_OPEN_TABLE;
                beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
                ShopAutoCrafter.openCraftingTable(mc, nearbyTable);
                return;
            }
            int tableSlot = ShopAutoCrafter.findCraftingTableInInventory(mc);
            if (tableSlot < 0) {
                Debug.chat("§e[ShopHelper] 附近及背包中均无可用工作台，已保留原料供手动合成");
                skipThreeByThreeSteps = true;
                continue;
            }
            BlockHitResult placeHit = ShopAutoCrafter.findTablePlacement(mc, failedCraftTables);
            if (placeHit == null) {
                Debug.chat("§e[ShopHelper] 附近找不到可放置工作台的位置，已保留原料供手动合成");
                skipThreeByThreeSteps = true;
                continue;
            }
            if (!ShopAutoCrafter.placeCraftingTable(mc, tableSlot, placeHit)) {
                craftCooldownUntilTick = Tasks.getTick() + 2;
                craftTablePlaceRetries++;
                if (craftTablePlaceRetries > 2) {
                    Debug.chat("§e[ShopHelper] 切换并放置工作台失败，已保留原料供手动合成");
                    skipThreeByThreeSteps = true;
                }
                return;
            }
            pendingTablePos = placeHit.getBlockPos().relative(placeHit.getDirection());
            craftDeadlineTick = Tasks.getTick() + 20;
            state = State.CRAFTING_TABLE_PLACE_WAIT;
            return;
        }
        finishCurrentCraftChunk(plan);
    }

    private void tickCraftingTablePlaceWait() {
        BlockPos resolved = null;
        if (mc.level != null
                && pendingTablePos != null
                && mc.level.getBlockState(pendingTablePos).getBlock() instanceof CraftingTableBlock) {
            resolved = pendingTablePos;
        } else {
            BlockPos nearby = ShopAutoCrafter.findNearbyCraftingTable(mc, failedCraftTables);
            if (nearby != null) {
                resolved = nearby;
            }
        }
        if (resolved != null) {
            activeTablePos = resolved;
            pendingTablePos = null;
            craftTablePlaceRetries = 0;
            state = State.CRAFTING_OPEN_TABLE;
            beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
            ShopAutoCrafter.openCraftingTable(mc, activeTablePos);
            return;
        }
        if (Tasks.getTick() >= craftDeadlineTick) {
            if (pendingTablePos != null) {
                failedCraftTables.add(pendingTablePos);
                pendingTablePos = null;
            }
            craftTablePlaceRetries++;
            if (craftTablePlaceRetries <= 2) {
                craftCooldownUntilTick = Tasks.getTick() + 1;
                state = State.CRAFTING_PREPARE;
                return;
            }
            Debug.chat("§e[ShopHelper] 放置工作台超时，将跳过 3×3 合成步骤并保留原料");
            skipThreeByThreeSteps = true;
            state = State.CRAFTING_PREPARE;
        }
    }

    private void tickCraftingOpenTable() {
        if (mc.player.containerMenu instanceof CraftingMenu) {
            state = State.CRAFTING_FILL;
            tickCraftingFill();
        }
    }

    private void tickCraftingFill() {
        if (Tasks.getTick() < craftCooldownUntilTick) {
            return;
        }
        ShopRecipePlanner.CraftStep step = currentCraftStep();
        if (step == null) {
            state = State.CRAFTING_PREPARE;
            return;
        }
        AbstractContainerMenu menu = step.recipe().fits2x2() ? mc.player.inventoryMenu : mc.player.containerMenu;
        if (!step.recipe().fits2x2() && !(menu instanceof CraftingMenu)) {
            state = State.CRAFTING_PREPARE;
            return;
        }
        int batch = ShopAutoCrafter.maxCraftableBatches(menu, step, remainingStepCrafts);
        if (batch <= 0) {
            craftStepIndex++;
            remainingStepCrafts = -1;
            state = State.CRAFTING_PREPARE;
            return;
        }
        int outPerCraft = Math.max(1, step.recipe().output().getCount());
        int freeOutputCap = ShopAutoCrafter.countOutputCapacity(menu, step.recipe().output());
        int maxBatchesBySpace = freeOutputCap / outPerCraft;
        if (maxBatchesBySpace <= 0) {
            int gridSize = step.recipe().fits2x2() ? 4 : 9;
            ShopAutoCrafter.clearCraftingGrid(mc, menu, gridSize);
            if (!craftingShulkerOnSpot
                    && module.autoPackShulker.get()
                    && tryPauseCraftingToPack(currentCraftPlan(), craftStepIndex)) {
                return;
            }
            closeSilentContainerIfOpen();
            if (craftingShulkerOnSpot) {
                shulkerCraftBlockedInTask = true;
                state = State.CRAFTING_PREPARE;
                return;
            }
            skippedLabels.add(ShopItemMatcher.displayLabel(step.recipe().output()) + "（背包空间不足，已保留原料）");
            craftStepIndex++;
            remainingStepCrafts = -1;
            state = State.CRAFTING_PREPARE;
            return;
        }
        batch = Math.min(batch, maxBatchesBySpace);
        ShopAutoCrafter.fillCraftingGrid(mc, menu, step, batch);
        expectedCraftBatch = batch;
        craftOutputCountBeforeTake = countMatchingInMenuPlayerSlots(menu, step.recipe().output());
        craftCooldownUntilTick = Tasks.getTick() + 1;
        craftDeadlineTick = Tasks.getTick() + Math.max(25, module.responseTimeoutTicks.get());
        state = State.CRAFTING_TAKE;
    }

    private void tickCraftingTake() {
        if (Tasks.getTick() < craftCooldownUntilTick) {
            return;
        }
        ShopRecipePlanner.CraftStep step = currentCraftStep();
        if (step == null) {
            state = State.CRAFTING_PREPARE;
            return;
        }
        AbstractContainerMenu menu = step.recipe().fits2x2() ? mc.player.inventoryMenu : mc.player.containerMenu;
        if (!menu.getSlot(0).getItem().isEmpty()) {
            int outPerCraft = Math.max(1, step.recipe().output().getCount());
            sendClick(menu, 0, 0, ContainerInput.QUICK_MOVE);
            if (menu.getSlot(0).getItem().isEmpty()) {
                totalCraftedOutputs += outPerCraft * expectedCraftBatch;
                remainingStepCrafts -= expectedCraftBatch;
                craftCooldownUntilTick = Tasks.getTick() + 2;
                if (remainingStepCrafts > 0) {
                    state = State.CRAFTING_FILL;
                } else {
                    craftStepIndex++;
                    remainingStepCrafts = -1;
                    state = State.CRAFTING_PREPARE;
                }
                return;
            }
            // 若产物格未一次性清空（例如背包空间突发不足），按实际入包数量结算并清空合成格后尝试暂存潜影盒
            int afterCount = countMatchingInMenuPlayerSlots(menu, step.recipe().output());
            int actualMoved = Math.max(0, afterCount - craftOutputCountBeforeTake);
            int actualBatches = actualMoved / outPerCraft;
            if (actualBatches > 0) {
                totalCraftedOutputs += actualBatches * outPerCraft;
                remainingStepCrafts = Math.max(0, remainingStepCrafts - actualBatches);
                craftOutputCountBeforeTake = afterCount;
            }
            int gridSize = step.recipe().fits2x2() ? 4 : 9;
            ShopAutoCrafter.clearCraftingGrid(mc, menu, gridSize);
            if (remainingStepCrafts > 0
                    && !craftingShulkerOnSpot
                    && module.autoPackShulker.get()
                    && tryPauseCraftingToPack(currentCraftPlan(), craftStepIndex)) {
                return;
            }
            craftCooldownUntilTick = Tasks.getTick() + 2;
            state = State.CRAFTING_PREPARE;
            return;
        }
        if (Tasks.getTick() >= craftDeadlineTick) {
            ShopAutoCrafter.clearCraftingGrid(mc, menu, step.recipe().fits2x2() ? 4 : 9);
            skippedLabels.add(ShopItemMatcher.displayLabel(step.recipe().output()) + "（合成结果未同步）");
            craftStepIndex++;
            remainingStepCrafts = -1;
            state = State.CRAFTING_PREPARE;
        }
    }

    private boolean tryPauseCraftingToPack(
            @Nullable ShopRecipePlanner.CraftPlan plan, int currentStepIdx) {
        if (plan == null) {
            return false;
        }
        boolean hasBox = (ShopShulkerPacker.isReachableShulker(mc, activeShulkerPos)
                        && !fullOrFailedShulkers.contains(activeShulkerPos))
                || ShopShulkerPacker.findEmptyShulkerSlot(mc) >= 0
                || canCraftShulkerBoxOnSpot();
        if (!hasBox) {
            return false;
        }
        Set<String> stillNeededInputs = new HashSet<>();
        for (int s = Math.max(0, currentStepIdx); s < plan.steps().size(); s++) {
            for (ItemStack req : plan.steps().get(s).gridPattern()) {
                if (req != null && !req.isEmpty()) {
                    String rk = ShopItemMatcher.toCacheKey(req);
                    if (!rk.isEmpty()) {
                        stillNeededInputs.add(rk);
                    }
                }
            }
        }

        tradeQueue.clear();
        Set<String> addedKeys = new HashSet<>();
        for (int i = 0; i <= currentStepIdx && i < plan.steps().size(); i++) {
            ItemStack out = plan.steps().get(i).recipe().output();
            if (out == null || out.isEmpty() || ShopShulkerPacker.isShulkerBox(out)) {
                continue;
            }
            String key = ShopItemMatcher.toCacheKey(out);
            if (key.isEmpty() || stillNeededInputs.contains(key) || !addedKeys.add(key)) {
                continue;
            }
            int inInv = countMatchingInLocalInventory(out);
            if (inInv > 0) {
                TradeTarget craftedTarget = new TradeTarget(true, false, out, null, inInv);
                craftedTarget.batchBoughtCount = inInv;
                tradeQueue.add(craftedTarget);
            }
        }
        // 也顺带清理之前已完成的合成批次留在背包里的成品（只要不再作为当前剩余步骤原料）
        for (int c = 0; c < activeCraftChunkIndex && c < craftChunks.size(); c++) {
            for (ShopRecipePlanner.CraftStep prevStep : craftChunks.get(c).steps()) {
                ItemStack out = prevStep.recipe().output();
                if (out == null || out.isEmpty() || ShopShulkerPacker.isShulkerBox(out)) {
                    continue;
                }
                String key = ShopItemMatcher.toCacheKey(out);
                if (key.isEmpty() || stillNeededInputs.contains(key) || !addedKeys.add(key)) {
                    continue;
                }
                int inInv = countMatchingInLocalInventory(out);
                if (inInv > 0) {
                    TradeTarget craftedTarget = new TradeTarget(true, false, out, null, inInv);
                    craftedTarget.batchBoughtCount = inInv;
                    tradeQueue.add(craftedTarget);
                }
            }
        }
        if (!hasAnyPackableBatchBought()) {
            tradeQueue.clear();
            return false;
        }
        pendingResumeCraftFromPack = true;
        beginShulkerPackingNow();
        return true;
    }

    @Nullable
    private ShopRecipePlanner.CraftPlan currentCraftPlan() {
        if (craftingShulkerOnSpot) {
            return onSpotShulkerPlan;
        }
        if (activeCraftChunkIndex < 0 || activeCraftChunkIndex >= craftChunks.size()) {
            return null;
        }
        return craftChunks.get(activeCraftChunkIndex);
    }

    @Nullable
    private ShopRecipePlanner.CraftStep currentCraftStep() {
        ShopRecipePlanner.CraftPlan plan = currentCraftPlan();
        if (plan == null) {
            return null;
        }
        if (craftStepIndex < 0 || craftStepIndex >= plan.steps().size()) {
            return null;
        }
        return plan.steps().get(craftStepIndex);
    }

    private void finishCurrentCraftChunk(ShopRecipePlanner.CraftPlan finishedPlan) {
        closeSilentContainerIfOpen();
        if (craftingShulkerOnSpot) {
            craftingShulkerOnSpot = false;
            onSpotShulkerPlan = null;
            if (ShopShulkerPacker.findEmptyShulkerSlot(mc) >= 0) {
                consumeShulkerPrepReservation();
                beginShulkerPackingNow();
                return;
            }
            shulkerCraftBlockedInTask = true;
            if (tempDropActive && tempDroppedSample != null) {
                tempDropDeadlineTick = Math.max(Tasks.getTick() + 80, tempDroppedThrowTick + 100);
                state = State.PACKING_WAIT_DROPPED_PICKUP;
                return;
            }
            if (pendingCraftChunkLoadOnResume && nextCraftChunkIndex < craftChunks.size()) {
                pendingCraftChunkLoadOnResume = false;
                transitionToCraftChunk(nextCraftChunkIndex);
                return;
            }
            Debug.chat("§e[ShopHelper] 现场合成空潜影盒失败，结束剩余购买");
            finishTask();
            return;
        }
        if (runningShulkerPrepBeforeDirect) {
            runningShulkerPrepBeforeDirect = false;
            if (skipThreeByThreeSteps) {
                shulkerCraftBlockedInTask = true;
            }
            skipThreeByThreeSteps = false;
            tradeQueue.clear();
            extractQueue.clear();
            currentTargetIndex = 0;
            resetItemNavigation();
            List<ExtractRequest> nextExtracts = new ArrayList<>(deferredDirectExtracts);
            List<BuyRequest> nextBuys = new ArrayList<>(deferredDirectBuys);
            deferredDirectExtracts.clear();
            deferredDirectBuys.clear();
            enqueueExtracts(nextExtracts);
            if (!nextBuys.isEmpty() && !populateTradeQueueForBuyRequests(nextBuys)) {
                finishTask();
                return;
            }
            boolean hasDeferredDirect = !extractQueue.isEmpty() || !tradeQueue.isEmpty();
            if (hasDeferredDirect) {
                runningDirectBeforeCraft = nextCraftChunkIndex < craftChunks.size();
                activeCraftChunkIndex = -1;
                if (!extractQueue.isEmpty()) {
                    pendingLaunchShopAfterExtract = !tradeQueue.isEmpty();
                    pendingOpenCraftAfterExtract = tradeQueue.isEmpty() && nextCraftChunkIndex < craftChunks.size();
                    state = State.EXTRACTING_PLACE;
                    extractCooldownUntilTick = Tasks.getTick() + 1;
                    return;
                }
                launchCurrentTradeQueueIntoShop();
                return;
            }
            if (nextCraftChunkIndex < craftChunks.size()) {
                transitionToCraftChunk(nextCraftChunkIndex);
                return;
            }
            finishTask();
            return;
        }
        if (nextCraftChunkIndex < craftChunks.size()) {
            pendingCraftChunkLoadOnResume = true;
            if (module.autoPackShulker.get() && countEmptyLocalInventorySlots() < 8) {
                boolean hasBox = (ShopShulkerPacker.isReachableShulker(mc, activeShulkerPos)
                                && !fullOrFailedShulkers.contains(activeShulkerPos))
                        || ShopShulkerPacker.findEmptyShulkerSlot(mc) >= 0
                        || canCraftShulkerBoxOnSpot();
                if (hasBox) {
                    tradeQueue.clear();
                    for (ShopRecipePlanner.CraftStep step : finishedPlan.steps()) {
                        ItemStack out = step.recipe().output();
                        if (ShopShulkerPacker.isShulkerBox(out)) {
                            continue;
                        }
                        TradeTarget craftedTarget = new TradeTarget(
                                true, false, out, null, step.expectedOutputs());
                        craftedTarget.batchBoughtCount = step.expectedOutputs();
                        tradeQueue.add(craftedTarget);
                    }
                    if (hasAnyPackableBatchBought()) {
                        beginShulkerPackingNow();
                        return;
                    }
                }
            }
            state = State.PACKING_RESUME_SHOP;
            packCooldownUntilTick = Tasks.getTick() + 3;
            return;
        }
        finishTask();
    }

    private void resetItemNavigation() {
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

    private void bumpAdaptiveCooldown() {
        adaptiveMinClickTicks = Math.max(adaptiveMinClickTicks, COOLDOWN_BACKOFF_TICKS);
        serverCooldowns.put(store.currentServerKey(), adaptiveMinClickTicks);
    }

    private int effectiveScanBudget() {
        if (taskMode == TaskMode.SCAN_CATALOG) {
            return Math.max(module.maxScanPages.get() * 2, 100);
        }
        int base = module.maxScanPages.get();
        return reversedFromEnd ? base * 2 : base;
    }

    private boolean hasCustomPageOverride() {
        return module.prevPageSlot.get() >= 0 || module.nextPageSlot.get() >= 0;
    }

    private ShopScreenKind classifyForNavigation(
            ShopAdapter adapter, String rawTitle, AbstractContainerMenu menu) {
        ShopScreenKind kind = adapter.classify(rawTitle, menu);
        if (kind == ShopScreenKind.START_PAGE
                && hasCustomPageOverride()
                && !activeScreenIsVanillaContainer
                && !isVanillaContainerTitle(null, rawTitle)
                && DynamicShopAdapter.getTopSize(menu) >= 54
                && !ViewBuySellShopAdapter.isTradeWindow(rawTitle, menu)) {
            int prev = module.prevPageSlot.get();
            int next = module.nextPageSlot.get();
            boolean hasPrev = prev >= 0
                    && prev < menu.slots.size()
                    && DynamicShopAdapter.isGuiControlOrFiller(menu.getSlot(prev).getItem());
            boolean hasNext = next >= 0
                    && next < menu.slots.size()
                    && DynamicShopAdapter.isGuiControlOrFiller(menu.getSlot(next).getItem());
            if (hasPrev || hasNext) {
                return ShopScreenKind.SHOP_PAGE;
            }
        }
        return kind;
    }

    private Optional<ShopClickStep> resolvePrevPageClick(ShopAdapter adapter, AbstractContainerMenu menu) {
        int customSlot = module.prevPageSlot.get();
        if (customSlot >= 0) {
            int topSize = DynamicShopAdapter.getTopSize(menu);
            if (customSlot < topSize && customSlot < menu.slots.size()) {
                return Optional.of(new ShopClickStep(
                        customSlot, 0, ContainerInput.PICKUP, 0, "自定义上一页 slot=" + customSlot));
            }
            return Optional.empty();
        }
        return adapter.prevPageClick(menu);
    }

    private Optional<ShopClickStep> resolveNextPageClick(ShopAdapter adapter, AbstractContainerMenu menu) {
        int customSlot = module.nextPageSlot.get();
        if (customSlot >= 0) {
            int topSize = DynamicShopAdapter.getTopSize(menu);
            if (customSlot < topSize && customSlot < menu.slots.size()) {
                return Optional.of(new ShopClickStep(
                        customSlot, 0, ContainerInput.PICKUP, 0, "自定义下一页 slot=" + customSlot));
            }
            return Optional.empty();
        }
        return adapter.nextPageClick(menu);
    }

    private boolean shouldStartScanningBackward(TradeTarget target, String rawTitle) {
        ShopServerProfile.CachedShopItem cached = target.cachedHint;
        if (cached == null) {
            cached = store.getCurrentProfile().catalog.get(ShopItemMatcher.toCacheKey(target.sample));
        }
        if (cached == null || cached.shopTitle == null || cached.shopTitle.isBlank()) {
            return false;
        }
        ShopServerStore.TitlePageInfo current = ShopServerStore.parseTitlePageInfo(rawTitle);
        ShopServerStore.TitlePageInfo cachedInfo = ShopServerStore.parseTitlePageInfo(cached.shopTitle);
        if (current == null || cachedInfo == null) {
            return false;
        }
        if (!current.prefix().equals(cachedInfo.prefix())) {
            return false;
        }
        if (cachedInfo.page() < current.page()) {
            trace("cache hint: current page="
                    + current.page()
                    + " target page="
                    + cachedInfo.page()
                    + " -> start backward");
            return true;
        }
        return false;
    }

    private TradeTarget currentTarget() {
        return currentTargetIndex >= 0 && currentTargetIndex < tradeQueue.size()
                ? tradeQueue.get(currentTargetIndex)
                : null;
    }

    private void beginWait(WaitKind kind, int timeoutTicks) {
        this.waitKind = kind;
        this.waitStartTick = Tasks.getTick();
        this.waitTimeoutTicks = Math.max(5, timeoutTicks);
        this.sawOpenScreenInWait = false;
        this.sawAnySlotPacket = false;
    }

    private void sendClick(AbstractContainerMenu menu, int slotIndex, int button, ContainerInput inputType) {
        if (mc.gameMode != null && mc.player != null) {
            lastClickTick = Tasks.getTick();
            mc.gameMode.handleContainerInput(menu.containerId, slotIndex, button, inputType, mc.player);
        }
    }

    private void executeClickStep(AbstractContainerMenu menu, ShopClickStep step) {
        trace("click slot=" + step.slotIndex() + " btn=" + step.button() + " (" + step.description() + ")");
        sendClick(menu, step.slotIndex(), step.button(), step.inputType());
    }

    private void sendCommand(String cmdWithOrWithoutSlash) {
        if (mc.player != null && mc.player.connection != null) {
            String cmd = cmdWithOrWithoutSlash.startsWith("/")
                    ? cmdWithOrWithoutSlash.substring(1)
                    : cmdWithOrWithoutSlash;
            mc.player.connection.sendCommand(cmd);
        }
    }

    private String resolveEntryCommand(ShopServerProfile profile) {
        if (profile.entryCommand != null && !profile.entryCommand.isBlank()) {
            return profile.entryCommand;
        }
        return normalizeCommand(module.defaultEntryCommand.get());
    }

    public static String normalizeCommand(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        return trimmed.startsWith("/") ? trimmed : "/" + trimmed;
    }

    private int resolveRecordedSlot(AbstractContainerMenu menu, ShopServerProfile.RecordedClickStep step) {
        int topSize = DynamicShopAdapter.getTopSize(menu);
        if (step.slotIndex >= 0 && step.slotIndex < topSize) {
            ItemStack atSlot = menu.getSlot(step.slotIndex).getItem();
            if (!step.itemIdHint.isEmpty() && ShopItemMatcher.getItemId(atSlot).equals(step.itemIdHint)) {
                return step.slotIndex;
            }
            if (step.itemIdHint.isEmpty() || !atSlot.isEmpty()) {
                // 若位置上有同图标或名字相符，直接复用；否则按提示名称兜底扫一遍
                String currentName = ShopItemMatcher.stripColor(atSlot.getHoverName().getString()).trim();
                if (step.itemNameHint.isEmpty() || currentName.equals(step.itemNameHint)) {
                    return step.slotIndex;
                }
            }
        }
        if (!step.itemNameHint.isEmpty()) {
            for (int i = 0; i < topSize && i < menu.slots.size(); i++) {
                ItemStack stack = menu.getSlot(i).getItem();
                if (stack.isEmpty()) {
                    continue;
                }
                String name = ShopItemMatcher.stripColor(stack.getHoverName().getString()).trim();
                if (name.equals(step.itemNameHint)) {
                    return i;
                }
            }
        }
        return step.slotIndex >= 0 && step.slotIndex < topSize ? step.slotIndex : -1;
    }

    private List<TradeTarget> collectSellTargets(QuickSellMode mode) {
        List<TradeTarget> list = new ArrayList<>();
        Inventory inv = mc.player.getInventory();
        if (mode == QuickSellMode.MAIN_HAND) {
            ItemStack held = mc.player.getMainHandItem();
            if (!held.isEmpty()) {
                list.add(new TradeTarget(false, false, held, null, held.getCount()));
            }
            return list;
        }
        if (mode == QuickSellMode.HAND_MATCHING) {
            ItemStack held = mc.player.getMainHandItem();
            if (!held.isEmpty()) {
                int total = countMatchingInLocalInventory(held, null);
                if (total > 0) {
                    list.add(new TradeTarget(false, false, held, null, total));
                }
            }
            return list;
        }
        ShopServerProfile profile = store.getCurrentProfile();
        boolean whitelist = module.sellListWhitelist.get();
        List<ItemStack> uniqueSamples = new ArrayList<>();
        List<Integer> counts = new ArrayList<>();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getItem(i);
            if (!ShopItemMatcher.matchesSellFilter(
                    stack, module.sellItems.get(), profile.customSellRules, whitelist)) {
                continue;
            }
            int idx = findSampleIndex(uniqueSamples, stack);
            if (idx >= 0) {
                counts.set(idx, counts.get(idx) + stack.getCount());
            } else {
                uniqueSamples.add(stack.copyWithCount(1));
                counts.add(stack.getCount());
            }
        }
        for (int i = 0; i < uniqueSamples.size(); i++) {
            list.add(new TradeTarget(false, false, uniqueSamples.get(i), null, counts.get(i)));
        }
        return list;
    }

    private static int findSampleIndex(List<ItemStack> samples, ItemStack target) {
        for (int i = 0; i < samples.size(); i++) {
            if (ShopItemMatcher.sameTradeItem(samples.get(i), target)) {
                return i;
            }
        }
        return -1;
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

    private static int countFreeBuyCapacityInMenuPlayerSlots(AbstractContainerMenu menu, TradeTarget target) {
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

    private static int countMatchingInMenuPlayerSlots(AbstractContainerMenu menu, TradeTarget target) {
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

    private static String shopPageFingerprint(AbstractContainerMenu menu) {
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

    private static int countTopNonEmpty(AbstractContainerMenu menu) {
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

    private void dumpContainerSnapshot(String source, AbstractContainerMenu menu, String rawTitle) {
        dumpContainerSnapshot(source, menu, rawTitle, true);
    }

    private void dumpContainerSnapshot(
            String source, AbstractContainerMenu menu, String rawTitle, boolean echoToChat) {
        int topSize = DynamicShopAdapter.getTopSize(menu);
        ShopScreenKind kind = classifyForNavigation(currentAdapter(), rawTitle, menu);
        String header = "[Inspect] "
                + source
                + " id="
                + menu.containerId
                + " topSize="
                + topSize
                + " nonEmpty="
                + countTopNonEmpty(menu)
                + " kind="
                + kind
                + " title=\""
                + rawTitle
                + "\"";
        Debug.info("[ShopHelper]" + header);
        if (echoToChat) {
            Debug.chat("§d[ShopHelper] " + header);
        }
        int startRow = Math.max(0, topSize - 9);
        StringBuilder bar = new StringBuilder();
        for (int i = startRow; i < topSize && i < menu.slots.size(); i++) {
            ItemStack st = menu.getSlot(i).getItem();
            if (st.isEmpty()) {
                continue;
            }
            if (!bar.isEmpty()) {
                bar.append(" | ");
            }
            String id = BuiltInRegistries.ITEM.getKey(st.getItem()).getPath();
            String name = ShopItemMatcher.stripColor(st.getHoverName().getString()).trim();
            bar.append(i).append(':').append(id).append('x').append(st.getCount());
            if (!name.isEmpty()) {
                bar.append('(').append(name).append(')');
            }
        }
        String rowText = "[Inspect] bottomSlots[" + startRow + ".." + (topSize - 1) + "]: " + (bar.isEmpty() ? "<empty>" : bar);
        Debug.info("[ShopHelper]" + rowText);
        if (echoToChat) {
            Debug.chat("§7[ShopHelper] " + rowText);
        }
    }

    private static boolean isOtherModuleContainerBusy() {
        PrinterRemoteRestockModule restock = PrinterRemoteRestockModule.INSTANCE;
        return restock != null
                && (restock.getEngine().isBusy() || restock.getScanner().isRunning());
    }

    public static boolean isVanillaContainerTitle(@Nullable Component title, @Nullable String rawTitle) {
        if (title != null && title.getContents() instanceof TranslatableContents tc) {
            String key = tc.getKey();
            if (key != null && (key.startsWith("container.") || VANILLA_CONTAINER_TRANSLATION_KEYS.contains(key))) {
                return true;
            }
        }
        String plain = ShopItemMatcher.stripColor(
                rawTitle != null ? rawTitle : (title != null ? title.getString() : "")).trim();
        if (plain.isEmpty()) {
            return false;
        }
        String lower = plain.toLowerCase(Locale.ROOT);
        if (VANILLA_CONTAINER_LITERAL_NAMES.contains(lower)) {
            return true;
        }
        for (String key : VANILLA_CONTAINER_TRANSLATION_KEYS) {
            String localized = ShopItemMatcher.stripColor(Component.translatable(key).getString())
                    .trim()
                    .toLowerCase(Locale.ROOT);
            if (!localized.isEmpty() && localized.equals(lower)) {
                return true;
            }
        }
        return false;
    }

    private boolean isCatalogScanCaptureState() {
        return isRunning()
                && state == State.LOCATING_ITEM
                && taskMode == TaskMode.SCAN_CATALOG;
    }

    private boolean isTradePriceCaptureState() {
        return isRunning()
                && ((state == State.LOCATING_ITEM && taskMode == TaskMode.PROBE_PRICE)
                        || ((state == State.LOCATING_ITEM || state == State.TRADING)
                                && (taskMode == TaskMode.BUY || taskMode == TaskMode.SELL)));
    }

    /** 仅在模块主动查价或静默交易窗口内，更新已有商店缓存条目的买卖价与说明，绝不新增未知目录项。 */
    private void captureTradeWindowPrice(AbstractContainerMenu menu, String rawTitle) {
        if (!module.isActive() || !isTradePriceCaptureState() || !(menu instanceof ChestMenu)) {
            return;
        }
        if (activeScreenIsVanillaContainer
                || isVanillaContainerTitle(null, rawTitle)
                || isOtherModuleContainerBusy()) {
            return;
        }
        ShopAdapter adapter = currentAdapter();
        Optional<ShopServerProfile.CachedShopItem> tradeMeta = adapter.extractTradeWindowMetadata(rawTitle, menu);
        if (tradeMeta.isEmpty()) {
            return;
        }
        ShopServerProfile.CachedShopItem meta = tradeMeta.get();
        if (meta.cacheKey.isEmpty()) {
            return;
        }
        ShopServerProfile profile = store.getCurrentProfile();
        ShopServerProfile.CachedShopItem existing = profile.catalog.get(meta.cacheKey);
        if (existing == null) {
            return;
        }
        boolean dirty = false;
        if (meta.buyPrice >= 0.0D && meta.buyPrice != existing.buyPrice) {
            existing.buyPrice = meta.buyPrice;
            dirty = true;
        }
        if (meta.sellPrice >= 0.0D && meta.sellPrice != existing.sellPrice) {
            existing.sellPrice = meta.sellPrice;
            dirty = true;
        }
        if (!meta.loreLines.isEmpty() && !meta.loreLines.equals(existing.loreLines)) {
            existing.loreLines = new ArrayList<>(meta.loreLines);
            dirty = true;
        }
        if (dirty) {
            existing.updatedAtEpochMs = meta.updatedAtEpochMs;
            store.saveProfile(profile);
        }
    }

    /** 仅允许在模块主动全店目录扫描（TaskMode.SCAN_CATALOG）时写入商品目录缓存，彻底避免误录普通容器。 */
    private void captureCatalogDuringScan(AbstractContainerMenu menu, String rawTitle) {
        if (!module.isActive() || !isCatalogScanCaptureState() || !(menu instanceof ChestMenu)) {
            return;
        }
        if (activeScreenIsVanillaContainer
                || isVanillaContainerTitle(null, rawTitle)
                || isOtherModuleContainerBusy()) {
            return;
        }
        ShopAdapter adapter = currentAdapter();
        String pageKey = rawTitle + "|" + shopPageFingerprint(menu);
        if (pageKey.equals(lastCapturedFingerprint)) {
            return;
        }
        List<ShopServerProfile.CachedShopItem> items = adapter.extractCatalogItems(rawTitle, menu);
        if (items.isEmpty()) {
            return;
        }
        lastCapturedFingerprint = pageKey;
        ShopServerProfile profile = store.getCurrentProfile();
        boolean changed = false;
        Set<String> seenKeys = new HashSet<>();
        for (ShopServerProfile.CachedShopItem entry : items) {
            if (!entry.cacheKey.isEmpty() && seenKeys.add(entry.cacheKey)) {
                ShopServerProfile.CachedShopItem existing = profile.catalog.get(entry.cacheKey);
                if (existing != null) {
                    if (entry.buyPrice < 0.0D && existing.buyPrice >= 0.0D) {
                        entry.buyPrice = existing.buyPrice;
                    }
                    if (entry.sellPrice < 0.0D && existing.sellPrice >= 0.0D) {
                        entry.sellPrice = existing.sellPrice;
                    }
                    if (entry.loreLines.isEmpty() && existing.loreLines != null && !existing.loreLines.isEmpty()) {
                        entry.loreLines = new ArrayList<>(existing.loreLines);
                    }
                }
                profile.catalog.put(entry.cacheKey, entry);
                changed = true;
            }
        }
        if (changed) {
            store.saveProfile(profile);
        }
    }

    private void updateProgressBar(boolean force) {
        if (mc.player == null || !isRunning()) {
            return;
        }
        progressBar.update(buildProgressMessage(), force);
    }

    private void clearProgressBar() {
        progressBar.clear();
    }

    @Nullable
    private String buildProgressMessage() {
        if (taskMode == TaskMode.SCAN_CATALOG) {
            String curPage = formatScreenPageShort(activeScreenTitle);
            String dir = scanningBackward ? "←" : "→";
            String pagePart = curPage.isEmpty() ? "" : " §7[当前: " + curPage + " " + dir + "]";
            return "§b[ShopHelper] §f进度: 正在扫描商店目录 · 已扫 §e"
                    + scanVisitedPages.size()
                    + "§f 页"
                    + pagePart
                    + " §f· 缓存 §a"
                    + store.getCurrentProfile().catalog.size()
                    + "§f 项";
        }
        if (taskMode == TaskMode.PROBE_PRICE) {
            TradeTarget cur = currentTarget();
            int total = Math.max(1, tradeQueue.size());
            int idx = Math.min(currentTargetIndex + 1, total);
            String name = cur != null ? cur.label : "";
            return "§b[ShopHelper] §f查价进度: §e["
                    + idx
                    + "/"
                    + total
                    + "] §f"
                    + name
                    + " §7(已查 "
                    + tradedItemKinds
                    + " 项)"
                    + formatPageProgressSuffix(cur);
        }
        if (state == State.EXTRACTING_PLACE
                || state == State.EXTRACTING_PLACE_WAIT
                || state == State.EXTRACTING_TAKE) {
            int remExtract = 0;
            for (ExtractTarget t : extractQueue) {
                remExtract += Math.max(0, t.remainingCount);
            }
            String stage = state == State.EXTRACTING_TAKE
                    ? "正在从潜影盒取出复用材料（待取 " + remExtract + " 个）"
                    : "正在放置/打开材料潜影盒";
            return "§b[ShopHelper] §a进度: " + stage;
        }
        if (taskMode == TaskMode.SCAN_NEARBY_CHESTS) {
            return "§b[ShopHelper] §a正在扫描周围容器（已完成 §f"
                    + nearbyScanContainerCount
                    + "§a 个，剩余 §e"
                    + nearbyScanQueue.size()
                    + "§a 个）";
        }
        if (state == State.PACKING_WAIT_DROP_FREE) {
            return "§b[ShopHelper] §d进度: 背包已满，正暂丢 1 组物品到脚下腾位合成空潜影盒...";
        }
        if (state == State.PACKING_WAIT_DROPPED_PICKUP) {
            return "§b[ShopHelper] §d进度: 空潜影盒已放好，正等待捡起脚下暂丢物品后存入...";
        }
        if (state == State.PACKING_PLACE
                || state == State.PACKING_PLACE_WAIT
                || state == State.PACKING_DEPOSIT
                || state == State.PACKING_RESUME_SHOP) {
            int remBatch = 0;
            for (TradeTarget t : tradeQueue) {
                if (t.buy && t.batchBoughtCount > 0) {
                    remBatch += t.batchBoughtCount;
                }
            }
            String stage = state == State.PACKING_DEPOSIT
                    ? "正在存入空潜影盒（待存 " + remBatch + " 个）"
                    : (state == State.PACKING_RESUME_SHOP ? "装盒完毕，正在返回商店" : "正在放置/打开空潜影盒");
            return "§b[ShopHelper] §d进度: " + stage + " §7| 累计已购 §a" + totalTradedCount + "§7 个";
        }
        if (isCollectingState()) {
            String stage = switch (state) {
                case COLLECTING_BREAK -> "正在挖起潜影盒";
                case COLLECTING_FIND_DROP -> "正在使用 Baritone 寻路捡取潜影盒";
                case COLLECTING_FIND_CHEST,
                        COLLECTING_MOVE_TO_CHEST,
                        COLLECTING_OPEN_CHEST,
                        COLLECTING_STORE_CHEST -> "正在将潜影盒存入附近箱子";
                case COLLECTING_RETURN -> "正在使用 Baritone 返回原位";
                default -> "正在回收潜影盒";
            };
            return "§b[ShopHelper] §d进度: " + stage + " §7| 已回收 §a" + totalShulkersCollected + "§7 盒";
        }
        if (state == State.CRAFTING_PREPARE
                || state == State.CRAFTING_TABLE_PLACE_WAIT
                || state == State.CRAFTING_OPEN_TABLE
                || state == State.CRAFTING_FILL
                || state == State.CRAFTING_TAKE) {
            if (craftingShulkerOnSpot) {
                return "§b[ShopHelper] §d正在用箱子+潜影壳现场合成空潜影盒...";
            }
            int totalChunks = Math.max(1, craftChunks.size());
            int chunkIdx = Math.max(1, Math.min(activeCraftChunkIndex + 1, totalChunks));
            ShopRecipePlanner.CraftStep step = currentCraftStep();
            String outName = step != null ? ShopItemMatcher.displayLabel(step.recipe().output()) : "合成";
            return "§b[ShopHelper] §3自动合成中: §e[批次 "
                    + chunkIdx
                    + "/"
                    + totalChunks
                    + "] §f"
                    + outName
                    + " §7(已合成 "
                    + totalCraftedOutputs
                    + " 个)";
        }

        TradeTarget cur = currentTarget();
        int totalKinds = Math.max(1, tradeQueue.size());
        int kindIdx = Math.min(currentTargetIndex + 1, totalKinds);
        String verb = taskMode == TaskMode.BUY ? "购买" : "出售";
        String pageSuffix = formatPageProgressSuffix(cur);
        if (cur == null) {
            return "§b[ShopHelper] §f" + verb + "进度: 已交易 §a" + totalTradedCount + "§f 个" + pageSuffix;
        }
        if (cur.fillInventory) {
            return "§b[ShopHelper] §f"
                    + verb
                    + "进度: §e["
                    + kindIdx
                    + "/"
                    + totalKinds
                    + "] §f"
                    + cur.label
                    + " §a已购 "
                    + totalTradedCount
                    + " 个 §7(买满背包)"
                    + pageSuffix;
        }
        int curDone = Math.max(0, cur.initialTarget - cur.remainingTarget);
        int grandTotal = 0;
        int grandDone = 0;
        for (TradeTarget t : tradeQueue) {
            if (!t.fillInventory && t.initialTarget > 0) {
                grandTotal += t.initialTarget;
                grandDone += Math.max(0, t.initialTarget - t.remainingTarget);
            }
        }
        if (totalKinds > 1 && grandTotal > 0) {
            int pct = ChatProgressBar.percent(grandDone, grandTotal);
            return "§b[ShopHelper] §f"
                    + verb
                    + "进度: §e["
                    + kindIdx
                    + "/"
                    + totalKinds
                    + "] §f"
                    + cur.label
                    + " §a"
                    + curDone
                    + "/"
                    + cur.initialTarget
                    + " §7(总 "
                    + grandDone
                    + "/"
                    + grandTotal
                    + " · "
                    + pct
                    + "%)"
                    + pageSuffix;
        }
        int pct = ChatProgressBar.percent(curDone, cur.initialTarget);
        return "§b[ShopHelper] §f"
                + verb
                + "进度: §e["
                + kindIdx
                + "/"
                + totalKinds
                + "] §f"
                + cur.label
                + " §a"
                + curDone
                + "/"
                + cur.initialTarget
                + " §7("
                + pct
                + "%)"
                + pageSuffix;
    }

    private String formatPageProgressSuffix(@Nullable TradeTarget cur) {
        if (state == State.OPENING_ENTRY) {
            return " §7| 打开商店中...";
        }
        if (state != State.LOCATING_ITEM) {
            return "";
        }
        StringBuilder sb = new StringBuilder(" §7| ");
        if (pageFlipCount > 0) {
            sb.append("翻页 ").append(pageFlipCount).append("次").append(scanningBackward ? "←" : "→");
        } else {
            sb.append("定位中");
        }
        ShopServerStore.TitlePageInfo curInfo = ShopServerStore.parseTitlePageInfo(activeScreenTitle);
        ShopServerStore.TitlePageInfo targetInfo = (cur != null && cur.cachedHint != null)
                ? ShopServerStore.parseTitlePageInfo(cur.cachedHint.shopTitle)
                : null;
        if (curInfo != null) {
            sb.append(" · 第").append(curInfo.page()).append("页");
            if (targetInfo != null && targetInfo.page() != curInfo.page()) {
                sb.append("/目标第").append(targetInfo.page()).append("页");
            }
        } else {
            String curTitle = formatScreenPageShort(activeScreenTitle);
            if (!curTitle.isEmpty()) {
                sb.append(" · ").append(curTitle);
            }
        }
        return sb.toString();
    }

    private static String formatScreenPageShort(@Nullable String rawTitle) {
        if (rawTitle == null || rawTitle.isBlank()) {
            return "";
        }
        ShopServerStore.TitlePageInfo info = ShopServerStore.parseTitlePageInfo(rawTitle);
        if (info != null) {
            return "第" + info.page() + "页";
        }
        String clean = ShopItemMatcher.stripColor(rawTitle).trim();
        return clean.length() > 14 ? clean.substring(0, 14) + "..." : clean;
    }

    private static String modeLabel(QuickSellMode mode) {
        return switch (mode) {
            case CUSTOM_LIST -> "自定义名单";
            case HAND_MATCHING -> "主手同类全部";
            case MAIN_HAND -> "仅主手";
        };
    }
}
