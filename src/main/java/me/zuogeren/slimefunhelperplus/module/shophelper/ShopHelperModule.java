package me.zuogeren.slimefunhelperplus.module.shophelper;

import java.util.List;
import java.util.function.BooleanSupplier;
import me.matl114.events.Listener;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.managers.Configs;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.NBTRef;
import me.matl114.managers.config.StringRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.config.PluginConfig;
import me.zuogeren.slimefunhelperplus.hostgui.PluginScreenRegistry;
import me.zuogeren.slimefunhelperplus.module.shophelper.ui.ShopCatalogScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.world.item.Item;

/**
 * 商店助手（ShopHelper）模块：第 1 阶段提供多商店插件选择、按服务器隔离缓存、
 * 服务器菜单入口录制、全静默窗口引擎、{@code !!shophelper} 命令与快捷出售热键。
 */
public class ShopHelperModule extends BaseModule {
    public static ShopHelperModule INSTANCE;

    private static final Config CONFIG = PluginConfig.get();

    public final ModulePath root = makePath(CONFIG, "shop-helper");

    public final FlagRef enable = flagBuilder(root.addEnable()).defaultValue(false).build();

    public final KeyBindRef hotkey = moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable())
            .build();

    /** 下拉选择当前服务器使用的商店插件类型（如 DynamicShop）。 */
    public final EnumRef<ShopPluginType> shopPlugin = builder(root.add("shop-plugin"), ShopPluginType.class)
            .defaultValue(ShopPluginType.DYNAMIC_SHOP)
            .build();

    /** 当前服务器未单独录制/覆盖入口时使用的默认打开商店命令。 */
    public final StringRef defaultEntryCommand = builder(root.add("default-entry-command"), String.class)
            .defaultValue("/shop")
            .build();

    /** 仅用于触发全静默快捷出售的热键。 */
    public final KeyBindRef quickSellHotkey = hotkey(root.add("quick-sell-hotkey"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler((BooleanSupplier) this::onQuickSellHotkey))
            .build();

    /** 打开本地缓存商店搜索与快捷交易面板的热键。 */
    public final KeyBindRef openPanelHotkey = hotkey(root.add("open-panel-hotkey"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.wrapAsHandler((BooleanSupplier) this::onOpenPanelHotkey))
            .build();

    public final EnumRef<QuickSellMode> quickSellMode = builder(root.add("quick-sell-mode"), QuickSellMode.class)
            .defaultValue(QuickSellMode.CUSTOM_LIST)
            .build();

    /** {@code true}=白名单（仅卖名单内物品）；{@code false}=黑名单（跳过名单内物品）。 */
    public final FlagRef sellListWhitelist = flagBuilder(root.add("sell-list-whitelist"))
            .defaultValue(true)
            .build();

    /** 可在 ClickGui / NewClickGui 直接编辑的原版可售物品名单（粘液/自定义物品可叠加本服规则）。 */
    public final NBTRef<EntrySet<Item>> sellItems = builder(
                    root.add("sell-items"), EntrySet.<Item>parameter())
            .defaultValue(new EntrySet<>(BuiltInRegistries.ITEM, List.of()))
            .build();

    public final FlagRef silentMode = flagBuilder(root.add("silent-mode"))
            .defaultValue(true)
            .build();

    /** 批量购买背包将满时，自动放置背包中的空潜影盒存入刚购买的物品后继续购买。 */
    public final FlagRef autoPackShulker = flagBuilder(root.add("auto-pack-shulker"))
            .defaultValue(false)
            .build();

    /** 安装 Baritone 时，潜影盒存满或任务结束时自动挖起并寻路捡回，优先存入周围 6 格箱子/木桶后返回原位。 */
    public final FlagRef autoCollectFullShulker = flagBuilder(root.add("auto-collect-full-shulker"))
            .defaultValue(true)
            .build();

    /** 自动向潜影盒存入物品时每组之间的等待 tick；0 为同刻极速存入，限包时可调大至 1~10。 */
    public final IntRef shulkerPackDelayTicks = intBuilder(root.add("shulker-pack-delay-ticks"))
            .defaultValue(1)
            .validator(Configs.intRange(0, 10))
            .build();

    public final IntRef clickDelayTicks = intBuilder(root.add("click-delay-ticks"))
            .defaultValue(2)
            .validator(Configs.intRange(0, 20))
            .build();

    public final IntRef responseTimeoutTicks = intBuilder(root.add("response-timeout-ticks"))
            .defaultValue(40)
            .validator(Configs.intRange(10, 200))
            .build();

    public final IntRef maxScanPages = intBuilder(root.add("max-scan-pages"))
            .defaultValue(30)
            .validator(Configs.intRange(1, 100))
            .build();

    /** 自定义上一页按钮槽位（-1 表示跟随所选商店插件默认）。 */
    public final IntRef prevPageSlot = intBuilder(root.add("prev-page-slot"))
            .defaultValue(-1)
            .validator(Configs.intRange(-1, 53))
            .build();

    /** 自定义下一页按钮槽位（-1 表示跟随所选商店插件默认）。 */
    public final IntRef nextPageSlot = intBuilder(root.add("next-page-slot"))
            .defaultValue(-1)
            .validator(Configs.intRange(-1, 53))
            .build();

    private final ShopServerStore store = new ShopServerStore();
    private final SilentShopEngine engine = new SilentShopEngine(this, store);

    public ShopHelperModule() {
        super("ShopHelper");
        INSTANCE = this;
        bindFlag(enable);
        PluginScreenRegistry.register(new PluginScreenRegistry.ScreenEntry(
                "open_shop_panel",
                10,
                "ShopHelper",
                "sfhplus.quickmenu.screen.open_shop_panel",
                "ShopHelper: 打开商店面板",
                () -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null && mc.player != null) {
                        ShopCatalogScreen.open();
                    }
                }));
    }

    public ShopServerStore getStore() {
        return store;
    }

    public SilentShopEngine getEngine() {
        return engine;
    }

    public boolean ensureEnabledWithHint() {
        if (isActive()) {
            return true;
        }
        Debug.chat("§e[ShopHelper] 模块尚未启用，请先在 Tasks 分组开启 ShopHelper 或执行 /sfh toggle ShopHelper");
        return false;
    }

    private boolean onQuickSellHotkey() {
        // 聊天栏或任意界面打开时不触发快捷出售，避免打字误触发
        if (HostScreens.current() != null) {
            return false;
        }
        if (!ensureEnabledWithHint()) {
            return false;
        }
        return engine.startQuickSell(quickSellMode.get());
    }

    private boolean onOpenPanelHotkey() {
        if (HostScreens.current() != null) {
            return false;
        }
        if (!ensureEnabledWithHint()) {
            return false;
        }
        ShopCatalogScreen.open();
        return true;
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreSetScreen(), engine::onPreSetScreen, Integer.MIN_VALUE);
        registerListener(Listener.getChatSend(), engine::onChatSend);
        registerListener(Listener.getPreClickSlot(), engine::onPreClickSlot);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundOpenScreenPacket.class),
                engine::onOpenScreenPacket);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundContainerSetContentPacket.class),
                engine::onSetContentPacket);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundContainerSetSlotPacket.class),
                engine::onSetSlotPacket);
        registerListener(
                Listener.getPacketPoint().getChannel(ClientboundContainerClosePacket.class),
                engine::onClosePacket);
        registerListener(Listener.getPreTick(), engine::onTick);
        registerListener(Listener.getServerLeavePoint(), engine::onLeaveOrWorldSwitch);
        registerListener(Listener.getWorldSwitchPoint(), engine::onLeaveOrWorldSwitch);
        registerCommandBootstrap(mainCommand -> {
            mainCommand.getMainCommand().getSubCommands().removeIf(
                    sub -> "shophelper".equals(sub.getName()) || "sh".equals(sub.getName()));
            ShopHelperCommand command = new ShopHelperCommand(this);
            mainCommand.registerAsSubCommand("shophelper", command);
            mainCommand.registerAsSubCommand("sh", command);
        });
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        if (engine.isRunning()) {
            engine.cancelTask("模块已关闭");
        }
    }
}
