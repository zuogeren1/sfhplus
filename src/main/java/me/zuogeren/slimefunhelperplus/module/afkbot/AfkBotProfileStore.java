package me.zuogeren.slimefunhelperplus.module.afkbot;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import me.matl114.hacks.api.ModulePath;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.Ref;
import me.matl114.utils.Debug;
import net.fabricmc.loader.api.FabricLoader;
import org.jetbrains.annotations.Nullable;

/**
 * 持久化管理 {@code config/slimefunhelper-plus/afkbot/bots.json}，并在首次升级时自动迁移旧版单小号配置。
 */
public final class AfkBotProfileStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final class StorageRoot {
        int version = 1;
        List<AfkBotProfile> bots = new ArrayList<>();
    }

    private final Path filePath;
    private final Map<String, AfkBotProfile> profiles = new LinkedHashMap<>();

    public AfkBotProfileStore() {
        this.filePath = FabricLoader.getInstance()
                .getConfigDir()
                .resolve("slimefunhelper-plus")
                .resolve("afkbot")
                .resolve("bots.json");
    }

    public synchronized void loadOrMigrate(@Nullable Config legacyConfig, @Nullable ModulePath legacyRoot) {
        profiles.clear();
        if (Files.exists(filePath)) {
            loadFromDisk();
            if (!profiles.isEmpty()) {
                return;
            }
        }
        AfkBotProfile migrated = buildMigratedProfile(legacyConfig, legacyRoot);
        profiles.put(keyOf(migrated.id), migrated);
        save();
    }

    private void loadFromDisk() {
        try {
            String raw = Files.readString(filePath, StandardCharsets.UTF_8);
            StorageRoot root = GSON.fromJson(raw, StorageRoot.class);
            if (root == null || root.bots == null) {
                return;
            }
            for (AfkBotProfile item : root.bots) {
                if (item == null) {
                    continue;
                }
                AfkBotProfile normalized = item.normalized();
                if ("all".equalsIgnoreCase(normalized.id)) {
                    normalized.id = "AfkBot";
                }
                String uniqueId = ensureUniqueId(normalized.id);
                normalized.id = uniqueId;
                profiles.put(keyOf(uniqueId), normalized);
            }
        } catch (Throwable t) {
            Debug.info("[SFH+][AfkBot] 读取小号列表失败: " + t.getMessage());
        }
    }

    private static AfkBotProfile buildMigratedProfile(@Nullable Config config, @Nullable ModulePath root) {
        AfkBotModule.AccountMode mode = AfkBotModule.AccountMode.OFFLINE;
        String offlineUser = "AfkBot";
        String iasAccount = "";
        String iasPassword = "";

        if (config != null && root != null) {
            String rawMode = readLegacyString(config, root.add("account-mode"));
            if ("IAS".equalsIgnoreCase(rawMode)) {
                mode = AfkBotModule.AccountMode.IAS;
            }
            String legacyOffline = readLegacyString(config, root.add("offline-username"));
            if (!legacyOffline.isEmpty()) {
                offlineUser = legacyOffline;
            }
            iasAccount = readLegacyString(config, root.add("ias-account"));
            iasPassword = readLegacyString(config, root.add("ias-password"));
        }

        String candidateId = mode == AfkBotModule.AccountMode.IAS && !iasAccount.isEmpty()
                ? AfkBotProfile.sanitizeId(iasAccount)
                : AfkBotProfile.sanitizeId(offlineUser);
        if (candidateId.isEmpty() || "all".equalsIgnoreCase(candidateId)) {
            candidateId = "AfkBot";
        }
        return new AfkBotProfile(candidateId, mode, offlineUser, iasAccount, iasPassword, "", "").normalized();
    }

    private static String readLegacyString(Config config, ModulePath path) {
        try {
            Ref<?> ref = config.get(path.toPath());
            if (ref != null) {
                Object val = ref.getValue();
                return val == null ? "" : String.valueOf(val).trim();
            }
            return "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    public synchronized List<AfkBotProfile> list() {
        List<AfkBotProfile> out = new ArrayList<>(profiles.size());
        for (AfkBotProfile profile : profiles.values()) {
            out.add(profile.copy());
        }
        return out;
    }

    public synchronized @Nullable AfkBotProfile find(@Nullable String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        AfkBotProfile found = profiles.get(keyOf(id));
        return found == null ? null : found.copy();
    }

    public synchronized boolean contains(@Nullable String id) {
        return id != null && !id.isBlank() && profiles.containsKey(keyOf(id));
    }

    public synchronized String nextAvailableId(String base) {
        String cleanBase = AfkBotProfile.sanitizeId(base);
        if (cleanBase.isEmpty() || "all".equalsIgnoreCase(cleanBase)) {
            cleanBase = "Bot";
        }
        return ensureUniqueId(cleanBase);
    }

    public synchronized AfkBotProfile add(AfkBotProfile profile) {
        String err = AfkBotProfile.validate(profile);
        if (err != null) {
            throw new IllegalArgumentException(err);
        }
        AfkBotProfile normalized = profile.normalized();
        String key = keyOf(normalized.id);
        if (profiles.containsKey(key)) {
            throw new IllegalArgumentException("小号名称已存在: " + normalized.id);
        }
        profiles.put(key, normalized);
        save();
        return normalized.copy();
    }

    public synchronized AfkBotProfile update(String oldId, AfkBotProfile updated) {
        String oldKey = keyOf(oldId);
        if (!profiles.containsKey(oldKey)) {
            throw new IllegalArgumentException("找不到小号: " + oldId);
        }
        String err = AfkBotProfile.validate(updated);
        if (err != null) {
            throw new IllegalArgumentException(err);
        }
        AfkBotProfile normalized = updated.normalized();
        String newKey = keyOf(normalized.id);
        if (!newKey.equals(oldKey) && profiles.containsKey(newKey)) {
            throw new IllegalArgumentException("小号名称已存在: " + normalized.id);
        }
        if (newKey.equals(oldKey)) {
            profiles.put(oldKey, normalized);
        } else {
            // 重命名时保持列表顺序不变
            Map<String, AfkBotProfile> reordered = new LinkedHashMap<>(profiles.size());
            for (Map.Entry<String, AfkBotProfile> entry : profiles.entrySet()) {
                if (entry.getKey().equals(oldKey)) {
                    reordered.put(newKey, normalized);
                } else {
                    reordered.put(entry.getKey(), entry.getValue());
                }
            }
            profiles.clear();
            profiles.putAll(reordered);
        }
        save();
        return normalized.copy();
    }

    public synchronized boolean remove(String id) {
        if (id == null || id.isBlank()) {
            return false;
        }
        AfkBotProfile removed = profiles.remove(keyOf(id));
        if (removed == null) {
            return false;
        }
        save();
        return true;
    }

    public synchronized void save() {
        StorageRoot root = new StorageRoot();
        root.bots = new ArrayList<>(profiles.values());
        try {
            Files.createDirectories(filePath.getParent());
            Files.writeString(filePath, GSON.toJson(root), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Debug.info("[SFH+][AfkBot] 保存小号列表失败: " + e.getMessage());
        }
    }

    private String ensureUniqueId(String candidate) {
        String base = AfkBotProfile.sanitizeId(candidate);
        if (base.isEmpty() || "all".equalsIgnoreCase(base)) {
            base = "Bot";
        }
        String key = keyOf(base);
        if (!profiles.containsKey(key)) {
            return base;
        }
        for (int i = 2; i < 1000; i++) {
            String suffix = "_" + i;
            String prefix = base.length() + suffix.length() > AfkBotProfile.MAX_ID_LENGTH
                    ? base.substring(0, AfkBotProfile.MAX_ID_LENGTH - suffix.length())
                    : base;
            String next = prefix + suffix;
            String nextKey = keyOf(next);
            if (!profiles.containsKey(nextKey)) {
                return next;
            }
        }
        return base + "_" + System.currentTimeMillis();
    }

    public static String keyOf(@Nullable String id) {
        return id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
    }
}
