package me.zuogeren.slimefunhelperplus.module.quickmenu.mixin;

import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;

/**
 * Quick Menu (Renewed) 为可选联动模组：仅当客户端已安装 {@code quickmenu} 时才加载对应 Mixin。
 */
public class QuickMenuMixinPlugin implements IMixinConfigPlugin {
    private boolean quickMenuLoaded;

    @Override
    public void onLoad(String mixinPackage) {
        quickMenuLoaded = FabricLoader.getInstance().isModLoaded("quickmenu");
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return quickMenuLoaded;
    }
}
