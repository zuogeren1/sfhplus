package me.zuogeren.slimefunhelperplus.module.hotbar;

/**
 * 扩展快捷栏中每一栏对应的原始背包行。
 *
 * <p>序号与 {@link net.minecraft.world.entity.player.Inventory} 的 36 格下标对齐：
 * 0..8 为原版快捷栏，9..17 为背包上行，18..26 为背包中行，27..35 为背包下行。
 */
public enum HotbarRowType {
    HOTBAR(0),
    BACKPACK_BOTTOM(3),
    BACKPACK_MIDDLE(2),
    BACKPACK_TOP(1);

    private final int initialPhysicalRow;

    HotbarRowType(int initialPhysicalRow) {
        this.initialPhysicalRow = initialPhysicalRow;
    }

    public int initialPhysicalRow() {
        return initialPhysicalRow;
    }

    public static HotbarRowType byInitialPhysicalRow(int physicalRow) {
        for (HotbarRowType value : values()) {
            if (value.initialPhysicalRow == physicalRow) {
                return value;
            }
        }
        return HOTBAR;
    }
}
