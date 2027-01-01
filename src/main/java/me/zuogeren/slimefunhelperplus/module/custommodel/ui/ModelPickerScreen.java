package me.zuogeren.slimefunhelperplus.module.custommodel.ui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.matl114.gui.GenericScreen;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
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
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Pose;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * 模型选择页：左栏为当前模型 3D 展示位，右栏为 5×2 卡片网格（每卡持独立 {@link ModelRuntime} 经 PiP 渲染）。
 * 面板按设计尺寸居中不做等比缩放，避免 PiP 绝对屏幕坐标错位；点卡片即切换配置模型，齿轮按钮进入动作预览。
 */
public class ModelPickerScreen extends GenericScreen {

    private static final int PANEL_W = 420;
    private static final int PANEL_H = 243;
    private static final int LEFT_W = 135;
    private static final int RIGHT_X = 138;
    private static final int RIGHT_W = 282;

    private static final int SLOT_X = 5;
    private static final int SLOT_Y = 5;
    private static final int SLOT_W = 125;
    private static final int SLOT_H = 171;
    /** 3D 预览仅占展示位中段：PiP 贴回盖在同层 2D 之上，齿轮按钮需落在其外以免被遮挡。 */
    private static final int STAGE_TOP = 30;
    private static final int STAGE_H = 130;

    private static final int GEAR_X = 108;
    private static final int GEAR_Y = 9;
    private static final int GEAR_SIZE = 18;

    private static final int TEX_X = 22;
    private static final int TEX_Y = 9;
    private static final int TEX_W = 82;
    private static final int TEX_H = 18;

    private static final int SEARCH_X = 144;
    private static final int SEARCH_Y = 6;
    private static final int SEARCH_W = 140;
    private static final int SEARCH_H = 16;

    /** 卡片尺寸对齐 YSM（52×90），编号与名字叠在矩形内以保持取景比例。 */
    private static final int CARD_W = 52;
    private static final int CARD_H = 90;
    /** 编号标签的高度（叠在卡片左上角）。 */
    private static final int TAG_H = 11;
    /** 名字区的高度（叠在卡片底部）。 */
    private static final int NAME_H = 20;
    /** 模型可见区占满整卡；PiP blit 盖在同层 2D 之上，编号与名字靠 {@link #CHROME_LAYER} 抬层压住。 */
    private static final int CARD_SLOT_H = CARD_H;
    /** 卡片 2D 装饰（编号/名字）所在的层：比模型高一层，PiP 的 blit 就盖不住。 */
    private static final int CHROME_LAYER = 1;
    private static final int CARD_GAP_X = 3;
    private static final int CARD_GAP_Y = 3;
    private static final int CARD_COLS = 5;
    private static final int CARD_ROWS = 2;
    private static final int PER_PAGE = CARD_COLS * CARD_ROWS;
    private static final int GRID_X = 143;
    private static final int GRID_Y = 28;

    private static final int PG_W = 52;
    private static final int PG_H = 14;
    private static final int PG_Y = 217;
    private static final int PREV_X = 198;
    private static final int NEXT_X = 308;
    private static final int PAGE_NUM_X = 244;
    private static final int PAGE_NUM_W = 70;

    /** 面板之外的压暗：世界还看得见，但不会和面板抢注意力。 */
    private static final int VEIL = 0x40000000;

    /** 悬停目标编号：0 = 没有。擦入动画按「目标变了就重来」驱动，不逐件存时间戳。 */
    private static final int HOVER_NONE = 0;
    private static final int HOVER_GEAR = 1;
    private static final int HOVER_TEX = 2;
    private static final int HOVER_PREV = 6;
    private static final int HOVER_NEXT = 7;
    private static final int HOVER_CARD = 10;

    private final List<String> view = new ArrayList<>();

    private int panelX;
    private int panelY;
    private int page;
    private String query = "";
    private EditBox searchBox;
    private int hovered = HOVER_NONE;

