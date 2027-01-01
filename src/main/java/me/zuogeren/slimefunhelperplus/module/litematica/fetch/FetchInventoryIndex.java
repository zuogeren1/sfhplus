package me.zuogeren.slimefunhelperplus.module.litematica.fetch;

import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.materials.MaterialListEntry;
import fi.dy.masa.litematica.materials.MaterialListUtils;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import me.matl114.hacks.modules.inv.ChestHistory;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialListUi;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialListUi.MissingItemNeed;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import me.zuogeren.slimefunhelperplus.util.craft.CraftRecipeDef;
import me.zuogeren.slimefunhelperplus.util.craft.CraftingRecipeIndex;
import net.minecraft.client.Minecraft;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 基于 {@link FetchWhitelistStore} 与宿主 {@link ChestHistory} 汇总半径范围内的可用库存，
 * 并与 Litematica 材料列表比对生成直取/缺料预览。
 */
public final class FetchInventoryIndex {
    public enum MatchKind {
        LOOSE,
        SHULKER_WITH_ITEM
    }

    public record ContainerSource(ContainerPosition position, MatchKind kind, int count, double distSqr) {}

    public record ItemStock(int looseCount, int shulkerCount, List<ContainerSource> sources) {
        public int totalCount() {
            return looseCount + shulkerCount;
        }

        public int containerCount() {
            Set<ContainerPosition> unique = new HashSet<>();
            for (ContainerSource s : sources) {
                unique.add(s.position());
            }
            return unique.size();
        }
    }

    public enum PlanRowKind {
        DIRECT_FETCH,
        CRAFT_FROM_WAREHOUSE,
        MISSING
    }

    public static final class PlanRow {
        public final PlanRowKind kind;
        public final ItemStack sample;
        public final String cacheKey;
        public final String displayName;
        public final int shortage;
        public final int availableInInv;
        public final int directTakenBefore;
        public final int warehouseLoose;
        public final int warehouseShulker;
        public final int warehouseContainers;
        public final boolean hasCraftRecipe;
        @Nullable
        public final WarehouseCraftPlanner.WarehouseCraftPlan craftPlan;
        public boolean selected;
        public int fetchAmount;

        PlanRow(
                PlanRowKind kind,
                ItemStack sample,
                String cacheKey,
                String displayName,
                int shortage,
                int availableInInv,
                int warehouseLoose,
                int warehouseShulker,
                int warehouseContainers,
                boolean hasCraftRecipe,
                @Nullable WarehouseCraftPlanner.WarehouseCraftPlan craftPlan) {
            this(
                    kind,
                    sample,
                    cacheKey,
                    displayName,
                    shortage,
                    availableInInv,
                    0,
                    warehouseLoose,
                    warehouseShulker,
                    warehouseContainers,
                    hasCraftRecipe,
                    craftPlan);
        }

        PlanRow(
                PlanRowKind kind,
                ItemStack sample,
                String cacheKey,
                String displayName,
                int shortage,
                int availableInInv,
                int directTakenBefore,
                int warehouseLoose,
                int warehouseShulker,
                int warehouseContainers,
                boolean hasCraftRecipe,
                @Nullable WarehouseCraftPlanner.WarehouseCraftPlan craftPlan) {
            this.kind = kind;
            this.sample = sample.copyWithCount(1);
            this.cacheKey = cacheKey;
            this.displayName = displayName;
            this.shortage = shortage;
            this.availableInInv = availableInInv;
            this.directTakenBefore = Math.max(0, directTakenBefore);
            this.warehouseLoose = warehouseLoose;
            this.warehouseShulker = warehouseShulker;
            this.warehouseContainers = warehouseContainers;
            this.hasCraftRecipe = hasCraftRecipe;
            this.craftPlan = craftPlan;
            int totalWarehouse = warehouseLoose + warehouseShulker;
            if (kind == PlanRowKind.DIRECT_FETCH) {
                this.fetchAmount = Math.min(shortage, totalWarehouse);
                this.selected = this.fetchAmount > 0;
            } else if (kind == PlanRowKind.CRAFT_FROM_WAREHOUSE && craftPlan != null) {
                this.fetchAmount = Math.max(0, craftPlan.requestedAmount());
                this.selected = this.fetchAmount > 0 && craftPlan.fullyCovered();
            } else {
                this.fetchAmount = 0;
                this.selected = false;
            }
        }

