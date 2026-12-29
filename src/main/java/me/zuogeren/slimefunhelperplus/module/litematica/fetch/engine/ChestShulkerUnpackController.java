package me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.hacks.utils.move.goal.GoalBlockPos;
import me.matl114.utils.Debug;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchTravelMode;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchWhitelistStore;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.QuickShulkerMode;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.ActiveGoal;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.Phase;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.RemoteContainerOps;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.SelectionChestFinder;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.TeleportRoute;
import me.zuogeren.slimefunhelperplus.util.BaritoneContainerHelper;
import me.zuogeren.slimefunhelperplus.util.BaritonePathGuard;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import me.zuogeren.slimefunhelperplus.util.SilentContainerUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 投影自动收集子控制器：负责从仓库箱内借出非空潜影盒、精确拆取所需材料并放回原箱。
 */
final class ChestShulkerUnpackController {
    private final MaterialFetchEngine engine;

    @Nullable
    private ContainerPosition unpackOriginChest;
    @Nullable
    private BlockPos unpackOriginBlock;
    private int unpackOriginChestSlot = -1;
    private int unpackBoxInvSlot = -1;
    private int unpackReturnMenuSlot = -1;
    private ItemStack unpackOriginalBoxSnapshot = ItemStack.EMPTY;
    @Nullable
    private ItemStack[] unpackInvSnapshotBeforeBorrow;
    @Nullable
    private ItemStack[] unpackInvSnapshotBeforeBreak;
    @Nullable
    private List<ItemStack> unpackExpectedRemaining;
    private boolean unpackUsingQuickShulker;
    @Nullable
    private BlockPos unpackShulkerPos;
    private int unpackMovedTotal;
    private boolean unpackBlockedByFull;
    private int unpackReturnWaitTicks;
    private final Set<String> failedUnpackChestSlots = new HashSet<>();

    ChestShulkerUnpackController(MaterialFetchEngine engine) {
        this.engine = engine;
    }

    private static String unpackSlotKey(@Nullable ContainerPosition pos, int slotIdx) {
        long blockKey = pos == null ? 0L : pos.getFirst().getPos().asLong();
        return blockKey + ":" + slotIdx;
    }

    boolean isFailedSlot(@Nullable ContainerPosition pos, int slotIdx) {
        return failedUnpackChestSlots.contains(unpackSlotKey(pos, slotIdx));
    }

    void markFailedSlot(@Nullable ContainerPosition pos, int slotIdx) {
        failedUnpackChestSlots.add(unpackSlotKey(pos, slotIdx));
    }

    void clearActiveState() {
        unpackOriginChest = null;
        unpackOriginBlock = null;
        unpackOriginChestSlot = -1;
        unpackBoxInvSlot = -1;
        unpackReturnMenuSlot = -1;
        unpackOriginalBoxSnapshot = ItemStack.EMPTY;
        unpackInvSnapshotBeforeBorrow = null;
        unpackInvSnapshotBeforeBreak = null;
        unpackExpectedRemaining = null;
        unpackUsingQuickShulker = false;
        unpackShulkerPos = null;
        unpackMovedTotal = 0;
        unpackBlockedByFull = false;
        unpackReturnWaitTicks = 0;
    }

    void clearAll() {
        failedUnpackChestSlots.clear();
        clearActiveState();
    }

    void beginBorrowShulkerForUnpack(AbstractContainerMenu menu, int slotIdx, ItemStack boxStack) {
        clearActiveState();
        unpackOriginChest = engine.currentTarget;
        unpackOriginBlock = engine.currentTargetBlock;
        unpackOriginChestSlot = slotIdx;
        unpackOriginalBoxSnapshot = boxStack.copy();
        unpackInvSnapshotBeforeBorrow = FetchInventoryHelper.snapshotMainInventory(engine.mc.player.getInventory());
        engine.mc.gameMode.handleContainerInput(
                menu.containerId, slotIdx, 0, ContainerInput.QUICK_MOVE, engine.mc.player);
        engine.waitTicksLeft = 10;
        engine.phase = Phase.UNPACK_CHEST_CLOSE_WAIT;
        engine.updateProgress("§b[LitematicaHelper] §d借出箱内潜影盒准备拆取...");
    }

