package me.zuogeren.slimefunhelperplus.module.shophelper.engine;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import me.matl114.managers.Tasks;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.SilentShopEngine;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipePlanner;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import me.zuogeren.slimefunhelperplus.util.craft.AutoCrafter;
import me.zuogeren.slimefunhelperplus.util.craft.CraftStep;
import me.zuogeren.slimefunhelperplus.util.craft.CraftingRecipeIndex;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

/**
 * 工作台放置/打开与自动合成子状态机（含现场合空潜影盒与满包暂停装箱）。
 */
public final class ShopAutoCraftPhase {
    private final ShopTaskContext ctx;
    private final ShopTaskContext.ShopEngineHost host;

    public ShopAutoCraftPhase(ShopTaskContext ctx, ShopTaskContext.ShopEngineHost host) {
        this.ctx = ctx;
        this.host = host;
    }

    public void startOnSpotShulkerCraft() {
        ctx.closeSilentContainerIfOpen();
        boolean needTable = !ctx.hasUsableCraftingTableNow();
        ShopRecipePlanner.CraftPlan plan = ShopRecipePlanner.buildSingleOnSpotShulkerPlan(
                ctx.mc, CraftingRecipeIndex.collectCraftingRecipes(ctx.mc), needTable);
        if (plan == null) {
            ctx.shulkerCraftBlockedInTask = true;
            Debug.chat("§e[ShopHelper] 无法构建现场合成空潜影盒方案（"
                    + ctx.diagnoseOnSpotShulkerUnavailable()
                    + "），结束剩余购买");
            host.finishTask();
            return;
        }
        ctx.craftingShulkerOnSpot = true;
        ctx.onSpotShulkerPlan = plan;
        ctx.craftStepIndex = 0;
        ctx.remainingStepCrafts = -1;
        ctx.skipThreeByThreeSteps = false;
        ctx.craftTablePlaceRetries = 0;
        ctx.craftCooldownUntilTick = Tasks.getTick() + 1;
        ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
    }

    public void onOpenTableTimeout() {
        if (ctx.activeTablePos != null) {
            ctx.failedCraftTables.add(ctx.activeTablePos);
        }
        Debug.chat("§e[ShopHelper] 打开工作台超时，将跳过需要工作台的合成步骤");
        ctx.skipThreeByThreeSteps = true;
        ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
    }

    /** 3×3 自动合成期间工作台容器被服务端意外关闭时的恢复入口。 */
    public void onCraftingTableClosed() {
        CraftStep step = ctx.currentCraftStep();
        if (step != null && step.recipe().fits2x2()) {
            return;
        }
        ctx.waitKind = ShopTaskContext.WaitKind.NONE;
        ctx.sawOpenScreenInWait = false;
        ctx.craftTablePlaceRetries++;
        if (ctx.craftTablePlaceRetries <= 2) {
            ctx.craftCooldownUntilTick = Tasks.getTick() + 2;
            ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
            return;
        }
        if (ctx.activeTablePos != null) {
            ctx.failedCraftTables.add(ctx.activeTablePos);
        }
        Debug.chat("§e[ShopHelper] 工作台窗口被服务端反复关闭，将跳过 3×3 合成步骤并保留原料");
        ctx.skipThreeByThreeSteps = true;
        ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
    }

