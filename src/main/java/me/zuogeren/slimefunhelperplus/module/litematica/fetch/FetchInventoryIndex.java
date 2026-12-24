package me.zuogeren.slimefunhelperplus.module.litematica.fetch;

import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.materials.MaterialListEntry;
import fi.dy.masa.litematica.materials.MaterialListUtils;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.matl114.hacks.modules.inv.ChestHistory;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopShulkerPacker;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipeIndex;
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
            this.kind = kind;
            this.sample = sample.copyWithCount(1);
            this.cacheKey = cacheKey;
            this.displayName = displayName;
            this.shortage = shortage;
            this.availableInInv = availableInInv;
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

    public record PlanSnapshot(
            int totalWhitelistInDim,
            int inRadiusContainers,
            int recordedInRadius,
            int unrecordedInRadius,
            List<PlanRow> rows) {}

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
                String key = ShopItemMatcher.toCacheKey(stack);
                if (!key.isEmpty()) {
                    looseInChest.merge(key, stack.getCount(), Integer::sum);
                }
                if (includeShulkers && ShopShulkerPacker.isNonEmptyShulkerBox(stack)) {
                    for (ItemStack inside : ShopShulkerPacker.readShulkerContents(stack)) {
                        if (inside == null || inside.isEmpty()) {
                            continue;
                        }
                        String insideKey = ShopItemMatcher.toCacheKey(inside);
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
            List<ContainerSource> sources = sourceMap.getOrDefault(e.getKey(), List.of());
            sources.sort(Comparator.comparingInt((ContainerSource s) -> s.kind().ordinal())
                    .thenComparingDouble(ContainerSource::distSqr));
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
        if (mc == null || mc.level == null || mc.player == null) {
            return new PlanSnapshot(0, 0, 0, 0, List.of());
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
        if (materialList == null) {
            return new PlanSnapshot(totalInDim, inRadius.size(), recorded, unrecorded, List.of());
        }

        MaterialListUtils.updateAvailableCounts(materialList.getMaterialsAll(), mc.player);
        Map<String, ItemStock> stock = buildStockIndex(mc, whitelist, anchorPos, radius, includeShulkers, null);
        WarehouseCraftPlanner craftPlanner = enableAutoCraft ? new WarehouseCraftPlanner(mc) : null;
        Set<String> craftableKeys = collectCraftableOutputKeys(mc);

        // 先为直取行预留仓库库存，剩余余量再分配给需要自动合成的行，避免同一份原料重复承诺
        Map<String, Integer> craftPool = new LinkedHashMap<>();
        for (Map.Entry<String, ItemStock> e : stock.entrySet()) {
            craftPool.put(e.getKey(), e.getValue().totalCount());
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
            int shortage = Math.max(0, targetMissing - entry.getCountAvailable());
            if (shortage <= 0) {
                continue;
            }
            ItemStack sample = entry.getStack();
            String cacheKey = ShopItemMatcher.toCacheKey(sample);
            String label = ShopItemMatcher.displayLabel(sample);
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
                        entry.getCountAvailable(),
                        loose,
                        shulker,
                        containers,
                        hasRecipe,
                        null));
            } else {
                pendingCraftRows.add(new PlanRow(
                        PlanRowKind.MISSING,
                        sample,
                        cacheKey,
                        label,
                        shortage,
                        entry.getCountAvailable(),
                        0,
                        0,
                        0,
                        hasRecipe,
                        null));
            }
        }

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
                        0,
                        0,
                        0,
                        true,
                        plan));
            } else {
                missingRows.add(new PlanRow(
                        PlanRowKind.MISSING,
                        pending.sample,
                        pending.cacheKey,
                        pending.displayName,
                        pending.shortage,
                        pending.availableInInv,
                        0,
                        0,
                        0,
                        pending.hasCraftRecipe,
                        plan));
            }
        }

        directRows.sort(Comparator.comparingInt((PlanRow r) -> r.shortage).reversed());
        craftRows.sort(Comparator.comparingInt((PlanRow r) -> r.shortage).reversed());
        missingRows.sort(Comparator.comparing((PlanRow r) -> !r.hasCraftRecipe)
                .thenComparing(Comparator.comparingInt((PlanRow r) -> r.shortage).reversed()));

        List<PlanRow> combined = new ArrayList<>(directRows.size() + craftRows.size() + missingRows.size());
        combined.addAll(directRows);
        combined.addAll(craftRows);
        combined.addAll(missingRows);
        return new PlanSnapshot(totalInDim, inRadius.size(), recorded, unrecorded, combined);
    }

    private static Set<String> collectCraftableOutputKeys(Minecraft mc) {
        Set<String> keys = new HashSet<>();
        try {
            for (ShopRecipeIndex.CraftRecipeDef def : ShopRecipeIndex.collectCraftingRecipes(mc)) {
                if (def.outputCacheKey() != null && !def.outputCacheKey().isEmpty()) {
                    keys.add(def.outputCacheKey());
                }
            }
        } catch (Throwable ignored) {
        }
        return keys;
    }
}
