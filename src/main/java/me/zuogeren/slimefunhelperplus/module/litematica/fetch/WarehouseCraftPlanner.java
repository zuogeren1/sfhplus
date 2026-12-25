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
import net.minecraft.world.item.Items;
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
     * 按当前剩余库存规划空潜影盒补合方案（支持「箱子+潜影壳」「木板→箱子」「原木→木板→箱子」递归）。
     * 若需求盒数 {@code deficitBoxes} 无法全部补足，自动退化到可完整合成的最大盒数。
     */
    @Nullable
    public WarehouseCraftPlan planUpfrontShulkerBoxes(int deficitBoxes, Map<String, Integer> pool) {
        if (deficitBoxes <= 0 || pool == null || pool.isEmpty()) {
            return null;
        }
        ItemStack box = new ItemStack(Items.SHULKER_BOX);
        String boxKey = ShopItemMatcher.toCacheKey(box);
        if (boxKey.isEmpty() || !recipesByOutput.containsKey(boxKey)) {
            return null;
        }
        WarehouseCraftPlan full = plan(box, boxKey, deficitBoxes, pool);
        if (full != null && full.fullyCovered()) {
            return full;
        }
        if (deficitBoxes == 1) {
            return null;
        }
        int lo = 1;
        int hi = deficitBoxes - 1;
        int bestK = 0;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            Map<String, Integer> probe = new HashMap<>(pool);
            WarehouseCraftPlan candidate = plan(box, boxKey, mid, probe);
            if (candidate != null && candidate.fullyCovered()) {
                bestK = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        if (bestK <= 0) {
            return null;
        }
        WarehouseCraftPlan best = plan(box, boxKey, bestK, pool);
        return (best != null && best.fullyCovered()) ? best : null;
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
            Map<String, Integer> trialSurplus = new HashMap<>();
            Map<String, RawNeed> rawAcc = new LinkedHashMap<>();
            Map<String, RawNeed> missAcc = new LinkedHashMap<>();
            List<CraftStep> steps = new ArrayList<>();
            List<TreeNode> treeChildren = new ArrayList<>();
            Set<String> visiting = new HashSet<>();
            visiting.add(targetKey);
            int perCraft = Math.max(1, recipe.output().getCount());
            int times = (amount + perCraft - 1) / perCraft;
            int produced = times * perCraft;
            boolean ok = resolveRecipe(
                    recipe, times, trialPool, trialSurplus, rawAcc, missAcc, steps, treeChildren, visiting, 0);
            if (ok) {
                // 不把单行目标产物的余量写回共享仓库池，保证各行计划相互独立、重排或取消勾选时不产生悬空依赖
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
            Map<String, Integer> surplusPool,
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
            ItemStack chosen = pickBestOption(options, pool, surplusPool, visiting, depth);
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
            TreeNode childNode = satisfyIngredient(
                    key, sample, need, pool, surplusPool, rawAcc, missAcc, steps, visiting, depth + 1);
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
            Map<String, Integer> surplusPool,
            Map<String, RawNeed> rawAcc,
            Map<String, RawNeed> missAcc,
            List<CraftStep> steps,
            Set<String> visiting,
            int depth) {
        // 先复用本方案内先前步骤已经合成出来的副产物余量，不计入仓库取货需求
        int haveSurplus = surplusPool.getOrDefault(key, 0);
        int takeSurplus = Math.min(haveSurplus, need);
        if (takeSurplus > 0) {
            surplusPool.put(key, haveSurplus - takeSurplus);
        }
        int afterSurplus = need - takeSurplus;
        int haveWarehouse = pool.getOrDefault(key, 0);
        int takeDirect = Math.min(haveWarehouse, afterSurplus);
        if (takeDirect > 0) {
            pool.put(key, haveWarehouse - takeDirect);
            mergeNeed(rawAcc, key, sample, takeDirect);
        }
        int stillNeed = afterSurplus - takeDirect;
        if (stillNeed <= 0) {
            return new TreeNode(key, sample.copyWithCount(1), need, need, takeDirect, 0, List.of());
        }
        if (depth <= MAX_DEPTH && !visiting.contains(key) && recipesByOutput.containsKey(key)) {
            visiting.add(key);
            TreeNode bestPartialNode = null;
            Map<String, Integer> bestSubPool = null;
            Map<String, Integer> bestSubSurplus = null;
            Map<String, RawNeed> bestSubRaw = null;
            Map<String, RawNeed> bestSubMiss = null;
            List<CraftStep> bestSubSteps = null;
            try {
                for (CraftRecipeDef sub : recipesByOutput.get(key)) {
                    Map<String, Integer> subPool = new HashMap<>(pool);
                    Map<String, Integer> subSurplus = new HashMap<>(surplusPool);
                    Map<String, RawNeed> subRaw = new LinkedHashMap<>();
                    Map<String, RawNeed> subMiss = new LinkedHashMap<>();
                    List<CraftStep> subSteps = new ArrayList<>();
                    List<TreeNode> subChildren = new ArrayList<>();
                    int perCraft = Math.max(1, sub.output().getCount());
                    int subTimes = (stillNeed + perCraft - 1) / perCraft;
                    int subProd = subTimes * perCraft;
                    boolean ok = resolveRecipe(
                            sub, subTimes, subPool, subSurplus, subRaw, subMiss, subSteps, subChildren, visiting, depth);
                    TreeNode candidate = new TreeNode(
                            key,
                            sample.copyWithCount(1),
                            need,
                            takeSurplus + takeDirect + subProd,
                            takeDirect,
                            0,
                            List.copyOf(subChildren));
                    if (ok) {
                        int surplus = subProd - stillNeed;
                        if (surplus > 0) {
                            subSurplus.merge(key, surplus, Integer::sum);
                        }
                        pool.clear();
                        pool.putAll(subPool);
                        surplusPool.clear();
                        surplusPool.putAll(subSurplus);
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
                        bestSubSurplus = subSurplus;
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
                surplusPool.clear();
                surplusPool.putAll(bestSubSurplus);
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
        return new TreeNode(
                key, sample.copyWithCount(1), need, takeSurplus + takeDirect, takeDirect, stillNeed, List.of());
    }

    @Nullable
    private ItemStack pickBestOption(
            List<ItemStack> options,
            Map<String, Integer> pool,
            Map<String, Integer> surplusPool,
            Set<String> visiting,
            int depth) {
        ItemStack bestStock = null;
        int bestStockCount = 0;
        ItemStack bestCraftable = null;
        int bestCraftScore = -1;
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
            int have = pool.getOrDefault(key, 0) + surplusPool.getOrDefault(key, 0);
            if (have > bestStockCount) {
                bestStockCount = have;
                bestStock = opt;
            }
            if (depth < MAX_DEPTH && !visiting.contains(key) && recipesByOutput.containsKey(key)) {
                int score = scoreImmediateCraftability(key, pool, surplusPool);
                if (bestCraftable == null || score > bestCraftScore) {
                    bestCraftScore = score;
                    bestCraftable = opt;
                }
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

    /** 评估标签候选项能否直接用当前库存合成（例如仅有丛林原木时优先选丛林木板而非橡木木板）。 */
    private int scoreImmediateCraftability(
            String outputKey, Map<String, Integer> pool, Map<String, Integer> surplusPool) {
        List<CraftRecipeDef> recipes = recipesByOutput.get(outputKey);
        if (recipes == null || recipes.isEmpty()) {
            return 0;
        }
        int best = 0;
        for (CraftRecipeDef def : recipes) {
            int recipeMin = Integer.MAX_VALUE;
            boolean hasAnySlot = false;
            for (List<ItemStack> slotOpts : def.slotOptions()) {
                if (slotOpts == null || slotOpts.isEmpty()) {
                    continue;
                }
                hasAnySlot = true;
                int slotBest = 0;
                for (ItemStack opt : slotOpts) {
                    if (opt == null || opt.isEmpty()) {
                        continue;
                    }
                    String optKey = ShopItemMatcher.toCacheKey(opt);
                    if (optKey.isEmpty()) {
                        continue;
                    }
                    int have = pool.getOrDefault(optKey, 0) + surplusPool.getOrDefault(optKey, 0);
                    if (have > slotBest) {
                        slotBest = have;
                    }
                }
                if (slotBest <= 0) {
                    recipeMin = 0;
                    break;
                }
                if (slotBest < recipeMin) {
                    recipeMin = slotBest;
                }
            }
            if (hasAnySlot && recipeMin != Integer.MAX_VALUE && recipeMin > best) {
                best = recipeMin;
            }
        }
        return best;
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
