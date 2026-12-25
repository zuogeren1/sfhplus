package me.zuogeren.slimefunhelperplus.module.litematica.fetch;

import me.zuogeren.slimefunhelperplus.module.litematica.LitematicaHelperModule;

import fi.dy.masa.litematica.gui.GuiMaterialList;
import fi.dy.masa.litematica.materials.MaterialListBase;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import me.matl114.gui.GenericScreen;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.utils.Debug;
import me.matl114.utils.world.ContainerPosition;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.PlanRow;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.PlanRowKind;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.PlanSnapshot;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialBuyScreen;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerStore;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipePlanner.CraftStep;
import me.zuogeren.slimefunhelperplus.module.newclickgui.NewClickGui;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopShulkerPacker;
import me.zuogeren.slimefunhelperplus.ui.EfCanvas;
import me.zuogeren.slimefunhelperplus.ui.EfWidget;
import net.fabricmc.loader.api.FabricLoader;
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

    private record MissingSource(String productName, int count) {}

    private record MissingMaterialSummary(
            String cacheKey,
            net.minecraft.world.item.ItemStack sample,
            String displayName,
            int totalCount,
            List<MissingSource> sources) {}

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
    private final EfCanvas.Palette pal = EfCanvas.palette(NewClickGui.settings().light());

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
    private int scrollOffset = 0;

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

        if (this.radiusBox != null) {
            this.removeWidget(this.radiusBox);
        }
        this.radiusBox = HostControls.editBox(
                panelX + RADIUS_BOX_X + 4,
                panelY + TOOLBAR_Y + 5,
                RADIUS_BOX_W - 8,
                4,
                "0=不限");
        this.radiusBox.setTextColor(pal.ink());
        HostControls.setValueQuietly(this.radiusBox, String.valueOf(radiusValue), this::onRadiusChanged);
        this.addRenderableWidget(this.radiusBox);

        this.rowQtyBoxes.clear();
        syncRowQtyBoxes();
    }

    private void reloadPlan() {
        allRows.clear();
        Minecraft mc = Minecraft.getInstance();
        emptyShulkerCount = ShopShulkerPacker.countEmptyShulkerBoxes(mc);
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
        record Acc(String key, net.minecraft.world.item.ItemStack sample, String name, Map<String, Integer> byProduct) {
            int total() {
                int sum = 0;
                for (int c : byProduct.values()) {
                    sum += c;
                }
                return sum;
            }
        }
        Map<String, Acc> merged = new LinkedHashMap<>();
        for (PlanRow row : allRows) {
            if (row.kind != PlanRowKind.MISSING || row.shortage <= 0) {
                continue;
            }
            if (row.craftPlan != null && !row.craftPlan.missingNeeds().isEmpty()) {
                for (WarehouseCraftPlanner.RawNeed miss : row.craftPlan.missingNeeds()) {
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
                acc.byProduct().merge(row.displayName, row.shortage, Integer::sum);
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
        this.scrollOffset = 0;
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
        this.scrollOffset = 0;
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
            if (q.isEmpty() || matchesMissingSummarySearch(summary, q)) {
                filteredMissingSummaries.add(summary);
            }
        }
        rebuildDisplayEntries();
    }

    private static boolean matchesMissingSummarySearch(MissingMaterialSummary summary, String lowerQuery) {
        if (summary.displayName().toLowerCase(Locale.ROOT).contains(lowerQuery)
                || summary.cacheKey().toLowerCase(Locale.ROOT).contains(lowerQuery)) {
            return true;
        }
        for (MissingSource src : summary.sources()) {
            if (src.productName().toLowerCase(Locale.ROOT).contains(lowerQuery)) {
                return true;
            }
        }
        return false;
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
                if (hasTree(row) && !collapsedKeys.contains(row.cacheKey)) {
                    appendTreeNodes(row, row.craftPlan.treeChildren(), 1, new boolean[0]);
                }
            }
        }
        int maxScroll = maxScrollOffset();
        if (scrollOffset > maxScroll) {
            scrollOffset = maxScroll;
        }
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
        int curY = LIST_Y - scrollOffset;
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
            } else {
                EditBox box = HostControls.editBox(
                        panelX + LIST_X + QTY_BOX_REL_X + 3,
                        boxY,
                        QTY_BOX_W - 6,
                        6,
                        "1");
                box.setTextColor(pal.ink());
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

    private void paint(EfWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        int px = panelX;
        int py = panelY;
        EfCanvas.fill(ctx, 0, 0, this.width, this.height, VEIL);
        EfCanvas.cutFill(ctx, px, py, PANEL_W, PANEL_H, pal.paper(), pal.cutPanel(), EfCanvas.Corner.BR);
        EfCanvas.fill(ctx, px, py, PANEL_W, 1, pal.rule());
        EfCanvas.fill(ctx, px, py + PANEL_H - 1, PANEL_W, 1, pal.rule());

        String titleStr = "投影助手 · 自动收集";
        EfCanvas.text(ctx, titleStr, px + 10, py + 10, pal.ink());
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
        EfCanvas.text(ctx, topSummary, px + PANEL_W - 10 - EfCanvas.textWidth(topSummary), py + 10, pal.ink2());

        // 面板上方外部快捷按钮条（模仿 QuickButton，减轻面板内部拥挤）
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
        EfCanvas.fill(ctx, px + SEARCH_X, py + TOOLBAR_Y, SEARCH_W, TOOL_H, 0xFF151518);
        EfCanvas.text(ctx, "半径", px + RADIUS_LABEL_X, py + TOOLBAR_Y + 5, pal.ink2());
        EfCanvas.fill(ctx, px + RADIUS_BOX_X, py + TOOLBAR_Y, RADIUS_BOX_W, TOOL_H, 0xFF151518);

        drawBtn(ctx, px + SEL_ALL_X, py + TOOLBAR_Y, SEL_BTN_W, TOOL_H, "全选", false,
                inRect(relX, relY, SEL_ALL_X, TOOLBAR_Y, SEL_BTN_W, TOOL_H));
        drawBtn(ctx, px + SEL_NONE_X, py + TOOLBAR_Y, SEL_BTN_W, TOOL_H, "不选", false,
                inRect(relX, relY, SEL_NONE_X, TOOLBAR_Y, SEL_BTN_W, TOOL_H));
        drawBtn(ctx, px + MISSING_BTN_X, py + TOOLBAR_Y, MISSING_BTN_W, TOOL_H, "仅缺失", onlyMissingMaterials,
                inRect(relX, relY, MISSING_BTN_X, TOOLBAR_Y, MISSING_BTN_W, TOOL_H));

        // 状态与锁定圆心提示条（完整宽度）
        String statusText = buildStatusLine(mod);
        EfCanvas.text(ctx, trimToWidth(statusText, LIST_W), px + LIST_X, py + STATUS_Y + 2, pal.ink2());

        // 材料列表背景
        EfCanvas.fill(ctx, px + LIST_X, py + LIST_Y, LIST_W, LIST_H, pal.panel());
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
            List<String> lines = EfCanvas.wrap(msg, LIST_W - 40);
            int ty = py + LIST_Y + (LIST_H - lines.size() * 12) / 2;
            for (String line : lines) {
                EfCanvas.text(ctx, line, px + LIST_X + (LIST_W - EfCanvas.textWidth(line)) / 2, ty, pal.ink2());
                ty += 12;
            }
        } else {
            ctx.enableScissor(px + LIST_X, py + LIST_Y, px + LIST_X + LIST_W, py + LIST_Y + LIST_H);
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
                    int rowBg = (slot.index() % 2 == 0) ? 0xFF1F1F24 : 0xFF23232A;
                    EfCanvas.fill(ctx, rx + 1, ry + 1, LIST_W - 10, ROW_H - 2, rowBg);

                    int cx = rx + CHECK_REL_X;
                    int cy = ry + (ROW_H - CHECK_SIZE) / 2;
                    if (row.kind == PlanRowKind.DIRECT_FETCH || row.kind == PlanRowKind.CRAFT_FROM_WAREHOUSE) {
                        EfCanvas.fill(ctx, cx, cy, CHECK_SIZE, CHECK_SIZE, row.selected ? pal.signal() : 0xFF3A3A3A);
                        if (row.selected) {
                            EfCanvas.text(ctx, "✓", cx + 2, cy + 2, pal.onSignal());
                        }
                    } else {
                        EfCanvas.fill(ctx, cx, cy, CHECK_SIZE, CHECK_SIZE, 0xFF2A2A2E);
                        EfCanvas.text(ctx, "×", cx + 3, cy + 2, 0xFF885555);
                    }

                    ctx.drawItem(row.sample, rx + 24, ry + 6, 0, 0);
                    int textMaxW = row.kind == PlanRowKind.DIRECT_FETCH ? 210 : 250;
                    int titleColor = row.kind == PlanRowKind.MISSING ? 0xFF9A9AA2 : pal.ink();
                    EfCanvas.text(ctx, trimToWidth(row.displayName, textMaxW), rx + 44, ry + 4, titleColor);

                    if (row.kind == PlanRowKind.DIRECT_FETCH) {
                        String sub = String.format(
                                "缺 %d · 仓有 %d (散%d/盒%d) · %d容器",
                                row.shortage,
                                row.warehouseTotal(),
                                row.warehouseLoose,
                                row.warehouseShulker,
                                row.warehouseContainers);
                        EfCanvas.text(ctx, trimToWidth(sub, 250), rx + 44, ry + 16, pal.ink2());
                        EfCanvas.fill(ctx, rx + QTY_BOX_REL_X, ry + 6, QTY_BOX_W, 16, 0xFF151518);
                    } else if (row.kind == PlanRowKind.CRAFT_FROM_WAREHOUSE && row.craftPlan != null) {
                        String sub = "缺 " + row.shortage + " · 原料: " + row.craftPlan.summaryText();
                        EfCanvas.text(ctx, trimToWidth(sub, 275), rx + 44, ry + 16, 0xFFD9C07E);
                        String arrow = collapsedKeys.contains(row.cacheKey) ? " ▸" : " ▾";
                        String badge = "可合成 ×" + row.craftPlan.expectedProduced() + arrow;
                        EfCanvas.text(ctx, badge, rx + LIST_W - 14 - EfCanvas.textWidth(badge), ry + 10, 0xFFE5B567);
                    } else {
                        String sub = String.format("缺 %d · 已有 %d", row.shortage, row.availableInInv);
                        if (row.craftPlan != null && !row.craftPlan.missingNeeds().isEmpty()) {
                            WarehouseCraftPlanner.RawNeed first = row.craftPlan.missingNeeds().getFirst();
                            sub += " · 缺料如 " + first.count() + "×" + ShopItemMatcher.displayLabel(first.sample());
                        }
                        EfCanvas.text(ctx, trimToWidth(sub, 275), rx + 44, ry + 16, 0xFF7A7A84);
                        boolean treeable = hasTree(row);
                        String arrow = treeable ? (collapsedKeys.contains(row.cacheKey) ? " ▸" : " ▾") : "";
                        String badge = (row.hasCraftRecipe ? "原料不足" : "仓库中不存在") + arrow;
                        int badgeColor = row.hasCraftRecipe ? 0xFFE5B567 : 0xFFE88A66;
                        EfCanvas.text(ctx, badge, rx + LIST_W - 14 - EfCanvas.textWidth(badge), ry + 10, badgeColor);
                    }
                }
            } finally {
                ctx.disableScissor();
            }
            // 简洁滚动条
            int maxScroll = maxScrollOffset();
            int totalH = totalDisplayHeight();
            if (maxScroll > 0 && totalH > 0) {
                int barH = Math.max(18, (int) ((long) LIST_H * LIST_H / totalH));
                int barY = py + LIST_Y + (int) ((long) (LIST_H - barH) * scrollOffset / maxScroll);
                EfCanvas.fill(ctx, px + LIST_X + LIST_W - 5, barY, 3, barH, pal.signal());
            }
        }

        // 底栏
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
        EfCanvas.text(ctx, trimToWidth(footerText, EXPORT_BTN_X - 16), px + LIST_X, py + FOOTER_Y + 6, pal.ink2());

        boolean hasExportable = hasExportableMissing();
        boolean exportHot = hasExportable && inRect(relX, relY, EXPORT_BTN_X, FOOTER_Y, EXPORT_BTN_W, FOOTER_BTN_H);
        int exportBg = !hasExportable ? 0xFF333336 : (exportHot ? 0xFF38383C : 0xFF2D2D35);
        EfCanvas.cutFill(ctx, px + EXPORT_BTN_X, py + FOOTER_Y, EXPORT_BTN_W, FOOTER_BTN_H, exportBg, 4, EfCanvas.Corner.BR);
        String exportTxt = "导出MD";
        EfCanvas.text(
                ctx,
                exportTxt,
                px + EXPORT_BTN_X + (EXPORT_BTN_W - EfCanvas.textWidth(exportTxt)) / 2,
                py + FOOTER_Y + (FOOTER_BTN_H - 8) / 2,
                hasExportable ? pal.ink() : 0xFF6A6A6E);

        boolean busy = mod != null && mod.getFetchEngine().isRunning();
        boolean paused = mod != null && mod.getFetchEngine().isPausedFull();
        String startText = busy ? "停止任务" : (paused ? "继续收集" : "开始收集");
        drawBtn(ctx, px + START_BTN_X, py + FOOTER_Y, START_BTN_W, FOOTER_BTN_H, startText, true,
                inRect(relX, relY, START_BTN_X, FOOTER_Y, START_BTN_W, FOOTER_BTN_H));
        drawBtn(ctx, px + BACK_BTN_X, py + FOOTER_Y, BACK_BTN_W, FOOTER_BTN_H, "返回", false,
                inRect(relX, relY, BACK_BTN_X, FOOTER_Y, BACK_BTN_W, FOOTER_BTN_H));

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
        int bg = accent
                ? (hovered ? pal.signal() : 0xFF3B4A27)
                : (hovered ? 0xFF38383C : 0xFF2D2D35);
        int fg = accent
                ? (hovered ? pal.onSignal() : pal.signal())
                : pal.ink();
        EfCanvas.cutFill(ctx, x, y, w, h, bg, 4, EfCanvas.Corner.BR);
        String drawn = trimToWidth(label, Math.max(8, w - 4));
        EfCanvas.text(ctx, drawn, x + (w - EfCanvas.textWidth(drawn)) / 2, y + (h - 8) / 2, fg);
    }

    private void drawQuickBtn(VDrawContext ctx, int x, int y, int w, int h, String label, boolean active, boolean hovered) {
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

    private void paintMissingSummaryRow(VDrawContext ctx, int px, int py, int relX, int relY, VisibleSlot slot) {
        MissingMaterialSummary summary = slot.entry().missingSummary();
        if (summary == null) {
            return;
        }
        int rx = px + LIST_X;
        int ry = py + slot.relY();
        boolean hover = inRect(relX, relY, LIST_X, slot.relY(), LIST_W - 8, ROW_H - 1);
        int rowBg = hover ? 0xFF281E20 : 0xFF1E1719;
        EfCanvas.fill(ctx, rx + 1, ry + 1, LIST_W - 10, ROW_H - 2, rowBg);
        EfCanvas.fill(ctx, rx + 1, ry + 1, 2, ROW_H - 2, 0xFFB85454);

        ctx.drawItem(summary.sample(), rx + 12, ry + 6, 0, 0);

        String topRight = "共需 " + summary.totalCount() + " 个";
        int maxStack = Math.max(1, summary.sample().getMaxStackSize());
        String stackText = formatStackSummary(summary.totalCount(), maxStack);
        String bottomRight = summary.totalCount() > maxStack ? stackText + " · 仓库缺失" : "仓库缺失";
        int rightW = Math.max(EfCanvas.textWidth(topRight), EfCanvas.textWidth(bottomRight));
        int textMaxW = Math.max(80, LIST_W - 36 - 18 - rightW);

        EfCanvas.text(ctx, trimToWidth(summary.displayName(), textMaxW), rx + 34, ry + 4, 0xFFF2D6D6);

        String sub;
        List<MissingSource> sources = summary.sources();
        if (sources.size() == 1 && sources.get(0).productName().equals(summary.displayName())) {
            sub = "投影直接缺失 · 仓库中不存在";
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
                    if (shulkerOn) {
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
                List<Component> lines = new ArrayList<>();
                lines.add(Component.literal("§f" + summary.displayName()));
                lines.add(Component.literal("§7ID: " + summary.cacheKey()));
                int maxStack = Math.max(1, summary.sample().getMaxStackSize());
                lines.add(Component.literal(
                        "§c仓库缺失上游材料 · 总计需: §f"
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
        }
    }

    private boolean click(EfWidget self, double mouseX, double mouseY, int button) {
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
            scrollOffset = 0;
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
                                ShopItemMatcher.displayLabel(raw.sample()),
                                raw.count()));
                    }
                    craftSteps.addAll(r.craftPlan.steps());
                } else if (r.kind == PlanRowKind.MISSING) {
                    hasMissing = true;
                }
            }
            recomputeShulkerPrep();
            boolean enablePrep = mod.fetchAutoPackEmptyShulker.get() && this.shulkerPrep.totalAutoSuppliedBoxes() > 0;
            List<MaterialFetchEngine.FetchGoalRequest> prepReqs =
                    enablePrep ? this.shulkerPrep.allPrepFetchRequests() : List.of();
            Map<String, Integer> prepReserved =
                    enablePrep ? this.shulkerPrep.reservedCounts() : Map.of();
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
        if (node == null) {
            return;
        }
        PlanRow owner = entry.row();
        int rx = px + LIST_X;
        int ry = py + slot.relY();
        boolean hover = inRect(relX, relY, LIST_X + 18, slot.relY(), LIST_W - 26, TREE_ROW_H - 1);
        boolean isMissingOwner = owner.kind == PlanRowKind.MISSING;
        boolean nodeBad = node.isUnavailable();
        int bg;
        if (isMissingOwner) {
            bg = nodeBad
                    ? (hover ? 0xFF281D1E : 0xFF1F1718)
                    : (hover ? 0xFF1F2723 : 0xFF181E1C);
        } else {
            bg = owner.selected
                    ? (hover ? 0xFF212B2E : 0xFF192023)
                    : (hover ? 0xFF232327 : 0xFF1A1A1D);
        }
        EfCanvas.fill(ctx, rx + 18, ry, LIST_W - 27, TREE_ROW_H - 1, bg);
        int barColor;
        if (nodeBad) {
            barColor = node.children().isEmpty() ? 0xFFB85454 : 0xFFC28A4E;
        } else if (isMissingOwner) {
            barColor = 0xFF4F9A6E;
        } else {
            barColor = owner.selected ? 0xFF428EA1 : 0xFF44484D;
        }
        EfCanvas.fill(ctx, rx + 18, ry, 2, TREE_ROW_H - 1, barColor);

        int treeBaseX = rx + 24;
        int lineColor = isMissingOwner ? 0xFF6B5A5C : (owner.selected ? 0xFF4C8090 : 0xFF55595E);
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

        String rightTag;
        int rightColor;
        if (!node.children().isEmpty()) {
            if (nodeBad) {
                rightTag = "缺上游原料";
                rightColor = 0xFFE8A866;
            } else {
                rightTag = node.takenFromWarehouse() > 0 ? "仓取+合成" : "中间合成";
                rightColor = 0xFF66D4E8;
            }
        } else if (node.missingCount() > 0) {
            rightTag = node.takenFromWarehouse() > 0
                    ? "缺 " + node.missingCount() + " (仓有" + node.takenFromWarehouse() + ")"
                    : "缺 " + node.missingCount();
            rightColor = 0xFFD46A6A;
        } else {
            rightTag = "仓取 ×" + node.takenFromWarehouse();
            rightColor = 0xFF6AE89E;
        }

        int rightW = EfCanvas.textWidth(rightTag);
        int textX = iconX + 20;
        int maxLabelW = Math.max(40, (rx + LIST_W - 22 - rightW) - textX);
        String namePart = ShopItemMatcher.displayLabel(node.sample()) + " ×" + node.requiredCount();
        if (!node.children().isEmpty() && node.producedCount() > node.requiredCount()) {
            namePart += " (产" + node.producedCount() + ")";
        }
        EfCanvas.text(ctx, trimToWidth(namePart, maxLabelW), textX, ry + 6, pal.ink());
        EfCanvas.text(ctx, rightTag, rx + LIST_W - 18 - rightW, ry + 6, rightColor);
    }

    private boolean wheel(EfWidget self, double mouseX, double mouseY, double amount) {
        int maxScroll = maxScrollOffset();
        if (maxScroll <= 0 || amount == 0.0D) {
            return false;
        }
        int delta = amount > 0 ? -ROW_H : ROW_H;
        scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset + delta));
        syncRowQtyBoxes();
        return true;
    }

    private static boolean inRect(int px, int py, int x, int y, int w, int h) {
        return px >= x && px < x + w && py >= y && py < y + h;
    }

    private static int parseNonNegativeInt(@Nullable String text, int fallback) {
        if (text == null) {
            return fallback;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return 0;
        }
        try {
            int v = Integer.parseInt(trimmed);
            return v < 0 ? fallback : v;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static String trimToWidth(String text, int maxW) {
        if (text == null || text.isEmpty() || EfCanvas.textWidth(text) <= maxW) {
            return text == null ? "" : text;
        }
        String ellipsis = "…";
        int limit = Math.max(0, maxW - EfCanvas.textWidth(ellipsis));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            String next = sb.toString() + text.charAt(i);
            if (EfCanvas.textWidth(next) > limit) {
                break;
            }
            sb.append(text.charAt(i));
        }
        return sb + ellipsis;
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
        List<PlanRow> rows = new ArrayList<>();
        for (PlanRow row : allRows) {
            if (row.kind == PlanRowKind.MISSING && row.shortage > 0) {
                rows.add(row);
            }
        }
        if (rows.isEmpty()) {
            Debug.chat("§e[LitematicaHelper] 当前没有仓库缺失或不可合成的材料可导出");
            return;
        }
        rows.sort(Comparator.comparingInt((PlanRow r) -> r.shortage)
                .reversed()
                .thenComparing(r -> r.displayName));

        long totalQty = 0;
        for (PlanRow r : rows) {
            totalQty += r.shortage;
        }

        LocalDateTime now = LocalDateTime.now();
        String title = materialList != null ? materialList.getTitle() : "";
        String serverKey = FetchWhitelistStore.currentServerKey();
        StringBuilder md = new StringBuilder();
        md.append("# 投影缺失材料清单（仓库缺失/不可合成）\n\n");
        if (title != null && !title.isBlank()) {
            md.append("- 投影: ").append(title.trim()).append('\n');
        }
        md.append("- 服务器: `").append(serverKey).append("`\n");
        md.append("- 搜索半径: ").append(MaterialFetchEngine.formatRadius(radiusValue)).append('\n');
        md.append("- 导出时间: ").append(now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))).append('\n');
        md.append("- 总计: ").append(rows.size()).append(" 种 / ").append(totalQty).append(" 个\n\n");
        md.append("| 序号 | 物品名称 | 物品ID | 缺失数量 | 组数换算 |\n");
        md.append("| --- | --- | --- | ---: | ---: |\n");
        for (int i = 0; i < rows.size(); i++) {
            PlanRow r = rows.get(i);
            String name = escapeMarkdownCell(r.displayName);
            String id = r.cacheKey == null || r.cacheKey.isBlank() ? "-" : "`" + escapeMarkdownCell(r.cacheKey) + "`";
            String stacksStr = formatStackSummary(r.shortage, Math.max(1, r.sample.getMaxStackSize()));
            md.append("| ")
                    .append(i + 1)
                    .append(" | ")
                    .append(name)
                    .append(" | ")
                    .append(id)
                    .append(" | ")
                    .append(r.shortage)
                    .append(" | ")
                    .append(stacksStr)
                    .append(" |\n");
        }
        writeMarkdownExport(
                md.toString(),
                title,
                "_missing_",
                now,
                rows.size(),
                totalQty,
                "项仓库缺失材料");
    }

    private void exportMissingSummariesToMarkdown() {
        if (allMissingSummaries.isEmpty()) {
            Debug.chat("§e[LitematicaHelper] 当前没有仓库缺失的上游原料可导出");
            return;
        }
        long totalQty = 0;
        for (MissingMaterialSummary s : allMissingSummaries) {
            totalQty += s.totalCount();
        }
        LocalDateTime now = LocalDateTime.now();
        String title = materialList != null ? materialList.getTitle() : "";
        String serverKey = FetchWhitelistStore.currentServerKey();
        StringBuilder md = new StringBuilder();
        md.append("# 投影仓库缺失上游原料汇总\n\n");
        if (title != null && !title.isBlank()) {
            md.append("- 投影: ").append(title.trim()).append('\n');
        }
        md.append("- 服务器: `").append(serverKey).append("`\n");
        md.append("- 搜索半径: ").append(MaterialFetchEngine.formatRadius(radiusValue)).append('\n');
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
        writeMarkdownExport(
                md.toString(),
                title,
                "_upstream_",
                now,
                allMissingSummaries.size(),
                totalQty,
                "种仓库缺失上游原料");
    }

    private static void writeMarkdownExport(
            String markdown,
            @Nullable String title,
            String suffix,
            LocalDateTime now,
            int kindCount,
            long totalQty,
            String unitLabel) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.keyboardHandler != null) {
            mc.keyboardHandler.setClipboard(markdown);
        }
        String baseName = ShopServerStore.sanitizeKey(
                title == null || title.isBlank() ? "missing_materials" : title);
        String fileName = baseName + suffix + now.format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")) + ".md";
        Path exportDir = FabricLoader.getInstance()
                .getConfigDir()
                .resolve("slimefunhelper-plus")
                .resolve("litematica-helper")
                .resolve("exports");
        try {
            Files.createDirectories(exportDir);
            Path outFile = exportDir.resolve(fileName);
            Files.writeString(outFile, markdown, StandardCharsets.UTF_8);
            Debug.chat(
                    "§a[LitematicaHelper] 已导出 §f"
                            + kindCount
                            + " §a"
                            + unitLabel
                            + "（共 §e"
                            + totalQty
                            + " §a个）到剪贴板与 §b"
                            + outFile.toAbsolutePath());
        } catch (IOException e) {
            Debug.info("[LitematicaHelper] 导出 Markdown 文件失败（已复制到剪贴板）: " + e.getMessage());
            Debug.chat(
                    "§a[LitematicaHelper] 已将 §f"
                            + kindCount
                            + " §a"
                            + unitLabel
                            + "复制到剪贴板（写入文件失败: "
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
}