    private int findNewlyBorrowedBoxSlot() {
        if (engine.mc.player == null || unpackOriginalBoxSnapshot.isEmpty()) {
            return -1;
        }
        Inventory inv = engine.mc.player.getInventory();
        // 优先匹配借出前为空、借出后出现完全相同组件潜影盒的槽位
        if (unpackInvSnapshotBeforeBorrow != null) {
            for (int i = 0; i < 36; i++) {
                ItemStack cur = inv.getItem(i);
                if (unpackInvSnapshotBeforeBorrow[i].isEmpty()
                        && !cur.isEmpty()
                        && ItemStack.isSameItemSameComponents(cur, unpackOriginalBoxSnapshot)) {
                    return i;
                }
            }
            for (int i = 0; i < 36; i++) {
                ItemStack cur = inv.getItem(i);
                if (!ShulkerBoxUtils.isShulkerBox(unpackInvSnapshotBeforeBorrow[i])
                        && ShulkerBoxUtils.isShulkerBox(cur)
                        && cur.getItem() == unpackOriginalBoxSnapshot.getItem()) {
                    return i;
                }
            }
        }
        for (int i = 0; i < 36; i++) {
            ItemStack cur = inv.getItem(i);
            if (!cur.isEmpty() && ItemStack.isSameItemSameComponents(cur, unpackOriginalBoxSnapshot)) {
                return i;
            }
        }
        return -1;
    }

    private int findReturnedUnpackBoxSlot() {
        if (engine.mc.player == null || unpackOriginalBoxSnapshot.isEmpty()) {
            return -1;
        }
        Inventory inv = engine.mc.player.getInventory();
        // 1. 优先用放地破坏前的 36 格快照做差：刚捡回的潜影盒是唯一新出现的同色潜影盒槽位
        if (unpackInvSnapshotBeforeBreak != null) {
            List<Integer> candidates = new ArrayList<>();
            for (int i = 0; i < 36; i++) {
                ItemStack cur = inv.getItem(i);
                if (!ShulkerBoxUtils.isShulkerBox(unpackInvSnapshotBeforeBreak[i])
                        && ShulkerBoxUtils.isShulkerBox(cur)
                        && cur.getItem() == unpackOriginalBoxSnapshot.getItem()) {
                    candidates.add(i);
                }
            }
            if (candidates.size() == 1) {
                return candidates.getFirst();
            }
            if (candidates.size() > 1 && unpackExpectedRemaining != null) {
                for (int idx : candidates) {
                    if (FetchInventoryHelper.sameShulkerContentList(
                            ShulkerBoxUtils.readShulkerContents(inv.getItem(idx)), unpackExpectedRemaining)) {
                        return idx;
                    }
                }
                return candidates.getFirst();
            }
        }
        // 2. 快捷潜影盒模式未离开过背包：优先检查原槽位
        if (unpackBoxInvSlot >= 0 && unpackBoxInvSlot < 36) {
            ItemStack cur = inv.getItem(unpackBoxInvSlot);
            if (ShulkerBoxUtils.isShulkerBox(cur) && cur.getItem() == unpackOriginalBoxSnapshot.getItem()) {
                return unpackBoxInvSlot;
            }
        }
        // 3. 兜底按盒内剩余内容精确比对
        if (unpackExpectedRemaining != null) {
            for (int i = 0; i < 36; i++) {
                ItemStack cur = inv.getItem(i);
                if (ShulkerBoxUtils.isShulkerBox(cur)
                        && cur.getItem() == unpackOriginalBoxSnapshot.getItem()
                        && FetchInventoryHelper.sameShulkerContentList(
                                ShulkerBoxUtils.readShulkerContents(cur), unpackExpectedRemaining)) {
                    return i;
                }
            }
        }
        return -1;
    }

