package me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.utils.move.goal.GoalNear;
import me.matl114.utils.Debug;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.Phase;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.RemoteContainerOps;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.SelectionChestFinder;
import me.zuogeren.slimefunhelperplus.util.BaritoneContainerHelper;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import me.zuogeren.slimefunhelperplus.util.craft.CraftStep;
import me.zuogeren.slimefunhelperplus.util.craft.CraftingRecipeIndex;
import me.zuogeren.slimefunhelperplus.util.craft.OnSpotShulkerPlanner;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

/**
 * 投影自动收集子控制器：负责潜影盒自动装箱、优先续装未满收集盒、按需仓库取盒、缺盒现场合成与满包暂丢腾位。
 */
final class ShulkerPackController {
    private final MaterialFetchEngine engine;
    private final ShulkerPrepPlanner prepPlanner;

    // 潜影盒装箱子状态
    private boolean packUsingQuickShulker;
    private int packTargetSlot = -1;
    private boolean packTargetIsPartial;
    @Nullable
    private BlockPos placedShulkerPos;
    private int packMovedInCurrentBox;
    private int consecutiveZeroMovePartialPacks;
    final Set<Integer> exhaustedPartialPackSlots = new HashSet<>();

    // 缺盒现场合成与满包暂丢腾位子状态
    boolean craftingShulkerOnSpot;
    boolean shulkerCraftBlockedInTask;
    int shulkerPrepFindRetries;
    private final List<CraftStep> savedCraftSteps = new ArrayList<>();
    @Nullable
    private CraftStep savedActiveCraftStep;
    private int savedActiveCraftRemaining;
    private boolean savedCraftingReturnAfterPack;
    boolean tempDropActive;
    private boolean tempDropThrown;
    private boolean tempDropForPrepExtract;
    private int tempDropTargetSlot = -1;
    @Nullable
    private ItemStack tempDroppedSample;
    private int tempDroppedCountBefore;
    private long tempDroppedThrowTick = -1L;
    private long tempDropDeadlineTick;

    ShulkerPackController(MaterialFetchEngine engine) {
        this.engine = engine;
        this.prepPlanner = new ShulkerPrepPlanner(engine, this);
    }

    void resetTransient() {
        packUsingQuickShulker = false;
        packTargetSlot = -1;
        packTargetIsPartial = false;
        placedShulkerPos = null;
        packMovedInCurrentBox = 0;
    }

    void resetForNewFetch() {
        shulkerCraftBlockedInTask = false;
        shulkerPrepFindRetries = 0;
        consecutiveZeroMovePartialPacks = 0;
    }

    void resetForResume() {
        shulkerCraftBlockedInTask = false;
        shulkerPrepFindRetries = 0;
        consecutiveZeroMovePartialPacks = 0;
        exhaustedPartialPackSlots.clear();
        clearTempDropState();
    }

    void clearTempDropState() {
        tempDropActive = false;
        tempDropThrown = false;
        tempDropForPrepExtract = false;
        tempDropTargetSlot = -1;
        tempDroppedSample = null;
        tempDroppedCountBefore = 0;
        tempDroppedThrowTick = -1L;
        tempDropDeadlineTick = 0L;
    }

    void clearAll() {
        resetTransient();
        consecutiveZeroMovePartialPacks = 0;
        exhaustedPartialPackSlots.clear();
        craftingShulkerOnSpot = false;
        shulkerCraftBlockedInTask = false;
        shulkerPrepFindRetries = 0;
        savedCraftSteps.clear();
        savedActiveCraftStep = null;
        savedActiveCraftRemaining = 0;
        savedCraftingReturnAfterPack = false;
        clearTempDropState();
    }

    void addSavedCraftIngredientKeys(Set<String> out) {
        FetchInventoryHelper.addStepIngredientKeys(savedActiveCraftStep, out);
        for (CraftStep step : savedCraftSteps) {
            FetchInventoryHelper.addStepIngredientKeys(step, out);
        }
    }

    // ==================== 空潜影盒自动装箱 ====================

