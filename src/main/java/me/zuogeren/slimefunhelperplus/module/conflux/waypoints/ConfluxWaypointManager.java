package me.zuogeren.slimefunhelperplus.module.conflux.waypoints;

import cn.net.rms.confluxmap.api.WaypointApi;
import cn.net.rms.confluxmap.api.WaypointApi.ApiWaypoint;
import cn.net.rms.confluxmap.api.WaypointApi.WaypointEdit;
import cn.net.rms.confluxmap.api.WaypointApi.WaypointMutation;
import cn.net.rms.confluxmap.api.WaypointApi.WaypointType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.conflux.SfPointStyle;
import me.zuogeren.slimefunhelperplus.module.conflux.probe.WaypointCaptureProbe;
import me.zuogeren.slimefunhelperplus.module.conflux.probe.WaypointCaptureProbe.CapturedPoint;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.Level;

/**
 * 将捕获的宿主点写入 conflux 路径点存储，统一归入 {@value #GROUP} 组作为清理边界。
 * 同步受 {@value #MAX_POINTS} 上限与内容签名约束，仅在坐标、名称或颜色变化时触发更新以减少写盘开销。
 */
public final class ConfluxWaypointManager {

    /** 独占路径点组名；清理与启动清扫均以此为边界 */
    public static final String GROUP = "SFH";

    /**
     * 单次同步上限：conflux 每次路径点变更都会触发整文件重写，且小地图边缘夹取在点数过多时会拥挤，
     * 故按距离取最近 100 个。
     */
    private static final int MAX_POINTS = 100;

    /** 建点失败后隔多少 tick 再试（20 tps ≈ 2 秒） */
    private static final int ADD_RETRY_TICKS = 40;

    private final WaypointApi waypoints;
    private final WaypointCaptureProbe probe;

    /** 我们这次会话建出来的点：捕获点 uid → conflux 的 waypoint id */
    private final Map<Long, UUID> owned = new HashMap<>();

    /** 上次写入时的内容签名，用来避免无意义的 update（每次 update 都是一次落盘） */
    private final Map<Long, String> signatures = new HashMap<>();

    /** 建点失败后的重试节流：uid → 允许再试的 tick */
    private final Map<Long, Long> retryAfter = new HashMap<>();

    /** 每次 sync 自增，只用来做节流与「首次产出」日志 */
    private long tick;

    /** 启动清扫是否已经做完（做完之前不建点，否则会把刚建的点也扫掉） */
    private boolean swept;

    /** 等 store 就绪用掉的 tick；超过预算就认为「本来就没有可清的」 */
    private int sweepWaitTicks;

    private boolean reportedCount;

    private boolean warned;

    private ConfluxWaypointManager(WaypointApi waypoints, WaypointCaptureProbe probe) {
        this.waypoints = waypoints;
        this.probe = probe;
    }

    /**
     * 探测通过之后才能调：类一加载就会解析 {@link WaypointApi}，conflux 不在时会 NoClassDefFoundError。
     */
    public static ConfluxWaypointManager create(WaypointCaptureProbe probe) throws Exception {
        Class<?> entry = Class.forName("cn.net.rms.confluxmap.api.ConfluxMapApi");
        Optional<?> instance = (Optional<?>) entry.getMethod("instance").invoke(null);
        Object api = instance.orElseThrow(() -> new IllegalStateException("ConfluxMapApi.instance() is empty"));
        WaypointApi waypoints = (WaypointApi) entry.getMethod("waypoints").invoke(api);
        return new ConfluxWaypointManager(waypoints, probe);
    }

    /** 等待 store 加载就绪的最长 tick 数（1 秒），用于启动清扫可能存在的磁盘残留；超时视为无残留。 */
    private static final int SWEEP_WAIT_TICKS = 20;

    /**
     * 每个客户端 tick 调一次（主线程）：把捕获集合同步成路径点集合。
     *
     * @param temporary 临时语义：先做一次启动清扫，把上一次会话（含崩溃）留下的整组删掉
     */
    public void sync(boolean temporary) {
        try {
            syncNow(temporary);
        } catch (Throwable e) {
            warnOnce(e);
        }
    }

