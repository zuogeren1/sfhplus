package me.zuogeren.slimefunhelperplus.module.litematica.mixin;

import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.button.ButtonBase;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

@Pseudo
@Mixin(value = GuiBase.class, remap = false)
public interface GuiBaseButtonAccessor {
    @Accessor("buttons")
    List<ButtonBase> sfhplus$getButtons();
}
