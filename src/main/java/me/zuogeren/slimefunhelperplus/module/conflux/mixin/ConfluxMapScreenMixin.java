package me.zuogeren.slimefunhelperplus.module.conflux.mixin;

import cn.net.rms.confluxmap.core.predict.StructureIndex;
import cn.net.rms.confluxmap.core.task.SessionGuard;
import cn.net.rms.confluxmap.mc.ui.GuiDraw;
import cn.net.rms.confluxmap.mc.ui.screen.FullscreenMapLocationMenu;
import cn.net.rms.confluxmap.mc.ui.screen.FullscreenMapScreen;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicBoolean;
import me.zuogeren.slimefunhelperplus.module.conflux.ConfluxMapHooks;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxCompletedStructures;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxMenuButtonSpec;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxMenuContext;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxMenuOverlay;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxMenuRowHost;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxMenuTarget;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxStateAccess;
import me.zuogeren.slimefunhelperplus.module.conflux.hooks.ConfluxStructureTarget;
import me.matl114.utils.Debug;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 将右键位置菜单自定义条目并入 conflux 全屏地图位置菜单。
 *
 * <p>分工：由 {@code ConfluxMenuControllerMixin} 在 {@code locationMenuButtonSpecs} 返回时追加
 * 额外 {@code ButtonSpec}；本类负责扩展面板背景（{@code renderContents} RETURN）、补绘超出
 * conflux 热键槽位上限的数字提示（{@code renderAfterWidgets} RETURN），并在 {@code mouseClicked}、
 * {@code keyPressed}、{@code embeddedMenuHotkeyPressed} 的 HEAD 拦截点击与热键。
 *
 * <p>包级私有访问约束：{@code FullscreenMapLocationMenu} 及其嵌套类型 {@code Bounds} / {@code Target}
 * 均为包级私有，仅在本 Mixin 合并进 {@code FullscreenMapScreen} 后享有同包访问权；禁止将这些类型
 * 泄漏至跨包普通类（否则运行期抛出 {@code IllegalAccessError}），对外统一传递 {@link ConfluxMenuTarget}。
 */
@Pseudo
@Environment(EnvType.CLIENT)
@Mixin(FullscreenMapScreen.class)
public abstract class ConfluxMapScreenMixin implements ConfluxMenuRowHost {
    /**
     * 当前位置菜单面板矩形（未打开时为 {@code null}）。
     * 经 {@link ConfluxStateAccess#bounds(Object)} 反射读取以兼容控制器布局差异，避免 {@code @Shadow} 导致应用失败。
     */
    @Unique
    private FullscreenMapLocationMenu.Bounds slimefunhelper$bounds() {
        Object value = ConfluxStateAccess.bounds(this);
        return value instanceof FullscreenMapLocationMenu.Bounds bounds ? bounds : null;
    }

    /** 当前位置菜单指向的目标（{@code FullscreenMapLocationMenu$Target}），未打开时为 {@code null}。 */
    @Unique
    private FullscreenMapLocationMenu.Target slimefunhelper$target() {
        Object value = ConfluxStateAccess.target(this);
        return value instanceof FullscreenMapLocationMenu.Target target ? target : null;
    }

    /** 未捕获到 {@code locationMenuButtonSpecs} 返回列表大小时的原生条目数兜底值，避免面板与命中判定偏移。 */
    @Unique
    private static final int slimefunhelper$FALLBACK_NATIVE_COUNT = 4;

    /** 当前视口的会话（{@code SessionGuard$Session}），获取失败返回 {@code null}。 */
    @Unique
    private SessionGuard.Session slimefunhelper$viewSession() {
        Object value = ConfluxStateAccess.viewSession(this);
        return value instanceof SessionGuard.Session session ? session : null;
    }

    /**
     * 当前位置菜单条目缓存。Mixin {@code @Unique} 实例字段不可依赖声明处初始化器，
     * 须统一通过 {@link #slimefunhelper$locationMenuOptions()} 懒初始化。
     */
    @Unique
    private List<ConfluxMenuContext> slimefunhelper$locationMenuOptions;

    @Unique
    private ConfluxMenuTarget slimefunhelper$locationMenuClickTarget;

