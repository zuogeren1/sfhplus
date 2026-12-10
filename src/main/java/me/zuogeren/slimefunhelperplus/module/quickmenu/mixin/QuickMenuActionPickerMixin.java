package me.zuogeren.slimefunhelperplus.module.quickmenu.mixin;

import java.util.function.Consumer;
import me.matl114.hacks.utils.ClientUtils;
import me.zuogeren.slimefunhelperplus.module.quickmenu.ui.QuickMenuSfhScreenPicker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xyz.inorganic.quickmenu.data.command_actions.ActionData;
import xyz.inorganic.quickmenu.ui.popups.ActionPickerUI;

/**
 * 在 Quick Menu 的「选择操作类型」弹窗中加入 {@code SlimeFunHelper+} 独立分类按钮。
 */
@Pseudo
@Mixin(value = ActionPickerUI.class, remap = false)
public abstract class QuickMenuActionPickerMixin extends Screen {
    @Shadow
    private Consumer<ActionData> onSelectedAction;

    @Shadow
    private Screen previousScreen;

    @Shadow
    private int menuX;

    @Shadow
    private int menuY;

    protected QuickMenuActionPickerMixin(Component title) {
        super(title);
    }

    @Inject(method = "init()V", at = @At("RETURN"))
    private void sfhplus$addActionCategoryButton(CallbackInfo ci) {
        Button btn = Button.builder(
                        Component.translatable("menu.action_picker.sfhplus"),
                        b -> ClientUtils.setScreen(
                                Minecraft.getInstance(),
                                new QuickMenuSfhScreenPicker(this, this.previousScreen, this.onSelectedAction)))
                .pos(this.menuX + 10, this.menuY + 110)
                .size(160, 20)
                .build();
        this.addRenderableWidget(btn);
    }
}
