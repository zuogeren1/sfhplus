package me.zuogeren.slimefunhelperplus.module.shophelper;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.impl.SlotClickAction;
import me.matl114.hacks.modules.inv.InventoryManager;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.managers.Tasks;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.DynamicShopAdapter;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.ShopAdapter;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.ShopClickStep;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.ShopScreenKind;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.ViewBuySellShopAdapter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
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

    private enum State {
        IDLE,
        OPENING_ENTRY,
        LOCATING_ITEM,
        TRADING,
        CLOSING
    }

    private enum TaskMode {
        SELL,
        BUY,
        SCAN_CATALOG,
        PROBE_PRICE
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
        int remainingTarget;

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
        return true;
    }

    public void cancelTask(String reason) {
        if (!isRunning()) {
            return;
        }
        closeSilentContainerIfOpen();
        String suffix = reason == null || reason.isBlank() ? "" : "（" + reason + "）";
        if (taskMode == TaskMode.PROBE_PRICE) {
            Debug.chat("§e[ShopHelper] 已中止查价" + suffix);
        } else if (taskMode == TaskMode.SCAN_CATALOG) {
            Debug.chat("§e[ShopHelper] 已中止目录扫描" + suffix + "，已扫描 " + scanVisitedPages.size() + " 页");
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
            activeScreenTitle = containerScreen.getTitle().getString();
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
        activeScreenTitle = packet.getTitle().getString();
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
            if (waitKind == WaitKind.OPEN_AND_CONTENT && menu instanceof ChestMenu && nonEmptyTop == 0) {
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
        pendingSlotSettleCapture = (nonEmptyTop == 0);
        captureCatalogIfShop(menu, activeScreenTitle);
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
        if (state != State.CLOSING) {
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
        if (isRunning()) {
            resetTaskState();
        }
        activeContainerId = -1;
        activeScreenTitle = "";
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
            captureCatalogIfShop(chestMenu, activeScreenTitle);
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
                return;
            }
        }

        int minClickDelay = Math.max(module.clickDelayTicks.get(), adaptiveMinClickTicks);
        if (now - lastSyncedTick < module.clickDelayTicks.get() || now - lastClickTick < minClickDelay) {
            return;
        }

        switch (state) {
            case OPENING_ENTRY -> tickOpeningEntry();
            case LOCATING_ITEM -> tickLocatingItem();
            case TRADING -> tickTrading();
            case CLOSING -> finishTask();
            case IDLE -> {}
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
                if (taskMode == TaskMode.PROBE_PRICE) {
                    captureCatalogIfShop(menu, activeScreenTitle);
                    state = State.CLOSING;
                    finishTask();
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
        captureCatalogIfShop(menu, activeScreenTitle);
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
                target.remainingTarget = lastTradeWasBuyAll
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
                target.remainingTarget = lastTradeWasBuyAll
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
        abort("等待服务端响应超时");
    }

    private void advanceToNextTarget() {
        currentTargetIndex++;
        resetItemNavigation();
        if (currentTargetIndex >= tradeQueue.size()) {
            state = State.CLOSING;
            finishTask();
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
        closeSilentContainerIfOpen();
        Runnable callback = scanCompleteCallback;
        if (taskMode == TaskMode.PROBE_PRICE) {
            TradeTarget probed = currentTarget();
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
        resetItemNavigation();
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
                && DynamicShopAdapter.getTopSize(menu) >= 54
                && !ViewBuySellShopAdapter.isTradeWindow(rawTitle, menu)) {
            int prev = module.prevPageSlot.get();
            int next = module.nextPageSlot.get();
            boolean hasPrev = prev >= 0 && prev < menu.slots.size() && !menu.getSlot(prev).getItem().isEmpty();
            boolean hasNext = next >= 0 && next < menu.slots.size() && !menu.getSlot(next).getItem().isEmpty();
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

    private void captureCatalogIfShop(AbstractContainerMenu menu, String rawTitle) {
        if (!module.isActive() || !(menu instanceof ChestMenu)) {
            return;
        }
        ShopAdapter adapter = currentAdapter();
        Optional<ShopServerProfile.CachedShopItem> tradeMeta = adapter.extractTradeWindowMetadata(rawTitle, menu);
        if (tradeMeta.isPresent()) {
            ShopServerProfile.CachedShopItem meta = tradeMeta.get();
            if (!meta.cacheKey.isEmpty()) {
                ShopServerProfile profile = store.getCurrentProfile();
                ShopServerProfile.CachedShopItem existing = profile.catalog.get(meta.cacheKey);
                if (existing != null) {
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
                } else {
                    profile.catalog.put(meta.cacheKey, meta);
                    store.saveProfile(profile);
                }
            }
            return;
        }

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

    private static String modeLabel(QuickSellMode mode) {
        return switch (mode) {
            case CUSTOM_LIST -> "自定义名单";
            case HAND_MATCHING -> "主手同类全部";
            case MAIN_HAND -> "仅主手";
        };
    }
}
