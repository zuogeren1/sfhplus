package me.zuogeren.slimefunhelperplus.module.shophelper.engine;

import java.util.ArrayList;
import java.util.List;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.hacks.utils.move.goal.GoalBlockPos;
import me.matl114.hacks.utils.move.goal.GoalNear;
import me.matl114.hacks.utils.move.goal.GoalNearBlockPos;
import me.matl114.managers.Tasks;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.DynamicShopAdapter;
import me.zuogeren.slimefunhelperplus.util.BaritoneContainerHelper;
import me.zuogeren.slimefunhelperplus.util.BaritonePathGuard;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Baritone 自动挖起满潜影盒、寻路捡取、存箱与返回原位子状态机。
 */
public final class ShopBaritoneCollector {
    private final ShopTaskContext ctx;
    private final ShopTaskContext.ShopEngineHost host;

    public ShopBaritoneCollector(ShopTaskContext ctx, ShopTaskContext.ShopEngineHost host) {
        this.ctx = ctx;
        this.host = host;
    }

    public void beginBaritoneCollect(BlockPos shulkerPos, boolean finishAfter) {
        ctx.closeSilentContainerIfOpen();
        ctx.cancelBaritone();
        if (ctx.countEmptyLocalInventorySlots() <= 0) {
            if (!finishAfter) {
                Debug.chat("§e[ShopHelper] 背包已无空位，无法挖起并捡回满潜影盒，已保留在原地");
                ctx.fullOrFailedShulkers.add(shulkerPos);
                ctx.activeShulkerPos = null;
                ctx.state = ShopTaskContext.State.PACKING_PLACE;
                ctx.packCooldownUntilTick = Tasks.getTick() + 1;
            } else {
                Debug.chat("§e[ShopHelper] 背包已无空位，最后使用的潜影盒已保留在原地");
                ctx.collectFinalDone = true;
                host.finishTask();
            }
            return;
        }
        if (ctx.collectReturnPos == null) {
            ctx.collectReturnPos = ctx.mc.player.blockPosition();
        }
        ctx.collectTargetShulkerPos = shulkerPos;
        ctx.activeShulkerPos = null;
        ctx.targetChestPos = null;
        ctx.collectedShulkerSample = null;
        ctx.collectFinishAfter = finishAfter;
        ctx.collectBreakStarted = false;
        ctx.collectStoreWaitingSettle = false;
        ctx.collectStoreSlotIndex = -1;
        ctx.shulkerCountBeforeBreak = ShulkerBoxUtils.countAllShulkerBoxes(ctx.mc);
        ctx.preBreakNonEmptyShulkers.clear();
        ctx.preBreakNonEmptyShulkers.addAll(ShulkerBoxUtils.snapshotNonEmptyShulkers(ctx.mc));
        ctx.preBreakAllShulkers.clear();
        ctx.snapshotAllShulkersInto(ctx.preBreakAllShulkers);
        ctx.collectPickupDetected = false;
        ctx.collectAllowFallbackEmpty = false;
        ctx.collectStartTick = Tasks.getTick();
        ctx.collectDeadlineTick = ctx.collectStartTick + 140;
        ctx.state = ShopTaskContext.State.COLLECTING_BREAK;
        host.trace("begin baritone shulker collect at " + shulkerPos + ", finishAfter=" + finishAfter);
    }

