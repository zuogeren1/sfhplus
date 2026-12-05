package me.zuogeren.slimefunhelperplus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModuleGroup;
import me.matl114.hacks.modules.HackModules;
import me.matl114.plugins.SlimefunHelperPlugin;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.carbon.CarbonModule;
import me.zuogeren.slimefunhelperplus.module.conflux.ConfluxMapHelper;
import me.zuogeren.slimefunhelperplus.module.custommodel.CustomModelModule;
import me.zuogeren.slimefunhelperplus.module.friendwine.FriendWine;
import me.zuogeren.slimefunhelperplus.module.hotbar.HotbarModule;
import me.zuogeren.slimefunhelperplus.module.locator.LocatorTrackModule;
import me.zuogeren.slimefunhelperplus.module.newclickgui.NewClickGui;
import me.zuogeren.slimefunhelperplus.module.settings.PluginSettingsModule;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

/**
 * SlimeFunHelper+ 的宿主插件入口。
 *
 * <p>由官方宿主 {@code PluginManager} 通过 Fabric entrypoint {@code slimefunhelper} 发现并实例化
 * （必须有无参构造器），随后按 config -> listener -> module -> post 四个阶段回调。
 * 模块登记走工厂：宿主重载模块组时会重跑工厂，直接 register 的实例不会回来。
 */
public class PlusPlugin implements SlimefunHelperPlugin {
    public static final String PLUGIN_ID = "slimefunhelper-plus";
    public static final String PLUGIN_VIEW_NAME = "SlimeFunHelper+";

    /** 供宿主 ClickGui 与 HackModules 按名称查找的虚拟聚合分组（复用各模块的真实分组归属，不重复实例化）。 */
    public static final ModuleGroup PLUGIN_VIEW_GROUP = new ModuleGroup(PLUGIN_VIEW_NAME) {
        @Override
        public List<BaseModule> getModules() {
            return getActivePluginModules();
        }
    };

    private static volatile PlusPlugin instance;
    private static final Set<BaseModule> PLUGIN_MODULES = Collections.newSetFromMap(new WeakHashMap<>());
    private static final List<BaseModule> ACTIVE_MODULES = new ArrayList<>();

    private ModContainer container;

    public PlusPlugin() {
        instance = this;
    }

    public static PlusPlugin getInstance() {
        return instance;
    }

    private static synchronized void registerPluginModule(BaseModule module) {
        PLUGIN_MODULES.add(module);
        ACTIVE_MODULES.removeIf(BaseModule::isRemoved);
        ACTIVE_MODULES.add(module);
    }

    public static synchronized boolean ownsModule(BaseModule module) {
        return module != null && PLUGIN_MODULES.contains(module);
    }

    public static synchronized List<BaseModule> getActivePluginModules() {
        ACTIVE_MODULES.removeIf(BaseModule::isRemoved);
        return List.copyOf(ACTIVE_MODULES);
    }

    @Override
    public String getPluginId() {
        return PLUGIN_ID;
    }

    @Override
    public ModContainer getContainer() {
        return container != null
                ? container
                : FabricLoader.getInstance().getModContainer(PLUGIN_ID).orElse(null);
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
        // 碳 · 物品实例化：纯渲染层，挂 Render 组
        registerInto("Render", CarbonModule::new);
        // 自定义玩家模型：只改本地玩家外观，默认关
        registerInto("Render", CustomModelModule::new);
        // 真身注册进宿主的 Survival 组，翻译键/开关沿用宿主那一套
        registerInto("Survival", ConfluxMapHelper::new);
        // 定位栏坐标反推挂到 Render 组（宿主的名单 NameList 也在这组，由 NameListLocatorMixin 追加额外行）
        registerInto("Render", LocatorTrackModule::new);
        // 朋友的酒：纯渲染层效果，同样挂 Render 组
        registerInto("Render", FriendWine::new);
        // 扩展快捷栏：多栏展示 + 滚轮切栏换手，挂 Inv 组
        registerInto("Inv", HotbarModule::new);
        // 新界面：壳子和配置都是插件自己的，但注册成模块才能在列表里看到 / 开关
        registerInto("Tasks", NewClickGui::new);
        // 插件统一设置：管理跨模块公共配置（如模块命名语言）
        registerInto("Tasks", PluginSettingsModule::new);
        Debug.info("[SFH+] onModuleBootstrap: 模块已登记");
    }

    /**
     * 把一个模块登记进宿主已有的组，并留下工厂供宿主重载时重建。
     *
     * <p>宿主 {@code !!reload module} 会先清空组内模块、再重跑 {@code registeringFunctions}；
     * 只调 {@code register} 的实例被 {@code onRemove} 之后不会回来，模块会从列表里永久消失。
     * 工厂里重新 new 一个，顺带更新 {@link #PLUGIN_MODULES} 归属表。
     */
    private static void registerInto(String groupName, Supplier<BaseModule> factory) {
        ModuleGroup group = HackModules.getModuleGroup(groupName);
        if (group == null) {
            Debug.info("[SFH+] 未找到模块组 " + groupName + "，跳过注册");
            return;
        }
        group.registerFactories(manager -> {
            BaseModule module = factory.get();
            registerPluginModule(module);
            module.register(manager);
        });
    }

    @Override
    public void postInitialize() {
        Debug.info("[SFH+] postInitialize (official host plugin API)");
    }
}
