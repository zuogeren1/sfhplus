package me.zuogeren.slimefunhelperplus.module.newclickgui.style.endfield;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import me.matl114.gui.GenericScreen;
import me.matl114.hacks.api.WrapperConfigRef;
import me.matl114.hacks.utils.config.EntrySet;
import me.matl114.managers.config.Ref;
import me.matl114.utils.ItemStackUtils;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.zuogeren.slimefunhelperplus.module.newclickgui.NewClickGui;
import me.zuogeren.slimefunhelperplus.ui.SmoothScroll;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.level.block.Block;

/**
 * 模块配置页内嵌的名单多选浮层：提供按 id 排序、中文/拼音搜索筛选、平滑滚轮滚动与即时勾选写回。
 *
 * <p>面板位置每帧由目标行的屏幕 Y 现算，不缓存锚点坐标；搜索框 {@link EditBox} 仅在 {@link #tick}
 * 阶段创建与移除，避免在渲染/点击遍历中修改屏幕子控件列表。
 */
public final class EndfieldListPanel {
    private static final int LIST_W = 280;
    private static final int LIST_H = 240;
    private static final int LIST_PAD = 8;
    private static final int LIST_HEAD = 12;
    private static final int LIST_SEARCH_H = FieldEditor.FIELD_H;
    private static final int LIST_ROW = 16;

    /** 点击结果：调用方据此决定是放行给原版输入框、消费点击，还是仅拦截非命令栏穿透。 */
    public enum ClickOutcome {
        NOT_OPEN,
        PASS_TO_EDITBOX,
        HANDLED,
        CLOSED_OUTSIDE
    }

    /** 名单面板外框及其内部标题/搜索框/列表三段几何。 */
    private record ListBox(
            int x, int y, int w, int h,
            int searchX, int searchY, int searchW,
            int listX, int listY, int listW, int listH) {}

    /** 候选 id 索引连同建索引时的注册表大小（数据包重载后自动失效重排）。 */
    private record IdIndex(int size, List<Identifier> ids) {}

    private WrapperConfigRef<?> target;
    private String filter = "";
    private final SmoothScroll scroll = new SmoothScroll();
    private EditBox searchBox;

    private final Map<Registry<?>, IdIndex> idIndex = new IdentityHashMap<>();
    private Registry<?> shownRegistry;
    private String shownFilter = "";
    private List<Identifier> shownCache;

    public boolean isOpen() {
        return target != null;
    }

    public boolean isOpenFor(WrapperConfigRef<?> ref) {
        return target != null && target == ref;
    }

    public WrapperConfigRef<?> target() {
        return target;
    }

    public void open(WrapperConfigRef<?> ref) {
        this.target = ref;
        this.filter = "";
        this.scroll.reset();
    }

    /** 仅清状态，供 {@code init0} 等已清掉全部子控件的场景调用。 */
    public void reset() {
        this.target = null;
        this.filter = "";
        this.scroll.reset();
        this.searchBox = null;
    }

    /** 立即隐藏并停用搜索框，避免收起面板到下一 tick 之间仍可见或接收按键。 */
    public void close(GenericScreen screen) {
        target = null;
        if (searchBox != null) {
            searchBox.setResponder(HostControls.NOOP_RESPONDER);
            searchBox.setVisible(false);
            searchBox.active = false;
            searchBox.setFocused(false);
            if (screen != null && screen.getFocused() == searchBox) {
                screen.setFocused(null);
            }
        }
    }

    /** 在 tick 阶段同步搜索框生命周期，目标行不可见时自动回收。 */
    public void tick(
            GenericScreen screen, int rowY, int rowH,
            int winX, int winY, int winW, int winH, int controlRight) {
        ListBox box = layout(rowY, rowH, winX, winY, winW, winH, controlRight);
        if (box == null) {
            if (target != null) {
                target = null;
            }
            if (searchBox != null) {
                searchBox.setResponder(HostControls.NOOP_RESPONDER);
                HostScreens.removeChild(screen, searchBox);
                searchBox = null;
            }
        } else if (searchBox == null || !screen.children().contains(searchBox)) {
            if (searchBox != null) {
                searchBox.setResponder(HostControls.NOOP_RESPONDER);
                searchBox = null;
            }
            startSearch(screen, box);
        } else {
            syncSearchBox(screen, box);
        }
    }

