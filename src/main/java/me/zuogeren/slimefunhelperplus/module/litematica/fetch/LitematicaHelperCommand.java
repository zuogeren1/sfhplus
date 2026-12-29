package me.zuogeren.slimefunhelperplus.module.litematica.fetch;

import me.zuogeren.slimefunhelperplus.module.litematica.LitematicaHelperModule;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine;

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
import net.minecraft.world.phys.Vec3;

/**
 * {@code LiteFetch} 双叹号命令组（{@code !!litefetch} / {@code !!lf}），管理白名单容器、扫描与启停。
 */
public final class LitematicaHelperCommand extends AbstractMainCommand {
    private final LitematicaHelperModule module;

    public final TreeSubCommand main = mainBuilder().name("litematicahelper").build();

    {
        setMainName("litematicahelper");
        initSubCommands();
    }

    public LitematicaHelperCommand(LitematicaHelperModule module) {
        this.module = module;
    }

    private void initSubCommands() {
        main.subBuilder(SubCommand.taskBuilder())
                .name("add")
                .helper("message.command.litematicahelper.add.help")
                .post(e -> e.executor(CommandContext.run(this::onAdd)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("remove")
                .helper("message.command.litematicahelper.remove.help")
                .post(e -> e.executor(CommandContext.run(this::onRemove)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("clear")
                .helper("message.command.litematicahelper.clear.help")
                .post(e -> e.executor(CommandContext.run(this::onClear)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("list")
                .helper("message.command.litematicahelper.list.help")
                .post(e -> e.executor(CommandContext.run(this::onList)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("scan")
                .helper("message.command.litematicahelper.scan.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("scope")
                        .defaultValue("missing")
                        .tabSupplier(() -> Stream.of("missing", "all"))
                        .build())
                .post(e -> e.executor(this::onScan))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("start")
                .helper("message.command.litematicahelper.start.help")
                .post(e -> e.executor(CommandContext.run(this::onStart)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("resume")
                .helper("message.command.litematicahelper.resume.help")
                .post(e -> e.executor(CommandContext.run(this::onResume)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("stop")
                .helper("message.command.litematicahelper.stop.help")
                .post(e -> e.executor(CommandContext.run(this::onStop)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("status")
                .helper("message.command.litematicahelper.status.help")
                .post(e -> e.executor(CommandContext.run(this::onStatus)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("buy")
                .helper("message.command.litematicahelper.buy.help")
                .post(e -> e.executor(CommandContext.run(this::onBuy)))
                .complete();

        main.subBuilder(SubCommand.taskBuilder())
                .name("dump")
                .helper("message.command.litematicahelper.dump.help")
                .arg(SimpleCommandArgs.argumentBuilder()
                        .name("action")
                        .defaultValue("status")
                        .tabSupplier(() -> Stream.of("set", "clear", "status"))
                        .build())
                .post(e -> e.executor(this::onDump))
                .complete();
    }

    private void onAdd() {
        if (!module.ensureEnabledWithHint()) {
            return;
        }
        module.addCurrentSelectionToWhitelist();
    }

    private void onRemove() {
        if (!module.ensureEnabledWithHint()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        FetchWhitelistStore.RemoveResult res = module.getWhitelist().removeSelection(mc);
        Debug.chat(String.format("§a[LitematicaHelper] 已从白名单移除 %d 个容器，当前维度剩余 %d 个", res.removed(), res.totalInDim()));
    }

    private void onClear() {
        if (!module.ensureEnabledWithHint()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        int removed = module.getWhitelist().clearDimension(mc.level.dimension());
        Debug.chat("§a[LitematicaHelper] 已清空当前维度白名单（移除 " + removed + " 个容器）");
    }

    private void onList() {
        if (!module.ensureEnabledWithHint()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            return;
        }
        module.getWhitelist().pruneLoadedContainers(mc);
        int total = module.getWhitelist().getForDimension(mc.level.dimension()).size();
        int unrecorded = module.getWhitelist().countUnrecorded(mc.level.dimension(), null, 0.0D);
        int radius = module.fetchDefaultRadius.get();
        int inRadius = module.getWhitelist()
                .queryInRadius(mc.level.dimension(), mc.player.position(), radius)
                .size();
        Debug.chat(String.format(
                "§b[LitematicaHelper] 当前维度白名单：%d 个（已记录 %d / 未记录 %d | 半径 %s 内命中 %d 个）",
                total,
                total - unrecorded,
                unrecorded,
                MaterialFetchEngine.formatRadius(radius),
                inRadius));
    }

    private boolean onScan(CommandExecution sender, ArgumentInputStream args, ArgumentReader reader) {
        if (!module.ensureEnabledWithHint()) {
            return true;
        }
        String scope = reader.getRemainingArgStr().trim();
        boolean includeRecorded = "all".equalsIgnoreCase(scope);
        module.getFetchEngine().startScan(module.fetchDefaultRadius.get(), includeRecorded);
        return true;
    }

    private void onStart() {
        if (!module.ensureEnabledWithHint()) {
            return;
        }
        module.startFetchForSelectedSchematic(module.fetchDefaultRadius.get());
    }

    private void onResume() {
        if (!module.ensureEnabledWithHint()) {
            return;
        }
        if (!module.getFetchEngine().resumeFromPause()) {
            Debug.chat("§e[LitematicaHelper] 当前没有可恢复的暂停任务");
        }
    }

    private void onStop() {
        module.getFetchEngine().stop("已通过命令停止");
    }

    private void onStatus() {
        MaterialFetchEngine engine = module.getFetchEngine();
        Vec3 anchor = engine.getLockedAnchorPos();
        if (anchor == null) {
            Debug.chat("§b[LitematicaHelper] 状态：" + engine.getMode() + "（未锁定起点）");
            return;
        }
        Debug.chat(String.format(
                "§b[LitematicaHelper] 状态：%s | 锁定起点 (%.0f, %.0f, %.0f) | 半径 %s",
                engine.getMode(),
                anchor.x,
                anchor.y,
                anchor.z,
                MaterialFetchEngine.formatRadius(engine.getLockedRadius())));
    }

    private void onBuy() {
        if (!module.ensureEnabledWithHint()) {
            return;
        }
        module.openShopBuyScreenForSelectedSchematic();
    }

    private boolean onDump(CommandExecution sender, ArgumentInputStream args, ArgumentReader reader) {
        if (!module.ensureEnabledWithHint()) {
            return true;
        }
        String action = reader.getRemainingArgStr().trim().toLowerCase();
        if ("set".equals(action)) {
            module.setDumpChestFromCrosshair();
        } else if ("clear".equals(action)) {
            module.clearDumpChest();
        } else {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null) {
                return true;
            }
            module.getWhitelist().pruneLoadedContainers(mc);
            var dump = module.getWhitelist().getDumpChest(mc.level.dimension());
            Debug.chat(dump == null
                    ? "§e[LitematicaHelper] 当前维度未设置卸货容器（准星对准容器执行 /!!lh dump set）"
                    : String.format(
                            "§b[LitematicaHelper] 当前卸货容器：%s（自动存入：%s）",
                            dump.getFirst().getPos().toShortString(),
                            module.fetchDumpEnabled.get() ? "开" : "关"));
        }
        return true;
    }
}
