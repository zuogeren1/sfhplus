package me.zuogeren.slimefunhelperplus.module.afkbot;

import java.util.List;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.hostgui.HostControls;
import me.zuogeren.slimefunhelperplus.ui.SlateUi;
import me.zuogeren.slimefunhelperplus.ui.SmoothScroll;
import net.minecraft.client.gui.components.EditBox;
import org.jetbrains.annotations.Nullable;

/**
 * 小号新增/编辑表单及 IAS 账号选择弹窗面板。
 */
final class AfkBotFormPanel {
    private static final int FORM_LABEL_X = AfkBotManagerScreen.RIGHT_X + 10;
    private static final int FORM_FIELD_X = AfkBotManagerScreen.RIGHT_X + 76;
    private static final int FORM_FIELD_W = 198;
    private static final int FORM_FIELD_H = 18;
    private static final int FORM_ROW_1_Y = AfkBotManagerScreen.RIGHT_Y + 34;
    private static final int FORM_ROW_2_Y = AfkBotManagerScreen.RIGHT_Y + 58;
    private static final int FORM_ROW_3_Y = AfkBotManagerScreen.RIGHT_Y + 82;
    private static final int FORM_ROW_4_Y = AfkBotManagerScreen.RIGHT_Y + 106;
    private static final int FORM_ROW_5_Y = AfkBotManagerScreen.RIGHT_Y + 130;
    private static final int FORM_ROW_6_Y = AfkBotManagerScreen.RIGHT_Y + 154;
    private static final int FORM_FEEDBACK_Y = AfkBotManagerScreen.RIGHT_Y + 178;
    private static final int FORM_SAVE_Y = AfkBotManagerScreen.RIGHT_Y + 198;
    private static final int FORM_BTN_H = 20;

    private static final int IAS_LIST_X = AfkBotManagerScreen.RIGHT_X + 10;
    private static final int IAS_LIST_Y = AfkBotManagerScreen.RIGHT_Y + 84;
    private static final int IAS_LIST_W = AfkBotManagerScreen.RIGHT_W - 20;
    private static final int IAS_LIST_H = 110;
    private static final int IAS_ROW_H = 20;

    private final AfkBotManagerScreen host;
    private final AfkBotModule module;

    private boolean iasPickerOpen = false;
    private final SmoothScroll iasScroll = new SmoothScroll();
    private List<AfkBotIasHelper.IasAccountInfo> cachedIasAccounts = List.of();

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

    private EditBox idBox;
    private EditBox offlineUserBox;
    private EditBox iasAccountBox;
    private EditBox iasPasswordBox;
    private EditBox serverBox;
    private EditBox joinCmdBox;

    AfkBotFormPanel(AfkBotManagerScreen host, AfkBotModule module) {
        this.host = host;
        this.module = module;
    }

    void closeIasPicker() {
        iasPickerOpen = false;
    }

    void clearFeedback() {
        feedbackText = "";
    }

    void setFeedback(String text, int color) {
        feedbackText = text;
        feedbackColor = color;
    }

    void loadNewDraft() {
        iasPickerOpen = false;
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
        pushValuesToBoxes();
    }

    void loadFromProfile(AfkBotProfile p) {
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
        pushValuesToBoxes();
    }

