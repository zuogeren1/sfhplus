package me.zuogeren.slimefunhelperplus.module.shophelper.craft;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerProfile;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopShulkerPacker;
import me.zuogeren.slimefunhelperplus.module.shophelper.SilentShopEngine;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipeIndex.CraftRecipeDef;
import net.minecraft.client.Minecraft;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

/**
 * 递归合成规划器（最多展开 4 层）：针对商店未直售但可合成的物品，
 * 优先采用商店单价最低的可购原料或子合成方案，按产出倍率向上取整并共享批内副产物余量。
 */
public final class ShopRecipePlanner {
    private static final int MAX_DEPTH = 4;

    public record RawNeed(
            String cacheKey,
            ItemStack sample,
            ShopServerProfile.CachedShopItem cached,
            int count) {}

    public record ReuseNeed(
            String cacheKey,
            ItemStack sample,
            int looseCount,
            int shulkerCount) {
        public int total() {
            return looseCount + shulkerCount;
        }
    }

    public record PlanNode(
            String cacheKey,
            ItemStack sample,
            @Nullable ShopServerProfile.CachedShopItem cached,
            int requiredCount,
            int producedCount,
            int reusedLooseCount,
            int reusedShulkerCount,
            double knownCost,
            boolean hasUnknownPrice,
            boolean fromShop,
            boolean unavailable,
            List<PlanNode> children) {
        public int reusedTotal() {
            return reusedLooseCount + reusedShulkerCount;
        }
    }

    public record MissingNeed(String cacheKey, ItemStack sample, int count) {}

    public record PartialCraftTree(
            ItemStack targetSample,
            int requestedAmount,
            int expectedProduced,
            List<PlanNode> treeChildren,
            List<RawNeed> buyableNeeds,
            List<ReuseNeed> reuseNeeds,
            List<MissingNeed> missingNeeds,
            double knownCost,
            boolean hasUnknownPrice) {}

    public record CraftStep(
            CraftRecipeDef recipe,
            List<ItemStack> gridPattern,
            int craftTimes,
            int expectedOutputs) {}

    public record CraftPlan(
            ItemStack targetSample,
            int requestedAmount,
            int expectedProduced,
            List<RawNeed> rawNeeds,
            List<ReuseNeed> reuseNeeds,
            List<CraftStep> steps,
            List<PlanNode> treeChildren,
            double knownCost,
            boolean hasUnknownPrice) {

        public String summaryText() {
            if (rawNeeds.isEmpty()) {
                return reuseNeeds.isEmpty() ? "无需额外买料" : "复用背包/潜影盒材料";
            }
            StringBuilder sb = new StringBuilder();
            int shown = 0;
            for (RawNeed need : rawNeeds) {
                if (shown > 0) {
                    sb.append(" + ");
                }
                if (shown >= 3) {
                    sb.append("等").append(rawNeeds.size()).append("种原料");
                    break;
                }
                String name = need.cached().displayName != null && !need.cached().displayName.isBlank()
                        ? need.cached().displayName
                        : ShopItemMatcher.displayLabel(need.sample());
                sb.append(name).append("×").append(need.count());
                shown++;
            }
            return sb.toString();
        }
    }

    public record BatchCraftOrder(ItemStack targetSample, int requestedAmount) {}

    private record CatalogEntry(ShopServerProfile.CachedShopItem cached, ItemStack sample) {}

    private record SlotSelection(ItemStack option, String key) {}

    private final ShopServerProfile profile;
    private final Map<String, List<CraftRecipeDef>> recipesByOutput = new HashMap<>();
    private final Map<String, CatalogEntry> buyableByKey = new HashMap<>();
    private final Map<Item, List<CatalogEntry>> buyableByItem = new HashMap<>();
    private final Map<String, Integer> deadDepthWithoutStock = new HashMap<>();

    public ShopRecipePlanner(ShopServerProfile profile, List<CraftRecipeDef> recipes) {
        this.profile = profile;
        if (profile != null && profile.catalog != null) {
            for (ShopServerProfile.CachedShopItem candidate : profile.catalog.values()) {
                if (candidate == null || isExplicitlyUnbuyable(candidate)) {
                    continue;
                }
                ItemStack sample = ShopItemMatcher.buildSampleFromCache(candidate);
                CatalogEntry entry = new CatalogEntry(candidate, sample);
                if (candidate.cacheKey != null && !candidate.cacheKey.isEmpty()) {
                    buyableByKey.putIfAbsent(candidate.cacheKey, entry);
                }
                if (!sample.isEmpty()) {
                    buyableByItem
                            .computeIfAbsent(sample.getItem(), k -> new ArrayList<>(1))
                            .add(entry);
                }
            }
        }
        if (recipes != null) {
            for (CraftRecipeDef def : recipes) {
                if (!def.outputCacheKey().isEmpty()) {
                    recipesByOutput
                            .computeIfAbsent(def.outputCacheKey(), k -> new ArrayList<>())
                            .add(def);
                }
            }
        }
    }

    @Nullable
    public static ShopServerProfile.CachedShopItem findBuyableInShop(
            ShopServerProfile profile, ItemStack stack) {
        if (profile == null || stack == null || stack.isEmpty()) {
            return null;
        }
        String key = ShopItemMatcher.toCacheKey(stack);
        ShopServerProfile.CachedShopItem direct = profile.catalog.get(key);
        if (direct != null && !isExplicitlyUnbuyable(direct)) {
            return direct;
        }
        String itemId = ShopItemMatcher.getItemId(stack);
        for (ShopServerProfile.CachedShopItem candidate : profile.catalog.values()) {
            if (candidate.itemId == null || !candidate.itemId.equalsIgnoreCase(itemId)) {
                continue;
            }
            if (isExplicitlyUnbuyable(candidate)) {
                continue;
            }
            ItemStack sample = ShopItemMatcher.buildSampleFromCache(candidate);
            if (!sample.isEmpty() && ShopItemMatcher.sameTradeItem(sample, stack)) {
                return candidate;
            }
        }
        return null;
    }

    @Nullable
    public ShopServerProfile.CachedShopItem findBuyable(ItemStack stack, String key) {
        CatalogEntry entry = findBuyableIndexed(stack, key);
        return entry != null ? entry.cached() : null;
    }

    @Nullable
    private CatalogEntry findBuyableIndexed(ItemStack stack, String key) {
        if (key != null && !key.isEmpty()) {
            CatalogEntry direct = buyableByKey.get(key);
            if (direct != null) {
                return direct;
            }
        }
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        List<CatalogEntry> sameItem = buyableByItem.get(stack.getItem());
        if (sameItem == null) {
            return null;
        }
        for (CatalogEntry entry : sameItem) {
            if (!entry.sample().isEmpty() && ShopItemMatcher.sameTradeItem(entry.sample(), stack)) {
                return entry;
            }
        }
        return null;
    }

