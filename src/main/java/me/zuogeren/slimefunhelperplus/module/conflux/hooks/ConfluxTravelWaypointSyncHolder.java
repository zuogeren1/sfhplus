package me.zuogeren.slimefunhelperplus.module.conflux.hooks;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import me.matl114.utils.Debug;
import net.minecraft.world.phys.Vec3;

/**
 * {@link ConfluxTravelWaypointSync} 的安全隔离门面。
 *
 * <p>本类仅通过类名字符串与反射探测 {@code cn.net.rms.confluxmap.api.*} 及其关键方法签名，
 * 避免未安装 conflux 或版本不兼容时触发 {@link NoClassDefFoundError}。
 * 首次探测在类初始化时执行；因 mod 初始化顺序不保证，未就绪时在进世界后的 {@link #tick}
 * 中按固定间隔与总预算有界重探，探测失败则保持降级至覆盖层标记。
 */
public final class ConfluxTravelWaypointSyncHolder {
    /** API 入口全限定类名（仅使用字符串避免提前触发类加载） */
    private static final String ENTRY = "cn.net.rms.confluxmap.api.ConfluxMapApi";

    /** 一次性告警闸，避免每 tick 异常刷屏 */
    private static final AtomicBoolean WARNED = new AtomicBoolean();

    /** 探测签名四元组：{类名, 方法名, 逗号分隔形参类型名, 返回类型名} */
    private static final String[][] PROBE_SIGNATURES = {
        {ENTRY, "instance", "", "java.util.Optional"},
        {"cn.net.rms.confluxmap.api.WaypointApi", "list", "", "java.util.List"},
        {
            "cn.net.rms.confluxmap.api.WaypointApi",
            "add",
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit",
            "java.util.concurrent.CompletableFuture"
        },
        {
            "cn.net.rms.confluxmap.api.WaypointApi",
            "update",
            "java.util.UUID,cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit",
            "java.util.concurrent.CompletableFuture"
        },
        {
            "cn.net.rms.confluxmap.api.WaypointApi",
            "remove",
            "java.util.UUID",
            "java.util.concurrent.CompletableFuture"
        },
        {
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit",
            "builder",
            "",
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder"
        },
        {
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder",
            "name",
            "java.lang.String",
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder"
        },
        {
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder",
            "dimensionId",
            "java.lang.String",
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder"
        },
        {
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder",
            "position",
            "double,double,double",
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder"
        },
        {
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder",
            "colorArgb",
            "int",
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder"
        },
        {
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder",
            "group",
            "java.lang.String",
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder"
        },
        {
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder",
            "visible",
            "boolean",
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder"
        },
        {
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder",
            "crossDimensionVisible",
            "boolean",
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder"
        },
        {
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder",
            "type",
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointType",
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder"
        },
        {
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder",
            "markerLabel",
            "java.lang.String",
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder"
        },
        {
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit$Builder",
            "build",
            "",
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointEdit"
        },
        {"cn.net.rms.confluxmap.api.WaypointApi$ApiWaypoint", "id", "", "java.util.UUID"},
        {"cn.net.rms.confluxmap.api.WaypointApi$ApiWaypoint", "name", "", "java.lang.String"},
        {"cn.net.rms.confluxmap.api.WaypointApi$ApiWaypoint", "dimensionId", "", "java.lang.String"},
        {"cn.net.rms.confluxmap.api.WaypointApi$ApiWaypoint", "markerLabel", "", "java.lang.String"},
        {"cn.net.rms.confluxmap.api.WaypointApi$ApiWaypoint", "x", "", "double"},
        {"cn.net.rms.confluxmap.api.WaypointApi$ApiWaypoint", "y", "", "double"},
        {"cn.net.rms.confluxmap.api.WaypointApi$ApiWaypoint", "z", "", "double"},
        {
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointMutation",
            "result",
            "",
            "cn.net.rms.confluxmap.api.WaypointApi$WaypointMutation$Result"
        },
    };

    /** 探测通过后绑定的同步器实例（单调由 {@code null} 转为非空）；{@code null} 时由覆盖层兜底 */
    private static volatile ConfluxTravelWaypointSync IMPL;
    /** 最近一次探测失败原因；可用时为 {@code null} */
    private static volatile String UNAVAILABLE_REASON;

    private static final int TICKS_PER_SECOND = 20;

    /** 重探间隔（tick），避免未装 conflux 时每 tick 触发未缓存的 {@code Class.forName} */
    private static final int RETRY_INTERVAL_TICKS = 5;

    /** 进世界后的重探总预算（600 tick ≈ 30s），覆盖 conflux 晚于本模块初始化的窗口 */
    private static final int RETRY_BUDGET_TICKS = 600;

    /** 剩余重探预算（主线程） */
    private static int retryTicksLeft = RETRY_BUDGET_TICKS;
    /** 距上次探测的 tick 计数，初值使进世界首 tick 即触发补探（主线程） */
    private static int ticksSinceProbe = RETRY_INTERVAL_TICKS - 1;

    static {
        String reason = probeOnce();
        if (reason != null) {
            // 构造期可能早于 conflux 初始化，仅按 debug 记录以免误报
            Debug.getLogger()
                    .debug("ConfluxMapHelper: the conflux waypoint API is not installed yet (" + reason
                            + "); will keep probing every " + RETRY_INTERVAL_TICKS + " ticks for "
                            + (RETRY_BUDGET_TICKS / TICKS_PER_SECOND) + "s after joining a world");
        }
    }

