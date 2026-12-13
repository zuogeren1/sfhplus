package me.zuogeren.slimefunhelperplus.util;

import me.matl114.hooks.BaritoneHooks;
import me.matl114.utils.config.ValueAccessor;
import org.jetbrains.annotations.Nullable;

/**
 * 在自动化功能借用 Baritone 寻路期间，临时保存并关闭 {@code allowBreak} 与 {@code allowPlace}，
 * 避免 Baritone 顺手挖掉前方阻挡方块或乱垫方块；寻路结束或取消时自动恢复玩家原本配置。
 */
public final class BaritonePathGuard {
    private boolean engaged;
    @Nullable
    private Boolean savedAllowBreak;
    @Nullable
    private Boolean savedAllowPlace;

    public void engage() {
        if (engaged) {
            return;
        }
        try {
            BaritoneHooks hooks = BaritoneHooks.getInstance();
            if (hooks == null || !hooks.isBaritoneAPISupported()) {
                return;
            }
            ValueAccessor<Boolean> allowBreak = hooks.getSetting("allowBreak");
            ValueAccessor<Boolean> allowPlace = hooks.getSetting("allowPlace");
            savedAllowBreak = allowBreak != null ? allowBreak.getValue() : null;
            savedAllowPlace = allowPlace != null ? allowPlace.getValue() : null;
            engaged = true;
            if (allowBreak != null) {
                allowBreak.setValue(Boolean.FALSE);
            }
            if (allowPlace != null) {
                allowPlace.setValue(Boolean.FALSE);
            }
        } catch (Throwable ignored) {
            engaged = false;
            savedAllowBreak = null;
            savedAllowPlace = null;
        }
    }

    public void release() {
        if (!engaged) {
            return;
        }
        try {
            BaritoneHooks hooks = BaritoneHooks.getInstance();
            if (hooks != null && hooks.isBaritoneAPISupported()) {
                ValueAccessor<Boolean> allowBreak = hooks.getSetting("allowBreak");
                if (allowBreak != null && savedAllowBreak != null) {
                    allowBreak.setValue(savedAllowBreak);
                }
                ValueAccessor<Boolean> allowPlace = hooks.getSetting("allowPlace");
                if (allowPlace != null && savedAllowPlace != null) {
                    allowPlace.setValue(savedAllowPlace);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            engaged = false;
            savedAllowBreak = null;
            savedAllowPlace = null;
        }
    }
}
