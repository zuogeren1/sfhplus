package me.zuogeren.slimefunhelperplus.module.shophelper.adapter;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopPluginType;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerProfile;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import org.jetbrains.annotations.Nullable;

/**
 * DynamicShop 3.x 插件适配器。
 *
 * <p>容器布局依据 DynamicShop 服务端源码结构识别：
 * <ul>
 *   <li>{@code ItemTrade}：18 格箱子，槽位 0=余额、9=关闭、2..8=出售档位、11..17=购买档位；
 *   <li>{@code Shop}：54 格箱子，0..44=商品、45=关闭/返回、49=翻页（左键上页/右键下页）、53=商店信息；
 *   <li>{@code QuickSell}：9 格箱子，点击下层背包直接快速出售；
 *   <li>{@code StartPage}：首页容器，点击下层背包触发最佳买入（左键）/卖出（右键）商店跳转。
 * </ul>
 */
public class DynamicShopAdapter implements ShopAdapter {
    private static final int TRADE_TOP_SIZE = 18;
    private static final int TRADE_CLOSE_SLOT = 9;
    private static final int TRADE_SELL_START = 2;
    private static final int TRADE_SELL_END = 8;
    private static final int TRADE_BUY_START = 11;
    private static final int TRADE_BUY_END = 17;

    private static final int SHOP_TOP_SIZE = 54;
    private static final int SHOP_ITEM_SLOTS = 45;
    private static final int SHOP_CLOSE_SLOT = 45;
    private static final int SHOP_PAGE_SLOT = 49;
    private static final int SHOP_INFO_SLOT = 53;

    @Override
    public ShopPluginType pluginType() {
        return ShopPluginType.DYNAMIC_SHOP;
    }

    public static int getTopSize(AbstractContainerMenu menu) {
        if (menu instanceof ChestMenu chestMenu) {
            return chestMenu.getContainer().getContainerSize();
        }
        return Math.max(0, menu.slots.size() - 36);
    }

    @Override
    public ShopScreenKind classify(String rawTitle, AbstractContainerMenu menu) {
        if (!(menu instanceof ChestMenu)) {
            return ShopScreenKind.UNKNOWN;
        }
        int topSize = getTopSize(menu);
        if (topSize == TRADE_TOP_SIZE && isTradeWindow(menu)) {
            return ShopScreenKind.TRADE_WINDOW;
        }
        if (ViewBuySellShopAdapter.isTradeWindow(rawTitle, menu)) {
            return ShopScreenKind.TRADE_WINDOW;
        }
        if (topSize == SHOP_TOP_SIZE && isShopWindow(menu)) {
            return ShopScreenKind.SHOP_PAGE;
        }
        if (topSize == 9 && isQuickSellWindow(menu)) {
            return ShopScreenKind.QUICK_SELL_WINDOW;
        }
        if (topSize > 0 && topSize % 9 == 0) {
            return ShopScreenKind.START_PAGE;
        }
        return ShopScreenKind.UNKNOWN;
    }

