package me.zuogeren.slimefunhelperplus.module.litematica.fetch;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipeIndex;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipeIndex.CraftRecipeDef;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipePlanner.CraftStep;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 基于仓库白名单库存快照的递归合成规划器（最多展开 4 层）。
 *
 * <p>产出的 {@link CraftStep} 与商店助手 {@code ShopAutoCrafter} 完全兼容，
 * 可直接按依赖自底向上顺序送入工作台/背包 2×2 合成格执行。
 */
public final class WarehouseCraftPlanner {
    private static final int MAX_DEPTH = 4;

    public record RawNeed(String cacheKey, ItemStack sample, int count) {}

    public record TreeNode(
            String cacheKey,
            ItemStack sample,
            int requiredCount,
            int producedCount,
            int takenFromWarehouse,
            int missingCount,
            List<TreeNode> children) {
        public boolean isUnavailable() {
            return missingCount > 0 || children.stream().anyMatch(TreeNode::isUnavailable);
        }
    }

    public record WarehouseCraftPlan(
            ItemStack targetSample,
            int requestedAmount,
            int expectedProduced,
            boolean fullyCovered,
            List<RawNeed> rawNeeds,
            List<RawNeed> missingNeeds,
            List<CraftStep> steps,
            List<TreeNode> treeChildren) {

        public String summaryText() {
            if (rawNeeds.isEmpty()) {
                return missingNeeds.isEmpty() ? "材料已在背包" : "缺少原料";
            }
            StringBuilder sb = new StringBuilder();
            int shown = 0;
            for (RawNeed need : rawNeeds) {
                if (shown > 0) {
                    sb.append(" + ");
                }
                if (shown >= 3) {
                    sb.append("等").append(rawNeeds.size()).append("种");
                    break;
                }
                sb.append(ShopItemMatcher.displayLabel(need.sample())).append("×").append(need.count());
                shown++;
            }
            return sb.toString();
        }
    }

    private final Map<String, List<CraftRecipeDef>> recipesByOutput = new HashMap<>();

    public WarehouseCraftPlanner(Minecraft mc) {
        List<CraftRecipeDef> recipes = ShopRecipeIndex.collectCraftingRecipes(mc);
        for (CraftRecipeDef def : recipes) {
            String key = def.outputCacheKey();
            if (key == null || key.isEmpty() || def.output() == null || def.output().isEmpty()) {
                continue;
            }
            recipesByOutput.computeIfAbsent(key, k -> new ArrayList<>()).add(def);
        }
    }

    public boolean hasRecipe(@Nullable String cacheKey) {
        return cacheKey != null && !cacheKey.isEmpty() && recipesByOutput.containsKey(cacheKey);
    }

    /**
     * 尝试用 {@code pool} 中的可用仓库库存规划合成 {@code amount} 个目标物品。
     *
     * <p>若完全可合成则直接扣减 {@code pool} 并返回 {@code fullyCovered = true} 的计划；
     * 若库存不足则返回不扣减 {@code pool} 的尽力分析计划（带 {@code missingNeeds} 提示）供 UI 展示，或返回 {@code null}（无可用配方）。
     */
    @Nullable
    public WarehouseCraftPlan plan(
            ItemStack targetSample, String targetKey, int amount, Map<String, Integer> pool) {
        if (targetSample == null
                || targetSample.isEmpty()
                || targetKey == null
                || targetKey.isEmpty()
                || amount <= 0
                || !recipesByOutput.containsKey(targetKey)) {
            return null;
        }
        List<CraftRecipeDef> candidates = recipesByOutput.get(targetKey);
        WarehouseCraftPlan bestPartial = null;
        for (CraftRecipeDef recipe : candidates) {
            Map<String, Integer> trialPool = new HashMap<>(pool);
            Map<String, RawNeed> rawAcc = new LinkedHashMap<>();
            Map<String, RawNeed> missAcc = new LinkedHashMap<>();
            List<CraftStep> steps = new ArrayList<>();
            List<TreeNode> treeChildren = new ArrayList<>();
            Set<String> visiting = new HashSet<>();
            visiting.add(targetKey);
            int perCraft = Math.max(1, recipe.output().getCount());
            int times = (amount + perCraft - 1) / perCraft;
            int produced = times * perCraft;
            boolean ok = resolveRecipe(recipe, times, trialPool, rawAcc, missAcc, steps, treeChildren, visiting, 0);
            if (ok) {
                int surplus = produced - amount;
                if (surplus > 0) {
                    trialPool.merge(targetKey, surplus, Integer::sum);
                }
                pool.clear();
                pool.putAll(trialPool);
                return new WarehouseCraftPlan(
                        targetSample.copyWithCount(1),
                        amount,
                        produced,
                        true,
                        List.copyOf(rawAcc.values()),
                        List.of(),
                        mergeSteps(steps),
                        List.copyOf(treeChildren));
            }
            if (bestPartial == null || missAcc.size() < bestPartial.missingNeeds().size()) {
                bestPartial = new WarehouseCraftPlan(
                        targetSample.copyWithCount(1),
                        amount,
                        produced,
                        false,
                        List.copyOf(rawAcc.values()),
                        List.copyOf(missAcc.values()),
                        mergeSteps(steps),
                        List.copyOf(treeChildren));
            }
        }
        return bestPartial;
    }

