package me.zuogeren.slimefunhelperplus.module.afkbot;

import java.util.List;
import me.matl114.events.Listener;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.managers.Configs;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.ConfigEnum;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.StringRef;
import me.matl114.managers.input.MultiKeyBind;
import me.zuogeren.slimefunhelperplus.config.PluginConfig;
import me.zuogeren.slimefunhelperplus.hostgui.ModuleActionRegistry;
import me.zuogeren.slimefunhelperplus.hostgui.PluginScreenRegistry;

/**
 * 后台挂机小号模块：支持同一游戏进程下多个轻量协议小号同时在线，各小号独立配置与启停，总开关关闭时一键断开全部小号。
 */
public final class AfkBotModule extends BaseModule {
    public static AfkBotModule INSTANCE;

    private static final Config CONFIG = PluginConfig.get();

    public final ModulePath root = makePath(CONFIG, "afk-bot");

    public final FlagRef enable = flagBuilder(root.addEnable())
            .defaultValue(false)
            .build();

    public final KeyBindRef hotkey = moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable())
            .build();

    public final KeyBindRef openManagerHotkey = hotkey(root.add("open-manager-hotkey"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler(this::onOpenManagerHotkey))
            .build();

    public final StringRef serverAddress = builder(root.add("server-address"), String.class)
            .defaultValue("")
            .build();

    public final IntRef startIntervalSeconds = intBuilder(root.add("start-interval-seconds"))
            .defaultValue(5)
            .validator(Configs.intRange(0, 60))
            .build();

    public final FlagRef autoReconnect = flagBuilder(root.add("auto-reconnect"))
            .defaultValue(true)
            .build();

    public final IntRef reconnectDelaySeconds = intBuilder(root.add("reconnect-delay-seconds"))
            .defaultValue(10)
            .validator(Configs.intRange(3, 300))
            .build();

    public final StringRef joinCommands = builder(root.add("join-commands"), String.class)
            .defaultValue("")
            .build();

    public final IntRef joinCommandDelayTicks = intBuilder(root.add("join-command-delay-ticks"))
            .defaultValue(40)
            .validator(Configs.intRange(0, 600))
            .build();

    public final FlagRef forwardChat = flagBuilder(root.add("forward-chat"))
            .defaultValue(false)
            .build();

    public final FlagRef ignoreOtherPlayerChat = flagBuilder(root.add("ignore-other-player-chat"))
            .defaultValue(false)
            .build();

    public final IntRef chatLogSize = intBuilder(root.add("chat-log-size"))
            .defaultValue(50)
            .validator(Configs.intRange(10, 500))
            .build();

    public final FlagRef autoRespawn = flagBuilder(root.add("auto-respawn"))
            .defaultValue(true)
            .build();

    public final AfkBotManager manager = new AfkBotManager(this);

    public AfkBotModule() {
        super("AfkBot");
        INSTANCE = this;
        bindFlag(enable);
        ModuleActionRegistry.register(AfkBotModule.class, (afk, factory) -> {
            int online = afk.manager.onlineCount();
            int running = afk.manager.runningCount();
            int total = afk.manager.totalCount();
            return List.of(
                    new ModuleActionRegistry.Action(
                            "管理挂机小号",
                            "在线 " + online + " / 运行 " + running + " / 共 " + total + " 个",
                            "管理",
                            "打开多小号管理界面：新增/编辑/删除小号档案、单独或一键启停、查看日志与代发消息；也可在「打开管理界面热键」绑定快捷键。",
                            afk::openManagerScreen),
                    new ModuleActionRegistry.Action(
                            "一键全部断开",
                            running > 0 ? "当前运行中 " + running + " 个小号" : "当前无运行中小号",
                            "全停",
                            "立即断开并停止所有在线、连接中、排队中或重连中的挂机小号。",
                            () -> {
                                afk.manager.stopAll(false);
                                if (afk.enable.get()) {
                                    afk.enable.set(false);
                                }
                            }));
        });
        PluginScreenRegistry.register(new PluginScreenRegistry.ScreenEntry(
                "open_afkbot_manager",
                50,
                "AfkBot",
                "sfhplus.quickmenu.screen.open_afkbot_manager",
                "AfkBot: 打开多小号管理界面",
                AfkBotManagerScreen::open));
    }

    @Override
    public void registerAll() {
        super.registerAll();
        manager.init();
        registerListener(Listener.getPreGameTick(), this::onPreGameTick);
        registerCommandBootstrap(mainCommand -> {
            mainCommand.getMainCommand().getSubCommands().removeIf(sub -> "afkbot".equals(sub.getName()));
            mainCommand.registerAsSubCommand("afkbot", new AfkBotCommand(this));
        });
    }

    @Override
    public void unregisterAll() {
        manager.stopAll(true);
        super.unregisterAll();
    }

    public void openManagerScreen() {
        AfkBotManagerScreen.open();
    }

    private boolean onOpenManagerHotkey() {
        if (HostScreens.current() != null) {
            return false;
        }
        openManagerScreen();
        return true;
    }

    @Override
    public void onEnableModule() {
        super.onEnableModule();
        // 各小号在管理界面或命令中独立启停；开启总开关时不自动批量建连
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        manager.stopAll(manager.runningCount() == 0);
    }

    private void onPreGameTick() {
        manager.tickAll();
    }

    public enum AccountMode implements ConfigEnum {
        OFFLINE,
        IAS;

        @Override
        public String getConfigEnumType() {
            return "sfhplus_afkbot_account_mode";
        }
    }
}
