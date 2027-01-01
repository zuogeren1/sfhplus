package cn.net.rms.confluxmap.core.waypoint;

import cn.net.rms.confluxmap.core.model.DimensionId;
import java.util.UUID;

/**
 * conflux-map 内部路径点模型（编译期桩，不参与打包；0.1.16+），仅声明落盘过滤与指纹计算所需字段。
 */
public final class Waypoint {
    public final UUID id = null;
    public String name;
    public DimensionId dimensionId;
    public double x;
    public double y;
    public double z;
    public int colorArgb;
    public String group;
    public boolean visible;
    public boolean crossDimensionVisible;
    public Double crossDimensionY;
    public Waypoint.Type type;
    public String iconItemId = "";
    public String markerLabel = "";
    public final long createdAtEpochMs = 0L;

    /** 路径点类型枚举（0.1.18+ 追加 {@code TEMPORARY}）。 */
    public enum Type {
        NORMAL,
        DEATH,
        TEMPORARY
    }
}
