package fi.dy.masa.litematica.gui;

import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.materials.MaterialListEntry;
import fi.dy.masa.malilib.gui.GuiListBase;
import fi.dy.masa.malilib.gui.widgets.WidgetListBase;
import fi.dy.masa.malilib.interfaces.ICompletionListener;

public class GuiMaterialList
        extends GuiListBase<MaterialListEntry, Object, WidgetListBase<MaterialListEntry, Object>>
        implements ICompletionListener {
    private MaterialListBase materialList;

    public GuiMaterialList(MaterialListBase materialList) {
        super(10, 44);
    }

    private void createButtons() {}

    @Override
    public void onTaskCompleted() {}
}
