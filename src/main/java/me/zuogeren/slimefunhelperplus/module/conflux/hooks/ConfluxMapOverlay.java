package me.zuogeren.slimefunhelperplus.module.conflux.hooks;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.Objects;
import me.zuogeren.slimefunhelperplus.module.conflux.LoadedChunkEdgeCache;

/**
 * conflux-map 覆盖层的几何计算与绘制：已加载区块边界线（{@link #renderChunkEdges}）与
 * 旅行目标临时标记（{@link #renderTravelMarker}）。
 *
 * <p>本类不直接引用任何 conflux 类型，仅接收投影几何参数与 {@link RectFiller}/{@link TextDrawer}
 * 回调，以隔离包级私有访问并在全屏地图与 HUD 小地图间复用同一套几何与绘制实现。
 *
 * <p>投影口径：2D 模式下以视口中心为基准做 {@code (world - center) / scale} 正交投影，
 * 旋转时绕视口中心按 {@code mapAngleDegrees}（度）二维旋转；2.5D 模式下经 {@link Relief} 投影。
 * 区块边界先经 {@link LoadedChunkEdgeCache} 合并共线外边界，轴对齐线段整段填充、斜线按主轴单像素光栅化，
 * 并通过线程本地像素集合去重，确保线宽恒为 1px 且接点与交叉处不重复绘制。
 */
public final class ConfluxMapOverlay {
    /** 矩形填充回调，参数对齐 {@code cn.net.rms.confluxmap.mc.ui.GuiDraw#fill(int, int, int, int, int)} */
    public interface RectFiller {
        void fill(int x1, int y1, int x2, int y2, int color);
    }

    /** 文本绘制回调，参数对齐 {@code GuiDraw#drawTextWithShadow(Font, String, float, float, int)} */
    public interface TextDrawer {
        void draw(String text, float x, float y, int color);
    }

    /** 全屏地图常驻文本安全带参数（对齐 {@code FullscreenMapScreen} 的外边距与顶/底标签布局） */
    public static final int MARGIN = 6;
    public static final int CHROME_ROWS = 3;
    public static final int CHROME_BOTTOM_GAP = 10;
    public static final int MIN_MAP_HEIGHT = 16;
    public static final int FALLBACK_LINE_HEIGHT = 9;

    /** 单区块屏幕像素宽下限（{@code 16.0 / scale}）：低于此值跳过边界线绘制，避免远视距缩成色块 */
    public static final double MIN_CHUNK_PIXELS = 2.0;

    /** 缓存线段数硬上限，超限时跳过整层绘制以防异常数据拖慢渲染 */
    public static final int MAX_CACHED_SEGMENTS = 20000;

    /** 单帧最大 {@code fill} 次数上限，防止旋转斜线逐像素光栅化阻塞渲染线程 */
    public static final int MAX_FILLS_PER_FRAME = 8000;

    /** 旅行目标标记配色、文本与方框半边长（7x7） */
    public static final int TRAVEL_MARKER_COLOR = 0xFF55FF55;
    public static final String TRAVEL_MARKER_LABEL = "[SFH] Travel";
    public static final int TRAVEL_MARKER_HALF = 3;

    /** 小地图内容区内缩像素，避开 conflux 原生 1px 边框 */
    public static final int MINIMAP_EDGE_INSET = 1;

    /** 小地图内容区最小边长，小于此值跳过绘制 */
    public static final int MIN_MINIMAP_SIZE = 8;

    private static final int PAINTED_PIXELS_CAPACITY = 4096;

    /** 单帧已绘像素集合（{@code (x << 32) | y}），用于去重接点与交叉像素并跨帧复用容器 */
    private static final ThreadLocal<LongOpenHashSet> PAINTED_PIXELS =
            ThreadLocal.withInitial(() -> new LongOpenHashSet(PAINTED_PIXELS_CAPACITY));

    private static long packPixel(int x, int y) {
        return ((long) x << 32) | (y & 0xFFFFFFFFL);
    }

