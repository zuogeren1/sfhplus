package me.zuogeren.slimefunhelperplus.util;

import me.matl114.hacks.modules.inv.InventoryManager;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 静默容器菜单操作工具：关闭静默打开的容器、统计上方容器槽位数与生成快照。
 */
public final class SilentContainerUtils {
    private SilentContainerUtils() {}

    public static void closeSilentContainerIfOpen(@Nullable Minecraft mc) {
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
            if (HostScreens.current(mc) instanceof AbstractContainerScreen<?> screen
                    && screen.getMenu().containerId == syncId) {
                HostScreens.close(mc);
            }
        }
    }

    /** 统计容器菜单上方属于外部容器（非玩家背包）的槽位总数。 */
    public static int countTopSlots(@Nullable AbstractContainerMenu menu) {
        if (menu == null) {
            return 0;
        }
        if (menu instanceof ChestMenu chestMenu) {
            return chestMenu.getContainer().getContainerSize();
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

    public static SimpleContainer snapshotTop(@Nullable AbstractContainerMenu menu, int topSize) {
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

    public static boolean hasEmptyTopSlot(@Nullable AbstractContainerMenu menu, int topSize) {
        if (menu == null || topSize <= 0) {
            return false;
        }
        int limit = Math.min(topSize, menu.slots.size());
        for (int i = 0; i < limit; i++) {
            if (menu.getSlot(i).getItem().isEmpty()) {
                return true;
            }
        }
        return false;
    }
}