    void tickUnpackChestCloseWait() {
        if (unpackBoxInvSlot < 0) {
            unpackBoxInvSlot = findNewlyBorrowedBoxSlot();
        }
        if (unpackBoxInvSlot < 0) {
            if (--engine.waitTicksLeft > 0) {
                return;
            }
            // 服务器未把潜影盒移入背包（原盒仍在箱内），拉黑该槽位避免反复尝试
            failedUnpackChestSlots.add(unpackSlotKey(unpackOriginChest, unpackOriginChestSlot));
            ContainerPosition chest = unpackOriginChest;
            BlockPos blk = unpackOriginBlock;
            clearActiveState();
            AbstractContainerMenu menu = engine.mc.player.containerMenu;
            if (chest != null && menu != null && menu != engine.mc.player.inventoryMenu) {
                engine.currentTarget = chest;
                engine.currentTargetBlock = blk;
                engine.phase = Phase.WITHDRAW_ITEMS;
            } else {
                engine.phase = Phase.PICK_NEXT;
            }
            return;
        }
        RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
        engine.actionCooldown = Math.max(2, engine.module.fetchPackDelayTicks.get());
        engine.phase = Phase.UNPACK_START;
    }

    void tickUnpackStart() {
        if (engine.mc.player.containerMenu != engine.mc.player.inventoryMenu) {
            RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
            engine.actionCooldown = 1;
            return;
        }
        if (unpackBoxInvSlot < 0
                || unpackBoxInvSlot >= 36
                || !ShulkerBoxUtils.isNonEmptyShulkerBox(engine.mc.player.getInventory().getItem(unpackBoxInvSlot))) {
            unpackBoxInvSlot = findNewlyBorrowedBoxSlot();
        }
        if (unpackBoxInvSlot < 0) {
            clearActiveState();
            engine.phase = Phase.PICK_NEXT;
            return;
        }
        if (engine.module.fetchQuickShulkerEnabled.get()) {
            QuickShulkerMode qsMode = engine.module.fetchQuickShulkerMode.get();
            if (engine.quickShulker.canUseMode(qsMode)
                    && engine.quickShulker.tryOpenCarriedShulker(engine.mc, unpackBoxInvSlot, qsMode)) {
                unpackUsingQuickShulker = true;
                engine.sawOpenPacket = false;
                engine.sawContentPacket = false;
                engine.waitTicksLeft = engine.module.fetchResponseTimeoutTicks.get();
                engine.phase = Phase.UNPACK_QS_WAIT_OPEN;
                engine.updateProgress("§b[LitematicaHelper] §d快捷开盒拆取精确材料...");
                return;
            }
        }
        tryPlaceBorrowedShulkerForUnpack();
    }

    private void tryPlaceBorrowedShulkerForUnpack() {
        unpackUsingQuickShulker = false;
        BlockHitResult hit = ShulkerBoxUtils.findPlacementTarget(engine.mc, engine.badPlacePositions);
        if (hit == null) {
            failedUnpackChestSlots.add(unpackSlotKey(unpackOriginChest, unpackOriginChestSlot));
            Debug.chat("§e[LitematicaHelper] 附近找不到可放置潜影盒的空位，正在把潜影盒放回原箱...");
            beginReturnUnpackedShulkerToChest();
            return;
        }
        BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
        if (!ShulkerBoxUtils.placeFromSlot(
                engine.mc, unpackBoxInvSlot, hit, ShulkerBoxUtils::isNonEmptyShulkerBox)) {
            engine.badPlacePositions.add(placePos);
            failedUnpackChestSlots.add(unpackSlotKey(unpackOriginChest, unpackOriginChestSlot));
            beginReturnUnpackedShulkerToChest();
            return;
        }
        unpackShulkerPos = placePos;
        engine.waitTicksLeft = 15;
        engine.phase = Phase.UNPACK_PLACE_WAIT;
        engine.updateProgress("§b[LitematicaHelper] §d放置潜影盒拆取精确材料...");
    }

    void tickUnpackQsWaitOpen() {
        AbstractContainerMenu menu = engine.mc.player.containerMenu;
        if (engine.sawContentPacket && menu != null && menu != engine.mc.player.inventoryMenu) {
            engine.phase = Phase.UNPACK_MOVE_ITEMS;
            return;
        }
        if (--engine.waitTicksLeft <= 0) {
            engine.quickShulker.recoverIfOpenFailed(engine.mc);
            unpackUsingQuickShulker = false;
            tryPlaceBorrowedShulkerForUnpack();
        }
    }

