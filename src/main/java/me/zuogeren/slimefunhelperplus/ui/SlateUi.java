package me.zuogeren.slimefunhelperplus.ui;

import java.util.List;
import me.matl114.renderer.text.TextDrawer;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.util.hud.HudCanvas;
import net.minecraft.resources.Identifier;

/**
 * 极简石板工作台（Slate Workbench）独立 UI 绘制底座，专供非 NewClickGUI 的各类插件业务屏共用。
 *
 * <p>完全基于 {@link HudCanvas} 2D 矢量抗锯齿管线绘制，与 {@code NewClickGui} 终末地工业风彻底解耦：
 * 采用中性炭灰分层卡片、干练小圆角（6px 窗体 / 4px 卡片与按钮）、靛蓝重点色与高对比纯白主按钮，
 * 适合投影材料树、商店清单、小号控制台、网格选择器与半透明模型轮盘等高信息密度界面。
 */
public final class SlateUi {
    private SlateUi() {}

    // ==================== 风格色板（Slate Workbench） ====================

    /** 弹窗背后的柔和压暗遮罩。 */
    public static final int VEIL = 0x5A000000;

    /** 主窗口纵深微渐变底色。 */
    public static final int WIN_TOP = 0xF518181B;
    public static final int WIN_BOT = 0xF8131316;

    /** 顶部标题栏 / 底部状态栏纵深底色。 */
    public static final int HEADER_TOP = 0xFA1E1E23;
    public static final int HEADER_BOT = 0xFA19191D;

    /** 内嵌分层卡片与侧栏底色。 */
    public static final int CARD_TOP = 0xF2222227;
    public static final int CARD_BOT = 0xF51D1D22;

    /** 深槽（输入框、进度条底槽、列表子项内嵌盒）。 */
    public static final int FIELD_BG = 0xFF141418;

    /** 列表行交互态底色。 */
    public static final int ROW_ALT = 0x08FFFFFF;
    public static final int ROW_HOVER = 0x16FFFFFF;
    public static final int ROW_SELECTED = 0x26818CF8;

    /** 边框。 */
    public static final int BORDER = 0x1DFFFFFF;
    public static final int BORDER_STRONG = 0x38FFFFFF;

    /** 文字层级。 */
    public static final int INK = 0xFFFAFAFA;
    public static final int INK2 = 0xFFA1A1AA;
    public static final int INK_DIM = 0xFF71717A;

    /** 重点色与主操作按钮色。 */
    public static final int ACCENT = 0xFF818CF8;
    public static final int ACCENT_HOVER = 0xFF9AA3FB;
    public static final int ACCENT_SOFT = 0x2E818CF8;
    public static final int ACCENT_BORDER = 0xA8818CF8;
    public static final int ACCENT_FG = 0xFF111116;

    public static final int PRIMARY_BG = 0xFFFAFAFA;
    public static final int PRIMARY_HOVER = 0xFFE4E4E7;
    public static final int PRIMARY_FG = 0xFF111116;

    /** 语义状态色。 */
    public static final int OK = 0xFF4ADE80;
    public static final int OK_SOFT = 0x264ADE80;
    public static final int OK_BORDER = 0x8C4ADE80;

    public static final int WARN = 0xFFFACC15;
    public static final int WARN_SOFT = 0x26FACC15;
    public static final int WARN_BORDER = 0x8CFACC15;

    public static final int ERR = 0xFFFB7185;
    public static final int ERR_SOFT = 0x26FB7185;
    public static final int ERR_BORDER = 0x8CFB7185;

    /** 圆角规范。 */
    public static final float WIN_R = 6.0F;
    public static final float CARD_R = 4.5F;
    public static final float BTN_R = 3.5F;

    /** 按钮语义层级。 */
    public enum Tone {
        PRIMARY,
        ACCENT,
        SECONDARY,
        SUBTLE,
        SUCCESS,
        WARNING,
        DANGER
    }

    // ==================== 颜色与几何辅助 ====================

