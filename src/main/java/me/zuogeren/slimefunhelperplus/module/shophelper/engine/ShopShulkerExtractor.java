package me.zuogeren.slimefunhelperplus.module.shophelper.engine;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.matl114.hacks.InvTasks;
import me.matl114.managers.Tasks;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.DynamicShopAdapter;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import me.zuogeren.slimefunhelperplus.util.craft.AutoCrafter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.phys.BlockHitResult;

/**
 * 背包内非空潜影盒放置与复用材料取出子状态机。
 */
public final class ShopShulkerExtractor {
    private final ShopTaskContext ctx;
    private final ShopTaskContext.ShopEngineHost host;

    public ShopShulkerExtractor(ShopTaskContext ctx, ShopTaskContext.ShopEngineHost host) {
        this.ctx = ctx;
        this.host = host;
    }

    public void tickExtractingPlace() {
        if (Tasks.getTick() < ctx.extractCooldownUntilTick) {
            return;
        }
        if (!ctx.hasPendingExtracts()) {
            finishExtractionPhase();
            return;
        }
        if (ctx.mc.player.containerMenu != ctx.mc.player.inventoryMenu) {
            ctx.closeSilentContainerIfOpen();
            ctx.extractCooldownUntilTick = Tasks.getTick() + 1;
            return;
        }
        // 1) 优先复用本轮已放在地面且可触及的同批材料潜影盒
        for (Map.Entry<BlockPos, List<ItemStack>> entry : ctx.placedSourceShulkers.entrySet()) {
            BlockPos pos = entry.getKey();
            if (ctx.failedSourceShulkers.contains(pos)
                    || !ShulkerBoxUtils.isReachableShulker(ctx.mc, pos)) {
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
            for (ShopTaskContext.ExtractTarget t : ctx.extractQueue) {
                if (t.remainingCount > 0) {
                    ctx.skippedLabels.add(t.label + "（潜影盒中未找到足够材料 ×" + t.remainingCount + "）");
                    t.remainingCount = 0;
                }
            }
            finishExtractionPhase();
            return;
        }
        Set<BlockPos> excluded = new HashSet<>(ctx.failedSourceShulkers);
        excluded.addAll(ctx.placedSourceShulkers.keySet());
        excluded.addAll(ctx.fullOrFailedShulkers);
        if (ctx.activeShulkerPos != null) {
            excluded.add(ctx.activeShulkerPos);
        }
        BlockHitResult hit = ShulkerBoxUtils.findPlacementTarget(ctx.mc, excluded, true);
        if (hit == null) {
            Debug.chat("§e[ShopHelper] 附近找不到可放置材料潜影盒的位置，跳过取盒继续购买");
            finishExtractionPhase();
            return;
        }
        BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
        List<ItemStack> snapshot = ShulkerBoxUtils.readShulkerContents(
                ctx.mc.player.getInventory().getItem(shulkerSlot));
        if (!ShulkerBoxUtils.placeFromSlot(
                ctx.mc, shulkerSlot, hit, ShulkerBoxUtils::isNonEmptyShulkerBox)) {
            ctx.failedSourceShulkers.add(placePos);
            ctx.extractCooldownUntilTick = Tasks.getTick() + 2;
            return;
        }
        ctx.pendingExtractShulkerPos = placePos;
        ctx.pendingSourceContents = snapshot;
        ctx.extractDeadlineTick = Tasks.getTick() + 20;
        ctx.state = ShopTaskContext.State.EXTRACTING_PLACE_WAIT;
    }

    public void tickExtractingPlaceWait() {
        if (ctx.mc.level != null
                && ctx.pendingExtractShulkerPos != null
                && ctx.mc.level.getBlockState(ctx.pendingExtractShulkerPos).getBlock()
                        instanceof ShulkerBoxBlock) {
            BlockPos pos = ctx.pendingExtractShulkerPos;
            ctx.pendingExtractShulkerPos = null;
            ctx.placedSourceShulkers.put(pos, ctx.pendingSourceContents);
            ctx.pendingSourceContents = List.of();
            openExtractShulker(pos);
            return;
        }
        if (Tasks.getTick() >= ctx.extractDeadlineTick) {
            if (ctx.pendingExtractShulkerPos != null) {
                ctx.failedSourceShulkers.add(ctx.pendingExtractShulkerPos);
                ctx.pendingExtractShulkerPos = null;
            }
            ctx.pendingSourceContents = List.of();
            ctx.extractPlaceRetries++;
            if (ctx.extractPlaceRetries <= 2) {
                ctx.state = ShopTaskContext.State.EXTRACTING_PLACE;
                ctx.extractCooldownUntilTick = Tasks.getTick() + 1;
            } else {
                Debug.chat("§e[ShopHelper] 放置材料潜影盒超时，跳过取盒继续后续流程");
                finishExtractionPhase();
            }
        }
    }

    private void openExtractShulker(BlockPos pos) {
        if (ctx.mc.gameMode == null || ctx.mc.player == null || pos == null) {
            finishExtractionPhase();
            return;
        }
        if (!pos.equals(ctx.activeExtractShulkerPos)) {
            ctx.extractNoMoveRetries = 0;
        }
        ctx.activeExtractShulkerPos = pos;
        ctx.extractWaitingFinalSettle = false;
        ctx.clickedInExtractShulker = false;
        ctx.state = ShopTaskContext.State.EXTRACTING_TAKE;
        host.beginWait(
                ShopTaskContext.WaitKind.OPEN_AND_CONTENT,
                ctx.module.responseTimeoutTicks.get());
        ctx.mc.gameMode.useItemOn(
                ctx.mc.player, InteractionHand.MAIN_HAND, ShulkerBoxUtils.openHitResult(pos));
    }

    public void tickExtractingTake() {
        AbstractContainerMenu menu = ctx.mc.player.containerMenu;
        if (menu == null || menu == ctx.mc.player.inventoryMenu) {
            ctx.state = ShopTaskContext.State.EXTRACTING_PLACE;
            ctx.extractCooldownUntilTick = Tasks.getTick() + 1;
            return;
        }
        int now = Tasks.getTick();
        if (ctx.extractWaitingFinalSettle) {
            if (now < ctx.extractSettleUntilTick
                    && !(ctx.sawAnySlotPacket && now - ctx.lastSlotPacketTick >= 1)) {
                return;
            }
            ctx.extractWaitingFinalSettle = false;
            ctx.clickedInExtractShulker = false;
            if (ctx.activeExtractShulkerPos != null) {
                ctx.placedSourceShulkers.put(
                        ctx.activeExtractShulkerPos, ShopTaskContext.snapshotTopSlots(menu));
            }
            ctx.closeSilentContainerIfOpen();
            if (ctx.hasPendingExtracts()) {
                ctx.state = ShopTaskContext.State.EXTRACTING_PLACE;
                ctx.extractCooldownUntilTick = now + 1;
            } else {
                finishExtractionPhase();
            }
            return;
        }

        int topSize = DynamicShopAdapter.getTopSize(menu);
        int delay = Math.max(0, ctx.module.shulkerPackDelayTicks.get());
        int maxMoves = delay == 0 ? 27 : 1;
        boolean invFull = false;
        boolean moveFailed = false;

        for (int move = 0; move < maxMoves; move++) {
            int foundSlot = -1;
            ShopTaskContext.ExtractTarget foundTarget = null;
            for (int slotIdx = 0; slotIdx < topSize; slotIdx++) {
                ItemStack slotStack = menu.getSlot(slotIdx).getItem();
                if (slotStack.isEmpty()) {
                    continue;
                }
                for (ShopTaskContext.ExtractTarget t : ctx.extractQueue) {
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
            int destSlot = ShulkerBoxUtils.findPlayerExtractTargetSlot(menu, topSize, slotStack);
            if (destSlot < 0) {
                invFull = true;
                break;
            }
            int takeAmount = Math.min(slotStack.getCount(), foundTarget.remainingCount);
            int beforeInInv = AutoCrafter.countMatchingInPlayerSlots(menu, foundTarget.sample);
            ctx.lastExtractClickTick = now;
            if (slotStack.getCount() <= foundTarget.remainingCount) {
                host.sendClick(menu, foundSlot, 0, ContainerInput.QUICK_MOVE);
            } else {
                InvTasks.moveStackFromToAmount(menu, foundSlot, destSlot, takeAmount);
            }
            ctx.clickedInExtractShulker = true;
            int afterInInv = AutoCrafter.countMatchingInPlayerSlots(menu, foundTarget.sample);
            int moved = Math.max(0, afterInInv - beforeInInv);
            if (moved > 0) {
                ctx.extractNoMoveRetries = 0;
                foundTarget.remainingCount = Math.max(0, foundTarget.remainingCount - moved);
                ctx.totalExtractedCount += moved;
            } else {
                moveFailed = true;
                break;
            }
        }

        if (ctx.activeExtractShulkerPos != null) {
            ctx.placedSourceShulkers.put(
                    ctx.activeExtractShulkerPos, ShopTaskContext.snapshotTopSlots(menu));
        }
        if (invFull) {
            Debug.chat("§e[ShopHelper] 背包空间不足，仅取出部分潜影盒材料");
            ctx.closeSilentContainerIfOpen();
            finishExtractionPhase();
            return;
        }
        if (moveFailed) {
            // 连续无进展达到 3 次时跳过该潜影盒，防止服务端拒绝移出导致死循环
            ctx.extractNoMoveRetries++;
            if (ctx.extractNoMoveRetries >= 3) {
                if (ctx.activeExtractShulkerPos != null) {
                    ctx.failedSourceShulkers.add(ctx.activeExtractShulkerPos);
                }
                ctx.extractNoMoveRetries = 0;
                ctx.extractWaitingFinalSettle = false;
                ctx.clickedInExtractShulker = false;
                Debug.chat("§e[ShopHelper] 从潜影盒取出材料连续无进展，跳过该潜影盒");
                ctx.closeSilentContainerIfOpen();
                if (ctx.hasPendingExtracts()) {
                    ctx.state = ShopTaskContext.State.EXTRACTING_PLACE;
                    ctx.extractCooldownUntilTick = now + 1;
                } else {
                    finishExtractionPhase();
                }
                return;
            }
            if (delay > 0) {
                return;
            }
            ctx.extractWaitingFinalSettle = true;
            ctx.sawAnySlotPacket = false;
            ctx.extractSettleUntilTick = now + 2;
            return;
        }
        boolean moreInThisBox = false;
        if (ctx.hasPendingExtracts()) {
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
        if (ctx.clickedInExtractShulker) {
            ctx.extractWaitingFinalSettle = true;
            ctx.sawAnySlotPacket = false;
            ctx.extractSettleUntilTick = now + 2;
            return;
        }
        ctx.closeSilentContainerIfOpen();
        if (ctx.hasPendingExtracts()) {
            ctx.state = ShopTaskContext.State.EXTRACTING_PLACE;
            ctx.extractCooldownUntilTick = now + 1;
        } else {
            finishExtractionPhase();
        }
    }

    private void finishExtractionPhase() {
        ctx.closeSilentContainerIfOpen();
        ctx.extractQueue.clear();
        ctx.activeExtractShulkerPos = null;
        ctx.extractNoMoveRetries = 0;
        if (ctx.pendingLaunchShopAfterExtract && !ctx.tradeQueue.isEmpty()) {
            ctx.pendingLaunchShopAfterExtract = false;
            ctx.pendingOpenCraftAfterExtract = false;
            host.launchCurrentTradeQueueIntoShop();
            return;
        }
        ctx.pendingLaunchShopAfterExtract = false;
        if (ctx.pendingOpenCraftAfterExtract) {
            ctx.pendingOpenCraftAfterExtract = false;
            if (ctx.activeCraftChunkIndex >= 0
                    && ctx.activeCraftChunkIndex < ctx.craftChunks.size()) {
                ctx.state = ShopTaskContext.State.CRAFTING_PREPARE;
                ctx.craftStepIndex = 0;
                ctx.remainingStepCrafts = -1;
                ctx.craftCooldownUntilTick = Tasks.getTick() + 1;
                ctx.skipThreeByThreeSteps = false;
                return;
            }
            if (ctx.nextCraftChunkIndex < ctx.craftChunks.size()) {
                host.transitionToCraftChunk(ctx.nextCraftChunkIndex);
                return;
            }
        }
        ctx.pendingOpenCraftAfterExtract = false;
        host.finishTask();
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
        for (ShopTaskContext.ExtractTarget t : ctx.extractQueue) {
            if (t.remainingCount > 0 && ShopItemMatcher.sameTradeItem(stack, t.sample)) {
                return true;
            }
        }
        return false;
    }

    private int findMatchingSourceShulkerSlot() {
        if (ctx.mc.player == null) {
            return -1;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack stack = ctx.mc.player.getInventory().getItem(i);
            if (!ShulkerBoxUtils.isNonEmptyShulkerBox(stack)) {
                continue;
            }
            if (containsAnyNeededExtract(ShulkerBoxUtils.readShulkerContents(stack))) {
                return i;
            }
        }
        return -1;
    }
}
