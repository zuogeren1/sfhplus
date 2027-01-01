package me.zuogeren.slimefunhelperplus.module.conflux.hooks;

import java.lang.reflect.Constructor;

/**
 * {@code FullscreenMapLocationMenu$ButtonSpec} 的反射构造桥。
 *
 * <p>{@code ButtonSpec} 为 conflux 包级私有 record，无法在外部包直接引用或构造；
 * 本类仅依赖 {@code Class}/{@code Object}，隔离对 conflux 类型的直接引用。
 */
public final class ConfluxMenuButtonSpec {
    /** ButtonSpec 的规范构造器：{@code (Action, String labelKey, String tooltipKey, boolean active)} */
    private static Constructor<?> cached;
    private static boolean unavailable;

    private ConfluxMenuButtonSpec() {}

    /**
     * 反射构造 {@code ButtonSpec} 实例；反射失败时返回 {@code null}。
     *
     * @param specClass  运行期获取的 {@code ButtonSpec} 类型
     * @param action     任意已存在的原生 {@code Action} 枚举值（仅用于占位渲染，实际点击由自定义注入拦截）
     * @param labelKey   按钮文本或翻译键
     * @param tooltipKey 悬浮提示翻译键，可为 {@code null}
     * @param active     是否激活
     */
    public static Object create(
            Class<?> specClass, Object action, String labelKey, String tooltipKey, boolean active) {
        if (specClass == null || action == null || unavailable) {
            return null;
        }
        try {
            Constructor<?> constructor = cached;
            if (constructor == null || constructor.getDeclaringClass() != specClass) {
                constructor = specClass.getDeclaredConstructor(
                        action.getClass(), String.class, String.class, boolean.class);
                constructor.setAccessible(true);
                cached = constructor;
            }
            return constructor.newInstance(action, labelKey, tooltipKey, active);
        } catch (Throwable e) {
            // 构造签名不匹配时标记不可用，避免每帧重试反射
            unavailable = true;
            return null;
        }
    }
}
