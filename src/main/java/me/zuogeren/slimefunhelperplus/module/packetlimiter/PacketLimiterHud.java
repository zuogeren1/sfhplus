package me.zuogeren.slimefunhelperplus.module.packetlimiter;

import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.module.settings.PluginSettingsModule;
import me.zuogeren.slimefunhelperplus.util.hud.HudCanvas;
import net.minecraft.client.Minecraft;

/**
 * 数据包限流器实时小面板：基于独立 {@link HudCanvas} 矢量绘制工具渲染普通黑色半透明圆角卡片、
 * 抗锯齿实时折线曲线与下方渐变面积填充，在 26.1.2–26.4.1（含 OpenGL 与 Vulkan）均保持平滑锐利。
 */
public final class PacketLimiterHud {
    private static final int PANEL_WIDTH = 156;
    private static final int PANEL_HEIGHT = 60;
    private static final float PANEL_RADIUS = 4.0F;
    private static final int PADDING_X = 7;
    private static final float PLOT_HEIGHT = 25.0F;

    private static final int SHADOW_COLOR = 0x48000000;
    private static final int BG_COLOR = 0x980A0C10;
    private static final int PLOT_BG_COLOR = 0x66000000;
    private static final int GRID_LINE_COLOR = 0x22FFFFFF;
    private static final int BORDER_NORMAL = 0x55FFFFFF;
    private static final int BORDER_THROTTLE = 0xCCFFAA22;
    private static final int BORDER_DROP = 0xEEFF5555;

    private static final int TEXT_PRIMARY = 0xFFFFFFFF;
    private static final int TEXT_MUTED = 0xFFBBBBBB;
    private static final int TEXT_WARN = 0xFFFFCC44;
    private static final int TEXT_DANGER = 0xFFFF6666;
    private static final int TEXT_OK = 0xFF5CE686;

    private static final int LIMIT_LINE_COLOR = 0x99FF6666;

    // 主线程渲染复用的采样与曲线坐标缓冲，避免每帧分配数组
    private static final int[] HISTORY_BUF = new int[PacketLimiterEngine.HISTORY_CAPACITY];
    private static final float[] CURVE_X = new float[PacketLimiterEngine.HISTORY_CAPACITY];
    private static final float[] CURVE_Y = new float[PacketLimiterEngine.HISTORY_CAPACITY];
    private static final int[] LINE_COLORS = new int[PacketLimiterEngine.HISTORY_CAPACITY];
    private static final int[] FILL_TOP_COLORS = new int[PacketLimiterEngine.HISTORY_CAPACITY];
    private static final int[] FILL_BOT_COLORS = new int[PacketLimiterEngine.HISTORY_CAPACITY];

    private PacketLimiterHud() {}

    public static void render(VDrawContext vdraw, PacketLimiterModule module, boolean hudHidden) {
        if (hudHidden || module == null || !module.enable.get()) {
            return;
        }
        HudDisplayMode mode = module.hudMode.get();
        if (mode == HudDisplayMode.OFF) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }

        PacketLimiterEngine.TelemetrySnapshot snap = PacketLimiterModule.SHARED_ENGINE.snapshot();
        if (mode == HudDisplayMode.ACTIVE_ONLY && !snap.isThrottlingOrQueued()) {
            return;
        }

        int guiW = mc.getWindow().getGuiScaledWidth();
        int guiH = mc.getWindow().getGuiScaledHeight();
        int x = resolveX(guiW, module.hudAnchor.get(), module.hudOffsetX.get());
        int y = resolveY(guiH, module.hudAnchor.get(), module.hudOffsetY.get());

        int borderColor = snap.droppingNow()
                ? BORDER_DROP
                : (snap.isThrottlingOrQueued() ? BORDER_THROTTLE : BORDER_NORMAL);
        boolean chinese = PluginSettingsModule.isChineseModuleNames();
        boolean passive = snap.singleplayerBypassed() || snap.serverExempt();

