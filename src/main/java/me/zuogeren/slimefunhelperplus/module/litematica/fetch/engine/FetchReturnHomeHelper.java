package me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine;

import fi.dy.masa.litematica.materials.MaterialListBase;
import me.matl114.hacks.utils.move.goal.GoalNear;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchTravelMode;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.ActiveGoal;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.Mode;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.Phase;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.RemoteContainerOps;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.TeleportRoute;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialBuyScreen;
import me.zuogeren.slimefunhelperplus.util.BaritoneContainerHelper;
import me.zuogeren.slimefunhelperplus.util.BaritonePathGuard;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * 投影自动收集返程与收尾播报辅助。
 */
final class FetchReturnHomeHelper {
    private final MaterialFetchEngine engine;

    FetchReturnHomeHelper(MaterialFetchEngine engine) {
        this.engine = engine;
    }

    void beginReturnHome() {
        if (engine.lockedAnchorPos == null || engine.mc.player.position().distanceToSqr(engine.lockedAnchorPos) <= 9.0D) {
            onArrivedAtHome();
            return;
        }
        Vec3 cur = engine.mc.player.position();
        if (engine.module.fetchTravelMode.get() == FetchTravelMode.TELEPORT_THEN_BARITONE) {
            double maxDist = engine.module.fetchMaxTeleportDistance.get();
            if (cur.distanceToSqr(engine.lockedAnchorPos) <= (maxDist + 6.0D) * (maxDist + 6.0D)) {
                if (RemoteContainerOps.executeDirectTeleport(engine.mc, cur, engine.lockedAnchorPos, maxDist)) {
                    RemoteContainerOps.alignAndAnchor(engine.mc, engine.lockedAnchorPos);
                    onArrivedAtHome();
                    return;
                }
                TeleportRoute planned = TeleportRoute.plan(engine.mc, cur, engine.lockedAnchorPos, maxDist);
                if (planned != null) {
                    engine.setActiveRoute(planned);
                    engine.phase = Phase.RETURN_HOME_ROUTE;
                    engine.updateProgress(engine.craftController.returnHomeForCraftTable
                            ? "§b[LitematicaHelper] §3返回锁定起点寻找工作台..."
                            : "§b[LitematicaHelper] §3返回锁定起点...");
                    return;
                }
            }
        }
        if (BaritoneContainerHelper.isBaritoneAvailable()) {
            long now = engine.mc.level.getGameTime();
            double dist = Math.sqrt(cur.distanceToSqr(engine.lockedAnchorPos));
            engine.phaseStartTick = now;
            engine.deadlineTick = now + Math.max(200L, (long) (dist * 14.0D));
            engine.setBaritoneGoal(new GoalNear(BlockPos.containing(engine.lockedAnchorPos), 2.0D));
            engine.phase = Phase.RETURN_HOME_BARITONE;
            engine.updateProgress(engine.craftController.returnHomeForCraftTable
                    ? "§b[LitematicaHelper] §3Baritone 返回起点寻找工作台..."
                    : "§b[LitematicaHelper] §3Baritone 返回锁定起点...");
            return;
        }
        onArrivedAtHome();
    }

    private void onArrivedAtHome() {
        if (engine.craftController.returnHomeForCraftTable) {
            engine.craftController.returnHomeForCraftTable = false;
            engine.phase = Phase.CRAFT_START;
            return;
        }
        finishRun();
    }

    void tickReturnHomeBaritone() {
        if (engine.lockedAnchorPos == null || engine.mc.player.position().distanceToSqr(engine.lockedAnchorPos) <= 9.0D) {
            engine.cancelBaritone();
            onArrivedAtHome();
            return;
        }
        long now = engine.mc.level.getGameTime();
        boolean stalled = now - engine.phaseStartTick >= MaterialFetchEngine.BARITONE_STALL_GRACE_TICKS
                && !BaritonePathGuard.isPathingActive();
        if (now >= engine.deadlineTick || stalled) {
            engine.cancelBaritone();
            onArrivedAtHome();
        }
    }

    void tickReturnHomeRoute() {
        if (engine.activeRoute == null) {
            onArrivedAtHome();
            return;
        }
        TeleportRoute.State state = engine.activeRoute.tick();
        if (state == TeleportRoute.State.RUNNING) {
            return;
        }
        engine.cancelRoute();
        onArrivedAtHome();
    }

    private void finishRun() {
        if (engine.mode == Mode.SCANNING) {
            String msg = String.format(
                    "§a[LitematicaHelper] 扫描完成：成功记录 %d 个，跳过 %d 个（共 %d 个）",
                    engine.scanDone, engine.scanSkipped, engine.scanTotal);
            engine.clearAllState();
            engine.finishProgress(msg);
            return;
        }
        int shortfallTypes = 0;
        int shortfallTotal = 0;
        int satisfiedTypes = 0;
        for (ActiveGoal goal : engine.goals.values()) {
            if (goal.remaining > 0) {
                shortfallTypes++;
                shortfallTotal += goal.remaining;
            } else {
                satisfiedTypes++;
            }
        }
        int restoredCount = engine.dumpAndStashController.getRestoredItemCount();
        String summary = String.format(
                "§a[LitematicaHelper] 自动收集完成：收齐 %d 种 / 取出 %d 个%s，装箱 %d 盒%s%s%s（锁定起点半径 %s）",
                satisfiedTypes,
                engine.totalCollectedItems,
                engine.totalCraftedItems > 0 ? String.format("，自动合成 %d 个", engine.totalCraftedItems) : "",
                engine.packedShulkerCount,
                engine.depositedShulkerCount > 0
                        ? String.format("（存入卸货容器 %d 盒）", engine.depositedShulkerCount)
                        : "",
                restoredCount > 0 ? String.format("，已取回原背包 %d 格", restoredCount) : "",
                shortfallTypes > 0 ? String.format(" | §e仍缺 %d 种 / %d 个", shortfallTypes, shortfallTotal) : "",
                MaterialFetchEngine.formatRadius(engine.lockedRadius));
        boolean openShop = (shortfallTypes > 0 || engine.hadMissingOnStart)
                && engine.module.fetchOpenShopOnShortfall.get()
                && engine.sourceMaterialList != null;
        MaterialListBase listForShop = engine.sourceMaterialList;
        engine.clearAllState();
        engine.finishProgress(summary);
        if (openShop && listForShop != null) {
            HostScreens.set(engine.mc, new LitematicaMaterialBuyScreen(HostScreens.current(engine.mc), listForShop));
        }
    }
}
