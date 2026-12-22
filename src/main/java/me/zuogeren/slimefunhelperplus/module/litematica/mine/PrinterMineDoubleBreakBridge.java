package me.zuogeren.slimefunhelperplus.module.litematica.mine;

import java.util.Objects;
import me.aleksilassila.litematica.printer.interaction.MiningInteractionPort;
import me.matl114.accessors.hacks.PlayerInteractionAccess;
import me.matl114.hacks.modules.mine.MineExtra;
import me.zuogeren.slimefunhelperplus.module.settings.PluginSettingsModule;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.GameType;

/**
 * 将 Litematica-Printer (Hana) 挖掘模式中刚启动的多 tick 破坏任务转交宿主双挖（failBreak）槽位，
 * 并避免打印机在同一方块仍在宿主副槽收尾期间重新选中它。
 */
public final class PrinterMineDoubleBreakBridge {
    private PrinterMineDoubleBreakBridge() {}

    public static boolean isSecondaryBreakTarget(BlockPos pos) {
        if (pos == null || !PluginSettingsModule.isPrinterMineDoubleBreakEnabled()) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.gameMode == null) {
            return false;
        }
        PlayerInteractionAccess access = PlayerInteractionAccess.of(mc.gameMode);
        return access != null && Objects.equals(access.getCurrentFailBreakPos(), pos);
    }

    public static boolean tryHandOffToDoubleBreak(BlockPos pos) {
        if (pos == null || !PluginSettingsModule.isPrinterMineDoubleBreakEnabled()) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            return false;
        }
        if (mc.gameMode.getPlayerMode() != GameType.SURVIVAL || !mc.gameMode.isDestroying()) {
            return false;
        }
        if (MineExtra.INSTANCE == null || !MineExtra.INSTANCE.canUseDoubleBreak()) {
            return false;
        }
        PlayerInteractionAccess access = PlayerInteractionAccess.of(mc.gameMode);
        if (access == null || !access.isFailBreakEmpty() || !Objects.equals(access.getCurrentMiningPos(), pos)) {
            return false;
        }
        if (!access.sendFailBreakCurrentPos(null)) {
            return false;
        }
        // sendFailBreakCurrentPos 不清原版 isDestroying，这里通过打印机端口只清本地状态而不发 ABORT，
        // 避免打印机启动下一目标时误取消刚转入副槽的方块。
        if (mc.gameMode instanceof MiningInteractionPort port) {
            port.isDestroying(false);
            port.destroyProgress(0.0F);
        }
        return true;
    }
}
