package me.zuogeren.slimefunhelperplus.module.conflux.hooks;

import cn.net.rms.confluxmap.api.WaypointApi;
import cn.net.rms.confluxmap.api.WaypointApi.ApiWaypoint;
import java.util.concurrent.atomic.AtomicBoolean;
import cn.net.rms.confluxmap.api.WaypointApi.WaypointEdit;
import cn.net.rms.confluxmap.api.WaypointApi.WaypointMutation;
import cn.net.rms.confluxmap.api.WaypointApi.WaypointType;
import me.zuogeren.slimefunhelperplus.module.conflux.waypoints.ConfluxWaypointManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import me.matl114.utils.Debug;
import net.minecraft.world.phys.Vec3;

/**
 * 将当前旅行目标同步为 conflux-map 原生路径点。
 *
 * <p>本类直接引用 {@code cn.net.rms.confluxmap.api.*}，仅允许经由
 * {@link ConfluxTravelWaypointSyncHolder} 探测通过后加载。
 *
 * <p>生命周期与降级：目标出现时建点、位移超阈值或超周期时更新，目标消失、切维度、
 * 关开关/关模块或断线时删点；首次在某维度建点前清理同名同标记的历史遗留点。
 * 若 conflux 明确拒绝写入，置 {@link #disabled} 停止同步并回退至覆盖层标记；
 * {@code NOT_FOUND}（用户手动删除）仅清空当前跟踪状态而不禁用。
 * 异步回调不访问游戏状态，仅更新 volatile 状态并通过 {@link #generation} 丢弃过期回调结果。
 */
public final class ConfluxTravelWaypointSync {
    /** 路径点默认名称、标记字母与绿色配色（对齐 XaeroHelper） */
    public static final String WAYPOINT_NAME = "[SFH] Travel";
    public static final String WAYPOINT_MARKER = "T";
    public static final int WAYPOINT_COLOR = 0xFF55FF55;
    /** 目标 Y 坐标夹取边界，防止异常高度导致路径点越界 */
    private static final double TARGET_Y_LIMIT = 512.0;
    /** 触发位置更新的最小水平位移（格） */
    private static final double UPDATE_POSITION_EPSILON = 0.5;
    /** 位置无明显变化时的最大刷新间隔（tick） */
    private static final int UPDATE_INTERVAL_TICKS = 100;
    /** 删点后同维度重建前的冷却 tick，避免删/建竞态误删新建点 */
    private static final int READD_COOLDOWN_TICKS = 4;
    /** 各阶段独立一次性告警闸，避免每 tick 刷屏 */
    private static final AtomicBoolean WARNED_ADD = new AtomicBoolean();
    private static final AtomicBoolean WARNED_UPDATE = new AtomicBoolean();

    private final WaypointApi waypoints;
    private final WaypointType normalType;

    /** 当前跟踪的路径点 UUID；{@code null} 表示无存活点 */
    private volatile UUID liveId;
    /** 当前路径点所属维度 ID，用于检测跨维度切换 */
    private volatile String liveDimension;
    /** 路径点所属分组（{@code ApiWaypoint#setName()}），更新时原样保留 */
    private volatile String liveGroup;
    /** 最近一次已发送的目标位置 */
    private volatile Vec3 lastSent;
    /** 距上次位置同步的 tick 计数（主线程） */
    private int positionTicks;
    /** 每次使当前路径点失效时递增，用于过滤过期异步回调 */
    private final AtomicInteger generation = new AtomicInteger();
    /** 建点请求进行中标记，防止同一任务重复创建 */
    private volatile boolean adding;
    /** 已执行过历史遗留点清理的维度（主线程） */
    private final List<String> sweptDimensions = new ArrayList<>();
    /** 同维度重建冷却剩余 tick（主线程） */
    private int readdCooldown;
    /** conflux 拒绝写入或调用异常时置为 {@code true}，后续停止同步并由覆盖层接管 */
    private boolean disabled;

    private ConfluxTravelWaypointSync(WaypointApi waypoints, WaypointType normalType) {
        this.waypoints = waypoints;
        this.normalType = normalType;
    }