    void rebuildEditBoxes(int panelX, int panelY) {
        host.removeFormWidget(idBox);
        host.removeFormWidget(offlineUserBox);
        host.removeFormWidget(iasAccountBox);
        host.removeFormWidget(iasPasswordBox);
        host.removeFormWidget(serverBox);
        host.removeFormWidget(joinCmdBox);

        idBox = createFormBox(panelX, panelY, FORM_ROW_1_Y, 32, "如 Bot1 / AltA");
        HostControls.setValueQuietly(idBox, formId, text -> {
            formId = text == null ? "" : text;
            formIdAutoLinked = false;
        });

        offlineUserBox = createFormBox(panelX, panelY, FORM_ROW_3_Y, 16, "离线游戏名 (1~16字符)");
        HostControls.setValueQuietly(offlineUserBox, formOfflineUser, text -> formOfflineUser = text == null ? "" : text);

        iasAccountBox = createFormBox(panelX, panelY, FORM_ROW_3_Y, 64, "IAS 账号名或序号");
        HostControls.setValueQuietly(iasAccountBox, formIasAccount, text -> formIasAccount = text == null ? "" : text);

        iasPasswordBox = createFormBox(panelX, panelY, FORM_ROW_4_Y, 128, "仅加密账号填写，留空忽略");
        HostControls.setValueQuietly(iasPasswordBox, formIasPassword, text -> formIasPassword = text == null ? "" : text);

        serverBox = createFormBox(panelX, panelY, FORM_ROW_5_Y, 128, "留空沿用默认配置或当前服");
        HostControls.setValueQuietly(serverBox, formServerAddr, text -> formServerAddr = text == null ? "" : text);

        joinCmdBox = createFormBox(panelX, panelY, FORM_ROW_6_Y, 256, "多条用 ; 分隔，留空沿用默认");
        HostControls.setValueQuietly(joinCmdBox, formJoinCmds, text -> formJoinCmds = text == null ? "" : text);
    }

    private EditBox createFormBox(int panelX, int panelY, int rowY, int maxLen, String hint) {
        EditBox box = HostControls.editBox(
                panelX + FORM_FIELD_X + 5,
                panelY + rowY + 5,
                FORM_FIELD_W - 10,
                maxLen,
                hint);
        box.setTextColor(SlateUi.INK);
        host.addFormWidget(box);
        return box;
    }

    void syncVisibility(boolean showEdit) {
        boolean showFormFields = showEdit && !iasPickerOpen;
        boolean isIas = formMode == AfkBotModule.AccountMode.IAS;

        AfkBotManagerScreen.setBoxVisible(idBox, showEdit);
        AfkBotManagerScreen.setBoxVisible(offlineUserBox, showFormFields && !isIas);
        AfkBotManagerScreen.setBoxVisible(iasAccountBox, showFormFields && isIas);
        AfkBotManagerScreen.setBoxVisible(iasPasswordBox, showFormFields && isIas);
        AfkBotManagerScreen.setBoxVisible(serverBox, showFormFields);
        AfkBotManagerScreen.setBoxVisible(joinCmdBox, showFormFields);
    }

