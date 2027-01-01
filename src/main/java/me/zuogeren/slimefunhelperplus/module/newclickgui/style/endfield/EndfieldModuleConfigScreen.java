package me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import me.matl114.gui.GenericScreen;
import me.matl114.gui.basic.DrawableWidget;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.WrapperConfigRef;
import me.matl114.hacks.utils.config.EntityTypeEntrySet;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.hacks.utils.config.GuiSetting;
import me.matl114.hacks.utils.config.ItemStackTemplate;
import me.matl114.hacks.utils.config.LabelVec2;
import me.matl114.hacks.utils.config.LabelVec3;
import me.matl114.hacks.utils.config.OptionalPrimitive;
import me.matl114.hacks.utils.config.Regex;
import me.matl114.hacks.utils.config.RegistryRegex;
import me.matl114.hacks.utils.config.StringEnum;
import me.matl114.hacks.utils.config.StringFormat;
import me.matl114.hacks.utils.config.Vec2;
import me.matl114.hacks.utils.config.WeakRegistryRegex;
import me.matl114.hacks.utils.config.WidgetPos;
import me.matl114.hacks.utils.config.WrapColor;
import me.matl114.hacks.utils.config.WrapEnum;
import me.matl114.hacks.utils.config.WrapRGBA;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.Ref;
import me.matl114.managers.config.StringRef;
import me.matl114.managers.input.KeyCode;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.managers.input.SimpleHotKey;
import me.matl114.utils.ChatUtils;
import me.matl114.utils.config.AttrKeyValue;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.favorites.ModuleFavorites;
import me.zuogeren.slimefunhelperplus.favorites.StarIcon;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.hostgui.ModuleActionRegistry.Action;
import me.zuogeren.slimefunhelperplus.hostgui.StringChoicesRegistry;
import me.zuogeren.slimefunhelperplus.module.newclickgui.NewClickGui;
import me.zuogeren.slimefunhelperplus.module.newclickgui.core.BoundsResolver;
import me.zuogeren.slimefunhelperplus.module.newclickgui.core.PageActions;
import me.zuogeren.slimefunhelperplus.module.newclickgui.core.RecordFieldOps;
import me.zuogeren.slimefunhelperplus.module.newclickgui.core.ValueCodec;
import me.zuogeren.slimefunhelperplus.module.newclickgui.ui.GuiStyles;
import me.zuogeren.slimefunhelperplus.module.newclickgui.ui.Settings;
import me.zuogeren.slimefunhelperplus.ui.SmoothScroll;
import me.zuogeren.slimefunhelperplus.ui.UiWidget;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;

/**
 * 模块配置页：将 {@code getEditableConfig()} 按配置路径前缀分节展示。
 *
 * <p>整页使用单个铺满屏幕的绘制控件，绘制与命中统一采用屏幕绝对坐标。
 * 开关、数值、枚举、键位、颜色、名单与文本等类型使用专用自绘控件，其余复杂类型交由只读展示或专用编辑页处理。
 */
public class EndfieldModuleConfigScreen extends GenericScreen {
    private static final int BAR_H = 22;
    private static final int FOOT_H = 14;
    private static final int ROW_H = 18;
    private static final int SECTION_H = 24;
    private static final int PAD = 14;
    /** 数值槽位的固定宽度：宽度稳定，滑轨才不会随数值跳动。 */
    private static final int TEXT_W = 40;
    private static final int RESET_W = EndfieldConfigRows.RESET_W;
    private static final int FIELD_H = FieldEditor.FIELD_H;
    private static final int FIELD_TOP = FieldEditor.FIELD_TOP;
    private static final String GUI_SETTING_CHIP = "编辑   ▾";
    private static final String ACTION_SECTION = "\u0000actions";
    private static final String CUSTOM_SECTION = "\u0000custom";
    private static final int OPTIONAL_PART = EndfieldConfigRows.OPTIONAL_PART;
    private static final int OPTIONAL_RECORD_BASE = EndfieldConfigRows.OPTIONAL_RECORD_BASE;
    private static final String DUMMY_TOOLTIP = "\u0000none";

    public static final int RUN_BTN_W = EndfieldConfigRows.RUN_BTN_W;
    public static final int RUN_BTN_H = EndfieldConfigRows.RUN_BTN_H;
    public static final int RUN_BTN_GAP = EndfieldConfigRows.RUN_BTN_GAP;

    /** 模块页就有它；好友/宏/快捷键/全配置这类"非模块页"为 null，命令栏不出启用块。 */
    private final BaseModule module;

    /** 命令栏的英文眉标与中文标题。 */
    private final String latin;

    private final String title;

    /** 这一页要渲染哪些配置项：模块页是模块自己的，其它页由调用方拼。 */
    private final Supplier<List<WrapperConfigRef<?>>> source;

    /** 作为顶部分类页时，命令栏画整条分类条并把这一项标成当前；模块配置页为 null（画返回 + 标题）。 */
    private final String tabKey;

    /** 命令栏：分类页与其他页共用同一条，切分类在同一屏里完成。 */
    private EndfieldTabBar tabBar;

    /** 命令栏实际高度（分类换行时会变高）。 */
    private int barH = BAR_H;

    protected final Settings settings;

    private int winX;
    private int winY;
    private int winW;
    private int winH;

    private int contentLeft;
    private int contentWidth;
    private final SmoothScroll scroll = new SmoothScroll();
    private int totalHeight;

    private final List<Row> rows = new ArrayList<>();
    private final EndfieldDropdown dropdownView = new EndfieldDropdown();

    /** 打开中的枚举下拉：绘制与命中都用记录下来的矩形；{@code dropPart >= 0} 表示下拉的是记录里的那一格。 */
    private WrapperConfigRef<?> dropdown;
    private int dropPart = -1;
    private int dropX;
    private int dropY;
    private int dropW;

    /** 悬停中的行与它的说明缓存。 */
    private WrapperConfigRef<?> hovered;
    private final Map<WrapperConfigRef<?>, List<Component>> tooltipCache = new IdentityHashMap<>();

    /** 页面自己的动作行：排在配置项之后，绘制与命中共用这份布局。 */
    private final List<ActionRow> actionRows = new ArrayList<>();
    private Action hoveredAction;
    private final EndfieldConfigRows.RowHover rowHover = new EndfieldConfigRows.RowHover();
    private boolean favoriteHover;

    /** 正在等待按键的键位项。 */
    private WrapperConfigRef<?> keyTarget;

    /** 正在拖动的滑杆：part < 0 表示整值，否则是记录里的分量下标。 */
    private WrapperConfigRef<?> dragRef;
    private int dragPart = -1;
    private int dragTrackX;
    private int dragTrackW;
    private double dragMin;
    private double dragMax;

    /** 数值 / 颜色 / 文本三类行内编辑共用一只 {@link FieldEditor}。 */
    private final FieldEditor editor = new FieldEditor();

    /** 打开中的调色盘浮层（RGB / RGBA / 可选 TextColor 共用）。 */
    private final EndfieldColorPalette palettePanel = new EndfieldColorPalette();

    /** 打开中的名单多选浮层。 */
    private final EndfieldListPanel listPanel = new EndfieldListPanel();

    /** 每个配置项的文本读写句柄：createKeyValue 会挂监听，不能每帧重建。 */
    private final Map<WrapperConfigRef<?>, AttrKeyValue<?>> handles = new IdentityHashMap<>();

    /** 模块自己塞进来的控件：按 {@link #customKey} 缓存，位置由 buildRows 排。 */
    private final List<DrawableWidget> customWidgets = new ArrayList<>();

    /** 自定义控件的缓存键：模块、正文宽度、主题任一变化才重建。 */
    private String customKey;

    /** 每个自定义控件对应的行 Y，与 {@link #customWidgets} 同序；buildRows 时填。 */
    private final List<Integer> customRowY = new ArrayList<>();

    /** 已经挂到屏幕上的那一批：与 customWidgets 不是同一份对象时整批换掉。 */
    private final List<DrawableWidget> mountedCustom = new ArrayList<>();

    /** 没有显式约束的数值，其推导区间只算一次，避免跨数量级时轨道跳档；复合数值按分量分开记。 */
    private final BoundsResolver boundsResolver = new BoundsResolver();

    /** 一帧内布局出来的行，绘制时写入、点击时读取；坐标为屏幕绝对坐标。 */
    private record Row(int y, int height, WrapperConfigRef<?> ref, String section, boolean header) {}

    /** 动作行的位置与它对应的动作。 */
    private record ActionRow(int y, int height, Action action) {}

    public EndfieldModuleConfigScreen(BaseModule module, Settings settings) {
        this(
                module.getName().toUpperCase(Locale.ROOT),
                EndfieldClickGuiScreen.moduleLabel(module),
                module,
                module::getEditableConfig,
                settings,
                null);
    }

    /**
     * 通用配置页：标题与配置项由调用方给，模块可以没有。
     *
     * <p>顶部分类里的「好友 / 宏 / 快捷键 / 基础 / GUI / 字体」本质上都是"一串配置项"，
     * 只是来源不同（某个模块、两个模块拼起来、所有模块里的键位……），所以共用这一屏。
     */
    public EndfieldModuleConfigScreen(
            String latin,
            String title,
            BaseModule module,
            Supplier<List<WrapperConfigRef<?>>> source,
            Settings settings) {
        this(latin, title, module, source, settings, null);
    }

