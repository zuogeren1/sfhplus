package me.zuogeren.slimefunhelperplus.module.afkbot;

import java.util.List;
import me.matl114.gui.GenericScreen;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.zuogeren.slimefunhelperplus.ui.UiWidget;
import me.zuogeren.slimefunhelperplus.ui.SlateUi;
import me.zuogeren.slimefunhelperplus.ui.SmoothScroll;
import me.zuogeren.slimefunhelperplus.util.hud.HudCanvas;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * 多小号后台挂机管理界面：左侧为小号列表与快捷启停，右侧可在「控制与日志」与「编辑配置」之间切换。
 */
public final class AfkBotManagerScreen extends GenericScreen {
    private enum RightTab {
        CONTROL,
        EDIT
    }

    private static final int PANEL_W = 468;
    private static final int PANEL_H = 286;
    private static final int VEIL = 0x90000000;

    private static final int TOP_H = 30;
    private static final int BTN_ADD_X = 278;
    private static final int BTN_START_ALL_X = 330;
    private static final int BTN_STOP_ALL_X = 386;
    private static final int BTN_CLOSE_X = 442;
    private static final int TOP_BTN_Y = 6;
    private static final int TOP_BTN_H = 18;

    private static final int LIST_X = 8;
    private static final int LIST_Y = 38;
    private static final int LIST_W = 160;
    private static final int LIST_H = 240;
    private static final int CARD_X_PAD = 4;
    private static final int CARD_W = LIST_W - 12;
    private static final int CARD_H = 38;
    private static final int CARD_GAP = 4;
    private static final int CARD_TOGGLE_W = 28;
    private static final int CARD_TOGGLE_H = 14;

    static final int RIGHT_X = 176;
    static final int RIGHT_Y = 38;
    static final int RIGHT_W = 284;
    private static final int RIGHT_H = 240;
    private static final int SUBHEADER_H = 26;

    private static final int TAB_CTRL_X = RIGHT_X + 6;
    private static final int TAB_CTRL_W = 66;
    private static final int TAB_EDIT_X = RIGHT_X + 76;
    private static final int TAB_EDIT_W = 56;
    private static final int SUB_BTN_Y = RIGHT_Y + 4;
    private static final int SUB_BTN_H = 18;
    private static final int BTN_TOGGLE_SEL_X = RIGHT_X + RIGHT_W - 96;
    private static final int BTN_TOGGLE_SEL_W = 42;
    private static final int BTN_DELETE_X = RIGHT_X + RIGHT_W - 50;
    private static final int BTN_DELETE_W = 44;

    private static final int STATUS_BOX_X = RIGHT_X + 6;
    private static final int STATUS_BOX_Y = RIGHT_Y + 32;
    private static final int STATUS_BOX_W = RIGHT_W - 12;
    private static final int STATUS_BOX_H = 46;

    private static final int CHAT_INPUT_X = RIGHT_X + 6;
    private static final int CHAT_INPUT_Y = RIGHT_Y + 212;
    private static final int CHAT_INPUT_W = 218;
    private static final int CHAT_INPUT_H = 20;
    private static final int CHAT_SEND_X = RIGHT_X + 228;
    private static final int CHAT_SEND_W = 50;

    static final int COLOR_ONLINE = 0xFF8EF05B;
    static final int COLOR_CONNECTING = 0xFF56CCF2;
    static final int COLOR_WAITING = 0xFFFFC154;
    static final int COLOR_IDLE = SlateUi.INK_DIM;
    static final int COLOR_DANGER = SlateUi.ERR;

    private static @Nullable String lastSelectedBotId;

    private final AfkBotModule module;
    private final AfkBotLogView logView = new AfkBotLogView();
    private final AfkBotFormPanel formPanel;

    private int panelX;
    private int panelY;

    private @Nullable String selectedBotId;
    private RightTab rightTab = RightTab.CONTROL;
    private boolean creatingNew = false;
    private boolean deleteConfirmArmed = false;

    private final SmoothScroll listScroll = new SmoothScroll();
    private String chatDraft = "";
    private EditBox chatBox;

    public AfkBotManagerScreen(AfkBotModule module) {
        super(Component.literal("AfkBot Manager"), PANEL_W, PANEL_H);
        this.module = module;
        this.formPanel = new AfkBotFormPanel(this, module);
        ensureValidSelection();
    }

