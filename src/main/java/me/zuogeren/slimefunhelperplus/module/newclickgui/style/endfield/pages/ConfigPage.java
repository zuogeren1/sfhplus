package me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield.pages;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import me.matl114.gui.GenericScreen;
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
import me.matl114.hacks.utils.config.WrapRGBA;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.ConfigEnum;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.MapRef;
import me.matl114.managers.config.Ref;
import me.matl114.managers.config.StringRef;
import me.matl114.managers.input.KeyCode;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.hostgui.HostEditors;
import me.zuogeren.slimefunhelperplus.hostgui.StringChoicesRegistry;
import me.zuogeren.slimefunhelperplus.module.newclickgui.NewClickGui;
import me.zuogeren.slimefunhelperplus.module.newclickgui.core.RecordFieldOps;
import me.zuogeren.slimefunhelperplus.module.newclickgui.core.ValueCodec;
import me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield.Ef;
import me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield.EfCanvas;
import me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield.EndfieldColorPalette;
import me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield.EndfieldConfigRows;
import me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield.EndfieldDropdown;
import me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield.EndfieldSearchBox;
import me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield.EndfieldTabBar;
import me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield.EndfieldWidgets;
import me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield.FieldEditor;
import me.zuogeren.slimefunhelperplus.module.newclickgui.ui.GuiStyles;
import me.zuogeren.slimefunhelperplus.module.newclickgui.ui.Settings;
import me.zuogeren.slimefunhelperplus.ui.SmoothScroll;
import me.zuogeren.slimefunhelperplus.ui.UiWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;

/**
 * 「全配置」页：按 {@link Config#getVisiblePaths()} 展示宿主各配置文件的可见条目，
 * 解析不出 {@link Ref} 的路径以只读行展示，保持全量清单完整。
 * 所有可写控件均经由 {@link Ref} 写回，沿用宿主校验器、更新监听与脏标记。
 */
public class ConfigPage extends GenericScreen {
    private static final int BAR_H = 22;

    /** 顶部分类条：切分类在同一屏里完成。 */
    private final EndfieldTabBar tabBar = new EndfieldTabBar();

    private int barH = BAR_H;
    private static final int SEARCH_H = 22;
    private static final int FOOT_H = 14;
    private static final int PAD = 12;
    private static final int HEAD_H = 30;
    private static final int SECTION_H = 22;
    private static final int ROW_H = 18;
    private static final int RAIL_CHIP_H = 15;
    private static final int RAIL_STEP = 19;
    /** 数值行两侧加减键的边长。 */
    private static final int BTN = EndfieldConfigRows.BTN;
    /** 值槽（就地编辑的那一格）的宽度：右沿正好让到减号左边，与 ± 两键不重叠。 */
    private static final int VALUE_W = 56;
    private static final int OPTIONAL_RECORD_BASE = EndfieldConfigRows.OPTIONAL_RECORD_BASE;

    /** GUI 设置入口块上的字。 */
    private static final String GUI_SETTING_CHIP = "详细设置";

    private final Settings settings;

    /** 配置根清单：每份配置文件一项，顺序沿用注册表。 */
    private final List<Config> roots = new ArrayList<>();

    /** 每份配置解析出来的条目：Ref 是活的，值每帧现读，只有路径与 Ref 关系是缓存。 */
    private final Map<Config, List<Item>> itemCache = new IdentityHashMap<>();
    private List<Item> allItemsCache;

    /** 是否选中左侧顶部的 ALL 汇总分组；为 true 时 {@link #selected} 为 null。 */
    private boolean allSelected = true;
    private Config selected;
    private String query = "";
    private final SmoothScroll railScroll = new SmoothScroll();
    private final SmoothScroll itemScroll = new SmoothScroll();

    /** 搜索结果的缓存：拼音转换不便宜，同一个词每帧对全表重算会拖慢界面。 */
    private boolean shownAll;
    private Config shownConfig;
    private String shownQuery = "";
    private List<Item> shownCache;

    /** 原版输入框，只负责收字与画字；框体由 paintSearch 画。 */
    private EditBox searchBox;

    /** 行内编辑：同一时刻只有一格在改，原版输入框由它在 tick 里增删。 */
    private final FieldEditor editor = new FieldEditor();

    /** 打开中的枚举下拉：记的是 key，列表重建后同一条路径仍是同一下拉。 */
    private String dropdownKey;

    /** 下拉盖住的是记录里的第几格；不是记录型时为 -1。 */
    private int dropdownPart = -1;
    private final EndfieldDropdown dropdownView = new EndfieldDropdown();

    /** 打开中的调色盘浮层（WrapColor / WrapRGBA / 可选 TextColor 共用）。 */
    private final EndfieldColorPalette palettePanel = new EndfieldColorPalette();

    /** 行内辅助按钮与截断文本悬停信息（每帧重算，优先于普通项说明）。 */
    private final EndfieldConfigRows.RowHover rowHover = new EndfieldConfigRows.RowHover();

    /** 正在等按键的那一条：记路径，列表重建后仍是同一项。 */
    private String keyTarget;

    private int winX;
    private int winY;
    private int winW;
    private int winH;

    /** 左侧配置根那一列的宽度。 */
    private int railW;

    /** 这一帧布局出来的行，绘制与命中共用；坐标为屏幕绝对坐标。 */
    private final List<Line> lines = new ArrayList<>();

    /** 内容总高，用来算滚动范围。 */
    private int listHeight;

    /** 这一帧鼠标停在哪一条设置上，悬停说明框用。 */
    private Item hovered;

    /** 一条可见路径：{@code ref} 可能为 null（路径解析不出 Ref，只能只读展示）。 */
    private record Item(Config owner, String path, String section, Ref<?> ref) {
        String uniqueKey() {
            return (owner == null ? "" : owner.getConfigName() + ":") + path;
        }
    }

    /** 分节标题行（item 为 null）或一条设置行。 */
    private record Line(int y, int height, Config owner, String section, Item item) {}