    void tickUnpackPlaceWait() {
        if (unpackShulkerPos == null) {
            beginReturnUnpackedShulkerToChest();
            return;
        }
        if (ShulkerBoxUtils.isShulkerBlockAt(engine.mc, unpackShulkerPos)) {
            engine.sawOpenPacket = false;
            engine.sawContentPacket = false;
            engine.waitTicksLeft = engine.module.fetchResponseTimeoutTicks.get();
            engine.phase = Phase.UNPACK_OPEN_WAIT;
            engine.mc.gameMode.useItemOn(
                    engine.mc.player, InteractionHand.MAIN_HAND, ShulkerBoxUtils.openHitResult(unpackShulkerPos));
            return;
        }
        if (--engine.waitTicksLeft <= 0) {
            engine.badPlacePositions.add(unpackShulkerPos);
            unpackShulkerPos = null;
            failedUnpackChestSlots.add(unpackSlotKey(unpackOriginChest, unpackOriginChestSlot));
            beginReturnUnpackedShulkerToChest();
        }
    }

    void tickUnpackOpenWait() {
        AbstractContainerMenu menu = engine.mc.player.containerMenu;
        if (engine.sawContentPacket && menu != null && menu != engine.mc.player.inventoryMenu) {
            engine.phase = Phase.UNPACK_MOVE_ITEMS;
            return;
        }
        if (--engine.waitTicksLeft <= 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
            if (unpackShulkerPos != null) {
                engine.badPlacePositions.add(unpackShulkerPos);
            }
            failedUnpackChestSlots.add(unpackSlotKey(unpackOriginChest, unpackOriginChestSlot));
            startBreakUnpackShulker();
        }
    }

