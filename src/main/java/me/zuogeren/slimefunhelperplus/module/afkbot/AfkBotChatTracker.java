package me.zuogeren.slimefunhelperplus.module.afkbot;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.resources.ResourceKey;
import org.jetbrains.annotations.Nullable;

/**
 * 挂机小号聊天环形日志、版本号追踪及系统/公屏/私聊分类器。
 */
final class AfkBotChatTracker {
    private enum ChatKind {
        SYSTEM,
        PUBLIC_PLAYER,
        PRIVATE_MESSAGE
    }

    private record BotArrowMatcher(String name, Pattern pattern) {}

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final Pattern LEGACY_CODE_PATTERN = Pattern.compile("§.");
    private static final Pattern PRIVATE_TAG_PATTERN =
            Pattern.compile("\\[(?:私聊|密语|私信|msg|pm|whisper)\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern PRIVATE_ARROW_PATTERN = Pattern.compile(
            "\\[(?:我|你|me|you)\\s*(?:->|→|»)\\s*[^\\]\\r\\n]{1,40}\\]|\\[[^\\]\\r\\n]{1,40}\\s*(?:->|→|»)\\s*(?:我|你|me|you)\\]",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PLAYER_ANGLE_CHAT_PATTERN =
            Pattern.compile("^(?:\\[[^\\]\\r\\n]{1,16}\\]\\s*){0,4}<([A-Za-z0-9_]{2,16})>\\s+\\S");
    private static final Pattern PLAYER_COLON_CHAT_PATTERN =
            Pattern.compile("^(?:\\[[^\\]\\r\\n]{1,16}\\]\\s*){0,4}([A-Za-z0-9_]{3,16})\\s*(?:»|›|:|：)\\s*\\S");
    private static final Set<String> SYSTEM_SENDERS = Set.of(
            "server", "system", "info", "warn", "warning", "error", "tip", "tips", "notice", "hint",
            "help", "admin", "console", "broadcast", "announcement", "debug", "usage", "note", "alert",
            "status", "discord", "qq", "auth", "login", "register", "pvp", "npc", "bot", "http", "https",
            "mail", "shop", "afkbot");

    private final AfkBotSession session;
    private final AfkBotModule module;
    private final Object lock = new Object();
    private final Deque<AfkBotSession.ChatLine> chatLog = new ArrayDeque<>();
    private long chatVersion;
    private volatile @Nullable BotArrowMatcher cachedBotArrowMatcher;

    AfkBotChatTracker(AfkBotSession session, AfkBotModule module) {
        this.session = session;
        this.module = module;
    }

    List<AfkBotSession.ChatLine> recentChat(int limit) {
        synchronized (lock) {
            int size = chatLog.size();
            int count = Math.min(Math.max(1, limit), size);
            int skip = size - count;
            List<AfkBotSession.ChatLine> result = new ArrayList<>(count);
            int i = 0;
            for (AfkBotSession.ChatLine line : chatLog) {
                if (i++ >= skip) {
                    result.add(line);
                }
            }
            return result;
        }
    }

    List<AfkBotSession.ChatLine> allChat() {
        synchronized (lock) {
            return new ArrayList<>(chatLog);
        }
    }

    long chatVersion() {
        synchronized (lock) {
            return chatVersion;
        }
    }

    int chatSize() {
        synchronized (lock) {
            return chatLog.size();
        }
    }

    void clearChatLog() {
        synchronized (lock) {
            chatLog.clear();
            chatVersion++;
        }
    }

    void onSystemChat(Component content, boolean overlay) {
        if (overlay || content == null) {
            return;
        }
        recordChat(content, classifyComponent(content, 0));
    }

    void onPlayerChat(ClientboundPlayerChatPacket packet) {
        if (packet == null) {
            return;
        }
        Component text = null;
        //#if MC >= 260300
        //$$ Optional<Component> unsigned = packet.unsignedContent();
        //$$ if (unsigned != null && unsigned.isPresent()) {
        //$$     text = unsigned.get();
        //$$ }
        //#else
        text = packet.unsignedContent();
        //#endif
        Component body = text != null ? text : Component.literal(packet.body().content());
        Component decorated = packet.chatType().decorate(body);
        recordChat(decorated, classifyChatType(packet.chatType(), decorated));
    }

    void onDisguisedChat(Component message, ChatType.Bound chatType) {
        if (message == null) {
            return;
        }
        Component decorated = chatType != null ? chatType.decorate(message) : message;
        recordChat(decorated, classifyChatType(chatType, decorated));
    }

    private ChatKind classifyChatType(@Nullable ChatType.Bound bound, Component decorated) {
        if (bound != null && bound.chatType() != null) {
            Optional<ResourceKey<ChatType>> keyOpt = bound.chatType().unwrapKey();
            if (keyOpt.isPresent()) {
                ResourceKey<ChatType> key = keyOpt.get();
                if (ChatType.MSG_COMMAND_INCOMING.equals(key) || ChatType.MSG_COMMAND_OUTGOING.equals(key)) {
                    return ChatKind.PRIVATE_MESSAGE;
                }
                if (ChatType.CHAT.equals(key)
                        || ChatType.EMOTE_COMMAND.equals(key)
                        || ChatType.TEAM_MSG_COMMAND_INCOMING.equals(key)
                        || ChatType.TEAM_MSG_COMMAND_OUTGOING.equals(key)) {
                    return ChatKind.PUBLIC_PLAYER;
                }
            }
        }
        return classifyComponent(decorated, 0);
    }

    private ChatKind classifyComponent(Component content, int depth) {
        if (content == null || depth > 4) {
            return ChatKind.SYSTEM;
        }
        if (content.getContents() instanceof TranslatableContents translatable) {
            String key = translatable.getKey();
            if ("commands.message.display.incoming".equals(key)
                    || "commands.message.display.outgoing".equals(key)) {
                return ChatKind.PRIVATE_MESSAGE;
            }
            if ("chat.type.text".equals(key)
                    || "chat.type.emote".equals(key)
                    || "chat.type.team.text".equals(key)
                    || "chat.type.team.sent".equals(key)) {
                return ChatKind.PUBLIC_PLAYER;
            }
        }
        String plain = LEGACY_CODE_PATTERN.matcher(content.getString()).replaceAll("").trim();
        if (plain.isEmpty()) {
            return ChatKind.SYSTEM;
        }
        if (isPrivateMessageText(plain)) {
            return ChatKind.PRIVATE_MESSAGE;
        }
        if (isPublicPlayerChatText(plain)) {
            return ChatKind.PUBLIC_PLAYER;
        }
        for (Component sibling : content.getSiblings()) {
            ChatKind childKind = classifyComponent(sibling, depth + 1);
            if (childKind == ChatKind.PRIVATE_MESSAGE) {
                return ChatKind.PRIVATE_MESSAGE;
            }
        }
        return ChatKind.SYSTEM;
    }

    private boolean isPrivateMessageText(String plain) {
        String lower = plain.toLowerCase(Locale.ROOT);
        if (lower.contains("whispers to you")
                || lower.contains("whisper to you")
                || lower.contains("you whisper to")
                || plain.contains("悄悄地对你说")
                || plain.contains("对你悄悄说")
                || plain.contains("你悄悄地对")
                || plain.contains("悄悄对你说")) {
            return true;
        }
        if (PRIVATE_TAG_PATTERN.matcher(plain).find() || PRIVATE_ARROW_PATTERN.matcher(plain).find()) {
            return true;
        }
        String name = session.activeUsername();
        if (name != null && !name.isBlank()) {
            BotArrowMatcher matcher = cachedBotArrowMatcher;
            if (matcher == null || !name.equals(matcher.name())) {
                String botName = Pattern.quote(name);
                Pattern compiled = Pattern.compile(
                        "\\[" + botName + "\\s*(?:->|→|»)\\s*[^\\]\\r\\n]{1,40}\\]|\\[[^\\]\\r\\n]{1,40}\\s*(?:->|→|»)\\s*"
                                + botName + "\\]",
                        Pattern.CASE_INSENSITIVE);
                matcher = new BotArrowMatcher(name, compiled);
                cachedBotArrowMatcher = matcher;
            }
            if (matcher.pattern().matcher(plain).find()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPublicPlayerChatText(String plain) {
        Matcher angleMatcher = PLAYER_ANGLE_CHAT_PATTERN.matcher(plain);
        if (angleMatcher.find() && !SYSTEM_SENDERS.contains(angleMatcher.group(1).toLowerCase(Locale.ROOT))) {
            return true;
        }
        Matcher colonMatcher = PLAYER_COLON_CHAT_PATTERN.matcher(plain);
        return colonMatcher.find() && !SYSTEM_SENDERS.contains(colonMatcher.group(1).toLowerCase(Locale.ROOT));
    }

    private void recordChat(Component content, ChatKind kind) {
        if (content == null || content.getString().isBlank()) {
            return;
        }
        Component copy = content.copy();
        int maxLines = Math.max(10, module.chatLogSize.get());
        String time = LocalTime.now().format(TIME_FMT);
        synchronized (lock) {
            chatLog.addLast(new AfkBotSession.ChatLine(time, copy));
            while (chatLog.size() > maxLines) {
                chatLog.removeFirst();
            }
            chatVersion++;
        }
        if (module.forwardChat.get() && !(module.ignoreOtherPlayerChat.get() && kind == ChatKind.PUBLIC_PLAYER)) {
            Component formatted = Component.literal(session.prefix() + " ")
                    .withStyle(ChatFormatting.GRAY)
                    .append(Component.empty().withStyle(ChatFormatting.WHITE).append(copy.copy()));
            session.notifyMainChat(formatted);
        }
    }
}