    /** 当前显示的插件菜单行数（0 表示不显示） */
    @Unique
    private int slimefunhelper$extraRowsShown;

    /** 在 {@code locationMenuButtonSpecs} 返回处记录的原生条目数 */
    @Unique
    private int slimefunhelper$nativeSpecCount;

    /** {@code Target#blockY} 反射句柄缓存 */
    @Unique
    private static Method slimefunhelper$BLOCK_Y;

    /** 占位 {@code Action} 枚举类缓存 */
    @Unique
    private static Class<?> slimefunhelper$ACTION_CLASS;

    /** 探测 {@code hotkeyLabel(int)} 时的最大下标上限 */
    @Unique
    private static final int slimefunhelper$HOTKEY_PROBE_LIMIT = 16;

    /**
     * 是否已探测 conflux 热键槽位数；使用 boolean（默认 {@code false}）而非哨兵 int，
     * 避免静态 {@code @Unique} 字段未合并初始化器时误判为 0 槽位。
     */
    @Unique
    private static boolean slimefunhelper$hotkeySlotsProbed;

    /** conflux 自绘热键数字的槽位数（0.1.16 为 5，0.1.18 为 6，无热键提示版本为 0）。 */
    @Unique
    private static volatile int slimefunhelper$confluxHotkeySlotCount;

    /** 异常只记一次日志，避免每帧刷屏 */
    @Unique
    private static final AtomicBoolean slimefunhelper$warned = new AtomicBoolean();

    @Unique
    private static void slimefunhelper$warnOnce(String stage, Throwable e) {
        if (slimefunhelper$warned.compareAndSet(false, true)) {
            Debug.getLogger().warn("ConfluxMapHelper failed to " + stage + ", the extra menu rows are disabled until restart", e);
        }
    }

    /**
     * 将插件条目作为额外 {@code ButtonSpec} 追加进 conflux 按钮列表（由 {@code ConfluxMenuControllerMixin} 回调）。
     * 文本须在此处按面板宽度预截断，且 {@code tooltipKey} 不可为 {@code null}。
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    @Override
    public void slimefunhelper$appendMenuRows(List<?> specs, int nativeCount) {
        try {
            if (specs == null || specs.isEmpty()) {
                return;
            }
            List<ConfluxMenuContext> options = slimefunhelper$collectLocationMenuOptions();
            if (options.isEmpty()) {
                return;
            }
            // 从已有原生条目反射获取包级私有 ButtonSpec 类型与占位 Action 枚举
            Object sample = specs.getFirst();
            Object action = slimefunhelper$placeholderAction(sample);
            if (sample == null || action == null) {
                return;
            }
            // 记录追加前的原生条目数用于面板几何与命中判定
            this.slimefunhelper$nativeSpecCount = nativeCount;
            int lines = Math.min(options.size(), ConfluxMenuOverlay.MAX_ENTRIES);
            Font font = slimefunhelper$menuFont();
            List raw = specs;
            for (int i = 0; i < lines; ++i) {
                ConfluxMenuContext option = options.get(i);
                // labelKey 由原生按钮经 Texts.translatable 直接居中绘制，须预截断；tooltipKey 不可为 null
                Object spec = ConfluxMenuButtonSpec.create(
                        sample.getClass(),
                        action,
                        slimefunhelper$buttonLabel(option.label(), nativeCount, i, font),
                        slimefunhelper$LOCATION_MENU_TOOLTIP_KEY,
                        true);
                if (spec == null) {
                    return;
                }
                raw.add(spec);
            }
        } catch (Throwable e) {
            slimefunhelper$warnOnce("join the location menu button list", e);
        }
    }

    /** 插件菜单项悬浮提示语言 key（不可为 {@code null}，供原生 {@code hoveredLocationActionTooltip} 翻译）。 */
    @Unique
    private static final String slimefunhelper$LOCATION_MENU_TOOLTIP_KEY =
            "message.module.conflux-map-helper.location-menu.tooltip";

    /** 地图界面的字体；拿不到时返回 {@code null}（不截断） */
    @Unique
    private static Font slimefunhelper$menuFont() {
        try {
            Minecraft mc = Minecraft.getInstance();
            return mc == null ? null : mc.font;
        } catch (Throwable e) {
            return null;
        }
    }

