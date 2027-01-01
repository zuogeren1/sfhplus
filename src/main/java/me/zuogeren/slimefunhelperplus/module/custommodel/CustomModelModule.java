package me.zuogeren.slimefunhelperplus.module.custommodel;

import java.util.ArrayList;
import java.util.List;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.StringRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.config.PluginConfig;
import me.zuogeren.slimefunhelperplus.hostgui.ModuleActionRegistry;
import me.zuogeren.slimefunhelperplus.hostgui.PluginScreenRegistry;
import me.zuogeren.slimefunhelperplus.hostgui.StringChoicesRegistry;
import me.zuogeren.slimefunhelperplus.module.custommodel.model.ModelRuntime;
import me.zuogeren.slimefunhelperplus.module.custommodel.ui.ModelPickerScreen;
import me.zuogeren.slimefunhelperplus.module.custommodel.ui.ModelRouletteScreen;
import net.minecraft.client.Minecraft;

/**
 * 本地玩家自定义模型（YSM）模块：仅替换客户端本地玩家外观，模型文件位于
 * {@code config/slimefunhelper-plus/models}。
 */
public class CustomModelModule extends BaseModule {

    public static CustomModelModule INSTANCE;

    private static final Config CONFIG = PluginConfig.get();

    public final ModulePath root = makePath(CONFIG, "custom-model");

    public final FlagRef enable = flagBuilder(root.addEnable()).defaultValue(false).build();

