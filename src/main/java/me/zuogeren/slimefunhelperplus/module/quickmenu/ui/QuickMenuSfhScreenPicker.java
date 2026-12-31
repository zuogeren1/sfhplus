package me.zuogeren.slimefunhelperplus.module.quickmenu.ui;

import java.util.List;
import java.util.function.Consumer;
import me.matl114.gui.GenericScreen;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.PluginScreenRegistry.ScreenEntry;
import me.zuogeren.slimefunhelperplus.module.quickmenu.QuickMenuIntegration;
import me.zuogeren.slimefunhelperplus.ui.UiWidget;
import me.zuogeren.slimefunhelperplus.ui.SlateUi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import xyz.inorganic.quickmenu.data.command_actions.ActionData;

/**
 * 在 Quick Menu 中选择 SlimeFunHelper+ 界面动作时弹出的目标界面选择窗口。
 */
public class QuickMenuSfhScreenPicker extends GenericScreen {
    private static final int BOX_W = 264;
    private static final int HEADER_H = 30;
    private static final int ROW_H = 24;
    private static final int ITEM_H = 20;
    private static final int CANCEL_W = 88;
    private static final int CANCEL_H = 20;

    private final Screen cancelScreen;
    private final Screen confirmReturnScreen;
    private final Consumer<ActionData> onSelected;

    private int boxX;
    private int boxY;
    private int boxH;

    public QuickMenuSfhScreenPicker(
            Screen cancelScreen, Screen confirmReturnScreen, Consumer<ActionData> onSelected) {
        super(Component.translatable("sfhplus.quickmenu.picker.title"), BOX_W, 180);
        this.cancelScreen = cancelScreen;
        this.confirmReturnScreen = confirmReturnScreen;
        this.onSelected = onSelected;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    //#if MC >= 260400
    //$$ public void extractBackground(GuiGraphicsExtractor graphics) {}
    //#else
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {}
    //#endif

    @Override
    protected void init0() {
        super.init0();
        this.x = 0;
        this.y = 0;
        List<ScreenEntry> entries = QuickMenuIntegration.entries();
        this.boxH = HEADER_H + 12 + entries.size() * ROW_H + 34;
        this.boxX = Math.max(8, (this.width - BOX_W) / 2);
        this.boxY = Math.max(8, (this.height - this.boxH) / 2);
    }

    @Override
    protected void refreshWidgets() {
        super.refreshWidgets();
        UiWidget.of(0, 0, this.width, this.height, this::paint)
                .click(this::click)
                .addTo(this);
    }

    private void paint(UiWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        SlateUi.backdrop(ctx, this.width, this.height);
        SlateUi.window(ctx, this.boxX, this.boxY, BOX_W, this.boxH);
        SlateUi.headerBar(ctx, this.boxX, this.boxY, BOX_W, HEADER_H);
        SlateUi.headerTitle(ctx, this.boxX, this.boxY, HEADER_H, this.getTitle().getString(), SlateUi.ACCENT);

        List<ScreenEntry> entries = QuickMenuIntegration.entries();
        int itemX = this.boxX + 12;
        int itemW = BOX_W - 24;
        int startY = this.boxY + HEADER_H + 8;
        for (int i = 0; i < entries.size(); i++) {
            ScreenEntry entry = entries.get(i);
            int y = startY + i * ROW_H;
            boolean hovered = SlateUi.inside(mouseX, mouseY, itemX, y, itemW, ITEM_H);
            SlateUi.insetBox(ctx, itemX, y, itemW, ITEM_H, hovered ? SlateUi.ACCENT_BORDER : SlateUi.BORDER);
            if (hovered) {
                SlateUi.rowBg(ctx, itemX, y, itemW, ITEM_H, false, true, false);
            }
            String label = QuickMenuIntegration.displayName(entry.id());
            SlateUi.marqueeText(ctx, label, itemX + 10,
                    y + (ITEM_H - SlateUi.lineH()) / 2, itemW - 26, hovered ? SlateUi.INK : SlateUi.INK2);
            SlateUi.textRight(ctx, ">", itemX + itemW - 8,
                    y + (ITEM_H - SlateUi.lineH()) / 2, hovered ? SlateUi.ACCENT : SlateUi.INK_DIM);
        }

        int cancelX = this.boxX + (BOX_W - CANCEL_W) / 2;
        int cancelY = this.boxY + this.boxH - 28;
        boolean cancelHot = SlateUi.inside(mouseX, mouseY, cancelX, cancelY, CANCEL_W, CANCEL_H);
        SlateUi.button(ctx, cancelX, cancelY, CANCEL_W, CANCEL_H,
                CommonComponents.GUI_CANCEL.getString(), SlateUi.Tone.SECONDARY, cancelHot, true);
    }

    private boolean click(UiWidget self, double mouseX, double mouseY, int button) {
        if (button != 0) {
            return false;
        }
        List<ScreenEntry> entries = QuickMenuIntegration.entries();
        int itemX = this.boxX + 12;
        int itemW = BOX_W - 24;
        int startY = this.boxY + HEADER_H + 8;
        for (int i = 0; i < entries.size(); i++) {
            int y = startY + i * ROW_H;
            if (SlateUi.inside(mouseX, mouseY, itemX, y, itemW, ITEM_H)) {
                selectEntry(entries.get(i));
                return true;
            }
        }
        int cancelX = this.boxX + (BOX_W - CANCEL_W) / 2;
        int cancelY = this.boxY + this.boxH - 28;
        if (SlateUi.inside(mouseX, mouseY, cancelX, cancelY, CANCEL_W, CANCEL_H)) {
            onClose();
            return true;
        }
        return false;
    }

    private void selectEntry(ScreenEntry entry) {
        ActionData action = QuickMenuIntegration.createAction(entry.id());
        if (this.onSelected != null) {
            this.onSelected.accept(action);
        }
        ClientUtils.setScreen(Minecraft.getInstance(), this.confirmReturnScreen);
    }

    @Override
    public void onClose() {
        ClientUtils.setScreen(Minecraft.getInstance(), this.cancelScreen);
    }
}
