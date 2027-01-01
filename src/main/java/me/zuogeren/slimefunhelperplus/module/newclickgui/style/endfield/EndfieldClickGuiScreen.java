package me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import me.matl114.gui.GenericScreen;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.WrapperConfigRef;
import me.matl114.hacks.api.ModuleGroup;
import me.matl114.hacks.api.ViewModuleGroup;
import me.matl114.hacks.modules.HackModules;
import me.matl114.hacks.modules.task.ClickGui;
import me.matl114.managers.config.FlagRef;
import me.matl114.utils.ChatUtils;
import me.zuogeren.slimefunhelperplus.favorites.ModuleFavorites;
import me.zuogeren.slimefunhelperplus.favorites.StarIcon;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.hostgui.HostEditors;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.module.newclickgui.NewClickGui;
import me.zuogeren.slimefunhelperplus.module.newclickgui.ui.GuiStyles;
import me.zuogeren.slimefunhelperplus.module.newclickgui.ui.Settings;
import me.zuogeren.slimefunhelperplus.module.settings.PluginModuleNames;
import me.zuogeren.slimefunhelperplus.ui.UiWidget;
import me.zuogeren.slimefunhelperplus.ui.SmoothScroll;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 自绘 ClickGui 主屏，仅依赖 {@link Ef} 提供的调色板与几何常量，复用宿主止于 {@link GenericScreen}。
 *
 * <p>布局包含顶部深色命令栏、左侧分组列、中间模块列表、右侧详情与底部状态条；不读写宿主
 * {@code ClickGuiMetaData}，各分组独立保存滚动位置。绘制回调使用局部坐标，鼠标判定需先扣除元素原点偏移。
 */
public class EndfieldClickGuiScreen extends GenericScreen {
    /** 伪分组：把宿主所有分组里的模块摊平成一张表，只给顶部「ALL」分类用。 */
    public static final String ALL_MODULES = "\u0000all";

    private static final int BAR_H = 22;
    private static final int FOOT_H = 14;
    private static final int HEAD_H = 34;
    private static final int RAIL_LIST_TOP = 42;
    private static final int CHIP_H = 15;
    private static final int CHIP_GAP = 4;
    private static final int RAIL_STEP = CHIP_H + CHIP_GAP;
    /** 记录行悬停时整行右移的距离。 */
    private static final int ROW_SHIFT = 6;
    /** 眉标与字标的横向拉伸：界面字体没有宽度轴，靠这一步做宽体拉丁。 */

    private final Settings settings;
    private List<String> groupNames;
    private final Map<String, Double> scrollTop = new HashMap<>();
    private final SmoothScroll railScroll = new SmoothScroll();
    private final SmoothScroll mainScroll = new SmoothScroll();
    private boolean railScrollInitialized;
    private final Map<String, List<BaseModule>> moduleCache = new HashMap<>();
    private final Map<BaseModule, List<String>> tipCache = new HashMap<>();
    private int cachedFavVersion = -1;
    private String group;
    private BaseModule selected;
    /** 搜索过滤结果缓存：按分组、搜索词与底层模块列表实例（收藏变化时替换）失效。 */
    private String shownGroup;
    private String shownQuery;
    private List<BaseModule> shownBase;
    private List<BaseModule> shownCache;
    /** 搜索词；空串表示不过滤。 */
    private String query = "";
    /** 入场动画的起点：打开界面、切分组、改搜索词都会重来一次。 */
    private long animStart = System.currentTimeMillis();
    /** 三色条扫过的起点，只在打开界面时重置。 */
    private long openStart = System.currentTimeMillis();
    /** 原版输入框，只负责收字和画字；框体由 paintMain 画。 */
    private EditBox searchBox;
    /** 详情面板里"打开配置"按钮的命中框，由绘制时写、点击时读。 */
    private int btnX;
    private int btnY;
    private int btnW;
    private int btnH;
    /** 居中窗口矩形。 */
    private int winX;
    private int winY;
    private int winW;
    private int winH;
    /** 命令栏的实际高度：分类换行时变高。 */
    private int barH = BAR_H;
    /** 顶部命令栏：主屏与各分类页共用，在同一窗口内切换分类。 */
    private EndfieldTabBar tabBar = new EndfieldTabBar();
    private boolean hoverDetail;
    private long hoverDetailStart;
    private boolean hoverButton;
    private long hoverButtonStart;
    private long buttonPressAt;
    /** 这一帧鼠标停在哪个记录行上，用来出说明框。 */
    private BaseModule hoveredModule;

    public EndfieldClickGuiScreen(Settings settings) {
        super(Component.empty(), 0, 0);
        this.settings = settings;
        List<String> groups = groupNames();
        String saved = settings == null ? "" : settings.lastGroup();
        if (groups.contains(saved)) {
            this.group = saved;
        } else {
            this.group = groups.isEmpty() ? "" : groups.get(0);
            for (String candidate : groups) {
                if (ALL_MODULES.equals(candidate)) {
                    continue;
                }
                if (ModuleFavorites.GROUP_NAME.equals(candidate) && modulesOf(candidate).isEmpty()) {
                    continue;
                }
                this.group = candidate;
                break;
            }
        }
        List<BaseModule> first = modulesOf(this.group);
        this.selected = first.isEmpty() ? null : first.get(0);
    }

    private boolean light() {
        return settings != null && settings.light();
    }

