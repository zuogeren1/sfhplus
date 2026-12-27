package me.zuogeren.slimefunhelperplus.util;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.selection.AreaSelection;
import fi.dy.masa.litematica.selection.AreaSelectionSimple;
import fi.dy.masa.litematica.selection.Box;
import fi.dy.masa.litematica.selection.SelectionManager;
import fi.dy.masa.litematica.selection.SelectionMode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import me.matl114.utils.world.ContainerPosition;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Litematica 木棍选区读取与选区内容器枚举工具。
 *
 * <p>通过延迟加载的内部类隔离对 Litematica API 的直接引用，保证未安装投影模组时调用方不会触发类加载异常。
 */
public final class LitematicaSelectionUtils {
    private LitematicaSelectionUtils() {}

    public record IntBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        public boolean contains(@Nullable BlockPos pos) {
            return pos != null
                    && pos.getX() >= minX
                    && pos.getX() <= maxX
                    && pos.getY() >= minY
                    && pos.getY() <= maxY
                    && pos.getZ() >= minZ
                    && pos.getZ() <= maxZ;
        }

        public boolean containsVec(@Nullable Vec3 vec) {
            return vec != null
                    && vec.x >= minX
                    && vec.x <= maxX + 1.0D
                    && vec.y >= minY
                    && vec.y <= maxY + 1.0D
                    && vec.z >= minZ
                    && vec.z <= maxZ + 1.0D;
        }

        public AABB toAabb() {
            return new AABB(minX, minY, minZ, maxX + 1.0D, maxY + 1.0D, maxZ + 1.0D);
        }
    }

    public static boolean isLitematicaLoaded() {
        FabricLoader loader = FabricLoader.getInstance();
        return loader.isModLoaded("litematica") && loader.isModLoaded("malilib");
    }

    public static List<IntBox> collectWoodenStickSelectionBoxes() {
        if (!isLitematicaLoaded()) {
            return List.of();
        }
        return Holder.readBoxes();
    }

    public static boolean isPosInAnyBox(@Nullable BlockPos pos, @Nullable List<IntBox> boxes) {
        if (pos == null || boxes == null || boxes.isEmpty()) {
            return false;
        }
        for (IntBox box : boxes) {
            if (box.contains(pos)) {
                return true;
            }
        }
        return false;
    }

    /** 枚举选区内所有已加载的容器（箱子、木桶、潜影盒、发射器/投掷器、漏斗），按双箱合并去重。 */
    public static List<ContainerPosition> collectContainersInBoxes(
            @Nullable Minecraft mc, @Nullable List<IntBox> selectionBoxes) {
        List<ContainerPosition> result = new ArrayList<>();
        if (mc == null || mc.level == null || selectionBoxes == null || selectionBoxes.isEmpty()) {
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

    private static final class Holder {
        private static List<IntBox> readBoxes() {
            List<IntBox> result = new ArrayList<>();
            try {
                SelectionManager selectionManager = DataManager.getSelectionManager();
                if (selectionManager == null) {
                    return result;
                }
                AreaSelection selection = selectionManager.getCurrentSelection();
                if (selection == null) {
                    return result;
                }
                if (selectionManager.getSelectionMode() == SelectionMode.NORMAL) {
                    List<Box> regionBoxes = selection.getAllSubRegionBoxes();
                    if (regionBoxes != null) {
                        for (Box box : regionBoxes) {
                            IntBox parsed = toIntBox(box);
                            if (parsed != null) {
                                result.add(parsed);
                            }
                        }
                    }
                } else {
                    AreaSelectionSimple simpleArea = DataManager.getSimpleArea();
                    if (simpleArea != null) {
                        IntBox parsed = toIntBox(selection.getSubRegionBox(simpleArea.getName()));
                        if (parsed != null) {
                            result.add(parsed);
                        }
                    }
                }
            } catch (Throwable ignored) {
                return List.of();
            }
            return result;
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
    }
}
