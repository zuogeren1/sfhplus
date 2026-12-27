package me.zuogeren.slimefunhelperplus.module.patches;

import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.managers.Configs;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.DoubleRef;
import me.matl114.managers.config.FlagRef;
import me.zuogeren.slimefunhelperplus.config.PluginConfig;

/**
 * 集中管理 SlimeFunHelper+ 对宿主模块与客户端运行环境的各项修补开关。
 *
 * <p>不绑定模块总开关（样式同 {@code Settings}）：Bug 修复类条目默认开启，行为改写类条目默认关闭；
 * 在模块尚未初始化或重载空窗期，静态读取方法回落到对应条目的默认值。
 */
public class HostPatchesModule extends BaseModule {
    public static HostPatchesModule INSTANCE;

    private static final Config CONFIG = PluginConfig.get();

    public final ModulePath root = makePath(CONFIG, "host-patches");

    {
        // 在构建 FlagRef 前将旧版 settings.vanilla-creative-flight 迁入本模块，保留老用户的原设置
        portConfigs(makePath(CONFIG, "settings").add("vanilla-creative-flight"), root.add("vanilla-creative-flight"));
    }

    /** 修复 PacketMine 开启「单击仅挖一次」后切块误破坏旧方块、空挥解锁旧方块及锁定态双挖切工具中断问题。 */
    public final FlagRef packetMineOnceFix = flagBuilder(root.add("packet-mine-once-fix"))
            .defaultValue(true)
            .build();

    /** 修复禁用同刻多破时，单击 B 再单击 A 会吞掉 A 导致无法双挖的问题（改为顺延到下一刻补发 START）。 */
    public final FlagRef doubleBreakNextTickStart = flagBuilder(root.add("double-break-next-tick-start"))
            .defaultValue(true)
            .build();

    /** 修复宿主 ChestHistory 容器缓存读盘缺动态注册表、单条编码异常中断整批保存以及跨区块大箱误删问题。 */
    public final FlagRef chestHistoryPersistenceFix = flagBuilder(root.add("chest-history-persistence-fix"))
            .defaultValue(true)
            .build();

    /** 修复直接退出客户端时宿主 ServerStorage 异步保存尚未落盘即被 JVM 终止导致的容器缓存丢失。 */
    public final FlagRef serverStorageSaveOnLeave = flagBuilder(root.add("server-storage-save-on-leave"))
            .defaultValue(true)
            .build();

    /** 使用原版创造飞行物理重写宿主 Flight 的 CREATIVE 模式，并放开其他 mod 调整飞行速度。 */
    public final FlagRef vanillaCreativeFlight = flagBuilder(root.add("vanilla-creative-flight"))
            .defaultValue(false)
            .build();

    /** 限制宿主 Flight「飞行挖掘修复」的最大离地高度（格）；超过该高度时跳过着地伪装以防坠机，0 表示不限制。 */
    public final DoubleRef flightMineFixMaxGroundDistance = doubleBuilder(
                    root.add("flight-mine-fix-max-ground-distance"))
            .defaultValue(0.0D)
            .validator(Configs.doubleRange(0.0D, 256.0D))
            .build();

    /** 为宿主与插件 GenericScreen 界面中的输入框补齐右键快速清空并聚焦支持。 */
    public final FlagRef editBoxRightClickClear = flagBuilder(root.add("edit-box-right-click-clear"))
            .defaultValue(true)
            .build();

    /** 26.3+（SDL）下拦截越界键码传入 InputConstants#isKeyDown，避免第三方模组残留 -1 键码导致崩溃或鼠标失灵。 */
    public final FlagRef sdlKeyGuard = flagBuilder(root.add("sdl-key-guard"))
            .defaultValue(true)
            .show(HostPatchesModule::isSdlPlatform)
            .build();

    public HostPatchesModule() {
        super("HostPatches");
        INSTANCE = this;
    }

    public static boolean isPacketMineOnceFixEnabled() {
        HostPatchesModule module = INSTANCE;
        return module == null || module.packetMineOnceFix == null || module.packetMineOnceFix.get();
    }

    public static boolean isDoubleBreakNextTickStartEnabled() {
        HostPatchesModule module = INSTANCE;
        return module == null || module.doubleBreakNextTickStart == null || module.doubleBreakNextTickStart.get();
    }

    public static boolean isChestHistoryPersistenceFixEnabled() {
        HostPatchesModule module = INSTANCE;
        return module == null || module.chestHistoryPersistenceFix == null || module.chestHistoryPersistenceFix.get();
    }

    public static boolean isServerStorageSaveOnLeaveEnabled() {
        HostPatchesModule module = INSTANCE;
        return module == null || module.serverStorageSaveOnLeave == null || module.serverStorageSaveOnLeave.get();
    }

    public static boolean isVanillaCreativeFlightEnabled() {
        HostPatchesModule module = INSTANCE;
        return module != null
                && module.vanillaCreativeFlight != null
                && module.vanillaCreativeFlight.get();
    }

    public static double getFlightMineFixMaxGroundDistance() {
        HostPatchesModule module = INSTANCE;
        if (module == null || module.flightMineFixMaxGroundDistance == null) {
            return 0.0D;
        }
        return module.flightMineFixMaxGroundDistance.get();
    }

    public static boolean isEditBoxRightClickClearEnabled() {
        HostPatchesModule module = INSTANCE;
        return module == null || module.editBoxRightClickClear == null || module.editBoxRightClickClear.get();
    }

    public static boolean isSdlKeyGuardEnabled() {
        HostPatchesModule module = INSTANCE;
        return module == null || module.sdlKeyGuard == null || module.sdlKeyGuard.get();
    }

    private static boolean isSdlPlatform() {
        //#if MC >= 260300
        //$$ return true;
        //#else
        return false;
        //#endif
    }
}
