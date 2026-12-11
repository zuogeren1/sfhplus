package me.zuogeren.slimefunhelperplus.module.shophelper.jei;

import mezz.jei.api.IModPlugin;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

/**
 * JEI 可选联动插件入口。
 *
 * <p>新版服务端不再向客户端同步完整配方表，JEI 通过自身的 {@code IRecipeManager} 保存可用合成配方；
 * 当客户端安装了 JEI 时由 Fabric {@code jei_mod_plugin} 入口自动拉起并缓存 {@link IJeiRuntime}。
 */
public final class ShopHelperJeiPlugin implements IModPlugin {
    private static final Identifier UID = Identifier.fromNamespaceAndPath("slimefunhelperplus", "shop_helper");
    private static volatile @Nullable IJeiRuntime runtime;

    @Override
    public Identifier getPluginUid() {
        return UID;
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime jeiRuntime) {
        runtime = jeiRuntime;
    }

    @Override
    public void onRuntimeUnavailable() {
        runtime = null;
    }

    @Nullable
    public static IJeiRuntime runtime() {
        return runtime;
    }
}