    private EfCanvas.Palette pal() {
        return Ef.palette(light()).withAlpha(NewClickGui.opacity());
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ------------------------------------------------------------------ 数据

    private ModuleGroup groupOf(String name) {
        ModuleGroup group = HackModules.getModuleGroup(name);
        if (group != null) {
            return group;
        }
        for (ViewModuleGroup view : HackModules.getViewGroups()) {
            if (view.getName().equals(name)) {
                return view;
            }
        }
        return null;
    }

    /** 模块清单按分组缓存，并在收藏变更时自动失效；所有分组内收藏模块永远置顶。 */
    private List<BaseModule> modulesOf(String name) {
        int favVersion = ModuleFavorites.version();
        if (cachedFavVersion != favVersion) {
            moduleCache.clear();
            cachedFavVersion = favVersion;
        }
        List<BaseModule> cached = moduleCache.get(name);
        if (cached != null) {
            return cached;
        }
        List<BaseModule> list;
        if (ALL_MODULES.equals(name)) {
            Set<BaseModule> flat = new LinkedHashSet<>();
            for (ModuleGroup moduleGroup : HackModules.main.getModuleGroups().values()) {
                flat.addAll(moduleGroup.getModules());
            }
            for (ViewModuleGroup view : HackModules.getViewGroups()) {
                flat.addAll(view.getModules());
            }
            list = ModuleFavorites.sortFavoritesFirst(
                    flat.stream().filter(BaseModule::shouldShowInGui).toList());
        } else {
            ModuleGroup moduleGroup = groupOf(name);
            List<BaseModule> raw = moduleGroup == null
                    ? List.of()
                    : moduleGroup.getModules().stream().filter(BaseModule::shouldShowInGui).toList();
            list = ModuleFavorites.GROUP_NAME.equals(name)
                    ? raw
                    : ModuleFavorites.sortFavoritesFirst(raw);
        }
        moduleCache.put(name, list);
        return list;
    }

    /** 分组清单来自宿主模块表，但只读一遍：首项是伪分组 ALL，紧随其后的是「收藏」视图组。 */
    private List<String> groupNames() {
        if (groupNames == null) {
            List<String> names = new ArrayList<>();
            names.add(ALL_MODULES);
            if (groupOf(ModuleFavorites.GROUP_NAME) != null) {
                names.add(ModuleFavorites.GROUP_NAME);
            }
            names.addAll(HackModules.main.getModuleGroups().keySet());
            for (ViewModuleGroup view : HackModules.getViewGroups()) {
                if (!ModuleFavorites.GROUP_NAME.equals(view.getName())) {
                    names.add(view.getName());
                }
            }
            groupNames = names;
        }
        return groupNames;
    }

    private static String plain(Component component) {
        return component == null ? "" : ChatUtils.textToPlainString(component);
    }

    /** 模块显示名：插件模块跟随 {@code Settings} 的语言设置，其余沿用宿主的翻译键约定。 */
    public static String moduleLabel(BaseModule module) {
        String pluginName = PluginModuleNames.displayNameIfPlugin(module);
        if (pluginName != null) {
            return pluginName;
        }
        String key = translationKey(module, "");
        return Component.translatableWithFallback(key, module.getName()).getString();
    }

    /** 模块说明：没有翻译时给一句自己的兜底文案。 */
    public static List<Component> descriptionOf(BaseModule module) {
        return ChatUtils.parseTooltipsTranslation(translationKey(module, ".tooltips"), "暂无介绍");
    }

    /** 悬停说明：没有翻译就不出框，别拿兜底文案冒充说明。 */
    private List<String> tipLines(BaseModule module) {
        List<String> cached = tipCache.get(module);
        if (cached != null) {
            return cached;
        }
        List<String> lines = new ArrayList<>();
        for (Component tip : ChatUtils.parseTooltipsTranslation(translationKey(module, ".tooltips"), "")) {
            String text = tip == null ? "" : tip.getString();
            if (text.isEmpty()) {
                continue;
            }
            lines.addAll(Ef.wrap(text, 240));
        }
        tipCache.put(module, lines);
        return lines;
    }

    private static String translationKey(BaseModule module, String suffix) {
        String manager = module.getModuleManager() == null
                ? ""
                : module.getModuleManager().getName();
        String prefix = manager.isEmpty()
                ? "widget.click-gui.module-name."
                : "widget.click-gui.module-name." + manager + ".";
        return prefix + module.getName() + suffix;
    }

    private Map<String, BiFunction<Integer, Integer, DrawableWidget>> extras;

    private Map<String, BiFunction<Integer, Integer, DrawableWidget>> extraSelections() {
        if (extras == null) {
            ClickGui clickGui = ClickGui.INSTANCE;
            extras = clickGui == null
                    ? new LinkedHashMap<>()
                    : clickGui.getExtraSelections(clickGui.getClickGuiMetadata());
        }
        return extras;
    }

    private void openHostPage(String key) {
        // 先走插件自己的新页面；还没做的分类再退回宿主那一页
        Screen ours = GuiStyles.getOrDefault(NewClickGui.style()).openPage(key, settings);
        if (ours != null) {
            HostScreens.open(ours);
            return;
        }
        BiFunction<Integer, Integer, DrawableWidget> page = extraSelections().get(key);
        HostEditors.openClassicPage(key, page, NewClickGui.popupFactory(settings));
    }

    private static boolean isOn(BaseModule module) {
        FlagRef flag = module.getBindFlag();
        return flag != null && flag.get();
    }

    /** 行尾那块写什么：有总开关写启停，没有就写这一页有多少项设置。 */
    private String chipText(BaseModule module) {
        FlagRef flag = module.getBindFlag();
        return flag != null ? (flag.get() ? "启用" : "停用") : settingsLabel(module);
    }

    /** 没有总开关的模块，用「N 项设置」代替启停；行尾块与详情面板共用这一句。 */
    private static String settingsLabel(BaseModule module) {
        int count = configCount(module);
        return count == 0 ? "无设置" : count + " 项设置";
    }

    /** 这一页实际能看到几项设置：和配置页用同一个可见性判据。 */
    private static int configCount(BaseModule module) {
        int count = 0;
        for (WrapperConfigRef<?> ref : module.getEditableConfig()) {
            if (ref.shouldShow()) {
                count++;
            }
        }
        return count;
    }

    /** 行尾块的左边界，绘制与命中共用。 */
    private int chipX(int width, BaseModule module) {
        return width - 12 - (Ef.textWidth(chipText(module)) + 8);
    }

    /** 行尾块的动作：有总开关就切开关，没有就打开它的设置页。 */
    private void activate(BaseModule module) {
        FlagRef flag = module.getBindFlag();
        if (flag != null) {
            flag.toggle();
        } else {
            openConfig(module);
        }
    }

    private int enabledOf(List<BaseModule> modules) {
        int count = 0;
        for (BaseModule module : modules) {
            if (isOn(module)) {
                count++;
            }
        }
        return count;
    }

    /** 真实分组（不含 ALL 与收藏视图）：用于分组数展示。 */
    private List<String> realGroupNames() {
        List<String> out = new ArrayList<>();
        for (String name : groupNames()) {
            if (!ALL_MODULES.equals(name) && !ModuleFavorites.GROUP_NAME.equals(name)) {
                out.add(name);
            }
        }
        return out;
    }

    private int totalEnabled() {
        return enabledOf(modulesOf(ALL_MODULES));
    }

    private int totalModules() {
        return modulesOf(ALL_MODULES).size();
    }

    private double scrollOf(String name) {
        return scrollTop.getOrDefault(name, 0.0D);
    }

    private int mainViewHeight() {
        return Math.max(1, bodyHeight() - HEAD_H);
    }

    private int maxMainScroll(List<BaseModule> modules) {
        return Math.max(0, modules.size() * rowH() - mainViewHeight());
    }

    // ------------------------------------------------------------------ 布局

    private int railWidth() {
        return Math.max(84, Math.min(150, winW / 6));
    }

    private int detailWidth() {
        return winW >= 420 ? Math.max(120, Math.min(190, winW / 5)) : 0;
    }

    private int bodyHeight() {
        return winH - barH - FOOT_H;
    }

    /** 一行 = 中文名 + 英文 id，按当前字体行高算，换字体也不会挤在一起。 */
    private static int rowH() {
        return Ef.lineH() * 2 + 7;
    }

    private int railViewHeight() {
        return Math.max(1, bodyHeight() - RAIL_LIST_TOP - 2);
    }

    private int railContentHeight() {
        int count = groupNames().size();
        return count == 0 ? 0 : count * RAIL_STEP - CHIP_GAP + 4;
    }

    private int maxRailScroll() {
        return Math.max(0, railContentHeight() - railViewHeight());
    }

    private void ensureSelectedGroupVisible() {
        int max = maxRailScroll();
        if (max <= 0) {
            railScroll.jumpTo(0.0D, 0.0D);
            return;
        }
        int target = railScroll.targetInt();
        int idx = groupNames().indexOf(group);
        if (idx >= 0) {
            int itemTop = idx * RAIL_STEP;
            int itemBottom = itemTop + CHIP_H;
            int viewH = railViewHeight();
            if (itemTop < target) {
                target = itemTop;
            } else if (itemBottom > target + viewH) {
                target = itemBottom - viewH;
            }
        }
        railScroll.jumpTo(target, max);
    }

    // ------------------------------------------------------------------ 控件

    @Override
    protected void init0() {
        super.init0();
        this.x = 0;
        this.y = 0;
        this.animStart = System.currentTimeMillis();
        this.openStart = System.currentTimeMillis();
        this.tabBar = new EndfieldTabBar(this.openStart);
        this.extras = null;
        this.moduleCache.clear();
        this.tipCache.clear();
        this.shownCache = null;
        this.shownBase = null;
    }

    @Override
    protected void refreshWidgets() {
        super.refreshWidgets();
        winW = Math.min(this.width - 8, Math.max(280, Math.round(this.width * 0.78F)));
        winH = Math.min(this.height - 8, Math.max(200, Math.round(this.height * 0.78F)));
        winX = (this.width - winW) / 2;
        winY = (this.height - winH) / 2;
        barH = tabBar.measure(winW, light());
        if (!railScrollInitialized) {
            railScrollInitialized = true;
            ensureSelectedGroupVisible();
        } else {
            railScroll.clamp(maxRailScroll());
        }
        mainScroll.jumpTo(scrollOf(group), maxMainScroll(shown()));

        int railW = railWidth();
        int detailW = detailWidth();
        int mainW = winW - railW - detailW;

        UiWidget.of(winX, winY, winW, barH, this::paintBar)
                .click(this::clickBar)
                .addTo(this);

        UiWidget.of(winX, winY + barH, railW, bodyHeight(), this::paintRail)
                .click(this::clickRail)
                .scroll(this::scrollRail)
                .addTo(this);

        UiWidget.of(winX + railW, winY + barH, mainW, bodyHeight(), this::paintMain)
                .click(this::clickMain)
                .scroll(this::scrollMain)
                .addTo(this);

        if (detailW > 0) {
            UiWidget.of(winX + railW + mainW, winY + barH, detailW, bodyHeight(), this::paintDetail)
                    .click(this::clickDetail)
                    .addTo(this);
        }

        UiWidget.of(winX, winY + winH - FOOT_H, winW, FOOT_H, this::paintFooter)
                .addTo(this);

        // 搜索框交给原版 EditBox：输入法、退格、粘贴都由 MC 自己处理
        int searchWidth = searchWidth(mainW);
        int boxX = winX + railW + searchX(mainW);
        int boxY = winY + barH + 2;
        EditBox box = HostControls.editBox(
                EndfieldSearchBox.editX(boxX),
                EndfieldSearchBox.editY(boxY, EndfieldSearchBox.DEFAULT_H),
                EndfieldSearchBox.editWidth(searchWidth),
                32,
                "搜索模块");
        HostControls.setValueQuietly(box, query, this::onSearchChanged);
        this.searchBox = box;
        this.addRenderableWidget(box);

        // 最后加的是最上层：只画 1px 窗框，点击直接放行（没有 clicker）
        UiWidget.of(winX, winY, winW, winH, this::paintFrame).addTo(this);
    }

    private void onSearchChanged(String text) {
        query = text;
        scrollTop.put(group, 0.0D);
        mainScroll.reset();
        animStart = System.currentTimeMillis();
    }

    private void paintFrame(UiWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        EndfieldWidgets.paintWindowFrame(ctx, pal(), 0, 0, self.getTextureWidth(), self.getTextureHeight());
        if (hoveredModule != null) {
            // 窗框是最后绘制的顶层控件，切回屏幕原点坐标后按全屏尺寸避让，避免说明框被右侧详情列遮挡或挤压
            ctx.getMatrices().pushMatrix();
            ctx.getMatrices().translate(-self.x(), -self.y());
            try {
                Ef.tooltip(ctx, pal(), tipLines(hoveredModule), mouseX, mouseY, this.width, this.height);
            } finally {
                ctx.getMatrices().popMatrix();
            }
        }
    }

    // ------------------------------------------------------------------ 命令栏
    /** 命令栏：主屏与各分类页共用一条，切分类在同一屏里完成。 */
    private void paintBar(UiWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        int mx = (int) (mouseX - self.x());
        int my = (int) (mouseY - self.y());
        tabBar.paint(ctx, pal(), 0, 0, self.getTextureWidth(), "Module", light(), mx, my);
    }

    private boolean clickBar(UiWidget self, double mouseX, double mouseY, int button) {
        int mx = (int) (mouseX - self.x());
        int my = (int) (mouseY - self.y());
        String hit = tabBar.click(0, 0, self.getTextureWidth(), "Module", light(), mx, my);
        if (EndfieldTabBar.THEME.equals(hit)) {
            if (settings != null) {
                settings.light(!settings.light());
            }
            return true;
        }
        if (hit == null || "Module".equals(hit)) {
            return false;
        }
        switchToPage(hit);
        return true;
    }

    /** 切到另一个分类：同一个窗口里换内容，不是再叠一层屏。 */
    private void switchToPage(String key) {
        if (GuiStyles.switchTab(this, key, settings)) {
            return;
        }
        openHostPage(key);
    }


    // ------------------------------------------------------------------ 分组列

    private void paintRail(UiWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        EfCanvas.Palette p = pal();
        int w = self.getTextureWidth();
        int h = self.getTextureHeight();
        int mx = (int) (mouseX - self.x());
        int my = (int) (mouseY - self.y());
        EndfieldWidgets.paintPaperSurface(ctx, p, 0, 0, w, h);
        Ef.fill(ctx, w - 1, 0, 1, h, p.rule());

        Ef.trackedWide(ctx, "// GROUPS", 8, 8, p.ink2(), 1, p.wide());
        Ef.text(ctx, "分组", 8, 17, p.ink());
        String total = realGroupNames().size() + " 组";
        Ef.text(ctx, total, 8, 29, p.ink2());

        int maxScroll = maxRailScroll();
        railScroll.update(maxScroll, NewClickGui.animations());
        int scrollPx = railScroll.intValue();
        int listBottom = Math.max(RAIL_LIST_TOP, h - 2);
        int chipW = Math.max(24, w - (maxScroll > 0 ? 17 : 14));
        boolean inList = my >= RAIL_LIST_TOP && my < listBottom;

        ctx.enableScissor(0, RAIL_LIST_TOP, Math.max(1, w - 1), listBottom);
        try {
            int y = RAIL_LIST_TOP - scrollPx;
            for (String name : groupNames()) {
                if (y + CHIP_H >= RAIL_LIST_TOP && y < listBottom) {
                    boolean current = name.equals(group);
                    boolean hover = inList && mx >= 6 && mx <= 6 + chipW && my >= y && my < y + CHIP_H;
                    int bg = current ? p.signal() : (hover ? Ef.mix(p.chip(), p.ink(), 0.12f) : p.chip());
                    int fg = current ? p.onSignal() : p.ink();
                    int cut = p.cutWide();
                    Ef.cutFill(ctx, 6, y, chipW, CHIP_H, bg, cut);

                    List<BaseModule> modules = modulesOf(name);
                    String count = enabledOf(modules) + "/" + modules.size();
                    // 切角会啃掉右下角，文字右边缘必须退出切角宽度，否则末位数字会画到背景上
                    int countX = 6 + chipW - cut - 3 - Ef.textWidth(count);
                    int labelMaxW = Math.max(12, countX - 14);
                    Ef.marqueeText(ctx, displayGroupName(name), 11, y + 4, labelMaxW, fg);
                    Ef.text(ctx, count, countX, y + 4, current ? p.onSignal() : p.ink2());
                }
                y += RAIL_STEP;
            }
        } finally {
            ctx.disableScissor();
        }

        if (maxScroll > 0) {
            int viewH = railViewHeight();
            Ef.scrollbar(ctx, w - 4, RAIL_LIST_TOP, viewH, scrollPx, railContentHeight(), viewH, p.rule(), p.ink2());
        }
    }

    private String displayGroupName(String name) {
        if (ALL_MODULES.equals(name)) {
            return "ALL";
        }
        return switch (name) {
            case ModuleFavorites.GROUP_NAME -> "收藏";
            case "Chat" -> "聊天";
            case "Combat" -> "战斗";
            case "Extra" -> "额外";
            case "Interaction" -> "交互";
            case "Inv" -> "背包";
            case "Mine" -> "挖掘";
            case "Model" -> "模型";
            case "Resource" -> "资源";
            case "Move" -> "移动";
            case "Render" -> "渲染";
            case "Slimefun" -> "粘液";
            case "Survival" -> "生存";
            case "Tasks" -> "任务";
            default -> name;
        };
    }

    private boolean clickRail(UiWidget self, double mouseX, double mouseY, int button) {
        int w = self.getTextureWidth();
        int h = self.getTextureHeight();
        int mx = (int) (mouseX - self.x());
        int my = (int) (mouseY - self.y());
        int chipW = Math.max(24, w - (maxRailScroll() > 0 ? 17 : 14));
        if (mx < 6 || mx > 6 + chipW || my < RAIL_LIST_TOP || my >= h - 2) {
            return false;
        }
        int y = RAIL_LIST_TOP - railScroll.intValue();
        for (String name : groupNames()) {
            if (my >= y && my < y + CHIP_H) {
                if (!name.equals(group)) {
                    scrollTop.put(group, mainScroll.target());
                    group = name;
                    if (settings != null) {
                        settings.lastGroup(name);
                    }
                    query = "";
                    animStart = System.currentTimeMillis();
                    if (searchBox != null) {
                        HostControls.setValueQuietly(searchBox, "", this::onSearchChanged);
                    }
                    List<BaseModule> modules = modulesOf(group);
                    selected = modules.isEmpty() ? null : modules.get(0);
                    mainScroll.jumpTo(scrollOf(group), maxMainScroll(modules));
                }
                return true;
            }
            y += RAIL_STEP;
        }
        return false;
    }

    private boolean scrollRail(UiWidget self, double mouseX, double mouseY, double amount) {
        int max = maxRailScroll();
        if (max <= 0 || amount == 0.0D) {
            return false;
        }
        railScroll.scrollBy(-Math.signum(amount) * RAIL_STEP * 1.5D, max);
        return true;
    }

    // ------------------------------------------------------------------ 模块列表

    private int searchWidth(int mainW) {
        return Math.max(80, Math.min(150, mainW / 3));
    }

    private int searchX(int mainW) {
        return mainW - 10 - searchWidth(mainW);
    }

    /** 搜索过滤后的清单；空查询就是整组，非空查询按分组、搜索词与底层列表版本缓存。 */
    private List<BaseModule> shown() {
        List<BaseModule> all = modulesOf(group);
        String q = query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            return all;
        }
        if (shownCache != null
                && shownBase == all
                && Objects.equals(shownGroup, group)
                && q.equals(shownQuery)) {
            return shownCache;
        }
        List<BaseModule> filtered = all.stream()
                .filter(m -> (moduleLabel(m) + " " + m.getName()).toLowerCase(Locale.ROOT).contains(q))
                .toList();
        shownBase = all;
        shownGroup = group;
        shownQuery = q;
        shownCache = filtered;
        return filtered;
    }

