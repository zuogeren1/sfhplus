package me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.FetchGoalRequest;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import me.zuogeren.slimefunhelperplus.util.craft.CraftStep;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 投影自动收集共用的无状态背包与容器槽位查询工具。
 */
public final class FetchInventoryHelper {
    private FetchInventoryHelper() {}

    public static int countEmptyMainSlots(Minecraft mc) {
        if (mc.player == null) {
            return 0;
        }
        Inventory inv = mc.player.getInventory();
        int empty = 0;
        for (int i = 0; i < 36; i++) {
            if (inv.getItem(i).isEmpty()) {
                empty++;
            }
        }
        return empty;
    }

    static boolean hasAnyItemInMainInv(Minecraft mc) {
        if (mc.player == null) {
            return false;
        }
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            if (!inv.getItem(i).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    static int countNewSlotsNeeded(Minecraft mc, Map<String, FetchGoalRequest> reqs) {
        int slots = 0;
        for (FetchGoalRequest req : reqs.values()) {
            if (req.amount() <= 0) {
                continue;
            }
            if (!canMergeIntoMainInv(mc, req.sample())) {
                slots++;
            }
        }
        return slots;
    }

    static boolean canMergeIntoMainInv(Minecraft mc, @Nullable ItemStack sample) {
        if (mc.player == null || sample == null || sample.isEmpty()) {
            return false;
        }
        int maxStack = Math.max(1, sample.getMaxStackSize());
        if (maxStack <= 1) {
            return false;
        }
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack cur = inv.getItem(i);
            if (!cur.isEmpty()
                    && ItemStack.isSameItemSameComponents(cur, sample)
                    && cur.getCount() < maxStack) {
                return true;
            }
        }
        return false;
    }

    static int countMainInvByKey(Minecraft mc, @Nullable String cacheKey) {
        if (mc.player == null || cacheKey == null || cacheKey.isEmpty()) {
            return 0;
        }
        int total = 0;
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack cur = inv.getItem(i);
            if (!cur.isEmpty() && cacheKey.equals(ItemMatchUtils.toCacheKey(cur))) {
                total += cur.getCount();
            }
        }
        return total;
    }

