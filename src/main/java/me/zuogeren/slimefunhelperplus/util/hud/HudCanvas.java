package me.zuogeren.slimefunhelperplus.util.hud;

import java.util.Arrays;
import me.matl114.renderer.text.TextDrawer;
import me.matl114.versioned.api.VDrawContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3x2f;

/**
 * 独立 2D HUD 矢量绘制工具：基于原版 {@code GUI} 管线的亚像素浮点着色四边形批次与 1 物理像素硬件插值抗锯齿羽化，
 * 支持任意角度光滑斜线、折线、渐变面积曲线图、圆角矩形、切角矩形、圆/圆环/圆弧进度条、多边形与柔和投影。
 *
 * <p>零原生 GL 调用、零自定义着色器依赖，在 MC 26.1.2–26.4.1（含 OpenGL 与 Vulkan）表现完全一致；
 * 同一次绘制中的连续矢量图元自动合批提交，调用文字/矩阵/裁剪或 {@link #close()} 时自动按画家顺序刷出。
 */
public final class HudCanvas implements AutoCloseable {
    private static final float EPS = 1.0E-4F;
    private static final float MAX_MITER = 2.2F;

    private final GuiGraphicsExtractor graphics;
    @Nullable
    private final VDrawContext vdraw;
    private final float physicalPixel;

    private boolean antiAlias = true;

    private float[] coords = new float[256];
    private int[] colors = new int[128];
    private int quadCount = 0;
    private float minX = Float.POSITIVE_INFINITY;
    private float minY = Float.POSITIVE_INFINITY;
    private float maxX = Float.NEGATIVE_INFINITY;
    private float maxY = Float.NEGATIVE_INFINITY;

    private HudCanvas(GuiGraphicsExtractor graphics, @Nullable VDrawContext vdraw) {
        this.graphics = graphics;
        this.vdraw = vdraw;
        int guiScale = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
        this.physicalPixel = 1.0F / (float) guiScale;
    }

    /** 从宿主 {@link VDrawContext} 创建画布（适用于 {@code Render2D} 回调及各类插件界面）。 */
    public static HudCanvas of(VDrawContext vdraw) {
        // VDrawContext#pushMatrix 返回底层 GuiGraphicsExtractor，立即 pop 保持矩阵栈净变化为 0
        GuiGraphicsExtractor raw = vdraw.pushMatrix();
        vdraw.popMatrix();
        return new HudCanvas(raw, vdraw);
    }

    /** 直接从原版 {@link GuiGraphicsExtractor} 创建画布（适用于原版 Hud / Screen Mixin）。 */
    public static HudCanvas of(GuiGraphicsExtractor graphics) {
        return new HudCanvas(graphics, null);
    }

    /** 当前 GUI 坐标系下 1 个物理屏幕像素对应的逻辑宽度。 */
    public float physicalPixel() {
        return this.physicalPixel;
    }

    public HudCanvas setAntiAlias(boolean enabled) {
        this.antiAlias = enabled;
        return this;
    }

    public boolean isAntiAlias() {
        return this.antiAlias;
    }

    private float aaWidth() {
        return this.antiAlias ? this.physicalPixel : 0.0F;
    }

    // ==================== 基础矩形与渐变 ====================

    public HudCanvas fillRect(float x, float y, float w, float h, int color) {
        if (w <= 0.0F || h <= 0.0F || isInvisible(color)) {
            return this;
        }
        emitQuad(x, y, color, x, y + h, color, x + w, y + h, color, x + w, y, color);
        return this;
    }

    public HudCanvas fillGradientV(float x, float y, float w, float h, int topColor, int bottomColor) {
        if (w <= 0.0F || h <= 0.0F || (isInvisible(topColor) && isInvisible(bottomColor))) {
            return this;
        }
        emitQuad(x, y, topColor, x, y + h, bottomColor, x + w, y + h, bottomColor, x + w, y, topColor);
        return this;
    }

    public HudCanvas fillGradientH(float x, float y, float w, float h, int leftColor, int rightColor) {
        if (w <= 0.0F || h <= 0.0F || (isInvisible(leftColor) && isInvisible(rightColor))) {
            return this;
        }
        emitQuad(x, y, leftColor, x, y + h, leftColor, x + w, y + h, rightColor, x + w, y, rightColor);
        return this;
    }

    public HudCanvas fillGradient4(
            float x, float y, float w, float h, int topLeft, int topRight, int bottomRight, int bottomLeft) {
        if (w <= 0.0F || h <= 0.0F) {
            return this;
        }
        emitQuad(x, y, topLeft, x, y + h, bottomLeft, x + w, y + h, bottomRight, x + w, y, topRight);
        return this;
    }

    public HudCanvas strokeRect(float x, float y, float w, float h, float thickness, int color) {
        if (w <= 0.0F || h <= 0.0F || thickness <= 0.0F || isInvisible(color)) {
            return this;
        }
        float t = Math.min(thickness, Math.min(w, h) * 0.5F);
        fillRect(x, y, w, t, color);
        fillRect(x, y + h - t, w, t, color);
        fillRect(x, y + t, t, Math.max(0.0F, h - 2.0F * t), color);
        fillRect(x + w - t, y + t, t, Math.max(0.0F, h - 2.0F * t), color);
        return this;
    }

    // ==================== 光滑抗锯齿斜线与虚线 ====================

    public HudCanvas line(float x1, float y1, float x2, float y2, float thickness, int color) {
        return line(x1, y1, x2, y2, thickness, color, color);
    }

    /** 绘制任意角度的抗锯齿线段，支持亚像素线宽与起止双色渐变。 */
    public HudCanvas line(float x1, float y1, float x2, float y2, float thickness, int color1, int color2) {
        if (thickness <= 0.0F || (isInvisible(color1) && isInvisible(color2))) {
            return this;
        }
        float dx = x2 - x1;
        float dy = y2 - y1;
        float len = (float) Math.hypot(dx, dy);
        if (len < EPS) {
            return fillCircle(x1, y1, thickness * 0.5F, color1);
        }
        float nx = -dy / len;
        float ny = dx / len;
        float aa = aaWidth();

        if (aa <= 0.0F) {
            float hw = thickness * 0.5F;
            emitQuad(
                    x1 - nx * hw, y1 - ny * hw, color1,
                    x1 + nx * hw, y1 + ny * hw, color1,
                    x2 + nx * hw, y2 + ny * hw, color2,
                    x2 - nx * hw, y2 - ny * hw, color2);
            return this;
        }

        if (thickness > aa) {
            float hw = (thickness - aa) * 0.5F;
            float ow = hw + aa;
            int t1 = transparent(color1);
            int t2 = transparent(color2);
            // 核心实线带
            emitQuad(
                    x1 - nx * hw, y1 - ny * hw, color1,
                    x1 + nx * hw, y1 + ny * hw, color1,
                    x2 + nx * hw, y2 + ny * hw, color2,
                    x2 - nx * hw, y2 - ny * hw, color2);
            // 两侧各 1 物理像素羽化带（alpha 线性衰减至 0）
            emitQuad(
                    x1 - nx * ow, y1 - ny * ow, t1,
                    x1 - nx * hw, y1 - ny * hw, color1,
                    x2 - nx * hw, y2 - ny * hw, color2,
                    x2 - nx * ow, y2 - ny * ow, t2);
            emitQuad(
                    x1 + nx * hw, y1 + ny * hw, color1,
                    x1 + nx * ow, y1 + ny * ow, t1,
                    x2 + nx * ow, y2 + ny * ow, t2,
                    x2 + nx * hw, y2 + ny * hw, color2);
        } else {
            // 超细发丝线（小于 1 物理像素）：按比例降低中心不透明度并向两侧羽化
            float alphaScale = thickness / aa;
            int c1 = scaleAlpha(color1, alphaScale);
            int c2 = scaleAlpha(color2, alphaScale);
            int t1 = transparent(color1);
            int t2 = transparent(color2);
            emitQuad(
                    x1 - nx * aa, y1 - ny * aa, t1,
                    x1, y1, c1,
                    x2, y2, c2,
                    x2 - nx * aa, y2 - ny * aa, t2);
            emitQuad(
                    x1, y1, c1,
                    x1 + nx * aa, y1 + ny * aa, t1,
                    x2 + nx * aa, y2 + ny * aa, t2,
                    x2, y2, c2);
        }
        return this;
    }