    /** 入场进度：每行错开一点点，缓动近似 snap（很快到位、稍后停稳）。 */
    private float rowProgress(int index, int count) {
        if (!NewClickGui.animations()) {
            return 1.0F;
        }
        long elapsed = System.currentTimeMillis() - animStart;
        int stagger = Math.min(38, Math.max(8, 520 / Math.max(1, count)));
        float t = (elapsed - (long) index * stagger) / 260.0F;
        if (t <= 0.0F) {
            return 0.0F;
        }
        if (t >= 1.0F) {
            return 1.0F;
        }
        return Ef.snap(t);
    }

    private void paintMain(UiWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        EfCanvas.Palette p = pal();
        int w = self.getTextureWidth();
        int h = self.getTextureHeight();
        int my = (int) (mouseY - self.y());
        int mx = (int) (mouseX - self.x());
        EndfieldWidgets.paintPaperSurface(ctx, p, 0, 0, w, h);

        List<BaseModule> all = modulesOf(group);
        List<BaseModule> modules = shown();
        hoveredModule = null;

        // 搜索框的框体：输入框自己只画字，边框、前缀和聚焦提示由 EndfieldSearchBox 画
        int boxW = searchWidth(w);
        int boxX = searchX(w);
        EndfieldSearchBox.paint(ctx, p, boxX, 2, boxW, EndfieldSearchBox.DEFAULT_H, p.panel(), searchBox);

        String caption = ALL_MODULES.equals(group) ? "ALL" : group.toUpperCase(Locale.ROOT);
        Ef.trackedWide(ctx, "// " + caption, 10, 8, p.ink2(), 1, p.wide());
        Ef.text(ctx, displayGroupName(group), 10, 17, p.ink());

        String meta = enabledOf(all) + " / " + all.size() + " 启用";
        Ef.text(ctx, meta, w - 10 - Ef.textWidth(meta), 17, p.ink2());
        Ef.rule(ctx, 10, HEAD_H - 4, w - 20, p.rule());

        int rh = rowH();
        int viewH = Math.max(1, h - HEAD_H);
        int totalH = modules.size() * rh;
        int maxPx = Math.max(0, totalH - viewH);
        mainScroll.update(maxPx, NewClickGui.animations());
        int scrollPx = mainScroll.intValue();
        int firstVis = Math.max(0, scrollPx / rh);
        int visCount = Math.max(1, viewH / rh + 1);
        int hoverMy = (my >= HEAD_H && my < h) ? my : Integer.MIN_VALUE;

        ctx.enableScissor(0, HEAD_H, w, h);
        try {
            for (int index = firstVis; index < modules.size(); index++) {
                int rowY = HEAD_H + index * rh - scrollPx;
                if (rowY >= h) {
                    break;
                }
                if (rowY + rh <= HEAD_H) {
                    continue;
                }
                paintRow(ctx, p, w, rowY, modules.get(index), index, mx, hoverMy, rowProgress(index - firstVis, visCount));
            }
            if (modules.isEmpty()) {
                String empty;
                if (!query.isEmpty()) {
                    empty = "没有匹配「" + query + "」的模块，换个词试试。";
                } else if (ModuleFavorites.GROUP_NAME.equals(group)) {
                    empty = "还没有收藏的模块，点开模块配置右上角星星即可收藏。";
                } else {
                    empty = "这个分组里还没有模块。";
                }
                Ef.text(ctx, empty, 12, HEAD_H + 6, p.ink2());
            }
        } finally {
            ctx.disableScissor();
        }

        Ef.scrollbar(ctx, w - 3, HEAD_H, h - HEAD_H - 4, scrollPx, totalH, viewH, p.rule(), p.ink2());
    }

