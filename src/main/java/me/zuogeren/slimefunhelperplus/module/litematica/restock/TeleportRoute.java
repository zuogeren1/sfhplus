package me.zuogeren.slimefunhelperplus.module.litematica.restock;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import me.matl114.hacks.MovTasks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 单刻包传送失败后的备选方案：先规划一串无碰撞的中转点，再逐跳分段传送，
 * 每跳之后等待服务端回弹窗口、确认真的到位才发下一跳，回弹时按更短的跳距重新规划。
 */
public final class TeleportRoute {
    public enum State {
        RUNNING,
        DONE,
        FAILED
    }

    /** 单跳的默认最大水平距离，比宿主单刻包传送上限保守很多。 */
    public static final double DEFAULT_HOP = 48.0D;

    /** 先水平后垂直失败时，向上抬升再水平平移再垂直落下的固定抬升高度。 */
    private static final double LIFT_HEIGHT = 10.0D;
    private static final int MIN_SETTLE_TICKS = 2;
    private static final int MAX_SETTLE_TICKS = 8;
    private static final int MAX_REPLANS = 3;
    private static final double MIN_HOP = 12.0D;
    private static final int MAX_WAYPOINTS = 64;
    private static final double ARRIVE_HORIZONTAL_SQR = 2.25D;
    private static final double ARRIVE_VERTICAL = 3.0D;
    private static final double[] STEP_FRACTIONS = {1.0D, 0.75D, 0.5D, 0.3D};
    private static final double[] LATERAL_OFFSETS = {0.0D, 3.0D, -3.0D, 6.0D, -6.0D, 10.0D, -10.0D};
    private static final double[] VERTICAL_OFFSETS = {
        0.0D, 1.0D, -1.0D, 2.0D, -2.0D, 3.0D, -3.0D, 4.0D, -4.0D, 6.0D, -6.0D, 8.0D, -8.0D, 12.0D, -12.0D, 16.0D,
        -16.0D, 24.0D, -24.0D
    };

    private record ArchStep(Vec3 to, @Nullable Boolean onGroundOverride, int waitAfterTicks, boolean considerNoFall) {}

    private final Minecraft mc;
    private final Vec3 target;
    private final ArrayDeque<ArchStep> archSteps = new ArrayDeque<>();
    private final ArrayDeque<Vec3> waypoints = new ArrayDeque<>();
    private final boolean archMode;
    private boolean triedLift10;
    private double hopLimit;
    private int replans;
    @Nullable
    private Vec3 sentWaypoint;
    private int settleTicks;
    @Nullable
    private Vec3 sentArchPoint;
    private int archWaitTicks;
    private boolean holdingDoingTp;

    private TeleportRoute(Minecraft mc, Vec3 target, double hopLimit, boolean archMode) {
        this.mc = mc;
        this.target = target;
        this.hopLimit = hopLimit;
        this.archMode = archMode;
    }

    /**
     * 规划从 {@code from} 到 {@code target} 的路线：
     * <ol>
     *   <li>优先尝试分拍「先水平后垂直」（单段无碰撞、仅因总长超单刻额度时）；</li>
     *   <li>若被阻挡则升级为「先向上传 10 格 → 水平传送 → 垂直传送」3 拍门字形；</li>
     *   <li>再回退到宿主 ForwardTp 动态高度门字形；</li>
     *   <li>最后退回多跳中转点分段规划。</li>
     * </ol>
     */
    @Nullable
    public static TeleportRoute plan(Minecraft mc, Vec3 from, Vec3 target, double maxDist) {
        if (mc == null || mc.player == null || mc.level == null || from == null || target == null) {
            return null;
        }
        double hop = Math.max(MIN_HOP, Math.min(DEFAULT_HOP, maxDist));

        // 1. 先水平后垂直（分拍版，用于两段各自无碰撞但总长超过单刻 20 包的情况）
        List<ArchStep> lSteps = tryBuildHorizThenVertSteps(from, target, maxDist);
        if (lSteps != null) {
            TeleportRoute route = new TeleportRoute(mc, target, hop, true);
            route.archSteps.addAll(lSteps);
            return route;
        }

        // 2. 向上抬升 10 格 -> 水平传送 -> 垂直传送
        List<ArchStep> liftSteps = tryBuildLift10Steps(mc, from, target, maxDist);
        if (liftSteps != null) {
            TeleportRoute route = new TeleportRoute(mc, target, hop, true);
            route.triedLift10 = true;
            route.archSteps.addAll(liftSteps);
            return route;
        }

        // 3. 兜底：宿主自动搜索全高度层的动态门字形 / 直线
        List<Vec3> seq = MovTasks.generateTpSequence(from, target, false, maxDist, true);
        if (seq.size() == 4) {
            List<ArchStep> steps = buildArchSteps(seq);
            if (!steps.isEmpty()) {
                TeleportRoute route = new TeleportRoute(mc, target, hop, true);
                route.triedLift10 = true;
                route.archSteps.addAll(steps);
                return route;
            }
        } else if (seq.size() == 2) {
            TeleportRoute route = new TeleportRoute(mc, target, hop, false);
            route.triedLift10 = true;
            route.waypoints.add(seq.get(1));
            return route;
        }

        // 4. 终极兜底：多跳中转点分段规划
        List<Vec3> points = computeWaypoints(mc, from, target, hop);
        if (points == null) {
            return null;
        }
        TeleportRoute route = new TeleportRoute(mc, target, hop, false);
        route.triedLift10 = true;
        route.waypoints.addAll(points);
        return route;
    }