    public void tickCraftingPrepare() {
        if (Tasks.getTick() < ctx.craftCooldownUntilTick) {
            return;
        }
        ShopRecipePlanner.CraftPlan plan = ctx.currentCraftPlan();
        if (plan == null) {
            host.finishTask();
            return;
        }
        while (ctx.craftStepIndex < plan.steps().size()) {
            CraftStep step = plan.steps().get(ctx.craftStepIndex);
            if (ctx.remainingStepCrafts < 0) {
                ctx.remainingStepCrafts = step.craftTimes();
            }
            if (ctx.remainingStepCrafts <= 0) {
                ctx.craftStepIndex++;
                ctx.remainingStepCrafts = -1;
                continue;
            }
            if (!step.recipe().fits2x2() && ctx.skipThreeByThreeSteps) {
                if (ctx.craftingShulkerOnSpot) {
                    ctx.shulkerCraftBlockedInTask = true;
                    break;
                }
                ctx.skippedLabels.add(
                        ShopItemMatcher.displayLabel(step.recipe().output()) + "（无工作台，已保留原料）");
                ctx.craftStepIndex++;
                ctx.remainingStepCrafts = -1;
                continue;
            }
            if (step.recipe().fits2x2()) {
                if (ctx.mc.player.containerMenu != ctx.mc.player.inventoryMenu) {
                    ctx.closeSilentContainerIfOpen();
                    ctx.craftCooldownUntilTick = Tasks.getTick() + 2;
                    return;
                }
                ctx.state = ShopTaskContext.State.CRAFTING_FILL;
                tickCraftingFill();
                return;
            }
            if (ctx.mc.player.containerMenu instanceof CraftingMenu) {
                ctx.state = ShopTaskContext.State.CRAFTING_FILL;
                tickCraftingFill();
                return;
            }
            if (ctx.mc.player.containerMenu != ctx.mc.player.inventoryMenu) {
                ctx.closeSilentContainerIfOpen();
                ctx.craftCooldownUntilTick = Tasks.getTick() + 2;
                return;
            }
            BlockPos nearbyTable = AutoCrafter.findNearbyCraftingTable(ctx.mc, ctx.failedCraftTables);
            if (nearbyTable != null) {
                ctx.activeTablePos = nearbyTable;
                ctx.craftDeadlineTick =
                        Tasks.getTick() + Math.max(20, ctx.module.responseTimeoutTicks.get());
                ctx.state = ShopTaskContext.State.CRAFTING_OPEN_TABLE;
                host.beginWait(
                        ShopTaskContext.WaitKind.OPEN_AND_CONTENT,
                        ctx.module.responseTimeoutTicks.get());
                AutoCrafter.openCraftingTable(ctx.mc, nearbyTable);
                return;
            }
            int tableSlot = AutoCrafter.findCraftingTableInInventory(ctx.mc);
            if (tableSlot < 0) {
                Debug.chat("§e[ShopHelper] 附近及背包中均无可用工作台，已保留原料供手动合成");
                ctx.skipThreeByThreeSteps = true;
                continue;
            }
            BlockHitResult placeHit = AutoCrafter.findTablePlacement(ctx.mc, ctx.failedCraftTables);
            if (placeHit == null) {
                Debug.chat("§e[ShopHelper] 附近找不到可放置工作台的位置，已保留原料供手动合成");
                ctx.skipThreeByThreeSteps = true;
                continue;
            }
            if (!AutoCrafter.placeCraftingTable(ctx.mc, tableSlot, placeHit)) {
                ctx.craftCooldownUntilTick = Tasks.getTick() + 2;
                ctx.craftTablePlaceRetries++;
                if (ctx.craftTablePlaceRetries > 2) {
                    Debug.chat("§e[ShopHelper] 切换并放置工作台失败，已保留原料供手动合成");
                    ctx.skipThreeByThreeSteps = true;
                }
                return;
            }
            ctx.pendingTablePos = placeHit.getBlockPos().relative(placeHit.getDirection());
            ctx.craftDeadlineTick = Tasks.getTick() + 20;
            ctx.state = ShopTaskContext.State.CRAFTING_TABLE_PLACE_WAIT;
            return;
        }
        finishCurrentCraftChunk(plan);
    }

