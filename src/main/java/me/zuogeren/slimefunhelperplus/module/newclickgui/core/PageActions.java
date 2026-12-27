package me.zuogeren.slimefunhelperplus.module.newclickgui.core;

import java.util.List;
import me.matl114.gui.interfaces.ElementFactory;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.modules.task.ConfigManager;
import me.zuogeren.slimefunhelperplus.hostgui.HostEditors;
import me.zuogeren.slimefunhelperplus.hostgui.ModuleActionRegistry;
import me.zuogeren.slimefunhelperplus.hostgui.ModuleActionRegistry.Action;

/**
 * 配置页动作行供给入口：处理宿主模块动作，并查询 {@link ModuleActionRegistry} 获取插件各模块注册的动作行。
 */
public final class PageActions {
    private PageActions() {}

    /** 按宿主或自研模块补充页面专属动作行；没有则返回空表。 */
    public static List<Action> forModule(BaseModule module, ElementFactory popupFactory) {
        if (module instanceof ConfigManager manager) {
            return List.of(
                    new Action(
                            "保存配置快照",
                            "把当前配置写成一份快照",
                            "保存",
                            "选一个位置保存快照：当前所有配置一起写成文件，以后可以整份读回来。",
                            () -> HostEditors.openSnapshot(manager, popupFactory, true)),
                    new Action(
                            "读取配置快照",
                            "从快照文件整份恢复",
                            "读取",
                            "选一个快照文件读回来：文件里的配置会整份套到当前配置上。",
                            () -> HostEditors.openSnapshot(manager, popupFactory, false)));
        }
        return ModuleActionRegistry.forModule(module, popupFactory);
    }
}