    private boolean resolveRecipe(
            CraftRecipeDef recipe,
            int craftTimes,
            Map<String, Integer> pool,
            Map<String, RawNeed> rawAcc,
            Map<String, RawNeed> missAcc,
            List<CraftStep> steps,
            List<TreeNode> treeOut,
            Set<String> visiting,
            int depth) {
        if (craftTimes <= 0 || depth > MAX_DEPTH) {
            return false;
        }
        List<ItemStack> pattern = new ArrayList<>(recipe.slotOptions().size());
        Map<String, ItemStack> samplesByKey = new LinkedHashMap<>();
        Map<String, Integer> neededByKey = new LinkedHashMap<>();

        for (List<ItemStack> options : recipe.slotOptions()) {
            if (options == null || options.isEmpty()) {
                pattern.add(ItemStack.EMPTY);
                continue;
            }
            ItemStack chosen = pickBestOption(options, pool, visiting, depth);
            if (chosen == null || chosen.isEmpty()) {
                return false;
            }
            String key = ShopItemMatcher.toCacheKey(chosen);
            if (key.isEmpty()) {
                return false;
            }
            pattern.add(chosen.copyWithCount(1));
            samplesByKey.putIfAbsent(key, chosen.copyWithCount(1));
            neededByKey.merge(key, craftTimes, Integer::sum);
        }

        boolean allOk = true;
        for (Map.Entry<String, Integer> req : neededByKey.entrySet()) {
            String key = req.getKey();
            int need = req.getValue();
            ItemStack sample = samplesByKey.get(key);
            TreeNode childNode = satisfyIngredient(key, sample, need, pool, rawAcc, missAcc, steps, visiting, depth + 1);
            treeOut.add(childNode);
            if (childNode.isUnavailable()) {
                allOk = false;
            }
        }
        int perCraft = Math.max(1, recipe.output().getCount());
        steps.add(new CraftStep(recipe, pattern, craftTimes, craftTimes * perCraft));
        return allOk;
    }

