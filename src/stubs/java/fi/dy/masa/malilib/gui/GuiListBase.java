package fi.dy.masa.malilib.gui;

import fi.dy.masa.malilib.gui.widgets.WidgetListBase;

public abstract class GuiListBase<TYPE, WIDGET, WIDGETLIST extends WidgetListBase<TYPE, WIDGET>> extends GuiBase {
    protected GuiListBase(int listX, int listY) {}

    protected WIDGETLIST getListWidget() {
        return null;
    }
}
