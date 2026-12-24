package me.zuogeren.slimefunhelperplus.module.litematica.fetch;

import me.zuogeren.slimefunhelperplus.module.litematica.LitematicaHelperModule;

import fi.dy.masa.litematica.materials.MaterialListBase;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import me.matl114.gui.GenericScreen;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.PlanRow;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.PlanRowKind;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.PlanSnapshot;
import me.zuogeren.slimefunhelperplus.module.litematica.ui.LitematicaMaterialBuyScreen;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.craft.ShopRecipePlanner.CraftStep;
import me.zuogeren.slimefunhelperplus.module.newclickgui.NewClickGui;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopShulkerPacker;
import me.zuogeren.slimefunhelperplus.ui.EfCanvas;
import me.zuogeren.slimefunhelperplus.ui.EfWidget;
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

    private static final int TOOLBAR_Y = 28;
    private static final int TOOL_H = 18;
    private static final int SEARCH_X = 10;
    private static final int SEARCH_W = 84;
    private static final int RADIUS_LABEL_X = 99;
    private static final int RADIUS_BOX_X = 126;
    private static final int RADIUS_BOX_W = 42;
    private static final int SEL_ALL_X = 174;
    private static final int SEL_NONE_X = 204;
    private static final int SEL_BTN_W = 28;
    private static final int MODE_BTN_X = 236;
    private static final int MODE_BTN_W = 54;
    private static final int SCAN_BTN_X = 294;
    private static final int SCAN_BTN_W = 86;
    private static final int SHOP_BTN_X = 384;
    private static final int SHOP_BTN_W = 66;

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
            PlanRow row,
            @Nullable WarehouseCraftPlanner.TreeNode treeNode,
            int depth,
            boolean isLast,
            boolean[] ancestorLast) {
        boolean isTreeNode() {
            return treeNode != null;
        }

        int height() {
            return treeNode != null ? TREE_ROW_H : ROW_H;
        }
    }

    private record VisibleSlot(int index, DisplayEntry entry, int relY, int height) {}

    private static final int FOOTER_Y = 242;
    private static final int START_BTN_X = 304;
    private static final int START_BTN_W = 84;
    private static final int BACK_BTN_X = 394;
    private static final int BACK_BTN_W = 56;
    private static final int FOOTER_BTN_H = 22;

    private final Screen parentScreen;
    private final MaterialListBase materialList;
    private final EfCanvas.Palette pal = EfCanvas.palette(NewClickGui.settings().light());

    private final List<PlanRow> allRows = new ArrayList<>();
    private final List<PlanRow> filteredRows = new ArrayList<>();
    private final List<DisplayEntry> displayEntries = new ArrayList<>();
    private final Set<String> collapsedKeys = new HashSet<>();
    private final Map<PlanRow, EditBox> rowQtyBoxes = new LinkedHashMap<>();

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
    private int emptyShulkerCount = 0;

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
        this.panelY = Math.max(0, (this.height - PANEL_H) / 2);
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
        PlanSnapshot snap = FetchInventoryIndex.buildPlan(
                mc,
                mod.getWhitelist(),
                materialList,
                previewAnchor,
                previewRadius,
                mod.fetchShulkerBoxes.get(),
                mod.fetchAutoCraft.get());
        totalWhitelistInDim = snap.totalWhitelistInDim();
        inRadiusContainers = snap.inRadiusContainers();
        recordedInRadius = snap.recordedInRadius();
        unrecordedInRadius = snap.unrecordedInRadius();
        allRows.addAll(snap.rows());
        applyFilter();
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
        String q = query.trim().toLowerCase(Locale.ROOT);
        for (PlanRow row : allRows) {
            if (q.isEmpty()
                    || row.displayName.toLowerCase(Locale.ROOT).contains(q)
                    || row.cacheKey.toLowerCase(Locale.ROOT).contains(q)) {
                filteredRows.add(row);
            }
        }
        rebuildDisplayEntries();
    }

    private void rebuildDisplayEntries() {
        displayEntries.clear();
        for (PlanRow row : filteredRows) {
            displayEntries.add(new DisplayEntry(row, null, 0, true, new boolean[0]));
            if (hasTree(row) && !collapsedKeys.contains(row.cacheKey)) {
                appendTreeNodes(row, row.craftPlan.treeChildren(), 1, new boolean[0]);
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
            displayEntries.add(new DisplayEntry(owner, node, depth, isLast, ancestors));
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
            if (entry.isTreeNode() || entry.row().kind != PlanRowKind.DIRECT_FETCH) {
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
                "直取 %d · 可合成 %d · 缺料 %d · 空盒 %d", directCount, craftCount, missingCount, emptyShulkerCount);
        EfCanvas.text(ctx, topSummary, px + PANEL_W - 10 - EfCanvas.textWidth(topSummary), py + 10, pal.ink2());

        // 工具栏输入框与按钮
        EfCanvas.fill(ctx, px + SEARCH_X, py + TOOLBAR_Y, SEARCH_W, TOOL_H, 0xFF151518);
        EfCanvas.text(ctx, "半径", px + RADIUS_LABEL_X, py + TOOLBAR_Y + 5, pal.ink2());
        EfCanvas.fill(ctx, px + RADIUS_BOX_X, py + TOOLBAR_Y, RADIUS_BOX_W, TOOL_H, 0xFF151518);

        drawBtn(ctx, px + SEL_ALL_X, py + TOOLBAR_Y, SEL_BTN_W, TOOL_H, "全选", false);
        drawBtn(ctx, px + SEL_NONE_X, py + TOOLBAR_Y, SEL_BTN_W, TOOL_H, "不选", false);

        LitematicaHelperModule mod = LitematicaHelperModule.INSTANCE;
        boolean tpMode = mod != null && mod.fetchTravelMode.get() == FetchTravelMode.TELEPORT_THEN_BARITONE;
        drawBtn(ctx, px + MODE_BTN_X, py + TOOLBAR_Y, MODE_BTN_W, TOOL_H, tpMode ? "传送优先" : "寻路模式", tpMode);

        String scanLabel = unrecordedInRadius > 0 ? "扫描未记(" + unrecordedInRadius + ")" : "重新扫盒";
        drawBtn(ctx, px + SCAN_BTN_X, py + TOOLBAR_Y, SCAN_BTN_W, TOOL_H, scanLabel, unrecordedInRadius > 0);
        drawBtn(ctx, px + SHOP_BTN_X, py + TOOLBAR_Y, SHOP_BTN_W, TOOL_H, "商店补全", false);

        // 状态与锁定圆心提示条
        String statusText = buildStatusLine(mod);
        EfCanvas.text(ctx, trimToWidth(statusText, LIST_W), px + LIST_X, py + STATUS_Y + 2, pal.ink2());

        // 材料列表背景
        EfCanvas.fill(ctx, px + LIST_X, py + LIST_Y, LIST_W, LIST_H, pal.panel());
        if (filteredRows.isEmpty()) {
            String msg = totalWhitelistInDim == 0
                    ? "当前维度尚未添加白名单箱子：请用木棍选区后按快捷键或执行 /!!lh add"
                    : "没有匹配的缺失材料";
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
                    if (entry.isTreeNode()) {
                        paintTreeNode(ctx, px, py, slot, mouseX - px, mouseY - py);
                        continue;
                    }
                    PlanRow row = entry.row();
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
                        String sub = String.format("缺 %d · 背包已有 %d", row.shortage, row.availableInInv);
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
        String footerText = String.format("已选 %d 种 / 共 %d 个 | 命中白名单 %d/%d 容器",
                selTypes, selTotal, inRadiusContainers, totalWhitelistInDim);
        EfCanvas.text(ctx, footerText, px + LIST_X, py + FOOTER_Y + 6, pal.ink2());

        boolean busy = mod != null && mod.getFetchEngine().isRunning();
        boolean paused = mod != null && mod.getFetchEngine().isPausedFull();
        String startText = busy ? "停止任务" : (paused ? "继续收集" : "开始收集");
        drawBtn(ctx, px + START_BTN_X, py + FOOTER_Y, START_BTN_W, FOOTER_BTN_H, startText, true);
        drawBtn(ctx, px + BACK_BTN_X, py + FOOTER_Y, BACK_BTN_W, FOOTER_BTN_H, "返回", false);
    }

    private String buildStatusLine(@Nullable LitematicaHelperModule mod) {
        if (mod != null && mod.getFetchEngine().getLockedAnchorPos() != null) {
            Vec3 a = mod.getFetchEngine().getLockedAnchorPos();
            return String.format(
                    "已锁定起点 (%.0f, %.0f, %.0f) | 半径 %s | 已记 %d / 未记 %d | 状态: %s",
                    a.x,
                    a.y,
                    a.z,
                    MaterialFetchEngine.formatRadius(mod.getFetchEngine().getLockedRadius()),
                    recordedInRadius,
                    unrecordedInRadius,
                    mod.getFetchEngine().getMode());
        }
        Minecraft mc = Minecraft.getInstance();
        Vec3 p = mc.player == null ? Vec3.ZERO : mc.player.position();
        return String.format(
                "点击开始将锁定当前位置 (%.0f, %.0f, %.0f) 为圆心 | 半径 %s | 已记 %d / 未记 %d",
                p.x,
                p.y,
                p.z,
                MaterialFetchEngine.formatRadius(radiusValue),
                recordedInRadius,
                unrecordedInRadius);
    }

    private void drawBtn(VDrawContext ctx, int x, int y, int w, int h, String label, boolean accent) {
        int bg = accent ? pal.signal() : 0xFF2D2D35;
        int fg = accent ? pal.onSignal() : pal.ink();
        EfCanvas.cutFill(ctx, x, y, w, h, bg, 4, EfCanvas.Corner.BR);
        EfCanvas.text(ctx, label, x + (w - EfCanvas.textWidth(label)) / 2, y + (h - 8) / 2, fg);
    }

    private boolean click(EfWidget self, double mouseX, double mouseY, int button) {
        if (button != 0) {
            return false;
        }
        int rx = (int) Math.floor(mouseX) - panelX;
        int ry = (int) Math.floor(mouseY) - panelY;
        if (rx < 0 || rx >= PANEL_W || ry < 0 || ry >= PANEL_H) {
            return false;
        }
        if (inRect(rx, ry, SEL_ALL_X, TOOLBAR_Y, SEL_BTN_W, TOOL_H)) {
            for (PlanRow r : filteredRows) {
                if ((r.kind == PlanRowKind.DIRECT_FETCH || r.kind == PlanRowKind.CRAFT_FROM_WAREHOUSE)
                        && r.fetchAmount > 0) {
                    r.selected = true;
                }
            }
            return true;
        }
        if (inRect(rx, ry, SEL_NONE_X, TOOLBAR_Y, SEL_BTN_W, TOOL_H)) {
            for (PlanRow r : filteredRows) {
                r.selected = false;
            }
            return true;
        }
        if (inRect(rx, ry, MODE_BTN_X, TOOLBAR_Y, MODE_BTN_W, TOOL_H)) {
            LitematicaHelperModule mod = LitematicaHelperModule.INSTANCE;
            if (mod != null) {
                FetchTravelMode next = mod.fetchTravelMode.get() == FetchTravelMode.BARITONE
                        ? FetchTravelMode.TELEPORT_THEN_BARITONE
                        : FetchTravelMode.BARITONE;
                mod.fetchTravelMode.set(next);
            }
            return true;
        }
        if (inRect(rx, ry, SCAN_BTN_X, TOOLBAR_Y, SCAN_BTN_W, TOOL_H)) {
            LitematicaHelperModule mod = LitematicaHelperModule.INSTANCE;
            if (mod != null && mod.ensureEnabledWithHint()) {
                boolean includeAll = unrecordedInRadius == 0;
                if (mod.getFetchEngine().startScan(radiusValue, includeAll)) {
                    ClientUtils.setScreen(Minecraft.getInstance(), null);
                }
            }
            return true;
        }
        if (inRect(rx, ry, SHOP_BTN_X, TOOLBAR_Y, SHOP_BTN_W, TOOL_H)) {
            ClientUtils.setScreen(
                    Minecraft.getInstance(),
                    new LitematicaMaterialBuyScreen(this, this.materialList));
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
                                raw.cacheKey(), raw.sample(), raw.cacheKey(), raw.count()));
                    }
                    craftSteps.addAll(r.craftPlan.steps());
                } else if (r.kind == PlanRowKind.MISSING) {
                    hasMissing = true;
                }
            }
            if (mod.getFetchEngine().startFetch(requests, craftSteps, hasMissing, this.materialList, radiusValue)) {
                ClientUtils.setScreen(Minecraft.getInstance(), null);
            }
            return true;
        }
        if (inRect(rx, ry, BACK_BTN_X, FOOTER_Y, BACK_BTN_W, FOOTER_BTN_H)) {
            ClientUtils.setScreen(Minecraft.getInstance(), this.parentScreen);
            return true;
        }
        // 列表行勾选或展开/折叠合成树
        if (inRect(rx, ry, LIST_X, LIST_Y, LIST_W, LIST_H)) {
            for (VisibleSlot slot : computeVisibleSlots()) {
                if (ry < slot.relY() || ry >= slot.relY() + slot.height()) {
                    continue;
                }
                DisplayEntry entry = slot.entry();
                if (entry.isTreeNode()) {
                    return false;
                }
                PlanRow row = entry.row();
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
                    return true;
                }
                if (row.kind == PlanRowKind.CRAFT_FROM_WAREHOUSE) {
                    row.selected = !row.selected;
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
}