    void tickPackStart() {
        // 优先续装背包里已有同类或尚未装满的本次收集盒，避免把材料分散到多个半空潜影盒
        int packBoxSlot = consecutiveZeroMovePartialPacks < 2
                ? findBestPartiallyFilledCollectedShulkerSlot()
                : -1;
        boolean isPartialBox = packBoxSlot >= 0;
        if (packBoxSlot < 0) {
            packBoxSlot = findUsableEmptyShulkerSlot();
            isPartialBox = false;
        }
        if (packBoxSlot < 0) {
            // 满包且无可用盒时若开启了自动卸货，先卸走现有收集盒腾出 1 个空位，便于后续按需去仓库取空盒
            if (!engine.dumpAndStashController.emergencyDumpAttempted
                    && FetchInventoryHelper.countEmptyMainSlots(engine.mc) == 0
                    && engine.module.fetchDumpEnabled.get()
                    && engine.dumpAndStashController.hasPackedShulkerToDump(false)) {
                ContainerPosition dumpPos = engine.module.getWhitelist().getDumpChest(engine.mc.level.dimension());
                if (dumpPos != null && SelectionChestFinder.isValidOpenableContainer(engine.mc, dumpPos)) {
                    engine.dumpAndStashController.emergencyDumpAttempted = true;
                    engine.dumpAndStashController.beginDumpToChest(dumpPos, true);
                    return;
                }
            }
            // 若尚未预备专用合盒原料且当前没有未捡回的暂丢物品，优先去仓库寻找已有空潜影盒
            if (!tempDropActive
                    && engine.shulkerPrepReserved.isEmpty()
                    && engine.module.fetchAutoFindShulkerMaterials.get()
                    && !shulkerCraftBlockedInTask
                    && shulkerPrepFindRetries < 6
                    && prepPlanner.tryFetchEmptyShulkerFromWarehouse()) {
                return;
            }
            if (canCraftShulkerBoxOnSpot()) {
                engine.craftController.clearExhaustedExtractSlots();
                boolean needTable = !hasUsableCraftingTableNow();
                if (ShulkerBoxUtils.canCraftShulkerFromInventory(engine.mc, needTable)) {
                    startOnSpotShulkerCraft();
                } else {
                    beginTempDropForShulkerCraft(false);
                }
                return;
            }
            if (prepPlanner.tryAutoFindShulkerMaterialsForPack()) {
                return;
            }
            if (engine.finalPackingMode) {
                engine.finalPackBlocked = true;
                engine.finalPackingMode = false;
                Debug.chat("§e[LitematicaHelper] 备货已完成，但无可用潜影盒，剩余散装材料保留在背包");
                engine.resumePostPackPhase();
                return;
            }
            if (tempDropActive && tempDroppedSample != null) {
                // 暂丢物品尚未捡回时不可暂停丢在原地，先回到捡回阶段
                shulkerCraftBlockedInTask = true;
                tempDropDeadlineTick = engine.mc.level.getGameTime() + 100L;
                engine.phase = Phase.PACK_TEMP_DROP_PICKUP;
                return;
            }
            engine.pauseDueToFullInventory(
                    "随身可用空潜影盒已用完且无法现场合成（" + diagnoseOnSpotShulkerUnavailable() + "），请放入空盒或清空背包后继续");
            return;
        }
        shulkerPrepFindRetries = 0;
        engine.craftController.clearExhaustedExtractSlots();
        packTargetSlot = packBoxSlot;
        packTargetIsPartial = isPartialBox;
        if (ShulkerBoxSessionHelper.tryOpenViaQuickShulker(
                engine,
                packBoxSlot,
                Phase.PACK_QS_WAIT_OPEN,
                isPartialBox
                        ? "§b[LitematicaHelper] §d快捷潜影盒续装未满收集盒..."
                        : "§b[LitematicaHelper] §d快捷潜影盒打开空盒装箱...")) {
            packUsingQuickShulker = true;
            return;
        }
        // 回退模式：放在附近地面 -> 打开装入 -> 挖回并 Baritone 捡起
        packUsingQuickShulker = false;
        BlockHitResult hit = ShulkerBoxUtils.findPlacementTarget(engine.mc, engine.badPlacePositions);
        if (hit == null) {
            if (engine.finalPackingMode) {
                engine.finalPackBlocked = true;
                engine.finalPackingMode = false;
                Debug.chat("§e[LitematicaHelper] 备货已完成，但附近无可放盒空间，剩余散装材料保留在背包");
                engine.resumePostPackPhase();
                return;
            }
            engine.pauseDueToFullInventory("附近找不到可放置潜影盒的空间，请换个宽敞位置后继续");
            return;
        }
        BlockPos placePos = ShulkerBoxSessionHelper.tryPlaceBoxFromSlot(
                engine,
                packBoxSlot,
                hit,
                !isPartialBox,
                Phase.PACK_PLACE_WAIT,
                isPartialBox ? "§b[LitematicaHelper] §d放置未满收集盒中..." : "§b[LitematicaHelper] §d放置空潜影盒中...");
        if (placePos == null) {
            engine.actionCooldown = 2;
            return;
        }
        placedShulkerPos = placePos;
    }