    void tickUnpackMoveItems() {
        AbstractContainerMenu menu = engine.mc.player.containerMenu;
        if (menu == null || menu == engine.mc.player.inventoryMenu) {
            engine.packClosePendingTicks = 0;
            engine.phase = Phase.UNPACK_CLOSE_WAIT;
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        for (int slotIdx = 0; slotIdx < topSize && slotIdx < menu.slots.size(); slotIdx++) {
            ItemStack st = menu.getSlot(slotIdx).getItem();
            if (st.isEmpty() || ShulkerBoxUtils.isShulkerBox(st)) {
                continue;
            }
            String key = ItemMatchUtils.toCacheKey(st);
            ActiveGoal prepGoal = engine.prepGoals.get(key);
            ActiveGoal goal = engine.packAfterPrepGoals ? null : engine.goals.get(key);
            int prepNeed = prepGoal != null ? Math.max(0, prepGoal.remaining) : 0;
            int mainNeed = goal != null ? Math.max(0, goal.remaining) : 0;
            int totalNeed = prepNeed + mainNeed;
            if (totalNeed <= 0) {
                continue;
            }
            if (!FetchInventoryHelper.playerMenuCanAccept(menu, topSize, st)) {
                unpackBlockedByFull = true;
                continue;
            }
            int moved = engine.transferUpToAmount(menu, topSize, slotIdx, st, totalNeed, key);
            if (moved <= 0) {
                unpackBlockedByFull = true;
                continue;
            }
            unpackMovedTotal += moved;
            engine.recordWithdrawnAmount(key, moved, prepGoal, prepNeed, goal, mainNeed);
            engine.actionCooldown = engine.module.fetchClickDelayTicks.get();
            return;
        }
        unpackExpectedRemaining = FetchInventoryHelper.snapshotNonEmptyTopStacks(menu, topSize);
        engine.packClosePendingTicks = 1;
        engine.phase = Phase.UNPACK_CLOSE_WAIT;
    }

    void tickUnpackCloseWait() {
        if (engine.packClosePendingTicks > 0) {
            engine.packClosePendingTicks--;
            return;
        }
        if (unpackUsingQuickShulker && unpackBoxInvSlot >= 0 && unpackBoxInvSlot < 36) {
            ItemStack box = engine.mc.player.getInventory().getItem(unpackBoxInvSlot);
            engine.qsCloseBeforeContents = box.isEmpty() ? null : box.get(DataComponents.CONTAINER);
        } else {
            engine.qsCloseBeforeContents = null;
        }
        RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
        if (unpackUsingQuickShulker) {
            unpackUsingQuickShulker = false;
            if (unpackMovedTotal > 0) {
                engine.qsPostCloseTicksLeft = 10;
                engine.qsPostCloseElapsed = 0;
                engine.phase = Phase.UNPACK_QS_POST_CLOSE_SYNC;
                return;
            }
            engine.qsCloseBeforeContents = null;
            beginReturnUnpackedShulkerToChest();
            return;
        }
        if (unpackShulkerPos != null && ShulkerBoxUtils.isShulkerBlockAt(engine.mc, unpackShulkerPos)) {
            startBreakUnpackShulker();
            return;
        }
        unpackShulkerPos = null;
        beginReturnUnpackedShulkerToChest();
    }

    void tickUnpackQsPostCloseSync() {
        engine.qsPostCloseElapsed++;
        boolean synced = false;
        if (unpackBoxInvSlot >= 0 && unpackBoxInvSlot < 36) {
            ItemStack st = engine.mc.player.getInventory().getItem(unpackBoxInvSlot);
            ItemContainerContents nowContents = st.isEmpty() ? null : st.get(DataComponents.CONTAINER);
            if (!Objects.equals(nowContents, engine.qsCloseBeforeContents)) {
                synced = true;
            }
        }
        if ((synced && engine.qsPostCloseElapsed >= 2) || --engine.qsPostCloseTicksLeft <= 0) {
            engine.qsCloseBeforeContents = null;
            beginReturnUnpackedShulkerToChest();
        }
    }

    private void startBreakUnpackShulker() {
        // 破坏前快照 36 格背包（此时已拆出的散装材料都在背包内，唯一缺少的就是地上的潜影盒），便于回收后精准定位
        unpackInvSnapshotBeforeBreak = FetchInventoryHelper.snapshotMainInventory(engine.mc.player.getInventory());
        engine.shulkerBreakStarted = false;
        engine.shulkerCountBeforeBreak = ShulkerBoxUtils.countAllShulkerBoxes(engine.mc);
        engine.phaseStartTick = engine.mc.level.getGameTime();
        engine.deadlineTick = engine.phaseStartTick + 160L;
        engine.phase = Phase.UNPACK_BREAK_SHULKER;
        engine.updateProgress("§b[LitematicaHelper] §d正在挖起潜影盒准备放回原箱...");
    }

    void tickUnpackBreakShulker() {
        if (unpackShulkerPos == null || !ShulkerBoxUtils.isShulkerBlockAt(engine.mc, unpackShulkerPos)) {
            if (unpackShulkerPos != null) {
                engine.sawDroppedShulkerEntity = false;
                engine.phaseStartTick = engine.mc.level.getGameTime();
                engine.deadlineTick =
                        engine.phaseStartTick + (BaritoneContainerHelper.isBaritoneAvailable() ? 120L : 25L);
                engine.phase = Phase.UNPACK_PICKUP_SHULKER;
                return;
            }
            unpackShulkerPos = null;
            beginReturnUnpackedShulkerToChest();
            return;
        }
        if (engine.mc.level.getGameTime() >= engine.deadlineTick) {
            BlockPos pos = unpackShulkerPos;
            clearActiveState();
            engine.pauseDueToFullInventory("挖起拆盒潜影盒超时（坐标 " + pos.toShortString() + "），请手动回收后继续");
            return;
        }
        BaritoneContainerHelper.selectAndEquipBestTool(engine.mc, unpackShulkerPos);
        Direction face = BaritoneContainerHelper.bestBreakFace(engine.mc.player, unpackShulkerPos);
        if (!engine.shulkerBreakStarted) {
            engine.shulkerBreakStarted = engine.mc.gameMode.startDestroyBlock(unpackShulkerPos, face);
        } else if (!engine.mc.gameMode.continueDestroyBlock(unpackShulkerPos, face)) {
            engine.shulkerBreakStarted = engine.mc.gameMode.startDestroyBlock(unpackShulkerPos, face);
        }
        ClientUtils.swing(engine.mc.player, InteractionHand.MAIN_HAND);
    }

    void tickUnpackPickupShulker() {
        BlockPos anchor = unpackShulkerPos != null ? unpackShulkerPos : engine.mc.player.blockPosition();
        ItemEntity drop = BaritoneContainerHelper.findDroppedShulker(engine.mc.level, anchor, 6.0D);
        if (drop != null) {
            engine.sawDroppedShulkerEntity = true;
            if (BaritoneContainerHelper.isBaritoneAvailable()) {
                engine.setBaritoneGoal(new GoalBlockPos(drop.blockPosition()));
            }
            if (engine.mc.level.getGameTime() < engine.deadlineTick) {
                return;
            }
        }
        long now = engine.mc.level.getGameTime();
        boolean pickedUp = ShulkerBoxUtils.countAllShulkerBoxes(engine.mc) > engine.shulkerCountBeforeBreak;
        boolean spawnWindowPassed = now - engine.phaseStartTick >= 15L;
        if (pickedUp || (drop == null && (engine.sawDroppedShulkerEntity || spawnWindowPassed)) || now >= engine.deadlineTick) {
            engine.cancelBaritone();
            unpackShulkerPos = null;
            unpackBoxInvSlot = findReturnedUnpackBoxSlot();
            beginReturnUnpackedShulkerToChest();
        }
    }

    private void beginReturnUnpackedShulkerToChest() {
        int slot = findReturnedUnpackBoxSlot();
        if (slot < 0) {
            clearActiveState();
            engine.pauseDueToFullInventory("未在背包中定位到拆出的潜影盒，已暂停以免丢失，请检查背包与地面后继续");
            return;
        }
        unpackBoxInvSlot = slot;
        if (unpackOriginChest == null || !SelectionChestFinder.isValidOpenableContainer(engine.mc, unpackOriginChest)) {
            int slotNum = unpackBoxInvSlot + 1;
            clearActiveState();
            engine.pauseDueToFullInventory("原箱已不可访问，拆出的潜影盒保留在背包第 " + slotNum + " 格，请手动放回后继续");
            return;
        }
        BlockPos closer = engine.pickCloserBlock(unpackOriginChest);
        unpackOriginBlock = closer;
        if (engine.mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(closer))
                <= MaterialFetchEngine.BARITONE_CONTAINER_REACH_SQR) {
            beginOpenUnpackReturnChest(closer);
            return;
        }
        Vec3 curPos = engine.mc.player.position();
        if (engine.module.fetchTravelMode.get() == FetchTravelMode.TELEPORT_THEN_BARITONE) {
            double maxDist = engine.module.fetchMaxTeleportDistance.get();
            if (unpackOriginChest.getCenterPosition().distanceToSqr(curPos) <= (maxDist + 6.0D) * (maxDist + 6.0D)) {
                Vec3 standPos = SelectionChestFinder.findHoverStandPos(engine.mc, closer, curPos);
                if (standPos != null) {
                    if (RemoteContainerOps.executeDirectTeleport(engine.mc, curPos, standPos, maxDist)) {
                        RemoteContainerOps.keepAnchoredAtStandPos(engine.mc);
                        if (standPos.distanceToSqr(curPos) > 1.0E-4D) {
                            engine.setActiveRoute(TeleportRoute.verifying(engine.mc, standPos, maxDist));
                            engine.phase = Phase.UNPACK_RETURN_ROUTE;
                            engine.phaseStartTick = engine.mc.level.getGameTime();
                            engine.updateProgress("§b[LitematicaHelper] §d传送返回原箱放回潜影盒...");
                            return;
                        }
                        beginOpenUnpackReturnChest(closer);
                        return;
                    }
                    TeleportRoute planned = TeleportRoute.plan(engine.mc, curPos, standPos, maxDist);
                    if (planned != null) {
                        engine.setActiveRoute(planned);
                        engine.phase = Phase.UNPACK_RETURN_ROUTE;
                        engine.phaseStartTick = engine.mc.level.getGameTime();
                        engine.updateProgress("§b[LitematicaHelper] §d传送返回原箱放回潜影盒...");
                        return;
                    }
                }
            }
        }
        if (BaritoneContainerHelper.isBaritoneAvailable()) {
            long now = engine.mc.level.getGameTime();
            double dist = Math.sqrt(unpackOriginChest.getCenterPosition().distanceToSqr(curPos));
            engine.phaseStartTick = now;
            engine.deadlineTick = now + Math.max(120L, (long) (dist * 14.0D));
            engine.setBaritoneGoal(engine.buildContainerBaritoneGoal(unpackOriginChest, closer));
            engine.phase = Phase.UNPACK_RETURN_BARITONE;
            engine.updateProgress("§b[LitematicaHelper] §d返回原箱放回潜影盒...");
            return;
        }
        int slotNum = unpackBoxInvSlot + 1;
        clearActiveState();
        engine.pauseDueToFullInventory("超出原箱交互距离且未安装 Baritone，潜影盒保留在背包第 " + slotNum + " 格，请手动放回后继续");
    }

