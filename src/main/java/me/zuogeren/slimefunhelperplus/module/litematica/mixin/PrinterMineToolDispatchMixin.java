package me.zuogeren.slimefunhelperplus.module.litematica.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.aleksilassila.litematica.printer.mixin_extension.BlockBreakResult;
import me.aleksilassila.litematica.printer.utils.InteractionUtils;
import me.zuogeren.slimefunhelperplus.module.litematica.mine.PrinterMineDoubleBreakBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 适配 {@code Litematica-Printer (Hana) RC14+} 挖掘双挖：
 * {@code MineHandler} 的检查与持续挖掘调用已迁至 {@code MineToolDispatch}。
 */
@Pseudo
@Mixin(targets = "me.aleksilassila.litematica.printer.handler.handlers.MineToolDispatch", remap = false)
public abstract class PrinterMineToolDispatchMixin {
    @Inject(
            method =
                    "canInspectMineTarget(Lme/aleksilassila/litematica/printer/handler/handlers/MineHandler;Lnet/minecraft/core/BlockPos;)Z",
            at = @At("HEAD"),
            cancellable = true,
            require = 0)
    private static void sfhplus$skipFailBreakTarget(
            @Coerce Object handler, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (PrinterMineDoubleBreakBridge.isSecondaryBreakTarget(pos)) {
            cir.setReturnValue(false);
        }
    }

    @WrapOperation(
            method = {
                "continueActiveMineTarget(Lme/aleksilassila/litematica/printer/handler/handlers/MineHandler;)V",
                "executeMineTarget(Lme/aleksilassila/litematica/printer/handler/handlers/MineHandler;Lme/aleksilassila/litematica/printer/handler/handlers/MineBreakExecutor$Target;Z)Lme/aleksilassila/litematica/printer/mixin_extension/BlockBreakResult;"
            },
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lme/aleksilassila/litematica/printer/utils/InteractionUtils;continueDestroyBlockForMine(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;Z)Lme/aleksilassila/litematica/printer/mixin_extension/BlockBreakResult;"),
            require = 0)
    private static BlockBreakResult sfhplus$handOffToDoubleBreak(
            InteractionUtils instance,
            BlockPos pos,
            Direction direction,
            boolean switchTool,
            Operation<BlockBreakResult> original) {
        BlockBreakResult result = original.call(instance, pos, direction, switchTool);
        if (result == BlockBreakResult.IN_PROGRESS && PrinterMineDoubleBreakBridge.tryHandOffToDoubleBreak(pos)) {
            return BlockBreakResult.COMPLETED_WAIT;
        }
        return result;
    }
}
