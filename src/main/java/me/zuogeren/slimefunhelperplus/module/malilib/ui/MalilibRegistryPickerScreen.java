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
import me.matl114.utils.ItemStackUtils;
import me.matl114.utils.RegistryUtils;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.ui.UiWidget;
import me.zuogeren.slimefunhelperplus.ui.SlateUi;
import me.zuogeren.slimefunhelperplus.ui.SmoothScroll;
import me.zuogeren.slimefunhelperplus.util.hud.HudCanvas;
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
    private final SmoothScroll scrollPx = new SmoothScroll();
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
    private int gridOriginX;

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
        rebuildFiltered();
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
        this.searchBox.setTextColor(SlateUi.INK);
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
        this.scrollPx.reset();
        rebuildFiltered();
    }

    private void switchCategory(Category category) {
        if (category == null || category == this.activeCategory) {
            return;
        }
        this.activeCategory = category;
        this.scrollPx.reset();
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
                    String name = HostControls.registryDisplay(reg, item).getString();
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
                    String name = HostControls.registryDisplay(reg, block).getString();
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
                    String name = HostControls.registryDisplay(reg, type).getString();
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
        return this.panelX + 10 + SlateUi.textWidth(countText) + 8;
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

    private int totalGridHeight() {
        int rows = totalGridRows();
        if (rows <= 0) {
            return 0;
        }
        return rows * CELL_PITCH - CELL_GAP + GRID_PAD_Y * 2;
    }

    private int maxScrollPx() {
        return Math.max(0, totalGridHeight() - this.listH);
    }

    private void clampScroll() {
        this.scrollPx.clamp(maxScrollPx());
    }

    private int cellX(int col) {
        return this.gridOriginX + col * CELL_PITCH;
    }

    private int cellY(int gridRow, int scrollOffsetPx) {
        return this.listY + GRID_PAD_Y + gridRow * CELL_PITCH - scrollOffsetPx;
    }

    @Nullable
    private PickerEntry entryAt(int mouseX, int mouseY) {
        if (!SlateUi.inside(mouseX, mouseY, listX + 1, listY + 1, listW - 9, listH - 2)) {
            return null;
        }
        int relX = mouseX - this.gridOriginX;
        int relY = mouseY - (this.listY + GRID_PAD_Y) + this.scrollPx.intValue();
        if (relX < 0 || relY < 0) {
            return null;
        }
        int col = relX / CELL_PITCH;
        int row = relY / CELL_PITCH;
        if (col < 0 || col >= this.gridCols || row < 0 || row >= totalGridRows()) {
            return null;
        }
        if ((relX % CELL_PITCH) >= CELL_SIZE || (relY % CELL_PITCH) >= CELL_SIZE) {
            return null;
        }
        int idx = row * this.gridCols + col;
        if (idx < 0 || idx >= this.filtered.size()) {
            return null;
        }
        return this.filtered.get(idx);
    }

    // ==================== 绘制 ====================

    private void paint(UiWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        SlateUi.backdrop(ctx, this.width, this.height, VEIL);

        // 主面板与顶栏
        SlateUi.window(ctx, panelX, panelY, panelW, panelH);
        SlateUi.headerBar(ctx, panelX, panelY, panelW, HEADER_H);

        // 标题与命中统计
        String statsText = activeCategory.label() + " " + filtered.size() + " / " + entriesFor(activeCategory).size();
        int statsW = SlateUi.textWidth(statsText);
        String titleBase = Component.translatable("sfhplus.malilib.picker.title").getString();
        String fullTitle = configTitle.isEmpty() ? titleBase : titleBase + " · " + configTitle;
        int maxTitleW = Math.max(60, panelW - statsW - 36);
        SlateUi.headerTitle(ctx, panelX, panelY, HEADER_H, fullTitle, maxTitleW, SlateUi.ACCENT);
        SlateUi.textRight(ctx, statsText, panelX + panelW - 10, panelY + (HEADER_H - SlateUi.lineH()) / 2, SlateUi.INK2);

        // 分类标签与搜索框底座
        int ty = toolbarY();
        Category[] cats = Category.values();
        for (int i = 0; i < cats.length; i++) {
            Category cat = cats[i];
            int bx = tabX(i);
            boolean active = cat == this.activeCategory;
            boolean hovered = SlateUi.inside(mouseX, mouseY, bx, ty, TAB_W, 18);
            SlateUi.tab(ctx, bx, ty, TAB_W, 18, cat.label(), active, hovered);
        }

        int sx = searchBoxX();
        int sw = searchBoxWidth();
        SlateUi.searchBox(ctx, sx, ty, sw, 18, searchBox != null && searchBox.isFocused(),
                SlateUi.inside(mouseX, mouseY, sx, ty, sw, 18));
        if (!query.isEmpty()) {
            int cx = clearSearchX();
            boolean clearHover = SlateUi.inside(mouseX, mouseY, cx, ty + 1, 15, 16);
            SlateUi.text(ctx, "×", cx + 4, ty + 5, clearHover ? SlateUi.INK : SlateUi.INK2);
        }

        // 网格容器卡片
        SlateUi.card(ctx, listX, listY, listW, listH);

        int totalH = totalGridHeight();
        int maxPx = maxScrollPx();
        this.scrollPx.update(maxPx, true);
        int offsetPx = this.scrollPx.intValue();
        boolean hasScrollbar = maxPx > 0;
        PickerEntry hoveredEntry = null;

        if (filtered.isEmpty()) {
            String empty = Component.translatable("sfhplus.malilib.picker.empty").getString();
            SlateUi.textCenter(
                    ctx,
                    empty,
                    listX + listW / 2,
                    listY + Math.max(8, (listH - SlateUi.lineH()) / 2),
                    SlateUi.INK2);
        } else {
            boolean mouseInList = SlateUi.inside(mouseX, mouseY, listX + 1, listY + 1, listW - 9, listH - 2);
            int totalRows = totalGridRows();
            int firstRow = Math.max(0, (offsetPx - GRID_PAD_Y) / CELL_PITCH);
            ctx.enableScissor(listX + 1, listY + 1, listX + listW - 1, listY + listH - 1);
            try {
                // 第一遍：单批绘制可见格子的底板、边框与状态圆点，避免逐格建批拆分
                try (HudCanvas hud = HudCanvas.of(ctx)) {
                    for (int row = firstRow; row < totalRows; row++) {
                        int cy = cellY(row, offsetPx);
                        if (cy >= listY + listH) {
                            break;
                        }
                        if (cy + CELL_SIZE <= listY) {
                            continue;
                        }
                        for (int col = 0; col < this.gridCols; col++) {
                            int idx = row * this.gridCols + col;
                            if (idx >= this.filtered.size()) {
                                break;
                            }
                            int cx = cellX(col);
                            PickerEntry entry = this.filtered.get(idx);
                            boolean already = this.existingEntries.contains(entry.id());
                            boolean selected = this.selectedIds.contains(entry.id());
                            boolean hovered = mouseInList && SlateUi.inside(mouseX, mouseY, cx, cy, CELL_SIZE, CELL_SIZE);
                            if (hovered) {
                                hoveredEntry = entry;
                            }

                            int bg;
                            int border;
                            if (selected) {
                                bg = SlateUi.ROW_SELECTED;
                                border = SlateUi.ACCENT;
                            } else if (already) {
                                bg = SlateUi.OK_SOFT;
                                border = SlateUi.OK_BORDER;
                            } else if (hovered) {
                                bg = SlateUi.ROW_HOVER;
                                border = SlateUi.BORDER_STRONG;
                            } else {
                                bg = SlateUi.FIELD_BG;
                                border = SlateUi.BORDER;
                            }

                            hud.fillRoundedRect(cx, cy, CELL_SIZE, CELL_SIZE, SlateUi.BTN_R, bg);
                            hud.strokeRoundedRect(cx, cy, CELL_SIZE, CELL_SIZE, SlateUi.BTN_R, selected ? 1.3F : 1.0F, border);
                            if (selected) {
                                hud.fillCircle(cx + CELL_SIZE - 4.5F, cy + 4.5F, 2.3F, SlateUi.ACCENT);
                            } else if (already) {
                                hud.fillCircle(cx + CELL_SIZE - 4.5F, cy + 4.5F, 2.2F, SlateUi.OK);
                            }
                        }
                    }
                }

                // 第二遍：底板批次 flush 后集中绘制 16x16 居中图标，保持画家顺序
                for (int row = firstRow; row < totalRows; row++) {
                    int cy = cellY(row, offsetPx);
                    if (cy >= listY + listH) {
                        break;
                    }
                    if (cy + CELL_SIZE <= listY) {
                        continue;
                    }
                    for (int col = 0; col < this.gridCols; col++) {
                        int idx = row * this.gridCols + col;
                        if (idx >= this.filtered.size()) {
                            break;
                        }
                        PickerEntry entry = this.filtered.get(idx);
                        if (!entry.icon().isEmpty()) {
                            int cx = cellX(col);
                            ctx.drawItem(entry.icon(), cx + (CELL_SIZE - 16) / 2, cy + (CELL_SIZE - 16) / 2, 0, 0);
                        }
                    }
                }
            } finally {
                ctx.disableScissor();
            }
        }

        // 滚动条
        if (hasScrollbar) {
            SlateUi.scrollbar(ctx, listX + listW - 5, listY + 4, listH - 8, offsetPx, totalH, listH);
        }

        // 底栏
        int fy = footerY();
        SlateUi.divider(ctx, panelX + 1, fy, panelW - 2);
        int btnY = footerBtnY();
        int btnH = footerBtnH();
        if (selectedIds.isEmpty()) {
            String hint = Component.translatable("sfhplus.malilib.picker.hint").getString();
            SlateUi.text(ctx, hint, panelX + 10, fy + 11, SlateUi.INK2);
        } else {
            String countText = "已选 " + selectedIds.size() + " 项";
            SlateUi.text(ctx, countText, panelX + 10, fy + 11, SlateUi.INK);
            int clrX = clearSelectedBtnX();
            int clrW = clearSelectedBtnW();
            boolean clrHover = SlateUi.inside(mouseX, mouseY, clrX, btnY, clrW, btnH);
            SlateUi.button(ctx, clrX, btnY, clrW, btnH, "清空", SlateUi.Tone.SUBTLE, clrHover, true);
        }

        int okX = confirmBtnX();
        int okW = confirmBtnW();
        boolean canConfirm = !selectedIds.isEmpty();
        boolean okHover = canConfirm && SlateUi.inside(mouseX, mouseY, okX, btnY, okW, btnH);
        String okLabel = canConfirm ? "新增 (" + selectedIds.size() + ")" : "新增";
        SlateUi.button(ctx, okX, btnY, okW, btnH, okLabel, SlateUi.Tone.PRIMARY, okHover, canConfirm);

        int backX = cancelBtnX();
        int backW = cancelBtnW();
        boolean backHover = SlateUi.inside(mouseX, mouseY, backX, btnY, backW, btnH);
        String backLabel = Component.translatable("sfhplus.malilib.picker.cancel").getString();
        SlateUi.button(ctx, backX, btnY, backW, btnH, backLabel, SlateUi.Tone.SECONDARY, backHover, true);

        // 悬停提示
        if (hoveredEntry != null) {
            boolean already = existingEntries.contains(hoveredEntry.id());
            boolean selected = selectedIds.contains(hoveredEntry.id());
            String statusHint = already
                    ? "已在当前列表中"
                    : (selected ? "已勾选 · 再次单击取消 · 双击立即新增" : "单击勾选多选 · 双击直接新增");
            List<String> tip = List.of(hoveredEntry.displayName(), hoveredEntry.id(), statusHint);
            SlateUi.tooltip(ctx, tip, mouseX, mouseY, this.width, this.height);
        }
    }

    // ==================== 交互 ====================

    private boolean click(UiWidget self, double mouseX, double mouseY, int button) {
        if (button != 0) {
            return false;
        }
        int mx = (int) mouseX;
        int my = (int) mouseY;

        // 分类标签
        int ty = toolbarY();
        Category[] cats = Category.values();
        for (int i = 0; i < cats.length; i++) {
            if (SlateUi.inside(mx, my, tabX(i), ty, TAB_W, 18)) {
                switchCategory(cats[i]);
                return true;
            }
        }

        // 清空搜索按钮
        if (!query.isEmpty() && SlateUi.inside(mx, my, clearSearchX(), ty + 1, 15, 16)) {
            if (this.searchBox != null) {
                HostControls.setValueQuietly(this.searchBox, "", this::onSearchChanged);
                this.setFocused(this.searchBox);
                this.searchBox.setFocused(true);
            }
            onSearchChanged("");
            return true;
        }

        // 滚动条点击跳转
        int maxPx = maxScrollPx();
        if (maxPx > 0 && SlateUi.inside(mx, my, listX + listW - 8, listY, 8, listH)) {
            double ratio = Math.max(0.0D, Math.min(1.0D, (my - listY) / (double) Math.max(1, listH)));
            this.scrollPx.setTarget(ratio * maxPx, maxPx);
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
                && SlateUi.inside(mx, my, clearSelectedBtnX(), btnY, clearSelectedBtnW(), btnH)) {
            this.selectedIds.clear();
            return true;
        }
        if (!selectedIds.isEmpty() && SlateUi.inside(mx, my, confirmBtnX(), btnY, confirmBtnW(), btnH)) {
            confirmSelection();
            return true;
        }
        if (SlateUi.inside(mx, my, cancelBtnX(), btnY, cancelBtnW(), btnH)) {
            onClose();
            return true;
        }
        return false;
    }

    private boolean wheel(UiWidget self, double mouseX, double mouseY, double amount) {
        if (!SlateUi.inside((int) mouseX, (int) mouseY, listX, listY, listW, listH)) {
            return false;
        }
        int maxPx = maxScrollPx();
        if (maxPx <= 0 || amount == 0.0D) {
            return false;
        }
        double delta = amount > 0.0D ? -(CELL_PITCH * 1.5D) : (CELL_PITCH * 1.5D);
        this.scrollPx.scrollBy(delta, maxPx);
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