    /** 绘制任意角度的抗锯齿虚线。 */
    public HudCanvas dashedLine(
            float x1, float y1, float x2, float y2, float thickness, float dashLen, float gapLen, int color) {
        if (thickness <= 0.0F || dashLen <= 0.0F || isInvisible(color)) {
            return this;
        }
        float dx = x2 - x1;
        float dy = y2 - y1;
        float total = (float) Math.hypot(dx, dy);
        if (total < EPS) {
            return this;
        }
        float ux = dx / total;
        float uy = dy / total;
        float step = dashLen + Math.max(0.0F, gapLen);
        for (float d = 0.0F; d < total; d += step) {
            float end = Math.min(total, d + dashLen);
            line(x1 + ux * d, y1 + uy * d, x1 + ux * end, y1 + uy * end, thickness, color);
        }
        return this;
    }

    /** 绘制抗锯齿虚线矩形框（四条边单批次合批提交）。 */
    public HudCanvas dashedRect(
            float x, float y, float w, float h, float thickness, float dashLen, float gapLen, int color) {
        if (w <= 0.0F || h <= 0.0F || thickness <= 0.0F || dashLen <= 0.0F || isInvisible(color)) {
            return this;
        }
        float half = thickness * 0.5F;
        float x0 = x + half;
        float y0 = y + half;
        float x1 = x + w - half;
        float y1 = y + h - half;
        if (x1 <= x0 || y1 <= y0) {
            return strokeRect(x, y, w, h, thickness, color);
        }
        dashedLine(x0, y0, x1, y0, thickness, dashLen, gapLen, color);
        dashedLine(x0, y1, x1, y1, thickness, dashLen, gapLen, color);
        dashedLine(x0, y0, x0, y1, thickness, dashLen, gapLen, color);
        dashedLine(x1, y0, x1, y1, thickness, dashLen, gapLen, color);
        return this;
    }

    // ==================== 光滑折线与渐变面积曲线图 ====================

    public HudCanvas polyline(float[] xs, float[] ys, int count, float thickness, int color) {
        if (count < 2 || thickness <= 0.0F || isInvisible(color)) {
            return this;
        }
        int[] solid = new int[count];
        Arrays.fill(solid, color);
        return strokePath(xs, ys, solid, count, thickness, false);
    }

    /** 绘制按点变色的光滑抗锯齿折线（带斜接限幅接头，无断点无尖刺）。 */
    public HudCanvas polyline(float[] xs, float[] ys, int[] pointColors, int count, float thickness) {
        if (count < 2 || thickness <= 0.0F) {
            return this;
        }
        return strokePath(xs, ys, pointColors, count, thickness, false);
    }

    /** 绘制曲线下方单色渐变填充区域（真实斜边梯形，无像素阶梯）。 */
    public HudCanvas fillAreaChart(
            float[] xs, float[] ys, int count, float baselineY, int topColor, int bottomColor) {
        if (count < 2 || (isInvisible(topColor) && isInvisible(bottomColor))) {
            return this;
        }
        for (int i = 0; i < count - 1; i++) {
            emitQuad(
                    xs[i], ys[i], topColor,
                    xs[i], baselineY, bottomColor,
                    xs[i + 1], baselineY, bottomColor,
                    xs[i + 1], ys[i + 1], topColor);
        }
        return this;
    }

    /** 绘制曲线下方按点变色的光滑渐变填充区域。 */
    public HudCanvas fillAreaChart(
            float[] xs, float[] ys, int[] topColors, int[] bottomColors, int count, float baselineY) {
        if (count < 2) {
            return this;
        }
        for (int i = 0; i < count - 1; i++) {
            emitQuad(
                    xs[i], ys[i], topColors[i],
                    xs[i], baselineY, bottomColors[i],
                    xs[i + 1], baselineY, bottomColors[i + 1],
                    xs[i + 1], ys[i + 1], topColors[i + 1]);
        }
        return this;
    }

    // ==================== 光滑圆角矩形与切角矩形 ====================

    public HudCanvas fillRoundedRect(float x, float y, float w, float h, float radius, int color) {
        return fillRoundedRect(x, y, w, h, radius, radius, radius, radius, color);
    }

    public HudCanvas fillRoundedRect(
            float x, float y, float w, float h, float rTL, float rTR, float rBR, float rBL, int color) {
        if (w <= 0.0F || h <= 0.0F || isInvisible(color)) {
            return this;
        }
        float maxR = Math.min(w, h) * 0.5F;
        rTL = clampRadius(rTL, maxR);
        rTR = clampRadius(rTR, maxR);
        rBR = clampRadius(rBR, maxR);
        rBL = clampRadius(rBL, maxR);
        if (rTL <= EPS && rTR <= EPS && rBR <= EPS && rBL <= EPS) {
            return fillRect(x, y, w, h, color);
        }
        PathScratch path = buildRoundedRectPath(x, y, w, h, rTL, rTR, rBR, rBL);
        return fillConvexPolygon(path.xs, path.ys, path.count, color);
    }

    /** 绘制带纵向平滑渐变与外缘抗锯齿的圆角矩形。 */
    public HudCanvas fillRoundedGradientV(
            float x, float y, float w, float h, float radius, int topColor, int bottomColor) {
        return fillRoundedGradientV(x, y, w, h, radius, radius, radius, radius, topColor, bottomColor);
    }

    /** 绘制四角独立圆角半径的纵向平滑渐变圆角矩形。 */
    public HudCanvas fillRoundedGradientV(
            float x,
            float y,
            float w,
            float h,
            float rTL,
            float rTR,
            float rBR,
            float rBL,
            int topColor,
            int bottomColor) {
        if (w <= 0.0F || h <= 0.0F || (isInvisible(topColor) && isInvisible(bottomColor))) {
            return this;
        }
        if (topColor == bottomColor) {
            return fillRoundedRect(x, y, w, h, rTL, rTR, rBR, rBL, topColor);
        }
        float maxR = Math.min(w, h) * 0.5F;
        rTL = clampRadius(rTL, maxR);
        rTR = clampRadius(rTR, maxR);
        rBR = clampRadius(rBR, maxR);
        rBL = clampRadius(rBL, maxR);
        if (rTL <= EPS && rTR <= EPS && rBR <= EPS && rBL <= EPS) {
            return fillGradientV(x, y, w, h, topColor, bottomColor);
        }
        PathScratch path = buildRoundedRectPath(x, y, w, h, rTL, rTR, rBR, rBL);
        return fillConvexPolygonGradientV(path.xs, path.ys, path.count, y, y + h, topColor, bottomColor);
    }

