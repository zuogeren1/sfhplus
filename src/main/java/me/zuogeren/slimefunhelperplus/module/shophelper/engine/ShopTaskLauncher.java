package me.zuogeren.slimefunhelperplus.module.shophelper.engine;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import me.matl114.managers.Tasks;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.shophelper.QuickSellMode;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerProfile;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerStore;
import me.zuogeren.slimefunhelperplus.module.shophelper.SilentShopEngine.BuyRequest;
import me.zuogeren.slimefunhelperplus.module.shophelper.SilentShopEngine.ExtractRequest;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopMaterialStock;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipePlanner;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopTaskContext.State;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopTaskContext.TaskMode;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopTaskContext.TradeTarget;
import me.zuogeren.slimefunhelperplus.module.shophelper.engine.ShopTaskContext.WaitKind;
import me.zuogeren.slimefunhelperplus.util.BaritoneContainerHelper;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import me.zuogeren.slimefunhelperplus.util.craft.CraftRecipeDef;
import me.zuogeren.slimefunhelperplus.util.craft.CraftingRecipeIndex;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 静默任务启动编排器：负责前置校验、目标收集、完整目录跳过、分批合成规划与重入商店队列装载。
 */
public final class ShopTaskLauncher {
    private final ShopTaskContext ctx;
    private final ShopTaskContext.ShopEngineHost host;
    private final ShopEntryRecorder entryRecorder;
    private final ShopProgressFormatter progressFormatter;
    private final Map<String, Integer> serverCooldowns;

    public ShopTaskLauncher(
            ShopTaskContext ctx,
            ShopTaskContext.ShopEngineHost host,
            ShopEntryRecorder entryRecorder,
            ShopProgressFormatter progressFormatter,
            Map<String, Integer> serverCooldowns) {
        this.ctx = ctx;
        this.host = host;
        this.entryRecorder = entryRecorder;
        this.progressFormatter = progressFormatter;
        this.serverCooldowns = serverCooldowns;
    }

    public boolean startQuickSell(QuickSellMode mode) {
        if (!canStartSilentTask()) {
            return false;
        }
        List<TradeTarget> targets = collectSellTargets(mode);
        if (targets.isEmpty()) {
            Debug.chat("§e[ShopHelper] 背包中没有符合条件（"
                    + ShopProgressFormatter.modeLabel(mode)
                    + "）的待售物品");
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
        int owned = ctx.countMatchingInLocalInventory(sample, cachedHint);
        if (owned <= 0) {
            Debug.chat("§e[ShopHelper] 背包中没有「" + ShopItemMatcher.displayLabel(sample) + "」");
            return false;
        }
        int targetCount = amount <= 0 ? owned : Math.min(amount, owned);
        return launchTradeQueue(
                TaskMode.SELL, List.of(new TradeTarget(false, false, sample, cachedHint, targetCount)));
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
            resolvedHint = ctx.store.getCurrentProfile().catalog.get(ShopItemMatcher.toCacheKey(sample));
        }
        int freeCap = ctx.countFreeBuyCapacityInLocalInventory(sample, resolvedHint);
        if (freeCap <= 0) {
            Debug.chat("§e[ShopHelper] 背包已无空闲格位可购买「" + ShopItemMatcher.displayLabel(sample) + "」");
            return false;
        }
        return launchTradeQueue(
                TaskMode.BUY, List.of(new TradeTarget(true, false, sample, resolvedHint, amount)));
    }