    private void pushValuesToBoxes() {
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

    private void saveForm(boolean startAfterSave, boolean creatingNew, @Nullable AfkBotSession current) {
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
                iasPickerOpen = false;
                feedbackText = "已新增小号: " + saved.botId();
                feedbackColor = AfkBotManagerScreen.COLOR_ONLINE;
            } else {
                if (current == null) {
                    saved = module.manager.createBot(draft);
                } else {
                    boolean wasRunning = current.isActiveOrQueued();
                    saved = module.manager.updateBot(current.botId(), draft);
                    feedbackText = wasRunning ? "已保存（运行中的账号/地址改动将在重启该小号后生效）" : "已保存小号配置";
                    feedbackColor = wasRunning ? AfkBotManagerScreen.COLOR_WAITING : AfkBotManagerScreen.COLOR_ONLINE;
                }
                iasPickerOpen = false;
            }
            host.onFormSaved(saved, startAfterSave, feedbackText, feedbackColor);
        } catch (IllegalArgumentException e) {
            feedbackText = e.getMessage() == null ? "配置无效" : e.getMessage();
            feedbackColor = AfkBotManagerScreen.COLOR_DANGER;
        }
    }

    void paint(VDrawContext ctx, int px, int py, int mx, int my) {
        drawFormRowChrome(ctx, px, py, FORM_ROW_1_Y, "小号名称", idBox);

        SlateUi.text(ctx, "账号模式", px + FORM_LABEL_X, py + FORM_ROW_2_Y + 5, SlateUi.INK2);
        boolean isOffline = formMode == AfkBotModule.AccountMode.OFFLINE;
        SlateUi.tab(ctx, px + FORM_FIELD_X, py + FORM_ROW_2_Y, 64, FORM_FIELD_H, "离线账号",
                isOffline, AfkBotManagerScreen.inside(mx, my, FORM_FIELD_X, FORM_ROW_2_Y, 64, FORM_FIELD_H));
        SlateUi.tab(ctx, px + FORM_FIELD_X + 68, py + FORM_ROW_2_Y, 64, FORM_FIELD_H, "IAS 账号",
                !isOffline, AfkBotManagerScreen.inside(mx, my, FORM_FIELD_X + 68, FORM_ROW_2_Y, 64, FORM_FIELD_H));
        if (!isOffline) {
            String pickLabel = iasPickerOpen ? "返回表单" : "选择IAS ▾";
            AfkBotManagerScreen.drawChipBtn(ctx, px + FORM_FIELD_X + 136, py + FORM_ROW_2_Y, 62, FORM_FIELD_H, pickLabel,
                    iasPickerOpen, AfkBotManagerScreen.inside(mx, my, FORM_FIELD_X + 136, FORM_ROW_2_Y, 62, FORM_FIELD_H));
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
            SlateUi.text(
                    ctx,
                    SlateUi.ellipsis(feedbackText, AfkBotManagerScreen.RIGHT_W - 20),
                    px + FORM_LABEL_X,
                    py + FORM_FEEDBACK_Y + 3,
                    feedbackColor);
        }

        int bx = px + FORM_LABEL_X;
        int by = py + FORM_SAVE_Y;
        AfkBotManagerScreen.drawAccentBtn(ctx, bx, by, 76, FORM_BTN_H, "保存配置",
                AfkBotManagerScreen.inside(mx, my, FORM_LABEL_X, FORM_SAVE_Y, 76, FORM_BTN_H));
        SlateUi.button(ctx, bx + 82, by, 84, FORM_BTN_H, "保存并启动",
                SlateUi.Tone.ACCENT, AfkBotManagerScreen.inside(mx, my, FORM_LABEL_X + 82, FORM_SAVE_Y, 84, FORM_BTN_H), true);
        AfkBotManagerScreen.drawChipBtn(ctx, bx + 172, by, 54, FORM_BTN_H, "取消",
                false, AfkBotManagerScreen.inside(mx, my, FORM_LABEL_X + 172, FORM_SAVE_Y, 54, FORM_BTN_H));
    }

    private void paintIasPicker(VDrawContext ctx, int px, int py, int mx, int my) {
        int ix = px + IAS_LIST_X;
        int iy = py + IAS_LIST_Y;
        SlateUi.insetBox(ctx, ix, iy, IAS_LIST_W, IAS_LIST_H, SlateUi.BORDER);

        if (!AfkBotIasHelper.isIasLoaded()) {
            SlateUi.text(ctx, "未安装 In-Game Account Switcher (ias) 模组", ix + 8, iy + 12, AfkBotManagerScreen.COLOR_WAITING);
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
                boolean hovered = AfkBotManagerScreen.inside(mx, my, IAS_LIST_X + 2, ry - py, IAS_LIST_W - 10, IAS_ROW_H - 2)
                        && my >= IAS_LIST_Y && my < IAS_LIST_Y + IAS_LIST_H;
                boolean current = acc.name().equalsIgnoreCase(formIasAccount);
                SlateUi.rowBg(ctx, ix + 2, ry, IAS_LIST_W - 10, IAS_ROW_H - 2, current, hovered, i % 2 == 1);
                String tag = (acc.online() ? "正版" : "离线") + (acc.requiresPassword() ? " · 加密" : "");
                int tagW = SlateUi.textWidth(tag);
                int nameMaxW = Math.max(24, IAS_LIST_W - 26 - tagW);
                SlateUi.marqueeText(ctx, "#" + acc.index() + " " + acc.name(), ix + 8, ry + 5, nameMaxW,
                        current ? SlateUi.ACCENT : SlateUi.INK);
                SlateUi.textRight(
                        ctx, tag, ix + IAS_LIST_W - 14, ry + 5, acc.online() ? AfkBotManagerScreen.COLOR_ONLINE : SlateUi.INK2);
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

    boolean handleClick(int mx, int my, boolean creatingNew, @Nullable AfkBotSession current) {
        if (AfkBotManagerScreen.inside(mx, my, FORM_FIELD_X, FORM_ROW_1_Y, FORM_FIELD_W, FORM_FIELD_H)) {
            return false;
        }
        if (AfkBotManagerScreen.inside(mx, my, FORM_FIELD_X, FORM_ROW_2_Y, 64, FORM_FIELD_H)) {
            formMode = AfkBotModule.AccountMode.OFFLINE;
            iasPickerOpen = false;
            host.syncEditBoxVisibility();
            return true;
        }
        if (AfkBotManagerScreen.inside(mx, my, FORM_FIELD_X + 68, FORM_ROW_2_Y, 64, FORM_FIELD_H)) {
            formMode = AfkBotModule.AccountMode.IAS;
            host.syncEditBoxVisibility();
            return true;
        }
        if (formMode == AfkBotModule.AccountMode.IAS
                && AfkBotManagerScreen.inside(mx, my, FORM_FIELD_X + 136, FORM_ROW_2_Y, 62, FORM_FIELD_H)) {
            iasPickerOpen = !iasPickerOpen;
            if (iasPickerOpen) {
                cachedIasAccounts = AfkBotIasHelper.listAccounts();
                iasScroll.reset();
            }
            host.syncEditBoxVisibility();
            return true;
        }

        if (iasPickerOpen) {
            if (AfkBotManagerScreen.inside(mx, my, IAS_LIST_X, IAS_LIST_Y, IAS_LIST_W, IAS_LIST_H)) {
                int relY = my - IAS_LIST_Y - 2 + iasScroll.intValue();
                int idx = relY / IAS_ROW_H;
                if (relY >= 0 && idx >= 0 && idx < cachedIasAccounts.size()) {
                    AfkBotIasHelper.IasAccountInfo chosen = cachedIasAccounts.get(idx);
                    formIasAccount = chosen.name();
                    if (creatingNew && formIdAutoLinked) {
                        formId = module.manager.store().nextAvailableId(chosen.name());
                    }
                    iasPickerOpen = false;
                    pushValuesToBoxes();
                    host.syncEditBoxVisibility();
                    return true;
                }
            }
            return true;
        }

        // 让输入框自己接收点击焦点
        if (AfkBotManagerScreen.inside(mx, my, FORM_FIELD_X, FORM_ROW_3_Y, FORM_FIELD_W, FORM_FIELD_H)
                || (formMode == AfkBotModule.AccountMode.IAS
                        && AfkBotManagerScreen.inside(mx, my, FORM_FIELD_X, FORM_ROW_4_Y, FORM_FIELD_W, FORM_FIELD_H))
                || AfkBotManagerScreen.inside(mx, my, FORM_FIELD_X, FORM_ROW_5_Y, FORM_FIELD_W, FORM_FIELD_H)
                || AfkBotManagerScreen.inside(mx, my, FORM_FIELD_X, FORM_ROW_6_Y, FORM_FIELD_W, FORM_FIELD_H)) {
            return false;
        }

        if (AfkBotManagerScreen.inside(mx, my, FORM_LABEL_X, FORM_SAVE_Y, 76, FORM_BTN_H)) {
            saveForm(false, creatingNew, current);
            return true;
        }
        if (AfkBotManagerScreen.inside(mx, my, FORM_LABEL_X + 82, FORM_SAVE_Y, 84, FORM_BTN_H)) {
            saveForm(true, creatingNew, current);
            return true;
        }
        if (AfkBotManagerScreen.inside(mx, my, FORM_LABEL_X + 172, FORM_SAVE_Y, 54, FORM_BTN_H)) {
            feedbackText = "";
            host.onFormCancelled();
            return true;
        }
        return false;
    }

    boolean handleWheel(int mx, int my, int delta) {
        if (iasPickerOpen && AfkBotManagerScreen.inside(mx, my, IAS_LIST_X, IAS_LIST_Y, IAS_LIST_W, IAS_LIST_H)) {
            int maxIasPx = Math.max(0, cachedIasAccounts.size() * IAS_ROW_H - Math.max(1, IAS_LIST_H - 4));
            iasScroll.scrollBy(delta * IAS_ROW_H * 2.0D, maxIasPx);
            return true;
        }
        return false;
    }
}