    static int countMatchingInMainInv(Minecraft mc, @Nullable ItemStack sample) {
        if (mc.player == null || sample == null || sample.isEmpty()) {
            return 0;
        }
        int total = 0;
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && ItemMatchUtils.sameItem(st, sample)) {
                total += st.getCount();
            }
        }
        return total;
    }

    static ItemStack[] snapshotMainInventory(Inventory inv) {
        ItemStack[] snap = new ItemStack[36];
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            snap[i] = st.isEmpty() ? ItemStack.EMPTY : st.copy();
        }
        return snap;
    }

    static List<ItemStack> snapshotNonEmptyTopStacks(AbstractContainerMenu menu, int topSize) {
        List<ItemStack> list = new ArrayList<>();
        for (int i = 0; i < topSize && i < menu.slots.size(); i++) {
            ItemStack st = menu.getSlot(i).getItem();
            if (!st.isEmpty()) {
                list.add(st.copy());
            }
        }
        return list;
    }

    static boolean sameShulkerContentList(List<ItemStack> a, List<ItemStack> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            ItemStack sa = a.get(i);
            ItemStack sb = b.get(i);
            if (sa.getCount() != sb.getCount() || !ItemStack.isSameItemSameComponents(sa, sb)) {
                return false;
            }
        }
        return true;
    }

    static boolean canBorrowAndExtractFromShulker(
            AbstractContainerMenu menu, int topSize, List<ItemStack> matchingSamples) {
        int emptyMainSlots = 0;
        for (int i = topSize; i < menu.slots.size(); i++) {
            var slot = menu.getSlot(i);
            if (!(slot.container instanceof Inventory)
                    || slot.getContainerSlot() < 0
                    || slot.getContainerSlot() >= 36) {
                continue;
            }
            if (slot.getItem().isEmpty()) {
                emptyMainSlots++;
            }
        }
        // 至少留 1 个空位存放借出的潜影盒本体；若有第 2 个空位可直接拆出任意物品
        if (emptyMainSlots <= 0) {
            return false;
        }
        if (emptyMainSlots >= 2) {
            return true;
        }
        // 仅剩 1 个空位（用于拿盒）时，必须能往背包已有同类未满堆叠里继续叠放至少 1 种盒内所需物品
        for (int i = topSize; i < menu.slots.size(); i++) {
            var slot = menu.getSlot(i);
            if (!(slot.container instanceof Inventory)
                    || slot.getContainerSlot() < 0
                    || slot.getContainerSlot() >= 36) {
                continue;
            }
            ItemStack cur = slot.getItem();
            if (cur.isEmpty() || cur.getCount() >= cur.getMaxStackSize()) {
                continue;
            }
            for (ItemStack sample : matchingSamples) {
                if (ItemStack.isSameItemSameComponents(cur, sample)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static int findPlayerMenuSlotForInvIndex(
            @Nullable AbstractContainerMenu menu, int topSize, int playerInvIndex) {
        if (menu == null || playerInvIndex < 0 || playerInvIndex >= 36) {
            return -1;
        }
        for (int i = topSize; i < menu.slots.size(); i++) {
            var slot = menu.getSlot(i);
            if (slot.container instanceof Inventory && slot.getContainerSlot() == playerInvIndex) {
                return i;
            }
        }
        return -1;
    }

    static int findEmptyPlayerMenuSlot(
            AbstractContainerMenu menu, int topSize, Set<Integer> reservedInvSlots, boolean allowReserved) {
        // 优先使用主背包空槽（9..35），尽量保持快捷栏整洁
        for (int pass = 0; pass < 2; pass++) {
            int start = pass == 0 ? 9 : 0;
            int end = pass == 0 ? 36 : 9;
            for (int invSlot = start; invSlot < end; invSlot++) {
                if (!allowReserved && reservedInvSlots.contains(invSlot)) {
                    continue;
                }
                int menuSlot = findPlayerMenuSlotForInvIndex(menu, topSize, invSlot);
                if (menuSlot >= 0 && menu.getSlot(menuSlot).getItem().isEmpty()) {
                    return menuSlot;
                }
            }
        }
        return -1;
    }

    static int findMainInvTargetSlot(@Nullable AbstractContainerMenu menu, int topSize, @Nullable ItemStack item) {
        if (menu == null || item == null || item.isEmpty()) {
            return -1;
        }
        int maxStack = Math.max(1, item.getMaxStackSize());
        int totalSlots = menu.slots.size();
        for (int i = topSize; i < totalSlots; i++) {
            var slot = menu.getSlot(i);
            if (!(slot.container instanceof Inventory)
                    || slot.getContainerSlot() < 0
                    || slot.getContainerSlot() >= 36) {
                continue;
            }
            ItemStack cur = slot.getItem();
            if (!cur.isEmpty()
                    && ItemStack.isSameItemSameComponents(cur, item)
                    && cur.getCount() < maxStack) {
                return i;
            }
        }
        for (int i = topSize; i < totalSlots; i++) {
            var slot = menu.getSlot(i);
            if (!(slot.container instanceof Inventory)
                    || slot.getContainerSlot() < 0
                    || slot.getContainerSlot() >= 36) {
                continue;
            }
            if (slot.getItem().isEmpty()) {
                return i;
            }
        }
        return -1;
    }

    static boolean containerStillHasKey(@Nullable AbstractContainerMenu menu, int topSize, @Nullable String key) {
        if (menu == null || key == null || key.isEmpty()) {
            return false;
        }
        for (int i = 0; i < topSize && i < menu.slots.size(); i++) {
            ItemStack st = menu.getSlot(i).getItem();
            if (!st.isEmpty() && key.equals(ItemMatchUtils.toCacheKey(st))) {
                return true;
            }
        }
        return false;
    }

    static boolean containerHasEmptySlot(AbstractContainerMenu menu, int topSize) {
        for (int i = 0; i < topSize && i < menu.slots.size(); i++) {
            if (menu.getSlot(i).getItem().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    static boolean playerMenuCanAccept(AbstractContainerMenu menu, int topSize, ItemStack item) {
        int maxStack = Math.max(1, item.getMaxStackSize());
        for (int i = topSize; i < menu.slots.size(); i++) {
            var slot = menu.getSlot(i);
            if (!(slot.container instanceof Inventory)
                    || slot.getContainerSlot() < 0
                    || slot.getContainerSlot() >= 36) {
                continue;
            }
            ItemStack cur = slot.getItem();
            if (cur.isEmpty()) {
                return true;
            }
            if (ItemStack.isSameItemSameComponents(cur, item) && cur.getCount() < maxStack) {
                return true;
            }
        }
        return false;
    }

    static int countPlayerItemInMenu(AbstractContainerMenu menu, int topSize, String cacheKey) {
        int count = 0;
        for (int i = topSize; i < menu.slots.size(); i++) {
            var slot = menu.getSlot(i);
            if (!(slot.container instanceof Inventory)
                    || slot.getContainerSlot() < 0
                    || slot.getContainerSlot() >= 36) {
                continue;
            }
            ItemStack cur = slot.getItem();
            if (!cur.isEmpty() && cacheKey.equals(ItemMatchUtils.toCacheKey(cur))) {
                count += cur.getCount();
            }
        }
        return count;
    }

    static Set<String> collectTopContainerItemKeys(AbstractContainerMenu menu, int topSize) {
        Set<String> keys = new HashSet<>();
        int limit = Math.min(topSize, menu.slots.size());
        for (int i = 0; i < limit; i++) {
            ItemStack st = menu.getSlot(i).getItem();
            if (st != null && !st.isEmpty()) {
                String k = ItemMatchUtils.toCacheKey(st);
                if (!k.isEmpty()) {
                    keys.add(k);
                }
            }
        }
        return keys;
    }

    static boolean matchesAnyStack(List<ItemStack> candidates, ItemStack target) {
        for (ItemStack c : candidates) {
            if (ItemStack.isSameItemSameComponents(c, target)) {
                return true;
            }
        }
        return false;
    }

    static boolean isFullShulkerBox(ItemStack stack) {
        return ShulkerBoxUtils.readShulkerContents(stack).size() >= 27;
    }

    static Set<String> collectStepIngredientKeys(@Nullable CraftStep step) {
        Set<String> keys = new HashSet<>();
        addStepIngredientKeys(step, keys);
        return keys;
    }

    static void addStepIngredientKeys(@Nullable CraftStep step, Set<String> out) {
        if (step == null) {
            return;
        }
        for (ItemStack req : step.gridPattern()) {
            if (req == null || req.isEmpty()) {
                continue;
            }
            String key = ItemMatchUtils.toCacheKey(req);
            if (!key.isEmpty()) {
                out.add(key);
            }
        }
    }
}
