package me.zuogeren.slimefunhelperplus.module.shophelper.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import me.matl114.gui.GenericScreen;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.managers.Tasks;
import me.matl114.utils.Debug;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopHelperModule;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerProfile;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerStore;
import me.zuogeren.slimefunhelperplus.module.shophelper.SilentShopEngine;
import me.zuogeren.slimefunhelperplus.ui.EfCanvas;
import me.zuogeren.slimefunhelperplus.ui.EfWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * {@code ShopHelper} 自定义商店目录搜索与静默交易面板。
 *
 * <p>基于本地按服务器地址隔离的 {@link ShopServerProfile#catalog} 展示商品图标、位置与价格 Lore，
 * 支持中文/拼音/ID 实时搜索、一键全店扫描，以及触发全静默购买或出售。
 */
public class ShopCatalogScreen extends GenericScreen {
    private static final int PANEL_W = 440;
    private static final int PANEL_H = 268;
    private static final int VEIL = 0x90000000;

    private static final int SEARCH_X = 186;
    private static final int SEARCH_Y = 7;
    private static final int SEARCH_W = 130;
    private static final int SEARCH_H = 18;

    private static final int FILTER_X = 320;
    private static final int TOP_BTN_Y = 7;
    private static final int FILTER_W = 54;
    private static final int TOP_BTN_H = 18;
    private static final int SCAN_X = 378;
    private static final int SCAN_W = 30;
    private static final int CLEAR_X = 411;
    private static final int CLEAR_W = 22;

    private static final int GRID_X = 8;
    private static final int GRID_Y = 36;
    private static final int GRID_COLS = 8;
    private static final int GRID_ROWS = 5;
    private static final int CELL_SIZE = 31;
    private static final int CELL_GAP = 4;
    private static final int PER_PAGE = GRID_COLS * GRID_ROWS;

    private static final int PAGER_Y = 238;
    private static final int PAGER_H = 18;
    private static final int PREV_X = 8;
    private static final int NEXT_X = 236;
    private static final int PAGER_BTN_W = 48;

    private static final int SIDE_X = 290;
    private static final int SIDE_Y = 34;
    private static final int SIDE_W = 143;
    private static final int SIDE_H = 226;
    private static final int PROBE_BTN_X = SIDE_X + SIDE_W - 36;
    private static final int PROBE_BTN_Y = SIDE_Y + 26;
    private static final int PROBE_BTN_W = 30;
    private static final int PROBE_BTN_H = 13;

    private static final int QTY_X = 324;
    private static final int QTY_Y = 140;
    private static final int QTY_W = 66;
    private static final int QTY_H = 16;
    private static final int ADD64_X = 393;
    private static final int ADD64_Y = 140;
    private static final int ADD64_W = 32;
    private static final int ADD64_H = 16;

    private static final int PRESET_Y = 160;
    private static final int PRESET_W = 30;
    private static final int PRESET_H = 15;
    private static final int PRESET_GAP = 3;

    private static final int BUY_BTN_X = 296;
    private static final int BUY_BTN_Y = 179;
    private static final int SIDE_BTN_W = 129;
    private static final int SIDE_BTN_H = 18;

    private static final int SELL_ROW_Y = 216;
    private static final int SELL_BTN_H = 16;
    private static final int QUICK_SELL_BTN_Y = 238;

    private static final int CTX_MENU_W = 74;
    private static final int CTX_MENU_PAD = 2;
    private static final int CTX_MENU_ITEM_H = 18;

    private record ContextMenuAction(String id, String label, int textColor, int hoverBg) {}

    private static final List<ContextMenuAction> CONTEXT_ACTIONS = List.of(
            new ContextMenuAction("delete", "删除", 0xFFFF8A8A, 0xFF5A2424));

    private static final class CatalogEntry {
        final ShopServerProfile.CachedShopItem cached;
        final ItemStack sample;
        final String displayName;
        int ownedCount;
        int freeCapacity;

        CatalogEntry(
                ShopServerProfile.CachedShopItem cached,
                ItemStack sample,
                int ownedCount,
                int freeCapacity) {
            this.cached = cached;
            this.sample = sample;
            String name = cached.displayName != null && !cached.displayName.isBlank()
                    ? cached.displayName
                    : ShopItemMatcher.displayLabel(sample);
            this.displayName = name;
            this.ownedCount = ownedCount;
            this.freeCapacity = freeCapacity;
        }
    }

    private final EfCanvas.Palette pal = EfCanvas.DARK;
    private final ShopHelperModule module;
    private final List<CatalogEntry> entries = new ArrayList<>();

    private static String lastServerKey = "";
    private static String lastQuery = "";
    private static String lastQtyText = "1";
    private static boolean lastOnlyOwned = false;
    private static int lastPage = 0;
    private static String lastSelectedKey = "";

    private int panelX;
    private int panelY;
    private EditBox searchBox;
    private EditBox qtyBox;

    private String query = "";
    private String qtyText = "1";
    private boolean onlyOwned = false;
    private int page = 0;
    private int selectedIndex = -1;
    private int hoveredCell = -1;
    private boolean catalogComplete = false;
    private int totalCachedCount = 0;
    private String serverKey = "local";
    private boolean contextMenuOpen = false;
    private int contextMenuX = 0;
    private int contextMenuY = 0;
    @Nullable private CatalogEntry contextMenuEntry = null;

    public ShopCatalogScreen(ShopHelperModule module) {
        super(Component.literal("ShopHelper"), PANEL_W, PANEL_H);
        this.module = module;
        String currentKey = module.getStore().currentServerKey();
        if (currentKey.equals(lastServerKey)) {
            this.query = lastQuery;
            this.qtyText = lastQtyText;
            this.onlyOwned = lastOnlyOwned;
            this.page = Math.max(0, lastPage);
        } else {
            lastServerKey = currentKey;
            lastQuery = "";
            lastQtyText = "1";
            lastOnlyOwned = false;
            lastPage = 0;
            lastSelectedKey = "";
        }
        reloadEntries();
    }

    public static void open() {
        ShopHelperModule mod = ShopHelperModule.INSTANCE;
        if (mod == null || !mod.ensureEnabledWithHint()) {
            return;
        }
        if (ClientUtils.getScreen() instanceof ShopCatalogScreen) {
            return;
        }
        HostScreens.open(new ShopCatalogScreen(mod));
    }

    @Override
    protected void init0() {
        super.init0();
        this.x = 0;
        this.y = 0;
        this.panelX = Math.max(0, (this.width - PANEL_W) / 2);
        this.panelY = Math.max(0, (this.height - PANEL_H) / 2);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void removed() {
        saveViewState();
        super.removed();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {}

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
        if (this.qtyBox != null) {
            this.removeWidget(this.qtyBox);
        }
        this.searchBox = HostControls.editBoxText(
                panelX + SEARCH_X + 4,
                panelY + SEARCH_Y + 5,
                SEARCH_W - 8,
                48,
                Component.literal("搜索物品/拼音/ID"));
        this.searchBox.setTextColor(pal.ink());
        HostControls.setValueQuietly(this.searchBox, query, this::onSearchChanged);
        this.addRenderableWidget(this.searchBox);

        this.qtyBox = HostControls.editBox(panelX + QTY_X + 4, panelY + QTY_Y + 4, QTY_W - 8, 5, "1");
        this.qtyBox.setTextColor(pal.ink());
        HostControls.setValueQuietly(this.qtyBox, qtyText, text -> {
            this.qtyText = text == null ? "" : text;
            saveViewState();
        });
        this.addRenderableWidget(this.qtyBox);
    }

    private void onSearchChanged(String text) {
        this.query = text == null ? "" : text;
        this.page = 0;
        reloadEntries();
        saveViewState();
    }

    private void saveViewState() {
        lastServerKey = this.serverKey;
        lastQuery = this.query == null ? "" : this.query;
        lastQtyText = this.qtyText == null ? "1" : this.qtyText;
        lastOnlyOwned = this.onlyOwned;
        lastPage = this.page;
        CatalogEntry sel = selectedEntry();
        lastSelectedKey = sel != null ? sel.cached.cacheKey : "";
    }

    private void reloadEntries() {
        closeContextMenu();
        ShopServerStore store = module.getStore();
        SilentShopEngine engine = module.getEngine();
        ShopServerProfile profile = store.getCurrentProfile();
        this.serverKey = profile.serverKey;
        this.totalCachedCount = profile.catalog.size();
        String cmd = (profile.entryCommand == null || profile.entryCommand.isBlank())
                ? module.defaultEntryCommand.get()
                : profile.entryCommand;
        String entrySig = ShopServerStore.buildEntrySignature(
                profile, SilentShopEngine.normalizeCommand(cmd));
        this.catalogComplete = store.hasCompleteCatalog(profile, entrySig);

        String previousKey = selectedIndex >= 0 && selectedIndex < entries.size()
                ? entries.get(selectedIndex).cached.cacheKey
                : (this.serverKey.equals(lastServerKey) && !lastSelectedKey.isEmpty() ? lastSelectedKey : null);
        entries.clear();
        List<ShopServerProfile.CachedShopItem> matched = store.searchCatalog(profile, query);
        for (ShopServerProfile.CachedShopItem item : matched) {
            ItemStack sample = ShopItemMatcher.buildSampleFromCache(item);
            if (sample.isEmpty()) {
                continue;
            }
            int owned = engine.countMatchingInLocalInventory(sample, item);
            if (onlyOwned && owned <= 0) {
                continue;
            }
            int freeCap = engine.countFreeBuyCapacityInLocalInventory(sample, item);
            entries.add(new CatalogEntry(item, sample, owned, freeCap));
        }

        int pages = pageCount();
        if (page >= pages) {
            page = Math.max(0, pages - 1);
        }
        selectedIndex = -1;
        if (previousKey != null) {
            for (int i = 0; i < entries.size(); i++) {
                if (previousKey.equals(entries.get(i).cached.cacheKey)) {
                    selectedIndex = i;
                    break;
                }
            }
        }
        if (selectedIndex < 0 && !entries.isEmpty()) {
            selectedIndex = 0;
        }
    }

    private int pageCount() {
        return Math.max(1, (entries.size() + PER_PAGE - 1) / PER_PAGE);
    }

    @Nullable
    private CatalogEntry selectedEntry() {
        return selectedIndex >= 0 && selectedIndex < entries.size() ? entries.get(selectedIndex) : null;
    }

    private int parseBuyAmount() {
        String digits = qtyText == null ? "" : qtyText.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) {
            return 1;
        }
        try {
            int val = Integer.parseInt(digits);
            return Math.max(1, Math.min(6400, val));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private void setBuyAmount(int value) {
        int clamped = Math.max(1, Math.min(6400, value));
        this.qtyText = String.valueOf(clamped);
        if (this.qtyBox != null) {
            HostControls.setValueQuietly(this.qtyBox, this.qtyText, text -> this.qtyText = text == null ? "" : text);
        }
    }

    // ---------- 绘制 ----------

    private void paint(EfWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        EfCanvas.fill(ctx, 0, 0, this.width, this.height, VEIL);
        updateHover(mouseX, mouseY);

        int px = panelX;
        int py = panelY;
        EfCanvas.cutFill(ctx, px, py, PANEL_W, PANEL_H, pal.paper(), pal.cutPanel(), EfCanvas.Corner.BR);
        EfCanvas.fill(ctx, px, py, PANEL_W, 30, pal.panel());
        EfCanvas.fill(ctx, px, py + 30, PANEL_W, 1, pal.rule());

        paintHeader(ctx, px, py, mouseX, mouseY);
        paintGrid(ctx, px, py);
        paintPager(ctx, px, py, mouseX, mouseY);
        paintSidebar(ctx, px, py, mouseX, mouseY);
        if (contextMenuOpen) {
            paintContextMenu(ctx, mouseX, mouseY);
        } else {
            paintHoverTooltip(ctx, mouseX, mouseY);
        }
    }

    private void paintHeader(VDrawContext ctx, int px, int py, int mx, int my) {
        String title = "商店助手 · " + serverKey;
        if (EfCanvas.textWidth(title) > 172) {
            title = title.substring(0, Math.min(title.length(), 18)) + "...";
        }
        EfCanvas.text(ctx, title, px + 8, py + 6, pal.ink());
        String status = catalogComplete
                ? ("完整缓存 " + totalCachedCount + " 项")
                : ("已缓存 " + totalCachedCount + " 项 (建议扫描)");
        EfCanvas.text(ctx, status, px + 8, py + 18, catalogComplete ? 0xFF7BE86E : 0xFFE8C86E);

        EfCanvas.cutFill(
                ctx, px + SEARCH_X, py + SEARCH_Y, SEARCH_W, SEARCH_H, pal.chip(), pal.cut(), EfCanvas.Corner.BR);

        paintSmallButton(
                ctx,
                px + FILTER_X,
                py + TOP_BTN_Y,
                FILTER_W,
                TOP_BTN_H,
                onlyOwned ? "仅看背包" : "全部商品",
                onlyOwned,
                inside(mx - px, my - py, FILTER_X, TOP_BTN_Y, FILTER_W, TOP_BTN_H));
        paintSmallButton(
                ctx,
                px + SCAN_X,
                py + TOP_BTN_Y,
                SCAN_W,
                TOP_BTN_H,
                "扫描",
                false,
                inside(mx - px, my - py, SCAN_X, TOP_BTN_Y, SCAN_W, TOP_BTN_H));
        paintSmallButton(
                ctx,
                px + CLEAR_X,
                py + TOP_BTN_Y,
                CLEAR_W,
                TOP_BTN_H,
                "清",
                false,
                inside(mx - px, my - py, CLEAR_X, TOP_BTN_Y, CLEAR_W, TOP_BTN_H));
    }

    private void paintGrid(VDrawContext ctx, int px, int py) {
        if (entries.isEmpty()) {
            String msg = totalCachedCount == 0
                    ? "当前服暂无商店缓存，请先点右上角「扫描」或执行 !!shophelper scan"
                    : "没有匹配的缓存商品（可切换搜索词或关闭「仅看背包」）";
            List<String> lines = EfCanvas.wrap(msg, 240);
            int ty = py + 110;
            for (String line : lines) {
                EfCanvas.text(ctx, line, px + 144 - EfCanvas.textWidth(line) / 2, ty, pal.ink2());
                ty += 12;
            }
            return;
        }
        int base = page * PER_PAGE;
        for (int i = 0; i < PER_PAGE; i++) {
            int idx = base + i;
            if (idx >= entries.size()) {
                break;
            }
            CatalogEntry entry = entries.get(idx);
            int col = i % GRID_COLS;
            int row = i / GRID_COLS;
            int cx = px + GRID_X + col * (CELL_SIZE + CELL_GAP);
            int cy = py + GRID_Y + row * (CELL_SIZE + CELL_GAP);
            boolean selected = idx == selectedIndex;
            boolean hovered = i == hoveredCell;
            int bg = selected ? 0xFF364226 : (hovered ? 0xFF343434 : pal.chip());
            EfCanvas.cutFill(ctx, cx, cy, CELL_SIZE, CELL_SIZE, bg, pal.cut(), EfCanvas.Corner.BR);
            if (selected) {
                EfCanvas.fill(ctx, cx, cy, CELL_SIZE, 1, pal.signal());
                EfCanvas.fill(ctx, cx, cy + CELL_SIZE - 1, CELL_SIZE, 1, pal.signal());
            } else if (entry.ownedCount > 0) {
                EfCanvas.fill(ctx, cx + 2, cy + CELL_SIZE - 2, CELL_SIZE - 4, 1, 0xFF55CC55);
            }
            ctx.drawItem(entry.sample, cx + 7, cy + 7, 0, 0);
            if (entry.ownedCount > 0) {
                String badge = entry.ownedCount > 99 ? "99+" : String.valueOf(entry.ownedCount);
                int bw = EfCanvas.textWidth(badge);
                EfCanvas.text(ctx, badge, cx + CELL_SIZE - bw - 2, cy + CELL_SIZE - 10, 0xFF8CFF78);
            }
        }
    }

    private void paintPager(VDrawContext ctx, int px, int py, int mx, int my) {
        int relX = mx - px;
        int relY = my - py;
        paintSmallButton(
                ctx,
                px + PREV_X,
                py + PAGER_Y,
                PAGER_BTN_W,
                PAGER_H,
                "< 上页",
                false,
                inside(relX, relY, PREV_X, PAGER_Y, PAGER_BTN_W, PAGER_H));
        paintSmallButton(
                ctx,
                px + NEXT_X,
                py + PAGER_Y,
                PAGER_BTN_W,
                PAGER_H,
                "下页 >",
                false,
                inside(relX, relY, NEXT_X, PAGER_Y, PAGER_BTN_W, PAGER_H));
        String label = "第 " + (page + 1) + " / " + pageCount() + " 页 (" + entries.size() + " 项)";
        EfCanvas.text(ctx, label, px + 146 - EfCanvas.textWidth(label) / 2, py + PAGER_Y + 5, pal.ink2());
    }

    private void paintSidebar(VDrawContext ctx, int px, int py, int mx, int my) {
        EfCanvas.cutFill(ctx, px + SIDE_X, py + SIDE_Y, SIDE_W, SIDE_H, pal.panel(), pal.cutWide(), EfCanvas.Corner.BR);
        CatalogEntry entry = selectedEntry();
        if (entry == null) {
            EfCanvas.text(ctx, "请先在左侧选择商品", px + SIDE_X + 18, py + SIDE_Y + 96, pal.ink2());
            return;
        }
        ctx.drawItem(entry.sample, px + SIDE_X + 8, py + SIDE_Y + 8, 0, 0);
        List<String> nameLines = EfCanvas.wrap(entry.displayName, SIDE_W - 34);
        int ny = py + SIDE_Y + 6;
        for (int i = 0; i < Math.min(2, nameLines.size()); i++) {
            EfCanvas.text(ctx, nameLines.get(i), px + SIDE_X + 28, ny, pal.ink());
            ny += 10;
        }
        int relX = mx - px;
        int relY = my - py;
        String loc = (entry.cached.shopTitle.isEmpty() ? "未知页" : entry.cached.shopTitle)
                + " #"
                + entry.cached.slotIndex;
        EfCanvas.text(ctx, trimToWidth(loc, SIDE_W - 46), px + SIDE_X + 7, py + SIDE_Y + 28, pal.ink2());
        paintSmallButton(
                ctx,
                px + PROBE_BTN_X,
                py + PROBE_BTN_Y,
                PROBE_BTN_W,
                PROBE_BTN_H,
                "查价",
                false,
                inside(relX, relY, PROBE_BTN_X, PROBE_BTN_Y, PROBE_BTN_W, PROBE_BTN_H));

        String priceSummary = "买 $"
                + ShopItemMatcher.formatPrice(entry.cached.buyPrice)
                + "  卖 $"
                + ShopItemMatcher.formatPrice(entry.cached.sellPrice);
        EfCanvas.text(
                ctx,
                priceSummary,
                px + SIDE_X + 7,
                py + SIDE_Y + 41,
                (entry.cached.buyPrice >= 0.0D || entry.cached.sellPrice >= 0.0D) ? 0xFFE8D86E : pal.ink2());

        int loreY = py + SIDE_Y + 53;
        int maxLoreY = py + QTY_Y - 8;
        for (String line : entry.cached.loreLines) {
            String clean = ShopItemMatcher.stripColor(line).trim();
            if (clean.isEmpty()) {
                continue;
            }
            for (String wrapped : EfCanvas.wrap(clean, SIDE_W - 14)) {
                if (loreY > maxLoreY) {
                    break;
                }
                EfCanvas.text(ctx, wrapped, px + SIDE_X + 7, loreY, 0xFFBBBBBB);
                loreY += 10;
            }
            if (loreY > maxLoreY) {
                break;
            }
        }
        EfCanvas.text(ctx, "数量:", px + SIDE_X + 7, py + QTY_Y + 4, pal.ink());
        EfCanvas.cutFill(ctx, px + QTY_X, py + QTY_Y, QTY_W, QTY_H, pal.chip(), pal.cut(), EfCanvas.Corner.BR);
        paintSmallButton(
                ctx,
                px + ADD64_X,
                py + ADD64_Y,
                ADD64_W,
                ADD64_H,
                "+64",
                false,
                inside(relX, relY, ADD64_X, ADD64_Y, ADD64_W, ADD64_H));

        String[] presetLabels = {"1", "8", "64", "全买"};
        for (int i = 0; i < presetLabels.length; i++) {
            int bx = BUY_BTN_X + i * (PRESET_W + PRESET_GAP);
            paintSmallButton(
                    ctx,
                    px + bx,
                    py + PRESET_Y,
                    PRESET_W,
                    PRESET_H,
                    presetLabels[i],
                    false,
                    inside(relX, relY, bx, PRESET_Y, PRESET_W, PRESET_H));
        }

        boolean buyHot = inside(relX, relY, BUY_BTN_X, BUY_BTN_Y, SIDE_BTN_W, SIDE_BTN_H);
        EfCanvas.cutFill(
                ctx,
                px + BUY_BTN_X,
                py + BUY_BTN_Y,
                SIDE_BTN_W,
                SIDE_BTN_H,
                buyHot ? 0xFF8BE03C : 0xFF4F8E24,
                pal.cut(),
                EfCanvas.Corner.BR);
        int buyQty = parseBuyAmount();
        int effectivePreviewQty = entry.freeCapacity > 0 && buyQty > entry.freeCapacity ? entry.freeCapacity : buyQty;
        String buyTxt = entry.cached.buyPrice >= 0.0D
                ? ("静默购买 ("
                        + buyQty
                        + " · $"
                        + ShopItemMatcher.formatPrice(entry.cached.buyPrice * effectivePreviewQty)
                        + ")")
                : ("静默购买 (" + buyQty + ")");
        EfCanvas.text(
                ctx,
                buyTxt,
                px + BUY_BTN_X + (SIDE_BTN_W - EfCanvas.textWidth(buyTxt)) / 2,
                py + BUY_BTN_Y + 5,
                buyHot ? pal.onSignal() : 0xFFFFFFFF);

        EfCanvas.text(
                ctx,
                "背包持有: " + entry.ownedCount + " 个",
                px + BUY_BTN_X,
                py + 203,
                entry.ownedCount > 0 ? 0xFF8CFF78 : pal.ink2());

        int[] sellWidths = {28, 28, 32, 32};
        String[] sellLabels = {"卖1", "卖8", "卖64", "全卖"};
        int sx = BUY_BTN_X;
        for (int i = 0; i < sellLabels.length; i++) {
            paintSmallButton(
                    ctx,
                    px + sx,
                    py + SELL_ROW_Y,
                    sellWidths[i],
                    SELL_BTN_H,
                    sellLabels[i],
                    false,
                    inside(relX, relY, sx, SELL_ROW_Y, sellWidths[i], SELL_BTN_H));
            sx += sellWidths[i] + PRESET_GAP;
        }

        paintSmallButton(
                ctx,
                px + BUY_BTN_X,
                py + QUICK_SELL_BTN_Y,
                SIDE_BTN_W,
                SIDE_BTN_H,
                "按配置快捷出售",
                false,
                inside(relX, relY, BUY_BTN_X, QUICK_SELL_BTN_Y, SIDE_BTN_W, SIDE_BTN_H));
    }

    private void paintHoverTooltip(VDrawContext ctx, int mouseX, int mouseY) {
        if (hoveredCell >= 0) {
            int idx = page * PER_PAGE + hoveredCell;
            if (idx < 0 || idx >= entries.size()) {
                return;
            }
            CatalogEntry entry = entries.get(idx);
            List<Component> lines = new ArrayList<>();
            lines.add(Component.literal("§f" + entry.displayName));
            lines.add(Component.literal("§7ID: " + entry.cached.cacheKey));
            lines.add(Component.literal("§b位置: " + entry.cached.shopTitle + " (#" + entry.cached.slotIndex + ")"));
            if (entry.cached.buyPrice >= 0.0D) {
                lines.add(Component.literal(
                        "§e买价: §f$"
                                + ShopItemMatcher.formatPrice(entry.cached.buyPrice)
                                + " §7(1组: $"
                                + ShopItemMatcher.formatPrice(entry.cached.buyPrice * 64.0D)
                                + ")"));
            } else {
                lines.add(Component.literal("§7买价: 未记录（点右侧「查价」或交易一次后显示）"));
            }
            if (entry.cached.sellPrice >= 0.0D) {
                lines.add(Component.literal(
                        "§6卖价: §f$"
                                + ShopItemMatcher.formatPrice(entry.cached.sellPrice)
                                + " §7(1组: $"
                                + ShopItemMatcher.formatPrice(entry.cached.sellPrice * 64.0D)
                                + ")"));
            } else {
                lines.add(Component.literal("§7卖价: 未记录"));
            }
            lines.add(Component.literal("§a背包持有: " + entry.ownedCount + " 个 | 可买上限: " + entry.freeCapacity + " 个"));
            if (!entry.cached.loreLines.isEmpty()) {
                lines.add(Component.literal("§8--- 商店说明 ---"));
                for (String lore : entry.cached.loreLines) {
                    lines.add(Component.literal(lore));
                }
            }
            ctx.drawTooltip(lines, Optional.empty(), mouseX, mouseY);
            return;
        }

        CatalogEntry selected = selectedEntry();
        if (selected == null) {
            return;
        }
        int relX = mouseX - panelX;
        int relY = mouseY - panelY;
        List<Component> btnLines = buildSidebarButtonTooltip(selected, relX, relY);
        if (!btnLines.isEmpty()) {
            ctx.drawTooltip(btnLines, Optional.empty(), mouseX, mouseY);
        }
    }

    private List<Component> buildSidebarButtonTooltip(CatalogEntry entry, int relX, int relY) {
        List<Component> lines = new ArrayList<>();
        if (inside(relX, relY, PROBE_BTN_X, PROBE_BTN_Y, PROBE_BTN_W, PROBE_BTN_H)) {
            lines.add(Component.literal("§b抓取当前商品实时买卖价格"));
            lines.add(Component.literal("§7静默打开二级交易窗采集后自动回到面板"));
            return lines;
        }
        if (inside(relX, relY, ADD64_X, ADD64_Y, ADD64_W, ADD64_H)) {
            int nextQty = Math.min(6400, parseBuyAmount() + 64);
            lines.add(Component.literal("§e数量 +64 §7(变为 " + nextQty + " 个)"));
            appendBuyPriceLines(lines, entry.cached.buyPrice, nextQty);
            return lines;
        }
        int[] presetValues = {1, 8, 64};
        for (int i = 0; i < 4; i++) {
            int bx = BUY_BTN_X + i * (PRESET_W + PRESET_GAP);
            if (!inside(relX, relY, bx, PRESET_Y, PRESET_W, PRESET_H)) {
                continue;
            }
            if (i < 3) {
                int amt = presetValues[i];
                lines.add(Component.literal("§e填入购买数量: §f" + amt + " 个"));
                appendBuyPriceLines(lines, entry.cached.buyPrice, amt);
            } else {
                int cap = entry.freeCapacity;
                lines.add(Component.literal("§a一键买满背包空闲格位（全买）"));
                lines.add(Component.literal("§7当前背包还可容纳: §f" + cap + " 个"));
                if (cap > 0) {
                    appendBuyPriceLines(lines, entry.cached.buyPrice, cap);
                }
            }
            return lines;
        }
        if (inside(relX, relY, BUY_BTN_X, BUY_BTN_Y, SIDE_BTN_W, SIDE_BTN_H)) {
            int req = parseBuyAmount();
            int cap = entry.freeCapacity;
            if (cap > 0 && req > cap) {
                lines.add(Component.literal("§a静默购买 " + req + " 个 §e(超出空位 " + cap + "，将直接全买填满)"));
                appendBuyPriceLines(lines, entry.cached.buyPrice, cap);
            } else {
                lines.add(Component.literal("§a静默购买 §f" + req + " 个"));
                appendBuyPriceLines(lines, entry.cached.buyPrice, req);
            }
            return lines;
        }
        int[] sellWidths = {28, 28, 32, 32};
        int[] sellAmounts = {1, 8, 64, -1};
        int sx = BUY_BTN_X;
        for (int i = 0; i < sellWidths.length; i++) {
            if (inside(relX, relY, sx, SELL_ROW_Y, sellWidths[i], SELL_BTN_H)) {
                int req = sellAmounts[i];
                int actual = req <= 0 ? entry.ownedCount : Math.min(req, entry.ownedCount);
                lines.add(Component.literal(req <= 0 ? "§6一键出售背包同类全部" : ("§6静默出售 §f" + req + " 个")));
                lines.add(Component.literal("§7预计卖出: §f" + actual + " 个 §7(持有 " + entry.ownedCount + " 个)"));
                appendSellPriceLines(lines, entry.cached.sellPrice, actual);
                return lines;
            }
            sx += sellWidths[i] + PRESET_GAP;
        }
        return lines;
    }

    private static void appendBuyPriceLines(List<Component> lines, double unitBuyPrice, int count) {
        if (unitBuyPrice >= 0.0D) {
            lines.add(Component.literal(
                    "§e单价: §f$"
                            + ShopItemMatcher.formatPrice(unitBuyPrice)
                            + " §7| §e预计花费: §f$"
                            + ShopItemMatcher.formatPrice(unitBuyPrice * count)));
        } else {
            lines.add(Component.literal("§7买价: 未记录（点右上「查价」可立即获取）"));
        }
    }

    private static void appendSellPriceLines(List<Component> lines, double unitSellPrice, int count) {
        if (unitSellPrice >= 0.0D) {
            lines.add(Component.literal(
                    "§6单价: §f$"
                            + ShopItemMatcher.formatPrice(unitSellPrice)
                            + " §7| §6预计收入: §f$"
                            + ShopItemMatcher.formatPrice(unitSellPrice * count)));
        } else {
            lines.add(Component.literal("§7卖价: 未记录（点右上「查价」可立即获取）"));
        }
    }

    private void paintSmallButton(
            VDrawContext ctx, int x, int y, int w, int h, String label, boolean active, boolean hot) {
        int bg = active ? pal.signal() : (hot ? 0xFF424242 : pal.chip());
        int fg = active ? pal.onSignal() : pal.ink();
        EfCanvas.cutFill(ctx, x, y, w, h, bg, pal.cut(), EfCanvas.Corner.BR);
        EfCanvas.text(ctx, label, x + (w - EfCanvas.textWidth(label)) / 2, y + (h - 8) / 2, fg);
    }

    private static String trimToWidth(String text, int maxW) {
        if (text == null || EfCanvas.textWidth(text) <= maxW) {
            return text == null ? "" : text;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            sb.append(text.charAt(i));
            if (EfCanvas.textWidth(sb + "...") > maxW) {
                if (sb.length() > 0) {
                    sb.setLength(sb.length() - 1);
                }
                return sb + "...";
            }
        }
        return text;
    }

    // ---------- 交互 ----------

    private static boolean inside(int mx, int my, int x, int y, int w, int h) {
        return mx >= x && my >= y && mx < x + w && my < y + h;
    }

    private void updateHover(int mouseX, int mouseY) {
        if (contextMenuOpen) {
            hoveredCell = -1;
            return;
        }
        int mx = mouseX - panelX;
        int my = mouseY - panelY;
        hoveredCell = findGridCellIndex(mx, my);
    }

    private int findGridCellIndex(int mx, int my) {
        if (mx < GRID_X || my < GRID_Y) {
            return -1;
        }
        int base = page * PER_PAGE;
        for (int i = 0; i < PER_PAGE && base + i < entries.size(); i++) {
            int cx = GRID_X + (i % GRID_COLS) * (CELL_SIZE + CELL_GAP);
            int cy = GRID_Y + (i / GRID_COLS) * (CELL_SIZE + CELL_GAP);
            if (inside(mx, my, cx, cy, CELL_SIZE, CELL_SIZE)) {
                return i;
            }
        }
        return -1;
    }

    private int contextMenuHeight() {
        return CTX_MENU_PAD * 2 + CONTEXT_ACTIONS.size() * CTX_MENU_ITEM_H;
    }

    private void closeContextMenu() {
        this.contextMenuOpen = false;
        this.contextMenuEntry = null;
    }

    private void openContextMenu(CatalogEntry entry, double mouseX, double mouseY) {
        int menuW = CTX_MENU_W;
        int menuH = contextMenuHeight();
        int rawX = (int) Math.floor(mouseX);
        int rawY = (int) Math.floor(mouseY);
        int maxRight = Math.min(this.width - 4, panelX + SIDE_X + 20);
        int x = (rawX + menuW > maxRight) ? Math.max(4, rawX - menuW) : Math.max(4, rawX);
        int maxBottom = Math.min(this.height - 4, panelY + PANEL_H - 4);
        int y = (rawY + menuH > maxBottom) ? Math.max(4, rawY - menuH) : Math.max(4, rawY);
        this.contextMenuX = x;
        this.contextMenuY = y;
        this.contextMenuEntry = entry;
        this.contextMenuOpen = true;
        this.hoveredCell = -1;
    }

    private void paintContextMenu(VDrawContext ctx, int mouseX, int mouseY) {
        if (contextMenuEntry == null) {
            closeContextMenu();
            return;
        }
        int menuW = CTX_MENU_W;
        int menuH = contextMenuHeight();
        int mx = contextMenuX;
        int my = contextMenuY;
        EfCanvas.fill(ctx, mx - 1, my - 1, menuW + 2, menuH + 2, 0xFF4A4A4A);
        EfCanvas.cutFill(ctx, mx, my, menuW, menuH, 0xFF1E1E1E, 2, EfCanvas.Corner.BR);
        for (int i = 0; i < CONTEXT_ACTIONS.size(); i++) {
            ContextMenuAction action = CONTEXT_ACTIONS.get(i);
            int itemX = mx + CTX_MENU_PAD;
            int itemY = my + CTX_MENU_PAD + i * CTX_MENU_ITEM_H;
            int itemW = menuW - CTX_MENU_PAD * 2;
            boolean hot = inside(mouseX, mouseY, itemX, itemY, itemW, CTX_MENU_ITEM_H);
            int bg = hot ? action.hoverBg() : 0xFF282828;
            int fg = hot ? 0xFFFFFFFF : action.textColor();
            EfCanvas.fill(ctx, itemX, itemY, itemW, CTX_MENU_ITEM_H, bg);
            if (hot) {
                EfCanvas.fill(ctx, itemX, itemY, 2, CTX_MENU_ITEM_H, action.textColor());
            }
            EfCanvas.text(ctx, action.label(), itemX + 10, itemY + (CTX_MENU_ITEM_H - 8) / 2, fg);
        }
    }

    private void executeContextAction(String actionId, CatalogEntry entry) {
        if ("delete".equals(actionId)) {
            int prevSelected = this.selectedIndex;
            ShopServerProfile profile = module.getStore().getCurrentProfile();
            if (module.getStore().removeCatalogItem(profile, entry.cached.cacheKey)) {
                reloadEntries();
                if (!entries.isEmpty() && prevSelected >= 0) {
                    this.selectedIndex = Math.min(prevSelected, entries.size() - 1);
                }
                saveViewState();
            }
        }
    }

    private boolean click(EfWidget self, double mouseX, double mouseY, int button) {
        int absX = (int) Math.floor(mouseX);
        int absY = (int) Math.floor(mouseY);
        if (contextMenuOpen) {
            int menuW = CTX_MENU_W;
            int menuH = contextMenuHeight();
            if (inside(absX, absY, contextMenuX, contextMenuY, menuW, menuH)) {
                if (button == 0) {
                    int itemX = contextMenuX + CTX_MENU_PAD;
                    int itemW = menuW - CTX_MENU_PAD * 2;
                    for (int i = 0; i < CONTEXT_ACTIONS.size(); i++) {
                        int itemY = contextMenuY + CTX_MENU_PAD + i * CTX_MENU_ITEM_H;
                        if (inside(absX, absY, itemX, itemY, itemW, CTX_MENU_ITEM_H)) {
                            CatalogEntry target = contextMenuEntry;
                            String actionId = CONTEXT_ACTIONS.get(i).id();
                            closeContextMenu();
                            if (target != null) {
                                executeContextAction(actionId, target);
                            }
                            return true;
                        }
                    }
                }
                return true;
            }
            closeContextMenu();
            if (button != 1) {
                return true;
            }
        }
        int mx = absX - panelX;
        int my = absY - panelY;
        if (button == 1) {
            if (mx >= 0 && my >= 0 && mx < PANEL_W && my < PANEL_H
                    && !inside(mx, my, SEARCH_X, SEARCH_Y, SEARCH_W, SEARCH_H)
                    && !inside(mx, my, QTY_X, QTY_Y, QTY_W, QTY_H)) {
                int cell = findGridCellIndex(mx, my);
                if (cell >= 0) {
                    int idx = page * PER_PAGE + cell;
                    if (idx >= 0 && idx < entries.size()) {
                        selectedIndex = idx;
                        openContextMenu(entries.get(idx), mouseX, mouseY);
                        return true;
                    }
                }
            }
            return false;
        }
        if (button != 0) {
            return false;
        }
        if (mx < 0 || my < 0 || mx >= PANEL_W || my >= PANEL_H) {
            return false;
        }
        if (inside(mx, my, SEARCH_X, SEARCH_Y, SEARCH_W, SEARCH_H)
                || inside(mx, my, QTY_X, QTY_Y, QTY_W, QTY_H)) {
            return false;
        }

        if (inside(mx, my, FILTER_X, TOP_BTN_Y, FILTER_W, TOP_BTN_H)) {
            onlyOwned = !onlyOwned;
            page = 0;
            reloadEntries();
            return true;
        }
        if (inside(mx, my, SCAN_X, TOP_BTN_Y, SCAN_W, TOP_BTN_H)) {
            closePanel();
            module.getEngine().startFullCatalogScan(null);
            return true;
        }
        if (inside(mx, my, CLEAR_X, TOP_BTN_Y, CLEAR_W, TOP_BTN_H)) {
            module.getStore().clearCatalog(module.getStore().getCurrentProfile());
            reloadEntries();
            Debug.chat("§a[ShopHelper] 已清空当前服商店缓存。");
            return true;
        }

        if (inside(mx, my, PREV_X, PAGER_Y, PAGER_BTN_W, PAGER_H)) {
            if (page > 0) {
                page--;
            }
            return true;
        }
        if (inside(mx, my, NEXT_X, PAGER_Y, PAGER_BTN_W, PAGER_H)) {
            if (page < pageCount() - 1) {
                page++;
            }
            return true;
        }

        int cell = findGridCellIndex(mx, my);
        if (cell >= 0) {
            selectedIndex = page * PER_PAGE + cell;
            return true;
        }

        CatalogEntry selected = selectedEntry();
        if (selected == null) {
            return false;
        }
        if (inside(mx, my, PROBE_BTN_X, PROBE_BTN_Y, PROBE_BTN_W, PROBE_BTN_H)) {
            saveViewState();
            closePanel();
            module.getEngine().startPriceProbe(
                    selected.sample, selected.cached, () -> Tasks.scheduleDelayed(ShopCatalogScreen::open, 2));
            return true;
        }
        if (inside(mx, my, ADD64_X, ADD64_Y, ADD64_W, ADD64_H)) {
            setBuyAmount(parseBuyAmount() + 64);
            return true;
        }
        int[] presetValues = {1, 8, 64};
        for (int i = 0; i < 4; i++) {
            int bx = BUY_BTN_X + i * (PRESET_W + PRESET_GAP);
            if (inside(mx, my, bx, PRESET_Y, PRESET_W, PRESET_H)) {
                if (i < 3) {
                    setBuyAmount(presetValues[i]);
                } else {
                    saveViewState();
                    closePanel();
                    module.getEngine().startQuickBuyFillInventory(selected.sample, selected.cached);
                }
                return true;
            }
        }
        if (inside(mx, my, BUY_BTN_X, BUY_BTN_Y, SIDE_BTN_W, SIDE_BTN_H)) {
            int amount = parseBuyAmount();
            closePanel();
            module.getEngine().startQuickBuy(selected.sample, amount, selected.cached);
            return true;
        }

        int[] sellWidths = {28, 28, 32, 32};
        int[] sellAmounts = {1, 8, 64, -1};
        int sx = BUY_BTN_X;
        for (int i = 0; i < sellWidths.length; i++) {
            if (inside(mx, my, sx, SELL_ROW_Y, sellWidths[i], SELL_BTN_H)) {
                int amt = sellAmounts[i];
                closePanel();
                module.getEngine().startQuickSellItem(selected.sample, amt, selected.cached);
                return true;
            }
            sx += sellWidths[i] + PRESET_GAP;
        }

        if (inside(mx, my, BUY_BTN_X, QUICK_SELL_BTN_Y, SIDE_BTN_W, SIDE_BTN_H)) {
            closePanel();
            module.getEngine().startQuickSell(module.quickSellMode.get());
            return true;
        }
        return false;
    }

    private boolean wheel(EfWidget self, double mouseX, double mouseY, double amount) {
        if (contextMenuOpen) {
            closeContextMenu();
        }
        if (pageCount() <= 1 || amount == 0.0D) {
            return false;
        }
        int next = Math.max(0, Math.min(pageCount() - 1, page + (amount > 0.0D ? -1 : 1)));
        if (next != page) {
            page = next;
            return true;
        }
        return false;
    }

    private static void closePanel() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            ClientUtils.setScreen(mc, null);
        }
    }
}
