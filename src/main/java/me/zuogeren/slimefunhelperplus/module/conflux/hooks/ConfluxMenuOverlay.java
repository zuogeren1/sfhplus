package me.zuogeren.slimefunhelperplus.module.conflux.hooks;

import net.minecraft.client.gui.Font;

/**
 * conflux-map 全屏位置菜单的扩展几何计算与辅助绘制。
 *
 * <p>自定义条目已并入 conflux 原生 {@code ButtonSpec} 列表并由原生按钮居中渲染文本；
 * 本类负责按 conflux 面板布局（内边距 3、按钮高 20、行距 22、1px 边框）向下延伸面板背景、
 * 判定扩展行点击与快捷键命中、按剩余宽度截断标签文本，并补画原生热键槽位之外的快捷键数字。
 */
public class ConfluxMenuOverlay {
    /** 以下布局与配色常量对齐 {@code FullscreenMapLocationMenu}（Bounds / drawPanel / drawHotkeyHints） */
    public static final int PANEL_PADDING = 3;
    public static final int BUTTON_HEIGHT = 20;
    public static final int BUTTON_PITCH = 22;
    public static final int BORDER = 1;
    public static final int HOTKEY_HINT_GAP = 7;
    /** 对齐原版 {@code AbstractButton.TEXT_MARGIN} */
    public static final int BUTTON_TEXT_MARGIN = 2;
    /** 居中按钮文本右缘与右侧快捷键数字之间的最小间距 */
    public static final int HOTKEY_TEXT_GAP = 2;
    public static final int MAX_ENTRIES = 6;

    /** 单键可触发的最大数字槽位；超出 9 的条目不显示快捷键数字，仍支持鼠标点击 */
    public static final int MAX_HOTKEY_DIGIT = 9;

    public static final int PANEL_BACKGROUND = 0xF0181822;
    public static final int PANEL_BORDER = 0xFF9A9AA8;
    public static final int HOTKEY_COLOR = 0xFF55FF55;

    /** 数字键 1 的键码（26.1/26.2 为 GLFW 49，26.3+ 为 SDL 30），第 n 键为 {@code DIGIT_KEY_1 + n - 1} */
    public static final int DIGIT_KEY_1 = com.mojang.blaze3d.platform.InputConstants.KEY_1;

    /** 返回第 {@code index} 条自定义行对应的快捷键数字（顺接在原生条目之后）。 */
    public static int hotkeyDigit(int nativeCount, int index) {
        return nativeSlotCount(nativeCount) + index + 1;
    }

    /** 原生条目占用的快捷键槽位数（至少为 1，避免退化为 0 号槽）。 */
    public static int nativeSlotCount(int nativeCount) {
        return Math.max(1, nativeCount);
    }

    /** 返回第 {@code index} 行的快捷键数字文本；超出单键范围（1~9）时返回空串。 */
    public static String hotkeyLabel(int nativeCount, int index) {
        if (index < 0 || index >= MAX_ENTRIES) {
            return "";
        }
        int digit = hotkeyDigit(nativeCount, index);
        return digit > MAX_HOTKEY_DIGIT ? "" : Integer.toString(digit);
    }

    /** 将数字键码映射为自定义行下标；未命中时返回 -1。 */
    public static int hotkeyIndex(int nativeCount, int key) {
        int digit = key - DIGIT_KEY_1 + 1;
        if (digit < 1 || digit > 9) {
            return -1;
        }
        int index = digit - nativeSlotCount(nativeCount) - 1;
        return index >= 0 && index < MAX_ENTRIES ? index : -1;
    }

    /** 绘制与 conflux 面板一致的背景与 1px 边框。 */
    private static void drawBox(int left, int top, int right, int bottom, ConfluxMapOverlay.RectFiller filler) {
        filler.fill(left, top, right, bottom, PANEL_BACKGROUND);
        filler.fill(left, top, right, top + BORDER, PANEL_BORDER);
        filler.fill(left, bottom - BORDER, right, bottom, PANEL_BORDER);
        filler.fill(left, top + BORDER, left + BORDER, bottom - BORDER, PANEL_BORDER);
        filler.fill(right - BORDER, top + BORDER, right, bottom - BORDER, PANEL_BORDER);
    }

    /** 计算第 {@code index} 行按钮的屏幕 Y（对齐 {@code Bounds.buttonY}）。 */
    public static int rowY(int boundsY, int index) {
        return boundsY + PANEL_PADDING + BUTTON_PITCH * index;
    }

