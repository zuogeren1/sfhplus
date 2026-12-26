package me.zuogeren.slimefunhelperplus.module.litematica.restock;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.materials.MaterialCache;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement;
import fi.dy.masa.litematica.selection.Box;
import fi.dy.masa.litematica.world.ChunkManagerSchematic;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import fi.dy.masa.litematica.world.WorldSchematic;
import fi.dy.masa.malilib.util.position.IntBoundingBox;
import fi.dy.masa.malilib.util.position.LayerRange;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import me.aleksilassila.litematica.printer.integration.inventory.MaterialRequest;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/**
 * 统计当前 Litematica 渲染层内尚缺的目标材料数量，供远程取物在背包空位充足时按需多拿取，
 * 采用按玩家距离近→远、跳过整段纯空气区段并在达到 {@code maxNeededCap} 时立即提前结束。
 */
public final class RenderLayerDemandCounter {
    private static final int MAX_NON_AIR_CHECKS = 400_000;

    private RenderLayerDemandCounter() {}

    public static int estimateMissingInRenderLayer(
            Minecraft mc, MaterialRequest request, int maxNeededCap) {
        if (mc == null
                || mc.level == null
                || mc.player == null
                || request == null
                || maxNeededCap <= 0) {
            return 0;
        }
        try {
            WorldSchematic schematic = SchematicWorldHandler.getSchematicWorld();
            SchematicPlacementManager manager = DataManager.getSchematicPlacementManager();
            LayerRange renderRange = DataManager.getRenderLayerRange();
            if (schematic == null || manager == null || renderRange == null) {
                return 0;
            }
            ChunkManagerSchematic schemChunks = schematic.getChunkSource();
            if (schemChunks == null) {
                return 0;
            }

            List<IntBoundingBox> clampedBoxes = collectClampedPlacementBoxes(mc, manager, renderRange);
            if (clampedBoxes.isEmpty()) {
                return 0;
            }

            Map<Long, List<IntBoundingBox>> byChunk = new HashMap<>();
            for (IntBoundingBox box : clampedBoxes) {
                int minCx = box.minX() >> 4;
                int maxCx = box.maxX() >> 4;
                int minCz = box.minZ() >> 4;
                int maxCz = box.maxZ() >> 4;
                for (int cx = minCx; cx <= maxCx; cx++) {
                    for (int cz = minCz; cz <= maxCz; cz++) {
                        long key = chunkKey(cx, cz);
                        byChunk.computeIfAbsent(key, k -> new ArrayList<>(2)).add(box);
                    }
                }
            }

            int playerCx = mc.player.getBlockX() >> 4;
            int playerCz = mc.player.getBlockZ() >> 4;
            List<Long> sortedKeys = new ArrayList<>(byChunk.keySet());
            sortedKeys.sort(Comparator.comparingInt(k -> {
                int dx = keyX(k) - playerCx;
                int dz = keyZ(k) - playerCz;
                return dx * dx + dz * dz;
            }));

            MaterialCache materialCache = MaterialCache.getInstance();
            if (materialCache == null) {
                return 0;
            }

            int missingCount = 0;
            int visitedNonAir = 0;
            for (long key : sortedKeys) {
                int cx = keyX(key);
                int cz = keyZ(key);
                if (!schemChunks.hasChunk(cx, cz)) {
                    continue;
                }
                LevelChunk worldChunk = mc.level.getChunkSource().getChunkNow(cx, cz);
                LevelChunk schemChunk = schemChunks.getChunk(cx, cz, ChunkStatus.FULL, false);
                if (worldChunk == null || schemChunk == null || schemChunk.isEmpty()) {
                    continue;
                }
                LevelChunkSection[] schemSections = schemChunk.getSections();
                LevelChunkSection[] worldSections = worldChunk.getSections();
                int chunkMinX = cx << 4;
                int chunkMaxX = chunkMinX + 15;
                int chunkMinZ = cz << 4;
                int chunkMaxZ = chunkMinZ + 15;

                for (IntBoundingBox box : byChunk.get(key)) {
                    int minX = Math.max(chunkMinX, box.minX());
                    int maxX = Math.min(chunkMaxX, box.maxX());
                    int minZ = Math.max(chunkMinZ, box.minZ());
                    int maxZ = Math.min(chunkMaxZ, box.maxZ());
                    int minSecY = box.minY() >> 4;
                    int maxSecY = box.maxY() >> 4;

                    for (int secY = minSecY; secY <= maxSecY; secY++) {
                        int schemSecIdx = schemChunk.getSectionIndex(secY << 4);
                        if (schemSecIdx < 0 || schemSecIdx >= schemSections.length) {
                            continue;
                        }
                        LevelChunkSection schemSec = schemSections[schemSecIdx];
                        if (schemSec == null || schemSec.hasOnlyAir()) {
                            continue;
                        }
                        int worldSecIdx = worldChunk.getSectionIndex(secY << 4);
                        LevelChunkSection worldSec =
                                (worldSecIdx >= 0 && worldSecIdx < worldSections.length)
                                        ? worldSections[worldSecIdx]
                                        : null;
                        boolean worldAllAir = worldSec == null || worldSec.hasOnlyAir();

                        int minLy = Math.max(0, box.minY() - (secY << 4));
                        int maxLy = Math.min(15, box.maxY() - (secY << 4));
                        int minLx = minX & 15;
                        int maxLx = maxX & 15;
                        int minLz = minZ & 15;
                        int maxLz = maxZ & 15;

                        for (int ly = minLy; ly <= maxLy; ly++) {
                            for (int lz = minLz; lz <= maxLz; lz++) {
                                for (int lx = minLx; lx <= maxLx; lx++) {
                                    BlockState schemState = schemSec.getBlockState(lx, ly, lz);
                                    if (schemState.isAir()) {
                                        continue;
                                    }
                                    if (++visitedNonAir > MAX_NON_AIR_CHECKS) {
                                        return missingCount;
                                    }
                                    BlockState worldState =
                                            worldAllAir ? null : worldSec.getBlockState(lx, ly, lz);
                                    if (worldState == schemState) {
                                        continue;
                                    }
                                    ItemStack needed =
                                            materialCache.getRequiredBuildItemForState(schemState);
                                    if (needed == null
                                            || needed.isEmpty()
                                            || !request.accepts(needed.getItem())) {
                                        continue;
                                    }
                                    int delta = needed.getCount();
                                    if (worldState != null && worldState.is(schemState.getBlock())) {
                                        ItemStack existing =
                                                materialCache.getRequiredBuildItemForState(worldState);
                                        if (existing != null
                                                && !existing.isEmpty()
                                                && request.accepts(existing.getItem())) {
                                            delta = Math.max(0, delta - existing.getCount());
                                        }
                                    }
                                    if (delta > 0) {
                                        missingCount += delta;
                                        if (missingCount >= maxNeededCap) {
                                            return maxNeededCap;
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            return missingCount;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static List<IntBoundingBox> collectClampedPlacementBoxes(
            Minecraft mc, SchematicPlacementManager manager, LayerRange renderRange) {
        List<IntBoundingBox> result = new ArrayList<>();
        if (mc.level == null) {
            return result;
        }
        int worldMinY = mc.level.getMinY();
        int worldMaxY = mc.level.getMaxY();
        for (SchematicPlacement placement : manager.getAllSchematicsPlacements()) {
            if (placement == null
                    || !placement.matchesRequirement(SubRegionPlacement.RequiredEnabled.RENDERING_ENABLED)) {
                continue;
            }
            for (Box box :
                    placement
                            .getSubRegionBoxes(SubRegionPlacement.RequiredEnabled.RENDERING_ENABLED)
                            .values()) {
                if (box == null || box.getPos1() == null || box.getPos2() == null) {
                    continue;
                }
                BlockPos p1 = box.getPos1();
                BlockPos p2 = box.getPos2();
                IntBoundingBox clamped = renderRange.getClampedArea(
                        Math.min(p1.getX(), p2.getX()),
                        Math.min(p1.getY(), p2.getY()),
                        Math.min(p1.getZ(), p2.getZ()),
                        Math.max(p1.getX(), p2.getX()),
                        Math.max(p1.getY(), p2.getY()),
                        Math.max(p1.getZ(), p2.getZ()));
                if (clamped == null) {
                    continue;
                }
                int minX = clamped.minX();
                int maxX = clamped.maxX();
                int minY = Math.max(worldMinY, clamped.minY());
                int maxY = Math.min(worldMaxY, clamped.maxY());
                int minZ = clamped.minZ();
                int maxZ = clamped.maxZ();
                if (minX <= maxX && minY <= maxY && minZ <= maxZ) {
                    result.add(new IntBoundingBox(minX, minY, minZ, maxX, maxY, maxZ));
                }
            }
        }
        return result;
    }

    private static long chunkKey(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    private static int keyX(long key) {
        return (int) (key >> 32);
    }

    private static int keyZ(long key) {
        return (int) key;
    }
}