    private static boolean isTradeWindow(AbstractContainerMenu menu) {
        if (menu.slots.size() < TRADE_TOP_SIZE) {
            return false;
        }
        ItemStack balance = menu.getSlot(0).getItem();
        ItemStack close = menu.getSlot(TRADE_CLOSE_SLOT).getItem();
        if (balance.isEmpty() || close.isEmpty()) {
            return false;
        }
        // 至少有一侧存在有效交易数量按钮（BuyOnly 时 2..8 为空，SellOnly 时 11..17 为空）
        for (int i = TRADE_SELL_START; i <= TRADE_SELL_END; i++) {
            if (!menu.getSlot(i).getItem().isEmpty()) {
                return true;
            }
        }
        for (int i = TRADE_BUY_START; i <= TRADE_BUY_END; i++) {
            if (!menu.getSlot(i).getItem().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isShopWindow(AbstractContainerMenu menu) {
        if (menu.slots.size() < SHOP_TOP_SIZE) {
            return false;
        }
        ItemStack close = menu.getSlot(SHOP_CLOSE_SLOT).getItem();
        ItemStack page = menu.getSlot(SHOP_PAGE_SLOT).getItem();
        ItemStack info = menu.getSlot(SHOP_INFO_SLOT).getItem();
        return isGuiControlOrFiller(close)
                && isGuiControlOrFiller(page)
                && isGuiControlOrFiller(info);
    }

    /**
     * 判断槽位物品是否为插件界面的按钮或背景填充板（排除普通储物物品与潜影盒，
     * 防止满箱潜影盒/杂物的 54 格大箱子被误判为商店分页）。
     */
    public static boolean isGuiControlOrFiller(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        String path = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        if (path.endsWith("shulker_box") || stack.has(DataComponents.CONTAINER)) {
            return false;
        }
        if (stack.get(DataComponents.CUSTOM_NAME) != null) {
            return true;
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore != null && !lore.lines().isEmpty()) {
            return true;
        }
        return path.endsWith("_glass_pane") || "glass_pane".equals(path) || "barrier".equals(path);
    }

    private static boolean isQuickSellWindow(AbstractContainerMenu menu) {
        if (menu.slots.size() < 9) {
            return false;
        }
        for (int i = 0; i < 9; i++) {
            ItemStack stack = menu.getSlot(i).getItem();
            if (stack.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    @Override
    public Optional<ShopClickStep> findStartPageQuickSearchClick(
            AbstractContainerMenu menu, ItemStack sample, boolean sell) {
        return findLowerInventorySampleSlot(menu, sample)
                .map(slot -> new ShopClickStep(
                        slot,
                        sell ? 1 : 0,
                        ContainerInput.PICKUP,
                        0,
                        sell ? "StartPage 背包右键跳转最优收购店" : "StartPage 背包左键跳转最优售卖店"));
    }

    @Override
    public Optional<ShopClickStep> findShopPageQuickSearchClick(AbstractContainerMenu menu, ItemStack sample) {
        return findLowerInventorySampleSlot(menu, sample)
                .map(slot -> new ShopClickStep(
                        slot, 0, ContainerInput.PICKUP, 0, "Shop 背包点击跳页检索"));
    }

    @Override
    public Optional<ShopClickStep> findOpenTradeClick(AbstractContainerMenu menu, ItemStack sample) {
        return findOpenTradeClick(menu, sample, null);
    }

    @Override
    public Optional<ShopClickStep> findOpenTradeClick(
            AbstractContainerMenu menu, ItemStack sample, @Nullable ShopServerProfile.CachedShopItem cached) {
        return findChestTradeItemSlot(menu, sample, cached);
    }

    public static Optional<ShopClickStep> findChestTradeItemSlot(
            AbstractContainerMenu menu, ItemStack sample, @Nullable ShopServerProfile.CachedShopItem cached) {
        int topSize = getTopSize(menu);
        int limit = Math.min(SHOP_ITEM_SLOTS, Math.min(topSize, menu.slots.size()));
        for (int i = 0; i < limit; i++) {
            ItemStack stack = menu.getSlot(i).getItem();
            if (isFillerOrPlaceholder(stack)) {
                continue;
            }
            if (ShopItemMatcher.matchesCachedTarget(stack, sample, cached)) {
                return Optional.of(new ShopClickStep(
                        i, 0, ContainerInput.PICKUP, 0, "打开商品交易窗 slot=" + i));
            }
        }
        return Optional.empty();
    }

    @Override
    public Optional<ShopClickStep> planTradeClick(AbstractContainerMenu menu, boolean sell, int remainingAmount) {
        if (ViewBuySellShopAdapter.isTradeWindow("", menu)) {
            return ViewBuySellShopAdapter.INSTANCE.planTradeClick(menu, sell, remainingAmount);
        }
        if (remainingAmount <= 0 || getTopSize(menu) != TRADE_TOP_SIZE) {
            return Optional.empty();
        }
        int start = sell ? TRADE_SELL_START : TRADE_BUY_START;
        int end = sell ? TRADE_SELL_END : TRADE_BUY_END;
        int bestSlot = -1;
        int bestAmount = 0;
        for (int slot = start; slot <= end && slot < menu.slots.size(); slot++) {
            ItemStack stack = menu.getSlot(slot).getItem();
            if (stack.isEmpty()) {
                continue;
            }
            int amount = stack.getCount();
            if (amount > 0 && amount <= remainingAmount && amount > bestAmount) {
                bestAmount = amount;
                bestSlot = slot;
            }
        }
        if (bestSlot < 0) {
            return Optional.empty();
        }
        return Optional.of(new ShopClickStep(
                bestSlot,
                0,
                ContainerInput.PICKUP,
                bestAmount,
                (sell ? "出售 " : "购买 ") + bestAmount + " 个 (slot=" + bestSlot + ")"));
    }

    @Override
    public Optional<ShopClickStep> planSellClick(
            AbstractContainerMenu menu, int remainingAmount, int inventoryTotal) {
        if (ViewBuySellShopAdapter.isTradeWindow("", menu)) {
            return ViewBuySellShopAdapter.INSTANCE.planSellClick(menu, remainingAmount, inventoryTotal);
        }
        return planTradeClick(menu, true, remainingAmount);
    }

    @Override
    public Optional<ShopClickStep> planBuyClick(
            AbstractContainerMenu menu, int remainingAmount, int freeCapacity, boolean allowBuyAll) {
        if (ViewBuySellShopAdapter.isTradeWindow("", menu)) {
            return ViewBuySellShopAdapter.INSTANCE.planBuyClick(
                    menu, remainingAmount, freeCapacity, allowBuyAll);
        }
        int effective = freeCapacity > 0 ? Math.min(remainingAmount, freeCapacity) : remainingAmount;
        return planTradeClick(menu, false, effective);
    }

    @Override
    public boolean isTradingTarget(AbstractContainerMenu menu, ItemStack sample) {
        return isTradingTarget(menu, sample, null);
    }

    @Override
    public boolean isTradingTarget(
            AbstractContainerMenu menu, ItemStack sample, @Nullable ShopServerProfile.CachedShopItem cached) {
        if (ViewBuySellShopAdapter.isTradeWindow("", menu)) {
            return ViewBuySellShopAdapter.INSTANCE.isTradingTarget(menu, sample, cached);
        }
        if (getTopSize(menu) != TRADE_TOP_SIZE) {
            return false;
        }
        for (int i = TRADE_SELL_START; i <= TRADE_SELL_END; i++) {
            ItemStack stack = menu.getSlot(i).getItem();
            if (!stack.isEmpty() && ShopItemMatcher.matchesCachedTarget(stack, sample, cached)) {
                return true;
            }
        }
        for (int i = TRADE_BUY_START; i <= TRADE_BUY_END; i++) {
            ItemStack stack = menu.getSlot(i).getItem();
            if (!stack.isEmpty() && ShopItemMatcher.matchesCachedTarget(stack, sample, cached)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public Optional<ShopClickStep> nextPageClick(AbstractContainerMenu menu) {
        if (getTopSize(menu) == SHOP_TOP_SIZE && !menu.getSlot(SHOP_PAGE_SLOT).getItem().isEmpty()) {
            return Optional.of(new ShopClickStep(
                    SHOP_PAGE_SLOT, 1, ContainerInput.PICKUP, 0, "商店下一页"));
        }
        return Optional.empty();
    }

    @Override
    public Optional<ShopClickStep> prevPageClick(AbstractContainerMenu menu) {
        if (getTopSize(menu) == SHOP_TOP_SIZE && !menu.getSlot(SHOP_PAGE_SLOT).getItem().isEmpty()) {
            return Optional.of(new ShopClickStep(
                    SHOP_PAGE_SLOT, 0, ContainerInput.PICKUP, 0, "商店上一页"));
        }
        return Optional.empty();
    }

    @Override
    public Optional<ShopClickStep> backClick(AbstractContainerMenu menu, ShopScreenKind kind) {
        if (ViewBuySellShopAdapter.isTradeWindow("", menu)) {
            return ViewBuySellShopAdapter.INSTANCE.backClick(menu, kind);
        }
        int topSize = getTopSize(menu);
        if (kind == ShopScreenKind.TRADE_WINDOW && topSize == TRADE_TOP_SIZE) {
            return Optional.of(new ShopClickStep(
                    TRADE_CLOSE_SLOT, 0, ContainerInput.PICKUP, 0, "退出交易窗返回商店页"));
        }
        if (kind == ShopScreenKind.SHOP_PAGE && topSize == SHOP_TOP_SIZE) {
            return Optional.of(new ShopClickStep(
                    SHOP_CLOSE_SLOT, 0, ContainerInput.PICKUP, 0, "关闭商店页返回首页"));
        }
        return Optional.empty();
    }

    @Override
    public List<ShopServerProfile.CachedShopItem> extractCatalogItems(String rawTitle, AbstractContainerMenu menu) {
        if (classify(rawTitle, menu) != ShopScreenKind.SHOP_PAGE) {
            return new ArrayList<>();
        }
        return extractChestCatalogItems(rawTitle, menu);
    }

    @Override
    public Optional<ShopServerProfile.CachedShopItem> extractTradeWindowMetadata(
            String rawTitle, AbstractContainerMenu menu) {
        if (ViewBuySellShopAdapter.isTradeWindow(rawTitle, menu)) {
            return ViewBuySellShopAdapter.INSTANCE.extractTradeWindowMetadata(rawTitle, menu);
        }
        if (getTopSize(menu) != TRADE_TOP_SIZE || !isTradeWindow(menu)) {
            return Optional.empty();
        }
        ItemStack sample = ItemStack.EMPTY;
        double buyPrice = -1.0D;
        double sellPrice = -1.0D;
        List<String> lore = new ArrayList<>();
        for (int i = TRADE_SELL_START; i <= TRADE_SELL_END && i < menu.slots.size(); i++) {
            ItemStack st = menu.getSlot(i).getItem();
            if (st.isEmpty()) {
                continue;
            }
            if (sample.isEmpty()) {
                sample = st;
                lore.addAll(ShopItemMatcher.extractLoreLines(st, 3));
            }
            if (sellPrice < 0.0D) {
                sellPrice = ShopItemMatcher.parseUnitPriceFromTradeButton(st, st.getCount());
            }
        }
        for (int i = TRADE_BUY_START; i <= TRADE_BUY_END && i < menu.slots.size(); i++) {
            ItemStack st = menu.getSlot(i).getItem();
            if (st.isEmpty()) {
                continue;
            }
            if (sample.isEmpty()) {
                sample = st;
                lore.addAll(ShopItemMatcher.extractLoreLines(st, 3));
            }
            if (buyPrice < 0.0D) {
                buyPrice = ShopItemMatcher.parseUnitPriceFromTradeButton(st, st.getCount());
            }
        }
        if (sample.isEmpty()) {
            return Optional.empty();
        }
        ShopServerProfile.CachedShopItem meta = new ShopServerProfile.CachedShopItem();
        meta.cacheKey = ShopItemMatcher.toCacheKey(sample);
        meta.itemId = ShopItemMatcher.getItemId(sample);
        String sfId = ShopItemMatcher.getSlimefunId(sample);
        meta.slimefunId = sfId == null ? "" : sfId;
        meta.displayName = ShopItemMatcher.stripColor(sample.getHoverName().getString()).trim();
        meta.buyPrice = buyPrice;
        meta.sellPrice = sellPrice;
        meta.loreLines = lore;
        meta.updatedAtEpochMs = System.currentTimeMillis();
        return Optional.of(meta);
    }

    public static List<ShopServerProfile.CachedShopItem> extractChestCatalogItems(
            String rawTitle, AbstractContainerMenu menu) {
        List<ShopServerProfile.CachedShopItem> result = new ArrayList<>();
        String shopTitle = ShopItemMatcher.stripColor(rawTitle).trim();
        long now = System.currentTimeMillis();
        int limit = Math.min(SHOP_ITEM_SLOTS, menu.slots.size());
        for (int i = 0; i < limit; i++) {
            ItemStack stack = menu.getSlot(i).getItem();
            if (isFillerOrPlaceholder(stack)) {
                continue;
            }
            ShopServerProfile.CachedShopItem entry = new ShopServerProfile.CachedShopItem();
            entry.cacheKey = ShopItemMatcher.toCacheKey(stack);
            entry.itemId = ShopItemMatcher.getItemId(stack);
            String sfId = ShopItemMatcher.getSlimefunId(stack);
            entry.slimefunId = sfId == null ? "" : sfId;
            entry.displayName = ShopItemMatcher.stripColor(stack.getHoverName().getString()).trim();
            entry.shopTitle = shopTitle;
            entry.slotIndex = i;
            entry.loreLines = ShopItemMatcher.extractLoreLines(stack, 8);
            double[] prices = ShopItemMatcher.parsePricesFromLore(entry.loreLines);
            entry.buyPrice = prices[0];
            entry.sellPrice = prices[1];
            entry.updatedAtEpochMs = now;
            result.add(entry);
        }
        return result;
    }

    public static Optional<Integer> findLowerInventorySampleSlot(AbstractContainerMenu menu, ItemStack sample) {
        int topSize = getTopSize(menu);
        for (int i = topSize; i < menu.slots.size(); i++) {
            Slot slot = menu.getSlot(i);
            ItemStack stack = slot.getItem();
            if (!stack.isEmpty() && ShopItemMatcher.sameTradeItem(stack, sample)) {
                return Optional.of(i);
            }
        }
        return Optional.empty();
    }

    public static boolean isFillerOrPlaceholder(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return true;
        }
        // 管理员在空槽看到的玻璃板提示或空白背景板跳过
        String plain = ShopItemMatcher.stripColor(stack.getHoverName().getString()).trim();
        if (!plain.isEmpty()) {
            return false;
        }
        String itemPath = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        return itemPath.endsWith("stained_glass_pane");
    }
}
