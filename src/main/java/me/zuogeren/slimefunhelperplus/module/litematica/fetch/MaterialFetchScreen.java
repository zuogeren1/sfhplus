package me.zuogeren.slimefunhelperplus.module.litematica.fetch;

import fi.dy.masa.litematica.materials.MaterialListBase;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import me.matl114.gui.GenericScreen;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.utils.world.ContainerPosition;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.module.litematica.LitematicaHelperModule;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.PlanRow;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.PlanRowKind;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.PlanSnapshot;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialBuyScreen;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialListUi;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialListUi.MarkdownMissingRow;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialListUi.MissingMaterialSummary;
import me.zuogeren.slimefunhelperplus.ui.UiWidget;
import me.zuogeren.slimefunhelperplus.ui.SlateUi;
import me.zuogeren.slimefunhelperplus.ui.SmoothScroll;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import me.zuogeren.slimefunhelperplus.util.craft.CraftStep;
import me.zuogeren.slimefunhelperplus.util.hud.HudCanvas;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Litematica 投影自动收集（LiteFetch）独立选择与启动面板。
 *
 * <p>顶部提供搜索框、锁定圆心的「范围半径」输入框、一键扫描未记录白名单箱子、移动模式切换与跳转商店补全入口。
 */
public class MaterialFetchScreen extends GenericScreen {
    private static final int PANEL_W = 460;
    private static final int PANEL_H = 276;
    private static final int VEIL = 0x90000000;

    private static final int TOP_BAR_Y = -22;
    private static final int TOP_BAR_H = 18;
    private static final int MODE_BTN_X = 0;
    private static final int MODE_BTN_W = 68;
    private static final int SCAN_BTN_X = 72;
    private static final int SCAN_BTN_W = 94;
    private static final int SHULKER_BTN_X = 170;
    private static final int SHULKER_BTN_W = 114;
    private static final int SHOP_BTN_X = 288;
    private static final int SHOP_BTN_W = 68;

    private static final int TOOLBAR_Y = 28;
    private static final int TOOL_H = 18;
    private static final int SEARCH_X = 10;
    private static final int SEARCH_W = 166;
    private static final int RADIUS_LABEL_X = 184;
    private static final int RADIUS_BOX_X = 208;
    private static final int RADIUS_BOX_W = 50;
    private static final int SEL_ALL_X = 268;
    private static final int SEL_NONE_X = 322;
    private static final int SEL_BTN_W = 48;
    private static final int MISSING_BTN_X = 376;
    private static final int MISSING_BTN_W = 74;

    private static final int STATUS_Y = 50;
    private static final int LIST_X = 10;
    private static final int LIST_Y = 66;
    private static final int LIST_W = 440;
    private static final int LIST_H = 168;
    private static final int ROW_H = 28;
    private static final int TREE_ROW_H = 20;
    private static final int TREE_INDENT = 14;
    private static final int CHECK_REL_X = 6;
    private static final int CHECK_SIZE = 12;
    private static final int QTY_BOX_REL_X = 368;
    private static final int QTY_BOX_W = 54;

