package cn.net.rms.confluxmap.mc.ui;

import cn.net.rms.confluxmap.core.predict.StructureIndex;

/**
 * conflux-map 的结构标点渲染器（编译期桩，不参与打包）。
 *
 * <p>javap 实测：
 * <ul>
 *   <li>0.1.17 / 0.1.18：仅 5 参 {@code draw(GuiDraw, Marker, float, float, boolean)}；</li>
 *   <li>0.1.20+：保留 5 参重载并委托至 10 参 {@code draw(..., float, boolean, int, int, int)}。</li>
 * </ul>
 */
public final class StructureMarkerRenderer {
    private StructureMarkerRenderer() {}

    public static void draw(
            GuiDraw draw, StructureIndex.Marker marker, float x, float y, boolean hovered) {}

    public static void draw(
            GuiDraw draw,
            StructureIndex.Marker marker,
            float x,
            float y,
            boolean hovered,
            float size,
            boolean borderEnabled,
            int borderThickness,
            int candidateBorderColor,
            int verifiedBorderColor) {}
}
