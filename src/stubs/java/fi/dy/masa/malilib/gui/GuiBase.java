package fi.dy.masa.malilib.gui;

import fi.dy.masa.malilib.gui.button.ButtonBase;
import fi.dy.masa.malilib.gui.button.IButtonActionListener;
import fi.dy.masa.malilib.gui.interfaces.IMessageConsumer;
import fi.dy.masa.malilib.interfaces.IStringConsumer;
import java.util.List;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public abstract class GuiBase extends Screen implements IMessageConsumer, IStringConsumer {
    private List<ButtonBase> buttons;
    protected String title;

    protected GuiBase() {
        super(Component.empty());
    }

    public Screen getParent() {
        return null;
    }

    public void initGui() {}

    public int getScreenHeight() {
        return 0;
    }

    public int getScreenWidth() {
        return 0;
    }

    public int getStringWidth(String text) {
        return 0;
    }

    public <T extends ButtonBase> T addButton(T button, IButtonActionListener listener) {
        return button;
    }

    @Override
    public void setString(String string) {}
}
