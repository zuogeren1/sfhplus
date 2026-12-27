package me.zuogeren.slimefunhelperplus.module.malilib.ui;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import me.matl114.gui.GenericScreen;
import me.matl114.gui.presets.single.RegistryDisplays;
import me.matl114.utils.ItemStackUtils;
import me.matl114.utils.RegistryUtils;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.ui.EfCanvas;
import me.zuogeren.slimefunhelperplus.ui.EfWidget;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.jetbrains.annotations.Nullable;

/**
 * MaLiLib 文本列表快捷填充选择器：以网格形式展示「全部 / 物品（不含方块）/ 方块 / 生物」四分类注册表图标，
 * 支持中文/拼音/ID 实时筛选、单击多选、双击直接新增与回车确认。
 */
public class MalilibRegistryPickerScreen extends GenericScreen {
    public enum Category {
        ALL("sfhplus.malilib.picker.tab.all", "全部"),
        ITEM("sfhplus.malilib.picker.tab.item", "物品"),
        BLOCK("sfhplus.malilib.picker.tab.block", "方块"),
        ENTITY("sfhplus.malilib.picker.tab.entity", "生物");

        private final String translationKey;
        private final String fallback;

        Category(String translationKey, String fallback) {
            this.translationKey = translationKey;
            this.fallback = fallback;
        }

        public String label() {
            String translated = Component.translatable(translationKey).getString();
            return translationKey.equals(translated) ? fallback : translated;
        }
    }

    private record PickerEntry(String id, String displayName, ItemStack icon) {}

    private static final int VEIL = 0x88000000;
    private static final int HEADER_H = 26;
    private static final int TOOLBAR_H = 22;
    private static final int FOOTER_H = 30;
    private static final int TAB_W = 40;
    private static final int TAB_GAP = 3;
    private static final int CELL_SIZE = 28;
    private static final int CELL_GAP = 3;
    private static final int CELL_PITCH = CELL_SIZE + CELL_GAP;
    private static final int GRID_PAD_Y = 4;
    private static final long DOUBLE_CLICK_MS = 350L;

    private final String configTitle;
    private final Set<String> existingEntries;
    private final Consumer<List<String>> onConfirm;
    private final Runnable onCancel;

    private final Map<Category, List<PickerEntry>> catalogCache = new EnumMap<>(Category.class);
    private final List<PickerEntry> filtered = new ArrayList<>();
    private final Set<String> selectedIds = new LinkedHashSet<>();

    private Category activeCategory;
    private String query = "";
    private int scrollRow;
    private EditBox searchBox;

    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int listX;
    private int listY;
    private int listW;
    private int listH;
    private int gridCols;
    private int visibleRows;
    private int gridOriginX;

    private EfCanvas.Palette pal = EfCanvas.currentPalette();
    private String lastClickId;
    private long lastClickMs;
    private boolean completed;

    public MalilibRegistryPickerScreen(
            @Nullable String configTitle,
            Category defaultCategory,
            Set<String> existingEntries,
            Consumer<List<String>> onConfirm,
            Runnable onCancel) {
        super(Component.translatable("sfhplus.malilib.picker.title"), 448, 284);
        this.configTitle = configTitle == null ? "" : configTitle;
        this.activeCategory = defaultCategory != null ? defaultCategory : Category.ALL;
        this.existingEntries = existingEntries != null ? existingEntries : Set.of();
        this.onConfirm = onConfirm;
        this.onCancel = onCancel;
    }

    /** 根据 MaLiLib 配置名与标题自动推断默认标签页；类型不明确时默认落在「全部」。 */
    public static Category inferCategory(
            @Nullable String configName, @Nullable String translatedName, @Nullable String dialogTitle) {
        String combined = ((configName == null ? "" : configName)
                        + " "
                        + (translatedName == null ? "" : translatedName)
                        + " "
                        + (dialogTitle == null ? "" : dialogTitle))
                .toLowerCase(Locale.ROOT);
        if (containsAny(combined, "entity", "mob", "creature", "animal", "monster", "生物", "实体", "怪物", "动物")) {
            return Category.ENTITY;
        }
        if (containsAny(combined, "block", "ore", "slab", "stair", "wall", "方块", "矿")) {
            return Category.BLOCK;
        }
        if (containsAny(combined, "item", "tool", "weapon", "armor", "food", "potion", "物品", "工具", "武器", "食物", "装备")) {
            return Category.ITEM;
        }
        return Category.ALL;
    }

