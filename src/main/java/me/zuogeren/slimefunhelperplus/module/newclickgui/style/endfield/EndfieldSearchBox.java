package me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield;

import me.matl114.versioned.api.VDrawContext;
import net.minecraft.client.gui.components.EditBox;

/**
 * 终末地主题 {@code //} 搜索框的统一矢量外壳与 {@link EditBox} 对齐计算。
 *
 * <p>底板、边框、聚焦强调条与 {@code //} 前缀由此绘制，实际输入由原版 {@link EditBox} 负责，
 * 避免各配置页重复手写偏移量导致前缀与文字重叠。
 */
public final class EndfieldSearchBox {
    public static final int DEFAULT_H = 13;
    private static final int PREFIX_PAD = 4;

    private EndfieldSearchBox() {}

    /** {@code //} 前缀连同右侧留白的像素宽度。 */
    public static int prefixWidth() {
        return Ef.trackedWidth("//", 1) + PREFIX_PAD;
    }

    /** 原版 {@link EditBox} 相对搜索框外沿的 X 坐标。 */
    public static int editX(int boxX) {
        return boxX + 4 + prefixWidth();
    }

    /** 原版 {@link EditBox} 相对搜索框外沿的 Y 坐标。 */
    public static int editY(int boxY, int boxH) {
        return boxY + Math.max(2, (boxH - 9) / 2);
    }

    /** 原版 {@link EditBox} 的可用宽度。 */
    public static int editWidth(int boxW) {
        return Math.max(24, boxW - 8 - prefixWidth());
    }

    /** 绘制标准切角搜索框外壳（聚焦时底部压 2px 强调条，并同步输入框前景色）。 */
    public static void paint(
            VDrawContext ctx, EfCanvas.Palette p, int x, int y, int w, int h, int bg, EditBox box) {
        paint(ctx, p, x, y, w, h, bg, box, false, null);
    }

    /** 绘制搜索框外壳（支持悬停高亮与空值占位文字）。 */
    public static void paint(
            VDrawContext ctx, EfCanvas.Palette p, int x, int y, int w, int h,
            int bg, EditBox box, boolean hovered, String placeholder) {
        boolean focused = box != null && box.isFocused();
        Ef.cutFill(ctx, x, y, w, h, bg, p.cut());
        Ef.cutOutline(ctx, x, y, w, h, focused ? p.ink() : (hovered ? p.ink2() : p.rule()), p.cut());
        if (focused) {
            Ef.fill(ctx, x + 1, y + h - 2, w - 2, 2, p.trace());
        }
        int textY = editY(y, h);
        Ef.tracked(ctx, "//", x + 4, textY, p.ink2(), 1);
        if (box != null) {
            box.setTextColor(p.ink());
        }
        if (placeholder != null && !placeholder.isEmpty() && (box == null || box.getValue().isEmpty())) {
            Ef.text(ctx, placeholder, editX(x), textY, p.ink2());
        }
    }
}
