package me.zuogeren.slimefunhelperplus.module.shophelper.engine;

import me.matl114.hacks.utils.move.goal.GoalNear;
import me.matl114.managers.Tasks;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.DynamicShopAdapter;
import me.zuogeren.slimefunhelperplus.util.BaritoneContainerHelper;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 空潜影盒放置装箱、满盒轮换、暂丢腾位现合空盒与返回商店子状态机。
 */
public final class ShopShulkerPacker {
    private record DepositPick(
            int slotIndex, @Nullable ShopTaskContext.TradeTarget target, boolean boxFull) {}

    private final ShopTaskContext ctx;
    private final ShopTaskContext.ShopEngineHost host;

    public ShopShulkerPacker(ShopTaskContext ctx, ShopTaskContext.ShopEngineHost host) {
        this.ctx = ctx;
        this.host = host;
    }

    public boolean tryBeginShulkerPacking(ShopTaskContext.TradeTarget current) {
        if (!ctx.module.autoPackShulker.get()
                || current.fillInventory
                || current.remainingTarget <= 0
                || !ctx.hasAnyPackableBatchBought()) {
            return false;
        }
        boolean hasBox = ShulkerBoxUtils.isReachableShulker(ctx.mc, ctx.activeShulkerPos)
                && !ctx.fullOrFailedShulkers.contains(ctx.activeShulkerPos);
        if (!hasBox
                && ShulkerBoxUtils.findEmptyShulkerSlot(ctx.mc) < 0
                && !ctx.canCraftShulkerBoxOnSpot()) {
            ctx.skippedLabels.add(current.label + "（背包已满且无空潜影盒）");
            return false;
        }
        beginShulkerPackingNow();
        host.trace("begin shulker packing for " + current.label);
        return true;
    }

    public void beginShulkerPackingNow() {
        ctx.closeSilentContainerIfOpen();
        ctx.state = ShopTaskContext.State.PACKING_PLACE;
        ctx.waitKind = ShopTaskContext.WaitKind.NONE;
        ctx.packCooldownUntilTick = Tasks.getTick() + 1;
        ctx.packPlaceRetries = 0;
        ctx.depositWaitingFinalSettle = false;
        ctx.depositBoxFullDetected = false;
        ctx.clickedInCurrentShulker = false;
    }

    public void tickPackingPlace() {
        if (Tasks.getTick() < ctx.packCooldownUntilTick) {
            return;
        }
        if (ctx.mc.player.containerMenu != ctx.mc.player.inventoryMenu) {
            ctx.closeSilentContainerIfOpen();
            ctx.packCooldownUntilTick = Tasks.getTick() + 2;
            return;
        }
        if (ShulkerBoxUtils.isReachableShulker(ctx.mc, ctx.activeShulkerPos)
                && !ctx.fullOrFailedShulkers.contains(ctx.activeShulkerPos)) {
            openPlacedShulker(ctx.activeShulkerPos);
            return;
        }
        ctx.activeShulkerPos = null;
        int shulkerSlot = ShulkerBoxUtils.findEmptyShulkerSlot(ctx.mc);
        if (shulkerSlot < 0) {
            if (ctx.canCraftShulkerBoxOnSpot()) {
                boolean needTable = !ctx.hasUsableCraftingTableNow();
                if (ShulkerBoxUtils.canCraftShulkerFromInventory(ctx.mc, needTable)) {
                    host.startOnSpotShulkerCraft();
                } else {
                    beginTempDropForShulkerCraft();
                }
                return;
            }
            Debug.chat("§e[ShopHelper] 背包已满且没有可用的空潜影盒（"
                    + ctx.diagnoseOnSpotShulkerUnavailable()
                    + "），结束剩余购买");
            host.finishTask();
            return;
        }
        BlockHitResult hit = ShulkerBoxUtils.findPlacementTarget(ctx.mc, ctx.fullOrFailedShulkers);
        if (hit == null) {
            Debug.chat("§e[ShopHelper] 附近找不到可安全放置潜影盒的位置，结束剩余购买");
            host.finishTask();
            return;
        }
        BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
        if (!ShulkerBoxUtils.placeEmptyShulker(ctx.mc, shulkerSlot, hit)) {
            ctx.fullOrFailedShulkers.add(placePos);
            ctx.packCooldownUntilTick = Tasks.getTick() + 2;
            return;
        }
        ctx.pendingShulkerPos = placePos;
        ctx.packDeadlineTick = Tasks.getTick() + 20;
        ctx.state = ShopTaskContext.State.PACKING_PLACE_WAIT;
    }

