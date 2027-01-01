package me.zuogeren.slimefunhelperplus.favorites;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModuleGroup;
import me.matl114.hacks.modules.HackModules;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.util.JsonStorageUtils;

/**
 * 模块收藏状态管理与持久化。
 *
 * <p>以 {@code <所属模块组>.<模块名>} 作为稳定主键，不依赖对象实例，
 * 以便在 {@code /sfh reload module} 重建模块与跨重启后仍保持收藏记录。
 * 持久化文件位于 {@code config/slimefunhelper-plus/favorites.json}。
 */
public final class ModuleFavorites {
    /** 收藏聚合视图分组的内部名称（显示名由语言键与 NewClickGui 映射为「收藏」）。 */
    public static final String GROUP_NAME = "Favorites";

    private static final Path STORE_FILE = JsonStorageUtils.pluginConfigPath("favorites.json");

    private static final Object LOCK = new Object();
    private static final Object SAVE_LOCK = new Object();
    private static final Set<String> FAVORITES = new LinkedHashSet<>();
    private static final AtomicInteger VERSION = new AtomicInteger(1);
    private static int lastSavedVersion;
    private static volatile boolean loaded;

    private ModuleFavorites() {}

    public static String keyOf(BaseModule module) {
        if (module == null) {
            return null;
        }
        String name = module.getName();
        if (name == null || name.isEmpty()) {
            return null;
        }
        String manager = module.getModuleManager() == null ? "" : module.getModuleManager().getName();
        return manager.isEmpty() ? name : manager + "." + name;
    }

    public static int version() {
        ensureLoaded();
        return VERSION.get();
    }

    public static boolean isFavorite(BaseModule module) {
        String key = keyOf(module);
        if (key == null) {
            return false;
        }
        ensureLoaded();
        synchronized (LOCK) {
            return FAVORITES.contains(key);
        }
    }

    /**
     * 切换模块收藏状态并立即落盘。
     *
     * @return 切换后的状态（{@code true} = 已收藏，{@code false} = 未收藏）
     */
    public static boolean toggle(BaseModule module) {
        String key = keyOf(module);
        if (key == null) {
            return false;
        }
        ensureLoaded();
        boolean nowFavorite;
        List<String> snapshot;
        int version;
        synchronized (LOCK) {
            if (FAVORITES.contains(key)) {
                FAVORITES.remove(key);
                nowFavorite = false;
            } else {
                FAVORITES.add(key);
                nowFavorite = true;
            }
            snapshot = new ArrayList<>(FAVORITES);
            version = VERSION.incrementAndGet();
        }
        saveSnapshot(snapshot, version);
        return nowFavorite;
    }

    /** 按收藏顺序解析当前活跃且可在 ClickGui 显示的模块列表，供「收藏」聚合分组使用。 */
    public static List<BaseModule> resolveFavoriteModules() {
        ensureLoaded();
        List<String> keys;
        synchronized (LOCK) {
            if (FAVORITES.isEmpty()) {
                return List.of();
            }
            keys = new ArrayList<>(FAVORITES);
        }
        Map<String, BaseModule> byKey = new LinkedHashMap<>();
        for (ModuleGroup group : HackModules.getModuleGroups()) {
            for (BaseModule module : group.getModules()) {
                if (module == null || module.isRemoved() || !module.shouldShowInGui()) {
                    continue;
                }
                String key = keyOf(module);
                if (key != null) {
                    byKey.putIfAbsent(key, module);
                }
            }
        }
        List<BaseModule> resolved = new ArrayList<>(keys.size());
        for (String key : keys) {
            BaseModule module = byKey.get(key);
            if (module != null) {
                resolved.add(module);
            }
        }
        return List.copyOf(resolved);
    }

    /**
     * 稳定重排：已收藏的模块置顶，其余保持原有顺序。
     */
    public static List<BaseModule> sortFavoritesFirst(List<BaseModule> modules) {
        if (modules == null || modules.size() <= 1) {
            return modules == null ? List.of() : modules;
        }
        ensureLoaded();
        Set<String> favCopy;
        synchronized (LOCK) {
            if (FAVORITES.isEmpty()) {
                return modules;
            }
            favCopy = new LinkedHashSet<>(FAVORITES);
        }
        List<BaseModule> pinned = new ArrayList<>();
        List<BaseModule> rest = new ArrayList<>(modules.size());
        for (BaseModule module : modules) {
            String key = keyOf(module);
            if (key != null && favCopy.contains(key)) {
                pinned.add(module);
            } else {
                rest.add(module);
            }
        }
        if (pinned.isEmpty()) {
            return modules;
        }
        pinned.addAll(rest);
        return List.copyOf(pinned);
    }

    private static void ensureLoaded() {
        if (loaded) {
            return;
        }
        synchronized (LOCK) {
            if (loaded) {
                return;
            }
            loadFromDisk();
            loaded = true;
        }
    }

    private static void loadFromDisk() {
        try {
            String raw = JsonStorageUtils.readStringIfRegularFile(STORE_FILE);
            if (raw == null) {
                return;
            }
            JsonElement root = JsonParser.parseString(raw);
            if (!root.isJsonObject()) {
                return;
            }
            JsonArray arr = root.getAsJsonObject().getAsJsonArray("favorites");
            if (arr == null) {
                return;
            }
            for (JsonElement item : arr) {
                if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isString()) {
                    String value = item.getAsString();
                    if (!value.isEmpty()) {
                        FAVORITES.add(value);
                    }
                }
            }
        } catch (Throwable e) {
            Debug.getLogger().warn("[SFH+] failed to load module favorites", e);
        }
    }

    private static void saveSnapshot(List<String> keys, int version) {
        synchronized (SAVE_LOCK) {
            // 仅写入版本号更新的快照，防止并发切换时旧线程晚到覆盖新状态
            if (version <= lastSavedVersion) {
                return;
            }
            try {
                JsonObject root = new JsonObject();
                root.addProperty("version", 1);
                JsonArray arr = new JsonArray();
                for (String key : keys) {
                    arr.add(key);
                }
                root.add("favorites", arr);
                JsonStorageUtils.writeJsonAtomic(STORE_FILE, root);
                lastSavedVersion = version;
            } catch (Throwable e) {
                Debug.getLogger().warn("[SFH+] failed to save module favorites", e);
            }
        }
    }
}