    /** 由 Holder 在探测通过后调用；API 未安装或未初始化时抛出异常由调用方降级。 */
    static ConfluxTravelWaypointSync create() throws Exception {
        // 反射调用 ConfluxMapApi.instance()，避免引入仅此处使用的接口静态方法直接依赖
        Class<?> entry = Class.forName("cn.net.rms.confluxmap.api.ConfluxMapApi");
        java.util.Optional<?> instance =
                (java.util.Optional<?>) entry.getMethod("instance").invoke(null);
        Object api = instance.orElseThrow(() -> new IllegalStateException(
                "ConfluxMapApi.instance() is empty (conflux-map is too old)"));
        WaypointApi waypoints = (WaypointApi) entry.getMethod("waypoints").invoke(api);
        return new ConfluxTravelWaypointSync(waypoints, WaypointType.NORMAL);
    }

    /** 每 tick 驱动状态机（客户端主线程） */
    void tick(boolean travelGoalSync, Vec3 target, String dimensionId) {
        if (disabled) {
            return;
        }
        boolean wantPath = travelGoalSync && target != null;

        if (!wantPath) {
            // 目标消失或开关关闭：删除当前点
            if (liveId != null) {
                removeLivePoint("the travel task is gone or travel-goal-sync was turned off");
            }
            return;
        }
        if (dimensionId == null || dimensionId.isEmpty()) {
            // 维度未知时不建点，避免写入错误维度
            if (liveId != null) {
                removeLivePoint("the current dimension is unknown");
            }
            return;
        }
        if (liveId != null && !Objects.equals(liveDimension, dimensionId)) {
            // 跨维度或切世界时先清理旧点再于新维度重建
            removeLivePoint("the dimension changed to " + dimensionId);
        }
        if (adding) {
            return;
        }
        if (liveId != null) {
            if (needsUpdate(target)) {
                sendUpdate(target, dimensionId);
            }
            return;
        }
        if (readdCooldown > 0) {
            // 删点后等待冷却再重建，见 READD_COOLDOWN_TICKS
            --readdCooldown;
            return;
        }
        // 首次在该维度建点前清理历史遗留点
        sweepLeftoversOnce(dimensionId);
        createPoint(target, dimensionId);
    }

    /** 当前是否存在由本同步器创建且存活的路径点（按 UUID 跟踪，避免与用户同名点冲突）。 */
    boolean isPointLive() {
        return !disabled && liveId != null;
    }

    /** 关模块或断线时立即清理当前路径点并重置状态（不受 {@link #disabled} 限制）。 */
    void removeNow() {
        if (liveId != null) {
            removeLivePoint("ConfluxMapHelper was turned off or the server was left");
        }
        lastSent = null;
        positionTicks = 0;
    }

    // ------------------------------------------------------------------ 建 / 跟 / 删

    private void createPoint(Vec3 target, String dimensionId) {
        WaypointEdit edit = buildEdit(target, dimensionId);
        int request = generation.get();
        adding = true;
        try {
            waypoints.add(edit).whenComplete((mutation, error) -> onAddDone(request, mutation, error));
        } catch (Throwable e) {
            adding = false;
            disabled = true;
            warnOnce(WARNED_ADD, "create", e);
        }
    }

    private void sendUpdate(Vec3 target, String dimensionId) {
        UUID id = liveId;
        if (id == null) {
            return;
        }
        WaypointEdit edit = buildEdit(target, dimensionId);
        lastSent = target;
        positionTicks = 0;
        int request = generation.get();
        try {
            waypoints.update(id, edit).whenComplete((mutation, error) -> onUpdateDone(request, mutation, error));
        } catch (Throwable e) {
            disabled = true;
            warnOnce(WARNED_UPDATE, "update", e);
        }
    }

