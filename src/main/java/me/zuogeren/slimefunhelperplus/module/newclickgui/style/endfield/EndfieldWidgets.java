package me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield;

import java.util.ArrayList;
import java.util.List;
import me.matl114.hacks.utils.config.StringFormat;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.module.newclickgui.core.ValueCodec;
import me.zuogeren.slimefunhelperplus.util.hud.HudCanvas;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * 终末地主题各个配置页共用的标准行控件与窗框画法（基于 {@link HudCanvas} 抗锯齿矢量管线）。
 *
 * <p>收拢开关、滑杆轨道、重置按钮、虚线底边、字段编辑框、计数芯片、颜色芯片、浮层底板与页脚/外框，
 * 避免模块配置页、全配置页、Baritone 页各自重复实现导致像素细节漂移。
 */
public final class EndfieldWidgets {
    private static final int RING = 2;
    private static final int RING_INSET = 1;

    private EndfieldWidgets() {}

    /** 按纸面亮度判定深浅主题，供微渐变与边框按明暗自适应取值。 */
    public static boolean isDarkPalette(EfCanvas.Palette p) {
        return EfCanvas.isDark(p.paper());
    }

    /** 纸面区微弱纵向渐变顶部色（保留原味纸墨色调，只增加材质层次）。 */
    public static int paperTop(EfCanvas.Palette p) {
        return isDarkPalette(p)
                ? Ef.mix(p.paper(), 0xFFFFFFFF, 0.025F)
                : Ef.mix(p.paper(), 0xFFFFFFFF, 0.020F);
    }

    /** 纸面区微弱纵向渐变底部色。 */
    public static int paperBottom(EfCanvas.Palette p) {
        return isDarkPalette(p)
                ? Ef.mix(p.paper(), 0xFF000000, 0.035F)
                : Ef.mix(p.paper(), 0xFF000000, 0.022F);
    }

    /** 卡片/浮层面板微弱纵向渐变顶部色。 */
    public static int panelTop(EfCanvas.Palette p) {
        return isDarkPalette(p)
                ? Ef.mix(p.panel(), 0xFFFFFFFF, 0.035F)
                : Ef.mix(p.panel(), 0xFFFFFFFF, 0.025F);
    }

    /** 卡片/浮层面板微弱纵向渐变底部色。 */
    public static int panelBottom(EfCanvas.Palette p) {
        return isDarkPalette(p)
                ? Ef.mix(p.panel(), 0xFF000000, 0.045F)
                : Ef.mix(p.panel(), 0xFF000000, 0.030F);
    }

    /** 主窗口纸面区域填充（带极细微纵向质感渐变）。 */
    public static void paintPaperSurface(VDrawContext ctx, EfCanvas.Palette p, int x, int y, int w, int h) {
        Ef.fillGradientV(ctx, x, y, w, h, paperTop(p), paperBottom(p));
    }

