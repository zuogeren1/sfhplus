package me.zuogeren.slimefunhelperplus.module.litematica.fetch;

import java.lang.reflect.Method;
import me.matl114.utils.Debug;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 快捷潜影盒联动调用器：支持「模拟右键点击槽位」与「反射调用 QuickShulker API」两种模式。
 *
 * <p>对齐 Hana 分支 Litematica-Printer 的 {@code ShulkerUtils#openShulker} 实现，
 * {@code CLICK_SLOT} 失败时提供光标物品安全放回兜底，{@code INVOKE} 仅在安装 QuickShulker 时启用。
 */
public final class QuickShulkerController {
    private static boolean reflectionInitialized = false;
    @Nullable
    private static Method checkAndSendMethod = null;
    private static boolean invokeWarningLogged = false;

    private boolean recoveringCursor = false;
    private int recoverySlot = -1;
    private ItemStack recoveryStack = ItemStack.EMPTY;

    public static boolean isQuickShulkerLoaded() {
        return FabricLoader.getInstance().isModLoaded("quickshulker");
    }

    public boolean canUseMode(QuickShulkerMode mode) {
        if (mode == QuickShulkerMode.INVOKE) {
            return isQuickShulkerLoaded() && resolveCheckAndSend() != null;
        }
        return true;
    }

    /** 将玩家主背包索引（0..35）转换为 {@code inventoryMenu} 槽位编号。 */
    public static int findInventoryMenuSlot(Minecraft mc, int playerInvIndex) {
        if (mc == null || mc.player == null || playerInvIndex < 0 || playerInvIndex >= 36) {
            return -1;
        }
        Inventory inv = mc.player.getInventory();
        AbstractContainerMenu menu = mc.player.inventoryMenu;
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.getSlot(i);
            if (slot.container == inv && slot.getContainerSlot() == playerInvIndex) {
                return i;
            }
        }
        return -1;
    }

    /**
     * 尝试通过快捷潜影盒打开玩家背包 {@code playerInvIndex}（0..35）里的潜影盒。
     *
     * @return {@code true} 表示已发出打开请求，调用方需等待 {@code ClientboundOpenScreenPacket} 与内容包
     */
    public boolean tryOpenCarriedShulker(Minecraft mc, int playerInvIndex, QuickShulkerMode mode) {
        if (mc == null
                || mc.player == null
                || mc.gameMode == null
                || mc.player.containerMenu != mc.player.inventoryMenu
                || !mc.player.containerMenu.getCarried().isEmpty()
                || recoveringCursor) {
            return false;
        }
        int menuSlot = findInventoryMenuSlot(mc, playerInvIndex);
        if (menuSlot < 0) {
            return false;
        }
        ItemStack stack = mc.player.inventoryMenu.getSlot(menuSlot).getItem();
        if (stack.isEmpty()) {
            return false;
        }
        if (mode == QuickShulkerMode.INVOKE) {
            return invokeQuickShulkerApi(stack, menuSlot);
        }
        // CLICK_SLOT：对背包界面的潜影盒槽位发送右键 PICKUP，由服务端 QuickShulker 拦截并打开盒子界面
        recoveringCursor = true;
        recoverySlot = menuSlot;
        recoveryStack = stack.copy();
        mc.gameMode.handleContainerInput(
                mc.player.inventoryMenu.containerId,
                menuSlot,
                1,
                ContainerInput.PICKUP,
                mc.player);
        return true;
    }

    /** 确认服务端成功打开了潜影盒窗口时清除光标恢复状态。 */
    public void onShulkerOpened() {
        clearRecovery();
    }

    /**
     * 超时未打开潜影盒窗口时的恢复逻辑：若服务端并未拦截右键、而是把潜影盒拿到了鼠标光标上，
     * 立即左键放回原槽位，避免丢失或卡住物品。
     */
    public void recoverIfOpenFailed(Minecraft mc) {
        if (!recoveringCursor) {
            return;
        }
        try {
            if (mc != null
                    && mc.player != null
                    && mc.gameMode != null
                    && mc.player.containerMenu == mc.player.inventoryMenu
                    && recoverySlot >= 0
                    && recoverySlot < mc.player.inventoryMenu.slots.size()) {
                ItemStack carried = mc.player.inventoryMenu.getCarried();
                ItemStack slotNow = mc.player.inventoryMenu.getSlot(recoverySlot).getItem();
                if (!carried.isEmpty()
                        && slotNow.isEmpty()
                        && ItemStack.isSameItemSameComponents(carried, recoveryStack)) {
                    mc.gameMode.handleContainerInput(
                            mc.player.inventoryMenu.containerId,
                            recoverySlot,
                            0,
                            ContainerInput.PICKUP,
                            mc.player);
                }
            }
        } finally {
            clearRecovery();
        }
    }

    public void clearRecovery() {
        recoveringCursor = false;
        recoverySlot = -1;
        recoveryStack = ItemStack.EMPTY;
    }

    private static boolean invokeQuickShulkerApi(ItemStack stack, int menuSlot) {
        if (!isQuickShulkerLoaded()) {
            logInvokeWarningOnce("未检测到 QuickShulker 模组，无法使用调用模组模式");
            return false;
        }
        Method method = resolveCheckAndSend();
        if (method == null) {
            logInvokeWarningOnce("QuickShulker API 版本不兼容，已回退至普通方式");
            return false;
        }
        try {
            Object result = method.invoke(null, stack, menuSlot);
            return result instanceof Boolean ok && ok;
        } catch (Throwable t) {
            logInvokeWarningOnce("调用 QuickShulker API 失败: " + t.getMessage());
            return false;
        }
    }

    @Nullable
    private static Method resolveCheckAndSend() {
        if (reflectionInitialized) {
            return checkAndSendMethod;
        }
        reflectionInitialized = true;
        try {
            Class<?> clientUtil = Class.forName("net.kyrptonaught.quickshulker.client.ClientUtil");
            checkAndSendMethod = clientUtil.getMethod("CheckAndSend", ItemStack.class, int.class);
        } catch (Throwable ignored) {
            checkAndSendMethod = null;
        }
        return checkAndSendMethod;
    }

    private static void logInvokeWarningOnce(String msg) {
        if (!invokeWarningLogged) {
            invokeWarningLogged = true;
            Debug.chat("§e[LitematicaHelper] " + msg);
        }
    }
}
