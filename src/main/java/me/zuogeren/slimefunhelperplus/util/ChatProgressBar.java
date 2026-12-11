package me.zuogeren.slimefunhelperplus.util;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import me.matl114.accessors.events.ChatHudAccess;
import me.matl114.accessors.events.ChatHudLineAccess;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.managers.Tasks;
import me.matl114.utils.Debug;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * 聊天栏最后一行原地刷新进度条工具。
 *
 * <p>配合 {@code ChatProgressBarMixin} 保持活跃进度行始终位于聊天栏最末一行（不会被后续到达的新消息顶起），
 * 同时借助宿主 {@link ChatHudAccess} 在文案变化时原地替换旧行，避免长任务刷屏。
 */
public final class ChatProgressBar {
    private static final int DEFAULT_REPIN_THROTTLE_TICKS = 6;
    private static final Set<String> ACTIVE_PINNED_IDS = ConcurrentHashMap.newKeySet();

    private final String uniqueId;
    private final int repinThrottleTicks;

    @Nullable private Object lastPayload = null;
    private int lastUpdateTick = -100;
    @Nullable private GuiMessage.Line lastPinnedLine = null;

    public ChatProgressBar(String uniqueId) {
        this(uniqueId, DEFAULT_REPIN_THROTTLE_TICKS);
    }

    public ChatProgressBar(String uniqueId, int repinThrottleTicks) {
        this.uniqueId = Objects.requireNonNull(uniqueId, "uniqueId");
        this.repinThrottleTicks = Math.max(1, repinThrottleTicks);
    }

    public static boolean hasActivePinned() {
        return !ACTIVE_PINNED_IDS.isEmpty();
    }

    public static boolean isPinnedMessage(GuiMessage msg) {
        if (msg == null || ACTIVE_PINNED_IDS.isEmpty()) {
            return false;
        }
        for (String id : ChatHudLineAccess.of(msg).getUniqueMessageIds()) {
            if (ACTIVE_PINNED_IDS.contains(id)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isPinnedLine(GuiMessage.Line line) {
        if (line == null || ACTIVE_PINNED_IDS.isEmpty()) {
            return false;
        }
        for (String id : ChatHudLineAccess.of(line).getUniqueMessageIds()) {
            if (ACTIVE_PINNED_IDS.contains(id)) {
                return true;
            }
        }
        return false;
    }

    public void update(@Nullable String message) {
        update(message, false);
    }

    public void update(@Nullable String message, boolean force) {
        if (message == null || message.isEmpty()) {
            return;
        }
        updateInternal(message, force);
    }

    public void update(@Nullable Component message) {
        update(message, false);
    }

    public void update(@Nullable Component message, boolean force) {
        if (message == null) {
            return;
        }
        updateInternal(message, force);
    }

    /** 清理当前进度条并发送一条最终收尾提示。 */
    public void finish(@Nullable String finalMessage) {
        clear();
        if (finalMessage != null && !finalMessage.isEmpty()) {
            Debug.chat(finalMessage);
        }
    }

    /** 清理当前进度条并发送一条最终收尾提示。 */
    public void finish(@Nullable Component finalMessage) {
        clear();
        if (finalMessage != null) {
            Debug.chat(finalMessage);
        }
    }

    public void clear() {
        ACTIVE_PINNED_IDS.remove(uniqueId);
        lastPayload = null;
        lastPinnedLine = null;
        lastUpdateTick = -100;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            return;
        }
        ChatComponent chat = ClientUtils.getChat(mc);
        if (chat != null) {
            ChatHudAccess.of(chat).clearUniqueMessages(uniqueId);
        }
    }

    private void updateInternal(Object payload, boolean force) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            return;
        }
        ChatComponent chat = ClientUtils.getChat(mc);
        if (chat == null) {
            return;
        }
        ACTIVE_PINNED_IDS.add(uniqueId);
        ChatHudAccess access = ChatHudAccess.of(chat);
        List<GuiMessage.Line> visible = access.getVisibleLines();
        boolean pushedOffBottom = lastPinnedLine != null
                && (visible == null || visible.isEmpty() || visible.get(0) != lastPinnedLine);
        int now = Tasks.getTick();
        boolean contentChanged = !Objects.equals(payload, lastPayload);
        if (!force && !contentChanged && !pushedOffBottom) {
            return;
        }
        if (!force && !contentChanged && now - lastUpdateTick < repinThrottleTicks) {
            return;
        }
        access.clearUniqueMessages(uniqueId);
        access.setUniqueMessageId(uniqueId);
        try {
            Debug.chat(payload);
        } finally {
            access.setUniqueMessageId(null);
        }
        lastPayload = payload;
        lastUpdateTick = now;
        List<GuiMessage.Line> updated = access.getVisibleLines();
        lastPinnedLine = (updated != null && !updated.isEmpty()) ? updated.get(0) : null;
    }

    public static int percent(long done, long total) {
        if (total <= 0) {
            return 0;
        }
        return (int) Math.max(0L, Math.min(100L, done * 100L / total));
    }
}