    public ConfigPage(Settings settings) {
        super(Component.empty(), 0, 0);
        this.settings = settings;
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

    // ------------------------------------------------------------------ 生命周期

    @Override
    protected void init0() {
        super.init0();
        this.x = 0;
        this.y = 0;
        this.railScroll.reset();
        this.itemScroll.reset();
        // 行要按新尺寸重排：贴行的输入框与下拉都按旧坐标算，先收起来（文本顺手提交）
        editor.close();
        closeDropdown();
        palettePanel.close();
        this.roots.clear();
        this.itemCache.clear();
        this.allItemsCache = null;
        this.shownCache = null;
        for (Config config : Config.REGISTRY.stream().toList()) {
            if (config != null) {
                roots.add(config);
            }
        }
        // 配置可能被插件晚一步注册，选中的根失效时回到 ALL 分组
        if (roots.isEmpty()) {
            allSelected = false;
            selected = null;
        } else if (!allSelected && (selected == null || !roots.contains(selected))) {
            allSelected = true;
            selected = null;
        }
    }

    @Override
    protected void refreshWidgets() {
        super.refreshWidgets();
        winW = Math.min(this.width - 8, Math.max(320, Math.round(this.width * 0.78F)));
        winH = Math.min(this.height - 8, Math.max(220, Math.round(this.height * 0.80F)));
        winX = (this.width - winW) / 2;
        winY = (this.height - winH) / 2;
        barH = tabBar.measure(winW, light());
        railW = Math.max(96, Math.min(160, winW / 4));

        UiWidget.of(0, 0, this.width, this.height, this::paint)
                .click(this::click)
                .scroll(this::wheel)
                .keys(this::captureKey)
                .addTo(this);

        // 搜索框交给原版 EditBox：输入法、退格、粘贴都由 MC 自己处理
        int boxX = winX + 8;
        int boxY = searchTop() + 4;
        EditBox box = HostControls.editBox(
                EndfieldSearchBox.editX(boxX),
                EndfieldSearchBox.editY(boxY, EndfieldSearchBox.DEFAULT_H),
                EndfieldSearchBox.editWidth(searchWidth()),
                48,
                "搜索配置项");
        HostControls.setValueQuietly(box, query, text -> {
            query = text;
            itemScroll.reset();
        });
        this.searchBox = box;
        this.addRenderableWidget(box);
    }

    /**
     * 输入框是原版控件，增删不能发生在点击与渲染的遍历里，
     * 所以统一放在这个每 tick 调一次的位置。
     */
    @Override
    public void tick() {
        super.tick();
        editor.tick();
    }

    // ------------------------------------------------------------------ 几何

    private int searchTop() {
        return winY + barH;
    }

    private int bodyTop() {
        return searchTop() + SEARCH_H;
    }

    private int bodyBottom() {
        return winY + winH - FOOT_H;
    }

    private int bodyHeight() {
        return Math.max(1, bodyBottom() - bodyTop());
    }

    private int railRowsTop() {
        return bodyTop() + 34;
    }

    private int itemsX() {
        return winX + railW + PAD;
    }

    private int itemsRight() {
        return winX + winW - PAD;
    }

    private int itemsWidth() {
        return Math.max(40, itemsRight() - itemsX());
    }

    /** 设置列表的起点：标题块在它上面。 */
    private int listTop() {
        return bodyTop() + 6 + HEAD_H;
    }

    private int listViewH() {
        return Math.max(1, bodyBottom() - listTop());
    }

    private int searchWidth() {
        return Math.min(240, Math.max(120, winW / 3));
    }

    // ------------------------------------------------------------------ 数据

    /** 一份配置的可见设置项：按 {@code getVisiblePaths()} 的顺序，路径与 Ref 解析一次就缓存。 */
    private List<Item> itemsOf(Config config) {
        if (config == null) {
            return List.of();
        }
        List<Item> cached = itemCache.get(config);
        if (cached != null) {
            return cached;
        }
        List<Item> out = new ArrayList<>();
        for (String path : config.getVisiblePaths()) {
            if (path == null || path.isBlank()) {
                continue;
            }
            String[] cut = Config.cutToPath(path);
            if (cut.length == 0 || cut[cut.length - 1].isBlank()) {
                continue;
            }
            Ref<?> ref = config.get(cut);
            // 分组节点（MapRef）自身不是一条可编辑的设置，它的子项各自在可见路径里
            if (ref instanceof MapRef) {
                continue;
            }
            String section = cut.length > 1 ? String.join(".", Arrays.copyOf(cut, cut.length - 1)) : "";
            out.add(new Item(config, path, section, ref));
        }
        itemCache.put(config, out);
        return out;
    }

    private List<Item> allRootItems() {
        if (allItemsCache != null) {
            return allItemsCache;
        }
        List<Item> out = new ArrayList<>();
        for (Config config : roots) {
            out.addAll(itemsOf(config));
        }
        allItemsCache = out;
        return out;
    }

    private List<Item> all() {
        return allSelected ? allRootItems() : itemsOf(selected);
    }

    /**
     * 按配置文件与搜索词过滤并缓存设置清单（中文名经 {@code FilterService#nameMatch} 支持拼音检索），
     * 仅在切换配置文件或搜索词变化时重算。
     */
    private List<Item> shown() {
        List<Item> items = all();
        String q = query.trim();
        if (q.isEmpty()) {
            return items;
        }
        if (shownCache != null && shownAll == allSelected && shownConfig == selected && shownQuery.equals(q)) {
            return shownCache;
        }
        String needle = q.toLowerCase(Locale.ROOT);
        List<Item> out = new ArrayList<>();
        for (Item item : items) {
            if (item.path().toLowerCase(Locale.ROOT).contains(needle)
                    || HostControls.nameMatch(labelOf(item), needle)
                    || (allSelected && HostControls.nameMatch(rootName(item.owner()), needle))) {
                out.add(item);
            }
        }
        shownAll = allSelected;
        shownConfig = selected;
        shownQuery = q;
        shownCache = out;
        return out;
    }

    private static int sectionsOf(List<Item> items) {
        Set<String> seen = new LinkedHashSet<>();
        for (Item item : items) {
            String prefix = item.owner() == null ? "" : item.owner().getConfigName();
            seen.add(prefix + "\u0000" + item.section());
        }
        return seen.size();
    }

    private static String labelOf(Item item) {
        if (item.ref() == null) {
            // 解析不出 Ref 的路径连翻译都没有意义，直接报路径
            return item.path();
        }
        return Component.translatableWithFallback(item.path(), leaf(item.path())).getString();
    }

    private static String sectionTitle(String section) {
        return ValueCodec.sectionTitle(section);
    }

    private static String rootName(Config config) {
        if (config == null) {
            return "—";
        }
        String name = config.getConfigName();
        String key = config.getTranslationKey();
        return Component.translatableWithFallback(key == null ? name : key, name).getString();
    }

    /** 配置根的拉丁标识：注册表里的路径，没有注册就退回配置名。 */
    private static String codeOf(Config config) {
        if (config == null) {
            return "";
        }
        if (config.getRegistryKey() != null) {
            return config
                    .getRegistryKey()
                    .identifier()
                    .getPath()
                    .replace('-', ' ')
                    .replace('_', ' ')
                    .toUpperCase(Locale.ROOT);
        }
        return config.getConfigName().toUpperCase(Locale.ROOT);
    }

    private static String leaf(String path) {
        return ValueCodec.leaf(path);
    }

    // ------------------------------------------------------------------ 值

    private static boolean writable(Ref<?> ref) {
        return EndfieldConfigRows.isEditableValue(ref);
    }

    /** 按 Ref 找回它的配置路径：计数块的编辑屏要用它当键名。 */
    private String itemPath(Ref<?> ref) {
        for (Line line : lines) {
            if (line.item() != null && line.item().ref() == ref) {
                return line.item().path();
            }
        }
        return "";
    }

    private static Object optionalInner(Ref<?> ref) {
        return RecordFieldOps.optionalPresentInner(ref.getValue());
    }

    private static void nudge(Ref<?> ref, double delta) {
        ValueCodec.setNumeric(ref, ValueCodec.numericOf(ref.getValue()) + delta);
    }

    private static void commitNumber(Ref<?> ref, String text) {
        Double value = ValueCodec.tryParseNumber(text);
        if (value != null) {
            ValueCodec.setNumeric(ref, value);
        }
    }

    /** 枚举取值可能没注册完成，读不到就画一个占位，别让整页因为一格坏掉。 */
    private static String enumText(Ref<?> ref) {
        try {
            Object value = ref.getValue();
            if (value instanceof StringEnum choice) {
                return choice.value();
            }
            return value == null ? "—" : ValueCodec.enumLabel(value);
        } catch (Throwable e) {
            return "—";
        }
    }

    /**
     * 枚举的候选：取当前取值的 {@link ConfigEnum#getMap()}，也就是它的声明顺序。
     * 类型还没注册完成时取 map 会抛，这里兜住并退回空表（芯片保持只读）。
     */
    private static List<ConfigEnum> enumOptions(Ref<?> ref) {
        return enumOptions(ref, -1);
    }

    /**
     * 枚举的候选：{@code part} 为记录分量下标，{@code -1} 表示整值。
     *
     * <p>记录里的枚举（{@code PredictArgument} 的 {@code mode}）要取那一格自己的枚举类，
     * 拿整条记录去问 {@code getMap()} 只会得到空表——表现就是「点了没反应」。
     */
    private static List<ConfigEnum> enumOptions(Ref<?> ref, int part) {
        try {
            Object value = ref.getValue();
            if (value instanceof StringEnum) {
                // 有限字符串候选不是 ConfigEnum：候选走另一条路，见 stringEnumOptions
                return List.of();
            }
            if (part >= OPTIONAL_RECORD_BASE) {
                Object inner = optionalInner(ref);
                Object[] parts = RecordFieldOps.recordParts(inner);
                int index = part - OPTIONAL_RECORD_BASE;
                value = parts != null && index < parts.length ? parts[index] : null;
            } else if (part >= 0) {
                Object[] parts = RecordFieldOps.recordParts(value);
                value = parts != null && part < parts.length ? parts[part] : null;
            } else if (value instanceof OptionalPrimitive<?>) {
                value = optionalInner(ref);
            }
            if (value instanceof ConfigEnum configEnum) {
                Map<String, ConfigEnum> map = configEnum.getMap();
                if (map != null) {
                    return new ArrayList<>(map.values());
                }
            }
        } catch (Throwable e) {
            // 注册未完成：这一次没有可选项
        }
        return List.of();
    }

    /** 有限字符串候选：值就是候选本身，不需要再包一层枚举。 */
    private static List<String> stringEnumOptions(Ref<?> ref) {
        Object value = ref.getValue();
        return value instanceof StringEnum choice ? choice.values() : List.of();
    }

    /** 当前取值：只用来在下拉里标出当前项，取不到就当没有当前项。 */
    private static ConfigEnum currentEnum(Ref<?> ref) {
        return currentEnum(ref, -1);
    }

    /** 当前取值：{@code part} 为记录分量下标，{@code -1} 表示整值。 */
    private static ConfigEnum currentEnum(Ref<?> ref, int part) {
        try {
            Object value = ref.getValue();
            if (part >= OPTIONAL_RECORD_BASE) {
                Object inner = optionalInner(ref);
                Object[] parts = RecordFieldOps.recordParts(inner);
                int index = part - OPTIONAL_RECORD_BASE;
                value = parts != null && index < parts.length ? parts[index] : null;
            } else if (part >= 0) {
                Object[] parts = RecordFieldOps.recordParts(value);
                value = parts != null && part < parts.length ? parts[part] : null;
            } else if (value instanceof OptionalPrimitive<?>) {
                value = optionalInner(ref);
            }
            return value instanceof ConfigEnum configEnum ? configEnum : null;
        } catch (Throwable e) {
            return null;
        }
    }

    /** 下拉里要画的候选文字：依次支持路径字符串候选表、有限字符串候选与枚举。 */
    private static List<String> optionLabels(Item item, int part) {
        Ref<?> ref = item.ref();
        if (part < 0) {
            List<String> pathChoices = StringChoicesRegistry.ofPath(item.path());
            if (!pathChoices.isEmpty()) {
                return pathChoices;
            }
            List<String> strings = stringEnumOptions(ref);
            if (!strings.isEmpty()) {
                return strings;
            }
        }
        List<ConfigEnum> enums = enumOptions(ref, part);
        List<String> out = new ArrayList<>(enums.size());
        for (ConfigEnum option : enums) {
            out.add(ValueCodec.enumLabel(option));
        }
        return out;
    }

    /** 当前项在候选里的标签：只用来标出哪一行是当前值。 */
    private static String currentOptionLabel(Item item, int part) {
        Ref<?> ref = item.ref();
        if (part < 0) {
            List<String> pathChoices = StringChoicesRegistry.ofPath(item.path());
            if (!pathChoices.isEmpty() && ref instanceof StringRef str) {
                return str.get();
            }
            Object value = ref.getValue();
            if (value instanceof StringEnum choice) {
                return choice.value();
            }
        }
        ConfigEnum current = currentEnum(ref, part);
        return current == null ? null : ValueCodec.enumLabel(current);
    }

    /** 写回下拉里选中的那一项：字符串候选、记录分量与普通枚举各走各的写入口。 */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private void selectOption(Item item, int index, int part) {
        Ref<?> ref = item.ref();
        if (part < 0) {
            List<String> pathChoices = StringChoicesRegistry.ofPath(item.path());
            if (!pathChoices.isEmpty() && ref instanceof StringRef str) {
                if (index >= 0 && index < pathChoices.size()) {
                    str.set(pathChoices.get(index));
                }
                return;
            }
            List<String> strings = stringEnumOptions(ref);
            if (!strings.isEmpty()) {
                if (index >= 0 && index < strings.size()) {
                    Object value = ref.getValue();
                    if (value instanceof StringEnum choice) {
                        ((Ref) ref).setValue(new StringEnum(strings.get(index), choice.values()));
                    }
                }
                return;
            }
        }
        List<ConfigEnum> enums = enumOptions(ref, part);
        if (index >= 0 && index < enums.size()) {
            if (part >= OPTIONAL_RECORD_BASE) {
                RecordFieldOps.writeOptionalRecordPart(ref, part - OPTIONAL_RECORD_BASE, enums.get(index));
            } else if (part >= 0) {
                EndfieldConfigRows.setRefUnchecked(ref, RecordFieldOps.withPart(ref.getValue(), part, enums.get(index)));
            } else {
                selectEnum(ref, enums.get(index));
            }
        }
    }

    private void selectEnum(Ref<?> ref, ConfigEnum value) {
        if (ref.getValue() instanceof OptionalPrimitive<?>) {
            RecordFieldOps.writeOptionalOption(ref, value);
            return;
        }
        if (RecordFieldOps.recordParts(ref.getValue()) != null) {
            int part = recordPartOf(ref, dropdownKey);
            if (part >= 0) {
                EndfieldConfigRows.setRefUnchecked(ref, RecordFieldOps.withPart(ref.getValue(), part, value));
            }
            return;
        }
        try {
            EndfieldConfigRows.setRefUnchecked(ref, value);
        } catch (Throwable e) {
            // 类型不符或校验器拒绝：保持原值
        }
    }

    private static String valueText(Ref<?> ref) {
        if (ref == null) {
            return "—";
        }
        try {
            Object value = ref.getValue();
            if (value == null) {
                return "—";
            }
            if (value instanceof Float || value instanceof Double) {
                return ValueCodec.formatNumber(((Number) value).doubleValue());
            }
            if (value instanceof Boolean flag) {
                return flag ? "开" : "关";
            }
            if (value instanceof ConfigEnum) {
                return ValueCodec.enumLabel(value);
            }
            if (value instanceof MultiKeyBind bind) {
                String keys = bind.isEmpty() ? "" : bind.getKeyStr();
                return keys.isEmpty() ? "未绑定" : keys;
            }
            // 文本族取原文：它们的 toString 是类名，摆到行里等于什么都没说
            if (value instanceof Regex regex) {
                return regex.regex();
            }
            if (value instanceof StringFormat format) {
                return format.formatString();
            }
            String text = String.valueOf(value);
            return text.length() > 40 ? text.substring(0, 40) + "..." : text;
        } catch (Throwable e) {
            return "—";
        }
    }

    // ------------------------------------------------------------------ 布局

    private void buildLines() {
        lines.clear();
        List<Item> shown = shown();
        int scrollPx = itemScroll.intValue();
        int y = listTop() - scrollPx;
        Config currentOwner = null;
        String current = null;
        for (Item item : shown) {
            if (item.owner() != currentOwner || !item.section().equals(current)) {
                currentOwner = item.owner();
                current = item.section();
                lines.add(new Line(y, SECTION_H, currentOwner, current, null));
                y += SECTION_H;
            }
            int height = ROW_H * (item.ref() == null ? 1 : RecordFieldOps.rowParts(item.ref().getValue()));
            lines.add(new Line(y, height, currentOwner, current, item));
            y += height;
        }
        listHeight = (y + scrollPx) - listTop();
    }

    private int maxItemScroll() {
        return Math.max(0, listHeight + 8 - listViewH());
    }

    private int railRowCount() {
        return roots.isEmpty() ? 0 : roots.size() + 1;
    }

    private int maxRailScroll() {
        int view = Math.max(1, bodyBottom() - railRowsTop());
        return Math.max(0, railRowCount() * RAIL_STEP + 4 - view);
    }

    /** 控件区的左边界：绘制标签宽度和点击判定共用，两边不会错开。 */
    private int controlLeft(Item item) {
        int right = itemsRight();
        Ref<?> ref = item.ref();
        if (ref instanceof FlagRef) {
            return right - 20;
        }
        if (ValueCodec.isNumericRef(ref)) {
            return right - BTN * 2 - 4 - VALUE_W;
        }
        if (ref instanceof EnumRef<?>) {
            return right - enumWidth(ref);
        }
        if (ref instanceof KeyBindRef bindRef) {
            return right - (Ef.textWidth(ValueCodec.keyBindText(bindRef.get())) + 12);
        }
        Object raw = ref.getValue();
        if (raw instanceof WrapColor) {
            return EndfieldWidgets.colorGeometry(right).chipX();
        }
        if (raw instanceof WrapRGBA) {
            return EndfieldWidgets.rgbaGeometry(right).color().chipX();
        }
        if (raw instanceof OptionalPrimitive<?> opt) {
            if (opt.isPresent() && opt.getValue() instanceof TextColor) {
                return EndfieldWidgets.colorGeometry(right - 28).chipX();
            }
            if (opt.isPresent() && opt.getValue() instanceof CharSequence) {
                return EndfieldConfigRows.optionalTextBox(right - 28, optionalTextW(), 0).x();
            }
            return right - 28 - readOnlyWidth() / 2;
        }
        return right - readOnlyWidth();
    }

    private int enumWidth(Ref<?> ref) {
        return Ef.textWidth(enumText(ref) + "   ▾") + 10;
    }

    private int readOnlyWidth() {
        return Math.min(180, Math.max(40, itemsWidth() / 3));
    }

    private int optionalTextW() {
        return Math.max(60, Math.min(160, readOnlyWidth()));
    }

    private EndfieldConfigRows.Rect valueSlot(Item item, int rowY) {
        Ref<?> ref = item.ref();
        int w = ValueCodec.isNumericRef(ref) ? VALUE_W : readOnlyWidth();
        return new EndfieldConfigRows.Rect(controlLeft(item), rowY + FieldEditor.FIELD_TOP, w, FieldEditor.FIELD_H);
    }

    private boolean inValueSlot(Item item, int rowY, int mx, int my) {
        return valueSlot(item, rowY).contains(mx, my);
    }

    private void closeDropdown() {
        dropdownKey = null;
        dropdownPart = -1;
        dropdownView.reset();
    }

    private EndfieldDropdown.Bounds dropdownRect(Line line, int count) {
        int w = Math.min(itemsWidth(), Math.max(120, enumWidth(line.item().ref())));
        int rowOffset = EndfieldConfigRows.partRowOffset(dropdownPart);
        return EndfieldDropdown.layoutRightAligned(
                itemsRight(), line.y() + rowOffset * ROW_H, ROW_H, w, count,
                winX, winW, winY + 4, winY + winH - 4);
    }

    private boolean isCovered() {
        return dropdownKey != null || palettePanel.isOpen();
    }

    private void shiftLines(int dy) {
        if (dy == 0) {
            return;
        }
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            lines.set(i, new Line(line.y() + dy, line.height(), line.owner(), line.section(), line.item()));
        }
    }

