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
import me.zuogeren.slimefunhelperplus.module.shophelper.SilentShopEngine;
import me.zuogeren.slimefunhelperplus.util.craft.CraftRecipeDef;
import me.zuogeren.slimefunhelperplus.util.craft.CraftStep;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 递归合成规划器（最多展开 4 层）：针对商店未直售但可合成的物品，
 * 优先采用商店单价最低的可购原料或子合成方案，按产出倍率向上取整并共享批内副产物余量。
 */
public final class ShopRecipePlanner {
    static final int MAX_DEPTH = 4;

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

    record SlotSelection(ItemStack option, String key) {}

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

    @Nullable
    List<CraftRecipeDef> recipesFor(String outputKey) {
        return recipesByOutput.get(outputKey);
    }

    @Nullable
    public PartialCraftTree planPartialTree(
            ItemStack targetStack, int targetCount, @Nullable ShopMaterialStock stock) {
        return ShopPartialTreePlanner.planPartialTree(this, targetStack, targetCount, stock);
    }

    @Nullable
    public CraftPlan planUpfrontShulkerBoxes(int deficitBoxes, @Nullable ShopMaterialStock stock) {
        return ShopPlanChunker.planUpfrontShulkerBoxes(this, deficitBoxes, stock);
    }

    public static CraftPlan trimShulkerBoxFinalSteps(CraftPlan plan, int maxFinalBoxCrafts) {
        return ShopPlanChunker.trimShulkerBoxFinalSteps(plan, maxFinalBoxCrafts);
    }

    /** 构建 1 个「箱子 + 2 潜影壳 → 空潜影盒」的现场单步合成计划。 */
    public static CraftPlan buildSingleOnSpotShulkerPlan() {
        return buildSingleOnSpotShulkerPlan(null, List.of(), false);
    }

    @Nullable
    public static CraftPlan buildSingleOnSpotShulkerPlan(
            @Nullable Minecraft mc, List<CraftRecipeDef> recipes, boolean needCraftingTable) {
        return ShopPlanChunker.buildSingleOnSpotShulkerPlan(mc, recipes, needCraftingTable);
    }

    public List<CraftPlan> buildChunkedPlans(
            List<BatchCraftOrder> orders, int maxRawSlotsPerChunk) {
        return buildChunkedPlans(orders, maxRawSlotsPerChunk, null, false);
    }

    public List<CraftPlan> buildChunkedPlans(
            List<BatchCraftOrder> orders,
            int maxRawSlotsPerChunk,
            @Nullable ShopMaterialStock stock,
            boolean allowRootShulkerReuse) {
        return ShopPlanChunker.buildChunkedPlans(
                this, orders, maxRawSlotsPerChunk, stock, allowRootShulkerReuse);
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
        return ShopPlanChunker.planCombined(this, orders, stock, allowRootShulkerReuse);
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

    @Nullable
    MutablePlan resolveRecursive(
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
    MutablePlan resolveAcquire(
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

    static final class MutablePlan {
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
}
