package me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import me.matl114.hacks.InvTasks;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.ActiveGoal;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.Phase;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.RemoteContainerOps;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 容器内取物处理器：负责散装直取、箱内潜影盒拆盒/整盒取走决策与移动增量核对。
 */
final class FetchWithdrawHandler {
    private static final int WITHDRAW_STARTED_UNPACK = Integer.MIN_VALUE;

    private final MaterialFetchEngine engine;

    FetchWithdrawHandler(MaterialFetchEngine engine) {
        this.engine = engine;
    }

    void tickWithdrawItems() {
        AbstractContainerMenu menu = engine.mc.player.containerMenu;
        if (engine.currentTarget == null || menu == null || menu == engine.mc.player.inventoryMenu) {
            engine.handleTargetFailed();
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        int clicked = withdrawOneMatchingSlot(menu, topSize);
        if (clicked == WITHDRAW_STARTED_UNPACK) {
            return;
        }
        if (clicked > 0) {
            engine.actionCooldown = engine.module.fetchClickDelayTicks.get();
            if (engine.packAfterPrepGoals && !engine.hasRemainingPrepGoals()) {
                // 按需备盒目标已取足，立刻关箱回装箱阶段，避免多等一拍把仍有余量的仓库箱误标耗尽
                engine.packClosePendingTicks = 1;
                engine.phase = Phase.CLOSE_SYNC;
                return;
            }
            if (!engine.packAfterPrepGoals
                    && engine.module.fetchAutoPackEmptyShulker.get()
                    && engine.countEmptyMainSlots() <= engine.module.fetchReserveEmptySlots.get()
                    && engine.hasPackableCollectedItemsInInv()) {
                engine.packClosePendingTicks = 1;
                engine.phase = Phase.CLOSE_SYNC;
            }
            return;
        }
        // 仅当箱内已无任何需要物品时才标记穷尽；若仅因背包已满装不下或按需备盒已满足，保留该箱供后续取货
        if (clicked == 0 && (!engine.packAfterPrepGoals || engine.hasRemainingPrepGoals())) {
            engine.depletedOrFailed.add(engine.currentTarget);
        } else if (clicked < 0 && !engine.packAfterPrepGoals) {
            engine.packNeededAfterWithdraw = true;
        }
        engine.packClosePendingTicks = 1;
        engine.phase = Phase.CLOSE_SYNC;
    }

    private int withdrawOneMatchingSlot(AbstractContainerMenu menu, int topSize) {
        boolean blockedByFull = false;
        boolean unpackMode = engine.module.fetchShulkerBoxes.get() && engine.module.fetchUnpackShulkerBoxes.get();
        // 先取散装；散装无命中时再处理箱内非空潜影盒（拆盒模式支持普通与备盒材料，整盒取走仅用于普通材料）
        int passCount = (engine.module.fetchShulkerBoxes.get() && (unpackMode || !engine.packAfterPrepGoals)) ? 2 : 1;
        for (int pass = 0; pass < passCount; pass++) {
            for (int slotIdx = 0; slotIdx < topSize && slotIdx < menu.slots.size(); slotIdx++) {
                ItemStack stack = menu.getSlot(slotIdx).getItem();
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                if (pass == 0) {
                    // 散装取物阶段不匹配装有物品的潜影盒或粘液自定义盒，避免误拿非空盒充当空潜影盒/投影潜影盒材料
                    if (ShulkerBoxUtils.isShulkerBox(stack)
                            && (!ShulkerBoxUtils.isEmptyShulkerBox(stack)
                                    || ItemMatchUtils.getSlimefunId(stack) != null)) {
                        continue;
                    }
                    String key = ItemMatchUtils.toCacheKey(stack);
                    ActiveGoal prepGoal = engine.prepGoals.get(key);
                    ActiveGoal goal = engine.packAfterPrepGoals ? null : engine.goals.get(key);
                    int prepNeed = prepGoal != null ? Math.max(0, prepGoal.remaining) : 0;
                    int mainNeed = goal != null ? Math.max(0, goal.remaining) : 0;
                    int totalNeed = prepNeed + mainNeed;
                    if (totalNeed <= 0) {
                        continue;
                    }
                    if (!FetchInventoryHelper.playerMenuCanAccept(menu, topSize, stack)) {
                        blockedByFull = true;
                        continue;
                    }
                    int moved = transferUpToAmount(menu, topSize, slotIdx, stack, totalNeed, key);
                    if (moved <= 0) {
                        blockedByFull = true;
                        continue;
                    }
                    recordWithdrawnAmount(key, moved, prepGoal, prepNeed, goal, mainNeed);
                    return moved;
                } else if (ShulkerBoxUtils.isNonEmptyShulkerBox(stack)
                        && ItemMatchUtils.getSlimefunId(stack) == null) {
                    Map<String, Integer> insideNeeds = new LinkedHashMap<>();
                    List<ItemStack> matchingSamples = new ArrayList<>();
                    for (ItemStack inside : ShulkerBoxUtils.readShulkerContents(stack)) {
                        if (inside == null || inside.isEmpty()) {
                            continue;
                        }
                        String ik = ItemMatchUtils.toCacheKey(inside);
                        ActiveGoal prepGoal = unpackMode ? engine.prepGoals.get(ik) : null;
                        ActiveGoal goal = engine.packAfterPrepGoals ? null : engine.goals.get(ik);
                        int need = (prepGoal != null ? Math.max(0, prepGoal.remaining) : 0)
                                + (goal != null ? Math.max(0, goal.remaining) : 0);
                        if (need > 0) {
                            insideNeeds.merge(ik, inside.getCount(), Integer::sum);
                            matchingSamples.add(inside);
                        }
                    }
                    if (insideNeeds.isEmpty()) {
                        continue;
                    }
                    if (unpackMode) {
                        if (engine.unpackController.isFailedSlot(engine.currentTarget, slotIdx)) {
                            continue;
                        }
                        if (!FetchInventoryHelper.canBorrowAndExtractFromShulker(menu, topSize, matchingSamples)) {
                            blockedByFull = true;
                            continue;
                        }
                        if (!engine.module.fetchQuickShulkerEnabled.get()
                                && ShulkerBoxUtils.findPlacementTarget(engine.mc, engine.badPlacePositions) == null) {
                            engine.unpackController.markFailedSlot(engine.currentTarget, slotIdx);
                            // 缺少放盒空位属于临时阻断而非箱子耗尽，避免误将同箱其他直取物标空
                            blockedByFull = true;
                            Debug.chat("§e[LitematicaHelper] 附近找不到可放置潜影盒的空位，跳过拆盒");
                            continue;
                        }
                        engine.unpackController.beginBorrowShulkerForUnpack(menu, slotIdx, stack);
                        return WITHDRAW_STARTED_UNPACK;
                    }
                    if (!FetchInventoryHelper.playerMenuCanAccept(menu, topSize, stack)) {
                        blockedByFull = true;
                        continue;
                    }
                    int beforeBoxCount = stack.getCount();
                    engine.mc.gameMode.handleContainerInput(
                            menu.containerId, slotIdx, 0, ContainerInput.QUICK_MOVE, engine.mc.player);
                    if (menu.getSlot(slotIdx).getItem().getCount() >= beforeBoxCount) {
                        blockedByFull = true;
                        continue;
                    }
                    int counted = 0;
                    for (Map.Entry<String, Integer> e : insideNeeds.entrySet()) {
                        ActiveGoal goal = engine.goals.get(e.getKey());
                        if (goal != null && goal.remaining > 0) {
                            int take = Math.min(goal.remaining, e.getValue());
                            goal.collected += take;
                            goal.remaining = Math.max(0, goal.remaining - take);
                            counted += take;
                            engine.totalCollectedItems += take;
                            engine.collectedItemKeys.add(e.getKey());
                        }
                    }
                    engine.updateProgress("§b[LitematicaHelper] §3整盒取走潜影盒 §7(折合 " + counted + " 个)");
                    return Math.max(1, counted);
                }
            }
        }
        return blockedByFull ? -1 : 0;
    }

    void recordWithdrawnAmount(
            String key,
            int moved,
            @Nullable ActiveGoal prepGoal,
            int prepNeed,
            @Nullable ActiveGoal goal,
            int mainNeed) {
        int prepTake = prepNeed > 0 ? Math.min(prepNeed, moved) : 0;
        if (prepTake > 0 && prepGoal != null) {
            prepGoal.collected += prepTake;
            prepGoal.remaining = Math.max(0, prepGoal.remaining - prepTake);
        }
        int goalTake = mainNeed > 0 ? Math.min(mainNeed, Math.max(0, moved - prepTake)) : 0;
        if (goalTake > 0 && goal != null) {
            goal.collected += goalTake;
            goal.remaining = Math.max(0, goal.remaining - goalTake);
            engine.totalCollectedItems += goalTake;
            engine.collectedItemKeys.add(key);
            if (ShulkerBoxUtils.isShulkerBox(goal.sample)) {
                engine.schematicShulkerReserved.merge(key, goalTake, Integer::sum);
            }
        }
        if (goalTake > 0 && goal != null) {
            engine.updateProgress("§b[LitematicaHelper] §3收集 §f" + goal.displayName + " §7(已收 " + engine.totalCollectedItems + ")");
        } else if (prepTake > 0 && prepGoal != null) {
            String prepTag = ShulkerBoxUtils.isShulkerBox(prepGoal.sample) ? "取空潜影盒" : "取合盒材料";
            engine.updateProgress(String.format(
                    "§b[LitematicaHelper] §d%s §f%s §7(%d/%d)",
                    prepTag,
                    prepGoal.displayName,
                    prepGoal.collected,
                    prepGoal.requested));
        }
    }

    int transferUpToAmount(
            AbstractContainerMenu menu,
            int topSize,
            int fromSlot,
            ItemStack stack,
            int desiredAmount,
            String key) {
        if (desiredAmount <= 0 || stack == null || stack.isEmpty()) {
            return 0;
        }
        int beforeInv = FetchInventoryHelper.countPlayerItemInMenu(menu, topSize, key);
        int beforeSlotCount = stack.getCount();
        if (beforeSlotCount <= desiredAmount) {
            engine.mc.gameMode.handleContainerInput(
                    menu.containerId, fromSlot, 0, ContainerInput.QUICK_MOVE, engine.mc.player);
        } else {
            if (!menu.getCarried().isEmpty()) {
                return 0;
            }
            int toSlot = FetchInventoryHelper.findMainInvTargetSlot(menu, topSize, stack);
            if (toSlot < 0) {
                return 0;
            }
            ItemStack toStack = menu.getSlot(toSlot).getItem();
            int maxStack = Math.max(1, stack.getMaxStackSize());
            int spaceInTarget = toStack.isEmpty() ? maxStack : Math.max(0, maxStack - toStack.getCount());
            int moveNow = Math.min(desiredAmount, spaceInTarget);
            if (moveNow <= 0) {
                return 0;
            }
            InvTasks.moveStackFromToAmount(menu, fromSlot, toSlot, moveNow);
            if (!menu.getCarried().isEmpty()) {
                engine.mc.gameMode.handleContainerInput(
                        menu.containerId, fromSlot, 0, ContainerInput.PICKUP, engine.mc.player);
            }
        }
        int afterInv = FetchInventoryHelper.countPlayerItemInMenu(menu, topSize, key);
        int moved = Math.max(0, afterInv - beforeInv);
        if (moved <= 0) {
            int afterSlotCount = menu.getSlot(fromSlot).getItem().getCount();
            moved = Math.max(0, beforeSlotCount - afterSlotCount);
        }
        return moved;
    }
}
