package me.zuogeren.slimefunhelperplus.module.shophelper;

import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import me.matl114.utils.Debug;
import me.matl114.utils.commands.commandGroup.AbstractMainCommand;
import me.matl114.utils.commands.commandGroup.CommandContext;
import me.matl114.utils.commands.commandGroup.SubCommand;
import me.matl114.utils.commands.commandGroup.TreeSubCommand;
import me.matl114.utils.commands.params.ArgumentInputStream;
import me.matl114.utils.commands.params.ArgumentReader;
import me.matl114.utils.commands.params.SimpleCommandArgs;
import me.matl114.utils.commands.params.api.CommandExecution;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;

/**
 * {@code ShopHelper} 的双叹号（{@code !!}）命令组，提供 {@code !!shophelper} / {@code !!sh} 入口。
 */
public final class ShopHelperCommand extends AbstractMainCommand {
    private final ShopHelperModule module;

    public final TreeSubCommand main = mainBuilder().name("shophelper").build();

    {
        setMainName("shophelper");
        initSubCommands();
    }

    public ShopHelperCommand(ShopHelperModule module) {
        this.module = module;
    }

    private void initSubCommands() {
        main.subBuilder(SubCommand.taskBuilder())
                .name("status")
                .helper("message.command.shophelper.status.help")
                .post(e -> e.executor(CommandContext.run(this::onStatus)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("sell")
                .helper("message.command.shophelper.sell.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("mode")
                        .defaultValue("list")
                        .tabSupplier(() -> Stream.of("list", "handall", "hand"))
                        .build())
                .post(e -> e.executor(CommandContext.run(this::onSell)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("entry")
                .helper("message.command.shophelper.entry.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("command")
                        .defaultValue("/shop")
                        .tabSupplier(() -> Stream.of("/shop", "/menu"))
                        .build())
                .post(e -> e.executor(this::onSetEntry))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("record")
                .helper("message.command.shophelper.record.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("action")
                        .defaultValue("toggle")
                        .tabSupplier(() -> Stream.of("toggle", "start", "stop", "clear"))
                        .build())
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("command")
                        .defaultValue("")
                        .tabSupplier(() -> Stream.of("/menu", "/shop"))
                        .build())
                .post(e -> e.executor(CommandContext.run(this::onRecord)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("selllist")
                .helper("message.command.shophelper.selllist.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("action")
                        .defaultValue("list")
                        .tabSupplier(() -> Stream.of("add", "remove", "list", "clear"))
                        .build())
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("rule")
                        .defaultValue("")
                        .build())
                .post(e -> e.executor(CommandContext.run(this::onSellList)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("cancel")
                .helper("message.command.shophelper.cancel.help")
                .post(e -> e.executor(CommandContext.run(this::onCancel)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("debug")
                .helper("message.command.shophelper.debug.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("state")
                        .defaultValue("toggle")
                        .tabSupplier(() -> Stream.of("toggle", "on", "off"))
                        .build())
                .post(e -> e.executor(CommandContext.run(this::onDebug)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("inspect")
                .helper("message.command.shophelper.inspect.help")
                .post(e -> e.executor(CommandContext.run(this::onInspect)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("cache")
                .helper("message.command.shophelper.cache.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("action")
                        .defaultValue("status")
                        .tabSupplier(() -> Stream.of("status", "clear"))
                        .build())
                .post(e -> e.executor(CommandContext.run(this::onCache)))
                .complete();
    }

    private void onStatus(ArgumentInputStream re) {
        ShopServerProfile profile = module.getStore().getCurrentProfile();
        String cmd = (profile.entryCommand == null || profile.entryCommand.isBlank())
                ? module.defaultEntryCommand.get() + " (默认)"
                : profile.entryCommand;
        Debug.chat(
                "§b[ShopHelper] 服务器: §f"
                        + profile.serverKey
                        + " §7| 插件: §e"
                        + module.shopPlugin.get().getDisplay().getString()
                        + " §7| 启用: §f"
                        + module.isActive());
        Debug.chat(
                "§7  入口: §f"
                        + cmd
                        + " §7(录制步骤 "
                        + profile.entrySteps.size()
                        + " 步) | 本服自定义出售规则 "
                        + profile.customSellRules.size()
                        + " 条 | 已缓存商品 "
                        + profile.catalog.size()
                        + " 项");
    }

    private void onSell(ArgumentInputStream re) {
        if (!module.ensureEnabledWithHint()) {
            return;
        }
        String raw = re.nextArg();
        QuickSellMode mode = parseQuickSellMode(raw);
        module.getEngine().startQuickSell(mode);
    }

    private boolean onSetEntry(CommandExecution context, ArgumentInputStream re, ArgumentReader reader) {
        String first = re.nextArg();
        StringBuilder sb = new StringBuilder(first == null ? "" : first);
        String[] remaining = reader.getRemainingArgs();
        if (remaining != null) {
            for (String part : remaining) {
                if (part != null && !part.isBlank()) {
                    sb.append(' ').append(part);
                }
            }
        }
        String normalized = SilentShopEngine.normalizeCommand(sb.toString());
        if (normalized.isEmpty()) {
            Debug.chat("§e[ShopHelper] 用法: !!shophelper entry </shop|/menu ...>");
            return true;
        }
        ShopServerProfile profile = module.getStore().getCurrentProfile();
        profile.entryCommand = normalized;
        profile.catalogComplete = false;
        profile.catalogEntrySignature = "";
        module.getStore().saveProfile(profile);
        Debug.chat("§a[ShopHelper] 已为服务器 §f" + profile.serverKey + "§a 设置入口命令: §e" + normalized);
        return true;
    }

    private void onRecord(ArgumentInputStream re) {
        String action = re.nextArg();
        String cmd = re.nextArg();
        String normalized = action == null ? "toggle" : action.toLowerCase(Locale.ROOT);
        switch (normalized) {
            case "start" -> {
                if (!module.getEngine().isRecordingEntry()) {
                    module.getEngine().toggleRecording(cmd);
                } else {
                    Debug.chat("§e[ShopHelper] 已经在录制中，点完菜单后执行 !!shophelper record stop 保存。");
                }
            }
            case "stop" -> {
                if (module.getEngine().isRecordingEntry()) {
                    module.getEngine().stopAndSaveRecording();
                } else {
                    Debug.chat("§e[ShopHelper] 当前未在录制入口。");
                }
            }
            case "clear" -> module.getEngine().clearRecordedEntry();
            default -> module.getEngine().toggleRecording(cmd);
        }
    }

    private void onSellList(ArgumentInputStream re) {
        String action = re.nextArg();
        String explicitRule = re.nextArg();
        String normalized = action == null ? "list" : action.toLowerCase(Locale.ROOT);
        ShopServerProfile profile = module.getStore().getCurrentProfile();
        switch (normalized) {
            case "add" -> {
                String rule = resolveRuleInput(explicitRule);
                if (rule.isEmpty()) {
                    Debug.chat("§e[ShopHelper] 请手持物品或传入物品 ID（如 !!shophelper selllist add sf:GOLD_24K）");
                    return;
                }
                if (profile.customSellRules.contains(rule)) {
                    Debug.chat("§e[ShopHelper] 该规则已存在于本服出售名单中: §f" + rule);
                    return;
                }
                profile.customSellRules.add(rule);
                module.getStore().saveProfile(profile);
                Debug.chat("§a[ShopHelper] 已添加到本服快捷出售名单: §f" + rule);
            }
            case "remove" -> {
                String rule = resolveRuleInput(explicitRule);
                if (rule.isEmpty() || !profile.customSellRules.remove(rule)) {
                    Debug.chat("§e[ShopHelper] 未在本服名单中找到该规则: §f" + rule);
                    return;
                }
                module.getStore().saveProfile(profile);
                Debug.chat("§a[ShopHelper] 已从本服名单移除: §f" + rule);
            }
            case "clear" -> {
                profile.customSellRules.clear();
                module.getStore().saveProfile(profile);
                Debug.chat("§a[ShopHelper] 已清空本服自定义出售规则。");
            }
            default -> {
                List<String> rules = profile.customSellRules;
                Debug.chat(
                        "§b[ShopHelper] 本服("
                                + profile.serverKey
                                + ") 模式="
                                + (module.sellListWhitelist.get() ? "白名单" : "黑名单")
                                + "，GUI原版物品 "
                                + module.sellItems.get().set().size()
                                + " 项，文本/粘液规则 "
                                + rules.size()
                                + " 条: §f"
                                + (rules.isEmpty() ? "<空>" : String.join(", ", rules)));
            }
        }
    }

    private void onCancel(ArgumentInputStream re) {
        if (!module.getEngine().isRunning()) {
            Debug.chat("§7[ShopHelper] 当前没有运行中的静默任务。");
            return;
        }
        module.getEngine().cancelTask("手动取消");
    }

    private void onDebug(ArgumentInputStream re) {
        String arg = re.nextArg();
        Boolean target = null;
        if ("on".equalsIgnoreCase(arg)) {
            target = true;
        } else if ("off".equalsIgnoreCase(arg)) {
            target = false;
        }
        boolean enabled = module.getEngine().setOrToggleDebugTrace(target);
        Debug.chat("§b[ShopHelper] 调试追踪已" + (enabled ? "§a开启" : "§7关闭"));
    }

    private void onInspect(ArgumentInputStream re) {
        module.getEngine().armInspectWindow();
    }

    private void onCache(ArgumentInputStream re) {
        String action = re.nextArg();
        ShopServerStore store = module.getStore();
        ShopServerProfile profile = store.getCurrentProfile();
        if ("clear".equalsIgnoreCase(action)) {
            store.clearCatalog(profile);
            Debug.chat("§a[ShopHelper] 已清空服务器 §f" + profile.serverKey + "§a 的本地商店目录缓存。");
            return;
        }
        String cmd = (profile.entryCommand == null || profile.entryCommand.isBlank())
                ? module.defaultEntryCommand.get()
                : profile.entryCommand;
        boolean complete = store.hasCompleteCatalog(
                profile, ShopServerStore.buildEntrySignature(profile, SilentShopEngine.normalizeCommand(cmd)));
        Debug.chat(
                "§b[ShopHelper] 缓存状态（"
                        + profile.serverKey
                        + "）：已缓存 §f"
                        + profile.catalog.size()
                        + "§b 项 | 完整性: "
                        + (complete ? "§a已完整（缺少物品将直接报错跳过）" : "§e未完整（未命中时会翻页扫描并补全）"));
    }

    private static String resolveRuleInput(String explicitRule) {
        if (explicitRule != null && !explicitRule.isBlank()) {
            return explicitRule.trim();
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return "";
        }
        ItemStack held = mc.player.getMainHandItem();
        return held.isEmpty() ? "" : ShopItemMatcher.toRuleKey(held);
    }

    private QuickSellMode parseQuickSellMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return module.quickSellMode.get();
        }
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "hand" -> QuickSellMode.MAIN_HAND;
            case "handall", "same" -> QuickSellMode.HAND_MATCHING;
            case "list", "custom" -> QuickSellMode.CUSTOM_LIST;
            default -> module.quickSellMode.get();
        };
    }
}
