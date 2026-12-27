package me.zuogeren.slimefunhelperplus.module.afkbot;

import java.util.ArrayList;
import java.util.List;
import me.matl114.gui.GenericScreen;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.renderer.text.TextDrawer;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.zuogeren.slimefunhelperplus.ui.EfCanvas;
import me.zuogeren.slimefunhelperplus.ui.EfWidget;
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
    private static final int COLOR_IDLE = 0xFF6A6A6A;
    private static final int COLOR_DANGER = 0xFFFF7A7A;
    private static final int COLOR_DANGER_BG = 0xFF4A2020;

    private static @Nullable String lastSelectedBotId;

    private final EfCanvas.Palette pal = EfCanvas.DARK;
    private final AfkBotModule module;

    private int panelX;
    private int panelY;

    private @Nullable String selectedBotId;
    private RightTab rightTab = RightTab.CONTROL;
    private boolean creatingNew = false;
    private boolean iasPickerOpen = false;
    private boolean deleteConfirmArmed = false;

    private int listScrollPx = 0;
    private int logScrollLinesFromBottom = 0;
    private int iasScrollIndex = 0;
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
        EfWidget.of(0, 0, this.width, this.height, this::paint)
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
        chatBox.setTextColor(pal.ink());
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
        box.setTextColor(pal.ink());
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
        logScrollLinesFromBottom = 0;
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
            logScrollLinesFromBottom = 0;
        } else {
            feedbackText = "小号当前不在线，无法发送消息";
            feedbackColor = COLOR_DANGER;
        }
    }

    // ---------- 绘制 ----------

    private void paint(EfWidget self, VDrawContext ctx, int mouseX, int mouseY) {
        ensureValidSelection();
        syncEditBoxVisibility();

        EfCanvas.fill(ctx, 0, 0, this.width, this.height, VEIL);

        int px = panelX;
        int py = panelY;
        int mx = mouseX - px;
        int my = mouseY - py;

        EfCanvas.cutFill(ctx, px, py, PANEL_W, PANEL_H, pal.paper(), pal.cutPanel(), EfCanvas.Corner.BR);
        EfCanvas.fill(ctx, px, py, PANEL_W, TOP_H, pal.panel());
        EfCanvas.fill(ctx, px, py + TOP_H, PANEL_W, 1, pal.rule());

        paintTopBar(ctx, px, py, mx, my);
        paintBotList(ctx, px, py, mx, my);
        paintRightPane(ctx, px, py, mx, my);
    }

    private void paintTopBar(VDrawContext ctx, int px, int py, int mx, int my) {
        EfCanvas.fill(ctx, px, py, 3, TOP_H, pal.signal());
        EfCanvas.text(ctx, "AFK BOT", px + 10, py + 11, pal.signal());
        int xAfter = px + 10 + EfCanvas.textWidth("AFK BOT");
        EfCanvas.text(ctx, " · 多小号管理", xAfter, py + 11, pal.ink());

        String summary = "在线 " + module.manager.onlineCount()
                + " / 运行 " + module.manager.runningCount()
                + " / 共 " + module.manager.totalCount();
        int sumX = xAfter + EfCanvas.textWidth(" · 多小号管理") + 10;
        EfCanvas.text(ctx, summary, sumX, py + 11, pal.ink2());

        drawChipBtn(ctx, px + BTN_ADD_X, py + TOP_BTN_Y, 48, TOP_BTN_H, "+ 新增",
                creatingNew, inside(mx, my, BTN_ADD_X, TOP_BTN_Y, 48, TOP_BTN_H));
        drawChipBtn(ctx, px + BTN_START_ALL_X, py + TOP_BTN_Y, 52, TOP_BTN_H, "全部启动",
                false, inside(mx, my, BTN_START_ALL_X, TOP_BTN_Y, 52, TOP_BTN_H));
        drawDangerBtn(ctx, px + BTN_STOP_ALL_X, py + TOP_BTN_Y, 52, TOP_BTN_H, "全部停止",
                inside(mx, my, BTN_STOP_ALL_X, TOP_BTN_Y, 52, TOP_BTN_H));
        drawChipBtn(ctx, px + BTN_CLOSE_X, py + TOP_BTN_Y, 20, TOP_BTN_H, "×",
                false, inside(mx, my, BTN_CLOSE_X, TOP_BTN_Y, 20, TOP_BTN_H));
    }

    private void paintBotList(VDrawContext ctx, int px, int py, int mx, int my) {
        int lx = px + LIST_X;
        int ly = py + LIST_Y;
        EfCanvas.fill(ctx, lx, ly, LIST_W, LIST_H, pal.panel());
        EfCanvas.cutOutline(ctx, lx, ly, LIST_W, LIST_H, pal.rule(), 0);

        List<AfkBotSession> bots = module.manager.listSessions();
        if (bots.isEmpty()) {
            EfCanvas.text(ctx, "暂无小号，点右上「+ 新增」", lx + 12, ly + 18, pal.ink2());
            return;
        }

        int contentH = bots.size() * (CARD_H + CARD_GAP) - CARD_GAP + 8;
        int maxScroll = Math.max(0, contentH - LIST_H);
        listScrollPx = Math.max(0, Math.min(maxScroll, listScrollPx));

        ctx.enableScissor(lx + 1, ly + 1, lx + LIST_W - 1, ly + LIST_H - 1);
        try {
            int startY = ly + 4 - listScrollPx;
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

                int bg = selected
                        ? EfCanvas.mix(pal.chip(), pal.signal(), 0.14F)
                        : (hovered ? EfCanvas.mix(pal.chip(), 0xFFFFFFFF, 0.08F) : pal.chip());
                EfCanvas.cutFill(ctx, cx, cy, CARD_W, CARD_H, bg, pal.cut(), EfCanvas.Corner.BR);
                if (selected) {
                    EfCanvas.cutOutline(ctx, cx, cy, CARD_W, CARD_H, pal.signal(), pal.cut(), EfCanvas.Corner.BR);
                }

                int stateColor = colorForState(bot.state());
                EfCanvas.fill(ctx, cx, cy, 3, CARD_H, stateColor);

                String title = EfCanvas.ellipsis(bot.botId(), CARD_W - 44);
                EfCanvas.text(ctx, title, cx + 7, cy + 6, pal.ink());

                boolean running = bot.isActiveOrQueued();
                int tx = cx + CARD_W - CARD_TOGGLE_W - 4;
                int ty = cy + 4;
                boolean toggleHover = inside(mx, my, tx - px, ty - py, CARD_TOGGLE_W, CARD_TOGGLE_H)
                        && my >= LIST_Y && my < LIST_Y + LIST_H;
                if (running) {
                    drawDangerBtn(ctx, tx, ty, CARD_TOGGLE_W, CARD_TOGGLE_H, "停", toggleHover);
                } else {
                    drawAccentBtn(ctx, tx, ty, CARD_TOGGLE_W, CARD_TOGGLE_H, "启", toggleHover);
                }

                String badge = shortStateBadge(bot);
                int badgeW = EfCanvas.textWidth(badge);
                String acc = EfCanvas.ellipsis(bot.profile().accountDisplay(), Math.max(20, CARD_W - badgeW - 14));
                EfCanvas.text(ctx, acc, cx + 7, cy + 23, pal.ink2());
                EfCanvas.text(ctx, badge, cx + CARD_W - badgeW - 5, cy + 23, stateColor);
            }
        } finally {
            ctx.disableScissor();
        }

        if (maxScroll > 0) {
            EfCanvas.scrollbar(
                    ctx, lx + LIST_W - 4, ly + 4, LIST_H - 8, listScrollPx, contentH, LIST_H, pal.rule(), pal.signal());
        }
    }

    private void paintRightPane(VDrawContext ctx, int px, int py, int mx, int my) {
        int rx = px + RIGHT_X;
        int ry = py + RIGHT_Y;
        EfCanvas.fill(ctx, rx, ry, RIGHT_W, RIGHT_H, pal.panel());
        EfCanvas.cutOutline(ctx, rx, ry, RIGHT_W, RIGHT_H, pal.rule(), 0);
        EfCanvas.fill(ctx, rx, ry + SUBHEADER_H, RIGHT_W, 1, pal.rule());

        if (creatingNew) {
            EfCanvas.text(ctx, "新增后台挂机小号", rx + 10, ry + 9, pal.signal());
            paintEditForm(ctx, px, py, mx, my);
            return;
        }

        AfkBotSession sel = selectedSession();
        if (sel == null) {
            EfCanvas.text(ctx, "请选择左侧小号，或点击右上角「+ 新增」", rx + 12, ry + 44, pal.ink2());
            return;
        }

        drawChipBtn(ctx, px + TAB_CTRL_X, py + SUB_BTN_Y, TAB_CTRL_W, SUB_BTN_H, "控制与日志",
                rightTab == RightTab.CONTROL, inside(mx, my, TAB_CTRL_X, SUB_BTN_Y, TAB_CTRL_W, SUB_BTN_H));
        drawChipBtn(ctx, px + TAB_EDIT_X, py + SUB_BTN_Y, TAB_EDIT_W, SUB_BTN_H, "编辑配置",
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
        EfCanvas.fill(ctx, sx, sy, STATUS_BOX_W, STATUS_BOX_H, 0xFF1A1A1D);
        EfCanvas.cutOutline(ctx, sx, sy, STATUS_BOX_W, STATUS_BOX_H, pal.rule(), 0);

        String stateStr = sel.state().label();
        if (sel.state() == AfkBotSession.State.ONLINE) {
            stateStr += " (" + formatDuration(sel.onlineSeconds()) + ")";
        } else if (sel.state() == AfkBotSession.State.QUEUED) {
            stateStr += " (" + sel.queuedSecondsLeft() + "s)";
        } else if (sel.state() == AfkBotSession.State.RECONNECTING) {
            stateStr += " (" + sel.reconnectSecondsLeft() + "s)";
        }
        EfCanvas.text(ctx, "状态: ", sx + 6, sy + 5, pal.ink2());
        EfCanvas.text(ctx, stateStr, sx + 34, sy + 5, colorForState(sel.state()));

        if (sel.state() == AfkBotSession.State.ONLINE) {
            String hp = "HP " + String.format("%.1f", sel.lastHealth());
            EfCanvas.text(ctx, hp, sx + STATUS_BOX_W - EfCanvas.textWidth(hp) - 6, sy + 5, COLOR_DANGER);
        }

        String accLine = EfCanvas.ellipsis("账号: " + sel.accountSummary(), STATUS_BOX_W - 12);
        EfCanvas.text(ctx, accLine, sx + 6, sy + 19, pal.ink());

        String thirdLine;
        int thirdColor = pal.ink2();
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
        EfCanvas.text(ctx, EfCanvas.ellipsis(thirdLine, STATUS_BOX_W - 12), sx + 6, sy + 33, thirdColor);

        List<AfkBotSession.ChatLine> chatLines = sel.allChat();
        EfCanvas.text(ctx, "聊天与系统日志 (" + chatLines.size() + ")", px + LOG_X, py + LOG_HDR_Y + 2, pal.ink2());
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
        EfCanvas.fill(ctx, lx, ly, LOG_W, LOG_H, 0xFF131316);
        EfCanvas.cutOutline(ctx, lx, ly, LOG_W, LOG_H, pal.rule(), 0);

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
        int visibleRows = (LOG_H - 6) / rowH;
        int maxScroll = Math.max(0, wrapped.size() - visibleRows);
        logScrollLinesFromBottom = Math.max(0, Math.min(maxScroll, logScrollLinesFromBottom));

        if (wrapped.isEmpty()) {
            EfCanvas.text(ctx, "暂无日志（小号上线后的聊天与系统消息会记录在此）", lx + 6, ly + 8, pal.ink2());
        } else {
            int endExclusive = wrapped.size() - logScrollLinesFromBottom;
            int startIdx = Math.max(0, endExclusive - visibleRows);
            TextDrawer drawer = EfCanvas.font();
            ctx.enableScissor(lx + 1, ly + 1, lx + LOG_W - 1, ly + LOG_H - 1);
            try {
                int dy = ly + 4;
                for (int i = startIdx; i < endExclusive; i++) {
                    ctx.drawText(drawer, wrapped.get(i), lx + 5, dy, pal.ink(), false);
                    dy += rowH;
                }
            } finally {
                ctx.disableScissor();
            }
            if (maxScroll > 0) {
                int topOffset = maxScroll - logScrollLinesFromBottom;
                EfCanvas.scrollbar(
                        ctx, lx + LOG_W - 4, ly + 3, LOG_H - 6, topOffset, wrapped.size(), visibleRows, pal.rule(), pal.signal());
            }
        }

        int cx = px + CHAT_INPUT_X;
        int cy = py + CHAT_INPUT_Y;
        boolean focused = chatBox != null && chatBox.isFocused();
        EfCanvas.fill(ctx, cx, cy, CHAT_INPUT_W, CHAT_INPUT_H, 0xFF151518);
        EfCanvas.cutOutline(ctx, cx, cy, CHAT_INPUT_W, CHAT_INPUT_H, focused ? pal.signal() : pal.rule(), 0);

        boolean canSend = sel.state() == AfkBotSession.State.ONLINE;
        boolean sendHover = inside(mx, my, CHAT_SEND_X, CHAT_INPUT_Y, CHAT_SEND_W, CHAT_INPUT_H);
        if (canSend) {
            drawAccentBtn(ctx, px + CHAT_SEND_X, cy, CHAT_SEND_W, CHAT_INPUT_H, "发送", sendHover);
        } else {
            drawChipBtn(ctx, px + CHAT_SEND_X, cy, CHAT_SEND_W, CHAT_INPUT_H, "未在线", false, false);
        }
    }

    private void paintEditForm(VDrawContext ctx, int px, int py, int mx, int my) {
        drawFormRowChrome(ctx, px, py, FORM_ROW_1_Y, "小号名称", idBox);

        EfCanvas.text(ctx, "账号模式", px + FORM_LABEL_X, py + FORM_ROW_2_Y + 5, pal.ink2());
        boolean isOffline = formMode == AfkBotModule.AccountMode.OFFLINE;
        drawChipBtn(ctx, px + FORM_FIELD_X, py + FORM_ROW_2_Y, 64, FORM_FIELD_H, "离线账号",
                isOffline, inside(mx, my, FORM_FIELD_X, FORM_ROW_2_Y, 64, FORM_FIELD_H));
        drawChipBtn(ctx, px + FORM_FIELD_X + 68, py + FORM_ROW_2_Y, 64, FORM_FIELD_H, "IAS 账号",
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
            EfCanvas.text(ctx, "离线模式无需密码；正版验证服请切到「IAS 账号」", px + FORM_FIELD_X, py + FORM_ROW_4_Y + 5, pal.ink2());
        } else {
            drawFormRowChrome(ctx, px, py, FORM_ROW_3_Y, "IAS 账号", iasAccountBox);
            drawFormRowChrome(ctx, px, py, FORM_ROW_4_Y, "IAS 密码", iasPasswordBox);
        }
        drawFormRowChrome(ctx, px, py, FORM_ROW_5_Y, "服务器地址", serverBox);
        drawFormRowChrome(ctx, px, py, FORM_ROW_6_Y, "进服命令", joinCmdBox);

        if (feedbackText != null && !feedbackText.isEmpty()) {
            EfCanvas.text(ctx, EfCanvas.ellipsis(feedbackText, RIGHT_W - 20), px + FORM_LABEL_X, py + FORM_FEEDBACK_Y + 3, feedbackColor);
        }

        int bx = px + FORM_LABEL_X;
        int by = py + FORM_SAVE_Y;
        drawAccentBtn(ctx, bx, by, 76, FORM_BTN_H, "保存配置",
                inside(mx, my, FORM_LABEL_X, FORM_SAVE_Y, 76, FORM_BTN_H));
        drawChipBtn(ctx, bx + 82, by, 84, FORM_BTN_H, "保存并启动",
                false, inside(mx, my, FORM_LABEL_X + 82, FORM_SAVE_Y, 84, FORM_BTN_H));
        drawChipBtn(ctx, bx + 172, by, 54, FORM_BTN_H, "取消",
                false, inside(mx, my, FORM_LABEL_X + 172, FORM_SAVE_Y, 54, FORM_BTN_H));
    }

    private void paintIasPicker(VDrawContext ctx, int px, int py, int mx, int my) {
        int ix = px + IAS_LIST_X;
        int iy = py + IAS_LIST_Y;
        EfCanvas.fill(ctx, ix, iy, IAS_LIST_W, IAS_LIST_H, 0xFF151518);
        EfCanvas.cutOutline(ctx, ix, iy, IAS_LIST_W, IAS_LIST_H, pal.rule(), 0);

        if (!AfkBotIasHelper.isIasLoaded()) {
            EfCanvas.text(ctx, "未安装 In-Game Account Switcher (ias) 模组", ix + 8, iy + 12, COLOR_WAITING);
            return;
        }
        if (cachedIasAccounts.isEmpty()) {
            EfCanvas.text(ctx, "IAS 账号列表为空，请先在 IAS 界面添加账号", ix + 8, iy + 12, pal.ink2());
            return;
        }
        int visible = Math.max(1, (IAS_LIST_H - 4) / IAS_ROW_H);
        int maxScroll = Math.max(0, cachedIasAccounts.size() - visible);
        iasScrollIndex = Math.max(0, Math.min(maxScroll, iasScrollIndex));

        ctx.enableScissor(ix + 1, iy + 1, ix + IAS_LIST_W - 1, iy + IAS_LIST_H - 1);
        try {
            for (int i = 0; i < visible && iasScrollIndex + i < cachedIasAccounts.size(); i++) {
                AfkBotIasHelper.IasAccountInfo acc = cachedIasAccounts.get(iasScrollIndex + i);
                int ry = iy + 2 + i * IAS_ROW_H;
                boolean hovered = inside(mx, my, IAS_LIST_X + 2, ry - py, IAS_LIST_W - 10, IAS_ROW_H - 2);
                boolean current = acc.name().equalsIgnoreCase(formIasAccount);
                int bg = current
                        ? EfCanvas.mix(pal.chip(), pal.signal(), 0.20F)
                        : (hovered ? EfCanvas.mix(pal.chip(), 0xFFFFFFFF, 0.10F) : pal.chip());
                EfCanvas.fill(ctx, ix + 2, ry, IAS_LIST_W - 10, IAS_ROW_H - 2, bg);
                String tag = (acc.online() ? "正版" : "离线") + (acc.requiresPassword() ? " · 加密" : "");
                EfCanvas.text(ctx, "#" + acc.index() + " " + acc.name(), ix + 8, ry + 5, current ? pal.signal() : pal.ink());
                int tagW = EfCanvas.textWidth(tag);
                EfCanvas.text(ctx, tag, ix + IAS_LIST_W - tagW - 14, ry + 5, acc.online() ? COLOR_ONLINE : pal.ink2());
            }
        } finally {
            ctx.disableScissor();
        }
        if (maxScroll > 0) {
            EfCanvas.scrollbar(
                    ctx, ix + IAS_LIST_W - 4, iy + 3, IAS_LIST_H - 6, iasScrollIndex, cachedIasAccounts.size(), visible, pal.rule(), pal.signal());
        }
        EfCanvas.text(ctx, "点击列表项即可填入 IAS 账号（滚轮翻页）", ix + 2, iy + IAS_LIST_H + 8, pal.ink2());
    }

    private void drawFormRowChrome(VDrawContext ctx, int px, int py, int rowY, String label, @Nullable EditBox box) {
        EfCanvas.text(ctx, label, px + FORM_LABEL_X, py + rowY + 5, pal.ink2());
        int fx = px + FORM_FIELD_X;
        int fy = py + rowY;
        boolean focused = box != null && box.isFocused();
        EfCanvas.fill(ctx, fx, fy, FORM_FIELD_W, FORM_FIELD_H, 0xFF151518);
        EfCanvas.cutOutline(ctx, fx, fy, FORM_FIELD_W, FORM_FIELD_H, focused ? pal.signal() : pal.rule(), 0);
    }

    private void drawChipBtn(
            VDrawContext ctx, int x, int y, int w, int h, String label, boolean active, boolean hovered) {
        int bg = active
                ? EfCanvas.mix(pal.chip(), pal.signal(), 0.24F)
                : (hovered ? EfCanvas.mix(pal.chip(), 0xFFFFFFFF, 0.10F) : pal.chip());
        int fg = active ? pal.signal() : pal.ink();
        EfCanvas.cutFill(ctx, x, y, w, h, bg, pal.cut(), EfCanvas.Corner.BR);
        if (active || hovered) {
            EfCanvas.cutOutline(ctx, x, y, w, h, active ? pal.signal() : pal.ink2(), pal.cut(), EfCanvas.Corner.BR);
        }
        String text = EfCanvas.ellipsis(label, w - 6);
        EfCanvas.text(ctx, text, x + (w - EfCanvas.textWidth(text)) / 2, y + (h - 8) / 2, fg);
    }

    private void drawAccentBtn(VDrawContext ctx, int x, int y, int w, int h, String label, boolean hovered) {
        int bg = hovered ? EfCanvas.mix(pal.signal(), 0xFFFFFFFF, 0.16F) : pal.signal();
        EfCanvas.cutFill(ctx, x, y, w, h, bg, pal.cut(), EfCanvas.Corner.BR);
        String text = EfCanvas.ellipsis(label, w - 4);
        EfCanvas.text(ctx, text, x + (w - EfCanvas.textWidth(text)) / 2, y + (h - 8) / 2, pal.onSignal());
    }

    private void drawDangerBtn(VDrawContext ctx, int x, int y, int w, int h, String label, boolean hovered) {
        int bg = hovered ? 0xFF6B2828 : COLOR_DANGER_BG;
        EfCanvas.cutFill(ctx, x, y, w, h, bg, pal.cut(), EfCanvas.Corner.BR);
        if (hovered) {
            EfCanvas.cutOutline(ctx, x, y, w, h, COLOR_DANGER, pal.cut(), EfCanvas.Corner.BR);
        }
        String text = EfCanvas.ellipsis(label, w - 4);
        EfCanvas.text(ctx, text, x + (w - EfCanvas.textWidth(text)) / 2, y + (h - 8) / 2, COLOR_DANGER);
    }

    // ---------- 交互 ----------

    private boolean click(EfWidget self, double mouseX, double mouseY, int button) {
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
            int relY = my - LIST_Y - 4 + listScrollPx;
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
                logScrollLinesFromBottom = 0;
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
                iasScrollIndex = 0;
            }
            syncEditBoxVisibility();
            return true;
        }

        if (iasPickerOpen) {
            if (inside(mx, my, IAS_LIST_X, IAS_LIST_Y, IAS_LIST_W, IAS_LIST_H)) {
                int relY = my - IAS_LIST_Y - 2;
                int row = relY / IAS_ROW_H;
                int idx = iasScrollIndex + row;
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

    private boolean wheel(EfWidget self, double mouseX, double mouseY, double amount) {
        if (amount == 0.0D) {
            return false;
        }
        int mx = (int) mouseX - panelX;
        int my = (int) mouseY - panelY;
        int delta = amount > 0.0D ? -1 : 1;

        if (inside(mx, my, LIST_X, LIST_Y, LIST_W, LIST_H)) {
            listScrollPx = Math.max(0, listScrollPx + delta * 24);
            return true;
        }
        if (!creatingNew && rightTab == RightTab.CONTROL && inside(mx, my, LOG_X, LOG_Y, LOG_W, LOG_H)) {
            logScrollLinesFromBottom = Math.max(0, logScrollLinesFromBottom - delta * 2);
            return true;
        }
        if ((creatingNew || rightTab == RightTab.EDIT)
                && iasPickerOpen
                && inside(mx, my, IAS_LIST_X, IAS_LIST_Y, IAS_LIST_W, IAS_LIST_H)) {
            iasScrollIndex = Math.max(0, iasScrollIndex + delta);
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
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }
}