    public static void open() {
        AfkBotModule mod = AfkBotModule.INSTANCE;
        if (mod == null) {
            return;
        }
        if (HostScreens.current() instanceof AfkBotManagerScreen) {
            return;
        }
        HostScreens.open(new AfkBotManagerScreen(mod));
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

    @Override
    public void removed() {
        lastSelectedBotId = selectedBotId;
        super.removed();
    }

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
        rebuildEditBoxes();
    }

    private void rebuildEditBoxes() {
        removeFormWidget(chatBox);

        chatBox = HostControls.submitEditBox(
                panelX + CHAT_INPUT_X + 5,
                panelY + CHAT_INPUT_Y + 6,
                CHAT_INPUT_W - 10,
                256,
                this::sendChatDraft);
        chatBox.setHint(Component.literal("输入消息或 /命令，按 Enter 发送"));
        chatBox.setTextColor(SlateUi.INK);
        HostControls.setValueQuietly(chatBox, chatDraft, text -> chatDraft = text == null ? "" : text);
        addRenderableWidget(chatBox);

        formPanel.rebuildEditBoxes(panelX, panelY);
        syncEditBoxVisibility();
    }

    void addFormWidget(EditBox box) {
        addRenderableWidget(box);
    }

    void removeFormWidget(@Nullable EditBox box) {
        if (box != null) {
            removeWidget(box);
        }
    }

    void syncEditBoxVisibility() {
        boolean showControl = !creatingNew && rightTab == RightTab.CONTROL && selectedSession() != null;
        boolean showEdit = creatingNew || rightTab == RightTab.EDIT;
        setBoxVisible(chatBox, showControl);
        formPanel.syncVisibility(showEdit);
    }

    static void setBoxVisible(@Nullable EditBox box, boolean visible) {
        if (box == null) {
            return;
        }
        box.setVisible(visible);
        box.active = visible;
        if (!visible) {
            box.setFocused(false);
        }
    }

    private void ensureValidSelection() {
        List<AfkBotSession> list = module.manager.listSessions();
        if (list.isEmpty()) {
            selectedBotId = null;
            if (!creatingNew) {
                beginCreateNew();
            }
            return;
        }
        if (selectedBotId == null && lastSelectedBotId != null) {
            AfkBotSession restored = module.manager.findSession(lastSelectedBotId);
            if (restored != null) {
                selectedBotId = restored.botId();
            }
        }
        if (selectedBotId != null && module.manager.findSession(selectedBotId) == null) {
            selectedBotId = null;
        }
        if (selectedBotId == null) {
            selectedBotId = list.get(0).botId();
        }
    }

    private @Nullable AfkBotSession selectedSession() {
        if (selectedBotId == null) {
            return null;
        }
        return module.manager.findSession(selectedBotId);
    }

    private void selectBot(String botId) {
        selectedBotId = botId;
        lastSelectedBotId = botId;
        creatingNew = false;
        formPanel.closeIasPicker();
        deleteConfirmArmed = false;
        logView.resetScroll();
        formPanel.clearFeedback();
        if (rightTab == RightTab.EDIT) {
            loadFormFromSelected();
        }
        syncEditBoxVisibility();
    }

    private void beginCreateNew() {
        creatingNew = true;
        rightTab = RightTab.EDIT;
        deleteConfirmArmed = false;
        formPanel.loadNewDraft();
        syncEditBoxVisibility();
    }

    private void loadFormFromSelected() {
        AfkBotSession sel = selectedSession();
        if (sel == null) {
            beginCreateNew();
            return;
        }
        creatingNew = false;
        formPanel.loadFromProfile(sel.profile());
        syncEditBoxVisibility();
    }

    void onFormSaved(AfkBotSession saved, boolean startAfterSave, String msg, int color) {
        selectedBotId = saved.botId();
        lastSelectedBotId = saved.botId();
        creatingNew = false;
        if (startAfterSave) {
            module.manager.startBot(saved.botId(), null);
            rightTab = RightTab.CONTROL;
        } else if (rightTab == RightTab.EDIT) {
            loadFormFromSelected();
            formPanel.setFeedback(msg, color);
        }
        syncEditBoxVisibility();
    }

    void onFormCancelled() {
        creatingNew = false;
        ensureValidSelection();
        rightTab = RightTab.CONTROL;
        syncEditBoxVisibility();
    }