    private static boolean containsAny(String text, String... keywords) {
        for (String kw : keywords) {
            if (text.contains(kw)) {
                return true;
            }
        }
        return false;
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
        this.pal = EfCanvas.currentPalette();
        this.x = 0;
        this.y = 0;
        this.panelW = Math.min(448, Math.max(320, this.width - 24));
        this.panelH = Math.min(284, Math.max(190, this.height - 28));
        this.panelX = Math.max(0, (this.width - this.panelW) / 2);
        this.panelY = Math.max(0, (this.height - this.panelH) / 2);
        this.listX = this.panelX + 8;
        this.listY = this.panelY + HEADER_H + TOOLBAR_H + 8;
        this.listW = this.panelW - 16;
        this.listH = Math.max(CELL_SIZE + GRID_PAD_Y * 2, this.panelH - (HEADER_H + TOOLBAR_H + 8) - FOOTER_H - 6);

        int gridContentW = Math.max(CELL_SIZE, this.listW - 14);
        this.gridCols = Math.max(1, (gridContentW + CELL_GAP) / CELL_PITCH);
        int usedGridW = this.gridCols * CELL_SIZE + (this.gridCols - 1) * CELL_GAP;
        this.gridOriginX = this.listX + Math.max(4, ((this.listW - 8) - usedGridW) / 2);
        this.visibleRows = Math.max(1, (this.listH - GRID_PAD_Y * 2 + CELL_GAP) / CELL_PITCH);
        rebuildFiltered();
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
        int searchX = searchBoxX();
        int searchY = toolbarY();
        int searchW = searchBoxWidth();
        this.searchBox = HostControls.submitEditBox(
                searchX + 4,
                searchY + 5,
                Math.max(40, searchW - 22),
                64,
                this::onEnterSubmit);
        this.searchBox.setHint(Component.translatable("sfhplus.malilib.picker.search_hint"));
        this.searchBox.setTextColor(pal.ink());
        HostControls.setValueQuietly(this.searchBox, this.query, this::onSearchChanged);
        this.addRenderableWidget(this.searchBox);
        this.setInitialFocus(this.searchBox);
        this.setFocused(this.searchBox);
        this.searchBox.setFocused(true);
    }

    @Override
    public void onClose() {
        if (this.completed) {
            return;
        }
        this.completed = true;
        if (this.onCancel != null) {
            this.onCancel.run();
        }
    }

    private void confirmSelection() {
        if (this.completed || this.selectedIds.isEmpty()) {
            return;
        }
        this.completed = true;
        if (this.onConfirm != null) {
            this.onConfirm.accept(new ArrayList<>(this.selectedIds));
        }
    }

    private void onSearchChanged(String text) {
        this.query = text == null ? "" : text;
        this.scrollRow = 0;
        rebuildFiltered();
    }

    private void switchCategory(Category category) {
        if (category == null || category == this.activeCategory) {
            return;
        }
        this.activeCategory = category;
        this.scrollRow = 0;
        this.lastClickId = null;
        rebuildFiltered();
        if (this.searchBox != null) {
            this.setFocused(this.searchBox);
            this.searchBox.setFocused(true);
        }
    }

    private void rebuildFiltered() {
        List<PickerEntry> source = entriesFor(this.activeCategory);
        this.filtered.clear();
        String trimmed = this.query == null ? "" : this.query.trim();
        if (trimmed.isEmpty()) {
            this.filtered.addAll(source);
        } else {
            for (PickerEntry entry : source) {
                if (HostControls.nameMatch(entry.displayName(), trimmed)
                        || HostControls.nameMatch(entry.id(), trimmed)) {
                    this.filtered.add(entry);
                }
            }
        }
        clampScroll();
    }

    private List<PickerEntry> entriesFor(Category category) {
        return catalogCache.computeIfAbsent(category, this::buildCatalog);
    }

