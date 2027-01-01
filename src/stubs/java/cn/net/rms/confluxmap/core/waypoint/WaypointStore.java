package cn.net.rms.confluxmap.core.waypoint;

import java.util.List;

/**
 * conflux-map 路径点存储快照容器（编译期桩，不参与打包；0.1.16+），仅声明不可变落盘快照 {@link State}。
 */
public final class WaypointStore {

    public static final class State {
        public State(List<WaypointSet> sets, List<Waypoint> waypoints, boolean persistenceWritable) {}

        public List<WaypointSet> sets() {
            return List.of();
        }

        public List<Waypoint> waypoints() {
            return List.of();
        }

        public boolean persistenceWritable() {
            return true;
        }
    }
}