    private void sendChatDraft() {
        AfkBotSession sel = selectedSession();
        if (sel == null) {
            return;
        }
        String text = chatDraft == null ? "" : chatDraft.trim();
        if (text.isEmpty()) {
            return;
        }
        if (sel.sendChat(text)) {
            chatDraft = "";
            if (chatBox != null) {
                HostControls.setValueQuietly(chatBox, "", t -> chatDraft = t == null ? "" : t);
            }
            logView.resetScroll();
        } else {
            formPanel.setFeedback("小号当前不在线，无法发送消息", COLOR_DANGER);
        }
    }

    // ---------- 绘制 ----------

    private void paint(UiWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        ensureValidSelection();
        syncEditBoxVisibility();

        SlateUi.backdrop(ctx, this.width, this.height, VEIL);

        int px = panelX;
        int py = panelY;
        int mx = mouseX - px;
        int my = mouseY - py;

        SlateUi.window(ctx, px, py, PANEL_W, PANEL_H);
        SlateUi.headerBar(ctx, px, py, PANEL_W, TOP_H);

        paintTopBar(ctx, px, py, mx, my);
        paintBotList(ctx, px, py, mx, my);
        paintRightPane(ctx, px, py, mx, my);
    }

    private void paintTopBar(VDrawContext ctx, int px, int py, int mx, int my) {
        SlateUi.dot(ctx, px + 12, py + TOP_H * 0.5F, 3.0F, SlateUi.ACCENT);
        SlateUi.text(ctx, "AFK BOT", px + 20, py + 11, SlateUi.ACCENT);
        int xAfter = px + 20 + SlateUi.textWidth("AFK BOT");
        SlateUi.text(ctx, " · 多小号管理", xAfter, py + 11, SlateUi.INK);

        String summary = "在线 " + module.manager.onlineCount()
                + " / 运行 " + module.manager.runningCount()
                + " / 共 " + module.manager.totalCount();
        int sumX = xAfter + SlateUi.textWidth(" · 多小号管理") + 10;
        SlateUi.text(ctx, summary, sumX, py + 11, SlateUi.INK2);

        drawChipBtn(ctx, px + BTN_ADD_X, py + TOP_BTN_Y, 48, TOP_BTN_H, "+ 新增",
                creatingNew, inside(mx, my, BTN_ADD_X, TOP_BTN_Y, 48, TOP_BTN_H));
        drawChipBtn(ctx, px + BTN_START_ALL_X, py + TOP_BTN_Y, 52, TOP_BTN_H, "全部启动",
                false, inside(mx, my, BTN_START_ALL_X, TOP_BTN_Y, 52, TOP_BTN_H));
        drawDangerBtn(ctx, px + BTN_STOP_ALL_X, py + TOP_BTN_Y, 52, TOP_BTN_H, "全部停止",
                inside(mx, my, BTN_STOP_ALL_X, TOP_BTN_Y, 52, TOP_BTN_H));
        SlateUi.button(ctx, px + BTN_CLOSE_X, py + TOP_BTN_Y, 20, TOP_BTN_H, "×",
                SlateUi.Tone.SUBTLE, inside(mx, my, BTN_CLOSE_X, TOP_BTN_Y, 20, TOP_BTN_H), true);
    }

