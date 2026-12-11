package me.zuogeren.slimefunhelperplus.module.litematica.mixin;

import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;

/**
 * Litematica（投影）与 MaLiLib 为可选联动模组：仅当二者均已安装时加载投影材料列表联动 Mixin。
 */
public class LitematicaMixinPlugin implements IMixinConfigPlugin {
    private boolean litematicaLoaded;

    @Override
    public void onLoad(String mixinPackage) {
        FabricLoader loader = FabricLoader.getInstance();
        litematicaLoaded = loader.isModLoaded("litematica") && loader.isModLoaded("malilib");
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
        return litematicaLoaded;
    }
}