    public HudCanvas strokeRoundedRect(float x, float y, float w, float h, float radius, float thickness, int color) {
        return strokeRoundedRect(x, y, w, h, radius, radius, radius, radius, thickness, color);
    }

    public HudCanvas strokeRoundedRect(
            float x,
            float y,
            float w,
            float h,
            float rTL,
            float rTR,
            float rBR,
            float rBL,
            float thickness,
            int color) {
        if (w <= 0.0F || h <= 0.0F || thickness <= 0.0F || isInvisible(color)) {
            return this;
        }
        float inset = thickness * 0.5F;
        float iw = w - thickness;
        float ih = h - thickness;
        if (iw <= EPS || ih <= EPS) {
            return fillRoundedRect(x, y, w, h, rTL, rTR, rBR, rBL, color);
        }
        float maxR = Math.min(iw, ih) * 0.5F;
        PathScratch path = buildRoundedRectPath(
                x + inset,
                y + inset,
                iw,
                ih,
                clampRadius(rTL - inset, maxR),
                clampRadius(rTR - inset, maxR),
                clampRadius(rBR - inset, maxR),
                clampRadius(rBL - inset, maxR));
        int[] col = new int[path.count];
        Arrays.fill(col, color);
        return strokePath(path.xs, path.ys, col, path.count, thickness, true);
    }

    /** 绘制真正斜边抗锯齿的切角矩形（四角可分别指定切角尺寸）。 */
    public HudCanvas fillChamferRect(
            float x, float y, float w, float h, float cutTL, float cutTR, float cutBR, float cutBL, int color) {
        if (w <= 0.0F || h <= 0.0F || isInvisible(color)) {
            return this;
        }
        PathScratch path = buildChamferRectPath(x, y, w, h, cutTL, cutTR, cutBR, cutBL);
        return fillConvexPolygon(path.xs, path.ys, path.count, color);
    }

    /** 绘制带纵向平滑渐变与外缘抗锯齿的切角矩形。 */
    public HudCanvas fillChamferGradientV(
            float x,
            float y,
            float w,
            float h,
            float cutTL,
            float cutTR,
            float cutBR,
            float cutBL,
            int topColor,
            int bottomColor) {
        if (w <= 0.0F || h <= 0.0F || (isInvisible(topColor) && isInvisible(bottomColor))) {
            return this;
        }
        if (topColor == bottomColor) {
            return fillChamferRect(x, y, w, h, cutTL, cutTR, cutBR, cutBL, topColor);
        }
        PathScratch path = buildChamferRectPath(x, y, w, h, cutTL, cutTR, cutBR, cutBL);
        return fillConvexPolygonGradientV(path.xs, path.ys, path.count, y, y + h, topColor, bottomColor);
    }

    /** 绘制沿切角轮廓向外柔和扩散透明衰减的阴影。 */
    public HudCanvas dropShadowChamfer(
            float x,
            float y,
            float w,
            float h,
            float cutTL,
            float cutTR,
            float cutBR,
            float cutBL,
            float spread,
            int shadowColor) {
        if (w <= 0.0F || h <= 0.0F || spread <= 0.0F || isInvisible(shadowColor)) {
            return this;
        }
        PathScratch path = buildChamferRectPath(x, y, w, h, cutTL, cutTR, cutBR, cutBL);
        int n = path.count;
        if (n < 3) {
            return this;
        }
        float[] px = path.xs;
        float[] py = path.ys;
        float area2 = 0.0F;
        for (int i = 0; i < n; i++) {
            int next = (i + 1) % n;
            area2 += px[i] * py[next] - px[next] * py[i];
        }
        if (Math.abs(area2) < EPS) {
            return this;
        }
        float outSign = area2 > 0.0F ? 1.0F : -1.0F;
        float[] enx = new float[n];
        float[] eny = new float[n];
        for (int i = 0; i < n; i++) {
            int next = (i + 1) % n;
            float dx = px[next] - px[i];
            float dy = py[next] - py[i];
            float len = (float) Math.hypot(dx, dy);
            if (len < EPS) {
                enx[i] = 0.0F;
                eny[i] = 0.0F;
            } else {
                enx[i] = (dy / len) * outSign;
                eny[i] = (-dx / len) * outSign;
            }
        }
        float[] ox = new float[n];
        float[] oy = new float[n];
        for (int i = 0; i < n; i++) {
            int prev = (i + n - 1) % n;
            float mx = enx[prev] + enx[i];
            float my = eny[prev] + eny[i];
            float denom = mx * enx[i] + my * eny[i];
            float vx;
            float vy;
            if (denom > 0.25F) {
                vx = mx / denom;
                vy = my / denom;
                float mLen = (float) Math.hypot(vx, vy);
                if (mLen > 1.45F) {
                    float s = 1.45F / mLen;
                    vx *= s;
                    vy *= s;
                }
            } else {
                vx = enx[i];
                vy = eny[i];
            }
            ox[i] = px[i] + vx * spread;
            oy[i] = py[i] + vy * spread;
        }
        int edge = transparent(shadowColor);
        for (int i = 0; i < n; i++) {
            int next = (i + 1) % n;
            emitQuad(
                    px[i], py[i], shadowColor,
                    ox[i], oy[i], edge,
                    ox[next], oy[next], edge,
                    px[next], py[next], shadowColor);
        }
        return this;
    }

    /** 绘制真正斜边抗锯齿的切角矩形描边。 */
    public HudCanvas strokeChamferRect(
            float x,
            float y,
            float w,
            float h,
            float cutTL,
            float cutTR,
            float cutBR,
            float cutBL,
            float thickness,
            int color) {
        if (w <= 0.0F || h <= 0.0F || thickness <= 0.0F || isInvisible(color)) {
            return this;
        }
        float inset = thickness * 0.5F;
        float iw = w - thickness;
        float ih = h - thickness;
        if (iw <= EPS || ih <= EPS) {
            return fillChamferRect(x, y, w, h, cutTL, cutTR, cutBR, cutBL, color);
        }
        PathScratch path = buildChamferRectPath(
                x + inset,
                y + inset,
                iw,
                ih,
                Math.max(0.0F, cutTL - inset * 0.6F),
                Math.max(0.0F, cutTR - inset * 0.6F),
                Math.max(0.0F, cutBR - inset * 0.6F),
                Math.max(0.0F, cutBL - inset * 0.6F));
        int[] col = new int[path.count];
        Arrays.fill(col, color);
        return strokePath(path.xs, path.ys, col, path.count, thickness, true);
    }

    /** 绘制柔和外扩散投影（边缘线性透明衰减至 0）。 */
    public HudCanvas dropShadow(float x, float y, float w, float h, float radius, float spread, int shadowColor) {
        if (w <= 0.0F || h <= 0.0F || spread <= 0.0F || isInvisible(shadowColor)) {
            return this;
        }
        float maxR = Math.min(w, h) * 0.5F;
        float r = clampRadius(radius, maxR);
        int segs = cornerSegments(r + spread);
        int count = (segs + 1) * 4;
        float[] ix = new float[count];
        float[] iy = new float[count];
        float[] ox = new float[count];
        float[] oy = new float[count];
        int idx = 0;
        idx = fillCornerArcPair(ix, iy, ox, oy, idx, x + r, y + r, r, r + spread, 180.0D, 270.0D, segs);
        idx = fillCornerArcPair(ix, iy, ox, oy, idx, x + w - r, y + r, r, r + spread, 270.0D, 360.0D, segs);
        idx = fillCornerArcPair(ix, iy, ox, oy, idx, x + w - r, y + h - r, r, r + spread, 0.0D, 90.0D, segs);
        idx = fillCornerArcPair(ix, iy, ox, oy, idx, x + r, y + h - r, r, r + spread, 90.0D, 180.0D, segs);
        int edge = transparent(shadowColor);
        for (int i = 0; i < idx; i++) {
            int next = (i + 1) % idx;
            emitQuad(
                    ix[i], iy[i], shadowColor,
                    ox[i], oy[i], edge,
                    ox[next], oy[next], edge,
                    ix[next], iy[next], shadowColor);
        }
        return this;
    }