    public void tickCraftingTablePlaceWait() {
        BlockPos resolved = null;
        if (ctx.mc.level != null
                && ctx.pendingTablePos != null
                && ctx.mc.level.getBlockState(ctx.pendingTablePos).getBlock()
                        instanceof CraftingTableBlock) {
            resolved = ctx.pendingTablePos;
        } else {
            BlockPos nearby = AutoCrafter.findNearbyCraftingTable(ctx.mc, ctx.failedCraftTables);
            if (nearby != null) {
                resolved = nearby;
            }
        }
        if (resolved != null) {
            ctx.activeTablePos = resolved;
            ctx.pendingTablePos = null;
            ctx.craftTablePlaceRetries = 0;
            ctx.craftDeadlineTick =
                    Tasks.getTick() + Math.max(20, ctx.module.responseTimeoutTicks.get());
            ctx.state = ShopTaskContext.State.CRAFTING_OPEN_TABLE;
            host.beginWait(
                    ShopTaskContext.WaitKind.OPEN_AND_CONTENT,
                    ctx.module.responseTimeoutTicks.get());
            AutoCrafter.openCraftingTable(ctx.mc, ctx.activeTablePos);
            return;
        }
        if (Tasks.getTick() >= ctx.craftDeadlineTick) {
            if (ctx.pendingTablePos != null) {
                ctx.failedCraftTables.add(ctx.pendingTablePos);
                ctx.pendingTablePos = null;
            }
            ctx.craftTablePlaceRetries++;
            if (ctx.craftTablePlaceRetries <= 2) {
                ctx.craftCooldownUntilTick = Tasks.getTick() + 1;
                ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
                return;
            }
            Debug.chat("§e[ShopHelper] 放置工作台超时，将跳过 3×3 合成步骤并保留原料");
            ctx.skipThreeByThreeSteps = true;
            ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
        }
    }

    public void tickCraftingOpenTable() {
        if (ctx.mc.player.containerMenu instanceof CraftingMenu) {
            ctx.state = ShopTaskContext.State.CRAFTING_FILL;
            tickCraftingFill();
            return;
        }
        if (ctx.waitKind == ShopTaskContext.WaitKind.NONE && Tasks.getTick() >= ctx.craftDeadlineTick) {
            onOpenTableTimeout();
        }
    }

    public void tickCraftingFill() {
        if (Tasks.getTick() < ctx.craftCooldownUntilTick) {
            return;
        }
        CraftStep step = ctx.currentCraftStep();
        if (step == null) {
            ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
            return;
        }
        AbstractContainerMenu menu =
                step.recipe().fits2x2() ? ctx.mc.player.inventoryMenu : ctx.mc.player.containerMenu;
        if (!step.recipe().fits2x2() && !(menu instanceof CraftingMenu)) {
            onCraftingTableClosed();
            return;
        }
        if (!step.recipe().fits2x2() && !(menu instanceof CraftingMenu)) {
            ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
            return;
        }
        int batch = AutoCrafter.maxCraftableBatches(menu, step, ctx.remainingStepCrafts);
        if (batch <= 0) {
            ctx.craftStepIndex++;
            ctx.remainingStepCrafts = -1;
            ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
            return;
        }
        int outPerCraft = Math.max(1, step.recipe().output().getCount());
        int freeOutputCap = AutoCrafter.countOutputCapacity(menu, step.recipe().output());
        int maxBatchesBySpace = freeOutputCap / outPerCraft;
        if (maxBatchesBySpace <= 0) {
            int gridSize = step.recipe().fits2x2() ? 4 : 9;
            AutoCrafter.clearCraftingGrid(ctx.mc, menu, gridSize);
            if (!ctx.craftingShulkerOnSpot
                    && ctx.module.autoPackShulker.get()
                    && tryPauseCraftingToPack(ctx.currentCraftPlan(), ctx.craftStepIndex)) {
                return;
            }
            ctx.closeSilentContainerIfOpen();
            if (ctx.craftingShulkerOnSpot) {
                ctx.shulkerCraftBlockedInTask = true;
                ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
                return;
            }
            ctx.skippedLabels.add(
                    ShopItemMatcher.displayLabel(step.recipe().output()) + "（背包空间不足，已保留原料）");
            ctx.craftStepIndex++;
            ctx.remainingStepCrafts = -1;
            ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
            return;
        }
        batch = Math.min(batch, maxBatchesBySpace);
        AutoCrafter.fillCraftingGrid(ctx.mc, menu, step, batch);
        ctx.expectedCraftBatch = batch;
        ctx.craftOutputCountBeforeTake =
                AutoCrafter.countMatchingInPlayerSlots(menu, step.recipe().output());
        ctx.craftCooldownUntilTick = Tasks.getTick() + 1;
        ctx.craftDeadlineTick = Tasks.getTick() + Math.max(25, ctx.module.responseTimeoutTicks.get());
        ctx.state = ShopTaskContext.State.CRAFTING_TAKE;
    }

