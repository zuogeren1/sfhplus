package me.zuogeren.slimefunhelperplus.module.afkbot;

import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import me.matl114.managers.Tasks;
import me.matl114.utils.Debug;
import me.matl114.utils.commands.commandGroup.AbstractMainCommand;
import me.matl114.utils.commands.commandGroup.CommandContext;
import me.matl114.utils.commands.commandGroup.SubCommand;
import me.matl114.utils.commands.commandGroup.TreeSubCommand;
import me.matl114.utils.commands.params.ArgumentInputStream;
import me.matl114.utils.commands.params.ArgumentReader;
import me.matl114.utils.commands.params.SimpleCommandArgs;
import me.matl114.utils.commands.params.api.CommandExecution;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * {@code AfkBot} 的双叹号命令组（{@code /!!afkbot}），支持多小号管理、独立/批量启停、代发聊天与日志查询。
 */
public final class AfkBotCommand extends AbstractMainCommand {
    private final AfkBotModule module;

    public final TreeSubCommand main = mainBuilder().name("afkbot").build();

    {
        setMainName("afkbot");
        initSubCommands();
    }

    public AfkBotCommand(AfkBotModule module) {
        this.module = module;
    }

    private void initSubCommands() {
        main.subBuilder(SubCommand.taskBuilder())
                .name("gui")
                .helper("message.command.afkbot.gui.help")
                .post(e -> e.executor(CommandContext.run(this::onGui)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("list")
                .helper("message.command.afkbot.list.help")
                .post(e -> e.executor(CommandContext.run(this::onList)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("start")
                .helper("message.command.afkbot.start.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("target")
                        .defaultValue("")
                        .tabSupplier(this::botIdsWithAll)
                        .build())
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("address")
                        .defaultValue("")
                        .build())
                .post(e -> e.executor(this::onStart))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("stop")
                .helper("message.command.afkbot.stop.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("target")
                        .defaultValue("all")
                        .tabSupplier(this::botIdsWithAll)
                        .build())
                .post(e -> e.executor(this::onStop))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("status")
                .helper("message.command.afkbot.status.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("bot")
                        .defaultValue("")
                        .tabSupplier(this::botIdsOnly)
                        .build())
                .post(e -> e.executor(this::onStatus))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("chat")
                .helper("message.command.afkbot.chat.help")
                .post(e -> e.executor(this::onChat))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("log")
                .helper("message.command.afkbot.log.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("bot")
                        .defaultValue("")
                        .tabSupplier(this::botIdsOnly)
                        .build())
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("count")
                        .defaultValue("10")
                        .build())
                .post(e -> e.executor(this::onLog))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("add")
                .helper("message.command.afkbot.add.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("name")
                        .defaultValue("")
                        .build())
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("mode")
                        .defaultValue("offline")
                        .tabSupplier(() -> Stream.of("offline", "ias"))
                        .build())
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("account")
                        .defaultValue("")
                        .build())
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("address")
                        .defaultValue("")
                        .build())
                .post(e -> e.executor(this::onAdd))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("remove")
                .helper("message.command.afkbot.remove.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("bot")
                        .defaultValue("")
                        .tabSupplier(this::botIdsOnly)
                        .build())
                .post(e -> e.executor(this::onRemove))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("accounts")
                .helper("message.command.afkbot.accounts.help")
                .post(e -> e.executor(CommandContext.run(this::onAccounts)))
                .complete();
    }

    private Stream<String> botIdsOnly() {
        return module.manager.botIds().stream();
    }

    private Stream<String> botIdsWithAll() {
        return Stream.concat(Stream.of("all"), module.manager.botIds().stream());
    }

    private void onGui() {
        Tasks.scheduleDelayed(AfkBotManagerScreen::open, 1);
    }

    private void onList() {
        List<AfkBotSession> list = module.manager.listSessions();
        if (list.isEmpty()) {
            sendMsg("§7[AfkBot] 暂无已配置小号，使用 /!!afkbot gui 或 /!!afkbot add 新增。");
            return;
        }
        sendMsg("§b[AfkBot] 小号列表（在线 §a" + module.manager.onlineCount()
                + "§b / 运行 §e" + module.manager.runningCount()
                + "§b / 共 §f" + list.size() + "§b）：");
        for (AfkBotSession s : list) {
            AfkBotProfile p = s.profile();
            String addr = p.serverAddress.isEmpty() ? "默认服" : p.serverAddress;
            sendMsg("§7  - §f" + s.botId()
                    + " §7[" + stateColor(s.state()) + s.state().label() + "§7]"
                    + " §7| " + p.accountDisplay()
                    + " §7| §e" + addr);
        }
    }

    private boolean onStart(CommandExecution sender, ArgumentInputStream args, ArgumentReader reader) {
        String target = trim(args.nextArg());
        String address = trim(args.nextArg());
        if (target.isEmpty()) {
            AfkBotSession sole = module.manager.singleSessionOrNull();
            if (sole != null) {
                module.manager.startBot(sole.botId(), null);
                return true;
            }
            sendMsg("§e[AfkBot] 当前有多个小号，请指定名称或 all：/!!afkbot start <小号名|all> [服务器地址]");
            sendBotHint();
            return true;
        }
        if ("all".equalsIgnoreCase(target)) {
            module.manager.startAll(address.isEmpty() ? null : address);
            return true;
        }
        AfkBotSession found = module.manager.findSession(target);
        if (found != null) {
            module.manager.startBot(found.botId(), address.isEmpty() ? null : address);
            return true;
        }
        // 兼容旧单号习惯：仅配置 1 个小号且首参看起来是服务器地址时直接按地址启动
        AfkBotSession sole = module.manager.singleSessionOrNull();
        if (sole != null && address.isEmpty() && looksLikeAddress(target)) {
            module.manager.startBot(sole.botId(), target);
            return true;
        }
        sendMsg("§c[AfkBot] 找不到小号: " + target);
        sendBotHint();
        return true;
    }

    private boolean onStop(CommandExecution sender, ArgumentInputStream args, ArgumentReader reader) {
        String target = trim(args.nextArg());
        if (target.isEmpty() || "all".equalsIgnoreCase(target)) {
            module.manager.stopAll(false);
            if (module.enable.get()) {
                module.enable.set(false);
            }
            return true;
        }
        module.manager.stopBot(target, false);
        return true;
    }

    private boolean onStatus(CommandExecution sender, ArgumentInputStream args, ArgumentReader reader) {
        String target = trim(args.nextArg());
        if (!target.isEmpty()) {
            AfkBotSession found = module.manager.findSession(target);
            if (found == null) {
                sendMsg("§c[AfkBot] 找不到小号: " + target);
                sendBotHint();
                return true;
            }
            printDetailedStatus(found);
            return true;
        }
        List<AfkBotSession> list = module.manager.listSessions();
        if (list.isEmpty()) {
            sendMsg("§7[AfkBot] 暂无已配置小号。");
            return true;
        }
        if (list.size() == 1) {
            printDetailedStatus(list.get(0));
            return true;
        }
        sendMsg("§b[AfkBot] 状态总览（在线 §a" + module.manager.onlineCount()
                + "§b / 运行 §e" + module.manager.runningCount()
                + "§b / 共 §f" + list.size() + "§b）：");
        for (AfkBotSession s : list) {
            StringBuilder line = new StringBuilder();
            line.append("§7  - §f").append(s.botId())
                    .append(" §7[").append(stateColor(s.state())).append(s.state().label()).append("§7]");
            if (s.state() == AfkBotSession.State.ONLINE) {
                line.append(" §a").append(s.onlineSeconds()).append("s")
                        .append(" §7| HP:§c").append(String.format("%.1f", s.lastHealth()))
                        .append(" §7| ").append(s.positionText());
            } else if (s.state() == AfkBotSession.State.QUEUED) {
                line.append(" §e排队 ").append(s.queuedSecondsLeft()).append("s");
            } else if (s.state() == AfkBotSession.State.RECONNECTING) {
                line.append(" §e重连 ").append(s.reconnectSecondsLeft()).append("s");
            } else {
                String err = s.lastError();
                if (err != null && !err.isBlank()) {
                    line.append(" §e").append(err);
                }
            }
            sendMsg(line.toString());
        }
        return true;
    }

    private void printDetailedStatus(AfkBotSession s) {
        sendMsg("§b" + s.prefix() + " 状态: " + stateColor(s.state()) + s.state().label()
                + " §7| 地址: §e" + (s.activeAddress() == null ? "未连接" : s.activeAddress())
                + " §7| 账号: §f" + s.accountSummary());
        if (s.state() == AfkBotSession.State.ONLINE) {
            sendMsg("§7  在线时长: §a" + s.onlineSeconds() + "s"
                    + " §7| 坐标: §f" + s.positionText()
                    + " §7| 生命: §c" + String.format("%.1f", s.lastHealth()));
        } else if (s.state() == AfkBotSession.State.QUEUED) {
            sendMsg("§7  排队启动倒计时: §e" + s.queuedSecondsLeft() + "s");
        } else if (s.state() == AfkBotSession.State.RECONNECTING) {
            sendMsg("§7  重连倒计时: §e" + s.reconnectSecondsLeft() + "s");
        }
        String lastError = s.lastError();
        if (lastError != null && !lastError.isBlank()) {
            sendMsg("§7  最近信息: §e" + lastError);
        }
    }

    private boolean onChat(CommandExecution sender, ArgumentInputStream args, ArgumentReader reader) {
        String remaining = reader.getRemainingArgStr().trim();
        if (remaining.isEmpty()) {
            sendMsg("§e[AfkBot] 用法: /!!afkbot chat <小号名|all> <消息或/命令>");
            return true;
        }
        String firstToken;
        String rest;
        int sp = remaining.indexOf(' ');
        if (sp >= 0) {
            firstToken = remaining.substring(0, sp).trim();
            rest = remaining.substring(sp + 1).trim();
        } else {
            firstToken = remaining;
            rest = "";
        }

        if ("all".equalsIgnoreCase(firstToken)) {
            if (rest.isEmpty()) {
                sendMsg("§e[AfkBot] 用法: /!!afkbot chat all <消息或/命令>");
                return true;
            }
            List<AfkBotSession> online = module.manager.onlineSessions();
            if (online.isEmpty()) {
                sendMsg("§c[AfkBot] 当前没有任何在线小号。");
                return true;
            }
            int sent = 0;
            for (AfkBotSession bot : online) {
                if (bot.sendChat(rest)) {
                    sent++;
                }
            }
            sendMsg("§a[AfkBot] 已向 §f" + sent + "§a 个在线小号代发: §f" + rest);
            return true;
        }

        AfkBotSession target = module.manager.findSession(firstToken);
        if (target != null) {
            if (rest.isEmpty()) {
                sendMsg("§e[AfkBot] 用法: /!!afkbot chat " + target.botId() + " <消息或/命令>");
                return true;
            }
            if (target.sendChat(rest)) {
                sendMsg("§a" + target.prefix() + " 已代发: §f" + rest);
            } else {
                sendMsg("§c" + target.prefix() + " 当前不在线，无法发送。");
            }
            return true;
        }

        // 仅有一个在线小号时兼容旧用法：直接 /!!afkbot chat <消息>
        AfkBotSession soleOnline = module.manager.singleOnlineSessionOrNull();
        if (soleOnline != null) {
            if (soleOnline.sendChat(remaining)) {
                sendMsg("§a" + soleOnline.prefix() + " 已代发: §f" + remaining);
            } else {
                sendMsg("§c" + soleOnline.prefix() + " 发送失败。");
            }
            return true;
        }

        sendMsg("§c[AfkBot] 找不到小号 \"" + firstToken + "\"，多号在线时请写成 /!!afkbot chat <小号名|all> <消息>");
        sendBotHint();
        return true;
    }

    private boolean onLog(CommandExecution sender, ArgumentInputStream args, ArgumentReader reader) {
        String first = trim(args.nextArg());
        String second = trim(args.nextArg());
        AfkBotSession target = null;
        int count = 10;

        if (first.isEmpty()) {
            target = module.manager.singleSessionOrNull();
            if (target == null) {
                target = module.manager.singleOnlineSessionOrNull();
            }
            if (target == null) {
                sendMsg("§e[AfkBot] 请指定要查看日志的小号：/!!afkbot log <小号名> [条数]");
                sendBotHint();
                return true;
            }
        } else {
            Integer asCount = parsePositiveIntOrNull(first);
            if (asCount != null && second.isEmpty()) {
                AfkBotSession sole = module.manager.singleSessionOrNull();
                if (sole == null) {
                    sole = module.manager.singleOnlineSessionOrNull();
                }
                if (sole != null) {
                    target = sole;
                    count = Math.max(1, Math.min(50, asCount));
                }
            }
            if (target == null) {
                target = module.manager.findSession(first);
                if (target == null) {
                    sendMsg("§c[AfkBot] 找不到小号: " + first);
                    sendBotHint();
                    return true;
                }
                Integer parsedCount = parsePositiveIntOrNull(second);
                if (parsedCount != null) {
                    count = Math.max(1, Math.min(50, parsedCount));
                }
            }
        }

        List<AfkBotSession.ChatLine> lines = target.recentChat(count);
        if (lines.isEmpty()) {
            sendMsg("§7" + target.prefix() + " 暂无聊天记录。");
            return true;
        }
        sendMsg("§b" + target.prefix() + " 最近 " + lines.size() + " 条聊天记录：");
        for (AfkBotSession.ChatLine line : lines) {
            Component formatted = Component.literal("[" + line.time() + "] ")
                    .withStyle(ChatFormatting.GRAY)
                    .append(Component.empty().withStyle(ChatFormatting.WHITE).append(line.component().copy()));
            Debug.chat(formatted);
        }
        return true;
    }

    private boolean onAdd(CommandExecution sender, ArgumentInputStream args, ArgumentReader reader) {
        String name = trim(args.nextArg());
        String modeRaw = trim(args.nextArg()).toLowerCase(Locale.ROOT);
        String account = trim(args.nextArg());
        String address = trim(args.nextArg());
        if (name.isEmpty() || account.isEmpty()) {
            sendMsg("§e[AfkBot] 用法: /!!afkbot add <小号名> <offline|ias> <用户名或IAS账号> [服务器地址]");
            return true;
        }
        AfkBotModule.AccountMode mode =
                "ias".equals(modeRaw) ? AfkBotModule.AccountMode.IAS : AfkBotModule.AccountMode.OFFLINE;
        AfkBotProfile profile = new AfkBotProfile(
                name,
                mode,
                mode == AfkBotModule.AccountMode.OFFLINE ? account : name,
                mode == AfkBotModule.AccountMode.IAS ? account : "",
                "",
                address,
                "");
        try {
            AfkBotSession created = module.manager.createBot(profile);
            sendMsg("§a[AfkBot] 已新增小号 §f" + created.botId()
                    + " §7(" + created.profile().accountDisplay() + ")§a，可用 /!!afkbot start " + created.botId() + " 启动。");
        } catch (IllegalArgumentException e) {
            sendMsg("§c[AfkBot] 新增失败: " + e.getMessage());
        }
        return true;
    }

    private boolean onRemove(CommandExecution sender, ArgumentInputStream args, ArgumentReader reader) {
        String target = trim(args.nextArg());
        if (target.isEmpty()) {
            sendMsg("§e[AfkBot] 用法: /!!afkbot remove <小号名>");
            sendBotHint();
            return true;
        }
        if (module.manager.deleteBot(target)) {
            sendMsg("§e[AfkBot] 已删除小号档案: §f" + target);
        } else {
            sendMsg("§c[AfkBot] 找不到小号: " + target);
            sendBotHint();
        }
        return true;
    }

    private void onAccounts() {
        if (!AfkBotIasHelper.isIasLoaded()) {
            sendMsg("§e[AfkBot] 未安装 IAS 模组，当前仅支持离线账号模式。");
            return;
        }
        List<AfkBotIasHelper.IasAccountInfo> accounts = AfkBotIasHelper.listAccounts();
        if (accounts.isEmpty()) {
            sendMsg("§7[AfkBot] IAS 账号列表为空。");
            return;
        }
        sendMsg("§b[AfkBot] 可用 IAS 账号（" + accounts.size() + " 个）：");
        for (AfkBotIasHelper.IasAccountInfo info : accounts) {
            sendMsg("§7  #" + info.index() + " §f" + info.name()
                    + " §7[" + (info.online() ? "正版" : "离线")
                    + (info.requiresPassword() ? ", 需密码" : "") + "]");
        }
    }

    private void sendBotHint() {
        List<String> ids = module.manager.botIds();
        if (!ids.isEmpty()) {
            sendMsg("§7  可用小号: §f" + String.join(", ", ids));
        }
    }

    private static String stateColor(AfkBotSession.State state) {
        return switch (state) {
            case ONLINE -> "§a";
            case CONNECTING, LOGIN, CONFIGURING -> "§b";
            case QUEUED, RECONNECTING -> "§e";
            case IDLE -> "§7";
        };
    }

    private static boolean looksLikeAddress(String text) {
        return text.contains(".") || text.contains(":") || "localhost".equalsIgnoreCase(text);
    }

    private static @Nullable Integer parsePositiveIntOrNull(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            int v = Integer.parseInt(raw.trim());
            return v > 0 ? v : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String trim(@Nullable String s) {
        return s == null ? "" : s.trim();
    }

    private static void sendMsg(String msg) {
        Debug.chat(msg);
    }
}