    @Nullable
    private static List<ArchStep> tryBuildHorizThenVertSteps(Vec3 from, Vec3 target, double maxDist) {
        Vec3 mid = new Vec3(target.x, from.y, target.z);
        boolean hasHoriz = from.distanceToSqr(mid) > 1.0E-4;
        boolean hasVert = mid.distanceToSqr(target) > 1.0E-4;
        if (!hasHoriz || !hasVert) {
            return null;
        }
        if (!RemoteContainerOps.isClearDirectSegment(from, mid, maxDist)
                || !RemoteContainerOps.isClearDirectSegment(mid, target, maxDist)) {
            return null;
        }
        boolean downward = mid.y > target.y + 4.0D;
        return List.of(
                new ArchStep(mid, null, 0, false),
                new ArchStep(target, downward ? Boolean.FALSE : null, 0, downward));
    }

    @Nullable
    private static List<ArchStep> tryBuildLift10Steps(
            Minecraft mc, Vec3 from, Vec3 target, double maxDist) {
        if (mc == null || mc.player == null || mc.level == null) {
            return null;
        }
        double liftY = from.y + LIFT_HEIGHT;
        if (liftY > mc.level.getMaxY() - 2) {
            return null;
        }
        Vec3 up = new Vec3(from.x, liftY, from.z);
        Vec3 horiz = new Vec3(target.x, liftY, target.z);
        if (Math.abs(up.y - from.y) > maxDist
                || up.distanceTo(horiz) > maxDist
                || Math.abs(horiz.y - target.y) > maxDist) {
            return null;
        }
        // 要求抬升后的落脚点不卡实体方块，且高空水平平移段无阻挡
        if (!isPlayerBoxClearAt(mc, up) || !RemoteContainerOps.isClearDirectSegment(up, horiz, maxDist)) {
            return null;
        }
        List<ArchStep> steps = buildArchSteps(List.of(from, up, horiz, target));
        return steps.isEmpty() ? null : steps;
    }

    private static boolean isPlayerBoxClearAt(Minecraft mc, Vec3 pos) {
        if (mc.player == null || mc.level == null) {
            return false;
        }
        Vec3 delta = pos.subtract(mc.player.position());
        return mc.level.noCollision(mc.player, mc.player.getBoundingBox().move(delta));
    }

    private static List<ArchStep> buildArchSteps(List<Vec3> seq) {
        Vec3 p1 = seq.get(0);
        Vec3 p2 = seq.get(1);
        Vec3 p3 = seq.get(2);
        Vec3 p4 = seq.get(3);
        List<ArchStep> raw = new ArrayList<>(3);
        // 对齐宿主 ForwardTp（scheduleTpInternal）的 0 -> +2 -> +3 刻节拍：
        // 第 0 拍垂直穿层后中间空 1 刻再水平平移，平移后下一刻立刻落到目标点
        if (p1.distanceToSqr(p2) > 1.0E-4) {
            raw.add(new ArchStep(p2, Boolean.FALSE, 1, true));
        }
        if (p2.distanceToSqr(p3) > 1.0E-4) {
            raw.add(new ArchStep(p3, null, 0, false));
        }
        if (p3.distanceToSqr(p4) > 1.0E-4) {
            boolean downward = p3.y > p4.y + 4.0D;
            raw.add(new ArchStep(p4, downward ? Boolean.FALSE : null, 0, downward));
        }
        return raw;
    }

