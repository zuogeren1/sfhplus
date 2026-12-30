package me.zuogeren.slimefunhelperplus.module.grimflight;

import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.PacketManager;
import me.matl114.events.impl.LeaveWorld;
import me.matl114.events.packets.PacketQueueStatus;
import me.matl114.events.packets.PacketStorage;
import me.matl114.events.packets.PacketStorageRecvImpl;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.modules.task.MovementManager;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.hacks.utils.PlayerInputUtils;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.managers.Configs;
import me.matl114.managers.Tasks;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.DoubleRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.versioned.api.VPacket;
import me.zuogeren.slimefunhelperplus.config.PluginConfig;
import me.zuogeren.slimefunhelperplus.module.grimflight.GrimFlightPlanner.Plan;
import me.zuogeren.slimefunhelperplus.module.grimflight.GrimFlightPlanner.Step;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;

/**
 * GrimFlight：按连续潜行思路重写的 GrimAC 2.3.75-fa128eb 飞行测试模块。
 *
 * <p>每个周期在 Grim 的非模拟 resync 窗口内：
 * <ol>
 *   <li>伪造踩到实心方块顶面，并只发 onGround 翻转包，存下 onGroundUncertain；</li>
 *   <li>按住方向键时，伪造两次潜行贴边移动（越过边缘 → 回挪 0.004），
 *       让 SneakingEstimator 存下隐藏水平速度；</li>
 *   <li>放行扣住的传送/速度/ping，等待传送处理后，用普通原版 travel 执行一次真实移动：
 *       水平用隐藏速度加速，竖直置 0 由 onGroundUncertain 抵消下落；重复循环。</li>
 * </ol>
 *
 * <p>所有 PLAYER_INPUT 都由模块在移动包之前手动发送，不修改本地 input，避免 26.3 的
 * PacketOrderO 把输入/潜行包夹在飞行包与 CLIENT_TICK_END 之间。
 */
public final class GrimFlightModule extends BaseModule implements LegalMovementManager.MovementModifier {
    public static GrimFlightModule INSTANCE;

    private static final Config CONFIG = PluginConfig.get();
    private static final int MAX_HOLD_WAIT_TICKS = 40;
    private static final int MAX_TELEPORT_WAIT_TICKS = 60;
    private static final int RECOVERY_TICKS = 5;
    private static final int ABORT_COOLDOWN_TICKS = 10;
    private static final double KICK_RESET_DROP = 0.04D;