    public void tickPackingPlaceWait() {
        if (ctx.mc.level != null
                && ctx.pendingShulkerPos != null
                && ctx.mc.level.getBlockState(ctx.pendingShulkerPos).getBlock()
                        instanceof ShulkerBoxBlock) {
            ctx.activeShulkerPos = ctx.pendingShulkerPos;
            ctx.pendingShulkerPos = null;
            if (ctx.tempDropActive && ctx.tempDroppedSample != null) {
                ctx.tempDropDeadlineTick =
                        Math.max(Tasks.getTick() + 80, ctx.tempDroppedThrowTick + 100);
                ctx.state = ShopTaskContext.State.PACKING_WAIT_DROPPED_PICKUP;
                return;
            }
            openPlacedShulker(ctx.activeShulkerPos);
            return;
        }
        if (Tasks.getTick() >= ctx.packDeadlineTick) {
            if (ctx.pendingShulkerPos != null) {
                ctx.fullOrFailedShulkers.add(ctx.pendingShulkerPos);
                ctx.pendingShulkerPos = null;
            }
            ctx.packPlaceRetries++;
            if (ctx.packPlaceRetries <= 2) {
                ctx.state = ShopTaskContext.State.PACKING_PLACE;
                ctx.packCooldownUntilTick = Tasks.getTick() + 2;
            } else {
                Debug.chat("§e[ShopHelper] 放置空潜影盒超时（可能当前区域禁止放置方块），结束剩余购买");
                host.finishTask();
            }
        }
    }

    public void openPlacedShulker(@Nullable BlockPos pos) {
        if (ctx.mc.gameMode == null || ctx.mc.player == null || pos == null) {
            host.finishTask();
            return;
        }
        ctx.state = ShopTaskContext.State.PACKING_DEPOSIT;
        ctx.depositWaitingFinalSettle = false;
        ctx.depositBoxFullDetected = false;
        ctx.clickedInCurrentShulker = false;
        host.beginWait(
                ShopTaskContext.WaitKind.OPEN_AND_CONTENT,
                ctx.module.responseTimeoutTicks.get());
        ctx.mc.gameMode.useItemOn(
                ctx.mc.player, InteractionHand.MAIN_HAND, ShulkerBoxUtils.openHitResult(pos));
    }

    public void tickPackingDeposit() {
        AbstractContainerMenu menu = ctx.mc.player.containerMenu;
        if (menu == null || menu == ctx.mc.player.inventoryMenu) {
            Debug.chat("§e[ShopHelper] 潜影盒容器意外关闭，尝试继续购买");
            ctx.state = ShopTaskContext.State.PACKING_RESUME_SHOP;
            ctx.packCooldownUntilTick = Tasks.getTick() + 1;
            return;
        }

        int now = Tasks.getTick();
        if (ctx.depositWaitingFinalSettle) {
            if (now < ctx.depositSettleUntilTick
                    && !(ctx.sawAnySlotPacket && now - ctx.lastSlotPacketTick >= 1)) {
                return;
            }
            ctx.depositWaitingFinalSettle = false;
            ctx.clickedInCurrentShulker = false;
            finishPackingOrRotateBox();
            return;
        }

        int delay = Math.max(0, ctx.module.shulkerPackDelayTicks.get());
        int maxMoves = delay == 0 ? 36 : 1;
        boolean sawBoxFull = false;

        for (int move = 0; move < maxMoves; move++) {
            DepositPick pick = findNextDepositSlot(menu);
            if (pick.slotIndex < 0 || pick.target == null) {
                if (pick.boxFull) {
                    sawBoxFull = true;
                }
                break;
            }
            int beforeInInv = ShopTaskContext.countMatchingInMenuPlayerSlots(menu, pick.target);
            ctx.lastDepositClickTick = now;
            host.sendClick(menu, pick.slotIndex, 0, ContainerInput.QUICK_MOVE);
            ctx.clickedInCurrentShulker = true;
            int afterInInv = ShopTaskContext.countMatchingInMenuPlayerSlots(menu, pick.target);
            int moved = Math.max(0, beforeInInv - afterInInv);
            if (moved > 0) {
                pick.target.batchBoughtCount = Math.max(0, pick.target.batchBoughtCount - moved);
            } else {
                sawBoxFull = true;
                break;
            }
        }

        if (sawBoxFull) {
            ctx.depositBoxFullDetected = true;
        }
        // 单次节流模式且仍有物品待存且盒子未满时，下一周期继续转下一组
        DepositPick remaining = ctx.depositBoxFullDetected ? null : findNextDepositSlot(menu);
        if (delay > 0 && remaining != null && remaining.slotIndex >= 0) {
            return;
        }
        if (remaining != null && remaining.boxFull) {
            ctx.depositBoxFullDetected = true;
        }
        if (ctx.clickedInCurrentShulker) {
            ctx.depositWaitingFinalSettle = true;
            ctx.sawAnySlotPacket = false;
            ctx.depositSettleUntilTick = now + 2;
            return;
        }
        finishPackingOrRotateBox();
    }

