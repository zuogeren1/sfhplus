package me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield.pages;

import me.zuogeren.slimefunhelperplus.module.newclickgui.ui.Settings;
import net.minecraft.client.gui.screens.Screen;

public final class EndfieldPages {
    private EndfieldPages() {}

    public static Screen create(String key, Settings settings) {
        return switch (key) {
            case "Friends" -> new FriendsPage(settings);
            case "CmdMacros" -> new MacrosPage(settings);
            case "Hotkeys" -> new HotkeysPage(settings);
            case "BaseSettings" -> new BaseSettingsPage(settings);
            case "GuiSettings" -> new GuiSettingsPage(settings);
            case "Font" -> new FontPage(settings);
            case "Config" -> new ConfigPage(settings);
            case "Baritone" -> new BaritonePage(settings);
            default -> null;
        };
    }
}