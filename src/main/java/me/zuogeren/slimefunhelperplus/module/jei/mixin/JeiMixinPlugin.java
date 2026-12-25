package me.zuogeren.slimefunhelperplus.module.jei.mixin;

import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;

/**
 * JEI 为可选模组：仅在已安装 JEI 且目标转移处理器类存在时加载纯客户端配方填充 Mixin。
 */
public class JeiMixinPlugin implements IMixinConfigPlugin {
    private boolean basicHandlerPresent;
    private boolean playerHandlerPresent;

    @Override
    public void onLoad(String mixinPackage) {
        if (!FabricLoader.getInstance().isModLoaded("jei")) {
            return;
        }
        ClassLoader cl = JeiMixinPlugin.class.getClassLoader();
        if (cl == null) {
            return;
        }
        basicHandlerPresent = cl.getResource("mezz/jei/library/transfer/BasicRecipeTransferHandler.class") != null
                && cl.getResource("mezz/jei/common/network/IConnectionToServer.class") != null
                && cl.getResource("mezz/jei/common/network/packets/PlayToServerPacket.class") != null;
        playerHandlerPresent = basicHandlerPresent
                && cl.getResource("mezz/jei/library/transfer/PlayerRecipeTransferHandler.class") != null
                && cl.getResource("mezz/jei/api/recipe/transfer/IRecipeTransferHandlerHelper.class") != null;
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
        if (mixinClassName != null && mixinClassName.endsWith("PlayerRecipeTransferHandlerMixin")) {
            return playerHandlerPresent;
        }
        return basicHandlerPresent;
    }
}