    /**
     * 绘制浮层面板，返回鼠标是否落在面板矩形内（用于抑制底行悬停与提示）。
     */
    public boolean paint(
            VDrawContext ctx, EfCanvas.Palette p, GenericScreen screen,
            int rowY, int rowH, int winX, int winY, int winW, int winH, int controlRight,
            int mouseX, int mouseY) {
        if (target == null || !(target.ref().getValue() instanceof EntrySet<?> set)) {
            close(screen);
            return false;
        }
        ListBox box = layout(rowY, rowH, winX, winY, winW, winH, controlRight);
        if (box == null) {
            close(screen);
            return false;
        }
        EndfieldWidgets.paintPopupSurface(ctx, p, box.x(), box.y(), box.w(), box.h(), Ef.CUT_PANEL, EfCanvas.Corner.BR);

        int headY = box.y() + LIST_PAD - 3;
        Ef.trackedWide(ctx, headerLabel(set.registry()), box.x() + LIST_PAD, headY, p.ink2(), 1, 1.2F);
        String stats = "已选 " + set.set().size() + " / 共 " + sortedIds(set).size();
        Ef.text(ctx, stats, box.x() + box.w() - LIST_PAD - Ef.textWidth(stats), headY, p.ink());
        Ef.rule(ctx, box.x() + LIST_PAD, box.searchY() - 4, box.w() - LIST_PAD * 2, Ef.alpha(p.rule(), 0.55F));

        boolean searchHover = EndfieldConfigRows.inRectInclusive(
                box.searchX(), box.searchY(), box.searchW(), LIST_SEARCH_H, mouseX, mouseY);
        EndfieldSearchBox.paint(
                ctx, p, box.searchX(), box.searchY(), box.searchW(), LIST_SEARCH_H,
                p.paper(), searchBox, searchHover, filter.isEmpty() ? searchPlaceholder(set.registry()) : null);

        List<Identifier> shown = shown(set);
        int contentH = shown.size() * LIST_ROW;
        int maxScroll = Math.max(0, contentH - box.listH());
        scroll.update(maxScroll, NewClickGui.animations());
        int scrollPx = scroll.intValue();
        int listBottom = box.listY() + box.listH();
        ctx.enableScissor(box.listX(), box.listY(), box.listX() + box.listW(), listBottom);
        try {
            int first = Math.max(0, scrollPx / LIST_ROW);
            for (int index = first; index < shown.size(); index++) {
                int y = box.listY() + index * LIST_ROW - scrollPx;
                if (y >= listBottom) {
                    break;
                }
                if (y + LIST_ROW <= box.listY()) {
                    continue;
                }
                Identifier id = shown.get(index);
                Object entry = set.registry().getValue(id);
                if (EndfieldConfigRows.inRectInclusive(
                        box.listX(), Math.max(y, box.listY()), box.listW(),
                        Math.min(y + LIST_ROW, listBottom) - Math.max(y, box.listY()), mouseX, mouseY)) {
                    Ef.fill(ctx, box.listX(), y, box.listW(), LIST_ROW, Ef.mix(p.panel(), p.ink(), 0.06F));
                }
                if (set.set().contains(entry)) {
                    Ef.fill(ctx, box.listX(), y, 3, LIST_ROW, p.trace());
                }
                String idText = Ef.ellipsis(id.toString(), Math.max(40, box.listW() / 2));
                int idWidth = Ef.textWidth(idText);
                int nameWidth = Math.max(16, box.listW() - 9 - idWidth - 8);
                Ef.marqueeText(ctx, entryName(entry, id), box.listX() + 7, y + 3, nameWidth, p.ink());
                Ef.text(ctx, idText, box.listX() + box.listW() - idWidth, y + 3, p.ink2());
            }
            if (shown.isEmpty()) {
                Ef.text(ctx, "没有匹配项", box.listX(), box.listY() + 3, p.ink2());
            }
        } finally {
            ctx.disableScissor();
        }
        Ef.scrollbar(ctx, box.x() + box.w() - 4, box.listY(), box.listH(), scrollPx,
                contentH, box.listH(), p.rule(), p.ink2());
        return EndfieldConfigRows.inRectInclusive(box.x(), box.y(), box.w(), box.h(), mouseX, mouseY);
    }

