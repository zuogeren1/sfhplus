package me.zuogeren.slimefunhelperplus.util;

import me.matl114.hacks.utils.move.goal.IPathGoal;
import me.matl114.hooks.BaritoneHooks;
import me.matl114.utils.config.ValueAccessor;
import org.jetbrains.annotations.Nullable;

/**
 * 在自动化功能借用 Baritone 寻路期间，统一管理目标启停、寻路活跃检查，并临时保存并关闭
 * {@code allowBreak} 与 {@code allowPlace}，避免 Baritone 顺手挖掉阻挡方块或乱垫方块。
 */
public final class BaritonePathGuard {
    private boolean engaged;
    private boolean goalActive;
    @Nullable
    private Boolean savedAllowBreak;
    @Nullable
    private Boolean savedAllowPlace;

    public boolean isGoalActive() {
        return goalActive;
    }

    /** 启用安全护栏并向 Baritone 下发寻路目标；失败时自动回滚护栏状态。 */
    public boolean setGoal(@Nullable IPathGoal goal) {
        if (goal == null) {
            return false;
        }
        try {
            engage();
            BaritoneHooks hooks = BaritoneHooks.getInstance();
            if (hooks == null) {
                goalActive = false;
                release();
                return false;
            }
            hooks.setBaritoneCurrentGoal(goal);
            goalActive = true;
            return true;
        } catch (Throwable ignored) {
            goalActive = false;
            release();
            return false;
        }
    }

    /** 取消当前通过本护栏发起的 Baritone 寻路目标并恢复被临时关闭的配置。 */
    public void cancel() {
        if (goalActive) {
            try {
                BaritoneHooks hooks = BaritoneHooks.getInstance();
                if (hooks != null) {
                    hooks.cancelBaritone();
                }
            } catch (Throwable ignored) {
            }
            goalActive = false;
        }
        release();
    }

    /** 判断 Baritone 当前是否仍处于有效寻路或接管移动状态。 */
    public static boolean isPathingActive() {
        try {
            BaritoneHooks hooks = BaritoneHooks.getInstance();
            return hooks != null
                    && (hooks.isBaritoneGoalPathingActive() || hooks.isBaritoneControllingMovement());
        } catch (Throwable ignored) {
            return false;
        }
    }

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
