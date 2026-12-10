package xyz.inorganic.quickmenu.ui.popups;

import java.util.function.Consumer;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import xyz.inorganic.quickmenu.data.command_actions.ActionData;

public final class ActionPickerUI extends Screen {
    private Consumer<ActionData> onSelectedAction;
    private Screen previousScreen;
    private int menuX;
    private int menuY;

    public ActionPickerUI() {
        super(Component.empty());
    }

    @Override
    protected void init() {}
}
