package me.zuogeren.slimefunhelperplus.module.litematica.fetch;

import me.matl114.managers.config.ConfigEnum;

/** 快捷潜影盒联动打开模式，对应 Hana 分支打印机的两种开启策略。 */
public enum QuickShulkerMode implements ConfigEnum {
    CLICK_SLOT,
    INVOKE;

    @Override
    public String getConfigEnumType() {
        return "sfhplus_litematica_fetch_quickshulker_mode";
    }
}