    public final ModulePath root = makePath(CONFIG, "grim-flight");
    public final FlagRef enable = flagBuilder(root.addEnable()).defaultValue(false).build();
    public final KeyBindRef hotkey = moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable()).build();

    /** 水平目标速度（参考实现 20≈1 格/tick 基准；实际受边缘与服务器限制）。 */
    public final DoubleRef speed = doubleBuilder(root.add("speed"))
            .defaultValue(20.0D)
            .validator(Configs.doubleRange(4.0D, 80.0D))
            .build();

    /** 单次真实移动允许的最大水平增量（格/tick）；实际增量还会被当前速度能撑起的隐藏速度盒限制。 */
    public final DoubleRef maxBoostPerMove = doubleBuilder(root.add("max-boost-per-move"))
            .defaultValue(1.0D)
            .validator(Configs.doubleRange(0.05D, 3.0D))
            .build();

    /** 开启时，没有按方向键也会执行只保高度的悬停周期；关闭后只在按住方向键并找到边缘时加速。 */
    public final FlagRef hover = flagBuilder(root.add("hover")).defaultValue(true).build();

    /** 每隔多少 tick 用一次 -0.04 格的下降 tick 重置原版“floating too long”计数器；0 表示关闭。 */
    public final IntRef flyKickInterval = intBuilder(root.add("fly-kick-interval"))
            .defaultValue(60)
            .validator(Configs.intRange(0, 70))
            .build();

    /** 每次真实移动提交后冻结等待多少 tick 再开始下一轮；0 表示不等待。 */
    public final IntRef moveDelay = intBuilder(root.add("move-delay"))
            .defaultValue(0)
            .validator(Configs.intRange(0, 100))
            .build();

    /** 扣包放行并处理完传送后，再等待多少 tick 才提交真实移动；默认 2。 */
    public final IntRef teleportWait = intBuilder(root.add("teleport-wait"))
            .defaultValue(2)
            .validator(Configs.intRange(0, 40))
            .build();

    /** 输出周期开始、传送确认、超时等诊断信息到聊天栏。 */
    public final FlagRef debug = flagBuilder(root.add("debug")).defaultValue(false).build();

    private enum Phase {
        IDLE,
        INJECTING,
        WAITING_TELEPORT,
        COMMITTING,
        WAITING_DELAY,
        RECOVERING
    }

    private final GrimFlightPlanner planner = new GrimFlightPlanner();

    private Phase phase = Phase.IDLE;
    private Phase tickPhase = Phase.IDLE;
    private Plan plan;
    private Step currentStep;

    // 入站队列在 event loop 上写字；主线程读
    private volatile boolean holdActive;
    private volatile boolean gotSetback;
    private volatile boolean gotVelocity;
    private volatile int ackPings;
    private volatile boolean unexpectedTeleport;
    private volatile boolean externalPush;

    // 主线程状态
    private boolean teleportHandled;
    private int postTeleportWait;
    private int waitTicks;
    private int recoveryTicks;
    private int cooldownTicks;
    private int kickResetTicks;
    private int movingDelayTicks;
    private Vec3 lockedVel = Vec3.ZERO;
    private Vec3 pendingVelocity;
    private double tickStartY;
    private boolean tickActive;
    private ServerboundPlayerInputPacket manualInputPacket;
    private int manualInputTick = -1;

    public GrimFlightModule() {
        super("GrimFlight");
        INSTANCE = this;
        bindFlag(enable);
    }

    @Override
    public void registerAll() {
        super.registerAll();
        MovementManager.registerMovementPipeline(this);
        registerListener(PacketManager.getPacketQueueInEvent(), this::onPacketQueued, Integer.MIN_VALUE);
        registerListener(
                Listener.getPacketPreHandlePoint().getChannel(ClientboundPlayerPositionPacket.class),
                this::onTeleportPreHandle);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundPlayerInputPacket.class),
                this::onOutgoingPlayerInput,
                Integer.MIN_VALUE);
        registerListener(PacketManager.getWorldShutdownEvent(), this::onWorldShutdown);
        registerListener(Listener.getPlayerRespawnPoint(), this::onRespawn);
    }

    @Override
    public void unregisterAll() {
        resetState();
        super.unregisterAll();
    }

    @Override
    public void onEnableModule() {
        super.onEnableModule();
        resetState();
        // 在空中重新开启时尽快给原版服务器一次下降 tick，避免带着已有的 floating 计数起飞
        kickResetTicks = Math.max(0, flyKickInterval.get());
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        resetState();
    }

    @Override
    public int priority() {
        return -100;
    }

    // ==================== 生命周期与状态 ====================

    private void resetState() {
        boolean wasHolding = holdActive;
        holdActive = false;
        gotSetback = false;
        gotVelocity = false;
        ackPings = 0;
        unexpectedTeleport = false;
        externalPush = false;
        teleportHandled = false;
        postTeleportWait = 0;
        waitTicks = 0;
        recoveryTicks = 0;
        cooldownTicks = 0;
        kickResetTicks = 0;
        movingDelayTicks = 0;
        phase = Phase.IDLE;
        tickPhase = Phase.IDLE;
        plan = null;
        currentStep = null;
        pendingVelocity = null;
        tickActive = false;
        lockedVel = Vec3.ZERO;
        manualInputPacket = null;
        manualInputTick = -1;
        if (wasHolding) {
            PacketManager.scheduleImmediateFlush();
        }
    }

    private void startHold() {
        gotSetback = false;
        gotVelocity = false;
        ackPings = 0;
        unexpectedTeleport = false;
        externalPush = false;
        holdActive = true;
    }

    private void releaseHold() {
        if (holdActive) {
            holdActive = false;
            PacketManager.scheduleImmediateFlush();
        }
    }

    private void onWorldShutdown(Event<LeaveWorld> event) {
        resetState();
    }

    private void onRespawn(Event<LocalPlayer> event) {
        resetState();
    }

    private void debugLog(String message) {
        if (debug.get()) {
            log(message);
        }
    }

    private static String fmtVec(Vec3 v) {
        return String.format(java.util.Locale.ROOT, "(%.3f,%.3f,%.3f)", v.x, v.y, v.z);
    }

    private void abortWithRecovery(LocalPlayer player, String reason) {
        debugLog("abort: " + reason);
        releaseHold();
        plan = null;
        currentStep = null;
        pendingVelocity = null;
        teleportHandled = false;
        postTeleportWait = 0;
        cooldownTicks = ABORT_COOLDOWN_TICKS;
        phase = Phase.RECOVERING;
        recoveryTicks = RECOVERY_TICKS;
        tickPhase = Phase.RECOVERING;
        lockedVel = player.getDeltaMovement();
        tickStartY = player.getY();
        tickActive = false;
    }

    private void startRecovery() {
        releaseHold();
        plan = null;
        currentStep = null;
        pendingVelocity = null;
        teleportHandled = false;
        postTeleportWait = 0;
        cooldownTicks = ABORT_COOLDOWN_TICKS;
        phase = Phase.RECOVERING;
        recoveryTicks = RECOVERY_TICKS;
        LocalPlayer player = mc.player;
        if (player != null) {
            lockedVel = player.getDeltaMovement();
            tickStartY = player.getY();
        }
    }

    // ==================== 入站扣包 ====================

    private void onPacketQueued(Event<PacketStorage.Recv> event) {
        // 已扣在队列里的包会被 PacketManager 定时重新派发；保持扣住但不要重复计数
        if (holdActive && event.context().getStatus() == PacketQueueStatus.QUEUE) {
            event.cancel();
            return;
        }
        if (!(event.context() instanceof PacketStorageRecvImpl storage)) {
            return;
        }
        LocalPlayer player = mc.player;
        Packet<?> packet = storage.packet();
        if (packet instanceof ClientboundBundlePacket bundle) {
            if (!holdActive) {
                for (Packet<?> sub : bundle.subPackets()) {
                    inspectUnheldPacket(sub, player);
                }
                return;
            }
            boolean hasPositiveTeleport = false;
            for (Packet<?> sub : bundle.subPackets()) {
                if (sub instanceof ClientboundPlayerPositionPacket pos && pos.id() >= 0) {
                    hasPositiveTeleport = true;
                    break;
                }
            }
            if (hasPositiveTeleport) {
                unexpectedTeleport = true;
                return;
            }
            boolean holdBundle = false;
            for (Packet<?> sub : bundle.subPackets()) {
                if (inspectHeldPacket(sub, player)) {
                    holdBundle = true;
                }
            }
            if (holdBundle) {
                event.cancel();
            }
            return;
        }

        if (!holdActive) {
            inspectUnheldPacket(packet, player);
            return;
        }
        if (packet instanceof ClientboundPlayerPositionPacket pos && pos.id() >= 0) {
            unexpectedTeleport = true;
            return;
        }
        if (inspectHeldPacket(packet, player)) {
            event.cancel();
        }
    }

    private void inspectUnheldPacket(Packet<?> packet, LocalPlayer player) {
        if (packet instanceof ClientboundSetEntityMotionPacket motion
                && player != null
                && motion.id() == player.getId()) {
            externalPush = true;
        }
    }

    private boolean inspectHeldPacket(Packet<?> packet, LocalPlayer player) {
        if (packet instanceof ClientboundPlayerPositionPacket pos) {
            if (pos.id() < 0) {
                gotSetback = true;
                ackPings = 0;
                return true;
            }
            return false;
        }
        if (packet instanceof ClientboundSetEntityMotionPacket motion) {
            if (player != null && motion.id() == player.getId()) {
                gotVelocity = gotSetback;
                return true;
            }
            return false;
        }
        if (packet instanceof ClientboundPingPacket) {
            ackPings++;
            return true;
        }
        return false;
    }

    private void onTeleportPreHandle(Event<ClientboundPlayerPositionPacket> event) {
        if (event.isCancelled() || !isActive()) {
            return;
        }
        ClientboundPlayerPositionPacket packet = event.context();
        if (phase == Phase.WAITING_TELEPORT && packet.id() < 0) {
            teleportHandled = true;
            postTeleportWait = Math.max(0, teleportWait.get());
            waitTicks = 0;
            debugLog("setback teleport handled");
        } else if ((phase == Phase.INJECTING || phase == Phase.WAITING_TELEPORT) && packet.id() >= 0) {
            debugLog("unexpected server teleport, recovering");
            startRecovery();
        }
    }

    // ==================== 输入与发包 ====================

    private void onOutgoingPlayerInput(Event<ServerboundPlayerInputPacket> event) {
        if (!isActive() || manualInputPacket == null || manualInputTick != Tasks.getTick()) {
            return;
        }
        if (event.context() != manualInputPacket) {
            event.cancel();
        }
    }

    private void sendManualInput(LocalPlayer player, boolean sneaking) {
        Input current = player.input.keyPresses;
        Input input = new Input(
                current.forward(),
                current.backward(),
                current.left(),
                current.right(),
                current.jump(),
                sneaking,
                current.sprint());
        ServerboundPlayerInputPacket packet = new ServerboundPlayerInputPacket(input);
        manualInputPacket = packet;
        manualInputTick = Tasks.getTick();
        if (mc.getConnection() != null) {
            mc.getConnection().send(packet);
        }
    }

    private void sendStartFallFlying(LocalPlayer player) {
        if (mc.getConnection() != null) {
            mc.getConnection()
                    .send(new ServerboundPlayerCommandPacket(
                            player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
        }
    }

    private void sendInjectedStep(Step step) {
        if (mc.getConnection() == null) {
            return;
        }
        ServerboundMovePlayerPacket packet;
        if (step.pos() == null) {
            packet = VPacket.newOnGroundOnly(step.onGround(), false);
        } else {
            Vec3 pos = step.pos();
            packet = VPacket.newPositionAndOnGround(pos.x, pos.y, pos.z, step.onGround(), false);
        }
        mc.getConnection().send(packet);
    }

    // ==================== 主线程阶段机 ====================

    private boolean canRun(LocalPlayer player) {
        if (player == null || mc.getConnection() == null) {
            return false;
        }
        if (!player.isAlive()
                || player.isPassenger()
                || player.isSpectator()
                || player.isFallFlying()
                || player.isInWater()
                || player.isInLava()
                || player.onClimbable()
                || player.input.keyPresses.shift()) {
            return false;
        }
        if (player.getAbilities().mayfly || player.getAbilities().flying) {
            return false;
        }
        if (ClientUtils.getScreen(mc) != null) {
            return false;
        }
        return !wearsGlider(player);
    }

    private static boolean wearsGlider(LocalPlayer player) {
        for (EquipmentSlot slot : EquipmentSlot.VALUES) {
            if (LivingEntity.canGlideUsing(player.getItemBySlot(slot), slot)) {
                return true;
            }
        }
        return false;
    }

    private boolean readyToRelease() {
        // 传送后 Grim 至少还会发一个 ping；扣包顺序是 ... ping, teleport, ping, velocity ...
        // 只要 teleport 之后收到过 ping，放行时前面的 ping 会先被客户端回应，足以让传送确认通过
        return gotSetback && ackPings >= 1;
    }

    @Override
    public void applyPreTickModify(Event<LegalMovementManager> movementManagerEvent) {
        if (!isActive()) {
            return;
        }
        LocalPlayer player = movementManagerEvent.context().playerStatus.entity;
        if (player == null) {
            return;
        }
        stepBegin(player);
    }

    private void stepBegin(LocalPlayer player) {
        tickActive = false;
        currentStep = null;
        pendingVelocity = null;

        if (checkNull()) {
            tickPhase = Phase.IDLE;
            return;
        }
        if (player.onGround()) {
            kickResetTicks = 0;
        } else if (kickResetTicks < 10000) {
            kickResetTicks++;
        }

        if (phase == Phase.RECOVERING) {
            lockedVel = player.getDeltaMovement();
            tickStartY = player.getY();
            tickPhase = Phase.RECOVERING;
            if (--recoveryTicks <= 0) {
                recoveryTicks = 0;
                phase = Phase.IDLE;
            }
            return;
        }

        if (phase == Phase.WAITING_DELAY) {
            lockedVel = player.getDeltaMovement();
            tickStartY = player.getY();
            tickPhase = Phase.WAITING_DELAY;
            if (--movingDelayTicks <= 0) {
                movingDelayTicks = 0;
                phase = Phase.IDLE;
            }
            return;
        }

        if (phase == Phase.WAITING_TELEPORT) {
            lockedVel = player.getDeltaMovement();
            tickStartY = player.getY();
            tickActive = true;
            tickPhase = Phase.WAITING_TELEPORT;
            if (teleportHandled) {
                if (postTeleportWait > 0) {
                    --postTeleportWait;
                    return;
                }
                if (plan == null) {
                    startRecovery();
                    tickPhase = Phase.RECOVERING;
                    return;
                }
                phase = Phase.COMMITTING;
                tickPhase = Phase.COMMITTING;
                prepareCommit(player);
                return;
            }
            if (++waitTicks > MAX_TELEPORT_WAIT_TICKS) {
                abortWithRecovery(player, "teleport timeout");
            }
            return;
        }

        if (phase == Phase.COMMITTING) {
            lockedVel = player.getDeltaMovement();
            tickStartY = player.getY();
            tickActive = true;
            tickPhase = Phase.COMMITTING;
            prepareCommit(player);
            return;
        }

        if (phase == Phase.INJECTING) {
            lockedVel = player.getDeltaMovement();
            tickStartY = player.getY();
            tickActive = true;
            tickPhase = Phase.INJECTING;
            if (plan == null) {
                abortWithRecovery(player, "missing plan");
                return;
            }
            if (!plan.steps().isEmpty()) {
                currentStep = plan.steps().poll();
                return;
            }
            if (readyToRelease()) {
                releaseHold();
                phase = Phase.WAITING_TELEPORT;
                tickPhase = Phase.WAITING_TELEPORT;
                teleportHandled = false;
                postTeleportWait = 0;
                waitTicks = 0;
                return;
            }
            if (++waitTicks > MAX_HOLD_WAIT_TICKS) {
                abortWithRecovery(player, "hold timeout (gotSetback=" + gotSetback + ", pings=" + ackPings + ")");
            }
            return;
        }

        // IDLE
        tickPhase = Phase.IDLE;
        if (unexpectedTeleport) {
            unexpectedTeleport = false;
            startRecovery();
            tickPhase = Phase.RECOVERING;
            return;
        }
        if (cooldownTicks > 0) {
            --cooldownTicks;
            return;
        }
        tickStartY = player.getY();
        lockedVel = player.getDeltaMovement();
        if (!canRun(player)) {
            if (holdActive) {
                releaseHold();
            }
            plan = null;
            return;
        }
        tickActive = true;
        PlayerInputUtils.Input keys = PlayerInputUtils.of(mc.options);
        Plan next = planner.plan(player, keys, speed.get(), hover.get(), maxBoostPerMove.get());
        if (next == null) {
            return;
        }
        plan = next;
        phase = Phase.INJECTING;
        tickPhase = Phase.INJECTING;
        waitTicks = 0;
        startHold();
        sendStartFallFlying(player);
        currentStep = plan.steps().poll();
        debugLog("cycle start: " + (plan.boost() ? "BOOST" : "HOVER")
                + " steps=" + (plan.steps().size() + (currentStep == null ? 0 : 1))
                + " v=" + fmtVec(player.getDeltaMovement())
                + " (" + planner.lastNote() + ")");
    }

    private void prepareCommit(LocalPlayer player) {
        if (plan == null) {
            pendingVelocity = null;
            return;
        }
        Vec3 before = player.getDeltaMovement();
        Vec3 target = planner.commitVelocity(player, plan);
        debugLog("commit: before=" + fmtVec(before) + " target=" + fmtVec(target)
                + " room=" + fmtVec(plan.room()));
        int kickInterval = flyKickInterval.get();
        if (kickInterval > 0 && kickResetTicks >= kickInterval) {
            target = new Vec3(target.x, -KICK_RESET_DROP, target.z);
            kickResetTicks = 0;
            debugLog("fly-kick reset drop");
        }
        pendingVelocity = target;
        player.setDeltaMovement(target);
        player.setOnGround(false);
        externalPush = false;
    }

    @Override
    public void applyBeforeTravelTick(Event<LegalMovementManager> movementManagerEvent, Event<Vec3> movementInputEvent) {
        if (!isActive()) {
            return;
        }
        if (tickPhase == Phase.INJECTING
                || tickPhase == Phase.WAITING_TELEPORT
                || tickPhase == Phase.WAITING_DELAY
                || tickPhase == Phase.RECOVERING) {
            movementInputEvent.cancel();
        }
        // COMMITTING 不拦原版 travel：让输入加速度、碰撞和摩擦与 Grim 的预测保持一致
    }

    @Override
    public void applyBeforeMovementPacketModify(Event<LegalMovementManager> movementManagerEvent) {
        if (!isActive()) {
            return;
        }
        if (tickPhase == Phase.INJECTING) {
            movementManagerEvent.cancel();
            LocalPlayer player = movementManagerEvent.context().playerStatus.entity;
            if (currentStep != null && mc.getConnection() != null) {
                sendManualInput(player, currentStep.sneak());
                sendInjectedStep(currentStep);
            }
            return;
        }
        if (tickPhase == Phase.WAITING_TELEPORT
                || tickPhase == Phase.WAITING_DELAY
                || tickPhase == Phase.RECOVERING) {
            movementManagerEvent.cancel();
            return;
        }
        if (tickPhase == Phase.COMMITTING) {
            LocalPlayer player = movementManagerEvent.context().playerStatus.entity;
            sendManualInput(player, false);
        }
    }

    @Override
    public void postModify(Event<LegalMovementManager> movementManagerEvent) {
        if (!isActive()) {
            return;
        }
        LocalPlayer player = movementManagerEvent.context().playerStatus.entity;
        if (player == null) {
            return;
        }

        if (tickPhase == Phase.INJECTING
                || tickPhase == Phase.WAITING_TELEPORT
                || tickPhase == Phase.WAITING_DELAY
                || tickPhase == Phase.RECOVERING) {
            boolean teleportAlreadyProcessed = tickPhase == Phase.WAITING_TELEPORT && teleportHandled;
            if (!teleportAlreadyProcessed) {
                player.setDeltaMovement(lockedVel);
            }
            return;
        }

        if (tickPhase == Phase.COMMITTING) {
            plan = null;
            pendingVelocity = null;
            int delay = Math.max(0, moveDelay.get());
            if (delay > 0) {
                movingDelayTicks = delay;
                phase = Phase.WAITING_DELAY;
            } else {
                phase = Phase.IDLE;
            }
        }
    }
}