    void tickPackQsWaitOpen() {
        if (ContainerApproachOps.isOpenReady(engine)) {
            packMovedInCurrentBox = 0;
            engine.phase = Phase.PACK_MOVE_ITEMS;
            return;
        }
        if (--engine.waitTicksLeft <= 0) {
            engine.quickShulker.recoverIfOpenFailed(engine.mc);
            // 快捷打开失败时自动退回地面放盒方式
            packUsingQuickShulker = false;
            int boxSlot = packTargetSlot;
            boolean isPartial = packTargetIsPartial;
            if (boxSlot < 0 || boxSlot >= 36) {
                boxSlot = consecutiveZeroMovePartialPacks < 2
                        ? findBestPartiallyFilledCollectedShulkerSlot()
                        : -1;
                isPartial = boxSlot >= 0;
                if (boxSlot < 0) {
                    boxSlot = findUsableEmptyShulkerSlot();
                    isPartial = false;
                }
            }
            if (boxSlot < 0) {
                engine.phase = Phase.PACK_START;
                return;
            }
            BlockHitResult hit = ShulkerBoxUtils.findPlacementTarget(engine.mc, engine.badPlacePositions);
            if (hit == null) {
                if (engine.finalPackingMode) {
                    engine.finalPackBlocked = true;
                    engine.finalPackingMode = false;
                    Debug.chat("§e[LitematicaHelper] 备货已完成，但快捷开盒未响应且附近无可放盒空间，剩余散装材料保留在背包");
                    engine.resumePostPackPhase();
                    return;
                }
                engine.pauseDueToFullInventory("快捷开盒未响应且附近无可放盒空间");
                return;
            }
            BlockPos placePos = ShulkerBoxSessionHelper.tryPlaceBoxFromSlot(
                    engine, boxSlot, hit, !isPartial, Phase.PACK_PLACE_WAIT, null);
            if (placePos == null) {
                engine.pauseDueToFullInventory("放置潜影盒失败");
                return;
            }
            placedShulkerPos = placePos;
        }
    }

    void tickPackPlaceWait() {
        ShulkerBoxSessionHelper.tickPlaceWait(
                engine,
                placedShulkerPos,
                Phase.PACK_OPEN_WAIT,
                () -> engine.phase = Phase.PACK_START,
                () -> {
                    placedShulkerPos = null;
                    engine.phase = Phase.PACK_START;
                });
    }

    void tickPackOpenWait() {
        ShulkerBoxSessionHelper.tickOpenWait(
                engine,
                placedShulkerPos,
                () -> {
                    packMovedInCurrentBox = 0;
                    engine.phase = Phase.PACK_MOVE_ITEMS;
                },
                () -> {
                    if (placedShulkerPos != null) {
                        ShulkerBoxSessionHelper.beginBreakShulker(engine, Phase.PACK_BREAK_SHULKER, null);
                    } else {
                        engine.phase = Phase.PICK_NEXT;
                    }
                });
    }

