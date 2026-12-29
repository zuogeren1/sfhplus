package me.zuogeren.slimefunhelperplus.module.litematica.fetch;

import java.io.IOException;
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
import me.matl114.hacks.modules.interact.SequencedActionManager;
import me.matl114.hacks.modules.inv.ChestHistory;
import me.matl114.utils.Debug;
import me.matl114.utils.collections.IndexEntry;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.SelectionChestFinder;
import me.zuogeren.slimefunhelperplus.util.JsonStorageUtils;
import me.zuogeren.slimefunhelperplus.util.LitematicaSelectionUtils;
import me.zuogeren.slimefunhelperplus.util.LitematicaSelectionUtils.IntBox;
import me.zuogeren.slimefunhelperplus.util.ServerKeyUtils;
import me.zuogeren.slimefunhelperplus.util.SilentContainerUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 投影助手 仓库容器白名单存储：按「服务器 + 维度」持久化到 JSON，并复用宿主 {@link ChestHistory} 记录容器内容。
 */
public final class FetchWhitelistStore {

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
        Path dir = JsonStorageUtils.pluginConfigDir();
        this.filePath = dir.resolve("litematica-helper-whitelist.json");
        this.legacyFilePath = dir.resolve("litefetch-whitelist.json");
    }

    public static String currentServerKey() {
        return ServerKeyUtils.currentServerKey();
    }

    private synchronized void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        cache.clear();
        dumpCache.clear();
        Path readPath = Files.exists(filePath) ? filePath : legacyFilePath;
        try {
            String raw = JsonStorageUtils.readStringIfRegularFile(readPath);
            if (raw == null) {
                return;
            }
            StoredFile data = JsonStorageUtils.GSON.fromJson(raw, StoredFile.class);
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
            JsonStorageUtils.writeJsonAtomic(filePath, data);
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
        pruneLoadedContainers(mc);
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

    private enum ResolutionKind {
        FOUND,
        MISSING,
        PENDING
    }

    private record BlockResolution(ResolutionKind kind, @Nullable ContainerPosition pos) {
        private static final BlockResolution MISSING = new BlockResolution(ResolutionKind.MISSING, null);
        private static final BlockResolution PENDING = new BlockResolution(ResolutionKind.PENDING, null);

        private static BlockResolution found(ContainerPosition pos) {
            return new BlockResolution(ResolutionKind.FOUND, pos);
        }

        private boolean isPending() {
            return kind == ResolutionKind.PENDING;
        }
    }

    /** 与 {@link LitematicaSelectionUtils#collectContainersInBoxes} 保持一致的支持容器方块集合。 */
    public static boolean isSupportedContainerBlock(@Nullable BlockState state) {
        if (state == null) {
            return false;
        }
        Block block = state.getBlock();
        return block instanceof ChestBlock
                || block instanceof BarrelBlock
                || block instanceof ShulkerBoxBlock
                || block instanceof DispenserBlock
                || block instanceof HopperBlock;
    }

    /**
     * 只读存在性校验（供 3D 渲染帧过滤）：仅在目标区块已加载且确认容器已破坏/拆分时返回 {@code false}，
     * 区块未加载时保守返回 {@code true}。
     */
    public static boolean isPresentOrUnloaded(@Nullable Level level, @Nullable ContainerPosition pos) {
        if (level == null || pos == null) {
            return false;
        }
        if (!level.dimension().equals(pos.world())) {
            return false;
        }
        BlockPos first = pos.getFirst().getPos();
        if (!pos.isDouble()) {
            if (!isChunkLoaded(level, first)) {
                return true;
            }
            return isSupportedContainerBlock(level.getBlockState(first));
        }
        BlockPos second = pos.getSecond().getPos();
        if (!isChunkLoaded(level, first) || !isChunkLoaded(level, second)) {
            return true;
        }
        return isConnectedDoubleChest(first, level.getBlockState(first), second, level.getBlockState(second));
    }

    /**
     * 判断给定容器位置在当前已加载区块内是否已确认被破坏或形态变化（单双箱合并/拆分）。
     * 区块未加载或仍处于客户端破坏/放置预测等待服务端确认期间一律保守返回 {@code false}。
     */
    public static boolean isConfirmedInvalidInLoadedWorld(
            @Nullable Level level, @Nullable ContainerPosition pos) {
        if (level == null || pos == null || !level.dimension().equals(pos.world())) {
            return false;
        }
        BlockPos first = pos.getFirst().getPos();
        if (!pos.isDouble()) {
            if (!isChunkLoaded(level, first) || isWaitingBlockAck(first)) {
                return false;
            }
            BlockResolution res = resolveLoadedBlock(level, first);
            return res.kind() == ResolutionKind.MISSING
                    || (res.kind() == ResolutionKind.FOUND && !pos.equals(res.pos()));
        }
        BlockPos second = pos.getSecond().getPos();
        if (!isChunkLoaded(level, first) || !isChunkLoaded(level, second)) {
            return false;
        }
        if (isWaitingBlockAck(first) || isWaitingBlockAck(second)) {
            return false;
        }
        return !isConnectedDoubleChest(first, level.getBlockState(first), second, level.getBlockState(second));
    }

    /**
     * 核对当前维度下处于已加载区块中的白名单与卸货容器：
     * <ul>
     *   <li>容器已被破坏（不再是容器方块）时自动移除，避免残留“未记录”提示与幽灵高亮框；</li>
     *   <li>单箱与邻箱合并成大箱、或大箱被拆掉一半仅余半边箱子时自动同步为当前真实容器形态；</li>
     *   <li>未加载区块、跨区块大箱任一半未加载、或尚在等待破坏/放置服务端确认的位置一律保留不误删。</li>
     * </ul>
     */
    public synchronized int pruneLoadedContainers(@Nullable Minecraft mc) {
        ensureLoaded();
        if (mc == null || mc.level == null) {
            return 0;
        }
        Level level = mc.level;
        ResourceKey<Level> dim = level.dimension();
        String serverKey = currentServerKey();
        boolean changed = false;
        int touched = 0;

        Map<ResourceKey<Level>, Set<ContainerPosition>> dimMap = cache.get(serverKey);
        if (dimMap != null) {
            Set<ContainerPosition> set = dimMap.get(dim);
            if (set != null && !set.isEmpty()) {
                List<ContainerPosition> toRemove = null;
                List<ContainerPosition> toAdd = null;
                for (ContainerPosition entry : set) {
                    if (entry == null || !dim.equals(entry.world())) {
                        continue;
                    }
                    if (!entry.isDouble()) {
                        BlockPos first = entry.getFirst().getPos();
                        if (!isChunkLoaded(level, first) || isWaitingBlockAck(first)) {
                            continue;
                        }
                        BlockResolution res = resolveLoadedBlock(level, first);
                        if (res.kind() == ResolutionKind.MISSING) {
                            if (toRemove == null) {
                                toRemove = new ArrayList<>();
                            }
                            toRemove.add(entry);
                        } else if (res.kind() == ResolutionKind.FOUND && !entry.equals(res.pos())) {
                            if (toRemove == null) {
                                toRemove = new ArrayList<>();
                            }
                            if (toAdd == null) {
                                toAdd = new ArrayList<>();
                            }
                            toRemove.add(entry);
                            toAdd.add(res.pos());
                        }
                    } else {
                        BlockPos first = entry.getFirst().getPos();
                        BlockPos second = entry.getSecond().getPos();
                        if (!isChunkLoaded(level, first) || !isChunkLoaded(level, second)) {
                            continue;
                        }
                        if (isWaitingBlockAck(first) || isWaitingBlockAck(second)) {
                            continue;
                        }
                        BlockState s1 = level.getBlockState(first);
                        BlockState s2 = level.getBlockState(second);
                        if (isConnectedDoubleChest(first, s1, second, s2)) {
                            continue;
                        }
                        // 大箱拆裂或破坏时，仅保留仍为箱子且状态稳定的半边，防止原箱拆除后改放漏斗等方块误留名单
                        BlockResolution r1 = (s1.getBlock() instanceof ChestBlock)
                                ? resolveLoadedBlock(level, first)
                                : null;
                        BlockResolution r2 = (s2.getBlock() instanceof ChestBlock)
                                ? resolveLoadedBlock(level, second)
                                : null;
                        if ((r1 != null && r1.isPending()) || (r2 != null && r2.isPending())) {
                            continue;
                        }
                        if (toRemove == null) {
                            toRemove = new ArrayList<>();
                        }
                        toRemove.add(entry);
                        if (r1 != null && r1.kind() == ResolutionKind.FOUND) {
                            if (toAdd == null) {
                                toAdd = new ArrayList<>();
                            }
                            toAdd.add(r1.pos());
                        }
                        if (r2 != null && r2.kind() == ResolutionKind.FOUND) {
                            if (toAdd == null) {
                                toAdd = new ArrayList<>();
                            }
                            toAdd.add(r2.pos());
                        }
                    }
                }
                if (toRemove != null && !toRemove.isEmpty()) {
                    for (ContainerPosition dead : toRemove) {
                        if (set.remove(dead)) {
                            touched++;
                            changed = true;
                        }
                    }
                }
                if (toAdd != null && !toAdd.isEmpty()) {
                    for (ContainerPosition replacement : toAdd) {
                        if (replacement == null) {
                            continue;
                        }
                        if (replacement.isDouble()) {
                            set.remove(ContainerPosition.ofPosition(replacement.getFirst()));
                            set.remove(ContainerPosition.ofPosition(replacement.getSecond()));
                        }
                        if (set.add(replacement)) {
                            changed = true;
                        }
                    }
                }
                if (set.isEmpty()) {
                    dimMap.remove(dim);
                    if (dimMap.isEmpty()) {
                        cache.remove(serverKey);
                    }
                }
            }
        }

        Map<ResourceKey<Level>, ContainerPosition> dumpDimMap = dumpCache.get(serverKey);
        if (dumpDimMap != null) {
            ContainerPosition dump = dumpDimMap.get(dim);
            if (dump != null && dim.equals(dump.world())) {
                if (!dump.isDouble()) {
                    BlockPos first = dump.getFirst().getPos();
                    if (isChunkLoaded(level, first) && !isWaitingBlockAck(first)) {
                        BlockResolution res = resolveLoadedBlock(level, first);
                        if (res.kind() == ResolutionKind.MISSING) {
                            dumpDimMap.remove(dim);
                            changed = true;
                            touched++;
                        } else if (res.kind() == ResolutionKind.FOUND && !dump.equals(res.pos())) {
                            dumpDimMap.put(dim, res.pos());
                            changed = true;
                            touched++;
                        }
                    }
                } else {
                    BlockPos first = dump.getFirst().getPos();
                    BlockPos second = dump.getSecond().getPos();
                    if (isChunkLoaded(level, first)
                            && isChunkLoaded(level, second)
                            && !isWaitingBlockAck(first)
                            && !isWaitingBlockAck(second)) {
                        BlockState s1 = level.getBlockState(first);
                        BlockState s2 = level.getBlockState(second);
                        if (!isConnectedDoubleChest(first, s1, second, s2)) {
                            BlockResolution r1 = (s1.getBlock() instanceof ChestBlock)
                                    ? resolveLoadedBlock(level, first)
                                    : null;
                            BlockResolution r2 = (s2.getBlock() instanceof ChestBlock)
                                    ? resolveLoadedBlock(level, second)
                                    : null;
                            if ((r1 == null || !r1.isPending()) && (r2 == null || !r2.isPending())) {
                                ContainerPosition surviving = null;
                                if (r1 != null && r1.kind() == ResolutionKind.FOUND) {
                                    surviving = r1.pos();
                                } else if (r2 != null && r2.kind() == ResolutionKind.FOUND) {
                                    surviving = r2.pos();
                                }
                                if (surviving != null) {
                                    dumpDimMap.put(dim, surviving);
                                } else {
                                    dumpDimMap.remove(dim);
                                }
                                changed = true;
                                touched++;
                            }
                        }
                    }
                }
                if (dumpDimMap.isEmpty()) {
                    dumpCache.remove(serverKey);
                }
            }
        }

        if (changed) {
            saveToDisk();
        }
        return touched;
    }

    private static boolean isChunkLoaded(Level level, BlockPos pos) {
        return level.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4);
    }

    private static boolean isWaitingBlockAck(BlockPos pos) {
        SequencedActionManager manager = SequencedActionManager.INSTANCE;
        return manager != null
                && (manager.isWaitingBlockBreakResponse(pos) || manager.isWaitingBlockPlaceResponse(pos));
    }

    private static boolean isConnectedDoubleChest(
            BlockPos first, BlockState s1, BlockPos second, BlockState s2) {
        if (!(s1.getBlock() instanceof ChestBlock) || !(s2.getBlock() instanceof ChestBlock)) {
            return false;
        }
        if (!s1.hasProperty(ChestBlock.TYPE) || !s2.hasProperty(ChestBlock.TYPE)) {
            return false;
        }
        if (s1.getValue(ChestBlock.TYPE) == ChestType.SINGLE
                || s2.getValue(ChestBlock.TYPE) == ChestType.SINGLE) {
            return false;
        }
        Direction dir1 = ChestBlock.getConnectedDirection(s1);
        Direction dir2 = ChestBlock.getConnectedDirection(s2);
        return first.relative(dir1).equals(second) && second.relative(dir2).equals(first);
    }

    private static BlockResolution resolveLoadedBlock(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!isSupportedContainerBlock(state)) {
            return BlockResolution.MISSING;
        }
        if (state.getBlock() instanceof ChestBlock
                && state.hasProperty(ChestBlock.TYPE)
                && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            BlockPos other = pos.relative(ChestBlock.getConnectedDirection(state));
            if (!isChunkLoaded(level, other) || isWaitingBlockAck(other)) {
                return BlockResolution.PENDING;
            }
            BlockState otherState = level.getBlockState(other);
            if (isConnectedDoubleChest(pos, state, other, otherState)) {
                return BlockResolution.found(ContainerPosition.ofDouble(level, pos, other));
            }
            // 双箱另一半处于同步过渡态时暂不误删，等待下一次刷新再判
            return BlockResolution.PENDING;
        }
        return BlockResolution.found(ContainerPosition.ofSingle(level, pos));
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
        SimpleContainer snapshot = SilentContainerUtils.snapshotTop(menu, topSize);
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
        return LitematicaSelectionUtils.collectContainersInBoxes(mc, selectionBoxes);
    }
}