    /**
     * 作为顶部分类页打开：命令栏换成整条分类条，{@code tabKey} 是这一页自己的键。
     * 这样从一页切到另一页是"同一个窗口里换内容"，不会叠出一层新的屏幕。
     */
    public EndfieldModuleConfigScreen(
            String latin,
            String title,
            BaseModule module,
            Supplier<List<WrapperConfigRef<?>>> source,
            Settings settings,
            String tabKey) {
        super(Component.empty(), 0, 0);
        this.latin = latin;
        this.title = title;
        this.module = module;
        this.source = source;
        this.settings = settings;
        this.tabKey = tabKey;
    }

    // ------------------------------------------------------------------ 子类钩子
    // 各分类页共用这一屏的排版与控件；下面几个钩子是给页面自己加"标题下的工具条"和页脚文字的。

    /** 工具区高度：页面要放搜索框、筛选块时就报一个高度，第一行会整体下移这么多。 */
    protected int toolHeight() {
        return 0;
    }

    /** 画工具区；坐标是内容坐标（已经扣过滚动），宽是正文宽度。 */
    protected void paintTool(
            VDrawContext ctx, EfCanvas.Palette p, int x, int y, int width, int mouseX, int mouseY) {}

    /** 工具区点击；{@code contentY} 已换算成内容坐标。 */
    protected boolean clickTool(double mouseX, double contentY, int button) {
        return false;
    }

    /** 空列表时那句完整的话。模块页与非模块页说法不同。 */
    protected String emptyText() {
        if (module == null) {
            return "这一页还没有可编辑的设置。";
        }
        return actions().isEmpty()
                ? "这个模块还没有可编辑的设置。"
                : "这个模块没有可编辑的设置；下面这一节是它自己的操作。";
    }

    /** 子类可以再筛一遍（搜索框用）：返回 false 的项不进列表。 */
    protected boolean accept(WrapperConfigRef<?> ref) {
        return true;
    }

    /** 行名：翻译键取不到就退到路径最后一段，和行里显示的一致。 */
    protected static String rowLabel(WrapperConfigRef<?> ref) {
        String key = ref.keyName();
        return Component.translatableWithFallback(key, leaf(key)).getString();
    }

    protected int bodyTopPx() {
        return bodyTop();
    }

    protected int contentLeftPx() {
        return contentLeft;
    }

    protected int contentWidthPx() {
        return contentWidth;
    }

    /** 页脚右侧的提示，默认是数值控件的操作说明。 */
    protected String hint() {
        return "拖滑杆 │ 右键减一";
    }

    /** 页脚左侧统计的补充文字（例如"共 42 项"），默认空。 */
    protected String extraStats() {
        return "";
    }

    /** 页面自己的动作行，默认按模块类型提供，子类可覆写补足。 */
    protected List<Action> actions() {
        return PageActions.forModule(module, NewClickGui.popupFactory(settings));
    }

    protected boolean light() {
        return settings != null && settings.light();
    }

    protected EfCanvas.Palette pal() {
        return Ef.palette(light()).withAlpha(NewClickGui.opacity());
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init0() {
        super.init0();
        this.x = 0;
        this.y = 0;
        this.scroll.reset();
        this.dropdown = null;
        this.dropPart = -1;
        this.dropdownView.reset();
        this.palettePanel.close();
        this.listPanel.reset();
        // 重新 init 会把子控件全部清掉：这份记录跟着作废，否则 tick 会以为它们还在屏幕上。
        // 缓存键也要清：控件列表已空，键还留着的话 buildRows 会以为不必重建。
        this.mountedCustom.clear();
        this.customWidgets.clear();
        this.customRowY.clear();
        this.customKey = null;
        // 输入框随旧控件树一起拆掉了：先提交文本并收起，避免缩屏后框与行错位
        editor.close();
        if (tabKey != null) {
            this.tabBar = new EndfieldTabBar();
        }
    }

    @Override
    protected void refreshWidgets() {
        super.refreshWidgets();
        // 重新 init（例如从宿主界面返回）会把子控件全部清掉，但 editors 里还留着这些已经不在屏幕上的对象：
        // 不清掉它，tick 会以为这一行已经有编辑器，宿主控件再也建不回来
        winW = Math.min(this.width - 8, Math.max(280, Math.round(this.width * 0.78F)));
        winH = Math.min(this.height - 8, Math.max(200, Math.round(this.height * 0.78F)));
        winX = (this.width - winW) / 2;
        winY = (this.height - winH) / 2;
        barH = tabBar == null ? BAR_H : tabBar.measure(winW, light());
        layoutContent();

        UiWidget.of(0, 0, this.width, this.height, this::paint)
                .click(this::click)
                .drag(this::drag, () -> dragRef != null)
                .scroll(this::wheel)
                .keys(this::captureKey)
                .addTo(this);
    }

    private static String numberKey(WrapperConfigRef<?> target, int part) {
        return "num:" + System.identityHashCode(target) + ":" + part;
    }

    private static String colorKey(WrapperConfigRef<?> target) {
        return "color:" + System.identityHashCode(target);
    }

    private static String alphaKey(WrapperConfigRef<?> target) {
        return "alpha:" + System.identityHashCode(target);
    }

    private static String textKey(WrapperConfigRef<?> target) {
        return "text:" + System.identityHashCode(target);
    }

    private boolean isTextEditing() {
        String key = editor.key();
        return key != null && key.startsWith("text:");
    }

    /**
     * 在 tick 阶段同步视口内的模块自定义控件，避免在点击/渲染遍历期间增删屏幕子控件，
     * 并按视口裁剪减少大量按钮的每帧开销；集合未变化时仅更新位置。
     */
    private void syncCustomWidgets() {
        int top = bodyTop();
        int bottom = top + bodyHeight();
        List<DrawableWidget> want = new ArrayList<>();
        for (int i = 0; i < customWidgets.size() && i < customRowY.size(); i++) {
            int rowY = customRowY.get(i);
            if (rowY + ROW_H < top || rowY > bottom) {
                continue;
            }
            DrawableWidget widget = customWidgets.get(i);
            widget.setX(contentLeft);
            widget.setY(rowY);
            want.add(widget);
        }
        if (want.size() == mountedCustom.size()
                && IntStream.range(0, want.size()).allMatch(i -> want.get(i) == mountedCustom.get(i))) {
            return;
        }
        for (DrawableWidget old : mountedCustom) {
            this.removeWidget(old);
        }
        mountedCustom.clear();
        for (DrawableWidget widget : want) {
            this.addRenderableWidget(widget);
            mountedCustom.add(widget);
        }
    }

    private void commitNumber(WrapperConfigRef<?> target, int part, String text) {
        if (target == null) {
            return;
        }
        Double value = ValueCodec.tryParseNumber(text);
        if (value == null) {
            return;
        }
        applyValue(target, part, value);
    }

    @Override
    public void tick() {
        super.tick();
        buildRows();
        syncCustomWidgets();
        editor.tick();
        listPanel.tick(this, listRowY(), ROW_H, winX, winY, winW, winH, controlRight());
    }

    private int listRowY() {
        WrapperConfigRef<?> target = listPanel.target();
        if (target != null) {
            for (Row row : rows) {
                if (!row.header && row.ref == target) {
                    return row.y;
                }
            }
        }
        return -1;
    }

    private boolean nativeControl(WrapperConfigRef<?> ref) {
        return EndfieldConfigRows.isEditableValue(ref.ref());
    }

    // ------------------------------------------------------------------ 数据

    private List<WrapperConfigRef<?>> visibleRefs() {
        List<WrapperConfigRef<?>> out = new ArrayList<>();
        for (WrapperConfigRef<?> ref : source.get()) {
            if (ref.shouldShow() && accept(ref)) {
                out.add(ref);
            }
        }
        return out;
    }

    private static String sectionKey(WrapperConfigRef<?> ref) {
        return ValueCodec.sectionKey(ref.path());
    }

    private static String leaf(String key) {
        return ValueCodec.leaf(key);
    }

    private static String label(WrapperConfigRef<?> ref) {
        String key = ref.keyName();
        return Component.translatableWithFallback(key, leaf(key)).getString();
    }

    private static String valueText(Ref<?> ref) {
        return ValueCodec.previewValueText(ref.getValue());
    }

    @SuppressWarnings("unchecked")
    private AttrKeyValue<Object> handle(WrapperConfigRef<?> ref) {
        return (AttrKeyValue<Object>) handles.computeIfAbsent(
                ref, r -> (AttrKeyValue<?>) HostControls.keyValue(r.ref(), r.keyName()));
    }

    private double[] bounds(WrapperConfigRef<?> ref, double current, int part) {
        return boundsResolver.resolve(System.identityHashCode(ref) + "#" + part, handle(ref).getValidators(), current);
    }

    private static List<String> stringChoicesOf(WrapperConfigRef<?> ref) {
        return StringChoicesRegistry.ofPath(pathOf(ref));
    }

    private static String pathOf(WrapperConfigRef<?> ref) {
        String[] parts = ref.path();
        return parts == null || parts.length == 0 ? null : String.join(".", parts);
    }

    private static Object[] optionsFor(WrapperConfigRef<?> ref, int part) {
        return ValueCodec.optionsFor(ref.ref().getValue(), pathOf(ref), part, OPTIONAL_PART);
    }

    private static Object currentOf(WrapperConfigRef<?> ref, int part) {
        return ValueCodec.enumValueOf(ref.ref().getValue(), part, OPTIONAL_PART);
    }

    // ------------------------------------------------------------------ 布局

    private int bodyTop() {
        return winY + barH;
    }

    /** 正文一直铺到页脚上沿：中间留空的那几像素没有任何绘制，会透出背后的世界。 */
    private int bodyHeight() {
        return winH - barH - FOOT_H;
    }

    /**
     * 内容区的左边界与宽度：只由窗口矩形决定。
     *
     * <p>子类在 {@code refreshWidgets} 里就要建原版输入框（{@code contentLeftPx()} 那些钩子），
     * 而那一步早于第一次绘制，所以布局不能只发生在 {@code buildRows} 里。
     */
    private void layoutContent() {
        contentLeft = winX + PAD;
        contentWidth = winW - PAD * 2;
    }

    private void buildRows() {
        rows.clear();
        actionRows.clear();
        layoutContent();

        int scrollPx = scroll.intValue();
        int y = bodyTop() + toolHeight() - scrollPx;
        String current = null;
        for (WrapperConfigRef<?> ref : visibleRefs()) {
            String section = sectionKey(ref);
            if (!section.equals(current)) {
                current = section;
                rows.add(new Row(y, SECTION_H, ref, section, true));
                y += SECTION_H;
            }
            int height = ROW_H * RecordFieldOps.rowParts(ref.ref().getValue());
            rows.add(new Row(y, height, ref, section, false));
            y += height;
        }
        // 模块自己往配置页塞的控件（聊天密钥、服务器存储…）：宿主也是这么接的，
        // 不接的话这些模块的入口在本界面里整个消失。
        // 工厂换成本界面那一套：控件仍是宿主的元素类，只是配色与形状跟着本界面走，
        // 否则这一节会是一整片宿主外观，与上面的自绘行对不上。
        String key = System.identityHashCode(module) + ":" + contentWidth + ":" + light();
        if (!key.equals(customKey)) {
            customKey = key;
            customWidgets.clear();
            if (module != null) {
                module.addCustomWidgets(
                        widget -> customWidgets.add(widget), contentWidth, ROW_H, 6,
                        new EndfieldElementFactory(light(), controlRight() - contentLeft));
            }
            // 宿主自己造的那几个图标按钮绕过了工厂（列表入口写死了绿色精灵图），挂载前换成本界面的画法
            restyleCustomWidgets();
        }
        customRowY.clear();
        if (!customWidgets.isEmpty()) {
            rows.add(new Row(y, SECTION_H, null, CUSTOM_SECTION, true));
            y += SECTION_H;
            for (int i = 0; i < customWidgets.size(); i++) {
                rows.add(new Row(y, ROW_H, null, CUSTOM_SECTION, false));
                customRowY.add(y);
                y += ROW_H;
            }
        }
        List<Action> actions = actions();
        if (!actions.isEmpty()) {
            rows.add(new Row(y, SECTION_H, null, ACTION_SECTION, true));
            y += SECTION_H;
            for (Action action : actions) {
                if (action == null) {
                    continue;
                }
                actionRows.add(new ActionRow(y, ROW_H, action));
                y += ROW_H;
            }
        }
        totalHeight = (y + scrollPx) - bodyTop();
    }

    /**
     * 替换宿主 {@code WidgetUtils.createOpenListModifyScreenButton} 硬编码的绿色图标按钮渲染，
     * 保留原点击与提示行为；仅匹配纯图标点击按钮，不影响文件树、颜色编辑器等其他图标按钮。
     */
    private void restyleCustomWidgets() {
        EndfieldElementFactory factory = new EndfieldElementFactory(light());
        HostControls.restyleListButtons(customWidgets, factory::createListButton);
    }

    private int maxScroll() {
        return Math.max(0, totalHeight - bodyHeight() + 8);
    }

    private boolean isCovered() {
        return dropdown != null || listPanel.isOpen() || palettePanel.isOpen();
    }

    private void closeDropdown() {
        dropdown = null;
        dropPart = -1;
        dropdownView.reset();
    }

    private EndfieldDropdown.Bounds dropdownBounds(int optionCount) {
        return EndfieldDropdown.layout(
                dropX, dropY, ROW_H, dropW, optionCount, winY + barH, winY + winH - FOOT_H);
    }

    private void shiftRows(int dy) {
        if (dy == 0) {
            return;
        }
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            rows.set(i, new Row(row.y + dy, row.height, row.ref, row.section, row.header));
        }
        for (int i = 0; i < actionRows.size(); i++) {
            ActionRow row = actionRows.get(i);
            actionRows.set(i, new ActionRow(row.y + dy, row.height, row.action));
        }
        for (int i = 0; i < customRowY.size(); i++) {
            customRowY.set(i, customRowY.get(i) + dy);
        }
    }