    /** 按钮左边界 X（对齐 {@code Bounds.buttonX}）。 */
    public static int rowX(int boundsX) {
        return boundsX + PANEL_PADDING;
    }

    /** 按钮宽度（对齐 {@code Bounds.buttonWidth}）。 */
    public static int rowWidth(int panelWidth) {
        return panelWidth - PANEL_PADDING * 2;
    }

    /** 容纳 {@code totalRows} 行时的面板底边 Y（含底部内边距）。 */
    public static int contentBottom(int boundsY, int totalRows) {
        if (totalRows <= 0) {
            return boundsY;
        }
        return rowY(boundsY, totalRows - 1) + BUTTON_HEIGHT + PANEL_PADDING;
    }

    /**
     * 计算延伸后包含全部原生与自定义行的面板底边。
     *
     * <p>同时参考 {@code boundsY + nativeHeight} 与原生按钮实际底边：conflux 的 {@code place()}
     * 按 actions 数量算高度，而按钮列表可能剔除部分条目，取较大值可避免延伸区域与原生行间留缝。
     */
    public static int extendedPanelBottom(int boundsY, int nativeHeight, int nativeCount, int ourRows) {
        int current = boundsY + nativeHeight;
        if (nativeCount > 0) {
            current = Math.max(current, contentBottom(boundsY, nativeCount));
        }
        if (ourRows <= 0) {
            return current;
        }
        return Math.max(current, contentBottom(boundsY, nativeCount + ourRows));
    }

    /**
     * 将 conflux 面板背景与边框向下延伸以覆盖自定义行。
     * 从最后一个原生按钮上沿重绘至新底边（原生按钮随后由控件层绘制，不会被遮挡）。
     *
     * @return 实际绘制了延伸块返回 {@code true}，原面板已足够高返回 {@code false}
     */
    public static boolean drawPanelExtension(
            int boundsX,
            int boundsY,
            int panelWidth,
            int nativeHeight,
            int nativeCount,
            int ourRows,
            ConfluxMapOverlay.RectFiller filler) {
        if (filler == null || panelWidth <= 0 || nativeHeight <= 0 || ourRows <= 0) {
            return false;
        }
        int neededBottom = extendedPanelBottom(boundsY, nativeHeight, nativeCount, ourRows);
        if (neededBottom <= boundsY + nativeHeight) {
            return false;
        }
        int start = boundsY + BORDER;
        if (nativeCount > 0) {
            start = Math.max(start, rowY(boundsY, nativeCount - 1));
        }
        drawBox(boundsX, start, boundsX + panelWidth, neededBottom, filler);
        return true;
    }

    /** 判断鼠标是否落在第 {@code index} 条自定义行内。 */
    public static boolean isOverRow(
            int boundsX, int boundsY, int panelWidth, int nativeCount, int index, double mouseX, double mouseY) {
        int rowIndex = nativeCount + index;
        int left = rowX(boundsX);
        int right = left + rowWidth(panelWidth);
        int top = rowY(boundsY, rowIndex);
        int bottom = top + BUTTON_HEIGHT;
        return mouseX >= left && mouseX < right && mouseY >= top && mouseY < bottom;
    }

    /**
     * 判断鼠标是否落在扩展面板区域内（含行间距），供点击注入提前拦截，
     * 避免 conflux 因点在原生 {@code Bounds} 外而关闭菜单。
     */
    public static boolean isOverExtraRows(
            int boundsX, int boundsY, int panelWidth, int nativeHeight, int nativeCount, int rows,
            double mouseX, double mouseY) {
        if (rows <= 0 || panelWidth <= 0 || nativeCount <= 0) {
            return false;
        }
        // 起点取原生底边与首条扩展行上沿的较小值，兼容按钮被剔除导致原生高度高于实际按钮底边的情况
        int top = Math.min(boundsY + nativeHeight, rowY(boundsY, nativeCount));
        int bottom = extendedPanelBottom(boundsY, nativeHeight, nativeCount, rows);
        return mouseX >= boundsX && mouseX < boundsX + panelWidth && mouseY >= top && mouseY < bottom;
    }

