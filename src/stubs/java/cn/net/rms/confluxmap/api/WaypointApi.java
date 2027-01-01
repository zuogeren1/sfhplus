package cn.net.rms.confluxmap.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * conflux-map 路径点读写 API（编译期桩，不参与打包；0.1.16+）。
 * 写方法返回 {@link CompletableFuture}，业务状态通过 {@link WaypointMutation.Result} 返回。
 */
public interface WaypointApi {
    List<ApiWaypoint> list();

    Optional<ApiWaypoint> get(UUID id);

    List<String> sets();

    CompletableFuture<WaypointMutation> add(WaypointEdit edit);

    CompletableFuture<WaypointMutation> update(UUID id, WaypointEdit edit);

    CompletableFuture<WaypointMutation> remove(UUID id);

    /** 只读路径点视图（{@code dimensionId} 为 {@code namespace:path}）。 */
    record ApiWaypoint(
            UUID id,
            String name,
            String dimensionId,
            double x,
            double y,
            double z,
            int colorArgb,
            String setName,
            boolean visible,
            boolean crossDimensionVisible,
            WaypointType type,
            String iconItemId,
            String markerLabel,
            long createdAtEpochMs) {}

    /** 路径点部分编辑载荷：包装类型字段为 {@code null} 表示不修改该项，{@code group} 对应集合名。 */
    record WaypointEdit(
            String name,
            String dimensionId,
            Double x,
            Double y,
            Double z,
            Integer colorArgb,
            String group,
            Boolean visible,
            Boolean crossDimensionVisible,
            WaypointType type,
            String iconItemId,
            String markerLabel) {
        public static Builder builder() {
            return new Builder();
        }

        /** {@link WaypointEdit} 构造器。 */
        public static final class Builder {
            private String name;
            private String dimensionId;
            private Double x;
            private Double y;
            private Double z;
            private Integer colorArgb;
            private String group;
            private Boolean visible;
            private Boolean crossDimensionVisible;
            private WaypointType type;
            private String iconItemId;
            private String markerLabel;

            public Builder name(String value) {
                this.name = value;
                return this;
            }

            public Builder dimensionId(String value) {
                this.dimensionId = value;
                return this;
            }

            public Builder position(double px, double py, double pz) {
                this.x = px;
                this.y = py;
                this.z = pz;
                return this;
            }

            public Builder colorArgb(int value) {
                this.colorArgb = value;
                return this;
            }

            public Builder group(String value) {
                this.group = value;
                return this;
            }

            public Builder visible(boolean value) {
                this.visible = value;
                return this;
            }

            public Builder crossDimensionVisible(boolean value) {
                this.crossDimensionVisible = value;
                return this;
            }

            public Builder type(WaypointType value) {
                this.type = value;
                return this;
            }

            public Builder iconItemId(String value) {
                this.iconItemId = value;
                return this;
            }

            public Builder markerLabel(String value) {
                this.markerLabel = value;
                return this;
            }

            public WaypointEdit build() {
                return new WaypointEdit(
                        name,
                        dimensionId,
                        x,
                        y,
                        z,
                        colorArgb,
                        group,
                        visible,
                        crossDimensionVisible,
                        type,
                        iconItemId,
                        markerLabel);
            }
        }
    }

    /** 路径点类型。 */
    enum WaypointType {
        NORMAL,
        DEATH
    }

    /** 路径点写操作结果。 */
    record WaypointMutation(Result result, ApiWaypoint waypoint) {
        /** 路径点写操作状态码。 */
        public enum Result {
            APPLIED,
            NO_CHANGE,
            INVALID,
            NOT_FOUND,
            NO_SESSION,
            READ_ONLY
        }
    }
}
