package me.zuogeren.slimefunhelperplus.module.afkbot;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.matl114.utils.Debug;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.dialog.DialogConnectionAccess;
import net.minecraft.client.gui.screens.dialog.DialogScreen;
import net.minecraft.client.gui.screens.dialog.DialogScreens;
import net.minecraft.client.gui.screens.dialog.WaitingForResponseScreen;
import net.minecraft.core.Holder;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.ServerLinks;
import net.minecraft.server.dialog.Dialog;
import org.jetbrains.annotations.Nullable;

/**
 * 统一协调多个挂机小号的服务器自定义弹窗（如登录/注册 Dialog），避免并发弹窗互相覆盖。
 *
 * <p>同一时刻主客户端只展示一个弹窗；其他小号收到的弹窗按先来后到排队，前一个提交或手动关闭后自动弹出下一个。
 */
final class AfkBotDialogRouter {
    private record PendingDialog(AfkBotSession session, Holder<Dialog> dialog) {}

    private static final AtomicBoolean HOOK_REGISTERED = new AtomicBoolean();
    private static final Deque<PendingDialog> QUEUE = new ArrayDeque<>();

    private static @Nullable AfkBotSession activeOwner;
    private static @Nullable Screen activeScreen;
    private static @Nullable Screen baseRestoreScreen;
    private static long lastActionMillis;
    private static @Nullable Screen lastActionPrevious;

    private AfkBotDialogRouter() {}

    static void showDialog(
            AfkBotSession session, Holder<Dialog> dialogHolder, @Nullable Screen explicitPrevious) {
        if (session == null || dialogHolder == null || !dialogHolder.isBound()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> showDialogOnMainThread(mc, session, dialogHolder, explicitPrevious));
    }

    static void clearForSession(AfkBotSession session) {
        if (session == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> clearOnMainThread(mc, session));
    }

    private static void showDialogOnMainThread(
            Minecraft mc,
            AfkBotSession session,
            Holder<Dialog> dialogHolder,
            @Nullable Screen explicitPrevious) {
        if (!session.isWantRunning()) {
            return;
        }
        boolean activeCurrentlyShown = activeScreen != null && HostScreens.current() == activeScreen;
        if (!activeCurrentlyShown && activeScreen != null) {
            activeOwner = null;
            activeScreen = null;
            lastActionMillis = 0L;
            lastActionPrevious = null;
        }
        if (activeScreen != null && activeOwner != null && activeOwner != session) {
            QUEUE.removeIf(item -> item.session == session);
            QUEUE.addLast(new PendingDialog(session, dialogHolder));
            if (mc.player != null) {
                Debug.chat("§b" + session.prefix()
                        + " 收到服务器弹窗，已加入队列（当前待处理 " + QUEUE.size() + " 个）");
            }
            return;
        }
        openNow(mc, session, dialogHolder, explicitPrevious);
    }

    private static void openNow(
            Minecraft mc,
            AfkBotSession session,
            Holder<Dialog> dialogHolder,
            @Nullable Screen explicitPrevious) {
        Screen previous = explicitPrevious;
        try {
            Screen current = HostScreens.current();
            previous = explicitPrevious != null ? explicitPrevious : current;
            if (previous != null && previous == activeScreen) {
                previous = baseRestoreScreen != null ? baseRestoreScreen : unwrapDialogPrevious(previous);
            } else if (activeScreen == null) {
                baseRestoreScreen = previous;
            }
            int openedGen = session.currentGeneration();
            DialogConnectionAccess access = new DialogConnectionAccess() {
                @Override
                public void disconnect(Component reason) {
                    session.onRemoteDisconnect(openedGen, reason);
                }

                @Override
                public void runCommand(String cmd, Screen prev) {
                    if (cmd != null && !cmd.isBlank()) {
                        String normalized = cmd.startsWith("/") ? cmd.substring(1).trim() : cmd.trim();
                        if (!normalized.isEmpty()) {
                            if (session.state() == AfkBotSession.State.ONLINE) {
                                markActionSubmitted();
                                session.send(new ServerboundChatCommandPacket(normalized));
                            } else {
                                session.notifyMainChat(
                                        "§e" + session.prefix() + " 当前处于配置阶段，无法通过弹窗执行聊天命令: /" + normalized);
                            }
                        }
                    }
                }

                @Override
                public void openDialog(Holder<Dialog> next, Screen prev) {
                    showDialog(session, next, prev);
                }

                @Override
                public void sendCustomAction(Identifier id, Optional<Tag> payload) {
                    if (id != null) {
                        markActionSubmitted();
                        session.send(new ServerboundCustomClickActionPacket(id, payload));
                    }
                }

                @Override
                public ServerLinks serverLinks() {
                    return ServerLinks.EMPTY;
                }
            };
            DialogScreen<?> screen = DialogScreens.createFromData(dialogHolder.value(), previous, access);
            if (screen == null) {
                Debug.info("[SFH+]" + session.prefix()
                        + " 暂不支持该服务器弹窗类型: " + dialogHolder.value().getClass().getSimpleName());
                openNextQueuedOrRestore(mc, previous);
                return;
            }
            ensureHook();
            activeOwner = session;
            activeScreen = screen;
            lastActionMillis = 0L;
            lastActionPrevious = null;
            HostScreens.set(mc, screen);
            Debug.info("[SFH+]" + session.prefix()
                    + " 已转发服务器弹窗到主界面: " + dialogHolder.value().common().title().getString());
            if (mc.player != null) {
                String queueNote = QUEUE.isEmpty() ? "" : "（队列剩余 " + QUEUE.size() + " 个）";
                Debug.chat("§b" + session.prefix()
                        + " 收到服务器弹窗，操作将直接提交给该小号" + queueNote + "。");
            }
        } catch (Throwable t) {
            Debug.info("[SFH+]" + session.prefix() + " 打开服务器弹窗失败: " + t.getMessage());
            Screen restore = (previous != null && previous == activeScreen) ? baseRestoreScreen : previous;
            if (activeOwner == session) {
                activeOwner = null;
                activeScreen = null;
                lastActionMillis = 0L;
                lastActionPrevious = null;
            }
            openNextQueuedOrRestore(mc, restore);
        }
    }

