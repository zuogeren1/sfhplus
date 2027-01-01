package me.zuogeren.slimefunhelperplus.module.conflux;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import me.matl114.events.annotations.Broadcast;
import me.matl114.events.annotations.ExtraArgs;
import me.matl114.events.channels.EventChannel;
import me.matl114.hooks.IHooks;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxMenuContext;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxMenuTarget;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxTravelWaypointSyncHolder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.Screen;

/**
 * conflux-map 兼容检测与事件入口：未安装或目标类结构不匹配时降级为不启用，不抛出异常。
 *
 * <p>兼容 conflux 0.1.16+（含 0.1.18 结构点菜单参数与 0.2.0 相机 getter 变更）。
 * 启动时逐项核对关键类、字段与方法签名；所有 Mixin 注入均采用 {@code require = 0} 或反射访问，
 * 结构不符时仅禁用对应联动并记录警告日志。
 */
public class ConfluxMapHooks implements IHooks {
    public static final ConfluxMapHooks INSTANCE = new ConfluxMapHooks();

    public static ConfluxMapHooks getInstance() {
        return INSTANCE;
    }

    /** conflux-map 的模组 id */
    public static final String MOD_ID = "confluxmap";

    /**
     * conflux 路径点 API 是否可用。仅当可用时旅行目标同步走真实路径点，否则退回覆盖层标记。
     */
    public static boolean isTravelWaypointSyncSupported() {
        return ConfluxTravelWaypointSyncHolder.isAvailable();
    }

    private static final String SCREEN_CLASS = "cn.net.rms.confluxmap.mc.ui.screen.FullscreenMapScreen";

    private static final String CONTROLLER_CLASS = "cn.net.rms.confluxmap.mc.ui.screen.MapLocationMenuController";

    private static final String MENU_CLASS = "cn.net.rms.confluxmap.mc.ui.screen.FullscreenMapLocationMenu";

    /** 右键位置菜单命中的结构点类型（0.1.18+ 起作为 {@code locationMenuButtonSpecs} 第 5 参）。 */
    private static final String STRUCTURE_MARKER_CLASS = "cn.net.rms.confluxmap.core.predict.StructureIndex$Marker";

    private static final String MINIMAP_RENDERER_CLASS = "cn.net.rms.confluxmap.mc.ui.hud.MinimapHudRenderer";

    private static final String MINIMAP_RADAR_CLASS = "cn.net.rms.confluxmap.mc.ui.hud.MinimapRadarPainter";

    private static final String SESSION_CLASS = "cn.net.rms.confluxmap.core.task.SessionGuard$Session";

    private static final String GUI_DRAW_CLASS = "cn.net.rms.confluxmap.mc.ui.GuiDraw";

    private static final String PLAYER_VIEW_CLASS = "cn.net.rms.confluxmap.bridge.PlayerView";

    private static final String CONFLUX_CONFIG_CLASS = "cn.net.rms.confluxmap.core.config.ConfluxConfig";

    boolean enable;
    String unsupportedReason;

    /** 探测到的 {@code locationMenuButtonSpecs} 参数个数（4 = 0.1.16，5 = 0.1.18+，0 = 未匹配） */
    int locationMenuSpecsParameterCount;

    @Getter
    @Broadcast
    @ExtraArgs({ConfluxMenuTarget.class})
    private static final EventChannel<ArrayList<ConfluxMenuContext>> locationMenuOption = new EventChannel<>();