    private void paintRow(
            VDrawContext ctx,
            EfCanvas.Palette p,
            int w,
            int y,
            BaseModule module,
            int index,
            int mouseX,
            int mouseY,
            float reveal) {
        int rh = rowH();
        int lh = Ef.lineH();
        float alpha = Math.max(0.0F, Math.min(1.0F, reveal));
        int shift = (int) ((1.0F - alpha) * 6.0F);

        boolean hover = mouseY >= y && mouseY < y + rh && mouseX >= 0 && mouseX < w;
        boolean isSelected = module == selected;
        if (hover) {
            hoveredModule = module;
            Ef.fill(ctx, 0, y, w, rh, Ef.mix(p.paper(), p.ink(), 0.05f));
        }
        if (hover || isSelected) {
            Ef.fill(ctx, 0, y, 4, rh, p.trace());
        }

        int ink = Ef.alpha(p.ink(), alpha);
        int ink2 = Ef.alpha(p.ink2(), alpha);
        int rule = Ef.alpha(p.rule(), alpha);
        int tagBg = Ef.alpha(p.tagBg(), alpha);
        int tagFg = Ef.alpha(p.tagFg(), alpha);
        int signal = Ef.alpha(p.signal(), alpha);
        int onSignal = Ef.alpha(p.onSignal(), alpha);

        ctx.getMatrices().pushMatrix();
        ctx.getMatrices().translate(hover ? ROW_SHIFT : 0, shift);
        try {
            int tagH = lh + 2;
            int tagY = y + (rh - tagH) / 2;
            int tx = 10;
            String no = String.format(Locale.ROOT, "No.%03d", index + 1);
            int tagW = Math.max(30, Ef.textWidth(no) + 9);
            Ef.cutFill(ctx, tx, tagY, tagW, tagH, isSelected ? signal : tagBg, p.cut());
            Ef.text(ctx, no, tx + 3, tagY + 1, isSelected ? onSignal : tagFg);

            // 行尾那块：有总开关就是「启用/停用」，没有总开关就写这一页有多少项设置
            String chip = chipText(module);
            int chipW = Ef.textWidth(chip) + 8;
            int chipH = lh + 2;
            int chipX = w - 12 - chipW;
            int chipY = y + (rh - chipH) / 2;
            boolean chipHover = hover && mouseX >= chipX - 3 && mouseX <= chipX + chipW + 3;

            int nameX = tx + tagW + 6;
            if (ModuleFavorites.isFavorite(module)) {
                int starSize = 9;
                int starY = y + (rh - starSize) / 2;
                StarIcon.draw(ctx, nameX, starY, starSize, true, Ef.alpha(StarIcon.COLOR_STARRED, alpha));
                nameX += starSize + 4;
            }
            int nameW = Math.max(10, chipX - nameX - 10);
            String cn = moduleLabel(module);
            String en = module.getName();
            // 没有翻译的模块只画一行，否则两行字一模一样，看着像重影
            boolean twoLines = !en.equals(cn) && !en.isEmpty();
            int gap = 2;
            int blockH = twoLines ? lh * 2 + gap : lh;
            int textTop = y + (rh - blockH) / 2;
            Ef.marqueeText(ctx, cn, nameX, textTop, nameW, ink);
            if (twoLines) {
                Ef.marqueeText(ctx, en, nameX, textTop + lh + gap, nameW, ink2);
            }

            FlagRef flag = module.getBindFlag();
            if (flag == null) {
                int bg = chipHover ? Ef.mix(p.chip(), p.ink(), 0.14F) : p.chip();
                Ef.cutFill(ctx, chipX, chipY, chipW, chipH, Ef.alpha(bg, alpha), p.cut());
                Ef.text(ctx, chip, chipX + 4, chipY + 1, ink2);
            } else if (flag.get()) {
                int bg = chipHover ? Ef.mix(ink, signal, 0.22F) : ink;
                Ef.fill(ctx, chipX, chipY, chipW, chipH, bg);
                Ef.text(ctx, chip, chipX + 4, chipY + 1, Ef.alpha(p.paper(), alpha));
            } else {
                Ef.dashedOutline(ctx, chipX, chipY, chipW, chipH, rule);
                Ef.text(ctx, chip, chipX + 4, chipY + 1, ink2);
            }

        } finally {
            ctx.getMatrices().popMatrix();
        }
    }