    /** 按面板可用宽度预截断按钮文本，避免原生按钮居中渲染时溢出滚动。 */
    @Unique
    private String slimefunhelper$buttonLabel(String label, int nativeCount, int index, Font font) {
        String text = label == null ? "" : label;
        FullscreenMapLocationMenu.Bounds bounds = slimefunhelper$bounds();
        if (bounds == null) {
            // 面板几何尚未就绪时原样返回
            return text;
        }
        int maxWidth = ConfluxMenuOverlay.labelMaxWidth(bounds.x(), bounds.width(), nativeCount, index, font);
        return ConfluxMenuOverlay.truncateLabel(text, maxWidth, font);
    }

    /**
     * 渲染顺序：{@code renderContents}（地图与面板背景）→ 原生按钮控件 → {@code renderAfterWidgets}（热键数字）。
     * HEAD 建立已完成结构查询上下文，RETURN 向下扩展面板背景以免遮挡按钮。
     */
    @Inject(method = "renderContents(Lcn/net/rms/confluxmap/mc/ui/GuiDraw;IIF)V", at = @At("HEAD"), require = 0)
    private void slimefunhelper$onRenderContentsHead(
            GuiDraw draw, int mouseX, int mouseY, float tickDelta, CallbackInfo ci) {
        try {
            if (!ConfluxMapHooks.getInstance().isEnabled()) {
                ConfluxCompletedStructures.endScreenContext();
                return;
            }
            SessionGuard.Session session = slimefunhelper$viewSession();
            if (session == null || session.dimension() == null) {
                ConfluxCompletedStructures.endScreenContext();
                return;
            }
            String dimensionId = session.dimension().namespace() + ":" + session.dimension().path();
            ConfluxCompletedStructures.beginScreenContext(slimefunhelper$worldKey(session), dimensionId);
        } catch (Throwable ignored) {
            ConfluxCompletedStructures.endScreenContext();
        }
    }

    @Inject(method = "renderContents(Lcn/net/rms/confluxmap/mc/ui/GuiDraw;IIF)V", at = @At("RETURN"), require = 0)
    private void slimefunhelper$onRenderContentsReturn(
            GuiDraw draw, int mouseX, int mouseY, float tickDelta, CallbackInfo ci) {
        ConfluxCompletedStructures.endScreenContext();
        try {
            this.slimefunhelper$extraRowsShown = 0;
            if (slimefunhelper$bounds() == null || draw == null) {
                slimefunhelper$clearLocationMenuState();
                return;
            }
            List<ConfluxMenuContext> options = slimefunhelper$collectLocationMenuOptions();
            ConfluxMenuTarget target = slimefunhelper$currentLocationTarget();
            if (target == null || options.isEmpty()) {
                slimefunhelper$clearLocationMenuState();
                return;
            }
            this.slimefunhelper$locationMenuClickTarget = target;
            slimefunhelper$syncLocationMenuOptions(options);

            FullscreenMapLocationMenu.Bounds bounds = slimefunhelper$bounds();
            if (bounds == null) {
                slimefunhelper$clearLocationMenuState();
                return;
            }
            int boundsX = bounds.x();
            int boundsY = bounds.y();
            int width = bounds.width();
            int height = bounds.height();
            int nativeCount = slimefunhelper$nativeButtonCount();
            int rows = slimefunhelper$extraRowsShown =
                    Math.min(options.size(), ConfluxMenuOverlay.MAX_ENTRIES);

            boolean extended = ConfluxMenuOverlay.drawPanelExtension(
                    boundsX, boundsY, width, height, nativeCount, rows, draw::fill);
            slimefunhelper$logMerge(nativeCount, rows, boundsX, boundsY, width, height, extended);
        } catch (Throwable e) {
            this.slimefunhelper$extraRowsShown = 0;
            slimefunhelper$clearLocationMenuState();
            slimefunhelper$warnOnce("extend the location menu panel", e);
        }
    }

