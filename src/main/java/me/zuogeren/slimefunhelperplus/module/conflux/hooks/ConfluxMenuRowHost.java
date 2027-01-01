package me.zuogeren.slimefunhelperplus.module.conflux.hooks;

import java.util.List;

/**
 * 全屏地图界面暴露给位置菜单控制器的追加菜单行回调。
 *
 * <p>conflux 0.1.16+ 由 {@code MapLocationMenuController} 构建按钮列表，而计算截断宽度所需的
 * {@code FullscreenMapLocationMenu$Bounds} 为屏幕侧包级私有类型；由屏幕 mixin 实现本接口、
 * 控制器 mixin 在列表生成时回调，既能在控制器侧追加条目，又保持包级私有访问在屏幕类内完成。
 */
public interface ConfluxMenuRowHost {
    /**
     * 将自定义条目就地追加到按钮列表末尾。
     *
     * @param specs       控制器生成的 {@code List<ButtonSpec>}
     * @param nativeCount 追加前的原生条目数
     */
    void slimefunhelper$appendMenuRows(List<?> specs, int nativeCount);
}
