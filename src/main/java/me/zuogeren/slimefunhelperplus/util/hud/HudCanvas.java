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
    private final GuiGraphicsExtractor graphics;
    @Nullable
    private final VDrawContext vdraw;
    private final float physicalPixel;
    final HudGeometry.Scratch scratch = new HudGeometry.Scratch();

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

    float aaWidth() {
        return this.antiAlias ? this.physicalPixel : 0.0F;
    }

    // ==================== 基础矩形与渐变 ====================

    public HudCanvas fillRect(float x, float y, float w, float h, int color) {
        if (!HudGeometry.allFinite(x, y, w, h) || w <= 0.0F || h <= 0.0F || isInvisible(color)) {
            return this;
        }
        emitQuad(x, y, color, x, y + h, color, x + w, y + h, color, x + w, y, color);
        return this;
    }

    public HudCanvas fillGradientV(float x, float y, float w, float h, int topColor, int bottomColor) {
        if (!HudGeometry.allFinite(x, y, w, h)
                || w <= 0.0F
                || h <= 0.0F
                || (isInvisible(topColor) && isInvisible(bottomColor))) {
            return this;
        }
        emitQuad(x, y, topColor, x, y + h, bottomColor, x + w, y + h, bottomColor, x + w, y, topColor);
        return this;
    }

    public HudCanvas fillGradientH(float x, float y, float w, float h, int leftColor, int rightColor) {
        if (!HudGeometry.allFinite(x, y, w, h)
                || w <= 0.0F
                || h <= 0.0F
                || (isInvisible(leftColor) && isInvisible(rightColor))) {
            return this;
        }
        emitQuad(x, y, leftColor, x, y + h, leftColor, x + w, y + h, rightColor, x + w, y, rightColor);
        return this;
    }

    public HudCanvas fillGradient4(
            float x, float y, float w, float h, int topLeft, int topRight, int bottomRight, int bottomLeft) {
        if (!HudGeometry.allFinite(x, y, w, h)
                || w <= 0.0F
                || h <= 0.0F
                || (isInvisible(topLeft)
                        && isInvisible(topRight)
                        && isInvisible(bottomRight)
                        && isInvisible(bottomLeft))) {
            return this;
        }
        emitQuad(x, y, topLeft, x, y + h, bottomLeft, x + w, y + h, bottomRight, x + w, y, topRight);
        return this;
    }

    public HudCanvas strokeRect(float x, float y, float w, float h, float thickness, int color) {
        if (!HudGeometry.allFinite(x, y, w, h)
                || !Float.isFinite(thickness)
                || w <= 0.0F
                || h <= 0.0F
                || thickness <= 0.0F
                || isInvisible(color)) {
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
        HudPathStroke.line(this, x1, y1, x2, y2, thickness, color1, color2);
        return this;
    }

    /** 绘制任意角度的抗锯齿虚线。 */
    public HudCanvas dashedLine(
            float x1, float y1, float x2, float y2, float thickness, float dashLen, float gapLen, int color) {
        HudPathStroke.dashedLine(this, x1, y1, x2, y2, thickness, dashLen, gapLen, color);
        return this;
    }

    /** 绘制抗锯齿虚线矩形框（四条边单批次合批提交）。 */
    public HudCanvas dashedRect(
            float x, float y, float w, float h, float thickness, float dashLen, float gapLen, int color) {
        HudPathStroke.dashedRect(this, x, y, w, h, thickness, dashLen, gapLen, color);
        return this;
    }

    // ==================== 光滑折线与渐变面积曲线图 ====================

    public HudCanvas polyline(float[] xs, float[] ys, int count, float thickness, int color) {
        if (xs == null
                || ys == null
                || count < 2
                || count > xs.length
                || count > ys.length
                || !Float.isFinite(thickness)
                || thickness <= 0.0F
                || isInvisible(color)) {
            return this;
        }
        HudPathStroke.strokePath(this, xs, ys, null, color, count, thickness, false);
        return this;
    }

    /** 绘制按点变色的光滑抗锯齿折线（带斜接限幅接头，无断点无尖刺）。 */
    public HudCanvas polyline(float[] xs, float[] ys, int[] pointColors, int count, float thickness) {
        if (xs == null
                || ys == null
                || pointColors == null
                || count < 2
                || count > xs.length
                || count > ys.length
                || count > pointColors.length
                || !Float.isFinite(thickness)
                || thickness <= 0.0F) {
            return this;
        }
        HudPathStroke.strokePath(this, xs, ys, pointColors, 0, count, thickness, false);
        return this;
    }

    /** 绘制曲线下方单色渐变填充区域（真实斜边梯形，无像素阶梯）。 */
    public HudCanvas fillAreaChart(
            float[] xs, float[] ys, int count, float baselineY, int topColor, int bottomColor) {
        HudPolygonFill.fillAreaChart(this, xs, ys, count, baselineY, topColor, bottomColor);
        return this;
    }

    /** 绘制曲线下方按点变色的光滑渐变填充区域。 */
    public HudCanvas fillAreaChart(
            float[] xs, float[] ys, int[] topColors, int[] bottomColors, int count, float baselineY) {
        HudPolygonFill.fillAreaChart(this, xs, ys, topColors, bottomColors, count, baselineY);
        return this;
    }

    // ==================== 光滑圆角矩形与切角矩形 ====================

    public HudCanvas fillRoundedRect(float x, float y, float w, float h, float radius, int color) {
        return fillRoundedRect(x, y, w, h, radius, radius, radius, radius, color);
    }

    public HudCanvas fillRoundedRect(
            float x, float y, float w, float h, float rTL, float rTR, float rBR, float rBL, int color) {
        HudPolygonFill.fillRoundedRect(this, x, y, w, h, rTL, rTR, rBR, rBL, color);
        return this;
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
        HudPolygonFill.fillRoundedGradientV(this, x, y, w, h, rTL, rTR, rBR, rBL, topColor, bottomColor);
        return this;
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
        HudPathStroke.strokeRoundedRect(this, x, y, w, h, rTL, rTR, rBR, rBL, thickness, color);
        return this;
    }

    /** 绘制真正斜边抗锯齿的切角矩形（四角可分别指定切角尺寸）。 */
    public HudCanvas fillChamferRect(
            float x, float y, float w, float h, float cutTL, float cutTR, float cutBR, float cutBL, int color) {
        HudPolygonFill.fillChamferRect(this, x, y, w, h, cutTL, cutTR, cutBR, cutBL, color);
        return this;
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
        HudPolygonFill.fillChamferGradientV(this, x, y, w, h, cutTL, cutTR, cutBR, cutBL, topColor, bottomColor);
        return this;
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
        HudPolygonFill.dropShadowChamfer(this, x, y, w, h, cutTL, cutTR, cutBR, cutBL, spread, shadowColor);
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
        HudPathStroke.strokeChamferRect(this, x, y, w, h, cutTL, cutTR, cutBR, cutBL, thickness, color);
        return this;
    }

    /** 绘制柔和外扩散投影（边缘线性透明衰减至 0）。 */
    public HudCanvas dropShadow(float x, float y, float w, float h, float radius, float spread, int shadowColor) {
        HudPolygonFill.dropShadow(this, x, y, w, h, radius, spread, shadowColor);
        return this;
    }

    // ==================== 光滑圆形、圆环、圆弧与扇形 ====================

    public HudCanvas fillCircle(float cx, float cy, float radius, int color) {
        HudPolygonFill.fillCircle(this, cx, cy, radius, color);
        return this;
    }

    public HudCanvas strokeCircle(float cx, float cy, float radius, float thickness, int color) {
        HudPathStroke.strokeCircle(this, cx, cy, radius, thickness, color);
        return this;
    }

    /** 绘制光滑圆弧或环形进度条（角度以 0° 为正右、顺时针递增，-90° 为正上方）。 */
    public HudCanvas strokeArc(
            float cx, float cy, float radius, float startAngleDeg, float sweepAngleDeg, float thickness, int color) {
        HudPathStroke.strokeArc(this, cx, cy, radius, startAngleDeg, sweepAngleDeg, thickness, color);
        return this;
    }

    /** 绘制光滑实心扇形。 */
    public HudCanvas fillSector(
            float cx, float cy, float radius, float startAngleDeg, float sweepAngleDeg, int color) {
        HudPolygonFill.fillSector(this, cx, cy, radius, startAngleDeg, sweepAngleDeg, color);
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
        HudPolygonFill.fillAnnularSector(this, cx, cy, innerR, outerR, startAngleDeg, sweepAngleDeg, color);
        return this;
    }

    // ==================== 任意三角形、四边形与凸多边形 ====================

    public HudCanvas fillQuad(
            float x0, float y0, int c0,
            float x1, float y1, int c1,
            float x2, float y2, int c2,
            float x3, float y3, int c3) {
        if (!HudGeometry.allFinite(x0, y0, x1, y1)
                || !HudGeometry.allFinite(x2, y2, x3, y3)
                || (isInvisible(c0) && isInvisible(c1) && isInvisible(c2) && isInvisible(c3))) {
            return this;
        }
        emitQuad(x0, y0, c0, x1, y1, c1, x2, y2, c2, x3, y3, c3);
        return this;
    }

    public HudCanvas fillTriangle(float x0, float y0, float x1, float y1, float x2, float y2, int color) {
        HudPolygonFill.fillTriangle(this, x0, y0, x1, y1, x2, y2, color);
        return this;
    }

    public HudCanvas fillTriangle(
            float x0, float y0, int c0, float x1, float y1, int c1, float x2, float y2, int c2) {
        if (!HudGeometry.allFinite(x0, y0, x1, y1)
                || !Float.isFinite(x2)
                || !Float.isFinite(y2)
                || (isInvisible(c0) && isInvisible(c1) && isInvisible(c2))) {
            return this;
        }
        emitTriangle(x0, y0, c0, x1, y1, c1, x2, y2, c2);
        return this;
    }

    /** 绘制带 1 物理像素外缘抗锯齿的凸多边形。 */
    public HudCanvas fillConvexPolygon(float[] xs, float[] ys, int count, int color) {
        HudPolygonFill.fillConvexPolygon(this, xs, ys, count, color);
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

    // ==================== 底层顶点批次提交 ====================

    void emitTriangle(
            float x0, float y0, int c0, float x1, float y1, int c1, float x2, float y2, int c2) {
        float cross = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0);
        if (cross > 0.0F) {
            appendRawQuad(x0, y0, c0, x2, y2, c2, x1, y1, c1, x1, y1, c1);
        } else {
            appendRawQuad(x0, y0, c0, x1, y1, c1, x2, y2, c2, x2, y2, c2);
        }
    }

    void emitQuad(
            float x0, float y0, int c0,
            float x1, float y1, int c1,
            float x2, float y2, int c2,
            float x3, float y3, int c3) {
        // 统一校准为原版 GUI 屏幕坐标绕序，确保无论后端是否开启背面剔除都稳定可见
        float cross = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0);
        if (Math.abs(cross) < HudGeometry.EPS) {
            cross = (x2 - x0) * (y3 - y0) - (y2 - y0) * (x3 - x0);
        }
        if (cross > 0.0F) {
            appendRawQuad(x0, y0, c0, x3, y3, c3, x2, y2, c2, x1, y1, c1);
        } else {
            appendRawQuad(x0, y0, c0, x1, y1, c1, x2, y2, c2, x3, y3, c3);
        }
    }

    void appendRawQuad(
            float x0, float y0, int c0,
            float x1, float y1, int c1,
            float x2, float y2, int c2,
            float x3, float y3, int c3) {
        // 兜底拦截算术溢出产生的 NaN/Infinity，防止污染批包围盒与顶点缓冲
        if (!HudGeometry.allFinite(x0, y0, x1, y1) || !HudGeometry.allFinite(x2, y2, x3, y3)) {
            return;
        }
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

    // ==================== 颜色工具 ====================

    static boolean isInvisible(int argb) {
        return (argb >>> 24) == 0;
    }

    static int transparent(int argb) {
        return argb & 0x00FFFFFF;
    }

    static int scaleAlpha(int argb, float factor) {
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
}
