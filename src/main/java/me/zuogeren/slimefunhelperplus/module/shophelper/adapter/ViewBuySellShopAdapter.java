package me.zuogeren.slimefunhelperplus.module.shophelper.adapter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopPluginType;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerProfile;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

/**
 * 「查看 | 购买 / 出售」风格 54 格翻页商店与二级交易窗适配器。
 *
 * <p>典型布局：
 * <ul>
 *   <li>商店列表页：54 格箱子，{@code 0..44} 为商品，底栏 {@code 47}=上一页、{@code 51}=下一页；</li>
 *   <li>二级交易窗（如 {@code 查看 | 购买 / 出售}）：54 格箱子，首行 {@code 0..8} 全空，
 *       第 2..4 行中列（{@code 13/22/31}）为数量示例，左列（{@code 12/21/30}）绿玻璃为购买，
 *       右列（{@code 14/23/32}）红玻璃为出售，底栏 {@code 46/52} 屏障为返回。</li>
 * </ul>
 */
public class ViewBuySellShopAdapter implements ShopAdapter {
    public static final ViewBuySellShopAdapter INSTANCE = new ViewBuySellShopAdapter();

    private static final int CHEST_54 = 54;
    private static final int SHOP_ITEM_SLOTS = 45;
    private static final int DEFAULT_PREV_SLOT = 47;
    private static final int DEFAULT_NEXT_SLOT = 51;
    private static final int[] TRADE_ROWS = {1, 2, 3};
    private static final int BACK_BARRIER_LEFT = 46;
    private static final int BACK_BARRIER_RIGHT = 52;
    private static final int BUY_ALL_CHEST_SLOT = 39;
    private static final int SELL_ALL_CHEST_SLOT = 41;

    @Override
    public ShopPluginType pluginType() {
        return ShopPluginType.VIEW_BUY_SELL;
    }

    @Override
    public ShopScreenKind classify(String rawTitle, AbstractContainerMenu menu) {
        if (!(menu instanceof ChestMenu)) {
            return ShopScreenKind.UNKNOWN;
        }
        if (isTradeWindow(rawTitle, menu)) {
            return ShopScreenKind.TRADE_WINDOW;
        }
        int topSize = DynamicShopAdapter.getTopSize(menu);
        if (topSize == CHEST_54 && isShopListWindow(menu)) {
            return ShopScreenKind.SHOP_PAGE;
        }
        if (topSize > 0 && topSize % 9 == 0) {
            return ShopScreenKind.START_PAGE;
        }
        return ShopScreenKind.UNKNOWN;
    }