    /**
     * 单刻包传送已经发出的情况：不再发包，只等回弹窗口并确认到位，失败时从当前位置重新规划分段路线。
     */
    public static TeleportRoute verifying(Minecraft mc, Vec3 target, double maxDist) {
        double hop = Math.max(MIN_HOP, Math.min(DEFAULT_HOP, maxDist));
        TeleportRoute route = new TeleportRoute(mc, target, hop, false);
        route.sentWaypoint = target;
        route.settleTicks = settleTicksFor(mc);
        return route;
    }

    /** 按当前延迟估算服务端回弹包最晚何时到达。 */
    private static int settleTicksFor(Minecraft mc) {
        int latencyMs = 0;
        if (mc.getConnection() != null && mc.player != null) {
            PlayerInfo info = mc.getConnection().getPlayerInfo(mc.player.getUUID());
            if (info != null) {
                latencyMs = info.getLatency();
            }
        }
        int ticks = (int) Math.ceil(latencyMs / 50.0D) + 1;
        return Math.max(MIN_SETTLE_TICKS, Math.min(MAX_SETTLE_TICKS, ticks));
    }

    public Vec3 target() {
        return target;
    }

    public boolean isArchRoute() {
        return archMode && (!archSteps.isEmpty() || sentArchPoint != null);
    }

    public int remainingHops() {
        return archSteps.size() + waypoints.size() + (sentWaypoint != null ? 1 : 0);
    }

    /** 中止路线并立即释放 doingTp，避免任务取消或退服后截断玩家正常移动发包。 */
    public void cancel() {
        releaseDoingTp();
        archSteps.clear();
        waypoints.clear();
        sentWaypoint = null;
        sentArchPoint = null;
        archWaitTicks = 0;
        settleTicks = 0;
    }

    /** 每个客户端刻调用一次。 */
    public State tick() {
        if (mc.player == null || mc.level == null) {
            releaseDoingTp();
            return State.FAILED;
        }
        if (archWaitTicks > 0 || !archSteps.isEmpty()) {
            return tickArch();
        }
        if (sentWaypoint != null) {
            if (settleTicks > 0) {
                settleTicks--;
                return State.RUNNING;
            }
            if (!hasArrived(sentWaypoint)) {
                sentWaypoint = null;
                return replan() ? State.RUNNING : finishFailed();
            }
            sentWaypoint = null;
        }
        Vec3 next = waypoints.peekFirst();
        if (next == null) {
            releaseDoingTp();
            return State.DONE;
        }
        Vec3 from = mc.player.position();
        if (!RemoteContainerOps.executeSingleTickTeleport(mc, from, next, hopLimit)) {
            return replan() ? State.RUNNING : finishFailed();
        }
        waypoints.pollFirst();
        sentWaypoint = next;
        settleTicks = settleTicksFor(mc);
        RemoteContainerOps.keepAnchoredAtStandPos(mc);
        MovTasks.setupAutoResync(next);
        return State.RUNNING;
    }

    private State tickArch() {
        if (archWaitTicks > 0) {
            archWaitTicks--;
            acquireDoingTp();
            RemoteContainerOps.keepAnchoredAtStandPos(mc);
            return State.RUNNING;
        }
        if (sentArchPoint != null && !hasArrived(sentArchPoint)) {
            // 中间某一拍被服务端拉回，放弃门字形并从当前位置退回多跳分段路线
            sentArchPoint = null;
            archSteps.clear();
            releaseDoingTp();
            return replan() ? State.RUNNING : finishFailed();
        }
        ArchStep step = archSteps.pollFirst();
        if (step == null) {
            sentArchPoint = null;
            releaseDoingTp();
            return State.DONE;
        }
        // 发包前必须先放开 doingTp，否则宿主拦截器会把本拍发出的移动包吞掉
        releaseDoingTp();
        Vec3 from = mc.player.position();
        if (!RemoteContainerOps.executeDirectStep(
                mc, from, step.to(), step.onGroundOverride(), step.considerNoFall())) {
            sentArchPoint = null;
            archSteps.clear();
            return replan() ? State.RUNNING : finishFailed();
        }
        RemoteContainerOps.keepAnchoredAtStandPos(mc);
        if (!archSteps.isEmpty()) {
            sentArchPoint = step.to();
            archWaitTicks = step.waitAfterTicks();
            acquireDoingTp();
            return State.RUNNING;
        }
        sentArchPoint = null;
        MovTasks.setupAutoResync(step.to());
        sentWaypoint = step.to();
        settleTicks = settleTicksFor(mc);
        return State.RUNNING;
    }

    private void acquireDoingTp() {
        MovTasks.doingTp = true;
        holdingDoingTp = true;
    }

    private void releaseDoingTp() {
        if (holdingDoingTp) {
            MovTasks.doingTp = false;
            holdingDoingTp = false;
        }
    }

