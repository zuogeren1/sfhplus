package me.zuogeren.slimefunhelperplus.module.custommodel.ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.matl114.gui.GenericScreen;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.module.custommodel.CustomModelManager;
import me.zuogeren.slimefunhelperplus.module.custommodel.CustomModelModule;
import me.zuogeren.slimefunhelperplus.module.custommodel.ModelCatalog;
import me.zuogeren.slimefunhelperplus.module.custommodel.model.ModelRuntime;
import me.zuogeren.slimefunhelperplus.ui.UiWidget;
import me.zuogeren.slimefunhelperplus.ui.SlateUi;
import me.zuogeren.slimefunhelperplus.util.hud.HudCanvas;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/**
 * 动画轮盘：8 个选项按圆环排开，中间留空好让角色露出来，滚轮与两侧箭头翻页。
 *
 * <p>版式与交互照 YSM 客户端轮盘移植（槽位夹角、2° 缝隙、悬停时外沿鼓出一圈、
 * 文字块贴着扇区中心），绘制走 {@link HudCanvas} / {@link SlateUi} 抗锯齿矢量扇环管线，
 * 命中判定用极坐标半径与夹角与扇环几何严格对齐。
 *
 * <p>数据走 {@link ModelRuntime#extras()}：服装预设与额外动作各占一层，点一下切换、再点取消；
 * 结果交给 {@link CustomModelManager#selectExtra(String)}。带分类的模型是两级轮盘：
 * 主轮盘上每个分类只占一格，点进去才是该组的动作，子轮盘末尾一格是返回。
 * 界面不暂停游戏、不糊背景，所以选动作时能直接看见角色的变化。
 */
public class ModelRouletteScreen extends GenericScreen {

    /** 顶部两行：眉标与模型名。 */
    private static final int HEADER_H = 34;
    /** 底部一行操作提示。 */
    private static final int FOOTER_H = 18;
    private static final int PAD = 10;

    /** 分类入口的标签后缀：一眼看出这一格是「进去」而不是「切换」。用 ASCII，自定义字体缺字也不会变方块。 */
    private static final String SUBMENU_MARK = " >";

    /** 主轮盘圆心显示的目录名。 */
    private static final String ROOT_LABEL = "根目录";

    /** 关掉再打开还停在上次的页；数据变了由 {@link #pageCount()} 夹回来。 */
    private static int rememberedPage;

    /**
     * 轮盘一格，三种：动作（{@code key} 交给 {@link CustomModelManager#selectExtra(String)}）、
     * 分类入口（{@code category} 非空，点进去）、返回（子轮盘末尾那一格）。
     *
     * <p>三种用字段区分而不是靠 key 里的魔法前缀：动作键来自模型文件，作者写什么都有可能。
     */
    private record Slot(String key, String label, boolean variant, String category, boolean back) {
        static Slot ofAction(String key, String label, boolean variant) {
            return new Slot(key, label, variant, "", false);
        }

        static Slot ofSubmenu(String category) {
            return new Slot("", category + SUBMENU_MARK, false, category, false);
        }

        static Slot ofBack() {
            return new Slot("", "返回", false, "", true);
        }
    }

    private final List<ModelRuntime.ExtraOption> options = new ArrayList<>();
    /** 主轮盘：服装预设、没有分类的动作、每个分类一个入口。 */
    private List<Slot> rootSlots = List.of();
    /** 分类名 → 该组动作（末尾带返回格）。 */
    private Map<String, List<Slot>> categorySlots = Map.of();

    /** 当前层级：0 = 主轮盘，1 = 某个分类的子轮盘。 */
    private int level;
    /** 子轮盘对应的分类名；主轮盘为空串。 */
    private String openCategory = "";
    private int page;
    /** 主轮盘的页码：进子轮盘时先存下来，退回来还停在原来那一页。 */
    private int rootPage;
    private float scale = 1.0F;
    private int centerX;
    private int centerY;
    private int hoveredSlot = -1;
    private boolean hoverPrev;
    private boolean hoverNext;