    public boolean startQuickBuyFillInventory(
            ItemStack sample, @Nullable ShopServerProfile.CachedShopItem cachedHint) {
        if (!canStartSilentTask() || sample == null || sample.isEmpty()) {
            return false;
        }
        ShopServerProfile.CachedShopItem resolvedHint = cachedHint;
        if (resolvedHint == null) {
            resolvedHint = ctx.store.getCurrentProfile().catalog.get(ShopItemMatcher.toCacheKey(sample));
        }
        int freeCap = ctx.countFreeBuyCapacityInLocalInventory(sample, resolvedHint);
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
        ShopServerProfile profile = ctx.store.getCurrentProfile();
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
            if (ctx.countFreeBuyCapacityInLocalInventory(req.sample(), resolvedHint) > 0) {
                anyHasInitialSpace = true;
            }
            targets.add(new TradeTarget(true, false, req.sample(), resolvedHint, req.amount()));
        }
        if (targets.isEmpty()) {
            Debug.chat("§e[ShopHelper] 没有有效的购买项目（数量须大于 0）");
            return false;
        }
        if (!anyHasInitialSpace) {
            Debug.chat(ctx.module.autoPackShulker.get()
                    ? "§e[ShopHelper] 背包至少需要留出 1 个空位用于接收购买的物品"
                    : "§e[ShopHelper] 背包已无空闲格位接收购买的物品，请清理背包或开启「空潜影盒暂存」");
            return false;
        }
        return launchTradeQueue(TaskMode.BUY, targets);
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
        ShopServerProfile profile = ctx.store.getCurrentProfile();
        List<ShopRecipePlanner.CraftPlan> blueprintChunks = List.of();
        if (craftOrders != null && !craftOrders.isEmpty()) {
            List<CraftRecipeDef> recipes = CraftingRecipeIndex.collectCraftingRecipes(ctx.mc);
            ShopRecipePlanner planner = new ShopRecipePlanner(profile, recipes);
            int chunkSlotLimit = ctx.module.autoPackShulker.get()
                    ? Math.max(4, ctx.countEmptyLocalInventorySlots() - 3)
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
            int initialCraftCap = ShulkerBoxUtils.countEmptyShulkerBoxes(ctx.mc) == 0 ? 1 : 0;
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

            ctx.resetTaskState(host);
            ctx.taskMode = TaskMode.BUY;
            ctx.silentInterceptEnabled = ctx.module.silentMode.get();
            ctx.craftChunks.addAll(allChunks);
            ctx.shulkerPrepReserved.putAll(initialPrepReserved);
            ctx.runningShulkerPrepBeforeDirect = true;
            ctx.deferredDirectExtracts.addAll(effectiveDirectExtracts);
            ctx.deferredDirectBuys.addAll(effectiveDirectBuys);
            ctx.activeCraftChunkIndex = 0;
            ctx.nextCraftChunkIndex = 1;
            ctx.enqueueExtracts(prepExtracts);
            if (!prepBuys.isEmpty() && !populateTradeQueueForBuyRequests(prepBuys)) {
                ctx.resetTaskState(host);
                return false;
            }
            if (!ctx.extractQueue.isEmpty()) {
                ctx.pendingLaunchShopAfterExtract = !ctx.tradeQueue.isEmpty();
                ctx.pendingOpenCraftAfterExtract = ctx.tradeQueue.isEmpty();
                ctx.state = State.EXTRACTING_PLACE;
                ctx.extractCooldownUntilTick = Tasks.getTick() + 1;
                progressFormatter.updateProgressBar(true);
                return true;
            }
            if (!ctx.tradeQueue.isEmpty()) {
                launchCurrentTradeQueueIntoShop();
                progressFormatter.updateProgressBar(true);
                return true;
            }
            ctx.state = State.CRAFTING_PREPARE;
            ctx.craftCooldownUntilTick = Tasks.getTick() + 1;
            progressFormatter.updateProgressBar(true);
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
            ctx.resetTaskState(host);
            ctx.taskMode = TaskMode.BUY;
            ctx.silentInterceptEnabled = ctx.module.silentMode.get();
            ctx.craftChunks.addAll(allChunks);
            ctx.runningDirectBeforeCraft = false;
            ctx.activeCraftChunkIndex = 0;
            ctx.nextCraftChunkIndex = 1;
            ctx.state = State.CRAFTING_PREPARE;
            ctx.craftCooldownUntilTick = Tasks.getTick() + 1;
            progressFormatter.updateProgressBar(true);
            return true;
        }

