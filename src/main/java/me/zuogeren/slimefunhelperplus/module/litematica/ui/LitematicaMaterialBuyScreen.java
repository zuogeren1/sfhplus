package me.zuogeren.slimefunhelperplus.module.litematica.ui;

import fi.dy.masa.litematica.materials.MaterialListBase;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import me.matl114.gui.GenericScreen;
import me.matl114.managers.Tasks;
import me.matl114.utils.Debug;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.zuogeren.slimefunhelperplus.module.litematica.LitematicaHelperModule;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.BuyPlanLoader.BoxEstimate;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.BuyPlanLoader.LoadResult;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.BuyPlanLoader.MaterialRow;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.BuyPlanLoader.RowKind;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialListUi.MarkdownMissingRow;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialListUi.MissingMaterialSummary;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialListUi.TreeDisplayEntry;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialListUi.VisibleSlot;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopHelperModule;
import me.zuogeren.slimefunhelperplus.module.shophelper.SilentShopEngine;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopMaterialStock;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipePlanner;
import me.zuogeren.slimefunhelperplus.ui.SlateUi;
import me.zuogeren.slimefunhelperplus.ui.SmoothScroll;
import me.zuogeren.slimefunhelperplus.ui.UiWidget;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * 投影（Litematica）缺失材料商店补购选择界面。
 * 列表依次排列商店直售可购项（默认勾选）、可购原料自动合成项（默认勾选）与商店无售且不可合成项（置灰不可选）。
 */
public class LitematicaMaterialBuyScreen extends GenericScreen {
    static final int PANEL_W = 460;
    static final int PANEL_H = 276;
    private static final int VEIL = 0x90000000;

    static final int TOP_BAR_Y = -22;
    static final int TOP_BAR_H = 18;
    static final int SHULKER_BTN_X = 0;
    static final int SHULKER_BTN_W = 114;
    static final int EXCLUDE_BTN_X = 118;
    static final int EXCLUDE_BTN_W = 68;
    static final int PROBE_BTN_X = 190;
    static final int PROBE_BTN_W = 72;
    static final int SCAN_BTN_X = 266;
    static final int SCAN_BTN_W = 68;

    static final int SEARCH_X = 10;
    static final int TOOLBAR_Y = 30;
    static final int SEARCH_W = 230;
    static final int TOOL_H = 18;
    static final int SEL_ALL_X = 248;
    static final int SEL_NONE_X = 310;
    static final int SEL_BTN_W = 56;
    static final int MISSING_BTN_X = 376;
    static final int MISSING_BTN_W = 74;

    static final int LIST_X = 10;
    static final int LIST_Y = 54;
    static final int LIST_W = 440;
    static final int ROW_H = 28;
    static final int TREE_ROW_H = 20;
    static final int TREE_INDENT = 14;
    static final int LIST_H = 180;

    static final int CHECK_REL_X = 6;
    static final int CHECK_SIZE = 12;
    static final int EXPAND_REL_X = 228;
    static final int EXPAND_BTN_W = 16;
    static final int MINUS_REL_X = 248;
    static final int QTY_BOX_REL_X = 264;
    static final int QTY_BOX_W = 42;
    static final int PLUS_REL_X = 308;
    static final int PLUS64_REL_X = 324;
    static final int STEP_BTN_W = 14;
    static final int STEP64_BTN_W = 24;

    static final int FOOTER_Y = 242;
    static final int EXPORT_X = 264;
    static final int EXPORT_W = 58;
    static final int BACK_X = 326;
    static final int BACK_W = 48;
    static final int BUY_X = 378;
    static final int BUY_W = 72;
    static final int FOOTER_H = 22;

    private final Screen parentScreen;
    private final MaterialListBase materialList;
    private final Map<String, Integer> nearbyChestExcluded;
    private final int scannedChestContainerCount;