    // ------------------------------------------------------------------ 绘制

    private void paint(UiWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        EfCanvas.Palette p = pal();
        buildRows();
        int prevScroll = scroll.intValue();
        scroll.update(maxScroll(), NewClickGui.animations());
        int scrollDelta = prevScroll - scroll.intValue();
        if (scrollDelta != 0) {
            shiftRows(scrollDelta);
            for (int i = 0; i < customWidgets.size() && i < customRowY.size(); i++) {
                DrawableWidget widget = customWidgets.get(i);
                if (mountedCustom.contains(widget)) {
                    widget.setY(customRowY.get(i));
                }
            }
        }
        hovered = null;
        hoveredAction = null;
        rowHover.clear();
        favoriteHover = false;
        // 统一在每帧画前把输入框字体颜色对齐当前主题，浅色纸面下才不会发白看不见
        editor.setTextColor(p.ink());

        paintBar(ctx, p, mouseX, mouseY);
        paintBody(ctx, p, mouseX, mouseY);
        paintFooter(ctx, p);
        paintFrame(ctx, p);
        // 下拉、调色盘与名单面板是浮层：越过正文裁剪与页脚，画在窗框之后，说明框仍盖在最上层
        paintDropdown(ctx, p, mouseX, mouseY);
        paintPalette(ctx, p, mouseX, mouseY);
        if (listPanel.paint(ctx, p, this, listRowY(), ROW_H, winX, winY, winW, winH, controlRight(), mouseX, mouseY)) {
            hovered = null;
            hoveredAction = null;
        }
        paintTooltip(ctx, p, mouseX, mouseY);
    }

    private void paintBar(VDrawContext ctx, EfCanvas.Palette p, int mouseX, int mouseY) {
        if (tabKey != null) {
            // 作为顶部分类的一页：命令栏就是整条分类条，当前项高亮
            tabBar.paint(ctx, p, winX, winY, winW, tabKey, light(), mouseX, mouseY);
            return;
        }
        Ef.fillGradientV(ctx, winX, winY, winW, barH,
                Ef.mix(Ef.BAR_BG, 0xFFFFFFFF, 0.03F),
                Ef.mix(Ef.BAR_BG, 0xFF000000, 0.08F));
        Ef.rule(ctx, winX, winY + barH - 1, winW, Ef.BAR_RULE);

        boolean backHot = mouseX >= winX + 6 && mouseX <= winX + 40 && mouseY >= winY + 5 && mouseY <= winY + 17;
        if (backHot) {
            Ef.cutFill(ctx, winX + 6, winY + 5, 34, 12, Ef.BAR_RULE, Ef.CUT);
        } else {
            Ef.cutOutline(ctx, winX + 6, winY + 5, 34, 12, Ef.BAR_INK2, Ef.CUT);
        }
        Ef.text(ctx, "< 返回", winX + 9, winY + 6, Ef.BAR_INK);

        int titleX = winX + 48;
        String headerTitle = module != null ? EndfieldClickGuiScreen.moduleLabel(module) : title;
        Ef.text(ctx, headerTitle, titleX, winY + 6, Ef.BAR_INK);
        Ef.trackedWide(ctx, latin, titleX + Ef.textWidth(headerTitle) + 8, winY + 7, Ef.BAR_INK2, 1, 1.2F);

        if (module == null) {
            return;
        }
        EndfieldConfigRows.Rect starBox = favoriteStarBox();
        if (starBox != null) {
            boolean starred = ModuleFavorites.isFavorite(module);
            boolean starHot = starBox.contains(mouseX, mouseY);
            if (starHot) {
                favoriteHover = true;
                Ef.cutFill(ctx, starBox.x(), starBox.y(), starBox.w(), starBox.h(), Ef.BAR_RULE, Ef.CUT);
            }
            int iconSize = 10;
            int ix = starBox.x() + (starBox.w() - iconSize) / 2;
            int iy = starBox.y() + (starBox.h() - iconSize) / 2;
            int color = starred
                    ? (starHot ? StarIcon.COLOR_STARRED_HOVER : StarIcon.COLOR_STARRED)
                    : (starHot ? StarIcon.COLOR_UNSTARRED_HOVER : Ef.BAR_INK2);
            StarIcon.draw(ctx, ix, iy, iconSize, starred, color);
        }
        EndfieldConfigRows.Rect stateBox = bindChipBox();
        if (stateBox == null) {
            return;
        }
        boolean on = module.getBindFlag().get();
        String state = on ? "启用" : "停用";
        if (on) {
            Ef.fill(ctx, stateBox.x(), stateBox.y(), stateBox.w(), stateBox.h(), Ef.BAR_INK);
            Ef.text(ctx, state, stateBox.x() + 4, stateBox.y() + 1, Ef.BAR_BG);
        } else {
            Ef.dashedOutline(ctx, stateBox.x(), stateBox.y(), stateBox.w(), stateBox.h(), Ef.BAR_INK2);
            Ef.text(ctx, state, stateBox.x() + 4, stateBox.y() + 1, Ef.BAR_INK2);
        }
    }

    /** 顶部命令栏右上角收藏星星的矩形；非模块页或不可显示在 ClickGui 中的模块返回 null。 */
    private EndfieldConfigRows.Rect favoriteStarBox() {
        if (tabKey != null || module == null || !module.shouldShowInGui()) {
            return null;
        }
        return new EndfieldConfigRows.Rect(winX + winW - 8 - 14, winY + 5, 14, 12);
    }

