package me.zuogeren.slimefunhelperplus.module.litematica.restock;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.selection.AreaSelection;
import fi.dy.masa.litematica.selection.AreaSelectionSimple;
import fi.dy.masa.litematica.selection.Box;
import fi.dy.masa.litematica.selection.SelectionManager;
import fi.dy.masa.litematica.selection.SelectionMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.aleksilassila.litematica.printer.integration.inventory.MaterialRequest;
import me.matl114.hacks.MovTasks;
import me.matl114.hacks.modules.interact.InteractExtra;
import me.matl114.hacks.utils.survival.StorageManager;
import me.matl114.utils.MathUtils;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopShulkerPacker;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.Container;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * 从 Litematica 木棍默认工具选区中筛选符合条件的已缓存容器，并校验可达落脚点。
 */
public final class SelectionChestFinder {
    private SelectionChestFinder() {}

    public record IntBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        public boolean contains(BlockPos pos) {
            return pos != null
                    && pos.getX() >= minX
                    && pos.getX() <= maxX
                    && pos.getY() >= minY
                    && pos.getY() <= maxY
                    && pos.getZ() >= minZ
                    && pos.getZ() <= maxZ;
        }
    }

    public enum MatchKind {
        LOOSE,
        SHULKER_WITH_ITEM
    }

    public record FetchCandidate(ContainerPosition position, MatchKind matchKind, double distSqr) {}

    public record ReturnCandidate(ContainerPosition position, int priorityTier, double distSqr) {}

    public static List<IntBox> collectWoodenStickSelectionBoxes() {
        List<IntBox> boxes = new ArrayList<>();
        try {
            SelectionManager selectionManager = DataManager.getSelectionManager();
            if (selectionManager == null) {
                return boxes;
            }
            AreaSelection selection = selectionManager.getCurrentSelection();
            if (selection == null) {
                return boxes;
            }
            if (selectionManager.getSelectionMode() == SelectionMode.NORMAL) {
                List<Box> regionBoxes = selection.getAllSubRegionBoxes();
                if (regionBoxes != null) {
                    for (Box box : regionBoxes) {
                        IntBox parsed = toIntBox(box);
                        if (parsed != null) {
                            boxes.add(parsed);
                        }
                    }
                }
            } else {
                AreaSelectionSimple simpleArea = DataManager.getSimpleArea();
                if (simpleArea != null) {
                    IntBox parsed = toIntBox(selection.getSubRegionBox(simpleArea.getName()));
                    if (parsed != null) {
                        boxes.add(parsed);
                    }
                }
            }
        } catch (Throwable ignored) {
            return List.of();
        }
        return boxes;
    }

    @Nullable
    private static IntBox toIntBox(@Nullable Box box) {
        if (box == null || box.getPos1() == null || box.getPos2() == null) {
            return null;
        }
        BlockPos p1 = box.getPos1();
        BlockPos p2 = box.getPos2();
        return new IntBox(
                Math.min(p1.getX(), p2.getX()),
                Math.min(p1.getY(), p2.getY()),
                Math.min(p1.getZ(), p2.getZ()),
                Math.max(p1.getX(), p2.getX()),
                Math.max(p1.getY(), p2.getY()),
                Math.max(p1.getZ(), p2.getZ()));
    }

    public static boolean isContainerInSelection(
            Minecraft mc, ContainerPosition pos, List<IntBox> selectionBoxes) {
        if (mc.level == null || pos == null || selectionBoxes.isEmpty()) {
            return false;
        }
        if (!mc.level.dimension().equals(pos.world())) {
            return false;
        }
        BlockPos first = pos.getFirst().getPos();
        BlockPos second = pos.isDouble() ? pos.getSecond().getPos() : null;
        for (IntBox box : selectionBoxes) {
            if (box.contains(first) || (second != null && box.contains(second))) {
                return true;
            }
        }
        return false;
    }

    public static boolean isValidOpenableContainer(Minecraft mc, ContainerPosition pos) {
        if (mc.level == null || pos == null) {
            return false;
        }
        BlockPos first = pos.getFirst().getPos();
        if (!mc.level.getChunkSource().hasChunk(first.getX() >> 4, first.getZ() >> 4)) {
            return false;
        }
        if (pos.isDouble()) {
            BlockPos second = pos.getSecond().getPos();
            if (!mc.level.getChunkSource().hasChunk(second.getX() >> 4, second.getZ() >> 4)) {
                return false;
            }
        }
        return StorageManager.isContainer(pos) && StorageManager.canOpen(pos);
    }

    /** 枚举木棍选区范围内所有已加载、可打开的容器（按双箱去重，可选跳过已缓存容器）。 */
    public static List<ContainerPosition> collectScanTargets(
            Minecraft mc, RemoteContainerCache cache, List<IntBox> selectionBoxes, boolean rescanCached) {
        List<ContainerPosition> targets = new ArrayList<>();
        if (mc == null || mc.level == null || mc.player == null || selectionBoxes.isEmpty()) {
            return targets;
        }
        Set<ContainerPosition> seen = new HashSet<>();
        Set<Long> visitedChunks = new HashSet<>();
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
                        BlockPos bePos = be.getBlockPos();
                        if (!isPosInAnyBox(bePos, selectionBoxes)) {
                            continue;
                        }
                        ContainerPosition resolved = ContainerPosition.resolve(mc.level, bePos);
                        if (!seen.add(resolved)) {
                            continue;
                        }
                        if (!isValidOpenableContainer(mc, resolved)) {
                            continue;
                        }
                        if (!rescanCached && cache != null && cache.contains(resolved)) {
                            continue;
                        }
                        targets.add(resolved);
                    }
                }
            }
        }
        Vec3 playerPos = mc.player.position();
        targets.sort(Comparator.comparingDouble(p -> p.getCenterPosition().distanceToSqr(playerPos)));
        return targets;
    }

    private static boolean isPosInAnyBox(BlockPos pos, List<IntBox> boxes) {
        for (IntBox box : boxes) {
            if (box.contains(pos)) {
                return true;
            }
        }
        return false;
    }

    public static List<FetchCandidate> findFetchCandidates(
            Minecraft mc,
            RemoteContainerCache cache,
            MaterialRequest request,
            List<IntBox> selectionBoxes,
            double maxDistance,
            boolean allowShulkerBoxes,
            Map<ContainerPosition, Long> cooldowns,
            long nowTick) {
        List<FetchCandidate> candidates = new ArrayList<>();
        if (mc.player == null || mc.level == null || cache == null || selectionBoxes.isEmpty()) {
            return candidates;
        }
        Vec3 playerPos = mc.player.position();
        double maxDistSqr = maxDistance * maxDistance;
        for (RemoteContainerCache.CachedContainer entry : cache.getAllEntries()) {
            if (entry == null || entry.position() == null) {
                continue;
            }
            ContainerPosition pos = entry.position();
            if (isOnCooldown(cooldowns, pos, nowTick)) {
                continue;
            }
            if (!isContainerInSelection(mc, pos, selectionBoxes)) {
                continue;
            }
            double distSqr = pos.getCenterPosition().distanceToSqr(playerPos);
            if (distSqr > maxDistSqr) {
                continue;
            }
            if (!isValidOpenableContainer(mc, pos)) {
                continue;
            }
            Container inv = entry.inventory();
            if (inv == null) {
                continue;
            }
            MatchKind match = matchInventory(inv, request, allowShulkerBoxes);
            if (match != null) {
                candidates.add(new FetchCandidate(pos, match, distSqr));
            }
        }
        candidates.sort(Comparator.comparingInt((FetchCandidate c) -> c.matchKind().ordinal())
                .thenComparingDouble(FetchCandidate::distSqr));
        return candidates;
    }

    /** 仅在范围内无候选时调用，判断选区里是否存在因超出最大传送距离而被过滤的匹配容器。 */
    public static boolean hasOutOfRangeMatch(
            Minecraft mc,
            RemoteContainerCache cache,
            MaterialRequest request,
            List<IntBox> selectionBoxes,
            double maxDistance,
            boolean allowShulkerBoxes) {
        if (mc.player == null || mc.level == null || cache == null || selectionBoxes.isEmpty()) {
            return false;
        }
        Vec3 playerPos = mc.player.position();
        double maxDistSqr = maxDistance * maxDistance;
        for (RemoteContainerCache.CachedContainer entry : cache.getAllEntries()) {
            if (entry == null || entry.position() == null) {
                continue;
            }
            ContainerPosition pos = entry.position();
            if (!isContainerInSelection(mc, pos, selectionBoxes)) {
                continue;
            }
            if (pos.getCenterPosition().distanceToSqr(playerPos) <= maxDistSqr) {
                continue;
            }
            Container inv = entry.inventory();
            if (inv != null && matchInventory(inv, request, allowShulkerBoxes) != null) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    public static MatchKind matchInventory(
            Container inv, MaterialRequest request, boolean allowShulkerBoxes) {
        boolean foundShulker = false;
        int size = inv.getContainerSize();
        for (int i = 0; i < size; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            if (matchesLoose(stack, request)) {
                return MatchKind.LOOSE;
            }
            if (allowShulkerBoxes
                    && !request.emptyShulkerOnly()
                    && !foundShulker
                    && matchesShulkerContainingItem(stack, request)) {
                foundShulker = true;
            }
        }
        return foundShulker ? MatchKind.SHULKER_WITH_ITEM : null;
    }

    public static boolean matchesLoose(ItemStack stack, MaterialRequest request) {
        if (stack == null || stack.isEmpty() || !request.accepts(stack.getItem())) {
            return false;
        }
        if (request.emptyShulkerOnly()) {
            return ShopShulkerPacker.isEmptyShulkerBox(stack);
        }
        return !request.hasCustomComponents();
    }

    public static boolean matchesShulkerContainingItem(ItemStack stack, MaterialRequest request) {
        if (!ShopShulkerPacker.isNonEmptyShulkerBox(stack)) {
            return false;
        }
        for (ItemStack inside : ShopShulkerPacker.readShulkerContents(stack)) {
            if (inside != null && !inside.isEmpty() && request.accepts(inside.getItem())) {
                return true;
            }
        }
        return false;
    }

    public static List<ReturnCandidate> findReturnCandidates(
            Minecraft mc,
            RemoteContainerCache cache,
            Item item,
            @Nullable ContainerPosition originChest,
            List<IntBox> selectionBoxes,
            double maxDistance,
            Map<ContainerPosition, Long> cooldowns,
            long nowTick) {
        List<ReturnCandidate> candidates = new ArrayList<>();
        if (mc.player == null || mc.level == null || cache == null || selectionBoxes.isEmpty()) {
            return candidates;
        }
        Vec3 playerPos = mc.player.position();
        double maxDistSqr = maxDistance * maxDistance;
        for (RemoteContainerCache.CachedContainer entry : cache.getAllEntries()) {
            if (entry == null || entry.position() == null) {
                continue;
            }
            ContainerPosition pos = entry.position();
            if (isOnCooldown(cooldowns, pos, nowTick)) {
                continue;
            }
            if (!isContainerInSelection(mc, pos, selectionBoxes)) {
                continue;
            }
            double distSqr = pos.getCenterPosition().distanceToSqr(playerPos);
            if (distSqr > maxDistSqr) {
                continue;
            }
            if (!isValidOpenableContainer(mc, pos)) {
                continue;
            }
            Container inv = entry.inventory();
            if (inv == null || !hasRoomFor(inv, item)) {
                continue;
            }
            if (item instanceof BlockItem blockItem
                    && blockItem.getBlock() instanceof ShulkerBoxBlock
                    && mc.level.getBlockState(pos.getFirst().getPos()).getBlock() instanceof ShulkerBoxBlock) {
                continue;
            }
            int tier;
            if (pos.equals(originChest)) {
                tier = 0;
            } else if (containsItem(inv, item)) {
                tier = 1;
            } else {
                tier = 2;
            }
            candidates.add(new ReturnCandidate(pos, tier, distSqr));
        }
        candidates.sort(Comparator.comparingInt(ReturnCandidate::priorityTier)
                .thenComparingDouble(ReturnCandidate::distSqr));
        return candidates;
    }

    public static boolean hasRoomFor(Container inv, Item item) {
        if (inv == null || item == null) {
            return false;
        }
        int maxStack = item.getDefaultMaxStackSize();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s == null || s.isEmpty()) {
                return true;
            }
            if (s.is(item) && s.getCount() < maxStack) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsItem(Container inv, Item item) {
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s != null && !s.isEmpty() && s.is(item)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isOnCooldown(
            Map<ContainerPosition, Long> cooldowns, ContainerPosition pos, long nowTick) {
        Long until = cooldowns.get(pos);
        return until != null && until > nowTick;
    }

    /**
     * 只允许悬停在容器正上方与容器交互：侧方落点在密集容器阵列里容易卡脚，
     * 潜影盒没关严时盖子会比普通方块高出最多 0.5 格，所以按当前碰撞箱顶部换算悬停高度。
     */
    @Nullable
    public static Vec3 findReachableStandPos(
            Minecraft mc, BlockPos containerPos, Vec3 fromPos, double maxDistance) {
        Vec3 stand = findHoverStandPos(mc, containerPos, fromPos);
        if (stand == null || stand == fromPos) {
            return stand;
        }
        if (MovTasks.generateTpSequence(fromPos, stand, false, maxDistance, true).isEmpty()) {
            return null;
        }
        return stand;
    }

    /** 只检查容器正上方的落脚点本身是否可用，不要求能从 {@code fromPos} 单跳直达。 */
    @Nullable
    public static Vec3 findHoverStandPos(Minecraft mc, BlockPos containerPos, Vec3 fromPos) {
        if (mc.player == null || mc.level == null || containerPos == null || fromPos == null) {
            return null;
        }
        double reachSqr = MathUtils.s2(InteractExtra.INSTANCE.getBlockReachAttribute());
        double eyeHeight = mc.player.getEyeHeight(mc.player.getPose());
        AABB blockBox = new AABB(containerPos);

        // 若起跳位置本身就在交互范围内且无碰撞，无需传送
        if (blockBox.distanceToSqr(fromPos.add(0, eyeHeight, 0)) <= reachSqr
                && !MovTasks.ENGIN.checkEnvironmentCollision(mc.player, fromPos, true)) {
            return fromPos;
        }

        double hover = 1.0D;
        BlockState state = mc.level.getBlockState(containerPos);
        VoxelShape shape = state.getCollisionShape(mc.level, containerPos);
        if (!shape.isEmpty()) {
            hover = Math.max(hover, shape.max(Direction.Axis.Y));
        }
        Vec3 candidate = new Vec3(
                containerPos.getX() + 0.5D, containerPos.getY() + hover + 1.0E-4D, containerPos.getZ() + 0.5D);
        if (blockBox.distanceToSqr(candidate.add(0, eyeHeight, 0)) > reachSqr) {
            return null;
        }
        if (MovTasks.ENGIN.checkEnvironmentCollision(mc.player, candidate, true)) {
            return null;
        }
        return candidate;
    }
}
