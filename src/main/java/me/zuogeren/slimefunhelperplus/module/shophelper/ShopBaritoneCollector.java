package me.zuogeren.slimefunhelperplus.module.shophelper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import me.matl114.accessors.hacks.PlayerInteractionAccess;
import me.matl114.hooks.BaritoneHooks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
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
import org.jetbrains.annotations.Nullable;

/**
 * 借助 Baritone 完成潜影盒挖起、掉落物寻路捡取、附近箱子/木桶存箱与原位返回的工具类。
 */
public final class ShopBaritoneCollector {
    private ShopBaritoneCollector() {}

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
        if (bestSlot < 9) {
            if (bestSlot != currentHotbar) {
                inv.setSelectedSlot(bestSlot);
                PlayerInteractionAccess access = PlayerInteractionAccess.of(mc.gameMode);
                if (access != null) {
                    access.syncSelectedHotbar(bestSlot);
                }
            }
            return;
        }

        int hotbarTarget = pickSafeToolHotbarSlot(inv, currentHotbar);
        inv.setSelectedSlot(hotbarTarget);
        mc.gameMode.handleContainerInput(
                mc.player.inventoryMenu.containerId,
                bestSlot,
                hotbarTarget,
                ContainerInput.SWAP,
                mc.player);
        PlayerInteractionAccess access = PlayerInteractionAccess.of(mc.gameMode);
        if (access != null) {
            access.syncSelectedHotbar(hotbarTarget);
        }
    }

    private static int pickSafeToolHotbarSlot(Inventory inv, int currentHotbar) {
        for (int i = 0; i < 9; i++) {
            if (inv.getItem(i).isEmpty()) {
                return i;
            }
        }
        for (int i = 0; i < 9; i++) {
            ItemStack s = inv.getItem(i);
            if (!ShopShulkerPacker.isShulkerBox(s) && !s.is(Items.CRAFTING_TABLE)) {
                return i;
            }
        }
        return (currentHotbar >= 0 && currentHotbar < 9) ? currentHotbar : 0;
    }

    public static void lookAtCenter(LocalPlayer player, BlockPos pos) {
        if (player == null || pos == null) {
            return;
        }
        Vec3 target = Vec3.atCenterOf(pos);
        Vec3 eye = player.getEyePosition();
        double dx = target.x - eye.x;
        double dy = target.y - eye.y;
        double dz = target.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Mth.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
        float pitch = (float) -(Mth.atan2(dy, horiz) * (180.0D / Math.PI));
        player.setYRot(yaw);
        player.setYHeadRot(yaw);
        player.setXRot(Mth.clamp(pitch, -90.0F, 90.0F));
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
                item -> !item.isRemoved() && ShopShulkerPacker.isShulkerBox(item.getItem()));
        if (items.isEmpty()) {
            return null;
        }
        Vec3 anchorCenter = Vec3.atCenterOf(anchorPos);
        ItemEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (ItemEntity item : items) {
            // 优先锁定装有物品的满潜影盒，其次按距离最近挑选
            double penalty = ShopShulkerPacker.isNonEmptyShulkerBox(item.getItem()) ? 0.0D : 1000.0D;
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
                        && ShopItemMatcher.sameTradeItem(item.getItem(), sample));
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
            if (!ShopShulkerPacker.isShulkerBox(stack)) {
                continue;
            }
            if (ShopShulkerPacker.isNonEmptyShulkerBox(stack)) {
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
