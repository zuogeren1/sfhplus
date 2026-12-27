package fi.dy.masa.malilib.gui.widgets;

import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.GuiScrollBar;

public abstract class WidgetListBase<TYPE, WIDGET> extends GuiBase {
    public void refreshEntries() {}

    public GuiScrollBar getScrollbar() {
        return null;
    }
}