    private DepositPick findNextDepositSlot(AbstractContainerMenu menu) {
        int topSize = DynamicShopAdapter.getTopSize(menu);
        int totalSlots = menu.slots.size();
        boolean foundTargetButBoxFull = false;
        for (int pass = 0; pass < 2; pass++) {
            int start = pass == 0 ? topSize : topSize + 27;
            int end = pass == 0 ? Math.min(totalSlots, topSize + 27) : totalSlots;
            for (int slotIdx = start; slotIdx < end; slotIdx++) {
                ItemStack stack = menu.getSlot(slotIdx).getItem();
                if (stack.isEmpty() || ShulkerBoxUtils.isShulkerBox(stack)) {
                    continue;
                }
                for (ShopTaskContext.TradeTarget t : ctx.tradeQueue) {
                    if (!t.buy || t.batchBoughtCount <= 0 || t.keepForShulkerPrep) {
                        continue;
                    }
                    if (!ShopItemMatcher.matchesCachedTarget(stack, t.sample, t.cachedHint)) {
                        continue;
                    }
                    // 保留备盒预购的箱子/潜影壳/木料在背包中，避免误存进前一个潜影盒导致后续无法现合空盒
                    String key = ShopItemMatcher.toCacheKey(stack);
                    int reserved = ctx.shulkerPrepReserved.getOrDefault(key, 0);
                    if (reserved > 0) {
                        int totalInInv = ShopTaskContext.countMatchingInMenuPlayerSlots(menu, t);
                        if (totalInInv - stack.getCount() < reserved) {
                            continue;
                        }
                    }
                    if (ShulkerBoxUtils.hasSpaceFor(menu, stack)) {
                        return new DepositPick(slotIdx, t, false);
                    }
                    foundTargetButBoxFull = true;
                }
            }
        }
        return new DepositPick(-1, null, foundTargetButBoxFull);
    }

    private void finishPackingOrRotateBox() {
        if (ctx.depositBoxFullDetected) {
            BlockPos fullBoxPos = ctx.activeShulkerPos;
            if (ctx.isBaritoneShulkerCollectEnabled()
                    && fullBoxPos != null
                    && ShulkerBoxUtils.isShulkerBlockAt(ctx.mc, fullBoxPos)) {
                ctx.activeShulkerPos = null;
                ctx.depositBoxFullDetected = false;
                ctx.closeSilentContainerIfOpen();
                host.beginBaritoneCollect(fullBoxPos, false);
                return;
            }
            if (fullBoxPos != null) {
                ctx.fullOrFailedShulkers.add(fullBoxPos);
            }
            ctx.activeShulkerPos = null;
            ctx.depositBoxFullDetected = false;
            ctx.closeSilentContainerIfOpen();
            ctx.state = ShopTaskContext.State.PACKING_PLACE;
            ctx.packCooldownUntilTick = Tasks.getTick() + 1;
            return;
        }
        // 所有本轮购入物品已存入或处理完毕，关闭潜影盒并重开商店继续买
        for (ShopTaskContext.TradeTarget t : ctx.tradeQueue) {
            t.batchBoughtCount = 0;
        }
        ctx.closeSilentContainerIfOpen();
        ctx.state = ShopTaskContext.State.PACKING_RESUME_SHOP;
        ctx.packCooldownUntilTick = Tasks.getTick() + 1;
    }