    private List<PickerEntry> buildCatalog(Category category) {
        if (category == Category.ALL) {
            List<PickerEntry> merged = new ArrayList<>();
            Set<String> seen = new LinkedHashSet<>();
            for (Category sub : new Category[] {Category.ITEM, Category.BLOCK, Category.ENTITY}) {
                for (PickerEntry entry : entriesFor(sub)) {
                    if (seen.add(entry.id())) {
                        merged.add(entry);
                    }
                }
            }
            return merged;
        }
        boolean bound = ItemStackUtils.itemComponentsBound();
        List<PickerEntry> list = new ArrayList<>();
        switch (category) {
            case ITEM -> {
                Registry<Item> reg = BuiltInRegistries.ITEM;
                for (Item item : reg) {
                    Identifier key = reg.getKey(item);
                    // 物品页排除已在方块注册表中的方块物品（保留红石粉/线/胡萝卜等独立物品 ID）
                    if (key == null || item == Items.AIR || BuiltInRegistries.BLOCK.containsKey(key)) {
                        continue;
                    }
                    String name = RegistryDisplays.getDisplay(reg, item).getString();
                    ItemStack icon = bound ? new ItemStack(item) : ItemStack.EMPTY;
                    list.add(new PickerEntry(key.toString(), name, icon));
                }
            }
            case BLOCK -> {
                Registry<Block> reg = BuiltInRegistries.BLOCK;
                for (Block block : reg) {
                    Identifier key = reg.getKey(block);
                    if (key == null) {
                        continue;
                    }
                    String name = RegistryDisplays.getDisplay(reg, block).getString();
                    ItemStack icon = bound ? blockIcon(block) : ItemStack.EMPTY;
                    list.add(new PickerEntry(key.toString(), name, icon));
                }
            }
            case ENTITY -> {
                Registry<EntityType<?>> reg = BuiltInRegistries.ENTITY_TYPE;
                for (EntityType<?> type : reg) {
                    Identifier key = reg.getKey(type);
                    if (key == null) {
                        continue;
                    }
                    String name = RegistryDisplays.getDisplay(reg, type).getString();
                    ItemStack icon = bound ? entityIcon(type, key) : ItemStack.EMPTY;
                    list.add(new PickerEntry(key.toString(), name, icon));
                }
            }
            case ALL -> {}
        }
        return list;
    }

    private static ItemStack blockIcon(Block block) {
        Item asItem = block.asItem();
        if (asItem != Items.AIR) {
            return new ItemStack(asItem);
        }
        if (block == Blocks.WATER) {
            return new ItemStack(Items.WATER_BUCKET);
        }
        if (block == Blocks.LAVA) {
            return new ItemStack(Items.LAVA_BUCKET);
        }
        if (block == Blocks.FIRE || block == Blocks.SOUL_FIRE) {
            return new ItemStack(Items.FLINT_AND_STEEL);
        }
        return new ItemStack(Items.BARRIER);
    }

    private static ItemStack entityIcon(EntityType<?> type, Identifier key) {
        Item egg = RegistryUtils.entityToSpawnEgg(type);
        if (egg != null) {
            return new ItemStack(egg);
        }
        if (BuiltInRegistries.ITEM.containsKey(key)) {
            Item direct = BuiltInRegistries.ITEM.getValue(key);
            if (direct != null && direct != Items.AIR) {
                return new ItemStack(direct);
            }
        }
        return switch (key.getPath()) {
            case "player" -> new ItemStack(Items.PLAYER_HEAD);
            case "eye_of_ender" -> new ItemStack(Items.ENDER_EYE);
            case "experience_orb" -> new ItemStack(Items.EXPERIENCE_BOTTLE);
            case "fishing_bobber" -> new ItemStack(Items.FISHING_ROD);
            case "fireball", "small_fireball" -> new ItemStack(Items.FIRE_CHARGE);
            case "potion" -> new ItemStack(Items.SPLASH_POTION);
            case "falling_block" -> new ItemStack(Items.SAND);
            case "lightning_bolt" -> new ItemStack(Items.TRIDENT);
            default -> new ItemStack(Items.PIG_SPAWN_EGG);
        };
    }

    // ==================== 几何计算（绘制与点击共用） ====================

    private int toolbarY() {
        return this.panelY + HEADER_H + 4;
    }

    private int tabX(int index) {
        return this.panelX + 8 + index * (TAB_W + TAB_GAP);
    }

    private int searchBoxX() {
        return tabX(Category.values().length) + 4;
    }

