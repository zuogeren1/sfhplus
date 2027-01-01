package me.zuogeren.slimefunhelperplus.config;

import java.nio.file.Path;
import me.matl114.managers.config.Config;
import me.matl114.plugins.api.PluginHosts;
import net.fabricmc.loader.api.FabricLoader;

/**
 * 插件统一配置 {@code config/slimefunhelper-plus/config.yml}。
 * 配置名 {@code sfhelperplus} 须为 ASCII，避免构造 {@code Identifier} 时抛异常。
 */
public final class PluginConfig {
    public static final String PLUGIN_ID = "slimefunhelper-plus";

    private static Config config;

    private PluginConfig() {}

    public static synchronized Config get() {
        if (config == null) {
            Path configDir = FabricLoader.getInstance().getConfigDir();
            PluginConfigMigration.run(configDir);
            config = PluginHosts.context().config().load(PluginConfigMigration.TARGET_FILE, "sfhelperplus");
        }
        return config;
    }
}
