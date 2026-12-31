package me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import me.matl114.renderer.text.TextDrawer;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.ui.UiText;
import me.zuogeren.slimefunhelperplus.util.hud.HudCanvas;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * 终末地主题底层图形与排版原语：颜色常量、调色板、切角矩形、细线、字距、裁剪与动效曲线。
 *
 * <p>纯无状态原语收在此处，动效开关与字体排版优化开关由 {@link Ef} 统一绑定后传入。
 */
public final class EfCanvas {
    private EfCanvas() {}

    /** 强调色：只表示当前位置、可点、需要看一眼，只做填充。 */
    public static final int SIGNAL = 0xFFB8FF3D;

    public static final int ON_SIGNAL = 0xFF161616;

    /** 命令栏两套主题下都是深色，所以这几个色值不跟主题走。 */
    public static final int BAR_BG = 0xFF161616;
    public static final int BAR_INK = 0xFFEDEDED;
    public static final int BAR_INK2 = 0xFF9A9A9A;
    public static final int BAR_RULE = 0xFF3A3A3A;

    /** 屏幕起始的三色条：品红 / Thin mint 辅色；只做色块，不做线。 */
    public static final int TRI_A = 0xFFFF00F0;
    public static final int TRI_C = 0xFF00FFA2;

    /** 可点件统一的切角尺寸：换外观时只改这里。 */
    public static final int CUT = 3;

    /** 分组块与主要按钮的切角，比普通可点件略大。 */
    public static final int CUT_WIDE = 4;

    /** 看板用的切角比可点件大得多，才看得出「朝中间切」的形状。 */
    public static final int CUT_PANEL = 12;

    /** 切角方向，指的是「被切掉的那一个角」。 */
    public enum Corner {
        BR,
        BL,
        TR,
        TL
    }

    /** 宽体拉丁的横向拉伸：界面字体没有宽度轴，靠这一步做宽体。 */
    private static final float WIDE = 1.2F;

    /**
     * 一套主题在一种明暗下的完整样式：纸面/墨色 + 强调色 + 命令栏 + 三色条 + 切角 + 宽体拉伸。
     *
     * <p>深色不是浅色的反相，是另一组独立取值。界面代码只认这些语义、不认具体色值。
     */
    public record Palette(
            int paper, int panel, int ink, int ink2, int rule, int chip, int trace, int tagBg, int tagFg,
            int signal, int onSignal,
            int barBg, int barInk, int barInk2, int barRule,
            int triA, int triC,
            int cut, int cutWide, int cutPanel,
            float wide) {
        /** 只按比例淡掉背景类色值；文字、trace 保持不透明，窗口半透明时字还得看得清。 */
        public Palette withAlpha(double factor) {
            if (factor >= 0.999D) {
                return this;
            }
            int alpha = (int) Math.round(255.0D * Math.max(0.05D, Math.min(1.0D, factor)));
            return new Palette(
                    fade(paper, alpha),
                    fade(panel, alpha),
                    ink,
                    ink2,
                    fade(rule, alpha),
                    fade(chip, alpha),
                    trace,
                    fade(tagBg, alpha),
                    tagFg,
                    signal,
                    onSignal,
                    barBg,
                    barInk,
                    barInk2,
                    barRule,
                    triA,
                    triC,
                    cut,
                    cutWide,
                    cutPanel,
                    wide);
        }

        /**
         * 铺在 trace 填充上的前景色：深色主题的 trace 是强调色，用墨色反白；
         * 浅色主题的 trace 退成墨色（纸上黄线看不见），此时用纸色反白。
         */
        public int onTrace() {
            return trace == ink ? paper : onSignal;
        }

        private static int fade(int color, int alpha) {
            return (alpha << 24) | (color & 0x00FFFFFF);
        }
    }

    public static final Palette DARK = new Palette(
            0xFF191919, 0xFF222222, 0xFFEDEDED, 0xFFA3A3A3, 0xFF353535, 0xFF2E2E2E, SIGNAL, 0xFF3A3A3A, 0xFFEDEDED,
            SIGNAL, ON_SIGNAL,
            BAR_BG, BAR_INK, BAR_INK2, BAR_RULE,
            TRI_A, TRI_C,
            CUT, CUT_WIDE, CUT_PANEL,
            WIDE);

