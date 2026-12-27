package me.zuogeren.slimefunhelperplus.module.afkbot;

import me.matl114.events.Listener;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.utils.ClientUtils;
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
        if (ClientUtils.getScreen() != null) {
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
        manager.stopAll(false);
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