    public void tickCraftingTake() {
        if (Tasks.getTick() < ctx.craftCooldownUntilTick) {
            return;
        }
        CraftStep step = ctx.currentCraftStep();
        if (step == null) {
            ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
            return;
        }
        AbstractContainerMenu menu =
                step.recipe().fits2x2() ? ctx.mc.player.inventoryMenu : ctx.mc.player.containerMenu;
        if (!step.recipe().fits2x2() && !(menu instanceof CraftingMenu)) {
            onCraftingTableClosed();
            return;
        }
        if (!menu.getSlot(0).getItem().isEmpty()) {
            int outPerCraft = Math.max(1, step.recipe().output().getCount());
            host.sendClick(menu, 0, 0, ContainerInput.QUICK_MOVE);
            if (menu.getSlot(0).getItem().isEmpty()) {
                ctx.totalCraftedOutputs += outPerCraft * ctx.expectedCraftBatch;
                ctx.remainingStepCrafts -= ctx.expectedCraftBatch;
                ctx.craftCooldownUntilTick = Tasks.getTick() + 2;
                if (ctx.remainingStepCrafts > 0) {
                    ctx.state = ShopTaskContext.State.CRAFTING_FILL;
                } else {
                    ctx.craftStepIndex++;
                    ctx.remainingStepCrafts = -1;
                    ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
                }
                return;
            }
            // 若产物格未一次性清空（例如背包空间突发不足），按实际入包数量结算并清空合成格后尝试暂存潜影盒
            int afterCount = AutoCrafter.countMatchingInPlayerSlots(menu, step.recipe().output());
            int actualMoved = Math.max(0, afterCount - ctx.craftOutputCountBeforeTake);
            int actualBatches = actualMoved / outPerCraft;
            if (actualBatches > 0) {
                ctx.totalCraftedOutputs += actualBatches * outPerCraft;
                ctx.remainingStepCrafts = Math.max(0, ctx.remainingStepCrafts - actualBatches);
                ctx.craftOutputCountBeforeTake = afterCount;
            }
            int gridSize = step.recipe().fits2x2() ? 4 : 9;
            AutoCrafter.clearCraftingGrid(ctx.mc, menu, gridSize);
            if (ctx.remainingStepCrafts > 0
                    && !ctx.craftingShulkerOnSpot
                    && ctx.module.autoPackShulker.get()
                    && tryPauseCraftingToPack(ctx.currentCraftPlan(), ctx.craftStepIndex)) {
                return;
            }
            ctx.craftCooldownUntilTick = Tasks.getTick() + 2;
            ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
            return;
        }
        if (Tasks.getTick() >= ctx.craftDeadlineTick) {
            AutoCrafter.clearCraftingGrid(ctx.mc, menu, step.recipe().fits2x2() ? 4 : 9);
            ctx.skippedLabels.add(
                    ShopItemMatcher.displayLabel(step.recipe().output()) + "（合成结果未同步）");
            ctx.craftStepIndex++;
            ctx.remainingStepCrafts = -1;
            ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
        }
    }