    /**
     * 2.5D 地形（relief）投影参数（对齐 conflux 0.1.21+ 的 {@code ReliefMap$Camera} + {@code ReliefRotation}）。
     *
     * <p>字段均来自反射读取，本类不直接引用任何 conflux 类型；{@code live == true} 时（3D 渲染已旋转地面）
     * 先按 {@code facing/cos/sin} 旋转水平偏移再做 {@code zScale/yScale} 倾角投影，
     * {@code live == false} 时先做 {@code zScale/yScale} 倾角投影再按 {@code cos/sin} 旋转屏幕偏移。
     */
    public record Relief(
            double referenceY,
            double zScale,
            double yScale,
            int facing,
            double cos,
            double sin,
            boolean live) {
        public boolean valid() {
            return Double.isFinite(referenceY)
                    && Double.isFinite(zScale)
                    && Double.isFinite(yScale)
                    && zScale > 0.0
                    && Double.isFinite(cos)
                    && Double.isFinite(sin);
        }

        private double cardinalX(double dx, double dz) {
            return switch (facing) {
                case 1 -> dz;
                case 2 -> -dx;
                case 3 -> -dz;
                default -> dx;
            };
        }

        private double cardinalZ(double dx, double dz) {
            return switch (facing) {
                case 1 -> -dx;
                case 2 -> -dz;
                case 3 -> dx;
                default -> dz;
            };
        }

        private double rawX(double dx, double dz, double scale) {
            double cx = cardinalX(dx, dz);
            if (live) {
                double cz = cardinalZ(dx, dz);
                return (cx * cos - cz * sin) / scale;
            }
            return cx / scale;
        }

        private double rawY(double dx, double dz, double blockY, double scale) {
            double cz = cardinalZ(dx, dz);
            double along = live ? (cardinalX(dx, dz) * sin + cz * cos) : cz;
            return (along * zScale - (blockY - referenceY) * yScale) / scale;
        }

        double projectedOffsetX(double dx, double dz, double blockY, double scale) {
            double rx = rawX(dx, dz, scale);
            if (live) {
                return rx;
            }
            double ry = rawY(dx, dz, blockY, scale);
            return rx * cos - ry * sin;
        }

        double projectedOffsetY(double dx, double dz, double blockY, double scale) {
            double ry = rawY(dx, dz, blockY, scale);
            if (live) {
                return ry;
            }
            double rx = rawX(dx, dz, scale);
            return rx * sin + ry * cos;
        }
    }

    /**
     * 单帧地图投影与可绘制裁剪区域。
     *
     * <p>投影基准 {@code (screenCenterX, screenCenterY)} 与裁剪矩形 {@code [left, right) x [top, bottom)}
     * 独立：全屏地图受上下安全带裁剪但基准仍为整屏中心；小地图基准为内容区中心，
     * {@code clipRadius > 0} 时额外叠加圆盘裁剪。
     */
    public static final class Viewport {
        private final double centerX;
        private final double centerZ;
        private final double scale;
        private final double screenCenterX;
        private final double screenCenterY;
        private final int left;
        private final int top;
        private final int right;
        private final int bottom;
        private final int fontHeight;
        private final double mapAngleDegrees;
        private final double clipRadius;
        private final Relief relief;
        private final double overlayWorldY;
        // 预计算旋转三角函数，避免每帧每个区块端点重复计算 Math.toRadians/cos/sin
        private final double cosAngle;
        private final double sinAngle;

        public Viewport(
                double centerX,
                double centerZ,
                double scale,
                double screenCenterX,
                double screenCenterY,
                int left,
                int top,
                int right,
                int bottom,
                int fontHeight,
                double mapAngleDegrees,
                double clipRadius,
                Relief relief,
                double overlayWorldY) {
            this.centerX = centerX;
            this.centerZ = centerZ;
            this.scale = scale;
            this.screenCenterX = screenCenterX;
            this.screenCenterY = screenCenterY;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.fontHeight = fontHeight;
            this.mapAngleDegrees = mapAngleDegrees;
            this.clipRadius = clipRadius;
            this.relief = relief;
            this.overlayWorldY = overlayWorldY;
            if (mapAngleDegrees == 0.0) {
                this.cosAngle = 1.0;
                this.sinAngle = 0.0;
            } else {
                double radians = Math.toRadians(mapAngleDegrees);
                this.cosAngle = Math.cos(radians);
                this.sinAngle = Math.sin(radians);
            }
        }

