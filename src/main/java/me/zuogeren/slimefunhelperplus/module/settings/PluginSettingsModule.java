package me.zuogeren.slimefunhelperplus.module.settings;

import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.ConfigEnum;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.zuogeren.slimefunhelperplus.config.PluginConfig;
import net.fabricmc.loader.api.FabricLoader;

/**
 * SlimeFunHelper+ 插件的统一设置模块。
 *
 * <p>集中存放跨模块公共配置（不绑总开关，样式与 {@code NewClickGui}、宿主 {@code ClientExtra} 一致），
 * 提供模块命名语言切换以及宿主行为重写等公共选项。
 */
public class PluginSettingsModule extends BaseModule {
    public static PluginSettingsModule INSTANCE;

    private static final Config CONFIG = PluginConfig.get();

    public final ModulePath root = makePath(CONFIG, "settings");

    /** 插件模块名语言：仅切换插件模块显示名称，介绍、tooltip 与配置项保持中文不动。 */
    public final EnumRef<LanguageMode> language = builder(root.add("language"), LanguageMode.class)
            .defaultValue(LanguageMode.ENGLISH)
            .build();

    /** 是否使用原版创造飞行重写宿主 Flight 的 CREATIVE 模式，并放开其他 mod 调整飞行速度。 */
    public final FlagRef vanillaCreativeFlight = flagBuilder(root.add("vanilla-creative-flight"))
            .defaultValue(false)
            .build();

    /** 是否在 Litematica-Printer (Hana) 放置方块时跳过本地预测直接发送放置包（仅安装该分支打印机时显示）。 */
    public final FlagRef printerPlaceUsePacket = flagBuilder(root.add("printer-place-use-packet"))
            .defaultValue(false)
            .show(PluginSettingsModule::isHanaPrinterBranchLoaded)
            .build();

    /** 是否在 Litematica-Printer (Hana) 挖掘模式中接入宿主双挖槽位（需同时开启宿主 MineExtra 双挖）。 */
    public final FlagRef printerMineDoubleBreak = flagBuilder(root.add("printer-mine-double-break"))
            .defaultValue(false)
            .show(PluginSettingsModule::isHanaPrinterBranchLoaded)
            .build();

    /** 是否在服务端未安装 JEI 时改由客户端模拟点击执行配方转移（仅安装 JEI 时显示）。 */
    public final FlagRef jeiClientTransfer = flagBuilder(root.add("jei-client-transfer"))
            .defaultValue(true)
            .show(() -> FabricLoader.getInstance().isModLoaded("jei"))
            .build();

    private static volatile Boolean cachedHanaPrinterBranch;

    public PluginSettingsModule() {
        super("Settings");
        INSTANCE = this;
    }

    /** 当前是否应将插件模块显示名称切换为中文（默认英文）。 */
    public static boolean isChineseModuleNames() {
        PluginSettingsModule module = INSTANCE;
        return module != null && module.language != null && module.language.get() == LanguageMode.CHINESE;
    }

    /** 当前是否启用原版创造飞行重写（默认关闭）。 */
    public static boolean isVanillaCreativeFlightEnabled() {
        PluginSettingsModule module = INSTANCE;
        return module != null
                && module.vanillaCreativeFlight != null
                && module.vanillaCreativeFlight.get();
    }

    /** 当前是否应让 Litematica-Printer (Hana) 使用数据包放置方块。 */
    public static boolean isPrinterPlaceUsePacketEnabled() {
        PluginSettingsModule module = INSTANCE;
        return module != null
                && module.printerPlaceUsePacket != null
                && module.printerPlaceUsePacket.get()
                && isHanaPrinterBranchLoaded();
    }

    /** 当前是否应在 Litematica-Printer (Hana) 挖掘模式中启用宿主双挖适配。 */
    public static boolean isPrinterMineDoubleBreakEnabled() {
        PluginSettingsModule module = INSTANCE;
        return module != null
                && module.printerMineDoubleBreak != null
                && module.printerMineDoubleBreak.get()
                && isHanaPrinterBranchLoaded();
    }

    /** 当前是否应在服务端未安装 JEI 时启用客户端配方填充。 */
    public static boolean isJeiClientTransferEnabled() {
        PluginSettingsModule module = INSTANCE;
        return module != null
                && module.jeiClientTransfer != null
                && module.jeiClientTransfer.get()
                && FabricLoader.getInstance().isModLoaded("jei");
    }

    /** 判断当前运行环境是否安装了移除 PRINT_USE_PACKET 后的 Hana/Yur1Ca 分支 Litematica-Printer。 */
    public static boolean isHanaPrinterBranchLoaded() {
        Boolean cached = cachedHanaPrinterBranch;
        if (cached != null) {
            return cached;
        }
        boolean detected = detectHanaPrinterBranch();
        cachedHanaPrinterBranch = detected;
        return detected;
    }

    private static boolean detectHanaPrinterBranch() {
        if (!FabricLoader.getInstance().isModLoaded("litematica-printer")) {
            return false;
        }
        try {
            ClassLoader cl = PluginSettingsModule.class.getClassLoader();
            Class.forName("me.aleksilassila.litematica.printer.runtime.RuntimeAccess", false, cl);
            Class.forName(
                    "me.aleksilassila.litematica.printer.mixin_extension.MultiPlayerGameModeExtension",
                    false,
                    cl);
            Class.forName("me.aleksilassila.litematica.printer.printer.ActionManager", false, cl);
            Class<?> placementCls = Class.forName(
                    "me.aleksilassila.litematica.printer.config.Configs$Placement", false, cl);
            try {
                placementCls.getDeclaredField("PRINT_USE_PACKET");
                return false;
            } catch (NoSuchFieldException expected) {
                return true;
            }
        } catch (Throwable ignored) {
            return false;
        }
    }

    public enum LanguageMode implements ConfigEnum {
        ENGLISH,
        CHINESE;

        @Override
        public String getConfigEnumType() {
            return "sfhplus_module_language";
        }
    }
}
