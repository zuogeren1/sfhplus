package me.zuogeren.slimefunhelperplus.module.afkbot;

import me.matl114.events.Listener;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.managers.Configs;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.ConfigEnum;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.StringRef;
import me.matl114.managers.input.MultiKeyBind;
import me.zuogeren.slimefunhelperplus.config.PluginConfig;

/**
 * 后台挂机小号模块：在同一个游戏进程中建立独立轻量协议连接，支持离线/IAS 正版账号、自动重连、进服命令与聊天日志。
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

    public final StringRef serverAddress = builder(root.add("server-address"), String.class)
            .defaultValue("")
            .build();

    public final EnumRef<AccountMode> accountMode = builder(root.add("account-mode"), AccountMode.class)
            .defaultValue(AccountMode.OFFLINE)
            .build();

    public final StringRef offlineUsername = builder(root.add("offline-username"), String.class)
            .defaultValue("AfkBot")
            .build();

    public final StringRef iasAccount = builder(root.add("ias-account"), String.class)
            .defaultValue("")
            .build();

    public final StringRef iasPassword = builder(root.add("ias-password"), String.class)
            .defaultValue("")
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

    public final AfkBotSession session = new AfkBotSession(this);
    private String pendingStartAddress;

    public AfkBotModule() {
        super("AfkBot");
        INSTANCE = this;
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreGameTick(), this::onPreGameTick);
        registerCommandBootstrap(mainCommand -> {
            mainCommand.getMainCommand().getSubCommands().removeIf(sub -> "afkbot".equals(sub.getName()));
            mainCommand.registerAsSubCommand("afkbot", new AfkBotCommand(this));
        });
    }

    @Override
    public void unregisterAll() {
        session.stop(true);
        super.unregisterAll();
    }

    public void startWithAddress(String address) {
        String target = address == null || address.isBlank() ? null : address.trim();
        if (!enable.get()) {
            pendingStartAddress = target;
            enable.set(true);
            return;
        }
        session.start(target);
    }

    @Override
    public void onEnableModule() {
        String target = pendingStartAddress;
        pendingStartAddress = null;
        session.start(target);
    }

    @Override
    public void onDisableModule() {
        session.stop(false);
    }

    private void onPreGameTick() {
        if (enable.get() || session.isWantRunning() || session.connection() != null) {
            session.tick();
        }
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
