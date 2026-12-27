package me.zuogeren.slimefunhelperplus.util;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import me.matl114.accessors.hacks.PlayerInteractionAccess;
import me.matl114.hacks.utils.move.goal.GoalBlockPos;
import me.matl114.hacks.utils.move.goal.GoalList;
import me.matl114.hacks.utils.move.goal.GoalNear;
import me.matl114.hacks.utils.move.goal.IPathGoal;
import me.matl114.hooks.BaritoneHooks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * 借助 Baritone 完成潜影盒挖起、掉落物查找、附近箱子/木桶检测与打开以及原位返回判定的通用工具类。
 */
public final class BaritoneContainerHelper {
    private BaritoneContainerHelper() {}

    public static boolean isBaritoneAvailable() {
        try {
            return BaritoneHooks.getInstance().isBaritoneAPISupported();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 切换背包内挖掘目标方块最快的工具到主手（如镐子）。 */
    public static void selectAndEquipBestTool(Minecraft mc, BlockPos targetPos) {
        if (mc == null || mc.player == null || mc.level == null || mc.gameMode == null || targetPos == null) {
            return;
        }
        BlockState state = mc.level.getBlockState(targetPos);
        Inventory inv = mc.player.getInventory();
        int currentHotbar = inv.getSelectedSlot();
        int bestSlot = currentHotbar;
        float bestSpeed = currentHotbar >= 0 && currentHotbar < 9
                ? inv.getItem(currentHotbar).getDestroySpeed(state)
                : 1.0F;

        for (int i = 0; i < 9; i++) {
            float speed = inv.getItem(i).getDestroySpeed(state);
            if (speed > bestSpeed) {
                bestSpeed = speed;
                bestSlot = i;
            }
        }
        for (int i = 9; i < 36; i++) {
            float speed = inv.getItem(i).getDestroySpeed(state);
            if (speed > bestSpeed) {
                bestSpeed = speed;
                bestSlot = i;
            }
        }

        if (bestSpeed <= 1.0F) {
            return;
        }
        equipInventorySlot(
                mc,
                bestSlot,
                s -> ShulkerBoxUtils.isShulkerBox(s) || s.is(Items.CRAFTING_TABLE));
    }

    /** 将玩家背包槽位（0..35）装备到主手并同步选格；优先借用空快捷栏或非保护槽位。 */
    public static boolean equipInventorySlot(
            Minecraft mc, int invSlot, @Nullable Predicate<ItemStack> protectedHotbarItem) {
        if (mc == null || mc.player == null || mc.gameMode == null || invSlot < 0 || invSlot >= 36) {
            return false;
        }
        Inventory inv = mc.player.getInventory();
        int currentHotbar = inv.getSelectedSlot();
        if (invSlot < 9) {
            if (invSlot != currentHotbar) {
                inv.setSelectedSlot(invSlot);
                syncSelectedHotbar(mc, invSlot);
            }
            return true;
        }
        int hotbarTarget = pickSafeHotbarSlot(inv, currentHotbar, protectedHotbarItem);
        inv.setSelectedSlot(hotbarTarget);
        mc.gameMode.handleContainerInput(
                mc.player.inventoryMenu.containerId,
                invSlot,
                hotbarTarget,
                ContainerInput.SWAP,
                mc.player);
        syncSelectedHotbar(mc, hotbarTarget);
        return true;
    }

    public static void syncSelectedHotbar(Minecraft mc, int slot) {
        if (mc == null || mc.gameMode == null) {
            return;
        }
        PlayerInteractionAccess access = PlayerInteractionAccess.of(mc.gameMode);
        if (access != null) {
            access.syncSelectedHotbar(slot);
        }
    }

    private static int pickSafeHotbarSlot(
            Inventory inv, int currentHotbar, @Nullable Predicate<ItemStack> protectedHotbarItem) {
        for (int i = 0; i < 9; i++) {
            if (inv.getItem(i).isEmpty()) {
                return i;
            }
        }
        for (int i = 0; i < 9; i++) {
            ItemStack s = inv.getItem(i);
            if (protectedHotbarItem == null || !protectedHotbarItem.test(s)) {
                return i;
            }
        }
        return (currentHotbar >= 0 && currentHotbar < 9) ? currentHotbar : 0;
    }

    public static Direction bestBreakFace(LocalPlayer player, BlockPos pos) {
        if (player == null || pos == null) {
            return Direction.UP;
        }
        Vec3 delta = player.getEyePosition().subtract(Vec3.atCenterOf(pos));
        return Direction.getApproximateNearest(delta.x, delta.y, delta.z);
    }

    @Nullable
    public static ItemEntity findDroppedShulker(Level level, BlockPos anchorPos, double radius) {
        if (level == null || anchorPos == null) {
            return null;
        }
        AABB box = new AABB(anchorPos).inflate(radius);
        List<ItemEntity> items = level.getEntitiesOfClass(
                ItemEntity.class,
                box,
                item -> !item.isRemoved() && ShulkerBoxUtils.isShulkerBox(item.getItem()));
        if (items.isEmpty()) {
            return null;
        }
        Vec3 anchorCenter = Vec3.atCenterOf(anchorPos);
        ItemEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (ItemEntity item : items) {
            // 优先锁定装有物品的满潜影盒，其次按距离最近挑选
            double penalty = ShulkerBoxUtils.isNonEmptyShulkerBox(item.getItem()) ? 0.0D : 1000.0D;
            double score = penalty + item.position().distanceToSqr(anchorCenter);
            if (score < bestScore) {
                bestScore = score;
                best = item;
            }
        }
        return best;
    }

    public static boolean isOpenableChestOrBarrel(Level level, BlockPos pos) {
        if (level == null || pos == null || !level.isInWorldBounds(pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        Block block = state.getBlock();
        if (block instanceof ChestBlock) {
            if (ChestBlock.isChestBlockedAt(level, pos)) {
                return false;
            }
            if (state.hasProperty(ChestBlock.TYPE) && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
                BlockPos otherPos = pos.relative(ChestBlock.getConnectedDirection(state));
                return !ChestBlock.isChestBlockedAt(level, otherPos);
            }
            return true;
        }
        return block instanceof BarrelBlock;
    }

    @Nullable
    public static BlockPos findNearestAvailableChest(
            Minecraft mc, BlockPos origin, int radius, Set<BlockPos> excluded) {
        if (mc == null || mc.level == null || mc.player == null || origin == null || radius <= 0) {
            return null;
        }
        Level level = mc.level;
        double maxDistSqr = (double) radius * radius;
        Vec3 originCenter = Vec3.atCenterOf(origin);
        Vec3 playerCenter = mc.player.position();
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (int dy = -radius; dy <= radius; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    double distOrigin = Vec3.atCenterOf(pos).distanceToSqr(originCenter);
                    if (distOrigin > maxDistSqr) {
                        continue;
                    }
                    if (excluded != null && excluded.contains(pos)) {
                        continue;
                    }
                    BlockState state = level.getBlockState(pos);
                    if (state.getBlock() instanceof ChestBlock
                            && state.hasProperty(ChestBlock.TYPE)
                            && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
                        BlockPos otherPos = pos.relative(ChestBlock.getConnectedDirection(state));
                        if (excluded != null && excluded.contains(otherPos)) {
                            continue;
                        }
                    }
                    if (!isOpenableChestOrBarrel(level, pos)) {
                        continue;
                    }
                    double score = distOrigin + 0.01D * Vec3.atCenterOf(pos).distanceToSqr(playerCenter);
                    if (score < bestScore) {
                        bestScore = score;
                        best = pos;
                    }
                }
            }
        }
        return best;
    }

    @Nullable
    public static ItemEntity findDroppedMatchingItem(
            Level level, BlockPos anchorPos, double radius, ItemStack sample) {
        if (level == null || anchorPos == null || sample == null || sample.isEmpty()) {
            return null;
        }
        AABB box = new AABB(anchorPos).inflate(radius);
        List<ItemEntity> items = level.getEntitiesOfClass(
                ItemEntity.class,
                box,
                item -> !item.isRemoved()
                        && !item.getItem().isEmpty()
                        && ItemMatchUtils.sameItem(item.getItem(), sample));
        if (items.isEmpty()) {
            return null;
        }
        Vec3 anchorCenter = Vec3.atCenterOf(anchorPos);
        return items.stream()
                .min(Comparator.comparingDouble(i -> i.position().distanceToSqr(anchorCenter)))
                .orElse(null);
    }

    /** 列出原点周围指定半径内所有可打开的箱子/大箱子（去重只取一格）/木桶/潜影盒。 */
    public static List<BlockPos> findAllOpenableContainers(Minecraft mc, BlockPos origin, int radius) {
        List<BlockPos> list = new ArrayList<>();
        if (mc == null || mc.level == null || mc.player == null || origin == null || radius <= 0) {
            return list;
        }
        Level level = mc.level;
        double maxDistSqr = (double) radius * radius;
        Vec3 originCenter = Vec3.atCenterOf(origin);
        Set<BlockPos> seen = new HashSet<>();
        for (int dy = -radius; dy <= radius; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    if (seen.contains(pos) || Vec3.atCenterOf(pos).distanceToSqr(originCenter) > maxDistSqr) {
                        continue;
                    }
                    BlockState state = level.getBlockState(pos);
                    Block block = state.getBlock();
                    if (block instanceof ChestBlock || block instanceof BarrelBlock) {
                        if (!isOpenableChestOrBarrel(level, pos)) {
                            continue;
                        }
                        markChestAndConnectedExcluded(level, pos, seen);
                        list.add(pos);
                    } else if (block instanceof ShulkerBoxBlock) {
                        Direction facing = state.hasProperty(ShulkerBoxBlock.FACING)
                                ? state.getValue(ShulkerBoxBlock.FACING)
                                : Direction.UP;
                        BlockPos clearance = pos.relative(facing);
                        if (level.getBlockState(clearance).isRedstoneConductor(level, clearance)) {
                            continue;
                        }
                        seen.add(pos);
                        list.add(pos);
                    }
                }
            }
        }
        Vec3 playerPos = mc.player.position();
        list.sort(Comparator.comparingDouble(p -> Vec3.atCenterOf(p).distanceToSqr(playerPos)));
        return list;
    }

