package me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import me.matl114.hacks.modules.inv.ChestHistory;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.WarehouseEmptyShulker;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.ActiveGoal;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.FetchGoalRequest;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.Phase;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.SelectionChestFinder;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

/**
 * 空潜影盒与现场合盒材料的仓库检索及随身潜影盒提取规划器。
 */
final class ShulkerPrepPlanner {
    private record CarriedPrepMatch(int invSlot, String key, ItemStack sample, int neededCount) {}

    private final MaterialFetchEngine engine;
    private final ShulkerPackController packController;

    ShulkerPrepPlanner(MaterialFetchEngine engine, ShulkerPackController packController) {
        this.engine = engine;
        this.packController = packController;
    }

    /**
     * 途中可用空潜影盒耗尽且随身散装材料不足时，按「仓库已有空盒 → 随身非空潜影盒合盒材料 → 仓库合盒材料」顺序自动寻找。
     */
    boolean tryAutoFindShulkerMaterialsForPack() {
        if (!engine.module.fetchAutoFindShulkerMaterials.get()
                || packController.shulkerCraftBlockedInTask
                || packController.shulkerPrepFindRetries >= 6
                || engine.mc.player == null
                || engine.mc.level == null) {
            return false;
        }
        // 优先级 1：先在锁定半径内白名单仓库寻找不与投影材料冲突的已有空潜影盒
        if (tryFetchEmptyShulkerFromWarehouse()) {
            return true;
        }
        boolean needTable = !engine.craftController.hasUsableCraftingTableNow();
        int shellsMissing = Math.max(0, 2 - ShulkerBoxUtils.countShulkerShells(engine.mc));
        int chestsHave = ShulkerBoxUtils.countChests(engine.mc);
        boolean needChest = chestsHave < 1;
        int plankEquiv = ShulkerBoxUtils.countPlanks(engine.mc) + ShulkerBoxUtils.countLogs(engine.mc) * 4;
        int planksTotalNeed = (needChest ? 8 : 0) + (needTable ? 4 : 0);
        int planksDeficit = Math.max(0, planksTotalNeed - plankEquiv);
        if (shellsMissing == 0 && planksDeficit == 0) {
            return false;
        }
        if (tryExtractShulkerPrepFromCarried(shellsMissing, needChest, needTable, planksDeficit)) {
            return true;
        }
        return tryFetchShulkerPrepFromWarehouse(shellsMissing, needChest, needTable, plankEquiv);
    }

    boolean tryFetchEmptyShulkerFromWarehouse() {
        // 暂丢腾位期间禁止前往仓库，避免将地面暂丢物品遗留在原地
        if (packController.tempDropActive
                || engine.mc.level == null
                || engine.mc.player == null
                || engine.lockedAnchorPos == null
                || ChestHistory.INSTANCE == null
                || FetchInventoryHelper.countEmptyMainSlots(engine.mc) < 1) {
            return false;
        }
        ContainerPosition dumpPos = engine.getExcludedDumpChest();
        List<ContainerPosition> candidates = engine.module
                .getWhitelist()
                .queryInRadius(engine.mc.level.dimension(), engine.lockedAnchorPos, engine.lockedRadius);
        List<WarehouseEmptyShulker> emptyList = FetchInventoryIndex.collectWarehouseEmptyShulkers(
                engine.mc,
                candidates,
                pos -> !engine.failedContainers.contains(pos)
                        && (dumpPos == null || !dumpPos.equals(pos))
                        && SelectionChestFinder.isValidOpenableContainer(engine.mc, pos));
        if (emptyList.isEmpty()) {
            return false;
        }

        // 扣除尚未取完的投影潜影盒目标数量，并优先挑选投影未使用的潜影盒颜色
        WarehouseEmptyShulker best = null;
        boolean bestIsSchematicColor = true;
        int bestSpareCount = 0;
        for (WarehouseEmptyShulker item : emptyList) {
            String key = item.cacheKey();
            ActiveGoal mainGoal = engine.goals.get(key);
            int remainingMainNeed = mainGoal != null ? Math.max(0, mainGoal.remaining) : 0;
            int spare = item.count() - remainingMainNeed;
            if (spare <= 0) {
                continue;
            }
            boolean isSchematicColor = mainGoal != null || engine.schematicShulkerReserved.containsKey(key);
            if (best == null
                    || (bestIsSchematicColor && !isSchematicColor)
                    || (bestIsSchematicColor == isSchematicColor && spare > bestSpareCount)) {
                best = item;
                bestIsSchematicColor = isSchematicColor;
                bestSpareCount = spare;
            }
        }
        if (best == null || best.sample() == null) {
            return false;
        }
        String bestKey = best.cacheKey();
        ItemStack sample = best.sample();
        ActiveGoal existing = engine.prepGoals.get(bestKey);
        if (existing != null) {
            existing.requested += 1;
            existing.remaining += 1;
        } else {
            engine.prepGoals.put(
                    bestKey,
                    new ActiveGoal(new FetchGoalRequest(bestKey, sample, ItemMatchUtils.displayLabel(sample), 1)));
        }
        for (ContainerPosition pos : best.containers()) {
            if (!engine.failedContainers.contains(pos) && (dumpPos == null || !dumpPos.equals(pos))) {
                engine.depletedOrFailed.remove(pos);
            }
        }
        engine.packAfterPrepGoals = true;
        packController.shulkerPrepFindRetries++;
        engine.phase = Phase.PICK_NEXT;
        engine.updateProgress(
                "§b[LitematicaHelper] §d空盒不足，前往仓库寻找已有空潜影盒：" + ItemMatchUtils.displayLabel(sample));
        return true;
    }

