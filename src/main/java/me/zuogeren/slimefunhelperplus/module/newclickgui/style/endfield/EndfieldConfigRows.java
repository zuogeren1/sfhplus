package me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield;

import java.util.function.BiConsumer;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import me.matl114.hacks.api.WrapperConfigRef;
import me.matl114.hacks.utils.config.BoundedPrimitiveFlagMap;
import me.matl114.hacks.utils.config.BoundedPrimitiveMap;
import me.matl114.hacks.utils.config.EntityTypeEntrySet;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.hacks.utils.config.EnumPrimitiveList;
import me.matl114.hacks.utils.config.GuiSetting;
import me.matl114.hacks.utils.config.Holder;
import me.matl114.hacks.utils.config.ItemStackTemplate;
import me.matl114.hacks.utils.config.LabelVec2;
import me.matl114.hacks.utils.config.LabelVec3;
import me.matl114.hacks.utils.config.OptionalPrimitive;
import me.matl114.hacks.utils.config.PrimitiveList;
import me.matl114.hacks.utils.config.PrimitiveMap;
import me.matl114.hacks.utils.config.PrimitivePairList;
import me.matl114.hacks.utils.config.Regex;
import me.matl114.hacks.utils.config.RegexList;
import me.matl114.hacks.utils.config.RegistryRegex;
import me.matl114.hacks.utils.config.StringEnum;
import me.matl114.hacks.utils.config.StringFormat;
import me.matl114.hacks.utils.config.Vec2;
import me.matl114.hacks.utils.config.Vec3;
import me.matl114.hacks.utils.config.WeakHolder;
import me.matl114.hacks.utils.config.WeakRegistryRegex;
import me.matl114.hacks.utils.config.WidgetPos;
import me.matl114.hacks.utils.config.WrapColor;
import me.matl114.hacks.utils.config.WrapEnum;
import me.matl114.hacks.utils.config.WrapRGBA;
import me.matl114.managers.config.ConfigEnum;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.config.ListRef;
import me.matl114.managers.config.Ref;
import me.matl114.managers.config.StringRef;
import me.matl114.managers.input.SimpleHotKey;
import me.matl114.managers.input.SimpleInputManager;
import me.matl114.utils.Debug;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.hostgui.HostEditors;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.zuogeren.slimefunhelperplus.module.newclickgui.NewClickGui;
import me.zuogeren.slimefunhelperplus.module.newclickgui.core.RecordFieldOps;
import me.zuogeren.slimefunhelperplus.module.newclickgui.core.ValueCodec;
import me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield.pages.GuiSettingPage;
import me.zuogeren.slimefunhelperplus.module.newclickgui.ui.Settings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;

/**
 * 配置页共用的复合与特殊行控件绘制、几何计算、命中与写回辅助。
 *
 * <p>收拢 {@link EndfieldModuleConfigScreen} 与 {@code ConfigPage} 共享的
 * Optional、LabelVec、WidgetPos、ItemTemplate、RegistryRegex、StringFormat、StringChoices、
 * KeyBind、Color/Rgba、EntrySet/GuiSetting、计数块、只读槽与行尾重置按钮逻辑。
 */
public final class EndfieldConfigRows {
    public static final int ROW_H = 18;
    public static final int RESET_W = 16;
    public static final int ARROW_W = 14;
    public static final int BTN = 13;
    public static final int RUN_BTN_W = 14;
    public static final int RUN_BTN_H = 12;
    public static final int RUN_BTN_GAP = 3;
    public static final int OPTIONAL_PART = -2;
    public static final int OPTIONAL_RECORD_BASE = 100;
    public static final String EMPTY_TEXT = "空";

    private EndfieldConfigRows() {}

