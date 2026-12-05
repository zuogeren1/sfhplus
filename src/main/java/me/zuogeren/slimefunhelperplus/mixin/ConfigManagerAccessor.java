package me.zuogeren.slimefunhelperplus.mixin;

import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.modules.task.ConfigManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** 暴露官方宿主 {@link ConfigManager#openSnapshotScreen} 供插件全配置页调用。 */
@Mixin(value = ConfigManager.class, remap = false)
public interface ConfigManagerAccessor {

    @Invoker("openSnapshotScreen")
    void sfhplus$openSnapshotScreen(ElementFactory factory, boolean saving);
}