    private record DisplayEntry(
            @Nullable PlanRow row,
            @Nullable WarehouseCraftPlanner.TreeNode treeNode,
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

    private static final int FOOTER_Y = 242;
    private static final int EXPORT_BTN_X = 256;
    private static final int EXPORT_BTN_W = 58;
    private static final int START_BTN_X = 319;
    private static final int START_BTN_W = 76;
    private static final int BACK_BTN_X = 400;
    private static final int BACK_BTN_W = 50;
    private static final int FOOTER_BTN_H = 22;

    private final Screen parentScreen;
    private final MaterialListBase materialList;

    private final List<PlanRow> allRows = new ArrayList<>();
    private final List<PlanRow> filteredRows = new ArrayList<>();
    private final List<MissingMaterialSummary> allMissingSummaries = new ArrayList<>();
    private final List<MissingMaterialSummary> filteredMissingSummaries = new ArrayList<>();
    private final List<DisplayEntry> displayEntries = new ArrayList<>();
    private final Set<String> collapsedKeys = new HashSet<>();
    private final Map<PlanRow, EditBox> rowQtyBoxes = new LinkedHashMap<>();

    private boolean onlyMissingMaterials = false;

    private int panelX;
    private int panelY;
    private EditBox searchBox;
    private EditBox radiusBox;
    private String query = "";
    private int radiusValue;
    private final SmoothScroll scroll = new SmoothScroll();
    private boolean qtyBoxesSyncPending = false;

    private int totalWhitelistInDim = 0;
    private int inRadiusContainers = 0;
    private int recordedInRadius = 0;
    private int unrecordedInRadius = 0;
    private int dumpDeductedCount = 0;
    private int emptyShulkerCount = 0;
    private Map<String, Integer> warehouseCounts = Map.of();
    private List<FetchInventoryIndex.WarehouseEmptyShulker> warehouseEmptyShulkers = List.of();
    @Nullable
    private WarehouseCraftPlanner shulkerPlanner;
    private FetchInventoryIndex.ShulkerPrepResult shulkerPrep =
            new FetchInventoryIndex.ShulkerPrepResult(
                    0, 0, 0, 0, 0, 0, 0, 0, List.of(), null, List.of(), Map.of(), Map.of(), false);

    public MaterialFetchScreen(Screen parentScreen, MaterialListBase materialList) {
        super(Component.translatable("sfhplus.litematica_helper.fetch_screen.title"), PANEL_W, PANEL_H);
        this.parentScreen = parentScreen;
        this.materialList = materialList;
        LitematicaHelperModule mod = LitematicaHelperModule.INSTANCE;
        this.radiusValue = mod != null ? mod.fetchDefaultRadius.get() : 64;
        reloadPlan();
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

        if (this.radiusBox != null) {
            this.removeWidget(this.radiusBox);
        }
        this.radiusBox = HostControls.editBox(
                panelX + RADIUS_BOX_X + 4,
                panelY + TOOLBAR_Y + 5,
                RADIUS_BOX_W - 8,
                4,
                "0=不限");
        this.radiusBox.setTextColor(SlateUi.INK);
        HostControls.setValueQuietly(this.radiusBox, String.valueOf(radiusValue), this::onRadiusChanged);
        this.addRenderableWidget(this.radiusBox);

        this.rowQtyBoxes.clear();
        syncRowQtyBoxes();
    }

    private void reloadPlan() {
        allRows.clear();
        Minecraft mc = Minecraft.getInstance();
        emptyShulkerCount = ShulkerBoxUtils.countEmptyShulkerBoxes(mc);
        LitematicaHelperModule mod = LitematicaHelperModule.INSTANCE;
        if (mod == null || mc.player == null) {
            applyFilter();
            return;
        }
        Vec3 previewAnchor = mod.getFetchEngine().getLockedAnchorPos() != null
                ? mod.getFetchEngine().getLockedAnchorPos()
                : mc.player.position();
        double previewRadius = mod.getFetchEngine().getLockedAnchorPos() != null
                ? mod.getFetchEngine().getLockedRadius()
                : radiusValue;
        mod.getWhitelist().pruneLoadedContainers(mc);
        ContainerPosition dumpChest =
                (mod.fetchDumpEnabled.get() && mc.level != null)
                        ? mod.getWhitelist().getDumpChest(mc.level.dimension())
                        : null;
        Set<ContainerPosition> excluded = dumpChest != null ? Set.of(dumpChest) : null;
        PlanSnapshot snap = FetchInventoryIndex.buildPlan(
                mc,
                mod.getWhitelist(),
                materialList,
                previewAnchor,
                previewRadius,
                mod.fetchShulkerBoxes.get(),
                mod.fetchAutoCraft.get(),
                excluded,
                dumpChest);
        totalWhitelistInDim = snap.totalWhitelistInDim();
        inRadiusContainers = snap.inRadiusContainers();
        recordedInRadius = snap.recordedInRadius();
        unrecordedInRadius = snap.unrecordedInRadius();
        dumpDeductedCount = snap.dumpDeductedCount();
        warehouseCounts = snap.warehouseCounts();
        warehouseEmptyShulkers = snap.warehouseEmptyShulkers();
        shulkerPlanner = new WarehouseCraftPlanner(mc);
        allRows.addAll(snap.rows());
        rebuildMissingSummaries();
        applyFilter();
        recomputeShulkerPrep();
    }

    /** 汇总所有仓库缺失/无法完整合成项的缺失上游原料（无配方缺失项按自身计入）。 */
    private void rebuildMissingSummaries() {
        allMissingSummaries.clear();
        LitematicaMaterialListUi.MissingSummaryBuilder builder =
                new LitematicaMaterialListUi.MissingSummaryBuilder();
        for (PlanRow row : allRows) {
            if (row.kind != PlanRowKind.MISSING || row.shortage <= 0) {
                continue;
            }
            if (row.craftPlan != null && !row.craftPlan.missingNeeds().isEmpty()) {
                for (WarehouseCraftPlanner.RawNeed miss : row.craftPlan.missingNeeds()) {
                    builder.add(
                            miss.cacheKey(),
                            miss.sample(),
                            miss.resolvedLabel(),
                            row.displayName,
                            miss.count());
                }
            } else {
                builder.add(row.cacheKey, row.sample, row.displayName, row.displayName, row.shortage);
            }
        }
        allMissingSummaries.addAll(builder.build());
    }

    private void onSearchChanged(String text) {
        this.query = text == null ? "" : text;
        this.scroll.reset();
        applyFilter();
        syncRowQtyBoxes();
    }

    private void onRadiusChanged(String text) {
        int parsed = parseNonNegativeInt(text, -1);
        if (parsed < 0) {
            return;
        }
        int clamped = Math.min(1024, parsed);
        if (clamped == this.radiusValue) {
            return;
        }
        this.radiusValue = clamped;
        LitematicaHelperModule mod = LitematicaHelperModule.INSTANCE;
        if (mod != null) {
            mod.fetchDefaultRadius.set(clamped);
        }
        this.scroll.reset();
        reloadPlan();
        syncRowQtyBoxes();
    }

    private void applyFilter() {
        filteredRows.clear();
        filteredMissingSummaries.clear();
        String q = query.trim().toLowerCase(Locale.ROOT);
        for (PlanRow row : allRows) {
            if (q.isEmpty()
                    || row.displayName.toLowerCase(Locale.ROOT).contains(q)
                    || row.cacheKey.toLowerCase(Locale.ROOT).contains(q)) {
                filteredRows.add(row);
            }
        }
        for (MissingMaterialSummary summary : allMissingSummaries) {
            if (LitematicaMaterialListUi.matchesMissingSummarySearch(summary, query)) {
                filteredMissingSummaries.add(summary);
            }
        }
        rebuildDisplayEntries();
    }

    private void rebuildDisplayEntries() {
        displayEntries.clear();
        if (onlyMissingMaterials) {
            for (MissingMaterialSummary summary : filteredMissingSummaries) {
                displayEntries.add(new DisplayEntry(null, null, summary, 0, true, new boolean[0]));
            }
        } else {
            for (PlanRow row : filteredRows) {
                displayEntries.add(new DisplayEntry(row, null, null, 0, true, new boolean[0]));
                WarehouseCraftPlanner.WarehouseCraftPlan plan = row.craftPlan;
                if (plan != null && !plan.treeChildren().isEmpty() && !collapsedKeys.contains(row.cacheKey)) {
                    appendTreeNodes(row, plan.treeChildren(), 1, new boolean[0]);
                }
            }
        }
        scroll.clamp(maxScrollOffset());
    }

    private static boolean hasTree(PlanRow row) {
        return row.craftPlan != null && !row.craftPlan.treeChildren().isEmpty();
    }

    private void appendTreeNodes(
            PlanRow owner,
            List<WarehouseCraftPlanner.TreeNode> nodes,
            int depth,
            boolean[] ancestors) {
        for (int i = 0; i < nodes.size(); i++) {
            WarehouseCraftPlanner.TreeNode node = nodes.get(i);
            boolean isLast = i == nodes.size() - 1;
            displayEntries.add(new DisplayEntry(owner, node, null, depth, isLast, ancestors));
            if (!node.children().isEmpty()) {
                boolean[] nextAncestors = new boolean[ancestors.length + 1];
                System.arraycopy(ancestors, 0, nextAncestors, 0, ancestors.length);
                nextAncestors[ancestors.length] = isLast;
                appendTreeNodes(owner, node.children(), depth + 1, nextAncestors);
            }
        }
    }

    private int totalDisplayHeight() {
        int h = 0;
        for (DisplayEntry entry : displayEntries) {
            h += entry.height();
        }
        return h;
    }

    private List<VisibleSlot> computeVisibleSlots() {
        List<VisibleSlot> slots = new ArrayList<>();
        int curY = LIST_Y - scroll.intValue();
        for (int i = 0; i < displayEntries.size(); i++) {
            DisplayEntry entry = displayEntries.get(i);
            int h = entry.height();
            if (curY + h > LIST_Y && curY < LIST_Y + LIST_H) {
                slots.add(new VisibleSlot(i, entry, curY, h));
            }
            curY += h;
        }
        return slots;
    }

    private int maxScrollOffset() {
        return Math.max(0, totalDisplayHeight() - LIST_H);
    }

    @Override
    public void tick() {
        super.tick();
        if (qtyBoxesSyncPending) {
            qtyBoxesSyncPending = false;
            syncRowQtyBoxes();
        }
    }

    /** 仅更新已挂载输入框的坐标与可见性，不增删控件树，供平滑滚动逐帧跟随。 */
    private void updateMountedQtyBoxPositions() {
        if (rowQtyBoxes.isEmpty()) {
            return;
        }
        Map<PlanRow, Integer> targetY = new LinkedHashMap<>();
        for (VisibleSlot slot : computeVisibleSlots()) {
            DisplayEntry entry = slot.entry();
            if (entry.isMissingSummary() || entry.isTreeNode() || entry.row() == null || entry.row().kind != PlanRowKind.DIRECT_FETCH) {
                continue;
            }
            if (slot.relY() < LIST_Y || slot.relY() + slot.height() > LIST_Y + LIST_H) {
                continue;
            }
            targetY.put(entry.row(), panelY + slot.relY() + 10);
        }
        for (Map.Entry<PlanRow, EditBox> e : rowQtyBoxes.entrySet()) {
            EditBox box = e.getValue();
            Integer nextY = targetY.get(e.getKey());
            if (nextY != null) {
                box.setY(nextY);
                box.setVisible(true);
                box.active = true;
            } else {
                box.setVisible(false);
                box.active = false;
                box.setFocused(false);
            }
        }
    }

    private void syncRowQtyBoxes() {
        if (this.panelX == 0 && this.panelY == 0 && this.width == 0) {
            return;
        }
        Map<PlanRow, Integer> targetY = new LinkedHashMap<>();
        for (VisibleSlot slot : computeVisibleSlots()) {
            DisplayEntry entry = slot.entry();
            if (entry.isMissingSummary() || entry.isTreeNode() || entry.row() == null || entry.row().kind != PlanRowKind.DIRECT_FETCH) {
                continue;
            }
            if (slot.relY() < LIST_Y || slot.relY() + slot.height() > LIST_Y + LIST_H) {
                continue;
            }
            targetY.put(entry.row(), panelY + slot.relY() + 10);
        }
        List<PlanRow> toRemove = new ArrayList<>();
        for (PlanRow existing : rowQtyBoxes.keySet()) {
            if (!targetY.containsKey(existing)) {
                toRemove.add(existing);
            }
        }
        for (PlanRow rem : toRemove) {
            EditBox old = rowQtyBoxes.remove(rem);
            if (old != null) {
                this.removeWidget(old);
            }
        }
        for (Map.Entry<PlanRow, Integer> e : targetY.entrySet()) {
            PlanRow row = e.getKey();
            int boxY = e.getValue();
            EditBox existing = rowQtyBoxes.get(row);
            if (existing != null) {
                existing.setY(boxY);
                existing.setVisible(true);
                existing.active = true;
            } else {
                EditBox box = HostControls.editBox(
                        panelX + LIST_X + QTY_BOX_REL_X + 3,
                        boxY,
                        QTY_BOX_W - 6,
                        6,
                        "1");
                box.setTextColor(SlateUi.INK);
                HostControls.setValueQuietly(box, String.valueOf(row.fetchAmount), text -> {
                    int val = parseNonNegativeInt(text, -1);
                    if (val >= 0) {
                        row.fetchAmount = Math.min(Math.max(val, 0), Math.max(0, row.warehouseTotal()));
                        row.selected = row.fetchAmount > 0;
                        recomputeShulkerPrep();
                    }
                });
                this.addRenderableWidget(box);
                rowQtyBoxes.put(row, box);
            }
        }
    }

    private void paint(UiWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        int prevScroll = scroll.intValue();
        scroll.update(maxScrollOffset(), true);
        if (scroll.intValue() != prevScroll) {
            updateMountedQtyBoxPositions();
            qtyBoxesSyncPending = true;
        }
        int px = panelX;
        int py = panelY;
        SlateUi.backdrop(ctx, this.width, this.height, VEIL);
        SlateUi.window(ctx, px, py, PANEL_W, PANEL_H);
        SlateUi.headerBar(ctx, px, py, PANEL_W, 24);
        SlateUi.headerTitle(ctx, px, py, 24, "投影助手 · 自动收集", SlateUi.ACCENT);

        int directCount = 0;
        int craftCount = 0;
        int missingCount = 0;
        for (PlanRow r : allRows) {
            if (r.kind == PlanRowKind.DIRECT_FETCH) {
                directCount++;
            } else if (r.kind == PlanRowKind.CRAFT_FROM_WAREHOUSE) {
                craftCount++;
            } else {
                missingCount++;
            }
        }
        String topSummary = String.format(
                "直取 %d · 可合成 %d · 缺料 %d · 空盒 %d",
                directCount, craftCount, missingCount, shulkerPrep.usableEmptyBoxesInInv());
        SlateUi.textRight(ctx, topSummary, px + PANEL_W - 10, py + 8, SlateUi.INK2);

        // 面板上方外部快捷按钮条
        int relX = mouseX - px;
        int relY = mouseY - py;
        LitematicaHelperModule mod = LitematicaHelperModule.INSTANCE;
        boolean tpMode = mod != null && mod.fetchTravelMode.get() == FetchTravelMode.TELEPORT_THEN_BARITONE;
        drawQuickBtn(ctx, px + MODE_BTN_X, py + TOP_BAR_Y, MODE_BTN_W, TOP_BAR_H, tpMode ? "传送优先" : "寻路模式", tpMode,
                inRect(relX, relY, MODE_BTN_X, TOP_BAR_Y, MODE_BTN_W, TOP_BAR_H));
        String scanLabel = unrecordedInRadius > 0 ? "扫描未记(" + unrecordedInRadius + ")" : "重新扫盒";
        drawQuickBtn(ctx, px + SCAN_BTN_X, py + TOP_BAR_Y, SCAN_BTN_W, TOP_BAR_H, scanLabel, unrecordedInRadius > 0,
                inRect(relX, relY, SCAN_BTN_X, TOP_BAR_Y, SCAN_BTN_W, TOP_BAR_H));
        FetchInventoryIndex.ShulkerPrepResult boxEst = this.shulkerPrep;
        boolean shulkerOn = mod != null && mod.fetchAutoPackEmptyShulker.get();
        String shulkerTxt = shulkerOn
                ? "潜影盒:开 空" + boxEst.usableEmptyBoxesInInv() + "/需" + boxEst.selectedBoxes()
                : "潜影盒:关(需" + boxEst.selectedBoxes() + "盒)";
        drawQuickBtn(ctx, px + SHULKER_BTN_X, py + TOP_BAR_Y, SHULKER_BTN_W, TOP_BAR_H, shulkerTxt, shulkerOn,
                inRect(relX, relY, SHULKER_BTN_X, TOP_BAR_Y, SHULKER_BTN_W, TOP_BAR_H));
        drawQuickBtn(ctx, px + SHOP_BTN_X, py + TOP_BAR_Y, SHOP_BTN_W, TOP_BAR_H, "商店补全", false,
                inRect(relX, relY, SHOP_BTN_X, TOP_BAR_Y, SHOP_BTN_W, TOP_BAR_H));

        // 工具栏输入框与筛选/勾选按钮
        SlateUi.searchBox(ctx, px + SEARCH_X, py + TOOLBAR_Y, SEARCH_W, TOOL_H,
                searchBox != null && searchBox.isFocused(),
                inRect(relX, relY, SEARCH_X, TOOLBAR_Y, SEARCH_W, TOOL_H));
        SlateUi.text(ctx, "半径", px + RADIUS_LABEL_X, py + TOOLBAR_Y + 5, SlateUi.INK2);
        SlateUi.searchBox(ctx, px + RADIUS_BOX_X, py + TOOLBAR_Y, RADIUS_BOX_W, TOOL_H,
                radiusBox != null && radiusBox.isFocused(),
                inRect(relX, relY, RADIUS_BOX_X, TOOLBAR_Y, RADIUS_BOX_W, TOOL_H));

        drawBtn(ctx, px + SEL_ALL_X, py + TOOLBAR_Y, SEL_BTN_W, TOOL_H, "全选", false,
                inRect(relX, relY, SEL_ALL_X, TOOLBAR_Y, SEL_BTN_W, TOOL_H));
        drawBtn(ctx, px + SEL_NONE_X, py + TOOLBAR_Y, SEL_BTN_W, TOOL_H, "不选", false,
                inRect(relX, relY, SEL_NONE_X, TOOLBAR_Y, SEL_BTN_W, TOOL_H));
        SlateUi.tab(ctx, px + MISSING_BTN_X, py + TOOLBAR_Y, MISSING_BTN_W, TOOL_H, "仅缺失", onlyMissingMaterials,
                inRect(relX, relY, MISSING_BTN_X, TOOLBAR_Y, MISSING_BTN_W, TOOL_H));

        // 状态与锁定圆心提示条
        String statusText = buildStatusLine(mod);
        SlateUi.marqueeText(ctx, statusText, px + LIST_X, py + STATUS_Y + 2, LIST_W, SlateUi.INK2);

        // 材料列表分层卡片
        SlateUi.card(ctx, px + LIST_X, py + LIST_Y, LIST_W, LIST_H);
        if (onlyMissingMaterials ? filteredMissingSummaries.isEmpty() : filteredRows.isEmpty()) {
            String msg;
            if (onlyMissingMaterials) {
                msg = allMissingSummaries.isEmpty()
                        ? "当前没有仓库缺失或不可合成的上游材料"
                        : "没有匹配的仓库缺失上游材料";
            } else {
                msg = totalWhitelistInDim == 0
                        ? "当前维度尚未添加白名单箱子：请用木棍选区后按快捷键或执行 /!!lh add"
                        : "没有匹配的缺失材料";
            }
            List<String> lines = SlateUi.wrap(msg, LIST_W - 40);
            int ty = py + LIST_Y + (LIST_H - lines.size() * 12) / 2;
            for (String line : lines) {
                SlateUi.textCenter(ctx, line, px + LIST_X + LIST_W / 2, ty, SlateUi.INK2);
                ty += 12;
            }
        } else {
            ctx.enableScissor(px + LIST_X + 1, py + LIST_Y + 1, px + LIST_X + LIST_W - 1, py + LIST_Y + LIST_H - 1);
            try {
                List<VisibleSlot> visible = computeVisibleSlots();
                for (VisibleSlot slot : visible) {
                    DisplayEntry entry = slot.entry();
                    if (entry.isMissingSummary()) {
                        paintMissingSummaryRow(ctx, px, py, relX, relY, slot);
                        continue;
                    }
                    if (entry.isTreeNode()) {
                        paintTreeNode(ctx, px, py, slot, relX, relY);
                        continue;
                    }
                    PlanRow row = entry.row();
                    if (row == null) {
                        continue;
                    }
                    int rx = px + LIST_X;
                    int ry = py + slot.relY();
                    boolean rowHover = inRect(relX, relY, LIST_X, LIST_Y, LIST_W - 8, LIST_H)
                            && inRect(relX, relY, LIST_X, slot.relY(), LIST_W - 8, ROW_H - 1);
                    SlateUi.rowBg(ctx, rx + 2, ry + 1, LIST_W - 12, ROW_H - 2,
                            row.kind != PlanRowKind.MISSING && row.selected, rowHover, slot.index() % 2 == 1);

                    int cx = rx + CHECK_REL_X;
                    int cy = ry + (ROW_H - CHECK_SIZE) / 2;
                    SlateUi.checkbox(ctx, cx, cy, CHECK_SIZE, row.kind != PlanRowKind.MISSING, row.selected);

                    ctx.drawItem(row.sample, rx + 24, ry + 6, 0, 0);
                    int textMaxW = row.kind == PlanRowKind.DIRECT_FETCH ? 210 : 250;
                    int titleColor = row.kind == PlanRowKind.MISSING ? SlateUi.INK2 : SlateUi.INK;
                    SlateUi.marqueeText(ctx, row.displayName, rx + 44, ry + 4, textMaxW, titleColor);

                    if (row.kind == PlanRowKind.DIRECT_FETCH) {
                        String sub = String.format(
                                "缺 %d · 仓有 %d (散%d/盒%d) · %d容器",
                                row.shortage,
                                row.warehouseTotal(),
                                row.warehouseLoose,
                                row.warehouseShulker,
                                row.warehouseContainers);
                        SlateUi.marqueeText(ctx, sub, rx + 44, ry + 16, 250, SlateUi.INK2);
                        SlateUi.insetBox(ctx, rx + QTY_BOX_REL_X, ry + 6, QTY_BOX_W, 16, SlateUi.BORDER);
                    } else if (row.kind == PlanRowKind.CRAFT_FROM_WAREHOUSE && row.craftPlan != null) {
                        String prefix = row.directTakenBefore > 0
                                ? "补合 " + row.shortage + " (另直取" + row.directTakenBefore + ")"
                                : "缺 " + row.shortage;
                        String sub = prefix + " · 原料: " + row.craftPlan.summaryText();
                        SlateUi.marqueeText(ctx, sub, rx + 44, ry + 16, 275, SlateUi.WARN);
                        String arrow = collapsedKeys.contains(row.cacheKey) ? " ▸" : " ▾";
                        String badge = "可合成 ×" + row.craftPlan.expectedProduced() + arrow;
                        SlateUi.textRight(ctx, badge, rx + LIST_W - 14, ry + 10, SlateUi.WARN);
                    } else {
                        String sub = row.directTakenBefore > 0
                                ? String.format("仍缺 %d (直取%d后)", row.shortage, row.directTakenBefore)
                                : String.format("缺 %d · 已有 %d", row.shortage, row.availableInInv);
                        if (row.craftPlan != null && !row.craftPlan.missingNeeds().isEmpty()) {
                            WarehouseCraftPlanner.RawNeed first = row.craftPlan.missingNeeds().getFirst();
                            sub += " · 缺料如 " + first.count() + "×" + first.resolvedLabel();
                        }
                        SlateUi.marqueeText(ctx, sub, rx + 44, ry + 16, 275, SlateUi.INK_DIM);
                        boolean treeable = hasTree(row);
                        String arrow = treeable ? (collapsedKeys.contains(row.cacheKey) ? " ▸" : " ▾") : "";
                        String badge = (row.hasCraftRecipe
                                ? "原料不足"
                                : (row.directTakenBefore > 0 ? "仓库余量不足" : "仓库中不存在"))
                                + arrow;
                        int badgeColor = row.hasCraftRecipe ? SlateUi.WARN : SlateUi.ERR;
                        SlateUi.textRight(ctx, badge, rx + LIST_W - 14, ry + 10, badgeColor);
                    }
                }
            } finally {
                ctx.disableScissor();
            }
            SlateUi.scrollbar(ctx, px + LIST_X + LIST_W - 5, py + LIST_Y + 4, LIST_H - 8,
                    scroll.intValue(), totalDisplayHeight(), LIST_H);
        }

        // 底栏
        SlateUi.divider(ctx, px + 1, py + FOOTER_Y - 5, PANEL_W - 2);
        String footerText;
        if (onlyMissingMaterials) {
            long totalMissingQty = 0;
            for (MissingMaterialSummary s : filteredMissingSummaries) {
                totalMissingQty += s.totalCount();
            }
            footerText = String.format("仅看缺失上游原料: %d 种 / 共 %d 个",
                    filteredMissingSummaries.size(), totalMissingQty);
        } else {
            int selTypes = 0;
            int selTotal = 0;
            for (PlanRow r : allRows) {
                if ((r.kind == PlanRowKind.DIRECT_FETCH || r.kind == PlanRowKind.CRAFT_FROM_WAREHOUSE)
                        && r.selected
                        && r.fetchAmount > 0) {
                    selTypes++;
                    selTotal += r.fetchAmount;
                }
            }
            int prepBoxes = shulkerOn ? boxEst.totalAutoSuppliedBoxes() : 0;
            footerText = String.format("已选 %d 种 / 共 %d 个%s | 命中白名单 %d/%d 容器",
                    selTypes,
                    selTotal,
                    prepBoxes > 0 ? " +补" + prepBoxes + "盒" : "",
                    inRadiusContainers,
                    totalWhitelistInDim);
        }
        SlateUi.text(ctx, SlateUi.ellipsis(footerText, EXPORT_BTN_X - 16), px + LIST_X, py + FOOTER_Y + 6, SlateUi.INK2);

        boolean hasExportable = hasExportableMissing();
        boolean exportHot = hasExportable && inRect(relX, relY, EXPORT_BTN_X, FOOTER_Y, EXPORT_BTN_W, FOOTER_BTN_H);
        SlateUi.button(ctx, px + EXPORT_BTN_X, py + FOOTER_Y, EXPORT_BTN_W, FOOTER_BTN_H,
                "导出MD", SlateUi.Tone.SECONDARY, exportHot, hasExportable);

        boolean busy = mod != null && mod.getFetchEngine().isRunning();
        boolean paused = mod != null && mod.getFetchEngine().isPausedFull();
        String startText = busy ? "停止任务" : (paused ? "继续收集" : "开始收集");
        SlateUi.button(ctx, px + START_BTN_X, py + FOOTER_Y, START_BTN_W, FOOTER_BTN_H, startText,
                busy ? SlateUi.Tone.DANGER : SlateUi.Tone.PRIMARY,
                inRect(relX, relY, START_BTN_X, FOOTER_Y, START_BTN_W, FOOTER_BTN_H), true);
        SlateUi.button(ctx, px + BACK_BTN_X, py + FOOTER_Y, BACK_BTN_W, FOOTER_BTN_H, "返回",
                SlateUi.Tone.SECONDARY, inRect(relX, relY, BACK_BTN_X, FOOTER_Y, BACK_BTN_W, FOOTER_BTN_H), true);

        paintTooltip(ctx, mouseX, mouseY, relX, relY);
    }

    private String buildStatusLine(@Nullable LitematicaHelperModule mod) {
        String dumpSuffix = dumpDeductedCount > 0 ? " | 卸货箱已有 " + dumpDeductedCount + " 个" : "";
        if (mod != null && mod.getFetchEngine().getLockedAnchorPos() != null) {
            Vec3 a = mod.getFetchEngine().getLockedAnchorPos();
            return String.format(
                    "已锁定起点 (%.0f, %.0f, %.0f) | 半径 %s | 已记 %d / 未记 %d%s | 状态: %s",
                    a.x,
                    a.y,
                    a.z,
                    MaterialFetchEngine.formatRadius(mod.getFetchEngine().getLockedRadius()),
                    recordedInRadius,
                    unrecordedInRadius,
                    dumpSuffix,
                    mod.getFetchEngine().getMode());
        }
        Minecraft mc = Minecraft.getInstance();
        Vec3 p = mc.player == null ? Vec3.ZERO : mc.player.position();
        return String.format(
                "点击开始将锁定当前位置 (%.0f, %.0f, %.0f) 为圆心 | 半径 %s | 已记 %d / 未记 %d%s",
                p.x,
                p.y,
                p.z,
                MaterialFetchEngine.formatRadius(radiusValue),
                recordedInRadius,
                unrecordedInRadius,
                dumpSuffix);
    }

    private void drawBtn(VDrawContext ctx, int x, int y, int w, int h, String label, boolean accent, boolean hovered) {
        SlateUi.button(ctx, x, y, w, h, label, accent ? SlateUi.Tone.ACCENT : SlateUi.Tone.SECONDARY, hovered, true);
    }

    private void drawQuickBtn(VDrawContext ctx, int x, int y, int w, int h, String label, boolean active, boolean hovered) {
        SlateUi.quickButton(ctx, x, y, w, h, label, active, hovered);
    }

    private void paintMissingSummaryRow(VDrawContext ctx, int px, int py, int relX, int relY, VisibleSlot slot) {
        MissingMaterialSummary summary = slot.entry().missingSummary();
        if (summary == null) {
            return;
        }
        boolean hover = inRect(relX, relY, LIST_X, LIST_Y, LIST_W - 8, LIST_H)
                && inRect(relX, relY, LIST_X, slot.relY(), LIST_W - 8, ROW_H - 1);
        LitematicaMaterialListUi.paintMissingSummaryRow(
                ctx,
                px + LIST_X,
                py + slot.relY(),
                LIST_W,
                ROW_H,
                hover,
                summary,
                "仓库缺失",
                "投影直接缺失 · 仓库中不存在");
    }

    private void recomputeShulkerPrep() {
        LitematicaHelperModule mod = LitematicaHelperModule.INSTANCE;
        boolean allowAutoFind = mod == null || mod.fetchAutoFindShulkerMaterials.get();
        this.shulkerPrep = FetchInventoryIndex.computeShulkerPrep(
                Minecraft.getInstance(),
                this.materialList,
                this.allRows,
                this.warehouseCounts,
                this.warehouseEmptyShulkers,
                this.emptyShulkerCount,
                this.shulkerPlanner,
                allowAutoFind);
    }

    private void paintTooltip(VDrawContext ctx, int mouseX, int mouseY, int relX, int relY) {
        if (inRect(relX, relY, SHULKER_BTN_X, TOP_BAR_Y, SHULKER_BTN_W, TOP_BAR_H)) {
            LitematicaHelperModule mod = LitematicaHelperModule.INSTANCE;
            boolean shulkerOn = mod != null && mod.fetchAutoPackEmptyShulker.get();
            boolean quickOn = mod != null && mod.fetchQuickShulkerEnabled.get();
            FetchInventoryIndex.ShulkerPrepResult est = this.shulkerPrep;
            List<Component> lines = new ArrayList<>();
            lines.add(Component.literal("§f空潜影盒自动装箱（当前设置: " + (shulkerOn ? "§a开启" : "§7关闭") + "§f）"));
            lines.add(Component.literal("§7开启后收集/合成途中背包将满时，自动将材料装入§b空潜影盒§7并继续。"));
            lines.add(Component.literal(
                    quickOn ? "§7当前优先使用快捷潜影盒开盒（失败自动回退放地开盒）。" : "§7当前使用放地开盒后挖回模式。"));
            lines.add(Component.literal(
                    "§e当前勾选估算: §f"
                            + est.selectedSlots()
                            + " 格 §7→ 约需 §b"
                            + est.selectedBoxes()
                            + " 个§7潜影盒（全清单共约 "
                            + est.allBoxes()
                            + " 个）"));
            String reservedNote = est.schematicReservedBoxesInInv() > 0
                    ? " §7(另预留 " + est.schematicReservedBoxesInInv() + " 个供投影材料)"
                    : "";
            if (est.deficit() > 0) {
                lines.add(Component.literal(
                        "§a背包可用空潜影盒: §f"
                                + est.usableEmptyBoxesInInv()
                                + " 个"
                                + reservedNote
                                + " §7| §e还差 §f"
                                + est.deficit()
                                + " 个§e才能装全"));
                if (est.warehouseEmptyBoxesCount() > 0) {
                    lines.add(Component.literal(
                            "§b仓库已有可用空盒: §f"
                                    + est.warehouseEmptyBoxesCount()
                                    + "/"
                                    + est.deficit()
                                    + " 个 §7(优先直接取用，避开投影所需潜影盒)"));
                }
                if (est.plan() != null) {
                    int canPrep = est.plan().expectedProduced();
                    int craftNeed = Math.max(1, est.deficit() - est.warehouseEmptyBoxesCount());
                    String srcTag;
                    if (!est.warehouseFetchRequests().isEmpty()) {
                        srcTag = est.usesCarriedShulker() ? "随身盒+仓库取料" : "需从仓库取料";
                    } else if (est.usesCarriedShulker()) {
                        srcTag = "从随身潜影盒提取";
                    } else {
                        srcTag = "全用随身材料";
                    }
                    lines.add(Component.literal(
                            "§b可自动用箱子+潜影壳合成: §f"
                                    + canPrep
                                    + "/"
                                    + craftNeed
                                    + " 个 §7("
                                    + est.plan().summaryText()
                                    + " · "
                                    + srcTag
                                    + ")"));
                }
                if (est.totalAutoSuppliedBoxes() > 0) {
                    boolean onDemand = mod != null && mod.fetchShulkerOnDemand.get();
                    if (shulkerOn && onDemand) {
                        lines.add(Component.literal("§a已开启「按需取盒」：开局不一次性全拿进背包，装箱缺盒时逐个取用或现合"));
                    } else if (shulkerOn) {
                        lines.add(Component.literal("§a点击「开始收集」时会优先取可用空盒，不足再补齐材料现场合盒"));
                    } else {
                        lines.add(Component.literal("§7开启本开关后点击「开始收集」将自动寻找空盒或补齐材料现场合盒"));
                    }
                } else {
                    boolean autoFindOn = mod == null || mod.fetchAutoFindShulkerMaterials.get();
                    lines.add(Component.literal(
                            autoFindOn
                                    ? "§c背包、随身潜影盒与仓库中均无可用空盒及足够合盒材料，无法自动补盒"
                                    : "§c随身散装箱子/潜影壳不足（已关闭「缺空潜影盒时自动寻找」）"));
                    lines.add(Component.literal("§7请在背包放入足够空盒，或开启自动卸货容器。"));
                }
            } else {
                lines.add(Component.literal(
                        "§a背包可用空潜影盒: §f" + est.usableEmptyBoxesInInv() + " 个" + reservedNote + "（已足够装下当前勾选项）"));
            }
            ctx.drawTooltip(lines, Optional.empty(), mouseX, mouseY);
            return;
        }
        if (inRect(relX, relY, MISSING_BTN_X, TOOLBAR_Y, MISSING_BTN_W, TOOL_H)) {
            List<Component> lines = new ArrayList<>();
            lines.add(Component.literal(
                    "§f仅显示仓库缺失的上游原料（当前: " + (onlyMissingMaterials ? "§a开启" : "§7关闭") + "§f）"));
            lines.add(Component.literal("§7开启后汇总展示所有缺失及不可完整合成项的上游缺料总和。"));
            if (allMissingSummaries.isEmpty()) {
                lines.add(Component.literal("§a当前没有仓库缺失的上游材料"));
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
        if (inRect(relX, relY, EXPORT_BTN_X, FOOTER_Y, EXPORT_BTN_W, FOOTER_BTN_H)) {
            List<Component> lines = new ArrayList<>();
            lines.add(Component.literal("§f导出仓库缺失材料（Markdown 表格）"));
            if (hasExportableMissing()) {
                lines.add(Component.literal(
                        onlyMissingMaterials
                                ? "§7将当前所有汇总后的上游缺失原料导出为 Markdown 表格，"
                                : "§7将当前所有「仓库缺失/无法完整合成」的缺失材料导出为 Markdown 表格，"));
                lines.add(Component.literal("§7同时复制到剪贴板并保存至 §fconfig/slimefunhelper-plus/litematica-helper/exports/"));
            } else {
                lines.add(Component.literal("§a当前没有仓库缺失或不可合成的材料"));
            }
            ctx.drawTooltip(lines, Optional.empty(), mouseX, mouseY);
            return;
        }
        if (inRect(relX, relY, LIST_X, LIST_Y, LIST_W, LIST_H)) {
            for (VisibleSlot slot : computeVisibleSlots()) {
                DisplayEntry entry = slot.entry();
                if (!entry.isMissingSummary()) {
                    continue;
                }
                if (!inRect(relX, relY, LIST_X, slot.relY(), LIST_W - 8, slot.height() - 1)) {
                    continue;
                }
                MissingMaterialSummary summary = entry.missingSummary();
                if (summary == null) {
                    continue;
                }
                ctx.drawTooltip(
                        LitematicaMaterialListUi.buildMissingSummaryTooltip(summary, "§c仓库缺失上游材料"),
                        Optional.empty(),
                        mouseX,
                        mouseY);
                return;
            }
        }
    }

    private boolean click(UiWidget self, double mouseX, double mouseY, int button) {
        if (button != 0) {
            return false;
        }
        int rx = (int) Math.floor(mouseX) - panelX;
        int ry = (int) Math.floor(mouseY) - panelY;
        if (rx < 0 || rx >= PANEL_W || ry < TOP_BAR_Y || ry >= PANEL_H) {
            return false;
        }
        if (inRect(rx, ry, MODE_BTN_X, TOP_BAR_Y, MODE_BTN_W, TOP_BAR_H)) {
            LitematicaHelperModule mod = LitematicaHelperModule.INSTANCE;
            if (mod != null) {
                FetchTravelMode next = mod.fetchTravelMode.get() == FetchTravelMode.BARITONE
                        ? FetchTravelMode.TELEPORT_THEN_BARITONE
                        : FetchTravelMode.BARITONE;
                mod.fetchTravelMode.set(next);
            }
            return true;
        }
        if (inRect(rx, ry, SCAN_BTN_X, TOP_BAR_Y, SCAN_BTN_W, TOP_BAR_H)) {
            LitematicaHelperModule mod = LitematicaHelperModule.INSTANCE;
            if (mod != null && mod.ensureEnabledWithHint()) {
                boolean includeAll = unrecordedInRadius == 0;
                if (mod.getFetchEngine().startScan(radiusValue, includeAll)) {
                    ClientUtils.setScreen(Minecraft.getInstance(), null);
                }
            }
            return true;
        }
        if (inRect(rx, ry, SHULKER_BTN_X, TOP_BAR_Y, SHULKER_BTN_W, TOP_BAR_H)) {
            LitematicaHelperModule mod = LitematicaHelperModule.INSTANCE;
            if (mod != null) {
                mod.fetchAutoPackEmptyShulker.set(!mod.fetchAutoPackEmptyShulker.get());
            }
            return true;
        }
        if (inRect(rx, ry, SHOP_BTN_X, TOP_BAR_Y, SHOP_BTN_W, TOP_BAR_H)) {
            ClientUtils.setScreen(
                    Minecraft.getInstance(),
                    new LitematicaMaterialBuyScreen(this, this.materialList));
            return true;
        }
        if (ry < 0) {
            return false;
        }
        if (inRect(rx, ry, SEL_ALL_X, TOOLBAR_Y, SEL_BTN_W, TOOL_H)) {
            if (onlyMissingMaterials) {
                return true;
            }
            for (PlanRow r : filteredRows) {
                if ((r.kind == PlanRowKind.DIRECT_FETCH || r.kind == PlanRowKind.CRAFT_FROM_WAREHOUSE)
                        && r.fetchAmount > 0) {
                    r.selected = true;
                }
            }
            recomputeShulkerPrep();
            return true;
        }
        if (inRect(rx, ry, SEL_NONE_X, TOOLBAR_Y, SEL_BTN_W, TOOL_H)) {
            if (onlyMissingMaterials) {
                return true;
            }
            for (PlanRow r : filteredRows) {
                r.selected = false;
            }
            recomputeShulkerPrep();
            return true;
        }
        if (inRect(rx, ry, MISSING_BTN_X, TOOLBAR_Y, MISSING_BTN_W, TOOL_H)) {
            onlyMissingMaterials = !onlyMissingMaterials;
            scroll.reset();
            rebuildDisplayEntries();
            syncRowQtyBoxes();
            return true;
        }
        if (inRect(rx, ry, START_BTN_X, FOOTER_Y, START_BTN_W, FOOTER_BTN_H)) {
            LitematicaHelperModule mod = LitematicaHelperModule.INSTANCE;
            if (mod == null || !mod.ensureEnabledWithHint()) {
                return true;
            }
            if (mod.getFetchEngine().isRunning()) {
                mod.getFetchEngine().stop("已通过面板停止任务");
                return true;
            }
            if (mod.getFetchEngine().isPausedFull()) {
                if (mod.getFetchEngine().resumeFromPause()) {
                    ClientUtils.setScreen(Minecraft.getInstance(), null);
                }
                return true;
            }
            List<MaterialFetchEngine.FetchGoalRequest> requests = new ArrayList<>();
            List<CraftStep> craftSteps = new ArrayList<>();
            boolean hasMissing = false;
            for (PlanRow r : allRows) {
                if (r.kind == PlanRowKind.DIRECT_FETCH && r.selected && r.fetchAmount > 0) {
                    requests.add(new MaterialFetchEngine.FetchGoalRequest(
                            r.cacheKey, r.sample, r.displayName, r.fetchAmount));
                } else if (r.kind == PlanRowKind.CRAFT_FROM_WAREHOUSE
                        && r.selected
                        && r.craftPlan != null
                        && r.craftPlan.fullyCovered()) {
                    for (WarehouseCraftPlanner.RawNeed raw : r.craftPlan.rawNeeds()) {
                        requests.add(new MaterialFetchEngine.FetchGoalRequest(
                                raw.cacheKey(),
                                raw.sample(),
                                ItemMatchUtils.displayLabel(raw.sample()),
                                raw.count()));
                    }
                    craftSteps.addAll(r.craftPlan.steps());
                } else if (r.kind == PlanRowKind.MISSING) {
                    hasMissing = true;
                }
            }
            recomputeShulkerPrep();
            boolean enableUpfrontPrep = mod.fetchAutoPackEmptyShulker.get()
                    && !mod.fetchShulkerOnDemand.get()
                    && this.shulkerPrep.totalAutoSuppliedBoxes() > 0;
            List<MaterialFetchEngine.FetchGoalRequest> prepReqs =
                    enableUpfrontPrep ? this.shulkerPrep.allPrepFetchRequests() : List.of();
            Map<String, Integer> prepReserved =
                    enableUpfrontPrep ? this.shulkerPrep.reservedCounts() : Map.of();
            if (mod.getFetchEngine().startFetch(
                    requests,
                    craftSteps,
                    hasMissing,
                    this.materialList,
                    radiusValue,
                    prepReqs,
                    prepReserved,
                    this.shulkerPrep.invSchematicShulkerReserved())) {
                ClientUtils.setScreen(Minecraft.getInstance(), null);
            }
            return true;
        }
        if (inRect(rx, ry, EXPORT_BTN_X, FOOTER_Y, EXPORT_BTN_W, FOOTER_BTN_H)) {
            exportMissingToMarkdown();
            return true;
        }
        if (inRect(rx, ry, BACK_BTN_X, FOOTER_Y, BACK_BTN_W, FOOTER_BTN_H)) {
            this.onClose();
            return true;
        }
        // 列表行勾选或展开/折叠合成树
        if (inRect(rx, ry, LIST_X, LIST_Y, LIST_W, LIST_H)) {
            for (VisibleSlot slot : computeVisibleSlots()) {
                if (ry < slot.relY() || ry >= slot.relY() + slot.height()) {
                    continue;
                }
                DisplayEntry entry = slot.entry();
                if (entry.isMissingSummary() || entry.isTreeNode()) {
                    return false;
                }
                PlanRow row = entry.row();
                if (row == null) {
                    return false;
                }
                if (hasTree(row) && rx >= LIST_X + LIST_W - 96) {
                    if (!collapsedKeys.add(row.cacheKey)) {
                        collapsedKeys.remove(row.cacheKey);
                    }
                    rebuildDisplayEntries();
                    syncRowQtyBoxes();
                    return true;
                }
                if (row.kind == PlanRowKind.DIRECT_FETCH && rx - LIST_X < QTY_BOX_REL_X) {
                    row.selected = !row.selected;
                    recomputeShulkerPrep();
                    return true;
                }
                if (row.kind == PlanRowKind.CRAFT_FROM_WAREHOUSE) {
                    row.selected = !row.selected;
                    recomputeShulkerPrep();
                    return true;
                }
                return false;
            }
        }
        return false;
    }

    private void paintTreeNode(
            VDrawContext ctx, int px, int py, VisibleSlot slot, int relX, int relY) {
        DisplayEntry entry = slot.entry();
        WarehouseCraftPlanner.TreeNode node = entry.treeNode();
        PlanRow owner = entry.row();
        if (node == null || owner == null) {
            return;
        }
        int rx = px + LIST_X;
        int ry = py + slot.relY();
        boolean hover = inRect(relX, relY, LIST_X + 18, slot.relY(), LIST_W - 26, TREE_ROW_H - 1);
        boolean isMissingOwner = owner.kind == PlanRowKind.MISSING;
        boolean nodeBad = node.isUnavailable();
        int bg;
        if (isMissingOwner) {
            bg = nodeBad
                    ? (hover ? 0x32FB7185 : 0x1CFB7185)
                    : (hover ? 0x244ADE80 : 0x144ADE80);
        } else {
            bg = owner.selected
                    ? (hover ? 0x2A818CF8 : 0x16818CF8)
                    : (hover ? SlateUi.ROW_HOVER : 0x06FFFFFF);
        }
        int barColor;
        if (nodeBad) {
            barColor = node.children().isEmpty() ? SlateUi.ERR : SlateUi.WARN;
        } else if (isMissingOwner) {
            barColor = SlateUi.OK;
        } else {
            barColor = owner.selected ? SlateUi.ACCENT : SlateUi.INK_DIM;
        }
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRoundedRect(rx + 18.0F, ry, LIST_W - 28.0F, TREE_ROW_H - 1.0F, 2.5F, bg);
            hud.fillRect(rx + 18.0F, ry + 1.0F, 2.0F, TREE_ROW_H - 3.0F, barColor);
        }

        int lineColor = isMissingOwner ? 0x55FB7185 : (owner.selected ? 0x66818CF8 : 0x33FFFFFF);
        int iconX = LitematicaMaterialListUi.paintTreeGuides(
                ctx,
                rx + 24,
                ry,
                TREE_ROW_H,
                TREE_INDENT,
                entry.depth(),
                entry.isLast(),
                entry.ancestorLast(),
                lineColor);
        ctx.drawItem(node.sample(), iconX, ry + 2, 0, 0);

        String rightTag;
        int rightColor;
        if (!node.children().isEmpty()) {
            if (nodeBad) {
                rightTag = "缺上游原料";
                rightColor = SlateUi.WARN;
            } else {
                rightTag = node.takenFromWarehouse() > 0 ? "仓取+合成" : "中间合成";
                rightColor = SlateUi.ACCENT;
            }
        } else if (node.missingCount() > 0) {
            rightTag = node.takenFromWarehouse() > 0
                    ? "缺 " + node.missingCount() + " (仓有" + node.takenFromWarehouse() + ")"
                    : "缺 " + node.missingCount();
            rightColor = SlateUi.ERR;
        } else {
            rightTag = "仓取 ×" + node.takenFromWarehouse();
            rightColor = SlateUi.OK;
        }

        int rightW = SlateUi.textWidth(rightTag);
        int textX = iconX + 20;
        int maxLabelW = Math.max(40, (rx + LIST_W - 22 - rightW) - textX);
        String namePart = node.resolvedLabel() + " ×" + node.requiredCount();
        if (!node.children().isEmpty() && node.producedCount() > node.requiredCount()) {
            namePart += " (产" + node.producedCount() + ")";
        }
        SlateUi.marqueeText(ctx, namePart, textX, ry + 6, maxLabelW, SlateUi.INK);
        SlateUi.textRight(ctx, rightTag, rx + LIST_W - 18, ry + 6, rightColor);
    }

    private boolean wheel(UiWidget self, double mouseX, double mouseY, double amount) {
        int maxScroll = maxScrollOffset();
        if (maxScroll <= 0 || amount == 0.0D) {
            return false;
        }
        double delta = amount > 0.0D ? -36.0D : 36.0D;
        scroll.scrollBy(delta, maxScroll);
        qtyBoxesSyncPending = true;
        return true;
    }

    private static boolean inRect(int px, int py, int x, int y, int w, int h) {
        return SlateUi.inside(px, py, x, y, w, h);
    }

    private static int parseNonNegativeInt(@Nullable String text, int fallback) {
        if (text == null) {
            return fallback;
        }
        if (text.trim().isEmpty()) {
            return 0;
        }
        return LitematicaMaterialListUi.parseNonNegativeInt(text, fallback);
    }

    @Override
    public void onClose() {
        LitematicaMaterialListUi.closeBackToMaterialList(this.parentScreen, this.materialList);
    }

    private boolean hasExportableMissing() {
        if (onlyMissingMaterials) {
            return !allMissingSummaries.isEmpty();
        }
        for (PlanRow row : allRows) {
            if (row.kind == PlanRowKind.MISSING && row.shortage > 0) {
                return true;
            }
        }
        return false;
    }

    private void exportMissingToMarkdown() {
        if (onlyMissingMaterials) {
            exportMissingSummariesToMarkdown();
            return;
        }
        List<MarkdownMissingRow> rows = new ArrayList<>();
        for (PlanRow row : allRows) {
            if (row.kind == PlanRowKind.MISSING && row.shortage > 0) {
                rows.add(new MarkdownMissingRow(
                        row.displayName, row.cacheKey, row.shortage, row.sample.getMaxStackSize()));
            }
        }
        LitematicaMaterialListUi.exportMissingListMarkdown(
                rows,
                materialList,
                "投影缺失材料清单（仓库缺失/不可合成）",
                FetchWhitelistStore.currentServerKey(),
                "- 搜索半径: " + MaterialFetchEngine.formatRadius(radiusValue),
                "missing_materials",
                "_missing_",
                "litematica-helper",
                "LitematicaHelper",
                "§e[LitematicaHelper] 当前没有仓库缺失或不可合成的材料可导出",
                "项仓库缺失材料");
    }

    private void exportMissingSummariesToMarkdown() {
        LitematicaMaterialListUi.exportMissingSummariesMarkdown(
                allMissingSummaries,
                materialList,
                "投影仓库缺失上游原料汇总",
                FetchWhitelistStore.currentServerKey(),
                "- 搜索半径: " + MaterialFetchEngine.formatRadius(radiusValue),
                "missing_materials",
                "_upstream_",
                "litematica-helper",
                "LitematicaHelper",
                "§e[LitematicaHelper] 当前没有仓库缺失的上游原料可导出",
                "种仓库缺失上游原料");
    }
}