    public static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && my >= y && mx < x + w && my < y + h;
    }

    public static int mix(int a, int b, float t) {
        return HudCanvas.lerpColor(a, b, t);
    }

    public static int alpha(int color, float factor) {
        float clamped = Math.max(0.0F, Math.min(1.0F, factor));
        int a = Math.round(((color >>> 24) & 0xFF) * clamped);
        return HudCanvas.withAlpha(color, a);
    }

    // ==================== 容器与底板 ====================

    public static void fill(VDrawContext ctx, int x, int y, int w, int h, int color) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) {
            return;
        }
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRect(x, y, w, h, color);
        }
    }

    /** 全屏压暗背景遮罩。 */
    public static void backdrop(VDrawContext ctx, int width, int height) {
        backdrop(ctx, width, height, VEIL);
    }

    public static void backdrop(VDrawContext ctx, int width, int height, int veilColor) {
        if (width <= 0 || height <= 0 || (veilColor >>> 24) == 0) {
            return;
        }
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRect(0.0F, 0.0F, width, height, veilColor);
        }
    }

    /** 主窗口外壳：6px 圆角纵深微渐变底板 + 细边框。 */
    public static void window(VDrawContext ctx, int x, int y, int w, int h) {
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRoundedGradientV(x, y, w, h, WIN_R, WIN_TOP, WIN_BOT);
            hud.strokeRoundedRect(x, y, w, h, WIN_R, 1.0F, BORDER);
        }
    }

    /** 窗口顶部标题栏（上圆下直，自动贴合主窗体顶圆角）与底部分隔线。 */
    public static void headerBar(VDrawContext ctx, int x, int y, int w, int h) {
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRoundedGradientV(x + 1.0F, y + 1.0F, w - 2.0F, h - 1.0F, WIN_R - 1.0F, WIN_R - 1.0F, 0.0F, 0.0F,
                    HEADER_TOP, HEADER_BOT);
            hud.fillRect(x + 1.0F, y + h - 1.0F, w - 2.0F, 1.0F, BORDER);
        }
    }

    /** 带靛蓝状态圆点的标准顶栏标题。 */
    public static void headerTitle(VDrawContext ctx, int x, int y, int barH, String title, int dotColor) {
        float cy = y + barH * 0.5F;
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillCircle(x + 12.0F, cy, 3.0F, dotColor);
        }
        text(ctx, title, x + 21, y + (barH - lineH()) / 2, INK);
    }

    /** 带状态圆点与超长自动横向滚动的标准顶栏标题。 */
    public static void headerTitle(VDrawContext ctx, int x, int y, int barH, String title, int maxTitleW, int dotColor) {
        float cy = y + barH * 0.5F;
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillCircle(x + 12.0F, cy, 3.0F, dotColor);
        }
        marqueeText(ctx, title, x + 21, y + (barH - lineH()) / 2, maxTitleW, INK);
    }

    /** 窗口底部状态栏（上直下圆，自动贴合主窗体底圆角）。 */
    public static void footerBar(VDrawContext ctx, int x, int y, int w, int h, String left, String right) {
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRoundedRect(x + 1.0F, y, w - 2.0F, h - 1.0F, 0.0F, 0.0F, WIN_R - 1.0F, WIN_R - 1.0F, HEADER_BOT);
            hud.fillRect(x + 1.0F, y, w - 2.0F, 1.0F, BORDER);
        }
        int ty = y + (h - lineH()) / 2;
        if (left != null && !left.isEmpty()) {
            text(ctx, left, x + 10, ty, INK2);
        }
        if (right != null && !right.isEmpty()) {
            textRight(ctx, right, x + w - 10, ty, INK_DIM);
        }
    }

    /** 工作台分层卡片（4.5px 圆角微渐变 + 1px 细边框）。 */
    public static void card(VDrawContext ctx, int x, int y, int w, int h) {
        card(ctx, x, y, w, h, BORDER);
    }

    public static void card(VDrawContext ctx, int x, int y, int w, int h, int borderColor) {
        if (w <= 0 || h <= 0) {
            return;
        }
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRoundedGradientV(x, y, w, h, CARD_R, CARD_TOP, CARD_BOT);
            hud.strokeRoundedRect(x, y, w, h, CARD_R, 1.0F, borderColor);
        }
    }

    /** 深槽容器（输入框底板、日志控制台底板、统计小盒）。 */
    public static void insetBox(VDrawContext ctx, int x, int y, int w, int h, int borderColor) {
        if (w <= 0 || h <= 0) {
            return;
        }
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRoundedRect(x, y, w, h, BTN_R, FIELD_BG);
            hud.strokeRoundedRect(x, y, w, h, BTN_R, 1.0F, borderColor);
        }
    }

    public static void searchBox(VDrawContext ctx, int x, int y, int w, int h, boolean focused, boolean hovered) {
        int border = focused ? ACCENT_BORDER : (hovered ? BORDER_STRONG : BORDER);
        insetBox(ctx, x, y, w, h, border);
    }

    /** 列表行高亮背景（支持斑马底、悬停态与选中态左侧靛蓝指示条）。 */
    public static void rowBg(VDrawContext ctx, int x, int y, int w, int h, boolean selected, boolean hovered, boolean alt) {
        if (w <= 0 || h <= 0) {
            return;
        }
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            if (selected) {
                hud.fillRoundedRect(x, y, w, h, 3.0F, ROW_SELECTED);
                hud.fillRoundedRect(x + 1.0F, y + 3.0F, 2.5F, Math.max(4.0F, h - 6.0F), 1.25F, ACCENT);
            } else if (hovered) {
                hud.fillRoundedRect(x, y, w, h, 3.0F, ROW_HOVER);
            } else if (alt) {
                hud.fillRoundedRect(x, y, w, h, 3.0F, ROW_ALT);
            }
        }
    }

    // ==================== 控件 ====================

    public static void button(
            VDrawContext ctx, int x, int y, int w, int h, String label, Tone tone, boolean hovered, boolean enabled) {
        if (w <= 0 || h <= 0) {
            return;
        }
        int bg;
        int border;
        int fg;
        if (!enabled) {
            bg = 0x50222227;
            border = 0x14FFFFFF;
            fg = INK_DIM;
        } else {
            switch (tone) {
                case PRIMARY -> {
                    bg = hovered ? PRIMARY_HOVER : PRIMARY_BG;
                    border = 0;
                    fg = PRIMARY_FG;
                }
                case ACCENT -> {
                    bg = hovered ? ACCENT_HOVER : ACCENT;
                    border = 0;
                    fg = ACCENT_FG;
                }
                case SUCCESS -> {
                    bg = hovered ? 0x424ADE80 : OK_SOFT;
                    border = OK_BORDER;
                    fg = OK;
                }
                case WARNING -> {
                    bg = hovered ? 0x42FACC15 : WARN_SOFT;
                    border = WARN_BORDER;
                    fg = WARN;
                }
                case DANGER -> {
                    bg = hovered ? 0x44FB7185 : ERR_SOFT;
                    border = ERR_BORDER;
                    fg = ERR;
                }
                case SUBTLE -> {
                    bg = hovered ? 0x1FFFFFFF : 0;
                    border = hovered ? BORDER : 0;
                    fg = hovered ? INK : INK2;
                }
                default -> {
                    bg = hovered ? 0xFF2E2E36 : 0xFF24242B;
                    border = hovered ? BORDER_STRONG : BORDER;
                    fg = INK;
                }
            }
        }
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            if ((bg >>> 24) != 0) {
                hud.fillRoundedRect(x, y, w, h, BTN_R, bg);
            }
            if ((border >>> 24) != 0) {
                hud.strokeRoundedRect(x, y, w, h, BTN_R, 1.0F, border);
            }
        }
        if (label != null && !label.isEmpty()) {
            String drawn = ellipsis(label, Math.max(6, w - 8));
            textCenter(ctx, drawn, x + w / 2, y + (h - lineH()) / 2, fg);
        }
    }

    /** 分类胶囊标签页。 */
    public static void tab(VDrawContext ctx, int x, int y, int w, int h, String label, boolean active, boolean hovered) {
        int bg = active ? ACCENT_SOFT : (hovered ? 0x1AFFFFFF : FIELD_BG);
        int border = active ? ACCENT_BORDER : (hovered ? BORDER_STRONG : BORDER);
        int fg = active ? ACCENT : (hovered ? INK : INK2);
        pill(ctx, x, y, w, h, label, bg, border, fg);
    }

    /** 圆润胶囊徽章/标签。 */
    public static void pill(VDrawContext ctx, int x, int y, int w, int h, String label, int bg, int border, int fg) {
        if (w <= 0 || h <= 0) {
            return;
        }
        float r = Math.min(h * 0.5F, 8.0F);
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            if ((bg >>> 24) != 0) {
                hud.fillRoundedRect(x, y, w, h, r, bg);
            }
            if ((border >>> 24) != 0) {
                hud.strokeRoundedRect(x, y, w, h, r, 1.0F, border);
            }
        }
        if (label != null && !label.isEmpty()) {
            String drawn = ellipsis(label, Math.max(6, w - 6));
            textCenter(ctx, drawn, x + w / 2, y + (h - lineH()) / 2, fg);
        }
    }

    /** 面板外部浮动快捷开关按钮（供投影收集与缺少材料补全界面共用）。 */
    public static void quickButton(
            VDrawContext ctx, int x, int y, int w, int h, String label, boolean active, boolean hovered) {
        int bg = active
                ? (hovered ? 0x4A818CF8 : 0x36818CF8)
                : (hovered ? 0xEE2B2B33 : 0xE61C1C22);
        int border = active ? ACCENT : (hovered ? BORDER_STRONG : BORDER);
        int fg = active ? ACCENT : (hovered ? INK : INK2);
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRoundedRect(x, y, w, h, BTN_R, bg);
            hud.strokeRoundedRect(x, y, w, h, BTN_R, 1.0F, border);
            if (active) {
                hud.fillCircle(x + 7.0F, y + h * 0.5F, 2.2F, ACCENT);
            }
        }
        int padLeft = active ? 13 : 5;
        String drawn = ellipsis(label, Math.max(8, w - padLeft - 4));
        int tx = active
                ? x + padLeft + Math.max(0, (w - padLeft - 4 - textWidth(drawn)) / 2)
                : x + (w - textWidth(drawn)) / 2;
        text(ctx, drawn, tx, y + (h - lineH()) / 2, fg);
    }

    /** 圆角水平进度条。 */
    public static void progressBar(VDrawContext ctx, int x, int y, int w, int h, float ratio, int fillColor) {
        if (w <= 0 || h <= 0) {
            return;
        }
        float clamped = Math.max(0.0F, Math.min(1.0F, ratio));
        float r = h * 0.5F;
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRoundedRect(x, y, w, h, r, FIELD_BG);
            if (clamped > 0.001F) {
                float fw = Math.max(h, w * clamped);
                hud.fillRoundedRect(x, y, Math.min(w, fw), h, r, fillColor);
            }
        }
    }

    /** 列表行复选框（不可用画红叉，选中画靛蓝底与勾选折线，未选画空槽）。 */
    public static void checkbox(VDrawContext ctx, int x, int y, int size, boolean enabled, boolean checked) {
        if (size <= 0) {
            return;
        }
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            if (!enabled) {
                hud.fillRoundedRect(x, y, size, size, 2.5F, FIELD_BG);
                hud.strokeRoundedRect(x, y, size, size, 2.5F, 1.0F, BORDER);
                hud.line(x + 3.5F, y + 3.5F, x + size - 3.5F, y + size - 3.5F, 1.2F, ERR);
                hud.line(x + size - 3.5F, y + 3.5F, x + 3.5F, y + size - 3.5F, 1.2F, ERR);
            } else if (checked) {
                hud.fillRoundedRect(x, y, size, size, 2.5F, ACCENT);
                hud.line(x + size * 0.23F, y + size * 0.52F, x + size * 0.43F, y + size * 0.72F, 1.5F, ACCENT_FG);
                hud.line(x + size * 0.42F, y + size * 0.72F, x + size * 0.78F, y + size * 0.30F, 1.5F, ACCENT_FG);
            } else {
                hud.fillRoundedRect(x, y, size, size, 2.5F, FIELD_BG);
                hud.strokeRoundedRect(x, y, size, size, 2.5F, 1.0F, BORDER_STRONG);
            }
        }
    }

    /** 细腻圆角滚动条。 */
    public static void scrollbar(VDrawContext ctx, int x, int y, int h, int offset, int total, int visible) {
        if (total <= visible || h <= 10) {
            return;
        }
        int length = Math.max(14, (int) ((long) h * visible / total));
        int span = h - length;
        int maxOffset = Math.max(1, total - visible);
        int py = y + (int) ((long) span * Math.max(0, Math.min(maxOffset, offset)) / maxOffset);
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRoundedRect(x, y, 2.0F, h, 1.0F, 0x18FFFFFF);
            hud.fillRoundedRect(x - 0.5F, py, 3.0F, length, 1.5F, 0x80A1A1AA);
        }
    }

    /** 细分隔线。 */
    public static void divider(VDrawContext ctx, int x, int y, int w) {
        fill(ctx, x, y, w, 1, BORDER);
    }

    public static void vDivider(VDrawContext ctx, int x, int y, int h) {
        fill(ctx, x, y, 1, h, BORDER);
    }

    public static void dot(VDrawContext ctx, float cx, float cy, float radius, int color) {
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillCircle(cx, cy, radius, color);
        }
    }

    /** 贴图铺满矩形（如 YSM 卡片底图）。 */
    public static void image(VDrawContext ctx, Identifier texture, int x, int y, int w, int h) {
        if (texture == null || w <= 0 || h <= 0) {
            return;
        }
        ctx.drawTexturedQuad(texture, x, x + w, y, y + h, 0, 0.0F, 1.0F, 0.0F, 1.0F);
    }

    /** 圆角悬停说明框。 */
    public static void tooltip(
            VDrawContext ctx, List<String> lines, int mouseX, int mouseY, int screenW, int screenH) {
        if (lines == null || lines.isEmpty()) {
            return;
        }
        int rowH = lineH() + 2;
        int width = 0;
        for (String line : lines) {
            width = Math.max(width, textWidth(line));
        }
        width += 16;
        int height = lines.size() * rowH + 10;
        int x = Math.max(8, Math.min(screenW - width - 8, mouseX + 12));
        int y = Math.max(8, Math.min(screenH - height - 8, mouseY + 12));
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRoundedGradientV(x, y, width, height, CARD_R, 0xFA23232A, 0xFA1A1A20);
            hud.strokeRoundedRect(x, y, width, height, CARD_R, 1.0F, BORDER_STRONG);
            hud.fillRoundedRect(x + 1.0F, y + 4.0F, 2.5F, Math.max(4.0F, height - 8.0F), 1.25F, ACCENT);
        }
        int ty = y + 5;
        for (String line : lines) {
            text(ctx, line, x + 9, ty, INK);
            ty += rowH;
        }
    }

    // ==================== 排版与文本 ====================

    public static TextDrawer font() {
        return UiText.font();
    }

    public static int lineH() {
        return UiText.lineH();
    }

    public static int textWidth(String text) {
        return UiText.textWidth(text);
    }

    public static void text(VDrawContext ctx, String text, int x, int y, int color) {
        UiText.text(ctx, text, x, y, color);
    }

    /** 单行超宽文本自动横向往复滚动，未超宽时直接绘制。 */
    public static void marqueeText(VDrawContext ctx, String text, int x, int y, int maxWidth, int color) {
        UiText.marqueeText(ctx, text, x, y, maxWidth, color, true, true);
    }

    public static void textCenter(VDrawContext ctx, String text, int centerX, int y, int color) {
        UiText.textCenter(ctx, text, centerX, y, color);
    }

    public static void textRight(VDrawContext ctx, String text, int rightX, int y, int color) {
        UiText.textRight(ctx, text, rightX, y, color);
    }

    public static List<String> wrap(String text, int maxWidth) {
        return UiText.wrap(text, maxWidth);
    }

    public static String ellipsis(String text, int maxWidth) {
        return UiText.ellipsis(text, maxWidth);
    }
}
