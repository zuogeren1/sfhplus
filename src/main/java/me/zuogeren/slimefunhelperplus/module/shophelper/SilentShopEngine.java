package me.zuogeren.slimefunhelperplus.module.shophelper;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.impl.SlotClickAction;
import me.matl114.managers.Tasks;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.DynamicShopAdapter;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.ShopAdapter;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.ShopClickStep;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.ShopScreenKind;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.ViewBuySellShopAdapter;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopMaterialStock;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipePlanner;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopAutoCraftPhase;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopBaritoneCollector;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopDiagnostics;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopEntryRecorder;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopNearbyScanner;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopProgressFormatter;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopShulkerExtractor;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopShulkerPacker;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopTaskContext;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopTaskContext.State;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopTaskContext.TaskMode;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopTaskContext.TradeTarget;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopTaskContext.WaitKind;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopTaskLauncher;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 全静默黑盒交易引擎与服务器菜单入口录制器。
 *
 * <p>核心原理：任务期间在 {@link Listener#getPreSetScreen()} 拦截容器 {@link AbstractContainerScreen}
 * 弹出，而放行底层网络包对 {@code player.containerMenu} 的更新与 {@code handleContainerInput} 发包；
 * 每一次点击后都严格等待服务端下发新的同步包再推进下一阶段，最后自动关闭容器。
 *
 * <p>任务编排、入口录制、抓包诊断、进度条与各非交易子阶段拆分在 {@code engine/} 子包中，
 * 围绕 {@link ShopTaskContext} 协作。
 */
public final class SilentShopEngine {
    public record BuyRequest(
            ItemStack sample, int amount, @Nullable ShopServerProfile.CachedShopItem cachedHint) {}

    public record ExtractRequest(ItemStack sample, int amount) {}

    private enum PageStepOutcome {
        WAITING_NEXT,
        EXHAUSTED_FULL,
        EXHAUSTED_BUDGET
    }

    private final Minecraft mc = Minecraft.getInstance();
    private final ShopHelperModule module;
    private final ShopServerStore store;
    private final Map<ShopPluginType, ShopAdapter> adapters = new EnumMap<>(ShopPluginType.class);
    private final Map<String, Integer> serverCooldowns = new HashMap<>();

    private final ShopTaskContext ctx;
    private final ShopTaskContext.ShopEngineHost host = new EngineHostBridge();
    private final ShopEntryRecorder entryRecorder;
    private final ShopDiagnostics diagnostics;
    private final ShopProgressFormatter progressFormatter;
    private final ShopTaskLauncher launcher;
    private final ShopNearbyScanner nearbyScanner;
    private final ShopShulkerPacker packer;
    private final ShopBaritoneCollector collector;
    private final ShopShulkerExtractor extractor;
    private final ShopAutoCraftPhase autoCraft;

    public SilentShopEngine(ShopHelperModule module, ShopServerStore store) {
        this.module = module;
        this.store = store;
        this.ctx = new ShopTaskContext(mc, module, store);
        this.entryRecorder = new ShopEntryRecorder(mc, module, store);
        this.diagnostics = new ShopDiagnostics(ctx, host);
        this.progressFormatter = new ShopProgressFormatter(ctx);
        this.launcher = new ShopTaskLauncher(ctx, host, entryRecorder, progressFormatter, serverCooldowns);
        this.nearbyScanner = new ShopNearbyScanner(ctx, host);
        this.packer = new ShopShulkerPacker(ctx, host);
        this.collector = new ShopBaritoneCollector(ctx, host);
        this.extractor = new ShopShulkerExtractor(ctx, host);
        this.autoCraft = new ShopAutoCraftPhase(ctx, host);
        registerAdapter(new DynamicShopAdapter());
        registerAdapter(ViewBuySellShopAdapter.INSTANCE);
    }

    private final class EngineHostBridge implements ShopTaskContext.ShopEngineHost {
        @Override
        public ShopAdapter currentAdapter() {
            return SilentShopEngine.this.currentAdapter();
        }

        @Override
        public ShopScreenKind classifyForNavigation(
                ShopAdapter adapter, String rawTitle, AbstractContainerMenu menu) {
            return SilentShopEngine.this.classifyForNavigation(adapter, rawTitle, menu);
        }

        @Override
        public void beginWait(WaitKind kind, int timeoutTicks) {
            ctx.beginWait(kind, timeoutTicks);
        }

        @Override
        public void sendClick(
                AbstractContainerMenu menu, int slotIndex, int button, ContainerInput inputType) {
            SilentShopEngine.this.sendClick(menu, slotIndex, button, inputType);
        }

        @Override
        public void launchCurrentTradeQueueIntoShop() {
            launcher.launchCurrentTradeQueueIntoShop();
        }

        @Override
        public void transitionToCraftChunk(int chunkIdx) {
            SilentShopEngine.this.transitionToCraftChunk(chunkIdx);
        }

        @Override
        public void loadCraftChunkIntoQueue(int chunkIdx) {
            launcher.loadCraftChunkIntoQueue(chunkIdx);
        }

        @Override
        public boolean populateTradeQueueForBuyRequests(List<BuyRequest> requests) {
            return launcher.populateTradeQueueForBuyRequests(requests);
        }

        @Override
        public void finishTask() {
            SilentShopEngine.this.finishTask();
        }

        @Override
        public void abort(String message) {
            SilentShopEngine.this.abort(message);
        }

        @Override
        public void trace(String message) {
            diagnostics.trace(message);
        }

        @Override
        public void resetItemNavigation() {
            ctx.resetItemNavigation();
        }

        @Override
        public void clearPendingSlotSettle() {
            diagnostics.clearPendingSlotSettle();
        }

        @Override
        public void beginShulkerPackingNow() {
            packer.beginShulkerPackingNow();
        }

        @Override
        public void openPlacedShulker(BlockPos pos) {
            packer.openPlacedShulker(pos);
        }

        @Override
        public void beginTempDropForShulkerCraft() {
            packer.beginTempDropForShulkerCraft();
        }

        @Override
        public void beginBaritoneCollect(BlockPos shulkerPos, boolean finishAfter) {
            collector.beginBaritoneCollect(shulkerPos, finishAfter);
        }

        @Override
        public void startOnSpotShulkerCraft() {
            autoCraft.startOnSpotShulkerCraft();
        }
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
        return ctx.isRunning();
    }

    public boolean isRecordingEntry() {
        return entryRecorder.isRecordingEntry();
    }

    public int getRecordedStepCount() {
        return entryRecorder.getRecordedStepCount();
    }

    public boolean setOrToggleDebugTrace(Boolean target) {
        return diagnostics.setOrToggleDebugTrace(target);
    }

    public void armInspectWindow() {
        diagnostics.armInspectWindow();
    }

    // ---------- 入口录制 ----------

    public void toggleRecording(String optionalCommand) {
        entryRecorder.toggleRecording(optionalCommand, isRunning());
    }

    public void stopAndSaveRecording() {
        entryRecorder.stopAndSaveRecording();
    }

    public void clearRecordedEntry() {
        entryRecorder.clearRecordedEntry();
    }

    // ---------- 启动 / 取消静默交易与全店扫描 ----------

    public boolean startQuickSell(QuickSellMode mode) {
        return launcher.startQuickSell(mode);
    }

    public boolean startQuickSellItem(
            ItemStack sample, int amount, @Nullable ShopServerProfile.CachedShopItem cachedHint) {
        return launcher.startQuickSellItem(sample, amount, cachedHint);
    }

    public boolean startQuickBuy(
            ItemStack sample, int amount, @Nullable ShopServerProfile.CachedShopItem cachedHint) {
        return launcher.startQuickBuy(sample, amount, cachedHint);
    }

    public boolean startQuickBuyFillInventory(
            ItemStack sample, @Nullable ShopServerProfile.CachedShopItem cachedHint) {
        return launcher.startQuickBuyFillInventory(sample, cachedHint);
    }

    public boolean startBatchBuy(List<BuyRequest> requests) {
        return launcher.startBatchBuy(requests);
    }

    public boolean startBatchBuyAndCraft(
            List<BuyRequest> directRequests,
            List<ShopRecipePlanner.BatchCraftOrder> craftOrders) {
        return launcher.startBatchBuyAndCraft(directRequests, craftOrders, List.of(), null, null);
    }

    public boolean startBatchBuyAndCraft(
            List<BuyRequest> directRequests,
            List<ShopRecipePlanner.BatchCraftOrder> craftOrders,
            List<ExtractRequest> directExtracts,
            @Nullable ShopMaterialStock stockSnapshot) {
        return launcher.startBatchBuyAndCraft(
                directRequests, craftOrders, directExtracts, stockSnapshot, null);
    }

    public boolean startBatchBuyAndCraft(
            List<BuyRequest> directRequests,
            List<ShopRecipePlanner.BatchCraftOrder> craftOrders,
            List<ExtractRequest> directExtracts,
            @Nullable ShopMaterialStock stockSnapshot,
            @Nullable ShopRecipePlanner.CraftPlan shulkerPrepPlan) {
        return launcher.startBatchBuyAndCraft(
                directRequests, craftOrders, directExtracts, stockSnapshot, shulkerPrepPlan);
    }

    public boolean startPriceProbe(
            ItemStack sample,
            @Nullable ShopServerProfile.CachedShopItem cachedHint,
            @Nullable Runnable onComplete) {
        return launcher.startPriceProbe(sample, cachedHint, onComplete);
    }

    public boolean startBatchPriceProbe(
            List<BuyRequest> requests, @Nullable Runnable onComplete) {
        return launcher.startBatchPriceProbe(requests, onComplete);
    }

    public boolean startFullCatalogScan(@Nullable Runnable onComplete) {
        return launcher.startFullCatalogScan(onComplete);
    }

    public boolean startScanNearbyContainers(
            int radius, @Nullable BiConsumer<Map<String, Integer>, Integer> onComplete) {
        return launcher.startScanNearbyContainers(radius, onComplete);
    }

    public void cancelTask(String reason) {
        if (!isRunning()) {
            return;
        }
        progressFormatter.clearProgressBar();
        ctx.closeSilentContainerIfOpen();
        String suffix = reason == null || reason.isBlank() ? "" : "（" + reason + "）";
        if (ctx.taskMode == TaskMode.PROBE_PRICE) {
            Debug.chat("§e[ShopHelper] 已中止查价" + suffix);
        } else if (ctx.taskMode == TaskMode.SCAN_CATALOG) {
            Debug.chat("§e[ShopHelper] 已中止目录扫描" + suffix + "，已扫描 " + ctx.scanVisitedPages.size() + " 页");
        } else if (ctx.taskMode == TaskMode.SCAN_NEARBY_CHESTS) {
            Debug.chat("§e[ShopHelper] 已中止周围容器扫描" + suffix);
        } else {
            String verb = ctx.taskMode == TaskMode.BUY ? "已购入 " : "已售出 ";
            Debug.chat("§e[ShopHelper] 已中止静默任务" + suffix + "，" + verb + ctx.totalTradedCount + " 个");
        }
        ctx.resetTaskState(host);
    }

    // ---------- 事件回调 ----------

    public void onPreSetScreen(Event<Screen> event) {
        Screen screen = event.context();
        if (screen instanceof AbstractContainerScreen<?> containerScreen) {
            ctx.activeContainerId = containerScreen.getMenu().containerId;
            Component title = containerScreen.getTitle();
            ctx.activeScreenTitle = title.getString();
            diagnostics.setActiveScreenVanillaContainer(
                    ShopDiagnostics.isVanillaContainerTitle(title, ctx.activeScreenTitle));
            if (isRunning() && ctx.silentInterceptEnabled) {
                event.cancel();
            }
        }
    }

    public void onChatSend(Event<String> event) {
        entryRecorder.onChatSend(event);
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
        diagnostics.onPreClickSlot(menu, action, topSize);
        entryRecorder.onPreClickSlot(menu, action, topSize);
    }

    public void onOpenScreenPacket(Event<ClientboundOpenScreenPacket> event) {
        ClientboundOpenScreenPacket packet = event.context();
        ctx.activeContainerId = packet.getContainerId();
        Component title = packet.getTitle();
        ctx.activeScreenTitle = title.getString();
        diagnostics.onOpenScreen(ctx.activeContainerId, title, ctx.activeScreenTitle);
        if (isRunning() && ctx.waitKind == WaitKind.OPEN_AND_CONTENT) {
            ctx.sawOpenScreenInWait = true;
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
            diagnostics.trace("SetContent ignored: pktId="
                    + containerId
                    + " menuId="
                    + (menu == null ? -1 : menu.containerId));
            return;
        }
        int nonEmptyTop = ShopTaskContext.countTopNonEmpty(menu);
        ctx.lastSyncedTick = Tasks.getTick();
        if (diagnostics.isInspectActive()) {
            diagnostics.dumpContainerSnapshot("SetContent", menu, ctx.activeScreenTitle);
        }
        if (isRunning()) {
            diagnostics.trace("SetContent id="
                    + containerId
                    + " nonEmptyTop="
                    + nonEmptyTop
                    + " wait="
                    + ctx.waitKind);
            if (ctx.waitKind == WaitKind.OPEN_AND_CONTENT
                    && !ctx.sawOpenScreenInWait
                    && ctx.requiresOpenScreenInWait()) {
                diagnostics.trace("SetContent ignored waiting for OpenScreen: state="
                        + ctx.state
                        + " id="
                        + containerId);
                return;
            }
            if (ctx.waitKind == WaitKind.OPEN_AND_CONTENT
                    && !ctx.isNonShopContainerState()
                    && menu instanceof ChestMenu
                    && nonEmptyTop == 0) {
                // 部分商店插件先发空 SetContent 再逐格下发 SetSlot，转入 SetSlot 静默收敛等待
                ctx.waitKind = WaitKind.IN_PLACE_REFRESH;
                ctx.waitStartTick = ctx.lastSyncedTick;
                ctx.waitTimeoutTicks = module.responseTimeoutTicks.get();
                ctx.sawAnySlotPacket = false;
                ctx.sawOpenScreenInWait = false;
            } else {
                ctx.waitKind = WaitKind.NONE;
                ctx.sawOpenScreenInWait = false;
                ctx.pendingOpenTradeClick = false;
                ctx.retriedOpenTradeClick = false;
            }
        }
        // 目录缓存只允许在模块主动扫描时写入，避免被动监听普通箱子或其它插件菜单导致误录
        diagnostics.setPendingSlotSettleCapture(
                diagnostics.isInspectActive() && !ctx.isNonShopContainerState() && nonEmptyTop == 0);
    }

    public void onSetSlotPacket(Event<ClientboundContainerSetSlotPacket> event) {
        if (mc.player == null) {
            return;
        }
        ClientboundContainerSetSlotPacket packet = event.context();
        if (mc.player.containerMenu != null
                && packet.getContainerId() == mc.player.containerMenu.containerId) {
            int now = Tasks.getTick();
            if (isRunning() || diagnostics.isInspectActive()) {
                diagnostics.onSetSlotPacket(now);
            }
            if (isRunning()) {
                ctx.sawAnySlotPacket = true;
                ctx.lastSlotPacketTick = now;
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
        if (ctx.state == State.COLLECTING_OPEN_CHEST || ctx.state == State.COLLECTING_STORE_CHEST) {
            collector.onClosePacket();
            return;
        }
        if (ctx.state == State.SCAN_CHEST_OPEN || ctx.state == State.SCAN_CHEST_READ) {
            nearbyScanner.onClosePacket();
            return;
        }
        if (ctx.state == State.CRAFTING_OPEN_TABLE
                || ctx.state == State.CRAFTING_FILL
                || ctx.state == State.CRAFTING_TAKE) {
            autoCraft.onCraftingTableClosed();
            return;
        }
        if (ctx.isCollectingState() || ctx.isTempDropState() || ctx.isNearbyScanState()) {
            return;
        }
        if (ctx.state != State.CLOSING && !ctx.isNonShopContainerState()) {
            progressFormatter.clearProgressBar();
            String verb = ctx.taskMode == TaskMode.BUY ? "已购入 " : "已售出 ";
            Debug.chat("§e[ShopHelper] 服务端关闭了商店窗口，任务结束（"
                    + (ctx.taskMode == TaskMode.SCAN_CATALOG
                            ? "已扫描 " + ctx.scanVisitedPages.size() + " 页"
                            : verb + ctx.totalTradedCount + " 个")
                    + "）");
            ctx.resetTaskState(host);
        }
    }

    public void onLeaveOrWorldSwitch() {
        entryRecorder.onLeaveOrWorldSwitch();
        progressFormatter.clearProgressBar();
        if (isRunning()) {
            ctx.resetTaskState(host);
        }
        ctx.activeContainerId = -1;
        ctx.activeScreenTitle = "";
        diagnostics.onLeaveOrWorldSwitch();
    }

    public void onTick() {
        int now = Tasks.getTick();
        diagnostics.onTickSettle(now);

        if (!isRunning()) {
            return;
        }
        if (mc.player == null || mc.gameMode == null || mc.getConnection() == null) {
            ctx.resetTaskState(host);
            return;
        }
        if (!module.isActive()) {
            cancelTask("模块已禁用");
            return;
        }

        if (ctx.waitKind == WaitKind.OPEN_AND_CONTENT) {
            TradeTarget activeTarget = ctx.currentTarget();
            int currentInvCount = activeTarget != null && mc.player.containerMenu != null
                    ? ShopTaskContext.countMatchingInMenuPlayerSlots(
                            mc.player.containerMenu, activeTarget)
                    : 0;
            boolean inventoryChanged = activeTarget != null
                    && (activeTarget.buy
                            ? currentInvCount > ctx.invCountBeforeTrade
                            : currentInvCount < ctx.invCountBeforeTrade);
            if (ctx.state == State.TRADING
                    && ctx.pendingTradeCheck
                    && ctx.sawAnySlotPacket
                    && now - ctx.lastSlotPacketTick >= ShopTaskContext.IN_PLACE_QUIET_TICKS
                    && inventoryChanged) {
                ctx.waitKind = WaitKind.NONE;
            } else if (now - ctx.waitStartTick < ctx.waitTimeoutTicks) {
                progressFormatter.updateProgressBar(false);
                return;
            } else {
                onWaitTimeout();
                return;
            }
        }
        if (ctx.waitKind == WaitKind.IN_PLACE_REFRESH) {
            if (ctx.sawAnySlotPacket
                    && now - ctx.lastSlotPacketTick >= ShopTaskContext.IN_PLACE_QUIET_TICKS) {
                ctx.waitKind = WaitKind.NONE;
            } else if (now - ctx.waitStartTick >= ctx.waitTimeoutTicks) {
                diagnostics.trace("IN_PLACE_REFRESH timed out ("
                        + ctx.waitTimeoutTicks
                        + "t, sawSlot="
                        + ctx.sawAnySlotPacket
                        + ")");
                ctx.waitKind = WaitKind.NONE;
            } else {
                progressFormatter.updateProgressBar(false);
                return;
            }
        }

        if (ctx.state == State.EXTRACTING_TAKE) {
            int delay = module.shulkerPackDelayTicks.get();
            if (delay > 0 && now - ctx.lastExtractClickTick < delay) {
                progressFormatter.updateProgressBar(false);
                return;
            }
            extractor.tickExtractingTake();
            if (isRunning()) {
                progressFormatter.updateProgressBar(false);
            }
            return;
        }

        if (ctx.state == State.PACKING_DEPOSIT) {
            int depositDelay = module.shulkerPackDelayTicks.get();
            if (depositDelay > 0 && now - ctx.lastDepositClickTick < depositDelay) {
                progressFormatter.updateProgressBar(false);
                return;
            }
            packer.tickPackingDeposit();
            if (isRunning()) {
                progressFormatter.updateProgressBar(false);
            }
            return;
        }

        if (ctx.isCollectingState()) {
            collector.tick();
            if (isRunning()) {
                progressFormatter.updateProgressBar(false);
            }
            return;
        }

        if (ctx.isTempDropState()) {
            packer.tickTempDropState();
            if (isRunning()) {
                progressFormatter.updateProgressBar(false);
            }
            return;
        }

        if (ctx.isNearbyScanState()) {
            nearbyScanner.tick();
            if (isRunning()) {
                progressFormatter.updateProgressBar(false);
            }
            return;
        }

        int minClickDelay = Math.max(module.clickDelayTicks.get(), ctx.adaptiveMinClickTicks);
        if (now - ctx.lastSyncedTick < module.clickDelayTicks.get()
                || now - ctx.lastClickTick < minClickDelay) {
            progressFormatter.updateProgressBar(false);
            return;
        }

        switch (ctx.state) {
            case EXTRACTING_PLACE -> extractor.tickExtractingPlace();
            case EXTRACTING_PLACE_WAIT -> extractor.tickExtractingPlaceWait();
            case EXTRACTING_TAKE -> extractor.tickExtractingTake();
            case OPENING_ENTRY -> tickOpeningEntry();
            case LOCATING_ITEM -> tickLocatingItem();
            case TRADING -> tickTrading();
            case PACKING_PLACE -> packer.tickPackingPlace();
            case PACKING_WAIT_DROP_FREE, PACKING_WAIT_DROPPED_PICKUP -> packer.tickTempDropState();
            case PACKING_PLACE_WAIT -> packer.tickPackingPlaceWait();
            case PACKING_DEPOSIT -> packer.tickPackingDeposit();
            case PACKING_RESUME_SHOP -> packer.tickPackingResumeShop();
            case COLLECTING_BREAK,
                    COLLECTING_FIND_DROP,
                    COLLECTING_FIND_CHEST,
                    COLLECTING_MOVE_TO_CHEST,
                    COLLECTING_OPEN_CHEST,
                    COLLECTING_STORE_CHEST,
                    COLLECTING_RETURN -> collector.tick();
            case SCAN_CHEST_NEXT,
                    SCAN_CHEST_MOVE,
                    SCAN_CHEST_OPEN,
                    SCAN_CHEST_READ,
                    SCAN_CHEST_RETURN -> nearbyScanner.tick();
            case CRAFTING_PREPARE -> autoCraft.tickCraftingPrepare();
            case CRAFTING_TABLE_PLACE_WAIT -> autoCraft.tickCraftingTablePlaceWait();
            case CRAFTING_OPEN_TABLE -> autoCraft.tickCraftingOpenTable();
            case CRAFTING_FILL -> autoCraft.tickCraftingFill();
            case CRAFTING_TAKE -> autoCraft.tickCraftingTake();
            case CLOSING -> finishTask();
            case IDLE -> {}
        }
        if (isRunning()) {
            progressFormatter.updateProgressBar(false);
        }
    }

    // ---------- 商店导航与交易核心 ----------

    private void tickOpeningEntry() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu) {
            abort("商店入口未打开任何箱子窗口");
            return;
        }
        ShopServerProfile profile = store.getCurrentProfile();
        if (ctx.entryStepIndex < profile.entrySteps.size()) {
            ShopServerProfile.RecordedClickStep step = profile.entrySteps.get(ctx.entryStepIndex);
            int targetSlot = entryRecorder.resolveRecordedSlot(menu, step);
            if (targetSlot < 0) {
                abort("服务器菜单步骤 #" + (ctx.entryStepIndex + 1) + " 找不到目标槽位");
                return;
            }
            ctx.entryStepIndex++;
            ctx.beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
            sendClick(menu, targetSlot, step.button, ContainerInput.PICKUP);
            return;
        }
        ctx.state = State.LOCATING_ITEM;
        ctx.resetItemNavigation();
        tickLocatingItem();
    }

    private void tickLocatingItem() {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu) {
            abort("商店容器已意外关闭");
            return;
        }
        ShopAdapter adapter = currentAdapter();
        ShopScreenKind kind = classifyForNavigation(adapter, ctx.activeScreenTitle, menu);

        if (ctx.taskMode == TaskMode.SCAN_CATALOG) {
            tickCatalogScanStep(adapter, menu, kind);
            return;
        }

        TradeTarget target = ctx.currentTarget();
        if (target == null) {
            ctx.state = State.CLOSING;
            finishTask();
            return;
        }

        int inInv = ShopTaskContext.countMatchingInMenuPlayerSlots(menu, target);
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

        diagnostics.trace("locate target="
                + target.label
                + " buy="
                + target.buy
                + " title=\""
                + ctx.activeScreenTitle
                + "\" kind="
                + kind
                + " flip="
                + ctx.pageFlipCount);

        if (kind == ShopScreenKind.TRADE_WINDOW) {
            if (adapter.isTradingTarget(menu, target.sample, target.cachedHint)) {
                diagnostics.captureTradeWindowPrice(menu, ctx.activeScreenTitle);
                if (ctx.taskMode == TaskMode.PROBE_PRICE) {
                    ctx.tradedItemKinds++;
                    advanceToNextTarget();
                    return;
                }
                ctx.pendingTradeCheck = false;
                ctx.state = State.TRADING;
                tickTrading();
                return;
            }
            Optional<ShopClickStep> back = adapter.backClick(menu, kind);
            if (back.isEmpty()) {
                skipCurrentTarget("无法退出无关交易窗");
                return;
            }
            ctx.beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
            executeClickStep(menu, back.get());
            return;
        }

        if (kind == ShopScreenKind.QUICK_SELL_WINDOW) {
            if (target.buy) {
                skipCurrentTarget("当前窗口仅支持快速出售");
                return;
            }
            Optional<ShopClickStep> click =
                    adapter.findStartPageQuickSearchClick(menu, target.sample, true);
            if (click.isPresent()) {
                int before = ShopTaskContext.countMatchingInMenuPlayerSlots(menu, target);
                ctx.beginWait(
                        WaitKind.IN_PLACE_REFRESH, ShopTaskContext.SEARCH_NO_RESPONSE_TICKS);
                executeClickStep(menu, click.get());
                int after = ShopTaskContext.countMatchingInMenuPlayerSlots(menu, target);
                if (after < before) {
                    ctx.totalTradedCount += (before - after);
                }
                return;
            }
            advanceToNextTarget();
            return;
        }

        if (kind == ShopScreenKind.SHOP_PAGE) {
            Optional<ShopClickStep> direct =
                    adapter.findOpenTradeClick(menu, target.sample, target.cachedHint);
            if (direct.isPresent()) {
                ctx.pendingOpenTradeClick = true;
                ctx.beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
                executeClickStep(menu, direct.get());
                return;
            }
            if (!ctx.triedShopPageSearch) {
                ctx.triedShopPageSearch = true;
                if (!hasCustomPageOverride()) {
                    Optional<ShopClickStep> search =
                            adapter.findShopPageQuickSearchClick(menu, target.sample);
                    if (search.isPresent()) {
                        ctx.beginWait(
                                WaitKind.IN_PLACE_REFRESH, ShopTaskContext.SEARCH_NO_RESPONSE_TICKS);
                        executeClickStep(menu, search.get());
                        return;
                    }
                }
            }
            if (!ctx.directionInitialized) {
                ctx.directionInitialized = true;
                ctx.scanningBackward = shouldStartScanningBackward(target, ctx.activeScreenTitle);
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
            if (!ctx.triedStartPageSearch) {
                ctx.triedStartPageSearch = true;
                Optional<ShopClickStep> quick =
                        adapter.findStartPageQuickSearchClick(menu, target.sample, !target.buy);
                if (quick.isPresent()) {
                    ctx.beginWait(
                            WaitKind.OPEN_AND_CONTENT, ShopTaskContext.SEARCH_NO_RESPONSE_TICKS);
                    executeClickStep(menu, quick.get());
                    return;
                }
            }
            skipCurrentTarget(target.buy ? "商店未售卖或未开启首页检索" : "商店不收购或未开启首页检索");
            return;
        }

        if (diagnostics.isDebugTrace() || diagnostics.isInspectActive()) {
            diagnostics.dumpContainerSnapshot("UnknownScreen", menu, ctx.activeScreenTitle, false);
        }
        skipCurrentTarget("无法识别当前商店窗口类型");
    }

    private void tickCatalogScanStep(
            ShopAdapter adapter, AbstractContainerMenu menu, ShopScreenKind kind) {
        if (kind == ShopScreenKind.TRADE_WINDOW) {
            Optional<ShopClickStep> back = adapter.backClick(menu, kind);
            if (back.isPresent()) {
                ctx.beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
                executeClickStep(menu, back.get());
                return;
            }
            abort("目录扫描时无法退出交易窗");
            return;
        }
        if (kind != ShopScreenKind.SHOP_PAGE) {
            if (diagnostics.isDebugTrace() || diagnostics.isInspectActive()) {
                diagnostics.dumpContainerSnapshot(
                        "ScanUnexpectedScreen", menu, ctx.activeScreenTitle, false);
            }
            abort("目录扫描需要处于商品列表页，请先录制入口步骤");
            return;
        }
        diagnostics.captureCatalogDuringScan(menu, ctx.activeScreenTitle);
        ctx.scanVisitedPages.add(ShopTaskContext.shopPageFingerprint(menu));
        if (!ctx.directionInitialized) {
            ctx.directionInitialized = true;
            ctx.scanningBackward = false;
        }
        PageStepOutcome outcome = stepShopPagePagination(adapter, menu);
        if (outcome == PageStepOutcome.EXHAUSTED_FULL
                || outcome == PageStepOutcome.EXHAUSTED_BUDGET) {
            if (outcome == PageStepOutcome.EXHAUSTED_FULL) {
                ShopServerProfile profile = store.getCurrentProfile();
                String entrySig = ShopServerStore.buildEntrySignature(
                        profile, launcher.resolveEntryCommand(profile));
                store.markCatalogComplete(profile, entrySig);
            }
            ctx.state = State.CLOSING;
            finishTask();
        }
    }

    private PageStepOutcome stepShopPagePagination(ShopAdapter adapter, AbstractContainerMenu menu) {
        String fp = ShopTaskContext.shopPageFingerprint(menu);
        if (ctx.firstPageFingerprint == null) {
            ctx.firstPageFingerprint = fp;
        } else if (ctx.pageFlipCount > 0 && fp.equals(ctx.lastPageFingerprint)) {
            // 若服务端存在点击冷却导致翻页包被吞，先降速并重按一次；重试后仍停在原地才确认撞墙
            if (!ctx.retriedCurrentPageWall) {
                Optional<ShopClickStep> retryStep = ctx.scanningBackward
                        ? resolvePrevPageClick(adapter, menu)
                        : resolveNextPageClick(adapter, menu);
                if (retryStep.isPresent()) {
                    bumpAdaptiveCooldown();
                    if (Tasks.getTick() - ctx.lastClickTick < ctx.adaptiveMinClickTicks) {
                        diagnostics.trace("page unchanged after flip, cooling down to "
                                + ctx.adaptiveMinClickTicks
                                + "t before retry");
                        return PageStepOutcome.WAITING_NEXT;
                    }
                    ctx.retriedCurrentPageWall = true;
                    diagnostics.trace("page unchanged after flip, retry with cooldown="
                            + ctx.adaptiveMinClickTicks
                            + "t step="
                            + retryStep.get().description());
                    ctx.beginWait(
                            WaitKind.IN_PLACE_REFRESH, ShopTaskContext.SEARCH_NO_RESPONSE_TICKS);
                    executeClickStep(menu, retryStep.get());
                    return PageStepOutcome.WAITING_NEXT;
                }
            }
            // 当前方向确实撞墙停在原地：若尚未掉头过，自动转向反方向扫描（如初始打开在末页时往回翻）
            if (!ctx.reversedFromEnd) {
                Optional<ShopClickStep> opposite = ctx.scanningBackward
                        ? resolveNextPageClick(adapter, menu)
                        : resolvePrevPageClick(adapter, menu);
                if (opposite.isPresent() && ctx.pageFlipCount < effectiveScanBudget()) {
                    ctx.reversedFromEnd = true;
                    ctx.retriedCurrentPageWall = false;
                    ctx.scanningBackward = !ctx.scanningBackward;
                    ctx.lastPageFingerprint = fp;
                    ctx.pageFlipCount++;
                    diagnostics.trace("hit page wall -> reverse to "
                            + (ctx.scanningBackward ? "prev" : "next")
                            + " flip="
                            + ctx.pageFlipCount);
                    ctx.beginWait(
                            WaitKind.IN_PLACE_REFRESH, ShopTaskContext.SEARCH_NO_RESPONSE_TICKS);
                    executeClickStep(menu, opposite.get());
                    return PageStepOutcome.WAITING_NEXT;
                }
            }
            diagnostics.trace("page wall repeated at flip=" + ctx.pageFlipCount);
            return PageStepOutcome.EXHAUSTED_FULL;
        } else {
            ctx.retriedCurrentPageWall = false;
            if (!ctx.reversedFromEnd
                    && ctx.pageFlipCount > 1
                    && fp.equals(ctx.firstPageFingerprint)) {
                diagnostics.trace("wrapped full cycle at flip=" + ctx.pageFlipCount);
                return PageStepOutcome.EXHAUSTED_FULL;
            }
        }
        ctx.lastPageFingerprint = fp;

        if (ctx.pageFlipCount < effectiveScanBudget()) {
            Optional<ShopClickStep> step = ctx.scanningBackward
                    ? resolvePrevPageClick(adapter, menu)
                    : resolveNextPageClick(adapter, menu);
            if (step.isPresent()) {
                ctx.pageFlipCount++;
                diagnostics.trace("flip("
                        + (ctx.scanningBackward ? "prev" : "next")
                        + ") -> pageFlipCount="
                        + ctx.pageFlipCount
                        + " step="
                        + step.get().description());
                ctx.beginWait(WaitKind.IN_PLACE_REFRESH, ShopTaskContext.SEARCH_NO_RESPONSE_TICKS);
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
            String entrySig = ShopServerStore.buildEntrySignature(
                    profile, launcher.resolveEntryCommand(profile));
            store.markCatalogComplete(profile, entrySig);
        }
        String cleanTitle = ShopItemMatcher.stripColor(ctx.activeScreenTitle).trim();
        String reason = "已扫描 "
                + (ctx.pageFlipCount + 1)
                + " 页未找到"
                + (cleanTitle.isEmpty() ? "" : "，末页: " + cleanTitle);
        if (ctx.currentTargetIndex + 1 < ctx.tradeQueue.size()) {
            Optional<ShopClickStep> back = adapter.backClick(menu, ShopScreenKind.SHOP_PAGE);
            if (back.isPresent()) {
                skipCurrentTarget(reason);
                ctx.beginWait(WaitKind.OPEN_AND_CONTENT, ShopTaskContext.SEARCH_NO_RESPONSE_TICKS);
                executeClickStep(menu, back.get());
                return;
            }
        }
        skipCurrentTarget(reason);
    }

    private void tickTrading() {
        TradeTarget target = ctx.currentTarget();
        if (target == null) {
            ctx.state = State.CLOSING;
            finishTask();
            return;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu == mc.player.inventoryMenu) {
            abort("交易窗口已断开");
            return;
        }

        int actualInInv = ShopTaskContext.countMatchingInMenuPlayerSlots(menu, target);
        if (ctx.pendingTradeCheck) {
            ctx.pendingTradeCheck = false;
            int delta = target.buy
                    ? (actualInInv - ctx.invCountBeforeTrade)
                    : (ctx.invCountBeforeTrade - actualInInv);
            if (delta > 0) {
                ctx.retriedTradeClick = false;
                ctx.totalTradedCount += delta;
                if (target.buy) {
                    target.batchBoughtCount += delta;
                }
                target.remainingTarget = (target.fillInventory && ctx.lastTradeWasBuyAll)
                        ? 0
                        : Math.max(0, target.remainingTarget - delta);
                ctx.lastTradeWasBuyAll = false;
                if (!ctx.currentKindTradedAny) {
                    ctx.currentKindTradedAny = true;
                    ctx.tradedItemKinds++;
                }
            } else if (!ctx.retriedTradeClick) {
                ctx.retriedTradeClick = true;
                ctx.lastTradeWasBuyAll = false;
                bumpAdaptiveCooldown();
                diagnostics.trace("trade click delta=0, retry with cooldown="
                        + ctx.adaptiveMinClickTicks
                        + "t");
                if (Tasks.getTick() - ctx.lastClickTick < ctx.adaptiveMinClickTicks) {
                    return;
                }
            } else {
                ctx.lastTradeWasBuyAll = false;
                skipCurrentTarget(ctx.currentKindTradedAny
                        ? null
                        : (target.buy
                                ? "服务端拒绝继续购买（可能余额不足、背包已满或该物品仅收购）"
                                : "服务端拒绝继续出售（可能已达限额或商店仅买）"));
                return;
            }
        }

        ShopAdapter adapter = currentAdapter();
        ShopScreenKind kind = classifyForNavigation(adapter, ctx.activeScreenTitle, menu);
        diagnostics.trace("trade target="
                + target.label
                + " buy="
                + target.buy
                + " title=\""
                + ctx.activeScreenTitle
                + "\" kind="
                + kind
                + " inv="
                + actualInInv);
        if (kind != ShopScreenKind.TRADE_WINDOW) {
            ctx.state = State.LOCATING_ITEM;
            tickLocatingItem();
            return;
        }

        int freeBuyCap = target.buy
                ? ShopTaskContext.countFreeBuyCapacityInMenuPlayerSlots(menu, target)
                : 0;
        if (target.buy && freeBuyCap <= 0) {
            if (packer.tryBeginShulkerPacking(target)) {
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

        boolean allowBuyAll =
                target.buy && (target.fillInventory || target.remainingTarget > freeBuyCap);
        Optional<ShopClickStep> step = target.buy
                ? adapter.planBuyClick(menu, stepAmount, freeBuyCap, allowBuyAll)
                : adapter.planSellClick(menu, stepAmount, actualInInv);
        if (step.isEmpty()) {
            if (diagnostics.isDebugTrace() || diagnostics.isInspectActive()) {
                diagnostics.dumpContainerSnapshot("NoTradeStep", menu, ctx.activeScreenTitle, false);
            }
            skipCurrentTarget(ctx.currentKindTradedAny
                    ? null
                    : (target.buy ? "该物品禁止购买或无可匹配数量档位" : "该物品禁止出售或无可匹配数量档位"));
            return;
        }

        ctx.lastTradeWasBuyAll = target.buy && allowBuyAll && step.get().slotIndex() == 39;
        ctx.invCountBeforeTrade = actualInInv;
        ctx.pendingTradeCheck = true;
        ctx.beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
        executeClickStep(menu, step.get());
    }

    private void onWaitTimeout() {
        WaitKind expired = ctx.waitKind;
        ctx.waitKind = WaitKind.NONE;
        if (ctx.state == State.OPENING_ENTRY) {
            abort("等待商店入口打开超时，请检查入口命令或录制步骤");
            return;
        }
        if (ctx.state == State.TRADING && ctx.pendingTradeCheck) {
            ctx.pendingTradeCheck = false;
            AbstractContainerMenu menu = mc.player.containerMenu;
            TradeTarget target = ctx.currentTarget();
            int after = target != null && menu != null
                    ? ShopTaskContext.countMatchingInMenuPlayerSlots(menu, target)
                    : 0;
            int delta = target == null
                    ? 0
                    : (target.buy
                            ? (after - ctx.invCountBeforeTrade)
                            : (ctx.invCountBeforeTrade - after));
            if (delta > 0 && target != null) {
                ctx.retriedTradeClick = false;
                ctx.totalTradedCount += delta;
                if (target.buy) {
                    target.batchBoughtCount += delta;
                }
                target.remainingTarget = (target.fillInventory && ctx.lastTradeWasBuyAll)
                        ? 0
                        : Math.max(0, target.remainingTarget - delta);
                ctx.lastTradeWasBuyAll = false;
                if (!ctx.currentKindTradedAny) {
                    ctx.currentKindTradedAny = true;
                    ctx.tradedItemKinds++;
                }
                tickTrading();
            } else if (!ctx.retriedTradeClick) {
                ctx.retriedTradeClick = true;
                ctx.lastTradeWasBuyAll = false;
                bumpAdaptiveCooldown();
                diagnostics.trace("trade click timed out (delta=0), retry with cooldown="
                        + ctx.adaptiveMinClickTicks
                        + "t");
            } else {
                String fallback = (target != null && target.buy)
                        ? "购买无响应或被服务端拦截"
                        : "出售无响应或被服务端拦截";
                skipCurrentTarget(ctx.currentKindTradedAny ? null : fallback);
            }
            return;
        }
        if (ctx.state == State.LOCATING_ITEM
                && expired == WaitKind.OPEN_AND_CONTENT
                && !ctx.sawOpenScreenInWait) {
            if (ctx.pendingOpenTradeClick) {
                ctx.pendingOpenTradeClick = false;
                if (!ctx.retriedOpenTradeClick) {
                    ctx.retriedOpenTradeClick = true;
                    bumpAdaptiveCooldown();
                    diagnostics.trace("open trade click timed out, retry with cooldown="
                            + ctx.adaptiveMinClickTicks
                            + "t");
                    return;
                }
                skipCurrentTarget("点击商品打开交易窗无响应");
                return;
            }
            skipCurrentTarget("没有商店收购或售卖该物品，或未开启检索跳转");
            return;
        }
        if (ctx.state == State.LOCATING_ITEM && expired == WaitKind.IN_PLACE_REFRESH) {
            tickLocatingItem();
            return;
        }
        if (ctx.state == State.EXTRACTING_TAKE) {
            abort("打开材料潜影盒超时");
            return;
        }
        if (ctx.state == State.PACKING_DEPOSIT) {
            abort("打开潜影盒存入物品超时");
            return;
        }
        if (ctx.state == State.COLLECTING_OPEN_CHEST) {
            collector.onWaitTimeout();
            return;
        }
        if (ctx.state == State.SCAN_CHEST_OPEN) {
            nearbyScanner.onWaitTimeout();
            return;
        }
        if (ctx.state == State.CRAFTING_OPEN_TABLE) {
            autoCraft.onOpenTableTimeout();
            return;
        }
        abort("等待服务端响应超时");
    }

    private void advanceToNextTarget() {
        ctx.currentTargetIndex++;
        ctx.resetItemNavigation();
        if (ctx.currentTargetIndex >= ctx.tradeQueue.size()) {
            onCurrentTradeQueueCompleted();
            return;
        }
        ctx.state = State.LOCATING_ITEM;
        AbstractContainerMenu menu = mc.player.containerMenu;
        ShopAdapter adapter = currentAdapter();
        ShopScreenKind kind = adapter.classify(ctx.activeScreenTitle, menu);
        if (kind == ShopScreenKind.TRADE_WINDOW) {
            Optional<ShopClickStep> back = adapter.backClick(menu, kind);
            if (back.isPresent()) {
                ctx.beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
                executeClickStep(menu, back.get());
            }
        }
    }

    private void onCurrentTradeQueueCompleted() {
        if (ctx.runningDirectBeforeCraft && ctx.nextCraftChunkIndex < ctx.craftChunks.size()) {
            ctx.runningDirectBeforeCraft = false;
            if (module.autoPackShulker.get()
                    && ctx.hasAnyPackableBatchBought()
                    && ctx.countEmptyLocalInventorySlots() < 4) {
                ctx.pendingCraftChunkLoadOnResume = true;
                packer.beginShulkerPackingNow();
                return;
            }
            transitionToCraftChunk(ctx.nextCraftChunkIndex);
            return;
        }
        if (ctx.activeCraftChunkIndex >= 0 && ctx.activeCraftChunkIndex < ctx.craftChunks.size()) {
            ctx.closeSilentContainerIfOpen();
            ctx.state = State.CRAFTING_PREPARE;
            ctx.craftStepIndex = 0;
            ctx.remainingStepCrafts = -1;
            ctx.craftCooldownUntilTick = Tasks.getTick() + 3;
            ctx.skipThreeByThreeSteps = false;
            return;
        }
        ctx.state = State.CLOSING;
        finishTask();
    }

    private void transitionToCraftChunk(int chunkIdx) {
        launcher.loadCraftChunkIntoQueue(chunkIdx);
        ctx.activeCraftChunkIndex = chunkIdx;
        ctx.nextCraftChunkIndex = chunkIdx + 1;
        if (!ctx.extractQueue.isEmpty()) {
            ctx.closeSilentContainerIfOpen();
            ctx.pendingLaunchShopAfterExtract = !ctx.tradeQueue.isEmpty();
            ctx.pendingOpenCraftAfterExtract = ctx.tradeQueue.isEmpty();
            ctx.state = State.EXTRACTING_PLACE;
            ctx.extractCooldownUntilTick = Tasks.getTick() + 1;
            return;
        }
        if (ctx.tradeQueue.isEmpty()) {
            ctx.closeSilentContainerIfOpen();
            ctx.state = State.CRAFTING_PREPARE;
            ctx.craftStepIndex = 0;
            ctx.remainingStepCrafts = -1;
            ctx.craftCooldownUntilTick = Tasks.getTick() + 2;
            ctx.skipThreeByThreeSteps = false;
            return;
        }
        if (mc.player.containerMenu == mc.player.inventoryMenu) {
            launcher.launchCurrentTradeQueueIntoShop();
            return;
        }
        ctx.state = State.LOCATING_ITEM;
        AbstractContainerMenu menu = mc.player.containerMenu;
        ShopAdapter adapter = currentAdapter();
        ShopScreenKind kind = adapter.classify(ctx.activeScreenTitle, menu);
        if (kind == ShopScreenKind.TRADE_WINDOW) {
            Optional<ShopClickStep> back = adapter.backClick(menu, kind);
            if (back.isPresent()) {
                ctx.beginWait(WaitKind.OPEN_AND_CONTENT, module.responseTimeoutTicks.get());
                executeClickStep(menu, back.get());
            }
        }
    }

    private void skipCurrentTarget(String reason) {
        TradeTarget target = ctx.currentTarget();
        if (target != null && reason != null && !reason.isBlank()) {
            ctx.skippedLabels.add(target.label + "（" + reason + "）");
        }
        advanceToNextTarget();
    }

    private void finishTask() {
        progressFormatter.clearProgressBar();
        ctx.closeSilentContainerIfOpen();
        if (ctx.taskMode == TaskMode.BUY
                && !ctx.collectFinalDone
                && ctx.isBaritoneShulkerCollectEnabled()
                && ctx.activeShulkerPos != null
                && ShulkerBoxUtils.isShulkerBlockAt(mc, ctx.activeShulkerPos)) {
            BlockPos lastBoxPos = ctx.activeShulkerPos;
            ctx.activeShulkerPos = null;
            ctx.collectFinalDone = true;
            collector.beginBaritoneCollect(lastBoxPos, true);
            progressFormatter.updateProgressBar(true);
            return;
        }
        if (ctx.taskMode == TaskMode.SCAN_NEARBY_CHESTS) {
            Map<String, Integer> resultCounts = new LinkedHashMap<>(ctx.nearbyScannedCounts);
            int scannedContainers = ctx.nearbyScanContainerCount;
            BiConsumer<Map<String, Integer>, Integer> doneCb = ctx.nearbyScanCallback;
            Debug.chat("§a[ShopHelper] 周围容器扫描完成：共检查 §f"
                    + scannedContainers
                    + "§a 个容器，统计到 §f"
                    + resultCounts.size()
                    + "§a 种 / §e"
                    + ctx.nearbyScanItemCount
                    + "§a 个已有物品");
            ctx.resetTaskState(host);
            if (doneCb != null) {
                doneCb.accept(resultCounts, scannedContainers);
            }
            return;
        }
        Runnable callback = ctx.scanCompleteCallback;
        if (ctx.taskMode == TaskMode.PROBE_PRICE) {
            if (ctx.tradeQueue.size() <= 1) {
                TradeTarget probed = ctx.tradeQueue.isEmpty() ? null : ctx.tradeQueue.get(0);
                ShopServerProfile.CachedShopItem cached = probed == null
                        ? null
                        : store.getCurrentProfile()
                                .catalog
                                .get(probed.cachedHint != null
                                        ? probed.cachedHint.cacheKey
                                        : ShopItemMatcher.toCacheKey(probed.sample));
                if (cached != null) {
                    Debug.chat("§a[ShopHelper] 已获取「"
                            + cached.displayName
                            + "」价格：买 §e$"
                            + ShopItemMatcher.formatPrice(cached.buyPrice)
                            + " §a/ 卖 §6$"
                            + ShopItemMatcher.formatPrice(cached.sellPrice));
                }
            } else {
                StringBuilder msg = new StringBuilder("§a[ShopHelper] 一键查价完成：已获取 §f")
                        .append(ctx.tradedItemKinds)
                        .append("§a / ")
                        .append(ctx.tradeQueue.size())
                        .append(" 项价格");
                if (!ctx.skippedLabels.isEmpty()) {
                    msg.append("；跳过 ")
                            .append(ctx.skippedLabels.size())
                            .append(" 项: ")
                            .append(String.join("、", ctx.skippedLabels));
                }
                Debug.chat(msg.toString());
            }
        } else if (ctx.taskMode == TaskMode.SCAN_CATALOG) {
            ShopServerProfile profile = store.getCurrentProfile();
            Debug.chat("§a[ShopHelper] 商店目录全扫完成：共扫描 §f"
                    + ctx.scanVisitedPages.size()
                    + "§a 页，当前服务器累计缓存 §f"
                    + profile.catalog.size()
                    + "§a 项"
                    + (profile.catalogComplete ? "（已完整）" : ""));
        } else {
            String actionLabel = ctx.taskMode == TaskMode.BUY ? "快捷购买完成：共购入 " : "快捷出售完成：共售出 ";
            StringBuilder msg = new StringBuilder("§a[ShopHelper] ")
                    .append(actionLabel)
                    .append(ctx.tradedItemKinds)
                    .append(" 种 / ")
                    .append(ctx.totalTradedCount)
                    .append(" 个");
            if (ctx.totalExtractedCount > 0) {
                msg.append("，从潜影盒取出 ").append(ctx.totalExtractedCount).append(" 个");
            }
            if (ctx.totalCraftedOutputs > 0) {
                msg.append("，自动合成 ").append(ctx.totalCraftedOutputs).append(" 个");
            }
            if (ctx.totalShulkersCollected > 0) {
                msg.append("，回收 ").append(ctx.totalShulkersCollected).append(" 个潜影盒");
                if (ctx.totalShulkersStoredInChest > 0) {
                    msg.append("（").append(ctx.totalShulkersStoredInChest).append(" 个已存箱）");
                }
            }
            if (!ctx.skippedLabels.isEmpty()) {
                msg.append("；跳过 ")
                        .append(ctx.skippedLabels.size())
                        .append(" 项: ")
                        .append(String.join("、", ctx.skippedLabels));
            }
            Debug.chat(msg.toString());
        }
        ctx.resetTaskState(host);
        if (callback != null) {
            callback.run();
        }
    }

    private void abort(String message) {
        progressFormatter.clearProgressBar();
        ctx.closeSilentContainerIfOpen();
        Debug.chat("§c[ShopHelper] " + message);
        ctx.resetTaskState(host);
    }

    private void bumpAdaptiveCooldown() {
        ctx.adaptiveMinClickTicks =
                Math.max(ctx.adaptiveMinClickTicks, ShopTaskContext.COOLDOWN_BACKOFF_TICKS);
        serverCooldowns.put(store.currentServerKey(), ctx.adaptiveMinClickTicks);
    }

    private int effectiveScanBudget() {
        if (ctx.taskMode == TaskMode.SCAN_CATALOG) {
            return Math.max(module.maxScanPages.get() * 2, 100);
        }
        int base = module.maxScanPages.get();
        return ctx.reversedFromEnd ? base * 2 : base;
    }

    private boolean hasCustomPageOverride() {
        return module.prevPageSlot.get() >= 0 || module.nextPageSlot.get() >= 0;
    }

    private ShopScreenKind classifyForNavigation(
            ShopAdapter adapter, String rawTitle, AbstractContainerMenu menu) {
        ShopScreenKind kind = adapter.classify(rawTitle, menu);
        if (kind == ShopScreenKind.START_PAGE
                && hasCustomPageOverride()
                && !diagnostics.isActiveScreenVanillaContainer()
                && !ShopDiagnostics.isVanillaContainerTitle(null, rawTitle)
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

    private Optional<ShopClickStep> resolvePrevPageClick(
            ShopAdapter adapter, AbstractContainerMenu menu) {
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

    private Optional<ShopClickStep> resolveNextPageClick(
            ShopAdapter adapter, AbstractContainerMenu menu) {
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
        ShopServerStore.TitlePageInfo cachedInfo =
                ShopServerStore.parseTitlePageInfo(cached.shopTitle);
        if (current == null || cachedInfo == null) {
            return false;
        }
        if (!current.prefix().equals(cachedInfo.prefix())) {
            return false;
        }
        if (cachedInfo.page() < current.page()) {
            diagnostics.trace("cache hint: current page="
                    + current.page()
                    + " target page="
                    + cachedInfo.page()
                    + " -> start backward");
            return true;
        }
        return false;
    }

    private void sendClick(
            AbstractContainerMenu menu, int slotIndex, int button, ContainerInput inputType) {
        if (mc.gameMode != null && mc.player != null) {
            ctx.lastClickTick = Tasks.getTick();
            mc.gameMode.handleContainerInput(
                    menu.containerId, slotIndex, button, inputType, mc.player);
        }
    }

    private void executeClickStep(AbstractContainerMenu menu, ShopClickStep step) {
        diagnostics.trace("click slot="
                + step.slotIndex()
                + " btn="
                + step.button()
                + " ("
                + step.description()
                + ")");
        sendClick(menu, step.slotIndex(), step.button(), step.inputType());
    }

    public static String normalizeCommand(String raw) {
        return ShopEntryRecorder.normalizeCommand(raw);
    }

    public int countMatchingInLocalInventory(
            ItemStack sample, @Nullable ShopServerProfile.CachedShopItem cachedHint) {
        return ctx.countMatchingInLocalInventory(sample, cachedHint);
    }

    public int countFreeBuyCapacityInLocalInventory(
            ItemStack sample, @Nullable ShopServerProfile.CachedShopItem cachedHint) {
        return ctx.countFreeBuyCapacityInLocalInventory(sample, cachedHint);
    }

    public static boolean isVanillaContainerTitle(
            @Nullable Component title, @Nullable String rawTitle) {
        return ShopDiagnostics.isVanillaContainerTitle(title, rawTitle);
    }
}
