package me.zuogeren.slimefunhelperplus.module.litematica.restock;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import me.aleksilassila.litematica.printer.core.action.ResourceLease;
import me.aleksilassila.litematica.printer.printer.action.ActionBroker;
import me.aleksilassila.litematica.printer.runtime.PrinterRuntime;
import me.aleksilassila.litematica.printer.runtime.RuntimeAccess;
import me.matl114.accessors.access.KeyBindAccess;
import me.matl114.events.Event;
import me.matl114.hooks.BaritoneHooks;
import me.matl114.hacks.utils.move.goal.GoalBlockPos;
import me.matl114.hacks.utils.move.goal.GoalNear;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.litematica.LitematicaHelperModule;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.SelectionChestFinder.IntBox;
import me.zuogeren.slimefunhelperplus.util.BaritoneContainerHelper;
import me.zuogeren.slimefunhelperplus.util.BaritonePathGuard;
import me.zuogeren.slimefunhelperplus.util.ChatProgressBar;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 选区自动扫盒状态机：按木棍选区遍历所有未缓存容器，近距离走包传送、超距且装有 Baritone 时自动寻路过去，
 * 静音开箱写入模块专属 {@link RemoteContainerCache} 后返回起点。
 */
public final class SelectionContainerScanner {
    private static final String LEASE_OWNER = "sfhplus_selection_scan";
    private static final EnumSet<ResourceLease> LEASES = EnumSet.of(
            ResourceLease.LOOK,
            ResourceLease.MAIN_HAND,
            ResourceLease.INVENTORY,
            ResourceLease.CONTAINER,
            ResourceLease.INTERACTION);
    private static final long LEASE_TTL_NANOS = 10_000_000_000L;

    private enum Phase {
        IDLE,
        PICK_NEXT,
        BARITONE_APPROACH,
        LOCAL_APPROACH,
        WAIT_CONTENT,
        BARITONE_RETURN_HOME,
        LOCAL_RETURN_HOME,
        ROUTE_APPROACH,
        ROUTE_BACK
    }

    private final Minecraft mc = Minecraft.getInstance();
    private final LitematicaHelperModule module;
    private final RestockRuntime runtime;
    private final ChatProgressBar progressBar = new ChatProgressBar("sfhplus:selection_scan");
    private final BaritonePathGuard baritoneGuard = new BaritonePathGuard();
    private final List<ContainerPosition> remaining = new ArrayList<>();

    private Phase phase = Phase.IDLE;
    @Nullable
    private Vec3 scanAnchorPos;
    @Nullable
    private BlockPos scanAnchorBlockPos;
    @Nullable
    private Vec3 legReturnPos;
    @Nullable
    private ContainerPosition currentTarget;
    @Nullable
    private BlockPos currentTargetBlock;

    private int totalTargets;
    private int scannedCount;
    private int skippedCount;
    private int stepCooldown;
    private int waitTicksLeft;

    private boolean sawContent;
    @Nullable
    private Component openedScreenTitle;

    private boolean baritoneGoalActive;
    private long baritoneStartTick;
    private long baritoneDeadlineTick;
    private boolean printerLeaseAcquired;
    private double localBestDistSqr;
    private int localStagnantTicks;
    private boolean pressedUp;
    private boolean pressedJump;
    private boolean pressedShift;
    @Nullable
    private TeleportRoute route;
    @Nullable
    private Vec3 routeBackTarget;
    private int routeBackDelay;

    public SelectionContainerScanner(LitematicaHelperModule module, RestockRuntime runtime) {
        this.module = module;
        this.runtime = runtime;
    }

    public boolean isRunning() {
        return phase != Phase.IDLE;
    }

    /** 清空当前维度下模块专属容器缓存与远程补货冷却状态（不影响宿主 ChestHistory）。 */
    public boolean clearDimensionCache() {
        if (mc.level == null) {
            return false;
        }
        if (isRunning() || runtime.getEngine().isBusy()) {
            progressBar.finish("§e[RemoteRestock] 正在执行扫盒或远程补货，请先停止后再清空缓存");
            return true;
        }
        int removed = runtime.getCache().clearDimension(mc.level.dimension());
        runtime.getEngine().clearCacheState();
        progressBar.finish(
                removed > 0
                        ? "§a[RemoteRestock] 已清空当前维度远程补货缓存（共 " + removed + " 个，未影响宿主缓存）"
                        : "§7[RemoteRestock] 当前维度暂无可清空的远程补货缓存");
        return true;
    }