    /** 每文件独立的卡片渲染状态（PiP 延迟出图，不能共用同一实例）。 */
    private final Map<String, AvatarRenderState> cardStates = new HashMap<>();
    /** 本帧要画的卡片槽位 {x, y, h, hot, selected} 与对应文件；3D 统一排在 2D 之后画。 */
    private final List<int[]> cardSlots = new ArrayList<>();
    private final List<String> cardFiles = new ArrayList<>();
    /** 当前页的文件名，复用同一份避免每帧新建（{@link #ensurePageCards()} 每帧都要用）。 */
    private final List<String> pageFiles = new ArrayList<>();
    /** 文件 → 上一次应用的卡片动画名。动画换了要立刻重采一次，别等下一个采样窗口。 */
    private final Map<String, String> cardAnimations = new HashMap<>();
    /** 整页卡片重采样周期（毫秒）：到点同帧推进本页全部卡片，其余帧复用快照（20Hz）。 */
    private static final long CARD_SAMPLE_MS = 50L;
    private long cardSampleAt;
    /** 本帧是否已经推进过卡片采样：一帧只推进一轮，十张卡片在这一轮里各采一次。 */
    private boolean cardSampledThisFrame;
    /** 卡片时钟起点：单调递增差值，避免取模回卷引起动画跳帧。 */
    private final long cardClockStart = System.currentTimeMillis();
    /** 卡片进场动画的起点：翻页/换搜索词时重置，卡片按序号错开滑入。 */
    private long cardEnterStart = System.currentTimeMillis();
    /** 进场动画时长与逐卡错开间隔（毫秒）：短、硬、机械，一个入场序列不超过 1 秒。 */
    private static final float CARD_ENTER_MS = 260.0F;
    private static final long CARD_ENTER_STAGGER_MS = 38L;
    /** 进场时卡片从下方滑入的距离（GUI 像素）。 */
    private static final int CARD_ENTER_RISE = 8;
    /** 上一帧的悬停卡片下标，用来认出「刚移出」并播 {@code hover_fadeout}。 */
    private int lastHoverCard = -1;
    /** 正在播淡出的卡片下标与它的起止时刻；{@code -1} 表示没有卡片在淡出。 */
    private int cardFadeIndex = -1;
    private long cardFadeStart = System.currentTimeMillis();
    private float cardFadeSeconds;

    public ModelPickerScreen() {
        super(Component.translatable("custom-model.picker.title"), 0, 0);
        rebuildView();
        retainPageCards();
    }

