package me.zuogeren.slimefunhelperplus.mixin;

import java.util.List;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.gui.basic.DynamicListWidget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(DynamicListWidget.class)
public interface DynamicListWidgetAccessor {
    @Accessor("children")
    List<DrawableWidget> sfhplus$getChildren();
}