    public boolean shouldSuppressScreen() {
        return phase == Phase.WAIT_CONTENT;
    }

    public boolean toggleScan() {
        if (isRunning()) {
            cancelWithMessage("§e[RemoteRestock] 已手动停止选区扫盒（已缓存 " + scannedCount + " 个）");
            return true;
        }
        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            return false;
        }
        if (runtime.getEngine().isBusy()) {
            progressBar.finish("§e[RemoteRestock] 正在执行远程补货，请稍后再开始扫盒");
            return false;
        }
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            progressBar.finish("§e[RemoteRestock] 请先关闭当前容器界面后再开始扫盒");
            return false;
        }
        if (module.restockScanTravelMode.get() == ScanTravelMode.BARITONE
                && !BaritoneContainerHelper.isBaritoneAvailable()) {
            progressBar.finish("§e[RemoteRestock] 当前扫盒模式为 Baritone 寻路，但未检测到 Baritone");
            return false;
        }

        List<IntBox> boxes = SelectionChestFinder.collectWoodenStickSelectionBoxes();
        if (boxes.isEmpty()) {
            progressBar.finish("§e[RemoteRestock] 当前没有 Litematica 木棍选区");
            return false;
        }

        boolean rescan = module.restockRescanCachedContainers.get();
        List<ContainerPosition> targets =
                SelectionChestFinder.collectScanTargets(mc, runtime.getCache(), boxes, rescan);
        if (targets.isEmpty()) {
            progressBar.finish("§a[RemoteRestock] 选区内所有可打开容器均已缓存，无需再扫");
            return true;
        }

        remaining.clear();
        remaining.addAll(targets);
        totalTargets = targets.size();
        scannedCount = 0;
        skippedCount = 0;
        stepCooldown = 0;
        waitTicksLeft = 0;
        legReturnPos = null;
        currentTarget = null;
        currentTargetBlock = null;
        sawContent = false;
        openedScreenTitle = null;
        scanAnchorPos = mc.player.position();
        scanAnchorBlockPos = mc.player.blockPosition();
        tryAcquirePrinterLease();
        phase = Phase.PICK_NEXT;
        progressBar.update("§b[RemoteRestock] §3开始选区扫盒: 共 §e" + totalTargets + " §3个待扫容器", true);
        return true;
    }

    public void onPreSetScreen(Event<Screen> event) {
        if (shouldSuppressScreen() && event.context() instanceof AbstractContainerScreen<?>) {
            event.cancel();
        }
    }

    public void onOpenScreenPacket(Event<ClientboundOpenScreenPacket> event) {
        if (shouldSuppressScreen()) {
            openedScreenTitle = event.context().getTitle();
        }
    }

    public void onSetContentPacket(Event<ClientboundContainerSetContentPacket> event) {
        if (!shouldSuppressScreen() || mc.player == null) {
            return;
        }
        int containerId = event.context().containerId();
        if (containerId == 0) {
            return;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu != null && menu != mc.player.inventoryMenu && menu.containerId == containerId) {
            sawContent = true;
        }
    }

    public void onClosePacket(Event<ClientboundContainerClosePacket> event) {
        if (!shouldSuppressScreen()) {
            return;
        }
        sawContent = false;
        waitTicksLeft = 0;
    }

    public void onPreTick() {
        if (!isRunning()) {
            return;
        }
        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            forceStop();
            return;
        }
        switch (phase) {
            case PICK_NEXT -> tickPickNext();
            case BARITONE_APPROACH -> tickBaritoneApproach();
            case LOCAL_APPROACH -> tickLocalApproach();
            case WAIT_CONTENT -> tickWaitContent();
            case BARITONE_RETURN_HOME -> tickBaritoneReturnHome();
            case LOCAL_RETURN_HOME -> tickLocalReturnHome();
            case ROUTE_APPROACH -> tickRouteApproach();
            case ROUTE_BACK -> tickRouteBack();
            case IDLE -> {}
        }
    }

    public void onLeaveOrWorldSwitch() {
        if (isRunning()) {
            forceStop();
        }
    }

    public void cancelWithMessage(String message) {
        releaseMovementKeys();
        cancelBaritone();
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        if (legReturnPos != null) {
            RemoteContainerOps.executeSingleTickTeleport(
                    mc, mc.player.position(), legReturnPos, Math.max(200.0, module.restockMaxTeleportDistance.get()));
            RemoteContainerOps.alignAndAnchor(mc, legReturnPos);
            legReturnPos = null;
        }
        releasePrinterLease();
        clearState();
        progressBar.finish(message);
    }

    private void tickPickNext() {
        if (stepCooldown > 0) {
            stepCooldown--;
            return;
        }
        if (mc.player.containerMenu != mc.player.inventoryMenu) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            return;
        }

        boolean rescan = module.restockRescanCachedContainers.get();
        RemoteContainerCache cache = runtime.getCache();
        remaining.removeIf(pos -> !SelectionChestFinder.isValidOpenableContainer(mc, pos)
                || (!rescan && cache.contains(pos)));
        if (remaining.isEmpty()) {
            beginReturnHome();
            return;
        }

        Vec3 curPos = mc.player.position();
        remaining.sort(Comparator.comparingDouble(p -> p.getCenterPosition().distanceToSqr(curPos)));
        double maxDist = module.restockMaxTeleportDistance.get();
        ScanTravelMode travelMode = module.restockScanTravelMode.get();

        // 优先传送模式下，先尝试从当前位置单刻包传送到最近可达的容器
        if (travelMode == ScanTravelMode.TELEPORT_THEN_BARITONE) {
            for (int i = 0; i < remaining.size(); i++) {
                ContainerPosition candidate = remaining.get(i);
                BlockPos chestBlock = candidate.getFirst().getPos();
                if (candidate.getCenterPosition().distanceToSqr(curPos) > (maxDist + 6.0) * (maxDist + 6.0)) {
                    break;
                }
                Vec3 standPos = SelectionChestFinder.findHoverStandPos(mc, chestBlock, curPos);
                if (standPos == null) {
                    continue;
                }
                if (!RemoteContainerOps.executeDirectTeleport(mc, curPos, standPos, maxDist)) {
                    TeleportRoute planned = TeleportRoute.plan(mc, curPos, standPos, maxDist);
                    if (planned == null) {
                        continue;
                    }
                    remaining.remove(i);
                    legReturnPos = curPos;
                    if (route != null) {
                        route.cancel();
                    }
                    route = planned;
                    currentTarget = candidate;
                    currentTargetBlock = chestBlock;
                    phase = Phase.ROUTE_APPROACH;
                    String label = planned.isArchRoute() ? "穿墙分拍传送" : "路径规划分段传送";
                    updateProgress("§b[RemoteRestock] §3" + label + " (" + progressFraction() + ") → §e" + chestBlock.toShortString());
                    return;
                }
                remaining.remove(i);
                legReturnPos = curPos;
                RemoteContainerOps.keepAnchoredAtStandPos(mc);
                if (standPos.distanceToSqr(curPos) > 1.0E-4) {
                    // 单刻包传送后先确认真的到位再开箱，避免服务端回弹导致开箱包被忽略
                    currentTarget = candidate;
                    currentTargetBlock = chestBlock;
                    route = TeleportRoute.verifying(mc, standPos, maxDist);
                    phase = Phase.ROUTE_APPROACH;
                    return;
                }
                beginOpenContainer(candidate, chestBlock, false);
                return;
            }
        }

        // Baritone 模式或无可单刻传送目标时：由 Baritone 寻路到最近目标旁开箱（已在交互范围内直接开箱）
        if (BaritoneContainerHelper.isBaritoneAvailable()) {
            ContainerPosition next = remaining.removeFirst();
            BlockPos chestBlock = next.getFirst().getPos();
            legReturnPos = null;
            double eyeDistSqr = mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(chestBlock));
            if (eyeDistSqr <= 16.0D) {
                beginOpenContainer(next, chestBlock, true);
                return;
            }
            if (mc.player.getAbilities().flying
                    && canStartLocalFallback(curPos, Vec3.atCenterOf(chestBlock))) {
                startLocalApproach(next, chestBlock, eyeDistSqr);
                return;
            }
            double dist = Math.sqrt(next.getCenterPosition().distanceToSqr(curPos));
            long gameTick = mc.level.getGameTime();
            currentTarget = next;
            currentTargetBlock = chestBlock;
            baritoneStartTick = gameTick;
            baritoneDeadlineTick = gameTick + Math.max(200L, (long) (dist * 12.0));
            setBaritoneGoal(new GoalNear(chestBlock, 3.0D));
            phase = Phase.BARITONE_APPROACH;
            updateProgress(
                    travelMode == ScanTravelMode.BARITONE
                            ? ("§b[RemoteRestock] §3Baritone 扫盒寻路 (" + progressFraction() + ") → §e" + chestBlock.toShortString())
                            : ("§b[RemoteRestock] §3超距寻路扫盒 (" + progressFraction() + ") → §e" + chestBlock.toShortString()));
            return;
        }

        skippedCount += remaining.size();
        remaining.clear();
        beginReturnHome();
    }

    private void tickBaritoneApproach() {
        if (currentTarget == null || currentTargetBlock == null) {
            cancelBaritone();
            phase = Phase.PICK_NEXT;
            return;
        }
        if (!SelectionChestFinder.isValidOpenableContainer(mc, currentTarget)) {
            cancelBaritone();
            skippedCount++;
            currentTarget = null;
            currentTargetBlock = null;
            phase = Phase.PICK_NEXT;
            return;
        }
        double distSqr = mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(currentTargetBlock));
        if (distSqr <= 16.0D) {
            cancelBaritone();
            beginOpenContainer(currentTarget, currentTargetBlock, true);
            return;
        }
        long now = mc.level.getGameTime();
        boolean stalled = now - baritoneStartTick >= 4
                && !BaritoneHooks.getInstance().isBaritoneGoalPathingActive()
                && !BaritoneHooks.getInstance().isBaritoneControllingMovement();
        if (now >= baritoneDeadlineTick || stalled) {
            cancelBaritone();
            if (canStartLocalFallback(mc.player.position(), Vec3.atCenterOf(currentTargetBlock))) {
                // 脚下为潜影盒/箱子阵列或飞行悬停时 Baritone 无法走动，切换安全直行步进靠近
                startLocalApproach(currentTarget, currentTargetBlock, distSqr);
                return;
            }
            skippedCount++;
            currentTarget = null;
            currentTargetBlock = null;
            phase = Phase.PICK_NEXT;
        }
    }

    private void startLocalApproach(ContainerPosition target, BlockPos chestBlock, double eyeDistSqr) {
        long now = mc.level.getGameTime();
        currentTarget = target;
        currentTargetBlock = chestBlock;
        localBestDistSqr = eyeDistSqr;
        localStagnantTicks = 0;
        baritoneStartTick = now;
        baritoneDeadlineTick = now + 120L;
        phase = Phase.LOCAL_APPROACH;
        updateProgress("§b[RemoteRestock] §3走近容器 (" + progressFraction() + ") → §e" + chestBlock.toShortString());
    }

    private void tickLocalApproach() {
        if (currentTarget == null || currentTargetBlock == null) {
            releaseMovementKeys();
            phase = Phase.PICK_NEXT;
            return;
        }
        if (!SelectionChestFinder.isValidOpenableContainer(mc, currentTarget)) {
            releaseMovementKeys();
            skippedCount++;
            currentTarget = null;
            currentTargetBlock = null;
            phase = Phase.PICK_NEXT;
            return;
        }
        Vec3 targetCenter = Vec3.atCenterOf(currentTargetBlock);
        double distSqr = mc.player.getEyePosition().distanceToSqr(targetCenter);
        if (distSqr <= 16.0D) {
            releaseMovementKeys();
            beginOpenContainer(currentTarget, currentTargetBlock, true);
            return;
        }
        long now = mc.level.getGameTime();
        if ((!mc.player.getAbilities().flying && isHazardAhead(targetCenter))
                || now >= baritoneDeadlineTick) {
            releaseMovementKeys();
            skippedCount++;
            currentTarget = null;
            currentTargetBlock = null;
            phase = Phase.PICK_NEXT;
            return;
        }
        if (distSqr < localBestDistSqr - 0.08D) {
            localBestDistSqr = distSqr;
            localStagnantTicks = 0;
        } else if (++localStagnantTicks >= 25) {
            releaseMovementKeys();
            skippedCount++;
            currentTarget = null;
            currentTargetBlock = null;
            phase = Phase.PICK_NEXT;
            return;
        }
        stepLocalMoveToward(targetCenter);
    }

    private void tickWaitContent() {
        if (legReturnPos != null) {
            RemoteContainerOps.keepAnchoredAtStandPos(mc);
        }
        if (!sawContent) {
            if (--waitTicksLeft > 0) {
                return;
            }
            skippedCount++;
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            finishLegAndAdvance();
            return;
        }

        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu != null && menu != mc.player.inventoryMenu && currentTarget != null) {
            int topSize = RemoteContainerOps.countTopSlots(menu);
            RemoteContainerOps.updateContainerCache(runtime.getCache(), currentTarget, menu, topSize);
            scannedCount++;
        } else {
            skippedCount++;
        }
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        finishLegAndAdvance();
    }

    private void finishLegAndAdvance() {
        if (legReturnPos != null) {
            // 先等一刻让服务端收到最新位置（潜影盒盖子会把玩家往上推），再从真实位置传回
            routeBackTarget = legReturnPos;
            route = null;
            routeBackDelay = 1;
            phase = Phase.ROUTE_BACK;
            return;
        }
        finishLegTail();
    }

    private void tickRouteApproach() {
        RemoteContainerOps.keepAnchoredAtStandPos(mc);
        TeleportRoute active = route;
        if (active == null || currentTarget == null || currentTargetBlock == null) {
            route = null;
            skippedCount++;
            finishLegAndAdvance();
            return;
        }
        TeleportRoute.State state = active.tick();
        if (state == TeleportRoute.State.RUNNING) {
            return;
        }
        route = null;
        if (state == TeleportRoute.State.DONE) {
            beginOpenContainer(currentTarget, currentTargetBlock, false);
        } else {
            skippedCount++;
            finishLegAndAdvance();
        }
    }

    private void tickRouteBack() {
        RemoteContainerOps.keepAnchoredAtStandPos(mc);
        if (route == null && routeBackTarget != null) {
            if (routeBackDelay > 0) {
                routeBackDelay--;
                return;
            }
            Vec3 back = routeBackTarget;
            Vec3 from = mc.player.position();
            double maxDist = Math.max(200.0, module.restockMaxTeleportDistance.get());
            if (from.distanceToSqr(back) > 1.0E-4) {
                if (RemoteContainerOps.executeDirectTeleport(mc, from, back, maxDist)) {
                    route = TeleportRoute.verifying(mc, back, maxDist);
                } else {
                    route = TeleportRoute.plan(mc, from, back, maxDist);
                }
            }
            if (route == null) {
                RemoteContainerOps.alignAndAnchor(mc, back);
                routeBackTarget = null;
                legReturnPos = null;
                stepCooldown = 1;
                finishLegTail();
            }
            return;
        }
        TeleportRoute active = route;
        if (active != null) {
            TeleportRoute.State state = active.tick();
            if (state == TeleportRoute.State.RUNNING) {
                return;
            }
        }
        route = null;
        Vec3 back = routeBackTarget;
        routeBackTarget = null;
        if (back != null) {
            RemoteContainerOps.alignAndAnchor(mc, back);
        }
        legReturnPos = null;
        stepCooldown = 1;
        finishLegTail();
    }

    private void finishLegTail() {
        currentTarget = null;
        currentTargetBlock = null;
        sawContent = false;
        openedScreenTitle = null;
        updateProgress("§b[RemoteRestock] §3扫盒中 (" + progressFraction() + ") §7已缓存 " + scannedCount);
        phase = Phase.PICK_NEXT;
    }

    private void beginReturnHome() {
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        if (scanAnchorPos == null || scanAnchorBlockPos == null) {
            finishSuccess(null);
            return;
        }
        double distSqr = mc.player.position().distanceToSqr(scanAnchorPos);
        if (distSqr <= 2.25) {
            finishSuccess(null);
            return;
        }
        double maxDist = module.restockMaxTeleportDistance.get();
        if (module.restockScanTravelMode.get() == ScanTravelMode.TELEPORT_THEN_BARITONE
                && RemoteContainerOps.executeSingleTickTeleport(mc, mc.player.position(), scanAnchorPos, maxDist)) {
            RemoteContainerOps.alignAndAnchor(mc, scanAnchorPos);
            finishSuccess(null);
            return;
        }
        if (mc.player.getAbilities().flying
                && scanAnchorPos != null
                && canStartLocalFallback(mc.player.position(), scanAnchorPos)) {
            startLocalReturnHome(distSqr);
            return;
        }
        if (BaritoneContainerHelper.isBaritoneAvailable()) {
            long gameTick = mc.level.getGameTime();
            baritoneStartTick = gameTick;
            baritoneDeadlineTick = gameTick + Math.max(200L, (long) (Math.sqrt(distSqr) * 12.0));
            setBaritoneGoal(new GoalBlockPos(scanAnchorBlockPos));
            phase = Phase.BARITONE_RETURN_HOME;
            updateProgress("§b[RemoteRestock] §3扫盒完成，Baritone 正在返回起点...");
            return;
        }
        finishSuccess("§e（超出最大传送距离且无 Baritone，停留在当前位置）");
    }

    private void tickBaritoneReturnHome() {
        if (scanAnchorBlockPos == null
                || BaritoneContainerHelper.isAtReturnPosition(mc.player, scanAnchorBlockPos)) {
            cancelBaritone();
            finishSuccess(null);
            return;
        }
        long now = mc.level.getGameTime();
        boolean stalled = now - baritoneStartTick >= 4
                && !BaritoneHooks.getInstance().isBaritoneGoalPathingActive()
                && !BaritoneHooks.getInstance().isBaritoneControllingMovement();
        if (now >= baritoneDeadlineTick || stalled) {
            cancelBaritone();
            if (scanAnchorPos != null
                    && canStartLocalFallback(mc.player.position(), scanAnchorPos)) {
                startLocalReturnHome(mc.player.position().distanceToSqr(scanAnchorPos));
                return;
            }
            finishSuccess("§e（Baritone 返回起点超时或受阻）");
        }
    }

    private void startLocalReturnHome(double distSqr) {
        long now = mc.level.getGameTime();
        localBestDistSqr = distSqr;
        localStagnantTicks = 0;
        baritoneStartTick = now;
        baritoneDeadlineTick = now + 140L;
        phase = Phase.LOCAL_RETURN_HOME;
        updateProgress("§b[RemoteRestock] §3扫盒完成，正在走回起点...");
    }

    private void tickLocalReturnHome() {
        if (scanAnchorBlockPos == null
                || scanAnchorPos == null
                || BaritoneContainerHelper.isAtReturnPosition(mc.player, scanAnchorBlockPos)) {
            releaseMovementKeys();
            finishSuccess(null);
            return;
        }
        double distSqr = mc.player.position().distanceToSqr(scanAnchorPos);
        long now = mc.level.getGameTime();
        if ((!mc.player.getAbilities().flying && isHazardAhead(scanAnchorPos))
                || now >= baritoneDeadlineTick) {
            releaseMovementKeys();
            finishSuccess("§e（返回起点前方存在落差/危险，已停止在附近）");
            return;
        }
        if (distSqr < localBestDistSqr - 0.08D) {
            localBestDistSqr = distSqr;
            localStagnantTicks = 0;
        } else if (++localStagnantTicks >= 25) {
            releaseMovementKeys();
            finishSuccess("§e（返回起点受阻，已停止在附近）");
            return;
        }
        stepLocalMoveToward(scanAnchorPos);
    }

    private void beginOpenContainer(
            ContainerPosition target, BlockPos chestBlock, boolean updateProgressText) {
        currentTarget = target;
        currentTargetBlock = chestBlock;
        sawContent = false;
        openedScreenTitle = null;
        waitTicksLeft = module.restockResponseTimeoutTicks.get();
        phase = Phase.WAIT_CONTENT;
        if (updateProgressText) {
            updateProgress("§b[RemoteRestock] §3正在读取容器 (" + progressFraction() + ") §e" + chestBlock.toShortString());
        }
        BaritoneContainerHelper.openContainer(mc, chestBlock);
    }

    private void finishSuccess(@Nullable String extraNote) {
        int done = scannedCount;
        int skip = skippedCount;
        releasePrinterLease();
        clearState();
        String msg = "§a[RemoteRestock] 选区扫盒完成：已缓存 §e"
                + done
                + " §a个容器"
                + (skip > 0 ? "§7（跳过 " + skip + " 个）" : "")
                + (extraNote != null ? " " + extraNote : "");
        progressBar.finish(msg);
    }

    private void forceStop() {
        releaseMovementKeys();
        cancelBaritone();
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        releasePrinterLease();
        clearState();
        progressBar.clear();
    }

    private boolean canStartLocalFallback(Vec3 from, Vec3 target) {
        if (from == null || target == null || mc.player == null || mc.level == null) {
            return false;
        }
        double horizDistSqr = (target.x - from.x) * (target.x - from.x)
                + (target.z - from.z) * (target.z - from.z);
        double maxRange = mc.player.getAbilities().flying ? 36.0D : 24.0D;
        if (horizDistSqr > maxRange * maxRange || Math.abs(target.y - from.y) > (mc.player.getAbilities().flying ? 20.0D : 5.0D)) {
            return false;
        }
        return mc.player.getAbilities().flying || !isHazardAhead(target);
    }

    private boolean isHazardAhead(Vec3 target) {
        if (mc.player == null || mc.level == null || target == null) {
            return true;
        }
        Vec3 pos = mc.player.position();
        double dx = target.x - pos.x;
        double dz = target.z - pos.z;
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 0.25D) {
            return false;
        }
        double stepX = pos.x + (dx / len) * 0.85D;
        double stepZ = pos.z + (dz / len) * 0.85D;
        int bx = Mth.floor(stepX);
        int bz = Mth.floor(stepZ);
        int feetY = mc.player.blockPosition().getY();
        for (int dy = -1; dy <= 1; dy++) {
            BlockState s = mc.level.getBlockState(new BlockPos(bx, feetY + dy, bz));
            if (s.is(Blocks.LAVA) || s.is(Blocks.FIRE) || s.is(Blocks.SOUL_FIRE) || s.is(Blocks.MAGMA_BLOCK)) {
                return true;
            }
        }
        // 前方 3 格内若全为空气则判定有跌落风险，不盲目走过去
        for (int drop = 0; drop <= 3; drop++) {
            BlockPos checkPos = new BlockPos(bx, feetY - drop, bz);
            BlockState s = mc.level.getBlockState(checkPos);
            if (s.is(Blocks.LAVA) || s.is(Blocks.FIRE) || s.is(Blocks.SOUL_FIRE)) {
                return true;
            }
            if (!s.getCollisionShape(mc.level, checkPos).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private void stepLocalMoveToward(Vec3 target) {
        if (mc.player == null || mc.options == null) {
            return;
        }
        Vec3 eye = mc.player.getEyePosition();
        double dx = target.x - eye.x;
        double dz = target.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        if (horiz > 1.0E-4) {
            float yaw = (float) (Mth.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
            mc.player.setYRot(yaw);
            mc.player.setYHeadRot(yaw);
        }
        setControlledKey(mc.options.keyUp, true, 0);
        if (mc.player.getAbilities().flying) {
            if (eye.y < target.y + 0.5D) {
                setControlledKey(mc.options.keyJump, true, 1);
                setControlledKey(mc.options.keyShift, false, 2);
            } else if (eye.y > target.y + 2.5D) {
                setControlledKey(mc.options.keyJump, false, 1);
                setControlledKey(mc.options.keyShift, true, 2);
            } else {
                setControlledKey(mc.options.keyJump, false, 1);
                setControlledKey(mc.options.keyShift, false, 2);
            }
        } else {
            setControlledKey(mc.options.keyShift, false, 2);
            boolean needJump = mc.player.horizontalCollision && mc.player.onGround();
            setControlledKey(mc.options.keyJump, needJump, 1);
        }
    }

    private void setControlledKey(KeyMapping key, boolean down, int kind) {
        if (key == null) {
            return;
        }
        if (down) {
            key.setDown(true);
            switch (kind) {
                case 0 -> pressedUp = true;
                case 1 -> pressedJump = true;
                case 2 -> pressedShift = true;
                default -> {}
            }
        } else {
            boolean wasMine = switch (kind) {
                case 0 -> pressedUp;
                case 1 -> pressedJump;
                case 2 -> pressedShift;
                default -> false;
            };
            if (wasMine) {
                KeyBindAccess.of(key).resetKeyState();
                switch (kind) {
                    case 0 -> pressedUp = false;
                    case 1 -> pressedJump = false;
                    case 2 -> pressedShift = false;
                    default -> {}
                }
            }
        }
    }

    private void releaseMovementKeys() {
        if (mc.options == null) {
            pressedUp = false;
            pressedJump = false;
            pressedShift = false;
            return;
        }
        setControlledKey(mc.options.keyUp, false, 0);
        setControlledKey(mc.options.keyJump, false, 1);
        setControlledKey(mc.options.keyShift, false, 2);
    }

    private void clearState() {
        phase = Phase.IDLE;
        remaining.clear();
        scanAnchorPos = null;
        scanAnchorBlockPos = null;
        legReturnPos = null;
        if (route != null) {
            route.cancel();
            route = null;
        }
        routeBackTarget = null;
        currentTarget = null;
        currentTargetBlock = null;
        totalTargets = 0;
        scannedCount = 0;
        skippedCount = 0;
        stepCooldown = 0;
        waitTicksLeft = 0;
        sawContent = false;
        openedScreenTitle = null;
    }

    private String progressFraction() {
        return (scannedCount + skippedCount) + "/" + Math.max(1, totalTargets);
    }

    private void updateProgress(String text) {
        progressBar.update(text);
    }

    private void setBaritoneGoal(me.matl114.hacks.utils.move.goal.IPathGoal goal) {
        try {
            baritoneGuard.engage();
            BaritoneHooks.getInstance().setBaritoneCurrentGoal(goal);
            baritoneGoalActive = true;
        } catch (Throwable ignored) {
            baritoneGoalActive = false;
            baritoneGuard.release();
        }
    }

    private void cancelBaritone() {
        if (baritoneGoalActive) {
            try {
                BaritoneHooks.getInstance().cancelBaritone();
            } catch (Throwable ignored) {
            }
            baritoneGoalActive = false;
        }
        baritoneGuard.release();
    }

    private void tryAcquirePrinterLease() {
        if (!FabricLoader.getInstance().isModLoaded("litematica-printer")) {
            return;
        }
        try {
            PrinterRuntime rt = RuntimeAccess.currentOrNull();
            if (rt != null) {
                ActionBroker broker = rt.actionBroker();
                if (broker != null) {
                    printerLeaseAcquired = broker.tryAcquire(LEASE_OWNER, LEASES, LEASE_TTL_NANOS);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void releasePrinterLease() {
        if (!printerLeaseAcquired) {
            return;
        }
        printerLeaseAcquired = false;
        try {
            PrinterRuntime rt = RuntimeAccess.currentOrNull();
            if (rt != null && rt.actionBroker() != null) {
                rt.actionBroker().releaseOwner(LEASE_OWNER);
            }
        } catch (Throwable ignored) {
        }
    }
}