    /**
     * 清理当前跟踪的路径点并递增 {@link #generation}。
     * 不检查 {@link #disabled}，确保降级退出时也能移除已创建的点；
     * 按 UUID 删除，跨维度未命中时 conflux 返回 {@code NOT_FOUND} 且不影响其他路径点。
     */
    private void removeLivePoint(String reason) {
        UUID id = liveId;
        String dimension = liveDimension;
        liveId = null;
        liveDimension = null;
        liveGroup = null;
        lastSent = null;
        positionTicks = 0;
        readdCooldown = READD_COOLDOWN_TICKS;
        generation.incrementAndGet();
        if (id == null) {
            return;
        }
        try {
            waypoints.remove(id)
                    .whenComplete((mutation, error) -> logMutation("remove", reason, mutation, error));
        } catch (Throwable e) {
            Debug.getLogger()
                    .warn("ConfluxMapHelper failed to remove the conflux travel waypoint of " + dimension, e);
        }
    }

    private void sweepLeftoversOnce(String dimensionId) {
        if (sweptDimensions.contains(dimensionId)) {
            return;
        }
        sweptDimensions.add(dimensionId);
        List<ApiWaypoint> all;
        try {
            all = waypoints.list();
        } catch (Throwable e) {
            Debug.getLogger().warn("ConfluxMapHelper failed to scan the conflux waypoint list for leftovers", e);
            return;
        }
        if (all == null) {
            return;
        }
        for (ApiWaypoint waypoint : all) {
            if (waypoint == null
                    || !WAYPOINT_NAME.equals(waypoint.name())
                    || !WAYPOINT_MARKER.equals(waypoint.markerLabel())) {
                continue;
            }
            Debug.getLogger()
                    .info(
                            "[ConfluxMapHelper] removing the leftover travel waypoint {} ({}) of {}",
                            waypoint.id(),
                            waypoint.name(),
                            waypoint.dimensionId());
            try {
                waypoints.remove(waypoint.id())
                        .whenComplete((mutation, error) -> logMutation(
                                "remove leftover", waypoint.name(), mutation, error));
            } catch (Throwable e) {
                Debug.getLogger().warn("ConfluxMapHelper failed to remove the leftover travel waypoint", e);
            }
        }
    }

    // ------------------------------------------------------------------ 回调

    private void onAddDone(int request, WaypointMutation mutation, Throwable error) {
        if (generation.get() == request) {
            adding = false;
        }
        if (error != null) {
            warnOnce(WARNED_ADD, "create", error);
            return;
        }
        if (mutation == null || mutation.waypoint() == null) {
            warnOnce(WARNED_ADD, "create", new IllegalStateException("conflux returned no waypoint: " + mutation));
            return;
        }
        if (generation.get() != request) {
            // 回调到达时状态已失效，立即清理滞后创建的路径点
            discardLatePoint(mutation.waypoint().id());
            return;
        }
        if (!isApplied(mutation)) {
            // conflux 明确拒绝写入（如只读或无会话），停止重试并降级至覆盖层
            disabled = true;
            warnOnce(WARNED_ADD, "create", new IllegalStateException("conflux refused the waypoint: "
                    + mutation.result() + ", falling back to the overlay marker"));
            return;
        }
        liveId = mutation.waypoint().id();
        liveDimension = mutation.waypoint().dimensionId();
        liveGroup = mutation.waypoint().setName();
        lastSent = null;
        positionTicks = UPDATE_INTERVAL_TICKS;
        Debug.getLogger()
                .info(
                        "[ConfluxMapHelper] travel waypoint created: {} ({}) in {}",
                        liveId,
                        WAYPOINT_NAME,
                        liveDimension);
    }

    private void onUpdateDone(int request, WaypointMutation mutation, Throwable error) {
        if (generation.get() != request) {
            return;
        }
        if (error != null) {
            warnOnce(WARNED_UPDATE, "update", error);
            return;
        }
        if (mutation == null) {
            return;
        }
        WaypointMutation.Result result = mutation.result();
        if (result == WaypointMutation.Result.NOT_FOUND) {
            // 路径点已在 conflux 侧被删除：清空跟踪状态并暂退覆盖层，不永久禁用
            Debug.getLogger()
                    .info(
                            "[ConfluxMapHelper] the travel waypoint {} was removed on the conflux side, "
                                    + "falling back to the overlay marker",
                            liveId);
            liveId = null;
            liveDimension = null;
            liveGroup = null;
            lastSent = null;
            positionTicks = 0;
            generation.incrementAndGet();
            return;
        }
        if (!isApplied(mutation)) {
            // 更新被拒绝：删除陈旧路径点并降级至覆盖层，避免滞留过期坐标
            Debug.getLogger()
                    .info(
                            "[ConfluxMapHelper] conflux did not apply the travel waypoint update ({}), "
                                    + "falling back to the overlay marker",
                            result);
            removeLivePoint("conflux stopped applying our updates");
            disabled = true;
        }
    }

