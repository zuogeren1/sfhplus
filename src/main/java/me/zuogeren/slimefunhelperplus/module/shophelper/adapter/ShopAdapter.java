package me.zuogeren.slimefunhelperplus.module.shophelper.adapter;

import java.util.List;
import java.util.Optional;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopPluginType;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerProfile;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 商店插件适配器抽象接口。
 *
 * <p>不同服务器的商店插件（如 DynamicShop、EconomyShopGUI 等）通过实现本接口接入同一套静默状态机，
 * 使入口录制、服务器隔离缓存与快捷出售/购买逻辑与具体插件解耦。
 */
public interface ShopAdapter {

    ShopPluginType pluginType();

    /** 识别当前容器菜单所属的界面阶段。 */
    ShopScreenKind classify(String rawTitle, AbstractContainerMenu menu);

    /** 在首页（StartPage）寻找可用于下层背包检索跳转的槽位点击动作。 */
    Optional<ShopClickStep> findStartPageQuickSearchClick(
            AbstractContainerMenu menu, ItemStack sample, boolean sell);

    /** 在商店商品页内寻找可用于下层背包检索跳页的槽位点击动作。 */
    Optional<ShopClickStep> findShopPageQuickSearchClick(AbstractContainerMenu menu, ItemStack sample);

    /** 在商品展示区（如 0..44）中查找匹配目标物品的槽位并生成打开交易窗的点击。 */
    Optional<ShopClickStep> findOpenTradeClick(AbstractContainerMenu menu, ItemStack sample);

    /** 带缓存条目的商品匹配重载，可精确区分粘液科技物品与自定义命名物品。 */
    default Optional<ShopClickStep> findOpenTradeClick(
            AbstractContainerMenu menu, ItemStack sample, @Nullable ShopServerProfile.CachedShopItem cached) {
        return findOpenTradeClick(menu, sample);
    }

    /** 在单品交易窗（ItemTrade）内按剩余目标数量挑出最合适的买/卖按钮。 */
    Optional<ShopClickStep> planTradeClick(AbstractContainerMenu menu, boolean sell, int remainingAmount);

    /**
     * 在单品交易窗内规划一次出售点击；当目标需卖出数量覆盖当前背包全部同类物品时，
     * 支持“出售全部”按钮的适配器可直接返回一键全卖按钮。
     */
    default Optional<ShopClickStep> planSellClick(
            AbstractContainerMenu menu, int remainingAmount, int inventoryTotal) {
        return planTradeClick(menu, true, remainingAmount);
    }

    /**
     * 在单品交易窗内规划一次购买点击；当需要买满背包或目标数量超过背包剩余可放容量时，
     * 支持“购买全部”按钮的适配器可直接返回一键全买按钮。
     */
    default Optional<ShopClickStep> planBuyClick(
            AbstractContainerMenu menu, int remainingAmount, int freeCapacity, boolean allowBuyAll) {
        int effective = freeCapacity > 0 ? Math.min(remainingAmount, freeCapacity) : remainingAmount;
        return planTradeClick(menu, false, effective);
    }

    /** 判断当前交易窗是否正处于目标物品的交易界面。 */
    boolean isTradingTarget(AbstractContainerMenu menu, ItemStack sample);

    default boolean isTradingTarget(
            AbstractContainerMenu menu, ItemStack sample, @Nullable ShopServerProfile.CachedShopItem cached) {
        return isTradingTarget(menu, sample);
    }

    /** 翻到下一页商品列表的点击动作。 */
    Optional<ShopClickStep> nextPageClick(AbstractContainerMenu menu);

    /** 翻到上一页商品列表的点击动作。 */
    Optional<ShopClickStep> prevPageClick(AbstractContainerMenu menu);

    /** 从当前界面返回上一级或首页的点击动作。 */
    Optional<ShopClickStep> backClick(AbstractContainerMenu menu, ShopScreenKind kind);

    /** 提取当前商店页中可供缓存的商品条目。 */
    List<ShopServerProfile.CachedShopItem> extractCatalogItems(String rawTitle, AbstractContainerMenu menu);

    /** 从二级交易窗（如查看|购买/出售、DynamicShop ItemTrade）提取物品单价与说明 Lore。 */
    default Optional<ShopServerProfile.CachedShopItem> extractTradeWindowMetadata(
            String rawTitle, AbstractContainerMenu menu) {
        return Optional.empty();
    }
}
