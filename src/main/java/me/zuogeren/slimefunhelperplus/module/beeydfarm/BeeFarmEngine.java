package me.zuogeren.slimefunhelperplus.module.beeydfarm;

import java.awt.Color;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.matl114.accessors.access.KeyBindAccess;
import me.matl114.events.Event;
import me.matl114.events.impl.Render3D;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.hacks.utils.RenderUtils;
import me.matl114.hacks.utils.move.goal.GoalBlockPos;
import me.matl114.hacks.utils.move.goal.GoalNear;
import me.matl114.hacks.utils.move.goal.IPathGoal;
import me.matl114.hooks.BaritoneHooks;
import me.matl114.versioned.api.VPacket;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.RemoteContainerOps;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopBaritoneCollector;
import me.zuogeren.slimefunhelperplus.util.BaritonePathGuard;
import me.zuogeren.slimefunhelperplus.util.ChatProgressBar;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 自动蜂场核心状态机：负责工作区解析、Baritone 巡逻、蜂箱采集、蜜脾掉落物捡取与箱子存取闭环。
 */
final class BeeFarmEngine {
    private static final double INTERACT_REACH_SQR = 4.2D * 4.2D;
    private static final double DROP_WAIT_IN_PLACE_DIST_SQR = 0.55D * 0.55D;
    private static final double DROP_NUDGE_MAX_DIST_SQR = 3.2D * 3.2D;
    private static final int HIVE_FAIL_COOLDOWN_TICKS = 300;
    private static final int CONTAINER_FAIL_COOLDOWN_TICKS = 300;
    private static final int DROP_FAIL_COOLDOWN_TICKS = 200;
    private static final int DROP_NUDGE_MAX_TICKS = 28;
    private static final int CONTAINER_MEMORY_TTL_TICKS = 600;
    private static final int CONTAINER_WAIT_TIMEOUT_TICKS = 30;
    private static final int STANDBY_RECHECK_TICKS = 6;
    private static final int ENCLOSED_REVALIDATE_TICKS = 100;

    private enum Phase {
        IDLE,
        DECIDE_NEXT,
        APPROACH_HIVE,
        APPROACH_DROP,
        APPROACH_CONTAINER,
        WAIT_CONTAINER
    }

    private enum ContainerTask {
        DEPOSIT,
        RESUPPLY
    }

    private final Minecraft mc = Minecraft.getInstance();
    private final AutoBeeydFarmModule module;
    private final ChatProgressBar progressBar = new ChatProgressBar("sfhplus:auto_beeyd_farm");
    private final BaritonePathGuard baritoneGuard = new BaritonePathGuard();

    private final Map<BlockPos, Long> hiveCooldownUntil = new HashMap<>();
    private final Map<BlockPos, Long> containerCooldownUntil = new HashMap<>();
    private final Set<BlockPos> probedContainers = new HashSet<>();
    private final Set<BlockPos> knownProductContainers = new HashSet<>();
    private final Set<BlockPos> fullDepositContainers = new HashSet<>();
    private final Set<BlockPos> knownSupplyContainers = new HashSet<>();
    private final Set<BlockPos> emptySupplyContainers = new HashSet<>();
    private final Map<Integer, Long> dropCooldownUntil = new HashMap<>();

    private Phase phase = Phase.IDLE;
    @Nullable
    private BeeWorkArea cachedArea;
    @Nullable
    private BeeAreaMode cachedAreaMode;
    private int cachedEnclosedRadius = -1;
    @Nullable
    private BeeHarvestMode lastHarvestMode;
    private long lastAreaResolveTick = -1000L;
    private long lastContainerMemoryResetTick = 0L;

    @Nullable
    private BlockPos targetHivePos;
    @Nullable
    private BlockPos targetContainerPos;
    @Nullable
    private ContainerTask containerTask;
    private int targetDropEntityId = -1;
    @Nullable
    private BlockPos targetDropBlockPos;
    private boolean dropNudgeActive;
    private int dropNudgeTicksLeft;
    private long lastDropGoalUpdateTick;
    private boolean pressedMoveUp;
    private boolean pressedMoveJump;

    private boolean baritoneGoalActive;
    private long baritoneStartTick;
    private long baritoneDeadlineTick;

    private boolean sawContainerContent;
    private int containerWaitTicksLeft;
    private int actionCooldownTicks;
    private int standbyTicksLeft;

    private int harvestedCount;
    private int depositedStacks;
    private int resuppliedStacks;

    BeeFarmEngine(AutoBeeydFarmModule module) {
        this.module = module;
    }