    public ConfluxMapHooks() {
        enable = false;
        unsupportedReason = null;
        try {
            if (!FabricLoader.getInstance().isModLoaded(MOD_ID)) {
                unsupportedReason = "conflux-map is not installed";
                return;
            }
            // 保持为局部变量：若提升为 static 字段，在 INSTANCE 静态初始化期间尚未赋值会导致 NPE
            Class<?> screen = Class.forName(SCREEN_CLASS);
            List<String> problems = new ArrayList<>();
            requireField(screen, problems, "locationMenu", CONTROLLER_CLASS);
            requireDoubleAccessor(screen, problems, "centerX");
            requireDoubleAccessor(screen, problems, "centerZ");
            requireDoubleAccessor(screen, problems, "scale");
            requireMethod(screen, problems, "renderContents", "void", GUI_DRAW_CLASS, "int", "int", "float");
            requireMethod(screen, problems, "renderAfterWidgets", "void", GUI_DRAW_CLASS, "int", "int", "float");
            requireMethod(
                    screen, problems, "mouseClicked", "boolean", "net.minecraft.client.input.MouseButtonEvent", "boolean");
            requireMethod(screen, problems, "keyPressed", "boolean", "net.minecraft.client.input.KeyEvent");
            requireMethod(screen, problems, "viewSession", SESSION_CLASS);
            requireMethod(screen, problems, "viewingLiveSession", "boolean");

            Class<?> controller = Class.forName(CONTROLLER_CLASS);
            requireField(controller, problems, "locationMenuBounds", MENU_CLASS + "$Bounds");
            requireField(controller, problems, "locationMenuTarget", MENU_CLASS + "$Target");
            requireMethod(controller, problems, "drawLocationMenu", "void", GUI_DRAW_CLASS);
            requireMethod(controller, problems, "dismissLocationMenu", "void");
            // addLocationMenuButtons 实际调用控制器方法；兼容 0.1.16（4 参）与 0.1.18+（5 参）
            locationMenuSpecsParameterCount = probeLocationMenuButtonSpecs(controller);
            if (locationMenuSpecsParameterCount == 0) {
                problems.add("method locationMenuButtonSpecs: expected 4 or 5 parameters returning java.util.List"
                        + " (..., boolean[, StructureIndex$Marker]), actual <missing>");
            }

            if (!problems.isEmpty()) {
                unsupportedReason = "conflux-map structure changed: " + String.join("; ", problems);
                Debug.getLogger().warn("ConfluxMapHelper disabled: " + unsupportedReason);
                for (String problem : problems) {
                    Debug.getLogger().warn("  - " + problem);
                }
                return;
            }
            enable = true;
            Debug.getLogger()
                    .info(
                            "ConfluxMapHelper: conflux-map location menu accepted, locationMenuButtonSpecs has {} parameters ({})",
                            locationMenuSpecsParameterCount,
                            locationMenuSpecsParameterCount == 5
                                    ? "0.1.18+: structure-aware"
                                    : "0.1.16: no structure marker");
            String minimapProblem = probeMinimapOverlay();
            if (minimapProblem != null) {
                // 小地图覆盖层与主功能独立（require = 0），探测失败仅告警并禁用小地图层
                Debug.getLogger().warn("ConfluxMapHelper: the conflux minimap overlay stays disabled: " + minimapProblem);
            }
        } catch (Throwable e) {
            unsupportedReason = "conflux-map probe failed: " + e;
            Debug.getLogger().warn("ConfluxMapHelper disabled: " + unsupportedReason);
        }
    }

    private static void requireField(Class<?> owner, List<String> problems, String name, String expectedType) {
        try {
            Field field = owner.getDeclaredField(name);
            if (Modifier.isStatic(field.getModifiers())) {
                problems.add("field " + name + ": expected " + expectedType + ", actual <static field>");
            } else if (!field.getType().getName().equals(expectedType)) {
                problems.add("field " + name + ": expected " + expectedType + ", actual " + field.getType().getName());
            }
        } catch (Throwable e) {
            problems.add("field " + name + ": expected " + expectedType + ", actual <missing>");
        }
    }

