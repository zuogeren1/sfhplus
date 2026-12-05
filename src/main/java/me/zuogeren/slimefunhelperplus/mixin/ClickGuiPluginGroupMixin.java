package me.zuogeren.slimefunhelperplus.mixin;

import java.util.List;
import me.matl114.hacks.modules.task.ClickGui;
import me.zuogeren.slimefunhelperplus.PlusPlugin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 在官方宿主 ClickGui 的模块分组列表末尾追加 {@code SlimeFunHelper+} 聚合分组。 */
@Mixin(value = ClickGui.class, remap = false)
public class ClickGuiPluginGroupMixin {

    @Inject(method = "getModules()Ljava/util/List;", at = @At("RETURN"), require = 0)
    private void sfhplus$appendPluginGroup(CallbackInfoReturnable<List<String>> cir) {
        List<String> groups = cir.getReturnValue();
        if (groups != null && !groups.contains(PlusPlugin.PLUGIN_VIEW_NAME)) {
            groups.add(PlusPlugin.PLUGIN_VIEW_NAME);
        }
    }
}