    private static int fillCornerArcPair(
            float[] ix,
            float[] iy,
            float[] ox,
            float[] oy,
            int offset,
            float cx,
            float cy,
            float innerR,
            float outerR,
            double startDeg,
            double endDeg,
            int segs) {
        double startRad = Math.toRadians(startDeg);
        double endRad = Math.toRadians(endDeg);
        for (int i = 0; i <= segs; i++) {
            double ang = segs == 0 ? startRad : startRad + (endRad - startRad) * i / segs;
            float cos = (float) Math.cos(ang);
            float sin = (float) Math.sin(ang);
            ix[offset] = cx + cos * innerR;
            iy[offset] = cy + sin * innerR;
            ox[offset] = cx + cos * outerR;
            oy[offset] = cy + sin * outerR;
            offset++;
        }
        return offset;
    }

    // ==================== 光滑圆形、圆环、圆弧与扇形 ====================

    public HudCanvas fillCircle(float cx, float cy, float radius, int color) {
        if (radius <= 0.0F || isInvisible(color)) {
            return this;
        }
        int segs = circleSegments(radius);
        float[] xs = new float[segs];
        float[] ys = new float[segs];
        double step = (Math.PI * 2.0D) / segs;
        for (int i = 0; i < segs; i++) {
            double ang = i * step;
            xs[i] = cx + (float) Math.cos(ang) * radius;
            ys[i] = cy + (float) Math.sin(ang) * radius;
        }
        return fillConvexPolygon(xs, ys, segs, color);
    }

    public HudCanvas strokeCircle(float cx, float cy, float radius, float thickness, int color) {
        if (radius <= 0.0F || thickness <= 0.0F || isInvisible(color)) {
            return this;
        }
        int segs = circleSegments(radius);
        float[] xs = new float[segs];
        float[] ys = new float[segs];
        int[] cols = new int[segs];
        double step = (Math.PI * 2.0D) / segs;
        for (int i = 0; i < segs; i++) {
            double ang = i * step;
            xs[i] = cx + (float) Math.cos(ang) * radius;
            ys[i] = cy + (float) Math.sin(ang) * radius;
            cols[i] = color;
        }
        return strokePath(xs, ys, cols, segs, thickness, true);
    }

    /** 绘制光滑圆弧或环形进度条（角度以 0° 为正右、顺时针递增，-90° 为正上方）。 */
    public HudCanvas strokeArc(
            float cx, float cy, float radius, float startAngleDeg, float sweepAngleDeg, float thickness, int color) {
        if (radius <= 0.0F || thickness <= 0.0F || Math.abs(sweepAngleDeg) < EPS || isInvisible(color)) {
            return this;
        }
        if (Math.abs(sweepAngleDeg) >= 359.9F) {
            return strokeCircle(cx, cy, radius, thickness, color);
        }
        int fullSegs = circleSegments(radius);
        int segs = Math.max(4, (int) Math.ceil(fullSegs * Math.abs(sweepAngleDeg) / 360.0F));
        float[] xs = new float[segs + 1];
        float[] ys = new float[segs + 1];
        int[] cols = new int[segs + 1];
        double startRad = Math.toRadians(startAngleDeg);
        double sweepRad = Math.toRadians(sweepAngleDeg);
        for (int i = 0; i <= segs; i++) {
            double ang = startRad + sweepRad * i / segs;
            xs[i] = cx + (float) Math.cos(ang) * radius;
            ys[i] = cy + (float) Math.sin(ang) * radius;
            cols[i] = color;
        }
        return strokePath(xs, ys, cols, segs + 1, thickness, false);
    }

    /** 绘制光滑实心扇形。 */
    public HudCanvas fillSector(
            float cx, float cy, float radius, float startAngleDeg, float sweepAngleDeg, int color) {
        if (radius <= 0.0F || Math.abs(sweepAngleDeg) < EPS || isInvisible(color)) {
            return this;
        }
        if (Math.abs(sweepAngleDeg) >= 359.9F) {
            return fillCircle(cx, cy, radius, color);
        }
        int fullSegs = circleSegments(radius);
        int segs = Math.max(4, (int) Math.ceil(fullSegs * Math.abs(sweepAngleDeg) / 360.0F));
        float aa = aaWidth();
        float innerR = Math.max(0.0F, radius - aa * 0.5F);
        float outerR = innerR + aa;
        int edge = transparent(color);
        double startRad = Math.toRadians(startAngleDeg);
        double sweepRad = Math.toRadians(sweepAngleDeg);

        float prevIx = cx + (float) Math.cos(startRad) * innerR;
        float prevIy = cy + (float) Math.sin(startRad) * innerR;
        float prevOx = cx + (float) Math.cos(startRad) * outerR;
        float prevOy = cy + (float) Math.sin(startRad) * outerR;

        for (int i = 1; i <= segs; i++) {
            double ang = startRad + sweepRad * i / segs;
            float cos = (float) Math.cos(ang);
            float sin = (float) Math.sin(ang);
            float curIx = cx + cos * innerR;
            float curIy = cy + sin * innerR;
            float curOx = cx + cos * outerR;
            float curOy = cy + sin * outerR;
            emitTriangle(cx, cy, color, prevIx, prevIy, color, curIx, curIy, color);
            if (aa > 0.0F) {
                emitQuad(prevIx, prevIy, color, prevOx, prevOy, edge, curOx, curOy, edge, curIx, curIy, color);
            }
            prevIx = curIx;
            prevIy = curIy;
            prevOx = curOx;
            prevOy = curOy;
        }
        return this;
    }