    public ClickOutcome click(
            GenericScreen screen, int rowY, int rowH,
            int winX, int winY, int winW, int winH, int controlRight,
            double mouseX, double mouseY, int button) {
        if (target == null) {
            return ClickOutcome.NOT_OPEN;
        }
        int mx = (int) mouseX;
        int my = (int) mouseY;
        ListBox box = layout(rowY, rowH, winX, winY, winW, winH, controlRight);
        if (box != null && EndfieldConfigRows.inRectInclusive(box.x(), box.y(), box.w(), box.h(), mx, my)) {
            if (searchBox != null) {
                if (searchBox.isMouseOver(mouseX, mouseY)) {
                    return ClickOutcome.PASS_TO_EDITBOX;
                }
                if (EndfieldConfigRows.inRectInclusive(
                        box.searchX(), box.searchY(), box.searchW(), LIST_SEARCH_H, mx, my)) {
                    if (button == 1 && !searchBox.getValue().isEmpty()) {
                        searchBox.setValue("");
                    }
                    screen.setFocused(searchBox);
                    return ClickOutcome.HANDLED;
                }
            }
            if (button == 0) {
                toggleEntry(rowAt(box, mx, my));
            }
            return ClickOutcome.HANDLED;
        }
        close(screen);
        return ClickOutcome.CLOSED_OUTSIDE;
    }

    public boolean wheel(
            GenericScreen screen, int rowY, int rowH,
            int winX, int winY, int winW, int winH, int controlRight,
            double mouseX, double mouseY, double amount) {
        if (target == null) {
            return false;
        }
        ListBox box = layout(rowY, rowH, winX, winY, winW, winH, controlRight);
        if (box != null && EndfieldConfigRows.inRectInclusive(box.x(), box.y(), box.w(), box.h(),
                (int) mouseX, (int) mouseY)) {
            scroll.scrollBy(-Math.signum(amount) * LIST_ROW * 2.0D, maxScroll(box));
            return true;
        }
        close(screen);
        return false;
    }

    public static String chipText(EntrySet<?> set) {
        return set.set().size() + " 项   ▾";
    }

    public static int chipWidth(EntrySet<?> set) {
        return Ef.textWidth(chipText(set)) + 10;
    }

    /** 候选条目显示名：实体/物品/方块/药水取内置本地化名称，其余退回 id 路径段。 */
    public static String entryName(Object entry, Identifier id) {
        if (entry instanceof EntityType<?> type) {
            return type.getDescription().getString();
        }
        if (entry instanceof Item item) {
            return ItemStackUtils.itemComponentsBound()
                    ? item.getName(new ItemStack(item)).getString()
                    : Component.translatable(item.getDescriptionId()).getString();
        }
        if (entry instanceof Block block) {
            return block.getName().getString();
        }
        if (entry instanceof MobEffect effect) {
            return effect.getDisplayName().getString();
        }
        if (entry instanceof Potion potion) {
            return Component.translatable(Items.POTION.getDescriptionId() + ".effect." + potion.name())
                    .getString();
        }
        return id.getPath();
    }

    private ListBox layout(int rowY, int rowH, int winX, int winY, int winW, int winH, int controlRight) {
        if (target == null || rowY < 0) {
            return null;
        }
        int w = Math.max(120, Math.min(LIST_W, winW - 8));
        int h = Math.max(80, Math.min(LIST_H, winH - 8));
        int x = Math.max(winX + 4, Math.min(winX + winW - 4 - w, controlRight - w));
        int y = rowY + rowH + 2;
        if (y + h > winY + winH - 4) {
            y = rowY - h - 2;
        }
        y = Math.max(winY + 4, Math.min(winY + winH - 4 - h, y));
        int innerW = w - LIST_PAD * 2;
        int searchX = x + LIST_PAD;
        int searchY = y + LIST_PAD + LIST_HEAD;
        int listY = searchY + LIST_SEARCH_H + 5;
        return new ListBox(x, y, w, h, searchX, searchY, innerW, x + LIST_PAD, listY, innerW,
                y + h - LIST_PAD - listY);
    }

    private void startSearch(GenericScreen screen, ListBox box) {
        EditBox created = HostControls.editBox(
                EndfieldSearchBox.editX(box.searchX()),
                EndfieldSearchBox.editY(box.searchY(), LIST_SEARCH_H),
                EndfieldSearchBox.editWidth(box.searchW()),
                64,
                null);
        this.searchBox = created;
        HostControls.setValueQuietly(created, filter, text -> {
            if (created == this.searchBox) {
                this.filter = text;
                this.scroll.reset();
            }
        });
        HostScreens.addChild(screen, created);
        screen.setFocused(created);
    }