    public ModelRouletteScreen() {
        super(Component.translatable("custom-model.roulette.title"), 0, 0);
        ModelRuntime runtime = CustomModelManager.runtime();
        if (runtime != null) {
            this.options.addAll(runtime.extras());
        }
        buildSlots();
    }

    /**
     * 把平铺的动作列表折成两级：分类动作收进各自的子轮盘，主轮盘只留一个分类入口。
     *
     * <p>顺序照作者菜单：分类入口落在它第一个成员原来的位置上（解析阶段分类动作已经排到
     * {@code #分类} 标记后面），所以主轮盘读起来还是作者写的顺序。没有分类的模型整列都是空串，
     * 主轮盘就是原来的平铺列表。
     *
     * <p>只在打开界面时算一次，轮盘每帧只读 {@link #rootSlots} / {@link #categorySlots}。
     */
    private void buildSlots() {
        Map<String, String> categories = CustomModelManager.extraCategories();
        // 根菜单里列过的动作留在根目录：SPM 的 extraAnimation 是根菜单、extraAnimationClassify 只是
        // 子菜单表（UnifiedRouletteScreen:122-137），分类只给「额外的」动作提供入口。
        // 按分类表无条件搬走会让根菜单里的动作凭空消失（樱羽艾玛的「名牌开关」）。
        Set<String> rootKeys = CustomModelManager.rootExtraKeys();
        List<Slot> root = new ArrayList<>();
        Map<String, List<Slot>> groups = new LinkedHashMap<>();
        for (ModelRuntime.ExtraOption option : options) {
            String group = option.variant() || rootKeys.contains(option.key())
                    ? ""
                    : categories.getOrDefault(option.key(), "");
            if (option.variant() || group.isEmpty()) {
                root.add(Slot.ofAction(option.key(), option.label(), option.variant()));
                continue;
            }
            List<Slot> members = groups.get(group);
            if (members == null) {
                members = new ArrayList<>();
                groups.put(group, members);
                root.add(Slot.ofSubmenu(group));
            }
            members.add(Slot.ofAction(option.key(), option.label(), false));
        }
        for (List<Slot> members : groups.values()) {
            members.add(Slot.ofBack());
        }
        this.rootSlots = root;
        this.categorySlots = groups;
    }

