package me.zuogeren.slimefunhelperplus.module.afkbot;

import java.util.ArrayList;
import java.util.List;
import me.matl114.gui.GenericScreen;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.renderer.text.TextDrawer;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.zuogeren.slimefunhelperplus.ui.UiWidget;
import me.zuogeren.slimefunhelperplus.ui.SlateUi;
import me.zuogeren.slimefunhelperplus.ui.SmoothScroll;
import me.zuogeren.slimefunhelperplus.util.hud.HudCanvas;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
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

    private static final int RIGHT_X = 176;
    private static final int RIGHT_Y = 38;
    private static final int RIGHT_W = 284;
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

    private static final int LOG_HDR_Y = RIGHT_Y + 83;
    private static final int BTN_CLEAR_LOG_X = RIGHT_X + RIGHT_W - 52;
    private static final int BTN_CLEAR_LOG_W = 46;
    private static final int BTN_CLEAR_LOG_H = 13;

    private static final int LOG_X = RIGHT_X + 6;
    private static final int LOG_Y = RIGHT_Y + 99;
    private static final int LOG_W = RIGHT_W - 12;
    private static final int LOG_H = 108;

    private static final int CHAT_INPUT_X = RIGHT_X + 6;
    private static final int CHAT_INPUT_Y = RIGHT_Y + 212;
    private static final int CHAT_INPUT_W = 218;
    private static final int CHAT_INPUT_H = 20;
    private static final int CHAT_SEND_X = RIGHT_X + 228;
    private static final int CHAT_SEND_W = 50;

    private static final int FORM_LABEL_X = RIGHT_X + 10;
    private static final int FORM_FIELD_X = RIGHT_X + 76;
    private static final int FORM_FIELD_W = 198;
    private static final int FORM_FIELD_H = 18;
    private static final int FORM_ROW_1_Y = RIGHT_Y + 34;
    private static final int FORM_ROW_2_Y = RIGHT_Y + 58;
    private static final int FORM_ROW_3_Y = RIGHT_Y + 82;
    private static final int FORM_ROW_4_Y = RIGHT_Y + 106;
    private static final int FORM_ROW_5_Y = RIGHT_Y + 130;
    private static final int FORM_ROW_6_Y = RIGHT_Y + 154;
    private static final int FORM_FEEDBACK_Y = RIGHT_Y + 178;
    private static final int FORM_SAVE_Y = RIGHT_Y + 198;
    private static final int FORM_BTN_H = 20;

    private static final int IAS_LIST_X = RIGHT_X + 10;
    private static final int IAS_LIST_Y = RIGHT_Y + 84;
    private static final int IAS_LIST_W = RIGHT_W - 20;
    private static final int IAS_LIST_H = 110;
    private static final int IAS_ROW_H = 20;

    private static final int COLOR_ONLINE = 0xFF8EF05B;
    private static final int COLOR_CONNECTING = 0xFF56CCF2;
    private static final int COLOR_WAITING = 0xFFFFC154;
    private static final int COLOR_IDLE = SlateUi.INK_DIM;
    private static final int COLOR_DANGER = SlateUi.ERR;

    private static @Nullable String lastSelectedBotId;

    private final AfkBotModule module;

    private int panelX;
    private int panelY;

    private @Nullable String selectedBotId;
    private RightTab rightTab = RightTab.CONTROL;
    private boolean creatingNew = false;
    private boolean iasPickerOpen = false;
    private boolean deleteConfirmArmed = false;

    private final SmoothScroll listScroll = new SmoothScroll();
    private final SmoothScroll logScrollFromBottom = new SmoothScroll();
    private final SmoothScroll iasScroll = new SmoothScroll();
    private int lastLogMaxScrollPx = 0;
    private List<AfkBotIasHelper.IasAccountInfo> cachedIasAccounts = List.of();

    private String chatDraft = "";
    private String formId = "";
    private AfkBotModule.AccountMode formMode = AfkBotModule.AccountMode.OFFLINE;
    private String formOfflineUser = "";
    private String formIasAccount = "";
    private String formIasPassword = "";
    private String formServerAddr = "";
    private String formJoinCmds = "";
    private boolean formIdAutoLinked = false;
    private String feedbackText = "";
    private int feedbackColor = 0xFFEDEDED;

    private EditBox chatBox;
    private EditBox idBox;
    private EditBox offlineUserBox;
    private EditBox iasAccountBox;
    private EditBox iasPasswordBox;
    private EditBox serverBox;
    private EditBox joinCmdBox;

    public AfkBotManagerScreen(AfkBotModule module) {
        super(Component.literal("AfkBot Manager"), PANEL_W, PANEL_H);
        this.module = module;
        ensureValidSelection();
    }

    public static void open() {
        AfkBotModule mod = AfkBotModule.INSTANCE;
        if (mod == null) {
            return;
        }
        if (ClientUtils.getScreen() instanceof AfkBotManagerScreen) {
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
        removeIfPresent(chatBox);
        removeIfPresent(idBox);
        removeIfPresent(offlineUserBox);
        removeIfPresent(iasAccountBox);
        removeIfPresent(iasPasswordBox);
        removeIfPresent(serverBox);
        removeIfPresent(joinCmdBox);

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

        idBox = createFormBox(FORM_ROW_1_Y, 32, "如 Bot1 / AltA");
        HostControls.setValueQuietly(idBox, formId, text -> {
            formId = text == null ? "" : text;
            formIdAutoLinked = false;
        });

        offlineUserBox = createFormBox(FORM_ROW_3_Y, 16, "离线游戏名 (1~16字符)");
        HostControls.setValueQuietly(offlineUserBox, formOfflineUser, text -> formOfflineUser = text == null ? "" : text);

        iasAccountBox = createFormBox(FORM_ROW_3_Y, 64, "IAS 账号名或序号");
        HostControls.setValueQuietly(iasAccountBox, formIasAccount, text -> formIasAccount = text == null ? "" : text);

        iasPasswordBox = createFormBox(FORM_ROW_4_Y, 128, "仅加密账号填写，留空忽略");
        HostControls.setValueQuietly(iasPasswordBox, formIasPassword, text -> formIasPassword = text == null ? "" : text);

        serverBox = createFormBox(FORM_ROW_5_Y, 128, "留空沿用默认配置或当前服");
        HostControls.setValueQuietly(serverBox, formServerAddr, text -> formServerAddr = text == null ? "" : text);

        joinCmdBox = createFormBox(FORM_ROW_6_Y, 256, "多条用 ; 分隔，留空沿用默认");
        HostControls.setValueQuietly(joinCmdBox, formJoinCmds, text -> formJoinCmds = text == null ? "" : text);

        syncEditBoxVisibility();
    }

    private EditBox createFormBox(int rowY, int maxLen, String hint) {
        EditBox box = HostControls.editBox(
                panelX + FORM_FIELD_X + 5,
                panelY + rowY + 5,
                FORM_FIELD_W - 10,
                maxLen,
                hint);
        box.setTextColor(SlateUi.INK);
        addRenderableWidget(box);
        return box;
    }

    private void removeIfPresent(@Nullable EditBox box) {
        if (box != null) {
            removeWidget(box);
        }
    }

    private void syncEditBoxVisibility() {
        boolean showControl = !creatingNew && rightTab == RightTab.CONTROL && selectedSession() != null;
        boolean showEdit = creatingNew || rightTab == RightTab.EDIT;
        boolean showFormFields = showEdit && !iasPickerOpen;
        boolean isIas = formMode == AfkBotModule.AccountMode.IAS;

        setBoxVisible(chatBox, showControl);
        setBoxVisible(idBox, showEdit);
        setBoxVisible(offlineUserBox, showFormFields && !isIas);
        setBoxVisible(iasAccountBox, showFormFields && isIas);
        setBoxVisible(iasPasswordBox, showFormFields && isIas);
        setBoxVisible(serverBox, showFormFields);
        setBoxVisible(joinCmdBox, showFormFields);
    }

    private static void setBoxVisible(@Nullable EditBox box, boolean visible) {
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
        iasPickerOpen = false;
        deleteConfirmArmed = false;
        logScrollFromBottom.reset();
        feedbackText = "";
        if (rightTab == RightTab.EDIT) {
            loadFormFromSelected();
        }
        syncEditBoxVisibility();
    }

    private void beginCreateNew() {
        creatingNew = true;
        rightTab = RightTab.EDIT;
        iasPickerOpen = false;
        deleteConfirmArmed = false;
        feedbackText = "";
        String suggested = module.manager.store().nextAvailableId("Bot");
        formId = suggested;
        formIdAutoLinked = true;
        formMode = AfkBotModule.AccountMode.OFFLINE;
        formOfflineUser = suggested.length() > 16 ? suggested.substring(0, 16) : suggested;
        formIasAccount = "";
        formIasPassword = "";
        formServerAddr = "";
        formJoinCmds = "";
        pushFormValuesToBoxes();
        syncEditBoxVisibility();
    }

    private void loadFormFromSelected() {
        AfkBotSession sel = selectedSession();
        if (sel == null) {
            beginCreateNew();
            return;
        }
        AfkBotProfile p = sel.profile();
        creatingNew = false;
        iasPickerOpen = false;
        formId = p.id;
        formIdAutoLinked = false;
        formMode = p.accountMode == null ? AfkBotModule.AccountMode.OFFLINE : p.accountMode;
        formOfflineUser = p.offlineUsername == null ? "" : p.offlineUsername;
        formIasAccount = p.iasAccount == null ? "" : p.iasAccount;
        formIasPassword = p.iasPassword == null ? "" : p.iasPassword;
        formServerAddr = p.serverAddress == null ? "" : p.serverAddress;
        formJoinCmds = p.joinCommands == null ? "" : p.joinCommands;
        feedbackText = "";
        pushFormValuesToBoxes();
        syncEditBoxVisibility();
    }

    private void pushFormValuesToBoxes() {
        if (idBox != null) {
            HostControls.setValueQuietly(idBox, formId, text -> {
                formId = text == null ? "" : text;
                formIdAutoLinked = false;
            });
            HostControls.setValueQuietly(
                    offlineUserBox, formOfflineUser, text -> formOfflineUser = text == null ? "" : text);
            HostControls.setValueQuietly(
                    iasAccountBox, formIasAccount, text -> formIasAccount = text == null ? "" : text);
            HostControls.setValueQuietly(
                    iasPasswordBox, formIasPassword, text -> formIasPassword = text == null ? "" : text);
            HostControls.setValueQuietly(
                    serverBox, formServerAddr, text -> formServerAddr = text == null ? "" : text);
            HostControls.setValueQuietly(
                    joinCmdBox, formJoinCmds, text -> formJoinCmds = text == null ? "" : text);
        }
    }

    private void saveForm(boolean startAfterSave) {
        AfkBotProfile draft = new AfkBotProfile(
                formId,
                formMode,
                formOfflineUser,
                formIasAccount,
                formIasPassword,
                formServerAddr,
                formJoinCmds);
        try {
            AfkBotSession saved;
            if (creatingNew) {
                saved = module.manager.createBot(draft);
                selectedBotId = saved.botId();
                lastSelectedBotId = saved.botId();
                creatingNew = false;
                iasPickerOpen = false;
                feedbackText = "已新增小号: " + saved.botId();
                feedbackColor = COLOR_ONLINE;
            } else {
                AfkBotSession current = selectedSession();
                if (current == null) {
                    saved = module.manager.createBot(draft);
                } else {
                    boolean wasRunning = current.isActiveOrQueued();
                    saved = module.manager.updateBot(current.botId(), draft);
                    feedbackText = wasRunning ? "已保存（运行中的账号/地址改动将在重启该小号后生效）" : "已保存小号配置";
                    feedbackColor = wasRunning ? COLOR_WAITING : COLOR_ONLINE;
                }
                selectedBotId = saved.botId();
                lastSelectedBotId = saved.botId();
                iasPickerOpen = false;
            }
            if (startAfterSave) {
                module.manager.startBot(saved.botId(), null);
                rightTab = RightTab.CONTROL;
            } else if (rightTab == RightTab.EDIT) {
                String msg = feedbackText;
                int color = feedbackColor;
                loadFormFromSelected();
                feedbackText = msg;
                feedbackColor = color;
            }
            syncEditBoxVisibility();
        } catch (IllegalArgumentException e) {
            feedbackText = e.getMessage() == null ? "配置无效" : e.getMessage();
            feedbackColor = COLOR_DANGER;
        }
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
            logScrollFromBottom.reset();
        } else {
            feedbackText = "小号当前不在线，无法发送消息";
            feedbackColor = COLOR_DANGER;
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
            paintEditForm(ctx, px, py, mx, my);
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
            paintEditForm(ctx, px, py, mx, my);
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

        List<AfkBotSession.ChatLine> chatLines = sel.allChat();
        SlateUi.text(ctx, "聊天与系统日志 (" + chatLines.size() + ")", px + LOG_X, py + LOG_HDR_Y + 2, SlateUi.INK2);
        drawChipBtn(
                ctx,
                px + BTN_CLEAR_LOG_X,
                py + LOG_HDR_Y,
                BTN_CLEAR_LOG_W,
                BTN_CLEAR_LOG_H,
                "清空日志",
                false,
                inside(mx, my, BTN_CLEAR_LOG_X, LOG_HDR_Y, BTN_CLEAR_LOG_W, BTN_CLEAR_LOG_H));

        int lx = px + LOG_X;
        int ly = py + LOG_Y;
        SlateUi.insetBox(ctx, lx, ly, LOG_W, LOG_H, SlateUi.BORDER);

        List<FormattedCharSequence> wrapped = new ArrayList<>();
        var mcFont = Minecraft.getInstance().font;
        int wrapW = LOG_W - 14;
        for (AfkBotSession.ChatLine line : chatLines) {
            Component full = Component.literal("[" + line.time() + "] ")
                    .withStyle(ChatFormatting.GRAY)
                    .append(Component.empty().withStyle(ChatFormatting.WHITE).append(line.component().copy()));
            wrapped.addAll(mcFont.split(full, wrapW));
        }

        int rowH = 10;
        int viewH = Math.max(1, LOG_H - 6);
        int contentH = wrapped.size() * rowH;
        int maxScrollPx = Math.max(0, contentH - viewH);
        lastLogMaxScrollPx = maxScrollPx;
        logScrollFromBottom.update(maxScrollPx, true);
        int fromBottomPx = logScrollFromBottom.intValue();

        if (wrapped.isEmpty()) {
            SlateUi.text(ctx, "暂无日志（小号上线后的聊天与系统消息会记录在此）", lx + 6, ly + 8, SlateUi.INK_DIM);
        } else {
            int topPx = Math.max(0, maxScrollPx - fromBottomPx);
            TextDrawer drawer = SlateUi.font();
            ctx.enableScissor(lx + 1, ly + 1, lx + LOG_W - 1, ly + LOG_H - 1);
            try {
                int first = Math.max(0, topPx / rowH);
                for (int i = first; i < wrapped.size(); i++) {
                    int dy = ly + 3 + i * rowH - topPx;
                    if (dy >= ly + LOG_H) {
                        break;
                    }
                    if (dy + rowH <= ly) {
                        continue;
                    }
                    ctx.drawText(drawer, wrapped.get(i), lx + 5, dy, SlateUi.INK, false);
                }
            } finally {
                ctx.disableScissor();
            }
            if (maxScrollPx > 0) {
                SlateUi.scrollbar(ctx, lx + LOG_W - 5, ly + 3, LOG_H - 6, topPx, contentH, viewH);
            }
        }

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

    private void paintEditForm(VDrawContext ctx, int px, int py, int mx, int my) {
        drawFormRowChrome(ctx, px, py, FORM_ROW_1_Y, "小号名称", idBox);

        SlateUi.text(ctx, "账号模式", px + FORM_LABEL_X, py + FORM_ROW_2_Y + 5, SlateUi.INK2);
        boolean isOffline = formMode == AfkBotModule.AccountMode.OFFLINE;
        SlateUi.tab(ctx, px + FORM_FIELD_X, py + FORM_ROW_2_Y, 64, FORM_FIELD_H, "离线账号",
                isOffline, inside(mx, my, FORM_FIELD_X, FORM_ROW_2_Y, 64, FORM_FIELD_H));
        SlateUi.tab(ctx, px + FORM_FIELD_X + 68, py + FORM_ROW_2_Y, 64, FORM_FIELD_H, "IAS 账号",
                !isOffline, inside(mx, my, FORM_FIELD_X + 68, FORM_ROW_2_Y, 64, FORM_FIELD_H));
        if (!isOffline) {
            String pickLabel = iasPickerOpen ? "返回表单" : "选择IAS ▾";
            drawChipBtn(ctx, px + FORM_FIELD_X + 136, py + FORM_ROW_2_Y, 62, FORM_FIELD_H, pickLabel,
                    iasPickerOpen, inside(mx, my, FORM_FIELD_X + 136, FORM_ROW_2_Y, 62, FORM_FIELD_H));
        }

        if (iasPickerOpen) {
            paintIasPicker(ctx, px, py, mx, my);
            return;
        }

        if (isOffline) {
            drawFormRowChrome(ctx, px, py, FORM_ROW_3_Y, "离线用户名", offlineUserBox);
            SlateUi.text(ctx, "离线模式无需密码；正版验证服请切到「IAS 账号」", px + FORM_FIELD_X, py + FORM_ROW_4_Y + 5, SlateUi.INK2);
        } else {
            drawFormRowChrome(ctx, px, py, FORM_ROW_3_Y, "IAS 账号", iasAccountBox);
            drawFormRowChrome(ctx, px, py, FORM_ROW_4_Y, "IAS 密码", iasPasswordBox);
        }
        drawFormRowChrome(ctx, px, py, FORM_ROW_5_Y, "服务器地址", serverBox);
        drawFormRowChrome(ctx, px, py, FORM_ROW_6_Y, "进服命令", joinCmdBox);

        if (feedbackText != null && !feedbackText.isEmpty()) {
            SlateUi.text(ctx, SlateUi.ellipsis(feedbackText, RIGHT_W - 20), px + FORM_LABEL_X, py + FORM_FEEDBACK_Y + 3, feedbackColor);
        }

        int bx = px + FORM_LABEL_X;
        int by = py + FORM_SAVE_Y;
        drawAccentBtn(ctx, bx, by, 76, FORM_BTN_H, "保存配置",
                inside(mx, my, FORM_LABEL_X, FORM_SAVE_Y, 76, FORM_BTN_H));
        SlateUi.button(ctx, bx + 82, by, 84, FORM_BTN_H, "保存并启动",
                SlateUi.Tone.ACCENT, inside(mx, my, FORM_LABEL_X + 82, FORM_SAVE_Y, 84, FORM_BTN_H), true);
        drawChipBtn(ctx, bx + 172, by, 54, FORM_BTN_H, "取消",
                false, inside(mx, my, FORM_LABEL_X + 172, FORM_SAVE_Y, 54, FORM_BTN_H));
    }

    private void paintIasPicker(VDrawContext ctx, int px, int py, int mx, int my) {
        int ix = px + IAS_LIST_X;
        int iy = py + IAS_LIST_Y;
        SlateUi.insetBox(ctx, ix, iy, IAS_LIST_W, IAS_LIST_H, SlateUi.BORDER);

        if (!AfkBotIasHelper.isIasLoaded()) {
            SlateUi.text(ctx, "未安装 In-Game Account Switcher (ias) 模组", ix + 8, iy + 12, COLOR_WAITING);
            return;
        }
        if (cachedIasAccounts.isEmpty()) {
            SlateUi.text(ctx, "IAS 账号列表为空，请先在 IAS 界面添加账号", ix + 8, iy + 12, SlateUi.INK2);
            return;
        }
        int viewH = Math.max(1, IAS_LIST_H - 4);
        int contentH = cachedIasAccounts.size() * IAS_ROW_H;
        int maxScrollPx = Math.max(0, contentH - viewH);
        iasScroll.update(maxScrollPx, true);
        int scrollPx = iasScroll.intValue();

        ctx.enableScissor(ix + 1, iy + 1, ix + IAS_LIST_W - 1, iy + IAS_LIST_H - 1);
        try {
            int first = Math.max(0, scrollPx / IAS_ROW_H);
            for (int i = first; i < cachedIasAccounts.size(); i++) {
                int ry = iy + 2 + i * IAS_ROW_H - scrollPx;
                if (ry >= iy + IAS_LIST_H) {
                    break;
                }
                if (ry + IAS_ROW_H <= iy) {
                    continue;
                }
                AfkBotIasHelper.IasAccountInfo acc = cachedIasAccounts.get(i);
                boolean hovered = inside(mx, my, IAS_LIST_X + 2, ry - py, IAS_LIST_W - 10, IAS_ROW_H - 2)
                        && my >= IAS_LIST_Y && my < IAS_LIST_Y + IAS_LIST_H;
                boolean current = acc.name().equalsIgnoreCase(formIasAccount);
                SlateUi.rowBg(ctx, ix + 2, ry, IAS_LIST_W - 10, IAS_ROW_H - 2, current, hovered, i % 2 == 1);
                String tag = (acc.online() ? "正版" : "离线") + (acc.requiresPassword() ? " · 加密" : "");
                int tagW = SlateUi.textWidth(tag);
                int nameMaxW = Math.max(24, IAS_LIST_W - 26 - tagW);
                SlateUi.marqueeText(ctx, "#" + acc.index() + " " + acc.name(), ix + 8, ry + 5, nameMaxW,
                        current ? SlateUi.ACCENT : SlateUi.INK);
                SlateUi.textRight(ctx, tag, ix + IAS_LIST_W - 14, ry + 5, acc.online() ? COLOR_ONLINE : SlateUi.INK2);
            }
        } finally {
            ctx.disableScissor();
        }
        if (maxScrollPx > 0) {
            SlateUi.scrollbar(ctx, ix + IAS_LIST_W - 5, iy + 3, IAS_LIST_H - 6, scrollPx, contentH, viewH);
        }
        SlateUi.text(ctx, "点击列表项即可填入 IAS 账号（滚轮翻页）", ix + 2, iy + IAS_LIST_H + 8, SlateUi.INK2);
    }

    private void drawFormRowChrome(VDrawContext ctx, int px, int py, int rowY, String label, @Nullable EditBox box) {
        SlateUi.text(ctx, label, px + FORM_LABEL_X, py + rowY + 5, SlateUi.INK2);
        int fx = px + FORM_FIELD_X;
        int fy = py + rowY;
        boolean focused = box != null && box.isFocused();
        SlateUi.searchBox(ctx, fx, fy, FORM_FIELD_W, FORM_FIELD_H, focused, false);
    }

    private void drawChipBtn(
            VDrawContext ctx, int x, int y, int w, int h, String label, boolean active, boolean hovered) {
        SlateUi.button(ctx, x, y, w, h, label, active ? SlateUi.Tone.ACCENT : SlateUi.Tone.SECONDARY, hovered, true);
    }

    private void drawAccentBtn(VDrawContext ctx, int x, int y, int w, int h, String label, boolean hovered) {
        SlateUi.button(ctx, x, y, w, h, label, SlateUi.Tone.PRIMARY, hovered, true);
    }

    private void drawDangerBtn(VDrawContext ctx, int x, int y, int w, int h, String label, boolean hovered) {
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
            ClientUtils.setScreen(Minecraft.getInstance(), null);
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
                    iasPickerOpen = false;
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
            if (inside(mx, my, BTN_CLEAR_LOG_X, LOG_HDR_Y, BTN_CLEAR_LOG_W, BTN_CLEAR_LOG_H)) {
                sel.clearChatLog();
                logScrollFromBottom.reset();
                return true;
            }
            if (inside(mx, my, CHAT_SEND_X, CHAT_INPUT_Y, CHAT_SEND_W, CHAT_INPUT_H)) {
                sendChatDraft();
                return true;
            }
            return false;
        }

        // 编辑 / 新增表单交互
        if (inside(mx, my, FORM_FIELD_X, FORM_ROW_1_Y, FORM_FIELD_W, FORM_FIELD_H)) {
            return false;
        }
        if (inside(mx, my, FORM_FIELD_X, FORM_ROW_2_Y, 64, FORM_FIELD_H)) {
            formMode = AfkBotModule.AccountMode.OFFLINE;
            iasPickerOpen = false;
            syncEditBoxVisibility();
            return true;
        }
        if (inside(mx, my, FORM_FIELD_X + 68, FORM_ROW_2_Y, 64, FORM_FIELD_H)) {
            formMode = AfkBotModule.AccountMode.IAS;
            syncEditBoxVisibility();
            return true;
        }
        if (formMode == AfkBotModule.AccountMode.IAS
                && inside(mx, my, FORM_FIELD_X + 136, FORM_ROW_2_Y, 62, FORM_FIELD_H)) {
            iasPickerOpen = !iasPickerOpen;
            if (iasPickerOpen) {
                cachedIasAccounts = AfkBotIasHelper.listAccounts();
                iasScroll.reset();
            }
            syncEditBoxVisibility();
            return true;
        }

        if (iasPickerOpen) {
            if (inside(mx, my, IAS_LIST_X, IAS_LIST_Y, IAS_LIST_W, IAS_LIST_H)) {
                int relY = my - IAS_LIST_Y - 2 + iasScroll.intValue();
                int idx = relY / IAS_ROW_H;
                if (relY >= 0 && idx >= 0 && idx < cachedIasAccounts.size()) {
                    AfkBotIasHelper.IasAccountInfo chosen = cachedIasAccounts.get(idx);
                    formIasAccount = chosen.name();
                    if (creatingNew && formIdAutoLinked) {
                        formId = module.manager.store().nextAvailableId(chosen.name());
                    }
                    iasPickerOpen = false;
                    pushFormValuesToBoxes();
                    syncEditBoxVisibility();
                    return true;
                }
            }
            return true;
        }

        // 让输入框自己接收点击焦点
        if (inside(mx, my, FORM_FIELD_X, FORM_ROW_3_Y, FORM_FIELD_W, FORM_FIELD_H)
                || (formMode == AfkBotModule.AccountMode.IAS
                        && inside(mx, my, FORM_FIELD_X, FORM_ROW_4_Y, FORM_FIELD_W, FORM_FIELD_H))
                || inside(mx, my, FORM_FIELD_X, FORM_ROW_5_Y, FORM_FIELD_W, FORM_FIELD_H)
                || inside(mx, my, FORM_FIELD_X, FORM_ROW_6_Y, FORM_FIELD_W, FORM_FIELD_H)) {
            return false;
        }

        if (inside(mx, my, FORM_LABEL_X, FORM_SAVE_Y, 76, FORM_BTN_H)) {
            saveForm(false);
            return true;
        }
        if (inside(mx, my, FORM_LABEL_X + 82, FORM_SAVE_Y, 84, FORM_BTN_H)) {
            saveForm(true);
            return true;
        }
        if (inside(mx, my, FORM_LABEL_X + 172, FORM_SAVE_Y, 54, FORM_BTN_H)) {
            creatingNew = false;
            feedbackText = "";
            ensureValidSelection();
            rightTab = RightTab.CONTROL;
            syncEditBoxVisibility();
            return true;
        }
        return false;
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
        if (!creatingNew && rightTab == RightTab.CONTROL && inside(mx, my, LOG_X, LOG_Y, LOG_W, LOG_H)) {
            logScrollFromBottom.scrollBy(-delta * 30.0D, lastLogMaxScrollPx);
            return true;
        }
        if ((creatingNew || rightTab == RightTab.EDIT)
                && iasPickerOpen
                && inside(mx, my, IAS_LIST_X, IAS_LIST_Y, IAS_LIST_W, IAS_LIST_H)) {
            int maxIasPx = Math.max(0, cachedIasAccounts.size() * IAS_ROW_H - Math.max(1, IAS_LIST_H - 4));
            iasScroll.scrollBy(delta * IAS_ROW_H * 2.0D, maxIasPx);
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

    private static boolean inside(int mx, int my, int x, int y, int w, int h) {
        return SlateUi.inside(mx, my, x, y, w, h);
    }
}
