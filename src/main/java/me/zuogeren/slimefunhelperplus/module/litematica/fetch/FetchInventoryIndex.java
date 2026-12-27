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
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import me.zuogeren.slimefunhelperplus.util.craft.CraftRecipeDef;
import me.zuogeren.slimefunhelperplus.util.craft.CraftingRecipeIndex;
import net.minecraft.client.Minecraft;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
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
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack stack = inv.getItem(i);
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                // 非空潜影盒不计入散装库存（只索引其盒内物品），避免空盒查找或投影潜影盒材料误拿装满物品的盒子
                boolean isShulker = ShulkerBoxUtils.isShulkerBox(stack);
                if (!isShulker || ShulkerBoxUtils.isEmptyShulkerBox(stack)) {
                    String key = ItemMatchUtils.toCacheKey(stack);
                    if (!key.isEmpty()) {
                        looseInChest.merge(key, stack.getCount(), Integer::sum);
                    }
                }
                if (includeShulkers && isShulker && ShulkerBoxUtils.isNonEmptyShulkerBox(stack)) {
                    for (ItemStack inside : ShulkerBoxUtils.readShulkerContents(stack)) {
                        if (inside == null || inside.isEmpty()) {
                            continue;
                        }
                        String insideKey = ItemMatchUtils.toCacheKey(inside);
                        if (!insideKey.isEmpty()) {
                            shulkerInChest.merge(insideKey, inside.getCount(), Integer::sum);
                        }
                    }
                }
            }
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
        Container inv = entry.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            // 非空潜影盒只统计其盒内物品，避免把用来装箱的盒子本身误计为投影所需潜影盒材料
            boolean isShulker = ShulkerBoxUtils.isShulkerBox(stack);
            if (!isShulker || ShulkerBoxUtils.isEmptyShulkerBox(stack)) {
                String key = ItemMatchUtils.toCacheKey(stack);
                if (!key.isEmpty()) {
                    counts.merge(key, stack.getCount(), Integer::sum);
                }
            }
            if (isShulker && ShulkerBoxUtils.isNonEmptyShulkerBox(stack)) {
                for (ItemStack inside : ShulkerBoxUtils.readShulkerContents(stack)) {
                    if (inside == null || inside.isEmpty()) {
                        continue;
                    }
                    String insideKey = ItemMatchUtils.toCacheKey(inside);
                    if (!insideKey.isEmpty()) {
                        counts.merge(insideKey, inside.getCount(), Integer::sum);
                    }
                }
            }
        }
        return counts.isEmpty() ? Map.of() : counts;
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
        int multiplier = Math.max(1, materialList.getMultiplier());
        List<MaterialListEntry> missing = materialList.getMaterialsMissingOnly(true);
        for (MaterialListEntry entry : missing) {
            if (entry == null || entry.getStack() == null || entry.getStack().isEmpty()) {
                continue;
            }
            int targetMissing = multiplier == 1
                    ? entry.getCountMissing()
                    : entry.getCountTotal() * multiplier;
            int invAvail = Math.max(0, entry.getCountAvailable());
            int rawShortage = Math.max(0, targetMissing - invAvail);
            if (rawShortage <= 0) {
                continue;
            }
            ItemStack sample = entry.getStack();
            String cacheKey = ItemMatchUtils.toCacheKey(sample);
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
        return computeShulkerPrep(
                mc, materialList, rows, warehouseCounts, List.of(), emptyShulkerCount, cachedPlanner, true);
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
        // 同时估算「合成后成品」与「合成前已取出的全部原始材料」所需格数，取较大值作为装箱需求上限
        int selFinalSlots = 0;
        int allFinalSlots = 0;
        Map<String, Integer> selRawCounts = new HashMap<>();
        Map<String, Integer> allRawCounts = new HashMap<>();
        Map<String, Integer> rawMaxStackByKey = new HashMap<>();
        for (PlanRow row : rows) {
            if (row.kind == PlanRowKind.MISSING || row.fetchAmount <= 0) {
                continue;
            }
            if (!ShulkerBoxUtils.isShulkerBox(row.sample)) {
                int maxStack = Math.max(1, row.sample.getMaxStackSize());
                int count = (row.kind == PlanRowKind.CRAFT_FROM_WAREHOUSE && row.craftPlan != null)
                        ? Math.max(row.fetchAmount, row.craftPlan.expectedProduced())
                        : row.fetchAmount;
                int slots = (count + maxStack - 1) / maxStack;
                allFinalSlots += slots;
                if (row.selected) {
                    selFinalSlots += slots;
                }
            }
            if (row.kind == PlanRowKind.DIRECT_FETCH) {
                if (!ShulkerBoxUtils.isShulkerBox(row.sample) && !row.cacheKey.isEmpty()) {
                    rawMaxStackByKey.putIfAbsent(row.cacheKey, Math.max(1, row.sample.getMaxStackSize()));
                    allRawCounts.merge(row.cacheKey, row.fetchAmount, Integer::sum);
                    if (row.selected) {
                        selRawCounts.merge(row.cacheKey, row.fetchAmount, Integer::sum);
                    }
                }
            } else if (row.kind == PlanRowKind.CRAFT_FROM_WAREHOUSE && row.craftPlan != null) {
                for (WarehouseCraftPlanner.RawNeed raw : row.craftPlan.rawNeeds()) {
                    if (raw.count() <= 0
                            || raw.cacheKey().isEmpty()
                            || ShulkerBoxUtils.isShulkerBox(raw.sample())) {
                        continue;
                    }
                    rawMaxStackByKey.putIfAbsent(raw.cacheKey(), Math.max(1, raw.sample().getMaxStackSize()));
                    allRawCounts.merge(raw.cacheKey(), raw.count(), Integer::sum);
                    if (row.selected) {
                        selRawCounts.merge(raw.cacheKey(), raw.count(), Integer::sum);
                    }
                }
            }
        }
        int selSlots = Math.max(selFinalSlots, countMergedSlots(selRawCounts, rawMaxStackByKey));
        int allSlots = Math.max(allFinalSlots, countMergedSlots(allRawCounts, rawMaxStackByKey));
        int selBoxes = selSlots <= 0 ? 0 : (selSlots + 26) / 27;
        int allBoxes = allSlots <= 0 ? 0 : (allSlots + 26) / 27;

        // 统计背包里已属于投影材料本身的潜影盒数量，禁止拿它们充当装箱空盒
        Map<String, Integer> invSchematicShulkerReserved =
                collectSchematicShulkerReservedInInv(mc, materialList);
        Set<String> allSchematicShulkerKeys = collectAllSchematicShulkerKeys(materialList, rows);
        int usableEmptyInInv = emptyShulkerCount;
        int reservedBoxesInInv = 0;
        if (mc != null && mc.player != null) {
            Map<String, Integer> invEmptyByKey = new HashMap<>();
            for (int i = 0; i < 36; i++) {
                ItemStack st = mc.player.getInventory().getItem(i);
                if (!st.isEmpty()
                        && ItemMatchUtils.getSlimefunId(st) == null
                        && ShulkerBoxUtils.isEmptyShulkerBox(st)) {
                    String k = ItemMatchUtils.toCacheKey(st);
                    if (!k.isEmpty()) {
                        invEmptyByKey.merge(k, Math.max(1, st.getCount()), Integer::sum);
                    }
                }
            }
            usableEmptyInInv = 0;
            for (Map.Entry<String, Integer> e : invEmptyByKey.entrySet()) {
                int reservedHere = Math.min(e.getValue(), invSchematicShulkerReserved.getOrDefault(e.getKey(), 0));
                reservedBoxesInInv += reservedHere;
                usableEmptyInInv += (e.getValue() - reservedHere);
            }
        }

        int deficit = Math.max(0, selBoxes - usableEmptyInInv);
        if (deficit <= 0 || mc == null || mc.player == null) {
            return new ShulkerPrepResult(
                    selSlots,
                    selBoxes,
                    allSlots,
                    allBoxes,
                    usableEmptyInInv,
                    reservedBoxesInInv,
                    deficit,
                    0,
                    List.of(),
                    null,
                    List.of(),
                    Map.of(),
                    Map.copyOf(invSchematicShulkerReserved),
                    false);
        }

        // 优先级 1：开启自动寻找时，先从仓库已有空潜影盒中扣除投影所需潜影盒后分配
        List<MaterialFetchEngine.FetchGoalRequest> emptyBoxReqs = new ArrayList<>();
        int emptyBoxesFound = 0;
        if (allowAutoFind && warehouseEmptyShulkers != null && !warehouseEmptyShulkers.isEmpty()) {
            Map<String, Integer> availBoxes = new LinkedHashMap<>();
            Map<String, ItemStack> boxSamples = new LinkedHashMap<>();
            for (WarehouseEmptyShulker w : warehouseEmptyShulkers) {
                if (w.count() > 0) {
                    availBoxes.merge(w.cacheKey(), w.count(), Integer::sum);
                    boxSamples.putIfAbsent(w.cacheKey(), w.sample());
                }
            }
            for (PlanRow row : rows) {
                if (!row.selected) {
                    continue;
                }
                if (row.kind == PlanRowKind.DIRECT_FETCH
                        && row.fetchAmount > 0
                        && ShulkerBoxUtils.isShulkerBox(row.sample)) {
                    decrementPool(availBoxes, row.cacheKey, row.fetchAmount);
                } else if (row.kind == PlanRowKind.CRAFT_FROM_WAREHOUSE
                        && row.craftPlan != null
                        && row.craftPlan.fullyCovered()) {
                    for (WarehouseCraftPlanner.RawNeed raw : row.craftPlan.rawNeeds()) {
                        if (ShulkerBoxUtils.isShulkerBox(raw.sample())) {
                            decrementPool(availBoxes, raw.cacheKey(), raw.count());
                        }
                    }
                }
            }
            // 优先选投影未用到的潜影盒颜色，再按库存从多到少分配
            List<Map.Entry<String, Integer>> sortedBoxes = new ArrayList<>(availBoxes.entrySet());
            sortedBoxes.sort(Comparator.comparing((Map.Entry<String, Integer> e) ->
                            allSchematicShulkerKeys.contains(e.getKey()))
                    .thenComparing(Comparator.comparingInt((Map.Entry<String, Integer> e) -> e.getValue())
                            .reversed()));
            for (Map.Entry<String, Integer> e : sortedBoxes) {
                if (emptyBoxesFound >= deficit) {
                    break;
                }
                int avail = e.getValue();
                if (avail <= 0) {
                    continue;
                }
                int take = Math.min(avail, deficit - emptyBoxesFound);
                ItemStack sample = boxSamples.get(e.getKey());
                if (sample != null && take > 0) {
                    emptyBoxReqs.add(new MaterialFetchEngine.FetchGoalRequest(
                            e.getKey(), sample, ItemMatchUtils.displayLabel(sample), take));
                    emptyBoxesFound += take;
                }
            }
        }

        int craftDeficit = Math.max(0, deficit - emptyBoxesFound);
        if (craftDeficit <= 0) {
            return new ShulkerPrepResult(
                    selSlots,
                    selBoxes,
                    allSlots,
                    allBoxes,
                    usableEmptyInInv,
                    reservedBoxesInInv,
                    deficit,
                    emptyBoxesFound,
                    List.copyOf(emptyBoxReqs),
                    null,
                    List.of(),
                    Map.of(),
                    Map.copyOf(invSchematicShulkerReserved),
                    false);
        }

        // 优先级 2：仓库已有空盒仍不够时，规划现场合盒材料（箱子/木板/原木 + 潜影壳）
        Map<String, Integer> unreservedInv = collectUnreservedShulkerIngredientsInInv(mc, materialList);
        Map<String, Integer> carriedShulkerInv =
                allowAutoFind ? collectShulkerIngredientsInCarriedShulkers(mc) : Map.of();
        Map<String, Integer> combinedPool = new HashMap<>();
        if (allowAutoFind) {
            combinedPool.putAll(warehouseCounts);
            for (PlanRow row : rows) {
                if (!row.selected) {
                    continue;
                }
                if (row.kind == PlanRowKind.DIRECT_FETCH && row.fetchAmount > 0) {
                    decrementPool(combinedPool, row.cacheKey, row.fetchAmount);
                } else if (row.kind == PlanRowKind.CRAFT_FROM_WAREHOUSE
                        && row.craftPlan != null
                        && row.craftPlan.fullyCovered()) {
                    for (WarehouseCraftPlanner.RawNeed raw : row.craftPlan.rawNeeds()) {
                        decrementPool(combinedPool, raw.cacheKey(), raw.count());
                    }
                }
            }
            for (Map.Entry<String, Integer> e : carriedShulkerInv.entrySet()) {
                combinedPool.merge(e.getKey(), e.getValue(), Integer::sum);
            }
        }
        for (Map.Entry<String, Integer> e : unreservedInv.entrySet()) {
            combinedPool.merge(e.getKey(), e.getValue(), Integer::sum);
        }

        WarehouseCraftPlanner planner = cachedPlanner != null ? cachedPlanner : new WarehouseCraftPlanner(mc);
        WarehouseCraftPlanner.WarehouseCraftPlan plan = planner.planUpfrontShulkerBoxes(craftDeficit, combinedPool);
        if (plan == null || !plan.fullyCovered()) {
            return new ShulkerPrepResult(
                    selSlots,
                    selBoxes,
                    allSlots,
                    allBoxes,
                    usableEmptyInInv,
                    reservedBoxesInInv,
                    deficit,
                    emptyBoxesFound,
                    List.copyOf(emptyBoxReqs),
                    null,
                    List.of(),
                    Map.of(),
                    Map.copyOf(invSchematicShulkerReserved),
                    false);
        }

        Map<String, Integer> invLeft = new HashMap<>(unreservedInv);
        Map<String, Integer> boxLeft = new HashMap<>(carriedShulkerInv);
        List<MaterialFetchEngine.FetchGoalRequest> fetchReqs = new ArrayList<>();
        Map<String, Integer> reservedCounts = new LinkedHashMap<>();
        boolean usesCarriedShulker = false;
        for (WarehouseCraftPlanner.RawNeed need : plan.rawNeeds()) {
            if (need.count() <= 0) {
                continue;
            }
            int remaining = need.count();
            int fromInv = Math.min(invLeft.getOrDefault(need.cacheKey(), 0), remaining);
            if (fromInv > 0) {
                invLeft.put(need.cacheKey(), invLeft.getOrDefault(need.cacheKey(), 0) - fromInv);
                remaining -= fromInv;
            }
            if (remaining > 0 && allowAutoFind) {
                int fromBox = Math.min(boxLeft.getOrDefault(need.cacheKey(), 0), remaining);
                if (fromBox > 0) {
                    boxLeft.put(need.cacheKey(), boxLeft.getOrDefault(need.cacheKey(), 0) - fromBox);
                    remaining -= fromBox;
                    usesCarriedShulker = true;
                }
            }
            if (remaining > 0 && allowAutoFind) {
                fetchReqs.add(new MaterialFetchEngine.FetchGoalRequest(
                        need.cacheKey(),
                        need.sample(),
                        ItemMatchUtils.displayLabel(need.sample()),
                        remaining));
            }
            reservedCounts.merge(need.cacheKey(), need.count(), Integer::sum);
        }
        return new ShulkerPrepResult(
                selSlots,
                selBoxes,
                allSlots,
                allBoxes,
                usableEmptyInInv,
                reservedBoxesInInv,
                deficit,
                emptyBoxesFound,
                List.copyOf(emptyBoxReqs),
                plan,
                List.copyOf(fetchReqs),
                Map.copyOf(reservedCounts),
                Map.copyOf(invSchematicShulkerReserved),
                usesCarriedShulker);
    }

    private static Map<String, Integer> collectSchematicShulkerReservedInInv(
            @Nullable Minecraft mc, @Nullable MaterialListBase materialList) {
        Map<String, Integer> reserved = new HashMap<>();
        if (mc == null || mc.player == null || materialList == null) {
            return reserved;
        }
        int multiplier = Math.max(1, materialList.getMultiplier());
        for (MaterialListEntry entry : materialList.getMaterialsMissingOnly(true)) {
            if (entry == null
                    || entry.getStack() == null
                    || entry.getStack().isEmpty()
                    || !ShulkerBoxUtils.isShulkerBox(entry.getStack())) {
                continue;
            }
            String k = ItemMatchUtils.toCacheKey(entry.getStack());
            if (k.isEmpty()) {
                continue;
            }
            int targetMissing = multiplier == 1
                    ? entry.getCountMissing()
                    : entry.getCountTotal() * multiplier;
            int avail = Math.min(Math.max(0, targetMissing), Math.max(0, entry.getCountAvailable()));
            if (avail > 0) {
                reserved.merge(k, avail, Integer::sum);
            }
        }
        return reserved;
    }

    private static Set<String> collectAllSchematicShulkerKeys(
            @Nullable MaterialListBase materialList, List<PlanRow> rows) {
        Set<String> keys = new HashSet<>();
        if (materialList != null) {
            for (MaterialListEntry entry : materialList.getMaterialsMissingOnly(true)) {
                if (entry != null
                        && entry.getStack() != null
                        && !entry.getStack().isEmpty()
                        && ShulkerBoxUtils.isShulkerBox(entry.getStack())) {
                    String k = ItemMatchUtils.toCacheKey(entry.getStack());
                    if (!k.isEmpty()) {
                        keys.add(k);
                    }
                }
            }
        }
        for (PlanRow row : rows) {
            if (ShulkerBoxUtils.isShulkerBox(row.sample) && !row.cacheKey.isEmpty()) {
                keys.add(row.cacheKey);
            }
            if (row.craftPlan != null) {
                for (WarehouseCraftPlanner.RawNeed raw : row.craftPlan.rawNeeds()) {
                    if (ShulkerBoxUtils.isShulkerBox(raw.sample())) {
                        keys.add(raw.cacheKey());
                    }
                }
            }
        }
        return keys;
    }

    private static Map<String, Integer> collectShulkerIngredientsInCarriedShulkers(Minecraft mc) {
        Map<String, Integer> counts = new HashMap<>();
        if (mc.player == null) {
            return counts;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack st = mc.player.getInventory().getItem(i);
            if (!ShulkerBoxUtils.isNonEmptyShulkerBox(st)) {
                continue;
            }
            for (ItemStack inside : ShulkerBoxUtils.readShulkerContents(st)) {
                if (!ItemMatchUtils.isPlainVanillaItem(inside)) {
                    continue;
                }
                if (inside.is(Items.SHULKER_SHELL)
                        || inside.is(Items.CHEST)
                        || inside.is(ItemTags.PLANKS)
                        || inside.is(ItemTags.LOGS)) {
                    String k = ItemMatchUtils.toCacheKey(inside);
                    if (!k.isEmpty()) {
                        counts.merge(k, inside.getCount(), Integer::sum);
                    }
                }
            }
        }
        return counts;
    }

    private static Map<String, Integer> collectUnreservedShulkerIngredientsInInv(
            Minecraft mc, @Nullable MaterialListBase materialList) {
        Map<String, Integer> invCounts = new HashMap<>();
        for (int i = 0; i < 36; i++) {
            ItemStack st = mc.player.getInventory().getItem(i);
            if (!ItemMatchUtils.isPlainVanillaItem(st)) {
                continue;
            }
            if (st.is(Items.SHULKER_SHELL)
                    || st.is(Items.CHEST)
                    || st.is(ItemTags.PLANKS)
                    || st.is(ItemTags.LOGS)) {
                String k = ItemMatchUtils.toCacheKey(st);
                if (!k.isEmpty()) {
                    invCounts.merge(k, st.getCount(), Integer::sum);
                }
            }
        }
        if (materialList != null && !invCounts.isEmpty()) {
            int multiplier = Math.max(1, materialList.getMultiplier());
            for (MaterialListEntry entry : materialList.getMaterialsMissingOnly(true)) {
                if (entry == null || entry.getStack() == null || entry.getStack().isEmpty()) {
                    continue;
                }
                String k = ItemMatchUtils.toCacheKey(entry.getStack());
                if (!invCounts.containsKey(k)) {
                    continue;
                }
                int targetMissing = multiplier == 1
                        ? entry.getCountMissing()
                        : entry.getCountTotal() * multiplier;
                int reserved = Math.min(Math.max(0, targetMissing), Math.max(0, entry.getCountAvailable()));
                decrementPool(invCounts, k, reserved);
            }
        }
        return invCounts;
    }

    private static int countMergedSlots(
            Map<String, Integer> countsByKey, Map<String, Integer> maxStackByKey) {
        int slots = 0;
        for (Map.Entry<String, Integer> e : countsByKey.entrySet()) {
            int count = e.getValue();
            if (count <= 0) {
                continue;
            }
            int maxStack = Math.max(1, maxStackByKey.getOrDefault(e.getKey(), 64));
            slots += (count + maxStack - 1) / maxStack;
        }
        return slots;
    }

    private static void decrementPool(Map<String, Integer> pool, @Nullable String key, int amount) {
        if (key == null || key.isEmpty() || amount <= 0) {
            return;
        }
        Integer cur = pool.get(key);
        if (cur == null || cur <= 0) {
            return;
        }
        int next = cur - amount;
        if (next <= 0) {
            pool.remove(key);
        } else {
            pool.put(key, next);
        }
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