    /** 顶部命令栏「启用/停用」块的矩形（有收藏星时向左让位）。 */
    private EndfieldConfigRows.Rect bindChipBox() {
        if (tabKey != null || module == null || module.getBindFlag() == null) {
            return null;
        }
        String state = module.getBindFlag().get() ? "启用" : "停用";
        int stateW = Ef.textWidth(state) + 8;
        EndfieldConfigRows.Rect starBox = favoriteStarBox();
        int rightEdge = starBox != null ? starBox.x() - 6 : winX + winW - 8;
        return new EndfieldConfigRows.Rect(rightEdge - stateW, winY + 5, stateW, 12);
    }

    private void paintBody(VDrawContext ctx, EfCanvas.Palette p, int mouseX, int mouseY) {
        int top = bodyTop();
        int height = bodyHeight();
        EndfieldWidgets.paintPaperSurface(ctx, p, winX, top, winW, height);

        ctx.enableScissor(winX, top, winX + winW, top + height);
        try {
            if (rows.isEmpty()) {
                Ef.text(ctx, emptyText(), contentLeft, top + toolHeight() + 6, p.ink2());
            } else {
                for (Row row : rows) {
                    if (row.y + row.height < top || row.y > top + height) {
                        continue;
                    }
                    if (row.header) {
                        paintSection(ctx, p, row.y, row.section);
                    } else if (row.ref != null) {
                        paintRow(ctx, p, row.y, row.ref, mouseX, mouseY);
                    }
                    // 自定义控件自己画自己，这里只留出行高
                }
            }
            for (ActionRow row : actionRows) {
                if (row.y + row.height < top || row.y > top + height) {
                    continue;
                }
                paintAction(ctx, p, row, mouseX, mouseY);
            }
            if (toolHeight() > 0) {
                // 工具条是固定的：先铺一层纸面盖住滚过去的行，再画它自己
                Ef.fill(ctx, contentLeft - 4, top, contentWidth + 8, toolHeight(), p.paper());
                paintTool(ctx, p, contentLeft, top, contentWidth, mouseX, mouseY);
            }
        } finally {
            ctx.disableScissor();
        }
        Ef.scrollbar(ctx, winX + winW - 4, top + 2, height - 6, scroll.intValue(), totalHeight, height, p.rule(), p.ink2());
    }

    private void paintSection(VDrawContext ctx, EfCanvas.Palette p, int y, String section) {
        // 动作节不是配置路径，没有翻译键可用，眉标与标题都写死
        boolean actions = ACTION_SECTION.equals(section);
        boolean custom = CUSTOM_SECTION.equals(section);
        String head = actions
                ? "ACTIONS"
                : custom
                        ? "CUSTOM"
                        : (section.isEmpty() ? "MAIN" : leaf(section).replace('-', ' ').toUpperCase(Locale.ROOT));
        String eyebrow = "// " + head;
        Ef.trackedWide(ctx, eyebrow, contentLeft, y + 7, p.ink2(), 1, 1.2F);
        int titleX = contentLeft + Math.max(72, Ef.trackedWideWidth(eyebrow, 1, 1.2F) + 10);
        String title = actions ? "操作" : custom ? "模块工具" : ValueCodec.sectionTitle(section);
        Ef.text(ctx, title, titleX, y + 7, p.ink());
        Ef.rule(ctx, contentLeft, y + SECTION_H - 6, contentWidth, p.rule());
    }

    private void paintRow(
            VDrawContext ctx, EfCanvas.Palette p, int y, WrapperConfigRef<?> ref, int mouseX, int mouseY) {
        int right = controlRight();
        int rowH = ROW_H * RecordFieldOps.rowParts(ref.ref().getValue());
        // 浮层盖住的行不算悬停：下拉/名单面板/调色盘打开时，鼠标下面是浮层，不是这一行
        boolean covered = isCovered();
        int bodyTop = bodyTop() + toolHeight();
        int bodyBottom = bodyTop() + bodyHeight();
        boolean hover = !covered
                && mouseY >= Math.max(y, bodyTop) && mouseY < Math.min(y + rowH, bodyBottom)
                && mouseX >= contentLeft - 4 && mouseX <= contentLeft + contentWidth + 4;
        // 编辑文本时不出说明框：输入框是后加的 renderable，画在整块画布之上，说明框会被它压住
        if (hover && !isTextEditing()) {
            hovered = ref;
        }
        if (hover) {
            Ef.fill(ctx, contentLeft - 4, y, contentWidth + 8, rowH, Ef.mix(p.paper(), p.ink(), 0.04f));
            Ef.fill(ctx, contentLeft - 4, y, 3, rowH, p.trace());
        }
        // 文本行的值区占住行右半段，行名按它让出的宽度截断，长路径压不到行名上
        Ref<?> value = ref.ref();
        Object raw = value.getValue();
        EndfieldConfigRows.Rect textValue = value instanceof StringRef
                        || raw instanceof Regex
                        || EndfieldConfigRows.isHolderValue(value)
                        || raw instanceof RegistryRegex<?>
                        || raw instanceof WeakRegistryRegex<?>
                ? textValueBox(y)
                : (raw instanceof OptionalPrimitive<?> opt && opt.isPresent()
                        && opt.getValue() instanceof CharSequence
                        ? EndfieldConfigRows.optionalTextBox(right - 28, optionalTextW(), y)
                        : null);
        int labelW = textValue != null
                ? Math.max(40, textValue.x() - contentLeft - 10)
                : (raw instanceof OptionalPrimitive<?> ? Math.max(24, labelWidth() - 28) : labelWidth());
        Ef.marqueeText(ctx, label(ref), contentLeft, y + 5, labelW, p.ink());
        Ef.rule(ctx, contentLeft - 4, y + rowH - 1, contentWidth + 8, Ef.alpha(p.rule(), 0.55F));

        // 行尾的重置：只有带默认值的项才画；偏离默认值时铺当前位置色高亮
        if (value.hasDefaultValue()) {
            int iconX = EndfieldConfigRows.resetButtonX(contentLeft + contentWidth);
            boolean hot = !covered
                    && EndfieldConfigRows.hitResetButton(contentLeft + contentWidth, y, mouseX, mouseY)
                    && !EndfieldConfigRows.inRefCountChip(value, right, y, mouseX, mouseY);
            EndfieldWidgets.paintResetButton(ctx, p, iconX - 1, y + 3, 12, ValueCodec.isModified(value), hot);
        }

        Object[] parts = RecordFieldOps.recordParts(raw);
        boolean[] bools = RecordFieldOps.booleanParts(raw);

        if (value instanceof FlagRef flag) {
            EndfieldWidgets.paintSwitch(ctx, p, y, ROW_H, right, flag.get());
        } else if (ValueCodec.isNumericRef(value)) {
            double numeric = ValueCodec.numericOf(raw);
            double[] range = bounds(ref, numeric, -1);
            paintSlider(ctx, p, y, right, valueText(value), numeric, range[0], range[1], "",
                    editor.isOpenFor(numberKey(ref, -1)));
        } else if (value instanceof EnumRef<?>) {
            EndfieldConfigRows.paintEnumChip(ctx, p, y, right, valueText(value), dropdown == ref, false, Ef.CUT, true);
        } else if (value instanceof KeyBindRef bindRef) {
            EndfieldConfigRows.paintKeyBind(
                    ctx, p, y, right, bindRef, keyTarget == ref, true, mouseX, mouseY, rowHover);
        } else if (raw instanceof OptionalPrimitive<?> optional) {
            int nameInk = hovered != null ? p.ink() : p.ink2();
            EndfieldConfigRows.paintOptional(
                    ctx, p, contentLeft, y, right, nameInk, Ef.CUT, optional, optionalTextW(),
                    editor.isOpenFor(colorKey(ref)), editor.isOpenFor(textKey(ref)),
                    mouseX, mouseY, covered, rowHover,
                    (py, r, name, partIdx, val) -> {
                        double[] range = bounds(ref, val, partIdx);
                        paintSlider(ctx, p, py, r, ValueCodec.formatNumber(val), val, range[0], range[1], name,
                                editor.isOpenFor(numberKey(ref, partIdx)));
                    },
                    (py, r, name, partIdx, enumVal) -> {
                        String text = enumVal instanceof WrapEnum<?> wrap
                                ? (wrap.value instanceof Enum<?> e
                                        ? ValueCodec.enumLabel(e)
                                        : (wrap.valueString == null ? "—" : wrap.valueString))
                                : ValueCodec.enumLabel(enumVal);
                        EndfieldConfigRows.paintPartEnum(
                                ctx, p, contentLeft, py, r, name, text,
                                dropdown == ref && dropPart == partIdx, nameInk, Ef.CUT, true);
                    });
        } else if (parts != null) {
            String[] names = RecordFieldOps.componentNames(raw);
            int nameInk = hovered != null ? p.ink() : p.ink2();
            for (int i = 0; i < parts.length; i++) {
                int partY = y + i * ROW_H;
                Object part = parts[i];
                if (part instanceof Number number) {
                    double numeric = number.doubleValue();
                    double[] range = bounds(ref, numeric, i);
                    paintSlider(ctx, p, partY, right, ValueCodec.formatNumber(numeric),
                            numeric, range[0], range[1], names[i], editor.isOpenFor(numberKey(ref, i)));
                } else if (part instanceof Enum<?>) {
                    EndfieldConfigRows.paintPartEnum(
                            ctx, p, contentLeft, partY, right, names[i], ValueCodec.enumLabel(part),
                            dropdown == ref && dropPart == i, nameInk, Ef.CUT, true);
                }
            }
        } else if (bools != null) {
            EndfieldConfigRows.paintBooleanParts(
                    ctx, p, contentLeft, y, right, raw, hovered != null ? p.ink() : p.ink2());
        } else if (raw instanceof WrapColor) {
            EndfieldWidgets.paintColorRow(
                    ctx, p, right, y, ValueCodec.colorOf(raw), editor.isOpenFor(colorKey(ref)), Ef.CUT);
        } else if (raw instanceof WrapRGBA rgba) {
            EndfieldConfigRows.paintRgba(
                    ctx, p, y, right, rgba,
                    editor.isOpenFor(colorKey(ref)), editor.isOpenFor(alphaKey(ref)), mouseX, mouseY, Ef.CUT);
        } else if (raw instanceof EntrySet<?> set) {
            EndfieldWidgets.paintCountChip(ctx, p, y, right, set.set().size() + " 项", Ef.CUT, listPanel.isOpenFor(ref));
        } else if (value instanceof StringRef text && !stringChoicesOf(ref).isEmpty()) {
            EndfieldConfigRows.paintStringChoices(
                    ctx, p, textValue, editor.isOpenFor(textKey(ref)), dropdown == ref,
                    text.get(), mouseX, mouseY, covered, rowHover);
        } else if (value instanceof StringRef text) {
            EndfieldConfigRows.paintTextSlot(
                    ctx, p, textValue, editor.isOpenFor(textKey(ref)), text.get(), mouseX, mouseY, covered, rowHover);
        } else if (raw instanceof StringEnum choice) {
            EndfieldConfigRows.paintEnumChip(ctx, p, y, right, choice.value(), dropdown == ref, false, Ef.CUT, true);
        } else if (EndfieldConfigRows.isCountChipValue(value)) {
            EndfieldWidgets.paintCountChip(
                    ctx, p, y, right, EndfieldConfigRows.countChipValueOf(value) + " 项",
                    Ef.CUT, listPanel.isOpenFor(ref));
        } else if (raw instanceof EntityTypeEntrySet set) {
            EndfieldWidgets.paintCountChip(ctx, p, y, right, set.set().size() + " 项", Ef.CUT, listPanel.isOpenFor(ref));
        } else if (raw instanceof ItemStackTemplate template) {
            EndfieldConfigRows.paintItemTemplate(
                    ctx, p, contentLeft, right, textBaseWidth(), 96, y,
                    template, editor.isOpenFor(textKey(ref)), mouseX, mouseY, rowHover);
        } else if (raw instanceof RegistryRegex<?> || raw instanceof WeakRegistryRegex<?>) {
            EndfieldConfigRows.paintRegistryRegex(
                    ctx, p, contentLeft, right, textBaseWidth(), 96, y,
                    value, editor.isOpenFor(textKey(ref)), mouseX, mouseY, rowHover);
        } else if (EndfieldConfigRows.isHolderValue(value) || raw instanceof Regex) {
            EndfieldConfigRows.paintTextSlot(
                    ctx, p, textValue, editor.isOpenFor(textKey(ref)), ValueCodec.editableTextOf(raw),
                    mouseX, mouseY, covered, rowHover);
        } else if (raw instanceof WidgetPos pos) {
            paintWidgetPos(ctx, p, y, ref, pos, mouseX, mouseY);
        } else if (raw instanceof StringFormat format) {
            EndfieldConfigRows.StringFormatGeometry geo = EndfieldConfigRows.stringFormatGeometry(
                    contentLeft, right, textBaseWidth(), y, format, false);
            EndfieldConfigRows.paintStringFormat(
                    ctx, p, geo, format, editor.isOpenFor(textKey(ref)), mouseX, mouseY, rowHover);
        } else if (raw instanceof GuiSetting) {
            EndfieldConfigRows.paintGuiSettingChip(ctx, p, right, y, GUI_SETTING_CHIP, Ef.CUT);
        } else if (raw instanceof LabelVec2 label2) {
            EndfieldConfigRows.paintLabelVec(
                    ctx, p, contentLeft, right, y, TEXT_W, label2.xLabel(), label2.yLabel(), null,
                    label2.data().x(), label2.data().y(), 0,
                    i -> editor.isOpenFor(numberKey(ref, i)), mouseX, mouseY);
        } else if (raw instanceof LabelVec3 label3) {
            EndfieldConfigRows.paintLabelVec(
                    ctx, p, contentLeft, right, y, TEXT_W, label3.xLabel(), label3.yLabel(), label3.zLabel(),
                    label3.data().x(), label3.data().y(), label3.data().z(),
                    i -> editor.isOpenFor(numberKey(ref, i)), mouseX, mouseY);
        } else {
            EndfieldConfigRows.paintReadOnly(
                    ctx, p, y, right, Math.max(60, contentWidth / 2), raw, mouseX, mouseY, covered, rowHover);
        }
    }