        try (HudCanvas hud = HudCanvas.of(vdraw)) {
            // 1. 柔和外投影 + 黑色半透明圆角底板 + 抗锯齿细边框
            hud.dropShadow(x, y, PANEL_WIDTH, PANEL_HEIGHT, PANEL_RADIUS, 3.5F, SHADOW_COLOR);
            hud.fillRoundedRect(x, y, PANEL_WIDTH, PANEL_HEIGHT, PANEL_RADIUS, BG_COLOR);
            hud.strokeRoundedRect(x, y, PANEL_WIDTH, PANEL_HEIGHT, PANEL_RADIUS, 1.0F, borderColor);

            // 状态圆点（含外圈淡光晕）
            int dotColor = resolveStatusDotColor(snap);
            float dotCx = x + PADDING_X + 2.5F;
            float dotCy = y + 9.0F;
            hud.fillCircle(dotCx, dotCy, 3.6F, HudCanvas.withAlpha(dotColor, 0x38));
            hud.fillCircle(dotCx, dotCy, 2.0F, dotColor);

            // 曲线内框底板与横向参考线
            float plotX = x + PADDING_X;
            float plotY = y + 29.0F;
            float plotW = PANEL_WIDTH - PADDING_X * 2.0F;
            float plotBaseY = plotY + PLOT_HEIGHT - 1.5F;
            hud.fillRoundedRect(plotX, plotY, plotW, PLOT_HEIGHT, 2.5F, PLOT_BG_COLOR);
            hud.line(
                    plotX + 2.0F,
                    plotY + PLOT_HEIGHT * 0.5F,
                    plotX + plotW - 2.0F,
                    plotY + PLOT_HEIGHT * 0.5F,
                    0.75F,
                    GRID_LINE_COLOR);

            int count = PacketLimiterModule.SHARED_ENGINE.copyHistory(HISTORY_BUF);
            int limit = Math.max(1, snap.effectiveLimit());
            int chartMax = Math.max(limit, Math.max(snap.peakPps(), 20));
            float scaleTop = Math.max(chartMax + Math.max(10.0F, chartMax * 0.14F), 20.0F);
            float usableH = PLOT_HEIGHT - 4.0F;

            // 上限参考虚线（仅多人有效限流时绘制）
            if (!passive) {
                float limitY = plotBaseY - (limit / scaleTop) * usableH;
                limitY = Math.max(plotY + 2.0F, Math.min(plotBaseY - 1.0F, limitY));
                hud.dashedLine(plotX + 2.0F, limitY, plotX + plotW - 2.0F, limitY, 0.9F, 3.5F, 2.5F, LIMIT_LINE_COLOR);
            }

            // 平滑抗锯齿曲线 + 渐变面积填充
            if (count > 0) {
                int slots = PacketLimiterEngine.HISTORY_CAPACITY;
                int offset = slots - count;
                float innerLeft = plotX + 2.0F;
                float innerW = plotW - 4.0F;
                for (int i = 0; i < count; i++) {
                    int val = HISTORY_BUF[i];
                    float t = slots <= 1 ? 1.0F : (float) (offset + i) / (float) (slots - 1);
                    CURVE_X[i] = innerLeft + t * innerW;
                    float ratioH = Math.min(1.0F, Math.max(0.0F, val / scaleTop));
                    CURVE_Y[i] = plotBaseY - ratioH * usableH;
                    int base = resolveCurveColor(val, limit, passive);
                    LINE_COLORS[i] = base;
                    FILL_TOP_COLORS[i] = HudCanvas.withAlpha(base, 0x52);
                    FILL_BOT_COLORS[i] = HudCanvas.withAlpha(base, 0x05);
                }

                if (count >= 2) {
                    hud.fillAreaChart(CURVE_X, CURVE_Y, FILL_TOP_COLORS, FILL_BOT_COLORS, count, plotBaseY);
                    hud.polyline(CURVE_X, CURVE_Y, LINE_COLORS, count, 1.4F);
                }

                // 末端实时亮点
                int last = count - 1;
                int lastColor = LINE_COLORS[last];
                hud.fillCircle(CURVE_X[last], CURVE_Y[last], 3.0F, HudCanvas.withAlpha(lastColor, 0x48));
                hud.fillCircle(CURVE_X[last], CURVE_Y[last], 1.5F, lastColor);
            }

            // 2. 文字层（调用 text 时自动先刷出上方全部矢量图形，确保文字位于最上层）
            String title = chinese ? "数据包限流器" : "PacketLimiter";
            hud.text(title, x + PADDING_X + 8.0F, y + 5.0F, TEXT_PRIMARY, true);

            String rightTag;
            int rightTagColor;
            if (snap.singleplayerBypassed()) {
                rightTag = chinese ? "单人跳过" : "SP";
                rightTagColor = TEXT_MUTED;
            } else if (snap.serverExempt()) {
                rightTag = chinese ? "本服豁免" : "EXEMPT";
                rightTagColor = TEXT_MUTED;
            } else if (snap.queuedTotal() > 0) {
                rightTag = "Q:" + snap.queuedTotal();
                rightTagColor = snap.droppingNow() ? TEXT_DANGER : TEXT_WARN;
            } else if (snap.droppingNow()) {
                rightTag = chinese ? "丢弃中" : "DROP";
                rightTagColor = TEXT_DANGER;
            } else if (snap.throttlingNow()) {
                rightTag = chinese ? "限流中" : "LIMIT";
                rightTagColor = TEXT_WARN;
            } else {
                rightTag = "Q:0";
                rightTagColor = TEXT_OK;
            }
            hud.textRight(rightTag, x + PANEL_WIDTH - PADDING_X, y + 5.0F, rightTagColor, true);

            String rateText = passive
                    ? (snap.currentPps() + " pps")
                    : (snap.currentPps() + " / " + snap.effectiveLimit() + " pps");
            hud.text(rateText, x + PADDING_X, y + 17.0F, resolveRateTextColor(snap), true);

            String subRight;
            int subRightColor;
            if (snap.droppingNow() && snap.totalDropped() > 0) {
                subRight = (chinese ? "丢 " : "Drop ") + snap.totalDropped();
                subRightColor = TEXT_DANGER;
            } else {
                subRight = (chinese ? "峰 " : "Pk ") + snap.peakPps();
                subRightColor = TEXT_MUTED;
            }
            hud.textRight(subRight, x + PANEL_WIDTH - PADDING_X, y + 17.0F, subRightColor, true);
        }
    }

    private static int resolveX(int guiW, HudAnchor anchor, int offsetX) {
        int raw = switch (anchor) {
            case TOP_RIGHT, BOTTOM_RIGHT -> guiW - PANEL_WIDTH - offsetX;
            case TOP_LEFT, BOTTOM_LEFT -> offsetX;
        };
        return Math.max(0, Math.min(Math.max(0, guiW - PANEL_WIDTH), raw));
    }

    private static int resolveY(int guiH, HudAnchor anchor, int offsetY) {
        int raw = switch (anchor) {
            case BOTTOM_LEFT, BOTTOM_RIGHT -> guiH - PANEL_HEIGHT - offsetY;
            case TOP_LEFT, TOP_RIGHT -> offsetY;
        };
        return Math.max(0, Math.min(Math.max(0, guiH - PANEL_HEIGHT), raw));
    }

    private static int resolveStatusDotColor(PacketLimiterEngine.TelemetrySnapshot snap) {
        if (snap.singleplayerBypassed() || snap.serverExempt()) {
            return 0xFF888888;
        }
        if (snap.droppingNow()) {
            return TEXT_DANGER;
        }
        if (snap.isThrottlingOrQueued()) {
            return TEXT_WARN;
        }
        return TEXT_OK;
    }

    private static int resolveRateTextColor(PacketLimiterEngine.TelemetrySnapshot snap) {
        if (snap.singleplayerBypassed() || snap.serverExempt()) {
            return TEXT_MUTED;
        }
        if (snap.droppingNow()) {
            return TEXT_DANGER;
        }
        if (snap.isThrottlingOrQueued() || snap.currentPps() >= snap.effectiveLimit() * 0.9F) {
            return TEXT_WARN;
        }
        return TEXT_PRIMARY;
    }

    private static int resolveCurveColor(int pps, int limit, boolean passive) {
        if (passive) {
            return 0xFF66BBFF;
        }
        float ratio = (float) pps / (float) Math.max(1, limit);
        if (ratio >= 0.92F) {
            return 0xFFFF5A5A;
        }
        if (ratio >= 0.65F) {
            return HudCanvas.lerpColor(0xFFFFCC44, 0xFFFF5A5A, (ratio - 0.65F) / 0.27F);
        }
        if (ratio >= 0.40F) {
            return HudCanvas.lerpColor(0xFF5CE686, 0xFFFFCC44, (ratio - 0.40F) / 0.25F);
        }
        return 0xFF5CE686;
    }
}
