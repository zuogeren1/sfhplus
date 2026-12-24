package me.zuogeren.slimefunhelperplus.module.litematica.mixin;

import me.zuogeren.slimefunhelperplus.module.settings.PluginSettingsModule;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * 适配 {@code Litematica-Printer (Hana) RC14+}：发包逻辑从 {@code ActionManager#sendQueue}
 * 拆到了静态辅助类 {@code QueuedClickDispatch#sendQueue}。
 * 开启「放置使用数据包」时将 {@code localPrediction} 改为 {@code false} 直接发包。
 */
@Pseudo
@Mixin(targets = "me.aleksilassila.litematica.printer.printer.QueuedClickDispatch", remap = false)
public abstract class PrinterQueuedClickDispatchMixin {
    @ModifyArg(
            method =
                    "sendQueue(Lme/aleksilassila/litematica/printer/printer/ActionManager;Lnet/minecraft/client/player/LocalPlayer;)Lme/aleksilassila/litematica/printer/printer/ActionManager$SendResult;",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lme/aleksilassila/litematica/printer/mixin_extension/MultiPlayerGameModeExtension;litematica_printer$useItemOn(ZLnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"),
            index = 0,
            require = 0)
    private static boolean sfhplus$modifyPlaceUsePacketPrediction(boolean localPrediction) {
        return PluginSettingsModule.isPrinterPlaceUsePacketEnabled() ? false : localPrediction;
    }
}