    public static final Palette LIGHT = new Palette(
            0xFFF4F4F2, 0xFFFFFFFF, 0xFF161616, 0xFF5C5C5C, 0xFFD9D9D6, 0xFFE4E4E0, 0xFF161616, 0xFF161616, 0xFFFFFFFF,
            SIGNAL, ON_SIGNAL,
            BAR_BG, BAR_INK, BAR_INK2, BAR_RULE,
            TRI_A, TRI_C,
            CUT, CUT_WIDE, CUT_PANEL,
            WIDE);

    /** 按明暗取默认调色板。 */
    public static Palette palette(boolean light) {
        return light ? LIGHT : DARK;
    }

    // ------------------------------------------------------------------ 颜色

    /** 颜色加减明度，用来做 hover 这类同色系变化。 */
    public static int mix(int a, int b, float t) {
        return HudCanvas.lerpColor(a, b, t);
    }

    /** 按比例缩放一个颜色的 alpha，入场淡入用。 */
    public static int alpha(int color, float factor) {
        float f = Math.max(0.0F, Math.min(1.0F, factor));
        return HudCanvas.withAlpha(color, Math.round(((color >>> 24) & 0xFF) * f));
    }

    // ------------------------------------------------------------------ 动效

    /** 出现、到位后稳住。 */
    public static float snap(float t) {
        return bezierY(0.16D, 1.0D, 0.3D, 1.0D, t);
    }

    /** 慢起硬停：擦入、快门、页签伸开，以及所有退出。 */
    public static float mech(float t) {
        return bezierY(0.7D, 0.0D, 0.2D, 1.0D, t);
    }

    /** 普通过渡：颜色变化这类不该被注意到的位移。 */
    public static float ease(float t) {
        return bezierY(0.2D, 0.7D, 0.1D, 1.0D, t);
    }

    /**
     * 从某个时刻起的线性进度 0~1，曲线由调用方挑。
     * 界面是每帧重绘的，所以动效只靠时间戳算，不额外维持状态机。
     */
    public static float progress(long startMillis, float durationMillis) {
        return progress(startMillis, durationMillis, true);
    }

    public static float progress(long startMillis, float durationMillis, boolean animations) {
        if (durationMillis <= 0.0F || !animations) {
            // 关掉动效时，所有过渡直接落到终态
            return 1.0F;
        }
        float t = (System.currentTimeMillis() - startMillis) / durationMillis;
        return t <= 0.0F ? 0.0F : (t >= 1.0F ? 1.0F : t);
    }

    /** CSS 的 cubic-bezier(x1,y1,x2,y2)：先解出横轴参数，再取纵轴。 */
    private static float bezierY(double x1, double y1, double x2, double y2, float t) {
        double x = Math.max(0.0D, Math.min(1.0D, t));
        double u = x;
        for (int i = 0; i < 4; i++) {
            double slope = bezierSlope(x1, x2, u);
            if (Math.abs(slope) < 1.0E-6D) {
                break;
            }
            u = Math.max(0.0D, Math.min(1.0D, u - (bezierValue(x1, x2, u) - x) / slope));
        }
        return (float) bezierValue(y1, y2, u);
    }

    private static double bezierValue(double a, double b, double u) {
        double v = 1.0D - u;
        return 3.0D * v * v * u * a + 3.0D * v * u * u * b + u * u * u;
    }

    private static double bezierSlope(double a, double b, double u) {
        double v = 1.0D - u;
        return 3.0D * v * v * a + 6.0D * v * u * (b - a) + 3.0D * u * u * (1.0D - b);
    }

    // ------------------------------------------------------------------ 图元

