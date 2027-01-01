package me.zuogeren.slimefunhelperplus.module.litematica.fetch;

import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.materials.MaterialListEntry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.PlanRow;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.PlanRowKind;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.ShulkerPrepResult;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.WarehouseEmptyShulker;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

/**
 * 估算投影自动收集任务所需的空潜影盒数量，并扣除投影材料自身预留后规划仓库取盒与现场合盒方案。
 */
final class ShulkerPrepEstimator {
    private ShulkerPrepEstimator() {}

    static ShulkerPrepResult computeShulkerPrep(
            @Nullable Minecraft mc,
            @Nullable MaterialListBase materialList,
            List<PlanRow> rows,
            Map<String, Integer> warehouseCounts,
            int emptyShulkerCount,
            @Nullable WarehouseCraftPlanner cachedPlanner) {
        return computeShulkerPrep(
                mc, materialList, rows, warehouseCounts, List.of(), emptyShulkerCount, cachedPlanner, true);
    }

    static ShulkerPrepResult computeShulkerPrep(
            @Nullable Minecraft mc,
            @Nullable MaterialListBase materialList,
            List<PlanRow> rows,
            Map<String, Integer> warehouseCounts,
            List<WarehouseEmptyShulker> warehouseEmptyShulkers,
            int emptyShulkerCount,
            @Nullable WarehouseCraftPlanner cachedPlanner,
            boolean allowAutoFind) {
        // 同时估算「合成后成品」与「合成前已取出的全部原始材料」所需格数，取较大值作为装箱需求上限
        int selFinalSlots = 0;
        int allFinalSlots = 0;
        Map<String, Integer> selRawCounts = new HashMap<>();
        Map<String, Integer> allRawCounts = new HashMap<>();
        Map<String, Integer> rawMaxStackByKey = new HashMap<>();
        for (PlanRow row : rows) {
            if (row.kind == PlanRowKind.MISSING || row.fetchAmount <= 0) {
                continue;
            }
            if (!ShulkerBoxUtils.isShulkerBox(row.sample)) {
                int maxStack = Math.max(1, row.sample.getMaxStackSize());
                int count = (row.kind == PlanRowKind.CRAFT_FROM_WAREHOUSE && row.craftPlan != null)
                        ? Math.max(row.fetchAmount, row.craftPlan.expectedProduced())
                        : row.fetchAmount;
                int slots = (count + maxStack - 1) / maxStack;
                allFinalSlots += slots;
                if (row.selected) {
                    selFinalSlots += slots;
                }
            }
            if (row.kind == PlanRowKind.DIRECT_FETCH) {
                recordRawCount(row.sample, row.cacheKey, row.fetchAmount, row.selected,
                        rawMaxStackByKey, allRawCounts, selRawCounts);
            } else if (row.kind == PlanRowKind.CRAFT_FROM_WAREHOUSE && row.craftPlan != null) {
                for (WarehouseCraftPlanner.RawNeed raw : row.craftPlan.rawNeeds()) {
                    recordRawCount(raw.sample(), raw.cacheKey(), raw.count(), row.selected,
                            rawMaxStackByKey, allRawCounts, selRawCounts);
                }
            }
        }
        int selSlots = Math.max(selFinalSlots, countMergedSlots(selRawCounts, rawMaxStackByKey));
        int allSlots = Math.max(allFinalSlots, countMergedSlots(allRawCounts, rawMaxStackByKey));
        int selBoxes = selSlots <= 0 ? 0 : (selSlots + 26) / 27;
        int allBoxes = allSlots <= 0 ? 0 : (allSlots + 26) / 27;

        // 统计背包里已属于投影材料本身的潜影盒数量，禁止拿它们充当装箱空盒
        Map<String, Integer> invSchematicShulkerReserved =
                collectSchematicShulkerReservedInInv(mc, materialList);
        Set<String> allSchematicShulkerKeys = collectAllSchematicShulkerKeys(materialList, rows);
        int usableEmptyInInv = emptyShulkerCount;
        int reservedBoxesInInv = 0;
        if (mc != null && mc.player != null) {
            Map<String, Integer> invEmptyByKey = new HashMap<>();
            for (int i = 0; i < 36; i++) {
                ItemStack st = mc.player.getInventory().getItem(i);
                if (!st.isEmpty()
                        && ItemMatchUtils.getSlimefunId(st) == null
                        && ShulkerBoxUtils.isEmptyShulkerBox(st)) {
                    String k = ItemMatchUtils.toCacheKey(st);
                    if (!k.isEmpty()) {
                        invEmptyByKey.merge(k, Math.max(1, st.getCount()), Integer::sum);
                    }
                }
            }
            usableEmptyInInv = 0;
            for (Map.Entry<String, Integer> e : invEmptyByKey.entrySet()) {
                int reservedHere = Math.min(e.getValue(), invSchematicShulkerReserved.getOrDefault(e.getKey(), 0));
                reservedBoxesInInv += reservedHere;
                usableEmptyInInv += (e.getValue() - reservedHere);
            }
        }

        int deficit = Math.max(0, selBoxes - usableEmptyInInv);
        if (deficit <= 0 || mc == null || mc.player == null) {
            return emptyResult(
                    selSlots, selBoxes, allSlots, allBoxes, usableEmptyInInv, reservedBoxesInInv,
                    deficit, 0, List.of(), invSchematicShulkerReserved);
        }

        // 优先级 1：开启自动寻找时，先从仓库已有空潜影盒中扣除投影所需潜影盒后分配
        List<MaterialFetchEngine.FetchGoalRequest> emptyBoxReqs = new ArrayList<>();
        int emptyBoxesFound = 0;
        if (allowAutoFind && warehouseEmptyShulkers != null && !warehouseEmptyShulkers.isEmpty()) {
            Map<String, Integer> availBoxes = new LinkedHashMap<>();
            Map<String, ItemStack> boxSamples = new LinkedHashMap<>();
            for (WarehouseEmptyShulker w : warehouseEmptyShulkers) {
                if (w.count() > 0) {
                    availBoxes.merge(w.cacheKey(), w.count(), Integer::sum);
                    boxSamples.putIfAbsent(w.cacheKey(), w.sample());
                }
            }
            deductSelectedRowsFromPool(rows, availBoxes, true);
            // 优先选投影未用到的潜影盒颜色，再按库存从多到少分配
            List<Map.Entry<String, Integer>> sortedBoxes = new ArrayList<>(availBoxes.entrySet());
            sortedBoxes.sort(Comparator.comparing((Map.Entry<String, Integer> e) ->
                            allSchematicShulkerKeys.contains(e.getKey()))
                    .thenComparing(Comparator.comparingInt((Map.Entry<String, Integer> e) -> e.getValue())
                            .reversed()));
            for (Map.Entry<String, Integer> e : sortedBoxes) {
                if (emptyBoxesFound >= deficit) {
                    break;
                }
                int avail = e.getValue();
                if (avail <= 0) {
                    continue;
                }
                int take = Math.min(avail, deficit - emptyBoxesFound);
                ItemStack sample = boxSamples.get(e.getKey());
                if (sample != null && take > 0) {
                    emptyBoxReqs.add(new MaterialFetchEngine.FetchGoalRequest(
                            e.getKey(), sample, ItemMatchUtils.displayLabel(sample), take));
                    emptyBoxesFound += take;
                }
            }
        }

        int craftDeficit = Math.max(0, deficit - emptyBoxesFound);
        if (craftDeficit <= 0) {
            return emptyResult(
                    selSlots, selBoxes, allSlots, allBoxes, usableEmptyInInv, reservedBoxesInInv,
                    deficit, emptyBoxesFound, List.copyOf(emptyBoxReqs), invSchematicShulkerReserved);
        }

        // 优先级 2：仓库已有空盒仍不够时，规划现场合盒材料（箱子/木板/原木 + 潜影壳）
        Map<String, Integer> unreservedInv = collectUnreservedShulkerIngredientsInInv(mc, materialList);
        Map<String, Integer> carriedShulkerInv =
                allowAutoFind ? collectShulkerIngredientsInCarriedShulkers(mc) : Map.of();
        Map<String, Integer> combinedPool = new HashMap<>();
        if (allowAutoFind) {
            combinedPool.putAll(warehouseCounts);
            deductSelectedRowsFromPool(rows, combinedPool, false);
            for (Map.Entry<String, Integer> e : carriedShulkerInv.entrySet()) {
                combinedPool.merge(e.getKey(), e.getValue(), Integer::sum);
            }
        }
        for (Map.Entry<String, Integer> e : unreservedInv.entrySet()) {
            combinedPool.merge(e.getKey(), e.getValue(), Integer::sum);
        }

        WarehouseCraftPlanner planner = cachedPlanner != null ? cachedPlanner : new WarehouseCraftPlanner(mc);
        WarehouseCraftPlanner.WarehouseCraftPlan plan = planner.planUpfrontShulkerBoxes(craftDeficit, combinedPool);
        if (plan == null || !plan.fullyCovered()) {
            return emptyResult(
                    selSlots, selBoxes, allSlots, allBoxes, usableEmptyInInv, reservedBoxesInInv,
                    deficit, emptyBoxesFound, List.copyOf(emptyBoxReqs), invSchematicShulkerReserved);
        }

        Map<String, Integer> invLeft = new HashMap<>(unreservedInv);
        Map<String, Integer> boxLeft = new HashMap<>(carriedShulkerInv);
        List<MaterialFetchEngine.FetchGoalRequest> fetchReqs = new ArrayList<>();
        Map<String, Integer> reservedCounts = new LinkedHashMap<>();
        boolean usesCarriedShulker = false;
        for (WarehouseCraftPlanner.RawNeed need : plan.rawNeeds()) {
            if (need.count() <= 0) {
                continue;
            }
            int remaining = need.count();
            int fromInv = Math.min(invLeft.getOrDefault(need.cacheKey(), 0), remaining);
            if (fromInv > 0) {
                invLeft.put(need.cacheKey(), invLeft.getOrDefault(need.cacheKey(), 0) - fromInv);
                remaining -= fromInv;
            }
            if (remaining > 0 && allowAutoFind) {
                int fromBox = Math.min(boxLeft.getOrDefault(need.cacheKey(), 0), remaining);
                if (fromBox > 0) {
                    boxLeft.put(need.cacheKey(), boxLeft.getOrDefault(need.cacheKey(), 0) - fromBox);
                    remaining -= fromBox;
                    usesCarriedShulker = true;
                }
            }
            if (remaining > 0 && allowAutoFind) {
                fetchReqs.add(new MaterialFetchEngine.FetchGoalRequest(
                        need.cacheKey(),
                        need.sample(),
                        ItemMatchUtils.displayLabel(need.sample()),
                        remaining));
            }
            reservedCounts.merge(need.cacheKey(), need.count(), Integer::sum);
        }
        return new ShulkerPrepResult(
                selSlots,
                selBoxes,
                allSlots,
                allBoxes,
                usableEmptyInInv,
                reservedBoxesInInv,
                deficit,
                emptyBoxesFound,
                List.copyOf(emptyBoxReqs),
                plan,
                List.copyOf(fetchReqs),
                Map.copyOf(reservedCounts),
                Map.copyOf(invSchematicShulkerReserved),
                usesCarriedShulker);
    }