    /** 在原生控件绘制完成后，仅补绘超出 conflux 自绘槽位上限的插件行热键数字。 */
    @Inject(method = "renderAfterWidgets(Lcn/net/rms/confluxmap/mc/ui/GuiDraw;IIF)V", at = @At("RETURN"), require = 0)
    private void slimefunhelper$onRenderAfterWidgets(GuiDraw draw, int mouseX, int mouseY, float tickDelta, CallbackInfo ci) {
        try {
            int rows = this.slimefunhelper$extraRowsShown;
            FullscreenMapLocationMenu.Bounds bounds = slimefunhelper$bounds();
            if (rows <= 0 || bounds == null || draw == null) {
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc.font == null) {
                return;
            }
            ConfluxMenuOverlay.drawHotkeyDigits(
                    bounds.x(), bounds.y(), bounds.width(), slimefunhelper$nativeButtonCount(), rows,
                    slimefunhelper$confluxHotkeySlots(), mc.font,
                    (text, x, y, color) -> draw.drawTextWithShadow(mc.font, text, x, y, color));
        } catch (Throwable e) {
            slimefunhelper$warnOnce("draw the extra location menu hotkey digits", e);
        }
    }

    @Inject(method = "mouseClicked(Lnet/minecraft/client/input/MouseButtonEvent;Z)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void slimefunhelper$onLocationMenuMouseClicked(
            MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
        try {
            int rows = this.slimefunhelper$extraRowsShown;
            FullscreenMapLocationMenu.Bounds bounds = slimefunhelper$bounds();
            // MC 26.3 切到 SDL 后左键是 1（26.1/26.2 GLFW 为 0），统一读 InputConstants.MOUSE_BUTTON_LEFT
            if (rows <= 0 || bounds == null || event == null
                    || event.button() != com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) {
                return;
            }
            int index = slimefunhelper$locationMenuIndexAt(event.x(), event.y());
            if (index >= 0) {
                // 先关闭菜单再执行动作（对齐原生顺序），随后吞掉事件避免原生逻辑按面板外点击处理
                slimefunhelper$dismissLocationMenuThenRunAction(index);
                cir.setReturnValue(true);
                return;
            }
            // 点击在扩展面板内边距/行间隙上时仅吞掉事件、不关闭菜单，与原生面板内边距一致
            if (slimefunhelper$isOverExtraRows(event.x(), event.y())) {
                cir.setReturnValue(true);
            }
        } catch (Throwable e) {
            slimefunhelper$clearLocationMenuState();
            slimefunhelper$warnOnce("handle location menu click", e);
        }
    }