        public int warehouseTotal() {
            return warehouseLoose + warehouseShulker;
        }
    }

    public record WarehouseEmptyShulker(
            String cacheKey, ItemStack sample, int count, Set<ContainerPosition> containers) {}

    public record PlanSnapshot(
            int totalWhitelistInDim,
            int inRadiusContainers,
            int recordedInRadius,
            int unrecordedInRadius,
            List<PlanRow> rows,
            Map<String, Integer> warehouseCounts,
            List<WarehouseEmptyShulker> warehouseEmptyShulkers,
            int dumpDeductedCount) {}

    public record ShulkerPrepResult(
            int selectedSlots,
            int selectedBoxes,
            int allSlots,
            int allBoxes,
            int usableEmptyBoxesInInv,
            int schematicReservedBoxesInInv,
            int deficit,
            int warehouseEmptyBoxesCount,
            List<MaterialFetchEngine.FetchGoalRequest> warehouseEmptyBoxRequests,
            @Nullable WarehouseCraftPlanner.WarehouseCraftPlan plan,
            List<MaterialFetchEngine.FetchGoalRequest> warehouseFetchRequests,
            Map<String, Integer> reservedCounts,
            Map<String, Integer> invSchematicShulkerReserved,
            boolean usesCarriedShulker) {
        public int totalAutoSuppliedBoxes() {
            return warehouseEmptyBoxesCount + (plan != null ? plan.expectedProduced() : 0);
        }

        public List<MaterialFetchEngine.FetchGoalRequest> allPrepFetchRequests() {
            if (warehouseEmptyBoxRequests.isEmpty()) {
                return warehouseFetchRequests;
            }
            if (warehouseFetchRequests.isEmpty()) {
                return warehouseEmptyBoxRequests;
            }
            List<MaterialFetchEngine.FetchGoalRequest> all =
                    new ArrayList<>(warehouseEmptyBoxRequests.size() + warehouseFetchRequests.size());
            all.addAll(warehouseEmptyBoxRequests);
            all.addAll(warehouseFetchRequests);
            return List.copyOf(all);
        }
    }

    private FetchInventoryIndex() {}

    public static Map<String, ItemStock> buildStockIndex(
            Minecraft mc,
            FetchWhitelistStore whitelist,
            Vec3 anchorPos,
            double radius,
            boolean includeShulkers,
            @Nullable Set<ContainerPosition> excluded) {
        if (mc == null || mc.level == null || ChestHistory.INSTANCE == null) {
            return Map.of();
        }
        List<ContainerPosition> candidates = whitelist.queryInRadius(mc.level.dimension(), anchorPos, radius);
        Map<String, List<ContainerSource>> sourceMap = new LinkedHashMap<>();
        Map<String, int[]> countsMap = new LinkedHashMap<>();
        for (ContainerPosition pos : candidates) {
            if (excluded != null && excluded.contains(pos)) {
                continue;
            }
            ChestHistory.Entry entry = ChestHistory.INSTANCE.getEntry(pos);
            if (entry == null || entry.getInventory() == null) {
                continue;
            }
            Container inv = entry.getInventory();
            double distSqr = anchorPos == null ? 0.0D : pos.getCenterPosition().distanceToSqr(anchorPos);
            Map<String, Integer> looseInChest = new LinkedHashMap<>();
            Map<String, Integer> shulkerInChest = new LinkedHashMap<>();
            scanContainerCounts(inv, includeShulkers, looseInChest, shulkerInChest);
            for (Map.Entry<String, Integer> e : looseInChest.entrySet()) {
                int[] c = countsMap.computeIfAbsent(e.getKey(), k -> new int[2]);
                c[0] += e.getValue();
                sourceMap.computeIfAbsent(e.getKey(), k -> new ArrayList<>())
                        .add(new ContainerSource(pos, MatchKind.LOOSE, e.getValue(), distSqr));
            }
            for (Map.Entry<String, Integer> e : shulkerInChest.entrySet()) {
                int[] c = countsMap.computeIfAbsent(e.getKey(), k -> new int[2]);
                c[1] += e.getValue();
                sourceMap.computeIfAbsent(e.getKey(), k -> new ArrayList<>())
                        .add(new ContainerSource(pos, MatchKind.SHULKER_WITH_ITEM, e.getValue(), distSqr));
            }
        }
        Map<String, ItemStock> result = new LinkedHashMap<>();
        for (Map.Entry<String, int[]> e : countsMap.entrySet()) {
            List<ContainerSource> sources = sourceMap.get(e.getKey());
            if (sources != null) {
                sources.sort(Comparator.comparingInt((ContainerSource s) -> s.kind().ordinal())
                        .thenComparingDouble(ContainerSource::distSqr));
            } else {
                sources = List.of();
            }
            result.put(e.getKey(), new ItemStock(e.getValue()[0], e.getValue()[1], sources));
        }
        return result;
    }

