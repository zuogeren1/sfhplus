package me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield;

import java.awt.Color;
import java.util.function.IntConsumer;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.module.newclickgui.core.ValueCodec;
import me.zuogeren.slimefunhelperplus.util.hud.HudCanvas;

/**
 * 终末地风格页面共用的内嵌连续渐变 HSB 调色盘浮层。
 *
 * <p>铺在色块下方（放不下则翻到上方），通过 {@link HudCanvas} 以三层纯色/线性透明渐变精确合成连续 SV 色板
 * 与 6 段连续色相条，外配双层抗锯齿圆形取色准星与连续浮点坐标采样。
 */
public final class EndfieldColorPalette {
    private static final int SV_W = 108;
    private static final int SV_H = 68;
    private static final int HUE_H = 11;
    private static final int GAP = 5;
    private static final int PAD = 8;
    private static final int HEAD = 14;
    private static final int[] HUE_STOPS = {
        0xFFFF0000, 0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF, 0xFF0000FF, 0xFFFF00FF, 0xFFFF0000
    };

    private Object target;
    private int anchorX;
    private int anchorW;
    private int rowY;

    public record Box(int x, int y, int w, int h, int svX, int svY, int hueX, int hueY) {
        public boolean contains(int mouseX, int mouseY) {
            return mouseX >= x && mouseX <= x + w && mouseY >= y && mouseY <= y + h;
        }
    }

    public void open(Object target, int anchorX, int anchorW, int rowY) {
        this.target = target;
        this.anchorX = anchorX;
        this.anchorW = anchorW;
        this.rowY = rowY;
    }

    public void close() {
        this.target = null;
    }

    public boolean isOpen() {
        return target != null;
    }

    public Object target() {
        return target;
    }

    public Box box(int winX, int winY, int winW, int winH, int rowH) {
        int headW = Ef.trackedWideWidth("// COLOR", 1, 1.2F) + GAP * 2 + Ef.textWidth("#RRGGBB");
        int w = PAD * 2 + Math.max(SV_W, headW);
        int h = PAD * 2 + HEAD + SV_H + GAP + HUE_H;
        int x = Math.max(winX + 4, Math.min(winX + winW - 4 - w, anchorX + anchorW - w));
        int y = rowY + rowH + 2;
        if (y + h > winY + winH - 4) {
            y = rowY - h - 2;
        }
        y = Math.max(winY + 4, Math.min(winY + winH - 4 - h, y));
        int svX = x + PAD;
        int svY = y + PAD + HEAD;
        return new Box(x, y, w, h, svX, svY, svX, svY + SV_H + GAP);
    }