    /** 开关热键；通过 {@code moduleEntry} 注册进宿主模块条目表，使 {@code /sfh toggle} 与补全可见。 */
    public final KeyBindRef hotkey = moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable())
            .build();

    /**
     * 模型文件名（相对 {@code config/slimefunhelper-plus/models}）；
     * 宿主 ClickGui 显示为文本框，下拉候选由 {@code StringChoicesRegistry} 提供给插件侧界面。
     */
    public final StringRef model = builder(root.add("model"), String.class)
            .defaultValue("")
            .updateListener(this::onModelChanged)
            .build();

    /** 第一人称用模型自带手臂替换原版皮肤手臂；模型无 {@code armModel} 时自动回退原版。 */
    public final FlagRef hideFirstPersonArm = flagBuilder(root.add("hide-first-person-arm"))
            .defaultValue(true)
            .build();

    /** 诊断日志开关，默认关闭以免常规游玩刷屏，排查加载/贴图/动作异常时开启。 */
    public final FlagRef debug = flagBuilder(root.add("debug")).defaultValue(false).build();

    /** 模块内统一的诊断日志输出，{@link #debug} 关闭时静默丢弃。 */
    public static void logDebug(String message) {
        CustomModelModule module = INSTANCE;
        // 构造期 INSTANCE 已由 BaseModule 反射写入，但字段初始化还没跑完，debug 可能仍是 null
        if (module != null && module.debug != null && module.debug.get()) {
            Debug.info(message);
        }
    }

    /** 打开动画轮盘的热键；默认不绑，在模块配置页里设。 */
    public final KeyBindRef rouletteKey = hotkey(root.add("roulette-key"))
            .defaultValue(new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler((Runnable) this::openRoulette))
            .build();

    /** 打开模型选择页的热键；默认不绑，在模块配置页里设。 */
    public final KeyBindRef modelPickerKey = hotkey(root.add("model-picker-key"))
            .defaultValue(new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler((Runnable) this::openModelPicker))
            .build();

    /** 模型文件的候选值：空串（不选）+ 目录里扫到的所有模型。 */
    private static List<String> modelChoices() {
        List<String> names = ModelCatalog.names();
        List<String> choices = new ArrayList<>(names.size() + 1);
        choices.add("");
        choices.addAll(names);
        return choices;
    }

    public CustomModelModule() {
        super("CustomModel");
        bindFlag(enable);
        // 候选列表写进插件侧注册表，宿主侧与各界面风格共用
        StringChoicesRegistry.register(root.add("model").asString(), CustomModelModule::modelChoices);
        ModuleActionRegistry.register(CustomModelModule.class, (custom, factory) -> {
            String current = custom.model.get();
            return List.of(
                    new ModuleActionRegistry.Action(
                            "模型：" + (current.isBlank() ? "未选择" : ModelCatalog.displayName(current)),
                            "点击切换到下一个",
                            "▸",
                            "在 config/slimefunhelper-plus/models 里循环切换；也可以直接在「模型」一行里填文件名。",
                            () -> custom.model.set(ModelCatalog.cycle(custom.model.get()))),
                    new ModuleActionRegistry.Action(
                            "重新扫描模型",
                            "models 目录：" + ModelCatalog.names().size() + " 个",
                            "↻",
                            "重新扫描模型目录；扫描结果用于切换与选择。",
                            ModelCatalog::rescan),
                    new ModuleActionRegistry.Action(
                            "重载当前模型",
                            current.isBlank() ? "还没有选择模型" : current,
                            "⟳",
                            "重新解密、解析并注册当前模型。",
                            () -> CustomModelManager.reloadAsync(custom.model.get())),
                    new ModuleActionRegistry.Action(
                            "选择模型",
                            current.isBlank() ? "还没有选择模型" : ModelCatalog.displayName(current),
                            "选",
                            "打开模型选择页：点卡片即切换模型，预览区右上角的齿轮进动作预览；热键在「模型选择热键」一行绑定。",
                            custom::openModelPicker),
                    new ModuleActionRegistry.Action(
                            "动画轮盘",
                            currentExtraLabel(),
                            "◎",
                            "打开轮盘切换服装预设与额外动作；热键在「动画轮盘热键」一行绑定。",
                            custom::openRoulette));
        });
        PluginScreenRegistry.register(new PluginScreenRegistry.ScreenEntry(
                "open_model_picker",
                30,
                "CustomModel",
                "sfhplus.quickmenu.screen.open_model_picker",
                "CustomModel: 打开模型选择界面",
                CustomModelModule::openModelPickerWithHint));
        PluginScreenRegistry.register(new PluginScreenRegistry.ScreenEntry(
                "open_model_roulette",
                40,
                "CustomModel",
                "sfhplus.quickmenu.screen.open_model_roulette",
                "CustomModel: 打开动作轮盘界面",
                CustomModelModule::openRouletteWithHint));
    }

    @Override
    public void onEnableModule() {
        ModelCatalog.rescan();
        CustomModelManager.reloadAsync(model.get());
    }

    @Override
    public void onDisableModule() {
        CustomModelManager.clear();
    }

    private void onModelChanged(String value) {
        if (isActive()) {
            CustomModelManager.reloadAsync(value);
        }
    }

    /** 打开模型选择页；不要求当前已加载模型。 */
    public void openModelPicker() {
        if (!isActive()) {
            return;
        }
        ModelPickerScreen.open();
    }

    /** 热键与模块页动作行共用的入口：没启用或模型还没加载时什么都不做。 */
    public void openRoulette() {
        if (!isActive() || CustomModelManager.runtime() == null) {
            return;
        }
        ModelRouletteScreen.open();
    }

    private static void openModelPickerWithHint() {
        CustomModelModule module = INSTANCE;
        if (module == null || !module.isActive()) {
            Debug.chat("§e[CustomModel] 模块尚未启用，请先在 Render 分组开启 CustomModel 或执行 /sfh toggle CustomModel");
            return;
        }
        ModelPickerScreen.open();
    }

    private static void openRouletteWithHint() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            return;
        }
        CustomModelModule module = INSTANCE;
        if (module == null || !module.isActive()) {
            Debug.chat("§e[CustomModel] 模块尚未启用，请先在 Render 分组开启 CustomModel 或执行 /sfh toggle CustomModel");
            return;
        }
        if (CustomModelManager.runtime() == null) {
            Debug.chat("§e[CustomModel] 当前未加载自定义模型，请先在模型选择界面挑选模型");
            return;
        }
        ModelRouletteScreen.open();
    }

    private static String currentExtraLabel() {
        ModelRuntime runtime = CustomModelManager.runtime();
        if (runtime == null) {
            return "模型未加载";
        }
        String variant = labelOf(runtime, runtime.activeVariantKey());
        String extra = labelOf(runtime, runtime.activeExtraKey());
        return (variant.isEmpty() ? "默认服装" : variant) + (extra.isEmpty() ? "" : " · " + extra);
    }

    private static String labelOf(ModelRuntime runtime, String key) {
        if (key == null || key.isEmpty()) {
            return "";
        }
        for (ModelRuntime.ExtraOption option : runtime.extras()) {
            if (option.key().equals(key)) {
                return option.label();
            }
        }
        return key;
    }
}
