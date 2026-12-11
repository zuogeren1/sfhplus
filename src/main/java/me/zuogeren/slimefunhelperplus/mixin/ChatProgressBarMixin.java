package me.zuogeren.slimefunhelperplus.mixin;

import java.util.ArrayList;
import java.util.List;
import me.zuogeren.slimefunhelperplus.util.ChatProgressBar;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.client.multiplayer.chat.GuiMessageTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 新消息到达或聊天列表重排后，立即把 {@link ChatProgressBar} 正在显示的进度行压回索引 0（最末一行），
 * 防止新聊天消息把正在刷新的进度条顶上去。
 */
@Mixin(ChatComponent.class)
public abstract class ChatProgressBarMixin {
    @Shadow
    @Final
    private List<GuiMessage.Line> trimmedMessages;

    @Shadow
    @Final
    private List<GuiMessage> allMessages;

    @Inject(
            method =
                    "addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/multiplayer/chat/GuiMessageSource;Lnet/minecraft/client/multiplayer/chat/GuiMessageTag;)V",
            at = @At("TAIL"))
    private void sfhplus$keepPinnedProgressAtBottomOnAdd(
            Component message,
            MessageSignature signature,
            GuiMessageSource source,
            GuiMessageTag tag,
            CallbackInfo ci) {
        sfhplus$pinActiveProgressToBottom();
    }

    @Inject(method = "refreshTrimmedMessages()V", at = @At("TAIL"))
    private void sfhplus$keepPinnedProgressAtBottomOnRefresh(CallbackInfo ci) {
        sfhplus$pinActiveProgressToBottom();
    }

    @Unique
    private void sfhplus$pinActiveProgressToBottom() {
        if (!ChatProgressBar.hasActivePinned()) {
            return;
        }
        try {
            sfhplus$movePinnedLinesToFront(this.trimmedMessages);
            sfhplus$movePinnedMessagesToFront(this.allMessages);
        } catch (UnsupportedOperationException ignored) {
        }
    }

    @Unique
    private static void sfhplus$movePinnedLinesToFront(List<GuiMessage.Line> list) {
        if (list == null || list.size() <= 1) {
            return;
        }
        boolean seenNonPinned = false;
        boolean needsReorder = false;
        for (GuiMessage.Line line : list) {
            if (ChatProgressBar.isPinnedLine(line)) {
                if (seenNonPinned) {
                    needsReorder = true;
                    break;
                }
            } else {
                seenNonPinned = true;
            }
        }
        if (!needsReorder) {
            return;
        }
        List<GuiMessage.Line> pinned = new ArrayList<>();
        List<GuiMessage.Line> rest = new ArrayList<>(list.size());
        for (GuiMessage.Line line : list) {
            if (ChatProgressBar.isPinnedLine(line)) {
                pinned.add(line);
            } else {
                rest.add(line);
            }
        }
        list.clear();
        list.addAll(pinned);
        list.addAll(rest);
    }

    @Unique
    private static void sfhplus$movePinnedMessagesToFront(List<GuiMessage> list) {
        if (list == null || list.size() <= 1) {
            return;
        }
        boolean seenNonPinned = false;
        boolean needsReorder = false;
        for (GuiMessage msg : list) {
            if (ChatProgressBar.isPinnedMessage(msg)) {
                if (seenNonPinned) {
                    needsReorder = true;
                    break;
                }
            } else {
                seenNonPinned = true;
            }
        }
        if (!needsReorder) {
            return;
        }
        List<GuiMessage> pinned = new ArrayList<>();
        List<GuiMessage> rest = new ArrayList<>(list.size());
        for (GuiMessage msg : list) {
            if (ChatProgressBar.isPinnedMessage(msg)) {
                pinned.add(msg);
            } else {
                rest.add(msg);
            }
        }
        list.clear();
        list.addAll(pinned);
        list.addAll(rest);
    }
}
