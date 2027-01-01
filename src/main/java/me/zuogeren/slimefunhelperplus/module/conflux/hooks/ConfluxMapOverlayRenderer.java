package me.zuogeren.slimefunhelperplus.module.conflux.hooks;

import cn.net.rms.confluxmap.bridge.PlayerView;
import cn.net.rms.confluxmap.mc.ui.GuiDraw;
import java.util.concurrent.atomic.AtomicBoolean;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.conflux.ConfluxMapHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * conflux 全屏地图与 HUD 小地图的覆盖层绘制入口（已加载区块边界与旅行目标临时标记）。
 *
 * <p>本类位于 conflux 包外，仅引用其 public 类型（{@code GuiDraw} / {@code PlayerView}），
 * 几何与裁剪委托给 {@link ConfluxMapOverlay}。各入口捕获全部 {@link Throwable} 并限流告警，
 * 避免影响 conflux 自身渲染。
 */
public final class ConfluxMapOverlayRenderer {
    private ConfluxMapOverlayRenderer() {}

    /**
     * 绘制全屏地图覆盖层。
     *
     * <p>在 {@code drawLocationMenu} HEAD 调用：此时地图内容已绘完、菜单面板与控件尚未绘制，
     * 覆盖层自然位于地图之上、UI 之下。
     *
     * @param screen 全屏地图界面实例，视口几何与会话状态均通过 {@link ConfluxStateAccess} 反射读取
     */
    public static void drawFullscreenOverlay(Object screen, GuiDraw draw) {
        try {
            ConfluxMapHelper module = ConfluxMapHelper.INSTANCE;
            if (module == null || draw == null || screen == null) {
                return;
            }
            boolean chunkEdges = module.loadedChunkRender.get();
            boolean travelGoal = module.travelGoalSync.get();
            if (!chunkEdges && !travelGoal) {
                logOverlayState(0, "off (loaded-chunk-render=false, travel-goal-sync=false)");
                return;
            }
            if (!ConfluxStateAccess.viewingLiveSession(screen)) {
                logOverlayState(1, "skipped: the map is browsing another world or dimension");
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.level == null || mc.font == null) {
                return;
            }
            ConfluxMapOverlay.Relief relief = ConfluxStateAccess.relief(screen);
            double mapAngle = relief != null ? 0.0 : ConfluxStateAccess.rotationAngle(screen);
            ConfluxMapOverlay.Viewport view = ConfluxMapOverlay.viewport(
                    ConfluxStateAccess.centerX(screen),
                    ConfluxStateAccess.centerZ(screen),
                    ConfluxStateAccess.scale(screen),
                    mc.getWindow().getGuiScaledWidth(),
                    mc.getWindow().getGuiScaledHeight(),
                    mc.font.lineHeight,
                    mapAngle,
                    relief);
            if (view == null) {
                logOverlayState(2, "skipped: the viewport geometry is unusable");
                return;
            }
            int drawnEdges = 0;
            if (chunkEdges) {
                drawnEdges = ConfluxMapOverlay.renderChunkEdges(
                        view,
                        module.loadedChunkEdges(),
                        module.loadedChunkColor.get().withAlpha(255),
                        draw::fill);
            }
            boolean drawnMarker = false;
            boolean markerSuppressed = false;
            // 已由 conflux 原生路径点承载时不再重复绘制覆盖层标记
            if (travelGoal && module.shouldDrawTravelMarker()) {
                Vec3 target = module.currentTravelTarget();
                if (target != null) {
                    drawnMarker = ConfluxMapOverlay.renderTravelMarker(
                            view,
                            target.x,
                            target.y,
                            target.z,
                            ConfluxMapOverlay.TRAVEL_MARKER_COLOR,
                            ConfluxMapOverlay.TRAVEL_MARKER_LABEL,
                            ConfluxMapOverlay.TRAVEL_MARKER_COLOR,
                            draw::fill,
                            (text, x, y, color) -> draw.drawTextWithShadow(mc.font, text, x, y, color));
                }
            } else {
                markerSuppressed = travelGoal;
            }
            int state = 4 | (drawnEdges > 0 ? 1 : 0) | (drawnMarker ? 2 : 0) | (relief != null ? 8 : 0);
            logOverlayState(
                    state,
                    "drawn: relief=" + (relief != null)
                            + " chunkSegments=" + module.loadedChunkEdges().segmentCount() + " chunkLines=" + drawnEdges
                            + " chunkPixelsPerChunk=" + view.chunkPixels() + " travelMarker=" + drawnMarker
                            + (markerSuppressed ? " (suppressed: the travel goal is drawn as a conflux waypoint)" : ""));
        } catch (Throwable e) {
            warnOnce("draw the conflux map overlay", e);
        }
    }

    /**
     * 绘制 HUD 小地图覆盖层（在 {@code MinimapRadarPainter#drawRadar} HEAD 调用，
     * 位于地图与边框之后、雷达点与玩家箭头之前）。
     *
     * @param centerX        内容区中心屏幕 X
     * @param centerY        内容区中心屏幕 Y
     * @param size           内容区边长
     * @param mapAngle       旋转角（度，正北朝上为 0）
     * @param blocksPerPixel 本帧生效的每像素方块数
     * @param circular       是否为圆形小地图
     */
    public static void drawMinimapOverlay(
            GuiDraw draw,
            PlayerView player,
            float centerX,
            float centerY,
            int size,
            float mapAngle,
            float blocksPerPixel,
            boolean circular) {
        drawMinimapOverlay(draw, player, centerX, centerY, size, mapAngle, blocksPerPixel, circular, null);
    }