    private boolean tryExtractShulkerPrepFromCarried(
            int shellsMissing, boolean needChest, boolean needTable, int planksDeficit) {
        if (engine.mc.player == null) {
            return false;
        }
        CarriedPrepMatch found = findBestCarriedPrep(shellsMissing, needChest, needTable, planksDeficit, true);
        if (found == null) {
            // 满包但随身潜影盒里有合盒材料时，先暂丢 1 格腾出空位再提取
            if (FetchInventoryHelper.countEmptyMainSlots(engine.mc) == 0
                    && !packController.tempDropActive
                    && findBestCarriedPrep(shellsMissing, needChest, needTable, planksDeficit, false) != null
                    && ShulkerBoxUtils.findTempDropSlotForCraft(engine.mc, engine.collectedItemKeys, needTable) >= 0) {
                packController.beginTempDropForShulkerCraft(true);
                return true;
            }
            return false;
        }
        packController.shulkerPrepFindRetries++;
        engine.craftController.extractReturnToPack = true;
        int targetReserve = FetchInventoryHelper.countMainInvByKey(engine.mc, found.key()) + found.neededCount();
        engine.shulkerPrepReserved.merge(found.key(), targetReserve, Math::max);
        engine.craftController.startExtractFromCarriedShulker(found.key(), found.invSlot(), found.neededCount());
        engine.updateProgress(
                "§b[LitematicaHelper] §d从随身潜影盒提取合盒材料：" + ItemMatchUtils.displayLabel(found.sample()));
        return true;
    }

    @Nullable
    private CarriedPrepMatch findBestCarriedPrep(
            int shellsMissing,
            boolean needChest,
            boolean needTable,
            int planksDeficit,
            boolean requireInvSpace) {
        CarriedPrepMatch found = null;
        if (shellsMissing > 0) {
            found = findCarriedPrepCandidate(stack -> stack.is(Items.SHULKER_SHELL), shellsMissing, requireInvSpace);
        }
        if (found == null && needChest) {
            found = findCarriedPrepCandidate(stack -> stack.is(Items.CHEST), 1, requireInvSpace);
        }
        if (found == null && needTable) {
            found = findCarriedPrepCandidate(stack -> stack.is(Items.CRAFTING_TABLE), 1, requireInvSpace);
        }
        if (found == null && planksDeficit > 0) {
            found = findCarriedPrepCandidate(stack -> stack.is(ItemTags.PLANKS), planksDeficit, requireInvSpace);
        }
        if (found == null && planksDeficit > 0) {
            found = findCarriedPrepCandidate(
                    stack -> stack.is(ItemTags.LOGS), (planksDeficit + 3) / 4, requireInvSpace);
        }
        return found;
    }

