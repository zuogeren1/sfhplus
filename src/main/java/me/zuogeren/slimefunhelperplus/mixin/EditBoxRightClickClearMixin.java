package me.zuogeren.slimefunhelperplus.mixin;

import me.matl114.gui.GenericScreen;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.matl114.managers.input.KeyCode;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.module.patches.HostPatchesModule;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 为宿主与插件 {@link GenericScreen} 界面中的原生 {@link EditBox} 补齐右键快速清空并聚焦支持
 * （不影响原版铁砧、命令方块等非插件界面的右键交互）。
 */
@Mixin(AbstractWidget.class)
public abstract class EditBoxRightClickClearMixin {

    @Inject(
            method = "mouseClicked(Lnet/minecraft/client/input/MouseButtonEvent;Z)Z",
            at = @At("HEAD"),
            cancellable = true)
    private void sfhplus$clearEditBoxOnRightClick(
            MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
        if (!HostPatchesModule.isEditBoxRightClickClearEnabled()) {
            return;
        }
        if (!((Object) this instanceof EditBox box)) {
            return;
        }
        if (!(HostScreens.current() instanceof GenericScreen)) {
            return;
        }
        if (KeyCode.toGlfwMouseButton(event.button()) != 1) {
            return;
        }
        if (HostControls.tryRightClickClear(box, event.x(), event.y(), 0, 0)) {
            cir.setReturnValue(true);
        }
    }
}
