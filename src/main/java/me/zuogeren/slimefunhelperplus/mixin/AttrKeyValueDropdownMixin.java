package me.zuogeren.slimefunhelperplus.mixin;

import java.util.List;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.utils.config.AttrKeyValue;
import me.matl114.utils.config.KeyValue;
import me.zuogeren.slimefunhelperplus.hostgui.AttrKeyValueDropdownWidget;
import me.zuogeren.slimefunhelperplus.hostgui.StringChoicesRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 拦截 {@code AttrKeyValue#generateValueWidget}，为在 {@link StringChoicesRegistry} 注册了候选列表的
 * {@code StringRef} 配置项提供「可编辑值框 + 候选下拉」；未注册项原样放行。
 * 使用 {@code require = 0} 以在宿主方法签名变更时安全退回原文本框。
 */
@Mixin(AttrKeyValue.class)
public interface AttrKeyValueDropdownMixin {

    @Inject(method = "generateValueWidget", at = @At("HEAD"), cancellable = true, require = 0)
    private void sfhplus$dropdownValueWidget(ElementFactory factory, int x, int y, int inputDx, int dy,
            CallbackInfoReturnable<DrawableWidget> callbackInfo) {
        // 不能用 @Shadow：getKeyName() 声明在父接口 KeyValue 上，shadow 只在目标接口自身的方法表里找
        String key = ((KeyValue<?>) this).getKeyName();
        List<String> choices = StringChoicesRegistry.ofPath(key);
        if (choices.isEmpty()) {
            return;
        }
        DrawableWidget widget = AttrKeyValueDropdownWidget.create(factory, (AttrKeyValue<?>) this, choices, x, y, inputDx, dy);
        if (widget == null) {
            return;
        }
        callbackInfo.setReturnValue(widget);
    }
}