        public Viewport(
                double centerX,
                double centerZ,
                double scale,
                double screenCenterX,
                double screenCenterY,
                int left,
                int top,
                int right,
                int bottom,
                int fontHeight,
                double mapAngleDegrees,
                double clipRadius) {
            this(
                    centerX,
                    centerZ,
                    scale,
                    screenCenterX,
                    screenCenterY,
                    left,
                    top,
                    right,
                    bottom,
                    fontHeight,
                    mapAngleDegrees,
                    clipRadius,
                    null,
                    Double.NaN);
        }

        public Viewport(
                double centerX,
                double centerZ,
                double scale,
                double screenCenterX,
                double screenCenterY,
                int left,
                int top,
                int right,
                int bottom,
                int fontHeight,
                double mapAngleDegrees,
                double clipRadius,
                Relief relief) {
            this(
                    centerX,
                    centerZ,
                    scale,
                    screenCenterX,
                    screenCenterY,
                    left,
                    top,
                    right,
                    bottom,
                    fontHeight,
                    mapAngleDegrees,
                    clipRadius,
                    relief,
                    Double.NaN);
        }

        public double centerX() {
            return centerX;
        }

        public double centerZ() {
            return centerZ;
        }

        public double scale() {
            return scale;
        }

        public double screenCenterX() {
            return screenCenterX;
        }

        public double screenCenterY() {
            return screenCenterY;
        }

        public int left() {
            return left;
        }

        public int top() {
            return top;
        }

        public int right() {
            return right;
        }

        public int bottom() {
            return bottom;
        }

        public int fontHeight() {
            return fontHeight;
        }

        public double mapAngleDegrees() {
            return mapAngleDegrees;
        }

        public double clipRadius() {
            return clipRadius;
        }

        public Relief relief() {
            return relief;
        }

        public double overlayWorldY() {
            return overlayWorldY;
        }

        private double defaultWorldY() {
            if (relief == null) {
                return 0.0;
            }
            return Double.isFinite(overlayWorldY) ? overlayWorldY : relief.referenceY();
        }

        /** 世界 {@code (blockX, blockZ)} -> 屏幕 X（2.5D 模式使用默认平面高度） */
        public double screenX(double blockX, double blockZ) {
            return screenX(blockX, defaultWorldY(), blockZ);
        }

        /** 世界 {@code (blockX, blockY, blockZ)} -> 屏幕 X */
        public double screenX(double blockX, double blockY, double blockZ) {
            double offX;
            double offY;
            if (relief != null) {
                double dx = blockX - centerX;
                double dz = blockZ - centerZ;
                offX = relief.projectedOffsetX(dx, dz, blockY, scale);
                offY = mapAngleDegrees == 0.0 ? 0.0 : relief.projectedOffsetY(dx, dz, blockY, scale);
            } else {
                offX = (blockX - centerX) / scale;
                offY = (blockZ - centerZ) / scale;
            }
            if (mapAngleDegrees == 0.0) {
                return screenCenterX + offX;
            }
            return screenCenterX + offX * cosAngle - offY * sinAngle;
        }

        /** 世界 {@code (blockX, blockZ)} -> 屏幕 Y（2.5D 模式使用默认平面高度） */
        public double screenZ(double blockX, double blockZ) {
            return screenZ(blockX, defaultWorldY(), blockZ);
        }

        /** 世界 {@code (blockX, blockY, blockZ)} -> 屏幕 Y */
        public double screenZ(double blockX, double blockY, double blockZ) {
            double offX;
            double offY;
            if (relief != null) {
                double dx = blockX - centerX;
                double dz = blockZ - centerZ;
                offX = mapAngleDegrees == 0.0 ? 0.0 : relief.projectedOffsetX(dx, dz, blockY, scale);
                offY = relief.projectedOffsetY(dx, dz, blockY, scale);
            } else {
                offX = (blockX - centerX) / scale;
                offY = (blockZ - centerZ) / scale;
            }
            if (mapAngleDegrees == 0.0) {
                return screenCenterY + offY;
            }
            return screenCenterY + offX * sinAngle + offY * cosAngle;
        }

