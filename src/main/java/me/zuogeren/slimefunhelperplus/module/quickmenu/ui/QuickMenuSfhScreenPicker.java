package me.zuogeren.slimefunhelperplus.module.quickmenu.ui;

import java.util.List;
import java.util.function.Consumer;
import me.matl114.gui.GenericScreen;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.module.quickmenu.QuickMenuIntegration;
import me.zuogeren.slimefunhelperplus.ui.EfCanvas;
import me.zuogeren.slimefunhelperplus.ui.EfWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import xyz.inorganic.quickmenu.data.command_actions.ActionData;

/**
 * 在 Quick Menu 中选择 SlimeFunHelper+ 界面动作时弹出的目标界面选择窗口。
 */
public class QuickMenuSfhScreenPicker extends GenericScreen {
    private static final int BOX_W = 260;
    private static final int ROW_H = 24;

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
        List<QuickMenuIntegration.ScreenEntry> entries = QuickMenuIntegration.entries();
        this.boxH = 44 + entries.size() * ROW_H + 34;
        this.boxX = Math.max(8, (this.width - BOX_W) / 2);
        this.boxY = Math.max(8, (this.height - this.boxH) / 2);
    }

    @Override
    protected void refreshWidgets() {
        super.refreshWidgets();
        EfWidget.of(0, 0, this.width, this.height, this::paintBackdrop).addTo(this);
        List<QuickMenuIntegration.ScreenEntry> entries = QuickMenuIntegration.entries();
        int startY = this.boxY + 34;
        for (int i = 0; i < entries.size(); i++) {
            QuickMenuIntegration.ScreenEntry entry = entries.get(i);
            String label = QuickMenuIntegration.displayName(entry.id());
            Button btn = Button.builder(Component.literal(label), b -> selectEntry(entry))
                    .pos(this.boxX + 14, startY + i * ROW_H)
                    .size(BOX_W - 28, 20)
                    .build();
            this.addRenderableWidget(btn);
        }
        Button cancelBtn = Button.builder(CommonComponents.GUI_CANCEL, b -> onClose())
                .pos(this.boxX + (BOX_W - 88) / 2, this.boxY + this.boxH - 28)
                .size(88, 20)
                .build();
        this.addRenderableWidget(cancelBtn);
    }

    private void paintBackdrop(EfWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        EfCanvas.fill(ctx, 0, 0, this.width, this.height, 0x55000000);
        EfCanvas.fill(ctx, this.boxX, this.boxY, BOX_W, this.boxH, 0xCC121216);
        EfCanvas.fill(ctx, this.boxX, this.boxY, BOX_W, 1, 0xFF555555);
        EfCanvas.fill(ctx, this.boxX, this.boxY + this.boxH - 1, BOX_W, 1, 0xFF555555);
        EfCanvas.fill(ctx, this.boxX, this.boxY, 1, this.boxH, 0xFF555555);
        EfCanvas.fill(ctx, this.boxX + BOX_W - 1, this.boxY, 1, this.boxH, 0xFF555555);
        String titleText = this.getTitle().getString();
        EfCanvas.text(
                ctx,
                titleText,
                this.boxX + (BOX_W - EfCanvas.textWidth(titleText)) / 2,
                this.boxY + 12,
                0xFFF0F0F0);
    }

    private void selectEntry(QuickMenuIntegration.ScreenEntry entry) {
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
