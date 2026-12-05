package me.zuogeren.slimefunhelperplus.module.hotbar;

import me.matl114.events.Listener;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.managers.Configs;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.DoubleRef;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.input.MultiKeyBind;
import me.zuogeren.slimefunhelperplus.config.PluginConfig;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;

/**
 * 扩展快捷栏（Hotbar）模块。
 *
 * <p>将玩家背包的底/中/上行作为额外快捷栏同时绘制在界面中（支持纵向堆叠或横向无缝超长拼接），
 * 允许通过鼠标滚轮连续选中并自动换到主手使用。未启用时不对原版 HUD 与输入流做任何修改。
 */
public class HotbarModule extends BaseModule {
    public static HotbarModule INSTANCE;

    private static final Config CONFIG = PluginConfig.get();

    public final ModulePath root = makePath(CONFIG, "hotbar");

    public final FlagRef enable = flagBuilder(root.addEnable()).defaultValue(false).build();

    public final KeyBindRef hotkey = moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable())
            .build();

    public final EnumRef<HotbarLayoutMode> layoutMode = builder(root.add("layout-mode"), HotbarLayoutMode.class)
            .defaultValue(HotbarLayoutMode.VERTICAL)
            .build();

    public final EnumRef<HotbarVerticalDirection> verticalDirection = builder(
                    root.add("vertical-direction"), HotbarVerticalDirection.class)
            .defaultValue(HotbarVerticalDirection.TOP_TO_BOTTOM)
            .build();

    public final FlagRef showBottomRow = flagBuilder(root.add("show-bottom-row"))
            .defaultValue(true)
            .build();

    public final FlagRef showMiddleRow = flagBuilder(root.add("show-middle-row"))
            .defaultValue(false)
            .build();

    public final FlagRef showTopRow = flagBuilder(root.add("show-top-row"))
            .defaultValue(false)
            .build();

    public final EnumRef<HotbarSwitchMode> switchMode = builder(root.add("switch-mode"), HotbarSwitchMode.class)
            .defaultValue(HotbarSwitchMode.ROW_SWAP)
            .updateListener(ignored -> onSwitchModeUpdated())
            .build();

    public final IntRef debounceMs = intBuilder(root.add("debounce-ms"))
            .defaultValue(100)
            .validator(Configs.intRange(0, 500))
            .build();

    public final FlagRef numberKeysReturnFirstBar = flagBuilder(root.add("number-keys-return-first-bar"))
            .defaultValue(true)
            .build();

    public final FlagRef autoFitWidth = flagBuilder(root.add("auto-fit-width"))
            .defaultValue(true)
            .build();

    public final DoubleRef scaling = doubleBuilder(root.add("scaling"))
            .defaultValue(1.0D)
            .validator(Configs.doubleRange(0.5D, 2.0D))
            .build();

    public final IntRef offsetX = intBuilder(root.add("offset-x"))
            .defaultValue(0)
            .validator(Configs.intRange(-1000, 1000))
            .build();

    public final IntRef offsetY = intBuilder(root.add("offset-y"))
            .defaultValue(0)
            .validator(Configs.intRange(-1000, 1000))
            .build();

    public final IntRef verticalRowGap = intBuilder(root.add("vertical-row-gap"))
            .defaultValue(0)
            .validator(Configs.intRange(0, 8))
            .build();

    public final KeyBindRef nextRowKey = hotkey(root.add("next-row-key"))
            .defaultValue(new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler(() -> stepRow(1)))
            .build();

    public final KeyBindRef prevRowKey = hotkey(root.add("prev-row-key"))
            .defaultValue(new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler(() -> stepRow(-1)))
            .build();

    public final KeyBindRef toggleLayoutKey = hotkey(root.add("toggle-layout-key"))
            .defaultValue(new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler(this::toggleLayoutMode))
            .build();

    public final KeyBindRef resetMappingKey = hotkey(root.add("reset-mapping-key"))
            .defaultValue(new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler(this::resetVisualMapping))
            .build();

    private final HotbarController controller = new HotbarController(this);

    public HotbarModule() {
        super("Hotbar");
        bindFlag(enable);
        INSTANCE = this;
    }

    public static boolean isModuleActive() {
        HotbarModule module = INSTANCE;
        return module != null && module.isActive();
    }

    public HotbarController controller() {
        return controller;
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getMouseScroll(), controller::onMouseScroll);
        registerListener(Listener.getPlayerScrollHotBar(), controller::onVanillaHotbarSelect);
        registerListener(Listener.getPreHandleInputEvents(), controller::onPreHandleInput);
        registerListener(Listener.getPreGameTick(), controller::tick);
        registerListener(Listener.getServerLeavePoint(), controller::onResetWorldOrPlayer);
        registerListener(Listener.getWorldSwitchPoint(), controller::onResetWorldOrPlayer);
        registerListener(Listener.getPlayerRespawnPoint(), controller::onResetWorldOrPlayer);
    }

    @Override
    public void onEnableModule() {
        super.onEnableModule();
        controller.onEnable();
    }

    @Override
    public void onDisableModule() {
        controller.onDisable();
        super.onDisableModule();
    }

    private void onSwitchModeUpdated() {
        if (controller != null) {
            controller.onSwitchModeChanged();
        }
    }

    private boolean stepRow(int delta) {
        return isActive() && controller.stepDisplayedRow(delta);
    }

    private boolean toggleLayoutMode() {
        if (!isActive() || HostScreens.current(mc) != null) {
            return false;
        }
        HotbarLayoutMode next =
                layoutMode.get() == HotbarLayoutMode.VERTICAL ? HotbarLayoutMode.HORIZONTAL : HotbarLayoutMode.VERTICAL;
        layoutMode.set(next);
        return true;
    }

    private boolean resetVisualMapping() {
        return isActive() && HostScreens.current(mc) == null && controller.resetVisualMappingToPhysical();
    }
}