    private boolean clickMain(UiWidget self, double mouseX, double mouseY, int button) {
        int my = (int) (mouseY - self.y());
        int mx = (int) (mouseX - self.x());
        if (my < HEAD_H || my >= self.getTextureHeight()) {
            return false;
        }
        List<BaseModule> modules = shown();
        int rh = rowH();
        int scrollPx = mainScroll.intValue();
        int index = (my - HEAD_H + scrollPx) / rh;
        if (index < 0 || index >= modules.size()) {
            return false;
        }
        BaseModule module = modules.get(index);
        if (button == 1) {
            selected = module;
            openConfig(module);
            return true;
        }
        // 悬停时整行右移，行尾块跟着走，命中框也要跟着挪
        int chipLeft = chipX(self.getTextureWidth(), module) + ROW_SHIFT;
        int rowTop = HEAD_H + index * rh - scrollPx;
        boolean onChip = mx >= chipLeft - 3
                && mx <= chipLeft + Ef.textWidth(chipText(module)) + 11
                && my >= rowTop
                && my < rowTop + rh;
        if (onChip) {
            // 直接点行尾那块：有开关就切，没开关就进它的设置页
            selected = module;
            activate(module);
            return true;
        }
        if (module != selected) {
            // 第一次点只选中，不动开关
            selected = module;
            return true;
        }
        activate(module);
        return true;
    }

