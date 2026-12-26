package me.zuogeren.slimefunhelperplus.module.beeydfarm;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BasePressurePlateBlock;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.FlowerPotBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 自动蜂场工作区抽象：支持 Litematica 木棍选区与室内密闭空间连通检测两种来源。
 */
final class BeeWorkArea {
    private static final int MAX_ENCLOSED_INTERIOR_BLOCKS = 32_768;

    record IntBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        boolean contains(BlockPos pos) {
            return pos != null
                    && pos.getX() >= minX
                    && pos.getX() <= maxX
                    && pos.getY() >= minY
                    && pos.getY() <= maxY
                    && pos.getZ() >= minZ
                    && pos.getZ() <= maxZ;
        }

        boolean containsVec(Vec3 vec) {
            return vec != null
                    && vec.x >= minX
                    && vec.x <= maxX + 1.0D
                    && vec.y >= minY
                    && vec.y <= maxY + 1.0D
                    && vec.z >= minZ
                    && vec.z <= maxZ + 1.0D;
        }

        AABB toAabb() {
            return new AABB(minX, minY, minZ, maxX + 1.0D, maxY + 1.0D, maxZ + 1.0D);
        }
    }

    enum Status {
        VALID,
        LITEMATICA_NOT_INSTALLED,
        NO_SELECTION,
        OPEN_SPACE
    }

    private final BeeAreaMode mode;
    private final Status status;
    private final List<IntBox> selectionBoxes;
    private final Set<BlockPos> interiorBlocks;
    private final Set<BlockPos> workBlocks;
    @Nullable
    private final IntBox bounds;

    private BeeWorkArea(
            BeeAreaMode mode,
            Status status,
            List<IntBox> selectionBoxes,
            Set<BlockPos> interiorBlocks,
            Set<BlockPos> workBlocks,
            @Nullable IntBox bounds) {
        this.mode = mode;
        this.status = status;
        this.selectionBoxes = selectionBoxes;
        this.interiorBlocks = interiorBlocks;
        this.workBlocks = workBlocks;
        this.bounds = bounds;
    }

    static BeeWorkArea resolve(Level level, BlockPos playerFeetPos, BeeAreaMode configuredMode, int enclosedRadius) {
        BeeAreaMode effectiveMode = configuredMode;
        if (effectiveMode == BeeAreaMode.LITEMATICA_SELECTION && !LitematicaSelectionBridge.isLitematicaLoaded()) {
            // 未安装投影模组时强制回退到密闭空间检测，避免因缺少选区能力导致模块完全不可用
            effectiveMode = BeeAreaMode.ENCLOSED_ROOM;
        }

        if (effectiveMode == BeeAreaMode.LITEMATICA_SELECTION) {
            List<IntBox> boxes = LitematicaSelectionBridge.collectWoodenStickSelectionBoxes();
            if (boxes.isEmpty()) {
                return new BeeWorkArea(
                        effectiveMode, Status.NO_SELECTION, List.of(), Set.of(), Set.of(), null);
            }
            IntBox union = computeUnion(boxes);
            return new BeeWorkArea(effectiveMode, Status.VALID, boxes, Set.of(), Set.of(), union);
        }

        return detectEnclosedRoom(level, playerFeetPos, enclosedRadius);
    }

    private static BeeWorkArea detectEnclosedRoom(Level level, BlockPos origin, int maxRadius) {
        if (level == null || origin == null) {
            return new BeeWorkArea(
                    BeeAreaMode.ENCLOSED_ROOM, Status.OPEN_SPACE, List.of(), Set.of(), Set.of(), null);
        }
        int radius = Math.max(4, maxRadius);
        BlockPos start = findFloodStart(level, origin);
        if (start == null) {
            return new BeeWorkArea(
                    BeeAreaMode.ENCLOSED_ROOM, Status.OPEN_SPACE, List.of(), Set.of(), Set.of(), null);
        }

        int minXLimit = start.getX() - radius;
        int maxXLimit = start.getX() + radius;
        int minYLimit = Math.max(level.getMinY(), start.getY() - radius);
        int maxYLimit = Math.min(level.getMaxY() - 1, start.getY() + radius);
        int minZLimit = start.getZ() - radius;
        int maxZLimit = start.getZ() + radius;

        Set<BlockPos> interior = new HashSet<>();
        Set<BlockPos> boundary = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        interior.add(start);
        queue.add(start);

        int bMinX = start.getX();
        int bMinY = start.getY();
        int bMinZ = start.getZ();
        int bMaxX = start.getX();
        int bMaxY = start.getY();
        int bMaxZ = start.getZ();

        while (!queue.isEmpty()) {
            BlockPos current = queue.poll();
            for (Direction dir : Direction.values()) {
                BlockPos next = current.relative(dir);
                int nx = next.getX();
                int ny = next.getY();
                int nz = next.getZ();
                if (nx < minXLimit || nx > maxXLimit
                        || ny < minYLimit || ny > maxYLimit
                        || nz < minZLimit || nz > maxZLimit) {
                    return new BeeWorkArea(
                            BeeAreaMode.ENCLOSED_ROOM, Status.OPEN_SPACE, List.of(), Set.of(), Set.of(), null);
                }
                if (!level.hasChunk(nx >> 4, nz >> 4)) {
                    return new BeeWorkArea(
                            BeeAreaMode.ENCLOSED_ROOM, Status.OPEN_SPACE, List.of(), Set.of(), Set.of(), null);
                }
                if (interior.contains(next)) {
                    continue;
                }
                if (isEnclosureWall(level, next)) {
                    boundary.add(next);
                    if (nx < bMinX) bMinX = nx;
                    if (ny < bMinY) bMinY = ny;
                    if (nz < bMinZ) bMinZ = nz;
                    if (nx > bMaxX) bMaxX = nx;
                    if (ny > bMaxY) bMaxY = ny;
                    if (nz > bMaxZ) bMaxZ = nz;
                    continue;
                }
                if (interior.size() >= MAX_ENCLOSED_INTERIOR_BLOCKS) {
                    return new BeeWorkArea(
                            BeeAreaMode.ENCLOSED_ROOM, Status.OPEN_SPACE, List.of(), Set.of(), Set.of(), null);
                }
                interior.add(next);
                queue.add(next);
                if (nx < bMinX) bMinX = nx;
                if (ny < bMinY) bMinY = ny;
                if (nz < bMinZ) bMinZ = nz;
                if (nx > bMaxX) bMaxX = nx;
                if (ny > bMaxY) bMaxY = ny;
                if (nz > bMaxZ) bMaxZ = nz;
            }
        }

        // 将室内格与紧贴的墙面方块（蜂箱、箱子、玻璃墙等）合并为工作方块集合
        Set<BlockPos> combined = new HashSet<>(interior.size() + boundary.size());
        combined.addAll(interior);
        combined.addAll(boundary);
        IntBox bounds = new IntBox(bMinX, bMinY, bMinZ, bMaxX, bMaxY, bMaxZ);
        return new BeeWorkArea(
                BeeAreaMode.ENCLOSED_ROOM,
                Status.VALID,
                List.of(),
                Collections.unmodifiableSet(interior),
                Collections.unmodifiableSet(combined),
                bounds);
    }

    @Nullable
    private static BlockPos findFloodStart(Level level, BlockPos feet) {
        if (!isEnclosureWall(level, feet)) {
            return feet;
        }
        BlockPos above = feet.above();
        if (level.isInWorldBounds(above) && !isEnclosureWall(level, above)) {
            return above;
        }
        return null;
    }

    /**
     * 判断方块是否构成密闭空间的墙体/门窗边界：
     * 空气、花草、地毯、营火、打开的门/活板门/栅栏门等不阻断室内连通，
     * 实体方块、玻璃、关闭的门窗、蜂箱与容器则作为边界并纳入贴墙工作区。
     */
    private static boolean isEnclosureWall(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) {
            return false;
        }
        Block block = state.getBlock();
        if (block instanceof DoorBlock) {
            return state.hasProperty(DoorBlock.OPEN) && !state.getValue(DoorBlock.OPEN);
        }
        if (block instanceof TrapDoorBlock) {
            return state.hasProperty(TrapDoorBlock.OPEN) && !state.getValue(TrapDoorBlock.OPEN);
        }
        if (block instanceof FenceGateBlock) {
            return state.hasProperty(FenceGateBlock.OPEN) && !state.getValue(FenceGateBlock.OPEN);
        }
        // 常见蜂房室内地面装饰物不作为隔断墙，避免把蜂箱或角落与室内连通切开
        if (block instanceof CarpetBlock
                || block instanceof CampfireBlock
                || block instanceof BasePressurePlateBlock
                || block instanceof BaseRailBlock
                || block instanceof FlowerPotBlock) {
            return false;
        }
        if (block instanceof SnowLayerBlock
                && state.hasProperty(SnowLayerBlock.LAYERS)
                && state.getValue(SnowLayerBlock.LAYERS) <= 3) {
            return false;
        }
        return !state.getCollisionShape(level, pos).isEmpty();
    }

    @Nullable
    private static IntBox computeUnion(List<IntBox> boxes) {
        if (boxes.isEmpty()) {
            return null;
        }
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (IntBox box : boxes) {
            if (box.minX < minX) minX = box.minX;
            if (box.minY < minY) minY = box.minY;
            if (box.minZ < minZ) minZ = box.minZ;
            if (box.maxX > maxX) maxX = box.maxX;
            if (box.maxY > maxY) maxY = box.maxY;
            if (box.maxZ > maxZ) maxZ = box.maxZ;
        }
        return new IntBox(minX, minY, minZ, maxX, maxY, maxZ);
    }

    BeeAreaMode mode() {
        return mode;
    }

    Status status() {
        return status;
    }

    boolean isValid() {
        return status == Status.VALID;
    }

    List<IntBox> selectionBoxes() {
        return selectionBoxes;
    }

    Set<BlockPos> workBlocks() {
        return workBlocks;
    }

    @Nullable
    IntBox bounds() {
        return bounds;
    }

    boolean containsBlock(BlockPos pos) {
        if (!isValid() || pos == null) {
            return false;
        }
        if (mode == BeeAreaMode.LITEMATICA_SELECTION) {
            for (IntBox box : selectionBoxes) {
                if (box.contains(pos)) {
                    return true;
                }
            }
            return false;
        }
        return workBlocks.contains(pos);
    }

    boolean containsPoint(Vec3 point) {
        if (!isValid() || point == null) {
            return false;
        }
        if (mode == BeeAreaMode.LITEMATICA_SELECTION) {
            for (IntBox box : selectionBoxes) {
                if (box.containsVec(point)) {
                    return true;
                }
            }
            return false;
        }
        BlockPos bp = BlockPos.containing(point);
        return interiorBlocks.contains(bp) || workBlocks.contains(bp);
    }
}