    /**
     * 0.1.x 的 {@code centerX/centerZ/scale} 是实例字段，0.2.0 起迁入 {@code MapCameraState}
     * 并在屏幕上保留同名无参 {@code double} getter 方法；两种形态均视为兼容。
     */
    private static void requireDoubleAccessor(Class<?> owner, List<String> problems, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            if (!Modifier.isStatic(field.getModifiers()) && field.getType() == double.class) {
                return;
            }
        } catch (Throwable ignored) {
        }
        try {
            Method method = owner.getDeclaredMethod(name);
            if (!Modifier.isStatic(method.getModifiers()) && method.getReturnType() == double.class) {
                return;
            }
        } catch (Throwable ignored) {
        }
        problems.add("double accessor " + name + ": expected instance double field or 0-arg method, actual <missing>");
    }

    private static void requireMethod(
            Class<?> owner, List<String> problems, String name, String expectedReturn, String... expectedParams) {
        String firstMismatch = null;
        for (Method method : owner.getDeclaredMethods()) {
            if (!method.getName().equals(name) || method.getParameterCount() != expectedParams.length) {
                continue;
            }
            if (!method.getReturnType().getName().equals(expectedReturn)) {
                if (firstMismatch == null) {
                    firstMismatch = "method " + name + ": expected " + expectedReturn + ", actual "
                            + method.getReturnType().getName();
                }
                continue;
            }
            Class<?>[] parameters = method.getParameterTypes();
            int mismatchIndex = -1;
            for (int i = 0; i < expectedParams.length; ++i) {
                if (!parameters[i].getName().equals(expectedParams[i])) {
                    mismatchIndex = i;
                    break;
                }
            }
            if (mismatchIndex < 0) {
                return;
            }
            if (firstMismatch == null) {
                firstMismatch = "method " + name + " parameter " + mismatchIndex + ": expected "
                        + expectedParams[mismatchIndex] + ", actual " + parameters[mismatchIndex].getName();
            }
        }
        if (firstMismatch != null) {
            problems.add(firstMismatch);
        } else {
            problems.add("method " + name + "(" + String.join(", ", expectedParams) + "): actual <missing>");
        }
    }

    /**
     * 探测控制器上的 {@code locationMenuButtonSpecs} 签名：兼容 0.1.16 的 4 参及 0.1.18+ 附加
     * {@code StructureIndex$Marker} 的 5 参重载。
     *
     * @return 匹配到的参数个数（4 或 5）；未匹配返回 0
     */
    private static int probeLocationMenuButtonSpecs(Class<?> controller) {
        String[] head = {
            MENU_CLASS + "$Target", "cn.net.rms.confluxmap.core.waypoint.WaypointRenderEntry", "java.util.UUID", "boolean"
        };
        int matched = 0;
        for (Method method : controller.getDeclaredMethods()) {
            if (!method.getName().equals("locationMenuButtonSpecs")) {
                continue;
            }
            if (!method.getReturnType().getName().equals("java.util.List")) {
                continue;
            }
            Class<?>[] parameters = method.getParameterTypes();
            if (parameters.length < head.length || parameters.length > head.length + 1) {
                continue;
            }
            boolean matches = true;
            for (int i = 0; i < head.length; ++i) {
                if (!parameters[i].getName().equals(head[i])) {
                    matches = false;
                    break;
                }
            }
            if (matches && parameters.length == head.length + 1) {
                matches = parameters[head.length].getName().equals(STRUCTURE_MARKER_CLASS);
            }
            if (matches) {
                matched = Math.max(matched, parameters.length);
            }
        }
        return matched;
    }

    /**
     * 检查小地图缩放与雷达覆盖层所需的字段及 {@code MinimapRadarPainter#drawRadar} 签名。
     *
     * @return {@code null} 表示可用；否则返回不可用原因
     */
    static String probeMinimapOverlay() {
        try {
            Class<?> renderer = Class.forName(MINIMAP_RENDERER_CLASS);
            if (!renderer.getDeclaredField("config").getType().getName().equals(CONFLUX_CONFIG_CLASS)) {
                return "MinimapHudRenderer#config is not a ConfluxConfig";
            }
            if (renderer.getDeclaredField("BLOCKS_PER_PIXEL").getType() != float[].class) {
                return "MinimapHudRenderer#BLOCKS_PER_PIXEL is not a float[]";
            }
            Class<?> radar = Class.forName(MINIMAP_RADAR_CLASS);
            for (Method method : radar.getDeclaredMethods()) {
                if (!method.getName().equals("drawRadar")) {
                    continue;
                }
                Class<?>[] parameters = method.getParameterTypes();
                String[] expected = {
                    GUI_DRAW_CLASS, "float", "float", "int", "float", PLAYER_VIEW_CLASS, "float", "float", "float"
                };
                if (parameters.length != expected.length || method.getReturnType() != void.class) {
                    continue;
                }
                boolean matches = true;
                for (int i = 0; i < expected.length; ++i) {
                    if (!parameters[i].getName().equals(expected[i])) {
                        matches = false;
                        break;
                    }
                }
                if (matches) {
                    return null;
                }
            }
            return "MinimapRadarPainter#drawRadar(GuiDraw,float,float,int,float,PlayerView,float,float,float) not found";
        } catch (Throwable e) {
            return "cannot inspect the conflux minimap: " + e;
        }
    }

    @Override
    public boolean isEnabled() {
        return enable;
    }

    public String getUnsupportedReason() {
        return unsupportedReason;
    }

    /**
     * 判断界面是否为 conflux 全屏地图。按类名沿继承链比对，避免未安装 conflux 时直接引用目标类
     * 触发 {@code NoClassDefFoundError}。
     */
    public static boolean isMapScreen(Screen screen) {
        if (screen == null) {
            return false;
        }
        for (Class<?> type = screen.getClass(); type != null; type = type.getSuperclass()) {
            if (SCREEN_CLASS.equals(type.getName())) {
                return true;
            }
        }
        return false;
    }
}
