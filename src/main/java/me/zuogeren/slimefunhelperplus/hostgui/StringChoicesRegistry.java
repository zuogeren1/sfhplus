package me.zuogeren.slimefunhelperplus.hostgui;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

public final class StringChoicesRegistry {
    private static final Map<String, Supplier<List<String>>> REGISTRY = new ConcurrentHashMap<>();

    private StringChoicesRegistry() {}

    /** 给指定路径注册候选值；传 {@code null} 取消注册。 */
    public static void register(String path, Supplier<List<String>> choices) {
        if (path == null || path.isEmpty()) {
            return;
        }
        if (choices == null) {
            REGISTRY.remove(path);
        } else {
            REGISTRY.put(path, choices);
        }
    }

    /** 按配置路径取当前候选列表；未注册或返回为空时给空列表。 */
    public static List<String> ofPath(String path) {
        if (path == null || path.isEmpty()) {
            return List.of();
        }
        Supplier<List<String>> supplier = REGISTRY.get(path);
        if (supplier == null) {
            return List.of();
        }
        List<String> choices = supplier.get();
        return choices == null ? List.of() : choices;
    }
}
