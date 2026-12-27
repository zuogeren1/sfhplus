package me.zuogeren.slimefunhelperplus.module.malilib.mixin;

import fi.dy.masa.malilib.config.ConfigManager;
import fi.dy.masa.malilib.config.IConfigManager;
import fi.dy.masa.malilib.config.IConfigStringList;
import fi.dy.masa.malilib.gui.GuiListBase;
import fi.dy.masa.malilib.gui.GuiScrollBar;
import fi.dy.masa.malilib.gui.GuiStringListEdit;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.malilib.gui.interfaces.IConfigGui;
import fi.dy.masa.malilib.gui.interfaces.IDialogHandler;
import fi.dy.masa.malilib.gui.widgets.WidgetListStringListEdit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import me.matl114.hacks.utils.ClientUtils;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.zuogeren.slimefunhelperplus.module.malilib.ui.MalilibRegistryPickerScreen;
import me.zuogeren.slimefunhelperplus.module.settings.PluginSettingsModule;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在 MaLiLib 文本列表编辑窗口（{@code GuiStringListEdit}）右上角追加「快捷填充」按钮，
 * 点击后打开物品 / 方块 / 生物选择界面，选中后直接新增条目到当前配置列表。
 */
@Pseudo
@Mixin(value = GuiStringListEdit.class, remap = false)
public abstract class GuiStringListEditMixin extends GuiListBase<String, Object, WidgetListStringListEdit> {
    @Shadow
    protected IConfigStringList config;

    @Shadow
    protected IConfigGui configGui;

    @Shadow
    protected int dialogWidth;

    @Shadow
    protected int dialogHeight;

    @Shadow
    protected int dialogLeft;

    @Shadow
    protected int dialogTop;

    @Shadow
    protected IDialogHandler dialogHandler;

    protected GuiStringListEditMixin(int listX, int listY) {
        super(listX, listY);
    }

    @Inject(method = "initGui()V", at = @At("RETURN"), require = 0)
    private void sfhplus$addQuickFillButton(CallbackInfo ci) {
        if (this.config == null || !PluginSettingsModule.isMalilibListQuickFillEnabled()) {
            return;
        }
        String label = Component.translatable("sfhplus.malilib.button.quick_fill").getString();
        String tooltip = Component.translatable("sfhplus.malilib.button.quick_fill.tooltip").getString();
        int btnW = Math.max(48, this.getStringWidth(label) + 10);
        int btnH = 16;
        int btnX = Math.max(this.dialogLeft + 10, this.dialogLeft + this.dialogWidth - btnW - 4);
        int btnY = this.dialogTop + 2;
        ButtonGeneric button = new ButtonGeneric(btnX, btnY, btnW, btnH, label, tooltip);
        this.addButton(button, (b, mouseButton) -> this.sfhplus$openQuickFillPicker());
    }

    @Unique
    private void sfhplus$openQuickFillPicker() {
        if (this.config == null) {
            return;
        }
        WidgetListStringListEdit listWidget = this.getListWidget();
        if (listWidget != null) {
            listWidget.applyPendingModifications();
        }
        Minecraft mc = Minecraft.getInstance();
        Screen returnScreen = HostScreens.current();
        Set<String> existing = new LinkedHashSet<>();
        List<String> current = this.config.getStrings();
        if (current != null) {
            for (String s : current) {
                if (s != null && !s.isBlank()) {
                    existing.add(s.trim());
                }
            }
        }
        String translatedName = this.config.getTranslatedName();
        String configTitle = (translatedName != null && !translatedName.isBlank())
                ? translatedName
                : this.config.getName();
        MalilibRegistryPickerScreen.Category defaultCategory =
                MalilibRegistryPickerScreen.inferCategory(this.config.getName(), translatedName, this.title);

        MalilibRegistryPickerScreen picker = new MalilibRegistryPickerScreen(
                configTitle,
                defaultCategory,
                existing,
                selectedIds -> {
                    boolean added = this.sfhplus$appendEntries(selectedIds);
                    this.sfhplus$restoreDialog(returnScreen, added);
                },
                () -> this.sfhplus$restoreDialog(returnScreen, false));
        ClientUtils.setScreen(mc, picker);
    }

    @Unique
    private boolean sfhplus$appendEntries(List<String> selectedIds) {
        if (selectedIds == null || selectedIds.isEmpty() || this.config == null) {
            return false;
        }
        List<String> source = this.config.getStrings();
        List<String> updated = source == null ? new ArrayList<>() : new ArrayList<>(source);
        Set<String> existing = new LinkedHashSet<>();
        for (String entry : updated) {
            if (entry != null && !entry.isBlank()) {
                existing.add(entry.trim());
            }
        }
        boolean changed = false;
        for (String rawId : selectedIds) {
            if (rawId == null || rawId.isBlank() || existing.contains(rawId)) {
                continue;
            }
            if (!updated.isEmpty() && (updated.getLast() == null || updated.getLast().isEmpty())) {
                updated.set(updated.size() - 1, rawId);
            } else {
                updated.add(rawId);
            }
            existing.add(rawId);
            changed = true;
        }
        if (!changed) {
            return false;
        }
        this.config.setStrings(updated);
        this.config.markDirty();
        this.config.setModified();
        if (this.configGui != null) {
            String modId = this.configGui.getModId();
            IConfigManager manager = ConfigManager.getInstance();
            if (modId != null && !modId.isEmpty() && manager != null) {
                manager.onConfigsChanged(modId);
            }
        }
        return true;
    }

    @Unique
    private void sfhplus$restoreDialog(Screen returnScreen, boolean added) {
        Minecraft mc = Minecraft.getInstance();
        GuiStringListEdit self = (GuiStringListEdit) (Object) this;
        if (this.dialogHandler != null) {
            if (returnScreen != null) {
                ClientUtils.setScreen(mc, returnScreen);
            }
            this.dialogHandler.openDialog(self);
        } else {
            ClientUtils.setScreen(mc, self);
        }
        WidgetListStringListEdit listWidget = this.getListWidget();
        if (listWidget != null && added) {
            listWidget.refreshEntries();
            listWidget.markConfigsModified();
            GuiScrollBar bar = listWidget.getScrollbar();
            if (bar != null && bar.getMaxValue() > 0) {
                bar.setValue(bar.getMaxValue());
                listWidget.refreshEntries();
            }
        }
    }
}
