package me.zuogeren.slimefunhelperplus.module.jei.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.zuogeren.slimefunhelperplus.module.settings.PluginSettingsModule;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandlerHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 放行 {@code PlayerRecipeTransferHandler}（背包 2×2 合成格）的服务端支持检查，
 * 让其委派给 {@link BasicRecipeTransferHandlerMixin} 执行客户端本地校验与搬运。
 */
@Pseudo
@Mixin(targets = "mezz.jei.library.transfer.PlayerRecipeTransferHandler", remap = false)
public abstract class PlayerRecipeTransferHandlerMixin {
    @WrapOperation(
            method = {
                "transferRecipe(Lnet/minecraft/world/inventory/InventoryMenu;Lnet/minecraft/world/item/crafting/RecipeHolder;Lmezz/jei/api/gui/ingredient/IRecipeSlotsView;Lnet/minecraft/world/entity/player/Player;ZZ)Lmezz/jei/api/recipe/transfer/IRecipeTransferError;",
                "transferRecipe(Lmezz/jei/api/recipe/transfer/IRecipeTransferContext;Z)Lmezz/jei/api/recipe/transfer/IRecipeTransferError;"
            },
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lmezz/jei/api/recipe/transfer/IRecipeTransferHandlerHelper;recipeTransferHasServerSupport()Z"),
            require = 0)
    private boolean sfhplus$allowPlayerGridClientTransfer(
            IRecipeTransferHandlerHelper helper, Operation<Boolean> original) {
        if (original.call(helper)) {
            return true;
        }
        return PluginSettingsModule.isJeiClientTransferEnabled();
    }
}
