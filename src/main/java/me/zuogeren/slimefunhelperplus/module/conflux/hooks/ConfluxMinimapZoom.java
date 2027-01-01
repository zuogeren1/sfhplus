package me.zuogeren.slimefunhelperplus.module.conflux.hooks;

import java.util.Arrays;
import me.zuogeren.slimefunhelperplus.module.conflux.ConfluxMapHelper;
import me.matl114.utils.Debug;

/**
 * conflux 小地图缩放（每像素方块数）的唯一读取与覆盖入口。
 *
 * <p>同时服务于 {@code ConfluxMinimapHudMixin}（替换 {@code BLOCKS_PER_PIXEL} 查表数组）与
 * {@code ConfluxMinimapRadarMixin}（小地图覆盖层投影），保证瓦片、原生标记与覆盖层使用同一缩放值。
 * 配置值 {@code <= 0} 表示不覆盖并跟随 conflux 原生档位；{@code > 0} 时夹紧到
 * {@code [0.1, 8.0]}（越大视野越远）。仅在渲染线程调用，缓存无需同步；异常时静默退回不覆盖。
 */
public final class ConfluxMinimapZoom {
    /** 缩放下界（每像素 0.1 格，最大放大倍率） */
    public static final double MIN_BLOCKS_PER_PIXEL = 0.1D;

    /** 缩放上界（每像素 8.0 格，最大缩小视野） */
    public static final double MAX_BLOCKS_PER_PIXEL = 8.0D;

    private ConfluxMinimapZoom() {}

    /** 读取原始配置值（不缓存以便即时生效）；{@code <= 0} 或模块未就绪时返回 0。 */
    public static double configured() {
        try {
            ConfluxMapHelper module = ConfluxMapHelper.INSTANCE;
            return module == null ? 0.0D : module.minimapBlocksPerPixel.get();
        } catch (Throwable e) {
            return 0.0D;
        }
    }

    /** 返回夹紧到 {@code [0.1, 8.0]} 的覆盖值；不覆盖时返回 {@code NaN} 以避免装箱。 */
    public static float overrideOrNaN() {
        double value = configured();
        if (!(value > 0.0D)) {
            return Float.NaN;
        }
        return (float) Math.min(Math.max(value, MIN_BLOCKS_PER_PIXEL), MAX_BLOCKS_PER_PIXEL);
    }

    /**
     * 计算小地图覆盖层实际使用的缩放值。
     * {@code confluxValue <= 0} 表示反射未取到原生缩放，原样透传以跳过绘制。
     */
    public static float resolve(float confluxValue) {
        float ours = overrideOrNaN();
        if (Float.isNaN(ours) || !(confluxValue > 0.0F)) {
            if (confluxValue > 0.0F) {
                report(confluxValue, false);
            }
            return confluxValue;
        }
        report(ours, true);
        return ours;
    }

    /**
     * 将 conflux 的 {@code BLOCKS_PER_PIXEL} 数组替换为全元素为覆盖值的副本；
     * 不覆盖时直接返回原数组引用（零拷贝）。
     *
     * <p>整表填充使所有 {@code minimapZoomIndex} 读出同一值，无需反射索引；
     * 按 {@code (源数组, 生效值)} 缓存以避免每帧重复分配。
     *
     * @param table        conflux 原生 {@code BLOCKS_PER_PIXEL} 数组，可为 {@code null}
     * @param confluxValue 原生当前档位值，仅用于日志，未知时传 {@code NaN}
     */
    public static float[] substitute(float[] table, float confluxValue) {
        if (table == null) {
            return null;
        }
        float ours = overrideOrNaN();
        if (Float.isNaN(ours)) {
            report(confluxValue, false);
            return table;
        }
        float[] copy = cachedCopy;
        if (copy == null || cachedSource != table || cachedValue != ours || copy.length != table.length) {
            copy = table.clone();
            Arrays.fill(copy, ours);
            cachedSource = table;
            cachedValue = ours;
            cachedCopy = copy;
        }
        report(ours, true);
        return copy;
    }

    /** {@link #substitute} 的单线程缓存 */
    private static float[] cachedSource;

    private static float[] cachedCopy;

    private static float cachedValue = Float.NaN;

    /** 状态变化日志去重（{@code NaN} 表示尚未记录） */
    private static float reportedValue = Float.NaN;

    private static boolean reportedOurs;

    /** 仅在生效缩放值或来源变化时记录一次日志，避免每帧重复输出。 */
    private static void report(float effective, boolean ours) {
        try {
            if (Float.isNaN(effective)) {
                return;
            }
            if (!Float.isNaN(reportedValue) && reportedOurs == ours && reportedValue == effective) {
                return;
            }
            reportedValue = effective;
            reportedOurs = ours;
            Debug.getLogger()
                    .info("[ConfluxMapHelper] minimap zoom: blocksPerPixel=" + effective + " source="
                            + (ours ? "ours" : "conflux"));
        } catch (Throwable ignored) {
            // 日志异常不得影响渲染
        }
    }
}
