package me.zuogeren.slimefunhelperplus.module.afkbot;

import java.util.List;
import me.matl114.utils.Debug;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import me.matl114.utils.commands.commandGroup.AbstractMainCommand;
import me.matl114.utils.commands.commandGroup.CommandContext;
import me.matl114.utils.commands.commandGroup.SubCommand;
import me.matl114.utils.commands.commandGroup.TreeSubCommand;
import me.matl114.utils.commands.params.ArgumentInputStream;
import me.matl114.utils.commands.params.ArgumentReader;
import me.matl114.utils.commands.params.SimpleCommandArgs;
import me.matl114.utils.commands.params.api.CommandExecution;

/**
 * {@code AfkBot} 的双叹号命令组（{@code /!!afkbot}）。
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
                .name("start")
                .helper("message.command.afkbot.start.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("address")
                        .defaultValue("")
                        .build())
                .post(e -> e.executor(this::onStart))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("stop")
                .helper("message.command.afkbot.stop.help")
                .post(e -> e.executor(CommandContext.run(this::onStop)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("status")
                .helper("message.command.afkbot.status.help")
                .post(e -> e.executor(CommandContext.run(this::onStatus)))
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
                        .name("count")
                        .defaultValue("10")
                        .build())
                .post(e -> e.executor(this::onLog))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("accounts")
                .helper("message.command.afkbot.accounts.help")
                .post(e -> e.executor(CommandContext.run(this::onAccounts)))
                .complete();
    }

    private boolean onStart(CommandExecution sender, ArgumentInputStream args, ArgumentReader reader) {
        String address = args.nextArg();
        module.startWithAddress(address);
        return true;
    }

    private void onStop() {
        module.session.stop(false);
        if (module.enable.get()) {
            module.enable.set(false);
        }
    }

    private void onStatus() {
        AfkBotSession s = module.session;
        sendMsg("§b[AfkBot] 状态: §f" + s.state().label()
                + " §7| 地址: §e" + (s.activeAddress() == null ? "未连接" : s.activeAddress())
                + " §7| 账号: §f" + s.accountSummary());
        if (s.state() == AfkBotSession.State.ONLINE) {
            sendMsg("§7  在线时长: §a" + s.onlineSeconds() + "s"
                    + " §7| 坐标: §f" + s.positionText()
                    + " §7| 生命: §c" + String.format("%.1f", s.lastHealth()));
        } else if (s.state() == AfkBotSession.State.RECONNECTING) {
            sendMsg("§7  重连倒计时: §e" + s.reconnectSecondsLeft() + "s");
        }
        String lastError = s.lastError();
        if (lastError != null && !lastError.isBlank()) {
            sendMsg("§7  最近信息: §e" + lastError);
        }
    }

    private boolean onChat(CommandExecution sender, ArgumentInputStream args, ArgumentReader reader) {
        String text = reader.getRemainingArgStr().trim();
        if (text.isEmpty()) {
            sendMsg("§e[AfkBot] 用法: /!!afkbot chat <消息或/命令>");
            return true;
        }
        if (module.session.sendChat(text)) {
            sendMsg("§a[AfkBot] 已代发: §f" + text);
        } else {
            sendMsg("§c[AfkBot] 当前小号不在线，无法发送。");
        }
        return true;
    }

    private boolean onLog(CommandExecution sender, ArgumentInputStream args, ArgumentReader reader) {
        int count = 10;
        String raw = args.nextArg();
        if (raw != null && !raw.isBlank()) {
            try {
                count = Math.max(1, Math.min(50, Integer.parseInt(raw)));
            } catch (NumberFormatException ignored) {
                // 非法数字回退默认 10 条
            }
        }
        List<AfkBotSession.ChatLine> lines = module.session.recentChat(count);
        if (lines.isEmpty()) {
            sendMsg("§7[AfkBot] 暂无聊天记录。");
            return true;
        }
        sendMsg("§b[AfkBot] 最近 " + lines.size() + " 条聊天记录：");
        for (AfkBotSession.ChatLine line : lines) {
            Component formatted = Component.literal("[" + line.time() + "] ")
                    .withStyle(ChatFormatting.GRAY)
                    .append(Component.empty().withStyle(ChatFormatting.WHITE).append(line.component().copy()));
            Debug.chat(formatted);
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

    private static void sendMsg(String msg) {
        Debug.chat(msg);
    }
}
