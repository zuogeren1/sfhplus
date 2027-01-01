package me.zuogeren.slimefunhelperplus.module.litematica.ui;

import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.materials.MaterialListEntry;
import fi.dy.masa.litematica.materials.MaterialListUtils;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.module.litematica.LitematicaHelperModule;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialListUi.MissingItemNeed;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialListUi.MissingMaterialSummary;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopHelperModule;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerProfile;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerStore;
import me.zuogeren.slimefunhelperplus.module.shophelper.SilentShopEngine;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopMaterialStock;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipePlanner;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import me.zuogeren.slimefunhelperplus.util.craft.CraftingRecipeIndex;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import org.jetbrains.annotations.Nullable;

/**
 * 投影商店补购页面的数据装载器：负责商店匹配、材料行构建、库存复用分配、
 * 卸货箱/周围箱子排除扣减与备盒需求估算。
 */
final class BuyPlanLoader {
    private BuyPlanLoader() {}

    enum RowKind {
        DIRECT_SHOP,
        CRAFT_FROM_RAW,
        UNAVAILABLE
    }

    static final class MaterialRow {
        final RowKind kind;
        final ItemStack sample;
        final String cacheKey;
        @Nullable final ShopServerProfile.CachedShopItem cached;
        final String displayName;
        final int shortage;
        final int available;
        boolean selected;
        boolean treeExpanded;
        int buyAmount;
        int chestExcludedAmount;
        int shulkerReuseAmount;
        int plannedAmount;
        boolean planUsedStock;
        @Nullable private ShopRecipePlanner.CraftPlan craftPlan;
        private boolean has3x3CraftStep;
        @Nullable ShopRecipePlanner.PartialCraftTree partialTree;

        MaterialRow(
                RowKind kind,
                ItemStack sample,
                String cacheKey,
                @Nullable ShopServerProfile.CachedShopItem cached,
                String displayName,
                int shortage,
                int available,
                int chestExcludedAmount,
                @Nullable ShopRecipePlanner.CraftPlan craftPlan,
                @Nullable ShopRecipePlanner.PartialCraftTree partialTree) {
            this.kind = kind;
            this.sample = sample.copyWithCount(1);
            this.cacheKey = cacheKey;
            this.cached = cached;
            this.displayName = displayName;
            this.shortage = shortage;
            this.available = available;
            this.chestExcludedAmount = Math.max(0, chestExcludedAmount);
            int netNeed = Math.max(0, shortage - this.chestExcludedAmount);
            this.selected = kind != RowKind.UNAVAILABLE && netNeed > 0;
            this.buyAmount = netNeed;
            this.plannedAmount = netNeed;
            setCraftPlan(craftPlan);
            this.partialTree = partialTree;
            this.treeExpanded = hasTree() && netNeed > 0;
        }

        @Nullable
        ShopRecipePlanner.CraftPlan craftPlan() {
            return craftPlan;
        }

        void setCraftPlan(@Nullable ShopRecipePlanner.CraftPlan craftPlan) {
            this.craftPlan = craftPlan;
            this.has3x3CraftStep = has3x3Step(craftPlan);
        }

        boolean has3x3CraftStep() {
            return has3x3CraftStep;
        }

        boolean hasTree() {
            return (kind == RowKind.CRAFT_FROM_RAW && craftPlan != null && !craftPlan.treeChildren().isEmpty())
                    || (kind == RowKind.UNAVAILABLE && partialTree != null && !partialTree.treeChildren().isEmpty());
        }

        List<ShopRecipePlanner.PlanNode> treeChildren() {
            if (kind == RowKind.CRAFT_FROM_RAW && craftPlan != null) {
                return craftPlan.treeChildren();
            }
            if (kind == RowKind.UNAVAILABLE && partialTree != null) {
                return partialTree.treeChildren();
            }
            return List.of();
        }

        int netDirectBuyAmount() {
            return Math.max(0, buyAmount - shulkerReuseAmount);
        }
    }