    void tickPackMoveItems() {
        AbstractContainerMenu menu = engine.mc.player.containerMenu;
        if (menu == null || menu == engine.mc.player.inventoryMenu) {
            finishPackingClose();
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        Set<String> deferKeys = (engine.craftingReturnAfterPack && engine.craftController.activeCraftStep != null)
                ? FetchInventoryHelper.collectStepIngredientKeys(engine.craftController.activeCraftStep)
                : Set.of();
        Set<String> existingInBoxKeys = FetchInventoryHelper.collectTopContainerItemKeys(menu, topSize);
        // 先优先移入盒内已有的同类材料（聚合不分散），再填充同盒剩余空位，最后在无其他可移物品时才碰当前合成步原料
        boolean[] passAllowDefer = deferKeys.isEmpty()
                ? new boolean[] {false, false}
                : new boolean[] {false, false, true, true};
        boolean[] passOnlyMatching = deferKeys.isEmpty()
                ? new boolean[] {true, false}
                : new boolean[] {true, false, true, false};
        for (int pass = 0; pass < passAllowDefer.length; pass++) {
            boolean allowDefer = passAllowDefer[pass];
            boolean onlyMatching = passOnlyMatching[pass];
            if (allowDefer && packMovedInCurrentBox > 0) {
                break;
            }
            if (onlyMatching && existingInBoxKeys.isEmpty()) {
                continue;
            }
            for (int slotIdx = topSize; slotIdx < menu.slots.size(); slotIdx++) {
                ItemStack stack = menu.getSlot(slotIdx).getItem();
                if (stack == null || stack.isEmpty() || ShulkerBoxUtils.isShulkerBox(stack)) {
                    continue;
                }
                String key = ItemMatchUtils.toCacheKey(stack);
                if (!engine.collectedItemKeys.contains(key)) {
                    continue;
                }
                if (!allowDefer && deferKeys.contains(key)) {
                    continue;
                }
                if (onlyMatching && !existingInBoxKeys.contains(key)) {
                    continue;
                }
                int reserved = engine.shulkerPrepReserved.getOrDefault(key, 0);
                int excess = reserved > 0
                        ? FetchInventoryHelper.countPlayerItemInMenu(menu, topSize, key) - reserved
                        : stack.getCount();
                if (excess <= 0) {
                    continue;
                }
                if (!ShulkerBoxUtils.hasSpaceFor(menu, stack)) {
                    continue;
                }
                if (stack.getCount() <= excess) {
                    engine.mc.gameMode.handleContainerInput(
                            menu.containerId, slotIdx, 0, ContainerInput.QUICK_MOVE, engine.mc.player);
                } else {
                    if (!menu.getCarried().isEmpty()) {
                        continue;
                    }
                    int toSlot = ShulkerBoxSessionHelper.findTopContainerTargetSlot(menu, topSize, stack);
                    if (toSlot < 0) {
                        continue;
                    }
                    ItemStack toStack = menu.getSlot(toSlot).getItem();
                    int maxStack = Math.min(stack.getMaxStackSize(), toStack.isEmpty() ? stack.getMaxStackSize() : toStack.getMaxStackSize());
                    int space = toStack.isEmpty() ? maxStack : Math.max(0, maxStack - toStack.getCount());
                    int moveNow = Math.min(excess, space);
                    if (moveNow <= 0) {
                        continue;
                    }
                    int beforeCount = stack.getCount();
                    InvTasks.moveStackFromToAmount(menu, slotIdx, toSlot, moveNow);
                    if (!menu.getCarried().isEmpty()) {
                        engine.mc.gameMode.handleContainerInput(
                                menu.containerId, slotIdx, 0, ContainerInput.PICKUP, engine.mc.player);
                    }
                    if (menu.getSlot(slotIdx).getItem().getCount() >= beforeCount) {
                        continue;
                    }
                }
                packMovedInCurrentBox++;
                engine.actionCooldown = engine.module.fetchPackDelayTicks.get();
                return;
            }
        }
        engine.packClosePendingTicks = 1;
        engine.phase = Phase.PACK_CLOSE_WAIT;
    }

    void tickPackCloseWait() {
        if (engine.packClosePendingTicks > 0) {
            engine.packClosePendingTicks--;
            return;
        }
        finishPackingClose();
    }

    private void finishPackingClose() {
        ShulkerBoxSessionHelper.snapshotBeforeQsClose(engine, packUsingQuickShulker, packTargetSlot);
        RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
        if (packMovedInCurrentBox > 0) {
            if (!packTargetIsPartial) {
                engine.packedShulkerCount++;
            }
            consecutiveZeroMovePartialPacks = 0;
            engine.dumpAndStashController.emergencyDumpAttempted = false;
            engine.craftController.clearExhaustedExtractSlots();
            exhaustedPartialPackSlots.clear();
            engine.updateProgress(packTargetIsPartial
                    ? "§b[LitematicaHelper] §d已续装收集盒 §7(共 " + engine.packedShulkerCount + " 盒)"
                    : "§b[LitematicaHelper] §d已装箱 §a" + engine.packedShulkerCount + " §d盒");
        } else if (packTargetIsPartial) {
            consecutiveZeroMovePartialPacks++;
        } else if (engine.finalPackingMode) {
            engine.finalPackBlocked = true;
        }
        if (packUsingQuickShulker) {
            packUsingQuickShulker = false;
            if (packMovedInCurrentBox == 0) {
                if (packTargetIsPartial && packTargetSlot >= 0) {
                    exhaustedPartialPackSlots.add(packTargetSlot);
                    packTargetSlot = -1;
                    packTargetIsPartial = false;
                    engine.phase = Phase.PACK_START;
                    return;
                }
                if (engine.finalPackingMode) {
                    engine.finalPackBlocked = true;
                    engine.finalPackingMode = false;
                    packTargetSlot = -1;
                    packTargetIsPartial = false;
                    continueAfterPackOrDump();
                    return;
                }
                if (FetchInventoryHelper.countEmptyMainSlots(engine.mc)
                        <= engine.module.fetchReserveEmptySlots.get()) {
                    packTargetSlot = -1;
                    packTargetIsPartial = false;
                    engine.pauseDueToFullInventory("空潜影盒装箱后仍无空余槽位，请手动整理背包");
                    return;
                }
                packTargetSlot = -1;
                packTargetIsPartial = false;
                continueAfterPackOrDump();
                return;
            }
            // 等待服务端 QuickShulker/AxShulkers 关盒后把最新 CONTAINER 组件同步回客户端，避免下一步立即提取时读到旧空盒
            ShulkerBoxSessionHelper.beginQsPostCloseSync(engine, 14, Phase.PACK_QS_POST_CLOSE_SYNC);
            return;
        }
        packTargetSlot = -1;
        packTargetIsPartial = false;
        if (placedShulkerPos != null && ShulkerBoxUtils.isShulkerBlockAt(engine.mc, placedShulkerPos)) {
            ShulkerBoxSessionHelper.beginBreakShulker(
                    engine, Phase.PACK_BREAK_SHULKER, "§b[LitematicaHelper] §d正在挖回潜影盒...");
            return;
        }
        placedShulkerPos = null;
        continueAfterPackOrDump();
    }

    void tickPackQsPostCloseSync() {
        if (ShulkerBoxSessionHelper.tickQsPostCloseSync(engine, packTargetSlot)) {
            packTargetSlot = -1;
            packTargetIsPartial = false;
            continueAfterPackOrDump();
        }
    }

    void tickPackBreakShulker() {
        ShulkerBoxSessionHelper.tickBreakShulker(
                engine,
                placedShulkerPos,
                Phase.PACK_PICKUP_SHULKER,
                "§b[LitematicaHelper] §d捡取已装箱潜影盒...",
                this::continueAfterPackOrDump,
                () -> {
                    placedShulkerPos = null;
                    engine.pauseDueToFullInventory("挖回已装箱潜影盒超时，请手动检查坐标后继续");
                });
    }

    void tickPackPickupShulker() {
        ShulkerBoxSessionHelper.tickPickupShulker(engine, placedShulkerPos, () -> {
            placedShulkerPos = null;
            continueAfterPackOrDump();
        });
    }

    private void continueAfterPackOrDump() {
        if (tempDropActive && tempDroppedSample != null) {
            tempDropDeadlineTick = engine.mc.level.getGameTime() + 100L;
            engine.phase = Phase.PACK_TEMP_DROP_PICKUP;
            engine.updateProgress("§b[LitematicaHelper] §d捡回暂丢物品...");
            return;
        }
        proceedToDumpOrResume();
    }

    private void proceedToDumpOrResume() {
        // 收集途中仅在盒子已装满 27 格时才送入卸货容器，未满收集盒留在背包继续续装，避免半空盒分散占格
        if (engine.module.fetchDumpEnabled.get() && engine.dumpAndStashController.hasPackedShulkerToDump(true)) {
            ContainerPosition dumpPos = engine.module.getWhitelist().getDumpChest(engine.mc.level.dimension());
            if (dumpPos != null && SelectionChestFinder.isValidOpenableContainer(engine.mc, dumpPos)) {
                engine.dumpAndStashController.beginDumpToChest(dumpPos, false);
                return;
            }
        }
        engine.resumePostPackPhase();
    }

    // ==================== 缺盒现场合成与满包暂丢腾位 ====================

    private boolean hasUsableCraftingTableNow() {
        return engine.craftController.hasUsableCraftingTableNow();
    }

    private boolean canCraftShulkerBoxOnSpot() {
        if (shulkerCraftBlockedInTask || engine.mc.player == null) {
            return false;
        }
        boolean needTable = !hasUsableCraftingTableNow();
        return ShulkerBoxUtils.canCraftShulkerWithTempDrop(engine.mc, engine.collectedItemKeys, needTable);
    }

    private String diagnoseOnSpotShulkerUnavailable() {
        String suffix = engine.module.fetchAutoFindShulkerMaterials.get() ? "" : "，且已关闭自动寻找";
        return ShulkerBoxUtils.diagnoseOnSpotShulkerUnavailable(
                engine.mc, shulkerCraftBlockedInTask, !hasUsableCraftingTableNow(), suffix);
    }

    /**
     * 查找背包中可用于装箱的空潜影盒槽位，自动避开属于投影材料本身的潜影盒数量；
     * 优先选择完全不在投影预留表中的颜色，其次选择超出预留量的富余空盒。
     */
    private int findUsableEmptyShulkerSlot() {
        if (engine.mc.player == null) {
            return -1;
        }
        Inventory inv = engine.mc.player.getInventory();
        Map<String, Integer> emptyCountsByKey = new HashMap<>();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty()
                    && ItemMatchUtils.getSlimefunId(st) == null
                    && ShulkerBoxUtils.isEmptyShulkerBox(st)) {
                String k = ItemMatchUtils.toCacheKey(st);
                if (!k.isEmpty()) {
                    emptyCountsByKey.merge(k, Math.max(1, st.getCount()), Integer::sum);
                }
            }
        }
        if (emptyCountsByKey.isEmpty()) {
            return -1;
        }
        int selected = inv.getSelectedSlot();
        for (int pass = 0; pass < 2; pass++) {
            if (selected >= 0 && selected < 9 && isSlotUsableEmptyShulker(inv.getItem(selected), emptyCountsByKey, pass)) {
                return selected;
            }
            for (int i = 0; i < 9; i++) {
                if (isSlotUsableEmptyShulker(inv.getItem(i), emptyCountsByKey, pass)) {
                    return i;
                }
            }
            for (int i = 9; i < 36; i++) {
                if (isSlotUsableEmptyShulker(inv.getItem(i), emptyCountsByKey, pass)) {
                    return i;
                }
            }
        }
        return -1;
    }

    /**
     * 在背包中寻找最适合续装的已存收集盒（仅限纯收集材料盒，绝不碰玩家私人物品盒）：
     * 优先选择已存有当前待装箱同类材料的盒子（同类里优先含未满堆叠、已用格数更高的盒），
     * 其次选择已用格数最高且仍有空余格位的未满收集盒，尽量把单盒装满到 27/27 再开新盒。
     */
    private int findBestPartiallyFilledCollectedShulkerSlot() {
        if (engine.mc.player == null || engine.collectedItemKeys.isEmpty()) {
            return -1;
        }
        Set<String> deferKeys = (engine.craftingReturnAfterPack && engine.craftController.activeCraftStep != null)
                ? FetchInventoryHelper.collectStepIngredientKeys(engine.craftController.activeCraftStep)
                : Set.of();
        List<ItemStack> packableStacks = collectPackableStacksInMainInv(deferKeys);
        if (packableStacks.isEmpty()) {
            return -1;
        }
        Set<String> packableKeys = new HashSet<>();
        for (ItemStack ps : packableStacks) {
            String k = ItemMatchUtils.toCacheKey(ps);
            if (!k.isEmpty()) {
                packableKeys.add(k);
            }
        }

        Inventory inv = engine.mc.player.getInventory();
        int bestSlot = -1;
        boolean bestHasSameType = false;
        boolean bestHasIncompleteMatch = false;
        int bestUsedSlots = -1;
        int bestSameItemSlots = -1;

        for (int i = 0; i < 36; i++) {
            if (exhaustedPartialPackSlots.contains(i)) {
                continue;
            }
            ItemStack st = inv.getItem(i);
            if (!engine.dumpAndStashController.isPackedCollectedShulker(st)) {
                continue;
            }
            List<ItemStack> contents = ShulkerBoxUtils.readShulkerContents(st);
            int usedSlots = contents.size();
            boolean hasEmptySlot = usedSlots < 27;
            int sameItemSlots = 0;
            boolean hasIncompleteMatch = false;
            for (ItemStack inside : contents) {
                if (inside == null || inside.isEmpty()) {
                    continue;
                }
                String ik = ItemMatchUtils.toCacheKey(inside);
                if (packableKeys.contains(ik)) {
                    sameItemSlots++;
                    if (inside.getCount() < inside.getMaxStackSize()
                            && FetchInventoryHelper.matchesAnyStack(packableStacks, inside)) {
                        hasIncompleteMatch = true;
                    }
                }
            }
            if (!hasEmptySlot && !hasIncompleteMatch) {
                continue;
            }
            boolean hasSameType = sameItemSlots > 0;
            if (bestSlot < 0
                    || (hasSameType != bestHasSameType && hasSameType)
                    || (hasSameType == bestHasSameType
                            && hasIncompleteMatch != bestHasIncompleteMatch
                            && hasIncompleteMatch)
                    || (hasSameType == bestHasSameType
                            && hasIncompleteMatch == bestHasIncompleteMatch
                            && (usedSlots > bestUsedSlots
                                    || (usedSlots == bestUsedSlots && sameItemSlots > bestSameItemSlots)))) {
                bestSlot = i;
                bestHasSameType = hasSameType;
                bestHasIncompleteMatch = hasIncompleteMatch;
                bestUsedSlots = usedSlots;
                bestSameItemSlots = sameItemSlots;
            }
        }
        return bestSlot;
    }

    private List<ItemStack> collectPackableStacksInMainInv(Set<String> deferKeys) {
        if (engine.mc.player == null || engine.collectedItemKeys.isEmpty()) {
            return List.of();
        }
        Inventory inv = engine.mc.player.getInventory();
        Map<String, Integer> totals = new HashMap<>();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && !ShulkerBoxUtils.isShulkerBox(st)) {
                String k = ItemMatchUtils.toCacheKey(st);
                if (engine.collectedItemKeys.contains(k)) {
                    totals.merge(k, st.getCount(), Integer::sum);
                }
            }
        }
        if (totals.isEmpty()) {
            return List.of();
        }
        List<ItemStack> primary = new ArrayList<>();
        List<ItemStack> deferred = new ArrayList<>();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty() || ShulkerBoxUtils.isShulkerBox(st)) {
                continue;
            }
            String key = ItemMatchUtils.toCacheKey(st);
            Integer total = totals.get(key);
            if (total == null) {
                continue;
            }
            int reserved = engine.shulkerPrepReserved.getOrDefault(key, 0);
            if (total <= reserved) {
                continue;
            }
            if (deferKeys.contains(key)) {
                deferred.add(st);
            } else {
                primary.add(st);
            }
        }
        return primary.isEmpty() ? deferred : primary;
    }

    private boolean isSlotUsableEmptyShulker(ItemStack stack, Map<String, Integer> emptyCountsByKey, int pass) {
        if (stack.isEmpty()
                || ItemMatchUtils.getSlimefunId(stack) != null
                || !ShulkerBoxUtils.isEmptyShulkerBox(stack)) {
            return false;
        }
        String key = ItemMatchUtils.toCacheKey(stack);
        if (key.isEmpty()) {
            return false;
        }
        int reserved = engine.schematicShulkerReserved.getOrDefault(key, 0);
        if (pass == 0) {
            return reserved <= 0;
        }
        return emptyCountsByKey.getOrDefault(key, 0) > reserved;
    }

    private void startOnSpotShulkerCraft() {
        RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
        boolean needTable = !hasUsableCraftingTableNow();
        List<CraftStep> steps = OnSpotShulkerPlanner.buildSingleBoxSteps(
                engine.mc, CraftingRecipeIndex.collectCraftingRecipes(engine.mc), needTable);
        if (steps == null || steps.isEmpty()) {
            shulkerCraftBlockedInTask = true;
            if (tempDropActive && tempDroppedSample != null) {
                tempDropDeadlineTick = engine.mc.level.getGameTime() + 100L;
                engine.phase = Phase.PACK_TEMP_DROP_PICKUP;
                return;
            }
            engine.pauseDueToFullInventory("无法构建现场合成空潜影盒方案（" + diagnoseOnSpotShulkerUnavailable() + "）");
            return;
        }
        savedCraftSteps.clear();
        savedCraftSteps.addAll(engine.craftController.pendingCraftSteps);
        savedActiveCraftStep = engine.craftController.activeCraftStep;
        savedActiveCraftRemaining = engine.craftController.activeCraftRemaining;
        savedCraftingReturnAfterPack = engine.craftingReturnAfterPack;
        craftingShulkerOnSpot = true;
        engine.craftController.pendingCraftSteps.clear();
        engine.craftController.pendingCraftSteps.addAll(steps);
        engine.craftController.activeCraftStep = null;
        engine.craftController.activeCraftRemaining = 0;
        engine.craftingReturnAfterPack = false;
        engine.actionCooldown = 1;
        engine.phase = Phase.CRAFT_START;
        engine.updateProgress("§b[LitematicaHelper] §d现场合成空潜影盒...");
    }

    void finishOnSpotShulkerCraft() {
        RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
        craftingShulkerOnSpot = false;
        engine.craftController.pendingCraftSteps.clear();
        engine.craftController.pendingCraftSteps.addAll(savedCraftSteps);
        savedCraftSteps.clear();
        engine.craftController.activeCraftStep = savedActiveCraftStep;
        savedActiveCraftStep = null;
        engine.craftController.activeCraftRemaining = savedActiveCraftRemaining;
        savedActiveCraftRemaining = 0;
        engine.craftingReturnAfterPack = savedCraftingReturnAfterPack;
        savedCraftingReturnAfterPack = false;

        if (findUsableEmptyShulkerSlot() >= 0) {
            engine.updateProgress("§b[LitematicaHelper] §d空潜影盒已合出，继续装箱...");
            engine.phase = Phase.PACK_START;
            return;
        }
        shulkerCraftBlockedInTask = true;
        if (tempDropActive && tempDroppedSample != null) {
            tempDropDeadlineTick = engine.mc.level.getGameTime() + 100L;
            engine.phase = Phase.PACK_TEMP_DROP_PICKUP;
            return;
        }
        engine.pauseDueToFullInventory("现场合成空潜影盒失败，请放入空盒或清空背包后继续");
    }

    void consumeShulkerPrepStep(CraftStep step, int times) {
        if (step == null || times <= 0 || engine.shulkerPrepReserved.isEmpty()) {
            return;
        }
        for (ItemStack req : step.gridPattern()) {
            if (req == null || req.isEmpty()) {
                continue;
            }
            String key = ItemMatchUtils.toCacheKey(req);
            Integer cur = engine.shulkerPrepReserved.get(key);
            if (cur == null || cur <= 0) {
                continue;
            }
            int next = cur - times;
            if (next <= 0) {
                engine.shulkerPrepReserved.remove(key);
            } else {
                engine.shulkerPrepReserved.put(key, next);
            }
        }
    }

    void updateSchematicShulkerReservationOnCraft(
            CraftStep step, ItemStack outputStack, String outKey, int stepsDone, int craftedNow) {
        if (step != null && stepsDone > 0 && !engine.schematicShulkerReserved.isEmpty()) {
            for (ItemStack req : step.gridPattern()) {
                if (req == null || req.isEmpty() || !ShulkerBoxUtils.isShulkerBox(req)) {
                    continue;
                }
                String reqKey = ItemMatchUtils.toCacheKey(req);
                Integer cur = engine.schematicShulkerReserved.get(reqKey);
                if (cur == null || cur <= 0) {
                    continue;
                }
                int next = cur - stepsDone;
                if (next <= 0) {
                    engine.schematicShulkerReserved.remove(reqKey);
                } else {
                    engine.schematicShulkerReserved.put(reqKey, next);
                }
            }
        }
        if (craftedNow > 0 && ShulkerBoxUtils.isShulkerBox(outputStack) && !outKey.isEmpty()) {
            engine.schematicShulkerReserved.merge(outKey, craftedNow, Integer::sum);
        }
    }

    void beginTempDropForShulkerCraft(boolean forPrepExtract) {
        RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
        boolean needTable = !hasUsableCraftingTableNow();
        int dropSlot = ShulkerBoxUtils.findTempDropSlotForCraft(engine.mc, engine.collectedItemKeys, needTable);
        if (dropSlot < 0) {
            engine.pauseDueToFullInventory("背包已满且没有可临时丢弃腾位的物品");
            return;
        }
        ItemStack stack = engine.mc.player.getInventory().getItem(dropSlot);
        tempDropActive = true;
        tempDropThrown = false;
        tempDropForPrepExtract = forPrepExtract;
        tempDropTargetSlot = dropSlot;
        tempDroppedSample = stack.copyWithCount(1);
        tempDroppedCountBefore = FetchInventoryHelper.countMatchingInMainInv(engine.mc, tempDroppedSample);
        tempDroppedThrowTick = -1L;
        tempDropDeadlineTick = engine.mc.level.getGameTime() + 25L;
        // 先朝脚下低头并等 1 tick，确保服务端收到朝下视角后再丢出物品使其正好落在脚底
        engine.mc.player.setXRot(85.0F);
        engine.phase = Phase.PACK_TEMP_DROP_FREE;
        engine.updateProgress(forPrepExtract
                ? "§b[LitematicaHelper] §d暂丢 1 格物品以从潜影盒提取合盒材料..."
                : "§b[LitematicaHelper] §d暂丢 1 格物品以合成空潜影盒...");
    }

    void tickPackTempDropFree() {
        if (engine.mc.player.containerMenu != engine.mc.player.inventoryMenu) {
            RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
            return;
        }
        long now = engine.mc.level.getGameTime();
        if (!tempDropThrown) {
            engine.mc.player.setXRot(85.0F);
            int dropSlot = tempDropTargetSlot;
            if (dropSlot < 0 || dropSlot >= 36 || engine.mc.player.getInventory().getItem(dropSlot).isEmpty()) {
                dropSlot = ShulkerBoxUtils.findTempDropSlotForCraft(
                        engine.mc, engine.collectedItemKeys, !hasUsableCraftingTableNow());
            }
            if (dropSlot < 0) {
                clearTempDropState();
                engine.pauseDueToFullInventory("背包已满且没有可用的空潜影盒");
                return;
            }
            int menuSlot = dropSlot < 9 ? (36 + dropSlot) : dropSlot;
            engine.mc.gameMode.handleContainerInput(
                    engine.mc.player.inventoryMenu.containerId,
                    menuSlot,
                    1,
                    ContainerInput.THROW,
                    engine.mc.player);
            tempDropThrown = true;
            tempDroppedThrowTick = now;
            tempDropDeadlineTick = now + 20L;
            return;
        }
        if (FetchInventoryHelper.countEmptyMainSlots(engine.mc) > 0) {
            if (tempDropForPrepExtract) {
                tempDropForPrepExtract = false;
                engine.phase = Phase.PACK_START;
            } else {
                startOnSpotShulkerCraft();
            }
            return;
        }
        if (now >= tempDropDeadlineTick) {
            clearTempDropState();
            engine.pauseDueToFullInventory("暂丢物品腾出空位超时");
        }
    }

    void tickPackTempDropPickup() {
        if (engine.mc.player.containerMenu != engine.mc.player.inventoryMenu) {
            RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
            return;
        }
        long now = engine.mc.level.getGameTime();
        ItemEntity drop = tempDroppedSample == null
                ? null
                : BaritoneContainerHelper.findDroppedMatchingItem(
                        engine.mc.level, engine.mc.player.blockPosition(), 4.5D, tempDroppedSample);
        int curCount = tempDroppedSample == null
                ? 0
                : FetchInventoryHelper.countMatchingInMainInv(engine.mc, tempDroppedSample);
        boolean minDelayPassed = tempDroppedThrowTick < 0L || now - tempDroppedThrowTick >= 42L;
        if ((drop == null && (curCount >= tempDroppedCountBefore || minDelayPassed)) || now >= tempDropDeadlineTick) {
            engine.cancelBaritone();
            clearTempDropState();
            if (shulkerCraftBlockedInTask) {
                engine.pauseDueToFullInventory("现场合成空潜影盒失败，请放入空盒或清空背包后继续");
                return;
            }
            proceedToDumpOrResume();
            return;
        }
        if (drop != null && minDelayPassed && BaritoneContainerHelper.isBaritoneAvailable()) {
            engine.setBaritoneGoal(new GoalNear(drop.position(), 0.95D));
        }
    }
}
