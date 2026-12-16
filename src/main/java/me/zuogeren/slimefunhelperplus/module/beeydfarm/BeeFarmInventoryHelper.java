package me.zuogeren.slimefunhelperplus.module.beeydfarm;

import me.matl114.accessors.hacks.PlayerInteractionAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import org.jetbrains.annotations.Nullable;

/**
 * 自动蜂场的背包与容器操作工具：
 * <ul>
 *   <li>剪刀耐久规则：带附魔的剪刀保留至少 2 点耐久防止用碎，无附魔剪刀直接用到坏且优先消耗。</li>
 *   <li>自动切手、空位统计、向箱子存入蜂蜜瓶/蜜脾以及从箱子补给剪刀/空玻璃瓶。</li>
 * </ul>
 */
final class BeeFarmInventoryHelper {
    private static final int ENCHANTED_SHEARS_MIN_REMAINING = 2;
    private static final int TARGET_SHEARS_IN_INVENTORY = 2;
    private static final int TARGET_BOTTLES_IN_INVENTORY = 64;

    private BeeFarmInventoryHelper() {}

    static boolean isEnchanted(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        ItemEnchantments ench = stack.get(DataComponents.ENCHANTMENTS);
        return ench != null && !ench.isEmpty();
    }

    static int remainingDurability(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.isDamageableItem() || stack.getMaxDamage() <= 0) {
            return Integer.MAX_VALUE;
        }
        return Math.max(0, stack.getMaxDamage() - stack.getDamageValue());
    }

    static boolean isUsableShears(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.is(Items.SHEARS)) {
            return false;
        }
        int remaining = remainingDurability(stack);
        if (isEnchanted(stack)) {
            return remaining > ENCHANTED_SHEARS_MIN_REMAINING;
        }
        return remaining >= 1;
    }

    static boolean isUsableToolForMode(@Nullable ItemStack stack, BeeHarvestMode mode) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        return mode == BeeHarvestMode.HONEYCOMB
                ? isUsableShears(stack)
                : stack.is(Items.GLASS_BOTTLE);
    }

    /**
     * 在主背包（0..35）查找最适合当前采集模式的工具槽位；找不到返回 -1。
     * 蜜脾模式优先使用无附魔剪刀（优先低耐久先用完），其次使用高耐久附魔剪刀。
     */
    static int findBestToolSlot(Inventory inv, BeeHarvestMode mode) {
        if (inv == null) {
            return -1;
        }
        if (mode == BeeHarvestMode.HONEY_BOTTLE) {
            for (int i = 0; i < 9; i++) {
                if (inv.getItem(i).is(Items.GLASS_BOTTLE)) {
                    return i;
                }
            }
            for (int i = 9; i < 36; i++) {
                if (inv.getItem(i).is(Items.GLASS_BOTTLE)) {
                    return i;
                }
            }
            return -1;
        }

        int bestPlainSlot = -1;
        int bestPlainScore = Integer.MAX_VALUE;
        int bestEnchantedSlot = -1;
        int bestEnchantedScore = Integer.MIN_VALUE;

        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getItem(i);
            if (!isUsableShears(stack)) {
                continue;
            }
            int remaining = remainingDurability(stack);
            boolean inHotbar = i < 9;
            if (!isEnchanted(stack)) {
                // 快捷栏优先，其次剩余耐久更少的无附魔剪刀先用完以腾出格子
                int score = (inHotbar ? 0 : 10_000) + remaining;
                if (score < bestPlainScore) {
                    bestPlainScore = score;
                    bestPlainSlot = i;
                }
            } else {
                int score = (inHotbar ? 10_000 : 0) + remaining;
                if (score > bestEnchantedScore) {
                    bestEnchantedScore = score;
                    bestEnchantedSlot = i;
                }
            }
        }
        return bestPlainSlot >= 0 ? bestPlainSlot : bestEnchantedSlot;
    }

    /** 将玩家背包槽位（0..35）装备到主手；成功返回 true。 */
    static boolean equipInventorySlot(Minecraft mc, int invSlot) {
        if (mc == null || mc.player == null || mc.gameMode == null || invSlot < 0 || invSlot >= 36) {
            return false;
        }
        Inventory inv = mc.player.getInventory();
        int currentHotbar = inv.getSelectedSlot();
        if (invSlot < 9) {
            if (invSlot != currentHotbar) {
                inv.setSelectedSlot(invSlot);
                syncHotbar(mc, invSlot);
            }
            return true;
        }
        int hotbarTarget = pickSafeHotbarSlot(inv, currentHotbar);
        inv.setSelectedSlot(hotbarTarget);
        mc.gameMode.handleContainerInput(
                mc.player.inventoryMenu.containerId,
                invSlot,
                hotbarTarget,
                ContainerInput.SWAP,
                mc.player);
        syncHotbar(mc, hotbarTarget);
        return true;
    }

    private static int pickSafeHotbarSlot(Inventory inv, int currentHotbar) {
        for (int i = 0; i < 9; i++) {
            if (inv.getItem(i).isEmpty()) {
                return i;
            }
        }
        for (int i = 0; i < 9; i++) {
            ItemStack s = inv.getItem(i);
            if (!isEnchanted(s) && !s.is(Items.SHEARS) && !s.is(Items.GLASS_BOTTLE)) {
                return i;
            }
        }
        return (currentHotbar >= 0 && currentHotbar < 9) ? currentHotbar : 0;
    }

    private static void syncHotbar(Minecraft mc, int slot) {
        if (mc.gameMode == null) {
            return;
        }
        PlayerInteractionAccess access = PlayerInteractionAccess.of(mc.gameMode);
        if (access != null) {
            access.syncSelectedHotbar(slot);
        }
    }

    static int countEmptyMainSlots(Inventory inv) {
        if (inv == null) {
            return 0;
        }
        int empty = 0;
        for (int i = 0; i < 36; i++) {
            if (inv.getItem(i).isEmpty()) {
                empty++;
            }
        }
        return empty;
    }

    static int countProductsInInventory(Inventory inv) {
        if (inv == null) {
            return 0;
        }
        int total = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (BeeFarmScanner.isBeeProduct(s)) {
                total += s.getCount();
            }
        }
        return total;
    }

    static int countUsableShearsInInventory(Inventory inv) {
        if (inv == null) {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < 36; i++) {
            if (isUsableShears(inv.getItem(i))) {
                count++;
            }
        }
        return count;
    }

    static int countBottlesInInventory(Inventory inv) {
        if (inv == null) {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.is(Items.GLASS_BOTTLE)) {
                count += s.getCount();
            }
        }
        return count;
    }

    /** 判断背包是否还能放进指定物品（至少 1 个），不计保留空位限制。 */
    static boolean canAcceptStack(Inventory inv, ItemStack sample) {
        if (inv == null || sample == null || sample.isEmpty()) {
            return false;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) {
                return true;
            }
            if (ItemStack.isSameItemSameComponents(s, sample) && s.getCount() < s.getMaxStackSize()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断背包是否需要优先去箱子存产物：
     * 空槽位达到或低于保留阈值，且背包里确实存在蜂蜜瓶或蜜脾。
     */
    static boolean needsDeposit(Inventory inv, int reserveEmptySlots) {
        if (inv == null) {
            return false;
        }
        return countEmptyMainSlots(inv) <= reserveEmptySlots && countProductsInInventory(inv) > 0;
    }

    record DepositResult(int movedStacks, boolean containerFull, boolean sawProductsInContainer) {}

    /**
     * 将玩家背包中的蜂蜜瓶与蜜脾存入当前已打开的容器，不触碰任何其他物品或剪刀。
     */
    static DepositResult depositProducts(Minecraft mc, AbstractContainerMenu menu, int topSize) {
        if (mc == null || mc.player == null || mc.gameMode == null || menu == null || topSize <= 0) {
            return new DepositResult(0, true, false);
        }
        int moved = 0;
        boolean containerFull = false;
        for (int i = topSize; i < menu.slots.size(); i++) {
            Slot slot = menu.getSlot(i);
            if (!(slot.container instanceof Inventory)) {
                continue;
            }
            ItemStack stack = slot.getItem();
            if (!BeeFarmScanner.isBeeProduct(stack)) {
                continue;
            }
            if (!topHasRoomFor(menu, topSize, stack)) {
                containerFull = true;
                break;
            }
            int beforeCount = stack.getCount();
            mc.gameMode.handleContainerInput(menu.containerId, i, 0, ContainerInput.QUICK_MOVE, mc.player);
            ItemStack after = slot.getItem();
            if (after.isEmpty() || after.getCount() < beforeCount) {
                moved++;
            } else {
                containerFull = true;
                break;
            }
        }
        boolean sawProducts = topContainsAnyProduct(menu, topSize);
        if (!containerFull) {
            containerFull = !topHasAnyEmptySlot(menu, topSize);
        }
        return new DepositResult(moved, containerFull, sawProducts);
    }

    record ResupplyResult(int movedStacks, boolean containerStillHasSupply) {}

    /**
     * 从当前已打开的容器补充当前模式所需的耗材（剪刀或空玻璃瓶）。
     */
    static ResupplyResult withdrawSupplies(
            Minecraft mc, AbstractContainerMenu menu, int topSize, BeeHarvestMode mode, int reserveEmptySlots) {
        if (mc == null || mc.player == null || mc.gameMode == null || menu == null || topSize <= 0) {
            return new ResupplyResult(0, false);
        }
        Inventory inv = mc.player.getInventory();
        int moved = 0;
        int limit = Math.min(topSize, menu.slots.size());

        if (mode == BeeHarvestMode.HONEYCOMB) {
            // 两遍扫描：先拿无附魔剪刀，不够再拿受保护的附魔剪刀
            for (int pass = 0; pass < 2; pass++) {
                boolean wantEnchanted = (pass == 1);
                for (int i = 0; i < limit; i++) {
                    if (countUsableShearsInInventory(inv) >= TARGET_SHEARS_IN_INVENTORY) {
                        break;
                    }
                    if (countEmptyMainSlots(inv) <= Math.max(0, reserveEmptySlots)) {
                        break;
                    }
                    ItemStack stack = menu.getSlot(i).getItem();
                    if (!isUsableShears(stack) || isEnchanted(stack) != wantEnchanted) {
                        continue;
                    }
                    mc.gameMode.handleContainerInput(menu.containerId, i, 0, ContainerInput.QUICK_MOVE, mc.player);
                    if (menu.getSlot(i).getItem().isEmpty()) {
                        moved++;
                    }
                }
            }
            boolean stillHas = topHasUsableSupply(menu, topSize, mode);
            return new ResupplyResult(moved, stillHas);
        }

        // 蜂蜜瓶模式：从容器拿空玻璃瓶，给后续装蜂蜜瓶预留空位
        int minEmptyToKeep = Math.max(reserveEmptySlots + 1, 2);
        for (int i = 0; i < limit; i++) {
            if (countBottlesInInventory(inv) >= TARGET_BOTTLES_IN_INVENTORY) {
                break;
            }
            ItemStack stack = menu.getSlot(i).getItem();
            if (!stack.is(Items.GLASS_BOTTLE)) {
                continue;
            }
            if (countEmptyMainSlots(inv) <= minEmptyToKeep
                    && !hasPartialBottleStackInInventory(inv)) {
                break;
            }
            int before = stack.getCount();
            mc.gameMode.handleContainerInput(menu.containerId, i, 0, ContainerInput.QUICK_MOVE, mc.player);
            ItemStack after = menu.getSlot(i).getItem();
            if (after.isEmpty() || after.getCount() < before) {
                moved++;
            } else {
                break;
            }
        }
        boolean stillHas = topHasUsableSupply(menu, topSize, mode);
        return new ResupplyResult(moved, stillHas);
    }

    private static boolean hasPartialBottleStackInInventory(Inventory inv) {
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.is(Items.GLASS_BOTTLE) && s.getCount() < s.getMaxStackSize()) {
                return true;
            }
        }
        return false;
    }

    private static boolean topHasRoomFor(AbstractContainerMenu menu, int topSize, ItemStack sample) {
        int limit = Math.min(topSize, menu.slots.size());
        for (int i = 0; i < limit; i++) {
            ItemStack s = menu.getSlot(i).getItem();
            if (s.isEmpty()) {
                return true;
            }
            if (ItemStack.isSameItemSameComponents(s, sample) && s.getCount() < s.getMaxStackSize()) {
                return true;
            }
        }
        return false;
    }

    private static boolean topHasAnyEmptySlot(AbstractContainerMenu menu, int topSize) {
        int limit = Math.min(topSize, menu.slots.size());
        for (int i = 0; i < limit; i++) {
            if (menu.getSlot(i).getItem().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    static boolean topContainsAnyProduct(AbstractContainerMenu menu, int topSize) {
        int limit = Math.min(topSize, menu.slots.size());
        for (int i = 0; i < limit; i++) {
            if (BeeFarmScanner.isBeeProduct(menu.getSlot(i).getItem())) {
                return true;
            }
        }
        return false;
    }

    private static boolean topHasUsableSupply(AbstractContainerMenu menu, int topSize, BeeHarvestMode mode) {
        int limit = Math.min(topSize, menu.slots.size());
        Item target = mode == BeeHarvestMode.HONEYCOMB ? Items.SHEARS : Items.GLASS_BOTTLE;
        for (int i = 0; i < limit; i++) {
            ItemStack s = menu.getSlot(i).getItem();
            if (!s.is(target)) {
                continue;
            }
            if (mode == BeeHarvestMode.HONEY_BOTTLE || isUsableShears(s)) {
                return true;
            }
        }
        return false;
    }
}
