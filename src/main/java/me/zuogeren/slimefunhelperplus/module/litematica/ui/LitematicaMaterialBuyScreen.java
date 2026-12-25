package me.zuogeren.slimefunhelperplus.module.litematica.ui;

import fi.dy.masa.litematica.gui.GuiMaterialList;
import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.materials.MaterialListEntry;
import fi.dy.masa.litematica.materials.MaterialListUtils;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import me.matl114.gui.GenericScreen;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.managers.Tasks;
import me.matl114.utils.Debug;
import me.matl114.utils.world.ContainerPosition;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.module.litematica.LitematicaHelperModule;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex;
import me.zuogeren.slimefunhelperplus.module.newclickgui.NewClickGui;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopHelperModule;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerProfile;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerStore;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopShulkerPacker;
import me.zuogeren.slimefunhelperplus.module.shophelper.SilentShopEngine;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopMaterialStock;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipeIndex;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipePlanner;
import me.zuogeren.slimefunhelperplus.ui.EfCanvas;
import me.zuogeren.slimefunhelperplus.ui.EfWidget;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import org.jetbrains.annotations.Nullable;

/**
 * 投影（Litematica）缺失材料商店补购选择界面。
 *
 * <p>排序与分区：
 * <ol>
 *   <li>顶部：当前服商店缓存直售的可购物品（默认勾选）；
 *   <li>中下：商店无直售但可通过 JEI/配方书购买原料自动合成的物品（默认勾选）；
 *   <li>最底部：商店中不存在且无法由商店原料合成的物品（置灰不可选并提示「商店中不存在」）。
 * </ol>
 */
public class LitematicaMaterialBuyScreen extends GenericScreen {
    private static final int PANEL_W = 460;
    private static final int PANEL_H = 276;
    private static final int VEIL = 0x90000000;

    private static final int TOP_BAR_Y = -22;
    private static final int TOP_BAR_H = 18;
    private static final int SHULKER_BTN_X = 0;
    private static final int SHULKER_BTN_W = 114;
    private static final int EXCLUDE_BTN_X = 118;
    private static final int EXCLUDE_BTN_W = 68;
    private static final int PROBE_BTN_X = 190;
    private static final int PROBE_BTN_W = 72;
    private static final int SCAN_BTN_X = 266;
    private static final int SCAN_BTN_W = 68;

    private static final int SEARCH_X = 10;
    private static final int TOOLBAR_Y = 30;
    private static final int SEARCH_W = 230;
    private static final int TOOL_H = 18;
    private static final int SEL_ALL_X = 248;
    private static final int SEL_NONE_X = 310;
    private static final int SEL_BTN_W = 56;
    private static final int MISSING_BTN_X = 376;
    private static final int MISSING_BTN_W = 74;

    private static final int LIST_X = 10;
    private static final int LIST_Y = 54;
    private static final int LIST_W = 440;
    private static final int ROW_H = 28;
    private static final int TREE_ROW_H = 20;
    private static final int TREE_INDENT = 14;
    private static final int LIST_H = 180;

    private static final int CHECK_REL_X = 6;
    private static final int CHECK_SIZE = 12;
    private static final int EXPAND_REL_X = 228;
    private static final int EXPAND_BTN_W = 16;
    private static final int MINUS_REL_X = 248;
    private static final int QTY_BOX_REL_X = 264;
    private static final int QTY_BOX_W = 42;
    private static final int PLUS_REL_X = 308;
    private static final int PLUS64_REL_X = 324;
    private static final int STEP_BTN_W = 14;
    private static final int STEP64_BTN_W = 24;

    private static final int FOOTER_Y = 242;
    private static final int EXPORT_X = 264;
    private static final int EXPORT_W = 58;
    private static final int BACK_X = 326;
    private static final int BACK_W = 48;
    private static final int BUY_X = 378;
    private static final int BUY_W = 72;
    private static final int FOOTER_H = 22;

    private enum RowKind {
        DIRECT_SHOP,
        CRAFT_FROM_RAW,
        UNAVAILABLE
    }

    private static final class MaterialRow {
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
        @Nullable ShopRecipePlanner.CraftPlan craftPlan;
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
            this.craftPlan = craftPlan;
            this.partialTree = partialTree;
            this.treeExpanded = hasTree() && netNeed > 0;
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

    private record MissingSource(String productName, int count) {}

    private record MissingMaterialSummary(
            String cacheKey,
            ItemStack sample,
            String displayName,
            int totalCount,
            List<MissingSource> sources) {}

    private record DisplayEntry(
            @Nullable MaterialRow row,
            @Nullable ShopRecipePlanner.PlanNode treeNode,
            @Nullable MissingMaterialSummary missingSummary,
            int depth,
            boolean isLast,
            boolean[] ancestorLast) {
        boolean isTreeNode() {
            return treeNode != null;
        }

        boolean isMissingSummary() {
            return missingSummary != null;
        }

        int height() {
            return treeNode != null ? TREE_ROW_H : ROW_H;
        }
    }

    private record VisibleSlot(int index, DisplayEntry entry, int relY, int height) {}

    private record PendingCraftEntry(
            ItemStack stack, String cacheKey, int shortage, int available, int chestExcluded) {}

    private final Screen parentScreen;
    private final MaterialListBase materialList;
    private final Map<String, Integer> nearbyChestExcluded;
    private final int scannedChestContainerCount;
    private final EfCanvas.Palette pal = EfCanvas.palette(NewClickGui.settings().light());

    private final List<MaterialRow> allRows = new ArrayList<>();
    private final List<MaterialRow> filteredRows = new ArrayList<>();
    private final List<MissingMaterialSummary> allMissingSummaries = new ArrayList<>();
    private final List<MissingMaterialSummary> filteredMissingSummaries = new ArrayList<>();
    private final List<DisplayEntry> displayEntries = new ArrayList<>();
    private final Map<MaterialRow, EditBox> rowQtyBoxes = new LinkedHashMap<>();

    private boolean onlyMissingMaterials = false;

    @Nullable private ShopRecipePlanner planner;
    private ShopMaterialStock baseStock = ShopMaterialStock.empty();
    private int panelX;
    private int panelY;
    private EditBox searchBox;
    private String query = "";
    private int scrollOffset = 0;
    private int directCount = 0;
    private int craftableCount = 0;
    private int unavailableCount = 0;
    private int emptyShulkerCount = 0;
    private int selectedSlotsNeeded = 0;
    private int selectedBoxesNeeded = 0;
    private int allSlotsNeeded = 0;
    private int allBoxesNeeded = 0;
    private int shulkerBoxDeficit = 0;
    @Nullable private ShopRecipePlanner.CraftPlan shulkerPrepPlan = null;
    private int unpricedProbeCount = 0;
    private int totalProbeCount = 0;
    private String serverKey = "local";
    private int totalCachedCount = 0;
    private boolean jeiAvailable = false;

    private int totalExcludedFromChests = 0;
    private int totalDeductedFromDumpChest = 0;

    public LitematicaMaterialBuyScreen(Screen parentScreen, MaterialListBase materialList) {
        this(parentScreen, materialList, Map.of(), 0);
    }

    public LitematicaMaterialBuyScreen(
            Screen parentScreen,
            MaterialListBase materialList,
            Map<String, Integer> nearbyChestExcluded,
            int scannedChestContainerCount) {
        super(Component.translatable("sfhplus.litematica.buy_screen.title"), PANEL_W, PANEL_H);
        this.parentScreen = parentScreen;
        this.materialList = materialList;
        this.nearbyChestExcluded = nearbyChestExcluded == null
                ? Map.of()
                : new LinkedHashMap<>(nearbyChestExcluded);
        this.scannedChestContainerCount = Math.max(0, scannedChestContainerCount);
        if (LitematicaHelperModule.INSTANCE != null) {
            this.onlyMissingMaterials = LitematicaHelperModule.INSTANCE.shopOnlyMissingDefault.get();
        }
        loadMissingEntries();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {}

    @Override
    protected void init0() {
        super.init0();
        this.x = 0;
        this.y = 0;
        this.panelX = Math.max(0, (this.width - PANEL_W) / 2);
        this.panelY = Math.max(24, (this.height - PANEL_H) / 2);
    }

    @Override
    protected void refreshWidgets() {
        super.refreshWidgets();
        EfWidget.of(0, 0, this.width, this.height, this::paint)
                .click(this::click)
                .scroll(this::wheel)
                .addTo(this);
        if (this.searchBox != null) {
            this.removeWidget(this.searchBox);
        }
        this.searchBox = HostControls.editBoxText(
                panelX + SEARCH_X + 4,
                panelY + TOOLBAR_Y + 5,
                SEARCH_W - 8,
                48,
                Component.literal("搜索材料"));
        this.searchBox.setTextColor(pal.ink());
        HostControls.setValueQuietly(this.searchBox, query, this::onSearchChanged);
        this.addRenderableWidget(this.searchBox);
        this.rowQtyBoxes.clear();
        syncRowQtyBoxes();
    }

    private void syncRowQtyBoxes() {
        List<VisibleSlot> visible = computeVisibleSlots();
        Map<MaterialRow, Integer> targetBoxY = new LinkedHashMap<>();
        for (VisibleSlot slot : visible) {
            DisplayEntry entry = slot.entry();
            if (entry.isMissingSummary() || entry.isTreeNode() || entry.row() == null || entry.row().kind == RowKind.UNAVAILABLE) {
                continue;
            }
            targetBoxY.put(entry.row(), panelY + slot.relY() + 10);
        }

        List<MaterialRow> toRemove = new ArrayList<>();
        for (MaterialRow existing : rowQtyBoxes.keySet()) {
            if (!targetBoxY.containsKey(existing)) {
                toRemove.add(existing);
            }
        }
        for (MaterialRow rem : toRemove) {
            EditBox old = rowQtyBoxes.remove(rem);
            if (old != null) {
                this.removeWidget(old);
            }
        }

        for (Map.Entry<MaterialRow, Integer> e : targetBoxY.entrySet()) {
            MaterialRow row = e.getKey();
            int boxY = e.getValue();
            EditBox existing = rowQtyBoxes.get(row);
            if (existing != null) {
                if (existing.getY() != boxY) {
                    existing.setY(boxY);
                }
            } else {
                EditBox box = HostControls.editBox(
                        panelX + LIST_X + QTY_BOX_REL_X + 3,
                        boxY,
                        QTY_BOX_W - 6,
                        6,
                        "1");
                box.setTextColor(pal.ink());
                attachRowQtyResponder(box, row);
                this.addRenderableWidget(box);
                rowQtyBoxes.put(row, box);
            }
        }
    }

    private void attachRowQtyResponder(EditBox box, MaterialRow row) {
        HostControls.setValueQuietly(box, String.valueOf(row.buyAmount), text -> {
            int parsed = parsePositiveInt(text, -1);
            if (parsed >= 0) {
                updateRowBuyAmount(row, parsed);
            }
        });
    }

    private void updateRowBuyAmount(MaterialRow row, int amount) {
        row.buyAmount = Math.max(0, Math.min(999999, amount));
        if (row.kind != RowKind.UNAVAILABLE) {
            row.selected = row.buyAmount > 0;
        }
        recomputeAllocations();
    }

    private void recomputeAllocations() {
        ShopMaterialStock work = baseStock.copy();
        for (MaterialRow row : allRows) {
            if (row.kind == RowKind.UNAVAILABLE) {
                continue;
            }
            if (row.buyAmount <= 0) {
                row.shulkerReuseAmount = 0;
                row.craftPlan = null;
                row.planUsedStock = false;
                row.plannedAmount = 0;
                continue;
            }
            if (!row.selected) {
                continue;
            }
            allocateRowFromStock(row, work);
        }
        ShopMaterialStock remainingAfterSelected = work.copy();
        for (MaterialRow row : allRows) {
            if (row.selected || row.kind == RowKind.UNAVAILABLE || row.buyAmount <= 0) {
                continue;
            }
            allocateRowFromStock(row, work.isEmpty() ? work : work.copy());
        }
        recomputeBoxEstimate(remainingAfterSelected);
        rebuildDisplayEntries();
        syncRowQtyBoxes();
    }

    private void allocateRowFromStock(MaterialRow row, ShopMaterialStock stock) {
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
                    && row.craftPlan != null) {
                return;
            }
            row.craftPlan = planner.planSingle(row.sample, row.buyAmount, stock, true);
            row.plannedAmount = row.buyAmount;
            row.planUsedStock = row.craftPlan != null && !row.craftPlan.reuseNeeds().isEmpty();
        }
    }

