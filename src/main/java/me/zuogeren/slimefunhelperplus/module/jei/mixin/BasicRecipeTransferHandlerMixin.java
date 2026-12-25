package me.zuogeren.slimefunhelperplus.module.jei.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.zuogeren.slimefunhelperplus.module.jei.JeiClientRecipeTransfer;
import me.zuogeren.slimefunhelperplus.module.settings.PluginSettingsModule;
import mezz.jei.common.network.IConnectionToServer;
import mezz.jei.common.network.packets.PlayToServerPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 服务端未安装 JEI 时放行 {@code BasicRecipeTransferHandler} 的客户端本地校验，
 * 并将最终发送的配方转移包重定向到客户端模拟点击执行。
 */
@Pseudo
@Mixin(targets = "mezz.jei.library.transfer.BasicRecipeTransferHandler", remap = false)
public abstract class BasicRecipeTransferHandlerMixin {
    @WrapOperation(
            method =
                    "transferRecipeInternal(Lnet/minecraft/world/inventory/AbstractContainerMenu;Ljava/lang/Object;Lmezz/jei/api/gui/ingredient/IRecipeSlotsView;Lnet/minecraft/world/entity/player/Player;ZZLmezz/jei/api/recipe/transfer/IRecipeTransferContext;)Lmezz/jei/api/recipe/transfer/IRecipeTransferError;",
            at = @At(value = "INVOKE", target = "Lmezz/jei/common/network/IConnectionToServer;isJeiOnServer()Z"),
            require = 0)
    private boolean sfhplus$allowLocalTransferCheck(
            IConnectionToServer connection, Operation<Boolean> original) {
        if (original.call(connection)) {
            return true;
        }
        return PluginSettingsModule.isJeiClientTransferEnabled();
    }

    @WrapOperation(
            method =
                    "transferRecipeInternal(Lnet/minecraft/world/inventory/AbstractContainerMenu;Ljava/lang/Object;Lmezz/jei/api/gui/ingredient/IRecipeSlotsView;Lnet/minecraft/world/entity/player/Player;ZZLmezz/jei/api/recipe/transfer/IRecipeTransferContext;)Lmezz/jei/api/recipe/transfer/IRecipeTransferError;",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lmezz/jei/common/network/IConnectionToServer;sendPacketToServer(Lmezz/jei/common/network/packets/PlayToServerPacket;)V"),
            require = 0)
    private void sfhplus$redirectTransferPacket(
            IConnectionToServer connection,
            PlayToServerPacket<?> packet,
            Operation<Void> original) {
        if (connection.isJeiOnServer() || !PluginSettingsModule.isJeiClientTransferEnabled()) {
            original.call(connection, packet);
            return;
        }
        JeiClientRecipeTransfer.handlePacket(packet);
    }
}