    /** 执行单次 API 探测；成功时绑定 {@link #IMPL} 并返回 {@code null}，失败返回原因。 */
    private static String probeOnce() {
        try {
            String reason = probeMembers();
            if (reason == null) {
                IMPL = ConfluxTravelWaypointSync.create();
                UNAVAILABLE_REASON = null;
                return null;
            }
            UNAVAILABLE_REASON = reason;
            return reason;
        } catch (Throwable e) {
            String reason = "cannot load " + ENTRY + ": " + e;
            UNAVAILABLE_REASON = reason;
            return reason;
        }
    }

    /**
     * 在 {@link #RETRY_BUDGET_TICKS} 预算内按 {@link #RETRY_INTERVAL_TICKS} 间隔重探（主线程）。
     * 仅在补探成功或预算耗尽时记录日志。
     */
    private static void retryProbe() {
        if (retryTicksLeft <= 0) {
            return;
        }
        // 预算末 tick 强制补探一次，使耗尽告警准确落在该边界
        boolean last = --retryTicksLeft <= 0;
        if (++ticksSinceProbe < RETRY_INTERVAL_TICKS && !last) {
            return;
        }
        ticksSinceProbe = 0;
        if (probeOnce() == null) {
            Debug.getLogger()
                    .info("ConfluxMapHelper: the conflux waypoint API became available, travel waypoint enabled");
        } else if (last) {
            Debug.getLogger()
                    .warn("ConfluxMapHelper: the conflux waypoint API is still unavailable after "
                            + (RETRY_BUDGET_TICKS / TICKS_PER_SECOND)
                            + "s in world (" + UNAVAILABLE_REASON
                            + "), travel-goal-sync keeps using the overlay marker");
        }
    }

    private ConfluxTravelWaypointSyncHolder() {}

    /** 触发类初始化阶段的首次 API 探测。 */
    public static void init() {}

    /** 校验全部必需类与方法签名；通过返回 {@code null}，否则返回失败原因。 */
    private static String probeMembers() {
        for (String[] signature : PROBE_SIGNATURES) {
            Class<?> owner;
            try {
                owner = Class.forName(signature[0]);
            } catch (Throwable e) {
                return signature[0] + " is missing (" + e + ")";
            }
            if (!hasMethod(owner, signature[1], signature[2], signature[3])) {
                return signature[0] + "#" + signature[1] + "(" + signature[2] + ") -> " + signature[3]
                        + " not found";
            }
        }
        return null;
    }

    /** 按方法名、形参类型名列表与返回类型名匹配声明方法。 */
    private static boolean hasMethod(Class<?> owner, String name, String parameterTypes, String returnType) {
        String[] expected = parameterTypes.isEmpty() ? new String[0] : parameterTypes.split(",");
        for (Method method : owner.getDeclaredMethods()) {
            if (!method.getName().equals(name)) {
                continue;
            }
            Class<?>[] actual = method.getParameterTypes();
            if (actual.length != expected.length) {
                continue;
            }
            if (!method.getReturnType().getName().equals(returnType)) {
                continue;
            }
            boolean matches = true;
            for (int i = 0; i < expected.length; ++i) {
                if (!actual[i].getName().equals(expected[i])) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                return true;
            }
        }
        return false;
    }

    // 以下对外入口均捕获 Throwable 兜底，避免运行期 conflux 存储异常外泄

    /** conflux 原生路径点 API 是否已就绪 */
    public static boolean isAvailable() {
        return IMPL != null;
    }

    /** API 不可用原因；已就绪时返回 {@code null} */
    public static String getUnavailableReason() {
        return UNAVAILABLE_REASON;
    }

    /** 每 tick 驱动路径点同步（主线程）；尚未就绪时执行有界补探，探通当帧即生效。 */
    public static void tick(boolean travelGoalSync, Vec3 target, String dimensionId) {
        ConfluxTravelWaypointSync impl = IMPL;
        if (impl == null) {
            retryProbe();
            impl = IMPL;
            if (impl == null) {
                return;
            }
        }
        try {
            impl.tick(travelGoalSync, target, dimensionId);
        } catch (Throwable e) {
            warnOnce("tick", e);
        }
    }

    /** 仅当存在由本同步器维护的存活原生路径点时返回 {@code true}，通知覆盖层隐藏临时标记。 */
    public static boolean shouldHideOwnMarker() {
        if (IMPL == null) {
            return false;
        }
        try {
            return IMPL.isPointLive();
        } catch (Throwable e) {
            warnOnce("query the waypoint state", e);
            return false;
        }
    }

    /** 关模块或断线时立即清理当前路径点并重置状态 */
    public static void removeNow() {
        if (IMPL == null) {
            return;
        }
        try {
            IMPL.removeNow();
        } catch (Throwable e) {
            warnOnce("remove the travel waypoint", e);
        }
    }

    private static void warnOnce(String stage, Throwable e) {
        if (WARNED.compareAndSet(false, true)) {
            Debug.getLogger()
                    .warn("ConfluxMapHelper failed to " + stage
                            + " the conflux travel waypoint, travel-goal-sync gives up until restart", e);
        }
    }
}
