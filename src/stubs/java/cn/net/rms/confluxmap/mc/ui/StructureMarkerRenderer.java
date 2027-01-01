package cn.net.rms.confluxmap.mc.ui;

import cn.net.rms.confluxmap.core.predict.StructureIndex;

/**
 * conflux-map 结构标点渲染器（编译期桩，不参与打包）。
 * 0.1.17/0.1.18 仅提供 5 参 {@code draw}；0.1.20+ 保留 5 参重载并委托至 10 参 {@code draw}。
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