    public static PlanSnapshot buildPlan(
            Minecraft mc,
            FetchWhitelistStore whitelist,
            @Nullable MaterialListBase materialList,
            Vec3 anchorPos,
            double radius,
            boolean includeShulkers) {
        return buildPlan(mc, whitelist, materialList, anchorPos, radius, includeShulkers, false);
    }

    public static PlanSnapshot buildPlan(
            Minecraft mc,
            FetchWhitelistStore whitelist,
            @Nullable MaterialListBase materialList,
            Vec3 anchorPos,
            double radius,
            boolean includeShulkers,
            boolean enableAutoCraft) {
        return buildPlan(mc, whitelist, materialList, anchorPos, radius, includeShulkers, enableAutoCraft, null);
    }

    /**
     * 读取卸货容器在 {@link ChestHistory} 缓存中的全部物品数量（包含容器散装格与容器内非空潜影盒里的物品），
     * 用于把已收集并存入卸货容器的材料直接计入「已有」并从投影缺口中扣减。
     */
    public static Map<String, Integer> collectDumpChestCounts(
            @Nullable Minecraft mc, @Nullable ContainerPosition dumpChest) {
        if (mc == null || mc.level == null || dumpChest == null || ChestHistory.INSTANCE == null) {
            return Map.of();
        }
        ChestHistory.Entry entry = ChestHistory.INSTANCE.getEntry(dumpChest);
        if (entry == null || entry.getInventory() == null) {
            return Map.of();
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        scanContainerCounts(entry.getInventory(), true, counts, counts);
        return counts.isEmpty() ? Map.of() : counts;
    }

    private static void scanContainerCounts(
            Container inv,
            boolean includeShulkers,
            Map<String, Integer> looseOut,
            Map<String, Integer> shulkerOut) {
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            // 非空潜影盒不计入散装库存（只索引其盒内物品），避免把装箱盒子本身误计为材料或空盒
            boolean isShulker = ShulkerBoxUtils.isShulkerBox(stack);
            if (!isShulker || ShulkerBoxUtils.isEmptyShulkerBox(stack)) {
                String key = ItemMatchUtils.toCacheKey(stack);
                if (!key.isEmpty()) {
                    looseOut.merge(key, stack.getCount(), Integer::sum);
                }
            }
            if (includeShulkers && isShulker && ShulkerBoxUtils.isNonEmptyShulkerBox(stack)) {
                for (ItemStack inside : ShulkerBoxUtils.readShulkerContents(stack)) {
                    if (inside == null || inside.isEmpty()) {
                        continue;
                    }
                    String insideKey = ItemMatchUtils.toCacheKey(inside);
                    if (!insideKey.isEmpty()) {
                        shulkerOut.merge(insideKey, inside.getCount(), Integer::sum);
                    }
                }
            }
        }
    }

    public static PlanSnapshot buildPlan(
            Minecraft mc,
            FetchWhitelistStore whitelist,
            @Nullable MaterialListBase materialList,
            Vec3 anchorPos,
            double radius,
            boolean includeShulkers,
            boolean enableAutoCraft,
            @Nullable Set<ContainerPosition> excluded) {
        return buildPlan(
                mc, whitelist, materialList, anchorPos, radius, includeShulkers, enableAutoCraft, excluded, null);
    }

