package me.zuogeren.slimefunhelperplus.module.shophelper;

import me.matl114.managers.config.ConfigEnum;

/** 当前服务器所使用的商店插件类型（可在配置下拉菜单切换）。 */
public enum ShopPluginType implements ConfigEnum {
    DYNAMIC_SHOP,
    VIEW_BUY_SELL;

    @Override
    public String getConfigEnumType() {
        return "sfhplus_shop_plugin";
    }
}
