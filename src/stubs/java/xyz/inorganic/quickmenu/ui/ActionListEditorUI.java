package xyz.inorganic.quickmenu.ui;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import xyz.inorganic.quickmenu.data.ActionButtonData;
import xyz.inorganic.quickmenu.ui.components.MenuScrollHandler;

public final class ActionListEditorUI extends Screen {
    private ActionButtonData actionButtonData;
    private int menuX;
    private int menuY;
    private int menuHeight;
    private int actionRowHeight;
    private MenuScrollHandler scrollHandler;

    public ActionListEditorUI(ActionButtonData actionButtonData) {
        super(Component.empty());
    }

    private void rebuildActionList() {}
}