    public static void open() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.player == null) {
            return;
        }
        if (ClientUtils.getScreen() instanceof ModelRouletteScreen) {
            return;
        }
        HostScreens.open(new ModelRouletteScreen());
    }

    /**
     * 世界留在背后：轮盘要在选动作时看得见角色。
     * 默认的模糊 + 菜单底会把模型糊掉，所以这一层整块不画，只留 {@link RouletteTheme#VEIL} 的压暗。
     */
    @Override
    //#if MC >= 260400
    //$$ public void extractBackground(GuiGraphicsExtractor graphics) {}
    //#else
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {}
    //#endif

    @Override
    protected void init0() {
        super.init0();
        this.x = 0;
        this.y = 0;
        this.centerX = this.width / 2;
        this.centerY = HEADER_H + (this.height - HEADER_H - FOOTER_H) / 2;
        float byWidth = (this.width - PAD * 2.0F) / RouletteTheme.DESIGN_WIDTH;
        float byHeight = (this.height - HEADER_H - FOOTER_H) / (float) RouletteTheme.DESIGN_HEIGHT;
        this.scale = Math.max(RouletteTheme.MIN_SCALE, Math.min(1.0F, Math.min(byWidth, byHeight)));
        // 改窗口大小会重跑 init0：主轮盘回到记住的那一页，子轮盘只把页码夹回本层范围
        int wanted = level == 0 ? rememberedPage : this.page;
        this.page = Math.max(0, Math.min(wanted, pageCount() - 1));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void refreshWidgets() {
        super.refreshWidgets();
        CustomModelModule.logDebug("[SFH+] 轮盘界面 " + this.width + "x" + this.height + " 项=" + options.size()
                + " scale=" + scale);
        UiWidget.of(0, 0, this.width, this.height, this::paint)
                .click(this::click)
                .scroll(this::wheel)
                .addTo(this);
    }

    /** 当前层级的格子。 */
    private List<Slot> entries() {
        return level == 0 ? rootSlots : categorySlots.getOrDefault(openCategory, List.of());
    }

    private int pageCount() {
        return Math.max(1, (entries().size() + RouletteTheme.SLOTS - 1) / RouletteTheme.SLOTS);
    }

    // ------------------------------------------------------------------ 几何

    /** 扇区里能放下的文字宽度（弦宽）。 */
    private int labelWidth() {
        return Math.max(28, Math.round(2.0F * RouletteTheme.LABEL_R * scale
                * (float) Math.sin(RouletteTheme.SLOT_ANGLE / 2.0D)));
    }

    /** 极坐标精确命中当前槽位，与矢量圆弧扇环严格对齐。 */
    private int hitSector(double mouseX, double mouseY, int visibleSlots) {
        double dx = mouseX - centerX;
        double dy = mouseY - centerY;
        double dist = Math.hypot(dx, dy);
        double minR = RouletteTheme.WHEEL_INNER_R * scale;
        double maxR = RouletteTheme.WHEEL_HOVER_R * scale;
        if (dist < minR || dist > maxR) {
            return -1;
        }
        double ang = Math.atan2(dy, dx);
        if (ang < 0.0D) {
            ang += Math.PI * 2.0D;
        }
        int slot = (int) Math.floor(ang / RouletteTheme.SLOT_ANGLE) % RouletteTheme.SLOTS;
        if (slot < 0 || slot >= visibleSlots) {
            return -1;
        }
        double center = RouletteTheme.FIRST_ANGLE + slot * RouletteTheme.SLOT_ANGLE;
        double delta = Math.abs(ang - center);
        if (delta > RouletteTheme.SLOT_ANGLE * 0.5D - RouletteTheme.SLOT_GAP) {
            return -1;
        }
        return slot;
    }

    // ------------------------------------------------------------------ 绘制

    private void paint(UiWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRect(0.0F, 0.0F, this.width, this.height, RouletteTheme.VEIL);
            hud.fillGradientV(0.0F, 0.0F, this.width, HEADER_H + 10.0F, 0x88000000, 0x00000000);
            hud.fillGradientV(0.0F, this.height - FOOTER_H - 10.0F, this.width, FOOTER_H + 10.0F,
                    0x00000000, 0x88000000);
        }
        updateHover(mouseX, mouseY);
        ModelRuntime runtime = CustomModelManager.runtime();
        paintSlices(ctx, runtime);
        paintLabels(ctx, runtime);
        paintCenter(ctx);
        paintArrows(ctx);
        paintPageText(ctx);
        paintHeader(ctx, runtime);
        paintFooter(ctx);
        if (entries().isEmpty()) {
            paintEmpty(ctx);
        }
    }

    private void paintSlices(VDrawContext ctx, ModelRuntime runtime) {
        List<Slot> slots = entries();
        int base = page * RouletteTheme.SLOTS;
        float innerR = RouletteTheme.WHEEL_INNER_R * scale;
        float outerR = RouletteTheme.WHEEL_OUTER_R * scale;
        float hoverR = RouletteTheme.WHEEL_HOVER_R * scale;
        float gapDeg = (float) Math.toDegrees(RouletteTheme.SLOT_GAP);
        float slotDeg = 360.0F / RouletteTheme.SLOTS;
        float sweepDeg = slotDeg - gapDeg * 2.0F;

        try (HudCanvas hud = HudCanvas.of(ctx)) {
            for (int slot = 0; slot < RouletteTheme.SLOTS; slot++) {
                int index = base + slot;
                if (index >= slots.size()) {
                    continue;
                }
                boolean active = isActive(runtime, slots.get(index));
                boolean hot = slot == hoveredSlot;
                float startDeg = slot * slotDeg + gapDeg;

                if (active) {
                    int fill = hot ? RouletteTheme.SLICE_ACTIVE_HOVER : RouletteTheme.SLICE_ACTIVE;
                    hud.fillAnnularSector(centerX, centerY, innerR, hot ? hoverR : outerR, startDeg, sweepDeg, fill);
                    hud.strokeArc(centerX, centerY, (hot ? hoverR : outerR) - 0.8F,
                            startDeg, sweepDeg, 1.8F, SlateUi.INK);
                } else if (hot) {
                    hud.fillAnnularSector(centerX, centerY, innerR, outerR, startDeg, sweepDeg, RouletteTheme.SLICE);
                    hud.fillAnnularSector(centerX, centerY, innerR, outerR, startDeg, sweepDeg,
                            RouletteTheme.SLICE_HOVER);
                    hud.fillAnnularSector(centerX, centerY, outerR, hoverR, startDeg, sweepDeg,
                            RouletteTheme.SLICE_LIP);
                    hud.strokeArc(centerX, centerY, hoverR - 0.9F, startDeg, sweepDeg, 2.0F, RouletteTheme.RIM_ACTIVE);
                } else {
                    hud.fillAnnularSector(centerX, centerY, innerR, outerR, startDeg, sweepDeg, RouletteTheme.SLICE);
                    hud.strokeArc(centerX, centerY, outerR - 0.5F, startDeg, sweepDeg, 1.0F, RouletteTheme.RIM);
                }
            }
            // 圆心半透圆盘与抗锯齿细描边
            float centerR = Math.max(10.0F, innerR - 3.5F);
            hud.fillCircle(centerX, centerY, centerR, RouletteTheme.CENTER_BG);
            hud.strokeCircle(centerX, centerY, centerR, 1.1F,
                    level > 0 ? RouletteTheme.RIM_ACTIVE : RouletteTheme.CENTER_RIM);
        }
    }

    private void paintLabels(VDrawContext ctx, ModelRuntime runtime) {
        List<Slot> slots = entries();
        int rowH = SlateUi.lineH();
        int maxWidth = labelWidth();
        int base = page * RouletteTheme.SLOTS;
        for (int slot = 0; slot < RouletteTheme.SLOTS; slot++) {
            int index = base + slot;
            if (index >= slots.size()) {
                continue;
            }
            Slot entry = slots.get(index);
            double angle = RouletteTheme.FIRST_ANGLE + slot * RouletteTheme.SLOT_ANGLE;
            int labelX = centerX + (int) Math.round(RouletteTheme.LABEL_R * scale * Math.cos(angle));
            int labelY = centerY + (int) Math.round(RouletteTheme.LABEL_R * scale * Math.sin(angle));
            int ink = RouletteTheme.labelInk(isActive(runtime, entry));
            List<String> lines = wrapLabel(entry.label(), maxWidth);
            int top = labelY - lines.size() * rowH / 2;
            for (String line : lines) {
                SlateUi.textCenter(ctx, line, labelX, top, ink);
                top += rowH;
            }
        }
    }

    /** 圆心显示当前所在目录，子轮盘可点圆心返回根目录。 */
    private void paintCenter(VDrawContext ctx) {
        int maxWidth = Math.max(20, Math.round(RouletteTheme.WHEEL_INNER_R * 2.0F * scale) - 10);
        String text = SlateUi.ellipsis(level == 0 ? ROOT_LABEL : openCategory, maxWidth);
        SlateUi.textCenter(ctx, text, centerX, centerY - SlateUi.lineH() / 2, RouletteTheme.TEXT_DIM);
    }

    /** 两行以内按扇区宽度折行，超出就省略：长名字不会爬到隔壁扇区上去。 */
    private List<String> wrapLabel(String label, int maxWidth) {
        List<String> lines = SlateUi.wrap(label, maxWidth);
        if (lines.size() <= 2) {
            return lines;
        }
        StringBuilder rest = new StringBuilder();
        for (int i = 1; i < lines.size(); i++) {
            rest.append(lines.get(i));
        }
        List<String> capped = new ArrayList<>(2);
        capped.add(lines.get(0));
        capped.add(SlateUi.ellipsis(rest.toString(), maxWidth));
        return capped;
    }

    private void paintArrows(VDrawContext ctx) {
        paintArrow(ctx, -1, "<", hoverPrev, page > 0);
        paintArrow(ctx, 1, ">", hoverNext, page < pageCount() - 1);
    }

    private void paintArrow(VDrawContext ctx, int direction, String glyph, boolean hot, boolean enabled) {
        int size = RouletteTheme.ARROW_SIZE;
        int x = arrowX(direction) - size / 2;
        int y = centerY - size / 2;
        int bg = !enabled ? 0x6018181D : (hot ? SlateUi.ACCENT : SlateUi.HEADER_TOP);
        int border = !enabled ? 0x18FFFFFF : (hot ? SlateUi.ACCENT : SlateUi.BORDER_STRONG);
        int ink = !enabled ? SlateUi.INK_DIM : (hot ? SlateUi.ACCENT_FG : SlateUi.INK);
        SlateUi.pill(ctx, x, y, size, size, glyph, bg, border, ink);
    }

    private void paintPageText(VDrawContext ctx) {
        String text = (page + 1) + " / " + pageCount();
        int width = Math.max(40, SlateUi.textWidth(text) + 16);
        int x = centerX - width / 2;
        int y = Math.min(centerY + Math.round(RouletteTheme.WHEEL_OUTER_R * scale) + 14,
                this.height - FOOTER_H - 16);
        SlateUi.pill(ctx, x, y, width, 16, text, SlateUi.HEADER_TOP, SlateUi.BORDER, SlateUi.INK2);
    }

    private void paintHeader(VDrawContext ctx, ModelRuntime runtime) {
        String file = CustomModelManager.loadedFile();
        String model = file.isEmpty() ? "" : ModelCatalog.displayName(file);
        int columnWidth = Math.max(60, this.width - PAD * 2);
        String title = model.isEmpty()
                ? Component.translatable("custom-model.roulette.no-model").getString() : model;
        String current = Component.translatable("custom-model.roulette.current", currentLabel(runtime)).getString();
        int badgeW = Math.min(columnWidth, Math.max(SlateUi.textWidth(title) + 28, SlateUi.textWidth(current) + 28));
        SlateUi.card(ctx, PAD, 8, badgeW, 30, SlateUi.BORDER);
        SlateUi.dot(ctx, PAD + 10, 17, 2.6F, SlateUi.ACCENT);
        SlateUi.text(ctx, SlateUi.ellipsis(title, badgeW - 22), PAD + 18, 12, RouletteTheme.TEXT);
        SlateUi.text(ctx, SlateUi.ellipsis(current, badgeW - 22), PAD + 18, 24, SlateUi.ACCENT);
    }

    private void paintFooter(VDrawContext ctx) {
        String hint = Component.translatable(level > 0
                ? "custom-model.roulette.hint-nested" : "custom-model.roulette.hint").getString();
        hint = SlateUi.ellipsis(hint, this.width - PAD * 2);
        SlateUi.textCenter(ctx, hint, this.width / 2, this.height - 14, RouletteTheme.TEXT_DIM);
    }

    private void paintEmpty(VDrawContext ctx) {
        String text = SlateUi.ellipsis(Component.translatable("custom-model.roulette.empty").getString(),
                this.width - PAD * 2);
        SlateUi.textCenter(ctx, text, this.width / 2, centerY - SlateUi.lineH() / 2, RouletteTheme.TEXT_DIM);
    }

    // ------------------------------------------------------------------ 状态

    private boolean isActive(ModelRuntime runtime, Slot slot) {
        if (runtime == null) {
            return false;
        }
        if (!slot.category().isEmpty()) {
            // 分类入口：组里有动作在播就点亮，玩家一眼看出当前动作在哪一组
            for (Slot member : categorySlots.getOrDefault(slot.category(), List.of())) {
                if (isActive(runtime, member)) {
                    return true;
                }
            }
            return false;
        }
        if (slot.back()) {
            return false;
        }
        return slot.variant()
                ? slot.key().equals(runtime.activeVariantKey())
                : slot.key().equals(runtime.activeExtraKey());
    }

    private String currentLabel(ModelRuntime runtime) {
        if (runtime == null) {
            return "无";
        }
        String variant = labelOf(runtime.activeVariantKey());
        if (variant.isEmpty()) {
            variant = "默认";
        }
        String extra = labelOf(runtime.activeExtraKey());
        return extra.isEmpty() ? variant : variant + " · " + extra;
    }

    private String labelOf(String key) {
        if (key == null || key.isEmpty()) {
            return "";
        }
        for (ModelRuntime.ExtraOption option : options) {
            if (option.key().equals(key)) {
                return option.label();
            }
        }
        return key;
    }

    // ------------------------------------------------------------------ 交互

    private int arrowX(int direction) {
        return centerX + direction * Math.round(RouletteTheme.WHEEL_OUTER_R * scale
                + RouletteTheme.ARROW_GAP + RouletteTheme.ARROW_SIZE / 2.0F);
    }

    private boolean hitArrow(double mouseX, double mouseY, int direction) {
        int half = RouletteTheme.ARROW_SIZE / 2;
        int x = arrowX(direction);
        return mouseX >= x - half && mouseX <= x + half
                && mouseY >= centerY - half && mouseY <= centerY + half;
    }

    /** 轮盘中间的空心圆：子轮盘里点它退回主轮盘。 */
    private boolean insideCenter(double mouseX, double mouseY) {
        double dx = mouseX - centerX;
        double dy = mouseY - centerY;
        double radius = RouletteTheme.WHEEL_INNER_R * scale;
        return dx * dx + dy * dy <= radius * radius;
    }

    private void updateHover(double mouseX, double mouseY) {
        List<Slot> slots = entries();
        int base = page * RouletteTheme.SLOTS;
        int visible = Math.min(RouletteTheme.SLOTS, Math.max(0, slots.size() - base));
        this.hoveredSlot = hitSector(mouseX, mouseY, visible);
        this.hoverPrev = hitArrow(mouseX, mouseY, -1) && page > 0;
        this.hoverNext = hitArrow(mouseX, mouseY, 1) && page < pageCount() - 1;
    }

    private boolean click(UiWidget self, double mouseX, double mouseY, int button) {
        if (button == 1) {
            // 右键是「关掉整个轮盘」，子轮盘里也一样，所以不走会先退一级的 onClose
            super.onClose();
            return true;
        }
        if (button != 0) {
            return false;
        }
        updateHover(mouseX, mouseY);
        if (hitArrow(mouseX, mouseY, -1) && page > 0) {
            turnPage(-1);
            return true;
        }
        if (hitArrow(mouseX, mouseY, 1) && page < pageCount() - 1) {
            turnPage(1);
            return true;
        }
        if (level > 0 && insideCenter(mouseX, mouseY)) {
            back();
            return true;
        }
        if (hoveredSlot >= 0) {
            Slot entry = entries().get(page * RouletteTheme.SLOTS + hoveredSlot);
            if (!entry.category().isEmpty()) {
                enter(entry.category());
            } else if (entry.back()) {
                back();
            } else {
                CustomModelManager.selectExtra(entry.key());
            }
            return true;
        }
        return false;
    }

    private boolean wheel(UiWidget self, double mouseX, double mouseY, double amount) {
        if (pageCount() <= 1 || amount == 0.0D) {
            return false;
        }
        turnPage(amount > 0.0D ? -1 : 1);
        return true;
    }

    private void turnPage(int step) {
        this.page = Math.max(0, Math.min(pageCount() - 1, this.page + step));
        if (level == 0) {
            rememberedPage = this.page;
        }
    }

    /** 进子轮盘：主轮盘的页码先存下来，退回来时还停在那儿。 */
    private void enter(String category) {
        this.rootPage = page;
        this.level = 1;
        this.openCategory = category;
        this.page = 0;
        this.hoveredSlot = -1;
    }

    private void back() {
        this.level = 0;
        this.openCategory = "";
        this.page = Math.max(0, Math.min(rootPage, pageCount() - 1));
        this.hoveredSlot = -1;
    }

    /**
     * Esc 在子轮盘里退回主轮盘，主轮盘才真的关屏。
     *
     * <p>宿主在把 Esc 派给子控件之前就调这里，所以「返回上一级」只能在这一层拦。
     */
    @Override
    public void onClose() {
        if (level > 0) {
            back();
            return;
        }
        super.onClose();
    }
}