    public void beginTempDropForShulkerCraft() {
        ctx.closeSilentContainerIfOpen();
        int dropSlot = ShulkerBoxUtils.findTempDropSlotForCraft(ctx.mc, ctx.collectPriorityBuyKeys());
        if (dropSlot < 0) {
            Debug.chat("§e[ShopHelper] 背包已满且没有可临时丢弃腾位的物品，结束剩余购买");
            host.finishTask();
            return;
        }
        ItemStack stack = ctx.mc.player.getInventory().getItem(dropSlot);
        ctx.tempDropActive = true;
        ctx.tempDropThrown = false;
        ctx.tempDropTargetSlot = dropSlot;
        ctx.tempDroppedSample = stack.copyWithCount(1);
        ctx.tempDroppedCountBefore = ctx.countMatchingInLocalInventory(ctx.tempDroppedSample);
        ctx.tempDroppedThrowTick = -1;
        ctx.tempDropDeadlineTick = Tasks.getTick() + 25;
        // 先朝脚下低头并等 1 tick，确保服务端收到朝下视角后再丢出物品使其正好落在脚底
        ctx.mc.player.setXRot(85.0F);
        ctx.state = ShopTaskContext.State.PACKING_WAIT_DROP_FREE;
    }

    public void tickTempDropState() {
        if (ctx.state == ShopTaskContext.State.PACKING_WAIT_DROP_FREE) {
            tickPackingWaitDropFree();
        } else if (ctx.state == ShopTaskContext.State.PACKING_WAIT_DROPPED_PICKUP) {
            tickPackingWaitDroppedPickup();
        }
    }

    private void tickPackingWaitDropFree() {
        if (ctx.mc.player.containerMenu != ctx.mc.player.inventoryMenu) {
            ctx.closeSilentContainerIfOpen();
            return;
        }
        int now = Tasks.getTick();
        if (!ctx.tempDropThrown) {
            ctx.mc.player.setXRot(85.0F);
            int dropSlot = ctx.tempDropTargetSlot;
            if (dropSlot < 0
                    || dropSlot >= 36
                    || ctx.mc.player.getInventory().getItem(dropSlot).isEmpty()) {
                dropSlot = ShulkerBoxUtils.findTempDropSlotForCraft(
                        ctx.mc, ctx.collectPriorityBuyKeys());
            }
            if (dropSlot < 0) {
                ctx.tempDropActive = false;
                ctx.tempDroppedSample = null;
                Debug.chat("§e[ShopHelper] 背包已满且没有可用的空潜影盒，结束剩余购买");
                host.finishTask();
                return;
            }
            int menuSlot = dropSlot < 9 ? (36 + dropSlot) : dropSlot;
            ctx.mc.gameMode.handleContainerInput(
                    ctx.mc.player.inventoryMenu.containerId,
                    menuSlot,
                    1,
                    ContainerInput.THROW,
                    ctx.mc.player);
            ctx.tempDropThrown = true;
            ctx.tempDroppedThrowTick = now;
            ctx.tempDropDeadlineTick = now + 20;
            return;
        }
        if (ctx.countEmptyLocalInventorySlots() > 0) {
            host.startOnSpotShulkerCraft();
            return;
        }
        if (now >= ctx.tempDropDeadlineTick) {
            ctx.tempDropActive = false;
            ctx.tempDropThrown = false;
            ctx.tempDroppedSample = null;
            Debug.chat("§e[ShopHelper] 暂丢物品腾出空位超时，结束剩余购买");
            host.finishTask();
        }
    }