    private int searchBoxWidth() {
        return Math.max(72, this.panelX + this.panelW - 8 - searchBoxX());
    }

    private int clearSearchX() {
        return searchBoxX() + searchBoxWidth() - 16;
    }

    private int footerY() {
        return this.panelY + this.panelH - FOOTER_H;
    }

    private int cancelBtnW() {
        return 54;
    }

    private int cancelBtnX() {
        return this.panelX + this.panelW - 8 - cancelBtnW();
    }

    private int confirmBtnW() {
        return 82;
    }

    private int confirmBtnX() {
        return cancelBtnX() - 6 - confirmBtnW();
    }

    private int footerBtnY() {
        return footerY() + 6;
    }

    private int footerBtnH() {
        return 18;
    }

    private int clearSelectedBtnX() {
        String countText = "已选 " + selectedIds.size() + " 项";
        return this.panelX + 10 + EfCanvas.textWidth(countText) + 8;
    }

    private int clearSelectedBtnW() {
        return 38;
    }

    private int totalGridRows() {
        if (this.filtered.isEmpty() || this.gridCols <= 0) {
            return 0;
        }
        return (this.filtered.size() + this.gridCols - 1) / this.gridCols;
    }

    private int maxScrollRow() {
        return Math.max(0, totalGridRows() - this.visibleRows);
    }

    private void clampScroll() {
        int max = maxScrollRow();
        if (this.scrollRow > max) {
            this.scrollRow = max;
        }
        if (this.scrollRow < 0) {
            this.scrollRow = 0;
        }
    }

    private int cellX(int col) {
        return this.gridOriginX + col * CELL_PITCH;
    }

    private int cellY(int visibleRow) {
        return this.listY + GRID_PAD_Y + visibleRow * CELL_PITCH;
    }

    @Nullable
    private PickerEntry entryAt(int mouseX, int mouseY) {
        if (!EfCanvas.inside(mouseX, mouseY, listX, listY, listW - 8, listH)) {
            return null;
        }
        int relX = mouseX - this.gridOriginX;
        int relY = mouseY - (this.listY + GRID_PAD_Y);
        if (relX < 0 || relY < 0) {
            return null;
        }
        int col = relX / CELL_PITCH;
        int row = relY / CELL_PITCH;
        if (col < 0 || col >= this.gridCols || row < 0 || row >= this.visibleRows) {
            return null;
        }
        if ((relX % CELL_PITCH) >= CELL_SIZE || (relY % CELL_PITCH) >= CELL_SIZE) {
            return null;
        }
        int idx = (this.scrollRow + row) * this.gridCols + col;
        if (idx < 0 || idx >= this.filtered.size()) {
            return null;
        }
        return this.filtered.get(idx);
    }

    // ==================== 绘制 ====================

