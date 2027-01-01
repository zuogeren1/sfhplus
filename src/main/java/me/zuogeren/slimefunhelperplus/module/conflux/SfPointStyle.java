package me.zuogeren.slimefunhelperplus.module.conflux;

import me.zuogeren.slimefunhelperplus.module.conflux.probe.WaypointCaptureProbe.CapturedPoint;
import net.minecraft.client.player.LocalPlayer;

/**
 * 捕获点到 conflux 标记/路径点的共用转换规则（标签压平、颜色映射、维度坐标换算与距离计算）。
 */
public final class SfPointStyle {

    /** 全屏地图会把 label 原样单行画出来，太长会横穿屏幕 */
    private static final int MAX_LABEL_LENGTH = 24;

    /** conflux 对空 label 画的是问号；我们也用同一个兜底 */
    private static final String UNKNOWN_LABEL = "?";

    /** 按 Xaero {@code WaypointColor#ordinal()} 顺序排列的 ARGB 颜色表。 */
    private static final int[] XAERO_COLORS = {
        -16777216, -16777046, -16733696, -16733526,
        -5636096, -5635926, -22016, -5592406,
        -11184811, -11184641, -11141291, -11141121,
        -65536, -43521, -171, -1
    };

    /** 颜色序号越界时的兜底（白色） */
    private static final int FALLBACK_COLOR = -1;

    private SfPointStyle() {}

    /** 将点名称压平为单行可渲染标签，去除换行、控制字符与样式码并截断长度。 */
    public static String label(CapturedPoint point) {
        String raw = point.name();
        if (raw == null || raw.isEmpty()) {
            return UNKNOWN_LABEL;
        }
        StringBuilder text = new StringBuilder(Math.min(raw.length(), MAX_LABEL_LENGTH));
        for (int i = 0; i < raw.length() && text.length() < MAX_LABEL_LENGTH; ++i) {
            char c = raw.charAt(i);
            if (c == '\n' || c == '\r' || c == '\t') {
                text.append(' ');
            } else if (c >= 0x20 && c != 0x7f && c != '\u00a7') {
                text.append(c);
            }
        }
        String label = text.toString().trim();
        return label.isEmpty() ? UNKNOWN_LABEL : label;
    }

    /** Xaero 颜色序号 → ARGB（conflux 只用 RGB，alpha 会被强制不透明） */
    public static int color(int index) {
        return index >= 0 && index < XAERO_COLORS.length ? XAERO_COLORS[index] : FALLBACK_COLOR;
    }

    /**
     * 返回将宿主坐标还原为当前维度原始方块坐标的除数。
     * 仅对提交前已乘 {@code coordinateScale} 的来源（StructureLabel / SearchLabel / Warps）执行除法。
     */
    public static double coordinateScale(CapturedPoint point) {
        return point.preScaled() && point.coordinateScale() > 0 ? point.coordinateScale() : 1.0;
    }

    /** 捕获点在当前维度坐标系下与玩家的水平距离平方（用于按距离排序与截断上限）。 */
    public static double distanceSquared(CapturedPoint point, LocalPlayer player) {
        if (player == null) {
            return 0.0;
        }
        double scale = coordinateScale(point);
        double dx = point.x() / scale - player.getX();
        double dz = point.z() / scale - player.getZ();
        return dx * dx + dz * dz;
    }
}
