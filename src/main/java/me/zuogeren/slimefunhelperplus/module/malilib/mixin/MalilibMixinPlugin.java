package me.zuogeren.slimefunhelperplus.module.malilib.mixin;

import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;

/**
 * MaLiLib 为可选模组：只要安装了 {@code malilib} 且列表编辑窗口类存在即加载快捷填充 Mixin（不依赖 Litematica）。
 */
public class MalilibMixinPlugin implements IMixinConfigPlugin {
    private boolean stringListEditPresent;

    @Override
    public void onLoad(String mixinPackage) {
        if (!FabricLoader.getInstance().isModLoaded("malilib")) {
            return;
        }
        ClassLoader cl = MalilibMixinPlugin.class.getClassLoader();
        if (cl == null) {
            return;
        }
        stringListEditPresent = cl.getResource("fi/dy/masa/malilib/gui/GuiStringListEdit.class") != null
                && cl.getResource("fi/dy/masa/malilib/gui/widgets/WidgetListStringListEdit.class") != null
                && cl.getResource("fi/dy/masa/malilib/config/IConfigStringList.class") != null;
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
        return stringListEditPresent;
    }
}