    private int textBaseWidth() {
        return Math.max(120, Math.min(280, contentWidth / 2));
    }

    private int optionalTextW() {
        return Math.max(80, Math.min(220, contentWidth / 2 - 28));
    }

    private EndfieldConfigRows.Rect textValueBox(int rowY) {
        int w = textBaseWidth();
        return new EndfieldConfigRows.Rect(controlRight() - w, rowY + FIELD_TOP, w, FIELD_H);
    }

    private void paintPalette(VDrawContext ctx, EfCanvas.Palette p, int mouseX, int mouseY) {
        if (!(palettePanel.target() instanceof WrapperConfigRef<?> target)) {
            return;
        }
        if (!visibleRefs().contains(target)) {
            palettePanel.close();
            return;
        }
        if (palettePanel.paint(ctx, p, winX, winY, winW, winH, ROW_H,
                ValueCodec.colorOf(target.ref().getValue()), mouseX, mouseY)) {
            hovered = null;
            hoveredAction = null;
        }
    }

    private void paintWidgetPos(
            VDrawContext ctx, EfCanvas.Palette p, int y, WrapperConfigRef<?> ref, WidgetPos pos,
            int mouseX, int mouseY) {
        int right = controlRight();
        int modeW = EndfieldConfigRows.paintWidgetPosMode(ctx, p, right, y, pos, mouseX, mouseY, Ef.CUT);
        boolean percent = pos.getType() == 0;
        Vec2 pair = percent ? pos.toPercentage() : pos.toLength();
        String[] names = percent ? new String[] {"X 比例", "Y 比例"} : new String[] {"X 长度", "Y 长度"};
        double[] values = {pair.x(), pair.y()};
        int sliderRight = right - modeW - 6;
        for (int i = 0; i < 2; i++) {
            int rowY = y + i * ROW_H;
            double[] range = bounds(ref, values[i], i);
            paintSlider(ctx, p, rowY, sliderRight, ValueCodec.formatNumber(values[i]), values[i], range[0], range[1],
                    names[i], editor.isOpenFor(numberKey(ref, i)));
        }
    }

    private boolean hitWidgetPos(
            WrapperConfigRef<?> wrapper, WidgetPos pos, int mouseX, int mouseY, int button, int rowY) {
        if (button != 0) {
            return false;
        }
        int right = controlRight();
        if (EndfieldConfigRows.hitWidgetPosMode(wrapper.ref(), pos, right, rowY, mouseX, mouseY)) {
            return true;
        }
        int modeW = EndfieldConfigRows.widgetPosModeWidth(pos);
        int index = Math.max(0, Math.min(1, (mouseY - rowY) / ROW_H));
        Vec2 pair = pos.getType() == 0 ? pos.toPercentage() : pos.toLength();
        double current = index == 0 ? pair.x() : pair.y();
        return hitNumber(wrapper, index, right - modeW - 6, mouseX, button, rowY,
                ValueCodec.formatNumber(current), current);
    }

    /** 这一击是不是落在名单计数块上，命中时打开内嵌名单多选浮层。 */
    private boolean hitEntrySet(
            WrapperConfigRef<?> wrapper, EntrySet<?> set, int mouseX, int mouseY, int button, int rowY) {
        if (!EndfieldConfigRows.hitCountChip(controlRight(), rowY, set.set().size(), mouseX, mouseY, button)) {
            return false;
        }
        listPanel.open(wrapper);
        palettePanel.close();
        return true;
    }

    /**
     * 一条动作行：左边写操作对象，右边写现状，行尾一块可点的动词。
     *
     * <p>整行都能点，所以悬停时和配置行走同一套反馈（浅底 + 左侧当前位置线），
     * 行尾那块只是把「这里能按」画出来——切角 = 可点。
     */
    private void paintAction(VDrawContext ctx, EfCanvas.Palette p, ActionRow row, int mouseX, int mouseY) {
        Action action = row.action;
        int right = contentLeft + contentWidth;
        // 浮层（下拉、名单面板、调色盘）盖在正文之上：鼠标落在它们身上时，底下的行既不该高亮，
        // 也不该把自己的说明框顶出来 —— 那会让人以为浮层里那一条是这一行。
        boolean covered = isCovered();
        boolean hover = !covered
                && mouseY >= row.y
                && mouseY < row.y + row.height
                && mouseX >= contentLeft - 4
                && mouseX <= right + 4;
        if (hover) {
            hoveredAction = action;
            Ef.fill(ctx, contentLeft - 4, row.y, contentWidth + 8, row.height, Ef.mix(p.paper(), p.ink(), 0.04f));
            Ef.fill(ctx, contentLeft - 4, row.y, 3, row.height, p.trace());
        }

        String chip = action.chip() == null ? "" : action.chip();
        int chipW = chip.isEmpty() ? 0 : Ef.textWidth(chip) + 10;
        int chipX = right - chipW;
        int textW = Math.max(40, chipX - 14 - contentLeft);
        Ef.marqueeText(ctx, action.label(), contentLeft, row.y + 5, textW, p.ink());

        String detail = action.detail() == null ? "" : action.detail();
        if (!detail.isEmpty()) {
            int detailW = Math.max(24, textW - Ef.textWidth(action.label()) - 8);
            String shown = Ef.ellipsis(detail, detailW);
            Ef.text(ctx, shown, chipX - 10 - Ef.textWidth(shown), row.y + 5, p.ink2());
        }
        if (!chip.isEmpty()) {
            Ef.cutFill(ctx, chipX, row.y + 3, chipW, 11, hover ? p.ink() : p.chip(), Ef.CUT);
            Ef.text(ctx, chip, chipX + 5, row.y + 5, hover ? p.paper() : p.ink());
        }
        Ef.rule(ctx, contentLeft - 4, row.y + row.height - 1, contentWidth + 8, Ef.alpha(p.rule(), 0.55F));
    }

