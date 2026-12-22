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
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 为 {@code Litematica-Printer (Hana)} 挖掘模式接入宿主双挖槽位：
 * 跳过正在宿主副槽收尾的目标，并在 {@code continueDestroyBlockForMine} 返回 {@code IN_PROGRESS}
 * 时将主槽方块转交副槽，使打印机立即推进下一个方块。
 */
@Pseudo
@Mixin(targets = "me.aleksilassila.litematica.printer.handler.handlers.MineHandler", remap = false)
public abstract class PrinterMineHandlerMixin {
    @Inject(
            method = "canInspectMineTarget(Lnet/minecraft/core/BlockPos;)Z",
            at = @At("HEAD"),
            cancellable = true,
            require = 0)
    private void sfhplus$skipFailBreakTarget(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (PrinterMineDoubleBreakBridge.isSecondaryBreakTarget(pos)) {
            cir.setReturnValue(false);
        }
    }

    @WrapOperation(
            method = {
                "continueActiveMineTarget()V",
                "executeMineTarget(Lme/aleksilassila/litematica/printer/handler/handlers/MineBreakExecutor$Target;Z)Lme/aleksilassila/litematica/printer/mixin_extension/BlockBreakResult;",
                "executeTrenchBreak(Lnet/minecraft/core/BlockPos;Ljava/util/concurrent/atomic/AtomicReference;)V"
            },
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lme/aleksilassila/litematica/printer/utils/InteractionUtils;continueDestroyBlockForMine(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;Z)Lme/aleksilassila/litematica/printer/mixin_extension/BlockBreakResult;"),
            require = 0)
    private BlockBreakResult sfhplus$handOffToDoubleBreak(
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
