package me.zuogeren.slimefunhelperplus.module.conflux.hooks;

import java.util.function.Consumer;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * conflux-map 右键位置菜单中的自定义条目。
 * {@code label} 在收集阶段已解析为纯文本。
 */
@Getter
@Accessors(fluent = true)
public class ConfluxMenuContext {
    final String label;
    final Consumer<ConfluxMenuTarget> action;

    public ConfluxMenuContext(String label, Consumer<ConfluxMenuTarget> action) {
        this.label = label;
        this.action = action;
    }

    /** 动作异常时静默忽略，避免影响地图界面 */
    public void accept(ConfluxMenuTarget target) {
        try {
            action.accept(target);
        } catch (Throwable ignored) {
        }
    }
}