    /** 说明文字：和原界面同一个约定，取 {@code <键名>.tooltips}。 */
    private List<Component> tooltips(WrapperConfigRef<?> ref) {
        return tooltipCache.computeIfAbsent(
                ref, r -> ChatUtils.parseTooltipsTranslation(r.keyName() + ".tooltips", DUMMY_TOOLTIP));
    }

    private void paintTooltip(VDrawContext ctx, EfCanvas.Palette p, int mouseX, int mouseY) {
        if (favoriteHover && module != null) {
            favoriteHover = false;
            String tip = ModuleFavorites.isFavorite(module) ? "取消收藏" : "收藏此模块";
            Ef.tooltip(ctx, p, List.of(tip), mouseX, mouseY, this.width, this.height);
            return;
        }
        if (rowHover.paintTooltip(ctx, p, mouseX, mouseY, this.width, this.height)) {
            return;
        }
        if (hoveredAction != null) {
            String tip = hoveredAction.tip();
            if (tip != null && !tip.isEmpty()) {
                Ef.tooltip(ctx, p, Ef.wrap(tip, 230), mouseX, mouseY, this.width, this.height);
            }
            return;
        }
        if (hovered == null) {
            return;
        }
        List<String> lines = new ArrayList<>();
        for (Component component : tooltips(hovered)) {
            if (component == null) {
                continue;
            }
            String text = component.getString();
            if (text.isEmpty() || DUMMY_TOOLTIP.equals(text)) {
                continue;
            }
            lines.addAll(Ef.wrap(text, 230));
        }
        if (lines.isEmpty()) {
            return;
        }
        Ef.tooltip(ctx, p, lines, mouseX, mouseY, this.width, this.height);
    }

    /**
     * 一条滑杆：可选短标签、滑轨、数值。滑杆只表示比例，
     * 真实取值由调用方按 [min,max] 映射回来。
     */
    private void paintSlider(
            VDrawContext ctx, EfCanvas.Palette p, int y, int right, String text, double value,
            double min, double max, String name, boolean editing) {
        int sliderW = sliderWidth();
        int sliderX = right - TEXT_W - 8 - sliderW;
        paintPartName(ctx, p, y, sliderX - 12, name);
        EndfieldWidgets.paintSliderTrack(ctx, p, sliderX, y + ROW_H / 2, sliderW, value, min, max);
        if (editing) {
            // 输入框自己画字，这里只给个框：框比字多出 FIELD_PAD，聚焦环压在边框内侧
            EndfieldWidgets.paintFieldFrame(ctx, p, right - TEXT_W, y + FIELD_TOP, TEXT_W, FIELD_H, true, false);
        } else {
            Ef.text(ctx, text, right - Ef.textWidth(text), y + 5, p.ink());
        }
    }

    /** 分量行名：右对齐贴着控件，宽度按可用空间截断，长字段名不会压到行名上。 */
    private void paintPartName(VDrawContext ctx, EfCanvas.Palette p, int y, int rightEdge, String name) {
        // 悬停时行底会提亮一档，次要色压在上面会显得更暗；跟着换成主色，对比度才不掉
        EndfieldWidgets.paintPartName(ctx, p, y, contentLeft, rightEdge, name, hovered != null ? p.ink() : p.ink2());
    }

    private void paintDropdown(VDrawContext ctx, EfCanvas.Palette p, int mouseX, int mouseY) {
        if (dropdown == null) {
            return;
        }
        Object[] options = optionsFor(dropdown, dropPart);
        if (options.length == 0) {
            closeDropdown();
            return;
        }
        List<String> labels = new ArrayList<>(options.length);
        Object current = currentOf(dropdown, dropPart);
        int activeIndex = -1;
        for (int i = 0; i < options.length; i++) {
            labels.add(ValueCodec.enumLabel(options[i]));
            if (options[i] == current) {
                activeIndex = i;
            }
        }
        String truncated = dropdownView.paint(ctx, p, dropdownBounds(options.length), labels, activeIndex, mouseX, mouseY);
        if (truncated != null) {
            rowHover.truncated = truncated;
        }
    }

    private void paintFooter(VDrawContext ctx, EfCanvas.Palette p) {
        String left = visibleRefs().size() + " 项设置";
        String extra = extraStats();
        if (!extra.isEmpty()) {
            left = left + "  │  " + extra;
        }
        EndfieldWidgets.paintFooterBar(ctx, p, winX, winY, winW, winH, FOOT_H, left, hint());
        String mid = module == null || module.getModuleManager() == null ? "" : module.getModuleManager().getName();
        Ef.text(ctx, mid, winX + 8 + Ef.textWidth(left) + 12, winY + winH - FOOT_H + 3, p.ink2());
    }

    private void paintFrame(VDrawContext ctx, EfCanvas.Palette p) {
        EndfieldWidgets.paintWindowFrame(ctx, p, winX, winY, winW, winH);
    }

    // ------------------------------------------------------------------ 交互

    private boolean click(UiWidget self, double mouseX, double mouseY, int button) {
        int mx = (int) mouseX;
        int my = (int) mouseY;
        // 上一次拖动在这里收尾：重新点击就重新判定
        dragRef = null;
        // 落在行内输入框这一格里是去挪光标的，不提交也不收起，让容器继续派给 EditBox
        if (editor.contains(mouseX, mouseY)) {
            return false;
        }
        // 点到别处就是提交/收起当前行内编辑
        editor.close();
        buildRows();

        if (dropdown != null) {
            Object[] options = optionsFor(dropdown, dropPart);
            if (options.length > 0) {
                int index = dropdownView.hitIndex(dropdownBounds(options.length), mx, my, button);
                if (index >= 0) {
                    applyOption(dropdown, dropPart, options[index]);
                }
            }
            closeDropdown();
            return true;
        }

        if (palettePanel.target() instanceof WrapperConfigRef<?> target) {
            if (palettePanel.click(winX, winY, winW, winH, ROW_H, ValueCodec.colorOf(target.ref().getValue()), mx, my, button,
                    rgb -> EndfieldConfigRows.setRefUnchecked(
                            target.ref(), ValueCodec.withRgb(target.ref().getValue(), rgb)))) {
                return true;
            }
            palettePanel.close();
            if (my < winY || my >= winY + barH) {
                return true;
            }
        }

        EndfieldListPanel.ClickOutcome listOutcome = listPanel.click(
                this, listRowY(), ROW_H, winX, winY, winW, winH, controlRight(), mouseX, mouseY, button);
        if (listOutcome == EndfieldListPanel.ClickOutcome.PASS_TO_EDITBOX) {
            return false;
        }
        if (listOutcome == EndfieldListPanel.ClickOutcome.HANDLED) {
            return true;
        }
        if (listOutcome == EndfieldListPanel.ClickOutcome.CLOSED_OUTSIDE) {
            if (my < winY || my >= winY + barH) {
                return true;
            }
        }

        if (my >= winY && my < winY + barH) {
            if (tabKey != null) {
                String hit = tabBar.click(winX, winY, winW, tabKey, light(), mx, my);
                if (EndfieldTabBar.THEME.equals(hit)) {
                    if (settings != null) {
                        settings.light(!settings.light());
                    }
                    return true;
                }
                if (hit != null && !hit.equals(tabKey)) {
                    switchPage(hit);
                    return true;
                }
                return false;
            }
            if (button == 0 && mx >= winX + 6 && mx <= winX + 42) {
                back();
                return true;
            }
            EndfieldConfigRows.Rect starBox = favoriteStarBox();
            if (starBox != null && button == 0 && starBox.contains(mx, my)) {
                ModuleFavorites.toggle(module);
                return true;
            }
            EndfieldConfigRows.Rect stateBox = bindChipBox();
            if (stateBox != null && button == 0 && stateBox.contains(mx, my)) {
                FlagRef bindFlag = module == null ? null : module.getBindFlag();
                if (bindFlag != null) {
                    bindFlag.toggle();
                }
                return true;
            }
            return false;
        }

        if (my < bodyTop() || my > bodyTop() + bodyHeight()) {
            return false;
        }
        if (toolHeight() > 0 && my < bodyTop() + toolHeight()) {
            return clickTool(mx, my, button);
        }
        if (button == 0) {
            for (ActionRow row : actionRows) {
                if (my < row.y || my >= row.y + row.height) {
                    continue;
                }
                if (mx < contentLeft - 4 || mx > contentLeft + contentWidth + 4) {
                    return false;
                }
                row.action.run().run();
                return true;
            }
        }
        for (Row row : rows) {
            if (row.header || row.ref == null || my < row.y || my >= row.y + row.height) {
                continue;
            }
            if (mx < contentLeft - 4 || mx > contentLeft + contentWidth + 4) {
                return false;
            }
            if (row.ref().ref().hasDefaultValue()
                    && EndfieldConfigRows.hitResetButton(contentLeft + contentWidth, row.y, mx, my)
                    && !EndfieldConfigRows.inRefCountChip(row.ref().ref(), controlRight(), row.y, mx, my)) {
                EndfieldConfigRows.setRefUnchecked(row.ref().ref(), row.ref().ref().getDefaultValue());
                return true;
            }
            if (!nativeControl(row.ref())) {
                return false;
            }
            return apply(row.ref(), mx, my, button, row.y);
        }
        return false;
    }

