package cn.net.rms.confluxmap.core.waypoint;

import java.nio.file.Path;
import org.apache.logging.log4j.Logger;

/**
 * conflux-map 路径点落盘工具类（编译期桩，不参与打包；0.1.16+）。
 */
public final class WaypointIo {

    public static void save(Path file, WaypointStore.State state, Logger logger) {}

    public static void save(Path file, java.util.List<Waypoint> waypoints, Logger logger) {}
}