    void tickUnpackReturnBaritone() {
        if (unpackOriginChest == null || unpackOriginBlock == null) {
            engine.cancelBaritone();
            clearActiveState();
            engine.pauseDueToFullInventory("放回潜影盒时原箱状态丢失，已暂停以免丢失物品");
            return;
        }
        BlockPos closer = engine.pickCloserBlock(unpackOriginChest);
        if (engine.mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(closer))
                <= MaterialFetchEngine.BARITONE_CONTAINER_REACH_SQR) {
            unpackOriginBlock = closer;
            engine.cancelBaritone();
            beginOpenUnpackReturnChest(closer);
            return;
        }
        long now = engine.mc.level.getGameTime();
        boolean stalled = now - engine.phaseStartTick >= 6L && !BaritonePathGuard.isPathingActive();
        if (now >= engine.deadlineTick || stalled) {
            engine.cancelBaritone();
            int slotNum = unpackBoxInvSlot + 1;
            clearActiveState();
            engine.pauseDueToFullInventory("无法走回原箱放回潜影盒，盒子保留在背包第 " + slotNum + " 格，请手动放回后继续");
        }
    }

    void tickUnpackReturnRoute() {
        if (engine.activeRoute == null || unpackOriginChest == null || unpackOriginBlock == null) {
            engine.cancelRoute();
            clearActiveState();
            engine.pauseDueToFullInventory("传送返回原箱失败，拆出的潜影盒仍在背包中，请手动放回后继续");
            return;
        }
        TeleportRoute.State state = engine.activeRoute.tick();
        if (state == TeleportRoute.State.RUNNING) {
            return;
        }
        engine.cancelRoute();
        if (state == TeleportRoute.State.FAILED) {
            int slotNum = unpackBoxInvSlot + 1;
            clearActiveState();
            engine.pauseDueToFullInventory("传送返回原箱失败，拆出的潜影盒保留在背包第 " + slotNum + " 格，请手动放回后继续");
            return;
        }
        beginOpenUnpackReturnChest(unpackOriginBlock);
    }

    private void beginOpenUnpackReturnChest(BlockPos blockPos) {
        engine.sawOpenPacket = false;
        engine.sawContentPacket = false;
        engine.openedScreenTitle = null;
        engine.waitTicksLeft = engine.module.fetchResponseTimeoutTicks.get();
        engine.phase = Phase.UNPACK_RETURN_OPEN_WAIT;
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(blockPos), Direction.UP, blockPos, false);
        engine.mc.gameMode.useItemOn(engine.mc.player, InteractionHand.MAIN_HAND, hit);
    }

    void tickUnpackReturnOpenWait() {
        AbstractContainerMenu menu = engine.mc.player.containerMenu;
        if (engine.sawContentPacket && menu != null && menu != engine.mc.player.inventoryMenu) {
            engine.phase = Phase.UNPACK_RETURN_DEPOSIT;
            return;
        }
        if (--engine.waitTicksLeft <= 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
            int slotNum = unpackBoxInvSlot + 1;
            clearActiveState();
            engine.pauseDueToFullInventory("重新打开原箱超时，拆出的潜影盒保留在背包第 " + slotNum + " 格，请手动放回后继续");
        }
    }

    void tickUnpackReturnDeposit() {
        AbstractContainerMenu menu = engine.mc.player.containerMenu;
        if (menu == null || menu == engine.mc.player.inventoryMenu || unpackOriginChest == null) {
            int slotNum = unpackBoxInvSlot + 1;
            clearActiveState();
            engine.pauseDueToFullInventory("放回潜影盒时原箱意外关闭，盒子保留在背包第 " + slotNum + " 格，请手动放回后继续");
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        int menuSlot = FetchInventoryHelper.findPlayerMenuSlotForInvIndex(menu, topSize, unpackBoxInvSlot);
        if (menuSlot < 0
                || !ShulkerBoxUtils.isShulkerBox(menu.getSlot(menuSlot).getItem())
                || menu.getSlot(menuSlot).getItem().getItem() != unpackOriginalBoxSnapshot.getItem()) {
            unpackBoxInvSlot = findReturnedUnpackBoxSlot();
            menuSlot = FetchInventoryHelper.findPlayerMenuSlotForInvIndex(menu, topSize, unpackBoxInvSlot);
        }
        if (menuSlot < 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
            clearActiveState();
            engine.pauseDueToFullInventory("未在背包中找到待放回原箱的潜影盒，已暂停请核对背包");
            return;
        }
        if (!SilentContainerUtils.hasEmptyTopSlot(menu, topSize)) {
            RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
            int slotNum = unpackBoxInvSlot + 1;
            clearActiveState();
            engine.pauseDueToFullInventory("原箱已满无法放回潜影盒，盒子保留在背包第 " + slotNum + " 格，请手动处理后继续");
            return;
        }
        engine.mc.gameMode.handleContainerInput(
                menu.containerId, menuSlot, 0, ContainerInput.QUICK_MOVE, engine.mc.player);
        unpackReturnMenuSlot = menuSlot;
        unpackReturnWaitTicks = 12;
        engine.packClosePendingTicks = Math.max(2, engine.module.fetchClickDelayTicks.get());
        engine.phase = Phase.UNPACK_RETURN_CLOSE_SYNC;
        engine.updateProgress("§b[LitematicaHelper] §d已将潜影盒放回原箱...");
    }

    void tickUnpackReturnCloseSync() {
        if (engine.packClosePendingTicks > 0) {
            engine.packClosePendingTicks--;
            return;
        }
        AbstractContainerMenu menu = engine.mc.player.containerMenu;
        if (menu == null || menu == engine.mc.player.inventoryMenu || unpackOriginChest == null) {
            clearActiveState();
            engine.phase = Phase.PICK_NEXT;
            return;
        }
        if (unpackReturnMenuSlot >= 0
                && unpackReturnMenuSlot < menu.slots.size()
                && !menu.getSlot(unpackReturnMenuSlot).getItem().isEmpty()) {
            if (--unpackReturnWaitTicks > 0) {
                return;
            }
            RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
            int slotNum = unpackBoxInvSlot + 1;
            clearActiveState();
            engine.pauseDueToFullInventory("服务器未确认潜影盒放回原箱，盒子仍在背包第 " + slotNum + " 格，请手动放回后继续");
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        if (topSize > 0) {
            FetchWhitelistStore.writeToChestHistory(
                    engine.mc, unpackOriginChest, menu, topSize, engine.openedScreenTitle);
        }
        boolean wasBlocked = unpackBlockedByFull;
        int movedTotal = unpackMovedTotal;
        ContainerPosition originChest = unpackOriginChest;
        BlockPos originBlock = unpackOriginBlock;
        int originSlot = unpackOriginChestSlot;
        if (movedTotal == 0 && !wasBlocked) {
            failedUnpackChestSlots.add(unpackSlotKey(originChest, originSlot));
        }
        clearActiveState();

        boolean needPackNow = wasBlocked
                || (!engine.packAfterPrepGoals
                        && engine.module.fetchAutoPackEmptyShulker.get()
                        && FetchInventoryHelper.countEmptyMainSlots(engine.mc)
                                <= engine.module.fetchReserveEmptySlots.get()
                        && engine.hasPackableCollectedItemsInInv());
        if (needPackNow) {
            RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
            if (wasBlocked && !engine.packAfterPrepGoals) {
                engine.packNeededAfterWithdraw = true;
            }
            engine.currentTarget = null;
            engine.currentTargetBlock = null;
            engine.phase = Phase.PICK_NEXT;
            return;
        }
        // 原箱仍处于打开状态且背包尚有空位，直接继续检查该箱其余潜影盒/散装槽位，免去重复开关箱
        engine.currentTarget = originChest;
        engine.currentTargetBlock = originBlock;
        engine.actionCooldown = engine.module.fetchClickDelayTicks.get();
        engine.phase = Phase.WITHDRAW_ITEMS;
    }
}