    /**
     * 绘制真矢量抗锯齿圆环扇区（内外弧与首尾径向斜边均带 1 物理像素羽化），适合轮盘与仪表盘分段。
     *
     * <p>角度约定与 {@link #strokeArc} 一致：0° 为正右、顺时针递增。
     */
    public HudCanvas fillAnnularSector(
            float cx,
            float cy,
            float innerR,
            float outerR,
            float startAngleDeg,
            float sweepAngleDeg,
            int color) {
        if (outerR <= 0.0F || outerR <= innerR + EPS || Math.abs(sweepAngleDeg) < EPS || isInvisible(color)) {
            return this;
        }
        if (innerR <= EPS) {
            return fillSector(cx, cy, outerR, startAngleDeg, sweepAngleDeg, color);
        }
        int fullSegs = circleSegments(outerR);
        int segs = Math.max(4, (int) Math.ceil(fullSegs * Math.abs(sweepAngleDeg) / 360.0F));
        float aa = aaWidth();
        float band = outerR - innerR;
        float halfAa = Math.min(aa * 0.5F, band * 0.25F);
        float inCore = innerR + halfAa;
        float outCore = outerR - halfAa;
        float inOuter = Math.max(0.0F, innerR - halfAa);
        float outOuter = outerR + halfAa;
        int edge = transparent(color);

        double startRad = Math.toRadians(startAngleDeg);
        double sweepRad = Math.toRadians(sweepAngleDeg);
        boolean closedRing = Math.abs(sweepAngleDeg) >= 359.9F;

        float prevCos = (float) Math.cos(startRad);
        float prevSin = (float) Math.sin(startRad);
        for (int i = 1; i <= segs; i++) {
            double ang = startRad + sweepRad * i / segs;
            float cos = (float) Math.cos(ang);
            float sin = (float) Math.sin(ang);
            // 核心实心扇环带
            emitQuad(
                    cx + prevCos * inCore, cy + prevSin * inCore, color,
                    cx + prevCos * outCore, cy + prevSin * outCore, color,
                    cx + cos * outCore, cy + sin * outCore, color,
                    cx + cos * inCore, cy + sin * inCore, color);
            if (aa > 0.0F) {
                // 外弧羽化带
                emitQuad(
                        cx + prevCos * outCore, cy + prevSin * outCore, color,
                        cx + prevCos * outOuter, cy + prevSin * outOuter, edge,
                        cx + cos * outOuter, cy + sin * outOuter, edge,
                        cx + cos * outCore, cy + sin * outCore, color);
                // 内弧羽化带
                emitQuad(
                        cx + prevCos * inOuter, cy + prevSin * inOuter, edge,
                        cx + prevCos * inCore, cy + prevSin * inCore, color,
                        cx + cos * inCore, cy + sin * inCore, color,
                        cx + cos * inOuter, cy + sin * inOuter, edge);
            }
            prevCos = cos;
            prevSin = sin;
        }
        // 非闭合扇环为首尾两条径向直边补 1 物理像素外侧抗锯齿羽化，消除斜边锯齿
        if (aa > 0.0F && !closedRing) {
            float sign = sweepAngleDeg > 0.0F ? 1.0F : -1.0F;
            emitRadialEdgeFeather(cx, cy, inCore, outCore, startRad, -sign, aa, color, edge);
            emitRadialEdgeFeather(cx, cy, inCore, outCore, startRad + sweepRad, sign, aa, color, edge);
        }
        return this;
    }

    private void emitRadialEdgeFeather(
            float cx,
            float cy,
            float r0,
            float r1,
            double rad,
            float tangentSign,
            float aa,
            int color,
            int edge) {
        float cos = (float) Math.cos(rad);
        float sin = (float) Math.sin(rad);
        float tx = -sin * tangentSign * aa;
        float ty = cos * tangentSign * aa;
        float x0 = cx + cos * r0;
        float y0 = cy + sin * r0;
        float x1 = cx + cos * r1;
        float y1 = cy + sin * r1;
        emitQuad(x0, y0, color, x1, y1, color, x1 + tx, y1 + ty, edge, x0 + tx, y0 + ty, edge);
    }

    // ==================== 任意三角形、四边形与凸多边形 ====================

    public HudCanvas fillQuad(
            float x0, float y0, int c0,
            float x1, float y1, int c1,
            float x2, float y2, int c2,
            float x3, float y3, int c3) {
        emitQuad(x0, y0, c0, x1, y1, c1, x2, y2, c2, x3, y3, c3);
        return this;
    }

    public HudCanvas fillTriangle(float x0, float y0, float x1, float y1, float x2, float y2, int color) {
        if (isInvisible(color)) {
            return this;
        }
        return fillConvexPolygon(new float[] {x0, x1, x2}, new float[] {y0, y1, y2}, 3, color);
    }

    public HudCanvas fillTriangle(
            float x0, float y0, int c0, float x1, float y1, int c1, float x2, float y2, int c2) {
        emitTriangle(x0, y0, c0, x1, y1, c1, x2, y2, c2);
        return this;
    }

    /** 绘制带 1 物理像素外缘抗锯齿的凸多边形。 */
    public HudCanvas fillConvexPolygon(float[] xs, float[] ys, int count, int color) {
        if (count < 3 || isInvisible(color)) {
            return this;
        }
        // 清理相邻重合点
        float[] px = new float[count];
        float[] py = new float[count];
        int n = 0;
        for (int i = 0; i < count; i++) {
            if (n > 0 && Math.hypot(xs[i] - px[n - 1], ys[i] - py[n - 1]) < EPS) {
                continue;
            }
            px[n] = xs[i];
            py[n] = ys[i];
            n++;
        }
        if (n >= 2 && Math.hypot(px[n - 1] - px[0], py[n - 1] - py[0]) < EPS) {
            n--;
        }
        if (n < 3) {
            return this;
        }

        // 计算有向面积以确定外法线方向（屏幕坐标系 +Y 向下：area > 0 表示顺时针，外法线为 (+dy, -dx)）
        float area2 = 0.0F;
        for (int i = 0; i < n; i++) {
            int next = (i + 1) % n;
            area2 += px[i] * py[next] - px[next] * py[i];
        }
        if (Math.abs(area2) < EPS) {
            return this;
        }
        float outSign = area2 > 0.0F ? 1.0F : -1.0F;
        float aa = aaWidth();

        if (aa <= 0.0F) {
            emitPolygonFan(px, py, n, color);
            return this;
        }

        float[] enx = new float[n];
        float[] eny = new float[n];
        for (int i = 0; i < n; i++) {
            int next = (i + 1) % n;
            float dx = px[next] - px[i];
            float dy = py[next] - py[i];
            float len = (float) Math.hypot(dx, dy);
            if (len < EPS) {
                enx[i] = 0.0F;
                eny[i] = 0.0F;
            } else {
                enx[i] = (dy / len) * outSign;
                eny[i] = (-dx / len) * outSign;
            }
        }

        // 限制极小多边形的内缩量，防止内核顶点翻转
        float halfAa = aa * 0.5F;
        float minEdge = Float.POSITIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            int next = (i + 1) % n;
            float len = (float) Math.hypot(px[next] - px[i], py[next] - py[i]);
            if (len > EPS && len < minEdge) {
                minEdge = len;
            }
        }
        float inset = Math.min(halfAa, minEdge * 0.25F);
        float outset = aa - inset;

        float[] ix = new float[n];
        float[] iy = new float[n];
        float[] ox = new float[n];
        float[] oy = new float[n];
        for (int i = 0; i < n; i++) {
            int prev = (i + n - 1) % n;
            float nx0 = enx[prev];
            float ny0 = eny[prev];
            float nx1 = enx[i];
            float ny1 = eny[i];
            float mx = nx0 + nx1;
            float my = ny0 + ny1;
            float denom = mx * nx1 + my * ny1;
            float vx;
            float vy;
            if (denom > 0.25F) {
                vx = mx / denom;
                vy = my / denom;
                float mLen = (float) Math.hypot(vx, vy);
                if (mLen > MAX_MITER) {
                    float s = MAX_MITER / mLen;
                    vx *= s;
                    vy *= s;
                }
            } else {
                float mLen = (float) Math.hypot(mx, my);
                if (mLen > EPS) {
                    vx = mx / mLen;
                    vy = my / mLen;
                } else {
                    vx = nx1;
                    vy = ny1;
                }
            }
            ix[i] = px[i] - vx * inset;
            iy[i] = py[i] - vy * inset;
            ox[i] = px[i] + vx * outset;
            oy[i] = py[i] + vy * outset;
        }