    void onModuleEnabled() {
        clearRuntimeState();
        phase = Phase.DECIDE_NEXT;
        if (mc.level != null) {
            lastContainerMemoryResetTick = mc.level.getGameTime();
        }
        progressBar.update("§b[AutoBeeydFarm] §3自动蜂场已启动，正在检测工作区...", true);
    }

    void onModuleDisabled() {
        int totalHarvested = harvestedCount;
        int totalDeposited = depositedStacks;
        forceStop(false);
        if (totalHarvested > 0 || totalDeposited > 0) {
            progressBar.finish(
                    "§a[AutoBeeydFarm] 自动蜂场已停止：本次采集 §e"
                            + totalHarvested
                            + " §a次"
                            + (totalDeposited > 0 ? "，存箱 §e" + totalDeposited + " §a组" : ""));
        } else {
            progressBar.clear();
        }
    }

    void onLeaveOrWorldSwitch() {
        forceStop(true);
    }

    boolean shouldSuppressScreen() {
        return phase == Phase.WAIT_CONTAINER;
    }

    void onPreSetScreen(Event<Screen> event) {
        if (shouldSuppressScreen() && event.context() instanceof AbstractContainerScreen<?>) {
            event.cancel();
        }
    }

    void onSetContentPacket(Event<ClientboundContainerSetContentPacket> event) {
        if (!shouldSuppressScreen() || mc.player == null) {
            return;
        }
        int containerId = event.context().containerId();
        if (containerId == 0) {
            return;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu != null && menu != mc.player.inventoryMenu && menu.containerId == containerId) {
            sawContainerContent = true;
        }
    }

    void onClosePacket(Event<ClientboundContainerClosePacket> event) {
        if (shouldSuppressScreen()) {
            sawContainerContent = false;
            containerWaitTicksLeft = 0;
        }
    }

    void onPreTick() {
        if (!module.isActive()) {
            if (phase != Phase.IDLE) {
                forceStop(true);
            }
            return;
        }
        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            forceStop(true);
            return;
        }
        if (phase == Phase.IDLE) {
            onModuleEnabled();
        }

        // 玩家手动打开了其他界面时礼让暂停，不干扰手动操作
        if (phase != Phase.WAIT_CONTAINER && mc.player.containerMenu != mc.player.inventoryMenu) {
            releaseMoveKeys();
            cancelBaritone();
            return;
        }

        if (actionCooldownTicks > 0) {
            actionCooldownTicks--;
            return;
        }

        long now = mc.level.getGameTime();
        if (now - lastContainerMemoryResetTick >= CONTAINER_MEMORY_TTL_TICKS) {
            fullDepositContainers.clear();
            emptySupplyContainers.clear();
            lastContainerMemoryResetTick = now;
        }

        BeeHarvestMode currentMode = module.harvestMode.get();
        if (lastHarvestMode != currentMode) {
            lastHarvestMode = currentMode;
            knownSupplyContainers.clear();
            emptySupplyContainers.clear();
            probedContainers.clear();
        }