    @Nullable
    private CarriedPrepMatch findCarriedPrepCandidate(
            Predicate<ItemStack> predicate, int neededCount, boolean requireInvSpace) {
        Inventory inv = engine.mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!ShulkerBoxUtils.isNonEmptyShulkerBox(st)) {
                continue;
            }
            for (ItemStack inside : ShulkerBoxUtils.readShulkerContents(st)) {
                if (inside == null
                        || inside.isEmpty()
                        || ItemMatchUtils.getSlimefunId(inside) != null
                        || !predicate.test(inside)) {
                    continue;
                }
                if (requireInvSpace
                        && FetchInventoryHelper.countEmptyMainSlots(engine.mc) == 0
                        && !FetchInventoryHelper.canMergeIntoMainInv(engine.mc, inside)) {
                    continue;
                }
                String key = ItemMatchUtils.toCacheKey(inside);
                if (!key.isEmpty()
                        && !engine.craftController.exhaustedPrepExtractSlots.contains(
                                WarehouseCraftController.extractExhaustKey(i, key))) {
                    return new CarriedPrepMatch(i, key, inside.copyWithCount(1), Math.max(1, neededCount));
                }
            }
        }
        return null;
    }

    private boolean tryFetchShulkerPrepFromWarehouse(
            int shellsMissing, boolean needChest, boolean needTable, int plankEquiv) {
        // 暂丢腾位期间禁止前往仓库，避免将地面暂丢物品遗留在原地
        if (packController.tempDropActive
                || engine.mc.level == null
                || engine.mc.player == null
                || engine.lockedAnchorPos == null
                || ChestHistory.INSTANCE == null) {
            return false;
        }
        ContainerPosition dumpPos = engine.getExcludedDumpChest();
        List<ContainerPosition> candidates = engine.module
                .getWhitelist()
                .queryInRadius(engine.mc.level.dimension(), engine.lockedAnchorPos, engine.lockedRadius);

        record LooseEntry(String key, ItemStack sample, int count, Set<ContainerPosition> containers) {}
        Map<String, LooseEntry> looseMap = new LinkedHashMap<>();
        Map<String, Integer> looseCounts = new LinkedHashMap<>();
        Map<String, ItemStack> looseSamples = new LinkedHashMap<>();
        Map<String, Set<ContainerPosition>> looseContainers = new LinkedHashMap<>();

        for (ContainerPosition pos : candidates) {
            if (engine.failedContainers.contains(pos)
                    || (dumpPos != null && dumpPos.equals(pos))
                    || !SelectionChestFinder.isValidOpenableContainer(engine.mc, pos)) {
                continue;
            }
            ChestHistory.Entry entry = ChestHistory.INSTANCE.getEntry(pos);
            if (entry == null || entry.getInventory() == null) {
                continue;
            }
            Container inv = entry.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack stack = inv.getItem(i);
                if (stack == null || stack.isEmpty() || ItemMatchUtils.getSlimefunId(stack) != null) {
                    continue;
                }
                if (!(stack.is(Items.SHULKER_SHELL)
                        || stack.is(Items.CHEST)
                        || stack.is(Items.CRAFTING_TABLE)
                        || stack.is(ItemTags.PLANKS)
                        || stack.is(ItemTags.LOGS))) {
                    continue;
                }
                String key = ItemMatchUtils.toCacheKey(stack);
                if (key.isEmpty()) {
                    continue;
                }
                looseCounts.merge(key, stack.getCount(), Integer::sum);
                looseSamples.putIfAbsent(key, stack.copyWithCount(1));
                looseContainers.computeIfAbsent(key, k -> new HashSet<>()).add(pos);
            }
        }
        for (Map.Entry<String, Integer> e : looseCounts.entrySet()) {
            looseMap.put(
                    e.getKey(),
                    new LooseEntry(
                            e.getKey(),
                            looseSamples.get(e.getKey()),
                            e.getValue(),
                            looseContainers.getOrDefault(e.getKey(), Set.of())));
        }
        if (looseMap.isEmpty()) {
            return false;
        }

        // 先尝试优先复用仓库现成箱子/工作台，若空槽不足再退化为纯木板/原木方案以减少占用格子数
        int emptyMainSlots = FetchInventoryHelper.countEmptyMainSlots(engine.mc);
        Map<String, FetchGoalRequest> chosenPlan = planSingleBoxWarehouseFetch(
                shellsMissing, needChest, needTable, plankEquiv, looseCounts, looseSamples, true);
        if (chosenPlan == null || FetchInventoryHelper.countNewSlotsNeeded(engine.mc, chosenPlan) > emptyMainSlots) {
            Map<String, FetchGoalRequest> woodOnlyPlan = planSingleBoxWarehouseFetch(
                    shellsMissing, needChest, needTable, plankEquiv, looseCounts, looseSamples, false);
            if (woodOnlyPlan != null
                    && FetchInventoryHelper.countNewSlotsNeeded(engine.mc, woodOnlyPlan) <= emptyMainSlots) {
                chosenPlan = woodOnlyPlan;
            } else {
                return false;
            }
        }
        if (chosenPlan.isEmpty()) {
            return false;
        }

        for (FetchGoalRequest req : chosenPlan.values()) {
            ActiveGoal existing = engine.prepGoals.get(req.cacheKey());
            if (existing != null) {
                existing.requested += req.amount();
                existing.remaining += req.amount();
            } else {
                engine.prepGoals.put(req.cacheKey(), new ActiveGoal(req));
            }
            int reserveTarget = FetchInventoryHelper.countMainInvByKey(engine.mc, req.cacheKey()) + req.amount();
            engine.shulkerPrepReserved.merge(req.cacheKey(), reserveTarget, Math::max);
            LooseEntry le = looseMap.get(req.cacheKey());
            if (le != null) {
                for (ContainerPosition pos : le.containers()) {
                    if (!engine.failedContainers.contains(pos) && (dumpPos == null || !dumpPos.equals(pos))) {
                        engine.depletedOrFailed.remove(pos);
                    }
                }
            }
        }
        engine.packAfterPrepGoals = true;
        packController.shulkerPrepFindRetries++;
        engine.phase = Phase.PICK_NEXT;
        engine.updateProgress("§b[LitematicaHelper] §d空盒不足，前往仓库寻找合盒材料...");
        return true;
    }

    @Nullable
    private Map<String, FetchGoalRequest> planSingleBoxWarehouseFetch(
            int shellsMissing,
            boolean needChest,
            boolean needTable,
            int plankEquiv,
            Map<String, Integer> looseCounts,
            Map<String, ItemStack> looseSamples,
            boolean allowDirectChestAndTable) {
        Map<String, FetchGoalRequest> plan = new LinkedHashMap<>();
        if (shellsMissing > 0) {
            String shellKey = ItemMatchUtils.toCacheKey(new ItemStack(Items.SHULKER_SHELL));
            if (looseCounts.getOrDefault(shellKey, 0) < shellsMissing) {
                return null;
            }
            ItemStack sample = looseSamples.getOrDefault(shellKey, new ItemStack(Items.SHULKER_SHELL));
            plan.put(shellKey, new FetchGoalRequest(
                    shellKey, sample, ItemMatchUtils.displayLabel(sample), shellsMissing));
        }

        boolean stillNeedChest = needChest;
        boolean stillNeedTable = needTable;
        if (allowDirectChestAndTable) {
            if (stillNeedTable) {
                String tableKey = ItemMatchUtils.toCacheKey(new ItemStack(Items.CRAFTING_TABLE));
                if (looseCounts.getOrDefault(tableKey, 0) >= 1) {
                    ItemStack sample = looseSamples.getOrDefault(tableKey, new ItemStack(Items.CRAFTING_TABLE));
                    plan.put(tableKey, new FetchGoalRequest(
                            tableKey, sample, ItemMatchUtils.displayLabel(sample), 1));
                    stillNeedTable = false;
                }
            }
            if (stillNeedChest) {
                String chestKey = ItemMatchUtils.toCacheKey(new ItemStack(Items.CHEST));
                if (looseCounts.getOrDefault(chestKey, 0) >= 1) {
                    ItemStack sample = looseSamples.getOrDefault(chestKey, new ItemStack(Items.CHEST));
                    plan.put(chestKey, new FetchGoalRequest(
                            chestKey, sample, ItemMatchUtils.displayLabel(sample), 1));
                    stillNeedChest = false;
                }
            }
        }

        int woodNeed = (stillNeedChest ? 8 : 0) + (stillNeedTable ? 4 : 0);
        int woodMissing = Math.max(0, woodNeed - plankEquiv);
        if (woodMissing > 0) {
            List<Map.Entry<String, Integer>> plankEntries = new ArrayList<>();
            List<Map.Entry<String, Integer>> logEntries = new ArrayList<>();
            for (Map.Entry<String, Integer> e : looseCounts.entrySet()) {
                ItemStack s = looseSamples.get(e.getKey());
                if (s == null || e.getValue() <= 0) {
                    continue;
                }
                if (s.is(ItemTags.PLANKS)) {
                    plankEntries.add(e);
                } else if (s.is(ItemTags.LOGS)) {
                    logEntries.add(e);
                }
            }
            // 按库存从多到少优先选同一种木板或原木，尽量只占 1 个背包槽位
            plankEntries.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
            logEntries.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
            for (Map.Entry<String, Integer> e : plankEntries) {
                if (woodMissing <= 0) {
                    break;
                }
                int take = Math.min(e.getValue(), woodMissing);
                ItemStack s = looseSamples.get(e.getKey());
                plan.put(e.getKey(), new FetchGoalRequest(
                        e.getKey(), s, ItemMatchUtils.displayLabel(s), take));
                woodMissing -= take;
            }
            for (Map.Entry<String, Integer> e : logEntries) {
                if (woodMissing <= 0) {
                    break;
                }
                int logsNeeded = (woodMissing + 3) / 4;
                int takeLogs = Math.min(e.getValue(), logsNeeded);
                ItemStack s = looseSamples.get(e.getKey());
                plan.put(e.getKey(), new FetchGoalRequest(
                        e.getKey(), s, ItemMatchUtils.displayLabel(s), takeLogs));
                woodMissing = Math.max(0, woodMissing - takeLogs * 4);
            }
            if (woodMissing > 0) {
                return null;
            }
        }
        return plan;
    }
}