    private boolean tryPauseCraftingToPack(
            @Nullable ShopRecipePlanner.CraftPlan plan, int currentStepIdx) {
        if (plan == null) {
            return false;
        }
        boolean hasBox = (ShulkerBoxUtils.isReachableShulker(ctx.mc, ctx.activeShulkerPos)
                        && !ctx.fullOrFailedShulkers.contains(ctx.activeShulkerPos))
                || ShulkerBoxUtils.findEmptyShulkerSlot(ctx.mc) >= 0
                || ctx.canCraftShulkerBoxOnSpot();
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

        ctx.tradeQueue.clear();
        Set<String> addedKeys = new HashSet<>();
        for (int i = 0; i <= currentStepIdx && i < plan.steps().size(); i++) {
            ItemStack out = plan.steps().get(i).recipe().output();
            if (out == null || out.isEmpty() || ShulkerBoxUtils.isShulkerBox(out)) {
                continue;
            }
            String key = ShopItemMatcher.toCacheKey(out);
            if (key.isEmpty() || stillNeededInputs.contains(key) || !addedKeys.add(key)) {
                continue;
            }
            int inInv = ctx.countMatchingInLocalInventory(out);
            if (inInv > 0) {
                ShopTaskContext.TradeTarget craftedTarget =
                        new ShopTaskContext.TradeTarget(true, false, out, null, inInv);
                craftedTarget.batchBoughtCount = inInv;
                ctx.tradeQueue.add(craftedTarget);
            }
        }
        // 也顺带清理之前已完成的合成批次留在背包里的成品（只要不再作为当前剩余步骤原料）
        for (int c = 0; c < ctx.activeCraftChunkIndex && c < ctx.craftChunks.size(); c++) {
            for (CraftStep prevStep : ctx.craftChunks.get(c).steps()) {
                ItemStack out = prevStep.recipe().output();
                if (out == null || out.isEmpty() || ShulkerBoxUtils.isShulkerBox(out)) {
                    continue;
                }
                String key = ShopItemMatcher.toCacheKey(out);
                if (key.isEmpty() || stillNeededInputs.contains(key) || !addedKeys.add(key)) {
                    continue;
                }
                int inInv = ctx.countMatchingInLocalInventory(out);
                if (inInv > 0) {
                    ShopTaskContext.TradeTarget craftedTarget =
                            new ShopTaskContext.TradeTarget(true, false, out, null, inInv);
                    craftedTarget.batchBoughtCount = inInv;
                    ctx.tradeQueue.add(craftedTarget);
                }
            }
        }
        if (!ctx.hasAnyPackableBatchBought()) {
            ctx.tradeQueue.clear();
            return false;
        }
        ctx.pendingResumeCraftFromPack = true;
        host.beginShulkerPackingNow();
        return true;
    }