    private void paintBotList(VDrawContext ctx, int px, int py, int mx, int my) {
        int lx = px + LIST_X;
        int ly = py + LIST_Y;
        SlateUi.card(ctx, lx, ly, LIST_W, LIST_H);

        List<AfkBotSession> bots = module.manager.listSessions();
        if (bots.isEmpty()) {
            SlateUi.text(ctx, "暂无小号，点右上「+ 新增」", lx + 12, ly + 18, SlateUi.INK2);
            return;
        }

        int contentH = bots.size() * (CARD_H + CARD_GAP) - CARD_GAP + 8;
        int maxScroll = Math.max(0, contentH - LIST_H);
        listScroll.update(maxScroll, true);
        int scrollPx = listScroll.intValue();

        ctx.enableScissor(lx + 1, ly + 1, lx + LIST_W - 1, ly + LIST_H - 1);
        try {
            int startY = ly + 4 - scrollPx;
            for (int i = 0; i < bots.size(); i++) {
                AfkBotSession bot = bots.get(i);
                int cy = startY + i * (CARD_H + CARD_GAP);
                if (cy + CARD_H < ly || cy > ly + LIST_H) {
                    continue;
                }
                int cx = lx + CARD_X_PAD;
                boolean selected = !creatingNew && bot.botId().equals(selectedBotId);
                boolean hovered = inside(mx, my, LIST_X + CARD_X_PAD, cy - py, CARD_W, CARD_H)
                        && my >= LIST_Y && my < LIST_Y + LIST_H;

                int stateColor = colorForState(bot.state());
                int bg = selected ? SlateUi.ROW_SELECTED : (hovered ? SlateUi.ROW_HOVER : SlateUi.FIELD_BG);
                int border = selected ? SlateUi.ACCENT_BORDER : (hovered ? SlateUi.BORDER_STRONG : SlateUi.BORDER);
                try (HudCanvas hud = HudCanvas.of(ctx)) {
                    hud.fillRoundedRect(cx, cy, CARD_W, CARD_H, SlateUi.BTN_R, bg);
                    hud.strokeRoundedRect(cx, cy, CARD_W, CARD_H, SlateUi.BTN_R, 1.0F, border);
                    hud.fillRoundedRect(cx + 1.0F, cy + 4.0F, 2.5F, CARD_H - 8.0F, 1.25F, stateColor);
                }

                SlateUi.marqueeText(ctx, bot.botId(), cx + 8, cy + 6, CARD_W - 44, SlateUi.INK);

                boolean running = bot.isActiveOrQueued();
                int tx = cx + CARD_W - CARD_TOGGLE_W - 4;
                int ty = cy + 4;
                boolean toggleHover = inside(mx, my, tx - px, ty - py, CARD_TOGGLE_W, CARD_TOGGLE_H)
                        && my >= LIST_Y && my < LIST_Y + LIST_H;
                if (running) {
                    drawDangerBtn(ctx, tx, ty, CARD_TOGGLE_W, CARD_TOGGLE_H, "停", toggleHover);
                } else {
                    SlateUi.button(ctx, tx, ty, CARD_TOGGLE_W, CARD_TOGGLE_H, "启",
                            SlateUi.Tone.SUCCESS, toggleHover, true);
                }

                String badge = shortStateBadge(bot);
                int badgeW = SlateUi.textWidth(badge);
                SlateUi.marqueeText(ctx, bot.profile().accountDisplay(), cx + 8, cy + 23,
                        Math.max(20, CARD_W - badgeW - 14), SlateUi.INK2);
                SlateUi.textRight(ctx, badge, cx + CARD_W - 5, cy + 23, stateColor);
            }
        } finally {
            ctx.disableScissor();
        }

        if (maxScroll > 0) {
            SlateUi.scrollbar(ctx, lx + LIST_W - 5, ly + 4, LIST_H - 8, scrollPx, contentH, LIST_H);
        }
    }

    private void paintRightPane(VDrawContext ctx, int px, int py, int mx, int my) {
        int rx = px + RIGHT_X;
        int ry = py + RIGHT_Y;
        SlateUi.card(ctx, rx, ry, RIGHT_W, RIGHT_H);
        SlateUi.divider(ctx, rx + 1, ry + SUBHEADER_H, RIGHT_W - 2);

        if (creatingNew) {
            SlateUi.dot(ctx, rx + 11, ry + 13, 2.5F, SlateUi.ACCENT);
            SlateUi.text(ctx, "新增后台挂机小号", rx + 18, ry + 9, SlateUi.INK);
            formPanel.paint(ctx, px, py, mx, my);
            return;
        }

        AfkBotSession sel = selectedSession();
        if (sel == null) {
            SlateUi.text(ctx, "请选择左侧小号，或点击右上角「+ 新增」", rx + 12, ry + 44, SlateUi.INK2);
            return;
        }

        SlateUi.tab(ctx, px + TAB_CTRL_X, py + SUB_BTN_Y, TAB_CTRL_W, SUB_BTN_H, "控制与日志",
                rightTab == RightTab.CONTROL, inside(mx, my, TAB_CTRL_X, SUB_BTN_Y, TAB_CTRL_W, SUB_BTN_H));
        SlateUi.tab(ctx, px + TAB_EDIT_X, py + SUB_BTN_Y, TAB_EDIT_W, SUB_BTN_H, "编辑配置",
                rightTab == RightTab.EDIT, inside(mx, my, TAB_EDIT_X, SUB_BTN_Y, TAB_EDIT_W, SUB_BTN_H));

        boolean running = sel.isActiveOrQueued();
        boolean toggleHover = inside(mx, my, BTN_TOGGLE_SEL_X, SUB_BTN_Y, BTN_TOGGLE_SEL_W, SUB_BTN_H);
        if (running) {
            drawDangerBtn(ctx, px + BTN_TOGGLE_SEL_X, py + SUB_BTN_Y, BTN_TOGGLE_SEL_W, SUB_BTN_H, "停止", toggleHover);
        } else {
            drawAccentBtn(ctx, px + BTN_TOGGLE_SEL_X, py + SUB_BTN_Y, BTN_TOGGLE_SEL_W, SUB_BTN_H, "启动", toggleHover);
        }
        boolean delHover = inside(mx, my, BTN_DELETE_X, SUB_BTN_Y, BTN_DELETE_W, SUB_BTN_H);
        drawDangerBtn(
                ctx,
                px + BTN_DELETE_X,
                py + SUB_BTN_Y,
                BTN_DELETE_W,
                SUB_BTN_H,
                deleteConfirmArmed ? "确认删" : "删除",
                delHover || deleteConfirmArmed);

        if (rightTab == RightTab.CONTROL) {
            paintControlTab(ctx, px, py, mx, my, sel);
        } else {
            formPanel.paint(ctx, px, py, mx, my);
        }
    }