    public static PlanSnapshot buildPlan(
            Minecraft mc,
            FetchWhitelistStore whitelist,
            @Nullable MaterialListBase materialList,
            Vec3 anchorPos,
            double radius,
            boolean includeShulkers,
            boolean enableAutoCraft,
            @Nullable Set<ContainerPosition> excluded,
            @Nullable ContainerPosition dumpChest) {
        if (mc == null || mc.level == null || mc.player == null) {
            return new PlanSnapshot(0, 0, 0, 0, List.of(), Map.of(), List.of(), 0);
        }
        whitelist.pruneLoadedContainers(mc);
        int totalInDim = whitelist.getForDimension(mc.level.dimension()).size();
        List<ContainerPosition> inRadius = whitelist.queryInRadius(mc.level.dimension(), anchorPos, radius);
        int recorded = 0;
        int unrecorded = 0;
        for (ContainerPosition pos : inRadius) {
            if (FetchWhitelistStore.isRecordedInChestHistory(pos)) {
                recorded++;
            } else {
                unrecorded++;
            }
        }
        if (dumpChest != null
                && !inRadius.contains(dumpChest)
                && (radius <= 0.0D
                        || anchorPos == null
                        || dumpChest.getCenterPosition().distanceToSqr(anchorPos) <= radius * radius)) {
            if (FetchWhitelistStore.isRecordedInChestHistory(dumpChest)) {
                recorded++;
            } else {
                unrecorded++;
            }
        }
        if (materialList == null) {
            return new PlanSnapshot(
                    totalInDim, inRadius.size(), recorded, unrecorded, List.of(), Map.of(), List.of(), 0);
        }

        MaterialListUtils.updateAvailableCounts(materialList.getMaterialsAll(), mc.player);
        Map<String, Integer> dumpPool = new HashMap<>(collectDumpChestCounts(mc, dumpChest));
        int totalDumpDeducted = 0;
        Map<String, ItemStock> stock = buildStockIndex(mc, whitelist, anchorPos, radius, includeShulkers, excluded);
        List<WarehouseEmptyShulker> emptyShulkers =
                collectWarehouseEmptyShulkers(mc, whitelist, anchorPos, radius, excluded);
        WarehouseCraftPlanner craftPlanner = enableAutoCraft ? new WarehouseCraftPlanner(mc) : null;
        Set<String> craftableKeys = collectCraftableOutputKeys(mc);

        // 先为直取行预留仓库库存，剩余余量再分配给需要自动合成的行，避免同一份原料重复承诺；
        // 备盒材料仅统计散装库存，保证现场合盒时取回的潜影壳与木料可直接留在背包散装格内使用
        Map<String, Integer> rawWarehouseLooseCounts = new LinkedHashMap<>();
        Map<String, Integer> craftPool = new LinkedHashMap<>();
        for (Map.Entry<String, ItemStock> e : stock.entrySet()) {
            int total = e.getValue().totalCount();
            if (e.getValue().looseCount() > 0) {
                rawWarehouseLooseCounts.put(e.getKey(), e.getValue().looseCount());
            }
            craftPool.put(e.getKey(), total);
        }

        List<PlanRow> directRows = new ArrayList<>();
        List<PlanRow> pendingCraftRows = new ArrayList<>();
        List<PlanRow> craftRows = new ArrayList<>();
        List<PlanRow> missingRows = new ArrayList<>();
        for (MissingItemNeed need : LitematicaMaterialListUi.collectRawMissingNeeds(materialList)) {
            int invAvail = need.invAvail();
            int rawShortage = need.rawShortage();
            ItemStack sample = need.sample();
            String cacheKey = need.cacheKey();
            int dumpHave = dumpPool.getOrDefault(cacheKey, 0);
            int dumpUsed = Math.min(rawShortage, Math.max(0, dumpHave));
            if (dumpUsed > 0) {
                dumpPool.put(cacheKey, dumpHave - dumpUsed);
                totalDumpDeducted += dumpUsed;
            }
            int shortage = rawShortage - dumpUsed;
            if (shortage <= 0) {
                continue;
            }
            int combinedAvail = invAvail + dumpUsed;
            String label = ItemMatchUtils.displayLabel(sample);
            ItemStock itemStock = stock.get(cacheKey);
            int loose = itemStock == null ? 0 : itemStock.looseCount();
            int shulker = itemStock == null ? 0 : itemStock.shulkerCount();
            int containers = itemStock == null ? 0 : itemStock.containerCount();
            int total = loose + shulker;
            boolean hasRecipe = !cacheKey.isEmpty() && craftableKeys.contains(cacheKey);
            if (total > 0) {
                int reserved = Math.min(shortage, total);
                int prev = craftPool.getOrDefault(cacheKey, 0);
                craftPool.put(cacheKey, Math.max(0, prev - reserved));
                directRows.add(new PlanRow(
                        PlanRowKind.DIRECT_FETCH,
                        sample,
                        cacheKey,
                        label,
                        shortage,
                        combinedAvail,
                        loose,
                        shulker,
                        containers,
                        hasRecipe,
                        null));
                int remainder = shortage - reserved;
                if (remainder > 0) {
                    // 仓库现货不足以一次直取齐时，把直取后的余下缺口同步送入自动合成/缺料分析，避免拆成两轮收集
                    pendingCraftRows.add(new PlanRow(
                            PlanRowKind.MISSING,
                            sample,
                            cacheKey,
                            label,
                            remainder,
                            combinedAvail + reserved,
                            reserved,
                            0,
                            0,
                            0,
                            hasRecipe,
                            null));
                }
            } else {
                pendingCraftRows.add(new PlanRow(
                        PlanRowKind.MISSING,
                        sample,
                        cacheKey,
                        label,
                        shortage,
                        combinedAvail,
                        0,
                        0,
                        0,
                        hasRecipe,
                        null));
            }
        }

        // 两阶段规划：先让所有可完整合成的行扣减共享库存池，再基于最终剩余库存为缺料行生成一致的分析树
        List<PlanRow> unresolvedRows = new ArrayList<>();
        for (PlanRow pending : pendingCraftRows) {
            WarehouseCraftPlanner.WarehouseCraftPlan plan =
                    (craftPlanner != null && pending.hasCraftRecipe)
                            ? craftPlanner.plan(pending.sample, pending.cacheKey, pending.shortage, craftPool)
                            : null;
            if (plan != null && plan.fullyCovered()) {
                craftRows.add(new PlanRow(
                        PlanRowKind.CRAFT_FROM_WAREHOUSE,
                        pending.sample,
                        pending.cacheKey,
                        pending.displayName,
                        pending.shortage,
                        pending.availableInInv,
                        pending.directTakenBefore,
                        0,
                        0,
                        0,
                        true,
                        plan));
            } else {
                unresolvedRows.add(pending);
            }
        }

        for (PlanRow pending : unresolvedRows) {
            WarehouseCraftPlanner.WarehouseCraftPlan partialPlan =
                    (craftPlanner != null && pending.hasCraftRecipe)
                            ? craftPlanner.plan(pending.sample, pending.cacheKey, pending.shortage, craftPool)
                            : null;
            missingRows.add(new PlanRow(
                    PlanRowKind.MISSING,
                    pending.sample,
                    pending.cacheKey,
                    pending.displayName,
                    pending.shortage,
                    pending.availableInInv,
                    pending.directTakenBefore,
                    0,
                    0,
                    0,
                    pending.hasCraftRecipe,
                    partialPlan));
        }

        directRows.sort(Comparator.comparingInt((PlanRow r) -> r.shortage).reversed());
        craftRows.sort(Comparator.comparingInt((PlanRow r) -> r.shortage).reversed());
        missingRows.sort(Comparator.comparing((PlanRow r) -> !r.hasCraftRecipe)
                .thenComparing(Comparator.comparingInt((PlanRow r) -> r.shortage).reversed()));

        List<PlanRow> combined = new ArrayList<>(directRows.size() + craftRows.size() + missingRows.size());
        combined.addAll(directRows);
        combined.addAll(craftRows);
        combined.addAll(missingRows);
        return new PlanSnapshot(
                totalInDim,
                inRadius.size(),
                recorded,
                unrecorded,
                combined,
                Map.copyOf(rawWarehouseLooseCounts),
                emptyShulkers,
                totalDumpDeducted);
    }