    // ------------------------------------------------------------------ 绘制

    private void paint(UiWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        EfCanvas.Palette p = pal();
        railScroll.update(maxRailScroll(), NewClickGui.animations());
        buildLines();
        int prevItemScroll = itemScroll.intValue();
        itemScroll.update(maxItemScroll(), NewClickGui.animations());
        shiftLines(prevItemScroll - itemScroll.intValue());
        hovered = null;
        rowHover.clear();
        // 输入框默认白字，浅色主题的 panel 底上看不见
        editor.setTextColor(p.ink());

        paintBar(ctx, p, mouseX, mouseY);
        paintSearch(ctx, p);
        paintBody(ctx, p, mouseX, mouseY);
        paintFooter(ctx, p);
        paintFrame(ctx, p);
        // 下拉与调色盘是浮层：越过正文裁剪与页脚，所以画在帧之后；说明框仍盖在它们上面
        paintDropdown(ctx, p, mouseX, mouseY);
        paintPalette(ctx, p, mouseX, mouseY);
        paintTip(ctx, p, mouseX, mouseY);
    }

    private void paintBar(VDrawContext ctx, EfCanvas.Palette p, int mouseX, int mouseY) {
        // 命令栏就是整条分类条：当前分类高亮，点别的分类当场换页
        tabBar.paint(ctx, p, winX, winY, winW, "Config", light(), mouseX, mouseY);
    }

    private void paintSearch(VDrawContext ctx, EfCanvas.Palette p) {
        int y = searchTop();
        Ef.fill(ctx, winX, y, winW, SEARCH_H, p.panel());
        Ef.rule(ctx, winX, y + SEARCH_H - 1, winW, p.rule());

        int boxX = winX + 8;
        int boxW = searchWidth();
        EndfieldSearchBox.paint(ctx, p, boxX, y + 4, boxW, EndfieldSearchBox.DEFAULT_H, p.paper(), searchBox);

        int avail = winX + winW - 8 - (boxX + boxW + 12);
        if (avail > 48) {
            String currentLabel = allSelected ? "ALL" : rootName(selected);
            String right = Ef.ellipsis("当前配置  │  " + currentLabel, avail);
            Ef.text(ctx, right, winX + winW - 8 - Ef.textWidth(right), y + 7, p.ink2());
        }
    }