    private void paint(EfWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        this.pal = EfCanvas.currentPalette();
        EfCanvas.fill(ctx, 0, 0, this.width, this.height, VEIL);

        // 主面板与顶栏
        EfCanvas.fill(ctx, panelX, panelY, panelW, panelH, pal.paper());
        EfCanvas.fill(ctx, panelX, panelY, panelW, HEADER_H, pal.barBg());
        int seg = panelW / 3;
        EfCanvas.fill(ctx, panelX, panelY, seg, 2, pal.triA());
        EfCanvas.fill(ctx, panelX + seg, panelY, seg, 2, pal.signal());
        EfCanvas.fill(ctx, panelX + seg * 2, panelY, panelW - seg * 2, 2, pal.triC());
        EfCanvas.fill(ctx, panelX, panelY + HEADER_H - 1, panelW, 1, pal.barRule());

        // 外边框
        EfCanvas.fill(ctx, panelX, panelY, panelW, 1, pal.rule());
        EfCanvas.fill(ctx, panelX, panelY + panelH - 1, panelW, 1, pal.rule());
        EfCanvas.fill(ctx, panelX, panelY, 1, panelH, pal.rule());
        EfCanvas.fill(ctx, panelX + panelW - 1, panelY, 1, panelH, pal.rule());

        // 标题与命中统计
        String statsText = activeCategory.label() + " " + filtered.size() + " / " + entriesFor(activeCategory).size();
        int statsW = EfCanvas.textWidth(statsText);
        String titleBase = Component.translatable("sfhplus.malilib.picker.title").getString();
        String fullTitle = configTitle.isEmpty() ? titleBase : titleBase + " · " + configTitle;
        int maxTitleW = Math.max(60, panelW - statsW - 28);
        EfCanvas.text(ctx, EfCanvas.ellipsis(fullTitle, maxTitleW), panelX + 10, panelY + 9, pal.barInk());
        EfCanvas.text(ctx, statsText, panelX + panelW - 10 - statsW, panelY + 9, pal.barInk2());

        // 分类标签与搜索框底座
        int ty = toolbarY();
        Category[] cats = Category.values();
        for (int i = 0; i < cats.length; i++) {
            Category cat = cats[i];
            int bx = tabX(i);
            boolean active = cat == this.activeCategory;
            boolean hovered = EfCanvas.inside(mouseX, mouseY, bx, ty, TAB_W, 18);
            int bg = active ? pal.signal() : (hovered ? pal.tagBg() : pal.chip());
            int fg = active ? pal.onSignal() : pal.ink();
            EfCanvas.cutFill(ctx, bx, ty, TAB_W, 18, bg, EfCanvas.CUT);
            String lbl = cat.label();
            EfCanvas.text(ctx, lbl, bx + (TAB_W - EfCanvas.textWidth(lbl)) / 2, ty + 5, fg);
        }

        int sx = searchBoxX();
        int sw = searchBoxWidth();
        EfCanvas.fill(ctx, sx, ty, sw, 18, pal.panel());
        EfCanvas.fill(ctx, sx, ty + 17, sw, 1, searchBox != null && searchBox.isFocused() ? pal.signal() : pal.rule());
        if (!query.isEmpty()) {
            int cx = clearSearchX();
            boolean clearHover = EfCanvas.inside(mouseX, mouseY, cx, ty + 1, 15, 16);
            EfCanvas.text(ctx, "×", cx + 4, ty + 5, clearHover ? pal.signal() : pal.ink2());
        }

        // 网格容器背景
        EfCanvas.fill(ctx, listX, listY, listW, listH, pal.panel());
        EfCanvas.fill(ctx, listX, listY, listW, 1, pal.rule());
        EfCanvas.fill(ctx, listX, listY + listH - 1, listW, 1, pal.rule());

        int totalRows = totalGridRows();
        boolean hasScrollbar = totalRows > visibleRows;
        PickerEntry hoveredEntry = null;

        if (filtered.isEmpty()) {
            String empty = Component.translatable("sfhplus.malilib.picker.empty").getString();
            EfCanvas.text(
                    ctx,
                    empty,
                    listX + (listW - EfCanvas.textWidth(empty)) / 2,
                    listY + Math.max(8, (listH - EfCanvas.lineH()) / 2),
                    pal.ink2());
        } else {
            int startIdx = this.scrollRow * this.gridCols;
            int maxVisibleCount = this.visibleRows * this.gridCols;
            int endIdx = Math.min(this.filtered.size(), startIdx + maxVisibleCount);
            for (int idx = startIdx; idx < endIdx; idx++) {
                int rel = idx - startIdx;
                int row = rel / this.gridCols;
                int col = rel % this.gridCols;
                int cx = cellX(col);
                int cy = cellY(row);
                PickerEntry entry = this.filtered.get(idx);
                boolean already = this.existingEntries.contains(entry.id());
                boolean selected = this.selectedIds.contains(entry.id());
                boolean hovered = EfCanvas.inside(mouseX, mouseY, cx, cy, CELL_SIZE, CELL_SIZE);
                if (hovered) {
                    hoveredEntry = entry;
                }

                // 格子底色与边框
                int bg;
                int border;
                if (selected) {
                    bg = EfCanvas.mix(pal.panel(), pal.signal(), 0.24F);
                    border = pal.signal();
                } else if (already) {
                    bg = EfCanvas.mix(pal.panel(), pal.paper(), 0.55F);
                    border = pal.rule();
                } else if (hovered) {
                    bg = pal.tagBg();
                    border = pal.signal();
                } else {
                    bg = pal.chip();
                    border = pal.rule();
                }

                EfCanvas.fill(ctx, cx, cy, CELL_SIZE, CELL_SIZE, bg);
                EfCanvas.fill(ctx, cx, cy, CELL_SIZE, 1, border);
                EfCanvas.fill(ctx, cx, cy + CELL_SIZE - 1, CELL_SIZE, 1, border);
                EfCanvas.fill(ctx, cx, cy, 1, CELL_SIZE, border);
                EfCanvas.fill(ctx, cx + CELL_SIZE - 1, cy, 1, CELL_SIZE, border);
                if (selected) {
                    // 选中态加粗底缘信号条，一眼区分
                    EfCanvas.fill(ctx, cx + 1, cy + CELL_SIZE - 2, CELL_SIZE - 2, 1, pal.signal());
                }

                // 16x16 居中图标
                if (!entry.icon().isEmpty()) {
                    ctx.drawItem(entry.icon(), cx + (CELL_SIZE - 16) / 2, cy + (CELL_SIZE - 16) / 2, 0, 0);
                }

                // 右上角状态角标
                if (selected) {
                    EfCanvas.fill(ctx, cx + CELL_SIZE - 6, cy + 1, 5, 5, pal.signal());
                } else if (already) {
                    EfCanvas.fill(ctx, cx + CELL_SIZE - 6, cy + 1, 5, 5, pal.ink2());
                }
            }
        }

        // 滚动条
        if (hasScrollbar) {
            EfCanvas.scrollbar(
                    ctx,
                    listX + listW - 4,
                    listY + 2,
                    listH - 4,
                    scrollRow,
                    totalRows,
                    visibleRows,
                    pal.rule(),
                    pal.signal());
        }

        // 底栏
        int fy = footerY();
        EfCanvas.fill(ctx, panelX + 1, fy, panelW - 2, 1, pal.rule());
        if (selectedIds.isEmpty()) {
            String hint = Component.translatable("sfhplus.malilib.picker.hint").getString();
            EfCanvas.text(ctx, hint, panelX + 10, fy + 11, pal.ink2());
        } else {
            String countText = "已选 " + selectedIds.size() + " 项";
            EfCanvas.text(ctx, countText, panelX + 10, fy + 11, pal.ink());
            int clrX = clearSelectedBtnX();
            int clrW = clearSelectedBtnW();
            int btnY = footerBtnY();
            boolean clrHover = EfCanvas.inside(mouseX, mouseY, clrX, btnY, clrW, footerBtnH());
            EfCanvas.cutFill(ctx, clrX, btnY, clrW, footerBtnH(), clrHover ? pal.tagBg() : pal.chip(), 2);
            EfCanvas.text(ctx, "清空", clrX + (clrW - EfCanvas.textWidth("清空")) / 2, btnY + 5, pal.ink2());
        }

        int btnY = footerBtnY();
        int btnH = footerBtnH();
        int okX = confirmBtnX();
        int okW = confirmBtnW();
        boolean canConfirm = !selectedIds.isEmpty();
        boolean okHover = canConfirm && EfCanvas.inside(mouseX, mouseY, okX, btnY, okW, btnH);
        int okBg = canConfirm
                ? (okHover ? EfCanvas.mix(pal.signal(), 0xFFFFFFFF, 0.15F) : pal.signal())
                : pal.chip();
        int okFg = canConfirm ? pal.onSignal() : pal.ink2();
        EfCanvas.cutFill(ctx, okX, btnY, okW, btnH, okBg, EfCanvas.CUT);
        String okLabel = canConfirm ? "新增 (" + selectedIds.size() + ")" : "新增";
        EfCanvas.text(ctx, okLabel, okX + (okW - EfCanvas.textWidth(okLabel)) / 2, btnY + 5, okFg);

        int backX = cancelBtnX();
        int backW = cancelBtnW();
        boolean backHover = EfCanvas.inside(mouseX, mouseY, backX, btnY, backW, btnH);
        EfCanvas.cutFill(ctx, backX, btnY, backW, btnH, backHover ? pal.tagBg() : pal.chip(), EfCanvas.CUT);
        String backLabel = Component.translatable("sfhplus.malilib.picker.cancel").getString();
        EfCanvas.text(ctx, backLabel, backX + (backW - EfCanvas.textWidth(backLabel)) / 2, btnY + 5, pal.ink());

        // 悬停提示
        if (hoveredEntry != null) {
            boolean already = existingEntries.contains(hoveredEntry.id());
            boolean selected = selectedIds.contains(hoveredEntry.id());
            String statusHint = already
                    ? "已在当前列表中"
                    : (selected ? "已勾选 · 再次单击取消 · 双击立即新增" : "单击勾选多选 · 双击直接新增");
            List<String> tip = List.of(hoveredEntry.displayName(), hoveredEntry.id(), statusHint);
            EfCanvas.tooltip(ctx, pal, tip, mouseX, mouseY, this.width, this.height);
        }
    }

