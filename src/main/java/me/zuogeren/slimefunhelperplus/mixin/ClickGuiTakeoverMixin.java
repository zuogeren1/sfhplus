package me.zuogeren.slimefunhelperplus.mixin;

import me.matl114.hacks.modules.task.ClickGui;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.zuogeren.slimefunhelperplus.module.newclickgui.NewClickGui;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClickGui.class)
public class ClickGuiTakeoverMixin {

    @Inject(method = "openClickGui", at = @At("HEAD"), cancellable = true, require = 0)
    private void sfhplus$takeoverMultiplayer(CallbackInfo callbackInfo) {
        if (!NewClickGui.takeoverMultiplayer()) {
            return;
        }
        if (HostScreens.current() instanceof JoinMultiplayerScreen) {
            callbackInfo.cancel();
            NewClickGui.openScreen();
        }
    }
}