    /** 面板在同 tick 关闭重开或平滑滚动重排时，恢复搜索框可见性与最新坐标。 */
    private void syncSearchBox(GenericScreen screen, ListBox box) {
        EditBox existing = this.searchBox;
        if (existing == null) {
            return;
        }
        existing.setX(EndfieldSearchBox.editX(box.searchX()));
        existing.setY(EndfieldSearchBox.editY(box.searchY(), LIST_SEARCH_H));
        existing.setWidth(EndfieldSearchBox.editWidth(box.searchW()));
        if (!existing.isVisible() || !existing.active) {
            existing.setVisible(true);
            existing.active = true;
            HostControls.setValueQuietly(existing, filter, text -> {
                if (existing == this.searchBox) {
                    this.filter = text;
                    this.scroll.reset();
                }
            });
            screen.setFocused(existing);
        }
    }

    private static String headerLabel(Registry<?> registry) {
        if (registry == BuiltInRegistries.ENTITY_TYPE) {
            return "// ENTITIES";
        }
        if (registry == BuiltInRegistries.ITEM) {
            return "// ITEMS";
        }
        if (registry == BuiltInRegistries.BLOCK) {
            return "// BLOCKS";
        }
        return "// LIST";
    }

    private static String searchPlaceholder(Registry<?> registry) {
        if (registry == BuiltInRegistries.ENTITY_TYPE) {
            return "搜索生物";
        }
        if (registry == BuiltInRegistries.ITEM) {
            return "搜索物品";
        }
        if (registry == BuiltInRegistries.BLOCK) {
            return "搜索方块";
        }
        return "搜索条目";
    }

    private int rowAt(ListBox box, int mouseX, int mouseY) {
        if (mouseX < box.listX() || mouseX >= box.listX() + box.listW()
                || mouseY < box.listY() || mouseY >= box.listY() + box.listH()) {
            return -1;
        }
        return (mouseY - box.listY() + scroll.intValue()) / LIST_ROW;
    }

    private void toggleEntry(int index) {
        if (target == null || !(target.ref().getValue() instanceof EntrySet<?> set)) {
            return;
        }
        List<Identifier> shown = shown(set);
        if (index < 0 || index >= shown.size()) {
            return;
        }
        Object entry = set.registry().getValue(shown.get(index));
        if (entry == null) {
            return;
        }
        Set<Object> next = new LinkedHashSet<>(set.set());
        if (!next.remove(entry)) {
            next.add(entry);
        }
        writeEntrySet(target, set.registry(), next);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void writeEntrySet(WrapperConfigRef<?> target, Registry<?> registry, Set<Object> selection) {
        ((Ref) target.ref()).setValue(new EntrySet(registry, selection));
    }

    private List<Identifier> sortedIds(EntrySet<?> set) {
        Registry<?> registry = set.registry();
        int size = registry.keySet().size();
        IdIndex cached = idIndex.get(registry);
        if (cached != null && cached.size() == size) {
            return cached.ids();
        }
        List<Identifier> ids = new ArrayList<>(registry.keySet());
        ids.sort(Comparator.comparing(Identifier::toString));
        idIndex.put(registry, new IdIndex(size, ids));
        return ids;
    }

    private List<Identifier> shown(EntrySet<?> set) {
        List<Identifier> ids = sortedIds(set);
        if (filter.isEmpty()) {
            return ids;
        }
        Registry<?> registry = set.registry();
        if (shownCache != null && shownRegistry == registry && shownFilter.equals(filter)) {
            return shownCache;
        }
        String needle = filter.toLowerCase(Locale.ROOT);
        String compact = needle.replace(" ", "").replace("_", "");
        String pinyinNeedle = compact.isEmpty() ? needle : compact;
        List<Identifier> out = new ArrayList<>();
        for (Identifier id : ids) {
            String name = entryName(registry.getValue(id), id);
            if (id.toString().toLowerCase(Locale.ROOT).contains(needle)
                    || HostControls.nameMatch(name, pinyinNeedle)) {
                out.add(id);
            }
        }
        shownRegistry = registry;
        shownFilter = filter;
        shownCache = out;
        return out;
    }

    private int maxScroll(ListBox box) {
        if (target == null || !(target.ref().getValue() instanceof EntrySet<?> set)) {
            return 0;
        }
        int max = shown(set).size() * LIST_ROW - box.listH();
        return max <= 0 ? 0 : ((max + LIST_ROW - 1) / LIST_ROW) * LIST_ROW;
    }
}
