package cn.net.rms.confluxmap.core.waypoint;

/**
 * conflux-map 内部路径点分组（编译期桩，不参与打包；0.1.16+），仅声明落盘过滤与指纹计算所需访问器。
 */
public final class WaypointSet {
    public String name() {
        return "";
    }

    public boolean isDefault() {
        return false;
    }

    public boolean collapsed() {
        return false;
    }
}
