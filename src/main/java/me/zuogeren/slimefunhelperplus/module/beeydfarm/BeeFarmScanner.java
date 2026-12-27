package me.zuogeren.slimefunhelperplus.module.beeydfarm;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.zuogeren.slimefunhelperplus.util.BaritoneContainerHelper;
import me.zuogeren.slimefunhelperplus.util.LitematicaSelectionUtils.IntBox;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 在工作区内高效扫描满蜜蜂箱/蜂巢、可交互容器与产物掉落物。
 */
final class BeeFarmScanner {
    private static final int FULL_HONEY_LEVEL = 5;

    private BeeFarmScanner() {}

    record HiveScanResult(List<BlockPos> readyHives, int skippedNoCampfire) {}

    /**
     * 扫描工作区内所有处于满蜜状态的蜂箱/蜂巢，按距离玩家由近及远排序。
     */
    static HiveScanResult scanReadyHives(
            Level level,
            Vec3 playerPos,
            BeeWorkArea area,
            boolean includeBeehives,
            boolean includeBeeNests,
            boolean requireCampfire,
            Map<BlockPos, Long> cooldownUntilTick,
            long nowTick) {
        List<BlockPos> ready = new ArrayList<>();
        int skippedNoCampfire = 0;
        IntBox bounds = area.bounds();
        if (level == null || !area.isValid() || bounds == null || (!includeBeehives && !includeBeeNests)) {
            return new HiveScanResult(ready, 0);
        }

        int minCx = bounds.minX() >> 4;
        int maxCx = bounds.maxX() >> 4;
        int minCz = bounds.minZ() >> 4;
        int maxCz = bounds.maxZ() >> 4;

        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) {
                    continue;
                }
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    if (!(be instanceof BeehiveBlockEntity)) {
                        continue;
                    }
                    BlockPos pos = be.getBlockPos();
                    if (!area.containsBlock(pos)) {
                        continue;
                    }
                    if (!isTargetHiveReady(level, pos, includeBeehives, includeBeeNests)) {
                        continue;
                    }
                    if (requireCampfire && !isProtectedByCampfire(level, pos)) {
                        skippedNoCampfire++;
                        continue;
                    }
                    Long until = cooldownUntilTick.get(pos);
                    if (until != null && until > nowTick) {
                        continue;
                    }
                    ready.add(pos.immutable());
                }
            }
        }

        ready.sort(Comparator.comparingDouble(p -> Vec3.atCenterOf(p).distanceToSqr(playerPos)));
        return new HiveScanResult(ready, skippedNoCampfire);
    }

    static boolean isTargetHiveReady(
            Level level, BlockPos pos, boolean includeBeehives, boolean includeBeeNests) {
        if (level == null || pos == null || !level.isInWorldBounds(pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        Block block = state.getBlock();
        if (!(block instanceof BeehiveBlock)) {
            return false;
        }
        if (state.is(Blocks.BEEHIVE) && !includeBeehives) {
            return false;
        }
        if (state.is(Blocks.BEE_NEST) && !includeBeeNests) {
            return false;
        }
        return state.hasProperty(BeehiveBlock.HONEY_LEVEL)
                && state.getValue(BeehiveBlock.HONEY_LEVEL) >= FULL_HONEY_LEVEL;
    }

    static boolean isProtectedByCampfire(Level level, BlockPos hivePos) {
        if (level == null || hivePos == null) {
            return false;
        }
        return CampfireBlock.isSmokeyPos(level, hivePos);
    }

    /**
     * 扫描工作区内所有可打开的箱子/大箱子（去重为唯一主格）/木桶，按距离玩家由近及远排序。
     */
    static List<BlockPos> scanOpenableContainers(Level level, Vec3 playerPos, BeeWorkArea area) {
        List<BlockPos> result = new ArrayList<>();
        IntBox bounds = area.bounds();
        if (level == null || !area.isValid() || bounds == null) {
            return result;
        }
        Set<BlockPos> seenCanonical = new HashSet<>();
        int minCx = bounds.minX() >> 4;
        int maxCx = bounds.maxX() >> 4;
        int minCz = bounds.minZ() >> 4;
        int maxCz = bounds.maxZ() >> 4;

        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) {
                    continue;
                }
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    if (!(be instanceof ChestBlockEntity || be instanceof BarrelBlockEntity)) {
                        continue;
                    }
                    BlockPos pos = be.getBlockPos();
                    if (!area.containsBlock(pos)) {
                        continue;
                    }
                    if (!BaritoneContainerHelper.isOpenableChestOrBarrel(level, pos)) {
                        continue;
                    }
                    BlockPos canonical = canonicalContainerPos(level, pos);
                    if (seenCanonical.add(canonical)) {
                        result.add(canonical);
                    }
                }
            }
        }

        result.sort(Comparator.comparingDouble(p -> Vec3.atCenterOf(p).distanceToSqr(playerPos)));
        return result;
    }

    /** 将大箱子的两格规范化为固定的较小坐标格，保证容器记忆表键值一致。 */
    static BlockPos canonicalContainerPos(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock
                && state.hasProperty(ChestBlock.TYPE)
                && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            BlockPos other = pos.relative(ChestBlock.getConnectedDirection(state));
            return compareBlockPos(pos, other) <= 0 ? pos.immutable() : other.immutable();
        }
        return pos.immutable();
    }

    private static int compareBlockPos(BlockPos a, BlockPos b) {
        int c = Integer.compare(a.getX(), b.getX());
        if (c != 0) return c;
        c = Integer.compare(a.getY(), b.getY());
        if (c != 0) return c;
        return Integer.compare(a.getZ(), b.getZ());
    }

    static boolean isContainerStillOpenable(Level level, BlockPos pos) {
        if (level == null || pos == null) {
            return false;
        }
        Block block = level.getBlockState(pos).getBlock();
        return (block instanceof ChestBlock || block instanceof BarrelBlock)
                && BaritoneContainerHelper.isOpenableChestOrBarrel(level, pos);
    }

    /** 查找工作区内距离玩家最近的蜜脾或蜂蜜瓶掉落物。 */
    @Nullable
    static ItemEntity findNearestProductDrop(
            Level level,
            Vec3 playerPos,
            BeeWorkArea area,
            @Nullable Map<Integer, Long> dropCooldownUntil,
            long nowTick) {
        IntBox bounds = area.bounds();
        if (level == null || !area.isValid() || bounds == null) {
            return null;
        }
        AABB searchBox = bounds.toAabb().inflate(1.0D);
        List<ItemEntity> drops = level.getEntitiesOfClass(
                ItemEntity.class,
                searchBox,
                item -> {
                    if (item.isRemoved() || !isBeeProduct(item.getItem()) || !area.containsPoint(item.position())) {
                        return false;
                    }
                    if (dropCooldownUntil != null) {
                        Long until = dropCooldownUntil.get(item.getId());
                        if (until != null && until > nowTick) {
                            return false;
                        }
                    }
                    return true;
                });
        if (drops.isEmpty()) {
            return null;
        }
        return drops.stream()
                .min(Comparator.comparingDouble(i -> i.position().distanceToSqr(playerPos)))
                .orElse(null);
    }

    static boolean isBeeProduct(@Nullable ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && (stack.is(Items.HONEYCOMB) || stack.is(Items.HONEY_BOTTLE));
    }
}