    private void recomputeBoxEstimate(ShopMaterialStock remainingAfterSelected) {
        int selSlots = 0;
        int allSlots = 0;
        for (MaterialRow row : allRows) {
            if (row.kind == RowKind.UNAVAILABLE || row.buyAmount <= 0) {
                continue;
            }
            if (ShopShulkerPacker.isShulkerBox(row.sample)) {
                continue;
            }
            int maxStack = Math.max(1, row.sample.getMaxStackSize());
            int count = (row.kind == RowKind.CRAFT_FROM_RAW && row.craftPlan != null)
                    ? Math.max(row.buyAmount, row.craftPlan.expectedProduced())
                    : row.buyAmount;
            int slots = (count + maxStack - 1) / maxStack;
            allSlots += slots;
            if (row.selected) {
                selSlots += slots;
            }
        }
        this.selectedSlotsNeeded = selSlots;
        this.selectedBoxesNeeded = selSlots <= 0 ? 0 : (selSlots + 26) / 27;
        this.allSlotsNeeded = allSlots;
        this.allBoxesNeeded = allSlots <= 0 ? 0 : (allSlots + 26) / 27;
        this.shulkerBoxDeficit = Math.max(0, this.selectedBoxesNeeded - this.emptyShulkerCount);
        if (this.shulkerBoxDeficit > 0 && planner != null) {
            ShopMaterialStock prepStock = remainingAfterSelected == null
                    ? null
                    : remainingAfterSelected.copy();
            this.shulkerPrepPlan = planner.planUpfrontShulkerBoxes(this.shulkerBoxDeficit, prepStock);
        } else {
            this.shulkerPrepPlan = null;
        }
    }

    private void loadMissingEntries() {
        allRows.clear();
        directCount = 0;
        craftableCount = 0;
        unavailableCount = 0;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.player != null && materialList != null) {
            MaterialListUtils.updateAvailableCounts(materialList.getMaterialsAll(), mc.player);
        }
        emptyShulkerCount = ShopShulkerPacker.countEmptyShulkerBoxes(mc);
        jeiAvailable = ShopRecipeIndex.isJeiRuntimeAvailable();

