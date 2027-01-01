package me.zuogeren.slimefunhelperplus.module.shophelper.craft;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerProfile;
import me.zuogeren.slimefunhelperplus.util.craft.CraftRecipeDef;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 展示用部分合成树规划器：针对「商店无售且无法完全买料合成」但存在合成配方的物品，
 * 递归拆解并标出上游可购/可复用原料与不可购原料，跳过纯反向拆块配方。
 */
final class ShopPartialTreePlanner {
    private ShopPartialTreePlanner() {}

    /**
     * 为「商店无售且无法完全买料合成」但本身存在合成配方的物品生成展示用合成树，
     * 同时拆解并标出上游可购买/可复用原料与不可购买原料；跳过纯反向拆块配方（如 1 矿块 -> 9 锭/粉）。
     * 本方法只读不修改传入的 {@code stock}。
     */
    @Nullable
    static ShopRecipePlanner.PartialCraftTree planPartialTree(
            ShopRecipePlanner planner,
            ItemStack targetStack,
            int targetCount,
            @Nullable ShopMaterialStock stock) {
        if (targetStack == null || targetStack.isEmpty() || targetCount <= 0) {
            return null;
        }
        String key = ShopItemMatcher.toCacheKey(targetStack);
        if (key.isEmpty()) {
            return null;
        }
        List<CraftRecipeDef> candidates = planner.recipesFor(key);
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        ShopMaterialStock readOnlyStock = (stock == null || stock.isEmpty()) ? null : stock.copy();
        Set<String> visiting = new HashSet<>();
        visiting.add(key);
        PartialPlan best = null;
        for (CraftRecipeDef def : candidates) {
            if (isReverseUnpackRecipe(planner, def, key)) {
                continue;
            }
            ShopMaterialStock candStock = readOnlyStock == null ? null : readOnlyStock.copy();
            PartialPlan cand = tryExpandPartialRecipe(planner, def, targetCount, 0, visiting, candStock);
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
    private static boolean isReverseUnpackRecipe(
            ShopRecipePlanner planner, CraftRecipeDef def, String outputKey) {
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
            if (optKey.isEmpty() || !hasPurePackingRecipe(planner, optKey, outputKey)) {
                return false;
            }
        }
        return true;
    }

    /** 是否存在把 {@code ingredientKey} 纯打包合成 {@code blockKey} 的配方（所有非空格都接受 {@code ingredientKey}）。 */
    private static boolean hasPurePackingRecipe(
            ShopRecipePlanner planner, String blockKey, String ingredientKey) {
        List<CraftRecipeDef> reverseDefs = planner.recipesFor(blockKey);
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
    private static PartialPlan resolvePartialIngredient(
            ShopRecipePlanner planner,
            ItemStack targetStack,
            String targetKey,
            int neededCount,
            int depth,
            Set<String> visiting,
            @Nullable ShopMaterialStock stock) {
        if (neededCount <= 0 || depth > ShopRecipePlanner.MAX_DEPTH || !visiting.add(targetKey)) {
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
                leaf.rootNode = new ShopRecipePlanner.PlanNode(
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
            ShopRecipePlanner.MutablePlan full = planner.resolveAcquire(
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
            if (depth < ShopRecipePlanner.MAX_DEPTH) {
                List<CraftRecipeDef> candidates = planner.recipesFor(targetKey);
                if (candidates != null && !candidates.isEmpty()) {
                    for (CraftRecipeDef def : candidates) {
                        if (isReverseUnpackRecipe(planner, def, targetKey)) {
                            continue;
                        }
                        ShopMaterialStock subStock =
                                (workStock == null || workStock.isEmpty()) ? null : workStock.copy();
                        PartialPlan sub =
                                tryExpandPartialRecipe(planner, def, remaining, depth, visiting, subStock);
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
                ShopRecipePlanner.PlanNode sr = bestPartial.rootNode;
                merged.rootNode = new ShopRecipePlanner.PlanNode(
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
            missingLeaf.rootNode = new ShopRecipePlanner.PlanNode(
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
    private static PartialPlan tryExpandPartialRecipe(
            ShopRecipePlanner planner,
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
        Map<List<ItemStack>, ShopRecipePlanner.SlotSelection> slotMemo = new IdentityHashMap<>();

        for (List<ItemStack> options : def.slotOptions()) {
            if (options == null || options.isEmpty()) {
                continue;
            }
            if (selectionStock == null || selectionStock.isEmpty()) {
                ShopRecipePlanner.SlotSelection memoized = slotMemo.get(options);
                if (memoized != null) {
                    chosenSamples.putIfAbsent(memoized.key(), memoized.option());
                    chosenSlotCounts.merge(memoized.key(), 1, Integer::sum);
                    continue;
                }
            }

            ItemStack bestOption = null;
            String bestKey = null;
            ShopRecipePlanner.MutablePlan bestFull = null;
            ShopMaterialStock bestFullStock = null;

            for (ItemStack opt : options) {
                String optKey = ShopItemMatcher.toCacheKey(opt);
                if (optKey.isEmpty() || visiting.contains(optKey)) {
                    continue;
                }
                ShopMaterialStock optStock =
                        (selectionStock == null || selectionStock.isEmpty()) ? null : selectionStock.copy();
                ShopRecipePlanner.MutablePlan sub = planner.resolveRecursive(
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
                    slotMemo.put(options, new ShopRecipePlanner.SlotSelection(bestOption, bestKey));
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
                        planner, opt, optKey, craftTimes, depth + 1, visiting, optStock);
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
                slotMemo.put(options, new ShopRecipePlanner.SlotSelection(bestOption, bestKey));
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
        List<ShopRecipePlanner.PlanNode> treeChildren = new ArrayList<>(chosenSlotCounts.size());
        ShopMaterialStock commitStock = effectiveStock == null ? null : effectiveStock.copy();

        for (Map.Entry<String, Integer> entry : chosenSlotCounts.entrySet()) {
            String ingKey = entry.getKey();
            int slotCount = entry.getValue();
            PartialPlan sub = resolvePartialIngredient(
                    planner,
                    chosenSamples.get(ingKey),
                    ingKey,
                    craftTimes * slotCount,
                    depth + 1,
                    visiting,
                    commitStock);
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
        combined.rootNode = new ShopRecipePlanner.PlanNode(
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

    private static final class PartialPlan {
        final Map<String, ShopRecipePlanner.RawNeed> raw = new LinkedHashMap<>();
        final Map<String, ShopRecipePlanner.ReuseNeed> reused = new LinkedHashMap<>();
        final Map<String, ShopRecipePlanner.MissingNeed> missing = new LinkedHashMap<>();
        @Nullable ShopRecipePlanner.PlanNode rootNode;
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
                ShopRecipePlanner.MutablePlan full) {
            PartialPlan plan = new PartialPlan();
            ItemStack sample = full.rootNode != null ? full.rootNode.sample() : targetStack.copyWithCount(1);
            if (reused.total() > 0) {
                plan.addReuse(targetKey, sample, reused.looseTaken(), reused.shulkerTaken());
            }
            for (ShopRecipePlanner.RawNeed rn : full.raw.values()) {
                plan.addRaw(rn.cacheKey(), rn.sample(), rn.cached(), rn.count());
            }
            for (ShopRecipePlanner.ReuseNeed un : full.reused.values()) {
                plan.addReuse(un.cacheKey(), un.sample(), un.looseCount(), un.shulkerCount());
            }
            plan.depthCost = full.depthCost;
            plan.producedCount = reused.total() + full.producedCount;
            ShopRecipePlanner.PlanNode sr = full.rootNode;
            plan.rootNode = new ShopRecipePlanner.PlanNode(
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
            ShopRecipePlanner.RawNeed prev = raw.get(key);
            raw.put(
                    key,
                    new ShopRecipePlanner.RawNeed(key, sample, cached, (prev == null ? 0 : prev.count()) + count));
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
            ShopRecipePlanner.ReuseNeed prev = reused.get(key);
            int l = (prev == null ? 0 : prev.looseCount()) + looseCount;
            int s = (prev == null ? 0 : prev.shulkerCount()) + shulkerCount;
            reused.put(key, new ShopRecipePlanner.ReuseNeed(key, sample, l, s));
        }

        void addMissing(String key, ItemStack sample, int count) {
            if (count <= 0) {
                return;
            }
            ShopRecipePlanner.MissingNeed prev = missing.get(key);
            missing.put(
                    key, new ShopRecipePlanner.MissingNeed(key, sample, (prev == null ? 0 : prev.count()) + count));
            totalMissingCount += count;
        }

        void mergeFrom(PartialPlan other) {
            for (ShopRecipePlanner.RawNeed rn : other.raw.values()) {
                addRaw(rn.cacheKey(), rn.sample(), rn.cached(), rn.count());
            }
            for (ShopRecipePlanner.ReuseNeed un : other.reused.values()) {
                addReuse(un.cacheKey(), un.sample(), un.looseCount(), un.shulkerCount());
            }
            for (ShopRecipePlanner.MissingNeed mn : other.missing.values()) {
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

        ShopRecipePlanner.PartialCraftTree toPartialTree(ItemStack target, int requested) {
            return new ShopRecipePlanner.PartialCraftTree(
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