    private void paintControlTab(VDrawContext ctx, int px, int py, int mx, int my, AfkBotSession sel) {
        int sx = px + STATUS_BOX_X;
        int sy = py + STATUS_BOX_Y;
        SlateUi.insetBox(ctx, sx, sy, STATUS_BOX_W, STATUS_BOX_H, SlateUi.BORDER);

        String stateStr = sel.state().label();
        if (sel.state() == AfkBotSession.State.ONLINE) {
            stateStr += " (" + formatDuration(sel.onlineSeconds()) + ")";
        } else if (sel.state() == AfkBotSession.State.QUEUED) {
            stateStr += " (" + sel.queuedSecondsLeft() + "s)";
        } else if (sel.state() == AfkBotSession.State.RECONNECTING) {
            stateStr += " (" + sel.reconnectSecondsLeft() + "s)";
        }
        SlateUi.text(ctx, "状态: ", sx + 6, sy + 5, SlateUi.INK2);
        SlateUi.text(ctx, stateStr, sx + 34, sy + 5, colorForState(sel.state()));

        if (sel.state() == AfkBotSession.State.ONLINE) {
            String hp = "HP " + String.format("%.1f", sel.lastHealth());
            SlateUi.textRight(ctx, hp, sx + STATUS_BOX_W - 6, sy + 5, COLOR_DANGER);
        }

        SlateUi.marqueeText(ctx, "账号: " + sel.accountSummary(), sx + 6, sy + 19, STATUS_BOX_W - 12, SlateUi.INK);

        String thirdLine;
        int thirdColor = SlateUi.INK2;
        String err = sel.lastError();
        if (sel.state() == AfkBotSession.State.ONLINE) {
            String addr = sel.activeAddress() == null ? "未知" : sel.activeAddress();
            thirdLine = "服: " + addr + "  |  坐标: " + sel.positionText();
        } else if (err != null && !err.isBlank()) {
            thirdLine = "最近信息: " + err;
            thirdColor = COLOR_WAITING;
        } else {
            String preview = sel.previewResolvedAddress(null);
            thirdLine = "目标服: " + (preview == null || preview.isBlank() ? "跟随主客户端当前服" : preview);
        }
        SlateUi.marqueeText(ctx, thirdLine, sx + 6, sy + 33, STATUS_BOX_W - 12, thirdColor);

        logView.paint(ctx, px, py, mx, my, sel);

        int cx = px + CHAT_INPUT_X;
        int cy = py + CHAT_INPUT_Y;
        boolean focused = chatBox != null && chatBox.isFocused();
        SlateUi.searchBox(ctx, cx, cy, CHAT_INPUT_W, CHAT_INPUT_H, focused,
                inside(mx, my, CHAT_INPUT_X, CHAT_INPUT_Y, CHAT_INPUT_W, CHAT_INPUT_H));

        boolean canSend = sel.state() == AfkBotSession.State.ONLINE;
        boolean sendHover = inside(mx, my, CHAT_SEND_X, CHAT_INPUT_Y, CHAT_SEND_W, CHAT_INPUT_H);
        SlateUi.button(ctx, px + CHAT_SEND_X, cy, CHAT_SEND_W, CHAT_INPUT_H,
                canSend ? "发送" : "未在线", SlateUi.Tone.PRIMARY, sendHover, canSend);
    }