    /**
     * 浮层通用外壳（下拉菜单、HSB 调色盘、名单面板共用）：切角微渐变底板 + 抗锯齿切角外框。
     */
    public static void paintPopupSurface(
            VDrawContext ctx, EfCanvas.Palette p, int x, int y, int w, int h, int cut, EfCanvas.Corner corner) {
        int c = Math.max(0, Math.min(cut, Math.min(w, h)));
        float cutTL = corner == EfCanvas.Corner.TL ? c : 0.0F;
        float cutTR = corner == EfCanvas.Corner.TR ? c : 0.0F;
        float cutBR = corner == EfCanvas.Corner.BR ? c : 0.0F;
        float cutBL = corner == EfCanvas.Corner.BL ? c : 0.0F;
        int opaqueTop = 0xF5000000 | (panelTop(p) & 0x00FFFFFF);
        int opaqueBot = 0xF5000000 | (panelBottom(p) & 0x00FFFFFF);
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillChamferGradientV(x, y, w, h, cutTL, cutTR, cutBR, cutBL, opaqueTop, opaqueBot);
            if (c > 0) {
                hud.strokeChamferRect(x, y, w, h, cutTL, cutTR, cutBR, cutBL, 1.0F, p.ink());
            } else {
                hud.strokeRect(x, y, w, h, 1.0F, p.ink());
            }
        }
    }

    /** 字段框：直角、panel 底、1px 边；聚焦时内侧压一圈 2px 强调线，不改变外沿占位。 */
    public static void paintFieldFrame(
            VDrawContext ctx, EfCanvas.Palette p, int x, int y, int w, int h, boolean focused, boolean hovered) {
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRect(x, y, w, h, p.panel());
            if (focused) {
                hud.strokeRect(x + RING_INSET, y + RING_INSET, w - RING_INSET * 2, h - RING_INSET * 2, RING, p.trace());
            } else {
                hud.strokeRect(x, y, w, h, 1.0F, hovered ? p.ink2() : p.rule());
            }
        }
    }

    /** 可编辑槽位的静态底边：合批抗锯齿短划，避免与整行分隔线贴成一条实线。 */
    public static void paintDottedRule(VDrawContext ctx, EfCanvas.Palette p, int x, int y, int w) {
        if (w <= 0) {
            return;
        }
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.dashedLine(x, y + 0.5F, x + w, y + 0.5F, 1.0F, 2.0F, 1.5F, p.rule());
        }
    }

    /** 行内文本/数值值槽的背景态：编辑画聚焦框，悬停画 1px 提示框，静态画虚线底边。 */
    public static void paintValueSlot(
            VDrawContext ctx, EfCanvas.Palette p, int x, int y, int w, int h, boolean editing, boolean hovered) {
        if (editing) {
            paintFieldFrame(ctx, p, x, y, w, h, true, false);
        } else if (hovered) {
            paintFieldFrame(ctx, p, x, y, w, h, false, true);
        } else {
            paintDottedRule(ctx, p, x, y + h - 2, w);
        }
    }

    /** 开关：开为极小切角实心墨块与右侧纸色指示块，关为抗锯齿虚线框与左侧指示块。 */
    public static void paintSwitch(VDrawContext ctx, EfCanvas.Palette p, int y, int rowH, int right, boolean on) {
        int sw = 20;
        int sh = 9;
        int sx = right - sw;
        int sy = y + (rowH - sh) / 2;
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            if (on) {
                hud.fillChamferRect(sx, sy, sw, sh, 0.0F, 0.0F, 2.0F, 0.0F, p.ink());
                hud.fillRect(right - 9, sy + 2, 5.0F, 5.0F, p.paper());
            } else {
                hud.dashedRect(sx, sy, sw, sh, 1.0F, 2.2F, 1.5F, p.ink2());
                hud.fillRect(sx + 2, sy + 2, 5.0F, 5.0F, p.ink2());
            }
        }
    }

    /**
     * 行尾重置按钮（模块配置页与 Baritone 页共用）：偏离默认值时铺当前位置色高亮，
     * 内部使用抗锯齿矢量圆弧箭头，任意 GUI 缩放下均保持清晰锐利。
     */
    public static void paintResetButton(
            VDrawContext ctx, EfCanvas.Palette p, int x, int y, int size, boolean modified, boolean hovered) {
        int fg = modified ? p.onTrace() : (hovered ? p.ink() : p.ink2());
        float cx = x + size * 0.5F;
        float cy = y + size * 0.5F;
        float radius = Math.max(2.6F, size * 0.275F);
        // 顺时针绘制 275° 抗锯齿圆弧，在右上方收尾并接实心三角箭头
        float endDeg = -52.0F;
        double endRad = Math.toRadians(endDeg);
        float cos = (float) Math.cos(endRad);
        float sin = (float) Math.sin(endRad);
        float ex = cx + cos * radius;
        float ey = cy + sin * radius;
        // 屏幕坐标 +Y 向下，顺时针切线为 (-sin, cos)，外法线为 (cos, sin)
        float tx = -sin;
        float ty = cos;
        float tipX = ex + tx * 1.65F;
        float tipY = ey + ty * 1.65F;
        float w1X = ex - tx * 1.05F + cos * 1.75F;
        float w1Y = ey - ty * 1.05F + sin * 1.75F;
        float w2X = ex - tx * 1.05F - cos * 1.45F;
        float w2Y = ey - ty * 1.05F - sin * 1.45F;

        try (HudCanvas hud = HudCanvas.of(ctx)) {
            if (modified) {
                hud.fillChamferRect(x, y, size, size, 0.0F, 0.0F, p.cut(), 0.0F, p.trace());
            } else if (hovered) {
                hud.fillChamferRect(x, y, size, size, 0.0F, 0.0F, p.cut(), 0.0F, p.chip());
            }
            hud.strokeArc(cx, cy, radius, 25.0F, 283.0F, 1.15F, fg);
            hud.fillTriangle(tipX, tipY, w1X, w1Y, w2X, w2Y, fg);
        }
    }

    /** 多分量行内的字段短名：右对齐贴着控件左侧，按剩余宽度截断以免盖住左侧主名。 */
    public static void paintPartName(
            VDrawContext ctx, EfCanvas.Palette p, int y, int minLeft, int rightEdge, String name, int ink) {
        if (name == null || name.isEmpty()) {
            return;
        }
        int available = Math.max(0, Math.min(150, rightEdge - minLeft - 8));
        if (available < 18) {
            return;
        }
        String shown = Ef.ellipsis(name, available);
        Ef.tracked(ctx, shown, rightEdge - Ef.trackedWidth(shown, 1), y + 5, ink, 1);
    }

    /** 滑杆轨道与抗锯齿精密切角手柄（轨道已填充段走 {@code p.trace()} 强调色）。 */
    public static void paintSliderTrack(
            VDrawContext ctx, EfCanvas.Palette p, int trackX, int lineY, int trackW,
            double value, double min, double max) {
        if (trackW <= 0) {
            return;
        }
        double ratio = max > min ? Math.max(0.0D, Math.min(1.0D, (value - min) / (max - min))) : 0.0D;
        float fillW = (float) (trackW * ratio);
        float knobX = trackX + fillW;
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRect(trackX, lineY - 0.5F, trackW, 1.5F, p.rule());
            if (fillW > 0.25F) {
                hud.fillRect(trackX, lineY - 0.5F, fillW, 1.5F, p.trace());
            }
            hud.fillChamferRect(knobX - 2.0F, lineY - 4.0F, 4.0F, 8.5F, 1.0F, 0.0F, 1.0F, 0.0F, p.ink());
        }
    }

    /** 「N 项 ▾」计数切角块。 */
    public static void paintCountChip(
            VDrawContext ctx, EfCanvas.Palette p, int y, int right, String text, int cut, boolean open) {
        String label = text + "   ▾";
        int width = Ef.textWidth(label) + 10;
        int x = right - width;
        Ef.cutFill(ctx, x, y + 3, width, 12, open ? p.ink() : p.chip(), cut);
        Ef.text(ctx, label, x + 5, y + 5, open ? p.paper() : p.ink());
    }

    /** RGB 颜色行几何：切角底、色块（含到输入框之间的点击归属）、#RRGGBB 输入框。 */
    public record ColorGeometry(
            int chipX, int chipW,
            int swatchX, int swatchW, int swatchHitW,
            int hexFieldX, int hexFieldW, int hexTextX) {}

    /** RGBA 颜色行几何：左侧色块 + #RRGGBB 与 {@link ColorGeometry} 一致，最右多一格 {@code A:255} 透明度槽。 */
    public record RgbaGeometry(
            ColorGeometry color,
            int alphaFieldX, int alphaFieldW) {}

    public static ColorGeometry colorGeometry(int right) {
        int pad = 2;
        int swatch = 12;
        int gap = 5;
        int hexW = Ef.textWidth("#RRGGBB") + 2;
        int chipW = pad + swatch + gap + hexW + FieldEditor.FIELD_PAD;
        int chipX = right - chipW;
        int hexTextX = chipX + pad + swatch + gap;
        int hexFieldX = hexTextX - FieldEditor.FIELD_PAD;
        int hexFieldW = hexW + FieldEditor.FIELD_PAD * 2;
        return new ColorGeometry(chipX, chipW, chipX + pad, swatch, hexFieldX - chipX, hexFieldX, hexFieldW, hexTextX);
    }

    public static RgbaGeometry rgbaGeometry(int right) {
        int alphaW = Math.max(36, Ef.textWidth("A:255") + FieldEditor.FIELD_PAD * 2 + 2);
        int alphaX = right - alphaW;
        return new RgbaGeometry(colorGeometry(alphaX - 4), alphaX, alphaW);
    }

    /** 绘制标准 RGB 颜色行（色块 + #RRGGBB；手输时色块保留实时预览、右侧让出给输入框）。 */
    public static void paintColorRow(
            VDrawContext ctx, EfCanvas.Palette p, int right, int y, int rgb, boolean editingHex, int cut) {
        ColorGeometry box = colorGeometry(right);
        if (editingHex) {
            paintColorSwatch(ctx, p, box.swatchX(), y + 3, box.swatchW(), 12, rgb);
            paintFieldFrame(ctx, p, box.hexFieldX(), y + FieldEditor.FIELD_TOP, box.hexFieldW(),
                    FieldEditor.FIELD_H, true, false);
            return;
        }
        paintColorChip(ctx, p, box.chipX(), box.chipW(), y, box.swatchX(), box.swatchW(), box.hexTextX(), rgb, cut);
    }

    /** 绘制 RGBA 颜色行：色块 + #RRGGBB + 右侧 A:0..255 不透明度槽。 */
    public static void paintRgbaRow(
            VDrawContext ctx, EfCanvas.Palette p, int right, int y, int rgb, int alpha,
            boolean editingHex, boolean editingAlpha, boolean hotAlpha, int cut) {
        RgbaGeometry geo = rgbaGeometry(right);
        ColorGeometry box = geo.color();
        if (editingHex) {
            paintColorSwatch(ctx, p, box.swatchX(), y + 3, box.swatchW(), 12, rgb);
            paintFieldFrame(ctx, p, box.hexFieldX(), y + FieldEditor.FIELD_TOP, box.hexFieldW(),
                    FieldEditor.FIELD_H, true, false);
        } else {
            paintColorChip(ctx, p, box.chipX(), box.chipW(), y, box.swatchX(), box.swatchW(), box.hexTextX(), rgb, cut);
        }
        paintValueSlot(ctx, p, geo.alphaFieldX(), y + FieldEditor.FIELD_TOP, geo.alphaFieldW(),
                FieldEditor.FIELD_H, editingAlpha, hotAlpha);
        if (!editingAlpha) {
            String text = "A:" + Math.max(0, Math.min(255, alpha));
            Ef.text(ctx, text, geo.alphaFieldX() + geo.alphaFieldW() - FieldEditor.FIELD_PAD - Ef.textWidth(text),
                    y + 5, p.ink());
        }
    }

    /** 颜色行切角块：背景块 + 12x12 带细对比边的实色预览块 + {@code #RRGGBB}。 */
    public static void paintColorChip(
            VDrawContext ctx, EfCanvas.Palette p, int chipX, int chipW, int y,
            int swatchX, int swatchW, int hexX, int rgb, int cut) {
        int swatchBorder = isDarkPalette(p) ? 0x38FFFFFF : 0x32000000;
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillChamferRect(chipX, y + 3, chipW, 12, 0.0F, 0.0F, cut, 0.0F, p.chip());
            hud.fillRect(swatchX, y + 3, swatchW, 12, 0xFF000000 | (rgb & 0xFFFFFF));
            hud.strokeRect(swatchX, y + 3, swatchW, 12, 1.0F, swatchBorder);
        }
        Ef.text(ctx, ValueCodec.hexOf(rgb), hexX, y + 5, p.ink());
    }

    private static void paintColorSwatch(VDrawContext ctx, EfCanvas.Palette p, int x, int y, int w, int h, int rgb) {
        int border = isDarkPalette(p) ? 0x38FFFFFF : 0x32000000;
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRect(x, y, w, h, 0xFF000000 | (rgb & 0xFFFFFF));
            hud.strokeRect(x, y, w, h, 1.0F, border);
        }
    }

    /** 1px 精工窗口外框。 */
    public static void paintWindowFrame(VDrawContext ctx, EfCanvas.Palette p, int x, int y, int w, int h) {
        int edge = isDarkPalette(p) ? Ef.mix(p.rule(), p.ink(), 0.35F) : p.ink();
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.strokeRect(x, y, w, h, 1.0F, edge);
        }
    }

    /** 页脚底栏与分隔线（带极细微质感渐变），以及两侧提示文本（任意一侧传 null 则省略）。 */
    public static void paintFooterBar(
            VDrawContext ctx, EfCanvas.Palette p, int winX, int winY, int winW, int winH, int footH,
            String left, String hint) {
        int y = winY + winH - footH;
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillGradientV(winX, y, winW, footH, panelTop(p), panelBottom(p));
            hud.fillRect(winX, y, winW, 1.0F, p.rule());
        }
        if (left != null && !left.isEmpty()) {
            Ef.text(ctx, left, winX + 8, y + 3, p.ink2());
        }
        if (hint != null && !hint.isEmpty()) {
            Ef.text(ctx, hint, winX + winW - 8 - Ef.textWidth(hint), y + 3, p.ink2());
        }
    }

    /**
     * 模块配置页与全配置页共用的标准控件悬停提示分发（快捷键运行、格式化参数、物品模板、正则预览、彩色文本预览）。
     *
     * @return {@code true} 表示已绘制某类控件提示，调用方直接返回即可
     */
    public static boolean paintCommonControlTooltip(
            VDrawContext ctx,
            EfCanvas.Palette p,
            boolean hotkeyRunHover,
            @Nullable StringFormat formatArgumentHover,
            boolean itemTemplateHover,
            @Nullable String regexPreviewHover,
            @Nullable StringFormat editorHover,
            int mouseX,
            int mouseY,
            int screenW,
            int screenH) {
        if (hotkeyRunHover) {
            Ef.tooltip(ctx, p, List.of("点击在游戏中运行一次快捷键"), mouseX, mouseY, screenW, screenH);
            return true;
        }
        if (formatArgumentHover != null) {
            List<String> lines = new ArrayList<>();
            for (Component tip : StringFormat.generateTooltipsForArgument(formatArgumentHover.formattingArgument())) {
                lines.addAll(Ef.wrap(tip.getString(), 240));
            }
            Ef.tooltip(ctx, p, lines, mouseX, mouseY, screenW, screenH);
            return true;
        }
        if (itemTemplateHover) {
            Ef.tooltip(ctx, p, List.of("打开物品编辑屏：附魔、名字、数量等组件在那里改"), mouseX, mouseY, screenW, screenH);
            return true;
        }
        if (regexPreviewHover != null) {
            Ef.tooltip(ctx, p, List.of(regexPreviewHover), mouseX, mouseY, screenW, screenH);
            return true;
        }
        if (editorHover != null) {
            // 与宿主同一份文案：说明 + 当前内容的实时预览；预览带颜色代码，必须按 Component 绘制
            List<Component> lines = editorHover.generateColorStringPreview();
            Ef.tooltipStyled(ctx, p, lines, mouseX, mouseY, screenW, screenH);
            return true;
        }
        return false;
    }
}
