package me.zuogeren.slimefunhelperplus.module.shophelper.engine;

import me.matl114.hacks.utils.move.goal.GoalBlockPos;
import me.matl114.hacks.utils.move.goal.GoalNearBlockPos;
import me.matl114.managers.Tasks;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.DynamicShopAdapter;
import me.zuogeren.slimefunhelperplus.util.BaritoneContainerHelper;
import me.zuogeren.slimefunhelperplus.util.BaritonePathGuard;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * 周围箱子/木桶/潜影盒内容物静默扫描子状态机。
 */
public final class ShopNearbyScanner {
    private final ShopTaskContext ctx;
    private final ShopTaskContext.ShopEngineHost host;

    public ShopNearbyScanner(ShopTaskContext ctx, ShopTaskContext.ShopEngineHost host) {
        this.ctx = ctx;
        this.host = host;
    }

    public void tick() {
        switch (ctx.state) {
            case SCAN_CHEST_NEXT -> tickScanChestNext();
            case SCAN_CHEST_MOVE -> tickScanChestMove();
            case SCAN_CHEST_OPEN -> tickScanChestOpen();
            case SCAN_CHEST_READ -> tickScanChestRead();
            case SCAN_CHEST_RETURN -> tickScanChestReturn();
            default -> {}
        }
    }

    public void onClosePacket() {
        ctx.waitKind = ShopTaskContext.WaitKind.NONE;
        ctx.currentNearbyScanPos = null;
        ctx.state = ShopTaskContext.State.SCAN_CHEST_NEXT;
    }

    public void onWaitTimeout() {
        ctx.closeSilentContainerIfOpen();
        ctx.currentNearbyScanPos = null;
        ctx.state = ShopTaskContext.State.SCAN_CHEST_NEXT;
    }