    private boolean scrollMain(UiWidget self, double mouseX, double mouseY, double amount) {
        List<BaseModule> modules = shown();
        int maxPx = maxMainScroll(modules);
        if (maxPx <= 0 || amount == 0.0D) {
            return false;
        }
        mainScroll.scrollBy(-Math.signum(amount) * rowH() * 2.0D, maxPx);
        scrollTop.put(group, mainScroll.target());
        return true;
    }

    // ------------------------------------------------------------------ 详情

    private void paintDetail(UiWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        EfCanvas.Palette p = pal();
        int w = self.getTextureWidth();
        int h = self.getTextureHeight();
        int mx = (int) (mouseX - self.x());
        int my = (int) (mouseY - self.y());
        EndfieldWidgets.paintPaperSurface(ctx, p, 0, 0, w, h);
        Ef.fill(ctx, 0, 0, 1, h, p.rule());

        int px = 8;
        int py = 10;
        int pw = w - 16;
        int ph = h - 20;
        boolean over = mx >= px && mx <= px + pw && my >= py && my <= py + ph;
        if (over && !hoverDetail) {
            hoverDetailStart = System.currentTimeMillis();
        }
        hoverDetail = over;
        // 看板按"朝向中间那块"切角：这块在右侧，所以切左下
        Ef.cutGradientV(ctx, px, py, pw, ph,
                EndfieldWidgets.panelTop(p), EndfieldWidgets.panelBottom(p), p.cutPanel(), EfCanvas.Corner.BL);
        Ef.cutOutline(ctx, px, py, pw, ph, Ef.alpha(p.rule(), 0.75F), p.cutPanel(), EfCanvas.Corner.BL);
        float tabT = over ? Ef.mech(Ef.progress(hoverDetailStart, 400.0F)) : 0.0F;
        int lead = Math.max(8, pw / 7);
        Ef.fill(ctx, px, py, lead + Math.round((pw - lead) * tabT), 3, p.ink());

        int cx = px + 8;
        int innerW = pw - 16;
        int lh = Ef.lineH();
        int cy = py + 10;
        Ef.trackedWide(ctx, "// MODULE", cx, cy, p.ink2(), 1, p.wide());
        cy += lh + 3;
        if (selected == null) {
            Ef.text(ctx, "左侧选一个模块。", cx, cy, p.ink2());
            return;
        }

        Ef.marqueeText(ctx, moduleLabel(selected), cx, cy, innerW, p.ink());
        cy += lh;
        Ef.trackedWide(ctx, selected.getName().toUpperCase(Locale.ROOT), cx, cy, p.ink2(), 1, p.wide());
        cy += lh + 3;

        int stateH = lh + 2;
        FlagRef bindFlag = selected.getBindFlag();
        if (bindFlag == null) {
            // 没有总开关的模块不显示启停，改写成这一页有多少项设置
            String kind = settingsLabel(selected);
            int kindW = Ef.textWidth(kind) + 8;
            Ef.cutFill(ctx, cx, cy, kindW, stateH, p.chip(), p.cut());
            Ef.text(ctx, kind, cx + 4, cy + 1, p.ink2());
        } else {
            boolean on = bindFlag.get();
            String state = on ? "启用" : "停用";
            int stateW = Ef.textWidth(state) + 8;
            if (on) {
                Ef.fill(ctx, cx, cy, stateW, stateH, p.ink());
                Ef.text(ctx, state, cx + 4, cy + 1, p.paper());
            } else {
                Ef.dashedOutline(ctx, cx, cy, stateW, stateH, p.rule());
                Ef.text(ctx, state, cx + 4, cy + 1, p.ink2());
            }
        }
        cy += stateH + 5;

        List<BaseModule> modules = modulesOf(group);
        int index = modules.indexOf(selected);
        String meta = index < 0
                ? displayGroupName(group)
                : String.format(Locale.ROOT, "No.%03d", index + 1) + "  │  " + displayGroupName(group);
        Ef.text(ctx, meta, cx, cy, p.ink2());
        cy += lh + 5;

        String desc = "";
        List<Component> tips = descriptionOf(selected);
        if (!tips.isEmpty()) {
            desc = plain(tips.get(0));
        }
        if (desc.isEmpty()) {
            desc = "这个模块没有写说明。";
        }
        if (bindFlag == null) {
            // 没有总开关的模块，先说明开关在哪
            desc = "没有总开关，功能在设置里逐项开关。" + desc;
        }
        List<String> lines = Ef.wrap(desc, innerW);
        int ly = cy;
        for (int i = 0; i < Math.min(4, lines.size()); i++) {
            Ef.text(ctx, lines.get(i), cx, ly, p.ink2());
            ly += lh + 2;
        }

        Ef.rule(ctx, cx, ly + 4, innerW, p.rule());
        int figY = ly + 12;
        Ef.text(ctx, String.valueOf(enabledOf(modules)), cx, figY, p.ink());
        Ef.text(ctx, "本组启用", cx, figY + lh + 2, p.ink2());
        Ef.text(ctx, String.valueOf(modules.size()), cx + innerW / 2, figY, p.ink());
        Ef.text(ctx, "本组总数", cx + innerW / 2, figY + lh + 2, p.ink2());

        btnX = cx;
        btnY = figY + lh + 16;
        btnW = Math.min(96, innerW);
        btnH = Math.max(14, lh + 5);
        boolean pressed = System.currentTimeMillis() - buttonPressAt < 100L;
        ctx.getMatrices().pushMatrix();
        ctx.getMatrices().translate(0, pressed ? 1 : 0);
        try {
            boolean overBtn = mx >= btnX && mx <= btnX + btnW && my >= btnY && my <= btnY + btnH;
            if (overBtn && !hoverButton) {
                hoverButtonStart = System.currentTimeMillis();
            }
            hoverButton = overBtn;
            float wipe = overBtn ? Ef.mech(Ef.progress(hoverButtonStart, 280.0F)) : 0.0F;
            // 主要按钮：静止墨底，悬停时强调色从左擦入，字在色块经过时翻成墨色
            Ef.wipeCut(ctx, btnX, btnY, btnW, btnH, p.ink(), p.signal(), wipe, p.cutWide(), EfCanvas.Corner.BR);
            int front = Math.round(btnW * wipe);
            Ef.text(ctx, "打开配置", btnX + 6, btnY + (btnH - lh) / 2 + 1, front > 6 ? p.ink() : p.paper());
        } finally {
            ctx.getMatrices().popMatrix();
        }
        Ef.text(ctx, "右键模块行也能打开", cx, btnY + btnH + 6, p.ink2());
    }