    public static boolean isExplicitlyUnbuyable(ShopServerProfile.CachedShopItem cached) {
        if (cached.buyPrice >= 0.0D) {
            return false;
        }
        if (cached.loreLines == null || cached.loreLines.isEmpty()) {
            return false;
        }
        for (String line : cached.loreLines) {
            String clean = ShopItemMatcher.stripColor(line).toLowerCase(Locale.ROOT);
            if (clean.contains("禁止购买")
                    || clean.contains("不可购买")
                    || clean.contains("无法购买")
                    || clean.contains("cannot buy")
                    || clean.contains("not for sale")) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    public CraftPlan planSingle(ItemStack targetStack, int targetCount) {
        return planSingle(targetStack, targetCount, null, false);
    }

    @Nullable
    public CraftPlan planSingle(
            ItemStack targetStack,
            int targetCount,
            @Nullable ShopMaterialStock stock,
            boolean allowRootShulkerReuse) {
        if (targetStack == null || targetStack.isEmpty() || targetCount <= 0) {
            return null;
        }
        String key = ShopItemMatcher.toCacheKey(targetStack);
        ShopMaterialStock work = (stock == null || stock.isEmpty()) ? null : stock.copy();
        MutablePlan best = resolveRecursive(
                targetStack, key, targetCount, 0, new HashSet<>(), false, work, allowRootShulkerReuse);
        if (best == null) {
            return null;
        }
        if (stock != null && work != null) {
            stock.copyFrom(work);
        }
        return best.toPlan(targetStack, targetCount);
    }

    /**
     * 为「商店无售且无法完全买料合成」但本身存在合成配方的物品生成展示用合成树，
     * 同时拆解并标出上游可购买/可复用原料与不可购买原料；跳过纯反向拆块配方（如 1 矿块 -> 9 锭/粉）。
     * 本方法只读不修改传入的 {@code stock}。
     */
    @Nullable
    public PartialCraftTree planPartialTree(
            ItemStack targetStack, int targetCount, @Nullable ShopMaterialStock stock) {
        if (targetStack == null || targetStack.isEmpty() || targetCount <= 0) {
            return null;
        }
        String key = ShopItemMatcher.toCacheKey(targetStack);
        if (key.isEmpty()) {
            return null;
        }
        List<CraftRecipeDef> candidates = recipesByOutput.get(key);
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        ShopMaterialStock readOnlyStock = (stock == null || stock.isEmpty()) ? null : stock.copy();
        Set<String> visiting = new HashSet<>();
        visiting.add(key);
        PartialPlan best = null;
        for (CraftRecipeDef def : candidates) {
            if (isReverseUnpackRecipe(def, key)) {
                continue;
            }
            ShopMaterialStock candStock = readOnlyStock == null ? null : readOnlyStock.copy();
            PartialPlan cand = tryExpandPartialRecipe(def, targetCount, 0, visiting, candStock);
            if (cand != null && (best == null || cand.isBetterThan(best))) {
                best = cand;
            }
        }
        if (best == null || best.rootNode == null || best.rootNode.children().isEmpty()) {
            return null;
        }
        return best.toPartialTree(targetStack, targetCount);
    }

    /**
     * 判断是否为无意义的 1 格可逆拆解配方（例如 1 红石块 -> 9 红石、1 干草块 -> 9 小麦、1 蜜脾块 -> 4 蜜脾）：
     * 当单格原料本身存在仅由目标物品合成的反向配方时，对不可购基础材料展开它只会制造伪合成树。
     */
    private boolean isReverseUnpackRecipe(CraftRecipeDef def, String outputKey) {
        List<ItemStack> soleOptions = null;
        int nonEmptySlots = 0;
        for (List<ItemStack> opts : def.slotOptions()) {
            if (opts == null || opts.isEmpty()) {
                continue;
            }
            nonEmptySlots++;
            if (nonEmptySlots > 1) {
                return false;
            }
            soleOptions = opts;
        }
        if (nonEmptySlots != 1 || soleOptions == null || soleOptions.isEmpty()) {
            return false;
        }
        for (ItemStack opt : soleOptions) {
            String optKey = ShopItemMatcher.toCacheKey(opt);
            if (optKey.isEmpty() || !hasPurePackingRecipe(optKey, outputKey)) {
                return false;
            }
        }
        return true;
    }

    /** 是否存在把 {@code ingredientKey} 纯打包合成 {@code blockKey} 的配方（所有非空格都接受 {@code ingredientKey}）。 */
    private boolean hasPurePackingRecipe(String blockKey, String ingredientKey) {
        List<CraftRecipeDef> reverseDefs = recipesByOutput.get(blockKey);
        if (reverseDefs == null || reverseDefs.isEmpty()) {
            return false;
        }
        for (CraftRecipeDef rev : reverseDefs) {
            int nonEmpty = 0;
            boolean allAcceptIngredient = true;
            for (List<ItemStack> opts : rev.slotOptions()) {
                if (opts == null || opts.isEmpty()) {
                    continue;
                }
                nonEmpty++;
                boolean slotMatches = false;
                for (ItemStack o : opts) {
                    if (ingredientKey.equals(ShopItemMatcher.toCacheKey(o))) {
                        slotMatches = true;
                        break;
                    }
                }
                if (!slotMatches) {
                    allAcceptIngredient = false;
                    break;
                }
            }
            if (nonEmpty >= 2 && allAcceptIngredient) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private PartialPlan resolvePartialIngredient(
            ItemStack targetStack,
            String targetKey,
            int neededCount,
            int depth,
            Set<String> visiting,
            @Nullable ShopMaterialStock stock) {
        if (neededCount <= 0 || depth > MAX_DEPTH || !visiting.add(targetKey)) {
            return null;
        }
        try {
            ShopMaterialStock workStock = (stock == null || stock.isEmpty()) ? null : stock.copy();
            ShopMaterialStock.ConsumeResult reused = new ShopMaterialStock.ConsumeResult(0, 0);
            if (workStock != null) {
                reused = workStock.consume(targetStack, targetKey, neededCount, true, true);
            }
            int remaining = neededCount - reused.total();
            if (remaining <= 0) {
                if (stock != null && workStock != null) {
                    stock.copyFrom(workStock);
                }
                ItemStack sample = targetStack.copyWithCount(1);
                PartialPlan leaf = new PartialPlan();
                leaf.addReuse(targetKey, sample, reused.looseTaken(), reused.shulkerTaken());
                leaf.producedCount = neededCount;
                leaf.rootNode = new PlanNode(
                        targetKey,
                        sample,
                        null,
                        neededCount,
                        neededCount,
                        reused.looseTaken(),
                        reused.shulkerTaken(),
                        0.0D,
                        false,
                        false,
                        false,
                        List.of());
                return leaf;
            }

            // 优先尝试完全可购/可合成子方案
            ShopMaterialStock fullStock = (workStock == null || workStock.isEmpty()) ? null : workStock.copy();
            MutablePlan full = resolveAcquire(
                    targetStack, targetKey, remaining, depth, visiting, true, fullStock);
            if (full != null) {
                ShopMaterialStock commit = fullStock != null ? fullStock : workStock;
                if (stock != null && commit != null) {
                    stock.copyFrom(commit);
                }
                return PartialPlan.fromMutable(targetKey, targetStack, neededCount, reused, full);
            }

            // 尝试继续向下拆解复合中间件（仅在拆解后能发现至少一种可购/可复用原料时展开，避免无意义空壳层）
            PartialPlan bestPartial = null;
            ShopMaterialStock bestPartialStock = null;
            if (depth < MAX_DEPTH) {
                List<CraftRecipeDef> candidates = recipesByOutput.get(targetKey);
                if (candidates != null && !candidates.isEmpty()) {
                    for (CraftRecipeDef def : candidates) {
                        if (isReverseUnpackRecipe(def, targetKey)) {
                            continue;
                        }
                        ShopMaterialStock subStock =
                                (workStock == null || workStock.isEmpty()) ? null : workStock.copy();
                        PartialPlan sub = tryExpandPartialRecipe(def, remaining, depth, visiting, subStock);
                        if (sub != null && sub.hasAnyObtainable()) {
                            if (bestPartial == null || sub.isBetterThan(bestPartial)) {
                                bestPartial = sub;
                                bestPartialStock = subStock;
                            }
                        }
                    }
                }
            }
            if (bestPartial != null) {
                ShopMaterialStock commit = bestPartialStock != null ? bestPartialStock : workStock;
                if (stock != null && commit != null) {
                    stock.copyFrom(commit);
                }
                if (reused.total() <= 0) {
                    return bestPartial;
                }
                ItemStack sample = bestPartial.rootNode != null
                        ? bestPartial.rootNode.sample()
                        : targetStack.copyWithCount(1);
                PartialPlan merged = new PartialPlan();
                merged.addReuse(targetKey, sample, reused.looseTaken(), reused.shulkerTaken());
                merged.mergeFrom(bestPartial);
                merged.depthCost = bestPartial.depthCost;
                merged.producedCount = reused.total() + bestPartial.producedCount;
                PlanNode sr = bestPartial.rootNode;
                merged.rootNode = new PlanNode(
                        targetKey,
                        sample,
                        null,
                        neededCount,
                        merged.producedCount,
                        reused.looseTaken(),
                        reused.shulkerTaken(),
                        merged.knownCost,
                        merged.hasUnknownPrice,
                        false,
                        !merged.missing.isEmpty(),
                        sr != null ? sr.children() : List.of());
                return merged;
            }

            // 不可购买且无法进一步拆出可用原料：作为「不可购买」叶节点
            if (stock != null && workStock != null) {
                stock.copyFrom(workStock);
            }
            ItemStack sample = targetStack.copyWithCount(1);
            PartialPlan missingLeaf = new PartialPlan();
            if (reused.total() > 0) {
                missingLeaf.addReuse(targetKey, sample, reused.looseTaken(), reused.shulkerTaken());
            }
            missingLeaf.addMissing(targetKey, sample, remaining);
            missingLeaf.producedCount = neededCount;
            missingLeaf.rootNode = new PlanNode(
                    targetKey,
                    sample,
                    null,
                    neededCount,
                    neededCount,
                    reused.looseTaken(),
                    reused.shulkerTaken(),
                    0.0D,
                    false,
                    false,
                    true,
                    List.of());
            return missingLeaf;
        } finally {
            visiting.remove(targetKey);
        }
    }

    @Nullable
    private PartialPlan tryExpandPartialRecipe(
            CraftRecipeDef def,
            int neededCount,
            int depth,
            Set<String> visiting,
            @Nullable ShopMaterialStock stock) {
        int outPerCraft = Math.max(1, def.output().getCount());
        int craftTimes = (neededCount + outPerCraft - 1) / outPerCraft;

        Map<String, ItemStack> chosenSamples = new LinkedHashMap<>();
        Map<String, Integer> chosenSlotCounts = new LinkedHashMap<>();
        ShopMaterialStock effectiveStock = (stock == null || stock.isEmpty()) ? null : stock;
        ShopMaterialStock selectionStock = effectiveStock == null ? null : effectiveStock.copy();
        Map<List<ItemStack>, SlotSelection> slotMemo = new IdentityHashMap<>();

        for (List<ItemStack> options : def.slotOptions()) {
            if (options == null || options.isEmpty()) {
                continue;
            }
            if (selectionStock == null || selectionStock.isEmpty()) {
                SlotSelection memoized = slotMemo.get(options);
                if (memoized != null) {
                    chosenSamples.putIfAbsent(memoized.key(), memoized.option());
                    chosenSlotCounts.merge(memoized.key(), 1, Integer::sum);
                    continue;
                }
            }

            ItemStack bestOption = null;
            String bestKey = null;
            MutablePlan bestFull = null;
            ShopMaterialStock bestFullStock = null;

            for (ItemStack opt : options) {
                String optKey = ShopItemMatcher.toCacheKey(opt);
                if (optKey.isEmpty() || visiting.contains(optKey)) {
                    continue;
                }
                ShopMaterialStock optStock =
                        (selectionStock == null || selectionStock.isEmpty()) ? null : selectionStock.copy();
                MutablePlan sub = resolveRecursive(
                        opt, optKey, craftTimes, depth + 1, visiting, true, optStock, false);
                if (sub == null) {
                    continue;
                }
                if (bestFull == null || sub.isBetterThan(bestFull)) {
                    bestFull = sub;
                    bestOption = opt.copyWithCount(1);
                    bestKey = optKey;
                    bestFullStock = optStock;
                }
            }

            if (bestFull != null && bestOption != null && bestKey != null) {
                if (!bestFull.usedStock && (selectionStock == null || selectionStock.isEmpty())) {
                    slotMemo.put(options, new SlotSelection(bestOption, bestKey));
                }
                if (selectionStock != null && bestFullStock != null) {
                    selectionStock.copyFrom(bestFullStock);
                }
                chosenSamples.putIfAbsent(bestKey, bestOption);
                chosenSlotCounts.merge(bestKey, 1, Integer::sum);
                continue;
            }

            // 本格没有任何完全可购/可合成的选项：择优挑选部分可拆或首个非环选项（控制泛标签分支数）
            PartialPlan bestPartial = null;
            ShopMaterialStock bestPartialStock = null;
            int evaluated = 0;
            for (ItemStack opt : options) {
                String optKey = ShopItemMatcher.toCacheKey(opt);
                if (optKey.isEmpty() || visiting.contains(optKey)) {
                    continue;
                }
                if (evaluated >= 3 && (selectionStock == null || selectionStock.isEmpty())) {
                    break;
                }
                evaluated++;
                ShopMaterialStock optStock =
                        (selectionStock == null || selectionStock.isEmpty()) ? null : selectionStock.copy();
                PartialPlan sub = resolvePartialIngredient(
                        opt, optKey, craftTimes, depth + 1, visiting, optStock);
                if (sub == null) {
                    continue;
                }
                if (bestPartial == null || sub.isBetterThan(bestPartial)) {
                    bestPartial = sub;
                    bestOption = opt.copyWithCount(1);
                    bestKey = optKey;
                    bestPartialStock = optStock;
                }
            }
            if (bestPartial == null || bestOption == null || bestKey == null) {
                return null;
            }
            if (selectionStock == null || selectionStock.isEmpty()) {
                slotMemo.put(options, new SlotSelection(bestOption, bestKey));
            }
            if (selectionStock != null && bestPartialStock != null) {
                selectionStock.copyFrom(bestPartialStock);
            }
            chosenSamples.putIfAbsent(bestKey, bestOption);
            chosenSlotCounts.merge(bestKey, 1, Integer::sum);
        }

        if (chosenSlotCounts.isEmpty()) {
            return null;
        }

        PartialPlan combined = new PartialPlan();
        combined.producedCount = craftTimes * outPerCraft;
        combined.depthCost = 1;
        List<PlanNode> treeChildren = new ArrayList<>(chosenSlotCounts.size());
        ShopMaterialStock commitStock = effectiveStock == null ? null : effectiveStock.copy();

        for (Map.Entry<String, Integer> entry : chosenSlotCounts.entrySet()) {
            String ingKey = entry.getKey();
            int slotCount = entry.getValue();
            PartialPlan sub = resolvePartialIngredient(
                    chosenSamples.get(ingKey), ingKey, craftTimes * slotCount, depth + 1, visiting, commitStock);
            if (sub == null) {
                return null;
            }
            combined.mergeFrom(sub);
            if (sub.rootNode != null) {
                treeChildren.add(sub.rootNode);
            }
        }
        if (effectiveStock != null && commitStock != null) {
            effectiveStock.copyFrom(commitStock);
        }
        ItemStack outSample = def.output().copyWithCount(1);
        combined.rootNode = new PlanNode(
                def.outputCacheKey(),
                outSample,
                null,
                neededCount,
                combined.producedCount,
                0,
                0,
                combined.knownCost,
                combined.hasUnknownPrice,
                false,
                !combined.missing.isEmpty(),
                List.copyOf(treeChildren));
        return combined;
    }

    /**
     * 按当前剩余库存与商店原料规划「箱子 + 潜影壳」空潜影盒补合方案。
     * 若需求盒数 {@code deficitBoxes} 无法全部补足，自动退化到可合成的最大盒数。
     */
    @Nullable
    public CraftPlan planUpfrontShulkerBoxes(int deficitBoxes, @Nullable ShopMaterialStock stock) {
        if (deficitBoxes <= 0) {
            return null;
        }
        ItemStack box = new ItemStack(Items.SHULKER_BOX);
        CraftPlan full = planSingle(box, deficitBoxes, stock, false);
        if (full != null || deficitBoxes == 1) {
            return full;
        }
        int lo = 1;
        int hi = deficitBoxes - 1;
        int bestK = 0;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            ShopMaterialStock probe = (stock == null || stock.isEmpty()) ? null : stock.copy();
            if (planSingle(box, mid, probe, false) != null) {
                bestK = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        if (bestK <= 0) {
            return null;
        }
        return planSingle(box, bestK, stock, false);
    }

    /**
     * 裁剪前期备盒计划中的最终潜影盒成品合成次数：保留所有原料采购/取出与箱子中间合成，
     * 只预先合成最多 {@code maxFinalBoxCrafts} 个空潜影盒（其余保留箱子+潜影壳堆叠，打包时现用现合）。
     */
    public static CraftPlan trimShulkerBoxFinalSteps(CraftPlan plan, int maxFinalBoxCrafts) {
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
        return new CraftPlan(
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

    /** 构建 1 个「箱子 + 2 潜影壳 → 空潜影盒」的现场单步合成计划。 */
    public static CraftPlan buildSingleOnSpotShulkerPlan() {
        return buildSingleOnSpotShulkerPlan(null, List.of(), false);
    }

    /**
     * 按当前背包现有原料构建 1 个空潜影盒的现场合成计划：
     * 支持「箱子 + 潜影壳」、缺箱子时自动用「木板 / 原木 → 木板 → 箱子」，
     * 并在缺少工作台且木料富余时先在 2×2 背包合成工作台。
     */
    @Nullable
    public static CraftPlan buildSingleOnSpotShulkerPlan(
            @Nullable Minecraft mc, List<CraftRecipeDef> recipes, boolean needCraftingTable) {
        ItemStack box = new ItemStack(Items.SHULKER_BOX);
        ItemStack shell = new ItemStack(Items.SHULKER_SHELL);
        ItemStack chest = new ItemStack(Items.CHEST);
        String boxKey = ShopItemMatcher.toCacheKey(box);
        List<ItemStack> emptyOpt = List.of();
        List<ItemStack> shellOpt = List.of(shell);
        List<ItemStack> chestOpt = List.of(chest);
        List<List<ItemStack>> boxSlots = List.of(
                emptyOpt, shellOpt, emptyOpt, emptyOpt, chestOpt, emptyOpt, emptyOpt, shellOpt, emptyOpt);
        List<ItemStack> boxPattern = List.of(
                ItemStack.EMPTY,
                shell,
                ItemStack.EMPTY,
                ItemStack.EMPTY,
                chest,
                ItemStack.EMPTY,
                ItemStack.EMPTY,
                shell,
                ItemStack.EMPTY);
        CraftRecipeDef boxDef = new CraftRecipeDef(box, boxKey, false, boxSlots);
        CraftStep boxStep = new CraftStep(boxDef, boxPattern, 1, 1);

        if (mc == null || mc.player == null) {
            return new CraftPlan(box, 1, 1, List.of(), List.of(), List.of(boxStep), List.of(), 0.0D, false);
        }

        boolean needChest = ShopShulkerPacker.countChests(mc) < 1;
        int totalPlanksNeeded = (needChest ? 8 : 0) + (needCraftingTable ? 4 : 0);
        if (totalPlanksNeeded == 0) {
            return new CraftPlan(box, 1, 1, List.of(), List.of(), List.of(boxStep), List.of(), 0.0D, false);
        }

        List<CraftStep> steps = new ArrayList<>();
        // 统计背包内现有各种木板数量（支持混合木板或先由原木合成木板）
        Map<String, ItemStack> plankSamples = new LinkedHashMap<>();
        Map<String, Integer> plankCounts = new LinkedHashMap<>();
        int existingPlanks = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (!s.isEmpty() && s.is(ItemTags.PLANKS) && ShopItemMatcher.getSlimefunId(s) == null) {
                String k = ShopItemMatcher.toCacheKey(s);
                plankSamples.putIfAbsent(k, s.copyWithCount(1));
                plankCounts.merge(k, s.getCount(), Integer::sum);
                existingPlanks += s.getCount();
            }
        }

        if (existingPlanks < totalPlanksNeeded) {
            int deficitPlanks = totalPlanksNeeded - existingPlanks;
            Map<String, ItemStack> logSamples = new LinkedHashMap<>();
            Map<String, Integer> logCounts = new LinkedHashMap<>();
            for (int i = 0; i < 36; i++) {
                ItemStack s = mc.player.getInventory().getItem(i);
                if (!s.isEmpty() && s.is(ItemTags.LOGS) && ShopItemMatcher.getSlimefunId(s) == null) {
                    String k = ShopItemMatcher.toCacheKey(s);
                    logSamples.putIfAbsent(k, s.copyWithCount(1));
                    logCounts.merge(k, s.getCount(), Integer::sum);
                }
            }
            for (Map.Entry<String, Integer> logEntry : logCounts.entrySet()) {
                if (deficitPlanks <= 0) {
                    break;
                }
                String logKey = logEntry.getKey();
                ItemStack logSample = logSamples.get(logKey);
                int availLogs = logEntry.getValue();
                CraftRecipeDef logToPlanks = findLogToPlanksRecipe(recipes, logSample, logKey);
                if (logToPlanks == null) {
                    continue;
                }
                int outPer = Math.max(1, logToPlanks.output().getCount());
                int crafts = Math.min(availLogs, (deficitPlanks + outPer - 1) / outPer);
                if (crafts <= 0) {
                    continue;
                }
                List<ItemStack> logPattern = List.of(logSample, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY);
                steps.add(new CraftStep(logToPlanks, logPattern, crafts, crafts * outPer));
                ItemStack plankOut = logToPlanks.output().copyWithCount(1);
                String pk = ShopItemMatcher.toCacheKey(plankOut);
                plankSamples.putIfAbsent(pk, plankOut);
                plankCounts.merge(pk, crafts * outPer, Integer::sum);
                existingPlanks += crafts * outPer;
                deficitPlanks -= crafts * outPer;
            }
        }

        if (existingPlanks < totalPlanksNeeded) {
            return null;
        }

        if (needCraftingTable) {
            List<ItemStack> tablePlanks = allocatePlanksForSlots(plankSamples, plankCounts, 4);
            if (tablePlanks.size() < 4) {
                return null;
            }
            ItemStack table = new ItemStack(Items.CRAFTING_TABLE);
            String tableKey = ShopItemMatcher.toCacheKey(table);
            List<List<ItemStack>> tableSlots = new ArrayList<>(4);
            for (ItemStack p : tablePlanks) {
                tableSlots.add(List.of(p));
            }
            CraftRecipeDef tableDef = new CraftRecipeDef(table, tableKey, true, tableSlots);
            steps.add(new CraftStep(tableDef, tablePlanks, 1, 1));
        }

        if (needChest) {
            List<ItemStack> chestPlanks = allocatePlanksForSlots(plankSamples, plankCounts, 8);
            if (chestPlanks.size() < 8) {
                return null;
            }
            String chestKey = ShopItemMatcher.toCacheKey(chest);
            List<ItemStack> chestPattern = List.of(
                    chestPlanks.get(0),
                    chestPlanks.get(1),
                    chestPlanks.get(2),
                    chestPlanks.get(3),
                    ItemStack.EMPTY,
                    chestPlanks.get(4),
                    chestPlanks.get(5),
                    chestPlanks.get(6),
                    chestPlanks.get(7));
            List<List<ItemStack>> chestSlots = new ArrayList<>(9);
            for (ItemStack p : chestPattern) {
                chestSlots.add(p.isEmpty() ? emptyOpt : List.of(p));
            }
            CraftRecipeDef chestDef = new CraftRecipeDef(chest, chestKey, false, chestSlots);
            steps.add(new CraftStep(chestDef, chestPattern, 1, 1));
        }

        steps.add(boxStep);
        return new CraftPlan(box, 1, 1, List.of(), List.of(), List.copyOf(steps), List.of(), 0.0D, false);
    }

    @Nullable
    private static CraftRecipeDef findLogToPlanksRecipe(
            List<CraftRecipeDef> recipes, ItemStack logSample, String logKey) {
        if (recipes != null) {
            for (CraftRecipeDef def : recipes) {
                if (!def.fits2x2() || !def.output().is(ItemTags.PLANKS)) {
                    continue;
                }
                int nonEmpty = 0;
                boolean matchesLog = false;
                for (List<ItemStack> opts : def.slotOptions()) {
                    if (opts == null || opts.isEmpty()) {
                        continue;
                    }
                    nonEmpty++;
                    for (ItemStack o : opts) {
                        if (logKey.equals(ShopItemMatcher.toCacheKey(o))) {
                            matchesLog = true;
                            break;
                        }
                    }
                }
                if (nonEmpty == 1 && matchesLog) {
                    return def;
                }
            }
        }
        // JEI/配方书未加载该原木配方时，兜底合成对应原版木板（原木→木板固定为 1 出 4）
        ItemStack fallbackPlank = fallbackPlankForLog(logSample);
        if (fallbackPlank.isEmpty()) {
            return null;
        }
        List<ItemStack> empty = List.of();
        List<List<ItemStack>> slots = List.of(List.of(logSample), empty, empty, empty);
        return new CraftRecipeDef(fallbackPlank, ShopItemMatcher.toCacheKey(fallbackPlank), true, slots);
    }

    private static ItemStack fallbackPlankForLog(ItemStack log) {
        Item item = log.getItem();
        if (item == Items.OAK_LOG || item == Items.OAK_WOOD || item == Items.STRIPPED_OAK_LOG || item == Items.STRIPPED_OAK_WOOD) {
            return new ItemStack(Items.OAK_PLANKS, 4);
        }
        if (item == Items.SPRUCE_LOG || item == Items.SPRUCE_WOOD || item == Items.STRIPPED_SPRUCE_LOG || item == Items.STRIPPED_SPRUCE_WOOD) {
            return new ItemStack(Items.SPRUCE_PLANKS, 4);
        }
        if (item == Items.BIRCH_LOG || item == Items.BIRCH_WOOD || item == Items.STRIPPED_BIRCH_LOG || item == Items.STRIPPED_BIRCH_WOOD) {
            return new ItemStack(Items.BIRCH_PLANKS, 4);
        }
        if (item == Items.JUNGLE_LOG || item == Items.JUNGLE_WOOD || item == Items.STRIPPED_JUNGLE_LOG || item == Items.STRIPPED_JUNGLE_WOOD) {
            return new ItemStack(Items.JUNGLE_PLANKS, 4);
        }
        if (item == Items.ACACIA_LOG || item == Items.ACACIA_WOOD || item == Items.STRIPPED_ACACIA_LOG || item == Items.STRIPPED_ACACIA_WOOD) {
            return new ItemStack(Items.ACACIA_PLANKS, 4);
        }
        if (item == Items.DARK_OAK_LOG || item == Items.DARK_OAK_WOOD || item == Items.STRIPPED_DARK_OAK_LOG || item == Items.STRIPPED_DARK_OAK_WOOD) {
            return new ItemStack(Items.DARK_OAK_PLANKS, 4);
        }
        if (item == Items.MANGROVE_LOG || item == Items.MANGROVE_WOOD || item == Items.STRIPPED_MANGROVE_LOG || item == Items.STRIPPED_MANGROVE_WOOD) {
            return new ItemStack(Items.MANGROVE_PLANKS, 4);
        }
        if (item == Items.CHERRY_LOG || item == Items.CHERRY_WOOD || item == Items.STRIPPED_CHERRY_LOG || item == Items.STRIPPED_CHERRY_WOOD) {
            return new ItemStack(Items.CHERRY_PLANKS, 4);
        }
        if (item == Items.PALE_OAK_LOG || item == Items.PALE_OAK_WOOD || item == Items.STRIPPED_PALE_OAK_LOG || item == Items.STRIPPED_PALE_OAK_WOOD) {
            return new ItemStack(Items.PALE_OAK_PLANKS, 4);
        }
        if (item == Items.CRIMSON_STEM || item == Items.CRIMSON_HYPHAE || item == Items.STRIPPED_CRIMSON_STEM || item == Items.STRIPPED_CRIMSON_HYPHAE) {
            return new ItemStack(Items.CRIMSON_PLANKS, 4);
        }
        if (item == Items.WARPED_STEM || item == Items.WARPED_HYPHAE || item == Items.STRIPPED_WARPED_STEM || item == Items.STRIPPED_WARPED_HYPHAE) {
            return new ItemStack(Items.WARPED_PLANKS, 4);
        }
        return ItemStack.EMPTY;
    }

    private static List<ItemStack> allocatePlanksForSlots(
            Map<String, ItemStack> plankSamples, Map<String, Integer> plankCounts, int slotsNeeded) {
        List<ItemStack> out = new ArrayList<>(slotsNeeded);
        for (Map.Entry<String, Integer> e : plankCounts.entrySet()) {
            int avail = e.getValue();
            if (avail <= 0) {
                continue;
            }
            ItemStack sample = plankSamples.get(e.getKey());
            int take = Math.min(avail, slotsNeeded - out.size());
            for (int i = 0; i < take; i++) {
                out.add(sample);
            }
            e.setValue(avail - take);
            if (out.size() >= slotsNeeded) {
                break;
            }
        }
        return out;
    }

    public List<CraftPlan> buildChunkedPlans(
            List<BatchCraftOrder> orders, int maxRawSlotsPerChunk) {
        return buildChunkedPlans(orders, maxRawSlotsPerChunk, null, false);
    }

    /**
     * 将多个待合成目标拆分为可执行批次：当未开启空潜影盒暂存时合并为一个整批；
     * 开启空潜影盒暂存时按原料所需背包格数自动切片，确保原料装得下并能原地合成成品后再装箱。
     */
    public List<CraftPlan> buildChunkedPlans(
            List<BatchCraftOrder> orders,
            int maxRawSlotsPerChunk,
            @Nullable ShopMaterialStock stock,
            boolean allowRootShulkerReuse) {
        List<CraftPlan> chunks = new ArrayList<>();
        if (orders == null || orders.isEmpty()) {
            return chunks;
        }
        ShopMaterialStock workStock = stock == null ? null : stock.copy();
        if (maxRawSlotsPerChunk <= 0) {
            CraftPlan whole = planCombined(orders, workStock, allowRootShulkerReuse);
            if (whole != null) {
                if (stock != null && workStock != null) {
                    stock.copyFrom(workStock);
                }
                chunks.add(whole);
            }
            return chunks;
        }

        List<BatchCraftOrder> remaining = new ArrayList<>(orders);
        while (!remaining.isEmpty()) {
            List<BatchCraftOrder> currentBatch = new ArrayList<>();
            int usedSlots = 0;
            List<BatchCraftOrder> nextRemaining = new ArrayList<>();
            ShopMaterialStock previewStock = workStock == null ? null : workStock.copy();
            for (int idx = 0; idx < remaining.size(); idx++) {
                BatchCraftOrder ord = remaining.get(idx);
                CraftPlan single = planSingle(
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
                    currentBatch.add(new BatchCraftOrder(ord.targetSample(), splitCount));
                    int leftover = ord.requestedAmount() - splitCount;
                    if (leftover > 0) {
                        nextRemaining.add(new BatchCraftOrder(ord.targetSample(), leftover));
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
            CraftPlan combined = planCombined(currentBatch, workStock, allowRootShulkerReuse);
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
    public CraftPlan planCombined(List<BatchCraftOrder> orders) {
        return planCombined(orders, null, false);
    }

    @Nullable
    public CraftPlan planCombined(
            List<BatchCraftOrder> orders,
            @Nullable ShopMaterialStock stock,
            boolean allowRootShulkerReuse) {
        Map<String, RawNeed> mergedRaw = new LinkedHashMap<>();
        Map<String, ReuseNeed> mergedReuse = new LinkedHashMap<>();
        List<CraftStep> allSteps = new ArrayList<>();
        Map<String, Integer> surplusPool = new HashMap<>();
        ShopMaterialStock workStock = stock == null ? null : stock.copy();
        double totalCost = 0.0D;
        boolean unknown = false;
        int totalRequested = 0;
        int totalProduced = 0;

        for (BatchCraftOrder ord : orders) {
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
            CraftPlan p = planSingle(ord.targetSample(), need, workStock, allowRootShulkerReuse);
            if (p == null) {
                continue;
            }
            totalRequested += ord.requestedAmount();
            totalProduced += p.expectedProduced();
            if (p.expectedProduced() > need) {
                surplusPool.merge(key, p.expectedProduced() - need, Integer::sum);
            }
            for (RawNeed rn : p.rawNeeds()) {
                RawNeed prev = mergedRaw.get(rn.cacheKey());
                int newCount = (prev == null ? 0 : prev.count()) + rn.count();
                mergedRaw.put(rn.cacheKey(), new RawNeed(rn.cacheKey(), rn.sample(), rn.cached(), newCount));
                if (rn.cached().buyPrice >= 0.0D) {
                    totalCost += rn.cached().buyPrice * rn.count();
                } else {
                    unknown = true;
                }
            }
            for (ReuseNeed un : p.reuseNeeds()) {
                ReuseNeed prev = mergedReuse.get(un.cacheKey());
                int loose = (prev == null ? 0 : prev.looseCount()) + un.looseCount();
                int shulker = (prev == null ? 0 : prev.shulkerCount()) + un.shulkerCount();
                mergedReuse.put(un.cacheKey(), new ReuseNeed(un.cacheKey(), un.sample(), loose, shulker));
            }
            allSteps.addAll(p.steps());
        }
        if (allSteps.isEmpty() && mergedRaw.isEmpty() && mergedReuse.isEmpty()) {
            return null;
        }
        if (stock != null && workStock != null) {
            stock.copyFrom(workStock);
        }
        return new CraftPlan(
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

    public static List<SilentShopEngine.BuyRequest> toBuyRequests(CraftPlan plan) {
        List<SilentShopEngine.BuyRequest> list = new ArrayList<>();
        if (plan == null) {
            return list;
        }
        for (RawNeed need : plan.rawNeeds()) {
            if (need.count() > 0) {
                list.add(new SilentShopEngine.BuyRequest(need.sample(), need.count(), need.cached()));
            }
        }
        return list;
    }

    public static List<SilentShopEngine.ExtractRequest> toExtractRequests(CraftPlan plan) {
        List<SilentShopEngine.ExtractRequest> list = new ArrayList<>();
        if (plan == null) {
            return list;
        }
        for (ReuseNeed need : plan.reuseNeeds()) {
            if (need.shulkerCount() > 0) {
                list.add(new SilentShopEngine.ExtractRequest(need.sample(), need.shulkerCount()));
            }
        }
        return list;
    }

    /** 估算执行该合成计划在背包内所需的峰值槽位数（取原料槽位与各步成品槽位的较大值，防止 1 出多配方撑爆背包）。 */
    private static int estimatePeakSlots(CraftPlan plan) {
        int rawSlots = 0;
        for (RawNeed n : plan.rawNeeds()) {
            int maxStack = Math.max(1, n.sample().getMaxStackSize());
            rawSlots += (n.count() + maxStack - 1) / maxStack;
        }
        for (ReuseNeed r : plan.reuseNeeds()) {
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

    @Nullable
    private MutablePlan resolveRecursive(
            ItemStack targetStack,
            String targetKey,
            int neededCount,
            int depth,
            Set<String> visiting,
            boolean allowDirectBuy,
            @Nullable ShopMaterialStock stock,
            boolean allowRootShulker) {
        if (neededCount <= 0 || depth > MAX_DEPTH) {
            return null;
        }
        ShopMaterialStock effectiveStock = (stock == null || stock.isEmpty()) ? null : stock;
        if (effectiveStock == null
                && depth >= deadDepthWithoutStock.getOrDefault(targetKey, Integer.MAX_VALUE)) {
            return null;
        }
        if (!visiting.add(targetKey)) {
            return null;
        }
        try {
            ShopMaterialStock workStock = effectiveStock == null ? null : effectiveStock.copy();
            ShopMaterialStock.ConsumeResult reused = new ShopMaterialStock.ConsumeResult(0, 0);
            if (workStock != null) {
                boolean allowLoose = depth > 0;
                boolean allowShulker = depth > 0 || allowRootShulker;
                if (allowLoose || allowShulker) {
                    reused = workStock.consume(targetStack, targetKey, neededCount, allowLoose, allowShulker);
                }
            }

            int remaining = neededCount - reused.total();
            if (remaining <= 0) {
                if (effectiveStock != null && workStock != null) {
                    effectiveStock.copyFrom(workStock);
                }
                ItemStack sample = targetStack.copyWithCount(1);
                MutablePlan leaf = new MutablePlan();
                leaf.addReuse(targetKey, sample, reused.looseTaken(), reused.shulkerTaken());
                leaf.depthCost = 0;
                leaf.producedCount = neededCount;
                leaf.rootNode = new PlanNode(
                        targetKey,
                        sample,
                        null,
                        neededCount,
                        neededCount,
                        reused.looseTaken(),
                        reused.shulkerTaken(),
                        0.0D,
                        false,
                        false,
                        false,
                        List.of());
                return leaf;
            }

            ShopMaterialStock subStock = (workStock == null || workStock.isEmpty()) ? null : workStock.copy();
            MutablePlan subPlan = resolveAcquire(
                    targetStack, targetKey, remaining, depth, visiting, allowDirectBuy, subStock);
            if (subPlan == null) {
                if (effectiveStock == null) {
                    deadDepthWithoutStock.merge(targetKey, depth, Math::min);
                }
                return null;
            }
            ShopMaterialStock toCommit = subStock != null ? subStock : workStock;
            if (effectiveStock != null && toCommit != null) {
                effectiveStock.copyFrom(toCommit);
            }
            if (reused.total() <= 0) {
                return subPlan;
            }
            ItemStack sample = subPlan.rootNode != null ? subPlan.rootNode.sample() : targetStack.copyWithCount(1);
            MutablePlan merged = new MutablePlan();
            merged.addReuse(targetKey, sample, reused.looseTaken(), reused.shulkerTaken());
            merged.mergeFrom(subPlan);
            merged.depthCost = subPlan.depthCost;
            merged.producedCount = reused.total() + subPlan.producedCount;
            PlanNode sr = subPlan.rootNode;
            merged.rootNode = new PlanNode(
                    targetKey,
                    sample,
                    sr != null ? sr.cached() : null,
                    neededCount,
                    merged.producedCount,
                    reused.looseTaken(),
                    reused.shulkerTaken(),
                    merged.knownCost,
                    merged.hasUnknownPrice,
                    sr != null && sr.fromShop(),
                    false,
                    sr != null ? sr.children() : List.of());
            return merged;
        } finally {
            visiting.remove(targetKey);
        }
    }

    @Nullable
    private MutablePlan resolveAcquire(
            ItemStack targetStack,
            String targetKey,
            int neededCount,
            int depth,
            Set<String> visiting,
            boolean allowDirectBuy,
            @Nullable ShopMaterialStock stock) {
        MutablePlan bestPlan = null;
        ShopMaterialStock effectiveStock = (stock == null || stock.isEmpty()) ? null : stock;
        ShopMaterialStock bestStock = null;

        if (allowDirectBuy) {
            CatalogEntry directEntry = findBuyableIndexed(targetStack, targetKey);
            if (directEntry != null) {
                ShopServerProfile.CachedShopItem direct = directEntry.cached();
                ItemStack sample = directEntry.sample();
                if (sample.isEmpty()) {
                    sample = targetStack.copyWithCount(1);
                }
                MutablePlan leaf = new MutablePlan();
                leaf.addRaw(targetKey, sample, direct, neededCount);
                leaf.depthCost = 0;
                leaf.producedCount = neededCount;
                double cost = direct.buyPrice >= 0.0D ? direct.buyPrice * neededCount : 0.0D;
                leaf.rootNode = new PlanNode(
                        targetKey,
                        sample,
                        direct,
                        neededCount,
                        neededCount,
                        0,
                        0,
                        cost,
                        direct.buyPrice < 0.0D,
                        true,
                        false,
                        List.of());
                bestPlan = leaf;
                bestStock = effectiveStock == null ? null : effectiveStock.copy();
            }
        }

        if (depth < MAX_DEPTH) {
            List<CraftRecipeDef> candidates = recipesByOutput.get(targetKey);
            if (candidates != null && !candidates.isEmpty()) {
                for (CraftRecipeDef def : candidates) {
                    ShopMaterialStock candidateStock = effectiveStock == null ? null : effectiveStock.copy();
                    MutablePlan candidate = tryExpandRecipe(def, neededCount, depth, visiting, candidateStock);
                    if (candidate == null) {
                        continue;
                    }
                    if (bestPlan == null || candidate.isBetterThan(bestPlan)) {
                        bestPlan = candidate;
                        bestStock = candidateStock;
                    }
                }
            }
        }
        if (bestPlan != null && effectiveStock != null && bestStock != null) {
            effectiveStock.copyFrom(bestStock);
        }
        return bestPlan;
    }

    @Nullable
    private MutablePlan tryExpandRecipe(
            CraftRecipeDef def,
            int neededCount,
            int depth,
            Set<String> visiting,
            @Nullable ShopMaterialStock stock) {
        int outPerCraft = Math.max(1, def.output().getCount());
        int craftTimes = (neededCount + outPerCraft - 1) / outPerCraft;

        List<ItemStack> chosenPattern = new ArrayList<>(def.slotOptions().size());
        Map<String, ItemStack> chosenSamples = new LinkedHashMap<>();
        Map<String, Integer> chosenSlotCounts = new LinkedHashMap<>();
        ShopMaterialStock effectiveStock = (stock == null || stock.isEmpty()) ? null : stock;
        ShopMaterialStock selectionStock = effectiveStock == null ? null : effectiveStock.copy();
        Map<List<ItemStack>, SlotSelection> slotMemo = new IdentityHashMap<>();
        MutablePlan singleSlotFastPlan = null;
        int totalNonEmptySlots = 0;

        for (List<ItemStack> options : def.slotOptions()) {
            if (options == null || options.isEmpty()) {
                chosenPattern.add(ItemStack.EMPTY);
                continue;
            }
            totalNonEmptySlots++;
            if (selectionStock == null || selectionStock.isEmpty()) {
                SlotSelection memoized = slotMemo.get(options);
                if (memoized != null) {
                    chosenPattern.add(memoized.option());
                    chosenSamples.putIfAbsent(memoized.key(), memoized.option());
                    chosenSlotCounts.merge(memoized.key(), 1, Integer::sum);
                    singleSlotFastPlan = null;
                    continue;
                }
            }

            ItemStack bestOption = null;
            String bestKey = null;
            MutablePlan bestSub = null;
            ShopMaterialStock bestSubStock = null;
            for (ItemStack opt : options) {
                String optKey = ShopItemMatcher.toCacheKey(opt);
                if (optKey.isEmpty()) {
                    continue;
                }
                ShopMaterialStock optStock =
                        (selectionStock == null || selectionStock.isEmpty()) ? null : selectionStock.copy();
                MutablePlan sub = resolveRecursive(
                        opt, optKey, craftTimes, depth + 1, visiting, true, optStock, false);
                if (sub == null) {
                    continue;
                }
                if (bestSub == null || sub.isBetterThan(bestSub)) {
                    bestSub = sub;
                    bestOption = opt.copyWithCount(1);
                    bestKey = optKey;
                    bestSubStock = optStock;
                }
            }
            if (bestSub == null || bestOption == null || bestKey == null) {
                return null;
            }
            if (!bestSub.usedStock && (selectionStock == null || selectionStock.isEmpty())) {
                slotMemo.put(options, new SlotSelection(bestOption, bestKey));
            }
            if (selectionStock != null && bestSubStock != null) {
                selectionStock.copyFrom(bestSubStock);
            }
            singleSlotFastPlan = totalNonEmptySlots == 1 ? bestSub : null;
            chosenPattern.add(bestOption);
            chosenSamples.putIfAbsent(bestKey, bestOption);
            chosenSlotCounts.merge(bestKey, 1, Integer::sum);
        }

        if (chosenSlotCounts.isEmpty()) {
            return null;
        }

        MutablePlan combined = new MutablePlan();
        combined.producedCount = craftTimes * outPerCraft;
        combined.depthCost = 1;
        List<PlanNode> treeChildren = new ArrayList<>(chosenSlotCounts.size());

        if (totalNonEmptySlots == 1 && singleSlotFastPlan != null && effectiveStock == null) {
            combined.mergeFrom(singleSlotFastPlan);
            if (singleSlotFastPlan.rootNode != null) {
                treeChildren.add(singleSlotFastPlan.rootNode);
            }
        } else {
            ShopMaterialStock commitStock = effectiveStock == null ? null : effectiveStock.copy();
            for (Map.Entry<String, Integer> entry : chosenSlotCounts.entrySet()) {
                String ingKey = entry.getKey();
                int slotCount = entry.getValue();
                MutablePlan sub = resolveRecursive(
                        chosenSamples.get(ingKey),
                        ingKey,
                        craftTimes * slotCount,
                        depth + 1,
                        visiting,
                        true,
                        commitStock,
                        false);
                if (sub == null) {
                    return null;
                }
                combined.mergeFrom(sub);
                if (sub.rootNode != null) {
                    treeChildren.add(sub.rootNode);
                }
            }
            if (effectiveStock != null && commitStock != null) {
                effectiveStock.copyFrom(commitStock);
            }
        }
        combined.steps.add(new CraftStep(def, chosenPattern, craftTimes, combined.producedCount));
        ItemStack outSample = def.output().copyWithCount(1);
        combined.rootNode = new PlanNode(
                def.outputCacheKey(),
                outSample,
                null,
                neededCount,
                combined.producedCount,
                0,
                0,
                combined.knownCost,
                combined.hasUnknownPrice,
                false,
                false,
                List.copyOf(treeChildren));
        return combined;
    }

    private static final class MutablePlan {
        final Map<String, RawNeed> raw = new LinkedHashMap<>();
        final Map<String, ReuseNeed> reused = new LinkedHashMap<>();
        final List<CraftStep> steps = new ArrayList<>();
        @Nullable PlanNode rootNode;
        double knownCost = 0.0D;
        boolean hasUnknownPrice = false;
        int depthCost = 0;
        int producedCount = 0;
        boolean usedStock = false;

        void addRaw(String key, ItemStack sample, ShopServerProfile.CachedShopItem cached, int count) {
            RawNeed prev = raw.get(key);
            raw.put(key, new RawNeed(key, sample, cached, (prev == null ? 0 : prev.count()) + count));
            if (cached.buyPrice >= 0.0D) {
                knownCost += cached.buyPrice * count;
            } else {
                hasUnknownPrice = true;
            }
        }

        void addReuse(String key, ItemStack sample, int looseCount, int shulkerCount) {
            if (looseCount <= 0 && shulkerCount <= 0) {
                return;
            }
            usedStock = true;
            ReuseNeed prev = reused.get(key);
            int l = (prev == null ? 0 : prev.looseCount()) + looseCount;
            int s = (prev == null ? 0 : prev.shulkerCount()) + shulkerCount;
            reused.put(key, new ReuseNeed(key, sample, l, s));
        }

        void mergeFrom(MutablePlan other) {
            if (other.usedStock) {
                this.usedStock = true;
            }
            for (RawNeed rn : other.raw.values()) {
                addRaw(rn.cacheKey(), rn.sample(), rn.cached(), rn.count());
            }
            for (ReuseNeed un : other.reused.values()) {
                addReuse(un.cacheKey(), un.sample(), un.looseCount(), un.shulkerCount());
            }
            this.steps.addAll(other.steps);
            this.depthCost = Math.max(this.depthCost, other.depthCost + 1);
        }

        boolean isBetterThan(MutablePlan other) {
            if (this.hasUnknownPrice != other.hasUnknownPrice) {
                return !this.hasUnknownPrice;
            }
            if (!this.hasUnknownPrice && Math.abs(this.knownCost - other.knownCost) > 0.001D) {
                return this.knownCost < other.knownCost;
            }
            if (this.depthCost != other.depthCost) {
                return this.depthCost < other.depthCost;
            }
            return this.steps.size() < other.steps.size();
        }

        CraftPlan toPlan(ItemStack target, int requested) {
            return new CraftPlan(
                    target.copyWithCount(1),
                    requested,
                    producedCount,
                    new ArrayList<>(raw.values()),
                    new ArrayList<>(reused.values()),
                    List.copyOf(steps),
                    rootNode != null ? rootNode.children() : List.of(),
                    knownCost,
                    hasUnknownPrice);
        }
    }

    private static final class PartialPlan {
        final Map<String, RawNeed> raw = new LinkedHashMap<>();
        final Map<String, ReuseNeed> reused = new LinkedHashMap<>();
        final Map<String, MissingNeed> missing = new LinkedHashMap<>();
        @Nullable PlanNode rootNode;
        double knownCost = 0.0D;
        boolean hasUnknownPrice = false;
        int depthCost = 0;
        int producedCount = 0;
        int totalMissingCount = 0;

        static PartialPlan fromMutable(
                String targetKey,
                ItemStack targetStack,
                int neededCount,
                ShopMaterialStock.ConsumeResult reused,
                MutablePlan full) {
            PartialPlan plan = new PartialPlan();
            ItemStack sample = full.rootNode != null ? full.rootNode.sample() : targetStack.copyWithCount(1);
            if (reused.total() > 0) {
                plan.addReuse(targetKey, sample, reused.looseTaken(), reused.shulkerTaken());
            }
            for (RawNeed rn : full.raw.values()) {
                plan.addRaw(rn.cacheKey(), rn.sample(), rn.cached(), rn.count());
            }
            for (ReuseNeed un : full.reused.values()) {
                plan.addReuse(un.cacheKey(), un.sample(), un.looseCount(), un.shulkerCount());
            }
            plan.depthCost = full.depthCost;
            plan.producedCount = reused.total() + full.producedCount;
            PlanNode sr = full.rootNode;
            plan.rootNode = new PlanNode(
                    targetKey,
                    sample,
                    sr != null ? sr.cached() : null,
                    neededCount,
                    plan.producedCount,
                    reused.looseTaken(),
                    reused.shulkerTaken(),
                    plan.knownCost,
                    plan.hasUnknownPrice,
                    sr != null && sr.fromShop(),
                    false,
                    sr != null ? sr.children() : List.of());
            return plan;
        }

        boolean hasAnyObtainable() {
            return !raw.isEmpty() || !reused.isEmpty();
        }

        void addRaw(String key, ItemStack sample, ShopServerProfile.CachedShopItem cached, int count) {
            RawNeed prev = raw.get(key);
            raw.put(key, new RawNeed(key, sample, cached, (prev == null ? 0 : prev.count()) + count));
            if (cached.buyPrice >= 0.0D) {
                knownCost += cached.buyPrice * count;
            } else {
                hasUnknownPrice = true;
            }
        }

        void addReuse(String key, ItemStack sample, int looseCount, int shulkerCount) {
            if (looseCount <= 0 && shulkerCount <= 0) {
                return;
            }
            ReuseNeed prev = reused.get(key);
            int l = (prev == null ? 0 : prev.looseCount()) + looseCount;
            int s = (prev == null ? 0 : prev.shulkerCount()) + shulkerCount;
            reused.put(key, new ReuseNeed(key, sample, l, s));
        }

        void addMissing(String key, ItemStack sample, int count) {
            if (count <= 0) {
                return;
            }
            MissingNeed prev = missing.get(key);
            missing.put(key, new MissingNeed(key, sample, (prev == null ? 0 : prev.count()) + count));
            totalMissingCount += count;
        }

        void mergeFrom(PartialPlan other) {
            for (RawNeed rn : other.raw.values()) {
                addRaw(rn.cacheKey(), rn.sample(), rn.cached(), rn.count());
            }
            for (ReuseNeed un : other.reused.values()) {
                addReuse(un.cacheKey(), un.sample(), un.looseCount(), un.shulkerCount());
            }
            for (MissingNeed mn : other.missing.values()) {
                addMissing(mn.cacheKey(), mn.sample(), mn.count());
            }
            this.depthCost = Math.max(this.depthCost, other.depthCost + 1);
        }

        boolean isBetterThan(PartialPlan other) {
            if (this.missing.size() != other.missing.size()) {
                return this.missing.size() < other.missing.size();
            }
            int thisObt = this.raw.size() + this.reused.size();
            int otherObt = other.raw.size() + other.reused.size();
            if (thisObt != otherObt) {
                return thisObt > otherObt;
            }
            if (this.totalMissingCount != other.totalMissingCount) {
                return this.totalMissingCount < other.totalMissingCount;
            }
            if (this.hasUnknownPrice != other.hasUnknownPrice) {
                return !this.hasUnknownPrice;
            }
            if (!this.hasUnknownPrice && Math.abs(this.knownCost - other.knownCost) > 0.001D) {
                return this.knownCost < other.knownCost;
            }
            return this.depthCost < other.depthCost;
        }

        PartialCraftTree toPartialTree(ItemStack target, int requested) {
            return new PartialCraftTree(
                    target.copyWithCount(1),
                    requested,
                    producedCount,
                    rootNode != null ? rootNode.children() : List.of(),
                    new ArrayList<>(raw.values()),
                    new ArrayList<>(reused.values()),
                    new ArrayList<>(missing.values()),
                    knownCost,
                    hasUnknownPrice);
        }
    }
}