    private void paintBody(VDrawContext ctx, EfCanvas.Palette p, int mouseX, int mouseY) {
        int top = bodyTop();
        int height = bodyHeight();
        EndfieldWidgets.paintPaperSurface(ctx, p, winX, top, winW, height);
        Ef.fill(ctx, winX + railW - 1, top, 1, height, p.rule());

        ctx.enableScissor(winX, top, winX + winW, top + height);
        try {
            paintRail(ctx, p, mouseX, mouseY);
            paintItems(ctx, p, mouseX, mouseY);
        } finally {
            ctx.disableScissor();
        }

        Ef.scrollbar(
                ctx, winX + winW - 4, top + 2, height - 6, itemScroll.intValue(), listHeight, listViewH(), p.rule(), p.ink2());
    }

    private void paintRail(VDrawContext ctx, EfCanvas.Palette p, int mouseX, int mouseY) {
        int x = winX;
        int chipX = x + 8;
        int chipW = Math.max(40, railW - 16);
        int y = railRowsTop() - railScroll.intValue();
        if (!roots.isEmpty()) {
            paintRailChip(ctx, p, chipX, y, chipW, "ALL", allRootItems().size(), allSelected, mouseX, mouseY);
            y += RAIL_STEP;
        }
        for (Config config : roots) {
            paintRailChip(
                    ctx, p, chipX, y, chipW, rootName(config), itemsOf(config).size(),
                    !allSelected && config == selected, mouseX, mouseY);
            y += RAIL_STEP;
        }

        // 表头最后画：左列滚动时从它底下穿过去，不用再套一层裁剪
        Ef.fill(ctx, x, bodyTop(), Math.max(1, railW - 1), railRowsTop() - bodyTop(), p.paper());
        Ef.trackedWide(ctx, "// CONFIGS", x + 8, bodyTop() + 6, p.ink2(), 1, p.wide());
        int titleY = bodyTop() + 6 + Ef.lineH() + 2;
        Ef.text(ctx, "配置文件", x + 8, titleY, p.ink());
        String count = roots.size() + " 个";
        Ef.text(ctx, count, x + railW - 8 - Ef.textWidth(count), titleY, p.ink2());
        Ef.rule(ctx, x + 8, bodyTop() + 32, Math.max(1, railW - 16), p.rule());
    }

    private void paintRailChip(
            VDrawContext ctx, EfCanvas.Palette p, int chipX, int y, int chipW,
            String label, int count, boolean current, int mouseX, int mouseY) {
        if (y + RAIL_CHIP_H < bodyTop() || y > bodyBottom()) {
            return;
        }
        boolean hover = !isCovered()
                && mouseX >= chipX && mouseX <= chipX + chipW
                && mouseY >= Math.max(y, railRowsTop()) && mouseY < Math.min(y + RAIL_CHIP_H, bodyBottom());
        int bg = current ? p.signal() : (hover ? Ef.mix(p.chip(), p.ink(), 0.12F) : p.chip());
        int fg = current ? p.onSignal() : p.ink();
        Ef.cutFill(ctx, chipX, y, chipW, RAIL_CHIP_H, bg, p.cutWide());

        String number = String.valueOf(count);
        int numberW = Ef.textWidth(number);
        // 切角会啃掉右下角，右侧数字必须让开切角宽度
        int nameW = Math.max(20, chipW - 10 - numberW - p.cutWide());
        Ef.marqueeText(ctx, label, chipX + 5, y + 3, nameW, fg);
        Ef.text(ctx, number, chipX + chipW - p.cutWide() - 4 - numberW, y + 3, current ? p.onSignal() : p.ink2());
    }

    private void paintItems(VDrawContext ctx, EfCanvas.Palette p, int mouseX, int mouseY) {
        int ix = itemsX();
        int right = itemsRight();

        if (roots.isEmpty() || (!allSelected && selected == null)) {
            Ef.text(ctx, "宿主还没有注册配置文件，这里暂时没有可编辑的设置。", ix, listTop() + 4, p.ink2());
            return;
        }

        for (Line line : lines) {
            if (line.y() + line.height() < bodyTop() || line.y() > bodyBottom()) {
                continue;
            }
            if (line.item() == null) {
                paintSection(ctx, p, line);
            } else {
                paintRow(ctx, p, line, mouseX, mouseY);
            }
        }

        if (lines.isEmpty()) {
            String empty = query.trim().isEmpty()
                    ? "这份配置里还没有可显示的设置。"
                    : "没有匹配「" + query.trim() + "」的配置项，换个词试试。";
            Ef.text(ctx, empty, ix, listTop() + 4, p.ink2());
        }

        // 标题块最后画：设置项滚上来时从它底下穿过去，不用再套一层裁剪
        int top = bodyTop() + 6;
        Ef.fill(ctx, winX + railW, bodyTop(), winW - railW, listTop() - bodyTop(), p.paper());
        String codeHeader = allSelected ? "ALL CONFIGS" : codeOf(selected);
        String titleHeader = allSelected ? "ALL" : rootName(selected);
        Ef.trackedWide(ctx, Ef.ellipsisWide("// " + codeHeader, itemsWidth(), 1, p.wide()), ix, top, p.ink2(), 1, p.wide());
        int titleY = top + Ef.lineH() + 2;
        List<Item> items = all();
        String meta = items.size() + " 项  │  " + sectionsOf(items) + " 组";
        int metaX = right - Ef.textWidth(meta);
        int titleW = Math.max(40, metaX - ix - 10);
        Ef.marqueeText(ctx, titleHeader, ix, titleY, titleW, p.ink());
        Ef.text(ctx, meta, metaX, titleY, p.ink2());
        Ef.rule(ctx, ix, top + HEAD_H - 8, itemsWidth(), p.rule());
    }

    private void paintSection(VDrawContext ctx, EfCanvas.Palette p, Line line) {
        int ix = itemsX();
        String section = line.section();
        String mark = section.isEmpty()
                ? (allSelected && line.owner() != null ? codeOf(line.owner()) : "MAIN")
                : leaf(section).replace('-', ' ').toUpperCase(Locale.ROOT);
        String eyebrow = "// " + mark;
        Ef.trackedWide(ctx, eyebrow, ix, line.y() + 7, p.ink2(), 1, p.wide());
        int titleX = ix + Math.max(72, Ef.trackedWideWidth(eyebrow, 1, p.wide()) + 10);
        int titleW = Math.max(20, itemsWidth() - (titleX - ix));
        String title = allSelected && line.owner() != null
                ? (section.isEmpty()
                        ? rootName(line.owner())
                        : rootName(line.owner()) + " · " + ValueCodec.sectionTitle(section))
                : ValueCodec.sectionTitle(section);
        Ef.marqueeText(ctx, title, titleX, line.y() + 7, titleW, p.ink());
        Ef.rule(ctx, ix, line.y() + SECTION_H - 5, itemsWidth(), p.rule());
    }

