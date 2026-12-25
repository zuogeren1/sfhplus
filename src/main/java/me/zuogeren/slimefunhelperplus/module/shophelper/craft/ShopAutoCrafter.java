package me.zuogeren.slimefunhelperplus.module.shophelper.craft;

import java.util.List;
import java.util.Set;
import me.matl114.hacks.InvTasks;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopShulkerPacker;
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
public final class ShopAutoCrafter {
    private static final double MAX_REACH_SQR = 20.25D;

    private ShopAutoCrafter() {}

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

    @Nullable
    public static BlockHitResult findTablePlacement(Minecraft mc, Set<BlockPos> excluded) {
        return ShopShulkerPacker.findPlacementTarget(mc, excluded, false);
    }

    public static boolean placeCraftingTable(Minecraft mc, int invSlot, BlockHitResult hit) {
        return ShopShulkerPacker.placeFromSlot(mc, invSlot, hit, stack -> stack.is(Items.CRAFTING_TABLE));
    }

    public static void openCraftingTable(Minecraft mc, BlockPos pos) {
        if (mc == null || mc.player == null || mc.gameMode == null || pos == null) {
            return;
        }
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
    }

    /** 检查当前背包内各材料是否足以执行一次 {@code batch} 轮该配方合成。 */
    public static int maxCraftableBatches(
            AbstractContainerMenu menu, ShopRecipePlanner.CraftStep step, int desiredBatches) {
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
                if (j < i && ShopItemMatcher.sameTradeItem(pattern.get(j), req)) {
                    occurrences = -1;
                    break;
                }
                if (ShopItemMatcher.sameTradeItem(pattern.get(j), req)) {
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
            } else if (ShopItemMatcher.sameTradeItem(cur, outputSample)) {
                capacity += Math.max(0, maxStack - cur.getCount());
            }
        }
        return capacity;
    }

    public static int countMatchingInPlayerSlots(AbstractContainerMenu menu, ItemStack sample) {
        if (menu == null || sample == null || sample.isEmpty()) {
            return 0;
        }
        int total = 0;
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.getSlot(i);
            if (isMainInventorySlot(slot) && ShopItemMatcher.sameTradeItem(slot.getItem(), sample)) {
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
            Minecraft mc, AbstractContainerMenu menu, ShopRecipePlanner.CraftStep step, int batch) {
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
                    && ShopItemMatcher.sameTradeItem(slot.getItem(), sample)) {
                return i;
            }
        }
        return -1;
    }
}