    record BoxEstimate(
            int selectedSlotsNeeded,
            int selectedBoxesNeeded,
            int allSlotsNeeded,
            int allBoxesNeeded,
            int shulkerBoxDeficit,
            @Nullable ShopRecipePlanner.CraftPlan shulkerPrepPlan) {}

    record LoadResult(
            List<MaterialRow> allRows,
            List<MissingMaterialSummary> missingSummaries,
            int directCount,
            int craftableCount,
            int unavailableCount,
            int emptyShulkerCount,
            boolean jeiAvailable,
            String serverKey,
            int totalCachedCount,
            @Nullable ShopRecipePlanner planner,
            ShopMaterialStock baseStock,
            int totalExcludedFromChests,
            int totalDeductedFromDumpChest,
            BoxEstimate boxEstimate) {}

    private record PendingCraftEntry(
            ItemStack stack, String cacheKey, int shortage, int available, int chestExcluded) {}

    private static boolean has3x3Step(@Nullable ShopRecipePlanner.CraftPlan plan) {
        if (plan == null) {
            return false;
        }
        for (var step : plan.steps()) {
            if (!step.recipe().fits2x2()) {
                return true;
            }
        }
        return false;
    }

    static LoadResult load(
            @Nullable MaterialListBase materialList,
            Map<String, Integer> nearbyChestExcluded,
            int scannedChestContainerCount) {
        List<MaterialRow> allRows = new ArrayList<>();
        int directCount = 0;
        int craftableCount = 0;
        int unavailableCount = 0;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.player != null && materialList != null) {
            MaterialListUtils.updateAvailableCounts(materialList.getMaterialsAll(), mc.player);
        }
        int emptyShulkerCount = ShulkerBoxUtils.countEmptyShulkerBoxes(mc);
        boolean jeiAvailable = CraftingRecipeIndex.isJeiRuntimeAvailable();

        ShopHelperModule module = ShopHelperModule.INSTANCE;
        if (module == null || materialList == null) {
            ShopMaterialStock emptyStock = ShopMaterialStock.empty();
            BoxEstimate est = computeBoxEstimate(allRows, null, emptyShulkerCount, emptyStock);
            return new LoadResult(
                    allRows, List.of(), 0, 0, 0, emptyShulkerCount, jeiAvailable,
                    "local", 0, null, emptyStock, 0, 0, est);
        }

        ShopServerStore store = module.getStore();
        ShopServerProfile profile = store.getCurrentProfile();
        String serverKey = profile.serverKey;
        int totalCachedCount = profile.catalog.size();
        ShopRecipePlanner planner =
                new ShopRecipePlanner(profile, CraftingRecipeIndex.collectCraftingRecipes(mc));

        List<MaterialRow> directRows = new ArrayList<>();
        List<PendingCraftEntry> pendingCrafts = new ArrayList<>();
        List<MaterialRow> craftRows = new ArrayList<>();
        List<MaterialRow> unavailableRows = new ArrayList<>();

        int multiplier = Math.max(1, materialList.getMultiplier());
        List<MaterialListEntry> missing = materialList.getMaterialsMissingOnly(true);
        Map<String, Integer> reservedLooseByKey = new LinkedHashMap<>();
        for (MaterialListEntry entry : missing) {
            if (entry == null || entry.getStack() == null || entry.getStack().isEmpty()) {
                continue;
            }
            int targetMissing = multiplier == 1
                    ? entry.getCountMissing()
                    : entry.getCountTotal() * multiplier;
            int reserved = Math.min(Math.max(0, targetMissing), Math.max(0, entry.getCountAvailable()));
            if (reserved > 0) {
                String k = ItemMatchUtils.toCacheKey(entry.getStack());
                if (!k.isEmpty()) {
                    reservedLooseByKey.merge(k, reserved, Integer::sum);
                }
            }
        }
        ShopMaterialStock baseStock = ShopMaterialStock.capture(mc, reservedLooseByKey);
        ShopMaterialStock scanStock = baseStock.copy();
        Map<String, Integer> remainingChestPool = new LinkedHashMap<>(nearbyChestExcluded);
        int totalExcludedFromChests = 0;
        int totalDeductedFromDumpChest = 0;
        Map<String, Integer> dumpPool = resolveDumpChestPool(mc, scannedChestContainerCount);

