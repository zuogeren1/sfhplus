package me.zuogeren.slimefunhelperplus.module.quickmenu.mixin;

import java.util.ArrayList;
import java.util.List;
import me.matl114.hacks.utils.ClientUtils;
import me.zuogeren.slimefunhelperplus.module.quickmenu.QuickMenuIntegration;
import me.zuogeren.slimefunhelperplus.module.quickmenu.QuickMenuSfhActionAccess;
import me.zuogeren.slimefunhelperplus.module.quickmenu.ui.QuickMenuSfhScreenPicker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xyz.inorganic.quickmenu.data.ActionButtonData;
import xyz.inorganic.quickmenu.data.command_actions.ActionData;
import xyz.inorganic.quickmenu.ui.ActionListEditorUI;
import xyz.inorganic.quickmenu.ui.components.MenuScrollHandler;

/**
 * 将 Quick Menu 动作列表编辑器中 {@code sfhplus} 动作行由命令输入框替换为界面选择按钮。
 */
@Pseudo
@Mixin(value = ActionListEditorUI.class, remap = false)
public abstract class QuickMenuActionListEditorMixin extends Screen {
    @Shadow
    private ActionButtonData actionButtonData;

    @Shadow
    private int menuX;

    @Shadow
    private int menuY;

    @Shadow
    private int menuHeight;

    @Shadow
    private int actionRowHeight;

    @Shadow
    private MenuScrollHandler scrollHandler;

    protected QuickMenuActionListEditorMixin(Component title) {
        super(title);
    }

    @Inject(method = "rebuildActionList()V", at = @At("RETURN"))
    private void sfhplus$replaceCustomActionRows(CallbackInfo ci) {
        if (this.actionButtonData == null || this.scrollHandler == null) {
            return;
        }
        List<ActionData> actions = this.actionButtonData.getActions();
        if (actions == null || actions.isEmpty()) {
            return;
        }
        int listStartY = this.menuY + 10;
        int maxVisibleHeight = this.menuHeight - 20;
        int rowX = this.menuX + 10;
        int scrollOffset = this.scrollHandler.getScrollOffset();

        for (int i = 0; i < actions.size(); i++) {
            ActionData action = actions.get(i);
            if (!(action instanceof QuickMenuSfhActionAccess access)) {
                continue;
            }
            String screenId = access.sfhplus$getScreenId();
            if (screenId == null) {
                continue;
            }
            int rowY = listStartY + i * this.actionRowHeight - scrollOffset;
            if (rowY < listStartY || rowY + 20 > listStartY + maxVisibleHeight) {
                continue;
            }
            for (GuiEventListener child : new ArrayList<>(this.children())) {
                if (child instanceof EditBox box
                        && box.getX() == rowX
                        && box.getY() == rowY
                        && box.getWidth() == 190) {
                    this.removeWidget(box);
                    break;
                }
            }
            int rowIndex = i;
            String label = QuickMenuIntegration.ACTION_TYPE_DISPLAY
                    + ": "
                    + QuickMenuIntegration.displayName(screenId);
            Button button = Button.builder(
                            Component.literal(label),
                            b -> ClientUtils.setScreen(
                                    Minecraft.getInstance(),
                                    new QuickMenuSfhScreenPicker(
                                            this,
                                            this,
                                            selected -> actions.set(rowIndex, selected))))
                    .pos(rowX, rowY)
                    .size(190, 20)
                    .build();
            this.addRenderableWidget(button);
        }
    }
}