        if (!initialExtracts.isEmpty()) {
            ctx.resetTaskState(host);
            ctx.taskMode = TaskMode.BUY;
            ctx.silentInterceptEnabled = ctx.module.silentMode.get();
            ctx.enqueueExtracts(initialExtracts);
            if (!initialBuys.isEmpty() && !populateTradeQueueForBuyRequests(initialBuys)) {
                ctx.resetTaskState(host);
                return false;
            }
            ctx.craftChunks.addAll(allChunks);
            ctx.shulkerPrepReserved.putAll(initialPrepReserved);
            ctx.runningDirectBeforeCraft = directFirst && !allChunks.isEmpty();
            ctx.nextCraftChunkIndex = (directFirst || allChunks.isEmpty()) ? 0 : 1;
            ctx.activeCraftChunkIndex = (!directFirst && !allChunks.isEmpty()) ? 0 : -1;
            ctx.pendingLaunchShopAfterExtract = !ctx.tradeQueue.isEmpty();
            ctx.pendingOpenCraftAfterExtract =
                    ctx.tradeQueue.isEmpty() && ctx.activeCraftChunkIndex >= 0;
            ctx.state = State.EXTRACTING_PLACE;
            ctx.extractCooldownUntilTick = Tasks.getTick() + 1;
            progressFormatter.updateProgressBar(true);
            return true;
        }

