package me.zuogeren.slimefunhelperplus.module.litematica.fetch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.craft.CraftRecipeDef;
import me.zuogeren.slimefunhelperplus.util.craft.CraftStep;
import me.zuogeren.slimefunhelperplus.util.craft.CraftingRecipeIndex;
import net.minecraft.client.Minecraft;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

/**
 * 基于仓库白名单库存快照与原版物品标签（{@link TagKey}）系统的递归合成规划器（最多展开 4 层）。
 *
 * <p>支持同标签多品种混用（按批拆分并按需生成混合余数步）、跳过同标签自耗转换与零库存可逆拆合死胡同，
 * 产出的 {@link CraftStep} 与通用 {@link me.zuogeren.slimefunhelperplus.util.craft.AutoCrafter} 完全兼容。
 */
public final class WarehouseCraftPlanner {
    private static final int MAX_DEPTH = 4;

    public record RawNeed(
            String cacheKey, ItemStack sample, int count, @Nullable String displayName) {
        public RawNeed(String cacheKey, ItemStack sample, int count) {
            this(cacheKey, sample, count, null);
        }

        public String resolvedLabel() {
            if (displayName != null && !displayName.isEmpty()) {
                return displayName;
            }
            return ItemMatchUtils.displayLabel(sample);
        }
    }

