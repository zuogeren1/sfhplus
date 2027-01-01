package me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine;

import java.util.Objects;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.hacks.utils.move.goal.GoalBlockPos;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.QuickShulkerMode;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.Phase;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.RemoteContainerOps;
import me.zuogeren.slimefunhelperplus.util.BaritoneContainerHelper;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

/**
 * 潜影盒会话共用辅助：QuickShulker 打开、放地开盒、关盒组件同步、破坏并 Baritone 捡回与盒格查找。
 */
final class ShulkerBoxSessionHelper {
    private ShulkerBoxSessionHelper() {}

    static boolean tryOpenViaQuickShulker(
            MaterialFetchEngine engine, int invSlot, Phase waitOpenPhase, @Nullable String progressText) {
        if (!engine.module.fetchQuickShulkerEnabled.get()) {
            return false;
        }
        QuickShulkerMode qsMode = engine.module.fetchQuickShulkerMode.get();
        if (!engine.quickShulker.canUseMode(qsMode)
                || !engine.quickShulker.tryOpenCarriedShulker(engine.mc, invSlot, qsMode)) {
            return false;
        }
        engine.sawOpenPacket = false;
        engine.sawContentPacket = false;
        engine.waitTicksLeft = engine.module.fetchResponseTimeoutTicks.get();
        engine.phase = waitOpenPhase;
        if (progressText != null) {
            engine.updateProgress(progressText);
        }
        return true;
    }

    @Nullable
    static BlockPos tryPlaceBoxFromSlot(
            MaterialFetchEngine engine,
            int invSlot,
            BlockHitResult hit,
            boolean expectEmpty,
            Phase placeWaitPhase,
            @Nullable String progressText) {
        BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
        boolean placed = expectEmpty
                ? ShulkerBoxUtils.placeEmptyShulker(engine.mc, invSlot, hit)
                : ShulkerBoxUtils.placeFromSlot(
                        engine.mc, invSlot, hit, ShulkerBoxUtils::isNonEmptyShulkerBox);
        if (!placed) {
            engine.badPlacePositions.add(placePos);
            return null;
        }
        engine.waitTicksLeft = 15;
        engine.phase = placeWaitPhase;
        if (progressText != null) {
            engine.updateProgress(progressText);
        }
        return placePos;
    }

    static void tickPlaceWait(
            MaterialFetchEngine engine,
            @Nullable BlockPos shulkerPos,
            Phase openWaitPhase,
            Runnable onMissing,
            Runnable onTimeout) {
        if (shulkerPos == null) {
            onMissing.run();
            return;
        }
        if (ShulkerBoxUtils.isShulkerBlockAt(engine.mc, shulkerPos)) {
            engine.sawOpenPacket = false;
            engine.sawContentPacket = false;
            engine.waitTicksLeft = engine.module.fetchResponseTimeoutTicks.get();
            engine.phase = openWaitPhase;
            engine.mc.gameMode.useItemOn(
                    engine.mc.player, InteractionHand.MAIN_HAND, ShulkerBoxUtils.openHitResult(shulkerPos));
            return;
        }
        if (--engine.waitTicksLeft <= 0) {
            engine.badPlacePositions.add(shulkerPos);
            onTimeout.run();
        }
    }

    static void tickOpenWait(
            MaterialFetchEngine engine,
            @Nullable BlockPos shulkerPos,
            Runnable onOpened,
            Runnable onTimeout) {
        if (ContainerApproachOps.isOpenReady(engine)) {
            onOpened.run();
            return;
        }
        if (--engine.waitTicksLeft <= 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
            if (shulkerPos != null) {
                engine.badPlacePositions.add(shulkerPos);
            }
            onTimeout.run();
        }
    }

    static void snapshotBeforeQsClose(MaterialFetchEngine engine, boolean usingQuickShulker, int invSlot) {
        if (usingQuickShulker && invSlot >= 0 && invSlot < 36) {
            ItemStack box = engine.mc.player.getInventory().getItem(invSlot);
            engine.qsCloseBeforeContents = box.isEmpty() ? null : box.get(DataComponents.CONTAINER);
        } else {
            engine.qsCloseBeforeContents = null;
        }
    }

