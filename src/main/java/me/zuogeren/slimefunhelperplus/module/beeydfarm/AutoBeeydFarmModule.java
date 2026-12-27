package me.zuogeren.slimefunhelperplus.module.beeydfarm;

import me.matl114.events.Listener;
import me.matl114.events.RenderListener;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.matl114.managers.Configs;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.IntRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.input.MultiKeyBind;
import me.zuogeren.slimefunhelperplus.config.PluginConfig;
import me.zuogeren.slimefunhelperplus.util.LitematicaSelectionUtils;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;

/**
 * 自动蜂场（AutoBeeydFarm）模块：在投影选区或密闭蜂房内通过 Baritone 自动巡逻采集蜂蜜瓶/蜜脾，
 * 支持营火防蛰检查、附魔剪刀耐久保护、掉落物捡取与箱子自动存取闭环。
 */
public class AutoBeeydFarmModule extends BaseModule {
    public static AutoBeeydFarmModule INSTANCE;

    private static final Config CONFIG = PluginConfig.get();

    public final ModulePath root = makePath(CONFIG, "auto-beeyd-farm");

    public final FlagRef enable = flagBuilder(root.addEnable()).defaultValue(false).build();

    public final KeyBindRef hotkey = moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable())
            .build();

    /** 工作区模式：未安装 Litematica 时默认密闭空间；安装了投影时默认投影选区，可随时切换。 */
    public final EnumRef<BeeAreaMode> areaMode = builder(root.add("area-mode"), BeeAreaMode.class)
            .defaultValue(LitematicaSelectionUtils.isLitematicaLoaded()
                    ? BeeAreaMode.LITEMATICA_SELECTION
                    : BeeAreaMode.ENCLOSED_ROOM)
            .build();

    /** 采集产物类型：蜜脾（剪刀）或蜂蜜瓶（空玻璃瓶）。 */
    public final EnumRef<BeeHarvestMode> harvestMode = builder(root.add("harvest-mode"), BeeHarvestMode.class)
            .defaultValue(BeeHarvestMode.HONEYCOMB)
            .build();

    /** 是否采集人工蜂箱（beehive）。 */
    public final FlagRef harvestBeehives = flagBuilder(root.add("harvest-beehives"))
            .defaultValue(true)
            .build();

    /** 是否采集自然蜂巢（bee_nest）。 */
    public final FlagRef harvestBeeNests = flagBuilder(root.add("harvest-bee-nests"))
            .defaultValue(true)
            .build();

    /** 仅采集正下方 5 格内有燃烧营火保护的蜂箱/蜂巢，避免激怒蜜蜂。 */
    public final FlagRef requireCampfire = flagBuilder(root.add("require-campfire"))
            .defaultValue(true)
            .build();

    /** 采集后自动走过去捡取工作区内的蜜脾/蜂蜜瓶掉落物；蜂场自带漏斗收集时可关闭。 */
    public final FlagRef autoPickupDrops = flagBuilder(root.add("auto-pickup-drops"))
            .defaultValue(true)
            .build();

    /** 背包快满时自动存产物至工作区内箱子/木桶，工具或空瓶不足时自动从箱子补给。 */
    public final FlagRef autoContainerCycle = flagBuilder(root.add("auto-container-cycle"))
            .defaultValue(true)
            .build();

    /** 背包至少保留的空槽位数，低于或等于该值且存在产物时触发存箱。 */
    public final IntRef reserveEmptySlots = intBuilder(root.add("reserve-empty-slots"))
            .defaultValue(2)
            .validator(Configs.intRange(0, 9))
            .build();

    /** 密闭空间模式下允许向四周与上下扩散检测的最大半径。 */
    public final IntRef enclosedMaxRadius = intBuilder(root.add("enclosed-max-radius"))
            .defaultValue(32)
            .validator(Configs.intRange(8, 64))
            .build();

    /** 每次采集后的冷却间隔 tick 数。 */
    public final IntRef harvestCooldownTicks = intBuilder(root.add("harvest-cooldown-ticks"))
            .defaultValue(4)
            .validator(Configs.intRange(1, 40))
            .build();

    /** 右键采集与开箱前是否发送静默转头包对准目标方块（适配带视角检测的服务器）。 */
    public final FlagRef silentRotate = flagBuilder(root.add("silent-rotate"))
            .defaultValue(false)
            .build();

    /** 在世界内高亮当前锁定的蜂箱或容器。 */
    public final FlagRef renderTargetBox = flagBuilder(root.add("render-target-box"))
            .defaultValue(true)
            .build();

    /** 在密闭空间模式下显示识别到的室内边界框。 */
    public final FlagRef renderEnclosedBounds = flagBuilder(root.add("render-enclosed-bounds"))
            .defaultValue(true)
            .build();

    private final BeeFarmEngine engine = new BeeFarmEngine(this);

    public AutoBeeydFarmModule() {
        super("AutoBeeydFarm");
        INSTANCE = this;
        bindFlag(enable);
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(Listener.getPreSetScreen(), engine::onPreSetScreen, Integer.MIN_VALUE);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundContainerSetContentPacket.class),
                engine::onSetContentPacket);
        registerListener(
                Listener.getPacketPoint().getChannel(ClientboundContainerClosePacket.class),
                engine::onClosePacket);
        registerListener(Listener.getPreTick(), engine::onPreTick);
        registerListener(RenderListener.getRender3DEvent(), engine::onRender3D);
        registerListener(Listener.getServerLeavePoint(), engine::onLeaveOrWorldSwitch);
        registerListener(Listener.getWorldSwitchPoint(), engine::onLeaveOrWorldSwitch);
    }

    @Override
    public void onEnableModule() {
        super.onEnableModule();
        engine.onModuleEnabled();
    }

    @Override
    public void onDisableModule() {
        super.onDisableModule();
        engine.onModuleDisabled();
    }
}
