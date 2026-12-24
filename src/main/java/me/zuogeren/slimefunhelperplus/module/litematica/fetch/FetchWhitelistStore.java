package me.zuogeren.slimefunhelperplus.module.litematica.fetch;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import me.matl114.hacks.modules.inv.ChestHistory;
import me.matl114.hacks.utils.CommonUtils;
import me.matl114.utils.Debug;
import me.matl114.utils.collections.IndexEntry;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.RemoteContainerOps;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.SelectionChestFinder;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.SelectionChestFinder.IntBox;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 投影助手 仓库容器白名单存储：按「服务器 + 维度」持久化到 JSON，并复用宿主 {@link ChestHistory} 记录容器内容。
 */
public final class FetchWhitelistStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public record AddResult(int added, int alreadyPresent, int totalInDim, int unrecordedInDim) {}

    public record RemoveResult(int removed, int totalInDim) {}

    private static final class StoredEntry {
        String dimension;
        int doubleX;
        int y;
        int doubleZ;

        StoredEntry() {}

        StoredEntry(ContainerPosition pos) {
            this.dimension = pos.world().identifier().toString();
            this.doubleX = pos.doubleX();
            this.y = pos.y();
            this.doubleZ = pos.doubleZ();
        }

        @Nullable
        ContainerPosition toContainerPosition() {
            if (dimension == null || dimension.isBlank()) {
                return null;
            }
            Identifier id = Identifier.tryParse(dimension);
            if (id == null) {
                return null;
            }
            ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, id);
            return new ContainerPosition(key, doubleX, y, doubleZ);
        }
    }

    private static final class StoredFile {
        int version = 2;
        Map<String, List<StoredEntry>> servers = new LinkedHashMap<>();
        Map<String, Map<String, StoredEntry>> dumpChests = new LinkedHashMap<>();
    }

    private final Path filePath;
    private final Path legacyFilePath;
    private final Map<String, Map<ResourceKey<Level>, Set<ContainerPosition>>> cache = new LinkedHashMap<>();
    private final Map<String, Map<ResourceKey<Level>, ContainerPosition>> dumpCache = new LinkedHashMap<>();
    private boolean loaded = false;

    public FetchWhitelistStore() {
        Path dir = FabricLoader.getInstance()
                .getConfigDir()
                .resolve("slimefunhelper-plus");
        this.filePath = dir.resolve("litematica-helper-whitelist.json");
        this.legacyFilePath = dir.resolve("litefetch-whitelist.json");
    }

    public static String currentServerKey() {
        String raw = CommonUtils.getServerName();
        if (raw == null || raw.isBlank()) {
            return "local";
        }
        String sanitized = raw.trim().replaceAll("[^a-zA-Z0-9._-]", "_");
        return sanitized.isEmpty() ? "local" : sanitized;
    }

    private synchronized void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        cache.clear();
        dumpCache.clear();
        Path readPath = Files.exists(filePath) ? filePath : legacyFilePath;
        if (!Files.exists(readPath)) {
            return;
        }
        try {
            String raw = Files.readString(readPath, StandardCharsets.UTF_8);
            StoredFile data = GSON.fromJson(raw, StoredFile.class);
            if (data == null) {
                return;
            }
            if (data.servers != null) {
                for (Map.Entry<String, List<StoredEntry>> serverEntry : data.servers.entrySet()) {
                    String serverKey = serverEntry.getKey();
                    if (serverKey == null || serverKey.isBlank() || serverEntry.getValue() == null) {
                        continue;
                    }
                    Map<ResourceKey<Level>, Set<ContainerPosition>> dimMap =
                            cache.computeIfAbsent(serverKey, k -> new LinkedHashMap<>());
                    for (StoredEntry item : serverEntry.getValue()) {
                        ContainerPosition pos = item == null ? null : item.toContainerPosition();
                        if (pos == null) {
                            continue;
                        }
                        dimMap.computeIfAbsent(pos.world(), k -> new LinkedHashSet<>()).add(pos);
                    }
                }
            }
            if (data.dumpChests != null) {
                for (Map.Entry<String, Map<String, StoredEntry>> serverEntry : data.dumpChests.entrySet()) {
                    String serverKey = serverEntry.getKey();
                    if (serverKey == null || serverKey.isBlank() || serverEntry.getValue() == null) {
                        continue;
                    }
                    Map<ResourceKey<Level>, ContainerPosition> dimMap =
                            dumpCache.computeIfAbsent(serverKey, k -> new LinkedHashMap<>());
                    for (StoredEntry item : serverEntry.getValue().values()) {
                        ContainerPosition pos = item == null ? null : item.toContainerPosition();
                        if (pos != null) {
                            dimMap.put(pos.world(), pos);
                        }
                    }
                }
            }
        } catch (Exception e) {
            Debug.info("[LitematicaHelper] 读取白名单文件失败，将从空名单开始: " + e.getMessage());
        }
    }

    private synchronized void saveToDisk() {
        try {
            Files.createDirectories(filePath.getParent());
            StoredFile data = new StoredFile();
            for (Map.Entry<String, Map<ResourceKey<Level>, Set<ContainerPosition>>> serverEntry : cache.entrySet()) {
                List<StoredEntry> list = new ArrayList<>();
                for (Set<ContainerPosition> positions : serverEntry.getValue().values()) {
                    for (ContainerPosition pos : positions) {
                        list.add(new StoredEntry(pos));
                    }
                }
                if (!list.isEmpty()) {
                    data.servers.put(serverEntry.getKey(), list);
                }
            }
            for (Map.Entry<String, Map<ResourceKey<Level>, ContainerPosition>> serverEntry : dumpCache.entrySet()) {
                Map<String, StoredEntry> map = new LinkedHashMap<>();
                for (Map.Entry<ResourceKey<Level>, ContainerPosition> dimEntry : serverEntry.getValue().entrySet()) {
                    map.put(dimEntry.getKey().identifier().toString(), new StoredEntry(dimEntry.getValue()));
                }
                if (!map.isEmpty()) {
                    data.dumpChests.put(serverEntry.getKey(), map);
                }
            }
            Files.writeString(filePath, GSON.toJson(data), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Debug.info("[LitematicaHelper] 保存白名单文件失败: " + e.getMessage());
        }
    }

    public synchronized Set<ContainerPosition> getForDimension(@Nullable ResourceKey<Level> dimension) {
        ensureLoaded();
        if (dimension == null) {
            return Collections.emptySet();
        }
        Map<ResourceKey<Level>, Set<ContainerPosition>> dimMap = cache.get(currentServerKey());
        if (dimMap == null) {
            return Collections.emptySet();
        }
        Set<ContainerPosition> set = dimMap.get(dimension);
        if (set == null || set.isEmpty()) {
            return Collections.emptySet();
        }
        return new LinkedHashSet<>(set);
    }

    public synchronized List<ContainerPosition> queryInRadius(
            @Nullable ResourceKey<Level> dimension, @Nullable Vec3 anchorPos, double radius) {
        Set<ContainerPosition> all = getForDimension(dimension);
        if (all.isEmpty()) {
            return List.of();
        }
        List<ContainerPosition> result = new ArrayList<>(all.size());
        boolean limitRadius = anchorPos != null && radius > 0.0D;
        double radiusSqr = radius * radius;
        for (ContainerPosition pos : all) {
            if (limitRadius && pos.getCenterPosition().distanceToSqr(anchorPos) > radiusSqr) {
                continue;
            }
            result.add(pos);
        }
        return result;
    }

    public synchronized AddResult addSelection(Minecraft mc) {
        ensureLoaded();
        if (mc == null || mc.level == null) {
            return new AddResult(0, 0, 0, 0);
        }
        List<IntBox> boxes = SelectionChestFinder.collectWoodenStickSelectionBoxes();
        if (boxes.isEmpty()) {
            ResourceKey<Level> dim = mc.level.dimension();
            int total = getForDimension(dim).size();
            return new AddResult(0, 0, total, countUnrecorded(dim, null, 0.0D));
        }
        List<ContainerPosition> found = collectContainersInBoxes(mc, boxes);
        ResourceKey<Level> dim = mc.level.dimension();
        Map<ResourceKey<Level>, Set<ContainerPosition>> dimMap =
                cache.computeIfAbsent(currentServerKey(), k -> new LinkedHashMap<>());
        Set<ContainerPosition> set = dimMap.computeIfAbsent(dim, k -> new LinkedHashSet<>());
        int added = 0;
        int already = 0;
        for (ContainerPosition pos : found) {
            if (pos.isDouble()) {
                // 双箱加入时清理此前可能按单箱录入的半边记录，防止同一箱子重复计入库存
                set.remove(ContainerPosition.ofPosition(pos.getFirst()));
                set.remove(ContainerPosition.ofPosition(pos.getSecond()));
            }
            if (set.add(pos)) {
                added++;
            } else {
                already++;
            }
        }
        if (added > 0) {
            saveToDisk();
        }
        return new AddResult(added, already, set.size(), countUnrecorded(dim, null, 0.0D));
    }

    public synchronized RemoveResult removeSelection(Minecraft mc) {
        ensureLoaded();
        if (mc == null || mc.level == null) {
            return new RemoveResult(0, 0);
        }
        ResourceKey<Level> dim = mc.level.dimension();
        Map<ResourceKey<Level>, Set<ContainerPosition>> dimMap = cache.get(currentServerKey());
        if (dimMap == null) {
            return new RemoveResult(0, 0);
        }
        Set<ContainerPosition> set = dimMap.get(dim);
        if (set == null || set.isEmpty()) {
            return new RemoveResult(0, 0);
        }
        List<IntBox> boxes = SelectionChestFinder.collectWoodenStickSelectionBoxes();
        if (boxes.isEmpty()) {
            return new RemoveResult(0, set.size());
        }
        int before = set.size();
        set.removeIf(pos -> SelectionChestFinder.isContainerInSelection(mc, pos, boxes));
        int removed = before - set.size();
        if (removed > 0) {
            if (set.isEmpty()) {
                dimMap.remove(dim);
            }
            saveToDisk();
        }
        return new RemoveResult(removed, set.size());
    }

    public synchronized int clearDimension(@Nullable ResourceKey<Level> dimension) {
        ensureLoaded();
        if (dimension == null) {
            return 0;
        }
        Map<ResourceKey<Level>, Set<ContainerPosition>> dimMap = cache.get(currentServerKey());
        if (dimMap == null) {
            return 0;
        }
        Set<ContainerPosition> removed = dimMap.remove(dimension);
        int count = removed == null ? 0 : removed.size();
        if (count > 0) {
            saveToDisk();
        }
        return count;
    }

    public synchronized boolean removeEntry(ContainerPosition pos) {
        ensureLoaded();
        if (pos == null) {
            return false;
        }
        Map<ResourceKey<Level>, Set<ContainerPosition>> dimMap = cache.get(currentServerKey());
        if (dimMap == null) {
            return false;
        }
        Set<ContainerPosition> set = dimMap.get(pos.world());
        if (set == null || !set.remove(pos)) {
            return false;
        }
        if (set.isEmpty()) {
            dimMap.remove(pos.world());
        }
        saveToDisk();
        return true;
    }

    @Nullable
    public synchronized ContainerPosition getDumpChest(@Nullable ResourceKey<Level> dimension) {
        ensureLoaded();
        if (dimension == null) {
            return null;
        }
        Map<ResourceKey<Level>, ContainerPosition> dimMap = dumpCache.get(currentServerKey());
        return dimMap == null ? null : dimMap.get(dimension);
    }

    public synchronized void setDumpChest(@Nullable ContainerPosition pos) {
        ensureLoaded();
        if (pos == null) {
            return;
        }
        dumpCache.computeIfAbsent(currentServerKey(), k -> new LinkedHashMap<>()).put(pos.world(), pos);
        saveToDisk();
    }

    public synchronized boolean clearDumpChest(@Nullable ResourceKey<Level> dimension) {
        ensureLoaded();
        if (dimension == null) {
            return false;
        }
        Map<ResourceKey<Level>, ContainerPosition> dimMap = dumpCache.get(currentServerKey());
        if (dimMap == null || dimMap.remove(dimension) == null) {
            return false;
        }
        if (dimMap.isEmpty()) {
            dumpCache.remove(currentServerKey());
        }
        saveToDisk();
        return true;
    }

    public int countUnrecorded(
            @Nullable ResourceKey<Level> dimension, @Nullable Vec3 anchorPos, double radius) {
        int count = 0;
        for (ContainerPosition pos : queryInRadius(dimension, anchorPos, radius)) {
            if (!isRecordedInChestHistory(pos)) {
                count++;
            }
        }
        return count;
    }

    public List<ContainerPosition> collectUnrecorded(
            @Nullable ResourceKey<Level> dimension,
            @Nullable Vec3 anchorPos,
            double radius,
            boolean includeRecorded) {
        List<ContainerPosition> list = new ArrayList<>();
        for (ContainerPosition pos : queryInRadius(dimension, anchorPos, radius)) {
            if (includeRecorded || !isRecordedInChestHistory(pos)) {
                list.add(pos);
            }
        }
        return list;
    }

    public static boolean isRecordedInChestHistory(@Nullable ContainerPosition pos) {
        if (pos == null || ChestHistory.INSTANCE == null) {
            return false;
        }
        return ChestHistory.INSTANCE.getEntry(pos) != null;
    }

    /** 将刚打开或刚取过货的容器快照写回宿主 {@link ChestHistory}，保证两处库存视图始终一致。 */
    public static void writeToChestHistory(
            Minecraft mc,
            ContainerPosition pos,
            AbstractContainerMenu menu,
            int topSize,
            @Nullable Component title) {
        if (mc == null || mc.level == null || pos == null || menu == null || topSize <= 0) {
            return;
        }
        if (ChestHistory.INSTANCE == null) {
            return;
        }
        SimpleContainer snapshot = RemoteContainerOps.snapshotTop(menu, topSize);
        BlockPos blockPos = pos.getFirst().getPos();
        BlockState state = mc.level.getBlockState(blockPos);
        Block block = state.getBlock();
        List<IndexEntry<ItemStack>> slots = new ArrayList<>();
        for (int i = 0; i < snapshot.getContainerSize(); i++) {
            ItemStack st = snapshot.getItem(i);
            if (!st.isEmpty()) {
                slots.add(new IndexEntry<>(i, st.copy()));
            }
        }
        Optional<Component> optTitle = title != null
                ? Optional.of(title)
                : Optional.of(block.getName());
        ChestHistory.Entry entry = new ChestHistory.Entry(
                slots,
                snapshot.getContainerSize(),
                optTitle,
                Optional.of(block),
                Optional.of(pos));
        // update 会将 dirty 置为 true，使宿主开启持久化存储时能正常落盘
        entry.update(snapshot);
        ChestHistory.INSTANCE.onAddEntry(pos, state, entry);
    }

    private static List<ContainerPosition> collectContainersInBoxes(Minecraft mc, List<IntBox> selectionBoxes) {
        List<ContainerPosition> result = new ArrayList<>();
        if (mc.level == null || selectionBoxes.isEmpty()) {
            return result;
        }
        Set<ContainerPosition> seen = new LinkedHashSet<>();
        Set<Long> visitedChunks = new LinkedHashSet<>();
        for (IntBox box : selectionBoxes) {
            int minCx = box.minX() >> 4;
            int maxCx = box.maxX() >> 4;
            int minCz = box.minZ() >> 4;
            int maxCz = box.maxZ() >> 4;
            for (int cx = minCx; cx <= maxCx; cx++) {
                for (int cz = minCz; cz <= maxCz; cz++) {
                    long chunkKey = ((long) cx << 32) | (cz & 0xFFFFFFFFL);
                    if (!visitedChunks.add(chunkKey)) {
                        continue;
                    }
                    LevelChunk chunk = mc.level.getChunkSource().getChunkNow(cx, cz);
                    if (chunk == null) {
                        continue;
                    }
                    for (BlockEntity be : chunk.getBlockEntities().values()) {
                        if (!(be instanceof ChestBlockEntity
                                || be instanceof BarrelBlockEntity
                                || be instanceof ShulkerBoxBlockEntity
                                || be instanceof DispenserBlockEntity
                                || be instanceof HopperBlockEntity)) {
                            continue;
                        }
                        BlockPos pos = be.getBlockPos();
                        if (!isPosInAnyBox(pos, selectionBoxes)) {
                            continue;
                        }
                        ContainerPosition resolved = ContainerPosition.resolve(mc.level, pos);
                        if (seen.add(resolved)) {
                            result.add(resolved);
                        }
                    }
                }
            }
        }
        return result;
    }

    private static boolean isPosInAnyBox(BlockPos pos, List<IntBox> boxes) {
        for (IntBox box : boxes) {
            if (box.contains(pos)) {
                return true;
            }
        }
        return false;
    }
}
