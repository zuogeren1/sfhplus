package me.zuogeren.slimefunhelperplus.module.litematica.mixin;

import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;

/**
 * Litematica（投影）与 MaLiLib 为可选联动模组：仅当二者均已安装时加载投影材料列表联动 Mixin。
 */
public class LitematicaMixinPlugin implements IMixinConfigPlugin {
    private boolean litematicaLoaded;
    private boolean printerLoaded;
    private boolean hanaPrinterBranch;

    @Override
    public void onLoad(String mixinPackage) {
        FabricLoader loader = FabricLoader.getInstance();
        litematicaLoaded = loader.isModLoaded("litematica") && loader.isModLoaded("malilib");
        printerLoaded = litematicaLoaded && loader.isModLoaded("litematica-printer");
        ClassLoader cl = LitematicaMixinPlugin.class.getClassLoader();
        hanaPrinterBranch = printerLoaded
                && cl != null
                && cl.getResource("me/aleksilassila/litematica/printer/runtime/RuntimeAccess.class") != null
                && cl.getResource(
                        "me/aleksilassila/litematica/printer/mixin_extension/MultiPlayerGameModeExtension.class")
                        != null
                && cl.getResource("me/aleksilassila/litematica/printer/printer/ActionManager.class") != null;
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
        if (mixinClassName != null
                && (mixinClassName.endsWith("PrinterActionManagerMixin")
                        || mixinClassName.endsWith("PrinterQueuedClickDispatchMixin")
                        || mixinClassName.endsWith("PrinterMineHandlerMixin")
                        || mixinClassName.endsWith("PrinterMineToolDispatchMixin")
                        || mixinClassName.endsWith("PrinterTrenchDiscoveryMixin"))) {
            return hanaPrinterBranch;
        }
        if (mixinClassName != null && mixinClassName.endsWith("PrinterRuntimeMixin")) {
            return printerLoaded;
        }
        return litematicaLoaded;
    }
}