        if (!startBatchBuy(initialBuys)) {
            return false;
        }
        ctx.craftChunks.addAll(allChunks);
        ctx.shulkerPrepReserved.putAll(initialPrepReserved);
        ctx.runningDirectBeforeCraft = directFirst && !allChunks.isEmpty();
        ctx.nextCraftChunkIndex = (directFirst || allChunks.isEmpty()) ? 0 : 1;
        ctx.activeCraftChunkIndex = (!directFirst && !allChunks.isEmpty()) ? 0 : -1;
        return true;
    }

    public boolean startPriceProbe(
            ItemStack sample,
            @Nullable ShopServerProfile.CachedShopItem cachedHint,
            @Nullable Runnable onComplete) {
        if (!canStartSilentTask() || sample == null || sample.isEmpty()) {
            return false;
        }
        ShopServerProfile.CachedShopItem resolvedHint = cachedHint;
        if (resolvedHint == null) {
            resolvedHint = ctx.store.getCurrentProfile().catalog.get(ShopItemMatcher.toCacheKey(sample));
        }
        if (!launchTradeQueue(
                TaskMode.PROBE_PRICE, List.of(new TradeTarget(true, false, sample, resolvedHint, 1)))) {
            return false;
        }
        ctx.scanCompleteCallback = onComplete;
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
        ShopServerProfile profile = ctx.store.getCurrentProfile();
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
        ctx.scanCompleteCallback = onComplete;
        Debug.chat("§b[ShopHelper] 开始一键静默查价（共 " + targets.size() + " 项）...");
        return true;
    }

    public boolean startFullCatalogScan(@Nullable Runnable onComplete) {
        if (!canStartSilentTask()) {
            return false;
        }
        ShopServerProfile profile = ctx.store.getCurrentProfile();
        String cmd = resolveEntryCommand(profile);
        if (cmd.isBlank()) {
            Debug.chat("§c[ShopHelper] 未配置商店入口命令，请设置默认入口或使用 !!shophelper entry /shop");
            return false;
        }
        ctx.resetTaskState(host);
        ctx.taskMode = TaskMode.SCAN_CATALOG;
        ctx.scanCompleteCallback = onComplete;
        ctx.adaptiveMinClickTicks = serverCooldowns.getOrDefault(ctx.store.currentServerKey(), 0);
        ctx.silentInterceptEnabled = ctx.module.silentMode.get();
        ctx.state = State.OPENING_ENTRY;
        Debug.chat("§b[ShopHelper] 开始"
                + (ctx.silentInterceptEnabled ? "静默" : "可视")
                + "扫描商店完整目录...");
        ctx.beginWait(WaitKind.OPEN_AND_CONTENT, ctx.module.responseTimeoutTicks.get());
        sendCommand(cmd);
        progressFormatter.updateProgressBar(true);
        return true;
    }

    public boolean startScanNearbyContainers(
            int radius, @Nullable BiConsumer<Map<String, Integer>, Integer> onComplete) {
        if (!canStartSilentTask()) {
            return false;
        }
        BlockPos origin = ctx.mc.player.blockPosition();
        List<BlockPos> containers =
                BaritoneContainerHelper.findAllOpenableContainers(ctx.mc, origin, radius);
        if (containers.isEmpty()) {
            Debug.chat("§e[ShopHelper] 周围 " + radius + " 格内未找到可打开的箱子、木桶或潜影盒");
            if (onComplete != null) {
                onComplete.accept(Map.of(), 0);
            }
            return true;
        }
        ctx.resetTaskState(host);
        ctx.taskMode = TaskMode.SCAN_NEARBY_CHESTS;
        ctx.silentInterceptEnabled = ctx.module.silentMode.get();
        ctx.collectReturnPos = origin;
        ctx.nearbyScanQueue.addAll(containers);
        ctx.nearbyScanCallback = onComplete;
        ctx.state = State.SCAN_CHEST_NEXT;
        Debug.chat("§b[ShopHelper] 开始扫描周围 " + radius + " 格内 " + containers.size() + " 个容器...");
        progressFormatter.updateProgressBar(true);
        return true;
    }

    public boolean populateTradeQueueForBuyRequests(List<BuyRequest> requests) {
        ShopServerProfile profile = ctx.store.getCurrentProfile();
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
            ctx.tradeQueue.add(new TradeTarget(true, false, req.sample(), hint, req.amount()));
        }
        return !ctx.tradeQueue.isEmpty();
    }

    public void launchCurrentTradeQueueIntoShop() {
        String cmd = resolveEntryCommand(ctx.store.getCurrentProfile());
        if (cmd.isBlank()) {
            host.abort("恢复商店购买失败：未配置入口命令");
            return;
        }
        ctx.entryStepIndex = 0;
        ctx.resetItemNavigation();
        ctx.state = State.OPENING_ENTRY;
        ctx.beginWait(WaitKind.OPEN_AND_CONTENT, ctx.module.responseTimeoutTicks.get());
        sendCommand(cmd);
    }

    public void loadCraftChunkIntoQueue(int chunkIdx) {
        ctx.tradeQueue.clear();
        ctx.extractQueue.clear();
        ctx.currentTargetIndex = 0;
        ctx.resetItemNavigation();
        if (chunkIdx < 0 || chunkIdx >= ctx.craftChunks.size()) {
            return;
        }
        ShopRecipePlanner.CraftPlan chunk = ctx.craftChunks.get(chunkIdx);
        ctx.enqueueExtracts(ShopRecipePlanner.toExtractRequests(chunk));
        for (BuyRequest req : ShopRecipePlanner.toBuyRequests(chunk)) {
            ShopServerProfile.CachedShopItem hint = req.cachedHint();
            if (hint == null) {
                hint = ctx.store.getCurrentProfile().catalog.get(ShopItemMatcher.toCacheKey(req.sample()));
            }
            ctx.tradeQueue.add(new TradeTarget(true, false, req.sample(), hint, req.amount()));
        }
    }

    public String resolveEntryCommand(ShopServerProfile profile) {
        if (profile.entryCommand != null && !profile.entryCommand.isBlank()) {
            return profile.entryCommand;
        }
        return ShopEntryRecorder.normalizeCommand(ctx.module.defaultEntryCommand.get());
    }

    private boolean canStartSilentTask() {
        if (ctx.mc.player == null || ctx.mc.gameMode == null || ctx.mc.getConnection() == null) {
            return false;
        }
        if (entryRecorder.isRecordingEntry()) {
            Debug.chat("§e[ShopHelper] 正在录制入口，请先完成录制（!!shophelper record）");
            return false;
        }
        if (ctx.isRunning()) {
            Debug.chat("§e[ShopHelper] 上一笔静默任务尚未完成（可用 !!shophelper cancel 中止）");
            return false;
        }
        if (ctx.mc.player.containerMenu != ctx.mc.player.inventoryMenu) {
            Debug.chat("§e[ShopHelper] 请先关闭当前打开的箱子界面后再触发静默操作");
            return false;
        }
        return true;
    }

    private boolean launchTradeQueue(TaskMode mode, List<TradeTarget> targets) {
        ShopServerProfile profile = ctx.store.getCurrentProfile();
        String cmd = resolveEntryCommand(profile);
        if (cmd.isBlank()) {
            Debug.chat("§c[ShopHelper] 未配置商店入口命令，请设置默认入口或使用 !!shophelper entry /shop");
            return false;
        }

        String entrySig = ShopServerStore.buildEntrySignature(profile, cmd);
        List<TradeTarget> queuedTargets = new ArrayList<>();
        List<String> missingFromCache = new ArrayList<>();
        if (ctx.store.hasCompleteCatalog(profile, entrySig)) {
            for (TradeTarget target : targets) {
                boolean missing = target.cachedHint != null
                        ? !profile.catalog.containsKey(target.cachedHint.cacheKey)
                        : ctx.store.isMissingFromCompleteCatalog(profile, entrySig, target.sample);
                if (missing) {
                    missingFromCache.add(target.label);
                } else {
                    queuedTargets.add(target);
                }
            }
            if (queuedTargets.isEmpty()) {
                Debug.chat("§c[ShopHelper] 当前商店没有该物品（"
                        + String.join("、", missingFromCache)
                        + "），已依据本地完整缓存（"
                        + profile.catalog.size()
                        + " 项）直接跳过翻页（若服主刚新增商品可执行 !!sh cache clear）");
                return false;
            }
        } else {
            queuedTargets.addAll(targets);
        }

        ctx.resetTaskState(host);
        ctx.taskMode = mode;
        ctx.adaptiveMinClickTicks = serverCooldowns.getOrDefault(ctx.store.currentServerKey(), 0);
        for (String missing : missingFromCache) {
            ctx.skippedLabels.add(missing + "（商店没有该物品，未再翻页）");
        }
        ctx.tradeQueue.addAll(queuedTargets);
        ctx.silentInterceptEnabled = ctx.module.silentMode.get();
        ctx.state = State.OPENING_ENTRY;

        ctx.beginWait(WaitKind.OPEN_AND_CONTENT, ctx.module.responseTimeoutTicks.get());
        sendCommand(cmd);
        progressFormatter.updateProgressBar(true);
        return true;
    }

    private void sendCommand(String cmdWithOrWithoutSlash) {
        if (ctx.mc.player != null && ctx.mc.player.connection != null) {
            String cmd = cmdWithOrWithoutSlash.startsWith("/")
                    ? cmdWithOrWithoutSlash.substring(1)
                    : cmdWithOrWithoutSlash;
            ctx.mc.player.connection.sendCommand(cmd);
        }
    }

    private List<TradeTarget> collectSellTargets(QuickSellMode mode) {
        List<TradeTarget> list = new ArrayList<>();
        Inventory inv = ctx.mc.player.getInventory();
        if (mode == QuickSellMode.MAIN_HAND) {
            ItemStack held = ctx.mc.player.getMainHandItem();
            if (!held.isEmpty()) {
                list.add(new TradeTarget(false, false, held, null, held.getCount()));
            }
            return list;
        }
        if (mode == QuickSellMode.HAND_MATCHING) {
            ItemStack held = ctx.mc.player.getMainHandItem();
            if (!held.isEmpty()) {
                int total = ctx.countMatchingInLocalInventory(held, null);
                if (total > 0) {
                    list.add(new TradeTarget(false, false, held, null, total));
                }
            }
            return list;
        }
        ShopServerProfile profile = ctx.store.getCurrentProfile();
        boolean whitelist = ctx.module.sellListWhitelist.get();
        List<ItemStack> uniqueSamples = new ArrayList<>();
        List<Integer> counts = new ArrayList<>();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getItem(i);
            if (!ShopItemMatcher.matchesSellFilter(
                    stack, ctx.module.sellItems.get(), profile.customSellRules, whitelist)) {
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
}
