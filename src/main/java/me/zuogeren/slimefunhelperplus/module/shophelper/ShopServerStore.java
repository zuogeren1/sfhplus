package me.zuogeren.slimefunhelperplus.module.shophelper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import me.matl114.hacks.utils.CommonUtils;
import me.matl114.utils.Debug;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.item.ItemStack;

/**
 * 按服务器地址隔离读写 {@link ShopServerProfile}。
 *
 * <p>每个服务器（或单人存档）都会在 {@code config/slimefunhelper-plus/shophelper/servers/}
 * 下生成独立的 JSON 文件，保证入口录制、自定义出售名单与商店缓存互不串服。
 */
public final class ShopServerStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Pattern TITLE_PAGE_PATTERN =
            Pattern.compile("^(.*?)(\\d+)(?:\\s*(?:/\\s*\\d+|页))?\\s*$");
    private final Path serversDir;
    private final Map<String, ShopServerProfile> cache = new ConcurrentHashMap<>();

    public ShopServerStore() {
        this.serversDir = FabricLoader.getInstance()
                .getConfigDir()
                .resolve("slimefunhelper-plus")
                .resolve("shophelper")
                .resolve("servers");
    }

    public String currentServerKey() {
        String raw = CommonUtils.getServerName();
        return sanitizeKey(raw);
    }

    public static String sanitizeKey(String raw) {
        if (raw == null || raw.isBlank()) {
            return "local";
        }
        String sanitized = raw.trim().replaceAll("[^a-zA-Z0-9._-]", "_");
        return sanitized.isEmpty() ? "local" : sanitized;
    }

    public synchronized ShopServerProfile getCurrentProfile() {
        return getProfile(currentServerKey());
    }

    public synchronized ShopServerProfile getProfile(String serverKey) {
        String key = sanitizeKey(serverKey);
        return cache.computeIfAbsent(key, this::loadFromDisk);
    }

    public synchronized void saveCurrentProfile() {
        saveProfile(getCurrentProfile());
    }

    public synchronized void saveProfile(ShopServerProfile profile) {
        if (profile == null) {
            return;
        }
        String key = sanitizeKey(profile.serverKey);
        profile.serverKey = key;
        cache.put(key, profile);
        Path file = serversDir.resolve(key + ".json");
        try {
            Files.createDirectories(serversDir);
            Files.writeString(file, GSON.toJson(profile), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Debug.info("[ShopHelper] 保存服务器缓存失败: " + file + " -> " + e.getMessage());
        }
    }

    public static String buildEntrySignature(ShopServerProfile profile, String resolvedEntryCmd) {
        String cmd = resolvedEntryCmd == null ? "" : resolvedEntryCmd.trim();
        int steps = profile == null || profile.entrySteps == null ? 0 : profile.entrySteps.size();
        return cmd + "#" + steps;
    }

    /**
     * 判断当前服务器的商店缓存是否已完整覆盖当前入口商店全部页码。
     * 既支持全扫完成后的显式标记，也可从连续 {@code 1..N} 且末页未满 45 格的浏览缓存中自动识别。
     */
    public synchronized boolean hasCompleteCatalog(ShopServerProfile profile, String entrySignature) {
        if (profile == null || profile.catalog == null || profile.catalog.isEmpty()) {
            return false;
        }
        if (profile.catalogComplete) {
            return profile.catalogEntrySignature == null
                    || profile.catalogEntrySignature.isBlank()
                    || profile.catalogEntrySignature.equals(entrySignature);
        }
        if (inferSingleShopComplete(profile)) {
            profile.catalogComplete = true;
            profile.catalogEntrySignature = entrySignature == null ? "" : entrySignature;
            saveProfile(profile);
            return true;
        }
        return false;
    }

    public synchronized boolean isMissingFromCompleteCatalog(
            ShopServerProfile profile, String entrySignature, ItemStack sample) {
        if (!hasCompleteCatalog(profile, entrySignature)) {
            return false;
        }
        String key = ShopItemMatcher.toCacheKey(sample);
        return !key.isEmpty() && !profile.catalog.containsKey(key);
    }

    public synchronized void markCatalogComplete(ShopServerProfile profile, String entrySignature) {
        if (profile == null) {
            return;
        }
        profile.catalogComplete = true;
        profile.catalogEntrySignature = entrySignature == null ? "" : entrySignature;
        saveProfile(profile);
    }

    public synchronized void clearCatalog(ShopServerProfile profile) {
        if (profile == null) {
            return;
        }
        profile.catalog.clear();
        profile.catalogComplete = false;
        profile.catalogEntrySignature = "";
        saveProfile(profile);
    }

    private static boolean inferSingleShopComplete(ShopServerProfile profile) {
        String singlePrefix = null;
        int maxPage = 0;
        Map<Integer, Integer> countsByPage = new HashMap<>();
        for (ShopServerProfile.CachedShopItem item : profile.catalog.values()) {
            TitlePageInfo info = parseTitlePageInfo(item.shopTitle);
            if (info == null || info.page() < 1) {
                return false;
            }
            if (singlePrefix == null) {
                singlePrefix = info.prefix();
            } else if (!singlePrefix.equals(info.prefix())) {
                return false;
            }
            maxPage = Math.max(maxPage, info.page());
            countsByPage.merge(info.page(), 1, Integer::sum);
        }
        if (maxPage <= 0 || countsByPage.getOrDefault(maxPage, 0) >= 45) {
            return false;
        }
        for (int p = 1; p <= maxPage; p++) {
            if (!countsByPage.containsKey(p)) {
                return false;
            }
        }
        return true;
    }

    public record TitlePageInfo(String prefix, int page) {}

    public static TitlePageInfo parseTitlePageInfo(String rawTitle) {
        String plain = ShopItemMatcher.stripColor(rawTitle).trim();
        if (plain.isEmpty()) {
            return null;
        }
        Matcher matcher = TITLE_PAGE_PATTERN.matcher(plain);
        if (!matcher.matches()) {
            return null;
        }
        try {
            int page = Integer.parseInt(matcher.group(2));
            String prefix = matcher.group(1) == null ? "" : matcher.group(1).trim();
            return new TitlePageInfo(prefix, page);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private ShopServerProfile loadFromDisk(String key) {
        Path file = serversDir.resolve(key + ".json");
        if (Files.isRegularFile(file)) {
            try {
                String json = Files.readString(file, StandardCharsets.UTF_8);
                ShopServerProfile loaded = GSON.fromJson(json, ShopServerProfile.class);
                if (loaded != null) {
                    normalize(loaded, key);
                    return loaded;
                }
            } catch (Exception e) {
                Debug.info("[ShopHelper] 读取服务器缓存失败，已重建: " + file + " -> " + e.getMessage());
            }
        }
        ShopServerProfile created = new ShopServerProfile();
        created.serverKey = key;
        return created;
    }

    private static void normalize(ShopServerProfile profile, String key) {
        profile.serverKey = key;
        if (profile.entryCommand == null) {
            profile.entryCommand = "";
        }
        if (profile.entrySteps == null) {
            profile.entrySteps = new ArrayList<>();
        }
        if (profile.customSellRules == null) {
            profile.customSellRules = new ArrayList<>();
        }
        if (profile.catalogEntrySignature == null) {
            profile.catalogEntrySignature = "";
        }
        if (profile.catalog == null) {
            profile.catalog = new LinkedHashMap<>();
        }
    }
}
