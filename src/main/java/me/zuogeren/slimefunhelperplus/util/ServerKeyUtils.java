package me.zuogeren.slimefunhelperplus.util;

import me.matl114.hacks.utils.CommonUtils;
import org.jetbrains.annotations.Nullable;

/**
 * 服务器隔离存储键与导出文件名的安全化工具。
 */
public final class ServerKeyUtils {
    private ServerKeyUtils() {}

    public static String currentServerKey() {
        return sanitizeKey(CommonUtils.getServerName());
    }

    public static String sanitizeKey(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return "local";
        }
        String sanitized = raw.trim().replaceAll("[^a-zA-Z0-9._-]", "_");
        return sanitized.isEmpty() ? "local" : sanitized;
    }
}
