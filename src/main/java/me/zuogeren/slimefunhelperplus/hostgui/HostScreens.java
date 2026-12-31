package me.zuogeren.slimefunhelperplus.hostgui;

import me.matl114.accessors.gui.ScreenAccess;
import me.matl114.hacks.utils.ClientUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.screens.Screen;
import org.jetbrains.annotations.Nullable;

/**
 * 宿主屏幕查询、切换与运行期子控件挂载的统一出口。
 *
 * <p>集中收拢 {@link ScreenAccess#of(Screen)} 与 {@link ClientUtils} 屏幕/覆盖层访问，
 * 宿主升级屏幕 API（如 26.2 {@code Minecraft.gui} 分叉）时只需维护本类。
 */
public final class HostScreens {
    private HostScreens() {}

    /** 当前打开的屏幕。 */
    public static Screen current() {
        return ClientUtils.getScreen();
    }

    /** 指定客户端实例当前打开的屏幕。 */
    public static Screen current(@Nullable Minecraft mc) {
        return mc == null ? null : ClientUtils.getScreen(mc);
    }

    /** 当前是否存在原版加载/淡入覆盖层（如资源重载遮罩）。 */
    public static boolean hasOverlay() {
        return ClientUtils.getOverlay() != null;
    }

    /** 直接设置当前屏幕（不压入宿主返回栈，传 {@code null} 即关闭回游戏）。 */
    public static void set(@Nullable Screen screen) {
        set(Minecraft.getInstance(), screen);
    }

    /** 直接在指定客户端实例上设置当前屏幕。 */
    public static void set(@Nullable Minecraft mc, @Nullable Screen screen) {
        if (mc != null) {
            ClientUtils.setScreen(mc, screen);
        }
    }

    /** 关闭当前屏幕返回游戏。 */
    public static void close() {
        set(null);
    }

    /** 关闭指定客户端实例上的当前屏幕返回游戏。 */
    public static void close(@Nullable Minecraft mc) {
        set(mc, null);
    }

    /** 从当前屏幕打开新屏，并由宿主记录来路以便关闭返回。 */
    public static void open(Screen screen) {
        if (screen != null) {
            ScreenAccess.of(screen).openFromCurrent();
        }
    }

    /** 在同一个导航层级里替换当前屏幕（不额外压一层返回栈）。 */
    public static void switchTo(Screen current, Screen next) {
        if (current != null && next != null) {
            ScreenAccess.of(current).switchToScreen(next);
        }
    }

    /** 运行期向屏幕追加可绘制且可交互的原生子控件（如临时输入框）。 */
    public static <T extends GuiEventListener & Renderable & NarratableEntry> T addChild(Screen screen, T child) {
        return ScreenAccess.of(screen).addDrawableChildTo(child);
    }

    /** 从屏幕卸载原生子控件。 */
    public static void removeChild(Screen screen, GuiEventListener child) {
        if (screen != null && child != null) {
            ScreenAccess.of(screen).removeChildFrom(child);
        }
    }
}
