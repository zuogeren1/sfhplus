package me.zuogeren.slimefunhelperplus.mixin;

import me.matl114.hacks.api.ModuleGroup;
import me.matl114.hacks.modules.HackModules;
import me.zuogeren.slimefunhelperplus.PlusPlugin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 让官方宿主 {@link HackModules#getModuleGroup} 能按名称取到插件聚合分组 {@code SlimeFunHelper+}。 */
@Mixin(value = HackModules.class, remap = false)
public class HackModulesPluginGroupMixin {

    @Inject(
            method = "getModuleGroup(Ljava/lang/String;)Lme/matl114/hacks/api/ModuleGroup;",
            at = @At("HEAD"),
            cancellable = true,
            require = 0)
    private static void sfhplus$resolvePluginViewGroup(
            String name, CallbackInfoReturnable<ModuleGroup> cir) {
        if (PlusPlugin.PLUGIN_VIEW_NAME.equals(name)) {
            cir.setReturnValue(PlusPlugin.PLUGIN_VIEW_GROUP);
        }
    }
}
