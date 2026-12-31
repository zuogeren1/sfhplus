package me.zuogeren.slimefunhelperplus.module.custommodel.ui;

import me.zuogeren.slimefunhelperplus.ui.SlateUi;

/**
 * 动画轮盘版式与极简石板工作台配色：一页 8 个矢量扇环围成一圈，槽间留 2° 缝隙，悬停向外鼓出一圈。
 *
 * <p>比例照 YSM 客户端轮盘取（内圈 26 / 外圈 106 / 文字半径 66）：中间留空不挡角色，
 * 整体按设计尺寸等比缩到当前窗口，字号不随窗口缩小以保证可读性。
 */
public final class RouletteTheme {

    private RouletteTheme() {}

    /** 一页的槽位数。 */
    public static final int SLOTS = 8;
    /** 相邻两格的夹角（弧度）。 */
    public static final double SLOT_ANGLE = Math.PI * 2.0D / SLOTS;
    /** 每格两侧各让出的角度（弧度）。 */
    public static final double SLOT_GAP = Math.toRadians(2.0D);
    /** 第 0 格的中心方向：+X 再转半格，第一格落在右下方。 */
    public static final double FIRST_ANGLE = SLOT_ANGLE / 2.0D;

    public static final float WHEEL_INNER_R = 26.0F;
    public static final float WHEEL_OUTER_R = 106.0F;
    /** 悬停时外沿多鼓出来的一圈。 */
    public static final float WHEEL_HOVER_R = 116.0F;
    /** 文字与圆心之间的距离：落在扇区中部。 */
    public static final float LABEL_R = 66.0F;

    /** 轮盘、两侧箭头、页码都落在这个设计框里，窗口比它小时整体缩。 */
    public static final int DESIGN_WIDTH = 300;
    public static final int DESIGN_HEIGHT = 280;
    public static final float MIN_SCALE = 0.5F;

    /** 翻页箭头：边长固定，缩到很小的窗口上也不至于点不中。 */
    public static final int ARROW_SIZE = 22;
    /** 箭头与轮盘外沿之间的空档。 */
    public static final int ARROW_GAP = 14;

    /** 背景轻压暗：选动作时保持背后角色清晰可见。 */
    public static final int VEIL = 0x3C000000;

    /** 普通扇环底色与细外弧边：半透明炭黑，不挡背后世界。 */
    public static final int SLICE = 0xC616161A;
    public static final int SLICE_HOVER = 0x62818CF8;
    public static final int SLICE_ACTIVE = SlateUi.ACCENT;
    public static final int SLICE_ACTIVE_HOVER = SlateUi.ACCENT_HOVER;
    /** 悬停扇区外扩唇边。 */
    public static final int SLICE_LIP = 0x82818CF8;

    /** 扇环外弧描边。 */
    public static final int RIM = 0x2AFFFFFF;
    public static final int RIM_ACTIVE = SlateUi.ACCENT;

    /** 圆心指示环。 */
    public static final int CENTER_BG = 0xD418181D;
    public static final int CENTER_RIM = 0x36FFFFFF;

    public static final int TEXT = SlateUi.INK;
    public static final int TEXT_DIM = SlateUi.INK2;
    public static final int TEXT_ACTIVE = SlateUi.ACCENT_FG;

    public static int labelInk(boolean active) {
        return active ? TEXT_ACTIVE : TEXT;
    }
}
