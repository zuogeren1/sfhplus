package me.zuogeren.slimefunhelperplus.ui;

import java.util.ArrayList;
import java.util.List;
import me.matl114.renderer.text.TextDrawer;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;

/**
 * 跨风格共用的无状态文字测量、换行、省略与超宽自动横向滚动工具。
 *
 * <p>供终末地主题绘图底座与 {@link SlateUi} 共同委托，避免两套界面底座各自维护重复排版逻辑且保持零交叉耦合。
 */
public final class UiText {
    private UiText() {}

    public static TextDrawer font() {
        return HostControls.textDrawer();
    }

    public static int lineH() {
        return lineH(true);
    }

    /** 当前生效字体的行高；开启字体优化时按自定义字体实际高度取整，否则回退原版 {@code fontHeight}。 */
    public static int lineH(boolean fontOptimize) {
        if (!fontOptimize) {
            return Math.max(9, font().fontHeight());
        }
        return Math.max(9, (int) Math.ceil(font().getTextHeight()));
    }

    public static int textWidth(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return font().getWidth(text);
    }

    public static void text(VDrawContext ctx, String text, int x, int y, int color) {
        if (text == null || text.isEmpty()) {
            return;
        }
        ctx.drawText(font(), text, x, y, color, false);
    }

    public static void textCenter(VDrawContext ctx, String text, int centerX, int y, int color) {
        if (text == null || text.isEmpty()) {
            return;
        }
        text(ctx, text, centerX - textWidth(text) / 2, y, color);
    }

    public static void textRight(VDrawContext ctx, String text, int rightX, int y, int color) {
        if (text == null || text.isEmpty()) {
            return;
        }
        text(ctx, text, rightX - textWidth(text), y, color);
    }

    /** 单行超宽文本自动横向往复滚动；未超宽时直接绘制，关闭动效时回退省略号截断。 */
    public static void marqueeText(
            VDrawContext ctx,
            String text,
            int x,
            int y,
            int maxWidth,
            int color,
            boolean animated,
            boolean fontOptimize) {
        if (text == null || text.isEmpty() || maxWidth <= 0) {
            return;
        }
        int fullW = textWidth(text);
        if (fullW <= maxWidth) {
            text(ctx, text, x, y, color);
            return;
        }
        if (!animated) {
            text(ctx, ellipsis(text, maxWidth), x, y, color);
            return;
        }
        float offset = SmoothScroll.marqueeOffset(fullW - maxWidth);
        int padY = 3;
        ctx.enableScissor(x, y - padY, x + maxWidth, y + lineH(fontOptimize) + padY);
        ctx.getMatrices().pushMatrix();
        try {
            ctx.getMatrices().translate(-offset, 0.0F);
            text(ctx, text, x, y, color);
        } finally {
            ctx.getMatrices().popMatrix();
            ctx.disableScissor();
        }
    }

    /** 按像素宽逐字折行，支持显式换行符与中英混排。 */
    public static List<String> wrap(String text, int maxWidth) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty() || maxWidth <= 0) {
            return out;
        }
        StringBuilder line = new StringBuilder();
        int w = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n') {
                out.add(line.toString());
                line.setLength(0);
                w = 0;
                continue;
            }
            int cw = textWidth(String.valueOf(c));
            if (w + cw > maxWidth && line.length() > 0) {
                out.add(line.toString());
                line.setLength(0);
                w = 0;
            }
            line.append(c);
            w += cw;
        }
        if (line.length() > 0) {
            out.add(line.toString());
        }
        return out;
    }

    /** 超宽文本按像素宽截断并追加省略号。 */
    public static String ellipsis(String text, int maxWidth) {
        if (text == null) {
            return "";
        }
        if (textWidth(text) <= maxWidth) {
            return text;
        }
        String dots = "...";
        int limit = maxWidth - textWidth(dots);
        StringBuilder sb = new StringBuilder();
        int w = 0;
        for (int i = 0; i < text.length(); i++) {
            int cw = textWidth(String.valueOf(text.charAt(i)));
            if (w + cw > limit) {
                break;
            }
            sb.append(text.charAt(i));
            w += cw;
        }
        return sb + dots;
    }
}
