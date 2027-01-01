package me.zuogeren.slimefunhelperplus.module.shophelper.craft;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.util.craft.CraftRecipeDef;
import me.zuogeren.slimefunhelperplus.util.craft.CraftStep;
import me.zuogeren.slimefunhelperplus.util.craft.OnSpotShulkerPlanner;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

/**
 * 备盒估算与分片调度器：负责空潜影盒补合规划、最终盒步裁剪、
 * 现场单步备盒以及多目标合成订单的背包槽位切片与合并。
 */
final class ShopPlanChunker {
    private ShopPlanChunker() {}

    /**
     * 按当前剩余库存与商店原料规划「箱子 + 潜影壳」空潜影盒补合方案。
     * 若需求盒数 {@code deficitBoxes} 无法全部补足，自动退化到可合成的最大盒数。
     */
    @Nullable
    static ShopRecipePlanner.CraftPlan planUpfrontShulkerBoxes(
            ShopRecipePlanner planner, int deficitBoxes, @Nullable ShopMaterialStock stock) {
        if (deficitBoxes <= 0) {
            return null;
        }
        ItemStack box = new ItemStack(Items.SHULKER_BOX);
        ShopRecipePlanner.CraftPlan full = planner.planSingle(box, deficitBoxes, stock, false);
        if (full != null || deficitBoxes == 1) {
            return full;
        }
        int lo = 1;
        int hi = deficitBoxes - 1;
        int bestK = 0;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            ShopMaterialStock probe = (stock == null || stock.isEmpty()) ? null : stock.copy();
            if (planner.planSingle(box, mid, probe, false) != null) {
                bestK = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        if (bestK <= 0) {
            return null;
        }
        return planner.planSingle(box, bestK, stock, false);
    }

    /**
     * 裁剪前期备盒计划中的最终潜影盒成品合成次数：保留所有原料采购/取出与箱子中间合成，
     * 只预先合成最多 {@code maxFinalBoxCrafts} 个空潜影盒（其余保留箱子+潜影壳堆叠，打包时现用现合）。
     */
    static ShopRecipePlanner.CraftPlan trimShulkerBoxFinalSteps(
            ShopRecipePlanner.CraftPlan plan, int maxFinalBoxCrafts) {
        if (plan == null) {
            return null;
        }
        int cap = Math.max(0, maxFinalBoxCrafts);
        List<CraftStep> trimmed = new ArrayList<>(plan.steps().size());
        int expectedBoxes = 0;
        for (CraftStep step : plan.steps()) {
            if (step.recipe().output().is(Items.SHULKER_BOX)) {
                int kept = Math.min(cap - expectedBoxes, step.craftTimes());
                if (kept > 0) {
                    int outPer = Math.max(1, step.recipe().output().getCount());
                    trimmed.add(new CraftStep(step.recipe(), step.gridPattern(), kept, kept * outPer));
                    expectedBoxes += kept;
                }
            } else {
                trimmed.add(step);
            }
        }
        return new ShopRecipePlanner.CraftPlan(
                plan.targetSample(),
                plan.requestedAmount(),
                plan.expectedProduced(),
                plan.rawNeeds(),
                plan.reuseNeeds(),
                List.copyOf(trimmed),
                plan.treeChildren(),
                plan.knownCost(),
                plan.hasUnknownPrice());
    }

    /**
     * 按当前背包现有原料构建 1 个空潜影盒的现场合成计划，委托给 {@link OnSpotShulkerPlanner}。
     */
    @Nullable
    static ShopRecipePlanner.CraftPlan buildSingleOnSpotShulkerPlan(
            @Nullable Minecraft mc, List<CraftRecipeDef> recipes, boolean needCraftingTable) {
        List<CraftStep> steps = OnSpotShulkerPlanner.buildSingleBoxSteps(mc, recipes, needCraftingTable);
        if (steps == null || steps.isEmpty()) {
            return null;
        }
        return new ShopRecipePlanner.CraftPlan(
                new ItemStack(Items.SHULKER_BOX), 1, 1, List.of(), List.of(), steps, List.of(), 0.0D, false);
    }

    /**
     * 将多个待合成目标拆分为可执行批次：当未开启空潜影盒暂存时合并为一个整批；
     * 开启空潜影盒暂存时按原料所需背包格数自动切片，确保原料装得下并能原地合成成品后再装箱。
     */
    static List<ShopRecipePlanner.CraftPlan> buildChunkedPlans(
            ShopRecipePlanner planner,
            List<ShopRecipePlanner.BatchCraftOrder> orders,
            int maxRawSlotsPerChunk,
            @Nullable ShopMaterialStock stock,
            boolean allowRootShulkerReuse) {
        List<ShopRecipePlanner.CraftPlan> chunks = new ArrayList<>();
        if (orders == null || orders.isEmpty()) {
            return chunks;
        }
        ShopMaterialStock workStock = stock == null ? null : stock.copy();
        if (maxRawSlotsPerChunk <= 0) {
            ShopRecipePlanner.CraftPlan whole = planCombined(planner, orders, workStock, allowRootShulkerReuse);
            if (whole != null) {
                if (stock != null && workStock != null) {
                    stock.copyFrom(workStock);
                }
                chunks.add(whole);
            }
            return chunks;
        }

        List<ShopRecipePlanner.BatchCraftOrder> remaining = new ArrayList<>(orders);
        while (!remaining.isEmpty()) {
            List<ShopRecipePlanner.BatchCraftOrder> currentBatch = new ArrayList<>();
            int usedSlots = 0;
            List<ShopRecipePlanner.BatchCraftOrder> nextRemaining = new ArrayList<>();
            ShopMaterialStock previewStock = workStock == null ? null : workStock.copy();
            for (int idx = 0; idx < remaining.size(); idx++) {
                ShopRecipePlanner.BatchCraftOrder ord = remaining.get(idx);
                ShopRecipePlanner.CraftPlan single = planner.planSingle(
                        ord.targetSample(), ord.requestedAmount(), previewStock, allowRootShulkerReuse);
                if (single == null) {
                    continue;
                }
                int neededSlots = estimatePeakSlots(single) + (single.steps().isEmpty() ? 0 : 1);
                if (usedSlots + neededSlots <= maxRawSlotsPerChunk) {
                    currentBatch.add(ord);
                    usedSlots += Math.max(1, neededSlots);
                } else {
                    int capSlots = Math.max(1, maxRawSlotsPerChunk - usedSlots - 1);
                    int perUnitSlotsMax = Math.max(1, estimatePeakSlots(single));
                    int proportional = Math.max(
                            1,
                            (int) Math.floor((double) ord.requestedAmount() * capSlots / perUnitSlotsMax));
                    int splitCount = Math.min(ord.requestedAmount(), proportional);
                    if (!currentBatch.isEmpty() && capSlots < 2) {
                        for (int j = idx; j < remaining.size(); j++) {
                            nextRemaining.add(remaining.get(j));
                        }
                        break;
                    }
                    currentBatch.add(new ShopRecipePlanner.BatchCraftOrder(ord.targetSample(), splitCount));
                    int leftover = ord.requestedAmount() - splitCount;
                    if (leftover > 0) {
                        nextRemaining.add(new ShopRecipePlanner.BatchCraftOrder(ord.targetSample(), leftover));
                    }
                    for (int j = idx + 1; j < remaining.size(); j++) {
                        nextRemaining.add(remaining.get(j));
                    }
                    break;
                }
            }
            if (currentBatch.isEmpty()) {
                break;
            }
            ShopRecipePlanner.CraftPlan combined =
                    planCombined(planner, currentBatch, workStock, allowRootShulkerReuse);
            if (combined != null) {
                chunks.add(combined);
            }
            remaining = nextRemaining;
        }
        if (stock != null && workStock != null) {
            stock.copyFrom(workStock);
        }
        return chunks;
    }

    @Nullable
    static ShopRecipePlanner.CraftPlan planCombined(
            ShopRecipePlanner planner,
            List<ShopRecipePlanner.BatchCraftOrder> orders,
            @Nullable ShopMaterialStock stock,
            boolean allowRootShulkerReuse) {
        Map<String, ShopRecipePlanner.RawNeed> mergedRaw = new LinkedHashMap<>();
        Map<String, ShopRecipePlanner.ReuseNeed> mergedReuse = new LinkedHashMap<>();
        List<CraftStep> allSteps = new ArrayList<>();
        Map<String, Integer> surplusPool = new HashMap<>();
        ShopMaterialStock workStock = stock == null ? null : stock.copy();
        double totalCost = 0.0D;
        boolean unknown = false;
        int totalRequested = 0;
        int totalProduced = 0;

        for (ShopRecipePlanner.BatchCraftOrder ord : orders) {
            if (ord.requestedAmount() <= 0) {
                continue;
            }
            String key = ShopItemMatcher.toCacheKey(ord.targetSample());
            int already = surplusPool.getOrDefault(key, 0);
            int need = ord.requestedAmount();
            if (already >= need) {
                surplusPool.put(key, already - need);
                totalRequested += need;
                totalProduced += need;
                continue;
            }
            if (already > 0) {
                need -= already;
                surplusPool.put(key, 0);
            }
            ShopRecipePlanner.CraftPlan p =
                    planner.planSingle(ord.targetSample(), need, workStock, allowRootShulkerReuse);
            if (p == null) {
                continue;
            }
            totalRequested += ord.requestedAmount();
            totalProduced += p.expectedProduced();
            if (p.expectedProduced() > need) {
                surplusPool.merge(key, p.expectedProduced() - need, Integer::sum);
            }
            for (ShopRecipePlanner.RawNeed rn : p.rawNeeds()) {
                ShopRecipePlanner.RawNeed prev = mergedRaw.get(rn.cacheKey());
                int newCount = (prev == null ? 0 : prev.count()) + rn.count();
                mergedRaw.put(
                        rn.cacheKey(),
                        new ShopRecipePlanner.RawNeed(rn.cacheKey(), rn.sample(), rn.cached(), newCount));
                if (rn.cached().buyPrice >= 0.0D) {
                    totalCost += rn.cached().buyPrice * rn.count();
                } else {
                    unknown = true;
                }
            }
            for (ShopRecipePlanner.ReuseNeed un : p.reuseNeeds()) {
                ShopRecipePlanner.ReuseNeed prev = mergedReuse.get(un.cacheKey());
                int loose = (prev == null ? 0 : prev.looseCount()) + un.looseCount();
                int shulker = (prev == null ? 0 : prev.shulkerCount()) + un.shulkerCount();
                mergedReuse.put(
                        un.cacheKey(),
                        new ShopRecipePlanner.ReuseNeed(un.cacheKey(), un.sample(), loose, shulker));
            }
            allSteps.addAll(p.steps());
        }
        if (allSteps.isEmpty() && mergedRaw.isEmpty() && mergedReuse.isEmpty()) {
            return null;
        }
        if (stock != null && workStock != null) {
            stock.copyFrom(workStock);
        }
        return new ShopRecipePlanner.CraftPlan(
                orders.get(0).targetSample(),
                totalRequested,
                totalProduced,
                new ArrayList<>(mergedRaw.values()),
                new ArrayList<>(mergedReuse.values()),
                allSteps,
                List.of(),
                totalCost,
                unknown);
    }

    /** 估算执行该合成计划在背包内所需的峰值槽位数（取原料槽位与各步成品槽位的较大值，防止 1 出多配方撑爆背包）。 */
    private static int estimatePeakSlots(ShopRecipePlanner.CraftPlan plan) {
        int rawSlots = 0;
        for (ShopRecipePlanner.RawNeed n : plan.rawNeeds()) {
            int maxStack = Math.max(1, n.sample().getMaxStackSize());
            rawSlots += (n.count() + maxStack - 1) / maxStack;
        }
        for (ShopRecipePlanner.ReuseNeed r : plan.reuseNeeds()) {
            if (r.shulkerCount() > 0) {
                int maxStack = Math.max(1, r.sample().getMaxStackSize());
                rawSlots += (r.shulkerCount() + maxStack - 1) / maxStack;
            }
        }
        int peakSlots = rawSlots;
        for (CraftStep step : plan.steps()) {
            ItemStack out = step.recipe().output();
            int maxStack = Math.max(1, out.getMaxStackSize());
            int outSlots = (step.expectedOutputs() + maxStack - 1) / maxStack;
            if (outSlots > peakSlots) {
                peakSlots = outSlots;
            }
        }
        return peakSlots;
    }
}
