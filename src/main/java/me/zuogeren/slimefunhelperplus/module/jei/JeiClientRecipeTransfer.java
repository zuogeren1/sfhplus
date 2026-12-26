package me.zuogeren.slimefunhelperplus.module.jei;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import me.matl114.utils.Debug;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 在服务端未安装 JEI 时，接管 JEI 的 {@code PacketRecipeTransfer} / {@code PacketRecipeTransferCounted}，
 * 改由客户端通过原版容器点击（{@link ContainerInput}）将背包物品安全填入目标合成格。
 */
public final class JeiClientRecipeTransfer {
    private static final int QUICK_CRAFT_OUTSIDE = -999;
    private static final int QUICK_CRAFT_LEFT_START = 0;
    private static final int QUICK_CRAFT_LEFT_DRAG = 1;
    private static final int QUICK_CRAFT_LEFT_END = 2;

    private record PacketAccess(
            Field transferOperations,
            Field craftingSlots,
            Field inventorySlots,
            Field maxTransfer,
            Field requireCompleteSets) {}

    private record OpAccess(Method inventorySlotId, Method craftingSlotId, Method count) {}

    private record SlotDemand(int craftingSlotId, ItemStack sample, int perSetCount) {}

    private record NeedEntry(int craftingSlotId, int remaining) {}

    private static final Map<Class<?>, PacketAccess> PACKET_CACHE = new ConcurrentHashMap<>();
    private static volatile @Nullable OpAccess opAccessCache;
    private static volatile boolean warnedOnce;

    private JeiClientRecipeTransfer() {}

    public static void handlePacket(@Nullable Object packet) {
        if (packet == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.gameMode == null) {
            return;
        }
        try {
            PacketAccess pa = packetAccess(packet.getClass());
            List<?> rawOps = (List<?>) pa.transferOperations().get(packet);
            List<Integer> craftingSlotIds = toIntList((List<?>) pa.craftingSlots().get(packet));
            List<Integer> inventorySlotIds = toIntList((List<?>) pa.inventorySlots().get(packet));
            boolean maxTransfer = pa.maxTransfer().getBoolean(packet);
            boolean requireCompleteSets = pa.requireCompleteSets().getBoolean(packet);
            if (rawOps == null || rawOps.isEmpty() || craftingSlotIds.isEmpty() || inventorySlotIds.isEmpty()) {
                return;
            }
            execute(mc, rawOps, craftingSlotIds, inventorySlotIds, maxTransfer, requireCompleteSets);
        } catch (Throwable t) {
            if (!warnedOnce) {
                warnedOnce = true;
                Debug.info("[SFH+][JEI] 客户端配方填充失败: " + t.getMessage());
            }
        }
    }

    private static void execute(
            Minecraft mc,
            List<?> rawOps,
            List<Integer> craftingSlotIds,
            List<Integer> inventorySlotIds,
            boolean maxTransfer,
            boolean requireCompleteSets) {
        Player player = mc.player;
        if (player == null) {
            return;
        }
        AbstractContainerMenu menu = player.containerMenu;
        if (menu == null) {
            return;
        }
        if (!ensureCursorEmpty(mc, menu, inventorySlotIds)) {
            Debug.chat("§e[JEI] 光标仍有物品且背包无空位，已取消自动填充");
            return;
        }

        // 清空合成格会导致原本的 inventorySlotId 发生移动，先按目标槽位快照所需物品样本与单套数量
        List<SlotDemand> demands = snapshotDemands(menu, rawOps);
        if (demands.isEmpty()) {
            return;
        }

        if (!clearCraftingGrid(mc, menu, craftingSlotIds, inventorySlotIds)) {
            Debug.chat("§e[JEI] 背包已满，无法清空当前合成格");
            return;
        }

        List<List<SlotDemand>> groups = groupByItem(demands);
        int sets = computeSets(menu, inventorySlotIds, groups, maxTransfer);
        if (sets <= 0) {
            if (requireCompleteSets) {
                return;
            }
            sets = 1;
        }

        for (List<SlotDemand> group : groups) {
            fillGroup(mc, menu, inventorySlotIds, group, sets);
        }
        ensureCursorEmpty(mc, menu, inventorySlotIds);
    }

