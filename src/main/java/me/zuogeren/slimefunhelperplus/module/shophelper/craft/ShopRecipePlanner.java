package me.zuogeren.slimefunhelperplus.module.shophelper.craft;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerProfile;
import me.zuogeren.slimefunhelperplus.module.shophelper.SilentShopEngine;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipeIndex.CraftRecipeDef;
import net.minecraft.world.item.ItemStack;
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
            List<PlanNode> children) {
        public int reusedTotal() {
            return reusedLooseCount + reusedShulkerCount;
        }
    }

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

    private final ShopServerProfile profile;
    private final Map<String, List<CraftRecipeDef>> recipesByOutput = new HashMap<>();

    public ShopRecipePlanner(ShopServerProfile profile, List<CraftRecipeDef> recipes) {
        this.profile = profile;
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
        for (ShopServerProfile.CachedShopItem candidate : profile.catalog.values()) {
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
        ShopMaterialStock work = stock == null ? null : stock.copy();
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
                int neededSlots = estimateAcquireSlots(single) + (single.steps().isEmpty() ? 0 : 1);
                if (usedSlots + neededSlots <= maxRawSlotsPerChunk) {
                    currentBatch.add(ord);
                    usedSlots += Math.max(1, neededSlots);
                } else {
                    int capSlots = Math.max(1, maxRawSlotsPerChunk - usedSlots - 1);
                    int perUnitSlotsMax = Math.max(1, estimateAcquireSlots(single));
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

    private static int estimateAcquireSlots(CraftPlan plan) {
        int slots = 0;
        for (RawNeed n : plan.rawNeeds()) {
            int maxStack = Math.max(1, n.sample().getMaxStackSize());
            slots += (n.count() + maxStack - 1) / maxStack;
        }
        for (ReuseNeed r : plan.reuseNeeds()) {
            if (r.shulkerCount() > 0) {
                int maxStack = Math.max(1, r.sample().getMaxStackSize());
                slots += (r.shulkerCount() + maxStack - 1) / maxStack;
            }
        }
        return slots;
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
        if (neededCount <= 0 || depth > MAX_DEPTH || !visiting.add(targetKey)) {
            return null;
        }
        try {
            ShopMaterialStock workStock = stock == null ? null : stock.copy();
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
                if (stock != null && workStock != null) {
                    stock.copyFrom(workStock);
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
                        List.of());
                return leaf;
            }

            ShopMaterialStock subStock = workStock == null ? null : workStock.copy();
            MutablePlan subPlan = resolveAcquire(
                    targetStack, targetKey, remaining, depth, visiting, allowDirectBuy, subStock);
            if (subPlan == null) {
                return null;
            }
            if (stock != null && subStock != null) {
                stock.copyFrom(subStock);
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
        ShopMaterialStock bestStock = null;

        if (allowDirectBuy) {
            ShopServerProfile.CachedShopItem direct = findBuyableInShop(profile, targetStack);
            if (direct != null) {
                ItemStack sample = ShopItemMatcher.buildSampleFromCache(direct);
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
                        List.of());
                bestPlan = leaf;
                bestStock = stock == null ? null : stock.copy();
            }
        }

        List<CraftRecipeDef> candidates = recipesByOutput.get(targetKey);
        if (candidates != null && !candidates.isEmpty()) {
            for (CraftRecipeDef def : candidates) {
                ShopMaterialStock candidateStock = stock == null ? null : stock.copy();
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
        if (bestPlan != null && stock != null && bestStock != null) {
            stock.copyFrom(bestStock);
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
        ShopMaterialStock selectionStock = stock == null ? null : stock.copy();

        for (List<ItemStack> options : def.slotOptions()) {
            if (options == null || options.isEmpty()) {
                chosenPattern.add(ItemStack.EMPTY);
                continue;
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
                ShopMaterialStock optStock = selectionStock == null ? null : selectionStock.copy();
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
            if (selectionStock != null && bestSubStock != null) {
                selectionStock.copyFrom(bestSubStock);
            }
            chosenPattern.add(bestOption);
            chosenSamples.putIfAbsent(bestKey, bestOption);
            chosenSlotCounts.merge(bestKey, 1, Integer::sum);
        }

        if (chosenSlotCounts.isEmpty()) {
            return null;
        }

        ShopMaterialStock commitStock = stock == null ? null : stock.copy();
        MutablePlan combined = new MutablePlan();
        combined.producedCount = craftTimes * outPerCraft;
        combined.depthCost = 1;
        List<PlanNode> treeChildren = new ArrayList<>(chosenSlotCounts.size());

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

        if (stock != null && commitStock != null) {
            stock.copyFrom(commitStock);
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

        void mergeFrom(MutablePlan other) {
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