    static void drawChipBtn(
            VDrawContext ctx, int x, int y, int w, int h, String label, boolean active, boolean hovered) {
        SlateUi.button(ctx, x, y, w, h, label, active ? SlateUi.Tone.ACCENT : SlateUi.Tone.SECONDARY, hovered, true);
    }

    static void drawAccentBtn(VDrawContext ctx, int x, int y, int w, int h, String label, boolean hovered) {
        SlateUi.button(ctx, x, y, w, h, label, SlateUi.Tone.PRIMARY, hovered, true);
    }

    static void drawDangerBtn(VDrawContext ctx, int x, int y, int w, int h, String label, boolean hovered) {
        SlateUi.button(ctx, x, y, w, h, label, SlateUi.Tone.DANGER, hovered, true);
    }

    // ---------- 交互 ----------

    private boolean click(UiWidget self, double mouseX, double mouseY, int button) {
        if (button != 0) {
            return false;
        }
        int mx = (int) mouseX - panelX;
        int my = (int) mouseY - panelY;
        if (mx < 0 || my < 0 || mx >= PANEL_W || my >= PANEL_H) {
            return false;
        }

        if (inside(mx, my, BTN_CLOSE_X, TOP_BTN_Y, 20, TOP_BTN_H)) {
            HostScreens.close();
            return true;
        }
        if (inside(mx, my, BTN_ADD_X, TOP_BTN_Y, 48, TOP_BTN_H)) {
            beginCreateNew();
            return true;
        }
        if (inside(mx, my, BTN_START_ALL_X, TOP_BTN_Y, 52, TOP_BTN_H)) {
            deleteConfirmArmed = false;
            module.manager.startAll(null);
            return true;
        }
        if (inside(mx, my, BTN_STOP_ALL_X, TOP_BTN_Y, 52, TOP_BTN_H)) {
            deleteConfirmArmed = false;
            module.manager.stopAll(false);
            if (module.enable.get()) {
                module.enable.set(false);
            }
            return true;
        }

        // 左侧小号列表点击
        if (inside(mx, my, LIST_X, LIST_Y, LIST_W, LIST_H)) {
            deleteConfirmArmed = false;
            List<AfkBotSession> bots = module.manager.listSessions();
            int relY = my - LIST_Y - 4 + listScroll.intValue();
            if (relY >= 0) {
                int stride = CARD_H + CARD_GAP;
                int idx = relY / stride;
                int offsetInCard = relY % stride;
                if (idx < bots.size() && offsetInCard < CARD_H) {
                    AfkBotSession bot = bots.get(idx);
                    int toggleX = LIST_X + CARD_X_PAD + CARD_W - CARD_TOGGLE_W - 4;
                    if (mx >= toggleX && mx < toggleX + CARD_TOGGLE_W && offsetInCard >= 4 && offsetInCard < 4 + CARD_TOGGLE_H) {
                        if (bot.isActiveOrQueued()) {
                            module.manager.stopBot(bot.botId(), false);
                        } else {
                            module.manager.startBot(bot.botId(), null);
                        }
                        selectBot(bot.botId());
                        return true;
                    }
                    selectBot(bot.botId());
                    return true;
                }
            }
            return true;
        }

        // 右侧区域
        if (!inside(mx, my, RIGHT_X, RIGHT_Y, RIGHT_W, RIGHT_H)) {
            return false;
        }

        if (!creatingNew) {
            AfkBotSession sel = selectedSession();
            if (sel != null) {
                if (inside(mx, my, TAB_CTRL_X, SUB_BTN_Y, TAB_CTRL_W, SUB_BTN_H)) {
                    deleteConfirmArmed = false;
                    formPanel.closeIasPicker();
                    rightTab = RightTab.CONTROL;
                    syncEditBoxVisibility();
                    return true;
                }
                if (inside(mx, my, TAB_EDIT_X, SUB_BTN_Y, TAB_EDIT_W, SUB_BTN_H)) {
                    deleteConfirmArmed = false;
                    rightTab = RightTab.EDIT;
                    loadFormFromSelected();
                    return true;
                }
                if (inside(mx, my, BTN_TOGGLE_SEL_X, SUB_BTN_Y, BTN_TOGGLE_SEL_W, SUB_BTN_H)) {
                    deleteConfirmArmed = false;
                    if (sel.isActiveOrQueued()) {
                        module.manager.stopBot(sel.botId(), false);
                    } else {
                        module.manager.startBot(sel.botId(), null);
                    }
                    return true;
                }
                if (inside(mx, my, BTN_DELETE_X, SUB_BTN_Y, BTN_DELETE_W, SUB_BTN_H)) {
                    if (!deleteConfirmArmed) {
                        deleteConfirmArmed = true;
                        return true;
                    }
                    deleteConfirmArmed = false;
                    module.manager.deleteBot(sel.botId());
                    selectedBotId = null;
                    ensureValidSelection();
                    if (rightTab == RightTab.EDIT && !creatingNew) {
                        loadFormFromSelected();
                    }
                    syncEditBoxVisibility();
                    return true;
                }
            }
        }

        deleteConfirmArmed = false;

        if (!creatingNew && rightTab == RightTab.CONTROL) {
            AfkBotSession sel = selectedSession();
            if (sel == null) {
                return false;
            }
            if (inside(mx, my, CHAT_INPUT_X, CHAT_INPUT_Y, CHAT_INPUT_W, CHAT_INPUT_H)) {
                return false;
            }
            if (logView.handleClick(mx, my, sel)) {
                return true;
            }
            if (inside(mx, my, CHAT_SEND_X, CHAT_INPUT_Y, CHAT_SEND_W, CHAT_INPUT_H)) {
                sendChatDraft();
                return true;
            }
            return false;
        }

        return formPanel.handleClick(mx, my, creatingNew, selectedSession());
    }

