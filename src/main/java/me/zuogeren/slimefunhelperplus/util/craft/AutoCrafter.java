package me.zuogeren.slimefunhelperplus.util.craft;

import java.util.List;
import java.util.Set;
import me.matl114.hacks.InvTasks;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 自动合成网格交互工具：负责寻找/放置工作台、把配方图案填入 2×2 或 3×3 合成格，
 * 以及从产物格（槽位 0）批量合成取货。
 */
public final class AutoCrafter {
    private static final double MAX_REACH_SQR = 20.25D;

    private AutoCrafter() {}

    @Nullable
    public static BlockPos findNearbyCraftingTable(Minecraft mc) {
        return findNearbyCraftingTable(mc, null);
    }

    @Nullable
    public static BlockPos findNearbyCraftingTable(Minecraft mc, @Nullable Set<BlockPos> excluded) {
        if (mc == null || mc.player == null || mc.level == null) {
            return null;
        }
        Level level = mc.level;
        BlockPos origin = mc.player.blockPosition();
        Vec3 eye = mc.player.getEyePosition();
        BlockPos best = null;
        double bestDist = MAX_REACH_SQR;
        for (int dy = -3; dy <= 4; dy++) {
            for (int dx = -5; dx <= 5; dx++) {
                for (int dz = -5; dz <= 5; dz++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    if (excluded != null && excluded.contains(pos)) {
                        continue;
                    }
                    if (!(level.getBlockState(pos).getBlock() instanceof CraftingTableBlock)) {
                        continue;
                    }
                    double d = new AABB(pos).distanceToSqr(eye);
                    if (d <= bestDist) {
                        bestDist = d;
                        best = pos;
                    }
                }
            }
        }
        return best;
    }

    public static int findCraftingTableInInventory(Minecraft mc) {
        if (mc == null || mc.player == null) {
            return -1;
        }
        int selected = mc.player.getInventory().getSelectedSlot();
        if (selected >= 0 && selected < 9
                && mc.player.getInventory().getItem(selected).is(Items.CRAFTING_TABLE)) {
            return selected;
        }
        for (int i = 0; i < 36; i++) {
            if (mc.player.getInventory().getItem(i).is(Items.CRAFTING_TABLE)) {
                return i;
            }
        }
        return -1;
    }

    /** 当前是否已有可直接使用的工作台（附近世界中已放置，或玩家背包中持有）。 */
    public static boolean hasUsableCraftingTable(Minecraft mc, @Nullable Set<BlockPos> excluded) {
        return findNearbyCraftingTable(mc, excluded) != null || findCraftingTableInInventory(mc) >= 0;
    }

    @Nullable
    public static BlockHitResult findTablePlacement(Minecraft mc, Set<BlockPos> excluded) {
        return ShulkerBoxUtils.findPlacementTarget(mc, excluded, false);
    }

    public static boolean placeCraftingTable(Minecraft mc, int invSlot, BlockHitResult hit) {
        return ShulkerBoxUtils.placeFromSlot(mc, invSlot, hit, stack -> stack.is(Items.CRAFTING_TABLE));
    }

    public static void openCraftingTable(Minecraft mc, BlockPos pos) {
        if (mc == null || mc.player == null || mc.gameMode == null || pos == null) {
            return;
        }
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
    }

    /** 检查当前背包内各材料是否足以执行 {@code desiredBatches} 轮该配方合成。 */
    public static int maxCraftableBatches(
            AbstractContainerMenu menu, CraftStep step, int desiredBatches) {
        if (menu == null || step == null || desiredBatches <= 0) {
            return 0;
        }
        int cap = desiredBatches;
        List<ItemStack> pattern = step.gridPattern();
        for (int i = 0; i < pattern.size(); i++) {
            ItemStack req = pattern.get(i);
            if (req == null || req.isEmpty()) {
                continue;
            }
            int occurrences = 0;
            for (int j = 0; j < pattern.size(); j++) {
                if (j < i && ItemMatchUtils.sameItem(pattern.get(j), req)) {
                    occurrences = -1;
                    break;
                }
                if (ItemMatchUtils.sameItem(pattern.get(j), req)) {
                    occurrences++;
                }
            }
            if (occurrences <= 0) {
                continue;
            }
            int available = countMatchingInPlayerSlots(menu, req);
            cap = Math.min(cap, available / occurrences);
            if (cap <= 0) {
                return 0;
            }
        }
        int outPerCraft = Math.max(1, step.recipe().output().getCount());
        int maxStackOut = Math.max(1, step.recipe().output().getMaxStackSize());
        int maxPerFill = Math.max(1, Math.min(64, maxStackOut / outPerCraft));
        return Math.min(cap, maxPerFill);
    }

