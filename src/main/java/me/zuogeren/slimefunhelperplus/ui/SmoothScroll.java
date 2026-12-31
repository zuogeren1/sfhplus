package me.zuogeren.slimefunhelperplus.ui;

/**
 * 帧率无关的阻尼平滑滚动状态机与超长文本横向自动滚屏时间函数。
 *
 * <p>滚轮或跳转操作只推进目标位置，每帧渲染前调用 {@link #update(double, boolean)}
 * 以指数衰减逼近目标，在不同刷新率下保持一致的滑动手感与收敛时间。
 */
public final class SmoothScroll {
    /** 指数阻尼收敛速率（1/s）：在 60~240Hz 下约 160ms 完成 95% 行程。 */
    private static final double DECAY_RATE = 18.0D;
    /** 小于该像素残差直接吸附到目标，避免亚像素抖动。 */
    private static final double SNAP_EPSILON = 0.25D;
    /** 单帧时间上限（秒），切屏或偶发掉帧后不瞬移。 */
    private static final double MAX_DT_SEC = 0.05D;

    /** 自动横向滚动的全局单调时钟起点，所有超长标签按统一节拍停顿与滑动。 */
    private static final long MARQUEE_EPOCH_NANOS = System.nanoTime();
    private static final double MARQUEE_HOLD_SEC = 1.25D;
    private static final double MARQUEE_SPEED_PX = 22.0D;
    private static final double MARQUEE_MIN_MOVE_SEC = 0.65D;
    private static final double MARQUEE_TAIL_PAD_PX = 2.0D;

    private double current;
    private double target;
    private long lastNanos;

    public void scrollBy(double delta, double max) {
        double limit = Math.max(0.0D, max);
        this.target = clampValue(this.target + delta, limit);
        if (this.lastNanos == 0L) {
            this.lastNanos = System.nanoTime();
        }
    }

    public void setTarget(double nextTarget, double max) {
        double limit = Math.max(0.0D, max);
        this.target = clampValue(nextTarget, limit);
        if (this.lastNanos == 0L) {
            this.lastNanos = System.nanoTime();
        }
    }

    public void jumpTo(double value, double max) {
        double clamped = clampValue(value, Math.max(0.0D, max));
        this.current = clamped;
        this.target = clamped;
        this.lastNanos = System.nanoTime();
    }

    public void reset() {
        this.current = 0.0D;
        this.target = 0.0D;
        this.lastNanos = System.nanoTime();
    }

    public void clamp(double max) {
        double limit = Math.max(0.0D, max);
        this.target = clampValue(this.target, limit);
        this.current = clampValue(this.current, limit);
    }

    /**
     * 推进一帧平滑滚动。
     *
     * @return 若仍在向目标滑动返回 {@code true}，已停稳返回 {@code false}
     */
    public boolean update(double max, boolean animated) {
        double limit = Math.max(0.0D, max);
        this.target = clampValue(this.target, limit);
        long now = System.nanoTime();
        if (!animated) {
            this.current = this.target;
            this.lastNanos = now;
            return false;
        }
        if (this.lastNanos == 0L) {
            this.lastNanos = now;
        }
        double dt = Math.max(0.0D, Math.min(MAX_DT_SEC, (now - this.lastNanos) * 1.0E-9D));
        this.lastNanos = now;

        this.current = clampValue(this.current, limit);
        double diff = this.target - this.current;
        if (Math.abs(diff) <= SNAP_EPSILON) {
            this.current = this.target;
            return false;
        }
        double alpha = 1.0D - Math.exp(-DECAY_RATE * dt);
        this.current = clampValue(this.current + diff * alpha, limit);
        if (Math.abs(this.target - this.current) <= SNAP_EPSILON) {
            this.current = this.target;
            return false;
        }
        return true;
    }

    public double value() {
        return this.current;
    }

    public int intValue() {
        return (int) Math.round(this.current);
    }

    public double target() {
        return this.target;
    }

    public int targetInt() {
        return (int) Math.round(this.target);
    }

    public boolean isAnimating() {
        return Math.abs(this.target - this.current) > SNAP_EPSILON;
    }

    /**
     * 计算单行超宽文本当前时刻的横向滚动偏移量（像素，正值表示内容向左移动）。
     *
     * <p>采用「左端停顿 → 余弦缓入缓出左移 → 右端停顿 → 余弦缓入缓出回移」往复节奏，
     * 便于先看清开头再平稳扫完被遮挡的后半段。
     */
    public static float marqueeOffset(float overflow) {
        if (overflow <= 0.5F) {
            return 0.0F;
        }
        double travel = overflow + MARQUEE_TAIL_PAD_PX;
        double moveSec = Math.max(MARQUEE_MIN_MOVE_SEC, travel / MARQUEE_SPEED_PX);
        double halfCycle = MARQUEE_HOLD_SEC + moveSec;
        double cycle = halfCycle * 2.0D;
        double elapsed = (System.nanoTime() - MARQUEE_EPOCH_NANOS) * 1.0E-9D;
        double t = elapsed % cycle;
        if (t < 0.0D) {
            t += cycle;
        }
        double progress;
        if (t < MARQUEE_HOLD_SEC) {
            progress = 0.0D;
        } else if (t < halfCycle) {
            progress = cosineEase((t - MARQUEE_HOLD_SEC) / moveSec);
        } else if (t < halfCycle + MARQUEE_HOLD_SEC) {
            progress = 1.0D;
        } else {
            progress = 1.0D - cosineEase((t - halfCycle - MARQUEE_HOLD_SEC) / moveSec);
        }
        return (float) (travel * progress);
    }

    private static double cosineEase(double p) {
        double clamped = Math.max(0.0D, Math.min(1.0D, p));
        return 0.5D - 0.5D * Math.cos(Math.PI * clamped);
    }

    private static double clampValue(double value, double max) {
        if (value <= 0.0D) {
            return 0.0D;
        }
        return Math.min(value, max);
    }
}