    private boolean wheel(UiWidget self, double mouseX, double mouseY, double amount) {
        if (amount == 0.0D) {
            return false;
        }
        int mx = (int) mouseX - panelX;
        int my = (int) mouseY - panelY;
        int delta = amount > 0.0D ? -1 : 1;

        if (inside(mx, my, LIST_X, LIST_Y, LIST_W, LIST_H)) {
            int botCount = module.manager.listSessions().size();
            int contentH = botCount == 0 ? 0 : botCount * (CARD_H + CARD_GAP) - CARD_GAP + 8;
            int maxPx = Math.max(0, contentH - LIST_H);
            listScroll.scrollBy(delta * 32.0D, maxPx);
            return true;
        }
        if (!creatingNew && rightTab == RightTab.CONTROL && logView.handleWheel(mx, my, delta)) {
            return true;
        }
        if ((creatingNew || rightTab == RightTab.EDIT) && formPanel.handleWheel(mx, my, delta)) {
            return true;
        }
        return false;
    }

    private static int colorForState(AfkBotSession.State state) {
        return switch (state) {
            case ONLINE -> COLOR_ONLINE;
            case CONNECTING, LOGIN, CONFIGURING -> COLOR_CONNECTING;
            case QUEUED, RECONNECTING -> COLOR_WAITING;
            case IDLE -> COLOR_IDLE;
        };
    }

    private static String shortStateBadge(AfkBotSession bot) {
        return switch (bot.state()) {
            case ONLINE -> "在线 " + formatShortDuration(bot.onlineSeconds());
            case QUEUED -> "排队 " + bot.queuedSecondsLeft() + "s";
            case RECONNECTING -> "重连 " + bot.reconnectSecondsLeft() + "s";
            case CONNECTING -> "连接中";
            case LOGIN -> "登录中";
            case CONFIGURING -> "同步中";
            case IDLE -> "未启动";
        };
    }

    private static String formatShortDuration(long sec) {
        if (sec < 60L) {
            return sec + "s";
        }
        if (sec < 3600L) {
            return (sec / 60L) + "m";
        }
        return (sec / 3600L) + "h";
    }

    private static String formatDuration(long sec) {
        long h = sec / 3600L;
        long m = (sec % 3600L) / 60L;
        long s = sec % 60L;
        return h > 0L
                ? String.format("%d:%02d:%02d", h, m, s)
                : String.format("%02d:%02d", m, s);
    }

    static boolean inside(int mx, int my, int x, int y, int w, int h) {
        return SlateUi.inside(mx, my, x, y, w, h);
    }
}
