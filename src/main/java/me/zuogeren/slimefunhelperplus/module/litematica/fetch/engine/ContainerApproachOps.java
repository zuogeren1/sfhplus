package me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine;

import java.util.function.Consumer;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchTravelMode;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchWhitelistStore;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.Phase;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.RemoteContainerOps;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.SelectionChestFinder;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.TeleportRoute;
import me.zuogeren.slimefunhelperplus.util.BaritoneContainerHelper;
import me.zuogeren.slimefunhelperplus.util.BaritonePathGuard;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 容器接近（传送/分段传送/Baritone）、停滞检测与静默开关箱共用辅助。
 */
final class ContainerApproachOps {
    private ContainerApproachOps() {}

    static boolean tryStartApproach(
            MaterialFetchEngine engine,
            ContainerPosition target,
            BlockPos blockPos,
            Phase routePhase,
            Phase baritonePhase,
            long minBaritoneTicks,
            boolean openIfDirectNoMove,
            @Nullable String verifyLabel,
            @Nullable String planLabel,
            @Nullable String baritoneLabel,
            Runnable onOpenNow) {
        double eyeDistSqr = engine.mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(blockPos));
        if (eyeDistSqr <= MaterialFetchEngine.BARITONE_CONTAINER_REACH_SQR) {
            onOpenNow.run();
            return true;
        }
        Vec3 curPos = engine.mc.player.position();
        if (engine.module.fetchTravelMode.get() == FetchTravelMode.TELEPORT_THEN_BARITONE) {
            double maxDist = engine.module.fetchMaxTeleportDistance.get();
            if (target.getCenterPosition().distanceToSqr(curPos) <= (maxDist + 6.0D) * (maxDist + 6.0D)) {
                Vec3 standPos = SelectionChestFinder.findHoverStandPos(engine.mc, blockPos, curPos);
                if (standPos != null) {
                    if (RemoteContainerOps.executeDirectTeleport(engine.mc, curPos, standPos, maxDist)) {
                        RemoteContainerOps.keepAnchoredAtStandPos(engine.mc);
                        if (openIfDirectNoMove && standPos.distanceToSqr(curPos) <= 1.0E-4D) {
                            onOpenNow.run();
                            return true;
                        }
                        engine.setActiveRoute(TeleportRoute.verifying(engine.mc, standPos, maxDist));
                        engine.phase = routePhase;
                        engine.phaseStartTick = engine.mc.level.getGameTime();
                        if (verifyLabel != null) {
                            engine.updateProgress(verifyLabel);
                        }
                        return true;
                    }
                    TeleportRoute planned = TeleportRoute.plan(engine.mc, curPos, standPos, maxDist);
                    if (planned != null) {
                        engine.setActiveRoute(planned);
                        engine.phase = routePhase;
                        engine.phaseStartTick = engine.mc.level.getGameTime();
                        if (planLabel != null) {
                            engine.updateProgress(planLabel);
                        }
                        return true;
                    }
                }
            }
        }
        if (BaritoneContainerHelper.isBaritoneAvailable()) {
            startBaritoneApproach(engine, target, blockPos, baritonePhase, minBaritoneTicks, baritoneLabel);
            return true;
        }
        return false;
    }

    static void startBaritoneApproach(
            MaterialFetchEngine engine,
            ContainerPosition target,
            BlockPos blockPos,
            Phase baritonePhase,
            long minTicks,
            @Nullable String progressText) {
        long now = engine.mc.level.getGameTime();
        double dist = Math.sqrt(target.getCenterPosition().distanceToSqr(engine.mc.player.position()));
        engine.phaseStartTick = now;
        engine.deadlineTick = now + Math.max(minTicks, (long) (dist * 14.0D));
        engine.setBaritoneGoal(engine.buildContainerBaritoneGoal(target, blockPos));
        engine.phase = baritonePhase;
        if (progressText != null) {
            engine.updateProgress(progressText);
        }
    }

    static void tickBaritoneApproach(
            MaterialFetchEngine engine,
            @Nullable ContainerPosition target,
            @Nullable BlockPos targetBlock,
            boolean validateContainer,
            Consumer<BlockPos> onReached,
            Runnable onMissing,
            Runnable onFailed) {
        if (target == null || targetBlock == null) {
            engine.cancelBaritone();
            onMissing.run();
            return;
        }
        if (validateContainer && !SelectionChestFinder.isValidOpenableContainer(engine.mc, target)) {
            engine.cancelBaritone();
            onFailed.run();
            return;
        }
        BlockPos closer = engine.pickCloserBlock(target);
        if (engine.mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(closer))
                <= MaterialFetchEngine.BARITONE_CONTAINER_REACH_SQR) {
            engine.cancelBaritone();
            onReached.accept(closer);
            return;
        }
        long now = engine.mc.level.getGameTime();
        boolean stalled = now - engine.phaseStartTick >= MaterialFetchEngine.BARITONE_STALL_GRACE_TICKS
                && !BaritonePathGuard.isPathingActive();
        if (now >= engine.deadlineTick || stalled) {
            engine.cancelBaritone();
            onFailed.run();
        }
    }

    static void tickRouteApproach(
            MaterialFetchEngine engine,
            @Nullable ContainerPosition target,
            @Nullable BlockPos targetBlock,
            @Nullable Phase fallbackBaritonePhase,
            long fallbackMinTicks,
            @Nullable String fallbackProgressText,
            double maxOpenDistSqr,
            Consumer<BlockPos> onArrived,
            Runnable onFailed) {
        if (engine.activeRoute == null || target == null || targetBlock == null) {
            engine.cancelRoute();
            onFailed.run();
            return;
        }
        TeleportRoute.State state = engine.activeRoute.tick();
        if (state == TeleportRoute.State.RUNNING) {
            return;
        }
        engine.cancelRoute();
        if (state == TeleportRoute.State.FAILED) {
            if (fallbackBaritonePhase != null && BaritoneContainerHelper.isBaritoneAvailable()) {
                startBaritoneApproach(
                        engine, target, targetBlock, fallbackBaritonePhase, fallbackMinTicks, fallbackProgressText);
                return;
            }
            onFailed.run();
            return;
        }
        if (maxOpenDistSqr > 0.0D
                && engine.mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(targetBlock)) > maxOpenDistSqr) {
            onFailed.run();
            return;
        }
        onArrived.accept(targetBlock);
    }

    static void beginOpenContainer(MaterialFetchEngine engine, BlockPos blockPos, Phase waitPhase) {
        engine.sawOpenPacket = false;
        engine.sawContentPacket = false;
        engine.openedScreenTitle = null;
        engine.waitTicksLeft = engine.module.fetchResponseTimeoutTicks.get();
        engine.phase = waitPhase;
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(blockPos), Direction.UP, blockPos, false);
        engine.mc.gameMode.useItemOn(engine.mc.player, InteractionHand.MAIN_HAND, hit);
    }

    static boolean isOpenReady(MaterialFetchEngine engine) {
        AbstractContainerMenu menu = engine.mc.player.containerMenu;
        return engine.sawContentPacket && menu != null && menu != engine.mc.player.inventoryMenu;
    }

    static void tickOpenWait(MaterialFetchEngine engine, Phase nextPhase, Runnable onTimeout) {
        if (isOpenReady(engine)) {
            engine.phase = nextPhase;
            return;
        }
        if (--engine.waitTicksLeft <= 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
            onTimeout.run();
        }
    }

    static void tickCloseWithHistory(
            MaterialFetchEngine engine, @Nullable ContainerPosition chestPos, Runnable onClosed) {
        if (engine.packClosePendingTicks > 0) {
            engine.packClosePendingTicks--;
            return;
        }
        AbstractContainerMenu menu = engine.mc.player.containerMenu;
        if (chestPos != null && menu != null && menu != engine.mc.player.inventoryMenu) {
            int topSize = RemoteContainerOps.countTopSlots(menu);
            if (topSize > 0) {
                FetchWhitelistStore.writeToChestHistory(
                        engine.mc, chestPos, menu, topSize, engine.openedScreenTitle);
            }
        }
        RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
        onClosed.run();
    }
}