    private static boolean isMainInventorySlot(Slot slot) {
        return slot.container instanceof Inventory
                && slot.getContainerSlot() >= 0
                && slot.getContainerSlot() < 36;
    }

    /** 统计当前玩家主背包槽位（不含盔甲与副手）还能容纳多少个 {@code outputSample} 合成产物。 */
    public static int countOutputCapacity(AbstractContainerMenu menu, ItemStack outputSample) {
        if (menu == null || outputSample == null || outputSample.isEmpty()) {
            return 0;
        }
        int maxStack = Math.max(1, outputSample.getMaxStackSize());
        int capacity = 0;
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.getSlot(i);
            if (!isMainInventorySlot(slot)) {
                continue;
            }
            ItemStack cur = slot.getItem();
            if (cur.isEmpty()) {
                capacity += maxStack;
            } else if (ItemMatchUtils.sameItem(cur, outputSample)) {
                capacity += Math.max(0, maxStack - cur.getCount());
            }
        }
        return capacity;
    }

    /**
     * 统计把 {@code batch} 轮配方原料从主背包移入合成格后，主背包可容纳的产物上限。
     * 满包时若某格原料（如 1 个箱子或 2 个潜影壳）会被整格移入合成格清空，该空出的槽位可直接接收合成产物。
     */
    public static int countOutputCapacityForStep(
            AbstractContainerMenu menu, CraftStep step, int batch) {
        if (menu == null || step == null || batch <= 0) {
            return 0;
        }
        ItemStack outSample = step.recipe().output();
        if (outSample == null || outSample.isEmpty()) {
            return 0;
        }
        int baseCap = countOutputCapacity(menu, outSample);
        int maxStackOut = Math.max(1, outSample.getMaxStackSize());
        int emptiedSlots = countSlotsEmptiedByConsume(menu, step, batch);
        long total = (long) baseCap + (long) emptiedSlots * maxStackOut;
        return (int) Math.min(Integer.MAX_VALUE, total);
    }

    /** 在不超过 {@code maxCraftable} 的前提下，计算背包空间（含原料消耗腾出的空位）允许的最大合成轮数。 */
    public static int maxBatchesFittingOutputSpace(
            AbstractContainerMenu menu, CraftStep step, int maxCraftable) {
        if (menu == null || step == null || maxCraftable <= 0) {
            return 0;
        }
        int outPerCraft = Math.max(1, step.recipe().output().getCount());
        int baseCap = countOutputCapacity(menu, step.recipe().output());
        if (baseCap / outPerCraft >= maxCraftable) {
            return maxCraftable;
        }
        for (int b = maxCraftable; b >= 1; b--) {
            if (countOutputCapacityForStep(menu, step, b) >= b * outPerCraft) {
                return b;
            }
        }
        return 0;
    }

    private static int countSlotsEmptiedByConsume(
            AbstractContainerMenu menu, CraftStep step, int batch) {
        List<ItemStack> pattern = step.gridPattern();
        int slotCount = menu.slots.size();
        int[] remainingCounts = new int[slotCount];
        boolean[] mainSlot = new boolean[slotCount];
        for (int i = 0; i < slotCount; i++) {
            Slot slot = menu.getSlot(i);
            if (isMainInventorySlot(slot) && !slot.getItem().isEmpty()) {
                mainSlot[i] = true;
                remainingCounts[i] = slot.getItem().getCount();
            }
        }
        for (int i = 0; i < pattern.size(); i++) {
            ItemStack req = pattern.get(i);
            if (req == null || req.isEmpty()) {
                continue;
            }
            int occ = 0;
            for (int j = 0; j < pattern.size(); j++) {
                if (j < i && ItemMatchUtils.sameItem(pattern.get(j), req)) {
                    occ = -1;
                    break;
                }
                if (ItemMatchUtils.sameItem(pattern.get(j), req)) {
                    occ++;
                }
            }
            if (occ <= 0) {
                continue;
            }
            int toConsume = occ * batch;
            for (int s = 0; s < slotCount && toConsume > 0; s++) {
                if (!mainSlot[s] || remainingCounts[s] <= 0) {
                    continue;
                }
                if (!ItemMatchUtils.sameItem(menu.getSlot(s).getItem(), req)) {
                    continue;
                }
                int take = Math.min(remainingCounts[s], toConsume);
                remainingCounts[s] -= take;
                toConsume -= take;
            }
        }
        int emptied = 0;
        for (int i = 0; i < slotCount; i++) {
            if (mainSlot[i] && remainingCounts[i] == 0) {
                emptied++;
            }
        }
        return emptied;
    }

    public static int countMatchingInPlayerSlots(AbstractContainerMenu menu, ItemStack sample) {
        if (menu == null || sample == null || sample.isEmpty()) {
            return 0;
        }
        int total = 0;
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.getSlot(i);
            if (isMainInventorySlot(slot) && ItemMatchUtils.sameItem(slot.getItem(), sample)) {
                total += slot.getItem().getCount();
            }
        }
        return total;
    }

    /** 清空合成格（1..gridSize），把残留物快速移回主背包。 */
    public static void clearCraftingGrid(Minecraft mc, AbstractContainerMenu menu, int gridSize) {
        if (mc == null || mc.player == null || mc.gameMode == null || menu == null) {
            return;
        }
        if (!menu.getCarried().isEmpty()) {
            for (int i = gridSize + 1; i < menu.slots.size(); i++) {
                Slot slot = menu.getSlot(i);
                if (isMainInventorySlot(slot) && slot.getItem().isEmpty()) {
                    mc.gameMode.handleContainerInput(
                            menu.containerId, i, 0, ContainerInput.PICKUP, mc.player);
                    break;
                }
            }
        }
        for (int s = 1; s <= gridSize && s < menu.slots.size(); s++) {
            if (!menu.getSlot(s).getItem().isEmpty()) {
                mc.gameMode.handleContainerInput(
                        menu.containerId, s, 0, ContainerInput.QUICK_MOVE, mc.player);
            }
        }
    }

    /** 将指定数量的配方图案填入合成格（1..4 或 1..9）。 */
    public static void fillCraftingGrid(
            Minecraft mc, AbstractContainerMenu menu, CraftStep step, int batch) {
        if (mc == null || mc.player == null || mc.gameMode == null || menu == null || step == null || batch <= 0) {
            return;
        }
        int gridSize = step.recipe().fits2x2() ? 4 : 9;
        clearCraftingGrid(mc, menu, gridSize);
        List<ItemStack> pattern = step.gridPattern();
        for (int i = 0; i < gridSize; i++) {
            ItemStack req = i < pattern.size() ? pattern.get(i) : ItemStack.EMPTY;
            if (req == null || req.isEmpty()) {
                continue;
            }
            fillSingleGridSlot(menu, i + 1, req, batch);
        }
    }

    private static void fillSingleGridSlot(
            AbstractContainerMenu menu, int targetSlot, ItemStack req, int desiredCount) {
        int guard = 0;
        while (guard++ < 16) {
            ItemStack atTarget = menu.getSlot(targetSlot).getItem();
            int currentCount = atTarget.isEmpty() ? 0 : atTarget.getCount();
            int needMore = desiredCount - currentCount;
            if (needMore <= 0) {
                return;
            }
            int fromSlot = findPlayerInventorySlot(menu, req);
            if (fromSlot < 0) {
                return;
            }
            int fromCount = menu.getSlot(fromSlot).getItem().getCount();
            if (fromCount <= needMore) {
                InvTasks.moveStackFromTo(menu, fromSlot, targetSlot);
            } else {
                InvTasks.moveStackFromToAmount(menu, fromSlot, targetSlot, needMore);
            }
        }
    }

    private static int findPlayerInventorySlot(AbstractContainerMenu menu, ItemStack sample) {
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.getSlot(i);
            if (isMainInventorySlot(slot)
                    && !slot.getItem().isEmpty()
                    && ItemMatchUtils.sameItem(slot.getItem(), sample)) {
                return i;
            }
        }
        return -1;
    }
}