    /** 键位捕获：下一次按键直接写回配置，右键清除由 apply 处理。 */
    private boolean captureKey(UiWidget self, int keyCode, int scanCode, int modifiers) {
        if (keyTarget == null) {
            return false;
        }
        String name = KeyCode.getNameForKey(keyCode);
        if (name != null) {
            EndfieldConfigRows.setRefUnchecked(keyTarget.ref(), new MultiKeyBind(new String[] {name}, false, false));
            keyTarget = null;
        }
        return true;
    }

    private boolean wheel(UiWidget self, double mouseX, double mouseY, double amount) {
        if (dropdown != null) {
            Object[] options = optionsFor(dropdown, dropPart);
            if (options.length > 0 && dropdownView.wheel(dropdownBounds(options.length), mouseX, mouseY, amount)) {
                return true;
            }
            closeDropdown();
        }
        editor.close();
        if (listPanel.wheel(this, listRowY(), ROW_H, winX, winY, winW, winH, controlRight(), mouseX, mouseY, amount)) {
            return true;
        }
        if (mouseY < bodyTop() || mouseY > bodyTop() + bodyHeight()) {
            return false;
        }
        closeDropdown();
        palettePanel.close();
        buildRows();
        scroll.scrollBy(-Math.signum(amount) * 28.0D, maxScroll());
        return true;
    }

    private boolean apply(WrapperConfigRef<?> wrapper, int mouseX, int mouseY, int button, int rowY) {
        Ref<?> ref = wrapper.ref();
        Object raw = ref.getValue();
        int right = controlRight();

        if (ref instanceof FlagRef flag) {
            if (EndfieldConfigRows.hitSwitch(right, mouseX)) {
                flag.set(!flag.get());
                return true;
            }
            return false;
        }
        if (ValueCodec.isNumericRef(ref)) {
            return hitNumber(wrapper, -1, right, mouseX, button, rowY, valueText(ref), ValueCodec.numericOf(raw));
        }
        if (raw instanceof OptionalPrimitive<?> optional) {
            return EndfieldConfigRows.hitOptional(
                    ref, optional, right, rowY, optionalTextW(), mouseX, mouseY, button,
                    innerRight -> hitColorBox(wrapper, innerRight, mouseX, mouseY, button, rowY),
                    (box, seed) -> {
                        editor.open(this, textKey(wrapper), box.x(), box.y(), box.w(), seed, false, 1024,
                                draft -> {
                                    String next = draft.trim();
                                    if (!next.equals(seed)) {
                                        RecordFieldOps.writeOptionalString(ref, next);
                                    }
                                });
                        closeOverlays();
                    },
                    (py, r, partIdx, val, mx, my, btn) -> hitNumber(
                            wrapper, partIdx, r, mx, btn, rowY, ValueCodec.formatNumber(val), val),
                    (py, r, partIdx, enumVal, mx, my, btn) -> {
                        openDropdown(wrapper, partIdx, rowY);
                        return true;
                    });
        }
        if (raw instanceof WrapColor) {
            return hitColorBox(wrapper, right, mouseX, mouseY, button, rowY);
        }
        if (raw instanceof WrapRGBA rgba) {
            return hitRgba(wrapper, rgba, mouseX, mouseY, button, rowY);
        }
        if (raw instanceof EntrySet<?> set) {
            return hitEntrySet(wrapper, set, mouseX, mouseY, button, rowY);
        }
        Object[] parts = RecordFieldOps.recordParts(raw);
        if (parts != null) {
            int index = Math.max(0, Math.min(parts.length - 1, (mouseY - rowY) / ROW_H));
            Object part = parts[index];
            if (part instanceof Number number) {
                double current = number.doubleValue();
                return hitNumber(wrapper, index, right, mouseX, button, rowY, ValueCodec.formatNumber(current), current);
            }
            if (part instanceof Enum<?> && button == 0) {
                openDropdown(wrapper, index, rowY);
                return true;
            }
            return false;
        }
        if (RecordFieldOps.booleanParts(raw) != null) {
            return EndfieldConfigRows.hitBooleanParts(ref, raw, right, rowY, mouseX, mouseY, button);
        }
        if (ref instanceof EnumRef<?> || raw instanceof StringEnum) {
            openDropdown(wrapper, -1, rowY);
            return true;
        }
        if (ref instanceof KeyBindRef bindRef) {
            return switch (EndfieldConfigRows.hitKeyBind(bindRef, right, rowY, mouseX, mouseY, button, false)) {
                case RUN -> true;
                case CLEAR -> {
                    bindRef.setValue(new MultiKeyBind());
                    keyTarget = null;
                    yield true;
                }
                case BIND -> {
                    keyTarget = wrapper;
                    yield true;
                }
                case NONE -> false;
            };
        }
        if (raw instanceof Regex || EndfieldConfigRows.isHolderValue(ref)) {
            return hitText(wrapper, mouseX, mouseY, button, rowY);
        }
        if (raw instanceof StringFormat format) {
            EndfieldConfigRows.StringFormatGeometry geo = EndfieldConfigRows.stringFormatGeometry(
                    contentLeft, right, textBaseWidth(), rowY, format, false);
            return EndfieldConfigRows.hitStringFormat(geo, mouseX, mouseY, button, f -> beginTextEdit(wrapper, f));
        }
        if (EndfieldConfigRows.isCountChipValue(ref)) {
            if (!EndfieldConfigRows.hitCountChip(
                    right, rowY, EndfieldConfigRows.countChipValueOf(ref), mouseX, mouseY, button)) {
                return false;
            }
            EndfieldConfigRows.openHostCollectionEditor(ref, wrapper.keyName(), settings);
            return true;
        }
        if (raw instanceof EntityTypeEntrySet set) {
            if (!EndfieldConfigRows.hitCountChip(right, rowY, set.set().size(), mouseX, mouseY, button)) {
                return false;
            }
            EndfieldConfigRows.openEntityTypeSet(ref, set, settings);
            return true;
        }
        if (raw instanceof WidgetPos pos) {
            return hitWidgetPos(wrapper, pos, mouseX, mouseY, button, rowY);
        }
        if (raw instanceof RegistryRegex<?> || raw instanceof WeakRegistryRegex<?>) {
            return EndfieldConfigRows.hitRegistryRegex(
                    contentLeft, right, textBaseWidth(), 96, rowY, ref, wrapper.keyName(), settings,
                    mouseX, mouseY, button, f -> beginTextEdit(wrapper, f));
        }
        if (raw instanceof ItemStackTemplate template) {
            return EndfieldConfigRows.hitItemTemplate(
                    contentLeft, right, textBaseWidth(), 96, rowY, ref, template,
                    mouseX, mouseY, button, f -> beginTextEdit(wrapper, f));
        }
        if (raw instanceof GuiSetting) {
            if (!EndfieldConfigRows.hitGuiSettingChip(right, rowY, GUI_SETTING_CHIP, mouseX, mouseY, button)) {
                return false;
            }
            EndfieldConfigRows.openGuiSetting(wrapper, settings);
            return true;
        }
        if (raw instanceof LabelVec2 label2) {
            return EndfieldConfigRows.hitLabelVec(
                    right, rowY, TEXT_W, 2, label2.data().x(), label2.data().y(), 0, mouseX, mouseY, button,
                    (idx, slot, cur, text) -> openNumberEditor(wrapper, idx, slot.x(), slot.y(), slot.w(), text));
        }
        if (raw instanceof LabelVec3 label3) {
            return EndfieldConfigRows.hitLabelVec(
                    right, rowY, TEXT_W, 3, label3.data().x(), label3.data().y(), label3.data().z(),
                    mouseX, mouseY, button,
                    (idx, slot, cur, text) -> openNumberEditor(wrapper, idx, slot.x(), slot.y(), slot.w(), text));
        }
        if (ref instanceof StringRef) {
            if (!stringChoicesOf(wrapper).isEmpty()) {
                EndfieldConfigRows.Rect field = textValueBox(rowY);
                if (field.contains(mouseX, mouseY) && EndfieldConfigRows.hitStringChoicesArrow(field, mouseX)) {
                    openDropdown(wrapper, -1, rowY);
                    return true;
                }
            }
            return hitText(wrapper, mouseX, mouseY, button, rowY);
        }
        return true;
    }

    private void closeOverlays() {
        palettePanel.close();
        listPanel.close(this);
        closeDropdown();
    }

    /** 记下这次下拉盖住的是哪一格：普通枚举项 {@code part = -1}，记录分量传它的下标。 */
    private void openDropdown(WrapperConfigRef<?> wrapper, int part, int rowY) {
        dropdown = wrapper;
        dropPart = part;
        dropdownView.reset();
        dropW = Math.min(180, Math.max(120, contentWidth / 3));
        dropX = controlRight() - dropW;
        dropY = rowY + EndfieldConfigRows.partRowOffset(part) * ROW_H + ROW_H;
        listPanel.close(this);
    }

