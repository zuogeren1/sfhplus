package me.zuogeren.slimefunhelperplus.hostgui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.Nullable;

/**
 * 插件自定义界面入口注册表：由各模块自行登记可被快捷菜单（如 Quick Menu）调起的界面入口，
 * 避免联动模块硬编码导入所有业务模块。
 */
public final class PluginScreenRegistry {
    public record ScreenEntry(
            String id,
            int order,
            String moduleTag,
            String translationKey,
            String fallbackName,
            Runnable opener) {}

    private static final Map<String, ScreenEntry> ENTRIES = new LinkedHashMap<>();

    private PluginScreenRegistry() {}

    public static synchronized void register(ScreenEntry entry) {
        if (entry == null || entry.id() == null || entry.id().isBlank()) {
            return;
        }
        ENTRIES.put(entry.id(), entry);
    }

    public static synchronized List<ScreenEntry> entries() {
        List<ScreenEntry> list = new ArrayList<>(ENTRIES.values());
        list.sort(Comparator.comparingInt(ScreenEntry::order));
        return List.copyOf(list);
    }

    @Nullable
    public static synchronized ScreenEntry find(@Nullable String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        return ENTRIES.get(id);
    }

    @Nullable
    public static synchronized ScreenEntry firstOrNull() {
        List<ScreenEntry> list = entries();
        return list.isEmpty() ? null : list.getFirst();
    }
}