    private static ShulkerPrepResult emptyResult(
            int selSlots,
            int selBoxes,
            int allSlots,
            int allBoxes,
            int usableEmptyInInv,
            int reservedBoxesInInv,
            int deficit,
            int emptyBoxesFound,
            List<MaterialFetchEngine.FetchGoalRequest> emptyBoxReqs,
            Map<String, Integer> invSchematicShulkerReserved) {
        return new ShulkerPrepResult(
                selSlots,
                selBoxes,
                allSlots,
                allBoxes,
                usableEmptyInInv,
                reservedBoxesInInv,
                deficit,
                emptyBoxesFound,
                emptyBoxReqs,
                null,
                List.of(),
                Map.of(),
                Map.copyOf(invSchematicShulkerReserved),
                false);
    }

    private static void recordRawCount(
            ItemStack sample,
            String cacheKey,
            int count,
            boolean selected,
            Map<String, Integer> rawMaxStackByKey,
            Map<String, Integer> allRawCounts,
            Map<String, Integer> selRawCounts) {
        if (count <= 0 || cacheKey.isEmpty() || ShulkerBoxUtils.isShulkerBox(sample)) {
            return;
        }
        rawMaxStackByKey.putIfAbsent(cacheKey, Math.max(1, sample.getMaxStackSize()));
        allRawCounts.merge(cacheKey, count, Integer::sum);
        if (selected) {
            selRawCounts.merge(cacheKey, count, Integer::sum);
        }
    }

