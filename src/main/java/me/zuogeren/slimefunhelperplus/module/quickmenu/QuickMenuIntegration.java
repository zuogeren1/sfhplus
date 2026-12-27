package me.zuogeren.slimefunhelperplus.module.quickmenu;

import java.util.List;
import me.zuogeren.slimefunhelperplus.hostgui.PluginScreenRegistry;
import me.zuogeren.slimefunhelperplus.hostgui.PluginScreenRegistry.ScreenEntry;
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
 * 具体界面入口由各模块自行向 {@link PluginScreenRegistry} 登记，本类不直接耦合具体业务模块。
 */
public final class QuickMenuIntegration {
    public static final String ACTION_TYPE = "sfhplus";
    public static final String ACTION_TYPE_DISPLAY = "SFH+";
    public static final String DEFAULT_SCREEN_ID = "open_shop_panel";

    private QuickMenuIntegration() {}

    public static List<ScreenEntry> entries() {
        return PluginScreenRegistry.entries();
    }

    public static ActionData createAction(String screenId) {
        String normalized = normalizeScreenId(screenId);
        CommandActionData action = new CommandActionData("");
        ((QuickMenuSfhActionAccess) (Object) action).sfhplus$setScreenId(normalized);
        return action;
    }

    public static String normalizeScreenId(String screenId) {
        ScreenEntry found = PluginScreenRegistry.find(screenId);
        if (found != null) {
            return found.id();
        }
        ScreenEntry fallback = PluginScreenRegistry.find(DEFAULT_SCREEN_ID);
        if (fallback != null) {
            return fallback.id();
        }
        ScreenEntry first = PluginScreenRegistry.firstOrNull();
        return first != null ? first.id() : DEFAULT_SCREEN_ID;
    }

    public static String displayName(String screenId) {
        ScreenEntry entry = PluginScreenRegistry.find(screenId);
        if (entry != null) {
            String translated = Component.translatable(entry.translationKey()).getString();
            if (!entry.translationKey().equals(translated)) {
                return translated;
            }
            return entry.fallbackName();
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
        ScreenEntry entry = PluginScreenRegistry.find(screenId);
        if (entry != null && entry.opener() != null) {
            entry.opener().run();
        }
    }
}
