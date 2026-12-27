package me.zuogeren.slimefunhelperplus.module.quickmenu;

import java.util.List;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.afkbot.AfkBotManagerScreen;
import me.zuogeren.slimefunhelperplus.module.custommodel.CustomModelManager;
import me.zuogeren.slimefunhelperplus.module.custommodel.CustomModelModule;
import me.zuogeren.slimefunhelperplus.module.custommodel.ui.ModelPickerScreen;
import me.zuogeren.slimefunhelperplus.module.custommodel.ui.ModelRouletteScreen;
import me.zuogeren.slimefunhelperplus.module.newclickgui.NewClickGui;
import me.zuogeren.slimefunhelperplus.module.shophelper.ui.ShopCatalogScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import xyz.inorganic.quickmenu.data.command_actions.ActionData;
import xyz.inorganic.quickmenu.data.command_actions.CommandActionData;

/**
 * Quick Menu (Renewed) 自定义动作分类联动入口。
 *
 * <p>Quick Menu 的 {@link ActionData} 是 JVM sealed class（仅允许自带 4 个子类），
 * 因此这里复用 {@link CommandActionData} 并附着 {@link QuickMenuSfhActionAccess} 标记，
 * 在序列化、动作列表编辑、动作选择器与执行层提供独立的 {@code sfhplus} 动作分类。
 */
public final class QuickMenuIntegration {
    public static final String ACTION_TYPE = "sfhplus";
    public static final String ACTION_TYPE_DISPLAY = "SFH+";

    public static final String SCREEN_SHOP_PANEL = "open_shop_panel";
    public static final String SCREEN_NEW_CLICK_GUI = "open_new_click_gui";
    public static final String SCREEN_MODEL_PICKER = "open_model_picker";
    public static final String SCREEN_MODEL_ROULETTE = "open_model_roulette";
    public static final String SCREEN_AFKBOT_MANAGER = "open_afkbot_manager";

    public record ScreenEntry(String id, String moduleTag, String translationKey, String fallbackName) {}

    private static final List<ScreenEntry> ENTRIES = List.of(
            new ScreenEntry(
                    SCREEN_SHOP_PANEL,
                    "ShopHelper",
                    "sfhplus.quickmenu.screen.open_shop_panel",
                    "ShopHelper: 打开商店面板"),
            new ScreenEntry(
                    SCREEN_NEW_CLICK_GUI,
                    "NewClickGui",
                    "sfhplus.quickmenu.screen.open_new_click_gui",
                    "打开 NewClickGui"),
            new ScreenEntry(
                    SCREEN_MODEL_PICKER,
                    "CustomModel",
                    "sfhplus.quickmenu.screen.open_model_picker",
                    "CustomModel: 打开模型选择界面"),
            new ScreenEntry(
                    SCREEN_MODEL_ROULETTE,
                    "CustomModel",
                    "sfhplus.quickmenu.screen.open_model_roulette",
                    "CustomModel: 打开动作轮盘界面"),
            new ScreenEntry(
                    SCREEN_AFKBOT_MANAGER,
                    "AfkBot",
                    "sfhplus.quickmenu.screen.open_afkbot_manager",
                    "AfkBot: 打开多小号管理界面"));

    private QuickMenuIntegration() {}

    public static List<ScreenEntry> entries() {
        return ENTRIES;
    }

    public static ActionData createAction(String screenId) {
        String normalized = normalizeScreenId(screenId);
        CommandActionData action = new CommandActionData("");
        ((QuickMenuSfhActionAccess) (Object) action).sfhplus$setScreenId(normalized);
        return action;
    }

    public static String normalizeScreenId(String screenId) {
        if (screenId != null) {
            for (ScreenEntry entry : ENTRIES) {
                if (entry.id().equals(screenId)) {
                    return entry.id();
                }
            }
        }
        return SCREEN_SHOP_PANEL;
    }

    public static String displayName(String screenId) {
        for (ScreenEntry entry : ENTRIES) {
            if (entry.id().equals(screenId)) {
                String translated = Component.translatable(entry.translationKey()).getString();
                if (!entry.translationKey().equals(translated)) {
                    return translated;
                }
                return entry.fallbackName();
            }
        }
        return screenId == null ? "" : screenId;
    }

    /**
     * Quick Menu 在点击按钮或松开轮盘后会立刻调用 {@code setScreen(null)}，
     * 因此必须排队到当前鼠标/按键回调结束后的下一帧执行，避免刚打开的界面被紧随其后的关屏覆盖。
     */
    public static void scheduleOpen(String screenId) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        String normalized = normalizeScreenId(screenId);
        mc.execute(() -> openNow(normalized));
    }

    private static void openNow(String screenId) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        switch (screenId) {
            case SCREEN_SHOP_PANEL -> {
                if (mc.player == null) {
                    return;
                }
                ShopCatalogScreen.open();
            }
            case SCREEN_NEW_CLICK_GUI -> {
                if (ClientUtils.getScreen() != null
                        && ClientUtils.getScreen().getClass().getPackageName()
                                .startsWith("me.zuogeren.slimefunhelperplus.module.newclickgui")) {
                    return;
                }
                NewClickGui.openScreen();
            }
            case SCREEN_MODEL_PICKER -> {
                CustomModelModule module = CustomModelModule.INSTANCE;
                if (module == null || !module.isActive()) {
                    Debug.chat("§e[CustomModel] 模块尚未启用，请先在 Render 分组开启 CustomModel 或执行 /sfh toggle CustomModel");
                    return;
                }
                ModelPickerScreen.open();
            }
            case SCREEN_MODEL_ROULETTE -> {
                if (mc.player == null) {
                    return;
                }
                CustomModelModule module = CustomModelModule.INSTANCE;
                if (module == null || !module.isActive()) {
                    Debug.chat("§e[CustomModel] 模块尚未启用，请先在 Render 分组开启 CustomModel 或执行 /sfh toggle CustomModel");
                    return;
                }
                if (CustomModelManager.runtime() == null) {
                    Debug.chat("§e[CustomModel] 当前未加载自定义模型，请先在模型选择界面挑选模型");
                    return;
                }
                ModelRouletteScreen.open();
            }
            case SCREEN_AFKBOT_MANAGER -> AfkBotManagerScreen.open();
            default -> {}
        }
    }
}