        emitPolygonFan(ix, iy, n, color);
        int edge = transparent(color);
        for (int i = 0; i < n; i++) {
            int next = (i + 1) % n;
            emitQuad(
                    ix[i], iy[i], color,
                    ox[i], oy[i], edge,
                    ox[next], oy[next], edge,
                    ix[next], iy[next], color);
        }
        return this;
    }

    // ==================== 文字、裁剪与矩阵辅助 ====================

    /** 测量文本像素宽度（自动优先使用宿主自定义字体）。 */
    public int textWidth(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        if (this.vdraw != null) {
            return this.vdraw.getTextDrawer().getWidth(text);
        }
        return Minecraft.getInstance().font.width(text);
    }

    /** 绘制左对齐文字（先自动刷出当前矢量批次，保证文字叠加在底板上方）。 */
    public HudCanvas text(String text, float x, float y, int color, boolean shadow) {
        if (text == null || text.isEmpty() || isInvisible(color)) {
            return this;
        }
        flush();
        int ix = Math.round(x);
        int iy = Math.round(y);
        if (this.vdraw != null) {
            TextDrawer drawer = this.vdraw.getTextDrawer();
            this.vdraw.drawText(drawer, text, ix, iy, color, shadow);
        } else {
            this.graphics.text(Minecraft.getInstance().font, text, ix, iy, color, shadow);
        }
        return this;
    }

    public HudCanvas textRight(String text, float rightX, float y, int color, boolean shadow) {
        return text(text, rightX - textWidth(text), y, color, shadow);
    }

    public HudCanvas textCenter(String text, float centerX, float y, int color, boolean shadow) {
        return text(text, centerX - textWidth(text) * 0.5F, y, color, shadow);
    }

    public HudCanvas pushMatrix() {
        flush();
        this.graphics.pose().pushMatrix();
        return this;
    }

    public HudCanvas popMatrix() {
        flush();
        this.graphics.pose().popMatrix();
        return this;
    }

    public HudCanvas translate(float dx, float dy) {
        flush();
        this.graphics.pose().translate(dx, dy);
        return this;
    }

    public HudCanvas scale(float sx, float sy) {
        flush();
        this.graphics.pose().scale(sx, sy);
        return this;
    }

    public HudCanvas enableScissor(int x1, int y1, int x2, int y2) {
        flush();
        this.graphics.enableScissor(x1, y1, x2, y2);
        return this;
    }

    public HudCanvas disableScissor() {
        flush();
        this.graphics.disableScissor();
        return this;
    }

    /** 将当前累计的全部矢量四边形作为一个批次提交到原版 {@code GuiRenderState}。 */
    public HudCanvas flush() {
        if (this.quadCount <= 0) {
            return this;
        }
        if (this.graphics instanceof HudGraphicsAccess access) {
            float[] coordSnap = Arrays.copyOf(this.coords, this.quadCount << 3);
            int[] colorSnap = Arrays.copyOf(this.colors, this.quadCount << 2);
            ScreenRectangle scissor = access.sfhplus$peekScissor();
            HudQuadBatchRenderState state = new HudQuadBatchRenderState(
                    new Matrix3x2f(this.graphics.pose()),
                    coordSnap,
                    colorSnap,
                    this.quadCount,
                    this.minX,
                    this.minY,
                    this.maxX,
                    this.maxY,
                    scissor);
            access.sfhplus$submitGuiElement(state);
        }
        this.quadCount = 0;
        this.minX = Float.POSITIVE_INFINITY;
        this.minY = Float.POSITIVE_INFINITY;
        this.maxX = Float.NEGATIVE_INFINITY;
        this.maxY = Float.NEGATIVE_INFINITY;
        return this;
    }

    @Override
    public void close() {
        flush();
    }

    // ==================== 内部路径与顶点构建 ====================

    private HudCanvas strokePath(
            float[] rawXs, float[] rawYs, int[] rawCols, int rawCount, float thickness, boolean closed) {
        float[] px = new float[rawCount];
        float[] py = new float[rawCount];
        int[] pc = new int[rawCount];
        int n = 0;
        for (int i = 0; i < rawCount; i++) {
            if (n > 0 && Math.hypot(rawXs[i] - px[n - 1], rawYs[i] - py[n - 1]) < EPS) {
                continue;
            }
            px[n] = rawXs[i];
            py[n] = rawYs[i];
            pc[n] = rawCols[i];
            n++;
        }
        if (closed && n >= 2 && Math.hypot(px[n - 1] - px[0], py[n - 1] - py[0]) < EPS) {
            n--;
        }
        if (n < 2 || (closed && n < 3)) {
            if (n == 2) {
                return line(px[0], py[0], px[1], py[1], thickness, pc[0], pc[1]);
            }
            return this;
        }

        int segCount = closed ? n : n - 1;
        float[] snx = new float[segCount];
        float[] sny = new float[segCount];
        for (int i = 0; i < segCount; i++) {
            int next = (i + 1) % n;
            float dx = px[next] - px[i];
            float dy = py[next] - py[i];
            float len = (float) Math.hypot(dx, dy);
            if (len < EPS) {
                snx[i] = 0.0F;
                sny[i] = 0.0F;
            } else {
                snx[i] = -dy / len;
                sny[i] = dx / len;
            }
        }

        // 每个顶点的斜接法向量（限幅防尖角飞刺）
        float[] mnx = new float[n];
        float[] mny = new float[n];
        for (int i = 0; i < n; i++) {
            if (!closed && i == 0) {
                mnx[i] = snx[0];
                mny[i] = sny[0];
            } else if (!closed && i == n - 1) {
                mnx[i] = snx[segCount - 1];
                mny[i] = sny[segCount - 1];
            } else {
                int prevSeg = (i + segCount - 1) % segCount;
                int nextSeg = i % segCount;
                float nx0 = snx[prevSeg];
                float ny0 = sny[prevSeg];
                float nx1 = snx[nextSeg];
                float ny1 = sny[nextSeg];
                float mx = nx0 + nx1;
                float my = ny0 + ny1;
                float denom = mx * nx1 + my * ny1;
                if (denom > 0.25F) {
                    float vx = mx / denom;
                    float vy = my / denom;
                    float mLen = (float) Math.hypot(vx, vy);
                    if (mLen > MAX_MITER) {
                        float s = MAX_MITER / mLen;
                        vx *= s;
                        vy *= s;
                    }
                    mnx[i] = vx;
                    mny[i] = vy;
                } else {
                    float mLen = (float) Math.hypot(mx, my);
                    if (mLen > EPS) {
                        mnx[i] = mx / mLen;
                        mny[i] = my / mLen;
                    } else {
                        mnx[i] = nx1;
                        mny[i] = ny1;
                    }
                }
            }
        }

        float aa = aaWidth();
        if (aa <= 0.0F) {
            float hw = thickness * 0.5F;
            for (int i = 0; i < segCount; i++) {
                int j = (i + 1) % n;
                emitQuad(
                        px[i] - mnx[i] * hw, py[i] - mny[i] * hw, pc[i],
                        px[i] + mnx[i] * hw, py[i] + mny[i] * hw, pc[i],
                        px[j] + mnx[j] * hw, py[j] + mny[j] * hw, pc[j],
                        px[j] - mnx[j] * hw, py[j] - mny[j] * hw, pc[j]);
            }
            return this;
        }

        if (thickness > aa) {
            float hw = (thickness - aa) * 0.5F;
            float ow = hw + aa;
            for (int i = 0; i < segCount; i++) {
                int j = (i + 1) % n;
                int c0 = pc[i];
                int c1 = pc[j];
                int t0 = transparent(c0);
                int t1 = transparent(c1);
                float ilx0 = px[i] - mnx[i] * hw;
                float ily0 = py[i] - mny[i] * hw;
                float irx0 = px[i] + mnx[i] * hw;
                float iry0 = py[i] + mny[i] * hw;
                float ilx1 = px[j] - mnx[j] * hw;
                float ily1 = py[j] - mny[j] * hw;
                float irx1 = px[j] + mnx[j] * hw;
                float iry1 = py[j] + mny[j] * hw;

                float olx0 = px[i] - mnx[i] * ow;
                float oly0 = py[i] - mny[i] * ow;
                float orx0 = px[i] + mnx[i] * ow;
                float ory0 = py[i] + mny[i] * ow;
                float olx1 = px[j] - mnx[j] * ow;
                float oly1 = py[j] - mny[j] * ow;
                float orx1 = px[j] + mnx[j] * ow;
                float ory1 = py[j] + mny[j] * ow;

                emitQuad(ilx0, ily0, c0, irx0, iry0, c0, irx1, iry1, c1, ilx1, ily1, c1);
                emitQuad(olx0, oly0, t0, ilx0, ily0, c0, ilx1, ily1, c1, olx1, oly1, t1);
                emitQuad(irx0, iry0, c0, orx0, ory0, t0, orx1, ory1, t1, irx1, iry1, c1);
            }
        } else {
            float alphaScale = thickness / aa;
            for (int i = 0; i < segCount; i++) {
                int j = (i + 1) % n;
                int c0 = scaleAlpha(pc[i], alphaScale);
                int c1 = scaleAlpha(pc[j], alphaScale);
                int t0 = transparent(pc[i]);
                int t1 = transparent(pc[j]);
                emitQuad(
                        px[i] - mnx[i] * aa, py[i] - mny[i] * aa, t0,
                        px[i], py[i], c0,
                        px[j], py[j], c1,
                        px[j] - mnx[j] * aa, py[j] - mny[j] * aa, t1);
                emitQuad(
                        px[i], py[i], c0,
                        px[i] + mnx[i] * aa, py[i] + mny[i] * aa, t0,
                        px[j] + mnx[j] * aa, py[j] + mny[j] * aa, t1,
                        px[j], py[j], c1);
            }
        }
        return this;
    }

    private void emitPolygonFan(float[] xs, float[] ys, int n, int color) {
        int i = 1;
        while (i + 2 < n) {
            emitQuad(
                    xs[0], ys[0], color,
                    xs[i], ys[i], color,
                    xs[i + 1], ys[i + 1], color,
                    xs[i + 2], ys[i + 2], color);
            i += 2;
        }
        if (i + 1 < n) {
            emitTriangle(xs[0], ys[0], color, xs[i], ys[i], color, xs[i + 1], ys[i + 1], color);
        }
    }

    private HudCanvas fillConvexPolygonGradientV(
            float[] xs, float[] ys, int count, float minY, float maxY, int topColor, int bottomColor) {
        if (count < 3) {
            return this;
        }
        float[] px = new float[count];
        float[] py = new float[count];
        int n = 0;
        for (int i = 0; i < count; i++) {
            if (n > 0 && Math.hypot(xs[i] - px[n - 1], ys[i] - py[n - 1]) < EPS) {
                continue;
            }
            px[n] = xs[i];
            py[n] = ys[i];
            n++;
        }
        if (n >= 2 && Math.hypot(px[n - 1] - px[0], py[n - 1] - py[0]) < EPS) {
            n--;
        }
        if (n < 3) {
            return this;
        }
        float span = Math.max(EPS, maxY - minY);
        float area2 = 0.0F;
        for (int i = 0; i < n; i++) {
            int next = (i + 1) % n;
            area2 += px[i] * py[next] - px[next] * py[i];
        }
        if (Math.abs(area2) < EPS) {
            return this;
        }
        float outSign = area2 > 0.0F ? 1.0F : -1.0F;
        float aa = aaWidth();

        if (aa <= 0.0F) {
            int[] cols = new int[n];
            for (int i = 0; i < n; i++) {
                cols[i] = lerpColor(topColor, bottomColor, (py[i] - minY) / span);
            }
            emitPolygonFanColored(px, py, cols, n);
            return this;
        }

        float[] enx = new float[n];
        float[] eny = new float[n];
        float minEdge = Float.POSITIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            int next = (i + 1) % n;
            float dx = px[next] - px[i];
            float dy = py[next] - py[i];
            float len = (float) Math.hypot(dx, dy);
            if (len < EPS) {
                enx[i] = 0.0F;
                eny[i] = 0.0F;
            } else {
                enx[i] = (dy / len) * outSign;
                eny[i] = (-dx / len) * outSign;
                if (len < minEdge) {
                    minEdge = len;
                }
            }
        }
        float inset = Math.min(aa * 0.5F, minEdge * 0.25F);
        float outset = aa - inset;

        float[] ix = new float[n];
        float[] iy = new float[n];
        float[] ox = new float[n];
        float[] oy = new float[n];
        int[] cols = new int[n];
        for (int i = 0; i < n; i++) {
            int prev = (i + n - 1) % n;
            float mx = enx[prev] + enx[i];
            float my = eny[prev] + eny[i];
            float denom = mx * enx[i] + my * eny[i];
            float vx;
            float vy;
            if (denom > 0.25F) {
                vx = mx / denom;
                vy = my / denom;
                float mLen = (float) Math.hypot(vx, vy);
                if (mLen > MAX_MITER) {
                    float s = MAX_MITER / mLen;
                    vx *= s;
                    vy *= s;
                }
            } else {
                float mLen = (float) Math.hypot(mx, my);
                if (mLen > EPS) {
                    vx = mx / mLen;
                    vy = my / mLen;
                } else {
                    vx = enx[i];
                    vy = eny[i];
                }
            }
            ix[i] = px[i] - vx * inset;
            iy[i] = py[i] - vy * inset;
            ox[i] = px[i] + vx * outset;
            oy[i] = py[i] + vy * outset;
            cols[i] = lerpColor(topColor, bottomColor, (iy[i] - minY) / span);
        }

        emitPolygonFanColored(ix, iy, cols, n);
        for (int i = 0; i < n; i++) {
            int next = (i + 1) % n;
            int c0 = cols[i];
            int c1 = cols[next];
            emitQuad(
                    ix[i], iy[i], c0,
                    ox[i], oy[i], transparent(c0),
                    ox[next], oy[next], transparent(c1),
                    ix[next], iy[next], c1);
        }
        return this;
    }

    private void emitPolygonFanColored(float[] xs, float[] ys, int[] cols, int n) {
        int i = 1;
        while (i + 2 < n) {
            emitQuad(
                    xs[0], ys[0], cols[0],
                    xs[i], ys[i], cols[i],
                    xs[i + 1], ys[i + 1], cols[i + 1],
                    xs[i + 2], ys[i + 2], cols[i + 2]);
            i += 2;
        }
        if (i + 1 < n) {
            emitTriangle(xs[0], ys[0], cols[0], xs[i], ys[i], cols[i], xs[i + 1], ys[i + 1], cols[i + 1]);
        }
    }

    private void emitTriangle(
            float x0, float y0, int c0, float x1, float y1, int c1, float x2, float y2, int c2) {
        float cross = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0);
        if (cross > 0.0F) {
            appendRawQuad(x0, y0, c0, x2, y2, c2, x1, y1, c1, x1, y1, c1);
        } else {
            appendRawQuad(x0, y0, c0, x1, y1, c1, x2, y2, c2, x2, y2, c2);
        }
    }

    private void emitQuad(
            float x0, float y0, int c0,
            float x1, float y1, int c1,
            float x2, float y2, int c2,
            float x3, float y3, int c3) {
        // 统一校准为原版 GUI 屏幕坐标绕序，确保无论后端是否开启背面剔除都稳定可见
        float cross = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0);
        if (Math.abs(cross) < EPS) {
            cross = (x2 - x0) * (y3 - y0) - (y2 - y0) * (x3 - x0);
        }
        if (cross > 0.0F) {
            appendRawQuad(x0, y0, c0, x3, y3, c3, x2, y2, c2, x1, y1, c1);
        } else {
            appendRawQuad(x0, y0, c0, x1, y1, c1, x2, y2, c2, x3, y3, c3);
        }
    }

    private void appendRawQuad(
            float x0, float y0, int c0,
            float x1, float y1, int c1,
            float x2, float y2, int c2,
            float x3, float y3, int c3) {
        int neededCoords = (this.quadCount + 1) << 3;
        if (neededCoords > this.coords.length) {
            this.coords = Arrays.copyOf(this.coords, this.coords.length << 1);
            this.colors = Arrays.copyOf(this.colors, this.colors.length << 1);
        }
        int o = this.quadCount << 3;
        this.coords[o] = x0;
        this.coords[o + 1] = y0;
        this.coords[o + 2] = x1;
        this.coords[o + 3] = y1;
        this.coords[o + 4] = x2;
        this.coords[o + 5] = y2;
        this.coords[o + 6] = x3;
        this.coords[o + 7] = y3;

        int co = this.quadCount << 2;
        this.colors[co] = c0;
        this.colors[co + 1] = c1;
        this.colors[co + 2] = c2;
        this.colors[co + 3] = c3;
        this.quadCount++;

        updateBounds(x0, y0);
        updateBounds(x1, y1);
        updateBounds(x2, y2);
        updateBounds(x3, y3);
    }

    private void updateBounds(float x, float y) {
        if (x < this.minX) this.minX = x;
        if (y < this.minY) this.minY = y;
        if (x > this.maxX) this.maxX = x;
        if (y > this.maxY) this.maxY = y;
    }

    private static PathScratch buildRoundedRectPath(
            float x, float y, float w, float h, float rTL, float rTR, float rBR, float rBL) {
        int segTL = cornerSegments(rTL);
        int segTR = cornerSegments(rTR);
        int segBR = cornerSegments(rBR);
        int segBL = cornerSegments(rBL);
        int cap = (segTL + 1) + (segTR + 1) + (segBR + 1) + (segBL + 1);
        PathScratch path = new PathScratch(cap);

        // 顺时针依次采样：左上 -> 右上 -> 右下 -> 左下
        addArcPoints(path, x + rTL, y + rTL, rTL, 180.0D, 270.0D, segTL);
        addArcPoints(path, x + w - rTR, y + rTR, rTR, 270.0D, 360.0D, segTR);
        addArcPoints(path, x + w - rBR, y + h - rBR, rBR, 0.0D, 90.0D, segBR);
        addArcPoints(path, x + rBL, y + h - rBL, rBL, 90.0D, 180.0D, segBL);
        return path;
    }

    private static PathScratch buildChamferRectPath(
            float x, float y, float w, float h, float cutTL, float cutTR, float cutBR, float cutBL) {
        float maxCut = Math.min(w, h) * 0.5F;
        cutTL = clampRadius(cutTL, maxCut);
        cutTR = clampRadius(cutTR, maxCut);
        cutBR = clampRadius(cutBR, maxCut);
        cutBL = clampRadius(cutBL, maxCut);
        PathScratch path = new PathScratch(8);
        if (cutTL > EPS) {
            path.add(x, y + cutTL);
            path.add(x + cutTL, y);
        } else {
            path.add(x, y);
        }
        if (cutTR > EPS) {
            path.add(x + w - cutTR, y);
            path.add(x + w, y + cutTR);
        } else {
            path.add(x + w, y);
        }
        if (cutBR > EPS) {
            path.add(x + w, y + h - cutBR);
            path.add(x + w - cutBR, y + h);
        } else {
            path.add(x + w, y + h);
        }
        if (cutBL > EPS) {
            path.add(x + cutBL, y + h);
            path.add(x, y + h - cutBL);
        } else {
            path.add(x, y + h);
        }
        return path;
    }

    private static void addArcPoints(
            PathScratch path, float cx, float cy, float r, double startDeg, double endDeg, int segs) {
        if (r <= EPS || segs <= 0) {
            path.add(cx, cy);
            return;
        }
        double startRad = Math.toRadians(startDeg);
        double endRad = Math.toRadians(endDeg);
        for (int i = 0; i <= segs; i++) {
            double ang = startRad + (endRad - startRad) * i / segs;
            path.add(cx + (float) Math.cos(ang) * r, cy + (float) Math.sin(ang) * r);
        }
    }

    private static int cornerSegments(float radius) {
        if (radius <= EPS) {
            return 0;
        }
        return Math.max(4, Math.min(16, (int) Math.ceil(radius * 1.1F)));
    }

    private static int circleSegments(float radius) {
        return Math.max(16, Math.min(96, (int) Math.ceil(radius * Math.PI * 0.9D)));
    }

    private static float clampRadius(float r, float max) {
        return Math.max(0.0F, Math.min(max, r));
    }

    private static boolean isInvisible(int argb) {
        return (argb >>> 24) == 0;
    }

    private static int transparent(int argb) {
        return argb & 0x00FFFFFF;
    }

    private static int scaleAlpha(int argb, float factor) {
        int a = (argb >>> 24) & 0xFF;
        int scaled = Math.max(0, Math.min(255, Math.round(a * factor)));
        return (scaled << 24) | (argb & 0x00FFFFFF);
    }

    /** 颜色混合工具：按 {@code t ∈ [0, 1]} 在两个 ARGB 颜色间线性插值。 */
    public static int lerpColor(int a, int b, float t) {
        float f = Math.max(0.0F, Math.min(1.0F, t));
        int aa = (a >>> 24) & 0xFF;
        int ar = (a >>> 16) & 0xFF;
        int ag = (a >>> 8) & 0xFF;
        int ab = a & 0xFF;
        int ba = (b >>> 24) & 0xFF;
        int br = (b >>> 16) & 0xFF;
        int bg = (b >>> 8) & 0xFF;
        int bb = b & 0xFF;
        int ca = Math.round(aa + (ba - aa) * f);
        int cr = Math.round(ar + (br - ar) * f);
        int cg = Math.round(ag + (bg - ag) * f);
        int cb = Math.round(ab + (bb - ab) * f);
        return (ca << 24) | (cr << 16) | (cg << 8) | cb;
    }

    /** 替换 ARGB 颜色的 alpha 通道（0~255）。 */
    public static int withAlpha(int argb, int alpha) {
        int clamped = Math.max(0, Math.min(255, alpha));
        return (clamped << 24) | (argb & 0x00FFFFFF);
    }

    private static final class PathScratch {
        final float[] xs;
        final float[] ys;
        int count;

        PathScratch(int capacity) {
            this.xs = new float[capacity];
            this.ys = new float[capacity];
        }

        void add(float x, float y) {
            if (count > 0 && Math.hypot(x - xs[count - 1], y - ys[count - 1]) < EPS) {
                return;
            }
            xs[count] = x;
            ys[count] = y;
            count++;
        }
    }
}