    public static void fill(VDrawContext ctx, int x, int y, int w, int h, int color) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) {
            return;
        }
        ctx.fill(x, y, x + w, y + h, color);
    }

    /** 纵向平滑渐变矩形（走 {@link HudCanvas} 矢量管线）。 */
    public static void fillGradientV(VDrawContext ctx, int x, int y, int w, int h, int topColor, int bottomColor) {
        if (w <= 0 || h <= 0 || ((topColor >>> 24) == 0 && (bottomColor >>> 24) == 0)) {
            return;
        }
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillGradientV(x, y, w, h, topColor, bottomColor);
        }
    }

    /** 悬停擦入：底色上从左侧铺进强调色，前沿一条亮边。 */
    public static void wipe(VDrawContext ctx, int x, int y, int w, int h, int base, int accent, float progress) {
        if (w <= 0 || h <= 0) {
            return;
        }
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRect(x, y, w, h, base);
            float t = Math.max(0.0F, Math.min(1.0F, progress));
            if (t > 0.0F) {
                float front = Math.max(1.0F, w * t);
                hud.fillRect(x, y, front, h, accent);
                if (front < w) {
                    hud.fillRect(x + front - 1.0F, y, 1.0F, h, mix(accent, 0xFFFFFFFF, 0.5F));
                }
            }
        }
    }

    /** 带切角的擦入：擦入色块与亮前沿始终按切角斜边精确裁切，不突出外沿。 */
    public static void wipeCut(
            VDrawContext ctx, int x, int y, int w, int h, int base, int accent, float progress, int cut, Corner corner) {
        if (w <= 0 || h <= 0) {
            return;
        }
        int c = Math.max(0, Math.min(cut, Math.min(w, h)));
        float cutTL = corner == Corner.TL ? c : 0.0F;
        float cutTR = corner == Corner.TR ? c : 0.0F;
        float cutBR = corner == Corner.BR ? c : 0.0F;
        float cutBL = corner == Corner.BL ? c : 0.0F;
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillChamferRect(x, y, w, h, cutTL, cutTR, cutBR, cutBL, base);
            float t = Math.max(0.0F, Math.min(1.0F, progress));
            if (t <= 0.0F) {
                return;
            }
            if (t >= 0.999F) {
                hud.fillChamferRect(x, y, w, h, cutTL, cutTR, cutBR, cutBL, accent);
                return;
            }
            float limitX = x + Math.max(1.0F, w * t);
            paintClippedChamferWipe(hud, x, y, w, h, cutTL, cutTR, cutBR, cutBL, limitX, accent);
        }
    }

    private static void paintClippedChamferWipe(
            HudCanvas hud,
            float x,
            float y,
            float w,
            float h,
            float cutTL,
            float cutTR,
            float cutBR,
            float cutBL,
            float limitX,
            int accent) {
        float[] sx = new float[8];
        float[] sy = new float[8];
        int sn = 0;
        if (cutTL > 0.0F) {
            sx[sn] = x; sy[sn++] = y + cutTL;
            sx[sn] = x + cutTL; sy[sn++] = y;
        } else {
            sx[sn] = x; sy[sn++] = y;
        }
        if (cutTR > 0.0F) {
            sx[sn] = x + w - cutTR; sy[sn++] = y;
            sx[sn] = x + w; sy[sn++] = y + cutTR;
        } else {
            sx[sn] = x + w; sy[sn++] = y;
        }
        if (cutBR > 0.0F) {
            sx[sn] = x + w; sy[sn++] = y + h - cutBR;
            sx[sn] = x + w - cutBR; sy[sn++] = y + h;
        } else {
            sx[sn] = x + w; sy[sn++] = y + h;
        }
        if (cutBL > 0.0F) {
            sx[sn] = x + cutBL; sy[sn++] = y + h;
            sx[sn] = x; sy[sn++] = y + h - cutBL;
        } else {
            sx[sn] = x; sy[sn++] = y + h;
        }

        // 按半平面 px <= limitX 裁剪凸多边形（Sutherland-Hodgman）
        float[] cx = new float[10];
        float[] cy = new float[10];
        int cn = 0;
        float frontMinY = Float.POSITIVE_INFINITY;
        float frontMaxY = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < sn; i++) {
            int next = (i + 1) % sn;
            float ax = sx[i];
            float ay = sy[i];
            float bx = sx[next];
            float by = sy[next];
            boolean aIn = ax <= limitX;
            boolean bIn = bx <= limitX;
            if (aIn && bIn) {
                cx[cn] = bx;
                cy[cn++] = by;
            } else if (aIn) {
                float ratio = (limitX - ax) / (bx - ax);
                float iy = ay + (by - ay) * ratio;
                cx[cn] = limitX;
                cy[cn++] = iy;
                frontMinY = Math.min(frontMinY, iy);
                frontMaxY = Math.max(frontMaxY, iy);
            } else if (bIn) {
                float ratio = (limitX - ax) / (bx - ax);
                float iy = ay + (by - ay) * ratio;
                cx[cn] = limitX;
                cy[cn++] = iy;
                cx[cn] = bx;
                cy[cn++] = by;
                frontMinY = Math.min(frontMinY, iy);
                frontMaxY = Math.max(frontMaxY, iy);
            }
        }
        if (cn >= 3) {
            hud.fillConvexPolygon(cx, cy, cn, accent);
            if (frontMaxY > frontMinY) {
                hud.fillRect(limitX - 1.0F, frontMinY, 1.0F, frontMaxY - frontMinY, mix(accent, 0xFFFFFFFF, 0.5F));
            }
        }
    }

    /** 切一个 45° 角：可点件的形状标记，通过 {@link HudCanvas} 输出 1 物理像素硬件插值抗锯齿斜边。 */
    public static void cutFill(VDrawContext ctx, int x, int y, int w, int h, int color, int cut) {
        cutFill(ctx, x, y, w, h, color, cut, Corner.BR);
    }

    public static void cutFill(VDrawContext ctx, int x, int y, int w, int h, int color, int cut, Corner corner) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) {
            return;
        }
        int c = Math.max(0, Math.min(cut, Math.min(w, h)));
        if (c == 0) {
            fill(ctx, x, y, w, h, color);
            return;
        }
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillChamferRect(
                    x, y, w, h,
                    corner == Corner.TL ? c : 0.0F,
                    corner == Corner.TR ? c : 0.0F,
                    corner == Corner.BR ? c : 0.0F,
                    corner == Corner.BL ? c : 0.0F,
                    color);
        }
    }

    /** 带纵向平滑渐变的抗锯齿 45° 切角矩形。 */
    public static void cutGradientV(
            VDrawContext ctx, int x, int y, int w, int h, int topColor, int bottomColor, int cut, Corner corner) {
        if (w <= 0 || h <= 0 || ((topColor >>> 24) == 0 && (bottomColor >>> 24) == 0)) {
            return;
        }
        int c = Math.max(0, Math.min(cut, Math.min(w, h)));
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillChamferGradientV(
                    x, y, w, h,
                    corner == Corner.TL ? c : 0.0F,
                    corner == Corner.TR ? c : 0.0F,
                    corner == Corner.BR ? c : 0.0F,
                    corner == Corner.BL ? c : 0.0F,
                    topColor,
                    bottomColor);
        }
    }

    /** 画一个 GUI 图标：按精灵图集取图，白图靠着色上色，画完立刻复位。 */
    public static void icon(VDrawContext ctx, Identifier sprite, int x, int y, int size, int color) {
        float a = ((color >>> 24) & 0xFF) / 255.0F;
        float r = ((color >> 16) & 0xFF) / 255.0F;
        float g = ((color >> 8) & 0xFF) / 255.0F;
        float b = (color & 0xFF) / 255.0F;
        ctx.setShaderColor(r, g, b, a);
        try {
            ctx.drawGuiTexture(sprite, x, y, size, size);
        } finally {
            ctx.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        }
    }

    /** 切角的空心框（真矢量 45° 斜边抗锯齿描边）。 */
    public static void cutOutline(VDrawContext ctx, int x, int y, int w, int h, int color, int cut) {
        cutOutline(ctx, x, y, w, h, color, cut, Corner.BR);
    }

    public static void cutOutline(VDrawContext ctx, int x, int y, int w, int h, int color, int cut, Corner corner) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) {
            return;
        }
        int c = Math.max(0, Math.min(cut, Math.min(w, h)));
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            if (c == 0) {
                hud.strokeRect(x, y, w, h, 1.0F, color);
            } else {
                hud.strokeChamferRect(
                        x, y, w, h,
                        corner == Corner.TL ? c : 0.0F,
                        corner == Corner.TR ? c : 0.0F,
                        corner == Corner.BR ? c : 0.0F,
                        corner == Corner.BL ? c : 0.0F,
                        1.0F,
                        color);
            }
        }
    }

    /** 虚线框：表示"还活着但没生效"这类后台状态，整框合批提交。 */
    public static void dashedOutline(VDrawContext ctx, int x, int y, int w, int h, int color) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) {
            return;
        }
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.dashedRect(x, y, w, h, 1.0F, 2.0F, 1.5F, color);
        }
    }

    /** 1px 细线分区。 */
    public static void rule(VDrawContext ctx, int x, int y, int w, int color) {
        fill(ctx, x, y, w, 1, color);
    }

    /**
     * 细滚动条：1px 轨道 + 3px 切角滑柄（合批绘制）。
     * 内容装不下时才出现，长度按可见比例算，短于一屏时也不至于细成一条线。
     */
    public static void scrollbar(
            VDrawContext ctx, int x, int y, int h, int offset, int total, int visible, int track, int thumb) {
        if (total <= visible || h <= 8) {
            return;
        }
        int length = Math.max(12, (int) ((long) h * visible / total));
        int span = h - length;
        int maxOffset = Math.max(1, total - visible);
        int py = y + (int) ((long) span * Math.max(0, Math.min(maxOffset, offset)) / maxOffset);
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRect(x, y, 1.0F, h, track);
            hud.fillChamferRect(x - 1.0F, py, 3.0F, length, 0.0F, 0.0F, 1.0F, 0.0F, thumb);
        }
    }

    /**
     * 说明框：纵深微渐变切角面板 + 左侧荧光旗标。
     *
     * <p>框体固定接近不透明，不跟界面透明度一起淡，否则字会糊在背景里。
     */
    public static void tooltip(
            VDrawContext ctx, Palette palette, List<String> lines, int mouseX, int mouseY,
            int screenW, int screenH, boolean fontOptimize) {
        if (lines.isEmpty()) {
            return;
        }
        int rowH = lineH(fontOptimize) + 2;
        int width = 0;
        for (String line : lines) {
            width = Math.max(width, textWidth(line));
        }
        width += 16;
        int height = lines.size() * rowH + 10;
        int x = Math.max(8, Math.min(screenW - width - 8, mouseX + 12));
        int y = Math.max(8, Math.min(screenH - height - 8, mouseY + 12));

        paintTooltipBox(ctx, palette, x, y, width, height);
        int ty = y + 5;
        for (String line : lines) {
            text(ctx, line, x + 9, ty, palette.ink());
            ty += rowH;
        }
    }

    public static void tooltip(
            VDrawContext ctx, Palette palette, List<String> lines, int mouseX, int mouseY,
            int screenW, int screenH) {
        tooltip(ctx, palette, lines, mouseX, mouseY, screenW, screenH, true);
    }

    /**
     * 带样式的说明框：框体仍按本界面的样子画，但每行按 {@link Component} 的样式渲染。
     *
     * <p>不能走宿主的 {@code drawTooltip}：那是原版外观，与这套界面不是一套。
     * 也不能把 {@code Component} 拍成 {@code getString()}：颜色代码会被一起丢掉，
     * 而格式化串的预览正是靠颜色代码才有意义。
     */
    public static void tooltipStyled(
            VDrawContext ctx, Palette palette, List<Component> lines, int mouseX, int mouseY,
            int screenW, int screenH, boolean fontOptimize) {
        if (lines == null || lines.isEmpty()) {
            return;
        }
        TextDrawer drawer = font();
        int rowH = lineH(fontOptimize) + 2;
        int width = 0;
        for (Component line : lines) {
            width = Math.max(width, drawer.getWidth(line.getVisualOrderText()));
        }
        width += 16;
        int height = lines.size() * rowH + 10;
        int x = Math.max(8, Math.min(screenW - width - 8, mouseX + 12));
        int y = Math.max(8, Math.min(screenH - height - 8, mouseY + 12));

        paintTooltipBox(ctx, palette, x, y, width, height);
        int ty = y + 5;
        for (Component line : lines) {
            // 颜色代码由 FormattedCharSequence 自己带，这里不再传颜色
            ctx.drawText(drawer, line.getVisualOrderText(), x + 9, ty, palette.ink(), false);
            ty += rowH;
        }
    }

    private static void paintTooltipBox(VDrawContext ctx, Palette palette, int x, int y, int width, int height) {
        int base = 0xF4000000 | (palette.panel() & 0x00FFFFFF);
        boolean dark = isDark(palette.paper());
        int top = mix(base, 0xFFFFFFFF, dark ? 0.04F : 0.02F);
        int bot = mix(base, 0xFF000000, dark ? 0.05F : 0.03F);
        float cut = Math.min(4.0F, Math.min(width, height) * 0.25F);
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillChamferGradientV(x, y, width, height, 0.0F, 0.0F, cut, 0.0F, top, bot);
            hud.fillRect(x, y, 3.0F, height, palette.signal());
            hud.strokeChamferRect(x, y, width, height, 0.0F, 0.0F, cut, 0.0F, 1.0F, palette.ink());
        }
    }

    /** 按感知亮度判断颜色是否偏暗，供深浅主题自适应微渐变与描边对比度。 */
    public static boolean isDark(int color) {
        int r = (color >> 16) & 0xFF;
        int g = (color >> 8) & 0xFF;
        int b = color & 0xFF;
        return (r * 299 + g * 587 + b * 114) < 128000;
    }

    // ------------------------------------------------------------------ 文字

    public static TextDrawer font() {
        return UiText.font();
    }

    public static int lineH() {
        return UiText.lineH(true);
    }

    /** 当前生效字体的行高。用户可能换了自定义字体，写死 9 会让两行字贴在一起。 */
    public static int lineH(boolean fontOptimize) {
        return UiText.lineH(fontOptimize);
    }

    public static int textWidth(String text) {
        return UiText.textWidth(text);
    }

    public static void text(VDrawContext ctx, String text, int x, int y, int color) {
        UiText.text(ctx, text, x, y, color);
    }

    /**
     * 单行超宽文本自动横向往复滚动：未超宽时直接绘制；关闭动效时回退为省略号截断。
     */
    public static void marqueeText(
            VDrawContext ctx,
            String text,
            int x,
            int y,
            int maxWidth,
            int color,
            boolean animated,
            boolean fontOptimize) {
        UiText.marqueeText(ctx, text, x, y, maxWidth, color, animated, fontOptimize);
    }

    /**
     * 前缀宽度缓存：先量整段前缀、再按前缀定位下一个字。
     *
     * <p>逐字 {@code getWidth} 每次都向上取整，几十个字母就能累计多出 3~6px，
     * 画出来的字距忽宽忽窄、量出来的宽度又比画的窄；前缀宽度把误差压在 1px 内。
     * 缓存跟着字体实现走：换字体时 {@code resolve} 出来的实例变了就整表清掉。
     */
    private static final Map<String, int[]> PREFIX_WIDTHS = new HashMap<>();

    private static Object prefixWidthsOwner;

    private static int[] prefixWidths(String text) {
        TextDrawer d = font();
        Object owner = HostControls.resolveTextDrawer(d);
        if (owner != prefixWidthsOwner) {
            PREFIX_WIDTHS.clear();
            prefixWidthsOwner = owner;
        }
        int[] cached = PREFIX_WIDTHS.get(text);
        if (cached != null) {
            return cached;
        }
        int[] widths = new int[text.length() + 1];
        for (int i = 1; i <= text.length(); i++) {
            widths[i] = d.getWidth(text.substring(0, i));
        }
        if (PREFIX_WIDTHS.size() > 512) {
            PREFIX_WIDTHS.clear();
        }
        PREFIX_WIDTHS.put(text, widths);
        return widths;
    }

    public static int trackedWidth(String text, int tracking, boolean fontOptimize) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        if (!fontOptimize) {
            return legacyTrackedWidth(text, tracking);
        }
        int[] widths = prefixWidths(text);
        return Math.max(0, widths[text.length()] + tracking * (text.length() - 1));
    }

    public static void tracked(VDrawContext ctx, String text, int x, int y, int color, int tracking) {
        tracked(ctx, text, x, y, color, tracking, true);
    }

    public static void tracked(
            VDrawContext ctx, String text, int x, int y, int color, int tracking, boolean fontOptimize) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (!fontOptimize) {
            legacyTracked(ctx, text, x, y, color, tracking);
            return;
        }
        TextDrawer d = font();
        int[] widths = prefixWidths(text);
        for (int i = 0; i < text.length(); i++) {
            ctx.drawText(d, String.valueOf(text.charAt(i)), x + widths[i] + tracking * i, y, color, false);
        }
    }

    private static int legacyTrackedWidth(String text, int tracking) {
        TextDrawer d = font();
        int w = 0;
        for (int i = 0; i < text.length(); i++) {
            w += d.getWidth(String.valueOf(text.charAt(i))) + tracking;
        }
        return Math.max(0, w - tracking);
    }

    private static void legacyTracked(VDrawContext ctx, String text, int x, int y, int color, int tracking) {
        TextDrawer d = font();
        int cx = x;
        for (int i = 0; i < text.length(); i++) {
            String ch = String.valueOf(text.charAt(i));
            ctx.drawText(d, ch, cx, y, color, false);
            cx += d.getWidth(ch) + tracking;
        }
    }

    /**
     * 宽体拉丁：把字形横向拉开再画，宽度按放大后的实际像素算。
     * 界面字体本身没有宽度轴，靠这一步做出"宽、几何、大写"的观感。
     */
    public static int wideWidth(String text, float stretch) {
        return Math.round(textWidth(text) * stretch);
    }

    public static int trackedWideWidth(String text, int tracking, float stretch, boolean fontOptimize) {
        return Math.round(trackedWidth(text, tracking, fontOptimize) * stretch);
    }

    /** 眉标与字标：宽体 + 字距一起上，拉宽的英文才是这套界面的辨识度。 */
    public static void trackedWide(
            VDrawContext ctx, String text, int x, int y, int color, int tracking, float stretch, boolean fontOptimize) {
        ctx.getMatrices().pushMatrix();
        try {
            ctx.getMatrices().translate((float) x, 0.0F);
            ctx.getMatrices().scale(stretch, 1.0F);
            tracked(ctx, text, 0, y, color, tracking, fontOptimize);
        } finally {
            ctx.getMatrices().popMatrix();
        }
    }

    public static void wide(VDrawContext ctx, String text, int x, int y, int color, float stretch) {
        if (text == null || text.isEmpty()) {
            return;
        }
        ctx.getMatrices().pushMatrix();
        try {
            ctx.getMatrices().translate((float) x, 0.0F);
            ctx.getMatrices().scale(stretch, 1.0F);
            ctx.drawText(font(), text, 0, y, color, false);
        } finally {
            ctx.getMatrices().popMatrix();
        }
    }

    /** 把一段中文按像素宽折行；中英混排时按字符宽度逐个累加。 */
    public static List<String> wrap(String text, int maxWidth) {
        return UiText.wrap(text, maxWidth);
    }

    public static String ellipsis(String text, int maxWidth) {
        return UiText.ellipsis(text, maxWidth);
    }

    /** 按 tracked+wide 之后的实际屏幕宽度做省略。 */
    public static String ellipsisWide(
            String text, int maxWidth, int tracking, float stretch, boolean fontOptimize) {
        if (text == null) {
            return "";
        }
        if (drawnWideWidth(text, tracking, stretch, fontOptimize) <= maxWidth) {
            return text;
        }
        String dots = "...";
        int limit = maxWidth - drawnWideWidth(dots, tracking, stretch, fontOptimize);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            String next = sb.toString() + text.charAt(i);
            if (drawnWideWidth(next, tracking, stretch, fontOptimize) > limit) {
                break;
            }
            sb.append(text.charAt(i));
        }
        return sb + dots;
    }

    private static int drawnWideWidth(String text, int tracking, float stretch, boolean fontOptimize) {
        return Math.round(trackedWidth(text, tracking, fontOptimize) * stretch);
    }
}