    private boolean clickDetail(UiWidget self, double mouseX, double mouseY, int button) {
        if (selected == null || button != 0) {
            return false;
        }
        int my = (int) (mouseY - self.y());
        int mx = (int) (mouseX - self.x());
        if (mx >= btnX && mx <= btnX + btnW && my >= btnY && my <= btnY + btnH) {
            buttonPressAt = System.currentTimeMillis();
            openConfig(selected);
            return true;
        }
        return false;
    }

    private void openConfig(BaseModule module) {
        // HostScreens.open 会把当前屏设成 parent，宿主在 onClose 里把 setScreen 重定向回 parent，
        // 所以"返回"不用自己管。
        HostScreens.open(GuiStyles.getOrDefault(NewClickGui.style()).openModuleConfig(module, settings));
    }

    // ------------------------------------------------------------------ 状态条

    private void paintFooter(UiWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        EfCanvas.Palette p = pal();
        int w = self.getTextureWidth();
        Ef.fillGradientV(ctx, 0, 0, w, FOOT_H, EndfieldWidgets.panelTop(p), EndfieldWidgets.panelBottom(p));
        Ef.rule(ctx, 0, 0, w, p.rule());
        String left = totalEnabled() + " / " + totalModules() + " 已启用";
        Ef.text(ctx, left, 8, 3, p.ink2());
        String mid = displayGroupName(group) + "  │  " + modulesOf(group).size() + " 项";
        Ef.text(ctx, mid, 8 + Ef.textWidth(left) + 12, 3, p.ink2());
        String right = "单击选中 │ 再点切换 │ 右键配置";
        if (w - 8 - Ef.textWidth(right) > 8 + Ef.textWidth(left) + 12 + Ef.textWidth(mid) + 8) {
            Ef.text(ctx, right, w - 8 - Ef.textWidth(right), 3, p.ink2());
        }
    }
}