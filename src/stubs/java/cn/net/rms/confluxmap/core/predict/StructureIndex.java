package cn.net.rms.confluxmap.core.predict;

/**
 * conflux-map 种子预测结构点索引（编译期桩，不参与打包；0.1.17+）。
 * 提供 0.1.18+ 位置菜单与结构标点渲染 Mixin 所需的 {@link Marker} 及 {@link StructureType} 最小签名。
 */
public final class StructureIndex {
    private StructureIndex() {}

    /** 结构类型枚举桩。 */
    public enum StructureType {
        ;

        public String id() {
            return "";
        }
    }

    /** 结构预测标点桩（真实类为 record）。 */
    public static final class Marker {
        private Marker() {}

        public StructureType type() {
            return null;
        }

        public int blockX() {
            return 0;
        }

        public int blockZ() {
            return 0;
        }
    }
}
