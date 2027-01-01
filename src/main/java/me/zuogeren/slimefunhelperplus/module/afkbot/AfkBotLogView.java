package me.zuogeren.slimefunhelperplus.module.afkbot;

import java.util.ArrayList;
import java.util.List;
import me.matl114.renderer.text.TextDrawer;
import me.matl114.versioned.api.VDrawContext;
import me.zuogeren.slimefunhelperplus.ui.SlateUi;
import me.zuogeren.slimefunhelperplus.ui.SmoothScroll;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.jetbrains.annotations.Nullable;

/**
 * 右侧控制页的聊天日志视图：按 {@code (botId, chatVersion, chatSize, wrapW)} 缓存折行结果并处理滚动与清空。
 */
final class AfkBotLogView {
    private static final int LOG_HDR_Y = AfkBotManagerScreen.RIGHT_Y + 83;
    private static final int BTN_CLEAR_LOG_X = AfkBotManagerScreen.RIGHT_X + AfkBotManagerScreen.RIGHT_W - 52;
    private static final int BTN_CLEAR_LOG_W = 46;
    private static final int BTN_CLEAR_LOG_H = 13;

    private static final int LOG_X = AfkBotManagerScreen.RIGHT_X + 6;
    private static final int LOG_Y = AfkBotManagerScreen.RIGHT_Y + 99;
    private static final int LOG_W = AfkBotManagerScreen.RIGHT_W - 12;
    private static final int LOG_H = 108;

    private final SmoothScroll logScrollFromBottom = new SmoothScroll();
    private int lastLogMaxScrollPx = 0;
    private @Nullable AfkBotSession cachedLogSession;
    private @Nullable String cachedLogBotId;
    private long cachedLogVersion = -1L;
    private int cachedLogSize = -1;
    private int cachedLogWrapW = -1;
    private List<FormattedCharSequence> cachedLogWrapped = List.of();

    void resetScroll() {
        logScrollFromBottom.reset();
    }

    void paint(VDrawContext ctx, int px, int py, int mx, int my, AfkBotSession sel) {
        String botId = sel.botId();
        long logVersion = sel.chatVersion();
        int logSize = sel.chatSize();
        int wrapW = LOG_W - 14;
        List<FormattedCharSequence> wrapped;
        if (cachedLogSession == sel
                && botId.equals(cachedLogBotId)
                && logVersion == cachedLogVersion
                && logSize == cachedLogSize
                && wrapW == cachedLogWrapW) {
            wrapped = cachedLogWrapped;
        } else {
            List<AfkBotSession.ChatLine> chatLines = sel.allChat();
            List<FormattedCharSequence> built = new ArrayList<>();
            var mcFont = Minecraft.getInstance().font;
            for (AfkBotSession.ChatLine line : chatLines) {
                Component full = Component.literal("[" + line.time() + "] ")
                        .withStyle(ChatFormatting.GRAY)
                        .append(Component.empty().withStyle(ChatFormatting.WHITE).append(line.component().copy()));
                built.addAll(mcFont.split(full, wrapW));
            }
            cachedLogSession = sel;
            cachedLogBotId = botId;
            cachedLogVersion = logVersion;
            cachedLogSize = chatLines.size();
            cachedLogWrapW = wrapW;
            cachedLogWrapped = built;
            wrapped = built;
        }

        SlateUi.text(ctx, "聊天与系统日志 (" + cachedLogSize + ")", px + LOG_X, py + LOG_HDR_Y + 2, SlateUi.INK2);
        AfkBotManagerScreen.drawChipBtn(
                ctx,
                px + BTN_CLEAR_LOG_X,
                py + LOG_HDR_Y,
                BTN_CLEAR_LOG_W,
                BTN_CLEAR_LOG_H,
                "清空日志",
                false,
                AfkBotManagerScreen.inside(mx, my, BTN_CLEAR_LOG_X, LOG_HDR_Y, BTN_CLEAR_LOG_W, BTN_CLEAR_LOG_H));

        int lx = px + LOG_X;
        int ly = py + LOG_Y;
        SlateUi.insetBox(ctx, lx, ly, LOG_W, LOG_H, SlateUi.BORDER);

        int rowH = 10;
        int viewH = Math.max(1, LOG_H - 6);
        int contentH = wrapped.size() * rowH;
        int maxScrollPx = Math.max(0, contentH - viewH);
        lastLogMaxScrollPx = maxScrollPx;
        logScrollFromBottom.update(maxScrollPx, true);
        int fromBottomPx = logScrollFromBottom.intValue();

        if (wrapped.isEmpty()) {
            SlateUi.text(ctx, "暂无日志（小号上线后的聊天与系统消息会记录在此）", lx + 6, ly + 8, SlateUi.INK_DIM);
            return;
        }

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

    boolean handleClick(int mx, int my, AfkBotSession sel) {
        if (AfkBotManagerScreen.inside(mx, my, BTN_CLEAR_LOG_X, LOG_HDR_Y, BTN_CLEAR_LOG_W, BTN_CLEAR_LOG_H)) {
            sel.clearChatLog();
            resetScroll();
            return true;
        }
        return false;
    }

    boolean handleWheel(int mx, int my, int delta) {
        if (AfkBotManagerScreen.inside(mx, my, LOG_X, LOG_Y, LOG_W, LOG_H)) {
            logScrollFromBottom.scrollBy(-delta * 30.0D, lastLogMaxScrollPx);
            return true;
        }
        return false;
    }
}
