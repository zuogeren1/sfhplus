package me.zuogeren.slimefunhelperplus;

import java.util.function.Supplier;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModuleGroup;
import me.matl114.plugins.api.PluginContext;
import me.matl114.plugins.api.PluginHosts;
import me.matl114.plugins.api.SlimefunHelperPlugin;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.config.PluginConfig;
import me.zuogeren.slimefunhelperplus.favorites.ModuleFavorites;
import me.zuogeren.slimefunhelperplus.module.afkbot.AfkBotModule;
import me.zuogeren.slimefunhelperplus.module.beeydfarm.AutoBeeydFarmModule;
import me.zuogeren.slimefunhelperplus.module.carbon.CarbonModule;
import me.zuogeren.slimefunhelperplus.module.conflux.ConfluxMapHelper;
import me.zuogeren.slimefunhelperplus.module.custommodel.CustomModelModule;
import me.zuogeren.slimefunhelperplus.module.friendwine.FriendWine;
import me.zuogeren.slimefunhelperplus.module.grimflight.GrimFlightModule;
import me.zuogeren.slimefunhelperplus.module.hotbar.HotbarModule;
import me.zuogeren.slimefunhelperplus.module.litematica.LitematicaHelperModule;
import me.zuogeren.slimefunhelperplus.module.locator.LocatorTrackModule;
import me.zuogeren.slimefunhelperplus.module.newclickgui.NewClickGui;
import me.zuogeren.slimefunhelperplus.module.packetlimiter.PacketLimiterModule;
import me.zuogeren.slimefunhelperplus.module.patches.HostPatchesModule;
import me.zuogeren.slimefunhelperplus.module.settings.PluginSettingsModule;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopHelperModule;
import me.zuogeren.slimefunhelperplus.module.stonecutter.FastStonecutterModule;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

/**
 * SlimeFunHelper+ 的宿主插件入口。
 *
 * <p>由宿主插件管理器通过 Fabric entrypoint {@code slimefunhelper} 发现并实例化
 * （必须有无参构造器），随后按 config -> listener -> module -> post 四个阶段回调。
 * 模块登记走工厂：宿主重载模块组时会重跑工厂，直接 register 的实例不会回来。
 */
public class PlusPlugin implements SlimefunHelperPlugin {
    public static final String PLUGIN_ID = PluginConfig.PLUGIN_ID;

    private ModContainer container;

    @Override
    public String getPluginId() {
        return PLUGIN_ID;
    }

    @Override
    public ModContainer getContainer() {
        return container;
    }

    @Override
    public void onDiscovered(ModContainer container) {
        this.container = container;
        String version = container == null ? "unknown" : container.getMetadata().getVersion().getFriendlyString();
        Debug.info("[SFH+] discovered plugin " + PLUGIN_ID + " (mod version " + version + ")");
    }

    @Override
    public void onConfigBootstrap() {
        Debug.info("[SFH+] onConfigBootstrap");
    }

    @Override
    public void onListenerBootstrap() {
        Debug.info("[SFH+] onListenerBootstrap");
    }

    @Override
    public void onModuleBootstrap() {
        PluginContext context = PluginHosts.context();
        // 碳 · 物品实例化：纯渲染层，挂 Render 组
        registerInto(context, "Render", CarbonModule::new);
        // 自定义玩家模型：只改本地玩家外观，默认关
        registerInto(context, "Render", CustomModelModule::new);
        // 真身注册进宿主的 Survival 组，翻译键/开关沿用宿主那一套
        registerInto(context, "Survival", ConfluxMapHelper::new);
        // 自动蜂场：投影选区或密闭蜂房内 Baritone 自动巡逻采蜜与箱子存取闭环
        registerInto(context, "Survival", AutoBeeydFarmModule::new);
        // 定位栏坐标反推挂到 Render 组（宿主的名单 NameList 也在这组，行由宿主排版）
        registerInto(context, "Render", LocatorTrackModule::new);
        // 朋友的酒：纯渲染层效果，同样挂 Render 组
        registerInto(context, "Render", FriendWine::new);
        // Grim 飞行：点击输入文本，挂 Move 组
        registerInto(context, "Move", GrimFlightModule::new);
        // 扩展快捷栏：多栏展示 + 滚轮切栏换手，挂 Inv 组
        registerInto(context, "Inv", HotbarModule::new);
        // 快捷切石：参照宿主 FastCraft 在切石机界面提供历史记忆、补料选配方与批量切石，挂 Inv 组
        registerInto(context, "Inv", FastStonecutterModule::new);
        registerInto(context, "Tasks", NewClickGui::new);
        // 插件统一设置：管理跨模块公共配置（如模块命名语言）
        registerInto(context, "Tasks", PluginSettingsModule::new);
        // 宿主补丁：集中控制插件侧对宿主与运行环境的各项修补开关
        registerInto(context, "Tasks", HostPatchesModule::new);
        // 商店助手：多商店插件静默快捷出售 / 购买与按服隔离缓存
        registerInto(context, "Tasks", ShopHelperModule::new);
        // 后台挂机小号：同进程独立轻量协议连接，支持离线/IAS 正版账号、自动重连与进服命令
        registerInto(context, "Tasks", AfkBotModule::new);
        // 数据包限流器：控制客户端出站发包速率，防止触发服务器 rate-limit / packet-limiter 被踢
        registerInto(context, "Tasks", PacketLimiterModule::new);
        // 投影助手：统一托管自动收集、打印远程补货（需打印机）与投影商店补全入口（需安装 Litematica 与 MaLiLib）
        FabricLoader loader = FabricLoader.getInstance();
        if (loader.isModLoaded("litematica") && loader.isModLoaded("malilib")) {
            registerInto(context, "Tasks", LitematicaHelperModule::new);
        }
        // 收藏分组：聚合视图，自动出现在原版 ClickGui 与 NewClickGui
        context.modules()
                .registerViewGroup(
                        PLUGIN_ID,
                        ModuleFavorites.GROUP_NAME,
                        ModuleFavorites::resolveFavoriteModules);
        // 聚合视图：重载后旧实例已被移除，过滤掉它们，否则这一列会显示一堆点不动的死模块
        context.modules()
                .registerViewGroup(
                        PLUGIN_ID,
                        "SlimeFunHelper+",
                        () -> context.modules().modulesOf(PLUGIN_ID).stream()
                                .filter(module -> !module.isRemoved())
                                .toList());
        Debug.info("[SFH+] onModuleBootstrap: 模块已登记");
    }

    /**
     * 把一个模块登记进宿主已有的组，并留下工厂供宿主重载时重建。
     *
     * <p>宿主 {@code /sfh reload module} 会先清空组内模块、再重跑 {@code registeringFunctions}；
     * 只调 {@code register} 的实例被 {@code onRemove} 之后不会回来，模块会从列表里永久消失。
     * 工厂里重新 new 一个，顺带让 {@code modulesOf} 的归属表跟着更新。
     */
    private static void registerInto(PluginContext context, String groupName, Supplier<BaseModule> factory) {
        ModuleGroup group = context.modules().group(groupName);
        if (group == null) {
            Debug.info("[SFH+] 未找到模块组 " + groupName + "，跳过注册");
            return;
        }
        group.registerFactories(manager -> context.modules().register(PLUGIN_ID, groupName, factory.get()));
    }

    @Override
    public void postInitialize() {
        Debug.info("[SFH+] postInitialize, host plugin API v" + PluginContext.API_VERSION);
    }
}
