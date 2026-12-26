package me.zuogeren.slimefunhelperplus.util;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jetbrains.annotations.Nullable;

/**
 * 潜影盒识别、盒内物品读取、放置定位、装箱槽位查找与现场合盒原料检查工具。
 */
public final class ShulkerBoxUtils {
    private static final int SHULKER_CONTAINER_SLOTS = 27;
    private static final double MAX_REACH_SQR = 20.25D;

    private ShulkerBoxUtils() {}

    public static boolean isShulkerBox(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        return stack.getItem() instanceof BlockItem blockItem
                && blockItem.getBlock() instanceof ShulkerBoxBlock;
    }

    public static boolean isEmptyShulkerBox(ItemStack stack) {
        if (!isShulkerBox(stack)) {
            return false;
        }
        if (stack.has(DataComponents.CONTAINER_LOOT)) {
            return false;
        }
        ItemContainerContents contents = stack.get(DataComponents.CONTAINER);
        return contents == null || !contents.nonEmptyItems().iterator().hasNext();
    }

    public static boolean isNonEmptyShulkerBox(ItemStack stack) {
        if (!isShulkerBox(stack) || stack.has(DataComponents.CONTAINER_LOOT)) {
            return false;
        }
        ItemContainerContents contents = stack.get(DataComponents.CONTAINER);
        return contents != null && contents.nonEmptyItems().iterator().hasNext();
    }

    public static List<ItemStack> readShulkerContents(ItemStack stack) {
        List<ItemStack> list = new ArrayList<>();
        if (!isNonEmptyShulkerBox(stack)) {
            return list;
        }
        ItemContainerContents contents = stack.get(DataComponents.CONTAINER);
        if (contents == null) {
            return list;
        }
        contents.nonEmptyItemCopyStream().forEach(item -> {
            if (item != null && !item.isEmpty()) {
                list.add(item);
            }
        });
        return list;
    }

    public static int countEmptyShulkerBoxes(Minecraft mc) {
        if (mc == null || mc.player == null) {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack st = mc.player.getInventory().getItem(i);
            if (isEmptyShulkerBox(st)) {
                count += Math.max(1, st.getCount());
            }
        }
        return count;
    }

    /** 优先返回快捷栏（0..8）内的空潜影盒槽位，其次返回主背包（9..35）；找不到返回 -1。 */
    public static int findEmptyShulkerSlot(Minecraft mc) {
        if (mc == null || mc.player == null) {
            return -1;
        }
        int selected = mc.player.getInventory().getSelectedSlot();
        if (selected >= 0 && selected < 9
                && isEmptyShulkerBox(mc.player.getInventory().getItem(selected))) {
            return selected;
        }
        for (int i = 0; i < 9; i++) {
            if (isEmptyShulkerBox(mc.player.getInventory().getItem(i))) {
                return i;
            }
        }
        for (int i = 9; i < 36; i++) {
            if (isEmptyShulkerBox(mc.player.getInventory().getItem(i))) {
                return i;
            }
        }
        return -1;
    }

    public static boolean isShulkerBlockAt(Minecraft mc, @Nullable BlockPos pos) {
        return mc != null
                && mc.level != null
                && pos != null
                && mc.level.getBlockState(pos).getBlock() instanceof ShulkerBoxBlock;
    }

    public static int countAllShulkerBoxes(Minecraft mc) {
        if (mc == null || mc.player == null) {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (isShulkerBox(stack)) {
                count += Math.max(1, stack.getCount());
            }
        }
        return count;
    }