        switch (phase) {
            case DECIDE_NEXT -> tickDecideNext(now);
            case APPROACH_HIVE -> tickApproachHive(now);
            case APPROACH_DROP -> tickApproachDrop(now);
            case APPROACH_CONTAINER -> tickApproachContainer(now);
            case WAIT_CONTAINER -> tickWaitContainer(now);
            case IDLE -> {}
        }
    }

    void onRender3D(Event<Render3D> event) {
        if (!module.isActive() || mc.level == null || mc.player == null) {
            return;
        }
        var stack = event.context().stack();
        BeeWorkArea area = cachedArea;
        if (module.renderEnclosedBounds.get()
                && area != null
                && area.isValid()
                && area.mode() == BeeAreaMode.ENCLOSED_ROOM
                && area.bounds() != null) {
            BeeWorkArea.IntBox b = area.bounds();
            Vec3 from = new Vec3(b.minX(), b.minY(), b.minZ());
            Vec3 to = new Vec3(b.maxX() + 1.0D, b.maxY() + 1.0D, b.maxZ() + 1.0D);
            RenderUtils.drawOutlinedBox(stack, from, to, new Color(80, 220, 140, 180));
        }

        if (!module.renderTargetBox.get()) {
            return;
        }
        if (targetHivePos != null) {
            Vec3 from = Vec3.atLowerCornerOf(targetHivePos);
            Vec3 to = from.add(1.0D, 1.0D, 1.0D);
            RenderUtils.drawSolidBox(stack, from, to, new Color(255, 195, 30, 55));
            RenderUtils.drawOutlinedBox(stack, from, to, new Color(255, 200, 40, 230));
        } else if (targetContainerPos != null) {
            Vec3 from = Vec3.atLowerCornerOf(targetContainerPos);
            Vec3 to = from.add(1.0D, 1.0D, 1.0D);
            RenderUtils.drawSolidBox(stack, from, to, new Color(60, 210, 255, 50));
            RenderUtils.drawOutlinedBox(stack, from, to, new Color(70, 220, 255, 230));
        }
    }

    private void tickDecideNext(long now) {
        if (standbyTicksLeft > 0) {
            standbyTicksLeft--;
            return;
        }

        BeeWorkArea area = ensureWorkArea(now);
        if (area == null || !area.isValid()) {
            cancelBaritone();
            targetHivePos = null;
            targetContainerPos = null;
            targetDropEntityId = -1;
            targetDropBlockPos = null;
            if (area == null || area.status() == BeeWorkArea.Status.OPEN_SPACE) {
                progressBar.update("§e[AutoBeeydFarm] 当前处于开放空间，不工作（请进入密闭蜂房或切换为投影选区）");
            } else {
                progressBar.update("§e[AutoBeeydFarm] 未检测到 Litematica 木棍选区，等待框选...");
            }
            standbyTicksLeft = 40;
            return;
        }

        // 1. 优先捡取工作区内的蜜脾/蜂蜜瓶掉落物（若开启且背包还能装下）
        if (module.autoPickupDrops.get()) {
            ItemEntity drop = BeeFarmScanner.findNearestProductDrop(
                    mc.level, mc.player.position(), area, dropCooldownUntil, now);
            if (drop != null && BeeFarmInventoryHelper.canAcceptStack(mc.player.getInventory(), drop.getItem())) {
                if (beginApproachDrop(drop, now)) {
                    return;
                }
            }
        }

        // 2. 背包快满且有产物时，优先去工作区内箱子存产物
        int reserveSlots = module.reserveEmptySlots.get();
        if (module.autoContainerCycle.get()
                && BeeFarmInventoryHelper.needsDeposit(mc.player.getInventory(), reserveSlots)) {
            if (beginContainerCycle(area, ContainerTask.DEPOSIT, now)) {
                return;
            }
            progressBar.update(
                    "§e[AutoBeeydFarm] 背包已满且工作区内无可用空箱，暂停等待整理 " + statsSuffix());
            standbyTicksLeft = 40;
            return;
        }

        // 3. 检查当前模式工具/耗材是否充足，不足时去箱子补给
        BeeHarvestMode harvestMode = module.harvestMode.get();
        int toolSlot = BeeFarmInventoryHelper.findBestToolSlot(mc.player.getInventory(), harvestMode);
        if (toolSlot < 0) {
            if (module.autoContainerCycle.get() && beginContainerCycle(area, ContainerTask.RESUPPLY, now)) {
                return;
            }
            String missingName = harvestMode == BeeHarvestMode.HONEYCOMB ? "可用剪刀" : "空玻璃瓶";
            progressBar.update(
                    "§e[AutoBeeydFarm] 缺少" + missingName + "（工作区箱子中也未找到），暂停等待补充 " + statsSuffix());
            standbyTicksLeft = 40;
            return;
        }

        // 4. 扫描满蜜蜂箱/蜂巢
        BeeFarmScanner.HiveScanResult scan = BeeFarmScanner.scanReadyHives(
                mc.level,
                mc.player.position(),
                area,
                module.harvestBeehives.get(),
                module.harvestBeeNests.get(),
                module.requireCampfire.get(),
                hiveCooldownUntil,
                now);

        if (scan.readyHives().isEmpty()) {
            targetHivePos = null;
            targetContainerPos = null;
            if (isLikelyDefaultOriginSelection(area)) {
                progressBar.update("§e[AutoBeeydFarm] 投影选区疑似为默认原点 (0,0,0)，请先用木棍框选蜂场");
            } else {
                String campfireNote = scan.skippedNoCampfire() > 0
                        ? "§7（已跳过 " + scan.skippedNoCampfire() + " 个无营火满蜜蜂箱）"
                        : "";
                progressBar.update("§b[AutoBeeydFarm] §3巡逻待机中，等待满蜜蜂箱... " + statsSuffix() + campfireNote);
            }
            standbyTicksLeft = STANDBY_RECHECK_TICKS;
            return;
        }

        boolean hasBaritone = ShopBaritoneCollector.isBaritoneAvailable();
        Vec3 eyePos = mc.player.getEyePosition();

        // 优先直接采集已经在交互距离内的满蜜蜂箱，避免无意义的寻路启动
        for (BlockPos hive : scan.readyHives()) {
            if (eyePos.distanceToSqr(Vec3.atCenterOf(hive)) <= INTERACT_REACH_SQR) {
                targetHivePos = hive;
                harvestHiveNow(hive, harvestMode, now);
                return;
            }
        }

        if (!hasBaritone) {
            targetHivePos = scan.readyHives().getFirst();
            progressBar.update(
                    "§e[AutoBeeydFarm] 未检测到 Baritone，仅自动采集原地可触及蜂箱（发现 "
                            + scan.readyHives().size()
                            + " 个较远满蜜蜂箱） "
                            + statsSuffix());
            standbyTicksLeft = STANDBY_RECHECK_TICKS;
            return;
        }

        BlockPos nextHive = scan.readyHives().getFirst();
        targetHivePos = nextHive;
        double dist = Math.sqrt(Vec3.atCenterOf(nextHive).distanceToSqr(mc.player.position()));
        baritoneStartTick = now;
        baritoneDeadlineTick = now + Math.max(160L, (long) (dist * 12.0D));
        setBaritoneGoal(new GoalNear(nextHive, 3.0D));
        phase = Phase.APPROACH_HIVE;
        progressBar.update(
                "§b[AutoBeeydFarm] §3前往蜂箱 → §e" + nextHive.toShortString() + " " + statsSuffix());
    }

    private void tickApproachHive(long now) {
        BlockPos hive = targetHivePos;
        if (hive == null
                || !BeeFarmScanner.isTargetHiveReady(
                        mc.level, hive, module.harvestBeehives.get(), module.harvestBeeNests.get())
                || (module.requireCampfire.get() && !BeeFarmScanner.isProtectedByCampfire(mc.level, hive))) {
            cancelBaritone();
            targetHivePos = null;
            phase = Phase.DECIDE_NEXT;
            return;
        }

        if (mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(hive)) <= INTERACT_REACH_SQR) {
            cancelBaritone();
            harvestHiveNow(hive, module.harvestMode.get(), now);
            return;
        }

        if (isBaritoneStalledOrExpired(now)) {
            cancelBaritone();
            hiveCooldownUntil.put(hive, now + HIVE_FAIL_COOLDOWN_TICKS);
            targetHivePos = null;
            phase = Phase.DECIDE_NEXT;
        }
    }

    private void harvestHiveNow(BlockPos hive, BeeHarvestMode mode, long now) {
        int toolSlot = BeeFarmInventoryHelper.findBestToolSlot(mc.player.getInventory(), mode);
        if (toolSlot < 0) {
            targetHivePos = null;
            phase = Phase.DECIDE_NEXT;
            return;
        }
        if (!BeeFarmInventoryHelper.equipInventorySlot(mc, toolSlot)) {
            hiveCooldownUntil.put(hive, now + 40L);
            targetHivePos = null;
            phase = Phase.DECIDE_NEXT;
            return;
        }

        if (mc.player.isShiftKeyDown()) {
            mc.player.setShiftKeyDown(false);
        }
        if (module.silentRotate.get()) {
            sendSilentLookAt(Vec3.atCenterOf(hive));
        }

        Direction face = ShopBaritoneCollector.bestBreakFace(mc.player, hive);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(hive), face, hive, false);
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
        ClientUtils.swing(mc.player, InteractionHand.MAIN_HAND);

        harvestedCount++;
        // 给刚采完的蜂箱短暂冷却，等待服务端同步 honey_level 归零，避免重复发包
        hiveCooldownUntil.put(hive, now + Math.max(10L, module.harvestCooldownTicks.get() + 4L));
        actionCooldownTicks = Math.max(1, module.harvestCooldownTicks.get());
        targetHivePos = null;
        phase = Phase.DECIDE_NEXT;

        String modeLabel = mode == BeeHarvestMode.HONEYCOMB ? "蜜脾" : "蜂蜜瓶";
        progressBar.update("§b[AutoBeeydFarm] §a已采集" + modeLabel + " §7@ §e" + hive.toShortString() + " " + statsSuffix());
    }

    private boolean beginApproachDrop(ItemEntity drop, long now) {
        double distSqr = mc.player.position().distanceToSqr(drop.position());
        boolean hasBaritone = ShopBaritoneCollector.isBaritoneAvailable();
        if (!hasBaritone && distSqr > DROP_NUDGE_MAX_DIST_SQR) {
            return false;
        }
        targetHivePos = null;
        targetContainerPos = null;
        targetDropEntityId = drop.getId();
        targetDropBlockPos = drop.blockPosition().immutable();
        dropNudgeActive = false;
        dropNudgeTicksLeft = 0;
        lastDropGoalUpdateTick = now;
        phase = Phase.APPROACH_DROP;

        if (distSqr <= DROP_WAIT_IN_PLACE_DIST_SQR) {
            // 掉落物已在脚下，可能是刚弹出尚在拾取延迟内，短距微步等待吸起
            dropNudgeActive = true;
            dropNudgeTicksLeft = 20;
            baritoneStartTick = now;
            baritoneDeadlineTick = now + 24L;
        } else if (hasBaritone) {
            double dist = Math.sqrt(distSqr);
            baritoneStartTick = now;
            baritoneDeadlineTick = now + Math.max(90L, (long) (dist * 12.0D));
            setBaritoneGoal(new GoalBlockPos(targetDropBlockPos));
        } else {
            dropNudgeActive = true;
            dropNudgeTicksLeft = DROP_NUDGE_MAX_TICKS;
            baritoneStartTick = now;
            baritoneDeadlineTick = now + DROP_NUDGE_MAX_TICKS;
        }
        progressBar.update("§b[AutoBeeydFarm] §3捡取掉落产物 → §e" + targetDropBlockPos.toShortString() + " " + statsSuffix());
        return true;
    }

    private void tickApproachDrop(long now) {
        Entity entity = targetDropEntityId >= 0 ? mc.level.getEntity(targetDropEntityId) : null;
        if (!(entity instanceof ItemEntity drop) || drop.isRemoved()) {
            finishDropApproach();
            return;
        }

        Vec3 dropPos = drop.position();
        double distSqr = mc.player.position().distanceToSqr(dropPos);

        if (dropNudgeActive) {
            if (--dropNudgeTicksLeft <= 0 || now >= baritoneDeadlineTick) {
                dropCooldownUntil.put(targetDropEntityId, now + DROP_FAIL_COOLDOWN_TICKS);
                finishDropApproach();
                return;
            }
            if (distSqr > DROP_WAIT_IN_PLACE_DIST_SQR) {
                if (isDropStepHazard(dropPos)) {
                    releaseMoveKeys();
                    dropCooldownUntil.put(targetDropEntityId, now + DROP_FAIL_COOLDOWN_TICKS);
                    finishDropApproach();
                    return;
                }
                stepMoveToward(dropPos);
            } else {
                releaseMoveKeys();
            }
            return;
        }

        // 蜜脾弹出后会在地面滑行，若滚到了新格子则动态刷新 Baritone 目标
        BlockPos curDropBlock = drop.blockPosition();
        if (targetDropBlockPos != null
                && !curDropBlock.equals(targetDropBlockPos)
                && now - lastDropGoalUpdateTick >= 5) {
            targetDropBlockPos = curDropBlock.immutable();
            lastDropGoalUpdateTick = now;
            setBaritoneGoal(new GoalBlockPos(targetDropBlockPos));
        }

        if (isBaritoneStalledOrExpired(now)) {
            cancelBaritone();
            // Baritone 已停在掉落物附近但差半步吸不到（或因贴墙/半砖无法踩上精确格），改用安全短距微步贴近
            if (distSqr <= DROP_NUDGE_MAX_DIST_SQR
                    && Math.abs(dropPos.y - mc.player.getY()) <= 1.6D
                    && !isDropStepHazard(dropPos)) {
                dropNudgeActive = true;
                dropNudgeTicksLeft = DROP_NUDGE_MAX_TICKS;
                baritoneDeadlineTick = now + DROP_NUDGE_MAX_TICKS;
                return;
            }
            dropCooldownUntil.put(targetDropEntityId, now + DROP_FAIL_COOLDOWN_TICKS);
            if (dropCooldownUntil.size() > 128) {
                dropCooldownUntil.entrySet().removeIf(e -> e.getValue() <= now);
            }
            finishDropApproach();
        }
    }

    private void finishDropApproach() {
        releaseMoveKeys();
        cancelBaritone();
        targetDropEntityId = -1;
        targetDropBlockPos = null;
        dropNudgeActive = false;
        dropNudgeTicksLeft = 0;
        phase = Phase.DECIDE_NEXT;
    }

    private boolean isDropStepHazard(Vec3 target) {
        if (mc.player == null || mc.level == null) {
            return true;
        }
        Vec3 pos = mc.player.position();
        double dx = target.x - pos.x;
        double dz = target.z - pos.z;
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 0.2D) {
            return false;
        }
        double stepX = pos.x + (dx / len) * 0.75D;
        double stepZ = pos.z + (dz / len) * 0.75D;
        int bx = Mth.floor(stepX);
        int bz = Mth.floor(stepZ);
        int feetY = mc.player.blockPosition().getY();
        for (int dy = 0; dy <= 2; dy++) {
            BlockPos check = new BlockPos(bx, feetY - dy, bz);
            BlockState s = mc.level.getBlockState(check);
            if (s.is(Blocks.LAVA)
                    || s.is(Blocks.FIRE)
                    || s.is(Blocks.SOUL_FIRE)
                    || (s.getBlock() instanceof CampfireBlock
                            && s.hasProperty(CampfireBlock.LIT)
                            && s.getValue(CampfireBlock.LIT))) {
                return true;
            }
            if (dy >= 1 && !s.getCollisionShape(mc.level, check).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private void stepMoveToward(Vec3 target) {
        if (mc.player == null || mc.options == null) {
            return;
        }
        Vec3 pos = mc.player.position();
        double dx = target.x - pos.x;
        double dz = target.z - pos.z;
        if (dx * dx + dz * dz > 1.0E-4) {
            float yaw = (float) (Mth.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
            mc.player.setYRot(yaw);
            mc.player.setYHeadRot(yaw);
        }
        setMoveKey(mc.options.keyUp, true, false);
        boolean needJump = mc.player.horizontalCollision && mc.player.onGround();
        setMoveKey(mc.options.keyJump, needJump, true);
    }

    private void setMoveKey(@Nullable KeyMapping key, boolean down, boolean isJump) {
        if (key == null) {
            return;
        }
        if (down) {
            key.setDown(true);
            if (isJump) {
                pressedMoveJump = true;
            } else {
                pressedMoveUp = true;
            }
        } else {
            boolean wasMine = isJump ? pressedMoveJump : pressedMoveUp;
            if (wasMine) {
                KeyBindAccess.of(key).resetKeyState();
                if (isJump) {
                    pressedMoveJump = false;
                } else {
                    pressedMoveUp = false;
                }
            }
        }
    }

    private void releaseMoveKeys() {
        if (mc.options == null) {
            pressedMoveUp = false;
            pressedMoveJump = false;
            return;
        }
        setMoveKey(mc.options.keyUp, false, false);
        setMoveKey(mc.options.keyJump, false, true);
    }

    private boolean beginContainerCycle(BeeWorkArea area, ContainerTask task, long now) {
        List<BlockPos> containers = BeeFarmScanner.scanOpenableContainers(mc.level, mc.player.position(), area);
        if (containers.isEmpty()) {
            return false;
        }
        boolean hasBaritone = ShopBaritoneCollector.isBaritoneAvailable();
        Vec3 eyePos = mc.player.getEyePosition();

        BlockPos chosen = containers.stream()
                .filter(pos -> {
                    Long cd = containerCooldownUntil.get(pos);
                    if (cd != null && cd > now) {
                        return false;
                    }
                    if (!hasBaritone && eyePos.distanceToSqr(Vec3.atCenterOf(pos)) > INTERACT_REACH_SQR) {
                        return false;
                    }
                    if (task == ContainerTask.DEPOSIT) {
                        return !fullDepositContainers.contains(pos);
                    }
                    return !emptySupplyContainers.contains(pos);
                })
                .min(Comparator.comparingInt((BlockPos pos) -> containerPriorityTier(pos, task))
                        .thenComparingDouble(pos -> Vec3.atCenterOf(pos).distanceToSqr(mc.player.position())))
                .orElse(null);

        if (chosen == null) {
            return false;
        }

        targetHivePos = null;
        targetDropEntityId = -1;
        targetDropBlockPos = null;
        targetContainerPos = chosen;
        containerTask = task;

        if (eyePos.distanceToSqr(Vec3.atCenterOf(chosen)) <= INTERACT_REACH_SQR) {
            beginOpenContainer(chosen, task);
            return true;
        }

        double dist = Math.sqrt(Vec3.atCenterOf(chosen).distanceToSqr(mc.player.position()));
        baritoneStartTick = now;
        baritoneDeadlineTick = now + Math.max(160L, (long) (dist * 12.0D));
        setBaritoneGoal(new GoalNear(chosen, 3.0D));
        phase = Phase.APPROACH_CONTAINER;
        String verb = task == ContainerTask.DEPOSIT ? "前往存箱" : "前往补给箱";
        progressBar.update("§b[AutoBeeydFarm] §3" + verb + " → §e" + chosen.toShortString() + " " + statsSuffix());
        return true;
    }

    private int containerPriorityTier(BlockPos pos, ContainerTask task) {
        if (task == ContainerTask.DEPOSIT) {
            if (knownProductContainers.contains(pos)) {
                return 0;
            }
            return probedContainers.contains(pos) ? 2 : 1;
        }
        if (knownSupplyContainers.contains(pos)) {
            return 0;
        }
        return probedContainers.contains(pos) ? 2 : 1;
    }

    private void tickApproachContainer(long now) {
        BlockPos pos = targetContainerPos;
        ContainerTask task = containerTask;
        if (pos == null || task == null || !BeeFarmScanner.isContainerStillOpenable(mc.level, pos)) {
            cancelBaritone();
            targetContainerPos = null;
            containerTask = null;
            phase = Phase.DECIDE_NEXT;
            return;
        }
        if (mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) <= INTERACT_REACH_SQR) {
            cancelBaritone();
            beginOpenContainer(pos, task);
            return;
        }
        if (isBaritoneStalledOrExpired(now)) {
            cancelBaritone();
            containerCooldownUntil.put(pos, now + CONTAINER_FAIL_COOLDOWN_TICKS);
            targetContainerPos = null;
            containerTask = null;
            phase = Phase.DECIDE_NEXT;
        }
    }

    private void beginOpenContainer(BlockPos pos, ContainerTask task) {
        sawContainerContent = false;
        containerWaitTicksLeft = CONTAINER_WAIT_TIMEOUT_TICKS;
        phase = Phase.WAIT_CONTAINER;
        if (module.silentRotate.get()) {
            sendSilentLookAt(Vec3.atCenterOf(pos));
        }
        String verb = task == ContainerTask.DEPOSIT ? "正在存入产物" : "正在检查补给";
        progressBar.update("§b[AutoBeeydFarm] §3" + verb + " §7@ §e" + pos.toShortString() + " " + statsSuffix());
        ShopBaritoneCollector.openContainer(mc, pos);
    }

    private void tickWaitContainer(long now) {
        if (!sawContainerContent) {
            if (--containerWaitTicksLeft > 0) {
                return;
            }
            if (targetContainerPos != null) {
                containerCooldownUntil.put(targetContainerPos, now + CONTAINER_FAIL_COOLDOWN_TICKS);
            }
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            finishContainerLeg();
            return;
        }

        AbstractContainerMenu menu = mc.player.containerMenu;
        BlockPos pos = targetContainerPos;
        ContainerTask task = containerTask;
        if (menu == null || menu == mc.player.inventoryMenu || pos == null || task == null) {
            RemoteContainerOps.closeSilentContainerIfOpen(mc);
            finishContainerLeg();
            return;
        }

        int topSize = RemoteContainerOps.countTopSlots(menu);
        probedContainers.add(pos);

        if (task == ContainerTask.DEPOSIT) {
            BeeFarmInventoryHelper.DepositResult result =
                    BeeFarmInventoryHelper.depositProducts(mc, menu, topSize);
            depositedStacks += result.movedStacks();
            if (result.sawProductsInContainer() || result.movedStacks() > 0) {
                knownProductContainers.add(pos);
            }
            if (result.containerFull()) {
                fullDepositContainers.add(pos);
            } else {
                fullDepositContainers.remove(pos);
            }
        } else {
            BeeHarvestMode mode = module.harvestMode.get();
            BeeFarmInventoryHelper.ResupplyResult result =
                    BeeFarmInventoryHelper.withdrawSupplies(
                            mc, menu, topSize, mode, module.reserveEmptySlots.get());
            resuppliedStacks += result.movedStacks();
            if (result.containerStillHasSupply()) {
                knownSupplyContainers.add(pos);
                emptySupplyContainers.remove(pos);
            } else {
                knownSupplyContainers.remove(pos);
                emptySupplyContainers.add(pos);
            }
            // 顺手记录该箱是否也含蜂蜜/蜜脾，供后续存箱优先复用
            if (BeeFarmInventoryHelper.topContainsAnyProduct(menu, topSize)) {
                knownProductContainers.add(pos);
            }
        }

        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        actionCooldownTicks = 3;
        finishContainerLeg();
    }

    private void finishContainerLeg() {
        sawContainerContent = false;
        containerWaitTicksLeft = 0;
        targetContainerPos = null;
        containerTask = null;
        phase = Phase.DECIDE_NEXT;
    }

    @Nullable
    private BeeWorkArea ensureWorkArea(long now) {
        BeeAreaMode desiredMode = module.areaMode.get();
        int desiredRadius = module.enclosedMaxRadius.get();
        boolean needResolve = cachedArea == null
                || cachedAreaMode != desiredMode
                || cachedEnclosedRadius != desiredRadius
                || desiredMode == BeeAreaMode.LITEMATICA_SELECTION
                || !cachedArea.isValid()
                || (now - lastAreaResolveTick >= ENCLOSED_REVALIDATE_TICKS);
        if (!needResolve) {
            return cachedArea;
        }
        BeeWorkArea resolved = BeeWorkArea.resolve(
                mc.level, mc.player.blockPosition(), desiredMode, desiredRadius);
        cachedArea = resolved;
        cachedAreaMode = desiredMode;
        cachedEnclosedRadius = desiredRadius;
        lastAreaResolveTick = now;
        return resolved;
    }

    private boolean isLikelyDefaultOriginSelection(BeeWorkArea area) {
        if (area.mode() != BeeAreaMode.LITEMATICA_SELECTION || area.selectionBoxes().size() != 1) {
            return false;
        }
        BeeWorkArea.IntBox box = area.selectionBoxes().getFirst();
        return box.minX() == 0
                && box.minY() == 0
                && box.minZ() == 0
                && box.maxX() == 0
                && box.maxY() == 0
                && box.maxZ() == 0
                && mc.player.position().distanceToSqr(0.5D, 0.5D, 0.5D) > 64.0D;
    }

    private void sendSilentLookAt(Vec3 target) {
        if (mc.player == null || mc.getConnection() == null) {
            return;
        }
        Vec3 eye = mc.player.getEyePosition();
        double dx = target.x - eye.x;
        double dy = target.y - eye.y;
        double dz = target.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Mth.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
        float pitch = (float) -(Mth.atan2(dy, horiz) * (180.0D / Math.PI));
        mc.getConnection()
                .send(VPacket.newLookAndOnGround(
                        yaw, pitch, mc.player.onGround(), mc.player.horizontalCollision));
    }

    private boolean isBaritoneStalledOrExpired(long now) {
        if (now >= baritoneDeadlineTick) {
            return true;
        }
        if (now - baritoneStartTick < 6) {
            return false;
        }
        try {
            BaritoneHooks hooks = BaritoneHooks.getInstance();
            return hooks == null
                    || (!hooks.isBaritoneGoalPathingActive() && !hooks.isBaritoneControllingMovement());
        } catch (Throwable ignored) {
            return true;
        }
    }

    private void setBaritoneGoal(IPathGoal goal) {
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

    private void forceStop(boolean clearBar) {
        releaseMoveKeys();
        cancelBaritone();
        RemoteContainerOps.closeSilentContainerIfOpen(mc);
        clearRuntimeState();
        phase = Phase.IDLE;
        if (clearBar) {
            progressBar.clear();
        }
    }

    private void clearRuntimeState() {
        hiveCooldownUntil.clear();
        containerCooldownUntil.clear();
        probedContainers.clear();
        knownProductContainers.clear();
        fullDepositContainers.clear();
        knownSupplyContainers.clear();
        emptySupplyContainers.clear();
        dropCooldownUntil.clear();
        cachedArea = null;
        cachedAreaMode = null;
        cachedEnclosedRadius = -1;
        lastHarvestMode = null;
        lastAreaResolveTick = -1000L;
        targetHivePos = null;
        targetContainerPos = null;
        containerTask = null;
        targetDropEntityId = -1;
        targetDropBlockPos = null;
        dropNudgeActive = false;
        dropNudgeTicksLeft = 0;
        lastDropGoalUpdateTick = 0L;
        sawContainerContent = false;
        containerWaitTicksLeft = 0;
        actionCooldownTicks = 0;
        standbyTicksLeft = 0;
        harvestedCount = 0;
        depositedStacks = 0;
        resuppliedStacks = 0;
    }

    private String statsSuffix() {
        StringBuilder sb = new StringBuilder("§7| 已采 §a").append(harvestedCount).append("§7 次");
        if (depositedStacks > 0) {
            sb.append(" · 存箱 §e").append(depositedStacks).append("§7 组");
        }
        if (resuppliedStacks > 0) {
            sb.append(" · 补给 §b").append(resuppliedStacks).append("§7 组");
        }
        return sb.toString();
    }
}
