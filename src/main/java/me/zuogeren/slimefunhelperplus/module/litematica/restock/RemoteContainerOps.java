package me.zuogeren.slimefunhelperplus.module.litematica.restock;

import java.util.List;
import me.matl114.accessors.hacks.PlayerNoFallStatusAccess;
import me.matl114.hacks.MovTasks;
import me.matl114.hacks.modules.inv.InventoryManager;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.utils.world.ContainerPosition;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 远程箱子补货与选区自动扫盒共用的底层操作：单刻包传送、防摔保持、静默关窗与模块专用容器缓存写回。
 */
public final class RemoteContainerOps {
    private RemoteContainerOps() {}

    /** 判断从 {@code from} 到 {@code to} 的直线段是否在距离上限内且无碰撞阻挡。 */
    public static boolean isClearDirectSegment(Vec3 from, Vec3 to, double maxDist) {
        if (from == null || to == null) {
            return false;
        }
        if (from.distanceToSqr(to) <= 1.0E-4) {
            return true;
        }
        if (from.distanceTo(to) > maxDist) {
            return false;
        }
        return MovTasks.generateTpSequence(from, to, false, maxDist, true).size() == 2;
    }

    /**
     * 优先按「先水平后垂直」两段完成单刻包传送：先水平平移到 {@code (to.x, from.y, to.z)}，
     * 再垂直移动到 {@code to}；任一段存在阻挡或总距离超出单刻上限时返回 false 交给 {@link TeleportRoute}。
     */
    public static boolean executeDirectTeleport(
            Minecraft mc, Vec3 from, Vec3 to, double maxDist) {
        if (mc == null || mc.player == null || mc.getConnection() == null) {
            return false;
        }
        if (from.distanceToSqr(to) <= 1.0E-4) {
            return true;
        }
        Vec3 mid = new Vec3(to.x, from.y, to.z);
        boolean hasHoriz = from.distanceToSqr(mid) > 1.0E-4;
        boolean hasVert = mid.distanceToSqr(to) > 1.0E-4;
        if (!hasHoriz || !hasVert) {
            if (!isClearDirectSegment(from, to, maxDist)) {
                return false;
            }
            boolean downward = to.y < from.y - 4.0D;
            return executeDirectStep(mc, from, to, downward ? Boolean.FALSE : null, true);
        }
        double totalLen = from.distanceTo(mid) + mid.distanceTo(to);
        if (totalLen > maxDist) {
            return false;
        }
        if (!isClearDirectSegment(from, mid, maxDist) || !isClearDirectSegment(mid, to, maxDist)) {
            return false;
        }
        boolean downward = to.y < from.y - 4.0D;
        MovTasks.MovingContext context = MovTasks.createPlayerMovContext();
        List<MovTasks.MovInfo> movInfos = List.of(
                new MovTasks.MovInfo(mid, null, true, null),
                new MovTasks.MovInfo(to, downward ? Boolean.FALSE : null, true, null));
        List<MovTasks.StepActionBundle> bundles =
                MovTasks.createMovingPacketsForMovSequence(context, movInfos, false, true);
        boolean anyPacket = false;
        for (MovTasks.StepActionBundle bundle : bundles) {
            if (!bundle.packets.isEmpty() || !bundle.tasks.isEmpty() || !bundle.postTasks.isEmpty()) {
                anyPacket = true;
            }
            bundle.run();
        }
        if (!anyPacket) {
            return false;
        }
        if (mc.player.position().distanceToSqr(to) > 1.5) {
            mc.player.setPos(from);
            return false;
        }
        if (downward) {
            PlayerNoFallStatusAccess noFall = PlayerNoFallStatusAccess.of(mc.player);
            if (noFall != null) {
                noFall.setForceNoFall(true);
            }
            mc.player.setOnGround(false);
        }
        return true;
    }

    /** 发送单段独立位移（独享本刻 20 包额度），供无墙直传与门字形穿墙传送各拍复用。 */
    public static boolean executeDirectStep(
            Minecraft mc,
            Vec3 from,
            Vec3 to,
            @Nullable Boolean onGroundOverride,
            boolean considerNoFall) {
        if (mc == null || mc.player == null || mc.getConnection() == null) {
            return false;
        }
        if (from.distanceToSqr(to) <= 1.0E-4) {
            return true;
        }
        MovTasks.MovingContext context = MovTasks.createPlayerMovContext();
        MovTasks.MovInfo info = new MovTasks.MovInfo(to, onGroundOverride, true, null);
        List<MovTasks.StepActionBundle> bundles =
                MovTasks.createMovingPacketsForMovSequence(context, List.of(info), false, considerNoFall);
        boolean anyPacket = false;
        for (MovTasks.StepActionBundle bundle : bundles) {
            if (!bundle.packets.isEmpty() || !bundle.tasks.isEmpty() || !bundle.postTasks.isEmpty()) {
                anyPacket = true;
            }
            bundle.run();
        }
        if (!anyPacket) {
            return false;
        }
        if (mc.player.position().distanceToSqr(to) > 1.5) {
            mc.player.setPos(from);
            return false;
        }
        if (considerNoFall && to.y < from.y - 4.0D) {
            PlayerNoFallStatusAccess noFall = PlayerNoFallStatusAccess.of(mc.player);
            if (noFall != null) {
                noFall.setForceNoFall(true);
            }
            mc.player.setOnGround(false);
        }
        return true;
    }