    private final List<MaterialRow> allRows = new ArrayList<>();
    private final List<MaterialRow> filteredRows = new ArrayList<>();
    private final List<MissingMaterialSummary> allMissingSummaries = new ArrayList<>();
    private final List<MissingMaterialSummary> filteredMissingSummaries = new ArrayList<>();
    private final List<TreeDisplayEntry<MaterialRow, ShopRecipePlanner.PlanNode>> displayEntries = new ArrayList<>();
    private final Map<MaterialRow, EditBox> rowQtyBoxes = new LinkedHashMap<>();
    private List<VisibleSlot<TreeDisplayEntry<MaterialRow, ShopRecipePlanner.PlanNode>>> frameVisibleSlots = List.of();

    private boolean onlyMissingMaterials = false;

    @Nullable private ShopRecipePlanner planner;
    private ShopMaterialStock baseStock = ShopMaterialStock.empty();
    private int panelX;
    private int panelY;
    private EditBox searchBox;
    private String query = "";
    private final SmoothScroll scroll = new SmoothScroll();
    private boolean qtyBoxesSyncPending = false;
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
    //#if MC >= 260400
    //$$ public void extractBackground(GuiGraphicsExtractor graphics) {}
    //#else
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {}
    //#endif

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
        UiWidget.of(0, 0, this.width, this.height, this::paint)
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
        this.searchBox.setTextColor(SlateUi.INK);
        HostControls.setValueQuietly(this.searchBox, query, this::onSearchChanged);
        this.addRenderableWidget(this.searchBox);
        this.rowQtyBoxes.clear();
        syncRowQtyBoxes();
    }

    @Override
    public void tick() {
        super.tick();
        if (qtyBoxesSyncPending) {
            qtyBoxesSyncPending = false;
            syncRowQtyBoxes();
        }
    }

    private void loadMissingEntries() {
        LoadResult result = BuyPlanLoader.load(
                this.materialList, this.nearbyChestExcluded, this.scannedChestContainerCount);
        allRows.clear();
        allRows.addAll(result.allRows());
        allMissingSummaries.clear();
        allMissingSummaries.addAll(result.missingSummaries());
        this.directCount = result.directCount();
        this.craftableCount = result.craftableCount();
        this.unavailableCount = result.unavailableCount();
        this.emptyShulkerCount = result.emptyShulkerCount();
        this.jeiAvailable = result.jeiAvailable();
        this.serverKey = result.serverKey();
        this.totalCachedCount = result.totalCachedCount();
        this.planner = result.planner();
        this.baseStock = result.baseStock();
        this.totalExcludedFromChests = result.totalExcludedFromChests();
        this.totalDeductedFromDumpChest = result.totalDeductedFromDumpChest();
        applyBoxEstimate(result.boxEstimate());
        applyFilter();
    }

    private void applyBoxEstimate(BoxEstimate est) {
        this.selectedSlotsNeeded = est.selectedSlotsNeeded();
        this.selectedBoxesNeeded = est.selectedBoxesNeeded();
        this.allSlotsNeeded = est.allSlotsNeeded();
        this.allBoxesNeeded = est.allBoxesNeeded();
        this.shulkerBoxDeficit = est.shulkerBoxDeficit();
        this.shulkerPrepPlan = est.shulkerPrepPlan();
    }

    private static int entryHeight(TreeDisplayEntry<MaterialRow, ShopRecipePlanner.PlanNode> entry) {
        return entry.height(ROW_H, TREE_ROW_H);
    }

    private List<VisibleSlot<TreeDisplayEntry<MaterialRow, ShopRecipePlanner.PlanNode>>> computeVisibleSlots() {
        return LitematicaMaterialListUi.computeVisibleSlots(
                displayEntries, LitematicaMaterialBuyScreen::entryHeight, LIST_Y, LIST_H, scroll.intValue());
    }

    private int totalDisplayHeight() {
        return LitematicaMaterialListUi.totalDisplayHeight(
                displayEntries, LitematicaMaterialBuyScreen::entryHeight);
    }

    private int maxScrollOffset() {
        return Math.max(0, totalDisplayHeight() - LIST_H);
    }

    private Map<MaterialRow, Integer> collectQtyBoxTargets(
            List<VisibleSlot<TreeDisplayEntry<MaterialRow, ShopRecipePlanner.PlanNode>>> visible) {
        return LitematicaMaterialListUi.collectVisibleQtyBoxTargets(
                visible, LIST_Y, LIST_H, panelY, 10, entry -> {
                    if (entry.isMissingSummary() || entry.isTreeNode()) {
                        return null;
                    }
                    MaterialRow row = entry.row();
                    return (row != null && row.kind != RowKind.UNAVAILABLE) ? row : null;
                });
    }

    private void syncRowQtyBoxes() {
        Map<MaterialRow, Integer> targets = collectQtyBoxTargets(computeVisibleSlots());
        LitematicaMaterialListUi.syncMountedQtyBoxes(
                rowQtyBoxes, targets, this::removeWidget, (row, boxY) -> {
                    EditBox box = HostControls.editBox(
                            panelX + LIST_X + QTY_BOX_REL_X + 3, boxY, QTY_BOX_W - 6, 6, "1");
                    box.setTextColor(SlateUi.INK);
                    attachRowQtyResponder(box, row);
                    this.addRenderableWidget(box);
                    return box;
                });
    }

    private void attachRowQtyResponder(EditBox box, MaterialRow row) {
        HostControls.setValueQuietly(box, String.valueOf(row.buyAmount), text -> {
            int parsed = LitematicaMaterialListUi.parseNonNegativeInt(text, -1);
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
        applyBoxEstimate(BuyPlanLoader.recomputeAllocations(
                allRows, baseStock, planner, emptyShulkerCount));
        rebuildDisplayEntries();
        syncRowQtyBoxes();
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
            if (trimmed.isEmpty() || BuyPlanLoader.matchesRowSearch(row, trimmed)) {
                filteredRows.add(row);
            }
        }
        for (MissingMaterialSummary summary : allMissingSummaries) {
            if (LitematicaMaterialListUi.matchesMissingSummarySearch(summary, trimmed)) {
                filteredMissingSummaries.add(summary);
            }
        }
        rebuildDisplayEntries();
    }

    private void rebuildDisplayEntries() {
        displayEntries.clear();
        if (onlyMissingMaterials) {
            for (MissingMaterialSummary summary : filteredMissingSummaries) {
                displayEntries.add(new TreeDisplayEntry<>(null, null, summary, 0, false, new boolean[0]));
            }
        } else {
            for (MaterialRow row : filteredRows) {
                displayEntries.add(new TreeDisplayEntry<>(row, null, null, 0, false, new boolean[0]));
                if (row.treeExpanded && row.hasTree()) {
                    LitematicaMaterialListUi.appendTreeNodes(
                            displayEntries, row, row.treeChildren(), ShopRecipePlanner.PlanNode::children, 1, new boolean[0]);
                }
            }
        }
        scroll.clamp(maxScrollOffset());
        this.unpricedProbeCount = BuyPlanLoader.collectPriceProbeTargets(filteredRows, shulkerPrepPlan, true).size();
        this.totalProbeCount = BuyPlanLoader.collectPriceProbeTargets(filteredRows, shulkerPrepPlan, false).size();
    }

    private void paint(UiWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        int prevScroll = scroll.intValue();
        int totalH = totalDisplayHeight();
        scroll.update(Math.max(0, totalH - LIST_H), true);
        this.frameVisibleSlots = computeVisibleSlots();
        if (scroll.intValue() != prevScroll) {
            LitematicaMaterialListUi.updateMountedQtyBoxPositions(
                    rowQtyBoxes, collectQtyBoxTargets(this.frameVisibleSlots));
            qtyBoxesSyncPending = true;
        }

        SlateUi.backdrop(ctx, this.width, this.height, VEIL);
        int px = panelX;
        int py = panelY;
        SlateUi.window(ctx, px, py, PANEL_W, PANEL_H);
        SlateUi.headerBar(ctx, px, py, PANEL_W, 24);
        SlateUi.headerTitle(ctx, px, py, 24, "投影缺失材料 · 商店补购", SlateUi.ACCENT);

        String summary = "直售 " + directCount
                + " · 可合成 " + craftableCount
                + " · 无售 " + unavailableCount
                + (totalDeductedFromDumpChest > 0 ? " · 卸货箱 " + totalDeductedFromDumpChest : "")
                + " | " + serverKey;
        SlateUi.textRight(ctx, summary, px + PANEL_W - 10, py + 8, SlateUi.INK2);

        int relX = mouseX - px;
        int relY = mouseY - py;
        boolean shulkerOn = ShopHelperModule.INSTANCE != null && ShopHelperModule.INSTANCE.autoPackShulker.get();
        String shulkerTxt = shulkerOn
                ? "潜影盒:开 空" + emptyShulkerCount + "/需" + selectedBoxesNeeded
                : "潜影盒:关(需" + selectedBoxesNeeded + "盒)";
        SlateUi.quickButton(ctx, px + SHULKER_BTN_X, py + TOP_BAR_Y, SHULKER_BTN_W, TOP_BAR_H, shulkerTxt, shulkerOn,
                SlateUi.inside(relX, relY, SHULKER_BTN_X, TOP_BAR_Y, SHULKER_BTN_W, TOP_BAR_H));
        SlateUi.quickButton(ctx, px + EXCLUDE_BTN_X, py + TOP_BAR_Y, EXCLUDE_BTN_W, TOP_BAR_H,
                scannedChestContainerCount > 0 ? "已排箱物" : "扫箱排除", scannedChestContainerCount > 0,
                SlateUi.inside(relX, relY, EXCLUDE_BTN_X, TOP_BAR_Y, EXCLUDE_BTN_W, TOP_BAR_H));
        SlateUi.quickButton(ctx, px + PROBE_BTN_X, py + TOP_BAR_Y, PROBE_BTN_W, TOP_BAR_H,
                unpricedProbeCount > 0 ? "查价(" + unpricedProbeCount + ")" : "一键查价", false,
                SlateUi.inside(relX, relY, PROBE_BTN_X, TOP_BAR_Y, PROBE_BTN_W, TOP_BAR_H));
        SlateUi.quickButton(ctx, px + SCAN_BTN_X, py + TOP_BAR_Y, SCAN_BTN_W, TOP_BAR_H, "扫描商店", false,
                SlateUi.inside(relX, relY, SCAN_BTN_X, TOP_BAR_Y, SCAN_BTN_W, TOP_BAR_H));

        SlateUi.searchBox(ctx, px + SEARCH_X, py + TOOLBAR_Y, SEARCH_W, TOOL_H,
                searchBox != null && searchBox.isFocused(),
                SlateUi.inside(relX, relY, SEARCH_X, TOOLBAR_Y, SEARCH_W, TOOL_H));
        SlateUi.button(ctx, px + SEL_ALL_X, py + TOOLBAR_Y, SEL_BTN_W, TOOL_H, "全选", SlateUi.Tone.SECONDARY,
                SlateUi.inside(relX, relY, SEL_ALL_X, TOOLBAR_Y, SEL_BTN_W, TOOL_H), true);
        SlateUi.button(ctx, px + SEL_NONE_X, py + TOOLBAR_Y, SEL_BTN_W + 4, TOOL_H, "全不选", SlateUi.Tone.SECONDARY,
                SlateUi.inside(relX, relY, SEL_NONE_X, TOOLBAR_Y, SEL_BTN_W + 4, TOOL_H), true);
        SlateUi.tab(ctx, px + MISSING_BTN_X, py + TOOLBAR_Y, MISSING_BTN_W, TOOL_H, "仅缺失", onlyMissingMaterials,
                SlateUi.inside(relX, relY, MISSING_BTN_X, TOOLBAR_Y, MISSING_BTN_W, TOOL_H));

        boolean hasExportable = hasExportableUnavailable();
        BuyListRenderer.paintList(
                ctx, px, py, relX, relY,
                new BuyListRenderer.ListState(
                        onlyMissingMaterials,
                        allMissingSummaries.isEmpty(),
                        onlyMissingMaterials ? filteredMissingSummaries.isEmpty() : filteredRows.isEmpty(),
                        totalCachedCount,
                        directCount,
                        craftableCount,
                        unavailableCount,
                        scroll.intValue(),
                        totalH),
                this.frameVisibleSlots);
        BuyListRenderer.paintFooter(
                ctx, px, py, relX, relY,
                new BuyListRenderer.FooterState(
                        onlyMissingMaterials, allRows, filteredMissingSummaries, shulkerPrepPlan, hasExportable));
        BuyScreenTooltipRenderer.paintTooltip(
                ctx, mouseX, mouseY, relX, relY,
                new BuyScreenTooltipRenderer.TooltipState(
                        onlyMissingMaterials,
                        allMissingSummaries,
                        selectedSlotsNeeded,
                        selectedBoxesNeeded,
                        allBoxesNeeded,
                        emptyShulkerCount,
                        shulkerBoxDeficit,
                        shulkerPrepPlan,
                        scannedChestContainerCount,
                        totalExcludedFromChests,
                        hasExportable,
                        unpricedProbeCount,
                        totalProbeCount,
                        jeiAvailable),
                this.frameVisibleSlots);
    }

    private boolean click(UiWidget self, double mouseX, double mouseY, int button) {
        if (button != 0) {
            return false;
        }
        int rx = (int) Math.floor(mouseX) - panelX;
        int ry = (int) Math.floor(mouseY) - panelY;
        if (rx < 0 || ry < TOP_BAR_Y || rx >= PANEL_W || ry >= PANEL_H) {
            return false;
        }
        if (SlateUi.inside(rx, ry, SHULKER_BTN_X, TOP_BAR_Y, SHULKER_BTN_W, TOP_BAR_H)) {
            if (ShopHelperModule.INSTANCE != null) {
                ShopHelperModule.INSTANCE.autoPackShulker.set(
                        !ShopHelperModule.INSTANCE.autoPackShulker.get());
                rebuildDisplayEntries();
            }
            return true;
        }
        if (SlateUi.inside(rx, ry, EXCLUDE_BTN_X, TOP_BAR_Y, EXCLUDE_BTN_W, TOP_BAR_H)) {
            startScanNearbyChests();
            return true;
        }
        if (SlateUi.inside(rx, ry, PROBE_BTN_X, TOP_BAR_Y, PROBE_BTN_W, TOP_BAR_H)) {
            startOneClickPriceProbe();
            return true;
        }
        if (SlateUi.inside(rx, ry, SCAN_BTN_X, TOP_BAR_Y, SCAN_BTN_W, TOP_BAR_H)) {
            startFullCatalogScan();
            return true;
        }
        if (ry < 0 || SlateUi.inside(rx, ry, SEARCH_X, TOOLBAR_Y, SEARCH_W, TOOL_H)) {
            return false;
        }
        if (SlateUi.inside(rx, ry, SEL_ALL_X, TOOLBAR_Y, SEL_BTN_W, TOOL_H)) {
            for (MaterialRow row : filteredRows) {
                if (row.kind != RowKind.UNAVAILABLE && row.buyAmount > 0) {
                    row.selected = true;
                }
            }
            recomputeAllocations();
            return true;
        }
        if (SlateUi.inside(rx, ry, SEL_NONE_X, TOOLBAR_Y, SEL_BTN_W + 4, TOOL_H)) {
            for (MaterialRow row : filteredRows) {
                row.selected = false;
            }
            recomputeAllocations();
            return true;
        }
        if (SlateUi.inside(rx, ry, MISSING_BTN_X, TOOLBAR_Y, MISSING_BTN_W, TOOL_H)) {
            onlyMissingMaterials = !onlyMissingMaterials;
            scroll.reset();
            rebuildDisplayEntries();
            syncRowQtyBoxes();
            return true;
        }
        if (SlateUi.inside(rx, ry, EXPORT_X, FOOTER_Y, EXPORT_W, FOOTER_H)) {
            exportUnavailableToMarkdown();
            return true;
        }
        if (SlateUi.inside(rx, ry, BACK_X, FOOTER_Y, BACK_W, FOOTER_H)) {
            onClose();
            return true;
        }
        if (SlateUi.inside(rx, ry, BUY_X, FOOTER_Y, BUY_W, FOOTER_H)) {
            startSelectedBuy();
            return true;
        }
        return handleListClick(rx, ry);
    }

    private boolean handleListClick(int rx, int ry) {
        if (!SlateUi.inside(rx, ry, LIST_X, LIST_Y, LIST_W - 8, LIST_H)) {
            return false;
        }
        VisibleSlot<TreeDisplayEntry<MaterialRow, ShopRecipePlanner.PlanNode>> slot =
                LitematicaMaterialListUi.hitTestSlot(computeVisibleSlots(), rx, ry, LIST_X, LIST_W - 8, 1);
        if (slot == null) {
            return false;
        }
        TreeDisplayEntry<MaterialRow, ShopRecipePlanner.PlanNode> entry = slot.entry();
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
        int localY = ry - slot.relY();
        if (row.hasTree() && SlateUi.inside(localX, localY, EXPAND_REL_X, 6, EXPAND_BTN_W, 16)) {
            row.treeExpanded = !row.treeExpanded;
            rebuildDisplayEntries();
            syncRowQtyBoxes();
            return true;
        }
        if (SlateUi.inside(localX, localY, QTY_BOX_REL_X, 6, QTY_BOX_W, 16)) {
            return false;
        }
        if (SlateUi.inside(localX, localY, MINUS_REL_X, 6, STEP_BTN_W, 16)) {
            setRowAmount(row, Math.max(0, row.buyAmount - 1));
            return true;
        }
        if (SlateUi.inside(localX, localY, PLUS_REL_X, 6, STEP_BTN_W, 16)) {
            setRowAmount(row, row.buyAmount + 1);
            return true;
        }
        if (SlateUi.inside(localX, localY, PLUS64_REL_X, 6, STEP64_BTN_W, 16)) {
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

    private void setRowAmount(MaterialRow row, int amount) {
        updateRowBuyAmount(row, amount);
        EditBox box = rowQtyBoxes.get(row);
        if (box != null) {
            attachRowQtyResponder(box, row);
        }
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
            LitematicaMaterialListUi.exportMissingSummariesMarkdown(
                    allMissingSummaries, materialList, "投影不可购买上游原料汇总", serverKey, null,
                    "missing_upstream", "_upstream_", "shophelper", "ShopHelper",
                    "§e[ShopHelper] 当前没有不可购买的上游缺失材料可导出", "种不可购买上游原料");
            return;
        }
        List<MarkdownMissingRow> rows = new ArrayList<>();
        for (MaterialRow row : allRows) {
            if (row.kind == RowKind.UNAVAILABLE && row.buyAmount > 0) {
                rows.add(new MarkdownMissingRow(
                        row.displayName, row.cacheKey, row.buyAmount, row.sample.getMaxStackSize()));
            }
        }
        LitematicaMaterialListUi.exportMissingListMarkdown(
                rows, materialList, "投影缺失材料清单（商店无售/不可合成）", serverKey, null,
                "missing_materials", "_", "shophelper", "ShopHelper",
                "§e[ShopHelper] 当前没有缺失且商店无售/不可合成的材料可导出", "项不可补全材料");
    }

    private void startFullCatalogScan() {
        ShopHelperModule mod = ShopHelperModule.INSTANCE;
        if (mod == null || !mod.ensureEnabledWithHint()) {
            return;
        }
        Screen back = this.parentScreen;
        MaterialListBase list = this.materialList;
        Map<String, Integer> prevExcluded = this.nearbyChestExcluded;
        int prevScanCount = this.scannedChestContainerCount;
        HostScreens.close();
        mod.getEngine().startFullCatalogScan(() -> reopen(back, list, prevExcluded, prevScanCount));
    }

    private void startOneClickPriceProbe() {
        ShopHelperModule mod = ShopHelperModule.INSTANCE;
        if (mod == null || !mod.ensureEnabledWithHint()) {
            return;
        }
        List<SilentShopEngine.BuyRequest> targets =
                BuyPlanLoader.collectPriceProbeTargets(filteredRows, shulkerPrepPlan, true);
        if (targets.isEmpty()) {
            targets = BuyPlanLoader.collectPriceProbeTargets(filteredRows, shulkerPrepPlan, false);
        }
        if (targets.isEmpty()) {
            Debug.chat("§e[ShopHelper] 当前列表没有可查价的商店材料");
            return;
        }
        Screen back = this.parentScreen;
        MaterialListBase list = this.materialList;
        Map<String, Integer> prevExcluded = this.nearbyChestExcluded;
        int prevScanCount = this.scannedChestContainerCount;
        HostScreens.close();
        if (!mod.getEngine().startBatchPriceProbe(
                targets, () -> reopen(back, list, prevExcluded, prevScanCount))) {
            HostScreens.set(this);
        }
    }

    private void startScanNearbyChests() {
        ShopHelperModule mod = ShopHelperModule.INSTANCE;
        if (mod == null || !mod.ensureEnabledWithHint()) {
            return;
        }
        Screen back = this.parentScreen;
        MaterialListBase list = this.materialList;
        HostScreens.close();
        if (!mod.getEngine().startScanNearbyContainers(
                6, (counts, scannedContainers) -> reopen(back, list, counts, scannedContainers))) {
            HostScreens.set(this);
        }
    }

    private static void reopen(
            Screen back, MaterialListBase list, Map<String, Integer> excluded, int scanCount) {
        Tasks.scheduleDelayed(
                () -> HostScreens.set(new LitematicaMaterialBuyScreen(back, list, excluded, scanCount)), 2);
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
            } else if (row.kind == RowKind.CRAFT_FROM_RAW && row.craftPlan() != null) {
                craftOrders.add(new ShopRecipePlanner.BatchCraftOrder(row.sample, row.buyAmount));
            }
        }
        if (directRequests.isEmpty() && directExtracts.isEmpty() && craftOrders.isEmpty()) {
            Debug.chat("§e[ShopHelper] 请至少勾选一项可购、可复用或可合成的材料");
            return;
        }
        ShopRecipePlanner.CraftPlan prepPlan = mod.autoPackShulker.get() ? this.shulkerPrepPlan : null;
        HostScreens.close();
        mod.getEngine().startBatchBuyAndCraft(
                directRequests, craftOrders, directExtracts, this.baseStock.copy(), prepPlan);
    }

    private boolean wheel(UiWidget self, double mouseX, double mouseY, double amount) {
        if (!LitematicaMaterialListUi.handleListWheel(scroll, maxScrollOffset(), amount)) {
            return false;
        }
        qtyBoxesSyncPending = true;
        return true;
    }

    @Override
    public void onClose() {
        LitematicaMaterialListUi.closeBackToMaterialList(this.parentScreen, this.materialList);
    }
}
