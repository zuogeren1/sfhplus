package me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield;

import java.util.List;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.module.newclickgui.NewClickGui;
import me.zuogeren.slimefunhelperplus.ui.SmoothScroll;

/**
 * 终末地主题通用下拉浮层：统一收拢几何计算（自动上下翻向、最大高度限制、窗口夹边）、
 * 平滑滚轮滚动、滚动条、悬停高亮、点击命中与裁剪绘制。
 */
public final class EndfieldDropdown {
    public static final int ROW_H = 13;
    public static final int MAX_ROWS = 12;
    private static final int PAD_V = 2;

    private final SmoothScroll scroll = new SmoothScroll();

    /** 一帧内下拉浮层的几何与滚动范围，绘制、命中与滚轮共用。 */
    public record Bounds(
            int x, int y, int w, int h,
            int listTopY, int viewH, int visible, int total, int maxScroll) {
        public boolean contains(int mx, int my) {
            return mx >= x && mx <= x + w && my >= y && my <= y + h;
        }
    }

    public void reset() {
        scroll.reset();
    }

    public int scrollOffset() {
        return scroll.intValue();
    }

    /**
     * 按锚点计算下拉矩形：默认贴在目标行下方，放不下时自动翻到上方并夹进 {@code [minTop, maxBottom]}。
     */
    public static Bounds layout(
            int x, int anchorBelowY, int anchorRowH, int width, int optionCount, int minTop, int maxBottom) {
        int visible = Math.min(optionCount, MAX_ROWS);
        int viewH = visible * ROW_H;
        int h = viewH + PAD_V * 2;
        int top = anchorBelowY;
        if (top + h > maxBottom) {
            top = Math.max(minTop, anchorBelowY - anchorRowH - h);
        }
        top = Math.max(minTop, Math.min(maxBottom - h, top));
        int maxScroll = Math.max(0, (optionCount - visible) * ROW_H);
        return new Bounds(x, top, width, h, top + PAD_V, viewH, visible, optionCount, maxScroll);
    }

    /**
     * 按右沿对齐的下拉矩形：贴在目标行下方并留 2px 间距，放不下时翻到上方并夹进窗口。
     */
    public static Bounds layoutRightAligned(
            int right, int rowY, int rowH, int width, int optionCount,
            int winX, int winW, int minTop, int maxBottom) {
        int x = Math.max(winX + 4, Math.min(winX + winW - 4 - width, right - width));
        int visible = Math.min(optionCount, MAX_ROWS);
        int viewH = visible * ROW_H;
        int h = viewH + PAD_V * 2;
        int top = rowY + rowH + 2;
        if (top + h > maxBottom) {
            top = rowY - h - 2;
        }
        top = Math.max(minTop, Math.min(maxBottom - h, top));
        int maxScroll = Math.max(0, (optionCount - visible) * ROW_H);
        return new Bounds(x, top, width, h, top + PAD_V, viewH, visible, optionCount, maxScroll);
    }

    /**
     * 绘制下拉浮层及溢出滚动条。
     *
     * @param activeIndex 当前选中项下标，无匹配时传 {@code -1}
     * @return 若鼠标悬停在被截断的选项上则返回其完整文本，否则返回 {@code null}
     */
    public String paint(
            VDrawContext ctx, EfCanvas.Palette p, Bounds box,
            List<String> labels, int activeIndex, int mouseX, int mouseY) {
        scroll.update(box.maxScroll(), NewClickGui.animations());
        int scrollPx = scroll.intValue();
        EndfieldWidgets.paintPopupSurface(ctx, p, box.x(), box.y(), box.w(), box.h(), p.cut(), EfCanvas.Corner.BR);

        String truncatedHover = null;
        int listBottomY = box.listTopY() + box.viewH();
        ctx.enableScissor(box.x() + 1, box.listTopY(), box.x() + box.w() - 1, listBottomY);
        try {
            int first = Math.max(0, scrollPx / ROW_H);
            for (int index = first; index < labels.size(); index++) {
                int oy = box.listTopY() + index * ROW_H - scrollPx;
                if (oy >= listBottomY) {
                    break;
                }
                if (oy + ROW_H <= box.listTopY()) {
                    continue;
                }
                boolean hover = mouseX >= box.x() && mouseX <= box.x() + box.w()
                        && mouseY >= Math.max(oy, box.listTopY()) && mouseY < Math.min(oy + ROW_H, listBottomY);
                boolean active = index == activeIndex;
                if (hover) {
                    Ef.fill(ctx, box.x() + 1, oy, box.w() - 2, ROW_H, Ef.mix(p.panel(), p.ink(), 0.08F));
                }
                if (active) {
                    Ef.fill(ctx, box.x() + 1, oy, 2, ROW_H, p.trace());
                }
                String label = labels.get(index);
                if (hover && Ef.textWidth(label) > box.w() - 14) {
                    truncatedHover = label;
                }
                Ef.marqueeText(ctx, label, box.x() + 8, oy + 3, box.w() - 14, active ? p.ink() : p.ink2());
            }
        } finally {
            ctx.disableScissor();
        }
        if (box.maxScroll() > 0) {
            int trackX = box.x() + box.w() - 3;
            int trackH = box.h() - PAD_V * 2;
            Ef.fill(ctx, trackX, box.listTopY(), 2, trackH, Ef.mix(p.panel(), p.ink(), 0.12F));
            int thumbH = Math.max(8, trackH * box.visible() / Math.max(1, box.total()));
            int thumbY = box.listTopY()
                    + (int) Math.round((trackH - thumbH) * (scrollPx / (double) Math.max(1, box.maxScroll())));
            Ef.fill(ctx, trackX, thumbY, 2, thumbH, p.ink2());
        }
        return truncatedHover;
    }

    /**
     * 点击命中判定：仅响应左键（{@code button == 0}），命中有效选项时返回其下标，否则返回 {@code -1}。
     */
    public int hitIndex(Bounds box, int mouseX, int mouseY, int button) {
        if (button != 0) {
            return -1;
        }
        if (mouseX < box.x() || mouseX > box.x() + box.w()
                || mouseY < box.listTopY() || mouseY >= box.listTopY() + box.viewH()) {
            return -1;
        }
        int index = (mouseY - box.listTopY() + scroll.intValue()) / ROW_H;
        return index >= 0 && index < box.total() ? index : -1;
    }

    /**
     * 滚轮事件：仅当鼠标位于浮层矩形内时消费并滚动。
     */
    public boolean wheel(Bounds box, double mouseX, double mouseY, double amount) {
        if (!box.contains((int) mouseX, (int) mouseY)) {
            return false;
        }
        if (box.maxScroll() > 0) {
            scroll.scrollBy(-Math.signum(amount) * ROW_H * 2.0D, box.maxScroll());
        }
        return true;
    }
}
