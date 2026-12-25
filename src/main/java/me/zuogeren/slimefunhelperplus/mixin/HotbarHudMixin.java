package me.zuogeren.slimefunhelperplus.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.zuogeren.slimefunhelperplus.module.hotbar.HotbarModule;
import me.zuogeren.slimefunhelperplus.module.hotbar.HotbarRenderer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
//#if MC >= 260200
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.contextualbar.ContextualBar;
//#else
//$$ import net.minecraft.client.gui.Gui;
//$$ import net.minecraft.client.gui.contextualbar.ContextualBarRenderer;
//#endif
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 扩展快捷栏的 HUD 接管钩子。
 *
 * <p>仅使用 {@code @Inject} 与 MixinExtras {@code @WrapOperation}，未启用模块时首行直接放行，
 * 不会影响原版及任何其他 HUD 模组的渲染与坐标。
 */
//#if MC >= 260200
@Mixin(Hud.class)
//#else
//$$ @Mixin(Gui.class)
//#endif
public abstract class HotbarHudMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Unique
    private boolean sfhplus$beginVerticalShift(GuiGraphicsExtractor graphics) {
        float shift = HotbarRenderer.computeVerticalHudShift(this.minecraft);
        if (shift == 0.0F) {
            return false;
        }
        graphics.pose().pushMatrix();
        graphics.pose().translate(0.0F, -shift);
        return true;
    }

    @Unique
    private static void sfhplus$endVerticalShift(GuiGraphicsExtractor graphics, boolean shifted) {
        if (shifted) {
            graphics.pose().popMatrix();
        }
    }

    //#if MC >= 260400
    //$$ @Inject(
    //$$         method = "extractItemHotbar(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V",
    //$$         at = @At("HEAD"),
    //$$         cancellable = true,
    //$$         require = 0)
    //$$ private void sfhplus$renderMultiHotbar(GuiGraphicsExtractor graphics, CallbackInfo ci) {
    //$$     if (!HotbarModule.isModuleActive()) {
    //$$         return;
    //$$     }
    //$$     ci.cancel();
    //$$     HotbarRenderer.render(graphics, graphics.deltaTracker());
    //$$ }
    //$$
    //$$ @WrapOperation(
    //$$         method = "extractHotbarAndDecorations(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V",
    //$$         at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Hud;extractPlayerHealth(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"),
    //$$         require = 0)
    //$$ private void sfhplus$shiftPlayerHealth(Hud instance, GuiGraphicsExtractor graphics, Operation<Void> original) {
    //$$     boolean shifted = sfhplus$beginVerticalShift(graphics);
    //$$     try {
    //$$         original.call(instance, graphics);
    //$$     } finally {
    //$$         sfhplus$endVerticalShift(graphics, shifted);
    //$$     }
    //$$ }
    //$$
    //$$ @WrapOperation(
    //$$         method = "extractHotbarAndDecorations(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V",
    //$$         at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Hud;extractVehicleHealth(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"),
    //$$         require = 0)
    //$$ private void sfhplus$shiftVehicleHealth(Hud instance, GuiGraphicsExtractor graphics, Operation<Void> original) {
    //$$     boolean shifted = sfhplus$beginVerticalShift(graphics);
    //$$     try {
    //$$         original.call(instance, graphics);
    //$$     } finally {
    //$$         sfhplus$endVerticalShift(graphics, shifted);
    //$$     }
    //$$ }
    //$$
    //$$ @WrapOperation(
    //$$         method = "extractHotbarAndDecorations(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V",
    //$$         at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/contextualbar/ContextualBar;extractBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"),
    //$$         require = 0)
    //$$ private void sfhplus$shiftContextualBarBackground(
    //$$         ContextualBar instance, GuiGraphicsExtractor graphics, Operation<Void> original) {
    //$$     boolean shifted = sfhplus$beginVerticalShift(graphics);
    //$$     try {
    //$$         original.call(instance, graphics);
    //$$     } finally {
    //$$         sfhplus$endVerticalShift(graphics, shifted);
    //$$     }
    //$$ }
    //$$
    //$$ @WrapOperation(
    //$$         method = "extractHotbarAndDecorations(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V",
    //$$         at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/contextualbar/ContextualBar;extractExperienceLevel(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;I)V"),
    //$$         require = 0)
    //$$ private void sfhplus$shiftExperienceLevel(
    //$$         GuiGraphicsExtractor graphics, Font font, int level, Operation<Void> original) {
    //$$     boolean shifted = sfhplus$beginVerticalShift(graphics);
    //$$     try {
    //$$         original.call(graphics, font, level);
    //$$     } finally {
    //$$         sfhplus$endVerticalShift(graphics, shifted);
    //$$     }
    //$$ }
    //$$
    //$$ @WrapOperation(
    //$$         method = "extractHotbarAndDecorations(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V",
    //$$         at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/contextualbar/ContextualBar;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"),
    //$$         require = 0)
    //$$ private void sfhplus$shiftContextualBarRenderState(
    //$$         ContextualBar instance, GuiGraphicsExtractor graphics, Operation<Void> original) {
    //$$     boolean shifted = sfhplus$beginVerticalShift(graphics);
    //$$     try {
    //$$         original.call(instance, graphics);
    //$$     } finally {
    //$$         sfhplus$endVerticalShift(graphics, shifted);
    //$$     }
    //$$ }
    //$$
    //$$ @WrapOperation(
    //$$         method = "extractHotbarAndDecorations(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V",
    //$$         at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Hud;extractSelectedItemName(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"),
    //$$         require = 0)
    //$$ private void sfhplus$shiftSelectedItemName(Hud instance, GuiGraphicsExtractor graphics, Operation<Void> original) {
    //$$     boolean shifted = sfhplus$beginVerticalShift(graphics);
    //$$     try {
    //$$         original.call(instance, graphics);
    //$$     } finally {
    //$$         sfhplus$endVerticalShift(graphics, shifted);
    //$$     }
    //$$ }
    //$$
    //$$ @WrapOperation(
    //$$         method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V",
    //$$         at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Hud;extractOverlayMessage(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"),
    //$$         require = 0)
    //$$ private void sfhplus$shiftOverlayMessage(Hud instance, GuiGraphicsExtractor graphics, Operation<Void> original) {
    //$$     boolean shifted = sfhplus$beginVerticalShift(graphics);
    //$$     try {
    //$$         original.call(instance, graphics);
    //$$     } finally {
    //$$         sfhplus$endVerticalShift(graphics, shifted);
    //$$     }
    //$$ }
    //#else
    @Inject(
            method =
                    "extractItemHotbar(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V",
            at = @At("HEAD"),
            cancellable = true,
            require = 0)
    private void sfhplus$renderMultiHotbar(
            GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (!HotbarModule.isModuleActive()) {
            return;
        }
        ci.cancel();
        HotbarRenderer.render(graphics, deltaTracker);
    }

    @WrapOperation(
            method =
                    "extractHotbarAndDecorations(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V",
            at =
                    @At(
                            value = "INVOKE",
                            target =
//#if MC >= 260200
                                    "Lnet/minecraft/client/gui/Hud;extractPlayerHealth(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"),
//#else
//$$                                     "Lnet/minecraft/client/gui/Gui;extractPlayerHealth(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"),
//#endif
            require = 0)
    //#if MC >= 260200
    private void sfhplus$shiftPlayerHealth(Hud instance, GuiGraphicsExtractor graphics, Operation<Void> original) {
    //#else
    //$$ private void sfhplus$shiftPlayerHealth(Gui instance, GuiGraphicsExtractor graphics, Operation<Void> original) {
    //#endif
        boolean shifted = sfhplus$beginVerticalShift(graphics);
        try {
            original.call(instance, graphics);
        } finally {
            sfhplus$endVerticalShift(graphics, shifted);
        }
    }

    @WrapOperation(
            method =
                    "extractHotbarAndDecorations(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V",
            at =
                    @At(
                            value = "INVOKE",
                            target =
//#if MC >= 260200
                                    "Lnet/minecraft/client/gui/Hud;extractVehicleHealth(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"),
//#else
//$$                                     "Lnet/minecraft/client/gui/Gui;extractVehicleHealth(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"),
//#endif
            require = 0)
    //#if MC >= 260200
    private void sfhplus$shiftVehicleHealth(Hud instance, GuiGraphicsExtractor graphics, Operation<Void> original) {
    //#else
    //$$ private void sfhplus$shiftVehicleHealth(Gui instance, GuiGraphicsExtractor graphics, Operation<Void> original) {
    //#endif
        boolean shifted = sfhplus$beginVerticalShift(graphics);
        try {
            original.call(instance, graphics);
        } finally {
            sfhplus$endVerticalShift(graphics, shifted);
        }
    }

    @WrapOperation(
            method =
                    "extractHotbarAndDecorations(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V",
            at =
                    @At(
                            value = "INVOKE",
                            target =
//#if MC >= 260200
                                    "Lnet/minecraft/client/gui/contextualbar/ContextualBar;extractBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V"),
//#else
//$$                                     "Lnet/minecraft/client/gui/contextualbar/ContextualBarRenderer;extractBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V"),
//#endif
            require = 0)
    private void sfhplus$shiftContextualBarBackground(
//#if MC >= 260200
            ContextualBar instance,
//#else
//$$             ContextualBarRenderer instance,
//#endif
            GuiGraphicsExtractor graphics,
            DeltaTracker deltaTracker,
            Operation<Void> original) {
        boolean shifted = sfhplus$beginVerticalShift(graphics);
        try {
            original.call(instance, graphics, deltaTracker);
        } finally {
            sfhplus$endVerticalShift(graphics, shifted);
        }
    }

    @WrapOperation(
            method =
                    "extractHotbarAndDecorations(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V",
            at =
                    @At(
                            value = "INVOKE",
                            target =
//#if MC >= 260200
                                    "Lnet/minecraft/client/gui/contextualbar/ContextualBar;extractExperienceLevel(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;I)V"),
//#else
//$$                                     "Lnet/minecraft/client/gui/contextualbar/ContextualBarRenderer;extractExperienceLevel(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;I)V"),
//#endif
            require = 0)
    private void sfhplus$shiftExperienceLevel(
            GuiGraphicsExtractor graphics, Font font, int level, Operation<Void> original) {
        boolean shifted = sfhplus$beginVerticalShift(graphics);
        try {
            original.call(graphics, font, level);
        } finally {
            sfhplus$endVerticalShift(graphics, shifted);
        }
    }

    @WrapOperation(
            method =
                    "extractHotbarAndDecorations(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V",
            at =
                    @At(
                            value = "INVOKE",
                            target =
//#if MC >= 260200
                                    "Lnet/minecraft/client/gui/contextualbar/ContextualBar;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V"),
//#else
//$$                                     "Lnet/minecraft/client/gui/contextualbar/ContextualBarRenderer;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V"),
//#endif
            require = 0)
    private void sfhplus$shiftContextualBarRenderState(
//#if MC >= 260200
            ContextualBar instance,
//#else
//$$             ContextualBarRenderer instance,
//#endif
            GuiGraphicsExtractor graphics,
            DeltaTracker deltaTracker,
            Operation<Void> original) {
        boolean shifted = sfhplus$beginVerticalShift(graphics);
        try {
            original.call(instance, graphics, deltaTracker);
        } finally {
            sfhplus$endVerticalShift(graphics, shifted);
        }
    }

    @WrapOperation(
            method =
                    "extractHotbarAndDecorations(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V",
            at =
                    @At(
                            value = "INVOKE",
                            target =
//#if MC >= 260200
                                    "Lnet/minecraft/client/gui/Hud;extractSelectedItemName(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"),
//#else
//$$                                     "Lnet/minecraft/client/gui/Gui;extractSelectedItemName(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"),
//#endif
            require = 0)
    //#if MC >= 260200
    private void sfhplus$shiftSelectedItemName(Hud instance, GuiGraphicsExtractor graphics, Operation<Void> original) {
    //#else
    //$$ private void sfhplus$shiftSelectedItemName(Gui instance, GuiGraphicsExtractor graphics, Operation<Void> original) {
    //#endif
        boolean shifted = sfhplus$beginVerticalShift(graphics);
        try {
            original.call(instance, graphics);
        } finally {
            sfhplus$endVerticalShift(graphics, shifted);
        }
    }

    @WrapOperation(
            method =
                    "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V",
            at =
                    @At(
                            value = "INVOKE",
                            target =
//#if MC >= 260200
                                    "Lnet/minecraft/client/gui/Hud;extractOverlayMessage(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V"),
//#else
//$$                                     "Lnet/minecraft/client/gui/Gui;extractOverlayMessage(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V"),
//#endif
            require = 0)
    //#if MC >= 260200
    private void sfhplus$shiftOverlayMessage(
            Hud instance, GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, Operation<Void> original) {
    //#else
    //$$ private void sfhplus$shiftOverlayMessage(
    //$$         Gui instance, GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, Operation<Void> original) {
    //#endif
        boolean shifted = sfhplus$beginVerticalShift(graphics);
        try {
            original.call(instance, graphics, deltaTracker);
        } finally {
            sfhplus$endVerticalShift(graphics, shifted);
        }
    }
    //#endif
}
