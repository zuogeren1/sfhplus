package me.zuogeren.slimefunhelperplus.module.conflux.waypoints;

import cn.net.rms.confluxmap.core.waypoint.Waypoint;
import cn.net.rms.confluxmap.core.waypoint.WaypointSet;
import cn.net.rms.confluxmap.core.waypoint.WaypointStore;
import java.util.ArrayList;
import java.util.List;

/**
 * 路径点落盘过滤与内容指纹工具：在保存期从不可变 {@link WaypointStore.State} 快照中剔除
 * {@value ConfluxWaypointManager#GROUP} 组，不修改内存中的路径点存储。
 */
public final class SfhWaypointPersistence {

    /** 是否在保存期过滤 {@code SFH} 组（仅在路径点模式且开启临时选项时启用）。 */
    private static volatile boolean filtering;

    private SfhWaypointPersistence() {}

    public static void setFiltering(boolean enabled) {
        filtering = enabled;
    }

    /** @return 去掉 SFH 组之后的新快照；没有可去掉的就原样返回（避免无意义分配） */
    public static WaypointStore.State filter(WaypointStore.State state) {
        if (state == null || !filtering) {
            return state;
        }
        List<Waypoint> all = state.waypoints();
        List<WaypointSet> allSets = state.sets();
        if (all == null || allSets == null) {
            return state;
        }
        List<Waypoint> kept = new ArrayList<>(all.size());
        for (Waypoint waypoint : all) {
            if (waypoint != null && ConfluxWaypointManager.GROUP.equals(waypoint.group)) {
                continue;
            }
            kept.add(waypoint);
        }
        List<WaypointSet> keptSets = new ArrayList<>(allSets.size());
        for (WaypointSet set : allSets) {
            if (set != null && ConfluxWaypointManager.GROUP.equals(set.name())) {
                continue;
            }
            keptSets.add(set);
        }
        if (kept.size() == all.size() && keptSets.size() == allSets.size()) {
            return state;
        }
        return new WaypointStore.State(keptSets, kept, state.persistenceWritable());
    }

    /** 计算过滤后快照的 64 位 FNV-1a 内容指纹，用于跳过仅 {@code SFH} 组变化引发的冗余写盘。 */
    public static long fingerprint(WaypointStore.State state) {
        WaypointStore.State filtered = filter(state);
        if (filtered == null) {
            return 0L;
        }
        long hash = 0xcbf29ce484222325L;
        for (WaypointSet set : filtered.sets()) {
            if (set == null) {
                continue;
            }
            hash = mix(hash, set.name());
            hash = mix(hash, String.valueOf(set.collapsed()));
        }
        for (Waypoint waypoint : filtered.waypoints()) {
            if (waypoint == null) {
                continue;
            }
            hash = mix(hash, String.valueOf(waypoint.id));
            hash = mix(hash, waypoint.name);
            hash = mix(hash, String.valueOf(waypoint.dimensionId));
            hash = mix(hash, Double.toString(waypoint.x));
            hash = mix(hash, Double.toString(waypoint.y));
            hash = mix(hash, Double.toString(waypoint.z));
            hash = mix(hash, Integer.toString(waypoint.colorArgb));
            hash = mix(hash, waypoint.group);
            hash = mix(hash, String.valueOf(waypoint.visible));
            hash = mix(hash, String.valueOf(waypoint.crossDimensionVisible));
            hash = mix(hash, String.valueOf(waypoint.crossDimensionY));
            hash = mix(hash, String.valueOf(waypoint.type));
            hash = mix(hash, waypoint.iconItemId);
            hash = mix(hash, waypoint.markerLabel);
        }
        return hash;
    }

    private static long mix(long hash, String value) {
        long result = hash;
        if (value != null) {
            for (int i = 0; i < value.length(); ++i) {
                result ^= value.charAt(i);
                result *= 0x100000001b3L;
            }
        }
        result ^= 0x7c;
        result *= 0x100000001b3L;
        return result;
    }
}