    private void tickScanChestNext() {
        if (ctx.mc.player.containerMenu != ctx.mc.player.inventoryMenu) {
            ctx.closeSilentContainerIfOpen();
            return;
        }
        while (!ctx.nearbyScanQueue.isEmpty()) {
            BlockPos pos = ctx.nearbyScanQueue.remove(0);
            if (!BaritoneContainerHelper.isOpenableChestOrBarrel(ctx.mc.level, pos)
                    && !ShulkerBoxUtils.isShulkerBlockAt(ctx.mc, pos)) {
                continue;
            }
            ctx.currentNearbyScanPos = pos;
            double distSqr = ctx.mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos));
            if (distSqr <= 16.0D
                    || (distSqr <= 20.25D && !BaritoneContainerHelper.isBaritoneAvailable())) {
                ctx.cancelBaritone();
                openNearbyScanContainer(pos);
                return;
            }
            if (BaritoneContainerHelper.isBaritoneAvailable()) {
                ctx.collectStartTick = Tasks.getTick();
                ctx.collectDeadlineTick = ctx.collectStartTick + 140;
                ctx.setBaritoneGoal(new GoalNearBlockPos(pos), Vec3.atCenterOf(pos));
                ctx.state = ShopTaskContext.State.SCAN_CHEST_MOVE;
                return;
            }
        }
        ctx.currentNearbyScanPos = null;
        beginScanChestReturn();
    }

    private void tickScanChestMove() {
        if (ctx.currentNearbyScanPos == null
                || (!BaritoneContainerHelper.isOpenableChestOrBarrel(
                                ctx.mc.level, ctx.currentNearbyScanPos)
                        && !ShulkerBoxUtils.isShulkerBlockAt(ctx.mc, ctx.currentNearbyScanPos))) {
            ctx.cancelBaritone();
            ctx.currentNearbyScanPos = null;
            ctx.state = ShopTaskContext.State.SCAN_CHEST_NEXT;
            return;
        }
        double distSqr = ctx.mc.player
                .getEyePosition()
                .distanceToSqr(Vec3.atCenterOf(ctx.currentNearbyScanPos));
        if (distSqr <= 16.0D) {
            ctx.cancelBaritone();
            openNearbyScanContainer(ctx.currentNearbyScanPos);
            return;
        }
        int now = Tasks.getTick();
        boolean stalled = now - ctx.collectStartTick >= 5 && !BaritonePathGuard.isPathingActive();
        if (now >= ctx.collectDeadlineTick || stalled) {
            ctx.cancelBaritone();
            if (distSqr <= 20.25D) {
                openNearbyScanContainer(ctx.currentNearbyScanPos);
            } else {
                ctx.currentNearbyScanPos = null;
                ctx.state = ShopTaskContext.State.SCAN_CHEST_NEXT;
            }
        }
    }

    private void openNearbyScanContainer(BlockPos pos) {
        ctx.closeSilentContainerIfOpen();
        ctx.state = ShopTaskContext.State.SCAN_CHEST_OPEN;
        host.beginWait(
                ShopTaskContext.WaitKind.OPEN_AND_CONTENT,
                ctx.module.responseTimeoutTicks.get());
        BaritoneContainerHelper.openContainer(ctx.mc, pos);
    }

    private void tickScanChestOpen() {
        AbstractContainerMenu menu = ctx.mc.player.containerMenu;
        if (menu == null || menu == ctx.mc.player.inventoryMenu) {
            ctx.currentNearbyScanPos = null;
            ctx.state = ShopTaskContext.State.SCAN_CHEST_NEXT;
            return;
        }
        ctx.state = ShopTaskContext.State.SCAN_CHEST_READ;
        tickScanChestRead();
    }

    private void tickScanChestRead() {
        AbstractContainerMenu menu = ctx.mc.player.containerMenu;
        if (menu != null && menu != ctx.mc.player.inventoryMenu) {
            int topSize = Math.min(DynamicShopAdapter.getTopSize(menu), menu.slots.size());
            for (int i = 0; i < topSize; i++) {
                ItemStack stack = menu.getSlot(i).getItem();
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                if (ShulkerBoxUtils.isShulkerBox(stack)) {
                    for (ItemStack inside : ShulkerBoxUtils.readShulkerContents(stack)) {
                        recordNearbyScannedItem(inside);
                    }
                } else {
                    recordNearbyScannedItem(stack);
                }
            }
            ctx.nearbyScanContainerCount++;
        }
        ctx.closeSilentContainerIfOpen();
        ctx.currentNearbyScanPos = null;
        ctx.state = ShopTaskContext.State.SCAN_CHEST_NEXT;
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
        ctx.nearbyScannedCounts.merge(key, cnt, Integer::sum);
        ctx.nearbyScanItemCount += cnt;
    }

    private void beginScanChestReturn() {
        ctx.closeSilentContainerIfOpen();
        ctx.cancelBaritone();
        if (!BaritoneContainerHelper.isBaritoneAvailable()
                || ctx.collectReturnPos == null
                || BaritoneContainerHelper.isAtReturnPosition(ctx.mc.player, ctx.collectReturnPos)) {
            host.finishTask();
            return;
        }
        ctx.collectStartTick = Tasks.getTick();
        ctx.collectDeadlineTick = ctx.collectStartTick + 140;
        ctx.setBaritoneGoal(
                new GoalBlockPos(ctx.collectReturnPos),
                Vec3.atBottomCenterOf(ctx.collectReturnPos));
        ctx.state = ShopTaskContext.State.SCAN_CHEST_RETURN;
    }

    private void tickScanChestReturn() {
        if (BaritoneContainerHelper.isAtReturnPosition(ctx.mc.player, ctx.collectReturnPos)) {
            ctx.cancelBaritone();
            host.finishTask();
            return;
        }
        int now = Tasks.getTick();
        boolean stalled = now - ctx.collectStartTick >= 5 && !BaritonePathGuard.isPathingActive();
        if (now >= ctx.collectDeadlineTick || stalled) {
            ctx.cancelBaritone();
            host.finishTask();
        }
    }
}
