package me.zuogeren.slimefunhelperplus.hostgui;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.api.BaseModule;
import org.jetbrains.annotations.Nullable;

/**
 * 模块配置页自定义动作行注册表：允许各业务模块自行登记「配置表之外的快捷操作行」，
 * 供 {@code newclickgui} 统一渲染，避免界面模块反向依赖各业务模块。
 */
public final class ModuleActionRegistry {
    /**
     * 页面自定义动作：配置表之外的一个操作，整行可点。
     *
     * @param label  行名，写动作对应的对象
     * @param detail 右侧现状说明（人数、当前字体等），无则传空串
     * @param chip   行尾可点块文案，写动词
     * @param tip    悬停说明，空串表示不显示说明框
     */
    public record Action(String label, String detail, String chip, String tip, Runnable run) {}

    private static final Map<Class<?>, BiFunction<BaseModule, ElementFactory, List<Action>>> PROVIDERS =
            new ConcurrentHashMap<>();

    private ModuleActionRegistry() {}

    @SuppressWarnings("unchecked")
    public static <T extends BaseModule> void register(
            Class<T> moduleType, BiFunction<T, ElementFactory, List<Action>> provider) {
        if (moduleType == null || provider == null) {
            return;
        }
        PROVIDERS.put(
                moduleType,
                (module, factory) -> provider.apply((T) module, factory));
    }

    public static List<Action> forModule(@Nullable BaseModule module, ElementFactory popupFactory) {
        if (module == null) {
            return List.of();
        }
        BiFunction<BaseModule, ElementFactory, List<Action>> exact = PROVIDERS.get(module.getClass());
        if (exact != null) {
            List<Action> actions = exact.apply(module, popupFactory);
            return actions == null ? List.of() : actions;
        }
        for (Map.Entry<Class<?>, BiFunction<BaseModule, ElementFactory, List<Action>>> entry : PROVIDERS.entrySet()) {
            if (entry.getKey().isInstance(module)) {
                List<Action> actions = entry.getValue().apply(module, popupFactory);
                return actions == null ? List.of() : actions;
            }
        }
        return List.of();
    }
}