    private static void clearOnMainThread(Minecraft mc, AfkBotSession session) {
        QUEUE.removeIf(item -> item.session == session);
        if (activeOwner != session) {
            return;
        }
        Screen dialog = activeScreen;
        Screen restore = baseRestoreScreen != null ? baseRestoreScreen : unwrapDialogPrevious(dialog);
        activeOwner = null;
        activeScreen = null;
        lastActionMillis = 0L;
        lastActionPrevious = null;
        if (dialog != null && HostScreens.current() == dialog) {
            openNextQueuedOrRestore(mc, restore == dialog ? null : restore);
        } else if (QUEUE.isEmpty()) {
            baseRestoreScreen = null;
        }
    }

    private static void closeActiveDialogOnly(Minecraft mc) {
        Screen dialog = activeScreen;
        if (dialog == null) {
            return;
        }
        Screen restore = baseRestoreScreen != null ? baseRestoreScreen : unwrapDialogPrevious(dialog);
        activeOwner = null;
        activeScreen = null;
        lastActionMillis = 0L;
        lastActionPrevious = null;
        if (HostScreens.current() == dialog) {
            openNextQueuedOrRestore(mc, restore == dialog ? null : restore);
        } else if (QUEUE.isEmpty()) {
            baseRestoreScreen = null;
        }
    }

    private static void openNextQueuedOrRestore(Minecraft mc, @Nullable Screen restore) {
        while (!QUEUE.isEmpty()) {
            PendingDialog next = QUEUE.pollFirst();
            if (next != null && next.session.isWantRunning() && next.dialog.isBound()) {
                openNow(mc, next.session, next.dialog, restore);
                return;
            }
        }
        baseRestoreScreen = null;
        HostScreens.set(mc, restore);
    }

    private static void markActionSubmitted() {
        lastActionMillis = System.currentTimeMillis();
        lastActionPrevious = unwrapDialogPrevious(activeScreen);
    }

    private static boolean matchesActiveWaitingScreen(Screen screen) {
        if (!(screen instanceof WaitingForResponseScreen wrs) || activeScreen == null) {
            return false;
        }
        if (System.currentTimeMillis() - lastActionMillis > 3000L) {
            return false;
        }
        return wrs.previousScreen() == lastActionPrevious;
    }

    private static @Nullable Screen unwrapDialogPrevious(@Nullable Screen screen) {
        if (screen instanceof DialogScreen<?> ds) {
            return ds.previousScreen();
        }
        if (screen instanceof WaitingForResponseScreen wrs) {
            return wrs.previousScreen();
        }
        return null;
    }

    private static void ensureHook() {
        if (!HOOK_REGISTERED.compareAndSet(false, true)) {
            return;
        }
        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            AfkBotSession owner = activeOwner;
            if (owner == null) {
                return;
            }
            if (screen != activeScreen) {
                // 提交弹窗按钮后原版会同步切到 WaitingForResponseScreen（默认前 5 秒禁 ESC 且隐藏返回按钮），一并接管收起入口
                if (!matchesActiveWaitingScreen(screen)) {
                    return;
                }
                activeScreen = screen;
            }
            String label = "[" + owner.botId() + "] 关闭 (ESC)";
            int textW = client.font.width(label);
            int btnW = Math.max(84, Math.min(200, textW + 16));
            int btnH = 20;
            int btnX = Math.max(4, scaledWidth - btnW - 8);
            int btnY = 8;
            Button closeBtn = Button.builder(Component.literal(label), b -> closeActiveDialogOnly(client))
                    .bounds(btnX, btnY, btnW, btnH)
                    .build();
            Screens.getWidgets(screen).add(closeBtn);
            // 无论服务端 Dialog 是否设置 canCloseWithEscape=false，或等待屏仍在倒计时，都允许主号按 ESC 收起而不踢掉小号
            ScreenKeyboardEvents.allowKeyPress(screen).register((s, keyEvent) -> {
                if (s == activeScreen && keyEvent.key() == InputConstants.KEY_ESCAPE) {
                    closeActiveDialogOnly(client);
                    return false;
                }
                return true;
            });
        });
    }
}
