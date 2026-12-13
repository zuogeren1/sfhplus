package me.zuogeren.slimefunhelperplus.module.litematica.mixin;

import me.zuogeren.slimefunhelperplus.module.settings.PluginSettingsModule;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * 为 {@code Litematica-Printer (Hana)} 分支恢复「放置使用数据包」功能：
 * 将 {@code ActionManager#sendQueue} 调用 {@code litematica_printer$useItemOn}
 * 时硬编码的 {@code localPrediction=true} 改为受插件 Settings 控制（开启后传 {@code false} 直接发包）。
 */
@Pseudo
@Mixin(targets = "me.aleksilassila.litematica.printer.printer.ActionManager", remap = false)
public abstract class PrinterActionManagerMixin {
    @ModifyArg(
            method =
                    "sendQueue(Lnet/minecraft/client/player/LocalPlayer;)Lme/aleksilassila/litematica/printer/printer/ActionManager$SendResult;",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lme/aleksilassila/litematica/printer/mixin_extension/MultiPlayerGameModeExtension;litematica_printer$useItemOn(ZLnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"),
            index = 0,
            require = 0)
    private boolean sfhplus$modifyPlaceUsePacketPrediction(boolean localPrediction) {
        return PluginSettingsModule.isPrinterPlaceUsePacketEnabled() ? false : localPrediction;
    }
}