    private void syncNow(boolean temporary) {
        if (temporary && !swept) {
            // 清扫必须排在「建点」之前：进了世界才知道这一组有没有残留，
            // 而刚接上时 conflux 的 store 可能还没把文件读进来（那时 list() 是空的）。
            if (!sweepIfReady()) {
                return;
            }
        }
        Minecraft mc = Minecraft.getInstance();
        Level level = mc == null ? null : mc.level;
        if (level == null) {
            return;
        }
        String dimensionId = level.dimension().identifier().toString();
        LocalPlayer player = mc.player;

        List<CapturedPoint> wanted = new ArrayList<>();
        for (CapturedPoint point : probe.capture()) {
            if (point.dimension() == null) {
                continue;
            }
            if (!dimensionId.equals(point.dimension().identifier().toString())) {
                continue;
            }
            wanted.add(point);
        }
        if (wanted.size() > MAX_POINTS) {
            wanted.sort(Comparator.comparingDouble(point -> SfPointStyle.distanceSquared(point, player)));
            wanted = new ArrayList<>(wanted.subList(0, MAX_POINTS));
        }

        ++tick;
        Set<Long> live = new HashSet<>(wanted.size());
        for (CapturedPoint point : wanted) {
            live.add(point.uid());
            String signature = signature(point);
            UUID id = owned.get(point.uid());
            if (id == null) {
                if (tick < retryAfter.getOrDefault(point.uid(), 0L)) {
                    continue;
                }
                // 建点失败（例如还没会话）会一直重试；按点节流，别每 tick 打一次注定失败的写
                retryAfter.put(point.uid(), tick + ADD_RETRY_TICKS);
                add(point, signature);
            } else if (!signature.equals(signatures.get(point.uid()))) {
                update(id, point, signature);
            }
        }
        if (!reportedCount && !owned.isEmpty()) {
            reportedCount = true;
            Debug.getLogger().info("[ConfluxMapHelper] conflux waypoints: {} points in group {}", owned.size(), GROUP);
        }
        // 捕获集合里已经不存在的点（模块删点、世界切换清空）：跟着删掉
        Iterator<Map.Entry<Long, UUID>> iterator = owned.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Long, UUID> entry = iterator.next();
            if (live.contains(entry.getKey())) {
                continue;
            }
            iterator.remove();
            signatures.remove(entry.getKey());
            remove(entry.getValue());
        }
    }

    private void add(CapturedPoint point, String signature) {
        WaypointEdit edit = edit(point);
        try {
            waypoints.add(edit).whenComplete((mutation, error) -> {
                if (error != null || !applied(mutation) || mutation.waypoint() == null) {
                    return;
                }
                owned.put(point.uid(), mutation.waypoint().id());
                signatures.put(point.uid(), signature);
            });
        } catch (Throwable e) {
            warnOnce(e);
        }
    }

    private void update(UUID id, CapturedPoint point, String signature) {
        try {
            waypoints.update(id, edit(point)).whenComplete((mutation, error) -> {
                if (error == null && applied(mutation)) {
                    signatures.put(point.uid(), signature);
                }
            });
        } catch (Throwable e) {
            warnOnce(e);
        }
    }

    private void remove(UUID id) {
        try {
            waypoints.remove(id);
        } catch (Throwable e) {
            warnOnce(e);
        }
    }

    /**
     * 等 store 就绪之后做一次启动清扫。
     *
     * @return {@code true} = 已经可以开始建点了（清扫完成，或本来就没有残留）
     */
    private boolean sweepIfReady() {
        try {
            List<ApiWaypoint> existing = waypoints.list();
            if (existing == null || existing.isEmpty()) {
                // 空表可能表示尚未读盘或确实无残留，最多等待 SWEEP_WAIT_TICKS tick
                return ++sweepWaitTicks >= SWEEP_WAIT_TICKS && markSwept();
            }
            clearGroup();
            return markSwept();
        } catch (Throwable e) {
            warnOnce(e);
            return false;
        }
    }

    private boolean markSwept() {
        swept = true;
        return true;
    }

    /** 清空 {@value #GROUP} 组内全部路径点；无会话时不重试，由下次进入世界时的启动清扫兜底。 */
    public void clearGroup() {
        owned.clear();
        signatures.clear();
        try {
            List<ApiWaypoint> existing = waypoints.list();
            if (existing == null) {
                return;
            }
            int removed = 0;
            for (ApiWaypoint waypoint : existing) {
                if (waypoint != null && GROUP.equals(waypoint.setName())) {
                    waypoints.remove(waypoint.id());
                    ++removed;
                }
            }
            if (removed > 0) {
                Debug.getLogger().info("[ConfluxMapHelper] conflux waypoints: cleared {} leftovers in group {}", removed, GROUP);
            }
        } catch (Throwable e) {
            warnOnce(e);
        }
    }

    private WaypointEdit edit(CapturedPoint point) {
        double scale = SfPointStyle.coordinateScale(point);
        WaypointEdit.Builder builder = WaypointEdit.builder()
                .name(SfPointStyle.label(point))
                .dimensionId(point.dimension().identifier().toString())
                .position(point.x() / scale, point.y(), point.z() / scale)
                .colorArgb(SfPointStyle.color(point.color()))
                .group(GROUP)
                .visible(true)
                // 与宿主在 Xaero 侧的行为一致：临时点也允许跨维度显示，生命周期由删/重建管
                .crossDimensionVisible(true)
                .type(WaypointType.NORMAL);
        return builder.build();
    }

    private static String signature(CapturedPoint point) {
        double scale = SfPointStyle.coordinateScale(point);
        return point.dimension().identifier()
                + "|" + SfPointStyle.label(point)
                + "|" + Math.round(point.x() / scale)
                + "|" + Math.round(point.y())
                + "|" + Math.round(point.z() / scale)
                + "|" + SfPointStyle.color(point.color());
    }

    private static boolean applied(WaypointMutation mutation) {
        return mutation != null && mutation.result() == WaypointMutation.Result.APPLIED;
    }

    private void warnOnce(Throwable e) {
        if (warned) {
            return;
        }
        warned = true;
        Debug.getLogger().warn("[ConfluxMapHelper] writing conflux waypoints failed; only the first failure is logged", e);
    }
}
