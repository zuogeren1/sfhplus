package me.zuogeren.slimefunhelperplus.module.conflux.hooks;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import me.matl114.utils.Debug;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Conflux 种子预测结构标点的「已完成」状态存储与持久化。
 *
 * <p>数据按世界（{@code serverId/worldId}）分桶，桶内以
 * {@code dimensionId|typeId|blockX|blockZ} 唯一标识一个结构点，持久化到
 * {@code config/slimefunhelper-plus/conflux/completed-structures.json}。
 *
 * <p>本类不引用任何 conflux 类型，确保未安装 conflux 时类加载安全。
 */
public final class ConfluxCompletedStructures {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path STORE_FILE = FabricLoader.getInstance()
            .getConfigDir()
            .resolve("slimefunhelper-plus")
            .resolve("conflux")
            .resolve("completed-structures.json");

    private static final Map<String, Set<String>> COMPLETED_BY_WORLD = new ConcurrentHashMap<>();
    private static volatile boolean loaded;

    /** 当前正在渲染的全屏地图视口上下文（由 {@code ConfluxMapScreenMixin#renderContents} 成对维护） */
    private static String activeWorldKey;

    private static String activeDimensionId;

    private ConfluxCompletedStructures() {}

    public static void beginScreenContext(String worldKey, String dimensionId) {
        activeWorldKey = normalizeWorldKey(worldKey);
        activeDimensionId = dimensionId == null ? "" : dimensionId;
    }

    public static void endScreenContext() {
        activeWorldKey = null;
        activeDimensionId = null;
    }

    public static String buildWorldKey(String serverId, String worldId) {
        String s = serverId == null ? "" : serverId;
        String w = worldId == null ? "" : worldId;
        return s + "/" + w;
    }

    public static boolean isCompleted(ConfluxStructureTarget target) {
        if (target == null) {
            return false;
        }
        return isCompleted(target.worldKey(), target.dimensionId(), target.typeId(), target.blockX(), target.blockZ());
    }

    public static boolean isCompleted(
            String worldKey, String dimensionId, String typeId, int blockX, int blockZ) {
        ensureLoaded();
        if (typeId == null || typeId.isEmpty()) {
            return false;
        }
        Set<String> set = COMPLETED_BY_WORLD.get(normalizeWorldKey(worldKey));
        return set != null && set.contains(entryKey(dimensionId, typeId, blockX, blockZ));
    }

    public static boolean isCompletedInCurrentScreen(String typeId, int blockX, int blockZ) {
        String worldKey = activeWorldKey;
        String dimensionId = activeDimensionId;
        if (worldKey == null || dimensionId == null) {
            return false;
        }
        return isCompleted(worldKey, dimensionId, typeId, blockX, blockZ);
    }

    /**
     * 切换结构点的已完成状态并立即落盘。
     *
     * @return 切换后的状态（{@code true} = 已完成，{@code false} = 未完成）
     */
    public static boolean toggleCompleted(ConfluxStructureTarget target) {
        if (target == null || target.typeId() == null || target.typeId().isEmpty()) {
            return false;
        }
        ensureLoaded();
        String worldKey = normalizeWorldKey(target.worldKey());
        String key = entryKey(target.dimensionId(), target.typeId(), target.blockX(), target.blockZ());
        Set<String> set = COMPLETED_BY_WORLD.computeIfAbsent(worldKey, k -> ConcurrentHashMap.newKeySet());
        boolean nowCompleted;
        if (set.contains(key)) {
            set.remove(key);
            if (set.isEmpty()) {
                COMPLETED_BY_WORLD.remove(worldKey, set);
            }
            nowCompleted = false;
        } else {
            set.add(key);
            nowCompleted = true;
        }
        saveAsyncSafe();
        return nowCompleted;
    }

    private static String normalizeWorldKey(String worldKey) {
        return worldKey == null ? "/" : worldKey;
    }

    private static String entryKey(String dimensionId, String typeId, int blockX, int blockZ) {
        String dim = dimensionId == null ? "" : dimensionId;
        return dim + "|" + typeId + "|" + blockX + "|" + blockZ;
    }

    private static void ensureLoaded() {
        if (loaded) {
            return;
        }
        synchronized (ConfluxCompletedStructures.class) {
            if (loaded) {
                return;
            }
            loadFromDisk();
            loaded = true;
        }
    }

    private static void loadFromDisk() {
        try {
            if (!Files.isRegularFile(STORE_FILE)) {
                return;
            }
            String raw = Files.readString(STORE_FILE, StandardCharsets.UTF_8);
            JsonElement root = JsonParser.parseString(raw);
            if (!root.isJsonObject()) {
                return;
            }
            JsonObject worlds = root.getAsJsonObject().getAsJsonObject("worlds");
            if (worlds == null) {
                return;
            }
            for (Map.Entry<String, JsonElement> entry : worlds.entrySet()) {
                if (!entry.getValue().isJsonArray()) {
                    continue;
                }
                Set<String> set = ConcurrentHashMap.newKeySet();
                for (JsonElement item : entry.getValue().getAsJsonArray()) {
                    if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isString()) {
                        String value = item.getAsString();
                        if (!value.isEmpty()) {
                            set.add(value);
                        }
                    }
                }
                if (!set.isEmpty()) {
                    COMPLETED_BY_WORLD.put(entry.getKey(), set);
                }
            }
        } catch (Throwable e) {
            Debug.getLogger().warn("[ConfluxMapHelper] failed to load completed structure markers", e);
        }
    }

    private static synchronized void saveAsyncSafe() {
        try {
            Files.createDirectories(STORE_FILE.getParent());
            JsonObject root = new JsonObject();
            root.addProperty("version", 1);
            JsonObject worlds = new JsonObject();
            List<String> worldKeys = new ArrayList<>(COMPLETED_BY_WORLD.keySet());
            Collections.sort(worldKeys);
            for (String worldKey : worldKeys) {
                Set<String> set = COMPLETED_BY_WORLD.get(worldKey);
                if (set == null || set.isEmpty()) {
                    continue;
                }
                List<String> entries = new ArrayList<>(set);
                Collections.sort(entries);
                JsonArray arr = new JsonArray();
                for (String key : entries) {
                    arr.add(key);
                }
                worlds.add(worldKey, arr);
            }
            root.add("worlds", worlds);
            Path tmp = STORE_FILE.resolveSibling(STORE_FILE.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, STORE_FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Throwable ignored) {
                Files.move(tmp, STORE_FILE, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Throwable e) {
            Debug.getLogger().warn("[ConfluxMapHelper] failed to save completed structure markers", e);
        }
    }
}