    public static void drawMinimapOverlay(
            GuiDraw draw,
            PlayerView player,
            float centerX,
            float centerY,
            int size,
            float mapAngle,
            float blocksPerPixel,
            boolean circular,
            ConfluxMapOverlay.Relief relief) {
        try {
            ConfluxMapHelper module = ConfluxMapHelper.INSTANCE;
            if (module == null || draw == null || player == null) {
                return;
            }
            boolean chunkEdges = module.loadedChunkRender.get();
            boolean travelGoal = module.travelGoalSync.get();
            if (!chunkEdges && !travelGoal) {
                logMinimapState(0, "off (loaded-chunk-render=false, travel-goal-sync=false)");
                return;
            }
            if (!(blocksPerPixel > 0.0F)) {
                logMinimapState(1, "skipped: the minimap blocks-per-pixel is not usable");
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.level == null || mc.font == null) {
                return;
            }
            ConfluxMapOverlay.Viewport view = ConfluxMapOverlay.minimapViewport(
                    player.x(),
                    player.z(),
                    blocksPerPixel,
                    centerX,
                    centerY,
                    size,
                    mapAngle,
                    circular,
                    mc.font.lineHeight,
                    relief,
                    resolveMinimapChunkEdgeY(mc, player, relief));
            if (view == null) {
                logMinimapState(2, "skipped: the minimap viewport geometry is unusable");
                return;
            }
            int drawnEdges = 0;
            if (chunkEdges) {
                drawnEdges = ConfluxMapOverlay.renderChunkEdges(
                        view,
                        module.loadedChunkEdges(),
                        module.loadedChunkColor.get().withAlpha(255),
                        draw::fill);
            }
            boolean drawnMarker = false;
            boolean markerSuppressed = false;
            if (travelGoal && module.shouldDrawTravelMarker()) {
                Vec3 target = module.currentTravelTarget();
                if (target != null) {
                    drawnMarker = ConfluxMapOverlay.renderTravelMarker(
                            view,
                            target.x,
                            target.y,
                            target.z,
                            ConfluxMapOverlay.TRAVEL_MARKER_COLOR,
                            ConfluxMapOverlay.TRAVEL_MARKER_LABEL,
                            ConfluxMapOverlay.TRAVEL_MARKER_COLOR,
                            draw::fill,
                            (text, x, y, color) -> draw.drawTextWithShadow(mc.font, text, x, y, color));
                }
            } else {
                markerSuppressed = travelGoal;
            }
            int state = 4 | (drawnEdges > 0 ? 1 : 0) | (drawnMarker ? 2 : 0) | (relief != null ? 8 : 0);
            logMinimapState(
                    state,
                    "drawn: relief=" + (relief != null)
                            + " chunkSegments=" + module.loadedChunkEdges().segmentCount()
                            + " chunkLines=" + drawnEdges
                            + " blocksPerPixel=" + blocksPerPixel
                            + " chunkPixelsPerChunk=" + view.chunkPixels()
                            + " mapAngle=" + mapAngle
                            + " circular=" + circular
                            + " travelMarker=" + drawnMarker
                            + (markerSuppressed ? " (suppressed: the travel goal is drawn as a conflux waypoint)" : ""));
        } catch (Throwable e) {
            warnOnce("draw the conflux minimap overlay", e);
        }
    }

    /**
     * 2.5D 小地图的 {@code relief.referenceY} 随玩家高度变化；已加载区块边界属于地表平面，
     * 需锚定到玩家下方地表高度（与全屏地图的 {@code reliefReferenceY} 口径一致），避免飞高时边界线随玩家上浮。
     */
    private static double resolveMinimapChunkEdgeY(
            Minecraft mc, PlayerView player, ConfluxMapOverlay.Relief relief) {
        if (relief == null) {
            return Double.NaN;
        }
        if (mc.level == null || mc.level.dimensionType().hasCeiling()) {
            return relief.referenceY();
        }
        int bx = (int) Math.floor(player.x());
        int bz = (int) Math.floor(player.z());
        if (mc.level.hasChunk(bx >> 4, bz >> 4)) {
            int groundY = mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
            if (groundY > mc.level.getMinY()) {
                return groundY;
            }
        }
        return mc.level.getSeaLevel();
    }

    /** 异常只记一次日志，避免每帧刷屏 */
    private static final AtomicBoolean WARNED = new AtomicBoolean();

    private static void warnOnce(String stage, Throwable e) {
        if (WARNED.compareAndSet(false, true)) {
            Debug.getLogger().warn("ConfluxMapHelper failed to " + stage + ", the map overlays are disabled until restart", e);
        }
    }

    /** 覆盖层状态日志的去重签名（-1 表示尚未记录） */
    private static int lastFullscreenState = -1;

    private static int lastMinimapState = -1;

    /** 仅在状态位变化时记录全屏覆盖层日志（0/1/2 为跳过原因，bit2 为已绘制，bit0/1/3 为区块线/旅行标记/2.5D）。 */
    private static void logOverlayState(int state, String message) {
        if (state == lastFullscreenState) {
            return;
        }
        lastFullscreenState = state;
        Debug.getLogger().info("[ConfluxMapHelper] map overlay: {}", message);
    }

    /** 仅在状态位变化时记录小地图覆盖层日志（与全屏日志独立去重）。 */
    private static void logMinimapState(int state, String message) {
        if (state == lastMinimapState) {
            return;
        }
        lastMinimapState = state;
        Debug.getLogger().info("[ConfluxMapHelper] minimap overlay: {}", message);
    }
}