    private static List<SlotDemand> snapshotDemands(AbstractContainerMenu menu, List<?> rawOps) {
        Map<Integer, SlotDemand> merged = new LinkedHashMap<>();
        int size = menu.slots.size();
        for (Object op : rawOps) {
            if (op == null) {
                continue;
            }
            OpAccess oa = opAccess(op.getClass());
            int invSlot;
            int craftSlot;
            int count;
            try {
                invSlot = (int) oa.inventorySlotId().invoke(op);
                craftSlot = (int) oa.craftingSlotId().invoke(op);
                count = Math.max(1, (int) oa.count().invoke(op));
            } catch (Throwable ignored) {
                continue;
            }
            if (invSlot < 0 || invSlot >= size || craftSlot < 0 || craftSlot >= size) {
                continue;
            }
            ItemStack src = menu.getSlot(invSlot).getItem();
            if (src.isEmpty()) {
                continue;
            }
            SlotDemand prev = merged.get(craftSlot);
            if (prev != null && ItemStack.isSameItemSameComponents(prev.sample(), src)) {
                merged.put(craftSlot, new SlotDemand(craftSlot, prev.sample(), prev.perSetCount() + count));
            } else {
                merged.put(craftSlot, new SlotDemand(craftSlot, src.copyWithCount(1), count));
            }
        }
        return new ArrayList<>(merged.values());
    }