    private static void deductSelectedRowsFromPool(
            List<PlanRow> rows, Map<String, Integer> pool, boolean shulkersOnly) {
        for (PlanRow row : rows) {
            if (!row.selected) {
                continue;
            }
            if (row.kind == PlanRowKind.DIRECT_FETCH && row.fetchAmount > 0) {
                if (!shulkersOnly || ShulkerBoxUtils.isShulkerBox(row.sample)) {
                    decrementPool(pool, row.cacheKey, row.fetchAmount);
                }
            } else if (row.kind == PlanRowKind.CRAFT_FROM_WAREHOUSE
                    && row.craftPlan != null
                    && row.craftPlan.fullyCovered()) {
                for (WarehouseCraftPlanner.RawNeed raw : row.craftPlan.rawNeeds()) {
                    if (!shulkersOnly || ShulkerBoxUtils.isShulkerBox(raw.sample())) {
                        decrementPool(pool, raw.cacheKey(), raw.count());
                    }
                }
            }
        }
    }

    private static int computeSchematicReservedCount(MaterialListEntry entry, int multiplier) {
        int targetMissing = multiplier == 1
                ? entry.getCountMissing()
                : entry.getCountTotal() * multiplier;
        return Math.min(Math.max(0, targetMissing), Math.max(0, entry.getCountAvailable()));
    }