    public static boolean executeSingleTickTeleport(
            Minecraft mc, Vec3 from, Vec3 to, double maxDist) {
        if (mc == null || mc.player == null || mc.getConnection() == null) {
            return false;
        }
        if (from.distanceToSqr(to) <= 1.0E-4) {
            return true;
        }
        List<Vec3> seq = MovTasks.generateTpSequence(from, to, false, maxDist, true);
        if (seq.isEmpty()) {
            return false;
        }
        MovTasks.MovingContext context = MovTasks.createPlayerMovContext();
        List<MovTasks.MovInfo> movInfos = MovTasks.createMovInfoList(seq);
        List<MovTasks.StepActionBundle> bundles =
                MovTasks.createMovingPacketsForMovSequence(context, movInfos, false, true);
        boolean anyPacket = false;
        for (MovTasks.StepActionBundle bundle : bundles) {
            if (!bundle.packets.isEmpty() || !bundle.tasks.isEmpty() || !bundle.postTasks.isEmpty()) {
                anyPacket = true;
            }
            bundle.run();
        }
        if (!anyPacket) {
            return false;
        }
        if (mc.player.position().distanceToSqr(to) > 1.5) {
            mc.player.setPos(from);
            return false;
        }
        return true;
    }

    public static void keepAnchoredAtStandPos(Minecraft mc) {
        if (mc == null || mc.player == null) {
            return;
        }
        mc.player.setDeltaMovement(Vec3.ZERO);
        mc.player.fallDistance = 0.0F;
        PlayerNoFallStatusAccess noFall = PlayerNoFallStatusAccess.of(mc.player);
        if (noFall != null) {
            noFall.setForceNoFall(true);
        }
    }

    public static void alignAndAnchor(Minecraft mc, Vec3 pos) {
        if (mc == null || mc.player == null || pos == null) {
            return;
        }
        mc.player.setPos(pos);
        // 同步上一帧插值起点，避免摄像机解锁首帧从箱子位置拉回原位产生闪帧
        mc.player.xo = pos.x;
        mc.player.yo = pos.y;
        mc.player.zo = pos.z;
        keepAnchoredAtStandPos(mc);
        MovTasks.setupAutoResync(pos);
    }

    public static void closeSilentContainerIfOpen(Minecraft mc) {
        if (mc == null || mc.player == null || mc.getConnection() == null) {
            return;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu != null && menu != mc.player.inventoryMenu) {
            int syncId = menu.containerId;
            mc.getConnection().send(new ServerboundContainerClosePacket(syncId));
            mc.player.containerMenu = mc.player.inventoryMenu;
            if (InventoryManager.INSTANCE != null
                    && InventoryManager.INSTANCE.currentOpenScreenHandler != null
                    && InventoryManager.INSTANCE.currentOpenScreenHandler.containerId == syncId) {
                InventoryManager.INSTANCE.currentOpenScreenHandler = null;
                InventoryManager.INSTANCE.currentOpenScreen = null;
            }
            if (ClientUtils.getScreen(mc) instanceof AbstractContainerScreen<?> screen
                    && screen.getMenu().containerId == syncId) {
                ClientUtils.setScreen(mc, null);
            }
        }
    }

    public static int countTopSlots(AbstractContainerMenu menu) {
        if (menu == null) {
            return 0;
        }
        int top = 0;
        for (int i = 0; i < menu.slots.size(); i++) {
            if (menu.getSlot(i).container instanceof Inventory) {
                break;
            }
            top++;
        }
        return top;
    }

    public static SimpleContainer snapshotTop(AbstractContainerMenu menu, int topSize) {
        SimpleContainer snapshot = new SimpleContainer(Math.max(0, topSize));
        if (menu == null || topSize <= 0) {
            return snapshot;
        }
        int limit = Math.min(topSize, menu.slots.size());
        for (int i = 0; i < limit; i++) {
            ItemStack s = menu.getSlot(i).getItem();
            snapshot.setItem(i, (s == null || s.isEmpty()) ? ItemStack.EMPTY : s.copy());
        }
        return snapshot;
    }

    public static void updateContainerCache(
            @Nullable RemoteContainerCache cache,
            @Nullable ContainerPosition pos,
            AbstractContainerMenu menu,
            int topSize) {
        if (cache == null || pos == null || menu == null || topSize <= 0) {
            return;
        }
        cache.updateFromMenu(pos, menu, topSize);
    }
}