    static void beginQsPostCloseSync(MaterialFetchEngine engine, int ticksLeft, Phase syncPhase) {
        engine.qsPostCloseTicksLeft = ticksLeft;
        engine.qsPostCloseElapsed = 0;
        engine.phase = syncPhase;
    }

    static boolean tickQsPostCloseSync(MaterialFetchEngine engine, int invSlot) {
        engine.qsPostCloseElapsed++;
        boolean synced = false;
        if (invSlot >= 0 && invSlot < 36) {
            ItemStack st = engine.mc.player.getInventory().getItem(invSlot);
            ItemContainerContents nowContents = st.isEmpty() ? null : st.get(DataComponents.CONTAINER);
            if (!Objects.equals(nowContents, engine.qsCloseBeforeContents)) {
                synced = true;
            }
        }
        if ((synced && engine.qsPostCloseElapsed >= 2) || --engine.qsPostCloseTicksLeft <= 0) {
            engine.qsCloseBeforeContents = null;
            return true;
        }
        return false;
    }

    static void beginBreakShulker(
            MaterialFetchEngine engine, Phase breakPhase, @Nullable String progressText) {
        engine.shulkerBreakStarted = false;
        engine.shulkerCountBeforeBreak = ShulkerBoxUtils.countAllShulkerBoxes(engine.mc);
        engine.phaseStartTick = engine.mc.level.getGameTime();
        engine.deadlineTick = engine.phaseStartTick + 160L;
        engine.phase = breakPhase;
        if (progressText != null) {
            engine.updateProgress(progressText);
        }
    }

    static void beginPickupShulker(
            MaterialFetchEngine engine, Phase pickupPhase, @Nullable String progressText) {
        engine.sawDroppedShulkerEntity = false;
        engine.phaseStartTick = engine.mc.level.getGameTime();
        engine.deadlineTick = engine.phaseStartTick + (BaritoneContainerHelper.isBaritoneAvailable() ? 120L : 25L);
        engine.phase = pickupPhase;
        if (progressText != null) {
            engine.updateProgress(progressText);
        }
    }

    static void tickBreakShulker(
            MaterialFetchEngine engine,
            @Nullable BlockPos shulkerPos,
            Phase pickupPhase,
            @Nullable String pickupProgressText,
            Runnable onMissing,
            Runnable onTimeout) {
        if (shulkerPos == null || !ShulkerBoxUtils.isShulkerBlockAt(engine.mc, shulkerPos)) {
            if (shulkerPos != null) {
                beginPickupShulker(engine, pickupPhase, pickupProgressText);
                return;
            }
            onMissing.run();
            return;
        }
        if (engine.mc.level.getGameTime() >= engine.deadlineTick) {
            onTimeout.run();
            return;
        }
        BaritoneContainerHelper.selectAndEquipBestTool(engine.mc, shulkerPos);
        Direction face = BaritoneContainerHelper.bestBreakFace(engine.mc.player, shulkerPos);
        if (!engine.shulkerBreakStarted) {
            engine.shulkerBreakStarted = engine.mc.gameMode.startDestroyBlock(shulkerPos, face);
        } else if (!engine.mc.gameMode.continueDestroyBlock(shulkerPos, face)) {
            engine.shulkerBreakStarted = engine.mc.gameMode.startDestroyBlock(shulkerPos, face);
        }
        ClientUtils.swing(engine.mc.player, InteractionHand.MAIN_HAND);
    }

    static void tickPickupShulker(
            MaterialFetchEngine engine, @Nullable BlockPos shulkerPos, Runnable onDone) {
        BlockPos anchor = shulkerPos != null ? shulkerPos : engine.mc.player.blockPosition();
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
            onDone.run();
        }
    }

    static int findTopContainerTargetSlot(AbstractContainerMenu menu, int topSize, ItemStack item) {
        int limit = Math.min(topSize, menu.slots.size());
        int maxStack = Math.max(1, item.getMaxStackSize());
        for (int i = 0; i < limit; i++) {
            ItemStack cur = menu.getSlot(i).getItem();
            if (!cur.isEmpty()
                    && ItemStack.isSameItemSameComponents(cur, item)
                    && cur.getCount() < Math.min(cur.getMaxStackSize(), maxStack)) {
                return i;
            }
        }
        for (int i = 0; i < limit; i++) {
            if (menu.getSlot(i).getItem().isEmpty()) {
                return i;
            }
        }
        return -1;
    }
}