    private static Map<String, Integer> collectSchematicShulkerReservedInInv(
            @Nullable Minecraft mc, @Nullable MaterialListBase materialList) {
        Map<String, Integer> reserved = new HashMap<>();
        if (mc == null || mc.player == null || materialList == null) {
            return reserved;
        }
        int multiplier = Math.max(1, materialList.getMultiplier());
        for (MaterialListEntry entry : materialList.getMaterialsMissingOnly(true)) {
            if (entry == null
                    || entry.getStack() == null
                    || entry.getStack().isEmpty()
                    || !ShulkerBoxUtils.isShulkerBox(entry.getStack())) {
                continue;
            }
            String k = ItemMatchUtils.toCacheKey(entry.getStack());
            if (k.isEmpty()) {
                continue;
            }
            int avail = computeSchematicReservedCount(entry, multiplier);
            if (avail > 0) {
                reserved.merge(k, avail, Integer::sum);
            }
        }
        return reserved;
    }

    private static Set<String> collectAllSchematicShulkerKeys(
            @Nullable MaterialListBase materialList, List<PlanRow> rows) {
        Set<String> keys = new HashSet<>();
        if (materialList != null) {
            for (MaterialListEntry entry : materialList.getMaterialsMissingOnly(true)) {
                if (entry != null
                        && entry.getStack() != null
                        && !entry.getStack().isEmpty()
                        && ShulkerBoxUtils.isShulkerBox(entry.getStack())) {
                    String k = ItemMatchUtils.toCacheKey(entry.getStack());
                    if (!k.isEmpty()) {
                        keys.add(k);
                    }
                }
            }
        }
        for (PlanRow row : rows) {
            if (ShulkerBoxUtils.isShulkerBox(row.sample) && !row.cacheKey.isEmpty()) {
                keys.add(row.cacheKey);
            }
            if (row.craftPlan != null) {
                for (WarehouseCraftPlanner.RawNeed raw : row.craftPlan.rawNeeds()) {
                    if (ShulkerBoxUtils.isShulkerBox(raw.sample())) {
                        keys.add(raw.cacheKey());
                    }
                }
            }
        }
        return keys;
    }