        /** 屏幕点是不是落在可画区里（矩形 + 可选的圆盘） */
        public boolean contains(double screenX, double screenY) {
            if (screenX < left || screenX >= right || screenY < top || screenY >= bottom) {
                return false;
            }
            if (clipRadius <= 0.0) {
                return true;
            }
            double dx = screenX - screenCenterX;
            double dy = screenY - screenCenterY;
            return dx * dx + dy * dy <= clipRadius * clipRadius;
        }

        /** 一个区块的像素宽度 = {@code 16.0 / scale} */
        public double chunkPixels() {
            return 16.0 / scale;
        }

        /** 区块边界线这一层现在值不值得画 */
        public boolean chunkEdgesVisible() {
            return chunkPixels() >= MIN_CHUNK_PIXELS;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof Viewport other)) {
                return false;
            }
            return Double.compare(centerX, other.centerX) == 0
                    && Double.compare(centerZ, other.centerZ) == 0
                    && Double.compare(scale, other.scale) == 0
                    && Double.compare(screenCenterX, other.screenCenterX) == 0
                    && Double.compare(screenCenterY, other.screenCenterY) == 0
                    && left == other.left
                    && top == other.top
                    && right == other.right
                    && bottom == other.bottom
                    && fontHeight == other.fontHeight
                    && Double.compare(mapAngleDegrees, other.mapAngleDegrees) == 0
                    && Double.compare(clipRadius, other.clipRadius) == 0
                    && Double.compare(overlayWorldY, other.overlayWorldY) == 0
                    && Objects.equals(relief, other.relief);
        }

        @Override
        public int hashCode() {
            return Objects.hash(
                    centerX,
                    centerZ,
                    scale,
                    screenCenterX,
                    screenCenterY,
                    left,
                    top,
                    right,
                    bottom,
                    fontHeight,
                    mapAngleDegrees,
                    clipRadius,
                    relief,
                    overlayWorldY);
        }

        @Override
        public String toString() {
            return "Viewport[centerX=" + centerX
                    + ", centerZ=" + centerZ
                    + ", scale=" + scale
                    + ", screenCenterX=" + screenCenterX
                    + ", screenCenterY=" + screenCenterY
                    + ", left=" + left
                    + ", top=" + top
                    + ", right=" + right
                    + ", bottom=" + bottom
                    + ", fontHeight=" + fontHeight
                    + ", mapAngleDegrees=" + mapAngleDegrees
                    + ", clipRadius=" + clipRadius
                    + ", relief=" + relief
                    + ", overlayWorldY=" + overlayWorldY
                    + "]";
        }
    }

    private ConfluxMapOverlay() {}

    /**
     * 构造全屏地图视口；几何非法时返回 {@code null}。
     *
     * <p>水平覆盖整屏，上下留出安全带以避开先于覆盖层绘制的常驻标签（左上 3 行标签与底部坐标栏）；
     * 投影基准仍为整屏中心 {@code (width / 2.0, height / 2.0)}。
     */
    public static Viewport viewport(
            double centerX, double centerZ, double scale, int width, int height, int fontHeight) {
        return viewport(centerX, centerZ, scale, width, height, fontHeight, null);
    }

    public static Viewport viewport(
            double centerX, double centerZ, double scale, int width, int height, int fontHeight, Relief relief) {
        return viewport(centerX, centerZ, scale, width, height, fontHeight, 0.0, relief);
    }

    public static Viewport viewport(
            double centerX,
            double centerZ,
            double scale,
            int width,
            int height,
            int fontHeight,
            double mapAngleDegrees,
            Relief relief) {
        if (!Double.isFinite(centerX) || !Double.isFinite(centerZ) || !(scale > 0.0) || !Double.isFinite(scale)) {
            return null;
        }
        if (!Double.isFinite(mapAngleDegrees)) {
            return null;
        }
        if (width <= 0 || height <= 0) {
            return null;
        }
        int lineHeight = fontHeight > 0 ? fontHeight : FALLBACK_LINE_HEIGHT;
        int top = MARGIN + CHROME_ROWS * lineHeight + 4;
        int bottom = height - (MARGIN + CHROME_BOTTOM_GAP);
        if (bottom - top < MIN_MAP_HEIGHT) {
            return null;
        }
        Relief validRelief = relief != null && relief.valid() ? relief : null;
        return new Viewport(
                centerX,
                centerZ,
                scale,
                width / 2.0,
                height / 2.0,
                0,
                top,
                width,
                bottom,
                lineHeight,
                validRelief != null ? 0.0 : mapAngleDegrees,
                0.0,
                validRelief);
    }

    /**
     * 构造 HUD 小地图视口（世界中心为玩家位置，内容矩形由中心与 {@code size} 反推并内缩
     * {@link #MINIMAP_EDGE_INSET} 以避开原生边框）；几何非法时返回 {@code null}。
     *
     * @param mapAngleDegrees 旋转角（度），正北朝上时为 0
     * @param circular        为 {@code true} 时按内容圆盘裁剪，否则按内容矩形裁剪
     */
    public static Viewport minimapViewport(
            double centerX,
            double centerZ,
            double scale,
            float screenCenterX,
            float screenCenterY,
            int size,
            double mapAngleDegrees,
            boolean circular,
            int fontHeight) {
        return minimapViewport(
                centerX, centerZ, scale, screenCenterX, screenCenterY, size, mapAngleDegrees, circular, fontHeight, null);
    }

    public static Viewport minimapViewport(
            double centerX,
            double centerZ,
            double scale,
            float screenCenterX,
            float screenCenterY,
            int size,
            double mapAngleDegrees,
            boolean circular,
            int fontHeight,
            Relief relief) {
        return minimapViewport(
                centerX,
                centerZ,
                scale,
                screenCenterX,
                screenCenterY,
                size,
                mapAngleDegrees,
                circular,
                fontHeight,
                relief,
                Double.NaN);
    }

    public static Viewport minimapViewport(
            double centerX,
            double centerZ,
            double scale,
            float screenCenterX,
            float screenCenterY,
            int size,
            double mapAngleDegrees,
            boolean circular,
            int fontHeight,
            Relief relief,
            double overlayWorldY) {
        if (!Double.isFinite(centerX) || !Double.isFinite(centerZ) || !(scale > 0.0) || !Double.isFinite(scale)) {
            return null;
        }
        if (!Double.isFinite(mapAngleDegrees)) {
            return null;
        }
        if (size < MIN_MINIMAP_SIZE) {
            return null;
        }
        int rectLeft = Math.round(screenCenterX - size / 2.0F);
        int rectTop = Math.round(screenCenterY - size / 2.0F);
        int left = rectLeft + MINIMAP_EDGE_INSET;
        int top = rectTop + MINIMAP_EDGE_INSET;
        int right = rectLeft + size - MINIMAP_EDGE_INSET;
        int bottom = rectTop + size - MINIMAP_EDGE_INSET;
        if (right - left <= 0 || bottom - top <= 0) {
            return null;
        }
        double clipRadius = circular ? size / 2.0 - MINIMAP_EDGE_INSET : 0.0;
        if (circular && clipRadius <= 0.0) {
            return null;
        }
        int lineHeight = fontHeight > 0 ? fontHeight : FALLBACK_LINE_HEIGHT;
        Relief validRelief = relief != null && relief.valid() ? relief : null;
        return new Viewport(
                centerX, centerZ, scale, screenCenterX, screenCenterY, left, top, right, bottom, lineHeight, mapAngleDegrees,
                clipRadius, validRelief, overlayWorldY);
    }

    /**
     * 绘制已加载区块边界线。
     *
     * <p>遍历 {@link LoadedChunkEdgeCache} 合并后的世界轴对齐线段：投影后垂直或水平线段按解析裁剪后
     * 整段填充，斜线走单像素阶梯光栅化；全部分支共享 {@link #PAINTED_PIXELS} 去重并受
     * {@link #MAX_FILLS_PER_FRAME} 预算限制。
     *
     * @return 实际提交绘制的线段条数
     */
    public static int renderChunkEdges(
            Viewport view, LoadedChunkEdgeCache cache, int color, RectFiller filler) {
        if (view == null || cache == null || filler == null || !view.chunkEdgesVisible()) {
            return 0;
        }
        int count = cache.segmentCount();
        if (count <= 0 || count > MAX_CACHED_SEGMENTS) {
            return 0;
        }
        LongOpenHashSet painted = PAINTED_PIXELS.get();
        painted.clear();
        int drawn = 0;
        int budget = MAX_FILLS_PER_FRAME;
        for (int i = 0; i < count; ++i) {
            int x1 = cache.x1(i);
            int z1 = cache.z1(i);
            int x2 = cache.x2(i);
            int z2 = cache.z2(i);
            double sx1 = view.screenX(x1, z1);
            double sy1 = view.screenZ(x1, z1);
            double sx2 = view.screenX(x2, z2);
            double sy2 = view.screenZ(x2, z2);
            int used;
            if (sx1 == sx2) {
                used = drawVertical(view, sx1, sy1, sy2, color, filler, painted, budget);
            } else if (sy1 == sy2) {
                used = drawHorizontal(view, sx1, sx2, sy1, color, filler, painted, budget);
            } else {
                used = drawSlanted(view, sx1, sy1, sx2, sy2, color, filler, painted, budget);
            }
            if (used < 0) {
                // 达到单帧 fill 预算上限，提前结束本帧绘制
                break;
            }
            if (used > 0) {
                ++drawn;
                budget -= used;
            }
        }
        return drawn;
    }

    /**
     * 绘制 1px 竖线并应用矩形与可选圆盘裁剪。
     *
     * @return 消耗的 fill 次数；0 表示不可见或已绘制，-1 表示预算耗尽
     */
    private static int drawVertical(Viewport view, double screenX, double screenY1, double screenY2, int color,
            RectFiller filler, LongOpenHashSet painted, int budget) {
        int x = (int) Math.floor(screenX);
        if (x < view.left() || x >= view.right()) {
            return 0;
        }
        int clipTop = Math.max(
                (int) Math.floor(Math.min(screenY1, screenY2)), view.top());
        int clipBottom = Math.min(
                (int) Math.floor(Math.max(screenY1, screenY2)), view.bottom());
        double radius = view.clipRadius();
        if (radius > 0.0) {
            double dx = (x + 0.5) - view.screenCenterX();
            double squared = radius * radius - dx * dx;
            if (squared <= 0.0) {
                return 0;
            }
            // 按像素中心 y + 0.5 判定圆盘内边界，避免圆周边缘少画 1px（fill 上界不含故 +1）
            double half = Math.sqrt(squared);
            clipTop = Math.max(clipTop, (int) Math.ceil(view.screenCenterY() - half - 0.5));
            clipBottom = Math.min(clipBottom, (int) Math.floor(view.screenCenterY() + half - 0.5) + 1);
        }
        if (clipBottom <= clipTop) {
            return 0;
        }
        if (budget <= 0) {
            return -1;
        }
        return fillPixelRun(filler, painted, true, x, clipTop, clipBottom, color);
    }

    /** 绘制 1px 横线并应用矩形与可选圆盘裁剪，返回值语义同 {@link #drawVertical}。 */
    private static int drawHorizontal(Viewport view, double screenX1, double screenX2, double screenY, int color,
            RectFiller filler, LongOpenHashSet painted, int budget) {
        int y = (int) Math.floor(screenY);
        if (y < view.top() || y >= view.bottom()) {
            return 0;
        }
        int clipLeft = Math.max(
                (int) Math.floor(Math.min(screenX1, screenX2)), view.left());
        int clipRight = Math.min(
                (int) Math.floor(Math.max(screenX1, screenX2)), view.right());
        double radius = view.clipRadius();
        if (radius > 0.0) {
            double dy = (y + 0.5) - view.screenCenterY();
            double squared = radius * radius - dy * dy;
            if (squared <= 0.0) {
                return 0;
            }
            // 按像素中心 x + 0.5 判定圆盘内边界
            double half = Math.sqrt(squared);
            clipLeft = Math.max(clipLeft, (int) Math.ceil(view.screenCenterX() - half - 0.5));
            clipRight = Math.min(clipRight, (int) Math.floor(view.screenCenterX() + half - 0.5) + 1);
        }
        if (clipRight <= clipLeft) {
            return 0;
        }
        if (budget <= 0) {
            return -1;
        }
        return fillPixelRun(filler, painted, false, y, clipLeft, clipRight, color);
    }

    /**
     * 绘制 1px 斜线（旋转小地图场景）：按较长投影轴每列或每行仅落 1 像素，
     * 首尾吸附至投影端点所在像素以保证相邻线段共享接点且不加粗。
     *
     * @return 语义同 {@link #drawVertical}
     */
    private static int drawSlanted(Viewport view, double sx1, double sy1, double sx2, double sy2, int color,
            RectFiller filler, LongOpenHashSet painted, int budget) {
        double dx = sx2 - sx1;
        double dy = sy2 - sy1;
        int used = 0;
        if (Math.abs(dx) >= Math.abs(dy)) {
            // |dx| >= |dy|：按列步进，取列中心 x + 0.5 采样
            boolean forward = sx1 <= sx2;
            double xa = forward ? sx1 : sx2;
            double ya = forward ? sy1 : sy2;
            double xb = forward ? sx2 : sx1;
            double yb = forward ? sy2 : sy1;
            double slope = (yb - ya) / (xb - xa);
            int xFirst = (int) Math.floor(xa);
            int xLast = (int) Math.floor(xb);
            int from = Math.max(xFirst, view.left());
            int to = Math.min(xLast, view.right() - 1);
            for (int x = from; x <= to; ++x) {
                int y = (int) Math.floor(ya + ((x + 0.5) - xa) * slope);
                if (x == xFirst) {
                    // 端点吸附到投影端点像素，确保共顶点线段落在同一接点
                    y = (int) Math.floor(ya);
                } else if (x == xLast) {
                    y = (int) Math.floor(yb);
                }
                int filled = paintPixel(view, x, y, color, filler, painted, budget - used);
                if (filled < 0) {
                    return used > 0 ? used : -1;
                }
                used += filled;
            }
            return used;
        }
        // |dy| > |dx|：按行步进
        boolean forward = sy1 <= sy2;
        double xa = forward ? sx1 : sx2;
        double ya = forward ? sy1 : sy2;
        double xb = forward ? sx2 : sx1;
        double yb = forward ? sy2 : sy1;
        double slope = (xb - xa) / (yb - ya);
        int yFirst = (int) Math.floor(ya);
        int yLast = (int) Math.floor(yb);
        int from = Math.max(yFirst, view.top());
        int to = Math.min(yLast, view.bottom() - 1);
        for (int y = from; y <= to; ++y) {
            int x = (int) Math.floor(xa + ((y + 0.5) - ya) * slope);
            if (y == yFirst) {
                // 端点吸附到投影端点像素
                x = (int) Math.floor(xa);
            } else if (y == yLast) {
                x = (int) Math.floor(xb);
            }
            int filled = paintPixel(view, x, y, color, filler, painted, budget - used);
            if (filled < 0) {
                return used > 0 ? used : -1;
            }
            used += filled;
        }
        return used;
    }

    /** 绘制经裁剪与去重后的单像素（1x1），返回值语义同 {@link #drawVertical}。 */
    private static int paintPixel(Viewport view, int x, int y, int color, RectFiller filler,
            LongOpenHashSet painted, int budget) {
        if (x < view.left() || x >= view.right() || y < view.top() || y >= view.bottom()) {
            return 0;
        }
        double radius = view.clipRadius();
        if (radius > 0.0) {
            double dx = (x + 0.5) - view.screenCenterX();
            double dy = (y + 0.5) - view.screenCenterY();
            if (dx * dx + dy * dy > radius * radius) {
                return 0;
            }
        }
        if (budget <= 0) {
            return -1;
        }
        if (!painted.add(packPixel(x, y))) {
            // 已绘制像素跳过，避免接点与交叉处重复填充
            return 0;
        }
        filler.fill(x, y, x + 1, y + 1, color);
        return 1;
    }

    /**
     * 登记一条 1px 连续像素段到本帧去重集，并按未绘制子区间合并提交 {@code fill}。
     *
     * @param vertical {@code true} 为竖线（固定 X、沿 Y 展开），{@code false} 为横线
     * @return 实际提交的 {@code fill} 次数
     */
    private static int fillPixelRun(RectFiller filler, LongOpenHashSet painted, boolean vertical, int fixed,
            int from, int to, int color) {
        int fills = 0;
        int runStart = -1;
        for (int i = from; i < to; ++i) {
            long key = vertical ? packPixel(fixed, i) : packPixel(i, fixed);
            if (painted.add(key)) {
                if (runStart < 0) {
                    runStart = i;
                }
            } else if (runStart >= 0) {
                fillRun(filler, vertical, fixed, runStart, i, color);
                ++fills;
                runStart = -1;
            }
        }
        if (runStart >= 0) {
            fillRun(filler, vertical, fixed, runStart, to, color);
            ++fills;
        }
        return fills;
    }

    /** 提交单次 1px 宽矩形填充（{@code [from, to)} 左闭右开）。 */
    private static void fillRun(RectFiller filler, boolean vertical, int fixed, int from, int to, int color) {
        if (vertical) {
            filler.fill(fixed, from, fixed + 1, to, color);
        } else {
            filler.fill(from, fixed, to, fixed + 1, color);
        }
    }

    /**
     * 绘制旅行目标临时覆盖层标记（7x7 方框、中心点及右侧文本）；落在可绘制区域外时不绘制。
     * 仅在 conflux 原生路径点 API 不可用或写入降级时使用，不持久化。
     *
     * @return 落在可绘制区内并完成绘制时返回 {@code true}
     */
    public static boolean renderTravelMarker(
            Viewport view,
            double blockX,
            double blockZ,
            int markerColor,
            String label,
            int labelColor,
            RectFiller filler,
            TextDrawer drawer) {
        return renderTravelMarker(
                view, blockX, view != null ? view.defaultWorldY() : 0.0, blockZ, markerColor, label, labelColor,
                filler, drawer);
    }

    public static boolean renderTravelMarker(
            Viewport view,
            double blockX,
            double blockY,
            double blockZ,
            int markerColor,
            String label,
            int labelColor,
            RectFiller filler,
            TextDrawer drawer) {
        if (view == null
                || filler == null
                || !Double.isFinite(blockX)
                || !Double.isFinite(blockY)
                || !Double.isFinite(blockZ)) {
            return false;
        }
        double screenX = view.screenX(blockX, blockY, blockZ);
        double screenZ = view.screenZ(blockX, blockY, blockZ);
        if (!view.contains(screenX, screenZ)) {
            return false;
        }
        int x = (int) Math.floor(screenX);
        int y = (int) Math.floor(screenZ);
        // 4 条 1px 边框 + 中心点
        filler.fill(x - TRAVEL_MARKER_HALF, y - TRAVEL_MARKER_HALF, x + TRAVEL_MARKER_HALF + 1, y - TRAVEL_MARKER_HALF + 1, markerColor);
        filler.fill(x - TRAVEL_MARKER_HALF, y + TRAVEL_MARKER_HALF, x + TRAVEL_MARKER_HALF + 1, y + TRAVEL_MARKER_HALF + 1, markerColor);
        filler.fill(x - TRAVEL_MARKER_HALF, y - TRAVEL_MARKER_HALF + 1, x - TRAVEL_MARKER_HALF + 1, y + TRAVEL_MARKER_HALF, markerColor);
        filler.fill(x + TRAVEL_MARKER_HALF, y - TRAVEL_MARKER_HALF + 1, x + TRAVEL_MARKER_HALF + 1, y + TRAVEL_MARKER_HALF, markerColor);
        filler.fill(x, y, x + 1, y + 1, markerColor);
        if (drawer != null && label != null && !label.isEmpty()) {
            drawer.draw(label, x + TRAVEL_MARKER_HALF + 3, y - view.fontHeight() / 2f, labelColor);
        }
        return true;
    }
}
