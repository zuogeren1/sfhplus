package me.zuogeren.slimefunhelperplus.util;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import org.jetbrains.annotations.Nullable;

/**
 * 跨模块后台容器任务协调器：让各自动化模块在不互相强耦合的前提下查询是否有其他模块正在操作容器。
 */
public final class ContainerTaskCoordinator {
    private static final Map<String, BooleanSupplier> BUSY_CHECKERS = new ConcurrentHashMap<>();

    private ContainerTaskCoordinator() {}

    public static void register(String moduleKey, BooleanSupplier busyChecker) {
        if (moduleKey == null || moduleKey.isEmpty() || busyChecker == null) {
            return;
        }
        BUSY_CHECKERS.put(moduleKey, busyChecker);
    }

    public static void unregister(@Nullable String moduleKey) {
        if (moduleKey == null || moduleKey.isEmpty()) {
            return;
        }
        BUSY_CHECKERS.remove(moduleKey);
    }

    public static boolean isAnyOtherModuleBusy(@Nullable String selfKey) {
        for (Map.Entry<String, BooleanSupplier> entry : BUSY_CHECKERS.entrySet()) {
            if (selfKey != null && selfKey.equals(entry.getKey())) {
                continue;
            }
            try {
                if (entry.getValue().getAsBoolean()) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }
}