    private void paintRow(VDrawContext ctx, EfCanvas.Palette p, Line line, int mouseX, int mouseY) {
        int ix = itemsX();
        int right = itemsRight();
        int y = line.y();
        Item item = line.item();
        Ref<?> ref = item.ref();

        boolean hover = !isCovered()
                && mouseY >= Math.max(y, listTop())
                && mouseY < Math.min(y + line.height(), bodyBottom())
                && mouseX >= ix - 4
                && mouseX <= right + 4;
        if (hover) {
            hovered = item;
            Ef.fill(ctx, ix - 4, y, itemsWidth() + 8, line.height(), Ef.mix(p.paper(), p.ink(), 0.05F));
            Ef.fill(ctx, ix - 4, y, 3, line.height(), p.trace());
        }

        int labelW = Math.max(24, controlLeft(item) - 8 - ix);
        Ef.marqueeText(ctx, labelOf(item), ix, y + 5, labelW, p.ink());
        Ef.rule(ctx, ix - 4, y + line.height() - 1, itemsWidth() + 8, Ef.alpha(p.rule(), 0.55F));

        Object raw = ref.getValue();
        boolean covered = isCovered();
        if (ref instanceof FlagRef flag) {
            EndfieldWidgets.paintSwitch(ctx, p, y, ROW_H, right, flag.get());
        } else if (ValueCodec.isNumericRef(ref)) {
            int minusX = right - BTN * 2 - 4;
            int plusX = right - BTN;
            paintValue(ctx, p, item, y, mouseX, mouseY);
            paintStep(ctx, p, minusX, y, "-", mouseX, mouseY);
            paintStep(ctx, p, plusX, y, "+", mouseX, mouseY);
        } else if (ref instanceof EnumRef<?>) {
            int chipX = right - enumWidth(ref);
            boolean hot = mouseX >= chipX && mouseX <= right && mouseY >= y + 3 && mouseY < y + 15;
            EndfieldConfigRows.paintEnumChip(
                    ctx, p, y, right, enumText(ref), enumKey(item).equals(dropdownKey), hot, p.cut(), false);
        } else if (raw instanceof EntrySet<?> set) {
            EndfieldWidgets.paintCountChip(ctx, p, y, right, set.set().size() + " 项", Ef.CUT, false);
        } else if (EndfieldConfigRows.isHolderValue(ref)) {
            EndfieldConfigRows.paintTextSlot(
                    ctx, p, valueSlot(item, y), editor.isOpenFor(editorKey(item)),
                    ValueCodec.editableTextOf(raw), mouseX, mouseY, covered, rowHover);
        } else if (EndfieldConfigRows.isCountChipValue(ref)) {
            EndfieldWidgets.paintCountChip(
                    ctx, p, y, right, EndfieldConfigRows.countChipValueOf(ref) + " 项", p.cut(), false);
        } else if (RecordFieldOps.booleanParts(raw) != null) {
            EndfieldConfigRows.paintBooleanParts(ctx, p, ix, y, right, raw, p.ink2());
        } else if (RecordFieldOps.recordParts(raw) != null) {
            paintRecord(ctx, p, y, right, ref, mouseX, mouseY);
        } else if (raw instanceof WidgetPos pos) {
            paintWidgetPos(ctx, p, y, right, ref, pos, mouseX, mouseY);
        } else if (raw instanceof GuiSetting) {
            EndfieldConfigRows.paintGuiSettingChip(ctx, p, right, y, GUI_SETTING_CHIP, p.cut());
        } else if (raw instanceof StringEnum choice) {
            EndfieldConfigRows.paintEnumChip(
                    ctx, p, y, right, choice.value(), enumKeyOf(ref).equals(dropdownKey), false, p.cut(), false);
        } else if (raw instanceof EntityTypeEntrySet set) {
            EndfieldWidgets.paintCountChip(ctx, p, y, right, set.set().size() + " 项", p.cut(), false);
        } else if (raw instanceof ItemStackTemplate template) {
            int maxFieldW = Math.max(48, readOnlyWidth() - (EndfieldConfigRows.BTN + 2));
            EndfieldConfigRows.paintItemTemplate(
                    ctx, p, ix, right, maxFieldW, 48, y,
                    template, editor.isOpenFor(editorKey(item)), mouseX, mouseY, rowHover);
        } else if (raw instanceof RegistryRegex<?> || raw instanceof WeakRegistryRegex<?>) {
            int maxFieldW = Math.max(48, readOnlyWidth() - (EndfieldConfigRows.BTN + 2));
            EndfieldConfigRows.paintRegistryRegex(
                    ctx, p, ix, right, maxFieldW, 48, y,
                    ref, editor.isOpenFor(editorKey(item)), mouseX, mouseY, rowHover);
        } else if (raw instanceof StringFormat format) {
            EndfieldConfigRows.StringFormatGeometry geo = EndfieldConfigRows.stringFormatGeometry(
                    ix, right, readOnlyWidth(), y, format, true);
            EndfieldConfigRows.paintStringFormat(
                    ctx, p, geo, format, editor.isOpenFor(editorKey(item)), mouseX, mouseY, rowHover);
        } else if (ref instanceof StringRef && !StringChoicesRegistry.ofPath(item.path()).isEmpty()) {
            EndfieldConfigRows.paintStringChoices(
                    ctx, p, valueSlot(item, y), editor.isOpenFor(editorKey(item)),
                    choicesKey(item).equals(dropdownKey), ((StringRef) ref).get(), mouseX, mouseY, covered, rowHover);
        } else if (raw instanceof LabelVec2 label2) {
            EndfieldConfigRows.paintLabelVec(
                    ctx, p, ix, right, y, VALUE_W, label2.xLabel(), label2.yLabel(), null,
                    label2.data().x(), label2.data().y(), 0,
                    i -> editor.isOpenFor(labelVecKey(ref, i)), mouseX, mouseY);
        } else if (raw instanceof LabelVec3 label3) {
            EndfieldConfigRows.paintLabelVec(
                    ctx, p, ix, right, y, VALUE_W, label3.xLabel(), label3.yLabel(), label3.zLabel(),
                    label3.data().x(), label3.data().y(), label3.data().z(),
                    i -> editor.isOpenFor(labelVecKey(ref, i)), mouseX, mouseY);
        } else if (raw instanceof OptionalPrimitive<?> optional) {
            EndfieldConfigRows.paintOptional(
                    ctx, p, ix, y, right, p.ink2(), p.cut(), optional, optionalTextW(),
                    editor.isOpenFor(editorKey(item)), editor.isOpenFor(editorKey(item)),
                    mouseX, mouseY, covered, rowHover,
                    (py, r, name, partIdx, val) -> {
                        String text = ValueCodec.formatNumber(val);
                        int w = partIdx == EndfieldConfigRows.OPTIONAL_PART
                                ? Math.max(VALUE_W, Ef.textWidth(text) + 12) : VALUE_W;
                        String key = partIdx == EndfieldConfigRows.OPTIONAL_PART
                                ? editorKey(ref, optionalKey(ref)) : recordKey(ref, partIdx);
                        EndfieldConfigRows.Rect slot = new EndfieldConfigRows.Rect(
                                r - w, py + FieldEditor.FIELD_TOP, w, FieldEditor.FIELD_H);
                        EndfieldConfigRows.paintTextSlot(
                                ctx, p, slot, editor.isOpenFor(key), text, mouseX, mouseY, true, null);
                        if (!name.isEmpty()) {
                            EndfieldWidgets.paintPartName(ctx, p, py, ix, r - VALUE_W - 12, name, p.ink2());
                        }
                    },
                    (py, r, name, partIdx, enumVal) -> {
                        String key = partIdx == EndfieldConfigRows.OPTIONAL_PART
                                ? optionalKey(ref) : recordKey(ref, partIdx);
                        EndfieldConfigRows.paintEnumChip(
                                ctx, p, py, r, ValueCodec.enumLabel(enumVal),
                                key.equals(dropdownKey), false, p.cut(), false);
                        if (!name.isEmpty()) {
                            EndfieldWidgets.paintPartName(ctx, p, py, ix, r - VALUE_W - 12, name, p.ink2());
                        }
                    });
        } else if (ref instanceof KeyBindRef bindRef) {
            EndfieldConfigRows.paintKeyBind(
                    ctx, p, y, right, bindRef, keyTarget != null && keyTarget.equals(item.uniqueKey()),
                    false, mouseX, mouseY, rowHover);
        } else if (raw instanceof WrapColor color) {
            EndfieldWidgets.paintColorRow(
                    ctx, p, right, y, ValueCodec.colorOf(color), editor.isOpenFor(editorKey(item)), Ef.CUT);
        } else if (raw instanceof WrapRGBA rgba) {
            EndfieldConfigRows.paintRgba(
                    ctx, p, y, right, rgba,
                    editor.isOpenFor(editorKey(item)), editor.isOpenFor(alphaKey(ref)), mouseX, mouseY, Ef.CUT);
        } else if (EndfieldConfigRows.isTextEditable(ref)) {
            paintValue(ctx, p, item, y, mouseX, mouseY);
        } else {
            String text = Ef.ellipsis(valueText(ref), readOnlyWidth());
            Ef.text(ctx, text, right - Ef.textWidth(text), y + 5, p.ink2());
        }
    }

    private void paintRecord(VDrawContext ctx, EfCanvas.Palette p, int y, int right, Ref<?> ref, int mouseX, int mouseY) {
        Object[] parts = RecordFieldOps.recordParts(ref.getValue());
        if (parts == null) {
            return;
        }
        String[] names = RecordFieldOps.componentNames(ref.getValue());
        for (int i = 0; i < parts.length; i++) {
            int partY = y + i * ROW_H;
            Object part = parts[i];
            if (part instanceof Number number) {
                EndfieldConfigRows.Rect slot = new EndfieldConfigRows.Rect(
                        right - VALUE_W, partY + FieldEditor.FIELD_TOP, VALUE_W, FieldEditor.FIELD_H);
                EndfieldConfigRows.paintTextSlot(
                        ctx, p, slot, editor.isOpenFor(recordKey(ref, i)),
                        ValueCodec.formatNumber(number.doubleValue()), mouseX, mouseY, true, null);
            } else if (part instanceof ConfigEnum configEnum) {
                EndfieldConfigRows.paintEnumChip(
                        ctx, p, partY, right, ValueCodec.enumLabel(configEnum),
                        recordKey(ref, i).equals(dropdownKey), false, p.cut(), false);
            }
            EndfieldWidgets.paintPartName(ctx, p, partY, itemsX(), right - VALUE_W - 12, names[i], p.ink2());
        }
    }

    private void paintWidgetPos(
            VDrawContext ctx, EfCanvas.Palette p, int y, int right, Ref<?> ref, WidgetPos pos,
            int mouseX, int mouseY) {
        int modeW = EndfieldConfigRows.paintWidgetPosMode(ctx, p, right, y, pos, mouseX, mouseY, p.cut());
        boolean percent = pos.getType() == 0;
        Vec2 pair = percent ? pos.toPercentage() : pos.toLength();
        String[] names = percent ? new String[] {"X 比例", "Y 比例"} : new String[] {"X 长度", "Y 长度"};
        double[] values = {pair.x(), pair.y()};
        int sliderRight = right - modeW - 6;
        for (int i = 0; i < 2; i++) {
            int rowY = y + i * ROW_H;
            String text = ValueCodec.formatNumber(values[i]);
            int width = Math.max(VALUE_W, Ef.textWidth(text) + 12);
            EndfieldConfigRows.Rect slot = new EndfieldConfigRows.Rect(
                    sliderRight - width, rowY + FieldEditor.FIELD_TOP, width, FieldEditor.FIELD_H);
            EndfieldWidgets.paintPartName(ctx, p, rowY, itemsX(), slot.x() - 8, names[i], p.ink2());
            EndfieldConfigRows.paintTextSlot(
                    ctx, p, slot, editor.isOpenFor(widgetPosKey(ref, i)), text, mouseX, mouseY, true, null);
        }
    }

    private static String widgetPosKey(Ref<?> ref, int part) {
        return "widgetpos:" + System.identityHashCode(ref) + ":" + part;
    }

    private static String labelVecKey(Ref<?> ref, int part) {
        return "labelvec:" + System.identityHashCode(ref) + ":" + part;
    }

    private static String recordKey(Ref<?> ref, int part) {
        return "record:" + System.identityHashCode(ref) + ":" + part;
    }