    private static void recordShulkerIngredient(ItemStack stack, Map<String, Integer> counts) {
        if (!ItemMatchUtils.isPlainVanillaItem(stack)) {
            return;
        }
        if (stack.is(Items.SHULKER_SHELL)
                || stack.is(Items.CHEST)
                || stack.is(ItemTags.PLANKS)
                || stack.is(ItemTags.LOGS)) {
            String k = ItemMatchUtils.toCacheKey(stack);
            if (!k.isEmpty()) {
                counts.merge(k, stack.getCount(), Integer::sum);
            }
        }
    }

    private static Map<String, Integer> collectShulkerIngredientsInCarriedShulkers(Minecraft mc) {
        Map<String, Integer> counts = new HashMap<>();
        if (mc.player == null) {
            return counts;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack st = mc.player.getInventory().getItem(i);
            if (!ShulkerBoxUtils.isNonEmptyShulkerBox(st)) {
                continue;
            }
            for (ItemStack inside : ShulkerBoxUtils.readShulkerContents(st)) {
                recordShulkerIngredient(inside, counts);
            }
        }
        return counts;
    }

    private static Map<String, Integer> collectUnreservedShulkerIngredientsInInv(
            Minecraft mc, @Nullable MaterialListBase materialList) {
        Map<String, Integer> invCounts = new HashMap<>();
        for (int i = 0; i < 36; i++) {
            recordShulkerIngredient(mc.player.getInventory().getItem(i), invCounts);
        }
        if (materialList != null && !invCounts.isEmpty()) {
            int multiplier = Math.max(1, materialList.getMultiplier());
            for (MaterialListEntry entry : materialList.getMaterialsMissingOnly(true)) {
                if (entry == null || entry.getStack() == null || entry.getStack().isEmpty()) {
                    continue;
                }
                String k = ItemMatchUtils.toCacheKey(entry.getStack());
                if (!invCounts.containsKey(k)) {
                    continue;
                }
                decrementPool(invCounts, k, computeSchematicReservedCount(entry, multiplier));
            }
        }
        return invCounts;
    }

    private static int countMergedSlots(
            Map<String, Integer> countsByKey, Map<String, Integer> maxStackByKey) {
        int slots = 0;
        for (Map.Entry<String, Integer> e : countsByKey.entrySet()) {
            int count = e.getValue();
            if (count <= 0) {
                continue;
            }
            int maxStack = Math.max(1, maxStackByKey.getOrDefault(e.getKey(), 64));
            slots += (count + maxStack - 1) / maxStack;
        }
        return slots;
    }

    private static void decrementPool(Map<String, Integer> pool, @Nullable String key, int amount) {
        if (key == null || key.isEmpty() || amount <= 0) {
            return;
        }
        Integer cur = pool.get(key);
        if (cur == null || cur <= 0) {
            return;
        }
        int next = cur - amount;
        if (next <= 0) {
            pool.remove(key);
        } else {
            pool.put(key, next);
        }
    }
}