    private void finishCurrentCraftChunk(ShopRecipePlanner.CraftPlan finishedPlan) {
        ctx.closeSilentContainerIfOpen();
        if (ctx.craftingShulkerOnSpot) {
            ctx.craftingShulkerOnSpot = false;
            ctx.onSpotShulkerPlan = null;
            if (ShulkerBoxUtils.findEmptyShulkerSlot(ctx.mc) >= 0) {
                ctx.consumeShulkerPrepReservation();
                host.beginShulkerPackingNow();
                return;
            }
            ctx.shulkerCraftBlockedInTask = true;
            if (ctx.tempDropActive && ctx.tempDroppedSample != null) {
                ctx.tempDropDeadlineTick =
                        Math.max(Tasks.getTick() + 80, ctx.tempDroppedThrowTick + 100);
                ctx.state = ShopTaskContext.State.PACKING_WAIT_DROPPED_PICKUP;
                return;
            }
            if (ctx.pendingCraftChunkLoadOnResume
                    && ctx.nextCraftChunkIndex < ctx.craftChunks.size()) {
                ctx.pendingCraftChunkLoadOnResume = false;
                host.transitionToCraftChunk(ctx.nextCraftChunkIndex);
                return;
            }
            Debug.chat("§e[ShopHelper] 现场合成空潜影盒失败，结束剩余购买");
            host.finishTask();
            return;
        }
        if (ctx.runningShulkerPrepBeforeDirect) {
            ctx.runningShulkerPrepBeforeDirect = false;
            if (ctx.skipThreeByThreeSteps) {
                ctx.shulkerCraftBlockedInTask = true;
            }
            ctx.skipThreeByThreeSteps = false;
            ctx.tradeQueue.clear();
            ctx.extractQueue.clear();
            ctx.currentTargetIndex = 0;
            host.resetItemNavigation();
            List<SilentShopEngine.ExtractRequest> nextExtracts =
                    new ArrayList<>(ctx.deferredDirectExtracts);
            List<SilentShopEngine.BuyRequest> nextBuys = new ArrayList<>(ctx.deferredDirectBuys);
            ctx.deferredDirectExtracts.clear();
            ctx.deferredDirectBuys.clear();
            ctx.enqueueExtracts(nextExtracts);
            if (!nextBuys.isEmpty() && !host.populateTradeQueueForBuyRequests(nextBuys)) {
                host.finishTask();
                return;
            }
            boolean hasDeferredDirect = !ctx.extractQueue.isEmpty() || !ctx.tradeQueue.isEmpty();
            if (hasDeferredDirect) {
                ctx.runningDirectBeforeCraft = ctx.nextCraftChunkIndex < ctx.craftChunks.size();
                ctx.activeCraftChunkIndex = -1;
                if (!ctx.extractQueue.isEmpty()) {
                    ctx.pendingLaunchShopAfterExtract = !ctx.tradeQueue.isEmpty();
                    ctx.pendingOpenCraftAfterExtract =
                            ctx.tradeQueue.isEmpty()
                                    && ctx.nextCraftChunkIndex < ctx.craftChunks.size();
                    ctx.state = ShopTaskContext.State.EXTRACTING_PLACE;
                    ctx.extractCooldownUntilTick = Tasks.getTick() + 1;
                    return;
                }
                host.launchCurrentTradeQueueIntoShop();
                return;
            }
            if (ctx.nextCraftChunkIndex < ctx.craftChunks.size()) {
                host.transitionToCraftChunk(ctx.nextCraftChunkIndex);
                return;
            }
            host.finishTask();
            return;
        }
        if (ctx.nextCraftChunkIndex < ctx.craftChunks.size()) {
            ctx.pendingCraftChunkLoadOnResume = true;
            if (ctx.module.autoPackShulker.get() && ctx.countEmptyLocalInventorySlots() < 8) {
                boolean hasBox = (ShulkerBoxUtils.isReachableShulker(ctx.mc, ctx.activeShulkerPos)
                                && !ctx.fullOrFailedShulkers.contains(ctx.activeShulkerPos))
                        || ShulkerBoxUtils.findEmptyShulkerSlot(ctx.mc) >= 0
                        || ctx.canCraftShulkerBoxOnSpot();
                if (hasBox) {
                    ctx.tradeQueue.clear();
                    for (CraftStep step : finishedPlan.steps()) {
                        ItemStack out = step.recipe().output();
                        if (ShulkerBoxUtils.isShulkerBox(out)) {
                            continue;
                        }
                        ShopTaskContext.TradeTarget craftedTarget =
                                new ShopTaskContext.TradeTarget(
                                        true, false, out, null, step.expectedOutputs());
                        craftedTarget.batchBoughtCount = step.expectedOutputs();
                        ctx.tradeQueue.add(craftedTarget);
                    }
                    if (ctx.hasAnyPackableBatchBought()) {
                        host.beginShulkerPackingNow();
                        return;
                    }
                }
            }
            ctx.state = ShopTaskContext.State.PACKING_RESUME_SHOP;
            ctx.packCooldownUntilTick = Tasks.getTick() + 3;
            return;
        }
        host.finishTask();
    }
}