    private static List<WarehouseEmptyShulker> collectWarehouseEmptyShulkers(
            Minecraft mc,
            FetchWhitelistStore whitelist,
            Vec3 anchorPos,
            double radius,
            @Nullable Set<ContainerPosition> excluded) {
        if (mc.level == null) {
            return List.of();
        }
        List<ContainerPosition> candidates = whitelist.queryInRadius(mc.level.dimension(), anchorPos, radius);
        return collectWarehouseEmptyShulkers(
                mc, candidates, pos -> excluded == null || !excluded.contains(pos));
    }

    /** 遍历指定容器集合在 {@link ChestHistory} 中的缓存，汇总可用空潜影盒的种类、数量与来源容器。 */
    public static List<WarehouseEmptyShulker> collectWarehouseEmptyShulkers(
            Minecraft mc,
            List<ContainerPosition> candidates,
            @Nullable Predicate<ContainerPosition> containerFilter) {
        if (mc == null || mc.level == null || ChestHistory.INSTANCE == null || candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, ItemStack> samples = new LinkedHashMap<>();
        Map<String, Set<ContainerPosition>> containers = new LinkedHashMap<>();
        for (ContainerPosition pos : candidates) {
            if (pos == null || (containerFilter != null && !containerFilter.test(pos))) {
                continue;
            }
            ChestHistory.Entry entry = ChestHistory.INSTANCE.getEntry(pos);
            if (entry == null || entry.getInventory() == null) {
                continue;
            }
            Container inv = entry.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack stack = inv.getItem(i);
                if (stack == null
                        || stack.isEmpty()
                        || ItemMatchUtils.getSlimefunId(stack) != null
                        || !ShulkerBoxUtils.isEmptyShulkerBox(stack)) {
                    continue;
                }
                String key = ItemMatchUtils.toCacheKey(stack);
                if (key.isEmpty()) {
                    continue;
                }
                counts.merge(key, Math.max(1, stack.getCount()), Integer::sum);
                samples.putIfAbsent(key, stack.copyWithCount(1));
                containers.computeIfAbsent(key, k -> new HashSet<>()).add(pos);
            }
        }
        if (counts.isEmpty()) {
            return List.of();
        }
        List<WarehouseEmptyShulker> out = new ArrayList<>(counts.size());
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            Set<ContainerPosition> locs = containers.getOrDefault(e.getKey(), Set.of());
            out.add(new WarehouseEmptyShulker(
                    e.getKey(), samples.get(e.getKey()), e.getValue(), Set.copyOf(locs)));
        }
        return List.copyOf(out);
    }

    /**
     * 估算当前勾选收集项所需空潜影盒数，扣除投影材料自身占用的潜影盒后，
     * 优先从仓库已有空盒中分配，剩余缺口再结合背包未占用原料、随身潜影盒与仓库剩余库存规划补合方案。
     *
     * <p>背包已计入蓝图可用量的潜影盒、箱子、木板、原木会被提前扣减，避免备盒误用蓝图材料。
     */
    public static ShulkerPrepResult computeShulkerPrep(
            @Nullable Minecraft mc,
            @Nullable MaterialListBase materialList,
            List<PlanRow> rows,
            Map<String, Integer> warehouseCounts,
            int emptyShulkerCount,
            @Nullable WarehouseCraftPlanner cachedPlanner) {
        return ShulkerPrepEstimator.computeShulkerPrep(
                mc, materialList, rows, warehouseCounts, emptyShulkerCount, cachedPlanner);
    }

    public static ShulkerPrepResult computeShulkerPrep(
            @Nullable Minecraft mc,
            @Nullable MaterialListBase materialList,
            List<PlanRow> rows,
            Map<String, Integer> warehouseCounts,
            List<WarehouseEmptyShulker> warehouseEmptyShulkers,
            int emptyShulkerCount,
            @Nullable WarehouseCraftPlanner cachedPlanner,
            boolean allowAutoFind) {
        return ShulkerPrepEstimator.computeShulkerPrep(
                mc,
                materialList,
                rows,
                warehouseCounts,
                warehouseEmptyShulkers,
                emptyShulkerCount,
                cachedPlanner,
                allowAutoFind);
    }

    private static Set<String> collectCraftableOutputKeys(Minecraft mc) {
        Set<String> keys = new HashSet<>();
        try {
            for (CraftRecipeDef def : CraftingRecipeIndex.collectCraftingRecipes(mc)) {
                if (def.outputCacheKey() != null && !def.outputCacheKey().isEmpty()) {
                    keys.add(def.outputCacheKey());
                }
            }
        } catch (Throwable ignored) {
        }
        return keys;
    }
}