    public static boolean isTradeWindow(String rawTitle, AbstractContainerMenu menu) {
        if (DynamicShopAdapter.getTopSize(menu) != CHEST_54 || menu.slots.size() < CHEST_54) {
            return false;
        }
        for (int i = 0; i < 9; i++) {
            if (!menu.getSlot(i).getItem().isEmpty()) {
                return false;
            }
        }
        for (int row : TRADE_ROWS) {
            ItemStack center = menu.getSlot(row * 9 + 4).getItem();
            if (center.isEmpty()) {
                continue;
            }
            ItemStack buyBtn = menu.getSlot(row * 9 + 3).getItem();
            ItemStack sellBtn = menu.getSlot(row * 9 + 5).getItem();
            if (isBuyButton(buyBtn) || isSellButton(sellBtn)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isShopListWindow(AbstractContainerMenu menu) {
        if (menu.slots.size() < CHEST_54) {
            return false;
        }
        boolean hasNavOrCenterControl =
                DynamicShopAdapter.isGuiControlOrFiller(menu.getSlot(DEFAULT_PREV_SLOT).getItem())
                        || DynamicShopAdapter.isGuiControlOrFiller(menu.getSlot(DEFAULT_NEXT_SLOT).getItem())
                        || DynamicShopAdapter.isGuiControlOrFiller(menu.getSlot(49).getItem());
        if (!hasNavOrCenterControl) {
            return false;
        }
        int uiSlots = 0;
        for (int i = SHOP_ITEM_SLOTS; i < CHEST_54; i++) {
            ItemStack stack = menu.getSlot(i).getItem();
            if (stack.isEmpty()) {
                continue;
            }
            if (!DynamicShopAdapter.isGuiControlOrFiller(stack)) {
                return false;
            }
            uiSlots++;
        }
        return uiSlots >= 2;
    }

    @Override
    public Optional<ShopClickStep> findStartPageQuickSearchClick(
            AbstractContainerMenu menu, ItemStack sample, boolean sell) {
        return Optional.empty();
    }

    @Override
    public Optional<ShopClickStep> findShopPageQuickSearchClick(AbstractContainerMenu menu, ItemStack sample) {
        return Optional.empty();
    }

    @Override
    public Optional<ShopClickStep> findOpenTradeClick(AbstractContainerMenu menu, ItemStack sample) {
        return findOpenTradeClick(menu, sample, null);
    }

    @Override
    public Optional<ShopClickStep> findOpenTradeClick(
            AbstractContainerMenu menu, ItemStack sample, @Nullable ShopServerProfile.CachedShopItem cached) {
        return DynamicShopAdapter.findChestTradeItemSlot(menu, sample, cached);
    }

    @Override
    public Optional<ShopClickStep> planTradeClick(AbstractContainerMenu menu, boolean sell, int remainingAmount) {
        return planTradeClickInternal(menu, sell, remainingAmount, -1, false);
    }

    @Override
    public Optional<ShopClickStep> planSellClick(
            AbstractContainerMenu menu, int remainingAmount, int inventoryTotal) {
        return planTradeClickInternal(menu, true, remainingAmount, inventoryTotal, false);
    }

    @Override
    public Optional<ShopClickStep> planBuyClick(
            AbstractContainerMenu menu, int remainingAmount, int freeCapacity, boolean allowBuyAll) {
        int effective = freeCapacity > 0 ? Math.min(remainingAmount, freeCapacity) : remainingAmount;
        return planTradeClickInternal(menu, false, effective, freeCapacity, allowBuyAll);
    }

    private Optional<ShopClickStep> planTradeClickInternal(
            AbstractContainerMenu menu,
            boolean sell,
            int remainingAmount,
            int capacityOrTotal,
            boolean allowBuyAll) {
        if (remainingAmount <= 0 || !isTradeWindow("", menu)) {
            return Optional.empty();
        }
        int bestSlot = -1;
        int bestAmount = 0;
        for (int row : TRADE_ROWS) {
            ItemStack center = menu.getSlot(row * 9 + 4).getItem();
            if (center.isEmpty()) {
                continue;
            }
            int actionSlot = row * 9 + (sell ? 5 : 3);
            ItemStack btn = menu.getSlot(actionSlot).getItem();
            boolean valid = sell ? isSellButton(btn) : isBuyButton(btn);
            if (!valid) {
                continue;
            }
            int amount = center.getCount();
            if (amount > 0 && amount <= remainingAmount && amount > bestAmount) {
                bestAmount = amount;
                bestSlot = actionSlot;
            }
        }
        // 第 5 行左右两个箱子分别对应「全买（买满背包 slot=39）」与「全卖（卖空背包 slot=41）」
        if (!sell && allowBuyAll && capacityOrTotal > 0 && isActionChestSlot(menu, false)) {
            return Optional.of(new ShopClickStep(
                    BUY_ALL_CHEST_SLOT,
                    0,
                    ContainerInput.PICKUP,
                    capacityOrTotal,
                    "购买全部填满背包 " + capacityOrTotal + " 个 (slot=39)"));
        }
        if (sell
                && capacityOrTotal > 0
                && remainingAmount >= capacityOrTotal
                && capacityOrTotal > bestAmount
                && isActionChestSlot(menu, true)) {
            return Optional.of(new ShopClickStep(
                    SELL_ALL_CHEST_SLOT,
                    0,
                    ContainerInput.PICKUP,
                    capacityOrTotal,
                    "出售背包全部 " + capacityOrTotal + " 个 (slot=41)"));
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

    private static boolean isActionChestSlot(AbstractContainerMenu menu, boolean sell) {
        int slot = sell ? SELL_ALL_CHEST_SLOT : BUY_ALL_CHEST_SLOT;
        if (menu.slots.size() <= slot) {
            return false;
        }
        ItemStack chest = menu.getSlot(slot).getItem();
        if (!chest.is(Items.CHEST)) {
            return false;
        }
        int colOffset = sell ? 5 : 3;
        for (int row : TRADE_ROWS) {
            ItemStack btn = menu.getSlot(row * 9 + colOffset).getItem();
            if (sell ? isSellButton(btn) : isBuyButton(btn)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean isTradingTarget(AbstractContainerMenu menu, ItemStack sample) {
        return isTradingTarget(menu, sample, null);
    }

    @Override
    public boolean isTradingTarget(
            AbstractContainerMenu menu, ItemStack sample, @Nullable ShopServerProfile.CachedShopItem cached) {
        if (!isTradeWindow("", menu)) {
            return false;
        }
        for (int row : TRADE_ROWS) {
            ItemStack center = menu.getSlot(row * 9 + 4).getItem();
            if (!center.isEmpty() && ShopItemMatcher.matchesCachedTarget(center, sample, cached)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public Optional<ShopClickStep> nextPageClick(AbstractContainerMenu menu) {
        if (DynamicShopAdapter.getTopSize(menu) == CHEST_54
                && !menu.getSlot(DEFAULT_NEXT_SLOT).getItem().isEmpty()) {
            return Optional.of(new ShopClickStep(
                    DEFAULT_NEXT_SLOT, 0, ContainerInput.PICKUP, 0, "商店下一页 slot=51"));
        }
        return Optional.empty();
    }

    @Override
    public Optional<ShopClickStep> prevPageClick(AbstractContainerMenu menu) {
        if (DynamicShopAdapter.getTopSize(menu) == CHEST_54
                && !menu.getSlot(DEFAULT_PREV_SLOT).getItem().isEmpty()) {
            return Optional.of(new ShopClickStep(
                    DEFAULT_PREV_SLOT, 0, ContainerInput.PICKUP, 0, "商店上一页 slot=47"));
        }
        return Optional.empty();
    }

    @Override
    public Optional<ShopClickStep> backClick(AbstractContainerMenu menu, ShopScreenKind kind) {
        if (DynamicShopAdapter.getTopSize(menu) != CHEST_54) {
            return Optional.empty();
        }
        if (kind == ShopScreenKind.TRADE_WINDOW) {
            if (menu.getSlot(BACK_BARRIER_LEFT).getItem().is(Items.BARRIER)) {
                return Optional.of(new ShopClickStep(
                        BACK_BARRIER_LEFT, 0, ContainerInput.PICKUP, 0, "返回商店列表 slot=46"));
            }
            if (menu.getSlot(BACK_BARRIER_RIGHT).getItem().is(Items.BARRIER)) {
                return Optional.of(new ShopClickStep(
                        BACK_BARRIER_RIGHT, 0, ContainerInput.PICKUP, 0, "返回商店列表 slot=52"));
            }
        }
        return Optional.empty();
    }

    @Override
    public List<ShopServerProfile.CachedShopItem> extractCatalogItems(String rawTitle, AbstractContainerMenu menu) {
        if (classify(rawTitle, menu) != ShopScreenKind.SHOP_PAGE) {
            return Collections.emptyList();
        }
        return DynamicShopAdapter.extractChestCatalogItems(rawTitle, menu);
    }

    @Override
    public Optional<ShopServerProfile.CachedShopItem> extractTradeWindowMetadata(
            String rawTitle, AbstractContainerMenu menu) {
        if (!isTradeWindow(rawTitle, menu)) {
            return Optional.empty();
        }
        ItemStack centerSample = ItemStack.EMPTY;
        for (int row : TRADE_ROWS) {
            ItemStack candidate = menu.getSlot(row * 9 + 4).getItem();
            if (!candidate.isEmpty()) {
                centerSample = candidate;
                break;
            }
        }
        if (centerSample.isEmpty()) {
            return Optional.empty();
        }
        ShopServerProfile.CachedShopItem meta = new ShopServerProfile.CachedShopItem();
        meta.cacheKey = ShopItemMatcher.toCacheKey(centerSample);
        meta.itemId = ShopItemMatcher.getItemId(centerSample);
        String sfId = ShopItemMatcher.getSlimefunId(centerSample);
        meta.slimefunId = sfId == null ? "" : sfId;
        meta.displayName = ShopItemMatcher.stripColor(centerSample.getHoverName().getString()).trim();
        meta.updatedAtEpochMs = System.currentTimeMillis();

        List<String> collectedLore = new ArrayList<>();
        for (int row : TRADE_ROWS) {
            ItemStack center = menu.getSlot(row * 9 + 4).getItem();
            int tier = center.isEmpty() ? 1 : Math.max(1, center.getCount());
            ItemStack buyBtn = menu.getSlot(row * 9 + 3).getItem();
            if (isBuyButton(buyBtn)) {
                if (meta.buyPrice < 0.0D) {
                    meta.buyPrice = ShopItemMatcher.parseUnitPriceFromTradeButton(buyBtn, tier);
                }
                if (row == 1) {
                    collectedLore.addAll(ShopItemMatcher.extractLoreLines(buyBtn, 3));
                }
            }
            ItemStack sellBtn = menu.getSlot(row * 9 + 5).getItem();
            if (isSellButton(sellBtn)) {
                if (meta.sellPrice < 0.0D) {
                    meta.sellPrice = ShopItemMatcher.parseUnitPriceFromTradeButton(sellBtn, tier);
                }
                if (row == 1) {
                    collectedLore.addAll(ShopItemMatcher.extractLoreLines(sellBtn, 3));
                }
            }
        }
        meta.loreLines = collectedLore;
        return Optional.of(meta);
    }

    private static boolean isSellButton(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        String path = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        if (path.contains("red") && path.contains("glass")) {
            return true;
        }
        String name = ShopItemMatcher.stripColor(stack.getHoverName().getString()).toLowerCase(Locale.ROOT);
        return (name.contains("出售") || name.contains("卖出") || name.contains("sell"))
                && !name.contains("购买")
                && !name.contains("buy");
    }

    private static boolean isBuyButton(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        String path = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        if ((path.contains("lime") || path.contains("green")) && path.contains("glass")) {
            return true;
        }
        String name = ShopItemMatcher.stripColor(stack.getHoverName().getString()).toLowerCase(Locale.ROOT);
        return (name.contains("购买") || name.contains("买入") || name.contains("buy"))
                && !name.contains("出售")
                && !name.contains("sell");
    }
}