    private State finishFailed() {
        releaseDoingTp();
        return State.FAILED;
    }

    private boolean hasArrived(Vec3 point) {
        Vec3 pos = mc.player.position();
        double dx = pos.x - point.x;
        double dz = pos.z - point.z;
        return dx * dx + dz * dz <= ARRIVE_HORIZONTAL_SQR && Math.abs(pos.y - point.y) <= ARRIVE_VERTICAL;
    }

    private boolean replan() {
        if (++replans > MAX_REPLANS) {
            return false;
        }
        // 单刻「先水平后垂直」或分拍 L 形被服务端回弹时，优先升级为「先向上传 10 格 -> 水平 -> 垂直」
        if (!triedLift10) {
            triedLift10 = true;
            double liftMaxDist = Math.max(hopLimit, 190.0D);
            List<ArchStep> liftSteps = tryBuildLift10Steps(mc, mc.player.position(), target, liftMaxDist);
            if (liftSteps != null) {
                archSteps.clear();
                waypoints.clear();
                archSteps.addAll(liftSteps);
                return true;
            }
        }
        hopLimit = Math.max(MIN_HOP, hopLimit * 0.6D);
        List<Vec3> points = computeWaypoints(mc, mc.player.position(), target, hopLimit);
        if (points == null) {
            return false;
        }
        waypoints.clear();
        waypoints.addAll(points);
        return true;
    }

    @Nullable
    private static List<Vec3> computeWaypoints(Minecraft mc, Vec3 from, Vec3 target, double hopLimit) {
        List<Vec3> result = new ArrayList<>();
        Vec3 cur = from;
        for (int i = 0; i < MAX_WAYPOINTS; i++) {
            if (hopFeasible(cur, target, hopLimit)) {
                result.add(target);
                return result;
            }
            Vec3 next = pickIntermediate(mc, cur, target, hopLimit);
            if (next == null) {
                return null;
            }
            result.add(next);
            cur = next;
        }
        return null;
    }

    private static boolean hopFeasible(Vec3 a, Vec3 b, double hopLimit) {
        double dx = b.x - a.x;
        double dz = b.z - a.z;
        if (dx * dx + dz * dz > hopLimit * hopLimit) {
            return false;
        }
        return !MovTasks.generateTpSequence(a, b, false, hopLimit, true).isEmpty();
    }

    @Nullable
    private static Vec3 pickIntermediate(Minecraft mc, Vec3 cur, Vec3 target, double hopLimit) {
        double dx = target.x - cur.x;
        double dz = target.z - cur.z;
        double remainH = Math.sqrt(dx * dx + dz * dz);
        if (remainH < 1.0E-3D) {
            return null;
        }
        double dirX = dx / remainH;
        double dirZ = dz / remainH;
        double perpX = -dirZ;
        double perpZ = dirX;
        for (double fraction : STEP_FRACTIONS) {
            if (fraction >= 1.0D && remainH <= hopLimit) {
                continue;
            }
            double step = Math.min(hopLimit, remainH) * fraction;
            if (step < 2.0D) {
                continue;
            }
            double baseY = cur.y + (target.y - cur.y) * Math.min(1.0D, step / remainH);
            for (double lateral : LATERAL_OFFSETS) {
                double px = cur.x + dirX * step + perpX * lateral;
                double pz = cur.z + dirZ * step + perpZ * lateral;
                for (double dy : VERTICAL_OFFSETS) {
                    Vec3 candidate = new Vec3(px, baseY + dy, pz);
                    if (!isUsableStandPoint(mc, candidate)) {
                        continue;
                    }
                    double cx = target.x - candidate.x;
                    double cz = target.z - candidate.z;
                    if (Math.sqrt(cx * cx + cz * cz) > remainH - 1.0D) {
                        continue;
                    }
                    if (hopFeasible(cur, candidate, hopLimit)) {
                        return candidate;
                    }
                }
            }
        }
        return null;
    }

    private static boolean isUsableStandPoint(Minecraft mc, Vec3 pos) {
        if (mc.level == null || mc.player == null) {
            return false;
        }
        int bx = (int) Math.floor(pos.x);
        int bz = (int) Math.floor(pos.z);
        if (!mc.level.getChunkSource().hasChunk(bx >> 4, bz >> 4)) {
            return false;
        }
        double minY = mc.level.getMinY() + 1;
        double maxY = mc.level.getMinY() + mc.level.getHeight() - 3;
        if (pos.y < minY || pos.y > maxY) {
            return false;
        }
        return !MovTasks.ENGIN.checkEnvironmentCollision(mc.player, pos, true);
    }
}