    /** 计算快捷键数字的左边界 X（对齐 {@code drawHotkeyHints} 的 {@code panelRight - 3 - 4 - digitWidth}）。 */
    public static int hotkeyHintLeft(int panelRight, int digitWidth) {
        return panelRight - PANEL_PADDING - HOTKEY_HINT_GAP - digitWidth;
    }

    /**
     * 判断第 {@code index} 条自定义行的快捷键数字是否需要由本类补画。
     * conflux 原生仅绘制下标小于 {@code nativeHotkeySlots}（探测不到时为 0）的槽位，
     * 仅对超出该范围且不超过 {@link #MAX_HOTKEY_DIGIT} 的行补画，避免重复叠字。
     */
    public static boolean shouldDrawHotkeyDigit(int nativeCount, int index, int nativeHotkeySlots) {
        if (index < 0) {
            return false;
        }
        if (hotkeyDigit(nativeCount, index) > MAX_HOTKEY_DIGIT) {
            return false;
        }
        return nativeCount + index >= nativeHotkeySlots;
    }

    /** 统计需由本类补画快捷键数字的行数。 */
    public static int ownDigitRowCount(int nativeCount, int rows, int nativeHotkeySlots) {
        int count = 0;
        for (int i = 0; i < rows; ++i) {
            if (shouldDrawHotkeyDigit(nativeCount, i, nativeHotkeySlots)) {
                ++count;
            }
        }
        return count;
    }

    /**
     * 计算第 {@code index} 行居中文本的最大可用像素宽（取按钮左右内边距与右侧快捷键数字避让的较小值）。
     * 字体缺失或面板宽非法时返回 0。
     */
    public static int labelMaxWidth(int boundsX, int panelWidth, int nativeCount, int index, Font font) {
        if (font == null || panelWidth <= 0 || index < 0) {
            return 0;
        }
        int rowW = rowWidth(panelWidth);
        int byPadding = rowW - BUTTON_TEXT_MARGIN * 2;
        String hotkey = hotkeyLabel(nativeCount, index);
        if (hotkey.isEmpty()) {
            return Math.max(0, byPadding);
        }
        int center = rowX(boundsX) + rowW / 2;
        int byDigit = 2 * (hotkeyHintLeft(boundsX + panelWidth, font.width(hotkey)) - center) - HOTKEY_TEXT_GAP;
        return Math.max(0, Math.min(byPadding, byDigit));
    }

    /** 按像素宽截断按钮文本（需在构造 {@code ButtonSpec} 时完成，原生按钮渲染阶段无法介入）。 */
    public static String truncateLabel(String label, int maxWidth, Font font) {
        if (label == null || label.isEmpty() || font == null) {
            return label == null ? "" : label;
        }
        if (maxWidth <= 0) {
            // 无剩余宽度时返回空串，避免压住快捷键数字
            return "";
        }
        if (font.width(label) <= maxWidth) {
            return label;
        }
        try {
            return font.plainSubstrByWidth(label, maxWidth);
        } catch (Throwable ignored) {
            // 兜底按 9px/字估算截断
            return label.substring(0, Math.min(label.length(), Math.max(0, maxWidth / 9)));
        }
    }

    /**
     * 补画 conflux 未覆盖槽位的快捷键数字（行内文字由原生按钮自行渲染，不在此重复绘制）。
     *
     * @param nativeHotkeySlots conflux 原生绘制数字的槽位数，未知时为 0
     */
    public static void drawHotkeyDigits(
            int boundsX,
            int boundsY,
            int panelWidth,
            int nativeCount,
            int rows,
            int nativeHotkeySlots,
            Font font,
            ConfluxMapOverlay.TextDrawer drawer) {
        if (rows <= 0 || panelWidth <= 0 || font == null || drawer == null) {
            return;
        }
        int lines = Math.min(rows, MAX_ENTRIES);
        int panelRight = boundsX + panelWidth;
        for (int i = 0; i < lines; ++i) {
            if (!shouldDrawHotkeyDigit(nativeCount, i, nativeHotkeySlots)) {
                continue;
            }
            String hotkey = hotkeyLabel(nativeCount, i);
            if (hotkey.isEmpty()) {
                continue;
            }
            int lineTop = rowY(boundsY, nativeCount + i);
            int textY = lineTop + Math.max(0, (BUTTON_HEIGHT - font.lineHeight) / 2);
            drawer.draw(hotkey, hotkeyHintLeft(panelRight, font.width(hotkey)), textY, HOTKEY_COLOR);
        }
    }
}