    /** 可点件/值槽矩形。 */
    public record Rect(int x, int y, int w, int h) {
        public boolean contains(int mx, int my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    /** 格式化串行几何：值框让出右侧按钮，绘制与命中共用。 */
    public record StringFormatGeometry(
            int fieldX, int fieldY, int fieldW, int fieldH,
            int argX, int editX, int btnY, int btnW, int btnH) {
        public Rect field() {
            return new Rect(fieldX, fieldY, fieldW, fieldH);
        }
    }

    /** 按键命中结果。 */
    public enum KeyBindHit {
        NONE,
        RUN,
        BIND,
        CLEAR
    }

    /** 一帧内的控件悬停状态收集器，供提示框统一分发。 */
    public static final class RowHover {
        public StringFormat formatArgument;
        public StringFormat editor;
        public boolean itemTemplate;
        public String regexPreview;
        public boolean hotkeyRun;
        public String truncated;

        public void clear() {
            formatArgument = null;
            editor = null;
            itemTemplate = false;
            regexPreview = null;
            hotkeyRun = false;
            truncated = null;
        }

        public boolean paintTooltip(
                VDrawContext ctx, EfCanvas.Palette p, int mouseX, int mouseY, int screenW, int screenH) {
            boolean hk = hotkeyRun;
            StringFormat fmt = formatArgument;
            boolean item = itemTemplate;
            String rx = regexPreview;
            StringFormat ed = editor;
            String trunc = truncated;
            hotkeyRun = false;
            formatArgument = null;
            itemTemplate = false;
            regexPreview = null;
            editor = null;
            truncated = null;
            if (EndfieldWidgets.paintCommonControlTooltip(
                    ctx, p, hk, fmt, item, rx, ed, mouseX, mouseY, screenW, screenH)) {
                return true;
            }
            if (trunc != null) {
                Ef.tooltip(ctx, p, Ef.wrap(trunc, 230), mouseX, mouseY, screenW, screenH);
                return true;
            }
            return false;
        }
    }

    @FunctionalInterface
    public interface TextEditOpener {
        boolean open(Rect field);
    }

    @FunctionalInterface
    public interface SlotEditorOpener {
        void open(int partIndex, Rect slot, double current, String text);
    }

    @FunctionalInterface
    public interface NumberPartPainter {
        void paint(int partY, int right, String name, int partIdx, double value);
    }

    @FunctionalInterface
    public interface EnumPartPainter {
        void paint(int partY, int right, String name, int partIdx, Object enumValue);
    }

    @FunctionalInterface
    public interface NumberPartHit {
        boolean hit(int partY, int right, int partIdx, double value, int mx, int my, int button);
    }

    @FunctionalInterface
    public interface EnumPartHit {
        boolean hit(int partY, int right, int partIdx, Object enumValue, int mx, int my, int button);
    }

    // ------------------------------------------------------------------ 通用几何与类型判断

    public static boolean inRect(int x, int y, int w, int h, int mx, int my) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    public static boolean inRectInclusive(int x, int y, int w, int h, int mx, int my) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    public static int partRowOffset(int part) {
        if (part >= OPTIONAL_RECORD_BASE) {
            return part - OPTIONAL_RECORD_BASE + 1;
        }
        return Math.max(0, part);
    }

    public static boolean hitSwitch(int right, int mouseX) {
        return mouseX >= right - 24 && mouseX <= right;
    }

    public static int resetButtonX(int rowRight) {
        return rowRight - 13;
    }

    public static boolean hitResetButton(int rowRight, int rowY, int mouseX, int mouseY) {
        int resetX = rowRight - 14;
        return mouseX >= resetX && mouseX <= rowRight && mouseY >= rowY && mouseY < rowY + 16;
    }

    public static Rect optionalTextBox(int innerRight, int width, int rowY) {
        return new Rect(innerRight - width, rowY + FieldEditor.FIELD_TOP, width, FieldEditor.FIELD_H);
    }

    public static Rect trailingBtnSlot(int minLeft, int right, int maxFieldW, int rowY, int trailingCount, int minW) {
        int tailW = trailingCount * (BTN + 2);
        int fieldW = Math.max(minW, Math.min(maxFieldW, right - tailW - minLeft));
        return new Rect(right - tailW - fieldW, rowY + FieldEditor.FIELD_TOP, fieldW, FieldEditor.FIELD_H);
    }

    public static StringFormatGeometry stringFormatGeometry(
            int minLeft, int right, int maxFieldW, int rowY, StringFormat format, boolean subtractTail) {
        int gap = 2;
        int cursor = right;
        int editX = -1;
        int argX = -1;
        if (format.colorString()) {
            editX = cursor - BTN;
            cursor = editX - gap;
        }
        if (!format.formattingArgument().isEmpty()) {
            argX = cursor - BTN;
            cursor = argX - gap;
        }
        int tailCount = (editX >= 0 ? 1 : 0) + (argX >= 0 ? 1 : 0);
        int fieldW = subtractTail
                ? Math.max(48, maxFieldW - tailCount * (BTN + gap))
                : maxFieldW;
        int fieldX = Math.max(minLeft, cursor - fieldW);
        return new StringFormatGeometry(
                fieldX, rowY + FieldEditor.FIELD_TOP, fieldW, FieldEditor.FIELD_H,
                argX, editX, rowY + 2, BTN, BTN);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public static void setRefUnchecked(Ref<?> ref, Object value) {
        ((Ref) ref).setValue(value);
    }

    /** 判断配置项是否由终末地配置页专用控件渲染。 */
    public static boolean isEditableValue(Ref<?> ref) {
        Object val = ref.getValue();
        return ref instanceof FlagRef
                || ValueCodec.isNumericRef(ref)
                || ref instanceof EnumRef<?>
                || ref instanceof StringRef
                || ref instanceof KeyBindRef
                || ref instanceof ListRef
                || val instanceof WrapColor
                || val instanceof WrapRGBA
                || val instanceof EntrySet<?>
                || val instanceof OptionalPrimitive<?>
                || val instanceof StringEnum
                || val instanceof StringFormat
                || val instanceof PrimitiveList<?>
                || val instanceof PrimitivePairList<?, ?>
                || val instanceof WidgetPos
                || val instanceof PrimitiveMap<?, ?>
                || val instanceof EnumPrimitiveList<?, ?>
                || val instanceof Holder<?>
                || val instanceof WeakHolder<?>
                || val instanceof ItemStackTemplate
                || val instanceof RegistryRegex<?>
                || val instanceof WeakRegistryRegex<?>
                || val instanceof GuiSetting
                || val instanceof EntityTypeEntrySet
                || val instanceof BoundedPrimitiveFlagMap<?>
                || val instanceof BoundedPrimitiveMap<?, ?>
                || val instanceof LabelVec2
                || val instanceof LabelVec3
                || val instanceof RegexList
                || val instanceof Regex
                || RecordFieldOps.recordParts(val) != null
                || RecordFieldOps.booleanParts(val) != null;
    }

    public static boolean isTextEditable(Ref<?> ref) {
        return ref instanceof StringRef
                || ref.getValue() instanceof Regex
                || ref.getValue() instanceof StringFormat;
    }

    public static boolean isHolderValue(Ref<?> ref) {
        Object val = ref.getValue();
        return val instanceof Holder<?> || val instanceof WeakHolder<?>;
    }

    public static boolean isCountChipValue(Ref<?> ref) {
        Object val = ref.getValue();
        return ref instanceof ListRef
                || val instanceof RegexList
                || val instanceof PrimitiveList<?>
                || val instanceof PrimitivePairList<?, ?>
                || val instanceof PrimitiveMap<?, ?>
                || val instanceof EnumPrimitiveList<?, ?>
                || val instanceof BoundedPrimitiveMap<?, ?>
                || val instanceof BoundedPrimitiveFlagMap<?>;
    }

    public static int countChipValueOf(Ref<?> ref) {
        Object val = ref.getValue();
        if (val instanceof BoundedPrimitiveFlagMap<?> flags) {
            return RecordFieldOps.flagCount(flags);
        }
        return Math.max(0, ValueCodec.listCountOf(ref, val));
    }

    // ------------------------------------------------------------------ 文本槽 / 只读槽 / 计数块 / 枚举芯片

    public static void paintTextSlot(
            VDrawContext ctx, EfCanvas.Palette p, Rect slot, boolean editing,
            String raw, int mouseX, int mouseY, boolean covered, RowHover hover) {
        boolean hot = !editing && slot.contains(mouseX, mouseY);
        EndfieldWidgets.paintValueSlot(ctx, p, slot.x(), slot.y(), slot.w(), slot.h(), editing, hot);
        if (editing) {
            return;
        }
        boolean empty = raw == null || raw.isEmpty();
        String label = empty ? EMPTY_TEXT : raw;
        String shown = Ef.ellipsis(label, slot.w() - FieldEditor.FIELD_PAD * 2);
        Ef.text(ctx, shown, slot.x() + slot.w() - FieldEditor.FIELD_PAD - Ef.textWidth(shown),
                slot.y() + FieldEditor.FIELD_PAD, empty ? p.ink2() : p.ink());
        if (hover != null && !covered && !empty && !shown.equals(label) && hot) {
            hover.truncated = label;
        }
    }

    public static String readOnlyText(Object raw) {
        if (raw == null) {
            return "-";
        }
        if (raw instanceof Number || raw instanceof Boolean || raw instanceof CharSequence) {
            return String.valueOf(raw);
        }
        if (raw instanceof Enum<?> e) {
            return ValueCodec.enumLabel(e);
        }
        String text = String.valueOf(raw);
        return text.length() > 64 ? raw.getClass().getSimpleName() : text;
    }

    public static void paintReadOnly(
            VDrawContext ctx, EfCanvas.Palette p, int y, int right, int maxW,
            Object raw, int mouseX, int mouseY, boolean covered, RowHover hover) {
        String text = readOnlyText(raw);
        String shown = Ef.ellipsis(text, maxW);
        int textW = Ef.textWidth(shown);
        int textX = right - textW;
        Ef.text(ctx, shown, textX, y + 5, p.ink2());
        if (hover != null && !covered && !shown.equals(text) && inRectInclusive(textX, y, textW, ROW_H, mouseX, mouseY)) {
            hover.truncated = text;
        }
    }

    public static String countChipText(int count) {
        return count + " 项   ▾";
    }

    public static int countChipWidth(int count) {
        return Ef.textWidth(countChipText(count)) + 10;
    }

    public static boolean inCountChip(int right, int rowY, int count, int mouseX, int mouseY) {
        int width = countChipWidth(count);
        return inRectInclusive(right - width, rowY + 3, width, 12, mouseX, mouseY);
    }

    public static boolean inRefCountChip(Ref<?> ref, int right, int rowY, int mouseX, int mouseY) {
        Object value = ref.getValue();
        int count;
        if (value instanceof EntrySet<?> set) {
            count = set.set().size();
        } else if (value instanceof EntityTypeEntrySet set) {
            count = set.set().size();
        } else if (value instanceof BoundedPrimitiveFlagMap<?> flags) {
            count = RecordFieldOps.flagCount(flags);
        } else {
            count = ValueCodec.listCountOf(ref, value);
        }
        return count >= 0 && inCountChip(right, rowY, count, mouseX, mouseY);
    }

    public static boolean hitCountChip(int right, int rowY, int count, int mouseX, int mouseY, int button) {
        return button == 0 && inCountChip(right, rowY, count, mouseX, mouseY);
    }

    public static void paintEnumChip(
            VDrawContext ctx, EfCanvas.Palette p, int y, int right,
            String text, boolean open, boolean hover, int cut, boolean invertWhenOpen) {
        String label = text + "   ▾";
        int width = Ef.textWidth(label) + 10;
        int chipX = right - width;
        if (invertWhenOpen) {
            Ef.cutFill(ctx, chipX, y + 3, width, 11, open ? p.ink() : p.chip(), cut);
            Ef.text(ctx, label, chipX + 5, y + 5, open ? p.paper() : p.ink());
        } else {
            int bg = open || hover ? Ef.mix(p.chip(), p.ink(), 0.14F) : p.chip();
            Ef.cutFill(ctx, chipX, y + 3, width, 12, bg, cut);
            Ef.text(ctx, label, chipX + 5, y + 5, p.ink());
        }
    }

    public static void paintPartEnum(
            VDrawContext ctx, EfCanvas.Palette p, int minLeft, int y, int right,
            String name, String text, boolean open, int nameInk, int cut, boolean invertWhenOpen) {
        String label = text + "   ▾";
        int width = Ef.textWidth(label) + 10;
        int chipX = right - width;
        paintEnumChip(ctx, p, y, right, text, open, false, cut, invertWhenOpen);
        EndfieldWidgets.paintPartName(ctx, p, y, minLeft, chipX - 12, name, nameInk);
    }

    // ------------------------------------------------------------------ GUI 设置 / 宿主集合编辑器

    public static Rect guiSettingChip(int right, int rowY, String label) {
        int width = Ef.textWidth(label) + 10;
        return new Rect(right - width, rowY + 3, width, 12);
    }

    public static void paintGuiSettingChip(VDrawContext ctx, EfCanvas.Palette p, int right, int y, String label, int cut) {
        Rect chip = guiSettingChip(right, y, label);
        Ef.cutFill(ctx, chip.x(), chip.y(), chip.w(), chip.h(), p.chip(), cut);
        Ef.text(ctx, label, chip.x() + 5, chip.y() + 2, p.ink());
    }

    public static boolean hitGuiSettingChip(int right, int rowY, String label, int mouseX, int mouseY, int button) {
        Rect chip = guiSettingChip(right, rowY, label);
        return button == 0 && inRectInclusive(chip.x(), chip.y(), chip.w(), chip.h(), mouseX, mouseY);
    }

    @SuppressWarnings("unchecked")
    public static void openGuiSetting(WrapperConfigRef<?> wrapper, Settings settings) {
        try {
            HostScreens.open(new GuiSettingPage((WrapperConfigRef<GuiSetting>) wrapper, settings));
        } catch (Throwable e) {
            Debug.info("[SFH+] GUI 设置页打开失败: " + e);
        }
    }

    @SuppressWarnings("unchecked")
    public static void openGuiSetting(Ref<?> ref, Settings settings) {
        openGuiSetting(new WrapperConfigRef<>((Ref<GuiSetting>) ref, null, new String[] {"gui-setting"}), settings);
    }

    public static void openHostCollectionEditor(Ref<?> ref, String path, Settings settings) {
        Object raw = ref.getValue();
        if (raw instanceof PrimitiveMap<?, ?>
                || raw instanceof PrimitivePairList<?, ?>
                || raw instanceof EnumPrimitiveList<?, ?>
                || raw instanceof BoundedPrimitiveMap<?, ?>) {
            HostEditors.openValueWidgetScreen(ref, path, NewClickGui.popupFactory(settings), "列表或映射编辑器打开失败");
            return;
        }
        HostEditors.openListEditor(ref, path, NewClickGui.popupFactory(settings));
    }

    public static void openEntityTypeSet(Ref<?> ref, EntityTypeEntrySet set, Settings settings) {
        HostEditors.openEntityTypeSet(set, next -> setRefUnchecked(ref, next), NewClickGui.popupFactory(settings));
    }

    // ------------------------------------------------------------------ 带候选字符串 / 物品模板 / 注册表正则 / 格式化串

    public static void paintStringChoices(
            VDrawContext ctx, EfCanvas.Palette p, Rect slot, boolean editing, boolean open,
            String current, int mouseX, int mouseY, boolean covered, RowHover hover) {
        if (editing) {
            EndfieldWidgets.paintFieldFrame(ctx, p, slot.x(), slot.y(), slot.w(), slot.h(), true, false);
            return;
        }
        boolean hot = slot.contains(mouseX, mouseY);
        EndfieldWidgets.paintFieldFrame(ctx, p, slot.x(), slot.y(), slot.w(), slot.h(), open, hot);
        boolean empty = current == null || current.isEmpty();
        String label = empty ? EMPTY_TEXT : current;
        String clipped = Ef.ellipsis(label, slot.w() - FieldEditor.FIELD_PAD * 2 - ARROW_W);
        Ef.text(ctx, clipped, slot.x() + FieldEditor.FIELD_PAD, slot.y() + FieldEditor.FIELD_PAD,
                empty ? p.ink2() : p.ink());
        String arrow = "▾";
        Ef.text(ctx, arrow, slot.x() + slot.w() - ARROW_W + (ARROW_W - Ef.textWidth(arrow)) / 2,
                slot.y() + FieldEditor.FIELD_PAD, open ? p.ink() : p.ink2());
        if (hover != null && !covered && !clipped.equals(label) && hot) {
            hover.truncated = label;
        }
    }

    public static boolean hitStringChoicesArrow(Rect slot, int mouseX) {
        return mouseX >= slot.x() + slot.w() - ARROW_W;
    }

    public static void paintItemTemplate(
            VDrawContext ctx, EfCanvas.Palette p, int minLeft, int right, int maxFieldW, int minW, int y,
            ItemStackTemplate template, boolean editing, int mouseX, int mouseY, RowHover hover) {
        int btnX = right - BTN;
        Rect field = trailingBtnSlot(minLeft, right, maxFieldW, y, 1, minW);
        paintTextSlot(ctx, p, field, editing, template.itemId().toString(), mouseX, mouseY, true, null);
        boolean hot = inRectInclusive(btnX, y + 2, BTN, BTN, mouseX, mouseY);
        if (hot) {
            Ef.cutFill(ctx, btnX, y + 2, BTN, BTN, p.chip(), Ef.CUT);
            if (hover != null) {
                hover.itemTemplate = true;
            }
        }
        Ef.icon(ctx, HostControls.editorIcon(), btnX, y + 2, BTN, hot ? p.ink() : p.ink2());
    }

    public static boolean hitItemTemplate(
            int minLeft, int right, int maxFieldW, int minW, int rowY,
            Ref<?> ref, ItemStackTemplate template, int mouseX, int mouseY, int button, TextEditOpener opener) {
        if (button != 0) {
            return false;
        }
        int btnX = right - BTN;
        if (inRectInclusive(btnX, rowY + 2, BTN, BTN, mouseX, mouseY)) {
            HostEditors.openItemStackEditor(template.itemStack(), edited -> {
                template.setItemStack(edited);
                setRefUnchecked(ref, template);
            });
            return true;
        }
        Rect field = trailingBtnSlot(minLeft, right, maxFieldW, rowY, 1, minW);
        return field.contains(mouseX, mouseY) && opener.open(field);
    }

    public static void paintRegistryRegex(
            VDrawContext ctx, EfCanvas.Palette p, int minLeft, int right, int maxFieldW, int minW, int y,
            Ref<?> ref, boolean editing, int mouseX, int mouseY, RowHover hover) {
        int btnX = right - BTN;
        Rect field = trailingBtnSlot(minLeft, right, maxFieldW, y, 1, minW);
        paintTextSlot(ctx, p, field, editing, ValueCodec.editableTextOf(ref.getValue()), mouseX, mouseY, true, null);
        boolean available = HostEditors.canPreviewRegistryRegex(ref.getValue());
        boolean hot = inRectInclusive(btnX, y + 2, BTN, BTN, mouseX, mouseY);
        if (hot && available) {
            Ef.cutFill(ctx, btnX, y + 2, BTN, BTN, p.chip(), Ef.CUT);
        }
        int fg = available ? (hot ? p.ink() : p.ink2()) : Ef.alpha(p.ink2(), 0.45F);
        Ef.icon(ctx, HostControls.listTagIcon(), btnX, y + 2, BTN, fg);
        if (hot && hover != null) {
            hover.regexPreview = available
                    ? "预览匹配列表：按正则实时筛选注册表条目"
                    : "需先进入世界才能预览该注册表";
        }
    }

    public static boolean hitRegistryRegex(
            int minLeft, int right, int maxFieldW, int minW, int rowY,
            Ref<?> ref, String path, Settings settings, int mouseX, int mouseY, int button, TextEditOpener opener) {
        if (button != 0) {
            return false;
        }
        int btnX = right - BTN;
        if (inRectInclusive(btnX, rowY + 2, BTN, BTN, mouseX, mouseY)) {
            HostEditors.openRegistryRegexPreview(ref, path, NewClickGui.popupFactory(settings));
            return true;
        }
        Rect field = trailingBtnSlot(minLeft, right, maxFieldW, rowY, 1, minW);
        return field.contains(mouseX, mouseY) && opener.open(field);
    }

    public static void paintStringFormat(
            VDrawContext ctx, EfCanvas.Palette p, StringFormatGeometry geo, StringFormat format,
            boolean editing, int mouseX, int mouseY, RowHover hover) {
        paintTextSlot(ctx, p, geo.field(), editing, format.formatString(), mouseX, mouseY, true, null);
        if (geo.argX() >= 0) {
            boolean hot = inRectInclusive(geo.argX(), geo.btnY(), geo.btnW(), geo.btnH(), mouseX, mouseY);
            if (hot) {
                Ef.cutFill(ctx, geo.argX(), geo.btnY(), geo.btnW(), geo.btnH(), p.chip(), Ef.CUT);
                if (hover != null) {
                    hover.formatArgument = format;
                }
            }
            Ef.icon(ctx, HostControls.formattingIcon(), geo.argX(), geo.btnY(), geo.btnW(), hot ? p.ink() : p.ink2());
        }
        if (geo.editX() >= 0) {
            boolean hot = inRectInclusive(geo.editX(), geo.btnY(), geo.btnW(), geo.btnH(), mouseX, mouseY);
            if (hot) {
                Ef.cutFill(ctx, geo.editX(), geo.btnY(), geo.btnW(), geo.btnH(), p.chip(), Ef.CUT);
                if (hover != null) {
                    hover.editor = format;
                }
            }
            Ef.icon(ctx, HostControls.editorIcon(), geo.editX(), geo.btnY(), geo.btnW(), hot ? p.ink() : p.ink2());
        }
    }

    public static boolean hitStringFormat(
            StringFormatGeometry geo, int mouseX, int mouseY, int button, TextEditOpener opener) {
        if (button != 0) {
            return false;
        }
        if (geo.argX() >= 0 && inRectInclusive(geo.argX(), geo.btnY(), geo.btnW(), geo.btnH(), mouseX, mouseY)) {
            return true;
        }
        if (geo.editX() >= 0 && inRectInclusive(geo.editX(), geo.btnY(), geo.btnW(), geo.btnH(), mouseX, mouseY)) {
            HostEditors.openFormattingWiki();
            return true;
        }
        Rect field = geo.field();
        return field.contains(mouseX, mouseY) && opener.open(field);
    }

    // ------------------------------------------------------------------ 快捷键行

    public static SimpleHotKey findRegisteredHotkey(KeyBindRef ref) {
        if (ref == null) {
            return null;
        }
        for (var hk : SimpleInputManager.getInstance().getHotkeys()) {
            if (hk instanceof SimpleHotKey simple
                    && simple.getKeyCodeReference() == ref
                    && simple.getInputHandler() != null) {
                return simple;
            }
        }
        return null;
    }

    public static boolean hitHotkeyRunButton(int right, int rowY, int mouseX, int mouseY) {
        int x = right - RUN_BTN_W;
        int y = rowY + 3;
        return mouseX >= x && mouseX < x + RUN_BTN_W && mouseY >= y && mouseY < y + RUN_BTN_H;
    }

    public static boolean paintHotkeyRunButton(
            VDrawContext ctx, EfCanvas.Palette p, int right, int rowY, int mouseX, int mouseY) {
        int x = right - RUN_BTN_W;
        int y = rowY + 3;
        boolean hover = hitHotkeyRunButton(right, rowY, mouseX, mouseY);
        int green = 0xFF2EC44A;
        if (hover) {
            Ef.cutFill(ctx, x, y, RUN_BTN_W, RUN_BTN_H, Ef.mix(p.paper(), green, 0.24F), Ef.CUT);
            Ef.cutOutline(ctx, x, y, RUN_BTN_W, RUN_BTN_H, green, Ef.CUT);
        } else {
            Ef.cutOutline(ctx, x, y, RUN_BTN_W, RUN_BTN_H, p.rule(), Ef.CUT);
        }
        int triColor = hover ? 0xFF39E357 : green;
        int tx = x + 5;
        Ef.fill(ctx, tx, y + 2, 1, 8, triColor);
        Ef.fill(ctx, tx + 1, y + 3, 1, 6, triColor);
        Ef.fill(ctx, tx + 2, y + 4, 1, 4, triColor);
        Ef.fill(ctx, tx + 3, y + 5, 1, 2, triColor);
        return hover;
    }

    public static void runHotkeyOnce(SimpleHotKey hotKey) {
        if (hotKey == null) {
            return;
        }
        var input = hotKey.getInputHandler();
        if (input == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Screen prev = HostScreens.current(mc);
        HostScreens.close(mc);
        try {
            input.handle(hotKey, SimpleInputManager.getInstance());
        } finally {
            if (HostScreens.current(mc) == null) {
                HostScreens.set(mc, prev);
            }
        }
    }

    public static void paintKeyBind(
            VDrawContext ctx, EfCanvas.Palette p, int y, int right, KeyBindRef ref,
            boolean listening, boolean signalHighlight, int mouseX, int mouseY, RowHover hover) {
        SimpleHotKey registered = findRegisteredHotkey(ref);
        int chipRight = registered != null ? right - RUN_BTN_W - RUN_BTN_GAP : right;
        String text = listening ? "按任意键…" : ValueCodec.keyBindText(ref.get());
        int width = Ef.textWidth(text) + 12;
        int chipX = chipRight - width;
        if (listening) {
            int bg = signalHighlight ? Ef.SIGNAL : p.trace();
            int fg = signalHighlight ? Ef.ON_SIGNAL : p.onTrace();
            Ef.cutFill(ctx, chipX, y + 3, width, 12, bg, Ef.CUT);
            Ef.text(ctx, text, chipX + 6, y + 5, fg);
        } else {
            Ef.cutOutline(ctx, chipX, y + 3, width, 12, p.rule(), Ef.CUT);
            Ef.text(ctx, text, chipX + 6, y + 5, p.ink());
        }
        if (registered != null && paintHotkeyRunButton(ctx, p, right, y, mouseX, mouseY) && hover != null) {
            hover.hotkeyRun = true;
        }
    }

    public static KeyBindHit hitKeyBind(
            KeyBindRef ref, int right, int rowY, int mouseX, int mouseY, int button, boolean chipOnly) {
        SimpleHotKey registered = findRegisteredHotkey(ref);
        if (registered != null && button == 0 && hitHotkeyRunButton(right, rowY, mouseX, mouseY)) {
            runHotkeyOnce(registered);
            return KeyBindHit.RUN;
        }
        if (chipOnly) {
            int chipRight = registered != null ? right - RUN_BTN_W - RUN_BTN_GAP : right;
            int width = Ef.textWidth(ValueCodec.keyBindText(ref.get())) + 12;
            if (!inRectInclusive(chipRight - width, rowY + 3, width, 12, mouseX, mouseY)) {
                return KeyBindHit.NONE;
            }
            return button == 0 ? KeyBindHit.BIND : KeyBindHit.NONE;
        }
        return button == 1 ? KeyBindHit.CLEAR : KeyBindHit.BIND;
    }

    // ------------------------------------------------------------------ 颜色 / RGBA

    public static void commitColor(Ref<?> ref, String text) {
        TextColor nextColor = ValueCodec.tryParseTextColor(text);
        if (nextColor == null) {
            return;
        }
        Object current = ref.getValue();
        if (current instanceof WrapColor) {
            setRefUnchecked(ref, new WrapColor(nextColor));
        } else if (current instanceof WrapRGBA rgba) {
            setRefUnchecked(ref, rgba.withTextColor(nextColor));
        } else if (current instanceof OptionalPrimitive<?> optional && optional.getValue() instanceof TextColor) {
            RecordFieldOps.writeOptionalTextColor(ref, nextColor.getValue());
        }
    }

    public static void commitAlpha(Ref<?> ref, String text) {
        Integer alpha = ValueCodec.tryParseAlpha(text);
        if (alpha != null && ref.getValue() instanceof WrapRGBA rgba) {
            setRefUnchecked(ref, rgba.withAlpha(alpha));
        }
    }

    public static void paintRgba(
            VDrawContext ctx, EfCanvas.Palette p, int y, int right, WrapRGBA rgba,
            boolean editingHex, boolean editingAlpha, int mouseX, int mouseY, int cut) {
        EndfieldWidgets.RgbaGeometry geo = EndfieldWidgets.rgbaGeometry(right);
        boolean hotAlpha = !editingAlpha
                && inRect(geo.alphaFieldX(), y + FieldEditor.FIELD_TOP, geo.alphaFieldW(), FieldEditor.FIELD_H,
                        mouseX, mouseY);
        EndfieldWidgets.paintRgbaRow(
                ctx, p, right, y, ValueCodec.colorOf(rgba), rgba.alpha(), editingHex, editingAlpha, hotAlpha, cut);
    }

    public static boolean hitColorBox(
            int anchorRight, int rowY, int mouseX, int mouseY, int button,
            BiConsumer<Integer, Integer> onOpenPalette, Runnable onOpenHex) {
        if (button != 0 || mouseY < rowY + FieldEditor.FIELD_TOP
                || mouseY >= rowY + FieldEditor.FIELD_TOP + FieldEditor.FIELD_H) {
            return false;
        }
        EndfieldWidgets.ColorGeometry box = EndfieldWidgets.colorGeometry(anchorRight);
        if (mouseX >= box.chipX() && mouseX < box.chipX() + box.swatchHitW()) {
            onOpenPalette.accept(box.swatchX(), box.swatchW());
            return true;
        }
        if (mouseX >= box.hexFieldX() && mouseX < box.hexFieldX() + box.hexFieldW()) {
            onOpenHex.run();
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ 位置 / 标签向量 / 布尔记录

    public static String labelText(String key) {
        if (key == null || key.isEmpty()) {
            return "";
        }
        return Component.translatableWithFallback(key, key).getString();
    }

    public static void paintLabelVec(
            VDrawContext ctx, EfCanvas.Palette p, int minLeft, int right, int y, int minSlotW,
            String xLabel, String yLabel, String zLabel, double x, double y2, double z,
            IntPredicate isEditing, int mouseX, int mouseY) {
        String[] labels = {xLabel, yLabel, zLabel};
        double[] values = {x, y2, z};
        int count = zLabel == null ? 2 : 3;
        for (int i = 0; i < count; i++) {
            int partY = y + i * ROW_H;
            String text = ValueCodec.formatNumber(values[i]);
            int width = Math.max(minSlotW, Ef.textWidth(text) + 12);
            Rect slot = new Rect(right - width, partY + FieldEditor.FIELD_TOP, width, FieldEditor.FIELD_H);
            EndfieldWidgets.paintPartName(ctx, p, partY, minLeft, slot.x() - 8, labelText(labels[i]), p.ink2());
            boolean editing = isEditing.test(i);
            boolean hot = !editing && slot.contains(mouseX, mouseY);
            EndfieldWidgets.paintValueSlot(ctx, p, slot.x(), slot.y(), slot.w(), slot.h(), editing, hot);
            if (!editing) {
                Ef.text(ctx, text, slot.x() + slot.w() - 6 - Ef.textWidth(text), partY + 5, p.ink());
            }
        }
    }

    public static boolean hitLabelVec(
            int right, int rowY, int minSlotW, int count, double x, double y2, double z,
            int mouseX, int mouseY, int button, SlotEditorOpener opener) {
        if (button != 0) {
            return false;
        }
        double[] values = {x, y2, z};
        int index = Math.max(0, Math.min(count - 1, (mouseY - rowY) / ROW_H));
        String text = ValueCodec.formatNumber(values[index]);
        int width = Math.max(minSlotW, Ef.textWidth(text) + 12);
        Rect slot = new Rect(right - width, rowY + index * ROW_H + FieldEditor.FIELD_TOP, width, FieldEditor.FIELD_H);
        if (!slot.contains(mouseX, mouseY)) {
            return false;
        }
        opener.open(index, slot, values[index], text);
        return true;
    }

    public static void writeLabelVec(Ref<?> ref, int part, double next) {
        Object raw = ref.getValue();
        if (raw instanceof LabelVec2 label2) {
            Vec2 data = part == 0
                    ? new Vec2(next, label2.data().y())
                    : new Vec2(label2.data().x(), next);
            setRefUnchecked(ref, label2.withData(data));
        } else if (raw instanceof LabelVec3 label3) {
            Vec3 data = switch (part) {
                case 0 -> new Vec3(next, label3.data().y(), label3.data().z());
                case 1 -> new Vec3(label3.data().x(), next, label3.data().z());
                default -> new Vec3(label3.data().x(), label3.data().y(), next);
            };
            setRefUnchecked(ref, label3.withData(data));
        }
    }

    public static String widgetPosMode(WidgetPos pos) {
        return pos.getType() == 0 ? "百分比" : "绝对";
    }

    public static int widgetPosModeWidth(WidgetPos pos) {
        return Ef.textWidth(widgetPosMode(pos)) + 10;
    }

    public static int paintWidgetPosMode(
            VDrawContext ctx, EfCanvas.Palette p, int right, int y, WidgetPos pos, int mouseX, int mouseY, int cut) {
        String mode = widgetPosMode(pos);
        int modeW = Ef.textWidth(mode) + 10;
        int modeX = right - modeW;
        boolean hot = inRect(modeX, y + 3, modeW, 12, mouseX, mouseY);
        Ef.cutFill(ctx, modeX, y + 3, modeW, 12, hot ? p.ink() : p.chip(), cut);
        Ef.text(ctx, mode, modeX + 5, y + 5, hot ? p.paper() : p.ink());
        return modeW;
    }

    public static boolean hitWidgetPosMode(
            Ref<?> ref, WidgetPos pos, int right, int rowY, int mouseX, int mouseY) {
        int modeW = widgetPosModeWidth(pos);
        if (inRectInclusive(right - modeW, rowY + 3, modeW, 12, mouseX, mouseY)) {
            setRefUnchecked(ref, pos.withType((pos.getType() + 1) % 2));
            return true;
        }
        return false;
    }

    public static void writeWidgetPos(Ref<?> ref, WidgetPos pos, int part, double next) {
        Vec2 pair = pos.getType() == 0 ? pos.toPercentage() : pos.toLength();
        Vec2 updated = part == 0 ? new Vec2(next, pair.y()) : new Vec2(pair.x(), next);
        setRefUnchecked(ref, pos.getType() == 0 ? pos.withPercentage(updated) : pos.withLength(updated));
    }

    public static void paintBooleanParts(
            VDrawContext ctx, EfCanvas.Palette p, int minLeft, int y, int right,
            Object raw, int nameInk) {
        boolean[] bools = RecordFieldOps.booleanParts(raw);
        if (bools == null) {
            return;
        }
        String[] names = RecordFieldOps.componentNames(raw);
        for (int i = 0; i < bools.length; i++) {
            int partY = y + i * ROW_H;
            EndfieldWidgets.paintPartName(ctx, p, partY, minLeft, right - 28, names[i], nameInk);
            EndfieldWidgets.paintSwitch(ctx, p, partY, ROW_H, right, bools[i]);
        }
    }

    public static boolean hitBooleanParts(Ref<?> ref, Object raw, int right, int rowY, int mouseX, int mouseY, int button) {
        boolean[] bools = RecordFieldOps.booleanParts(raw);
        if (bools == null || button != 0 || !hitSwitch(right, mouseX)) {
            return false;
        }
        int index = Math.max(0, Math.min(bools.length - 1, (mouseY - rowY) / ROW_H));
        setRefUnchecked(ref, RecordFieldOps.withPart(raw, index, !bools[index]));
        return true;
    }

    // ------------------------------------------------------------------ Optional 复合行

    public static void paintOptionalBadge(
            VDrawContext ctx, EfCanvas.Palette p, int y, int innerRight, boolean enabled, int cut) {
        String text = enabled ? "已启用" : "未启用";
        int width = Ef.textWidth(text) + 10;
        if (enabled) {
            Ef.cutFill(ctx, innerRight - width, y + 3, width, 11, p.chip(), cut);
        } else {
            Ef.dashedOutline(ctx, innerRight - width, y + 3, width, 11, p.ink2());
        }
        Ef.text(ctx, text, innerRight - width + 5, y + 5, p.ink2());
    }

    public static void paintOptional(
            VDrawContext ctx, EfCanvas.Palette p, int minLeft, int y, int right, int nameInk, int cut,
            OptionalPrimitive<?> optional, int optTextW, boolean editingColor, boolean editingText,
            int mouseX, int mouseY, boolean covered, RowHover hover,
            NumberPartPainter numberPainter, EnumPartPainter enumPainter) {
        EndfieldWidgets.paintSwitch(ctx, p, y, ROW_H, right, optional.isPresent());
        int innerRight = right - 28;
        Object inner = optional.getValue();
        if (!optional.isPresent() || inner == null) {
            paintOptionalBadge(ctx, p, y, innerRight, false, cut);
            return;
        }
        if (inner instanceof WrapEnum<?> wrap) {
            Object unwrapped = wrap.value != null ? wrap.value : wrap;
            enumPainter.paint(y, innerRight, "", OPTIONAL_PART, unwrapped);
            return;
        }
        if (inner instanceof Enum<?> || inner instanceof ConfigEnum) {
            enumPainter.paint(y, innerRight, "", OPTIONAL_PART, inner);
            return;
        }
        if (inner instanceof Number number) {
            numberPainter.paint(y, innerRight, "", OPTIONAL_PART, number.doubleValue());
            return;
        }
        if (inner instanceof Boolean flag) {
            EndfieldWidgets.paintSwitch(ctx, p, y, ROW_H, innerRight, flag);
            return;
        }
        if (inner instanceof TextColor) {
            EndfieldWidgets.paintColorRow(ctx, p, innerRight, y, ValueCodec.colorOf(optional), editingColor, Ef.CUT);
            return;
        }
        if (inner instanceof CharSequence text) {
            Rect box = optionalTextBox(innerRight, optTextW, y);
            paintTextSlot(ctx, p, box, editingText, text.toString(), mouseX, mouseY, covered, hover);
            return;
        }
        Object[] parts = RecordFieldOps.recordParts(inner);
        if (parts != null) {
            paintOptionalBadge(ctx, p, y, innerRight, true, cut);
            String[] names = RecordFieldOps.componentNames(inner);
            for (int i = 0; i < parts.length; i++) {
                int partY = y + (i + 1) * ROW_H;
                int partIdx = OPTIONAL_RECORD_BASE + i;
                Object part = parts[i];
                if (part instanceof Number number) {
                    numberPainter.paint(partY, right, names[i], partIdx, number.doubleValue());
                } else if (part instanceof Enum<?> || part instanceof ConfigEnum) {
                    enumPainter.paint(partY, right, names[i], partIdx, part);
                }
            }
            return;
        }
        boolean[] bools = RecordFieldOps.booleanParts(inner);
        if (bools != null) {
            paintOptionalBadge(ctx, p, y, innerRight, true, cut);
            String[] names = RecordFieldOps.componentNames(inner);
            for (int i = 0; i < bools.length; i++) {
                int partY = y + (i + 1) * ROW_H;
                EndfieldWidgets.paintPartName(ctx, p, partY, minLeft, right - 28, names[i], nameInk);
                EndfieldWidgets.paintSwitch(ctx, p, partY, ROW_H, right, bools[i]);
            }
        }
    }

    public static boolean hitOptional(
            Ref<?> ref, OptionalPrimitive<?> optional, int right, int rowY, int optTextW,
            int mouseX, int mouseY, int button,
            Predicate<Integer> onColorHit,
            BiConsumer<Rect, String> onTextHit,
            NumberPartHit numberHit,
            EnumPartHit enumHit) {
        Object inner = optional.getValue();
        if (mouseY < rowY + ROW_H) {
            if (hitSwitch(right, mouseX)) {
                setRefUnchecked(ref, optional.withPresent(!optional.isPresent()));
                return true;
            }
            if (!optional.isPresent() || inner == null) {
                return false;
            }
            int innerRight = right - 28;
            if (inner instanceof Number number) {
                return numberHit.hit(rowY, innerRight, OPTIONAL_PART, number.doubleValue(), mouseX, mouseY, button);
            }
            if (inner instanceof Enum<?> || inner instanceof WrapEnum<?> || inner instanceof ConfigEnum) {
                return button == 0 && enumHit.hit(rowY, innerRight, OPTIONAL_PART, inner, mouseX, mouseY, button);
            }
            if (inner instanceof Boolean flag && button == 0 && hitSwitch(innerRight, mouseX)) {
                RecordFieldOps.writeOptionalBoolean(ref, !flag);
                return true;
            }
            if (inner instanceof TextColor) {
                return onColorHit.test(innerRight);
            }
            if (inner instanceof CharSequence s && button == 0) {
                Rect box = optionalTextBox(innerRight, optTextW, rowY);
                if (!box.contains(mouseX, mouseY)) {
                    return false;
                }
                onTextHit.accept(box, s.toString());
                return true;
            }
            return false;
        }
        if (!optional.isPresent() || inner == null) {
            return false;
        }
        int subIndex = (mouseY - rowY - ROW_H) / ROW_H;
        Object[] optParts = RecordFieldOps.recordParts(inner);
        if (optParts != null && subIndex >= 0 && subIndex < optParts.length) {
            int partY = rowY + (subIndex + 1) * ROW_H;
            int partIdx = OPTIONAL_RECORD_BASE + subIndex;
            Object subPart = optParts[subIndex];
            if (subPart instanceof Number number) {
                return numberHit.hit(partY, right, partIdx, number.doubleValue(), mouseX, mouseY, button);
            }
            if (subPart instanceof Enum<?> || subPart instanceof ConfigEnum) {
                return button == 0 && enumHit.hit(partY, right, partIdx, subPart, mouseX, mouseY, button);
            }
            return false;
        }
        boolean[] optBools = RecordFieldOps.booleanParts(inner);
        if (optBools != null && subIndex >= 0 && subIndex < optBools.length && button == 0 && hitSwitch(right, mouseX)) {
            RecordFieldOps.writeOptionalRecordPart(ref, subIndex, !optBools[subIndex]);
            return true;
        }
        return false;
    }
}