    public record TreeNode(
            String cacheKey,
            ItemStack sample,
            int requiredCount,
            int producedCount,
            int takenFromWarehouse,
            int missingCount,
            List<TreeNode> children,
            @Nullable String displayName) {
        public TreeNode(
                String cacheKey,
                ItemStack sample,
                int requiredCount,
                int producedCount,
                int takenFromWarehouse,
                int missingCount,
                List<TreeNode> children) {
            this(
                    cacheKey,
                    sample,
                    requiredCount,
                    producedCount,
                    takenFromWarehouse,
                    missingCount,
                    children,
                    null);
        }

        public String resolvedLabel() {
            if (displayName != null && !displayName.isEmpty()) {
                return displayName;
            }
            return ItemMatchUtils.displayLabel(sample);
        }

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
                sb.append(need.resolvedLabel()).append("×").append(need.count());
                shown++;
            }
            return sb.toString();
        }
    }

    private record SlotGroup(
            int orderIndex,
            List<Integer> slotIndices,
            @Nullable TagKey<Item> tag,
            List<ItemStack> options,
            Set<String> optionKeys) {
        boolean isFlexible() {
            return tag != null || options.size() > 1;
        }
    }

    private record GroupSatisfaction(
            Map<String, Integer> allocatedCounts,
            Map<String, ItemStack> samplesByKey,
            List<TreeNode> treeNodes,
            boolean satisfied) {}

    private record CraftAttempt(
            int usedCount,
            int producedCount,
            Map<String, Integer> pool,
            Map<String, Integer> surplusPool,
            Map<String, RawNeed> rawAcc,
            List<CraftStep> steps,
            List<TreeNode> children) {}

    @Nullable
    private final Minecraft mc;
    private final Map<String, List<CraftRecipeDef>> recipesByOutput = new HashMap<>();

    public WarehouseCraftPlanner(Minecraft mc) {
        this.mc = mc;
        List<CraftRecipeDef> recipes = CraftingRecipeIndex.collectCraftingRecipes(mc);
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
     * 按当前剩余库存规划空潜影盒补合方案（支持「箱子+潜影壳」「多品种木板混用→箱子」「原木→木板→箱子」递归）。
     * 若需求盒数 {@code deficitBoxes} 无法全部补足，自动退化到可完整合成的最大盒数。
     */
    @Nullable
    public WarehouseCraftPlan planUpfrontShulkerBoxes(int deficitBoxes, Map<String, Integer> pool) {
        if (deficitBoxes <= 0 || pool == null || pool.isEmpty()) {
            return null;
        }
        ItemStack box = new ItemStack(Items.SHULKER_BOX);
        String boxKey = ItemMatchUtils.toCacheKey(box);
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
            if (shouldSkipReversibleRecipe(recipe, targetKey, pool, Map.of(), Set.of(targetKey), 0)) {
                continue;
            }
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
            WarehouseCraftPlan partial = new WarehouseCraftPlan(
                    targetSample.copyWithCount(1),
                    amount,
                    produced,
                    false,
                    List.copyOf(rawAcc.values()),
                    List.copyOf(missAcc.values()),
                    List.of(),
                    List.copyOf(treeChildren));
            if (bestPartial == null || isBetterPartialPlan(partial, bestPartial)) {
                bestPartial = partial;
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
        List<SlotGroup> groups = buildSlotGroups(recipe);
        if (groups.isEmpty()) {
            return false;
        }

        // 先满足无替代选项的刚性单品槽位，再满足带标签/多候选的弹性槽位，避免弹性槽抢占刚性单品库存
        List<SlotGroup> orderedForResolution = new ArrayList<>(groups);
        orderedForResolution.sort(Comparator.comparing(SlotGroup::isFlexible)
                .thenComparingInt(SlotGroup::orderIndex));

        GroupSatisfaction[] resultsByOrder = new GroupSatisfaction[groups.size()];
        boolean allOk = true;
        for (SlotGroup group : orderedForResolution) {
            int totalNeed = craftTimes * group.slotIndices().size();
            GroupSatisfaction sat = group.isFlexible()
                    ? satisfyFlexibleGroup(
                            group, totalNeed, pool, surplusPool, rawAcc, missAcc, steps, visiting, depth + 1)
                    : satisfyExactGroup(
                            group, totalNeed, pool, surplusPool, rawAcc, missAcc, steps, visiting, depth + 1);
            resultsByOrder[group.orderIndex()] = sat;
            if (!sat.satisfied()) {
                allOk = false;
            }
        }

        for (GroupSatisfaction sat : resultsByOrder) {
            if (sat != null) {
                treeOut.addAll(sat.treeNodes());
            }
        }
        if (allOk) {
            buildCraftSteps(recipe, groups, resultsByOrder, craftTimes, steps);
        }
        return allOk;
    }

    private List<SlotGroup> buildSlotGroups(CraftRecipeDef recipe) {
        List<List<ItemStack>> slotOptions = recipe.slotOptions();
        Map<String, List<Integer>> indicesBySig = new LinkedHashMap<>();
        Map<String, TagKey<Item>> tagBySig = new HashMap<>();
        Map<String, List<ItemStack>> optionsBySig = new HashMap<>();
        Map<String, Set<String>> optionKeysBySig = new HashMap<>();

        for (int i = 0; i < slotOptions.size(); i++) {
            List<ItemStack> rawOpts = slotOptions.get(i);
            TagKey<Item> tag = recipe.slotTag(i);
            if ((rawOpts == null || rawOpts.isEmpty()) && tag == null) {
                continue;
            }
            List<ItemStack> normalized = normalizeSlotOptions(rawOpts, tag);
            if (normalized.isEmpty()) {
                return List.of();
            }
            Set<String> optKeys = new HashSet<>(normalized.size() * 2);
            List<String> keyOrder = new ArrayList<>(normalized.size());
            for (ItemStack opt : normalized) {
                String k = ItemMatchUtils.toCacheKey(opt);
                if (!k.isEmpty() && optKeys.add(k)) {
                    keyOrder.add(k);
                }
            }
            if (optKeys.isEmpty()) {
                return List.of();
            }
            TagKey<Item> effectiveTag = normalized.size() > 1 ? tag : null;
            String sig;
            if (effectiveTag != null) {
                sig = ItemMatchUtils.toTagCacheKey(effectiveTag);
            } else if (keyOrder.size() == 1) {
                sig = "item:" + keyOrder.getFirst();
            } else {
                List<String> sorted = new ArrayList<>(keyOrder);
                Collections.sort(sorted);
                sig = "opts:" + String.join("|", sorted);
            }
            indicesBySig.computeIfAbsent(sig, k -> new ArrayList<>()).add(i);
            tagBySig.putIfAbsent(sig, effectiveTag);
            optionsBySig.putIfAbsent(sig, normalized);
            optionKeysBySig.putIfAbsent(sig, optKeys);
        }

        List<SlotGroup> groups = new ArrayList<>(indicesBySig.size());
        int order = 0;
        for (Map.Entry<String, List<Integer>> e : indicesBySig.entrySet()) {
            String sig = e.getKey();
            groups.add(new SlotGroup(
                    order++,
                    List.copyOf(e.getValue()),
                    tagBySig.get(sig),
                    optionsBySig.get(sig),
                    optionKeysBySig.get(sig)));
        }
        return groups;
    }

    private List<ItemStack> normalizeSlotOptions(
            @Nullable List<ItemStack> rawOpts, @Nullable TagKey<Item> tag) {
        List<ItemStack> source = rawOpts;
        if ((source == null || source.isEmpty()) && tag != null) {
            source = ItemMatchUtils.resolveTagItems(mc, tag);
        }
        if (source == null || source.isEmpty()) {
            return List.of();
        }
        Map<String, ItemStack> dedup = new LinkedHashMap<>();
        for (ItemStack opt : source) {
            if (opt == null || opt.isEmpty()) {
                continue;
            }
            if (tag != null && !ItemMatchUtils.matchesTag(opt, tag)) {
                continue;
            }
            String key = ItemMatchUtils.toCacheKey(opt);
            if (!key.isEmpty()) {
                dedup.putIfAbsent(key, opt.copyWithCount(1));
            }
        }
        // 若客户端标签同步滞后导致过滤后为空，回退到配方原始候选项，避免误判无配方
        if (dedup.isEmpty()) {
            for (ItemStack opt : source) {
                if (opt == null || opt.isEmpty()) {
                    continue;
                }
                String key = ItemMatchUtils.toCacheKey(opt);
                if (!key.isEmpty()) {
                    dedup.putIfAbsent(key, opt.copyWithCount(1));
                }
            }
        }
        return List.copyOf(dedup.values());
    }

    private GroupSatisfaction satisfyExactGroup(
            SlotGroup group,
            int totalNeed,
            Map<String, Integer> pool,
            Map<String, Integer> surplusPool,
            Map<String, RawNeed> rawAcc,
            Map<String, RawNeed> missAcc,
            List<CraftStep> steps,
            Set<String> visiting,
            int depth) {
        ItemStack sample = group.options().getFirst();
        String key = ItemMatchUtils.toCacheKey(sample);
        TreeNode node = satisfyIngredient(
                key, sample, totalNeed, pool, surplusPool, rawAcc, missAcc, steps, visiting, depth);
        if (node.isUnavailable()) {
            return new GroupSatisfaction(Map.of(), Map.of(), List.of(node), false);
        }
        return new GroupSatisfaction(
                Map.of(key, totalNeed),
                Map.of(key, sample.copyWithCount(1)),
                List.of(node),
                true);
    }

    private GroupSatisfaction satisfyFlexibleGroup(
            SlotGroup group,
            int totalNeed,
            Map<String, Integer> pool,
            Map<String, Integer> surplusPool,
            Map<String, RawNeed> rawAcc,
            Map<String, RawNeed> missAcc,
            List<CraftStep> steps,
            Set<String> visiting,
            int depth) {
        int remaining = totalNeed;
        Map<String, Integer> allocated = new LinkedHashMap<>();
        Map<String, ItemStack> samplesByKey = new HashMap<>();
        Map<String, TreeNode> variantNodes = new LinkedHashMap<>();

        // 阶段 1：优先使用同一标签/候选组内已有的全部现货（副产物余量 + 仓库库存），库存多的排前面以减少拆步
        record DirectVariant(String key, ItemStack sample, int have) {}
        List<DirectVariant> directList = new ArrayList<>();
        for (ItemStack opt : group.options()) {
            String key = ItemMatchUtils.toCacheKey(opt);
            if (key.isEmpty()) {
                continue;
            }
            int have = surplusPool.getOrDefault(key, 0) + pool.getOrDefault(key, 0);
            if (have > 0) {
                directList.add(new DirectVariant(key, opt.copyWithCount(1), have));
            }
        }
        directList.sort(Comparator.comparingInt(DirectVariant::have).reversed());

        for (DirectVariant dv : directList) {
            if (remaining <= 0) {
                break;
            }
            int haveSurplus = surplusPool.getOrDefault(dv.key(), 0);
            int takeSurplus = Math.min(haveSurplus, remaining);
            if (takeSurplus > 0) {
                surplusPool.put(dv.key(), haveSurplus - takeSurplus);
            }
            int afterSurplus = remaining - takeSurplus;
            int haveWarehouse = pool.getOrDefault(dv.key(), 0);
            int takeDirect = Math.min(haveWarehouse, afterSurplus);
            if (takeDirect > 0) {
                pool.put(dv.key(), haveWarehouse - takeDirect);
                mergeNeed(rawAcc, dv.key(), dv.sample(), takeDirect, null);
            }
            int taken = takeSurplus + takeDirect;
            if (taken > 0) {
                allocated.merge(dv.key(), taken, Integer::sum);
                samplesByKey.putIfAbsent(dv.key(), dv.sample());
                variantNodes.put(
                        dv.key(),
                        new TreeNode(dv.key(), dv.sample(), taken, taken, takeDirect, 0, List.of()));
                remaining -= taken;
            }
        }

        // 阶段 2：现货不足时，遍历标签内所有上游有原料可合成的品种并支持多品种接力补足
        if (remaining > 0 && depth <= MAX_DEPTH) {
            record CraftVariant(String key, ItemStack sample, int estimate, boolean alreadyUsed) {}
            List<CraftVariant> craftable = new ArrayList<>();
            for (ItemStack opt : group.options()) {
                String key = ItemMatchUtils.toCacheKey(opt);
                if (key.isEmpty() || visiting.contains(key) || !recipesByOutput.containsKey(key)) {
                    continue;
                }
                int est = estimateVariantCraftYield(key, group, pool, surplusPool, visiting, depth);
                if (est > 0) {
                    craftable.add(new CraftVariant(
                            key, opt.copyWithCount(1), est, allocated.containsKey(key)));
                }
            }
            craftable.sort(Comparator.comparingInt(CraftVariant::estimate)
                    .reversed()
                    .thenComparing(CraftVariant::alreadyUsed, Comparator.reverseOrder()));

            for (CraftVariant cv : craftable) {
                if (remaining <= 0) {
                    break;
                }
                CraftAttempt attempt = craftVariantUpTo(
                        cv.sample(), cv.key(), group, remaining, pool, surplusPool, visiting, depth);
                if (attempt == null || attempt.usedCount() <= 0) {
                    continue;
                }
                pool.clear();
                pool.putAll(attempt.pool());
                surplusPool.clear();
                surplusPool.putAll(attempt.surplusPool());
                for (RawNeed rn : attempt.rawAcc().values()) {
                    mergeNeed(rawAcc, rn.cacheKey(), rn.sample(), rn.count(), rn.displayName());
                }
                steps.addAll(attempt.steps());
                allocated.merge(cv.key(), attempt.usedCount(), Integer::sum);
                samplesByKey.putIfAbsent(cv.key(), cv.sample());

                TreeNode prev = variantNodes.get(cv.key());
                if (prev != null) {
                    variantNodes.put(
                            cv.key(),
                            new TreeNode(
                                    cv.key(),
                                    cv.sample(),
                                    prev.requiredCount() + attempt.usedCount(),
                                    prev.producedCount() + attempt.producedCount(),
                                    prev.takenFromWarehouse(),
                                    0,
                                    attempt.children()));
                } else {
                    variantNodes.put(
                            cv.key(),
                            new TreeNode(
                                    cv.key(),
                                    cv.sample(),
                                    attempt.usedCount(),
                                    attempt.producedCount(),
                                    0,
                                    0,
                                    attempt.children()));
                }
                remaining -= attempt.usedCount();
            }
        }

        List<TreeNode> nodesOut = new ArrayList<>(variantNodes.values());
        if (remaining <= 0) {
            return new GroupSatisfaction(allocated, samplesByKey, List.copyOf(nodesOut), true);
        }

        // 阶段 3：仍缺料时直接以原版标签（或最基础原料）报缺，绝不绕道去展开无原料的二次转换配方（如原木→木头→木板）
        ItemStack canonical = pickCanonicalSample(group.options());
        String missKey;
        String missLabel;
        if (group.tag() != null) {
            missKey = ItemMatchUtils.toTagCacheKey(group.tag());
            missLabel = ItemMatchUtils.displayTagLabel(group.tag(), canonical, group.options().size());
        } else {
            missKey = ItemMatchUtils.toCacheKey(canonical);
            missLabel = ItemMatchUtils.displayLabel(canonical);
        }
        mergeNeed(missAcc, missKey, canonical, remaining, missLabel);
        nodesOut.add(new TreeNode(
                missKey,
                canonical.copyWithCount(1),
                remaining,
                0,
                0,
                remaining,
                List.of(),
                missLabel));
        return new GroupSatisfaction(allocated, samplesByKey, List.copyOf(nodesOut), false);
    }

    @Nullable
    private CraftAttempt craftVariantUpTo(
            ItemStack sample,
            String key,
            SlotGroup parentGroup,
            int maxNeed,
            Map<String, Integer> pool,
            Map<String, Integer> surplusPool,
            Set<String> visiting,
            int depth) {
        if (maxNeed <= 0 || depth > MAX_DEPTH || visiting.contains(key)) {
            return null;
        }
        List<CraftRecipeDef> recipes = recipesByOutput.get(key);
        if (recipes == null || recipes.isEmpty()) {
            return null;
        }
        visiting.add(key);
        try {
            CraftAttempt bestPartial = null;
            for (CraftRecipeDef sub : recipes) {
                if (isRedundantForGroup(sub, parentGroup)) {
                    continue;
                }
                if (shouldSkipReversibleRecipe(sub, key, pool, surplusPool, visiting, depth)) {
                    continue;
                }
                int perCraft = Math.max(1, sub.output().getCount());
                int fullTimes = (maxNeed + perCraft - 1) / perCraft;
                CraftAttempt full = trySingleSubRecipe(
                        sub, key, fullTimes, maxNeed, pool, surplusPool, visiting, depth);
                if (full != null) {
                    return full;
                }
                if (fullTimes <= 1) {
                    continue;
                }
                int lo = 1;
                int hi = fullTimes - 1;
                CraftAttempt bestForSub = null;
                while (lo <= hi) {
                    int mid = (lo + hi) >>> 1;
                    CraftAttempt probe = trySingleSubRecipe(
                            sub, key, mid, maxNeed, pool, surplusPool, visiting, depth);
                    if (probe != null) {
                        bestForSub = probe;
                        lo = mid + 1;
                    } else {
                        hi = mid - 1;
                    }
                }
                if (bestForSub != null
                        && (bestPartial == null || bestForSub.usedCount() > bestPartial.usedCount())) {
                    bestPartial = bestForSub;
                }
            }
            return bestPartial;
        } finally {
            visiting.remove(key);
        }
    }

    @Nullable
    private CraftAttempt trySingleSubRecipe(
            CraftRecipeDef sub,
            String outputKey,
            int craftTimes,
            int maxNeed,
            Map<String, Integer> pool,
            Map<String, Integer> surplusPool,
            Set<String> visiting,
            int depth) {
        Map<String, Integer> subPool = new HashMap<>(pool);
        Map<String, Integer> subSurplus = new HashMap<>(surplusPool);
        Map<String, RawNeed> subRaw = new LinkedHashMap<>();
        Map<String, RawNeed> subMiss = new LinkedHashMap<>();
        List<CraftStep> subSteps = new ArrayList<>();
        List<TreeNode> subChildren = new ArrayList<>();
        boolean ok = resolveRecipe(
                sub, craftTimes, subPool, subSurplus, subRaw, subMiss, subSteps, subChildren, visiting, depth);
        if (!ok) {
            return null;
        }
        int perCraft = Math.max(1, sub.output().getCount());
        int produced = craftTimes * perCraft;
        int used = Math.min(maxNeed, produced);
        int surplus = produced - used;
        if (surplus > 0) {
            subSurplus.merge(outputKey, surplus, Integer::sum);
        }
        return new CraftAttempt(
                used, produced, subPool, subSurplus, subRaw, subSteps, List.copyOf(subChildren));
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
            mergeNeed(rawAcc, key, sample, takeDirect, null);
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
            try {
                for (CraftRecipeDef sub : recipesByOutput.get(key)) {
                    if (shouldSkipReversibleRecipe(sub, key, pool, surplusPool, visiting, depth)) {
                        continue;
                    }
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
                            mergeNeed(rawAcc, rn.cacheKey(), rn.sample(), rn.count(), rn.displayName());
                        }
                        steps.addAll(subSteps);
                        return candidate;
                    }
                    if (!subChildren.isEmpty()
                            && (bestPartialNode == null
                                    || isBetterPartialMaps(subRaw, subMiss, bestSubRaw, bestSubMiss))) {
                        bestPartialNode = candidate;
                        bestSubPool = subPool;
                        bestSubSurplus = subSurplus;
                        bestSubRaw = subRaw;
                        bestSubMiss = subMiss;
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
                    mergeNeed(rawAcc, rn.cacheKey(), rn.sample(), rn.count(), rn.displayName());
                }
                for (RawNeed mn : bestSubMiss.values()) {
                    mergeNeed(missAcc, mn.cacheKey(), mn.sample(), mn.count(), mn.displayName());
                }
                return bestPartialNode;
            }
        }
        mergeNeed(missAcc, key, sample, stillNeed, null);
        return new TreeNode(
                key, sample.copyWithCount(1), need, takeSurplus + takeDirect, takeDirect, stillNeed, List.of());
    }

    /**
     * 将各槽位组分配好的多品种数量打包为最少步数的合法 {@link CraftStep}：
     * 优先生成整批纯品种步骤，仅对无法整除单次槽位数的零头生成单次混合步骤。
     */
    private void buildCraftSteps(
            CraftRecipeDef recipe,
            List<SlotGroup> groups,
            GroupSatisfaction[] resultsByOrder,
            int craftTimes,
            List<CraftStep> stepsOut) {
        int gridSize = recipe.slotOptions().size();
        int perCraft = Math.max(1, recipe.output().getCount());

        @SuppressWarnings("unchecked")
        Map<String, Integer>[] remByGroup = new Map[groups.size()];
        for (int i = 0; i < groups.size(); i++) {
            remByGroup[i] = new LinkedHashMap<>(resultsByOrder[i].allocatedCounts());
        }

        int remCrafts = craftTimes;
        while (remCrafts > 0) {
            int maxHomoBatch = remCrafts;
            String[] homoKeys = new String[groups.size()];
            for (int i = 0; i < groups.size(); i++) {
                int slotsPerCraft = groups.get(i).slotIndices().size();
                String bestKey = null;
                int bestCount = 0;
                for (Map.Entry<String, Integer> e : remByGroup[i].entrySet()) {
                    if (e.getValue() > bestCount) {
                        bestCount = e.getValue();
                        bestKey = e.getKey();
                    }
                }
                int possible = slotsPerCraft <= 0 ? 0 : (bestCount / slotsPerCraft);
                if (bestKey == null || possible <= 0) {
                    maxHomoBatch = 0;
                    break;
                }
                homoKeys[i] = bestKey;
                if (possible < maxHomoBatch) {
                    maxHomoBatch = possible;
                }
            }

            if (maxHomoBatch > 0) {
                List<ItemStack> pattern = new ArrayList<>(Collections.nCopies(gridSize, ItemStack.EMPTY));
                for (int i = 0; i < groups.size(); i++) {
                    String key = homoKeys[i];
                    ItemStack sample = resultsByOrder[i].samplesByKey().get(key);
                    List<Integer> indices = groups.get(i).slotIndices();
                    for (int idx : indices) {
                        pattern.set(idx, sample.copyWithCount(1));
                    }
                    int used = maxHomoBatch * indices.size();
                    int left = remByGroup[i].getOrDefault(key, 0) - used;
                    if (left <= 0) {
                        remByGroup[i].remove(key);
                    } else {
                        remByGroup[i].put(key, left);
                    }
                }
                stepsOut.add(new CraftStep(recipe, List.copyOf(pattern), maxHomoBatch, maxHomoBatch * perCraft));
                remCrafts -= maxHomoBatch;
                continue;
            }

            List<ItemStack> pattern = new ArrayList<>(Collections.nCopies(gridSize, ItemStack.EMPTY));
            for (int i = 0; i < groups.size(); i++) {
                for (int idx : groups.get(i).slotIndices()) {
                    String pickedKey = pickLargestRemainingKey(remByGroup[i]);
                    if (pickedKey == null) {
                        return;
                    }
                    ItemStack sample = resultsByOrder[i].samplesByKey().get(pickedKey);
                    pattern.set(idx, sample.copyWithCount(1));
                    int left = remByGroup[i].getOrDefault(pickedKey, 0) - 1;
                    if (left <= 0) {
                        remByGroup[i].remove(pickedKey);
                    } else {
                        remByGroup[i].put(pickedKey, left);
                    }
                }
            }
            stepsOut.add(new CraftStep(recipe, List.copyOf(pattern), 1, perCraft));
            remCrafts -= 1;
        }
    }

    @Nullable
    private static String pickLargestRemainingKey(Map<String, Integer> rem) {
        String bestKey = null;
        int bestCount = 0;
        for (Map.Entry<String, Integer> e : rem.entrySet()) {
            if (e.getValue() > bestCount) {
                bestCount = e.getValue();
                bestKey = e.getKey();
            }
        }
        return bestKey;
    }

    /**
     * 判断某条子配方是否会在同一标签/候选组内绕圈或损耗转换（例如在 {@code #cherry_logs} 中把 4 樱花原木合为 3 樱花木，
     * 或在 {@code #wool} 中把白羊毛染色成红羊毛）。
     */
    private boolean isRedundantForGroup(CraftRecipeDef sub, SlotGroup parentGroup) {
        for (int i = 0; i < sub.slotOptions().size(); i++) {
            List<ItemStack> opts = sub.slotOptions().get(i);
            if (opts == null || opts.isEmpty()) {
                continue;
            }
            for (ItemStack opt : opts) {
                if (opt == null || opt.isEmpty()) {
                    continue;
                }
                if (parentGroup.tag() != null && ItemMatchUtils.matchesTag(opt, parentGroup.tag())) {
                    return true;
                }
                String k = ItemMatchUtils.toCacheKey(opt);
                if (!k.isEmpty() && parentGroup.optionKeys().contains(k)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 过滤无库存的可逆打包/拆包配方（如 {@code 铁块 ↔ 铁锭}、{@code 铁锭 ↔ 铁粒}）：
     * 当另一侧物品在仓库确有库存时允许自动拆合，零库存时直接跳过，避免缺料树展开出“缺铁块/缺铁粒”。
     */
    private boolean shouldSkipReversibleRecipe(
            CraftRecipeDef def,
            String outputKey,
            Map<String, Integer> pool,
            Map<String, Integer> surplusPool,
            Set<String> visiting,
            int depth) {
        String inputKey = singleConcreteIngredientKey(def);
        if (inputKey == null || inputKey.equals(outputKey)) {
            return false;
        }
        if (!hasSingleConcreteRecipeBack(inputKey, outputKey)) {
            return false;
        }
        if (pool.getOrDefault(inputKey, 0) + surplusPool.getOrDefault(inputKey, 0) > 0) {
            return false;
        }
        // 允许像「铁块 → 铁锭 → 铁粒」这类二层拆包（只要更上游有非环现货），否则跳过
        if (depth < MAX_DEPTH && !visiting.contains(inputKey)) {
            Set<String> checkVisiting = new HashSet<>(visiting);
            checkVisiting.add(outputKey);
            checkVisiting.add(inputKey);
            if (hasNonCyclicDirectStockUpstream(inputKey, pool, surplusPool, checkVisiting, depth + 1)) {
                return false;
            }
        }
        return true;
    }

    private boolean hasNonCyclicDirectStockUpstream(
            String key,
            Map<String, Integer> pool,
            Map<String, Integer> surplusPool,
            Set<String> visiting,
            int depth) {
        if (depth > MAX_DEPTH) {
            return false;
        }
        List<CraftRecipeDef> recipes = recipesByOutput.get(key);
        if (recipes == null) {
            return false;
        }
        for (CraftRecipeDef def : recipes) {
            String singleIn = singleConcreteIngredientKey(def);
            if (singleIn == null || visiting.contains(singleIn)) {
                continue;
            }
            if (pool.getOrDefault(singleIn, 0) + surplusPool.getOrDefault(singleIn, 0) > 0) {
                return true;
            }
            if (depth < MAX_DEPTH && hasSingleConcreteRecipeBack(singleIn, key)) {
                visiting.add(singleIn);
                boolean found = hasNonCyclicDirectStockUpstream(singleIn, pool, surplusPool, visiting, depth + 1);
                visiting.remove(singleIn);
                if (found) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nullable
    private static String singleConcreteIngredientKey(CraftRecipeDef def) {
        String onlyKey = null;
        for (int i = 0; i < def.slotOptions().size(); i++) {
            List<ItemStack> opts = def.slotOptions().get(i);
            if (opts == null || opts.isEmpty()) {
                continue;
            }
            if (def.slotTag(i) != null || opts.size() != 1) {
                return null;
            }
            String k = ItemMatchUtils.toCacheKey(opts.getFirst());
            if (k.isEmpty()) {
                return null;
            }
            if (onlyKey == null) {
                onlyKey = k;
            } else if (!onlyKey.equals(k)) {
                return null;
            }
        }
        return onlyKey;
    }

    private boolean hasSingleConcreteRecipeBack(String fromOutputKey, String expectedIngredientKey) {
        List<CraftRecipeDef> revList = recipesByOutput.get(fromOutputKey);
        if (revList == null || revList.isEmpty()) {
            return false;
        }
        for (CraftRecipeDef rev : revList) {
            if (expectedIngredientKey.equals(singleConcreteIngredientKey(rev))) {
                return true;
            }
        }
        return false;
    }

    /** 快速估算某标签候选项能从当前剩余仓库库存递归合成出的最大产量（用于过滤零库存品种与择优排序）。 */
    private int estimateVariantCraftYield(
            String key,
            SlotGroup parentGroup,
            Map<String, Integer> pool,
            Map<String, Integer> surplusPool,
            Set<String> visiting,
            int depth) {
        if (depth > MAX_DEPTH || visiting.contains(key) || (pool.isEmpty() && surplusPool.isEmpty())) {
            return 0;
        }
        List<CraftRecipeDef> recipes = recipesByOutput.get(key);
        if (recipes == null || recipes.isEmpty()) {
            return 0;
        }
        visiting.add(key);
        try {
            int bestYield = 0;
            for (CraftRecipeDef def : recipes) {
                if (isRedundantForGroup(def, parentGroup)) {
                    continue;
                }
                if (shouldSkipReversibleRecipe(def, key, pool, surplusPool, visiting, depth)) {
                    continue;
                }
                int est = estimateRecipeYield(def, pool, surplusPool, visiting, depth);
                if (est > bestYield) {
                    bestYield = est;
                }
            }
            return bestYield;
        } finally {
            visiting.remove(key);
        }
    }

    private int estimateRecipeYield(
            CraftRecipeDef def,
            Map<String, Integer> pool,
            Map<String, Integer> surplusPool,
            Set<String> visiting,
            int depth) {
        List<SlotGroup> groups = buildSlotGroups(def);
        if (groups.isEmpty()) {
            return 0;
        }
        int maxCrafts = Integer.MAX_VALUE;
        for (SlotGroup g : groups) {
            int slotsPerCraft = Math.max(1, g.slotIndices().size());
            long avail = 0L;
            for (ItemStack opt : g.options()) {
                String k = ItemMatchUtils.toCacheKey(opt);
                if (k.isEmpty()) {
                    continue;
                }
                avail += pool.getOrDefault(k, 0) + surplusPool.getOrDefault(k, 0);
                if (depth < MAX_DEPTH && !visiting.contains(k) && recipesByOutput.containsKey(k)) {
                    avail += estimateVariantCraftYield(k, g, pool, surplusPool, visiting, depth + 1);
                }
            }
            int crafts = (int) Math.min(Integer.MAX_VALUE, avail / slotsPerCraft);
            if (crafts <= 0) {
                return 0;
            }
            if (crafts < maxCrafts) {
                maxCrafts = crafts;
            }
        }
        if (maxCrafts == Integer.MAX_VALUE || maxCrafts <= 0) {
            return 0;
        }
        int perCraft = Math.max(1, def.output().getCount());
        long prod = (long) maxCrafts * perCraft;
        return (int) Math.min(Integer.MAX_VALUE, prod);
    }

    /** 为标签缺料节点挑选最具代表性的原版基础物品样例（优先无合成配方、非去皮变种）。 */
    private ItemStack pickCanonicalSample(List<ItemStack> options) {
        ItemStack best = options.getFirst();
        int bestRank = Integer.MAX_VALUE;
        for (ItemStack opt : options) {
            String key = ItemMatchUtils.toCacheKey(opt);
            boolean hasRecipe = !key.isEmpty() && recipesByOutput.containsKey(key);
            boolean stripped = key.contains("stripped_");
            int rank = (hasRecipe ? 2 : 0) + (stripped ? 1 : 0);
            if (rank < bestRank) {
                bestRank = rank;
                best = opt;
                if (rank == 0) {
                    break;
                }
            }
        }
        return best.copyWithCount(1);
    }

    private static boolean isBetterPartialPlan(WarehouseCraftPlan cand, WarehouseCraftPlan best) {
        long candMissTotal = sumNeeds(cand.missingNeeds());
        long bestMissTotal = sumNeeds(best.missingNeeds());
        long candRawTotal = sumNeeds(cand.rawNeeds());
        long bestRawTotal = sumNeeds(best.rawNeeds());
        if (candRawTotal > 0 && bestRawTotal == 0) {
            return true;
        }
        if (candRawTotal == 0 && bestRawTotal > 0) {
            return false;
        }
        if (candMissTotal != bestMissTotal) {
            return candMissTotal < bestMissTotal;
        }
        return cand.missingNeeds().size() < best.missingNeeds().size();
    }

    private static boolean isBetterPartialMaps(
            Map<String, RawNeed> candRaw,
            Map<String, RawNeed> candMiss,
            Map<String, RawNeed> bestRaw,
            Map<String, RawNeed> bestMiss) {
        long candRawTotal = sumNeeds(candRaw.values());
        long bestRawTotal = sumNeeds(bestRaw.values());
        if (candRawTotal > 0 && bestRawTotal == 0) {
            return true;
        }
        if (candRawTotal == 0 && bestRawTotal > 0) {
            return false;
        }
        long candMissTotal = sumNeeds(candMiss.values());
        long bestMissTotal = sumNeeds(bestMiss.values());
        if (candMissTotal != bestMissTotal) {
            return candMissTotal < bestMissTotal;
        }
        return candMiss.size() < bestMiss.size();
    }

    private static long sumNeeds(Iterable<RawNeed> needs) {
        long sum = 0L;
        for (RawNeed n : needs) {
            sum += Math.max(0, n.count());
        }
        return sum;
    }

    private static void mergeNeed(
            Map<String, RawNeed> acc,
            String key,
            ItemStack sample,
            int add,
            @Nullable String displayName) {
        if (add <= 0) {
            return;
        }
        RawNeed prev = acc.get(key);
        if (prev == null) {
            acc.put(key, new RawNeed(key, sample.copyWithCount(1), add, displayName));
        } else {
            acc.put(
                    key,
                    new RawNeed(
                            key,
                            prev.sample(),
                            prev.count() + add,
                            prev.displayName() != null ? prev.displayName() : displayName));
        }
    }

    private static List<CraftStep> mergeSteps(List<CraftStep> raw) {
        // 保持执行依赖顺序不变，仅合并相邻且配方与格子完全一致的步骤以减少开关格次数
        List<CraftStep> out = new ArrayList<>(raw.size());
        for (CraftStep step : raw) {
            if (!out.isEmpty()) {
                CraftStep last = out.getLast();
                if (last.recipe() == step.recipe() && sameGridPattern(last.gridPattern(), step.gridPattern())) {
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

    private static boolean sameGridPattern(List<ItemStack> a, List<ItemStack> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            ItemStack sa = a.get(i);
            ItemStack sb = b.get(i);
            boolean ea = sa == null || sa.isEmpty();
            boolean eb = sb == null || sb.isEmpty();
            if (ea != eb) {
                return false;
            }
            if (!ea && !ItemMatchUtils.sameItem(sa, sb)) {
                return false;
            }
        }
        return true;
    }
}
