package fi.dy.masa.malilib.gui;

import fi.dy.masa.malilib.config.IConfigStringList;
import fi.dy.masa.malilib.gui.interfaces.IConfigGui;
import fi.dy.masa.malilib.gui.interfaces.IDialogHandler;
import fi.dy.masa.malilib.gui.widgets.WidgetListStringListEdit;

public class GuiStringListEdit extends GuiListBase<String, Object, WidgetListStringListEdit> {
    protected IConfigStringList config;
    protected IConfigGui configGui;
    protected int dialogWidth;
    protected int dialogHeight;
    protected int dialogLeft;
    protected int dialogTop;
    protected IDialogHandler dialogHandler;

    protected GuiStringListEdit() {
        super(0, 0);
    }

    public IConfigStringList getConfig() {
        return config;
    }
}