    public static List<ItemStack> snapshotNonEmptyShulkers(Minecraft mc) {
        List<ItemStack> list = new ArrayList<>();
        if (mc == null || mc.player == null) {
            return list;
        }
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (isNonEmptyShulkerBox(stack)) {
                list.add(stack.copyWithCount(1));
            }
        }
        return list;
    }

    public static boolean isReachableShulker(Minecraft mc, @Nullable BlockPos pos) {
        if (mc == null || mc.player == null || mc.level == null || pos == null) {
            return false;
        }
        if (!(mc.level.getBlockState(pos).getBlock() instanceof ShulkerBoxBlock)) {
            return false;
        }
        return mc.player.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) <= MAX_REACH_SQR;
    }

    @Nullable
    public static BlockHitResult findPlacementTarget(Minecraft mc, Set<BlockPos> excludedPositions) {
        return findPlacementTarget(mc, excludedPositions, true);
    }

    @Nullable
    public static BlockHitResult findPlacementTarget(
            Minecraft mc, Set<BlockPos> excludedPositions, boolean requireOpenClearance) {
        if (mc == null || mc.player == null || mc.level == null) {
            return null;
        }
        Level level = mc.level;
        BlockPos origin = mc.player.blockPosition();
        Vec3 eye = mc.player.getEyePosition();
        Vec3 playerCenter = mc.player.getBoundingBox().getCenter();
        AABB playerBox = mc.player.getBoundingBox().inflate(0.05D);
        BlockState placementShapeState = Blocks.CRAFTING_TABLE.defaultBlockState();

        BlockHitResult best = null;
        double bestScore = Double.MAX_VALUE;
        for (int dy = -2; dy <= 3; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                for (int dz = -4; dz <= 4; dz++) {
                    BlockPos placePos = origin.offset(dx, dy, dz);
                    if (!level.isInWorldBounds(placePos)) {
                        continue;
                    }
                    if (excludedPositions != null && excludedPositions.contains(placePos)) {
                        continue;
                    }
                    Vec3 center = Vec3.atCenterOf(placePos);
                    if (eye.distanceToSqr(center) > MAX_REACH_SQR) {
                        continue;
                    }
                    if (playerBox.intersects(new AABB(placePos))) {
                        continue;
                    }
                    BlockState existing = level.getBlockState(placePos);
                    if (!existing.canBeReplaced()) {
                        continue;
                    }
                    if (!level.isUnobstructed(placementShapeState, placePos, CollisionContext.empty())) {
                        continue;
                    }
                    double baseDist = playerCenter.distanceToSqr(center)
                            + (existing.getFluidState().isEmpty() ? 0.0D : 100.0D);
                    for (Direction openDir : preferredOpenDirections()) {
                        BlockPos supportPos = placePos.relative(openDir.getOpposite());
                        BlockState supportState = level.getBlockState(supportPos);
                        if (supportState.isAir()
                                || supportState.canBeReplaced()
                                || !supportState.isFaceSturdy(level, supportPos, openDir)
                                || isInteractiveBlock(level, supportPos, supportState)) {
                            continue;
                        }
                        if (requireOpenClearance) {
                            // 潜影盒开启方向需要非实心遮挡
                            BlockPos clearancePos = placePos.relative(openDir);
                            BlockState clearanceState = level.getBlockState(clearancePos);
                            if (clearanceState.isRedstoneConductor(level, clearancePos)) {
                                continue;
                            }
                        }
                        double score = baseDist + (openDir == Direction.UP ? 0.0D : 0.02D);
                        if (score < bestScore) {
                            bestScore = score;
                            Vec3 hitVec = Vec3.atCenterOf(supportPos)
                                    .add(Vec3.atLowerCornerOf(openDir.getUnitVec3i()).scale(0.5D));
                            best = new BlockHitResult(hitVec, openDir, supportPos, false);
                        }
                    }
                }
            }
        }
        return best;
    }

    private static boolean isInteractiveBlock(Level level, BlockPos pos, BlockState state) {
        return state.getMenuProvider(level, pos) != null
                || level.getBlockEntity(pos) != null
                || state.getBlock() instanceof CraftingTableBlock;
    }

    private static Direction[] preferredOpenDirections() {
        return new Direction[] {
            Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST, Direction.DOWN
        };
    }

    public static BlockHitResult openHitResult(BlockPos shulkerPos) {
        return new BlockHitResult(Vec3.atCenterOf(shulkerPos), Direction.UP, shulkerPos, false);
    }

    /** 把指定背包槽位的空潜影盒切到当前主手并右键放置；调用前需确保未打开外部容器。 */
    public static boolean placeEmptyShulker(Minecraft mc, int invSlot, BlockHitResult hit) {
        return placeFromSlot(mc, invSlot, hit, ShulkerBoxUtils::isEmptyShulkerBox);
    }

    /** 把指定背包槽位的方块物品切到当前主手并右键放置；调用前需确保未打开外部容器。 */
    public static boolean placeFromSlot(
            Minecraft mc, int invSlot, BlockHitResult hit, Predicate<ItemStack> validator) {
        if (mc == null || mc.player == null || mc.gameMode == null || hit == null || invSlot < 0) {
            return false;
        }
        if (invSlot < 9) {
            mc.player.getInventory().setSelectedSlot(invSlot);
        } else {
            int hotbarSlot = pickHotbarTargetSlot(mc);
            mc.player.getInventory().setSelectedSlot(hotbarSlot);
            mc.gameMode.handleContainerInput(
                    mc.player.inventoryMenu.containerId,
                    invSlot,
                    hotbarSlot,
                    ContainerInput.SWAP,
                    mc.player);
        }
        if (validator != null && !validator.test(mc.player.getMainHandItem())) {
            return false;
        }
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
        return true;
    }

    private static int pickHotbarTargetSlot(Minecraft mc) {
        int selected = mc.player.getInventory().getSelectedSlot();
        if (selected >= 0 && selected < 9 && mc.player.getInventory().getItem(selected).isEmpty()) {
            return selected;
        }
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getItem(i).isEmpty()) {
                return i;
            }
        }
        return (selected >= 0 && selected < 9) ? selected : 0;
    }

    public static boolean hasSpaceFor(AbstractContainerMenu shulkerMenu, ItemStack item) {
        if (shulkerMenu == null || item == null || item.isEmpty()) {
            return false;
        }
        int limit = Math.min(SHULKER_CONTAINER_SLOTS, shulkerMenu.slots.size());
        for (int i = 0; i < limit; i++) {
            ItemStack slotStack = shulkerMenu.getSlot(i).getItem();
            if (slotStack.isEmpty()) {
                return true;
            }
            if (ItemStack.isSameItemSameComponents(slotStack, item)
                    && slotStack.getCount() < Math.min(slotStack.getMaxStackSize(), item.getMaxStackSize())) {
                return true;
            }
        }
        return false;
    }

    /** 在潜影盒菜单的玩家背包区域找一个可接收 {@code item} 的槽位（优先合并到未满同类格，其次空位）。 */
    public static int findPlayerExtractTargetSlot(
            AbstractContainerMenu shulkerMenu, int topSize, ItemStack item) {
        if (shulkerMenu == null || item == null || item.isEmpty()) {
            return -1;
        }
        int totalSlots = shulkerMenu.slots.size();
        int maxStack = Math.max(1, item.getMaxStackSize());
        for (int i = topSize; i < totalSlots; i++) {
            ItemStack cur = shulkerMenu.getSlot(i).getItem();
            if (!cur.isEmpty()
                    && ItemStack.isSameItemSameComponents(cur, item)
                    && cur.getCount() < maxStack) {
                return i;
            }
        }
        for (int i = topSize; i < totalSlots; i++) {
            if (shulkerMenu.getSlot(i).getItem().isEmpty()) {
                return i;
            }
        }
        return -1;
    }

    /** 检查潜影盒菜单的玩家背包区域是否还能再放进至少 1 个 {@code item}。 */
    public static boolean playerHasSpaceFor(AbstractContainerMenu shulkerMenu, int topSize, ItemStack item) {
        return findPlayerExtractTargetSlot(shulkerMenu, topSize, item) >= 0;
    }

    public static int countChests(Minecraft mc) {
        if (mc == null || mc.player == null) {
            return 0;
        }
        int total = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (!s.isEmpty() && s.is(Items.CHEST) && ItemMatchUtils.getSlimefunId(s) == null) {
                total += s.getCount();
            }
        }
        return total;
    }

    public static int countShulkerShells(Minecraft mc) {
        if (mc == null || mc.player == null) {
            return 0;
        }
        int total = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (!s.isEmpty() && s.is(Items.SHULKER_SHELL) && ItemMatchUtils.getSlimefunId(s) == null) {
                total += s.getCount();
            }
        }
        return total;
    }

    public static int countPlanks(Minecraft mc) {
        if (mc == null || mc.player == null) {
            return 0;
        }
        int total = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (!s.isEmpty() && s.is(ItemTags.PLANKS) && ItemMatchUtils.getSlimefunId(s) == null) {
                total += s.getCount();
            }
        }
        return total;
    }

    public static int countLogs(Minecraft mc) {
        if (mc == null || mc.player == null) {
            return 0;
        }
        int total = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (!s.isEmpty() && s.is(ItemTags.LOGS) && ItemMatchUtils.getSlimefunId(s) == null) {
                total += s.getCount();
            }
        }
        return total;
    }

    /** 背包当前是否拥有合成 1 个空潜影盒所需的原料（2 潜影壳 + 至少 1 箱子或等效 8 木板 / 2 原木）。 */
    public static boolean hasShulkerCraftMaterials(Minecraft mc, boolean alsoNeedCraftingTable) {
        if (mc == null || mc.player == null) {
            return false;
        }
        if (countShulkerShells(mc) < 2) {
            return false;
        }
        int chests = countChests(mc);
        int plankEquiv = countPlanks(mc) + countLogs(mc) * 4;
        int planksNeeded = (chests >= 1 ? 0 : 8) + (alsoNeedCraftingTable ? 4 : 0);
        return plankEquiv >= planksNeeded;
    }

    /** 检查当前背包是否拥有合成空潜影盒所需材料（含箱子/木板/原木 + 潜影壳），且合成产物能放回背包。 */
    public static boolean canCraftShulkerFromInventory(Minecraft mc) {
        return canCraftShulkerFromInventory(mc, false);
    }

    public static boolean canCraftShulkerFromInventory(Minecraft mc, boolean alsoNeedCraftingTable) {
        if (!hasShulkerCraftMaterials(mc, alsoNeedCraftingTable)) {
            return false;
        }
        int chests = countChests(mc);
        boolean hasFreeSlot = false;
        boolean directSlotWillEmpty = false;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (s.isEmpty()) {
                hasFreeSlot = true;
                break;
            }
            if (ItemMatchUtils.getSlimefunId(s) != null) {
                continue;
            }
            if (chests >= 1 && !alsoNeedCraftingTable) {
                if ((s.is(Items.CHEST) && s.getCount() == 1)
                        || (s.is(Items.SHULKER_SHELL) && s.getCount() <= 2)) {
                    directSlotWillEmpty = true;
                }
            }
        }
        return hasFreeSlot || directSlotWillEmpty;
    }

    /** 背包是否拥有现场合成空潜影盒的材料（包含通过脚下暂丢 1 格腾位后再合成的情况）。 */
    public static boolean canCraftShulkerWithTempDrop(
            Minecraft mc, @Nullable Set<String> priorityKeys) {
        return canCraftShulkerWithTempDrop(mc, priorityKeys, false);
    }

    public static boolean canCraftShulkerWithTempDrop(
            Minecraft mc, @Nullable Set<String> priorityKeys, boolean alsoNeedCraftingTable) {
        if (canCraftShulkerFromInventory(mc, alsoNeedCraftingTable)) {
            return true;
        }
        if (!hasShulkerCraftMaterials(mc, alsoNeedCraftingTable)) {
            return false;
        }
        return findTempDropSlotForCraft(mc, priorityKeys, alsoNeedCraftingTable) >= 0;
    }

    /**
     * 当背包被非潜影盒物品填满时，寻找一个适合临时丢到脚下腾出空位的背包槽位（0..35）。
     * 优先选择指定优先键集合中的物品；绝不丢弃潜影盒、箱子、潜影壳、工作台、必要木料或工具/装备。
     */
    public static int findTempDropSlotForCraft(Minecraft mc, @Nullable Set<String> priorityKeys) {
        return findTempDropSlotForCraft(mc, priorityKeys, false);
    }

    public static int findTempDropSlotForCraft(
            Minecraft mc, @Nullable Set<String> priorityKeys, boolean alsoNeedCraftingTable) {
        if (mc == null || mc.player == null) {
            return -1;
        }
        boolean protectWood = countChests(mc) < 1 || alsoNeedCraftingTable;
        int bestSlot = -1;
        int bestScore = Integer.MIN_VALUE;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (s.isEmpty() || isShulkerBox(s)) {
                continue;
            }
            if (ItemMatchUtils.getSlimefunId(s) == null
                    && (s.is(Items.CHEST)
                            || s.is(Items.SHULKER_SHELL)
                            || s.is(Items.CRAFTING_TABLE)
                            || (protectWood && (s.is(ItemTags.PLANKS) || s.is(ItemTags.LOGS))))) {
                continue;
            }
            if (s.isDamageableItem() || s.has(DataComponents.TOOL)) {
                continue;
            }
            int score = s.getCount();
            if (i >= 9) {
                score += 1000;
            }
            if (priorityKeys != null && priorityKeys.contains(ItemMatchUtils.toCacheKey(s))) {
                score += 10000;
            }
            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }
        if (bestSlot >= 0) {
            return bestSlot;
        }
        // 兜底：若背包除潜影盒与工具外全被合盒材料占满，允许暂丢 1 格「拿走后仍够合盒」的富余堆叠（如多组木板/箱子/潜影壳）
        int totalShells = countShulkerShells(mc);
        int totalChests = countChests(mc);
        int totalPlankEquiv = countPlanks(mc) + countLogs(mc) * 4;
        int planksNeed = (totalChests >= 1 ? 0 : 8) + (alsoNeedCraftingTable ? 4 : 0);
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (s.isEmpty()
                    || isShulkerBox(s)
                    || s.isDamageableItem()
                    || s.has(DataComponents.TOOL)
                    || ItemMatchUtils.getSlimefunId(s) != null) {
                continue;
            }
            boolean surplus = false;
            if (s.is(Items.SHULKER_SHELL) && totalShells - s.getCount() >= 2) {
                surplus = true;
            } else if (s.is(Items.CHEST) && totalChests - s.getCount() >= 1) {
                surplus = true;
            } else if (s.is(ItemTags.PLANKS) && totalPlankEquiv - s.getCount() >= planksNeed) {
                surplus = true;
            } else if (s.is(ItemTags.LOGS) && totalPlankEquiv - s.getCount() * 4 >= planksNeed) {
                surplus = true;
            }
            if (!surplus) {
                continue;
            }
            int score = s.getCount() + (i >= 9 ? 1000 : 0);
            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    /** 诊断当前无法现场合成空潜影盒的具体原因，供暂停或结束提示展示。 */
    public static String diagnoseOnSpotShulkerUnavailable(
            @Nullable Minecraft mc, boolean craftBlocked, boolean needTable, String extraSuffix) {
        if (craftBlocked) {
            return "本轮现场合成已中止";
        }
        if (mc == null || mc.player == null) {
            return "玩家状态无效";
        }
        String suffix = extraSuffix == null ? "" : extraSuffix;
        int shells = countShulkerShells(mc);
        int chests = countChests(mc);
        int planks = countPlanks(mc);
        int logs = countLogs(mc);
        if (shells < 2) {
            return "潜影壳不足（当前 " + shells + " 个，需 2 个" + suffix + "）";
        }
        int plankEquiv = planks + logs * 4;
        int planksNeed = (chests >= 1 ? 0 : 8) + (needTable ? 4 : 0);
        if (plankEquiv < planksNeed) {
            if (needTable) {
                return "无工作台且木料不足（箱子×" + chests + "，木板等效×" + plankEquiv + "，合工作台+箱子需 " + planksNeed + suffix + "）";
            }
            return "缺箱子或木料（箱子×" + chests + "，木板等效×" + plankEquiv + "，需 1 箱子或 8 木板" + suffix + "）";
        }
        return "背包无空位且无可临时丢弃腾位的物品";
    }
}