    private void tickPackingWaitDroppedPickup() {
        if (ctx.mc.player.containerMenu != ctx.mc.player.inventoryMenu) {
            ctx.closeSilentContainerIfOpen();
            return;
        }
        int now = Tasks.getTick();
        ItemEntity drop = ctx.tempDroppedSample == null
                ? null
                : BaritoneContainerHelper.findDroppedMatchingItem(
                        ctx.mc.level, ctx.mc.player.blockPosition(), 4.5D, ctx.tempDroppedSample);
        int curCount = ctx.tempDroppedSample == null
                ? 0
                : ctx.countMatchingInLocalInventory(ctx.tempDroppedSample);
        boolean minDelayPassed = ctx.tempDroppedThrowTick < 0 || now - ctx.tempDroppedThrowTick >= 42;
        if (drop == null && (curCount >= ctx.tempDroppedCountBefore || minDelayPassed)) {
            ctx.cancelBaritone();
            ctx.tempDropActive = false;
            ctx.tempDropThrown = false;
            ctx.tempDroppedSample = null;
            resumeAfterTempDropPickup();
            return;
        }
        if (now >= ctx.tempDropDeadlineTick) {
            ctx.cancelBaritone();
            ctx.tempDropActive = false;
            ctx.tempDropThrown = false;
            ctx.tempDroppedSample = null;
            resumeAfterTempDropPickup();
            return;
        }
        if (drop != null && minDelayPassed && BaritoneContainerHelper.isBaritoneAvailable()) {
            Vec3 dropPos = drop.position();
            if (dropPos.distanceToSqr(ctx.mc.player.position()) > 1.21D
                    && (!ctx.baritoneGuard.isGoalActive()
                            || ctx.lastBaritoneGoalVec == null
                            || dropPos.distanceToSqr(ctx.lastBaritoneGoalVec) > 0.36D)) {
                ctx.setBaritoneGoal(new GoalNear(dropPos, 0.95D), dropPos);
            }
        }
    }

    private void resumeAfterTempDropPickup() {
        if (ctx.activeShulkerPos != null
                && ShulkerBoxUtils.isReachableShulker(ctx.mc, ctx.activeShulkerPos)
                && !ctx.fullOrFailedShulkers.contains(ctx.activeShulkerPos)) {
            openPlacedShulker(ctx.activeShulkerPos);
            return;
        }
        if (ctx.shulkerCraftBlockedInTask) {
            if (ctx.pendingCraftChunkLoadOnResume && ctx.nextCraftChunkIndex < ctx.craftChunks.size()) {
                ctx.pendingCraftChunkLoadOnResume = false;
                host.transitionToCraftChunk(ctx.nextCraftChunkIndex);
                return;
            }
            Debug.chat("§e[ShopHelper] 现场合成空潜影盒失败，结束剩余购买");
            host.finishTask();
            return;
        }
        beginShulkerPackingNow();
    }

    public void tickPackingResumeShop() {
        if (Tasks.getTick() < ctx.packCooldownUntilTick) {
            return;
        }
        if (ctx.mc.player.containerMenu != ctx.mc.player.inventoryMenu) {
            ctx.closeSilentContainerIfOpen();
            ctx.packCooldownUntilTick = Tasks.getTick() + 2;
            return;
        }
        if (ctx.pendingResumeCraftFromPack) {
            ctx.pendingResumeCraftFromPack = false;
            ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
            ctx.craftCooldownUntilTick = Tasks.getTick() + 1;
            return;
        }
        if (ctx.pendingCraftChunkLoadOnResume) {
            ctx.pendingCraftChunkLoadOnResume = false;
            if (ctx.nextCraftChunkIndex < ctx.craftChunks.size()) {
                host.loadCraftChunkIntoQueue(ctx.nextCraftChunkIndex);
                ctx.activeCraftChunkIndex = ctx.nextCraftChunkIndex;
                ctx.nextCraftChunkIndex++;
                if (!ctx.extractQueue.isEmpty()) {
                    ctx.pendingLaunchShopAfterExtract = !ctx.tradeQueue.isEmpty();
                    ctx.pendingOpenCraftAfterExtract = ctx.tradeQueue.isEmpty();
                    ctx.state = ShopTaskContext.State.EXTRACTING_PLACE;
                    ctx.extractCooldownUntilTick = Tasks.getTick() + 1;
                    return;
                }
                if (ctx.tradeQueue.isEmpty()) {
                    ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
                    ctx.craftStepIndex = 0;
                    ctx.remainingStepCrafts = -1;
                    ctx.craftCooldownUntilTick = Tasks.getTick() + 2;
                    ctx.skipThreeByThreeSteps = false;
                    return;
                }
            } else {
                host.finishTask();
                return;
            }
        }
        host.launchCurrentTradeQueueIntoShop();
    }
}
