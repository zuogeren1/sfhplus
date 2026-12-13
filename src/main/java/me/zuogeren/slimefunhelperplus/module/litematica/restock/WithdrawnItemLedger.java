package me.zuogeren.slimefunhelperplus.module.litematica.restock;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import me.matl114.utils.world.ContainerPosition;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 仅记录由远程补货模块从选区箱子取出的材料及其最后消耗时间，用于背包满时按 LRU 归还腾空位。
 *
 * <p>严格维护可归还数量上限：任何玩家原本自带在背包里的物品不会被纳入可归还额度。
 */
public final class WithdrawnItemLedger {
    public static final class Entry {
        public final Item item;
        public ContainerPosition originChest;
        public long lastUsedTick;
        /** 首次由本模块取出前玩家原本自带在背包里的数量，归还时不会动用这部分额度。 */
        public int protectedCount;
        public int lastObservedInvCount;
        public int zeroTicks;

        Entry(Item item, ContainerPosition originChest, long lastUsedTick, int protectedCount, int observed) {
            this.item = item;
            this.originChest = originChest;
            this.lastUsedTick = lastUsedTick;
            this.protectedCount = protectedCount;
            this.lastObservedInvCount = observed;
            this.zeroTicks = 0;
        }
    }

    private static final int REMOVE_AFTER_ZERO_TICKS = 20;

    private final Map<Item, Entry> entries = new HashMap<>();

    public void clear() {
        entries.clear();
    }

    public void recordWithdrawal(
            Minecraft mc, Item item, ContainerPosition originChest, int addedCount, long gameTick) {
        if (item == null || originChest == null || addedCount <= 0 || mc.player == null) {
            return;
        }
        int currentCount = countMainInventoryItem(mc.player.getInventory(), item);
        int preExisting = Math.max(0, currentCount - addedCount);
        Entry existing = entries.get(item);
        if (existing == null) {
            entries.put(item, new Entry(item, originChest, gameTick, preExisting, currentCount));
        } else {
            existing.originChest = originChest;
            existing.lastUsedTick = gameTick;
            existing.protectedCount = Math.min(existing.protectedCount, preExisting);
            existing.lastObservedInvCount = currentCount;
            existing.zeroTicks = 0;
        }
    }

    public void recordReturned(Minecraft mc, Item item, int returnedCount) {
        if (item == null || returnedCount <= 0 || mc.player == null) {
            return;
        }
        Entry entry = entries.get(item);
        if (entry == null) {
            return;
        }
        int currentCount = countMainInventoryItem(mc.player.getInventory(), item);
        entry.lastObservedInvCount = currentCount;
        if (currentCount <= entry.protectedCount) {
            entries.remove(item);
        }
    }

    public void tickUsage(Minecraft mc, long gameTick) {
        if (mc.player == null || entries.isEmpty()) {
            return;
        }
        // 容器打开或鼠标光标正拿着物品时背包槽位处于瞬时交换态，跳过统计防止误删可归还记录
        if (mc.player.containerMenu != mc.player.inventoryMenu
                || !mc.player.containerMenu.getCarried().isEmpty()) {
            return;
        }
        Inventory inv = mc.player.getInventory();
        Iterator<Map.Entry<Item, Entry>> it = entries.entrySet().iterator();
        while (it.hasNext()) {
            Entry entry = it.next().getValue();
            int cur = countMainInventoryItem(inv, entry.item);
            boolean inOffhand = !inv.getItem(40).isEmpty() && inv.getItem(40).is(entry.item);
            if (cur < entry.lastObservedInvCount) {
                entry.lastUsedTick = gameTick;
                if (cur < entry.protectedCount) {
                    entry.protectedCount = cur;
                }
            }
            entry.lastObservedInvCount = cur;
            if (cur == 0 && !inOffhand) {
                if (++entry.zeroTicks >= REMOVE_AFTER_ZERO_TICKS) {
                    it.remove();
                }
            } else {
                entry.zeroTicks = 0;
            }
        }
    }

    public List<Entry> getLruCandidates(Minecraft mc, Predicate<Item> excludePredicate) {
        if (mc.player == null || entries.isEmpty()) {
            return List.of();
        }
        List<Entry> list = new ArrayList<>();
        for (Entry entry : entries.values()) {
            if (excludePredicate != null && excludePredicate.test(entry.item)) {
                continue;
            }
            if (findReturnableSlot(mc.player.getInventory(), entry) >= 0) {
                list.add(entry);
            }
        }
        list.sort(Comparator.comparingLong(e -> e.lastUsedTick));
        return list;
    }

    /** 查找一个可整组 `QUICK_MOVE` 归还且不会动到玩家原本自带物品的槽位（优先非快捷栏）。 */
    public static int findReturnableSlot(Inventory inv, Entry entry) {
        if (inv == null || entry == null) {
            return -1;
        }
        int returnable = Math.max(0, countMainInventoryItem(inv, entry.item) - entry.protectedCount);
        if (returnable <= 0) {
            return -1;
        }
        int bestSlot = -1;
        int bestCount = -1;
        for (int i = 9; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && s.is(entry.item) && s.getCount() <= returnable) {
                if (s.getCount() > bestCount) {
                    bestCount = s.getCount();
                    bestSlot = i;
                }
            }
        }
        if (bestSlot >= 0) {
            return bestSlot;
        }
        for (int i = 0; i < 9; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && s.is(entry.item) && s.getCount() <= returnable) {
                if (s.getCount() > bestCount) {
                    bestCount = s.getCount();
                    bestSlot = i;
                }
            }
        }
        return bestSlot;
    }

    public static int countMainInventoryItem(@Nullable Inventory inv, Item item) {
        if (inv == null || item == null) {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && s.is(item)) {
                count += s.getCount();
            }
        }
        return count;
    }

    public static int countInventoryItem(@Nullable Inventory inv, Item item) {
        if (inv == null || item == null) {
            return 0;
        }
        int count = countMainInventoryItem(inv, item);
        ItemStack offhand = inv.getItem(40);
        if (!offhand.isEmpty() && offhand.is(item)) {
            count += offhand.getCount();
        }
        return count;
    }
}