    /** 绘制连续渐变调色盘；鼠标悬停在调色盘上时返回 {@code true}，调用方据此屏蔽底下行提示。 */
    public boolean paint(
            VDrawContext ctx, EfCanvas.Palette p, int winX, int winY, int winW, int winH, int rowH,
            int rgb, int mouseX, int mouseY) {
        if (target == null) {
            return false;
        }
        Box box = box(winX, winY, winW, winH, rowH);
        float[] hsb = hsbOf(rgb);
        int pureHue = opaque(Color.HSBtoRGB(hsb[0], 1.0F, 1.0F));
        int border = EndfieldWidgets.isDarkPalette(p) ? 0x40FFFFFF : 0x38000000;

        EndfieldWidgets.paintPopupSurface(ctx, p, box.x(), box.y(), box.w(), box.h(), Ef.CUT_PANEL, EfCanvas.Corner.BR);
        Ef.trackedWide(ctx, "// COLOR", box.x() + PAD, box.y() + PAD - 3, p.ink2(), 1, 1.2F);
        String hex = ValueCodec.hexOf(rgb);
        Ef.text(ctx, hex, box.x() + box.w() - PAD - Ef.textWidth(hex), box.y() + PAD - 3, p.ink());

        float svX = box.svX();
        float svY = box.svY();
        float hueX = box.hueX();
        float hueY = box.hueY();
        float pickX = svX + clamp01(hsb[1]) * SV_W;
        float pickY = svY + (1.0F - clamp01(hsb[2])) * SV_H;
        float hueMarkX = hueX + clamp01(hsb[0]) * SV_W;

        try (HudCanvas hud = HudCanvas.of(ctx)) {
            // 三层叠加精确等价于 HSV 公式 V * ((1 - S) * White + S * Hue)，无三角形对角插值畸变
            hud.fillRect(svX, svY, SV_W, SV_H, pureHue);
            hud.fillGradientH(svX, svY, SV_W, SV_H, 0xFFFFFFFF, 0x00FFFFFF);
            hud.fillGradientV(svX, svY, SV_W, SV_H, 0x00000000, 0xFF000000);
            hud.strokeRect(svX, svY, SV_W, SV_H, 1.0F, border);

            // 双层抗锯齿空心准星：在纯白或纯黑区域均清晰可辨
            hud.strokeCircle(pickX, pickY, 3.6F, 1.6F, 0xDD000000);
            hud.strokeCircle(pickX, pickY, 3.0F, 1.1F, 0xFFFFFFFF);

            // 6 段平滑彩虹色相条
            float segW = SV_W / 6.0F;
            for (int i = 0; i < 6; i++) {
                float sx0 = hueX + i * segW;
                float sx1 = (i == 5) ? (hueX + SV_W) : (hueX + (i + 1) * segW);
                hud.fillGradientH(sx0, hueY, sx1 - sx0, HUE_H, HUE_STOPS[i], HUE_STOPS[i + 1]);
            }
            hud.strokeRect(hueX, hueY, SV_W, HUE_H, 1.0F, border);

            // 色相游标（外黑内白竖条）
            hud.fillRect(hueMarkX - 1.75F, hueY - 1.5F, 3.5F, HUE_H + 3.0F, 0xDD000000);
            hud.fillRect(hueMarkX - 1.0F, hueY - 0.5F, 2.0F, HUE_H + 1.0F, 0xFFFFFFFF);
        }

        return box.contains(mouseX, mouseY);
    }

    /** 处理调色盘点击：点在面板内返回 {@code true}（左键连续浮点采色）；点在面板外不关闭由调用方决定后续。 */
    public boolean click(
            int winX, int winY, int winW, int winH, int rowH, int currentRgb,
            int mouseX, int mouseY, int button, IntConsumer onPick) {
        if (target == null) {
            return false;
        }
        Box box = box(winX, winY, winW, winH, rowH);
        if (!box.contains(mouseX, mouseY)) {
            return false;
        }
        if (button != 0) {
            return true;
        }
        float[] hsb = hsbOf(currentRgb);
        if (mouseX >= box.hueX() && mouseX <= box.hueX() + SV_W
                && mouseY >= box.hueY() - 2 && mouseY <= box.hueY() + HUE_H + 2) {
            float hue = clamp01((mouseX - box.hueX()) / (float) SV_W);
            onPick.accept(Color.HSBtoRGB(hue, hsb[1], hsb[2]));
            return true;
        }
        if (mouseX >= box.svX() && mouseX <= box.svX() + SV_W
                && mouseY >= box.svY() && mouseY <= box.svY() + SV_H) {
            float sat = clamp01((mouseX - box.svX()) / (float) SV_W);
            float val = 1.0F - clamp01((mouseY - box.svY()) / (float) SV_H);
            onPick.accept(Color.HSBtoRGB(hsb[0], sat, val));
        }
        return true;
    }

    private static float clamp01(float v) {
        return Math.max(0.0F, Math.min(1.0F, v));
    }

    private static float[] hsbOf(int rgb) {
        return Color.RGBtoHSB((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, null);
    }

    private static int opaque(int rgb) {
        return 0xFF000000 | (rgb & 0xFFFFFF);
    }
}