    private static int recordPartOf(Ref<?> ref, String key) {
        String prefix = "record:" + System.identityHashCode(ref) + ":";
        if (key == null || !key.startsWith(prefix)) {
            return -1;
        }
        try {
            return Integer.parseInt(key.substring(prefix.length()));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void paintPalette(VDrawContext ctx, EfCanvas.Palette p, int mouseX, int mouseY) {
        if (!(palettePanel.target() instanceof Item target) || target.ref() == null) {
            return;
        }
        if (palettePanel.paint(ctx, p, winX, winY, winW, winH, ROW_H,
                ValueCodec.colorOf(target.ref().getValue()), mouseX, mouseY)) {
            hovered = null;
        }
    }

    private void paintValue(VDrawContext ctx, EfCanvas.Palette p, Item item, int rowY, int mouseX, int mouseY) {
        Ref<?> ref = item.ref();
        String text = EndfieldConfigRows.isTextEditable(ref) ? ValueCodec.editableTextOf(ref.getValue()) : valueText(ref);
        EndfieldConfigRows.paintTextSlot(
                ctx, p, valueSlot(item, rowY), editor.isOpenFor(editorKey(item)),
                text, mouseX, mouseY, true, null);
    }

    private void paintDropdown(VDrawContext ctx, EfCanvas.Palette p, int mouseX, int mouseY) {
        Line line = lineOfKey(dropdownKey);
        if (line == null) {
            closeDropdown();
            return;
        }
        int part = dropdownPartOf(line.item().ref(), dropdownKey);
        List<String> labels = optionLabels(line.item(), part);
        if (labels.isEmpty()) {
            closeDropdown();
            return;
        }
        EndfieldDropdown.Bounds box = dropdownRect(line, labels.size());
        String current = currentOptionLabel(line.item(), part);
        int activeIndex = current == null ? -1 : labels.indexOf(current);
        String truncated = dropdownView.paint(ctx, p, box, labels, activeIndex, mouseX, mouseY);
        if (truncated != null) {
            rowHover.truncated = truncated;
        }
        if (box.contains(mouseX, mouseY)) {
            hovered = null;
        }
    }

    /** 数值行两端的加减键：切角是"能按"的形状标记，悬停时补底色。 */
    private void paintStep(VDrawContext ctx, EfCanvas.Palette p, int x, int y, String glyph, int mouseX, int mouseY) {
        boolean hot = mouseX >= x && mouseX < x + BTN && mouseY >= y + 2 && mouseY < y + 2 + BTN;
        if (hot) {
            Ef.cutFill(ctx, x, y + 2, BTN, BTN, p.chip(), p.cut());
        }
        Ef.cutOutline(ctx, x, y + 2, BTN, BTN, hot ? p.ink() : p.rule(), p.cut());
        Ef.text(ctx, glyph, x + 4, y + 4, hot ? p.ink() : p.ink2());
    }

    private void paintFooter(VDrawContext ctx, EfCanvas.Palette p) {
        String left = roots.size() + " 个配置  │  当前 " + all().size() + " 项设置";
        if (!query.trim().isEmpty()) {
            left = left + "  │  命中 " + shown().size() + " 项";
        }
        EndfieldWidgets.paintFooterBar(ctx, p, winX, winY, winW, winH, FOOT_H, left, "滚轮滚动  │  右键恢复默认");
    }

    private void paintFrame(VDrawContext ctx, EfCanvas.Palette p) {
        EndfieldWidgets.paintWindowFrame(ctx, p, winX, winY, winW, winH);
    }

    /** 悬停说明：按钮说明优先，其次显示完整路径与恢复默认提示。 */
    private void paintTip(VDrawContext ctx, EfCanvas.Palette p, int mouseX, int mouseY) {
        if (rowHover.paintTooltip(ctx, p, mouseX, mouseY, this.width, this.height)) {
            return;
        }
        if (hovered == null) {
            return;
        }
        List<String> tip = new ArrayList<>();
        // 只写给人看的名字：翻译键取不到时才退回路径，内部键不该占一行
        tip.addAll(Ef.wrap(labelOf(hovered), 240));
        if (allSelected && hovered.owner() != null) {
            tip.add("所属配置: " + rootName(hovered.owner()));
        }
        Ref<?> ref = hovered.ref();
        if (ref == null) {
            tip.add("这条路径解析不出配置项，只能看。");
        } else {
            if (!writable(ref)) {
                tip.add("这一类项在这里只能看。");
            }
            if (ref.hasDefaultValue()) {
                tip.add("右键恢复默认值");
            }
        }
        Ef.tooltip(ctx, p, tip, mouseX, mouseY, this.width, this.height);
    }

    // ------------------------------------------------------------------ 交互

    /** 行内编辑的身份：数值与文本各占一份，同一行同一用途的 key 不随帧变化。 */
    private static String editorKey(Item item) {
        return editorKey(item.ref(), item.uniqueKey());
    }

    private static String editorKey(Ref<?> ref, String path) {
        Object val = ref.getValue();
        String kind = val instanceof WrapColor
                        || val instanceof WrapRGBA
                        || (val instanceof OptionalPrimitive<?> opt && opt.getValue() instanceof TextColor)
                ? "color:"
                : (EndfieldConfigRows.isTextEditable(ref) ? "text:" : "num:");
        return kind + path;
    }

    private static String alphaKey(Ref<?> ref) {
        return "alpha:" + System.identityHashCode(ref);
    }

    /** 可选值内层枚举的下拉身份。 */
    private static String optionalKey(Ref<?> ref) {
        return "optional:" + System.identityHashCode(ref);
    }

    /** 枚举下拉的身份：芯片、候选与命中都认这一条路径。 */
    private static String enumKey(Item item) {
        return "enum:" + item.uniqueKey();
    }

    /** 带候选字符串配置的下拉身份。 */
    private static String choicesKey(Item item) {
        return "choices:" + item.uniqueKey();
    }

    /** 有限字符串候选的下拉身份：与枚举分开，两者候选来源不同。 */
    private static String enumKeyOf(Ref<?> ref) {
        return "stringenum:" + System.identityHashCode(ref);
    }

    /**
     * 按键捕获：等按键的那一条把下一次按键写进配置。
     *
     * <p>Esc 取消而不是绑成 Esc——绑一个"取消键"上去，这一项就再也改不回来了。
     */
    private boolean captureKey(UiWidget self, int keyCode, int scanCode, int modifiers) {
        if (keyTarget == null) {
            return false;
        }
        if (keyCode == KeyCode.KEY_ESCAPE) {
            keyTarget = null;
            return true;
        }
        String name = KeyCode.getNameForKey(keyCode);
        if (name != null) {
            Item target = itemOfPath(keyTarget);
            if (target != null && target.ref() instanceof KeyBindRef bindRef) {
                bindRef.set(new MultiKeyBind(new String[] {name}, false, false));
            }
            keyTarget = null;
        }
        return true;
    }

    /** 按路径找回当前列表里的那一项：列表重建后对象会换，唯一键不会。 */
    private Item itemOfPath(String key) {
        for (Line line : lines) {
            if (line.item() != null && line.item().uniqueKey().equals(key)) {
                return line.item();
            }
        }
        return null;
    }

    private boolean click(UiWidget self, double mouseX, double mouseY, int button) {
        int mx = (int) mouseX;
        int my = (int) mouseY;

        // 这一下是给输入框的：容器会把它继续派下去，这里挪走焦点就打不进去了
        if (editor.contains(mouseX, mouseY)) {
            return false;
        }
        // 点到别处：文本这一类要在这里提交，之后再按新的目标处理这一下
        editor.close();
        buildLines();

        if (dropdownKey != null) {
            boolean picked = clickDropdown(mx, my, button);
            closeDropdown();
            if (picked) {
                return true;
            }
            if (my >= winY && my < winY + barH) {
                clickTabBar(mx, my, button);
            }
            return true;
        }
        if (palettePanel.target() instanceof Item target && target.ref() != null) {
            if (palettePanel.click(winX, winY, winW, winH, ROW_H, ValueCodec.colorOf(target.ref().getValue()),
                    mx, my, button, rgb -> writePaletteColor(target.ref(), rgb))) {
                return true;
            }
            palettePanel.close();
            if (my >= winY && my < winY + barH) {
                clickTabBar(mx, my, button);
            }
            return true;
        }
        if (my >= winY && my < winY + barH) {
            return clickTabBar(mx, my, button);
        }
        // 搜索框那一行留给原版输入框，否则点不进焦点
        if (my >= searchTop() && my < bodyTop()) {
            return false;
        }
        if (my < bodyTop() || my >= bodyBottom()) {
            return false;
        }
        if (mx >= winX && mx < winX + railW) {
            return button == 0 && clickRail(mx, my);
        }
        return clickItems(mx, my, button);
    }

    /** 按 key 找回布局里的那一行：被筛掉或滚出可视区的行没有可贴的位置，也就算找不到。 */
    private Line lineOfKey(String key) {
        if (key == null) {
            return null;
        }
        for (Line line : lines) {
            if (line.item() == null || !dropdownKeyMatches(line.item(), key)) {
                continue;
            }
            if (line.y() + line.height() < listTop() || line.y() > bodyBottom()) {
                return null;
            }
            return line;
        }
        return null;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void writePaletteColor(Ref<?> ref, int rgb) {
        ((Ref) ref).setValue(ValueCodec.withRgb(ref.getValue(), rgb));
    }

    private static int dropdownPartOf(Ref<?> ref, String key) {
        int part = recordPartOf(ref, key);
        return part >= 0 ? part : -1;
    }

    /** 这一行的下拉身份是否就是 {@code key}。 */
    private static boolean dropdownKeyMatches(Item item, String key) {
        if (key == null) {
            return false;
        }
        if (key.equals(enumKey(item))
                || key.equals(choicesKey(item))
                || key.equals(enumKeyOf(item.ref()))
                || key.equals(optionalKey(item.ref()))) {
            return true;
        }
        return recordPartOf(item.ref(), key) >= 0;
    }

    private boolean clickDropdown(int mx, int my, int button) {
        Line line = lineOfKey(dropdownKey);
        if (line == null) {
            return false;
        }
        int part = dropdownPartOf(line.item().ref(), dropdownKey);
        List<String> labels = optionLabels(line.item(), part);
        if (labels.isEmpty()) {
            return false;
        }
        int index = dropdownView.hitIndex(dropdownRect(line, labels.size()), mx, my, button);
        if (index < 0) {
            return false;
        }
        selectOption(line.item(), index, part);
        return true;
    }

    /** 分类条：点当前项什么都不做，点别的项当场换页，点右侧切深浅。 */
    private boolean clickTabBar(int mx, int my, int button) {
        if (button != 0) {
            return false;
        }
        String hit = tabBar.click(winX, winY, winW, "Config", light(), mx, my);
        if (EndfieldTabBar.THEME.equals(hit)) {
            if (settings != null) {
                settings.light(!settings.light());
            }
            return true;
        }
        if (hit == null || "Config".equals(hit)) {
            return false;
        }
        GuiStyles.switchTab(this, hit, settings);
        return true;
    }

    private boolean clickRail(int mx, int my) {
        if (my < railRowsTop() || roots.isEmpty()) {
            return false;
        }
        int offset = my - railRowsTop() + railScroll.intValue();
        int index = offset / RAIL_STEP;
        if (index < 0 || index >= railRowCount() || offset % RAIL_STEP >= RAIL_CHIP_H) {
            return false;
        }
        int chipX = winX + 8;
        int chipW = Math.max(40, railW - 16);
        if (mx < chipX || mx > chipX + chipW) {
            return false;
        }
        if (index == 0) {
            if (!allSelected) {
                allSelected = true;
                selected = null;
                keyTarget = null;
                itemScroll.reset();
            }
            return true;
        }
        Config target = roots.get(index - 1);
        if (allSelected || target != selected) {
            allSelected = false;
            selected = target;
            keyTarget = null;
            itemScroll.reset();
        }
        return true;
    }

    private boolean clickItems(int mx, int my, int button) {
        if (my < listTop()) {
            return false;
        }
        for (Line line : lines) {
            if (line.item() == null || my < line.y() || my >= line.y() + line.height()) {
                continue;
            }
            return apply(line.item(), line.y(), mx, my, button);
        }
        return false;
    }

    private void openEditor(Item item, int rowY) {
        Ref<?> ref = item.ref();
        EndfieldConfigRows.Rect slot = valueSlot(item, rowY);
        boolean color = ref.getValue() instanceof WrapColor;
        boolean text = EndfieldConfigRows.isTextEditable(ref);
        String seed = color
                ? ValueCodec.hexOf(ValueCodec.colorOf(ref.getValue()))
                : (text ? ValueCodec.editableTextOf(ref.getValue()) : valueText(ref));
        editor.open(this, editorKey(item), slot.x(), slot.y(), slot.w(), seed, !text, text ? 1024 : 24, value -> {
            if (color) {
                EndfieldConfigRows.commitColor(ref, value);
            } else if (text) {
                ValueCodec.commitText(ref, value);
            } else {
                commitNumber(ref, value);
            }
        });
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private void openEntrySet(Ref<?> ref, EntrySet<?> set) {
        HostEditors.openEntrySet(
                set, next -> ((Ref) ref).setValue(next), NewClickGui.popupFactory(settings), "名单选择屏打开失败");
    }

    private void openTextValueEditor(Item item, int rowY) {
        Ref<?> ref = item.ref();
        EndfieldConfigRows.Rect slot = valueSlot(item, rowY);
        editor.open(this, editorKey(item), slot.x(), slot.y(), slot.w(), ValueCodec.editableTextOf(ref.getValue()), false,
                text -> ValueCodec.commitText(ref, text));
    }

    private boolean applyWidgetPos(Ref<?> ref, WidgetPos pos, int rowY, int mx, int my, int button) {
        if (button != 0) {
            return false;
        }
        int right = itemsRight();
        if (EndfieldConfigRows.hitWidgetPosMode(ref, pos, right, rowY, mx, my)) {
            return true;
        }
        int modeW = EndfieldConfigRows.widgetPosModeWidth(pos);
        int index = Math.max(0, Math.min(1, (my - rowY) / ROW_H));
        Vec2 pair = pos.getType() == 0 ? pos.toPercentage() : pos.toLength();
        double current = index == 0 ? pair.x() : pair.y();
        String text = ValueCodec.formatNumber(current);
        int width = Math.max(VALUE_W, Ef.textWidth(text) + 12);
        int slotX = right - modeW - 6 - width;
        int slotY = rowY + index * ROW_H + FieldEditor.FIELD_TOP;
        if (EndfieldConfigRows.inRect(slotX, slotY, width, FieldEditor.FIELD_H, mx, my)) {
            editor.open(this, widgetPosKey(ref, index), slotX, slotY, width, text, true, value -> {
                Double next = ValueCodec.tryParseNumber(value);
                if (next != null) {
                    EndfieldConfigRows.writeWidgetPos(ref, pos, index, next);
                }
            });
            return true;
        }
        return false;
    }

    private void openRecordEditor(Ref<?> ref, int part, int rowY, double current) {
        editor.open(this, recordKey(ref, part), itemsRight() - VALUE_W,
                rowY + part * ROW_H + FieldEditor.FIELD_TOP, VALUE_W, ValueCodec.formatNumber(current), true, value -> {
                    Double next = ValueCodec.tryParseNumber(value);
                    if (next != null) {
                        EndfieldConfigRows.setRefUnchecked(ref, RecordFieldOps.withNumericPart(ref.getValue(), part, next));
                    }
                });
    }

    private void openOptionalRecordEditor(Ref<?> ref, int subIndex, int rowY, double current) {
        int partIdx = OPTIONAL_RECORD_BASE + subIndex;
        int partY = rowY + (subIndex + 1) * ROW_H;
        editor.open(this, recordKey(ref, partIdx), itemsRight() - VALUE_W,
                partY + FieldEditor.FIELD_TOP, VALUE_W, ValueCodec.formatNumber(current), true, value -> {
                    Double next = ValueCodec.tryParseNumber(value);
                    if (next != null) {
                        RecordFieldOps.writeOptionalRecordNumber(ref, subIndex, next);
                    }
                });
    }

    private void openOptionalEditor(Ref<?> ref, int rowY, int x, int w, double current) {
        editor.open(this, editorKey(ref, optionalKey(ref)), x, rowY + FieldEditor.FIELD_TOP, w,
                ValueCodec.formatNumber(current), true, value -> {
                    Double next = ValueCodec.tryParseNumber(value);
                    if (next != null) {
                        RecordFieldOps.writeOptionalNumber(ref, next);
                    }
                });
    }

    private boolean hitColorBox(Item item, int anchorRight, int mx, int my, int button, int rowY) {
        Ref<?> ref = item.ref();
        return EndfieldConfigRows.hitColorBox(
                anchorRight, rowY, mx, my, button,
                (swatchX, swatchW) -> palettePanel.open(item, swatchX, swatchW, rowY),
                () -> {
                    palettePanel.close();
                    EndfieldWidgets.ColorGeometry box = EndfieldWidgets.colorGeometry(anchorRight);
                    editor.open(this, editorKey(item), box.hexFieldX(), rowY + FieldEditor.FIELD_TOP,
                            box.hexFieldW(), ValueCodec.hexOf(ValueCodec.colorOf(ref.getValue())), true, 16,
                            text -> EndfieldConfigRows.commitColor(ref, text));
                });
    }

    private boolean hitRgba(Item item, WrapRGBA rgba, int right, int mx, int my, int button, int rowY) {
        if (button != 0 || my < rowY + FieldEditor.FIELD_TOP || my >= rowY + FieldEditor.FIELD_TOP + FieldEditor.FIELD_H) {
            return false;
        }
        EndfieldWidgets.RgbaGeometry geo = EndfieldWidgets.rgbaGeometry(right);
        if (mx >= geo.alphaFieldX() && mx < geo.alphaFieldX() + geo.alphaFieldW()) {
            palettePanel.close();
            editor.open(this, alphaKey(item.ref()), geo.alphaFieldX(), rowY + FieldEditor.FIELD_TOP,
                    geo.alphaFieldW(), Integer.toString(rgba.alpha()), true, 8,
                    text -> EndfieldConfigRows.commitAlpha(item.ref(), text));
            return true;
        }
        return hitColorBox(item, geo.alphaFieldX() - 4, mx, my, button, rowY);
    }

    private boolean beginTextEdit(Item item, EndfieldConfigRows.Rect field, String seed) {
        Ref<?> ref = item.ref();
        editor.open(this, editorKey(item), field.x(), field.y(), field.w(), seed, false, 1024,
                text -> ValueCodec.commitText(ref, text));
        return true;
    }

    private boolean apply(Item item, int rowY, int mx, int my, int button) {
        Ref<?> ref = item.ref();
        if (ref == null) {
            return false;
        }
        if (button == 1) {
            if (ref.hasDefaultValue()) {
                ref.resetValue();
                return true;
            }
            return false;
        }
        Object raw = ref.getValue();
        int right = itemsRight();
        if (ref instanceof FlagRef flag) {
            if (EndfieldConfigRows.hitSwitch(right, mx)) {
                flag.toggle();
                return true;
            }
            return false;
        }
        if (ValueCodec.isNumericRef(ref)) {
            boolean band = my >= rowY + 2 && my < rowY + 2 + BTN;
            int minusX = right - BTN * 2 - 4;
            int plusX = right - BTN;
            if (band && mx >= minusX && mx < minusX + BTN) {
                nudge(ref, -ValueCodec.stepOf(ref));
                return true;
            }
            if (band && mx >= plusX && mx < plusX + BTN) {
                nudge(ref, ValueCodec.stepOf(ref));
                return true;
            }
            if (inValueSlot(item, rowY, mx, my)) {
                openEditor(item, rowY);
                return true;
            }
            return false;
        }
        if (ref instanceof EnumRef<?>) {
            int chipX = right - enumWidth(ref);
            if (mx >= chipX && mx <= right && my >= rowY + 3 && my < rowY + 15) {
                dropdownKey = enumKey(item);
                dropdownView.reset();
                return true;
            }
            return false;
        }
        if (EndfieldConfigRows.isHolderValue(ref)) {
            if (button == 0 && inValueSlot(item, rowY, mx, my)) {
                openTextValueEditor(item, rowY);
                return true;
            }
            return false;
        }
        if (EndfieldConfigRows.isCountChipValue(ref)) {
            if (EndfieldConfigRows.hitCountChip(
                    right, rowY, EndfieldConfigRows.countChipValueOf(ref), mx, my, button)) {
                EndfieldConfigRows.openHostCollectionEditor(ref, itemPath(ref), settings);
                return true;
            }
            return false;
        }
        if (RecordFieldOps.booleanParts(raw) != null) {
            return EndfieldConfigRows.hitBooleanParts(ref, raw, right, rowY, mx, my, button);
        }
        if (raw instanceof WidgetPos pos) {
            return applyWidgetPos(ref, pos, rowY, mx, my, button);
        }
        if (raw instanceof GuiSetting) {
            if (EndfieldConfigRows.hitGuiSettingChip(right, rowY, GUI_SETTING_CHIP, mx, my, button)) {
                EndfieldConfigRows.openGuiSetting(ref, settings);
                return true;
            }
            return false;
        }
        if (raw instanceof StringEnum choice) {
            int width = Ef.textWidth(choice.value() + "   ▾") + 10;
            if (button == 0 && mx >= right - width && mx <= right && my >= rowY + 3 && my < rowY + 15) {
                dropdownKey = enumKeyOf(ref);
                dropdownView.reset();
                return true;
            }
            return false;
        }
        if (raw instanceof EntityTypeEntrySet set) {
            if (EndfieldConfigRows.hitCountChip(right, rowY, set.set().size(), mx, my, button)) {
                EndfieldConfigRows.openEntityTypeSet(ref, set, settings);
                return true;
            }
            return false;
        }
        if (raw instanceof ItemStackTemplate template) {
            int maxFieldW = Math.max(48, readOnlyWidth() - (EndfieldConfigRows.BTN + 2));
            return EndfieldConfigRows.hitItemTemplate(
                    itemsX(), right, maxFieldW, 48, rowY, ref, template, mx, my, button,
                    slot -> beginTextEdit(item, slot, template.itemId().toString()));
        }
        if (raw instanceof RegistryRegex<?> || raw instanceof WeakRegistryRegex<?>) {
            int maxFieldW = Math.max(48, readOnlyWidth() - (EndfieldConfigRows.BTN + 2));
            return EndfieldConfigRows.hitRegistryRegex(
                    itemsX(), right, maxFieldW, 48, rowY, ref, item.path(), settings, mx, my, button,
                    slot -> beginTextEdit(item, slot, ValueCodec.editableTextOf(raw)));
        }
        if (raw instanceof StringFormat format) {
            EndfieldConfigRows.StringFormatGeometry geo = EndfieldConfigRows.stringFormatGeometry(
                    itemsX(), right, readOnlyWidth(), rowY, format, true);
            return EndfieldConfigRows.hitStringFormat(
                    geo, mx, my, button, slot -> beginTextEdit(item, slot, format.formatString()));
        }
        if (ref instanceof StringRef && !StringChoicesRegistry.ofPath(item.path()).isEmpty()) {
            EndfieldConfigRows.Rect slot = valueSlot(item, rowY);
            if (button == 0 && slot.contains(mx, my)) {
                if (EndfieldConfigRows.hitStringChoicesArrow(slot, mx)) {
                    dropdownKey = choicesKey(item);
                    dropdownView.reset();
                } else {
                    openEditor(item, rowY);
                }
                return true;
            }
            return false;
        }
        if (raw instanceof LabelVec2 label2) {
            return EndfieldConfigRows.hitLabelVec(
                    right, rowY, VALUE_W, 2, label2.data().x(), label2.data().y(), 0, mx, my, button,
                    (idx, slot, cur, text) -> editor.open(
                            this, labelVecKey(ref, idx), slot.x(), slot.y(), slot.w(), text, true, value -> {
                                Double next = ValueCodec.tryParseNumber(value);
                                if (next != null) {
                                    EndfieldConfigRows.writeLabelVec(ref, idx, next);
                                }
                            }));
        }
        if (raw instanceof LabelVec3 label3) {
            return EndfieldConfigRows.hitLabelVec(
                    right, rowY, VALUE_W, 3, label3.data().x(), label3.data().y(), label3.data().z(), mx, my, button,
                    (idx, slot, cur, text) -> editor.open(
                            this, labelVecKey(ref, idx), slot.x(), slot.y(), slot.w(), text, true, value -> {
                                Double next = ValueCodec.tryParseNumber(value);
                                if (next != null) {
                                    EndfieldConfigRows.writeLabelVec(ref, idx, next);
                                }
                            }));
        }
        Object[] parts = RecordFieldOps.recordParts(raw);
        if (parts != null) {
            int index = Math.max(0, Math.min(parts.length - 1, (my - rowY) / ROW_H));
            Object part = parts[index];
            if (part instanceof Number number) {
                if (button == 0 && mx >= right - VALUE_W && mx <= right && my >= rowY + index * ROW_H + 3
                        && my < rowY + index * ROW_H + 15) {
                    openRecordEditor(ref, index, rowY, number.doubleValue());
                    return true;
                }
                return false;
            }
            if (part instanceof ConfigEnum && button == 0) {
                dropdownKey = recordKey(ref, index);
                dropdownPart = index;
                dropdownView.reset();
                return true;
            }
            return false;
        }
        if (raw instanceof EntrySet<?> set) {
            if (EndfieldConfigRows.hitCountChip(right, rowY, set.set().size(), mx, my, button)) {
                openEntrySet(ref, set);
                return true;
            }
            return false;
        }
        if (raw instanceof OptionalPrimitive<?> optional) {
            return EndfieldConfigRows.hitOptional(
                    ref, optional, right, rowY, optionalTextW(), mx, my, button,
                    innerRight -> hitColorBox(item, innerRight, mx, my, button, rowY),
                    (slot, seed) -> editor.open(this, editorKey(item), slot.x(), slot.y(), slot.w(), seed, false, 1024,
                            draft -> RecordFieldOps.writeOptionalString(ref, draft.trim())),
                    (py, r, partIdx, val, x, y, btn) -> {
                        if (btn != 0) {
                            return false;
                        }
                        if (partIdx == EndfieldConfigRows.OPTIONAL_PART) {
                            String text = ValueCodec.formatNumber(val);
                            int width = Math.max(VALUE_W, Ef.textWidth(text) + 12);
                            if (x >= r - width && x < r && y >= py + 3 && y < py + 15) {
                                openOptionalEditor(ref, py, r - width, width, val);
                                return true;
                            }
                            return false;
                        }
                        if (x >= r - VALUE_W && x <= r && y >= py + 3 && y < py + 15) {
                            openOptionalRecordEditor(ref, partIdx - OPTIONAL_RECORD_BASE, rowY, val);
                            return true;
                        }
                        return false;
                    },
                    (py, r, partIdx, enumVal, x, y, btn) -> {
                        if (partIdx == EndfieldConfigRows.OPTIONAL_PART) {
                            String text = ValueCodec.enumLabel(enumVal) + "   ▾";
                            int width = Ef.textWidth(text) + 10;
                            if (x >= r - width && x <= r && y >= py + 3 && y < py + 15) {
                                dropdownKey = optionalKey(ref);
                                dropdownView.reset();
                                return true;
                            }
                            return false;
                        }
                        dropdownKey = recordKey(ref, partIdx);
                        dropdownPart = partIdx;
                        dropdownView.reset();
                        return true;
                    });
        }
        if (ref instanceof KeyBindRef bindRef) {
            return switch (EndfieldConfigRows.hitKeyBind(bindRef, right, rowY, mx, my, button, true)) {
                case RUN -> true;
                case BIND -> {
                    keyTarget = item.uniqueKey();
                    yield true;
                }
                case CLEAR, NONE -> false;
            };
        }
        if (raw instanceof WrapColor) {
            return hitColorBox(item, right, mx, my, button, rowY);
        }
        if (raw instanceof WrapRGBA rgba) {
            return hitRgba(item, rgba, right, mx, my, button, rowY);
        }
        if (EndfieldConfigRows.isTextEditable(ref)) {
            if (inValueSlot(item, rowY, mx, my)) {
                openEditor(item, rowY);
                return true;
            }
            return false;
        }
        return false;
    }

    private boolean wheel(UiWidget self, double mouseX, double mouseY, double amount) {
        if (dropdownKey != null) {
            Line line = lineOfKey(dropdownKey);
            if (line != null) {
                int part = dropdownPartOf(line.item().ref(), dropdownKey);
                List<String> labels = optionLabels(line.item(), part);
                if (!labels.isEmpty() && dropdownView.wheel(dropdownRect(line, labels.size()), mouseX, mouseY, amount)) {
                    return true;
                }
            }
            closeDropdown();
        }
        int my = (int) mouseY;
        if (my < bodyTop() || my >= bodyBottom()) {
            return false;
        }
        editor.close();
        closeDropdown();
        palettePanel.close();
        buildLines();
        double delta = -Math.signum(amount) * 28.0D;
        if (mouseX >= winX && mouseX < winX + railW) {
            railScroll.scrollBy(delta, maxRailScroll());
        } else {
            itemScroll.scrollBy(delta, maxItemScroll());
        }
        return true;
    }
}