        for (MissingItemNeed need : LitematicaMaterialListUi.collectRawMissingNeeds(materialList)) {
            int invAvail = need.invAvail();
            int rawShortage = need.rawShortage();
            String cacheKey = need.cacheKey();
            int dumpHave = dumpPool.getOrDefault(cacheKey, 0);
            int dumpUsed = Math.min(rawShortage, Math.max(0, dumpHave));
            if (dumpUsed > 0) {
                dumpPool.put(cacheKey, dumpHave - dumpUsed);
                totalDeductedFromDumpChest += dumpUsed;
            }
            int shortage = rawShortage - dumpUsed;
            if (shortage <= 0) {
                continue;
            }
            int combinedAvail = invAvail + dumpUsed;
            int chestHave = remainingChestPool.getOrDefault(cacheKey, 0);
            int chestExcluded = Math.min(shortage, Math.max(0, chestHave));
            if (chestExcluded > 0) {
                remainingChestPool.put(cacheKey, chestHave - chestExcluded);
                totalExcludedFromChests += chestExcluded;
            }
            int netNeed = Math.max(0, shortage - chestExcluded);
            ShopServerProfile.CachedShopItem cached = planner.findBuyable(need.sample(), cacheKey);
            if (cached != null) {
                String name = cached.displayName != null && !cached.displayName.isBlank()
                        ? cached.displayName
                        : ItemMatchUtils.displayLabel(need.sample());
                MaterialRow row = new MaterialRow(
                        RowKind.DIRECT_SHOP,
                        need.sample(),
                        cacheKey,
                        cached,
                        name,
                        shortage,
                        combinedAvail,
                        chestExcluded,
                        null,
                        null);
                if (netNeed > 0) {
                    ShopMaterialStock.ConsumeResult res = scanStock.consume(
                            row.sample, row.cacheKey, netNeed, false, true);
                    row.shulkerReuseAmount = res.shulkerTaken();
                    row.planUsedStock = res.shulkerTaken() > 0;
                }
                directRows.add(row);
                directCount++;
            } else {
                pendingCrafts.add(new PendingCraftEntry(
                        need.sample(), cacheKey, shortage, combinedAvail, chestExcluded));
            }
        }

        for (PendingCraftEntry pending : pendingCrafts) {
            int netNeed = Math.max(0, pending.shortage() - pending.chestExcluded());
            String fallbackName = ShopItemMatcher.displayLabel(pending.stack());
            if (netNeed <= 0) {
                craftRows.add(new MaterialRow(
                        RowKind.CRAFT_FROM_RAW,
                        pending.stack(),
                        pending.cacheKey(),
                        null,
                        fallbackName,
                        pending.shortage(),
                        pending.available(),
                        pending.chestExcluded(),
                        null,
                        null));
                craftableCount++;
                continue;
            }
            ShopRecipePlanner.CraftPlan plan =
                    planner.planSingle(pending.stack(), netNeed, scanStock, true);
            if (plan != null) {
                MaterialRow row = new MaterialRow(
                        RowKind.CRAFT_FROM_RAW,
                        pending.stack(),
                        pending.cacheKey(),
                        null,
                        fallbackName,
                        pending.shortage(),
                        pending.available(),
                        pending.chestExcluded(),
                        plan,
                        null);
                row.planUsedStock = !plan.reuseNeeds().isEmpty();
                craftRows.add(row);
                craftableCount++;
            } else if (!isUnobtainableCreativeMaterial(pending.stack())) {
                ShopRecipePlanner.PartialCraftTree partialTree =
                        planner.planPartialTree(pending.stack(), netNeed, scanStock);
                unavailableRows.add(new MaterialRow(
                        RowKind.UNAVAILABLE,
                        pending.stack(),
                        pending.cacheKey(),
                        null,
                        fallbackName,
                        pending.shortage(),
                        pending.available(),
                        pending.chestExcluded(),
                        null,
                        partialTree));
                unavailableCount++;
            }
        }