    public static void markChestAndConnectedExcluded(
            @Nullable Level level, @Nullable BlockPos pos, Set<BlockPos> excluded) {
        if (pos == null || excluded == null) {
            return;
        }
        excluded.add(pos);
        if (level == null) {
            return;
        }
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock
                && state.hasProperty(ChestBlock.TYPE)
                && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            excluded.add(pos.relative(ChestBlock.getConnectedDirection(state)));
        }
    }

    public static void openContainer(Minecraft mc, BlockPos pos) {
        if (mc == null || mc.player == null || mc.gameMode == null || pos == null) {
            return;
        }
        if (mc.player.isShiftKeyDown()) {
            mc.player.setShiftKeyDown(false);
        }
        Direction face = bestBreakFace(mc.player, pos);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), face, pos, false);
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
    }

    public static int findEmptyTopSlot(AbstractContainerMenu menu, int topSize) {
        if (menu == null) {
            return -1;
        }
        int limit = Math.min(topSize, menu.slots.size());
        for (int i = 0; i < limit; i++) {
            if (menu.getSlot(i).getItem().isEmpty()) {
                return i;
            }
        }
        return -1;
    }

    public static int findCollectedShulkerSlot(
            AbstractContainerMenu menu,
            int topSize,
            List<ItemStack> preBreakNonEmpty,
            @Nullable ItemStack collectedSample,
            boolean allowAnyNonEmptyOrFallback) {
        if (menu == null) {
            return -1;
        }
        List<ItemStack> remainingExisting = new ArrayList<>(preBreakNonEmpty);
        int fallbackNonEmpty = -1;
        int fallbackAnyShulker = -1;
        for (int i = topSize; i < menu.slots.size(); i++) {
            Slot slot = menu.getSlot(i);
            if (!(slot.container instanceof Inventory)) {
                continue;
            }
            ItemStack stack = slot.getItem();
            if (!ShulkerBoxUtils.isShulkerBox(stack)) {
                continue;
            }
            if (ShulkerBoxUtils.isNonEmptyShulkerBox(stack)) {
                int matchedExisting = -1;
                for (int j = 0; j < remainingExisting.size(); j++) {
                    if (ItemStack.isSameItemSameComponents(remainingExisting.get(j), stack)) {
                        matchedExisting = j;
                        break;
                    }
                }
                if (matchedExisting >= 0) {
                    remainingExisting.remove(matchedExisting);
                    continue;
                }
                if (collectedSample != null && ItemStack.isSameItemSameComponents(stack, collectedSample)) {
                    return i;
                }
                if (fallbackNonEmpty < 0) {
                    fallbackNonEmpty = i;
                }
            } else if (allowAnyNonEmptyOrFallback
                    && collectedSample != null
                    && ItemStack.isSameItemSameComponents(stack, collectedSample)
                    && fallbackAnyShulker < 0) {
                fallbackAnyShulker = i;
            }
        }
        return fallbackNonEmpty >= 0 ? fallbackNonEmpty : fallbackAnyShulker;
    }

    /**
     * 为箱子墙/高处容器构造 Baritone 地面站位目标集合：
     * 避免把 {@code GoalNear(chestPos, 2.0)} 直接挂在高处方块上导致曼哈顿距离无地面解而寻路失败，
     * 改为枚举周围 4.2 格交互半径内所有可站立的地面格位作为 {@link GoalList}（{@code GoalComposite}）。
     */
    public static IPathGoal buildContainerApproachGoal(
            @Nullable Level level, BlockPos primary, @Nullable BlockPos secondary) {
        if (level == null) {
            return new GoalNear(primary, 3.0D);
        }
        record StandCandidate(BlockPos pos, double eyeDistSqr) {}
        List<BlockPos> targets = secondary != null && !secondary.equals(primary)
                ? List.of(primary, secondary)
                : List.of(primary);
        Set<BlockPos> seen = new HashSet<>();
        List<StandCandidate> candidates = new ArrayList<>();
        for (BlockPos chestPos : targets) {
            for (int dy = -5; dy <= 2; dy++) {
                for (int dx = -4; dx <= 4; dx++) {
                    for (int dz = -4; dz <= 4; dz++) {
                        BlockPos feet = chestPos.offset(dx, dy, dz);
                        if (!seen.add(feet) || !level.isInWorldBounds(feet)) {
                            continue;
                        }
                        if (!isWalkableStandPos(level, feet)) {
                            continue;
                        }
                        Vec3 eye = new Vec3(feet.getX() + 0.5D, feet.getY() + 1.62D, feet.getZ() + 0.5D);
                        double bestEyeDistSqr = Double.MAX_VALUE;
                        for (BlockPos t : targets) {
                            double d = eye.distanceToSqr(Vec3.atCenterOf(t));
                            if (d < bestEyeDistSqr) {
                                bestEyeDistSqr = d;
                            }
                        }
                        if (bestEyeDistSqr <= 18.0D) {
                            candidates.add(new StandCandidate(feet, bestEyeDistSqr));
                        }
                    }
                }
            }
        }
        if (candidates.isEmpty()) {
            return new GoalNear(primary, 3.5D);
        }
        candidates.sort(Comparator.comparingDouble(StandCandidate::eyeDistSqr));
        int limit = Math.min(24, candidates.size());
        List<IPathGoal> goals = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            goals.add(new GoalBlockPos(candidates.get(i).pos()));
        }
        return new GoalList(goals);
    }

    private static boolean isWalkableStandPos(Level level, BlockPos feet) {
        BlockPos below = feet.below();
        BlockPos head = feet.above();
        if (!level.isInWorldBounds(below) || !level.isInWorldBounds(head)) {
            return false;
        }
        if (!level.getFluidState(feet).isEmpty() || !level.getFluidState(head).isEmpty()) {
            return false;
        }
        VoxelShape belowShape = level.getBlockState(below).getCollisionShape(level, below);
        if (belowShape.isEmpty()) {
            return false;
        }
        VoxelShape feetShape = level.getBlockState(feet).getCollisionShape(level, feet);
        if (!feetShape.isEmpty() && feetShape.max(Direction.Axis.Y) > 0.5D) {
            return false;
        }
        return level.getBlockState(head).getCollisionShape(level, head).isEmpty();
    }

    public static boolean isAtReturnPosition(@Nullable LocalPlayer player, @Nullable BlockPos returnPos) {
        if (player == null || returnPos == null) {
            return true;
        }
        if (player.blockPosition().equals(returnPos)) {
            return true;
        }
        Vec3 target = Vec3.atBottomCenterOf(returnPos);
        double dx = player.getX() - target.x;
        double dz = player.getZ() - target.z;
        double dy = Math.abs(player.getY() - target.y);
        return (dx * dx + dz * dz) <= 0.49D && dy <= 0.6D;
    }
}