    private TreeNode satisfyIngredient(
            String key,
            ItemStack sample,
            int need,
            Map<String, Integer> pool,
            Map<String, RawNeed> rawAcc,
            Map<String, RawNeed> missAcc,
            List<CraftStep> steps,
            Set<String> visiting,
            int depth) {
        int have = pool.getOrDefault(key, 0);
        int takeDirect = Math.min(have, need);
        if (takeDirect > 0) {
            pool.put(key, have - takeDirect);
            mergeNeed(rawAcc, key, sample, takeDirect);
        }
        int stillNeed = need - takeDirect;
        if (stillNeed <= 0) {
            return new TreeNode(key, sample.copyWithCount(1), need, need, takeDirect, 0, List.of());
        }
        if (depth <= MAX_DEPTH && !visiting.contains(key) && recipesByOutput.containsKey(key)) {
            visiting.add(key);
            TreeNode bestPartialNode = null;
            Map<String, Integer> bestSubPool = null;
            Map<String, RawNeed> bestSubRaw = null;
            Map<String, RawNeed> bestSubMiss = null;
            List<CraftStep> bestSubSteps = null;
            try {
                for (CraftRecipeDef sub : recipesByOutput.get(key)) {
                    Map<String, Integer> subPool = new HashMap<>(pool);
                    Map<String, RawNeed> subRaw = new LinkedHashMap<>();
                    Map<String, RawNeed> subMiss = new LinkedHashMap<>();
                    List<CraftStep> subSteps = new ArrayList<>();
                    List<TreeNode> subChildren = new ArrayList<>();
                    int perCraft = Math.max(1, sub.output().getCount());
                    int subTimes = (stillNeed + perCraft - 1) / perCraft;
                    int subProd = subTimes * perCraft;
                    boolean ok = resolveRecipe(sub, subTimes, subPool, subRaw, subMiss, subSteps, subChildren, visiting, depth);
                    TreeNode candidate = new TreeNode(
                            key,
                            sample.copyWithCount(1),
                            need,
                            takeDirect + subProd,
                            takeDirect,
                            0,
                            List.copyOf(subChildren));
                    if (ok) {
                        int surplus = subProd - stillNeed;
                        if (surplus > 0) {
                            subPool.merge(key, surplus, Integer::sum);
                        }
                        pool.clear();
                        pool.putAll(subPool);
                        for (RawNeed rn : subRaw.values()) {
                            mergeNeed(rawAcc, rn.cacheKey(), rn.sample(), rn.count());
                        }
                        steps.addAll(subSteps);
                        return candidate;
                    }
                    if (!subChildren.isEmpty()
                            && (bestPartialNode == null || subMiss.size() < bestSubMiss.size())) {
                        bestPartialNode = candidate;
                        bestSubPool = subPool;
                        bestSubRaw = subRaw;
                        bestSubMiss = subMiss;
                        bestSubSteps = subSteps;
                    }
                }
            } finally {
                visiting.remove(key);
            }
            if (bestPartialNode != null) {
                pool.clear();
                pool.putAll(bestSubPool);
                for (RawNeed rn : bestSubRaw.values()) {
                    mergeNeed(rawAcc, rn.cacheKey(), rn.sample(), rn.count());
                }
                for (RawNeed mn : bestSubMiss.values()) {
                    mergeNeed(missAcc, mn.cacheKey(), mn.sample(), mn.count());
                }
                steps.addAll(bestSubSteps);
                return bestPartialNode;
            }
        }
        mergeNeed(missAcc, key, sample, stillNeed);
        return new TreeNode(key, sample.copyWithCount(1), need, takeDirect, takeDirect, stillNeed, List.of());
    }

    @Nullable
    private ItemStack pickBestOption(
            List<ItemStack> options, Map<String, Integer> pool, Set<String> visiting, int depth) {
        ItemStack bestStock = null;
        int bestStockCount = 0;
        ItemStack bestCraftable = null;
        ItemStack fallback = null;
        for (ItemStack opt : options) {
            if (opt == null || opt.isEmpty()) {
                continue;
            }
            String key = ShopItemMatcher.toCacheKey(opt);
            if (key.isEmpty()) {
                continue;
            }
            if (fallback == null) {
                fallback = opt;
            }
            int have = pool.getOrDefault(key, 0);
            if (have > bestStockCount) {
                bestStockCount = have;
                bestStock = opt;
            }
            if (bestCraftable == null
                    && depth < MAX_DEPTH
                    && !visiting.contains(key)
                    && recipesByOutput.containsKey(key)) {
                bestCraftable = opt;
            }
        }
        if (bestStock != null) {
            return bestStock;
        }
        if (bestCraftable != null) {
            return bestCraftable;
        }
        return fallback;
    }

    private static void mergeNeed(Map<String, RawNeed> acc, String key, ItemStack sample, int add) {
        if (add <= 0) {
            return;
        }
        RawNeed prev = acc.get(key);
        if (prev == null) {
            acc.put(key, new RawNeed(key, sample.copyWithCount(1), add));
        } else {
            acc.put(key, new RawNeed(key, prev.sample(), prev.count() + add));
        }
    }

    private static List<CraftStep> mergeSteps(List<CraftStep> raw) {
        // 保持执行依赖顺序不变，仅合并相邻且完全相同的配方步骤以减少开关格次数
        List<CraftStep> out = new ArrayList<>(raw.size());
        for (CraftStep step : raw) {
            if (!out.isEmpty()) {
                CraftStep last = out.getLast();
                if (last.recipe() == step.recipe() && last.gridPattern().equals(step.gridPattern())) {
                    out.set(out.size() - 1, new CraftStep(
                            last.recipe(),
                            last.gridPattern(),
                            last.craftTimes() + step.craftTimes(),
                            last.expectedOutputs() + step.expectedOutputs()));
                    continue;
                }
            }
            out.add(step);
        }
        return out;
    }
}
