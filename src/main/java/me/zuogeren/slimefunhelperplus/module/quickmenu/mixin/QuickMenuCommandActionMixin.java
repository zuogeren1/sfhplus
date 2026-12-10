package me.zuogeren.slimefunhelperplus.module.quickmenu.mixin;

import me.zuogeren.slimefunhelperplus.module.quickmenu.QuickMenuIntegration;
import me.zuogeren.slimefunhelperplus.module.quickmenu.QuickMenuSfhActionAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import xyz.inorganic.quickmenu.data.command_actions.CommandActionData;

/**
 * 为 {@link CommandActionData} 附加可选的 {@code sfhplus} 界面动作身份，使其保持为
 * {@code ActionData} sealed 类的合法子类同时独立序列化、展示与执行。
 */
@Pseudo
@Mixin(value = CommandActionData.class, remap = false)
public abstract class QuickMenuCommandActionMixin implements QuickMenuSfhActionAccess {
    @Unique
    private String sfhplus$screenId;

    @Override
    public void sfhplus$setScreenId(String screenId) {
        this.sfhplus$screenId = screenId;
    }

    @Override
    public String sfhplus$getScreenId() {
        return this.sfhplus$screenId;
    }

    @Inject(method = "getType()Ljava/lang/String;", at = @At("HEAD"), cancellable = true)
    private void sfhplus$overrideType(CallbackInfoReturnable<String> cir) {
        if (this.sfhplus$screenId != null) {
            cir.setReturnValue(QuickMenuIntegration.ACTION_TYPE);
        }
    }

    @Inject(method = "getValue()Ljava/lang/String;", at = @At("HEAD"), cancellable = true)
    private void sfhplus$overrideValue(CallbackInfoReturnable<String> cir) {
        if (this.sfhplus$screenId != null) {
            cir.setReturnValue(this.sfhplus$screenId);
        }
    }

    @Inject(method = "getTypeString()Ljava/lang/String;", at = @At("HEAD"), cancellable = true)
    private void sfhplus$overrideTypeString(CallbackInfoReturnable<String> cir) {
        if (this.sfhplus$screenId != null) {
            cir.setReturnValue(QuickMenuIntegration.ACTION_TYPE_DISPLAY);
        }
    }

    @Inject(method = "getDisplayString()Ljava/lang/String;", at = @At("HEAD"), cancellable = true)
    private void sfhplus$overrideDisplayString(CallbackInfoReturnable<String> cir) {
        if (this.sfhplus$screenId != null) {
            cir.setReturnValue(QuickMenuIntegration.displayName(this.sfhplus$screenId));
        }
    }

    @Inject(method = "run()V", at = @At("HEAD"), cancellable = true)
    private void sfhplus$runScreenAction(CallbackInfo ci) {
        if (this.sfhplus$screenId != null) {
            QuickMenuIntegration.scheduleOpen(this.sfhplus$screenId);
            ci.cancel();
        }
    }
}