        // 商店有售 -> 可买料/复用材料自动合成 -> 商店中不存在（最底部）
        allRows.addAll(directRows);
        allRows.addAll(craftRows);
        allRows.addAll(unavailableRows);
        List<MissingMaterialSummary> summaries = rebuildMissingSummaries(allRows);
        BoxEstimate estimate = computeBoxEstimate(allRows, planner, emptyShulkerCount, scanStock);
        return new LoadResult(
                allRows,
                summaries,
                directCount,
                craftableCount,
                unavailableCount,
                emptyShulkerCount,
                jeiAvailable,
                serverKey,
                totalCachedCount,
                planner,
                baseStock,
                totalExcludedFromChests,
                totalDeductedFromDumpChest,
                estimate);
    }

    static BoxEstimate recomputeAllocations(
            List<MaterialRow> allRows,
            ShopMaterialStock baseStock,
            @Nullable ShopRecipePlanner planner,
            int emptyShulkerCount) {
        ShopMaterialStock work = baseStock.copy();
        for (MaterialRow row : allRows) {
            if (row.kind == RowKind.UNAVAILABLE) {
                continue;
            }
            if (row.buyAmount <= 0) {
                row.shulkerReuseAmount = 0;
                row.setCraftPlan(null);
                row.planUsedStock = false;
                row.plannedAmount = 0;
                continue;
            }
            if (!row.selected) {
                continue;
            }
            allocateRowFromStock(row, work, planner);
        }
        ShopMaterialStock remainingAfterSelected = work.copy();
        for (MaterialRow row : allRows) {
            if (row.selected || row.kind == RowKind.UNAVAILABLE || row.buyAmount <= 0) {
                continue;
            }
            allocateRowFromStock(row, work.isEmpty() ? work : work.copy(), planner);
        }
        return computeBoxEstimate(allRows, planner, emptyShulkerCount, remainingAfterSelected);
    }

    private static void allocateRowFromStock(
            MaterialRow row, ShopMaterialStock stock, @Nullable ShopRecipePlanner planner) {
        if (row.kind == RowKind.DIRECT_SHOP) {
            if (stock.isEmpty() && !row.planUsedStock && row.plannedAmount == row.buyAmount) {
                return;
            }
            ShopMaterialStock.ConsumeResult res = stock.consume(
                    row.sample, row.cacheKey, row.buyAmount, false, true);
            row.shulkerReuseAmount = res.shulkerTaken();
            row.plannedAmount = row.buyAmount;
            row.planUsedStock = res.shulkerTaken() > 0;
        } else if (row.kind == RowKind.CRAFT_FROM_RAW && planner != null) {
            if (stock.isEmpty()
                    && !row.planUsedStock
                    && row.plannedAmount == row.buyAmount
                    && row.craftPlan() != null) {
                return;
            }
            ShopRecipePlanner.CraftPlan plan = planner.planSingle(row.sample, row.buyAmount, stock, true);
            row.setCraftPlan(plan);
            row.plannedAmount = row.buyAmount;
            row.planUsedStock = plan != null && !plan.reuseNeeds().isEmpty();
        }
    }

    private static BoxEstimate computeBoxEstimate(
            List<MaterialRow> allRows,
            @Nullable ShopRecipePlanner planner,
            int emptyShulkerCount,
            @Nullable ShopMaterialStock remainingAfterSelected) {
        int selSlots = 0;
        int allSlots = 0;
        for (MaterialRow row : allRows) {
            if (row.kind == RowKind.UNAVAILABLE || row.buyAmount <= 0) {
                continue;
            }
            if (ShulkerBoxUtils.isShulkerBox(row.sample)) {
                continue;
            }
            int maxStack = Math.max(1, row.sample.getMaxStackSize());
            int count = (row.kind == RowKind.CRAFT_FROM_RAW && row.craftPlan() != null)
                    ? Math.max(row.buyAmount, row.craftPlan().expectedProduced())
                    : row.buyAmount;
            int slots = (count + maxStack - 1) / maxStack;
            allSlots += slots;
            if (row.selected) {
                selSlots += slots;
            }
        }
        int selBoxes = selSlots <= 0 ? 0 : (selSlots + 26) / 27;
        int allBoxes = allSlots <= 0 ? 0 : (allSlots + 26) / 27;
        int deficit = Math.max(0, selBoxes - emptyShulkerCount);
        ShopRecipePlanner.CraftPlan prepPlan = null;
        if (deficit > 0 && planner != null) {
            ShopMaterialStock prepStock = remainingAfterSelected == null
                    ? null
                    : remainingAfterSelected.copy();
            prepPlan = planner.planUpfrontShulkerBoxes(deficit, prepStock);
        }
        return new BoxEstimate(selSlots, selBoxes, allSlots, allBoxes, deficit, prepPlan);
    }

    /** 读取投影助手已配置的卸货容器缓存；若手动「扫箱排除」已覆盖该容器所在 6 格范围则跳过，避免重复扣减。 */
    private static Map<String, Integer> resolveDumpChestPool(
            @Nullable Minecraft mc, int scannedChestContainerCount) {
        LitematicaHelperModule lhMod = LitematicaHelperModule.INSTANCE;
        if (lhMod == null || !lhMod.fetchDumpEnabled.get() || mc == null || mc.level == null) {
            return new LinkedHashMap<>();
        }
        ContainerPosition dumpChest = lhMod.getWhitelist().getDumpChest(mc.level.dimension());
        if (dumpChest == null) {
            return new LinkedHashMap<>();
        }
        if (scannedChestContainerCount > 0
                && mc.player != null
                && isWithinBoxRadius(mc.player.blockPosition(), dumpChest, 6)) {
            return new LinkedHashMap<>();
        }
        return new LinkedHashMap<>(FetchInventoryIndex.collectDumpChestCounts(mc, dumpChest));
    }

    private static boolean isWithinBoxRadius(BlockPos origin, ContainerPosition pos, int radius) {
        BlockPos p1 = pos.getFirst().getPos();
        if (Math.abs(p1.getX() - origin.getX()) <= radius
                && Math.abs(p1.getY() - origin.getY()) <= radius
                && Math.abs(p1.getZ() - origin.getZ()) <= radius) {
            return true;
        }
        if (pos.isDouble()) {
            BlockPos p2 = pos.getSecond().getPos();
            return Math.abs(p2.getX() - origin.getX()) <= radius
                    && Math.abs(p2.getY() - origin.getY()) <= radius
                    && Math.abs(p2.getZ() - origin.getZ()) <= radius;
        }
        return false;
    }

    /** 汇总所有不可补全项的不可购买上游原料（无配方的缺失基础物品按自身计入）。 */
    static List<MissingMaterialSummary> rebuildMissingSummaries(List<MaterialRow> allRows) {
        LitematicaMaterialListUi.MissingSummaryBuilder builder =
                new LitematicaMaterialListUi.MissingSummaryBuilder();
        for (MaterialRow row : allRows) {
            if (row.kind != RowKind.UNAVAILABLE || row.buyAmount <= 0) {
                continue;
            }
            if (row.partialTree != null && !row.partialTree.missingNeeds().isEmpty()) {
                for (ShopRecipePlanner.MissingNeed miss : row.partialTree.missingNeeds()) {
                    builder.add(
                            miss.cacheKey(),
                            miss.sample(),
                            ItemMatchUtils.displayLabel(miss.sample()),
                            row.displayName,
                            miss.count());
                }
            } else {
                builder.add(row.cacheKey, row.sample, row.displayName, row.displayName, row.buyAmount);
            }
        }
        return builder.build();
    }

    static boolean matchesRowSearch(MaterialRow row, String needle) {
        if (HostControls.nameMatch(row.displayName, needle) || HostControls.nameMatch(row.cacheKey, needle)) {
            return true;
        }
        List<ShopRecipePlanner.PlanNode> tree = row.treeChildren();
        return !tree.isEmpty() && matchesNodeSearch(tree, needle);
    }

    private static boolean matchesNodeSearch(List<ShopRecipePlanner.PlanNode> nodes, String needle) {
        for (ShopRecipePlanner.PlanNode node : nodes) {
            if (HostControls.nameMatch(nodeLabel(node), needle) || HostControls.nameMatch(node.cacheKey(), needle)) {
                return true;
            }
            if (!node.children().isEmpty() && matchesNodeSearch(node.children(), needle)) {
                return true;
            }
        }
        return false;
    }

    static List<SilentShopEngine.BuyRequest> collectPriceProbeTargets(
            List<MaterialRow> filteredRows,
            @Nullable ShopRecipePlanner.CraftPlan shulkerPrepPlan,
            boolean unpricedOnly) {
        Map<String, SilentShopEngine.BuyRequest> deduped = new LinkedHashMap<>();
        for (MaterialRow row : filteredRows) {
            if (row.kind == RowKind.DIRECT_SHOP && row.cached != null) {
                if (!unpricedOnly || row.cached.buyPrice < 0.0D) {
                    deduped.putIfAbsent(
                            row.cached.cacheKey,
                            new SilentShopEngine.BuyRequest(row.sample, 1, row.cached));
                }
            } else if (row.kind == RowKind.CRAFT_FROM_RAW && row.craftPlan() != null) {
                addProbeNeeds(deduped, row.craftPlan().rawNeeds(), unpricedOnly);
            } else if (row.kind == RowKind.UNAVAILABLE && row.partialTree != null) {
                addProbeNeeds(deduped, row.partialTree.buyableNeeds(), unpricedOnly);
            }
        }
        if (ShopHelperModule.INSTANCE != null
                && ShopHelperModule.INSTANCE.autoPackShulker.get()
                && shulkerPrepPlan != null) {
            addProbeNeeds(deduped, shulkerPrepPlan.rawNeeds(), unpricedOnly);
        }
        return new ArrayList<>(deduped.values());
    }

    private static void addProbeNeeds(
            Map<String, SilentShopEngine.BuyRequest> deduped,
            List<ShopRecipePlanner.RawNeed> needs,
            boolean unpricedOnly) {
        for (ShopRecipePlanner.RawNeed need : needs) {
            if (need.cached() != null && (!unpricedOnly || need.cached().buyPrice < 0.0D)) {
                deduped.putIfAbsent(
                        need.cacheKey(),
                        new SilentShopEngine.BuyRequest(need.sample(), 1, need.cached()));
            }
        }
    }

    static String nodeLabel(ShopRecipePlanner.PlanNode node) {
        if (node.cached() != null
                && node.cached().displayName != null
                && !node.cached().displayName.isBlank()) {
            return node.cached().displayName;
        }
        return ShopItemMatcher.displayLabel(node.sample());
    }

    static boolean isUnobtainableCreativeMaterial(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        Item item = stack.getItem();
        if (item instanceof SpawnEggItem) {
            return true;
        }
        return item == Items.BARRIER
                || item == Items.LIGHT
                || item == Items.STRUCTURE_BLOCK
                || item == Items.STRUCTURE_VOID
                || item == Items.JIGSAW
                || item == Items.COMMAND_BLOCK
                || item == Items.CHAIN_COMMAND_BLOCK
                || item == Items.REPEATING_COMMAND_BLOCK
                || item == Items.COMMAND_BLOCK_MINECART
                || item == Items.DEBUG_STICK
                || item == Items.KNOWLEDGE_BOOK
                || item == Items.BEDROCK
                || item == Items.END_PORTAL_FRAME;
    }
}