    private static boolean clearCraftingGrid(
            Minecraft mc,
            AbstractContainerMenu menu,
            List<Integer> craftingSlotIds,
            List<Integer> inventorySlotIds) {
        int size = menu.slots.size();
        for (int slotId : craftingSlotIds) {
            if (slotId < 0 || slotId >= size || menu.getSlot(slotId).getItem().isEmpty()) {
                continue;
            }
            mc.gameMode.handleContainerInput(menu.containerId, slotId, 0, ContainerInput.QUICK_MOVE, mc.player);
            if (!menu.getSlot(slotId).getItem().isEmpty()) {
                if (!moveSlotToInventory(mc, menu, slotId, inventorySlotIds)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean moveSlotToInventory(
            Minecraft mc, AbstractContainerMenu menu, int srcSlotId, List<Integer> inventorySlotIds) {
        mc.gameMode.handleContainerInput(menu.containerId, srcSlotId, 0, ContainerInput.PICKUP, mc.player);
        return ensureCursorEmpty(mc, menu, inventorySlotIds);
    }

    private static boolean ensureCursorEmpty(
            Minecraft mc, AbstractContainerMenu menu, List<Integer> inventorySlotIds) {
        if (menu.getCarried().isEmpty()) {
            return true;
        }
        int size = menu.slots.size();
        // 先合并到同款未满格，再找空位
        for (int pass = 0; pass < 2 && !menu.getCarried().isEmpty(); pass++) {
            for (int dst : inventorySlotIds) {
                if (dst < 0 || dst >= size) {
                    continue;
                }
                ItemStack cur = menu.getSlot(dst).getItem();
                if (pass == 0) {
                    if (cur.isEmpty()
                            || !ItemStack.isSameItemSameComponents(cur, menu.getCarried())
                            || cur.getCount() >= Math.max(1, cur.getMaxStackSize())) {
                        continue;
                    }
                } else if (!cur.isEmpty()) {
                    continue;
                }
                mc.gameMode.handleContainerInput(menu.containerId, dst, 0, ContainerInput.PICKUP, mc.player);
                if (menu.getCarried().isEmpty()) {
                    return true;
                }
            }
        }
        return menu.getCarried().isEmpty();
    }

    private static List<List<SlotDemand>> groupByItem(List<SlotDemand> demands) {
        List<List<SlotDemand>> groups = new ArrayList<>();
        for (SlotDemand demand : demands) {
            boolean placed = false;
            for (List<SlotDemand> group : groups) {
                if (ItemStack.isSameItemSameComponents(group.getFirst().sample(), demand.sample())) {
                    group.add(demand);
                    placed = true;
                    break;
                }
            }
            if (!placed) {
                List<SlotDemand> created = new ArrayList<>();
                created.add(demand);
                groups.add(created);
            }
        }
        return groups;
    }

    private static int computeSets(
            AbstractContainerMenu menu,
            List<Integer> inventorySlotIds,
            List<List<SlotDemand>> groups,
            boolean maxTransfer) {
        if (!maxTransfer) {
            return 1;
        }
        int minSets = Integer.MAX_VALUE;
        for (List<SlotDemand> group : groups) {
            ItemStack sample = group.getFirst().sample();
            int maxStack = Math.max(1, sample.getMaxStackSize());
            int available = countMatchingInSlots(menu, inventorySlotIds, sample);
            int perSetTotal = 0;
            int maxPerSlot = 1;
            for (SlotDemand demand : group) {
                perSetTotal += demand.perSetCount();
                if (demand.perSetCount() > maxPerSlot) {
                    maxPerSlot = demand.perSetCount();
                }
            }
            if (perSetTotal <= 0) {
                continue;
            }
            int byStock = available / perSetTotal;
            int byStack = maxStack / maxPerSlot;
            minSets = Math.min(minSets, Math.min(byStock, byStack));
        }
        return minSets == Integer.MAX_VALUE ? 0 : Math.max(0, minSets);
    }

    private static void fillGroup(
            Minecraft mc,
            AbstractContainerMenu menu,
            List<Integer> inventorySlotIds,
            List<SlotDemand> group,
            int sets) {
        ItemStack sample = group.getFirst().sample();
        int maxStack = Math.max(1, sample.getMaxStackSize());
        List<NeedEntry> needs = new ArrayList<>(group.size());
        for (SlotDemand demand : group) {
            int want = Math.min(maxStack, Math.max(1, sets) * demand.perSetCount());
            ItemStack existing = menu.getSlot(demand.craftingSlotId()).getItem();
            if (!existing.isEmpty() && ItemStack.isSameItemSameComponents(existing, sample)) {
                want -= existing.getCount();
            }
            if (want > 0) {
                needs.add(new NeedEntry(demand.craftingSlotId(), want));
            }
        }
        if (needs.isEmpty()) {
            return;
        }

        // 多槽位等量且目标均为空时优先使用原版左键拖动均分，显著减少发包数量
        int targetPerSlot = tryUniformEmptyQuickCraftTarget(menu, needs, sample);
        if (targetPerSlot >= 2) {
            while (allNeedAtLeast(needs, 1) && targetPerSlot > 0) {
                int srcSlot = findBestSourceSlot(menu, inventorySlotIds, sample, needs.size() * targetPerSlot);
                if (srcSlot < 0) {
                    break;
                }
                int srcCount = menu.getSlot(srcSlot).getItem().getCount();
                int each = Math.min(targetPerSlot, srcCount / needs.size());
                if (each < 2) {
                    break;
                }
                mc.gameMode.handleContainerInput(menu.containerId, srcSlot, 0, ContainerInput.PICKUP, mc.player);
                if (menu.getCarried().isEmpty() || !ItemStack.isSameItemSameComponents(menu.getCarried(), sample)) {
                    ensureCursorEmpty(mc, menu, inventorySlotIds);
                    break;
                }
                mc.gameMode.handleContainerInput(
                        menu.containerId, QUICK_CRAFT_OUTSIDE, QUICK_CRAFT_LEFT_START, ContainerInput.QUICK_CRAFT, mc.player);
                for (NeedEntry n : needs) {
                    mc.gameMode.handleContainerInput(
                            menu.containerId, n.craftingSlotId(), QUICK_CRAFT_LEFT_DRAG, ContainerInput.QUICK_CRAFT, mc.player);
                }
                mc.gameMode.handleContainerInput(
                        menu.containerId, QUICK_CRAFT_OUTSIDE, QUICK_CRAFT_LEFT_END, ContainerInput.QUICK_CRAFT, mc.player);
                returnCursorPreferSlot(mc, menu, srcSlot, inventorySlotIds);

                int remainingTotal = 0;
                List<NeedEntry> updated = new ArrayList<>(needs.size());
                for (NeedEntry n : needs) {
                    ItemStack cur = menu.getSlot(n.craftingSlotId()).getItem();
                    int got = (!cur.isEmpty() && ItemStack.isSameItemSameComponents(cur, sample)) ? cur.getCount() : 0;
                    int rem = Math.max(0, targetPerSlot - got);
                    if (rem > 0) {
                        updated.add(new NeedEntry(n.craftingSlotId(), rem));
                        remainingTotal += rem;
                    }
                }
                needs = updated;
                if (remainingTotal <= 0) {
                    return;
                }
                targetPerSlot = tryUniformEmptyQuickCraftTarget(menu, needs, sample);
            }
        }

        // 兜底与精确补齐：左键整组拿起，按需求用左键全放或右键单放
        for (NeedEntry need : needs) {
            int dstSlot = need.craftingSlotId();
            int remain = need.remaining();
            while (remain > 0) {
                int srcSlot = findBestSourceSlot(menu, inventorySlotIds, sample, remain);
                if (srcSlot < 0) {
                    return;
                }
                mc.gameMode.handleContainerInput(menu.containerId, srcSlot, 0, ContainerInput.PICKUP, mc.player);
                ItemStack carried = menu.getCarried();
                if (carried.isEmpty() || !ItemStack.isSameItemSameComponents(carried, sample)) {
                    returnCursorPreferSlot(mc, menu, srcSlot, inventorySlotIds);
                    return;
                }
                int carriedCount = carried.getCount();
                if (carriedCount <= remain) {
                    mc.gameMode.handleContainerInput(menu.containerId, dstSlot, 0, ContainerInput.PICKUP, mc.player);
                    remain -= carriedCount;
                } else {
                    for (int i = 0; i < remain; i++) {
                        mc.gameMode.handleContainerInput(menu.containerId, dstSlot, 1, ContainerInput.PICKUP, mc.player);
                    }
                    remain = 0;
                    returnCursorPreferSlot(mc, menu, srcSlot, inventorySlotIds);
                }
            }
        }
    }

    private static int tryUniformEmptyQuickCraftTarget(
            AbstractContainerMenu menu, List<NeedEntry> needs, ItemStack sample) {
        if (needs.size() < 2) {
            return 0;
        }
        int expected = needs.getFirst().remaining();
        if (expected < 2) {
            return 0;
        }
        for (NeedEntry n : needs) {
            if (n.remaining() != expected) {
                return 0;
            }
            ItemStack cur = menu.getSlot(n.craftingSlotId()).getItem();
            if (!cur.isEmpty() && !ItemStack.isSameItemSameComponents(cur, sample)) {
                return 0;
            }
            if (!cur.isEmpty()) {
                return 0;
            }
        }
        return expected;
    }

    private static boolean allNeedAtLeast(List<NeedEntry> needs, int min) {
        if (needs.isEmpty()) {
            return false;
        }
        for (NeedEntry n : needs) {
            if (n.remaining() < min) {
                return false;
            }
        }
        return true;
    }

    private static void returnCursorPreferSlot(
            Minecraft mc, AbstractContainerMenu menu, int preferredSlot, List<Integer> inventorySlotIds) {
        if (menu.getCarried().isEmpty()) {
            return;
        }
        if (preferredSlot >= 0 && preferredSlot < menu.slots.size()) {
            ItemStack cur = menu.getSlot(preferredSlot).getItem();
            if (cur.isEmpty()
                    || (ItemStack.isSameItemSameComponents(cur, menu.getCarried())
                            && cur.getCount() < Math.max(1, cur.getMaxStackSize()))) {
                mc.gameMode.handleContainerInput(menu.containerId, preferredSlot, 0, ContainerInput.PICKUP, mc.player);
            }
        }
        ensureCursorEmpty(mc, menu, inventorySlotIds);
    }

    private static int countMatchingInSlots(
            AbstractContainerMenu menu, List<Integer> slotIds, ItemStack sample) {
        int total = 0;
        int size = menu.slots.size();
        for (int slotId : slotIds) {
            if (slotId < 0 || slotId >= size) {
                continue;
            }
            ItemStack st = menu.getSlot(slotId).getItem();
            if (!st.isEmpty() && ItemStack.isSameItemSameComponents(st, sample)) {
                total += st.getCount();
            }
        }
        return total;
    }

    private static int findBestSourceSlot(
            AbstractContainerMenu menu, List<Integer> inventorySlotIds, ItemStack sample, int targetCount) {
        int size = menu.slots.size();
        int bestEnough = -1;
        int bestEnoughCount = Integer.MAX_VALUE;
        int bestAny = -1;
        int bestAnyCount = -1;
        for (int slotId : inventorySlotIds) {
            if (slotId < 0 || slotId >= size) {
                continue;
            }
            ItemStack st = menu.getSlot(slotId).getItem();
            if (st.isEmpty() || !ItemStack.isSameItemSameComponents(st, sample)) {
                continue;
            }
            int c = st.getCount();
            if (c >= targetCount && c < bestEnoughCount) {
                bestEnough = slotId;
                bestEnoughCount = c;
            }
            if (c > bestAnyCount) {
                bestAny = slotId;
                bestAnyCount = c;
            }
        }
        return bestEnough >= 0 ? bestEnough : bestAny;
    }

    private static List<Integer> toIntList(@Nullable List<?> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<Integer> out = new ArrayList<>(raw.size());
        for (Object item : raw) {
            if (item instanceof Integer i) {
                out.add(i);
            }
        }
        return out;
    }

    private static PacketAccess packetAccess(Class<?> cls) throws Exception {
        PacketAccess cached = PACKET_CACHE.get(cls);
        if (cached != null) {
            return cached;
        }
        Field ops = cls.getDeclaredField("transferOperations");
        Field craft = cls.getDeclaredField("craftingSlots");
        Field inv = cls.getDeclaredField("inventorySlots");
        Field max = cls.getDeclaredField("maxTransfer");
        Field complete = cls.getDeclaredField("requireCompleteSets");
        ops.setAccessible(true);
        craft.setAccessible(true);
        inv.setAccessible(true);
        max.setAccessible(true);
        complete.setAccessible(true);
        PacketAccess created = new PacketAccess(ops, craft, inv, max, complete);
        PACKET_CACHE.put(cls, created);
        return created;
    }

    private static OpAccess opAccess(Class<?> cls) {
        OpAccess cached = opAccessCache;
        if (cached != null) {
            return cached;
        }
        try {
            Method invId = cls.getMethod("inventorySlotId");
            Method craftId = cls.getMethod("craftingSlotId");
            Method cnt = cls.getMethod("count");
            OpAccess created = new OpAccess(invId, craftId, cnt);
            opAccessCache = created;
            return created;
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException("JEI TransferOperation 缺少预期方法", e);
        }
    }
}