    public void tick() {
        switch (ctx.state) {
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

    public void onClosePacket() {
        ctx.waitKind = ShopTaskContext.WaitKind.NONE;
        ctx.collectStoreWaitingSettle = false;
        if (ctx.targetChestPos != null && ctx.mc.level != null) {
            BaritoneContainerHelper.markChestAndConnectedExcluded(
                    ctx.mc.level, ctx.targetChestPos, ctx.fullOrFailedChests);
        }
        ctx.state = ShopTaskContext.State.COLLECTING_FIND_CHEST;
    }

    public void onWaitTimeout() {
        if (ctx.targetChestPos != null && ctx.mc.level != null) {
            BaritoneContainerHelper.markChestAndConnectedExcluded(
                    ctx.mc.level, ctx.targetChestPos, ctx.fullOrFailedChests);
        }
        ctx.closeSilentContainerIfOpen();
        ctx.state = ShopTaskContext.State.COLLECTING_FIND_CHEST;
    }

    private void tickCollectingBreak() {
        if (ctx.mc.player.containerMenu != ctx.mc.player.inventoryMenu) {
            ctx.closeSilentContainerIfOpen();
            return;
        }
        if (ctx.collectTargetShulkerPos == null
                || !ShulkerBoxUtils.isShulkerBlockAt(ctx.mc, ctx.collectTargetShulkerPos)) {
            ctx.cancelBaritone();
            if (ctx.mc.gameMode != null) {
                ctx.mc.gameMode.stopDestroyBlock();
            }
            ctx.collectStartTick = Tasks.getTick();
            ctx.collectDeadlineTick = ctx.collectStartTick + 30;
            ctx.state = ShopTaskContext.State.COLLECTING_FIND_DROP;
            tickCollectingFindDrop();
            return;
        }
        if (Tasks.getTick() >= ctx.collectDeadlineTick) {
            ctx.cancelBaritone();
            if (ctx.mc.gameMode != null) {
                ctx.mc.gameMode.stopDestroyBlock();
            }
            Debug.chat("§e[ShopHelper] 挖起潜影盒超时，已保留在原地继续任务");
            ctx.fullOrFailedShulkers.add(ctx.collectTargetShulkerPos);
            ctx.collectTargetShulkerPos = null;
            finishCollectingCycle();
            return;
        }
        if (ctx.mc.player
                        .getEyePosition()
                        .distanceToSqr(Vec3.atCenterOf(ctx.collectTargetShulkerPos))
                > 20.25D) {
            ctx.setBaritoneGoal(
                    new GoalNear(Vec3.atCenterOf(ctx.collectTargetShulkerPos), 2.5D),
                    Vec3.atCenterOf(ctx.collectTargetShulkerPos));
            return;
        }
        ctx.cancelBaritone();
        BaritoneContainerHelper.selectAndEquipBestTool(ctx.mc, ctx.collectTargetShulkerPos);
        Direction face =
                BaritoneContainerHelper.bestBreakFace(ctx.mc.player, ctx.collectTargetShulkerPos);
        if (!ctx.collectBreakStarted) {
            ctx.collectBreakStarted =
                    ctx.mc.gameMode.startDestroyBlock(ctx.collectTargetShulkerPos, face);
        } else {
            boolean continuing =
                    ctx.mc.gameMode.continueDestroyBlock(ctx.collectTargetShulkerPos, face);
            if (!continuing) {
                ctx.collectBreakStarted =
                        ctx.mc.gameMode.startDestroyBlock(ctx.collectTargetShulkerPos, face);
            }
        }
        ClientUtils.swing(ctx.mc.player, InteractionHand.MAIN_HAND);
    }

    private void tickCollectingFindDrop() {
        if (ctx.mc.player.containerMenu != ctx.mc.player.inventoryMenu) {
            ctx.closeSilentContainerIfOpen();
            return;
        }
        int now = Tasks.getTick();
        if (ctx.collectPickupDetected
                || ShulkerBoxUtils.countAllShulkerBoxes(ctx.mc) > ctx.shulkerCountBeforeBreak) {
            if (!ctx.collectPickupDetected) {
                ctx.collectPickupDetected = true;
                ctx.collectSettleUntilTick = now + 3;
                ctx.cancelBaritone();
            }
            ItemStack nonEmpty = findNewlyCollectedNonEmptySample();
            if (nonEmpty != null) {
                ctx.totalShulkersCollected++;
                if (ctx.collectTargetShulkerPos != null) {
                    ctx.fullOrFailedShulkers.remove(ctx.collectTargetShulkerPos);
                }
                ctx.collectedShulkerSample = nonEmpty;
                ctx.collectAllowFallbackEmpty = false;
                ctx.state = ShopTaskContext.State.COLLECTING_FIND_CHEST;
                tickCollectingFindChest();
                return;
            }
            if (now < ctx.collectSettleUntilTick) {
                return;
            }
            ctx.totalShulkersCollected++;
            if (ctx.collectTargetShulkerPos != null) {
                ctx.fullOrFailedShulkers.remove(ctx.collectTargetShulkerPos);
            }
            if (!ctx.collectFinishAfter) {
                ctx.collectedShulkerSample = findNewlyCollectedAnyShulkerSample();
                ctx.collectAllowFallbackEmpty = (ctx.collectedShulkerSample != null);
                ctx.state = ShopTaskContext.State.COLLECTING_FIND_CHEST;
                tickCollectingFindChest();
            } else {
                beginCollectingReturn();
            }
            return;
        }

        BlockPos anchor = ctx.collectTargetShulkerPos != null
                ? ctx.collectTargetShulkerPos
                : ctx.mc.player.blockPosition();
        ItemEntity drop = BaritoneContainerHelper.findDroppedShulker(ctx.mc.level, anchor, 6.0D);
        if (drop == null) {
            if (now >= ctx.collectDeadlineTick) {
                ctx.cancelBaritone();
                Debug.chat("§e[ShopHelper] 未检测到掉落的潜影盒，返回原位继续");
                beginCollectingReturn();
            }
            return;
        }

        if (!ctx.baritoneGuard.isGoalActive()) {
            ctx.collectStartTick = now;
            ctx.collectDeadlineTick = now + 180;
        }
        if (now >= ctx.collectDeadlineTick) {
            ctx.cancelBaritone();
            Debug.chat("§e[ShopHelper] Baritone 寻路捡取潜影盒超时，返回原位继续");
            beginCollectingReturn();
            return;
        }

        Vec3 dropPos = drop.position();
        boolean stalledNearDrop = ctx.baritoneGuard.isGoalActive()
                && now - ctx.collectStartTick >= 6
                && !BaritonePathGuard.isPathingActive();
        if (stalledNearDrop) {
            ctx.setBaritoneGoal(new GoalBlockPos(drop.blockPosition()), dropPos);
        } else if (!ctx.baritoneGuard.isGoalActive()
                || ctx.lastBaritoneGoalVec == null
                || dropPos.distanceToSqr(ctx.lastBaritoneGoalVec) > 0.36D) {
            ctx.setBaritoneGoal(new GoalNear(dropPos, 1.15D), dropPos);
        }
    }

    @Nullable
    private ItemStack findNewlyCollectedAnyShulkerSample() {
        List<ItemStack> current = new ArrayList<>();
        ctx.snapshotAllShulkersInto(current);
        List<ItemStack> remainingExisting = new ArrayList<>(ctx.preBreakAllShulkers);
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
        List<ItemStack> current = ShulkerBoxUtils.snapshotNonEmptyShulkers(ctx.mc);
        List<ItemStack> remainingExisting = new ArrayList<>(ctx.preBreakNonEmptyShulkers);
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
        if (ctx.mc.player.containerMenu != ctx.mc.player.inventoryMenu) {
            ctx.closeSilentContainerIfOpen();
            return;
        }
        BlockPos origin = ctx.collectReturnPos != null
                ? ctx.collectReturnPos
                : ctx.mc.player.blockPosition();
        BlockPos chest = BaritoneContainerHelper.findNearestAvailableChest(
                ctx.mc, origin, 6, ctx.fullOrFailedChests);
        if (chest == null) {
            Debug.chat("§e[ShopHelper] 周围 6 格内未找到有空位的箱子/木桶，满潜影盒已保留在背包");
            beginCollectingReturn();
            return;
        }
        ctx.targetChestPos = chest;
        if (ctx.mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(chest)) > 16.0D) {
            ctx.collectStartTick = Tasks.getTick();
            ctx.collectDeadlineTick = ctx.collectStartTick + 160;
            ctx.setBaritoneGoal(new GoalNearBlockPos(chest), Vec3.atCenterOf(chest));
            ctx.state = ShopTaskContext.State.COLLECTING_MOVE_TO_CHEST;
            return;
        }
        ctx.cancelBaritone();
        openTargetChestNow();
    }

    private void tickCollectingMoveToChest() {
        if (ctx.targetChestPos == null
                || !BaritoneContainerHelper.isOpenableChestOrBarrel(ctx.mc.level, ctx.targetChestPos)) {
            ctx.cancelBaritone();
            if (ctx.targetChestPos != null) {
                BaritoneContainerHelper.markChestAndConnectedExcluded(
                        ctx.mc.level, ctx.targetChestPos, ctx.fullOrFailedChests);
            }
            ctx.state = ShopTaskContext.State.COLLECTING_FIND_CHEST;
            return;
        }
        double distSqr = ctx.mc.player
                .getEyePosition()
                .distanceToSqr(Vec3.atCenterOf(ctx.targetChestPos));
        if (distSqr <= 16.0D) {
            ctx.cancelBaritone();
            openTargetChestNow();
            return;
        }
        int now = Tasks.getTick();
        boolean stalled = now - ctx.collectStartTick >= 5 && !BaritonePathGuard.isPathingActive();
        if (now >= ctx.collectDeadlineTick || stalled) {
            ctx.cancelBaritone();
            if (distSqr <= 20.25D) {
                openTargetChestNow();
            } else {
                BaritoneContainerHelper.markChestAndConnectedExcluded(
                        ctx.mc.level, ctx.targetChestPos, ctx.fullOrFailedChests);
                ctx.state = ShopTaskContext.State.COLLECTING_FIND_CHEST;
            }
        }
    }

    private void openTargetChestNow() {
        if (ctx.targetChestPos == null || ctx.mc.gameMode == null || ctx.mc.player == null) {
            beginCollectingReturn();
            return;
        }
        ctx.closeSilentContainerIfOpen();
        ctx.state = ShopTaskContext.State.COLLECTING_OPEN_CHEST;
        ctx.collectStoreWaitingSettle = false;
        ctx.collectStoreSlotIndex = -1;
        host.beginWait(
                ShopTaskContext.WaitKind.OPEN_AND_CONTENT,
                ctx.module.responseTimeoutTicks.get());
        BaritoneContainerHelper.openContainer(ctx.mc, ctx.targetChestPos);
    }

    private void tickCollectingOpenChest() {
        AbstractContainerMenu menu = ctx.mc.player.containerMenu;
        if (menu == null || menu == ctx.mc.player.inventoryMenu) {
            BaritoneContainerHelper.markChestAndConnectedExcluded(
                    ctx.mc.level, ctx.targetChestPos, ctx.fullOrFailedChests);
            ctx.state = ShopTaskContext.State.COLLECTING_FIND_CHEST;
            return;
        }
        ctx.state = ShopTaskContext.State.COLLECTING_STORE_CHEST;
        tickCollectingStoreChest();
    }

    private void tickCollectingStoreChest() {
        AbstractContainerMenu menu = ctx.mc.player.containerMenu;
        if (menu == null || menu == ctx.mc.player.inventoryMenu) {
            BaritoneContainerHelper.markChestAndConnectedExcluded(
                    ctx.mc.level, ctx.targetChestPos, ctx.fullOrFailedChests);
            ctx.state = ShopTaskContext.State.COLLECTING_FIND_CHEST;
            return;
        }
        int now = Tasks.getTick();
        if (ctx.collectStoreWaitingSettle) {
            boolean moved = ctx.collectStoreSlotIndex >= 0
                    && ctx.collectStoreSlotIndex < menu.slots.size()
                    && menu.getSlot(ctx.collectStoreSlotIndex).getItem().isEmpty();
            if (moved) {
                ctx.collectStoreWaitingSettle = false;
                ctx.totalShulkersStoredInChest++;
                ctx.closeSilentContainerIfOpen();
                beginCollectingReturn();
                return;
            }
            if (now < ctx.collectSettleUntilTick
                    && !(ctx.sawAnySlotPacket && now - ctx.lastSlotPacketTick >= 1)) {
                return;
            }
            ctx.collectStoreWaitingSettle = false;
            BaritoneContainerHelper.markChestAndConnectedExcluded(
                    ctx.mc.level, ctx.targetChestPos, ctx.fullOrFailedChests);
            ctx.closeSilentContainerIfOpen();
            ctx.state = ShopTaskContext.State.COLLECTING_FIND_CHEST;
            return;
        }

        int topSize = DynamicShopAdapter.getTopSize(menu);
        int emptyTop = BaritoneContainerHelper.findEmptyTopSlot(menu, topSize);
        if (emptyTop < 0) {
            BaritoneContainerHelper.markChestAndConnectedExcluded(
                    ctx.mc.level, ctx.targetChestPos, ctx.fullOrFailedChests);
            ctx.closeSilentContainerIfOpen();
            ctx.state = ShopTaskContext.State.COLLECTING_FIND_CHEST;
            return;
        }

        int invSlot = BaritoneContainerHelper.findCollectedShulkerSlot(
                menu,
                topSize,
                ctx.preBreakNonEmptyShulkers,
                ctx.collectedShulkerSample,
                ctx.collectAllowFallbackEmpty);
        if (invSlot < 0) {
            ctx.closeSilentContainerIfOpen();
            beginCollectingReturn();
            return;
        }
        ctx.collectStoreSlotIndex = invSlot;
        ctx.collectStoreWaitingSettle = true;
        ctx.sawAnySlotPacket = false;
        ctx.collectSettleUntilTick = now + 4;
        host.sendClick(menu, invSlot, 0, ContainerInput.QUICK_MOVE);
    }

    private void beginCollectingReturn() {
        ctx.closeSilentContainerIfOpen();
        ctx.cancelBaritone();
        if (ctx.collectReturnPos == null
                || BaritoneContainerHelper.isAtReturnPosition(ctx.mc.player, ctx.collectReturnPos)) {
            finishCollectingCycle();
            return;
        }
        ctx.collectStartTick = Tasks.getTick();
        ctx.collectDeadlineTick = ctx.collectStartTick + 160;
        ctx.setBaritoneGoal(
                new GoalBlockPos(ctx.collectReturnPos),
                Vec3.atBottomCenterOf(ctx.collectReturnPos));
        ctx.state = ShopTaskContext.State.COLLECTING_RETURN;
    }

    private void tickCollectingReturn() {
        if (BaritoneContainerHelper.isAtReturnPosition(ctx.mc.player, ctx.collectReturnPos)) {
            ctx.cancelBaritone();
            finishCollectingCycle();
            return;
        }
        int now = Tasks.getTick();
        boolean stalled = now - ctx.collectStartTick >= 5 && !BaritonePathGuard.isPathingActive();
        if (now >= ctx.collectDeadlineTick || stalled) {
            ctx.cancelBaritone();
            if (!BaritoneContainerHelper.isAtReturnPosition(ctx.mc.player, ctx.collectReturnPos)) {
                Debug.chat("§e[ShopHelper] Baritone 返回原位未完全到位，继续任务");
            }
            finishCollectingCycle();
        }
    }

    private void finishCollectingCycle() {
        ctx.cancelBaritone();
        ctx.collectTargetShulkerPos = null;
        ctx.targetChestPos = null;
        ctx.collectedShulkerSample = null;
        if (ctx.collectFinishAfter) {
            ctx.collectFinalDone = true;
            host.finishTask();
            return;
        }
        if (!ctx.hasAnyPackableBatchBought()) {
            ctx.state = ShopTaskContext.State.PACKING_RESUME_SHOP;
            ctx.packCooldownUntilTick = Tasks.getTick() + 1;
            return;
        }
        ctx.state = ShopTaskContext.State.PACKING_PLACE;
        ctx.packCooldownUntilTick = Tasks.getTick() + 1;
    }
}