        ShopHelperModule module = ShopHelperModule.INSTANCE;
        if (module == null || materialList == null) {
            this.baseStock = ShopMaterialStock.empty();
            recomputeBoxEstimate(this.baseStock);
            applyFilter();
            return;
        }
        ShopServerStore store = module.getStore();
        ShopServerProfile profile = store.getCurrentProfile();
        this.serverKey = profile.serverKey;
        this.totalCachedCount = profile.catalog.size();
        this.planner = new ShopRecipePlanner(profile, ShopRecipeIndex.collectCraftingRecipes(mc));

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
                String k = ShopItemMatcher.toCacheKey(entry.getStack());
                if (!k.isEmpty()) {
                    reservedLooseByKey.merge(k, reserved, Integer::sum);
                }
            }
        }
        this.baseStock = ShopMaterialStock.capture(mc, reservedLooseByKey);
        ShopMaterialStock scanStock = this.baseStock.copy();
        Map<String, Integer> remainingChestPool = new LinkedHashMap<>(this.nearbyChestExcluded);
        this.totalExcludedFromChests = 0;
        this.totalDeductedFromDumpChest = 0;
        Map<String, Integer> dumpPool = resolveDumpChestPool(mc);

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
            String cacheKey = ShopItemMatcher.toCacheKey(entry.getStack());
            int dumpHave = dumpPool.getOrDefault(cacheKey, 0);
            int dumpUsed = Math.min(rawShortage, Math.max(0, dumpHave));
            if (dumpUsed > 0) {
                dumpPool.put(cacheKey, dumpHave - dumpUsed);
                this.totalDeductedFromDumpChest += dumpUsed;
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
                this.totalExcludedFromChests += chestExcluded;
            }
            int netNeed = Math.max(0, shortage - chestExcluded);
            ShopServerProfile.CachedShopItem cached = planner.findBuyable(entry.getStack(), cacheKey);
            if (cached != null) {
                String name = cached.displayName != null && !cached.displayName.isBlank()
                        ? cached.displayName
                        : ShopItemMatcher.displayLabel(entry.getStack());
                MaterialRow row = new MaterialRow(
                        RowKind.DIRECT_SHOP,
                        entry.getStack(),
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
                        entry.getStack(), cacheKey, shortage, combinedAvail, chestExcluded));
            }
        }

        for (PendingCraftEntry pending : pendingCrafts) {
            int netNeed = Math.max(0, pending.shortage() - pending.chestExcluded());
            String fallbackName = ShopItemMatcher.displayLabel(pending.stack());
            if (netNeed <= 0) {
                MaterialRow row = new MaterialRow(
                        RowKind.CRAFT_FROM_RAW,
                        pending.stack(),
                        pending.cacheKey(),
                        null,
                        fallbackName,
                        pending.shortage(),
                        pending.available(),
                        pending.chestExcluded(),
                        null,
                        null);
                craftRows.add(row);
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
        rebuildMissingSummaries();
        recomputeBoxEstimate(scanStock);
        applyFilter();
    }

    /** 读取投影助手已配置的卸货容器缓存；若手动「扫箱排除」已覆盖该容器所在 6 格范围则跳过，避免重复扣减。 */
    private Map<String, Integer> resolveDumpChestPool(@Nullable Minecraft mc) {
        LitematicaHelperModule lhMod = LitematicaHelperModule.INSTANCE;
        if (lhMod == null || !lhMod.fetchDumpEnabled.get() || mc == null || mc.level == null) {
            return new LinkedHashMap<>();
        }
        ContainerPosition dumpChest = lhMod.getWhitelist().getDumpChest(mc.level.dimension());
        if (dumpChest == null) {
            return new LinkedHashMap<>();
        }
        if (scannedChestContainerCount > 0 && mc.player != null && isWithinBoxRadius(mc.player.blockPosition(), dumpChest, 6)) {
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
    private void rebuildMissingSummaries() {
        allMissingSummaries.clear();
        record Acc(String key, ItemStack sample, String name, Map<String, Integer> byProduct) {
            int total() {
                int sum = 0;
                for (int c : byProduct.values()) {
                    sum += c;
                }
                return sum;
            }
        }
        Map<String, Acc> merged = new LinkedHashMap<>();
        for (MaterialRow row : allRows) {
            if (row.kind != RowKind.UNAVAILABLE || row.buyAmount <= 0) {
                continue;
            }
            if (row.partialTree != null && !row.partialTree.missingNeeds().isEmpty()) {
                for (ShopRecipePlanner.MissingNeed miss : row.partialTree.missingNeeds()) {
                    if (miss.count() <= 0) {
                        continue;
                    }
                    String key = miss.cacheKey();
                    Acc acc = merged.computeIfAbsent(
                            key,
                            k -> new Acc(
                                    k,
                                    miss.sample().copyWithCount(1),
                                    ShopItemMatcher.displayLabel(miss.sample()),
                                    new LinkedHashMap<>()));
                    acc.byProduct().merge(row.displayName, miss.count(), Integer::sum);
                }
            } else {
                String key = row.cacheKey;
                Acc acc = merged.computeIfAbsent(
                        key,
                        k -> new Acc(k, row.sample.copyWithCount(1), row.displayName, new LinkedHashMap<>()));
                acc.byProduct().merge(row.displayName, row.buyAmount, Integer::sum);
            }
        }
        for (Acc acc : merged.values()) {
            List<MissingSource> sources = new ArrayList<>(acc.byProduct().size());
            for (Map.Entry<String, Integer> e : acc.byProduct().entrySet()) {
                sources.add(new MissingSource(e.getKey(), e.getValue()));
            }
            sources.sort(Comparator.comparingInt(MissingSource::count)
                    .reversed()
                    .thenComparing(MissingSource::productName));
            allMissingSummaries.add(new MissingMaterialSummary(
                    acc.key(), acc.sample(), acc.name(), acc.total(), List.copyOf(sources)));
        }
        allMissingSummaries.sort(Comparator.comparingInt(MissingMaterialSummary::totalCount)
                .reversed()
                .thenComparing(MissingMaterialSummary::displayName));
    }

    private void onSearchChanged(String text) {
        this.query = text == null ? "" : text;
        applyFilter();
        syncRowQtyBoxes();
    }

    private void applyFilter() {
        filteredRows.clear();
        filteredMissingSummaries.clear();
        String trimmed = query == null ? "" : query.trim();
        for (MaterialRow row : allRows) {
            if (trimmed.isEmpty() || matchesRowSearch(row, trimmed)) {
                filteredRows.add(row);
            }
        }
        for (MissingMaterialSummary summary : allMissingSummaries) {
            if (trimmed.isEmpty() || matchesMissingSummarySearch(summary, trimmed)) {
                filteredMissingSummaries.add(summary);
            }
        }
        rebuildDisplayEntries();
    }

    private static boolean matchesMissingSummarySearch(MissingMaterialSummary summary, String needle) {
        if (HostControls.nameMatch(summary.displayName(), needle)
                || HostControls.nameMatch(summary.cacheKey(), needle)) {
            return true;
        }
        for (MissingSource src : summary.sources()) {
            if (HostControls.nameMatch(src.productName(), needle)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesRowSearch(MaterialRow row, String needle) {
        if (HostControls.nameMatch(row.displayName, needle) || HostControls.nameMatch(row.cacheKey, needle)) {
            return true;
        }
        List<ShopRecipePlanner.PlanNode> tree = row.treeChildren();
        if (!tree.isEmpty()) {
            return matchesNodeSearch(tree, needle);
        }
        return false;
    }

    private static boolean matchesNodeSearch(List<ShopRecipePlanner.PlanNode> nodes, String needle) {
        for (ShopRecipePlanner.PlanNode node : nodes) {
            String label = nodeLabel(node);
            if (HostControls.nameMatch(label, needle) || HostControls.nameMatch(node.cacheKey(), needle)) {
                return true;
            }
            if (!node.children().isEmpty() && matchesNodeSearch(node.children(), needle)) {
                return true;
            }
        }
        return false;
    }

    private void rebuildDisplayEntries() {
        displayEntries.clear();
        if (onlyMissingMaterials) {
            for (MissingMaterialSummary summary : filteredMissingSummaries) {
                displayEntries.add(new DisplayEntry(null, null, summary, 0, false, new boolean[0]));
            }
        } else {
            for (MaterialRow row : filteredRows) {
                displayEntries.add(new DisplayEntry(row, null, null, 0, false, new boolean[0]));
                if (row.treeExpanded && row.hasTree()) {
                    appendTreeEntries(row, row.treeChildren(), 1, new boolean[0]);
                }
            }
        }
        int maxScroll = maxScrollOffset();
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
        this.unpricedProbeCount = collectPriceProbeTargets(true).size();
        this.totalProbeCount = collectPriceProbeTargets(false).size();
    }

    private void appendTreeEntries(
            MaterialRow owner,
            List<ShopRecipePlanner.PlanNode> children,
            int depth,
            boolean[] ancestorLast) {
        for (int i = 0; i < children.size(); i++) {
            ShopRecipePlanner.PlanNode child = children.get(i);
            boolean isLast = (i == children.size() - 1);
            displayEntries.add(new DisplayEntry(owner, child, null, depth, isLast, ancestorLast));
            if (!child.children().isEmpty()) {
                boolean[] nextAncestors = new boolean[ancestorLast.length + 1];
                System.arraycopy(ancestorLast, 0, nextAncestors, 0, ancestorLast.length);
                nextAncestors[ancestorLast.length] = isLast;
                appendTreeEntries(owner, child.children(), depth + 1, nextAncestors);
            }
        }
    }

    private int maxScrollOffset() {
        if (displayEntries.isEmpty()) {
            return 0;
        }
        int used = 0;
        int start = displayEntries.size();
        for (int i = displayEntries.size() - 1; i >= 0; i--) {
            int h = displayEntries.get(i).height();
            if (used + h > LIST_H) {
                break;
            }
            used += h;
            start = i;
        }
        return Math.min(start, displayEntries.size() - 1);
    }

    private List<VisibleSlot> computeVisibleSlots() {
        List<VisibleSlot> slots = new ArrayList<>();
        int curY = 0;
        for (int i = scrollOffset; i < displayEntries.size(); i++) {
            DisplayEntry entry = displayEntries.get(i);
            int h = entry.height();
            if (curY + h > LIST_H) {
                break;
            }
            slots.add(new VisibleSlot(i, entry, LIST_Y + curY, h));
            curY += h;
        }
        return slots;
    }

    private void paint(EfWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        EfCanvas.fill(ctx, 0, 0, this.width, this.height, VEIL);
        int px = panelX;
        int py = panelY;
        EfCanvas.cutFill(ctx, px, py, PANEL_W, PANEL_H, pal.paper(), pal.cutPanel(), EfCanvas.Corner.BR);
        EfCanvas.fill(ctx, px, py, PANEL_W, 1, pal.rule());
        EfCanvas.fill(ctx, px, py + PANEL_H - 1, PANEL_W, 1, pal.rule());

        String titleStr = "投影缺失材料 · 商店补购";
        EfCanvas.text(ctx, titleStr, px + 10, py + 10, pal.ink());
        String summary = "直售 "
                + directCount
                + " · 可合成 "
                + craftableCount
                + " · 无售 "
                + unavailableCount
                + (totalDeductedFromDumpChest > 0 ? " · 卸货箱 " + totalDeductedFromDumpChest : "")
                + " | "
                + serverKey;
        EfCanvas.text(ctx, summary, px + PANEL_W - 10 - EfCanvas.textWidth(summary), py + 10, pal.ink2());

        int relX = mouseX - px;
        int relY = mouseY - py;
        // 面板上方外部快捷按钮条（模仿 QuickButton，减轻面板内部拥挤）
        boolean shulkerOn = ShopHelperModule.INSTANCE != null && ShopHelperModule.INSTANCE.autoPackShulker.get();
        String shulkerTxt = shulkerOn
                ? "潜影盒:开 空" + emptyShulkerCount + "/需" + selectedBoxesNeeded
                : "潜影盒:关(需" + selectedBoxesNeeded + "盒)";
        paintQuickButton(
                ctx, px + SHULKER_BTN_X, py + TOP_BAR_Y, SHULKER_BTN_W, TOP_BAR_H, shulkerTxt, shulkerOn,
                inside(relX, relY, SHULKER_BTN_X, TOP_BAR_Y, SHULKER_BTN_W, TOP_BAR_H));
        String excludeTxt = scannedChestContainerCount > 0 ? "已排箱物" : "扫箱排除";
        paintQuickButton(
                ctx, px + EXCLUDE_BTN_X, py + TOP_BAR_Y, EXCLUDE_BTN_W, TOP_BAR_H, excludeTxt,
                scannedChestContainerCount > 0,
                inside(relX, relY, EXCLUDE_BTN_X, TOP_BAR_Y, EXCLUDE_BTN_W, TOP_BAR_H));
        String probeTxt = unpricedProbeCount > 0 ? "查价(" + unpricedProbeCount + ")" : "一键查价";
        paintQuickButton(
                ctx, px + PROBE_BTN_X, py + TOP_BAR_Y, PROBE_BTN_W, TOP_BAR_H, probeTxt, false,
                inside(relX, relY, PROBE_BTN_X, TOP_BAR_Y, PROBE_BTN_W, TOP_BAR_H));
        paintQuickButton(
                ctx, px + SCAN_BTN_X, py + TOP_BAR_Y, SCAN_BTN_W, TOP_BAR_H, "扫描商店", false,
                inside(relX, relY, SCAN_BTN_X, TOP_BAR_Y, SCAN_BTN_W, TOP_BAR_H));

        EfCanvas.cutFill(
                ctx,
                px + SEARCH_X,
                py + TOOLBAR_Y,
                SEARCH_W,
                TOOL_H,
                pal.panel(),
                pal.cut(),
                EfCanvas.Corner.BR);
        paintToolbarButton(
                ctx, px + SEL_ALL_X, py + TOOLBAR_Y, SEL_BTN_W, TOOL_H, "全选", false,
                inside(relX, relY, SEL_ALL_X, TOOLBAR_Y, SEL_BTN_W, TOOL_H));
        paintToolbarButton(
                ctx, px + SEL_NONE_X, py + TOOLBAR_Y, SEL_BTN_W + 4, TOOL_H, "全不选", false,
                inside(relX, relY, SEL_NONE_X, TOOLBAR_Y, SEL_BTN_W + 4, TOOL_H));
        paintToolbarButton(
                ctx, px + MISSING_BTN_X, py + TOOLBAR_Y, MISSING_BTN_W, TOOL_H, "仅缺失", onlyMissingMaterials,
                inside(relX, relY, MISSING_BTN_X, TOOLBAR_Y, MISSING_BTN_W, TOOL_H));

        paintList(ctx, px, py, relX, relY);
        paintFooter(ctx, px, py, relX, relY);
        paintTooltip(ctx, mouseX, mouseY, relX, relY);
    }

    private void paintList(VDrawContext ctx, int px, int py, int relX, int relY) {
        EfCanvas.fill(ctx, px + LIST_X, py + LIST_Y, LIST_W, LIST_H, pal.panel());
        if (onlyMissingMaterials ? filteredMissingSummaries.isEmpty() : filteredRows.isEmpty()) {
            String msg;
            if (onlyMissingMaterials) {
                msg = allMissingSummaries.isEmpty()
                        ? "当前没有不可购买的上游缺失材料"
                        : "没有符合筛选条件的不可购买上游材料";
            } else if (totalCachedCount == 0 && directCount == 0 && craftableCount == 0 && unavailableCount == 0) {
                msg = "当前投影已无缺失材料";
            } else if (totalCachedCount == 0) {
                msg = "当前服务器商店缓存为空，请先点击右上角「扫描商店」或手动浏览 /shop";
            } else {
                msg = "没有符合筛选条件的缺失材料";
            }
            List<String> wrapped = EfCanvas.wrap(msg, LIST_W - 40);
            int ty = py + LIST_Y + Math.max(20, (LIST_H - wrapped.size() * 12) / 2);
            for (String line : wrapped) {
                EfCanvas.text(ctx, line, px + LIST_X + (LIST_W - EfCanvas.textWidth(line)) / 2, ty, pal.ink2());
                ty += 12;
            }
            return;
        }

        List<VisibleSlot> visible = computeVisibleSlots();
        for (VisibleSlot slot : visible) {
            DisplayEntry entry = slot.entry();
            if (entry.isMissingSummary()) {
                paintMissingSummaryRow(ctx, px, py, relX, relY, slot);
                continue;
            }
            if (entry.isTreeNode()) {
                paintTreeNodeRow(ctx, px, py, relX, relY, slot);
                continue;
            }
            MaterialRow row = entry.row();
            if (row == null) {
                continue;
            }
            int rx = px + LIST_X;
            int ry = py + slot.relY();
            int rowRelY = slot.relY();
            boolean rowHover = inside(relX, relY, LIST_X, rowRelY, LIST_W - 8, ROW_H - 1);
            int rowBg;
            if (row.kind == RowKind.UNAVAILABLE) {
                rowBg = 0xFF1A1A1D;
            } else if (row.selected) {
                rowBg = rowHover ? 0xFF283121 : 0xFF22291D;
            } else {
                rowBg = rowHover ? 0xFF2A2A2E : pal.chip();
            }
            EfCanvas.fill(ctx, rx + 1, ry + 1, LIST_W - 10, ROW_H - 2, rowBg);

            // 复选框（商店中不存在的项禁用并置灰）
            int cx = rx + CHECK_REL_X;
            int cy = ry + (ROW_H - CHECK_SIZE) / 2;
            if (row.kind == RowKind.UNAVAILABLE) {
                EfCanvas.fill(ctx, cx, cy, CHECK_SIZE, CHECK_SIZE, 0xFF2A2A2E);
                EfCanvas.text(ctx, "×", cx + 3, cy + 2, 0xFF885555);
            } else {
                EfCanvas.fill(ctx, cx, cy, CHECK_SIZE, CHECK_SIZE, row.selected ? pal.signal() : 0xFF3A3A3A);
                if (row.selected) {
                    EfCanvas.text(ctx, "✓", cx + 2, cy + 2, pal.onSignal());
                }
            }

            ctx.drawItem(row.sample, rx + 24, ry + 6, 0, 0);
            boolean hasTree = row.hasTree();
            int textMaxW = (row.kind == RowKind.UNAVAILABLE && !hasTree) ? 270 : (hasTree ? 178 : 198);
            String title = trimToWidth(row.displayName, textMaxW);
            int titleColor = row.kind == RowKind.UNAVAILABLE
                    ? (hasTree ? 0xFFC8B4AE : 0xFF8A8A8E)
                    : (row.selected ? pal.ink() : pal.ink2());
            EfCanvas.text(ctx, title, rx + 44, ry + 4, titleColor);

            String sub;
            int subColor = pal.ink2();
            String chestSuffix = row.chestExcludedAmount > 0 ? " · 箱有" + row.chestExcludedAmount : "";
            if (row.buyAmount <= 0 && row.chestExcludedAmount > 0) {
                sub = "缺 " + row.shortage + " · 周围箱子已备齐 ×" + row.chestExcludedAmount;
                subColor = 0xFF6AE89E;
            } else if (row.kind == RowKind.UNAVAILABLE && row.partialTree != null) {
                int buyKinds = row.partialTree.buyableNeeds().size();
                int reuseKinds = row.partialTree.reuseNeeds().size();
                int missKinds = row.partialTree.missingNeeds().size();
                if (buyKinds > 0 && reuseKinds > 0) {
                    sub = "缺 " + row.shortage + " · 复用" + reuseKinds + "+可购" + buyKinds + " · 缺" + missKinds + "不可购";
                } else if (buyKinds > 0) {
                    sub = "缺 " + row.shortage + " · 可购" + buyKinds + "种 · 缺" + missKinds + "种不可购";
                } else if (reuseKinds > 0) {
                    sub = "缺 " + row.shortage + " · 复用" + reuseKinds + "种 · 缺" + missKinds + "种不可购";
                } else {
                    sub = "缺 " + row.shortage + " · 含" + missKinds + "种不可购原料";
                }
                subColor = 0xFFD99A6C;
            } else if (row.kind == RowKind.CRAFT_FROM_RAW && hasTree) {
                int rawKinds = row.craftPlan.rawNeeds().size();
                int reuseKinds = row.craftPlan.reuseNeeds().size();
                if (rawKinds == 0 && reuseKinds > 0) {
                    sub = "缺 " + row.shortage + " · 复用 " + reuseKinds + " 种库存材料" + chestSuffix;
                    subColor = 0xFF6AE89E;
                } else if (reuseKinds > 0) {
                    sub = "缺 " + row.shortage + " · 复用" + reuseKinds + "+买" + rawKinds + "种" + chestSuffix;
                    subColor = 0xFF66D4E8;
                } else {
                    sub = "缺 " + row.shortage + " · 原料 " + rawKinds + " 种" + chestSuffix;
                    subColor = 0xFF66D4E8;
                }
            } else if (row.kind == RowKind.CRAFT_FROM_RAW && row.craftPlan == null) {
                sub = "库存复用材料已被上方勾选项占用" + chestSuffix;
                subColor = 0xFFE8A866;
            } else if (row.kind == RowKind.CRAFT_FROM_RAW && row.craftPlan != null) {
                sub = "缺 " + row.shortage + " · 潜影盒取出 " + row.craftPlan.expectedProduced() + " 个" + chestSuffix;
                subColor = 0xFF6AE89E;
            } else if (row.kind == RowKind.DIRECT_SHOP && row.shulkerReuseAmount > 0) {
                int netBuy = row.netDirectBuyAmount();
                sub = netBuy == 0
                        ? "缺 " + row.shortage + " · 潜影盒已有 ×" + row.shulkerReuseAmount + chestSuffix
                        : "缺 " + row.shortage + " · 取盒" + row.shulkerReuseAmount + "+买" + netBuy + chestSuffix;
                subColor = netBuy == 0 ? 0xFF6AE89E : 0xFF8CD6E8;
            } else if (row.chestExcludedAmount > 0) {
                sub = "缺 " + row.shortage + " 个 · 箱有" + row.chestExcludedAmount + " 仍需买" + row.buyAmount;
                subColor = 0xFF8CD6E8;
            } else {
                sub = "缺 " + row.shortage + " 个 · 已有 " + row.available + " 个";
            }
            EfCanvas.text(ctx, trimToWidth(sub, textMaxW), rx + 44, ry + 16, subColor);

            if (row.kind == RowKind.UNAVAILABLE) {
                if (hasTree && row.partialTree != null) {
                    paintToolbarButton(
                            ctx,
                            rx + EXPAND_REL_X,
                            ry + 6,
                            EXPAND_BTN_W,
                            16,
                            row.treeExpanded ? "▾" : "▸",
                            row.treeExpanded,
                            inside(relX, relY, LIST_X + EXPAND_REL_X, rowRelY + 6, EXPAND_BTN_W, 16));
                    String topTag = "可合成 · 缺上游";
                    EfCanvas.text(ctx, topTag, rx + LIST_W - 14 - EfCanvas.textWidth(topTag), ry + 4, 0xFFE88A66);
                    boolean hasBuy = !row.partialTree.buyableNeeds().isEmpty();
                    String bottomTag;
                    int bottomColor;
                    if (hasBuy) {
                        if (row.partialTree.knownCost() > 0.0D || !row.partialTree.hasUnknownPrice()) {
                            bottomTag = "可购 $"
                                    + ShopItemMatcher.formatPrice(row.partialTree.knownCost())
                                    + (row.partialTree.hasUnknownPrice() ? "+" : "");
                            bottomColor = 0xFF8BE03C;
                        } else {
                            bottomTag = "可购原料待查价";
                            bottomColor = pal.ink2();
                        }
                    } else if (!row.partialTree.reuseNeeds().isEmpty()) {
                        bottomTag = "含库存复用";
                        bottomColor = 0xFF6AE89E;
                    } else {
                        bottomTag = "原料均无售";
                        bottomColor = 0xFFD46A6A;
                    }
                    EfCanvas.text(
                            ctx, bottomTag, rx + LIST_W - 14 - EfCanvas.textWidth(bottomTag), ry + 16, bottomColor);
                    continue;
                }
                String missingTag = "商店中不存在";
                EfCanvas.text(
                        ctx,
                        missingTag,
                        rx + LIST_W - 16 - EfCanvas.textWidth(missingTag),
                        ry + 10,
                        0xFFD46A6A);
                continue;
            }

            if (hasTree) {
                paintToolbarButton(
                        ctx,
                        rx + EXPAND_REL_X,
                        ry + 6,
                        EXPAND_BTN_W,
                        16,
                        row.treeExpanded ? "▾" : "▸",
                        row.treeExpanded,
                        inside(relX, relY, LIST_X + EXPAND_REL_X, rowRelY + 6, EXPAND_BTN_W, 16));
            }
            paintToolbarButton(
                    ctx, rx + MINUS_REL_X, ry + 6, STEP_BTN_W, 16, "-", false,
                    inside(relX, relY, LIST_X + MINUS_REL_X, rowRelY + 6, STEP_BTN_W, 16));
            EfCanvas.fill(ctx, rx + QTY_BOX_REL_X, ry + 6, QTY_BOX_W, 16, 0xFF151518);
            paintToolbarButton(
                    ctx, rx + PLUS_REL_X, ry + 6, STEP_BTN_W, 16, "+", false,
                    inside(relX, relY, LIST_X + PLUS_REL_X, rowRelY + 6, STEP_BTN_W, 16));
            paintToolbarButton(
                    ctx, rx + PLUS64_REL_X, ry + 6, STEP64_BTN_W, 16, "+64", false,
                    inside(relX, relY, LIST_X + PLUS64_REL_X, rowRelY + 6, STEP64_BTN_W, 16));

            if (row.buyAmount <= 0 && row.chestExcludedAmount > 0) {
                String tag = "箱内已备齐";
                String zero = "$0";
                EfCanvas.text(ctx, tag, rx + LIST_W - 14 - EfCanvas.textWidth(tag), ry + 4, 0xFF6AE89E);
                EfCanvas.text(ctx, zero, rx + LIST_W - 14 - EfCanvas.textWidth(zero), ry + 16, 0xFF8BE03C);
            } else if (row.kind == RowKind.DIRECT_SHOP && row.cached != null) {
                int netBuy = row.netDirectBuyAmount();
                if (netBuy == 0) {
                    String tag = "取潜影盒";
                    String zero = "$0";
                    EfCanvas.text(ctx, tag, rx + LIST_W - 14 - EfCanvas.textWidth(tag), ry + 4, 0xFF6AE89E);
                    EfCanvas.text(ctx, zero, rx + LIST_W - 14 - EfCanvas.textWidth(zero), ry + 16, 0xFF8BE03C);
                } else if (row.cached.buyPrice >= 0.0D) {
                    String unitStr = "$" + ShopItemMatcher.formatPrice(row.cached.buyPrice) + "/个";
                    String subTotalStr = "$" + ShopItemMatcher.formatPrice(row.cached.buyPrice * netBuy);
                    EfCanvas.text(ctx, unitStr, rx + LIST_W - 14 - EfCanvas.textWidth(unitStr), ry + 4, 0xFFCCC078);
                    EfCanvas.text(ctx, subTotalStr, rx + LIST_W - 14 - EfCanvas.textWidth(subTotalStr), ry + 16, 0xFF8BE03C);
                } else {
                    String unknownStr = "待查价";
                    EfCanvas.text(ctx, unknownStr, rx + LIST_W - 14 - EfCanvas.textWidth(unknownStr), ry + 10, pal.ink2());
                }
            } else if (row.kind == RowKind.CRAFT_FROM_RAW && row.craftPlan != null) {
                boolean hasBuy = !row.craftPlan.rawNeeds().isEmpty();
                boolean hasReuse = !row.craftPlan.reuseNeeds().isEmpty();
                String tag = hasBuy
                        ? (hasReuse ? "复用+买料" : "买料合成")
                        : (row.craftPlan.steps().isEmpty() ? "取潜影盒" : "复用合成");
                int tagColor = hasBuy ? 0xFF66D4E8 : 0xFF6AE89E;
                EfCanvas.text(ctx, tag, rx + LIST_W - 14 - EfCanvas.textWidth(tag), ry + 4, tagColor);
                String costTxt = !hasBuy
                        ? "$0"
                        : (row.craftPlan.knownCost() > 0.0D || !row.craftPlan.hasUnknownPrice()
                                ? "$" + ShopItemMatcher.formatPrice(row.craftPlan.knownCost())
                                        + (row.craftPlan.hasUnknownPrice() ? "+" : "")
                                : "原料待查价");
                EfCanvas.text(ctx, costTxt, rx + LIST_W - 14 - EfCanvas.textWidth(costTxt), ry + 16, 0xFF8BE03C);
            } else if (row.kind == RowKind.CRAFT_FROM_RAW) {
                String tag = "材料已占用";
                EfCanvas.text(ctx, tag, rx + LIST_W - 14 - EfCanvas.textWidth(tag), ry + 10, 0xFFE8A866);
            }
        }

        int maxScroll = maxScrollOffset();
        if (maxScroll > 0 && !visible.isEmpty()) {
            int trackX = px + LIST_X + LIST_W - 6;
            EfCanvas.fill(ctx, trackX, py + LIST_Y + 2, 4, LIST_H - 4, 0x40FFFFFF);
            int thumbH = Math.max(16, (LIST_H - 4) * visible.size() / Math.max(1, displayEntries.size()));
            int thumbY = py + LIST_Y + 2 + ((LIST_H - 4 - thumbH) * scrollOffset / Math.max(1, maxScroll));
            EfCanvas.fill(ctx, trackX, thumbY, 4, thumbH, pal.signal());
        }
    }

    private void paintMissingSummaryRow(VDrawContext ctx, int px, int py, int relX, int relY, VisibleSlot slot) {
        MissingMaterialSummary summary = slot.entry().missingSummary();
        if (summary == null) {
            return;
        }
        int rx = px + LIST_X;
        int ry = py + slot.relY();
        int rowRelY = slot.relY();
        boolean hover = inside(relX, relY, LIST_X, rowRelY, LIST_W - 8, ROW_H - 1);
        int rowBg = hover ? 0xFF281E20 : 0xFF1E1719;
        EfCanvas.fill(ctx, rx + 1, ry + 1, LIST_W - 10, ROW_H - 2, rowBg);
        EfCanvas.fill(ctx, rx + 1, ry + 1, 2, ROW_H - 2, 0xFFB85454);

        ctx.drawItem(summary.sample(), rx + 12, ry + 6, 0, 0);

        String topRight = "共需 " + summary.totalCount() + " 个";
        int maxStack = Math.max(1, summary.sample().getMaxStackSize());
        String stackText = formatStackSummary(summary.totalCount(), maxStack);
        String bottomRight = summary.totalCount() > maxStack ? stackText + " · 不可购买" : "不可购买";
        int rightW = Math.max(EfCanvas.textWidth(topRight), EfCanvas.textWidth(bottomRight));
        int textMaxW = Math.max(80, LIST_W - 36 - 18 - rightW);

        EfCanvas.text(ctx, trimToWidth(summary.displayName(), textMaxW), rx + 34, ry + 4, 0xFFF2D6D6);

        String sub;
        List<MissingSource> sources = summary.sources();
        if (sources.size() == 1 && sources.get(0).productName().equals(summary.displayName())) {
            sub = "投影直接缺失 · 商店中不存在";
        } else {
            StringBuilder sb = new StringBuilder("来源(").append(sources.size()).append("项): ");
            for (int i = 0; i < sources.size(); i++) {
                if (i > 0) {
                    sb.append("、");
                }
                MissingSource src = sources.get(i);
                sb.append(src.productName()).append("×").append(src.count());
            }
            sub = sb.toString();
        }
        EfCanvas.text(ctx, trimToWidth(sub, textMaxW), rx + 34, ry + 16, 0xFFA8A0A4);

        EfCanvas.text(ctx, topRight, rx + LIST_W - 14 - EfCanvas.textWidth(topRight), ry + 4, 0xFFE89078);
        EfCanvas.text(ctx, bottomRight, rx + LIST_W - 14 - EfCanvas.textWidth(bottomRight), ry + 16, 0xFFD46A6A);
    }

    private void paintTreeNodeRow(VDrawContext ctx, int px, int py, int relX, int relY, VisibleSlot slot) {
        DisplayEntry entry = slot.entry();
        ShopRecipePlanner.PlanNode node = entry.treeNode();
        if (node == null) {
            return;
        }
        MaterialRow owner = entry.row();
        int rx = px + LIST_X;
        int ry = py + slot.relY();
        int rowRelY = slot.relY();
        boolean hover = inside(relX, relY, LIST_X + 18, rowRelY, LIST_W - 26, TREE_ROW_H - 1);

        boolean isUnavailableOwner = owner.kind == RowKind.UNAVAILABLE;
        boolean bright = owner.selected || isUnavailableOwner;
        int bg;
        if (isUnavailableOwner) {
            bg = node.unavailable()
                    ? (hover ? 0xFF281D1E : 0xFF1F1718)
                    : (hover ? 0xFF1F2723 : 0xFF181E1C);
        } else {
            bg = owner.selected
                    ? (hover ? 0xFF212B2E : 0xFF192023)
                    : (hover ? 0xFF232327 : 0xFF1A1A1D);
        }
        EfCanvas.fill(ctx, rx + 18, ry, LIST_W - 27, TREE_ROW_H - 1, bg);
        int barColor;
        if (node.unavailable()) {
            barColor = node.children().isEmpty() ? 0xFFB85454 : 0xFFC28A4E;
        } else if (isUnavailableOwner) {
            barColor = 0xFF4F9A6E;
        } else {
            barColor = owner.selected ? 0xFF428EA1 : 0xFF44484D;
        }
        EfCanvas.fill(ctx, rx + 18, ry, 2, TREE_ROW_H - 1, barColor);

        int treeBaseX = rx + 24;
        int lineColor = isUnavailableOwner ? 0xFF6B5A5C : (owner.selected ? 0xFF4C8090 : 0xFF55595E);
        boolean[] ancestors = entry.ancestorLast();
        for (int d = 1; d < entry.depth(); d++) {
            if (d - 1 < ancestors.length && !ancestors[d - 1]) {
                int ax = treeBaseX + (d - 1) * TREE_INDENT + 4;
                EfCanvas.fill(ctx, ax, ry, 1, TREE_ROW_H, lineColor);
            }
        }
        int lineX = treeBaseX + Math.max(0, entry.depth() - 1) * TREE_INDENT + 4;
        int vertH = entry.isLast() ? (TREE_ROW_H / 2 + 1) : TREE_ROW_H;
        EfCanvas.fill(ctx, lineX, ry, 1, vertH, lineColor);
        EfCanvas.fill(ctx, lineX, ry + TREE_ROW_H / 2, 8, 1, lineColor);

        int iconX = lineX + 10;
        ctx.drawItem(node.sample(), iconX, ry + 2, 0, 0);

        int reused = node.reusedTotal();
        int remainingAcq = Math.max(0, node.requiredCount() - reused);
        String rightTag;
        int rightColor;
        if (reused > 0 && remainingAcq == 0) {
            if (node.reusedLooseCount() > 0 && node.reusedShulkerCount() > 0) {
                rightTag = "复用 · 包" + node.reusedLooseCount() + "+盒" + node.reusedShulkerCount();
            } else if (node.reusedShulkerCount() > 0) {
                rightTag = "复用 · 潜影盒×" + node.reusedShulkerCount();
            } else {
                rightTag = "复用 · 背包×" + node.reusedLooseCount();
            }
            rightColor = bright ? 0xFF6AE89E : 0xFF568B6E;
        } else if (node.unavailable()) {
            if (node.children().isEmpty()) {
                rightTag = reused > 0 ? "不可购买(缺" + remainingAcq + ")" : "不可购买";
                rightColor = 0xFFD46A6A;
            } else {
                rightTag = "缺上游原料";
                rightColor = 0xFFE8A866;
            }
        } else if (node.fromShop()) {
            String buyPrefix = reused > 0 ? "直购×" + remainingAcq : (isUnavailableOwner ? "可购" : "直购");
            if (node.cached() != null && node.cached().buyPrice >= 0.0D) {
                rightTag = buyPrefix + " · $" + ShopItemMatcher.formatPrice(node.knownCost());
                rightColor = bright ? 0xFF8BE03C : 0xFF6A9450;
            } else {
                rightTag = buyPrefix + " · 待查价";
                rightColor = pal.ink2();
            }
        } else {
            rightTag = reused > 0 ? "复用+合成" : "中间合成";
            rightColor = bright ? 0xFF66D4E8 : 0xFF568B96;
        }

        int rightW = EfCanvas.textWidth(rightTag);
        int textX = iconX + 20;
        int maxLabelW = Math.max(40, (rx + LIST_W - 22 - rightW) - textX);
        String namePart = nodeLabel(node) + " ×" + node.requiredCount();
        if (reused > 0 && remainingAcq > 0) {
            namePart += " (复用" + reused + ")";
        } else if (!node.fromShop() && !node.children().isEmpty() && node.producedCount() > node.requiredCount()) {
            namePart += " (产" + node.producedCount() + ")";
        }
        int labelColor;
        if (node.unavailable()) {
            labelColor = node.children().isEmpty() ? 0xFFE69A9A : 0xFFE8C89E;
        } else if (reused > 0 && remainingAcq == 0) {
            labelColor = bright ? 0xFFCDEEE0 : pal.ink2();
        } else if (node.fromShop()) {
            labelColor = bright ? pal.ink() : pal.ink2();
        } else {
            labelColor = bright ? 0xFFCDE7EE : pal.ink2();
        }
        EfCanvas.text(ctx, trimToWidth(namePart, maxLabelW), textX, ry + 6, labelColor);
        EfCanvas.text(ctx, rightTag, rx + LIST_W - 14 - rightW, ry + 6, rightColor);
    }

    private void paintFooter(VDrawContext ctx, int px, int py, int relX, int relY) {
        int selectedDirect = 0;
        int selectedCraft = 0;
        int selectedCount = 0;
        double estCost = 0.0D;
        boolean hasUnknownPrice = false;
        for (MaterialRow row : allRows) {
            if (!row.selected || row.buyAmount <= 0 || row.kind == RowKind.UNAVAILABLE) {
                continue;
            }
            selectedCount += row.buyAmount;
            if (row.kind == RowKind.DIRECT_SHOP && row.cached != null) {
                selectedDirect++;
                int netBuy = row.netDirectBuyAmount();
                if (netBuy > 0) {
                    if (row.cached.buyPrice >= 0.0D) {
                        estCost += row.cached.buyPrice * netBuy;
                    } else {
                        hasUnknownPrice = true;
                    }
                }
            } else if (row.kind == RowKind.CRAFT_FROM_RAW && row.craftPlan != null) {
                selectedCraft++;
                estCost += row.craftPlan.knownCost();
                if (row.craftPlan.hasUnknownPrice()) {
                    hasUnknownPrice = true;
                }
            }
        }

        boolean shulkerOn = ShopHelperModule.INSTANCE != null && ShopHelperModule.INSTANCE.autoPackShulker.get();
        int prepBoxes = 0;
        if (shulkerOn && shulkerPrepPlan != null) {
            prepBoxes = shulkerPrepPlan.expectedProduced();
            estCost += shulkerPrepPlan.knownCost();
            if (shulkerPrepPlan.hasUnknownPrice()) {
                hasUnknownPrice = true;
            }
        }

        String stats;
        if (onlyMissingMaterials) {
            long totalMissingQty = 0;
            for (MissingMaterialSummary s : filteredMissingSummaries) {
                totalMissingQty += s.totalCount();
            }
            stats = "仅看不可购上游原料: " + filteredMissingSummaries.size() + " 种 / 共 " + totalMissingQty + " 个";
        } else {
            stats = "直购 "
                    + selectedDirect
                    + " · 合成 "
                    + selectedCraft
                    + " ("
                    + selectedCount
                    + "个)"
                    + (prepBoxes > 0 ? " +补" + prepBoxes + "盒" : "")
                    + " · 预计: $"
                    + ShopItemMatcher.formatPrice(estCost)
                    + (hasUnknownPrice ? "+" : "");
        }
        EfCanvas.text(ctx, trimToWidth(stats, EXPORT_X - 16), px + 10, py + FOOTER_Y + 6, pal.ink());

        boolean hasExportable = hasExportableUnavailable();
        boolean exportHot = hasExportable && inside(relX, relY, EXPORT_X, FOOTER_Y, EXPORT_W, FOOTER_H);
        int exportBg = !hasExportable ? 0xFF333336 : (exportHot ? 0xFF38383C : pal.chip());
        EfCanvas.cutFill(ctx, px + EXPORT_X, py + FOOTER_Y, EXPORT_W, FOOTER_H, exportBg, pal.cut(), EfCanvas.Corner.BR);
        String exportTxt = "导出MD";
        EfCanvas.text(
                ctx,
                exportTxt,
                px + EXPORT_X + (EXPORT_W - EfCanvas.textWidth(exportTxt)) / 2,
                py + FOOTER_Y + 7,
                hasExportable ? pal.ink() : 0xFF6A6A6E);

        paintToolbarButton(
                ctx, px + BACK_X, py + FOOTER_Y, BACK_W, FOOTER_H, "返回", false,
                inside(relX, relY, BACK_X, FOOTER_Y, BACK_W, FOOTER_H));

        boolean buyHot = inside(relX, relY, BUY_X, FOOTER_Y, BUY_W, FOOTER_H);
        boolean canBuy = (selectedDirect + selectedCraft) > 0;
        int buyBg = !canBuy ? 0xFF333336 : (buyHot ? 0xFF8BE03C : 0xFF4F8E24);
        EfCanvas.cutFill(ctx, px + BUY_X, py + FOOTER_Y, BUY_W, FOOTER_H, buyBg, pal.cut(), EfCanvas.Corner.BR);
        String buyTxt = "开始购买";
        EfCanvas.text(
                ctx,
                buyTxt,
                px + BUY_X + (BUY_W - EfCanvas.textWidth(buyTxt)) / 2,
                py + FOOTER_Y + 7,
                !canBuy ? pal.ink2() : (buyHot ? pal.onSignal() : 0xFFFFFFFF));
    }

    private void paintTooltip(VDrawContext ctx, int mouseX, int mouseY, int relX, int relY) {
        if (inside(relX, relY, MISSING_BTN_X, TOOLBAR_Y, MISSING_BTN_W, TOOL_H)) {
            List<Component> lines = new ArrayList<>();
            lines.add(Component.literal(
                    "§f仅显示不可购买的上游缺失材料（当前: " + (onlyMissingMaterials ? "§a开启" : "§7关闭") + "§f）"));
            lines.add(Component.literal("§7开启后汇总展示所有合成树中不可购买的上游原料及无配方缺失材料总和。"));
            if (allMissingSummaries.isEmpty()) {
                lines.add(Component.literal("§a当前没有不可购买的上游缺失材料"));
            } else {
                long sum = 0;
                for (MissingMaterialSummary s : allMissingSummaries) {
                    sum += s.totalCount();
                }
                lines.add(Component.literal("§e当前汇总: §f" + allMissingSummaries.size() + " §e种 / 共 §f" + sum + " §e个"));
                lines.add(Component.literal("§7开启状态下点击底部「导出MD」将直接导出本汇总表。"));
            }
            ctx.drawTooltip(lines, Optional.empty(), mouseX, mouseY);
            return;
        }
        if (inside(relX, relY, SHULKER_BTN_X, TOP_BAR_Y, SHULKER_BTN_W, TOP_BAR_H)) {
            boolean shulkerOn = ShopHelperModule.INSTANCE != null && ShopHelperModule.INSTANCE.autoPackShulker.get();
            List<Component> lines = new ArrayList<>();
            lines.add(Component.literal("§f空潜影盒暂存（全局设置: " + (shulkerOn ? "§a开启" : "§7关闭") + "§f）"));
            lines.add(Component.literal("§7开启后购买/合成途中背包将满时，自动放置§b空潜影盒§7存入并继续。"));
            lines.add(Component.literal(
                    "§e当前勾选估算: §f"
                            + selectedSlotsNeeded
                            + " 格 §7→ 约需 §b"
                            + selectedBoxesNeeded
                            + " 个§7潜影盒（全蓝图共约 "
                            + allBoxesNeeded
                            + " 个）"));
            if (shulkerBoxDeficit > 0) {
                lines.add(Component.literal(
                        "§a背包空潜影盒: §f"
                                + emptyShulkerCount
                                + " 个 §7| §e还差 §f"
                                + shulkerBoxDeficit
                                + " 个§e才能装全"));
                if (shulkerPrepPlan != null) {
                    int canPrep = shulkerPrepPlan.expectedProduced();
                    String costTag = shulkerPrepPlan.rawNeeds().isEmpty()
                            ? "全复用库存 $0"
                            : "购料 $" + ShopItemMatcher.formatPrice(shulkerPrepPlan.knownCost())
                                    + (shulkerPrepPlan.hasUnknownPrice() ? "+" : "");
                    lines.add(Component.literal(
                            "§b可自动用箱子+潜影壳合成: §f"
                                    + canPrep
                                    + "/"
                                    + shulkerBoxDeficit
                                    + " 个 §7("
                                    + shulkerPrepPlan.summaryText()
                                    + " · "
                                    + costTag
                                    + ")"));
                    if (shulkerOn) {
                        lines.add(Component.literal("§a点击「开始购买」时会先补齐箱子/潜影壳并按需现场合盒暂存"));
                    }
                } else {
                    lines.add(Component.literal("§c背包与商店中均缺少足够的箱子/潜影壳，无法自动补合空盒"));
                }
            } else {
                lines.add(Component.literal("§a背包空潜影盒: §f" + emptyShulkerCount + " 个（已足够装下当前勾选项）"));
            }
            ctx.drawTooltip(lines, Optional.empty(), mouseX, mouseY);
            return;
        }
        if (inside(relX, relY, EXCLUDE_BTN_X, TOP_BAR_Y, EXCLUDE_BTN_W, TOP_BAR_H)) {
            List<Component> lines = new ArrayList<>();
            lines.add(Component.literal("§f扫箱排除（断点续购）"));
            lines.add(Component.literal("§7静默读取周围 6 格内的箱子、大箱子、木桶与地上潜影盒"));
            lines.add(Component.literal("§7（同时统计箱子内部潜影盒所装材料），并从当前待买数量中排除。"));
            if (scannedChestContainerCount > 0) {
                lines.add(Component.literal(
                        "§a本次已扫描 §f"
                                + scannedChestContainerCount
                                + " §a个容器，已排除 §e"
                                + totalExcludedFromChests
                                + " §a个已有材料（点击可重新扫描）"));
            } else {
                lines.add(Component.literal("§e若中途中断购买，点击此按钮即可跳过已存进周围箱子的材料"));
            }
            ctx.drawTooltip(lines, Optional.empty(), mouseX, mouseY);
            return;
        }
        if (inside(relX, relY, EXPORT_X, FOOTER_Y, EXPORT_W, FOOTER_H)) {
            List<Component> lines = new ArrayList<>();
            lines.add(Component.literal("§f导出不可补全材料（Markdown 表格）"));
            if (hasExportableUnavailable()) {
                lines.add(Component.literal("§7将当前所有「商店无售且不可合成」的缺失材料导出为 Markdown 表格，"));
                lines.add(Component.literal("§7同时复制到剪贴板并保存至 §fconfig/slimefunhelper-plus/shophelper/exports/"));
            } else {
                lines.add(Component.literal("§a当前没有商店无售/不可合成的缺失材料"));
            }
            ctx.drawTooltip(lines, Optional.empty(), mouseX, mouseY);
            return;
        }
        if (inside(relX, relY, PROBE_BTN_X, TOP_BAR_Y, PROBE_BTN_W, TOP_BAR_H)) {
            List<Component> lines = new ArrayList<>();
            lines.add(Component.literal("§f一键静默查价"));
            lines.add(Component.literal("§7自动按页依次点开对应商店交易窗口抓取买价，完成后返回本界面。"));
            if (unpricedProbeCount > 0) {
                lines.add(Component.literal("§e当前有 §f" + unpricedProbeCount + " §e项直售/合原料尚未记录价格，点击立即批量查价"));
            } else if (totalProbeCount > 0) {
                lines.add(Component.literal("§a当前可购/合原料均已有价格；点击可重新刷新全部（共 " + totalProbeCount + " 项）"));
            } else {
                lines.add(Component.literal("§7当前筛选列表暂无可查价的商店材料"));
            }
            ctx.drawTooltip(lines, Optional.empty(), mouseX, mouseY);
            return;
        }
        List<VisibleSlot> visible = computeVisibleSlots();
        for (VisibleSlot slot : visible) {
            int rowRelY = slot.relY();
            DisplayEntry entry = slot.entry();
            if (entry.isMissingSummary()) {
                if (!inside(relX, relY, LIST_X, rowRelY, LIST_W - 8, slot.height() - 1)) {
                    continue;
                }
                MissingMaterialSummary summary = entry.missingSummary();
                if (summary == null) {
                    continue;
                }
                List<Component> lines = new ArrayList<>();
                lines.add(Component.literal("§f" + summary.displayName()));
                lines.add(Component.literal("§7ID: " + summary.cacheKey()));
                int maxStack = Math.max(1, summary.sample().getMaxStackSize());
                lines.add(Component.literal(
                        "§c不可购买上游材料 · 总计需: §f"
                                + summary.totalCount()
                                + " 个 §7("
                                + formatStackSummary(summary.totalCount(), maxStack)
                                + ")"));
                lines.add(Component.literal("§7需求来源明细:"));
                int shown = 0;
                for (MissingSource src : summary.sources()) {
                    if (shown >= 10) {
                        lines.add(Component.literal("§7  ... 等共 " + summary.sources().size() + " 项"));
                        break;
                    }
                    lines.add(Component.literal("§7  - §f" + src.productName() + " §e×" + src.count()));
                    shown++;
                }
                ctx.drawTooltip(lines, Optional.empty(), mouseX, mouseY);
                return;
            }
            if (entry.isTreeNode()) {
                if (!inside(relX, relY, LIST_X + 18, rowRelY, LIST_W - 26, slot.height() - 1)) {
                    continue;
                }
                ShopRecipePlanner.PlanNode node = entry.treeNode();
                if (node == null) {
                    continue;
                }
                List<Component> lines = new ArrayList<>();
                lines.add(Component.literal("§f" + nodeLabel(node) + " §7×" + node.requiredCount()));
                lines.add(Component.literal("§7ID: " + node.cacheKey()));
                lines.add(Component.literal("§7所属成品: §f" + entry.row().displayName));
                if (node.reusedLooseCount() > 0) {
                    lines.add(Component.literal("§a背包直接复用: §f" + node.reusedLooseCount() + " 个"));
                }
                if (node.reusedShulkerCount() > 0) {
                    lines.add(Component.literal("§a潜影盒自动取出: §f" + node.reusedShulkerCount() + " 个"));
                }
                int remAcq = Math.max(0, node.requiredCount() - node.reusedTotal());
                if (remAcq == 0 && node.reusedTotal() > 0) {
                    lines.add(Component.literal("§a本项材料已全部从背包/潜影盒复用，无需购买"));
                } else if (node.unavailable()) {
                    if (node.children().isEmpty()) {
                        lines.add(Component.literal("§c商店中不存在（不可购买）· 仍缺 " + remAcq + " 个"));
                        lines.add(Component.literal("§7需手动获取该上游材料后，才可合成 §f" + entry.row().displayName));
                    } else {
                        lines.add(Component.literal("§e中间合成产物（下游含不可购原料）：§f预计产出 " + node.producedCount() + " 个"));
                        if (node.knownCost() > 0.0D || !node.hasUnknownPrice()) {
                            lines.add(Component.literal(
                                    "§6其中可购原料合计: §a$"
                                            + ShopItemMatcher.formatPrice(node.knownCost())
                                            + (node.hasUnknownPrice() ? "+" : "")));
                        }
                    }
                } else if (node.fromShop() && node.cached() != null) {
                    lines.add(Component.literal(
                            "§b商店直购: §f" + node.cached().shopTitle + " (#" + node.cached().slotIndex + ") · 需购 " + remAcq + " 个"));
                    if (node.cached().buyPrice >= 0.0D) {
                        lines.add(Component.literal(
                                "§6单价: §f$"
                                        + ShopItemMatcher.formatPrice(node.cached().buyPrice)
                                        + " §7| 小计: §a$"
                                        + ShopItemMatcher.formatPrice(node.knownCost())));
                    } else {
                        lines.add(Component.literal("§7买价未记录"));
                    }
                } else {
                    lines.add(Component.literal("§b中间合成产物：§f预计产出 " + node.producedCount() + " 个（拆解原料见下级缩进）"));
                    if (node.knownCost() > 0.0D || !node.hasUnknownPrice()) {
                        lines.add(Component.literal(
                                "§6下级原料合计: §a$"
                                        + ShopItemMatcher.formatPrice(node.knownCost())
                                        + (node.hasUnknownPrice() ? "+" : "")));
                    }
                }
                ctx.drawTooltip(lines, Optional.empty(), mouseX, mouseY);
                return;
            }
            if (!inside(relX, relY, LIST_X, rowRelY, 226, slot.height() - 1)) {
                continue;
            }
            MaterialRow row = entry.row();
            List<Component> lines = new ArrayList<>();
            lines.add(Component.literal("§f" + row.displayName));
            lines.add(Component.literal("§7ID: " + row.cacheKey));
            lines.add(Component.literal("§e投影缺口: §f" + row.shortage + " §7| §a背包已有: §f" + row.available));
            if (row.chestExcludedAmount > 0) {
                lines.add(Component.literal(
                        "§a周围箱子已排除: §f"
                                + row.chestExcludedAmount
                                + " §7| 仍需补购: §f"
                                + row.buyAmount));
            }
            if (row.kind == RowKind.DIRECT_SHOP && row.cached != null) {
                lines.add(Component.literal("§b商店位置: " + row.cached.shopTitle + " (#" + row.cached.slotIndex + ")"));
                if (row.shulkerReuseAmount > 0) {
                    lines.add(Component.literal("§a潜影盒自动取出: §f" + row.shulkerReuseAmount + " §7| 仍需购买: §f" + row.netDirectBuyAmount()));
                }
                if (row.netDirectBuyAmount() <= 0) {
                    lines.add(Component.literal("§a本项可全部从潜影盒取出，预计花费: §f$0"));
                } else if (row.cached.buyPrice >= 0.0D) {
                    lines.add(Component.literal(
                            "§6单价: §f$" + ShopItemMatcher.formatPrice(row.cached.buyPrice)
                                    + " §7| 本行预计: §a$"
                                    + ShopItemMatcher.formatPrice(row.cached.buyPrice * row.netDirectBuyAmount())));
                } else {
                    lines.add(Component.literal("§7买价未记录"));
                }
            } else if (row.kind == RowKind.CRAFT_FROM_RAW && row.craftPlan != null) {
                lines.add(Component.literal("§b来源: §f优先复用背包/潜影盒材料，不足部分购料自动合成（预计产出 " + row.craftPlan.expectedProduced() + " 个）"));
                for (ShopRecipePlanner.ReuseNeed reuse : row.craftPlan.reuseNeeds()) {
                    lines.add(Component.literal(
                            "§a  复用: §f"
                                    + ShopItemMatcher.displayLabel(reuse.sample())
                                    + " ×"
                                    + reuse.total()
                                    + " §7(背包"
                                    + reuse.looseCount()
                                    + " / 潜影盒"
                                    + reuse.shulkerCount()
                                    + ")"));
                }
                for (ShopRecipePlanner.RawNeed need : row.craftPlan.rawNeeds()) {
                    String rnName = need.cached().displayName != null && !need.cached().displayName.isBlank()
                            ? need.cached().displayName
                            : ShopItemMatcher.displayLabel(need.sample());
                    String pricePart = need.cached().buyPrice >= 0.0D
                            ? " §a($" + ShopItemMatcher.formatPrice(need.cached().buyPrice * need.count()) + ")"
                            : " §7(待查价)";
                    lines.add(Component.literal("§7  购买: §f" + rnName + " ×" + need.count() + pricePart));
                }
                if (row.craftPlan.steps().stream().anyMatch(s -> !s.recipe().fits2x2())) {
                    lines.add(Component.literal("§e含 3×3 工作台配方：合成时需附近或背包内有工作台"));
                }
            } else if (row.kind == RowKind.CRAFT_FROM_RAW) {
                lines.add(Component.literal("§e当前所需库存复用材料已被上方勾选项占用"));
            } else if (row.kind == RowKind.UNAVAILABLE && row.partialTree != null) {
                lines.add(Component.literal("§e商店未直售，可按合成树拆解（因含不可购上游材料暂不支持一键补全）"));
                for (ShopRecipePlanner.ReuseNeed reuse : row.partialTree.reuseNeeds()) {
                    lines.add(Component.literal(
                            "§a  可复用: §f"
                                    + ShopItemMatcher.displayLabel(reuse.sample())
                                    + " ×"
                                    + reuse.total()
                                    + " §7(背包"
                                    + reuse.looseCount()
                                    + " / 潜影盒"
                                    + reuse.shulkerCount()
                                    + ")"));
                }
                for (ShopRecipePlanner.RawNeed need : row.partialTree.buyableNeeds()) {
                    String rnName = need.cached().displayName != null && !need.cached().displayName.isBlank()
                            ? need.cached().displayName
                            : ShopItemMatcher.displayLabel(need.sample());
                    String pricePart = need.cached().buyPrice >= 0.0D
                            ? " §a($" + ShopItemMatcher.formatPrice(need.cached().buyPrice * need.count()) + ")"
                            : " §7(待查价)";
                    lines.add(Component.literal("§a  可购买: §f" + rnName + " ×" + need.count() + pricePart));
                }
                for (ShopRecipePlanner.MissingNeed miss : row.partialTree.missingNeeds()) {
                    lines.add(Component.literal(
                            "§c  不可购: §f" + ShopItemMatcher.displayLabel(miss.sample()) + " ×" + miss.count()));
                }
            } else {
                lines.add(Component.literal("§c商店中不存在"));
                lines.add(Component.literal("§7当前服务器商店缓存及可用合成配方中均无法补全该物品"));
                if (!jeiAvailable) {
                    lines.add(Component.literal("§e提示: 当前未检测到 JEI 运行时，仅参考客户端已解锁配方"));
                }
            }
            ctx.drawTooltip(lines, Optional.empty(), mouseX, mouseY);
            return;
        }
    }

    private void paintToolbarButton(
            VDrawContext ctx, int x, int y, int w, int h, String label, boolean active, boolean hovered) {
        int bg = active
                ? (hovered ? pal.signal() : 0xFF3B4A27)
                : (hovered ? 0xFF38383C : pal.chip());
        EfCanvas.cutFill(ctx, x, y, w, h, bg, pal.cut(), EfCanvas.Corner.BR);
        int fg = active ? (hovered ? pal.onSignal() : pal.signal()) : pal.ink();
        String drawn = trimToWidth(label, Math.max(8, w - 4));
        EfCanvas.text(ctx, drawn, x + (w - EfCanvas.textWidth(drawn)) / 2, y + (h - 8) / 2, fg);
    }

    private void paintQuickButton(
            VDrawContext ctx, int x, int y, int w, int h, String label, boolean active, boolean hovered) {
        int bg = active
                ? (hovered ? 0xE04A602C : 0xC02F3D1E)
                : (hovered ? 0xD034343B : 0xB818181E);
        int border = active ? pal.signal() : (hovered ? 0xC0FFFFFF : 0x70CCCCCC);
        int fg = active ? pal.signal() : (hovered ? 0xFFFFFFFF : pal.ink());
        EfCanvas.fill(ctx, x, y, w, h, bg);
        EfCanvas.fill(ctx, x, y, w, 1, border);
        EfCanvas.fill(ctx, x, y + h - 1, w, 1, border);
        EfCanvas.fill(ctx, x, y, 1, h, border);
        EfCanvas.fill(ctx, x + w - 1, y, 1, h, border);
        String drawn = trimToWidth(label, Math.max(8, w - 6));
        EfCanvas.text(ctx, drawn, x + (w - EfCanvas.textWidth(drawn)) / 2, y + (h - 8) / 2, fg);
    }

    private boolean click(EfWidget self, double mouseX, double mouseY, int button) {
        if (button != 0) {
            return false;
        }
        int rx = (int) Math.floor(mouseX) - panelX;
        int ry = (int) Math.floor(mouseY) - panelY;
        if (rx < 0 || ry < TOP_BAR_Y || rx >= PANEL_W || ry >= PANEL_H) {
            return false;
        }
        if (inside(rx, ry, SHULKER_BTN_X, TOP_BAR_Y, SHULKER_BTN_W, TOP_BAR_H)) {
            if (ShopHelperModule.INSTANCE != null) {
                ShopHelperModule.INSTANCE.autoPackShulker.set(
                        !ShopHelperModule.INSTANCE.autoPackShulker.get());
                rebuildDisplayEntries();
            }
            return true;
        }
        if (inside(rx, ry, EXCLUDE_BTN_X, TOP_BAR_Y, EXCLUDE_BTN_W, TOP_BAR_H)) {
            startScanNearbyChests();
            return true;
        }
        if (inside(rx, ry, PROBE_BTN_X, TOP_BAR_Y, PROBE_BTN_W, TOP_BAR_H)) {
            startOneClickPriceProbe();
            return true;
        }
        if (inside(rx, ry, SCAN_BTN_X, TOP_BAR_Y, SCAN_BTN_W, TOP_BAR_H)) {
            ShopHelperModule mod = ShopHelperModule.INSTANCE;
            if (mod == null || !mod.ensureEnabledWithHint()) {
                return true;
            }
            Screen back = this.parentScreen;
            MaterialListBase list = this.materialList;
            Map<String, Integer> prevExcluded = this.nearbyChestExcluded;
            int prevScanCount = this.scannedChestContainerCount;
            closeToGame();
            mod.getEngine().startFullCatalogScan(
                    () -> Tasks.scheduleDelayed(
                            () -> ClientUtils.setScreen(
                                    Minecraft.getInstance(),
                                    new LitematicaMaterialBuyScreen(back, list, prevExcluded, prevScanCount)),
                            2));
            return true;
        }
        if (ry < 0) {
            return false;
        }
        if (inside(rx, ry, SEARCH_X, TOOLBAR_Y, SEARCH_W, TOOL_H)) {
            return false;
        }
        if (inside(rx, ry, SEL_ALL_X, TOOLBAR_Y, SEL_BTN_W, TOOL_H)) {
            for (MaterialRow row : filteredRows) {
                if (row.kind != RowKind.UNAVAILABLE && row.buyAmount > 0) {
                    row.selected = true;
                }
            }
            recomputeAllocations();
            return true;
        }
        if (inside(rx, ry, SEL_NONE_X, TOOLBAR_Y, SEL_BTN_W + 4, TOOL_H)) {
            for (MaterialRow row : filteredRows) {
                row.selected = false;
            }
            recomputeAllocations();
            return true;
        }
        if (inside(rx, ry, MISSING_BTN_X, TOOLBAR_Y, MISSING_BTN_W, TOOL_H)) {
            onlyMissingMaterials = !onlyMissingMaterials;
            scrollOffset = 0;
            rebuildDisplayEntries();
            syncRowQtyBoxes();
            return true;
        }

        if (inside(rx, ry, EXPORT_X, FOOTER_Y, EXPORT_W, FOOTER_H)) {
            exportUnavailableToMarkdown();
            return true;
        }
        if (inside(rx, ry, BACK_X, FOOTER_Y, BACK_W, FOOTER_H)) {
            onClose();
            return true;
        }
        if (inside(rx, ry, BUY_X, FOOTER_Y, BUY_W, FOOTER_H)) {
            startSelectedBuy();
            return true;
        }

        List<VisibleSlot> visible = computeVisibleSlots();
        for (VisibleSlot slot : visible) {
            int rowRelY = slot.relY();
            if (!inside(rx, ry, LIST_X, rowRelY, LIST_W - 8, slot.height() - 1)) {
                continue;
            }
            DisplayEntry entry = slot.entry();
            if (entry.isMissingSummary() || entry.isTreeNode()) {
                return true;
            }
            MaterialRow row = entry.row();
            if (row == null) {
                return true;
            }
            if (row.kind == RowKind.UNAVAILABLE) {
                if (row.hasTree()) {
                    row.treeExpanded = !row.treeExpanded;
                    rebuildDisplayEntries();
                    syncRowQtyBoxes();
                }
                return true;
            }
            int localX = rx - LIST_X;
            boolean hasTree = row.hasTree();
            if (hasTree && inside(localX, ry - rowRelY, EXPAND_REL_X, 6, EXPAND_BTN_W, 16)) {
                row.treeExpanded = !row.treeExpanded;
                rebuildDisplayEntries();
                syncRowQtyBoxes();
                return true;
            }
            if (inside(localX, ry - rowRelY, QTY_BOX_REL_X, 6, QTY_BOX_W, 16)) {
                return false;
            }
            if (inside(localX, ry - rowRelY, MINUS_REL_X, 6, STEP_BTN_W, 16)) {
                setRowAmount(row, Math.max(0, row.buyAmount - 1));
                return true;
            }
            if (inside(localX, ry - rowRelY, PLUS_REL_X, 6, STEP_BTN_W, 16)) {
                setRowAmount(row, row.buyAmount + 1);
                return true;
            }
            if (inside(localX, ry - rowRelY, PLUS64_REL_X, 6, STEP64_BTN_W, 16)) {
                setRowAmount(row, row.buyAmount + 64);
                return true;
            }
            if (row.buyAmount <= 0 && !row.selected) {
                setRowAmount(row, 1);
                return true;
            }
            row.selected = !row.selected;
            recomputeAllocations();
            return true;
        }
        return false;
    }

    private void setRowAmount(MaterialRow row, int amount) {
        updateRowBuyAmount(row, amount);
        EditBox box = rowQtyBoxes.get(row);
        if (box != null) {
            attachRowQtyResponder(box, row);
        }
    }

    private static boolean isUnobtainableCreativeMaterial(ItemStack stack) {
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

    private boolean hasExportableUnavailable() {
        for (MaterialRow row : allRows) {
            if (row.kind == RowKind.UNAVAILABLE && row.buyAmount > 0) {
                return true;
            }
        }
        return false;
    }

    private void exportUnavailableToMarkdown() {
        if (onlyMissingMaterials) {
            exportMissingSummariesToMarkdown();
            return;
        }
        List<MaterialRow> rows = new ArrayList<>();
        for (MaterialRow row : allRows) {
            if (row.kind == RowKind.UNAVAILABLE && row.buyAmount > 0) {
                rows.add(row);
            }
        }
        if (rows.isEmpty()) {
            Debug.chat("§e[ShopHelper] 当前没有缺失且商店无售/不可合成的材料可导出");
            return;
        }
        rows.sort(Comparator.comparingInt((MaterialRow r) -> r.buyAmount)
                .reversed()
                .thenComparing(r -> r.displayName));

        long totalQty = 0;
        for (MaterialRow r : rows) {
            totalQty += r.buyAmount;
        }

        LocalDateTime now = LocalDateTime.now();
        String title = materialList != null ? materialList.getTitle() : "";
        StringBuilder md = new StringBuilder();
        md.append("# 投影缺失材料清单（商店无售/不可合成）\n\n");
        if (title != null && !title.isBlank()) {
            md.append("- 投影: ").append(title.trim()).append('\n');
        }
        md.append("- 服务器: `").append(serverKey).append("`\n");
        md.append("- 导出时间: ").append(now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))).append('\n');
        md.append("- 总计: ").append(rows.size()).append(" 种 / ").append(totalQty).append(" 个\n\n");
        md.append("| 序号 | 物品名称 | 物品ID | 缺失数量 | 组数换算 |\n");
        md.append("| --- | --- | --- | ---: | ---: |\n");
        for (int i = 0; i < rows.size(); i++) {
            MaterialRow r = rows.get(i);
            String name = escapeMarkdownCell(r.displayName);
            String id = r.cacheKey == null || r.cacheKey.isBlank() ? "-" : "`" + escapeMarkdownCell(r.cacheKey) + "`";
            String stacksStr = formatStackSummary(r.buyAmount, Math.max(1, r.sample.getMaxStackSize()));
            md.append("| ")
                    .append(i + 1)
                    .append(" | ")
                    .append(name)
                    .append(" | ")
                    .append(id)
                    .append(" | ")
                    .append(r.buyAmount)
                    .append(" | ")
                    .append(stacksStr)
                    .append(" |\n");
        }

        String markdown = md.toString();
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.keyboardHandler != null) {
            mc.keyboardHandler.setClipboard(markdown);
        }

        String baseName = ShopServerStore.sanitizeKey(
                title == null || title.isBlank() ? "missing_materials" : title);
        String fileName = baseName + "_" + now.format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")) + ".md";
        Path exportDir = FabricLoader.getInstance()
                .getConfigDir()
                .resolve("slimefunhelper-plus")
                .resolve("shophelper")
                .resolve("exports");
        try {
            Files.createDirectories(exportDir);
            Path outFile = exportDir.resolve(fileName);
            Files.writeString(outFile, markdown, StandardCharsets.UTF_8);
            Debug.chat(
                    "§a[ShopHelper] 已导出 §f"
                            + rows.size()
                            + " §a项不可补全材料（共 §e"
                            + totalQty
                            + " §a个）到剪贴板与 §b"
                            + outFile.toAbsolutePath());
        } catch (IOException e) {
            Debug.info("[ShopHelper] 导出 Markdown 文件失败（已复制到剪贴板）: " + e.getMessage());
            Debug.chat(
                    "§a[ShopHelper] 已将 §f"
                            + rows.size()
                            + " §a项不可补全材料复制到剪贴板（写入文件失败: "
                            + e.getMessage()
                            + "）");
        }
    }

    private void exportMissingSummariesToMarkdown() {
        if (allMissingSummaries.isEmpty()) {
            Debug.chat("§e[ShopHelper] 当前没有不可购买的上游缺失材料可导出");
            return;
        }
        long totalQty = 0;
        for (MissingMaterialSummary s : allMissingSummaries) {
            totalQty += s.totalCount();
        }
        LocalDateTime now = LocalDateTime.now();
        String title = materialList != null ? materialList.getTitle() : "";
        StringBuilder md = new StringBuilder();
        md.append("# 投影不可购买上游原料汇总\n\n");
        if (title != null && !title.isBlank()) {
            md.append("- 投影: ").append(title.trim()).append('\n');
        }
        md.append("- 服务器: `").append(serverKey).append("`\n");
        md.append("- 导出时间: ").append(now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))).append('\n');
        md.append("- 总计: ").append(allMissingSummaries.size()).append(" 种 / ").append(totalQty).append(" 个\n\n");
        md.append("| 序号 | 原料名称 | 物品ID | 总计需求 | 组数换算 | 用途来源 |\n");
        md.append("| --- | --- | --- | ---: | ---: | --- |\n");
        for (int i = 0; i < allMissingSummaries.size(); i++) {
            MissingMaterialSummary s = allMissingSummaries.get(i);
            String name = escapeMarkdownCell(s.displayName());
            String id = s.cacheKey() == null || s.cacheKey().isBlank() ? "-" : "`" + escapeMarkdownCell(s.cacheKey()) + "`";
            String stacksStr = formatStackSummary(s.totalCount(), Math.max(1, s.sample().getMaxStackSize()));
            StringBuilder srcBuf = new StringBuilder();
            for (int j = 0; j < s.sources().size(); j++) {
                if (j > 0) {
                    srcBuf.append("、");
                }
                MissingSource src = s.sources().get(j);
                srcBuf.append(src.productName()).append("×").append(src.count());
            }
            md.append("| ")
                    .append(i + 1)
                    .append(" | ")
                    .append(name)
                    .append(" | ")
                    .append(id)
                    .append(" | ")
                    .append(s.totalCount())
                    .append(" | ")
                    .append(stacksStr)
                    .append(" | ")
                    .append(escapeMarkdownCell(srcBuf.toString()))
                    .append(" |\n");
        }
        String markdown = md.toString();
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.keyboardHandler != null) {
            mc.keyboardHandler.setClipboard(markdown);
        }
        String baseName = ShopServerStore.sanitizeKey(
                title == null || title.isBlank() ? "missing_upstream" : title);
        String fileName = baseName + "_upstream_" + now.format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")) + ".md";
        Path exportDir = FabricLoader.getInstance()
                .getConfigDir()
                .resolve("slimefunhelper-plus")
                .resolve("shophelper")
                .resolve("exports");
        try {
            Files.createDirectories(exportDir);
            Path outFile = exportDir.resolve(fileName);
            Files.writeString(outFile, markdown, StandardCharsets.UTF_8);
            Debug.chat(
                    "§a[ShopHelper] 已导出 §f"
                            + allMissingSummaries.size()
                            + " §a种不可购买上游原料（共 §e"
                            + totalQty
                            + " §a个）到剪贴板与 §b"
                            + outFile.toAbsolutePath());
        } catch (IOException e) {
            Debug.info("[ShopHelper] 导出上游原料 Markdown 文件失败（已复制到剪贴板）: " + e.getMessage());
            Debug.chat(
                    "§a[ShopHelper] 已将 §f"
                            + allMissingSummaries.size()
                            + " §a种不可购买上游原料复制到剪贴板（写入文件失败: "
                            + e.getMessage()
                            + "）");
        }
    }

    private static String escapeMarkdownCell(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return text.replace("|", "\\|").replace("\r", "").replace("\n", " ");
    }

    private static String formatStackSummary(int count, int maxStack) {
        if (count <= 0) {
            return "0 个";
        }
        if (maxStack <= 1) {
            return count + " 个";
        }
        int stacks = count / maxStack;
        int rem = count % maxStack;
        if (stacks <= 0) {
            return rem + " 个";
        }
        if (rem == 0) {
            return stacks + " 组";
        }
        return stacks + " 组 + " + rem + " 个";
    }

    private void startOneClickPriceProbe() {
        ShopHelperModule mod = ShopHelperModule.INSTANCE;
        if (mod == null || !mod.ensureEnabledWithHint()) {
            return;
        }
        List<SilentShopEngine.BuyRequest> targets = collectPriceProbeTargets(true);
        if (targets.isEmpty()) {
            targets = collectPriceProbeTargets(false);
        }
        if (targets.isEmpty()) {
            Debug.chat("§e[ShopHelper] 当前列表没有可查价的商店材料");
            return;
        }
        Screen back = this.parentScreen;
        MaterialListBase list = this.materialList;
        Map<String, Integer> prevExcluded = this.nearbyChestExcluded;
        int prevScanCount = this.scannedChestContainerCount;
        closeToGame();
        if (!mod.getEngine().startBatchPriceProbe(
                targets,
                () -> Tasks.scheduleDelayed(
                        () -> ClientUtils.setScreen(
                                Minecraft.getInstance(),
                                new LitematicaMaterialBuyScreen(back, list, prevExcluded, prevScanCount)),
                        2))) {
            ClientUtils.setScreen(Minecraft.getInstance(), this);
        }
    }

    private void startScanNearbyChests() {
        ShopHelperModule mod = ShopHelperModule.INSTANCE;
        if (mod == null || !mod.ensureEnabledWithHint()) {
            return;
        }
        Screen back = this.parentScreen;
        MaterialListBase list = this.materialList;
        closeToGame();
        if (!mod.getEngine().startScanNearbyContainers(
                6,
                (counts, scannedContainers) -> Tasks.scheduleDelayed(
                        () -> ClientUtils.setScreen(
                                Minecraft.getInstance(),
                                new LitematicaMaterialBuyScreen(back, list, counts, scannedContainers)),
                        2))) {
            ClientUtils.setScreen(Minecraft.getInstance(), this);
        }
    }

    private List<SilentShopEngine.BuyRequest> collectPriceProbeTargets(boolean unpricedOnly) {
        Map<String, SilentShopEngine.BuyRequest> deduped = new LinkedHashMap<>();
        for (MaterialRow row : filteredRows) {
            if (row.kind == RowKind.DIRECT_SHOP && row.cached != null) {
                if (!unpricedOnly || row.cached.buyPrice < 0.0D) {
                    deduped.putIfAbsent(
                            row.cached.cacheKey,
                            new SilentShopEngine.BuyRequest(row.sample, 1, row.cached));
                }
            } else if (row.kind == RowKind.CRAFT_FROM_RAW && row.craftPlan != null) {
                for (ShopRecipePlanner.RawNeed need : row.craftPlan.rawNeeds()) {
                    if (need.cached() != null && (!unpricedOnly || need.cached().buyPrice < 0.0D)) {
                        deduped.putIfAbsent(
                                need.cacheKey(),
                                new SilentShopEngine.BuyRequest(need.sample(), 1, need.cached()));
                    }
                }
            } else if (row.kind == RowKind.UNAVAILABLE && row.partialTree != null) {
                for (ShopRecipePlanner.RawNeed need : row.partialTree.buyableNeeds()) {
                    if (need.cached() != null && (!unpricedOnly || need.cached().buyPrice < 0.0D)) {
                        deduped.putIfAbsent(
                                need.cacheKey(),
                                new SilentShopEngine.BuyRequest(need.sample(), 1, need.cached()));
                    }
                }
            }
        }
        if (ShopHelperModule.INSTANCE != null
                && ShopHelperModule.INSTANCE.autoPackShulker.get()
                && shulkerPrepPlan != null) {
            for (ShopRecipePlanner.RawNeed need : shulkerPrepPlan.rawNeeds()) {
                if (need.cached() != null && (!unpricedOnly || need.cached().buyPrice < 0.0D)) {
                    deduped.putIfAbsent(
                            need.cacheKey(),
                            new SilentShopEngine.BuyRequest(need.sample(), 1, need.cached()));
                }
            }
        }
        return new ArrayList<>(deduped.values());
    }

    private void startSelectedBuy() {
        ShopHelperModule mod = ShopHelperModule.INSTANCE;
        if (mod == null || !mod.ensureEnabledWithHint()) {
            return;
        }
        List<SilentShopEngine.BuyRequest> directRequests = new ArrayList<>();
        List<SilentShopEngine.ExtractRequest> directExtracts = new ArrayList<>();
        List<ShopRecipePlanner.BatchCraftOrder> craftOrders = new ArrayList<>();
        for (MaterialRow row : allRows) {
            if (!row.selected || row.buyAmount <= 0 || row.kind == RowKind.UNAVAILABLE) {
                continue;
            }
            if (row.kind == RowKind.DIRECT_SHOP) {
                if (row.shulkerReuseAmount > 0) {
                    directExtracts.add(new SilentShopEngine.ExtractRequest(row.sample, row.shulkerReuseAmount));
                }
                int netBuy = row.netDirectBuyAmount();
                if (netBuy > 0) {
                    directRequests.add(new SilentShopEngine.BuyRequest(row.sample, netBuy, row.cached));
                }
            } else if (row.kind == RowKind.CRAFT_FROM_RAW && row.craftPlan != null) {
                craftOrders.add(new ShopRecipePlanner.BatchCraftOrder(row.sample, row.buyAmount));
            }
        }
        if (directRequests.isEmpty() && directExtracts.isEmpty() && craftOrders.isEmpty()) {
            Debug.chat("§e[ShopHelper] 请至少勾选一项可购、可复用或可合成的材料");
            return;
        }
        ShopRecipePlanner.CraftPlan prepPlan = mod.autoPackShulker.get() ? this.shulkerPrepPlan : null;
        closeToGame();
        mod.getEngine().startBatchBuyAndCraft(
                directRequests, craftOrders, directExtracts, this.baseStock.copy(), prepPlan);
    }

    private boolean wheel(EfWidget self, double mouseX, double mouseY, double amount) {
        int maxScroll = maxScrollOffset();
        if (maxScroll <= 0 || amount == 0.0D) {
            return false;
        }
        int next = Math.max(0, Math.min(maxScroll, scrollOffset + (amount > 0.0D ? -1 : 1)));
        if (next != scrollOffset) {
            scrollOffset = next;
            syncRowQtyBoxes();
            return true;
        }
        return false;
    }

    private static String nodeLabel(ShopRecipePlanner.PlanNode node) {
        if (node.cached() != null
                && node.cached().displayName != null
                && !node.cached().displayName.isBlank()) {
            return node.cached().displayName;
        }
        return ShopItemMatcher.displayLabel(node.sample());
    }

    @Override
    public void onClose() {
        Minecraft mc = Minecraft.getInstance();
        if (this.parentScreen != null) {
            ClientUtils.setScreen(mc, this.parentScreen);
            return;
        }
        if (this.materialList != null) {
            ClientUtils.setScreen(mc, new GuiMaterialList(this.materialList));
            return;
        }
        ClientUtils.setScreen(mc, null);
    }

    private static void closeToGame() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            ClientUtils.setScreen(mc, null);
        }
    }

    private static boolean inside(int x, int y, int rx, int ry, int rw, int rh) {
        return x >= rx && x < rx + rw && y >= ry && y < ry + rh;
    }

    private static int parsePositiveInt(String text, int fallback) {
        if (text == null || text.isBlank()) {
            return fallback;
        }
        try {
            return Math.max(0, Integer.parseInt(text.trim()));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static String trimToWidth(String text, int maxWidth) {
        if (text == null || text.isEmpty() || EfCanvas.textWidth(text) <= maxWidth) {
            return text == null ? "" : text;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (EfCanvas.textWidth(sb.toString() + c + "...") > maxWidth) {
                break;
            }
            sb.append(c);
        }
        return sb + "...";
    }
}