    private void applyOption(WrapperConfigRef<?> wrapper, int part, Object option) {
        if (wrapper.ref().getValue() instanceof StringEnum choice && option instanceof String next) {
            EndfieldConfigRows.setRefUnchecked(wrapper.ref(), new StringEnum(next, choice.values()));
            return;
        }
        if (part == OPTIONAL_PART) {
            RecordFieldOps.writeOptionalOption(wrapper.ref(), option);
        } else if (part >= OPTIONAL_RECORD_BASE) {
            RecordFieldOps.writeOptionalRecordPart(wrapper.ref(), part - OPTIONAL_RECORD_BASE, option);
        } else if (part < 0) {
            EndfieldConfigRows.setRefUnchecked(wrapper.ref(), option);
        } else {
            EndfieldConfigRows.setRefUnchecked(wrapper.ref(), RecordFieldOps.withPart(wrapper.ref().getValue(), part, option));
        }
    }

    /** 数字行的一击：滑轨起拖，数值槽开输入框，右键退一档。 */
    private boolean hitNumber(
            WrapperConfigRef<?> wrapper, int part, int right, int mouseX, int button, int rowY, String text,
            double current) {
        int trackW = sliderWidth();
        int trackX = right - TEXT_W - 8 - trackW;
        if (button == 1) {
            double magnitude = Math.abs(current);
            double step = magnitude >= 10 ? 1 : (magnitude >= 1 ? 0.5 : 0.1);
            applyValue(wrapper, part, current - step);
            return true;
        }
        if (mouseX >= trackX - 3 && mouseX <= trackX + trackW + 3) {
            dragRef = wrapper;
            dragPart = part;
            dragTrackX = trackX;
            dragTrackW = trackW;
            double[] range = bounds(wrapper, current, part);
            dragMin = range[0];
            dragMax = range[1];
            applyRatio(wrapper, part, current, (mouseX - trackX) / (double) trackW);
            return true;
        }
        int slotX = right - TEXT_W;
        int slotY = rowY + EndfieldConfigRows.partRowOffset(part) * ROW_H + FIELD_TOP;
        if (mouseX >= right - TEXT_W - 4 && mouseX <= right) {
            return openNumberEditor(wrapper, part, slotX, slotY, TEXT_W, text);
        }
        return false;
    }

    private boolean openNumberEditor(
            WrapperConfigRef<?> wrapper, int part, int slotX, int slotY, int slotW, String text) {
        closeOverlays();
        editor.open(this, numberKey(wrapper, part), slotX, slotY, slotW, text, true, 16,
                next -> commitNumber(wrapper, part, next));
        return true;
    }

    /** RGB / RGBA / 可选颜色共用色块与 #RRGGBB 编辑命中。 */
    private boolean hitColorBox(
            WrapperConfigRef<?> wrapper, int anchorRight, int mouseX, int mouseY, int button, int rowY) {
        return EndfieldConfigRows.hitColorBox(
                anchorRight, rowY, mouseX, mouseY, button,
                (swatchX, swatchW) -> {
                    palettePanel.open(wrapper, swatchX, swatchW, rowY);
                    listPanel.close(this);
                },
                () -> {
                    closeOverlays();
                    EndfieldWidgets.ColorGeometry box = EndfieldWidgets.colorGeometry(anchorRight);
                    editor.open(this, colorKey(wrapper), box.hexFieldX(), rowY + FIELD_TOP, box.hexFieldW(),
                            ValueCodec.hexOf(ValueCodec.colorOf(wrapper.ref().getValue())), true, 16,
                            text -> EndfieldConfigRows.commitColor(wrapper.ref(), text));
                });
    }

    /** 带透明度颜色行命中：色块/hex 走 {@link #hitColorBox}，最右 A:0..255 槽开不透明度输入。 */
    private boolean hitRgba(
            WrapperConfigRef<?> wrapper, WrapRGBA rgba, int mouseX, int mouseY, int button, int rowY) {
        if (button != 0 || mouseY < rowY + FIELD_TOP || mouseY >= rowY + FIELD_TOP + FIELD_H) {
            return false;
        }
        EndfieldWidgets.RgbaGeometry geo = EndfieldWidgets.rgbaGeometry(controlRight());
        if (mouseX >= geo.alphaFieldX() && mouseX < geo.alphaFieldX() + geo.alphaFieldW()) {
            closeOverlays();
            editor.open(this, alphaKey(wrapper), geo.alphaFieldX(), rowY + FIELD_TOP, geo.alphaFieldW(),
                    Integer.toString(rgba.alpha()), true, 8,
                    text -> EndfieldConfigRows.commitAlpha(wrapper.ref(), text));
            return true;
        }
        return hitColorBox(wrapper, geo.alphaFieldX() - 4, mouseX, mouseY, button, rowY);
    }

    /** 文本行的命中：只有值区那一块接左键，点开交给 {@link FieldEditor} 在 tick 建框。 */
    private boolean hitText(WrapperConfigRef<?> wrapper, int mouseX, int mouseY, int button, int rowY) {
        if (button != 0) {
            return false;
        }
        EndfieldConfigRows.Rect field = textValueBox(rowY);
        return field.contains(mouseX, mouseY) && beginTextEdit(wrapper, field);
    }

    /** 开始就地编辑这一行：文本仅在 Enter 或失焦时 trim 并写回，未修改则不写回（保住超长串）。 */
    private boolean beginTextEdit(WrapperConfigRef<?> wrapper, EndfieldConfigRows.Rect field) {
        String original = ValueCodec.editableTextOf(wrapper.ref().getValue());
        editor.open(this, textKey(wrapper), field.x(), field.y(), field.w(), original, false, 1024, draft -> {
            String next = draft.trim();
            if (!next.equals(original)) {
                ValueCodec.commitText(wrapper.ref(), next);
            }
        });
        closeOverlays();
        return true;
    }

    private void applyRatio(WrapperConfigRef<?> wrapper, int part, double current, double ratio) {
        double[] range = bounds(wrapper, current, part);
        applyRange(wrapper, part, range[0], range[1], ratio);
    }

    private void applyRange(WrapperConfigRef<?> wrapper, int part, double min, double max, double ratio) {
        double clamped = Math.max(0, Math.min(1, ratio));
        applyValue(wrapper, part, min + clamped * (max - min));
    }

    private void applyValue(WrapperConfigRef<?> wrapper, int part, double next) {
        Ref<?> ref = wrapper.ref();
        if (part == OPTIONAL_PART) {
            RecordFieldOps.writeOptionalNumber(ref, next);
            return;
        }
        if (part >= OPTIONAL_RECORD_BASE) {
            RecordFieldOps.writeOptionalRecordNumber(ref, part - OPTIONAL_RECORD_BASE, next);
            return;
        }
        if (part < 0) {
            ValueCodec.setNumeric(ref, next);
            return;
        }
        Object raw = ref.getValue();
        if (raw instanceof WidgetPos pos) {
            EndfieldConfigRows.writeWidgetPos(ref, pos, part, next);
        } else if (raw instanceof LabelVec2 || raw instanceof LabelVec3) {
            EndfieldConfigRows.writeLabelVec(ref, part, next);
        } else {
            EndfieldConfigRows.setRefUnchecked(ref, RecordFieldOps.withNumericPart(raw, part, next));
        }
    }

    /** 拖动中：滑轨矩形按按下时记下的那份算，避免数值变化导致轨道左右跳。 */
    private boolean drag(UiWidget self, double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (dragRef == null) {
            return false;
        }
        // 用按下那一刻的区间，拖动过程中区间不跟着数值变
        applyRange(dragRef, dragPart, dragMin, dragMax, (mouseX - dragTrackX) / (double) dragTrackW);
        return true;
    }

    /** 控件可用的右边界：行尾要给重置按钮留一列。 */
    private int controlRight() {
        return contentLeft + contentWidth - RESET_W;
    }

    private int sliderWidth() {
        return Math.min(56, Math.max(28, contentWidth / 5));
    }

    /** 标签可用宽度：控件区左侧那一段，别让长名字压到滑轨上。 */
    private int labelWidth() {
        return Math.max(40, controlRight() - TEXT_W - 8 - sliderWidth() - 10 - contentLeft);
    }

    /** 切到另一个分类：同一个窗口里换内容，统一经过 {@link GuiStyles}。 */
    private void switchPage(String key) {
        GuiStyles.switchTab(this, key, settings);
    }

    private void back() {
        onClose();
    }

    /** 查找绑定到指定 {@link KeyBindRef} 且具备可执行处理器的宿主热键（仅此类热键显示「运行一次」按钮）。 */
    public static SimpleHotKey findRegisteredHotkey(KeyBindRef ref) {
        return EndfieldConfigRows.findRegisteredHotkey(ref);
    }

    public static boolean hitHotkeyRunButton(int right, int rowY, int mouseX, int mouseY) {
        return EndfieldConfigRows.hitHotkeyRunButton(right, rowY, mouseX, mouseY);
    }

    /** 绘制快捷键右侧的绿色运行三角形按钮，返回鼠标当前是否悬停在按钮上。 */
    public static boolean paintHotkeyRunButton(
            VDrawContext ctx, EfCanvas.Palette p, int right, int rowY, int mouseX, int mouseY) {
        return EndfieldConfigRows.paintHotkeyRunButton(ctx, p, right, rowY, mouseX, mouseY);
    }

    /** 对齐宿主 KeyBindConfigurateWidget#runHotkey：暂清当前界面模拟游戏内按下一次热键。 */
    public static void runHotkeyOnce(SimpleHotKey hotKey) {
        EndfieldConfigRows.runHotkeyOnce(hotKey);
    }
}