    @Inject(method = "keyPressed(Lnet/minecraft/client/input/KeyEvent;)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void slimefunhelper$onLocationMenuKeyPressed(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        try {
            if (this.slimefunhelper$extraRowsShown <= 0 || slimefunhelper$bounds() == null || event == null) {
                return;
            }
            int index = ConfluxMenuOverlay.hotkeyIndex(slimefunhelper$nativeButtonCount(), event.key());
            if (index < 0 || index >= slimefunhelper$extraRowsShown) {
                return;
            }
            // 命中插件热键槽位：先关闭菜单再执行动作，并在 HEAD 拦截以免落入原生热键处理
            slimefunhelper$dismissLocationMenuThenRunAction(index);
            cir.setReturnValue(true);
        } catch (Throwable e) {
            slimefunhelper$clearLocationMenuState();
            slimefunhelper$warnOnce("handle location menu hotkey", e);
        }
    }

    /**
     * 拦截嵌入模式下的热键捷径（{@code require = 0}，旧版 conflux 无此方法）。
     * 命中插件槽位时同样先关闭菜单再执行动作，非插件热键放行给原生处理。
     */
    @Inject(method = "embeddedMenuHotkeyPressed", at = @At("HEAD"), cancellable = true, require = 0)
    private void slimefunhelper$onEmbeddedMenuHotkeyPressed(int keyCode, CallbackInfoReturnable<Boolean> cir) {
        try {
            if (this.slimefunhelper$extraRowsShown <= 0 || slimefunhelper$bounds() == null) {
                return;
            }
            int index = ConfluxMenuOverlay.hotkeyIndex(slimefunhelper$nativeButtonCount(), keyCode);
            if (index < 0 || index >= this.slimefunhelper$extraRowsShown) {
                return;
            }
            slimefunhelper$dismissLocationMenuThenRunAction(index);
            cir.setReturnValue(true);
        } catch (Throwable e) {
            slimefunhelper$clearLocationMenuState();
            slimefunhelper$warnOnce("handle the embedded location menu hotkey", e);
        }
    }

    /** 广播菜单收集事件，获取本插件附加条目。 */
    @Unique
    private List<ConfluxMenuContext> slimefunhelper$collectLocationMenuOptions() {
        ArrayList<ConfluxMenuContext> options = new ArrayList<>();
        if (!ConfluxMapHooks.getInstance().isEnabled()) {
            // conflux 未启用或结构不兼容时不产出条目
            return options;
        }
        try {
            ConfluxMapHooks.getLocationMenuOption().broadcast(options, slimefunhelper$currentLocationTarget());
        } catch (Throwable e) {
            slimefunhelper$warnOnce("collect location menu options", e);
            options.clear();
        }
        return options;
    }

    /** 将 conflux 当前目标与结构点转换为插件自有 {@link ConfluxMenuTarget}。 */
    @Unique
    private ConfluxMenuTarget slimefunhelper$currentLocationTarget() {
        FullscreenMapLocationMenu.Target target = slimefunhelper$target();
        if (target == null) {
            return null;
        }
        String dimensionId = "minecraft:overworld";
        String worldPath = "overworld";
        String worldKey = "/";
        try {
            SessionGuard.Session session = slimefunhelper$viewSession();
            worldKey = slimefunhelper$worldKey(session);
            if (session != null && session.dimension() != null) {
                dimensionId = session.dimension().namespace() + ":" + session.dimension().path();
                worldPath = session.dimension().path();
            }
        } catch (Throwable e) {
            slimefunhelper$warnOnce("read conflux session dimension", e);
        }
        ConfluxStructureTarget structureTarget = null;
        try {
            Object rawStructure = ConfluxStateAccess.structure(this);
            if (rawStructure instanceof StructureIndex.Marker marker && marker.type() != null) {
                structureTarget = new ConfluxStructureTarget(
                        worldKey, dimensionId, marker.type().id(), marker.blockX(), marker.blockZ());
            }
        } catch (Throwable ignored) {
        }
        int x = target.blockX();
        int z = target.blockZ();
        return new ConfluxMenuTarget(
                dimensionId, worldPath, x, slimefunhelper$resolveTargetY(target), z, structureTarget);
    }

    @Unique
    private static String slimefunhelper$worldKey(SessionGuard.Session session) {
        if (session == null || session.world() == null) {
            return "/";
        }
        return ConfluxCompletedStructures.buildWorldKey(session.world().serverId(), session.world().worldId());
    }

    /** 目标 Y 优先取地面高度，否则回落到玩家当前 Y 或面板 Y。 */
    @Unique
    private int slimefunhelper$resolveTargetY(FullscreenMapLocationMenu.Target target) {
        try {
            OptionalInt groundY = slimefunhelper$invokeBlockY(target);
            if (groundY != null && groundY.isPresent()) {
                return groundY.getAsInt();
            }
        } catch (Throwable ignored) {
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.player != null) {
                return (int) Math.floor(mc.player.getY());
            }
        } catch (Throwable ignored) {
        }
        FullscreenMapLocationMenu.Bounds bounds = slimefunhelper$bounds();
        return bounds == null ? 0 : bounds.y();
    }

    /** 通过反射调用包级私有 {@code Target#blockY()}（返回地面高度，未知时为 empty）。 */
    @Unique
    private static OptionalInt slimefunhelper$invokeBlockY(Object target) throws Exception {
        Method method = slimefunhelper$blockYMethod(target.getClass());
        Object value = method.invoke(target);
        return value instanceof OptionalInt optional ? optional : OptionalInt.empty();
    }

    @Unique
    private static Method slimefunhelper$blockYMethod(Class<?> targetClass) throws NoSuchMethodException {
        Method cached = slimefunhelper$BLOCK_Y;
        if (cached != null && cached.getDeclaringClass() == targetClass) {
            return cached;
        }
        Method found = targetClass.getDeclaredMethod("blockY");
        found.setAccessible(true);
        slimefunhelper$BLOCK_Y = found;
        return found;
    }

    /** 探测并缓存 conflux 自绘热键提示的槽位数（无热键提示的版本返回 0）。 */
    @Unique
    private static int slimefunhelper$confluxHotkeySlots() {
        if (slimefunhelper$hotkeySlotsProbed) {
            return slimefunhelper$confluxHotkeySlotCount;
        }
        int slots = slimefunhelper$probeConfluxHotkeySlots();
        slimefunhelper$confluxHotkeySlotCount = slots;
        slimefunhelper$hotkeySlotsProbed = true;
        return slots;
    }

    /** 优先通过 {@code hotkeyLabel(int)} 返回值判定槽位数，失败时回落读取 {@code HOTKEY_KEYS.length}。 */
    @Unique
    private static int slimefunhelper$probeConfluxHotkeySlots() {
        Class<?> menu = FullscreenMapLocationMenu.class;
        try {
            Method hotkeyLabel = menu.getDeclaredMethod("hotkeyLabel", int.class);
            hotkeyLabel.setAccessible(true);
            int slots = 0;
            for (int index = 0; index < slimefunhelper$HOTKEY_PROBE_LIMIT; ++index) {
                if (hotkeyLabel.invoke(null, index) == null) {
                    break;
                }
                slots = index + 1;
            }
            return slots;
        } catch (Throwable ignored) {
        }
        try {
            Field keys = menu.getDeclaredField("HOTKEY_KEYS");
            keys.setAccessible(true);
            Object value = keys.get(null);
            if (value instanceof int[] array) {
                return array.length;
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    /**
     * 为插件 {@code ButtonSpec} 借用已存在的 {@code Action.CLEAR_HIGHLIGHT} 常量作为占位值。
     * 该常量在 {@code addLocationMenuButtons} 的 switch 中落入空分支（不会覆盖
     * {@code teleportLocationButton} 等按钮引用），且即便误触发 {@code runLocationAction}
     * 也仅清除客户端高亮，无传送或发包副作用。
     */
    @Unique
    private static Object slimefunhelper$placeholderAction(Object sample) {
        if (sample == null) {
            return null;
        }
        try {
            Class<?> actionClass = slimefunhelper$ACTION_CLASS;
            if (actionClass == null) {
                Method actionAccessor = sample.getClass().getDeclaredMethod("action");
                actionAccessor.setAccessible(true);
                Object existing = actionAccessor.invoke(sample);
                if (existing == null) {
                    return null;
                }
                actionClass = existing.getClass();
                slimefunhelper$ACTION_CLASS = actionClass;
            }
            @SuppressWarnings({"unchecked", "rawtypes"})
            Object value = Enum.valueOf((Class<? extends Enum>) actionClass.asSubclass(Enum.class), "CLEAR_HIGHLIGHT");
            return value;
        } catch (Throwable e) {
            return null;
        }
    }

    /** 返回当次菜单的原生条目数；未记录时使用兜底值 {@link #slimefunhelper$FALLBACK_NATIVE_COUNT}。 */
    @Unique
    private int slimefunhelper$nativeButtonCount() {
        int count = this.slimefunhelper$nativeSpecCount;
        return count > 0 ? count : slimefunhelper$FALLBACK_NATIVE_COUNT;
    }

    /** 懒初始化访问器（避免依赖 Mixin {@code @Unique} 字段声明初始化器）。 */
    @Unique
    private List<ConfluxMenuContext> slimefunhelper$locationMenuOptions() {
        if (this.slimefunhelper$locationMenuOptions == null) {
            this.slimefunhelper$locationMenuOptions = new ArrayList<>();
        }
        return this.slimefunhelper$locationMenuOptions;
    }

    @Unique
    private void slimefunhelper$syncLocationMenuOptions(List<ConfluxMenuContext> options) {
        List<ConfluxMenuContext> entries = slimefunhelper$locationMenuOptions();
        entries.clear();
        entries.addAll(options);
    }

    @Unique
    private int slimefunhelper$locationMenuIndexAt(double mouseX, double mouseY) {
        FullscreenMapLocationMenu.Bounds bounds = slimefunhelper$bounds();
        int rows = this.slimefunhelper$extraRowsShown;
        if (bounds == null || rows <= 0) {
            return -1;
        }
        int nativeCount = slimefunhelper$nativeButtonCount();
        for (int i = 0; i < rows; ++i) {
            if (ConfluxMenuOverlay.isOverRow(
                    bounds.x(), bounds.y(), bounds.width(), nativeCount, i, mouseX, mouseY)) {
                return i;
            }
        }
        return -1;
    }

    /** 鼠标是否落在「我们补出来的那块面板区域」里 */
    @Unique
    private boolean slimefunhelper$isOverExtraRows(double mouseX, double mouseY) {
        FullscreenMapLocationMenu.Bounds bounds = slimefunhelper$bounds();
        int rows = this.slimefunhelper$extraRowsShown;
        if (bounds == null || rows <= 0) {
            return false;
        }
        return ConfluxMenuOverlay.isOverExtraRows(
                bounds.x(), bounds.y(), bounds.width(), bounds.height(),
                slimefunhelper$nativeButtonCount(), rows, mouseX, mouseY);
    }


    /**
     * 先关闭位置菜单并清空插件运行态，再执行对应动作。
     * 顺序与原生 {@code performPendingLocationAction} 一致，避免动作打开其他界面后被 dismiss 干扰；
     * 即使 dismiss 失败仍继续清理并执行动作，防止过期条目被重复触发。
     */
    @Unique
    private void slimefunhelper$dismissLocationMenuThenRunAction(int index) {
        // 必须在 dismiss 与 clearLocationMenuState 之前捕获条目与目标，清空后无法再读取
        List<ConfluxMenuContext> options = slimefunhelper$locationMenuOptions();
        ConfluxMenuContext option = index >= 0 && index < options.size() ? options.get(index) : null;
        ConfluxMenuTarget target = this.slimefunhelper$locationMenuClickTarget;
        try {
            ConfluxStateAccess.dismiss(this);
        } catch (Exception e) {
            slimefunhelper$warnDismissOnce(e);
        }
        try {
            slimefunhelper$clearLocationMenuState();
        } catch (Exception e) {
            slimefunhelper$warnOnce("clear our location menu state", e);
        }
        if (option != null && target != null) {
            option.accept(target);
        }
    }

    /** dismissLocationMenu 失败只报一次，避免每次点击都刷一条 */
    @Unique
    private static final AtomicBoolean slimefunhelper$dismissWarned = new AtomicBoolean();

    @Unique
    private static void slimefunhelper$warnDismissOnce(Throwable e) {
        if (slimefunhelper$dismissWarned.compareAndSet(false, true)) {
            Debug.getLogger().warn(
                    "ConfluxMapHelper failed to dismiss the conflux location menu; our rows still work but the menu may stay open",
                    e);
        }
    }

    /** 仅清理本插件菜单运行态，不修改 conflux 字段。 */
    @Unique
    private void slimefunhelper$clearLocationMenuState() {
        this.slimefunhelper$extraRowsShown = 0;
        this.slimefunhelper$locationMenuClickTarget = null;
        slimefunhelper$locationMenuOptions().clear();
    }

    /** 行数或热键槽位数变化时记录一次合并菜单几何信息。 */
    @Unique
    private void slimefunhelper$logMerge(
            int nativeCount, int rows, int boundsX, int boundsY, int width, int height, boolean extended) {
        int hotkeySlots = slimefunhelper$confluxHotkeySlots();
        int signature = (nativeCount * 31 + rows) * 31 + hotkeySlots;
        if (signature == slimefunhelper$lastLoggedSignature) {
            return;
        }
        slimefunhelper$lastLoggedSignature = signature;
        Debug.getLogger()
                .info("[ConfluxMapHelper] location menu merged: nativeRows={} ourRows={} panelX={} panelY={} panelWidth={} nativePanelHeight={} extended={} firstOurRowTopY={} rowHeight={} confluxHotkeySlots={} ourDigitRows={}",
                        nativeCount, rows, boundsX, boundsY, width, height, extended,
                        ConfluxMenuOverlay.rowY(boundsY, nativeCount), ConfluxMenuOverlay.BUTTON_HEIGHT,
                        hotkeySlots, ConfluxMenuOverlay.ownDigitRowCount(nativeCount, rows, hotkeySlots));
    }

    @Unique
    private static int slimefunhelper$lastLoggedSignature = -1;

}