    // ==================== 交互 ====================

    private boolean click(EfWidget self, double mouseX, double mouseY, int button) {
        if (button != 0) {
            return false;
        }
        int mx = (int) mouseX;
        int my = (int) mouseY;

        // 分类标签
        int ty = toolbarY();
        Category[] cats = Category.values();
        for (int i = 0; i < cats.length; i++) {
            if (EfCanvas.inside(mx, my, tabX(i), ty, TAB_W, 18)) {
                switchCategory(cats[i]);
                return true;
            }
        }

        // 清空搜索按钮
        if (!query.isEmpty() && EfCanvas.inside(mx, my, clearSearchX(), ty + 1, 15, 16)) {
            if (this.searchBox != null) {
                HostControls.setValueQuietly(this.searchBox, "", this::onSearchChanged);
                this.setFocused(this.searchBox);
                this.searchBox.setFocused(true);
            }
            onSearchChanged("");
            return true;
        }

        // 滚动条点击跳转
        int totalRows = totalGridRows();
        if (totalRows > visibleRows && EfCanvas.inside(mx, my, listX + listW - 8, listY, 8, listH)) {
            double ratio = Math.max(0.0D, Math.min(1.0D, (my - listY) / (double) Math.max(1, listH)));
            this.scrollRow = (int) Math.round(ratio * maxScrollRow());
            clampScroll();
            return true;
        }

        // 网格格子点击（单击多选 / 双击直接新增）
        PickerEntry hit = entryAt(mx, my);
        if (hit != null) {
            if (existingEntries.contains(hit.id())) {
                return true;
            }
            long now = System.currentTimeMillis();
            boolean isDoubleClick = hit.id().equals(this.lastClickId)
                    && (now - this.lastClickMs) <= DOUBLE_CLICK_MS;
            this.lastClickId = hit.id();
            this.lastClickMs = now;
            if (isDoubleClick) {
                this.selectedIds.add(hit.id());
                confirmSelection();
                return true;
            }
            if (!this.selectedIds.remove(hit.id())) {
                this.selectedIds.add(hit.id());
            }
            return true;
        }

        // 底栏按钮
        int btnY = footerBtnY();
        int btnH = footerBtnH();
        if (!selectedIds.isEmpty()
                && EfCanvas.inside(mx, my, clearSelectedBtnX(), btnY, clearSelectedBtnW(), btnH)) {
            this.selectedIds.clear();
            return true;
        }
        if (!selectedIds.isEmpty() && EfCanvas.inside(mx, my, confirmBtnX(), btnY, confirmBtnW(), btnH)) {
            confirmSelection();
            return true;
        }
        if (EfCanvas.inside(mx, my, cancelBtnX(), btnY, cancelBtnW(), btnH)) {
            onClose();
            return true;
        }
        return false;
    }

    private boolean wheel(EfWidget self, double mouseX, double mouseY, double amount) {
        if (!EfCanvas.inside((int) mouseX, (int) mouseY, listX, listY, listW, listH)) {
            return false;
        }
        int step = amount > 0 ? -1 : 1;
        this.scrollRow += step;
        clampScroll();
        return true;
    }

    private void onEnterSubmit() {
        if (!this.selectedIds.isEmpty()) {
            confirmSelection();
            return;
        }
        PickerEntry onlySelectable = findSingleSelectableMatch();
        if (onlySelectable != null) {
            this.selectedIds.add(onlySelectable.id());
            confirmSelection();
        }
    }

    @Nullable
    private PickerEntry findSingleSelectableMatch() {
        PickerEntry found = null;
        for (PickerEntry entry : this.filtered) {
            if (existingEntries.contains(entry.id())) {
                continue;
            }
            if (found != null) {
                return null;
            }
            found = entry;
        }
        return found;
    }
}