    /** 清理因回调滞后而创建的孤立路径点 */
    private void discardLatePoint(UUID id) {
        if (disabled) {
            return;
        }
        Debug.getLogger().info("[ConfluxMapHelper] discarding a travel waypoint created too late: {}", id);
        try {
            waypoints.remove(id).whenComplete((mutation, error) -> logMutation("discard late", String.valueOf(id), mutation, error));
        } catch (Throwable e) {
            Debug.getLogger().warn("ConfluxMapHelper failed to discard a late travel waypoint", e);
        }
    }

    private static void logMutation(String stage, String detail, WaypointMutation mutation, Throwable error) {
        if (error != null) {
            Debug.getLogger().warn("ConfluxMapHelper failed to " + stage + " the conflux travel waypoint", error);
        } else if (mutation != null && mutation.result() != WaypointMutation.Result.APPLIED) {
            // 删除已不存在的点返回 NOT_FOUND 属正常情况，仅按 info 记录
            Debug.getLogger().info("[ConfluxMapHelper] {} ({}) -> {}", stage, detail, mutation.result());
        }
    }

    private static boolean isApplied(WaypointMutation mutation) {
        return mutation.result() == WaypointMutation.Result.APPLIED
                || mutation.result() == WaypointMutation.Result.NO_CHANGE;
    }

    private static void warnOnce(AtomicBoolean gate, String stage, Throwable e) {
        if (gate.compareAndSet(false, true)) {
            Debug.getLogger()
                    .warn("ConfluxMapHelper failed to " + stage
                            + " the conflux travel waypoint, travel-goal-sync stays on the overlay marker from now on",
                            e);
        }
    }

    // ------------------------------------------------------------------ 编辑对象 / 坐标

    private WaypointEdit buildEdit(Vec3 target, String dimensionId) {
        WaypointEdit.Builder builder = WaypointEdit.builder()
                .name(WAYPOINT_NAME)
                .dimensionId(dimensionId)
                .position(target.x, targetBlockY(target), target.z)
                .colorArgb(WAYPOINT_COLOR)
                .visible(true)
                // 启用跨维度可见，跨维度清理与重建由状态机管理
                .crossDimensionVisible(true)
                .type(normalType)
                .markerLabel(WAYPOINT_MARKER);
        // 新建时写入 SFH 分组，与玩家自定义分组隔离
        String group = liveGroup != null ? liveGroup : ConfluxWaypointManager.GROUP;
        if (group != null) {
            // 显式保留原分组，避免 null 触发 conflux 回落到默认分组
            builder.group(group);
        }
        // 不设置 iconItemId，沿用 conflux 默认图标
        return builder.build();
    }

    /** 将目标 Y 夹紧至 {@code [-512, 512]} 并截断取整，防止异常坐标写入持久化路径点（与 XaeroHelper 一致）。 */
    private static double targetBlockY(Vec3 target) {
        return (int) Math.clamp(target.y, -TARGET_Y_LIMIT, TARGET_Y_LIMIT);
    }

    /** 判断目标是否发生足够位移、Y 变化或达到刷新周期 */
    private boolean needsUpdate(Vec3 target) {
        Vec3 sent = lastSent;
        if (sent == null) {
            return true;
        }
        if (sent.y != target.y) {
            return true;
        }
        double dx = target.x - sent.x;
        double dz = target.z - sent.z;
        if (dx * dx + dz * dz >= UPDATE_POSITION_EPSILON * UPDATE_POSITION_EPSILON) {
            return true;
        }
        return ++positionTicks >= UPDATE_INTERVAL_TICKS;
    }

}