    /**
     * 不要求玩家实体存在：从主菜单的 ClickGui 也能进来，那时只是没有 3D 预览，
     * 列表与切换照常可用。
     */
    public static void open() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            return;
        }
        if (HostScreens.current() instanceof ModelPickerScreen) {
            return;
        }
        HostScreens.open(new ModelPickerScreen());
    }

    @Override
    protected void init0() {
        super.init0();
        this.x = 0;
        this.y = 0;
        this.panelX = Math.max(0, (this.width - PANEL_W) / 2);
        this.panelY = Math.max(0, (this.height - PANEL_H) / 2);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** 关页时把卡片实例还回去：一页十个模型的几何不小，留着只是白占内存。 */
    @Override
    public void removed() {
        CustomModelManager.dropCards();
        cardStates.clear();
        cardAnimations.clear();
        super.removed();
    }

    /**
     * 世界留在背后：选模型时能看见角色本身，比糊一层菜单底更有用。
     * 压暗交给 {@link #paint} 里那层 VEIL，这里整块不画。
     */
    @Override
    //#if MC >= 260400
    //$$ public void extractBackground(GuiGraphicsExtractor graphics) {}
    //#else
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {}
    //#endif

    @Override
    protected void refreshWidgets() {
        super.refreshWidgets();
        UiWidget.of(0, 0, this.width, this.height, this::paint)
                .click(this::click)
                .scroll(this::wheel)
                .addTo(this);
        if (this.searchBox != null) {
            this.removeWidget(this.searchBox);
        }
        this.searchBox = HostControls.editBoxText(
                panelX + SEARCH_X + 4,
                panelY + SEARCH_Y + 4,
                SEARCH_W - 8,
                48,
                Component.translatable("custom-model.picker.search"));
        this.searchBox.setTextColor(SlateUi.INK);
        HostControls.setValueQuietly(this.searchBox, query, this::applyQuery);
        this.addRenderableWidget(this.searchBox);
    }

    /** 搜索词变了就重算列表并回到第一页：留在旧页码上会看到一张空表。 */
    private void applyQuery(String text) {
        this.query = text == null ? "" : text;
        this.page = 0;
        rebuildView();
        retainPageCards();
        this.cardEnterStart = System.currentTimeMillis();
    }

    /** 按搜索词过滤模型目录，同时匹配显示名与相对路径（便于按子目录分类搜索）。 */
    private void rebuildView() {
        List<String> all = ModelCatalog.names();
        String needle = query.trim().toLowerCase(Locale.ROOT);
        view.clear();
        for (String file : all) {
            if (needle.isEmpty()
                    || ModelCatalog.displayName(file).toLowerCase(Locale.ROOT).contains(needle)
                    || file.toLowerCase(Locale.ROOT).contains(needle)) {
                view.add(file);
            }
        }
        int pages = pageCount();
        if (page > pages - 1) {
            page = pages - 1;
        }
        if (page < 0) {
            page = 0;
        }
    }

    private int pageCount() {
        return Math.max(1, (view.size() + PER_PAGE - 1) / PER_PAGE);
    }

    private String selectedFile() {
        CustomModelModule module = CustomModelModule.INSTANCE;
        return module == null ? "" : module.model.get();
    }

    // ------------------------------------------------------------------ 绘制

    private void paint(UiWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        SlateUi.backdrop(ctx, this.width, this.height, VEIL);
        if (CustomModelManager.consumeCardsDropped()) {
            cardStates.clear();
            cardAnimations.clear();
        }
        ensurePageCards();
        CustomModelManager.beginCardFrame();
        cardSampledThisFrame = false;
        updateHover(mouseX, mouseY);
        int px = panelX;
        int py = panelY;
        SlateUi.window(ctx, px, py, PANEL_W, PANEL_H);
        SlateUi.vDivider(ctx, px + LEFT_W, py + 6, PANEL_H - 12);
        paintPreview(ctx, px, py);
        paintToolbar(ctx, px, py);
        paintCards(ctx, px, py);
        paintPager(ctx, px, py);
        paintFooter(ctx, px, py);
        paintCardTooltip(ctx, mouseX, mouseY);
    }

    private void paintPreview(VDrawContext ctx, int px, int py) {
        int sx = px + SLOT_X;
        int sy = py + SLOT_Y;
        SlateUi.card(ctx, sx, sy, SLOT_W, SLOT_H);
        hatch(ctx, sx, sy, SLOT_W, SLOT_H, 0x0AFFFFFF);
        cornerMark(ctx, sx + 4, sy + 4, 7, SlateUi.BORDER_STRONG, true);
        cornerMark(ctx, sx + SLOT_W - 11, sy + SLOT_H - 11, 7, SlateUi.BORDER_STRONG, false);

        paintModel(ctx, sx, sy + STAGE_TOP, SLOT_W, STAGE_H);

        boolean hot = hovered == HOVER_GEAR;
        int gx = px + GEAR_X;
        int gy = py + GEAR_Y;
        SlateUi.button(ctx, gx, gy, GEAR_SIZE, GEAR_SIZE, "",
                hot ? SlateUi.Tone.ACCENT : SlateUi.Tone.SECONDARY, hot, true);
        gearGlyph(ctx, gx, gy, GEAR_SIZE, hot ? SlateUi.ACCENT_FG : SlateUi.INK2);

        String file = selectedFile();
        String name = file.isEmpty() ? "未选择模型" : ModelCatalog.displayName(file);
        List<String> lines = SlateUi.wrap(name, LEFT_W - 10);
        int nameY = py + 190;
        for (int i = 0; i < Math.min(2, lines.size()); i++) {
            SlateUi.textCenter(ctx, lines.get(i), px + LEFT_W / 2, nameY, SlateUi.INK);
            nameY += SlateUi.lineH();
        }
        String field = fieldLine(file);
        SlateUi.textCenter(ctx, field, px + LEFT_W / 2, py + 210, SlateUi.INK2);
    }

    /** 展示位下方字段行：编号 + 骨骼数 + 动作数（未加载完成时显示「加载中」）。 */
    private String fieldLine(String file) {
        int index = view.indexOf(file);
        String no = "No." + (index < 0 ? "--" : String.format(Locale.ROOT, "%02d", index + 1));
        ModelRuntime runtime = CustomModelManager.runtime();
        if (runtime == null || !file.equals(CustomModelManager.loadedFile())) {
            return no + " │ 加载中";
        }
        return no + " │ " + runtime.boneCount() + " 骨 │ " + runtime.extras().size() + " 动作";
    }

    private void paintToolbar(VDrawContext ctx, int px, int py) {
        boolean hotTex = hovered == HOVER_TEX;
        int tx = px + TEX_X;
        int ty = py + TEX_Y;
        SlateUi.button(ctx, tx, ty, TEX_W, TEX_H, "",
                hotTex ? SlateUi.Tone.ACCENT : SlateUi.Tone.SECONDARY, hotTex, true);
        int ink = hotTex ? SlateUi.ACCENT_FG : SlateUi.INK;
        SlateUi.dot(ctx, tx + 10, ty + TEX_H * 0.5F, 3.0F, hotTex ? SlateUi.ACCENT_FG : SlateUi.ACCENT);
        SlateUi.text(ctx, Component.translatable("custom-model.picker.texture").getString(),
                tx + 18, ty + (TEX_H - SlateUi.lineH()) / 2, ink);

        int sx = px + SEARCH_X;
        int sy = py + SEARCH_Y;
        boolean focused = searchBox != null && searchBox.isFocused();
        SlateUi.searchBox(ctx, sx, sy, SEARCH_W, SEARCH_H, focused, false);
    }

    private void paintCards(VDrawContext ctx, int px, int py) {
        if (view.isEmpty()) {
            String empty = ModelCatalog.names().isEmpty()
                    ? Component.translatable("custom-model.picker.empty-folder").getString()
                    : Component.translatable("custom-model.picker.empty-search").getString();
            SlateUi.textCenter(ctx, empty, px + RIGHT_X + RIGHT_W / 2, py + 100, SlateUi.INK2);
            return;
        }
        String selected = selectedFile();
        int base = page * PER_PAGE;
        cardSlots.clear();
        cardFiles.clear();
        for (int i = 0; i < PER_PAGE; i++) {
            int index = base + i;
            if (index >= view.size()) {
                break;
            }
            String file = view.get(index);
            int cx = px + GRID_X + (i % CARD_COLS) * (CARD_W + CARD_GAP_X);
            int cy = py + GRID_Y + (i / CARD_COLS) * (CARD_H + CARD_GAP_Y);
            boolean isSelected = file.equals(selected);
            boolean hot = hovered == HOVER_CARD + i;
            int border = isSelected ? SlateUi.ACCENT : (hot ? SlateUi.BORDER_STRONG : SlateUi.BORDER);
            SlateUi.card(ctx, cx, cy, CARD_W, CARD_H, border);
            int slotY = cy;
            int slotH = CARD_SLOT_H;
            hatch(ctx, cx, slotY, CARD_W, slotH, 0x08FFFFFF);
            ModelRuntime cardRuntime = CustomModelManager.cardRuntime(CustomModelManager.cardStateId(file));
            if (cardRuntime != null) {
                SlateUi.image(ctx, cardRuntime.guiBackground(), cx, cy, CARD_W, CARD_H);
            }
            cardSlots.add(new int[]{cx, slotY, slotH, hot ? 1 : 0, isSelected ? 1 : 0});
            cardFiles.add(file);
        }
        for (int i = 0; i < cardSlots.size(); i++) {
            int[] slot = cardSlots.get(i);
            String cardFile = cardFiles.get(i);
            paintCardModel(ctx, cardFile, slot[0], slot[1], slot[2],
                    slot[3] != 0, slot[4] != 0, enterRise(i));
            ModelRuntime fgRuntime = CustomModelManager.cardRuntime(CustomModelManager.cardStateId(cardFile));
            if (fgRuntime != null) {
                SlateUi.image(ctx, fgRuntime.guiForeground(), slot[0], slot[1], CARD_W, CARD_H);
            }
            paintCardChrome(ctx, cardFile, slot[0], slot[1], slot[4] != 0);
        }
    }

    /** 在 {@link #CHROME_LAYER} 绘制编号、底部半透明遮罩与名字，避免被同层 PiP 盖住或被深色模型吞字。 */
    private void paintCardChrome(VDrawContext ctx, String file, int cx, int cy, boolean isSelected) {
        ctx.pushLayer(CHROME_LAYER);
        try {
            paintCardChromeInner(ctx, file, cx, cy, isSelected);
        } finally {
            ctx.popLayer();
        }
    }

    private void paintCardChromeInner(VDrawContext ctx, String file, int cx, int cy, boolean isSelected) {
        String no = String.format(Locale.ROOT, "%02d", view.indexOf(file) + 1);
        int tagW = SlateUi.textWidth(no) + 6;
        int scrimTop = cy + CARD_H - NAME_H;
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.fillRoundedRect(cx + 2.0F, cy + 2.0F, tagW, TAG_H, 2.5F,
                    isSelected ? SlateUi.ACCENT : 0xD818181D);
            hud.fillGradientV(cx + 1.0F, scrimTop, CARD_W - 2.0F, NAME_H - 1.0F, 0xA8141418, 0xEC121216);
            hud.fillRect(cx + 1.0F, scrimTop, CARD_W - 2.0F, 1.0F, SlateUi.BORDER);
            if (isSelected) {
                hud.strokeRoundedRect(cx, cy, CARD_W, CARD_H, SlateUi.CARD_R, 1.4F, SlateUi.ACCENT);
            }
        }
        SlateUi.text(ctx, no, cx + 5, cy + 3, isSelected ? SlateUi.ACCENT_FG : SlateUi.INK2);

        List<String> lines = SlateUi.wrap(ModelCatalog.displayName(file), CARD_W - 6);
        int nameY = scrimTop + 2;
        for (int line = 0; line < 2 && line < lines.size(); line++) {
            String text = lines.get(line);
            if (line == 1 && lines.size() > 2) {
                text = SlateUi.ellipsis(text + lines.get(2), CARD_W - 6);
            }
            SlateUi.text(ctx, text, cx + 3, nameY, SlateUi.INK);
            nameY += SlateUi.lineH();
        }
    }

    /** 第 {@code index} 张卡片本帧的进场位移（GUI 像素，0 = 已到位）。 */
    private int enterRise(int index) {
        float t = (System.currentTimeMillis() - (cardEnterStart + index * CARD_ENTER_STAGGER_MS)) / CARD_ENTER_MS;
        if (t <= 0.0F) {
            return CARD_ENTER_RISE;
        }
        if (t >= 1.0F) {
            return 0;
        }
        float inv = 1.0F - t;
        float eased = 1.0F - inv * inv * inv;
        return Math.round(CARD_ENTER_RISE * (1.0F - eased));
    }

    // ------------------------------------------------------------------ 卡片 3D

    /** 通过原版 PiP 离屏渲染单张卡片；姿态由 {@link #sampleCard} 按节拍采样，出图走 {@code renderSnapshot}。 */
    private void paintCardModel(VDrawContext ctx, String file, int cx, int slotY, int slotH,
            boolean hot, boolean isSelected, int rise) {
        GuiGraphicsExtractor graphics = extractor(ctx);
        if (graphics == null) {
            return;
        }
        int stateId = CustomModelManager.cardStateId(file);
        ModelRuntime runtime = CustomModelManager.cardRuntime(stateId);
        if (runtime == null) {
            return;
        }
        AvatarRenderState state = cardStates.computeIfAbsent(file, key -> cardState(stateId));
        state.id = stateId;
        // 卡片是静态展示：不跟鼠标转，正面朝前，只留一点俯角让立体感出来。
        // bodyRot 必须是 0：applyPose 里转的是 (180 - bodyRot)，填 180 会把它抵消成 0，
        // 模型朝 -Z 背对镜头；再叠一次 rotateY(π) 就是转两圈等于没转。
        state.bodyRot = 0.0F;
        state.yRot = 0.0F;
        state.xRot = 0.0F;
        state.pose = Pose.STANDING;
        state.isCrouching = false;
        state.isUsingItem = false;
        state.isPassenger = false;
        state.isFallFlying = false;
        state.isVisuallySwimming = false;
        state.walkAnimationSpeed = 0.0F;
        state.walkAnimationPos = 0.0F;
        state.ageInTicks = (System.currentTimeMillis() - cardClockStart) / 50.0F;
        state.boundingBoxWidth = 0.6F;
        state.boundingBoxHeight = 1.8F;
        state.scale = 1.0F;
        int cardIndex = view.indexOf(file) - page * PER_PAGE;
        boolean fading = cardIndex >= 0 && cardIndex == cardFadeIndex
                && System.currentTimeMillis() - cardFadeStart < cardFadeSeconds * 1000.0F;
        // 卡片固定播 idle：不跟世界玩家的潜行/游泳/骑乘走，否则十张卡片摆同一个姿势
        runtime.setCardMode(true);
        // 先定动画再采样：采样要按本帧的覆盖层算姿态，反过来的话动画永远慢一帧
        String animation = applyCardAnimation(runtime, hot, isSelected, fading);
        // 动画换了立刻重采一次，别等下一个节拍（否则新动画要晚 50ms 才出现）
        boolean changed = !animation.equals(cardAnimations.put(file, animation));
        sampleCard(runtime, state, changed);
        // 裁剪到卡片区域，防止模型越界溢到相邻卡片
        graphics.enableScissor(cx, slotY, cx + CARD_W, slotY + slotH);
        try {
            // 取景对齐 YSM PreviewRenderHost（scale=30，模型原点锚定在 52×90 视口 y=65，不做尺寸自适应）
            float cardScale = 30.0F;
            // PiP 将模型原点画在 slotH/2（ortho +Y 朝下）：guiY = slotH/2 + cardScale * t.y = 65
            float anchorY = (65.0F - slotH * 0.5F) / cardScale;
            Vector3f translation = new Vector3f(0.0F, anchorY, 0.0F);
            // GuiEntityRenderer 内部已执行 rotateY(180°)，此处仅补俯角；disablePreviewRotation 时保持正视
            Quaternionf rotation = runtime.disablePreviewRotation()
                    ? new Quaternionf()
                    : new Quaternionf().rotateX(-10.0F * 0.017453292F);
            graphics.entity(state, cardScale, translation, rotation, null,
                    cx, slotY + rise, cx + CARD_W, slotY + slotH + rise);
        } finally {
            graphics.disableScissor();
        }
    }

    /** 卡片用的渲染状态：只填出图需要的字段，其余保持默认。 */
    private static AvatarRenderState cardState(int stateId) {
        AvatarRenderState state = new AvatarRenderState();
        state.id = stateId;
        state.lightCoords = 15728880;
        return state;
    }

    /** 按 {@link #CARD_SAMPLE_MS} 整页节拍推进待机动画；{@code force} 为真时立即重采（动画切换/翻页）。 */
    private void sampleCard(ModelRuntime runtime, AvatarRenderState state, boolean force) {
        if (!force) {
            // 节拍只决定「这一帧要不要推进」，不决定「哪张卡片推进」：
            // 到点的那一帧本页所有卡片各采一次，其余帧只出图。
            long now = System.currentTimeMillis();
            if (!cardSampledThisFrame && now - cardSampleAt >= CARD_SAMPLE_MS) {
                cardSampleAt = now;
                cardSampledThisFrame = true;
            }
            if (!cardSampledThisFrame) {
                return;
            }
        }
        // 传真实玩家：卡片固定播 idle（runtime 的 cardMode），但 idle 里的查询量
        // （q.ground_speed / q.is_sneaking / ysm.food_level …）要有值，否则整条表达式落 NaN。
        runtime.sampleFrame(state, Minecraft.getInstance().player, state.ageInTicks / 20.0F);
    }

    /**
     * 卡片双槽动画（对齐 OpenYSM {@code ModelButton}）：{@link ModelRuntime#setCardAnimation} 管 hover/hover_fadeout，
     * {@link ModelRuntime#setCardFocus} 管选中 focus，互不覆盖。
     */
    private String applyCardAnimation(ModelRuntime runtime, boolean hot, boolean isSelected, boolean fading) {
        String name = "";
        boolean once = false;
        if (hot) {
            name = runtime.hasClip("hover") ? "hover" : "";
        } else if (fading) {
            // 刚移出的那一张：播一次淡出，播完停在末帧
            name = runtime.hasClip("hover_fadeout") ? "hover_fadeout" : "";
            once = true;
        }
        // preview_animation 作为主体态由 ModelRuntime#pickClip 在 cardMode 下直接选中，不走覆盖层以免与 idle 抢通道
        runtime.setCardAnimation(name, once);
        // focus 是独立槽：卡片没有键盘焦点，这里表示「就是当前选中的那个模型」
        runtime.setCardFocus(isSelected && runtime.hasClip("focus") ? "focus" : "");
        return name;
    }

    private void paintPager(VDrawContext ctx, int px, int py) {
        int pages = pageCount();
        paintPagerButton(ctx, px + PREV_X, py + PG_Y, "< 上一页", page > 0, hovered == HOVER_PREV);
        paintPagerButton(ctx, px + NEXT_X, py + PG_Y, "下一页 >", page < pages - 1, hovered == HOVER_NEXT);
        String text = (page + 1) + " / " + pages;
        SlateUi.textCenter(ctx, text, px + PAGE_NUM_X + PAGE_NUM_W / 2,
                py + PG_Y + (PG_H - SlateUi.lineH()) / 2, SlateUi.INK2);
    }

    private void paintPagerButton(VDrawContext ctx, int x, int y, String label, boolean enabled, boolean hot) {
        SlateUi.button(ctx, x, y, PG_W, PG_H, label, SlateUi.Tone.SECONDARY, hot, enabled);
    }

    private void paintFooter(VDrawContext ctx, int px, int py) {
        String count = view.size() + " 个模型";
        SlateUi.text(ctx, count, px + 8, py + PANEL_H - 12, SlateUi.INK_DIM);
    }

    /** 卡片悬停提示：显示模型名及已缓存的作者与 tips（未解析时不触发解析）。 */
    private void paintCardTooltip(VDrawContext ctx, int mouseX, int mouseY) {
        if (hovered < HOVER_CARD) {
            return;
        }
        int index = page * PER_PAGE + (hovered - HOVER_CARD);
        if (index < 0 || index >= view.size()) {
            return;
        }
        String file = view.get(index);
        List<String> lines = new ArrayList<>();
        lines.add(ModelCatalog.displayName(file));
        String[] meta = CustomModelManager.metadataOf(file);
        if (meta != null) {
            if (!meta[0].isEmpty()) {
                lines.add("作者 " + meta[0]);
            }
            if (!meta[1].isEmpty()) {
                lines.addAll(SlateUi.wrap(meta[1], 180));
            }
        }
        SlateUi.tooltip(ctx, lines, mouseX, mouseY, this.width, this.height);
    }

    // ------------------------------------------------------------------ 3D 预览

    private void paintModel(VDrawContext ctx, int x, int y, int w, int h) {
        CustomModelUiHelper.paintPlayerModel(ctx, x, y, w, h);
    }

    private static GuiGraphicsExtractor extractor(VDrawContext ctx) {
        return CustomModelUiHelper.extractor(ctx);
    }

    private static void hatch(VDrawContext ctx, int x, int y, int w, int h, int color) {
        CustomModelUiHelper.hatch(ctx, x, y, w, h, color);
    }

    private static void cornerMark(VDrawContext ctx, int x, int y, int size, int color, boolean topLeft) {
        CustomModelUiHelper.cornerMark(ctx, x, y, size, color, topLeft);
    }

    /** 真矢量抗锯齿齿轮图标：空心中心环 + 8 齿辐射线。 */
    private static void gearGlyph(VDrawContext ctx, int x, int y, int size, int color) {
        float cx = x + size * 0.5F;
        float cy = y + size * 0.5F;
        float ringR = size * 0.20F;
        float innerTooth = ringR + 0.4F;
        float outerTooth = size * 0.36F;
        try (HudCanvas hud = HudCanvas.of(ctx)) {
            hud.strokeCircle(cx, cy, ringR, 1.4F, color);
            for (int i = 0; i < 8; i++) {
                double ang = i * (Math.PI * 0.25D);
                float cos = (float) Math.cos(ang);
                float sin = (float) Math.sin(ang);
                hud.line(cx + cos * innerTooth, cy + sin * innerTooth,
                        cx + cos * outerTooth, cy + sin * outerTooth, 1.6F, color);
            }
        }
    }

    // ------------------------------------------------------------------ 交互

    private static boolean inside(int mx, int my, int x, int y, int w, int h) {
        return SlateUi.inside(mx, my, x, y, w, h);
    }

    private int cardAt(int mx, int my) {
        int base = page * PER_PAGE;
        for (int i = 0; i < PER_PAGE; i++) {
            int index = base + i;
            if (index >= view.size()) {
                break;
            }
            int x = GRID_X + (i % CARD_COLS) * (CARD_W + CARD_GAP_X);
            int y = GRID_Y + (i / CARD_COLS) * (CARD_H + CARD_GAP_Y);
            if (inside(mx, my, x, y, CARD_W, CARD_H)) {
                return index;
            }
        }
        return -1;
    }

    private void updateHover(double mouseX, double mouseY) {
        int mx = (int) Math.floor(mouseX) - panelX;
        int my = (int) Math.floor(mouseY) - panelY;
        int next = HOVER_NONE;
        if (mx >= 0 && my >= 0 && mx < PANEL_W && my < PANEL_H) {
            if (inside(mx, my, GEAR_X, GEAR_Y, GEAR_SIZE, GEAR_SIZE)) {
                next = HOVER_GEAR;
            } else if (inside(mx, my, TEX_X, TEX_Y, TEX_W, TEX_H)) {
                next = HOVER_TEX;
            } else if (inside(mx, my, PREV_X, PG_Y, PG_W, PG_H)) {
                next = HOVER_PREV;
            } else if (inside(mx, my, NEXT_X, PG_Y, PG_W, PG_H)) {
                next = HOVER_NEXT;
            } else {
                int card = cardAt(mx, my);
                if (card >= 0) {
                    next = HOVER_CARD + (card - page * PER_PAGE);
                }
            }
        }
        if (next != hovered) {
            this.hovered = next;
            trackCardHover(next);
        }
    }

    /** 悬停移出时按 {@code hover_fadeout} 实际长度记录淡出窗口。 */
    private void trackCardHover(int next) {
        int card = next >= HOVER_CARD ? next - HOVER_CARD : -1;
        if (card == lastHoverCard) {
            return;
        }
        if (lastHoverCard >= 0) {
            int index = page * PER_PAGE + lastHoverCard;
            if (index < view.size()) {
                ModelRuntime runtime = CustomModelManager.cardRuntime(
                        CustomModelManager.cardStateId(view.get(index)));
                this.cardFadeSeconds = runtime == null ? 0.0F : runtime.clipLength("hover_fadeout");
                this.cardFadeStart = System.currentTimeMillis();
                this.cardFadeIndex = this.cardFadeSeconds > 0.0F ? lastHoverCard : -1;
            }
        }
        this.lastHoverCard = card;
    }

    private boolean click(UiWidget self, double mouseX, double mouseY, int button) {
        if (button != 0) {
            return false;
        }
        int mx = (int) Math.floor(mouseX) - panelX;
        int my = (int) Math.floor(mouseY) - panelY;
        if (mx < 0 || my < 0 || mx >= PANEL_W || my >= PANEL_H) {
            return false;
        }
        // 搜索框是原版控件、排在铺满屏幕的这块之后：这里必须放行，否则它永远收不到点击
        if (inside(mx, my, SEARCH_X, SEARCH_Y, SEARCH_W, SEARCH_H)) {
            return false;
        }
        if (inside(mx, my, GEAR_X, GEAR_Y, GEAR_SIZE, GEAR_SIZE)) {
            ActionPreviewScreen.open();
            return true;
        }
        if (inside(mx, my, TEX_X, TEX_Y, TEX_W, TEX_H)) {
            cycleTexture();
            return true;
        }
        if (inside(mx, my, PREV_X, PG_Y, PG_W, PG_H)) {
            turnPage(-1);
            return true;
        }
        if (inside(mx, my, NEXT_X, PG_Y, PG_W, PG_H)) {
            turnPage(1);
            return true;
        }
        int card = cardAt(mx, my);
        if (card >= 0) {
            select(view.get(card));
            return true;
        }
        return false;
    }

    /** 点卡片：只切模型，不跳页。写配置会触发异步重载，展示位跟着换成新模型。 */
    private void select(String file) {
        CustomModelModule module = CustomModelModule.INSTANCE;
        if (module == null || file == null || file.isEmpty() || file.equals(module.model.get())) {
            return;
        }
        module.model.set(file);
    }

    /** 贴图按钮：在模型自带的贴图之间循环；只有一个贴图时什么都不做。 */
    private void cycleTexture() {
        List<String> names = CustomModelManager.textureNames();
        if (names.size() <= 1) {
            return;
        }
        String active = CustomModelManager.activeTexture();
        int index = names.indexOf(active);
        CustomModelManager.selectTexture(names.get((index + 1) % names.size()));
    }

    private void turnPage(int step) {
        int pages = pageCount();
        int next = Math.max(0, Math.min(pages - 1, this.page + step));
        if (next == this.page) {
            return;
        }
        this.page = next;
        // 翻页后上一页的实例没人用了：留着白占内存，而重建代价与首次加载相同
        retainPageCards();
        this.cardEnterStart = System.currentTimeMillis();
    }

    /** 将当前页文件交给后台预建（已就绪/解析中/失败的文件自动跳过）。 */
    private void ensurePageCards() {
        pageFiles.clear();
        int base = page * PER_PAGE;
        for (int i = 0; i < PER_PAGE && base + i < view.size(); i++) {
            pageFiles.add(view.get(base + i));
        }
        CustomModelManager.prebuildCards(pageFiles);
    }

    /** 只保留当前页的卡片实例；顺带清掉它们的渲染状态，编号变了要重建。 */
    private void retainPageCards() {
        Set<String> keep = new HashSet<>();
        List<String> pageFiles = new ArrayList<>();
        int base = page * PER_PAGE;
        for (int i = 0; i < PER_PAGE && base + i < view.size(); i++) {
            String file = view.get(base + i);
            keep.add(file);
            pageFiles.add(file);
        }
        // 先把这一页的模型丢给后台线程解析：翻页那一帧就能出图，不用等十帧逐张补齐
        CustomModelManager.prebuildCards(pageFiles);
        CustomModelManager.retainCards(keep);
        cardStates.keySet().retainAll(keep);
        cardAnimations.keySet().retainAll(keep);
        this.lastHoverCard = -1;
        this.cardFadeIndex = -1;
        this.cardFadeSeconds = 0.0F;
    }

    private boolean wheel(UiWidget self, double mouseX, double mouseY, double amount) {
        if (pageCount() <= 1 || amount == 0.0D) {
            return false;
        }
        turnPage(amount > 0.0D ? -1 : 1);
        return true;
    }

}
