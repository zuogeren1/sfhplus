package me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.Phase;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.RemoteContainerOps;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import me.zuogeren.slimefunhelperplus.util.craft.AutoCrafter;
import me.zuogeren.slimefunhelperplus.util.craft.CraftRecipeDef;
import me.zuogeren.slimefunhelperplus.util.craft.CraftStep;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

/**
 * 投影自动收集子控制器：负责工作台 / 2×2 自动递归合成，以及缺料时从随身非空潜影盒提取合成原料。
 */
final class WarehouseCraftController {
    private final MaterialFetchEngine engine;

    final List<CraftStep> pendingCraftSteps = new ArrayList<>();
    @Nullable
    CraftStep activeCraftStep;
    int activeCraftRemaining;
    private int activeCraftBeforeCount;
    @Nullable
    private BlockPos placedCraftTablePos;
    @Nullable
    private BlockPos openingCraftTablePos;
    final Set<BlockPos> badCraftTablePositions = new HashSet<>();

    // 从随身非空潜影盒取出合成原料
    @Nullable
    private String extractTargetKey;
    private int extractTargetSlot = -1;
    private int extractNeededCount;
    private boolean extractUsingQuickShulker;
    @Nullable
    private BlockPos extractShulkerPos;
    private int extractMovedCount;
    private boolean extractBlockedByFull;
    private boolean extractSawRemainingInBox;
    boolean extractReturnToPack;
    private int craftPackRetriesForStep;
    private int extractZeroMoveRetriesForStep;
    private boolean returnedHomeForCraftTable;
    boolean returnHomeForCraftTable;
    final Set<String> exhaustedExtractSlots = new HashSet<>();
    final Set<String> exhaustedPrepExtractSlots = new HashSet<>();

    WarehouseCraftController(MaterialFetchEngine engine) {
        this.engine = engine;
    }

    static String extractExhaustKey(int invSlot, @Nullable String targetKey) {
        return invSlot + ":" + (targetKey == null ? "" : targetKey);
    }

    boolean hasPendingOrActiveCraft() {
        return !pendingCraftSteps.isEmpty() || activeCraftStep != null;
    }

    boolean hasUsableCraftingTableNow() {
        return AutoCrafter.hasUsableCraftingTable(engine.mc, badCraftTablePositions);
    }

    void clearExhaustedExtractSlots() {
        exhaustedExtractSlots.clear();
        exhaustedPrepExtractSlots.clear();
    }

    void resetForNewFetch(List<CraftStep> nextSteps) {
        clearAll();
        pendingCraftSteps.addAll(nextSteps);
    }

    void resetForResume() {
        extractReturnToPack = false;
        craftPackRetriesForStep = 0;
        extractZeroMoveRetriesForStep = 0;
        returnedHomeForCraftTable = false;
        returnHomeForCraftTable = false;
        exhaustedExtractSlots.clear();
        exhaustedPrepExtractSlots.clear();
        badCraftTablePositions.clear();
    }

    void clearAll() {
        pendingCraftSteps.clear();
        activeCraftStep = null;
        activeCraftRemaining = 0;
        activeCraftBeforeCount = 0;
        placedCraftTablePos = null;
        openingCraftTablePos = null;
        badCraftTablePositions.clear();
        extractTargetKey = null;
        extractTargetSlot = -1;
        extractNeededCount = 0;
        extractUsingQuickShulker = false;
        extractShulkerPos = null;
        extractMovedCount = 0;
        extractBlockedByFull = false;
        extractSawRemainingInBox = false;
        extractReturnToPack = false;
        craftPackRetriesForStep = 0;
        extractZeroMoveRetriesForStep = 0;
        returnedHomeForCraftTable = false;
        returnHomeForCraftTable = false;
        exhaustedExtractSlots.clear();
        exhaustedPrepExtractSlots.clear();
    }

    void tickCraftStart() {
        if (activeCraftStep == null) {
            if (pendingCraftSteps.isEmpty()) {
                if (engine.packController.craftingShulkerOnSpot) {
                    engine.packController.finishOnSpotShulkerCraft();
                    return;
                }
                RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
                engine.finishFetchingOrFinalDump(true);
                return;
            }
            activeCraftStep = pendingCraftSteps.removeFirst();
            activeCraftRemaining = Math.max(0, activeCraftStep.craftTimes());
            craftPackRetriesForStep = 0;
            extractZeroMoveRetriesForStep = 0;
            exhaustedExtractSlots.clear();
        }
        if (activeCraftRemaining <= 0) {
            activeCraftStep = null;
            return;
        }
        if (activeCraftStep.recipe().fits2x2()) {
            if (engine.mc.player.containerMenu != engine.mc.player.inventoryMenu) {
                RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
                engine.actionCooldown = 1;
                return;
            }
            engine.phase = Phase.CRAFT_FILL_STEP;
            return;
        }
        // 需要 3×3 工作台：先找附近工作台，其次主背包，其次随身潜影盒、多余木板自合、返回起点查找，最后暂停保留步骤
        BlockPos table = AutoCrafter.findNearbyCraftingTable(engine.mc, badCraftTablePositions);
        if (table == null) {
            int tableSlot = AutoCrafter.findCraftingTableInInventory(engine.mc);
            if (tableSlot < 0) {
                if (engine.packController.craftingShulkerOnSpot) {
                    engine.packController.shulkerCraftBlockedInTask = true;
                    engine.packController.finishOnSpotShulkerCraft();
                    return;
                }
                String tableKey = ItemMatchUtils.toCacheKey(new ItemStack(Items.CRAFTING_TABLE));
                int tableShulkerSlot = findCarriedShulkerSlotWithKey(tableKey);
                if (tableShulkerSlot >= 0) {
                    if (FetchInventoryHelper.countEmptyMainSlots(engine.mc) == 0) {
                        if (engine.module.fetchAutoPackEmptyShulker.get()
                                && engine.hasPackableCollectedItemsInInv()
                                && craftPackRetriesForStep < 4) {
                            craftPackRetriesForStep++;
                            engine.craftingReturnAfterPack = true;
                            engine.phase = Phase.PACK_START;
                            engine.updateProgress("§b[LitematicaHelper] §d提取工作台无空位，准备装箱腾位...");
                            return;
                        }
                        engine.pauseDueToFullInventory("从潜影盒提取工作台时背包已满且无法装箱腾位");
                        return;
                    }
                    startExtractFromCarriedShulker(tableKey, tableShulkerSlot, 1);
                    engine.updateProgress("§b[LitematicaHelper] §d从随身潜影盒提取工作台...");
                    return;
                }
                CraftStep spareTableStep = tryBuildSpareCraftingTableStep();
                if (spareTableStep != null) {
                    int perOut = Math.max(1, activeCraftStep.recipe().output().getCount());
                    pendingCraftSteps.addFirst(new CraftStep(
                            activeCraftStep.recipe(),
                            activeCraftStep.gridPattern(),
                            activeCraftRemaining,
                            activeCraftRemaining * perOut));
                    activeCraftStep = spareTableStep;
                    activeCraftRemaining = 1;
                    engine.phase = Phase.CRAFT_START;
                    engine.updateProgress("§b[LitematicaHelper] §d利用富余木板先合成工作台...");
                    return;
                }
                if (!returnedHomeForCraftTable
                        && engine.lockedAnchorPos != null
                        && engine.mc.player.position().distanceToSqr(engine.lockedAnchorPos) > 25.0D) {
                    returnedHomeForCraftTable = true;
                    returnHomeForCraftTable = true;
                    engine.beginReturnHome();
                    return;
                }
                engine.pauseDueToFullInventory("附近与背包均无工作台，无法执行 3×3 合成，请放置或携带工作台后继续");
                return;
            }
            BlockHitResult hit = AutoCrafter.findTablePlacement(engine.mc, badCraftTablePositions);
            if (hit == null) {
                if (engine.packController.craftingShulkerOnSpot) {
                    engine.packController.shulkerCraftBlockedInTask = true;
                    engine.packController.finishOnSpotShulkerCraft();
                    return;
                }
                engine.pauseDueToFullInventory("附近找不到可放置工作台的空间，请换个宽敞位置后继续");
                return;
            }
            BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
            if (!AutoCrafter.placeCraftingTable(engine.mc, tableSlot, hit)) {
                badCraftTablePositions.add(placePos);
                engine.actionCooldown = 2;
                return;
            }
            placedCraftTablePos = placePos;
            engine.actionCooldown = 3;
            return;
        }
        if (engine.mc.player.containerMenu != engine.mc.player.inventoryMenu) {
            RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
            engine.actionCooldown = 1;
            return;
        }
        engine.sawOpenPacket = false;
        engine.sawContentPacket = false;
        openingCraftTablePos = table;
        engine.waitTicksLeft = engine.module.fetchResponseTimeoutTicks.get();
        engine.phase = Phase.CRAFT_OPEN_TABLE_WAIT;
        AutoCrafter.openCraftingTable(engine.mc, table);
    }

    void tickCraftOpenTableWait() {
        AbstractContainerMenu menu = engine.mc.player.containerMenu;
        if (engine.sawContentPacket && menu != null && menu != engine.mc.player.inventoryMenu) {
            openingCraftTablePos = null;
            engine.phase = Phase.CRAFT_FILL_STEP;
            return;
        }
        if (--engine.waitTicksLeft <= 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
            if (openingCraftTablePos != null) {
                badCraftTablePositions.add(openingCraftTablePos);
                openingCraftTablePos = null;
            }
            if (placedCraftTablePos != null) {
                badCraftTablePositions.add(placedCraftTablePos);
                placedCraftTablePos = null;
            }
            if (engine.packController.craftingShulkerOnSpot) {
                engine.packController.shulkerCraftBlockedInTask = true;
                engine.packController.finishOnSpotShulkerCraft();
                return;
            }
            if (badCraftTablePositions.size() < 6) {
                engine.phase = Phase.CRAFT_START;
                return;
            }
            engine.pauseDueToFullInventory("打开工作台多次超时，已保留剩余 3×3 合成步骤，请靠近工作台后继续");
        }
    }

    void tickCraftFillStep() {
        if (activeCraftStep == null || activeCraftRemaining <= 0) {
            activeCraftStep = null;
            engine.phase = Phase.CRAFT_START;
            return;
        }
        AbstractContainerMenu menu = activeCraftStep.recipe().fits2x2()
                ? engine.mc.player.inventoryMenu
                : engine.mc.player.containerMenu;
        if (!activeCraftStep.recipe().fits2x2() && (menu == null || menu == engine.mc.player.inventoryMenu)) {
            engine.phase = Phase.CRAFT_START;
            return;
        }
        int gridSize = activeCraftStep.recipe().fits2x2() ? 4 : 9;
        ItemStack outSample = activeCraftStep.recipe().output();
        int outPerCraft = Math.max(1, outSample.getCount());
        int craftable = AutoCrafter.maxCraftableBatches(menu, activeCraftStep, activeCraftRemaining);
        if (craftable <= 0) {
            if (engine.packController.craftingShulkerOnSpot) {
                AutoCrafter.clearCraftingGrid(engine.mc, menu, gridSize);
                engine.packController.shulkerCraftBlockedInTask = true;
                engine.packController.finishOnSpotShulkerCraft();
                return;
            }
            // 若随身潜影盒里有缺少的合成原料，先开盒提取再回来继续合成；无空位时先装箱腾位（缺盒则现场多合 1 盒）
            ItemStack missingSample = findFirstMissingIngredientSample(menu, activeCraftStep);
            String missingKey = missingSample == null ? null : ItemMatchUtils.toCacheKey(missingSample);
            int shulkerSlot = (missingKey == null || extractZeroMoveRetriesForStep >= 4)
                    ? -1
                    : findCarriedShulkerSlotWithKey(missingKey);
            if (shulkerSlot >= 0) {
                AutoCrafter.clearCraftingGrid(engine.mc, menu, gridSize);
                if (!activeCraftStep.recipe().fits2x2()) {
                    RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
                }
                if (FetchInventoryHelper.countEmptyMainSlots(engine.mc) == 0
                        && !FetchInventoryHelper.canMergeIntoMainInv(engine.mc, missingSample)) {
                    if (engine.module.fetchAutoPackEmptyShulker.get()
                            && engine.hasPackableCollectedItemsInInv()
                            && craftPackRetriesForStep < 4) {
                        craftPackRetriesForStep++;
                        engine.craftingReturnAfterPack = true;
                        engine.phase = Phase.PACK_START;
                        engine.updateProgress("§b[LitematicaHelper] §d提取合成原料无空位，准备装箱腾位...");
                        return;
                    }
                    engine.pauseDueToFullInventory("提取合成原料时背包已满且无法装箱腾位");
                    return;
                }
                int neededCount = computeMissingIngredientCount(menu, activeCraftStep, activeCraftRemaining, missingSample);
                startExtractFromCarriedShulker(missingKey, shulkerSlot, neededCount);
                return;
            }
            String itemLabel = missingSample != null ? ItemMatchUtils.displayLabel(missingSample) : "原料";
            String outLabel = ItemMatchUtils.displayLabel(activeCraftStep.recipe().output());
            Debug.chat("§e[LitematicaHelper] 跳过合成 §f"
                    + outLabel
                    + "§e（缺少 "
                    + itemLabel
                    + "，剩余 "
                    + activeCraftRemaining
                    + " 次）");
            AutoCrafter.clearCraftingGrid(engine.mc, menu, gridSize);
            activeCraftStep = null;
            engine.phase = Phase.CRAFT_START;
            return;
        }
        int batch = AutoCrafter.maxBatchesFittingOutputSpace(menu, activeCraftStep, craftable);
        if (batch <= 0) {
            AutoCrafter.clearCraftingGrid(engine.mc, menu, gridSize);
            if (!activeCraftStep.recipe().fits2x2()) {
                RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
            }
            if (engine.packController.craftingShulkerOnSpot) {
                engine.packController.shulkerCraftBlockedInTask = true;
                engine.packController.finishOnSpotShulkerCraft();
                return;
            }
            if (engine.module.fetchAutoPackEmptyShulker.get() && engine.hasPackableCollectedItemsInInv()) {
                engine.craftingReturnAfterPack = true;
                engine.phase = Phase.PACK_START;
                return;
            }
            engine.pauseDueToFullInventory("合成产物时背包已满且无法装箱");
            return;
        }
        activeCraftBeforeCount = AutoCrafter.countMatchingInPlayerSlots(menu, outSample);
        AutoCrafter.fillCraftingGrid(engine.mc, menu, activeCraftStep, batch);
        engine.waitTicksLeft = 1;
        engine.deadlineTick = engine.mc.level.getGameTime() + Math.max(25L, engine.module.fetchResponseTimeoutTicks.get());
        engine.phase = Phase.CRAFT_WAIT_OUTPUT;
        engine.updateProgress("§b[LitematicaHelper] §a合成 §f"
                + ItemMatchUtils.displayLabel(outSample)
                + " §7(本轮 " + (batch * outPerCraft) + " 个)");
    }

    void tickCraftWaitOutput() {
        if (activeCraftStep == null) {
            engine.phase = Phase.CRAFT_START;
            return;
        }
        AbstractContainerMenu menu = activeCraftStep.recipe().fits2x2()
                ? engine.mc.player.inventoryMenu
                : engine.mc.player.containerMenu;
        if (!activeCraftStep.recipe().fits2x2() && (menu == null || menu == engine.mc.player.inventoryMenu)) {
            engine.phase = Phase.CRAFT_START;
            return;
        }
        if (engine.waitTicksLeft > 0) {
            engine.waitTicksLeft--;
            return;
        }
        int gridSize = activeCraftStep.recipe().fits2x2() ? 4 : 9;
        ItemStack result = menu.getSlot(0).getItem();
        if (!result.isEmpty()) {
            String outKey = ItemMatchUtils.toCacheKey(result);
            ItemStack outItemSample = result.copyWithCount(1);
            int perCraft = Math.max(1, activeCraftStep.recipe().output().getCount());
            engine.mc.gameMode.handleContainerInput(
                    menu.containerId, 0, 0, ContainerInput.QUICK_MOVE, engine.mc.player);
            boolean slotCleared = menu.getSlot(0).getItem().isEmpty();
            // 按实际入包增量结算进度，避免产物格变空但未真正入包时虚扣
            int afterCount = AutoCrafter.countMatchingInPlayerSlots(menu, activeCraftStep.recipe().output());
            int gained = Math.max(0, afterCount - activeCraftBeforeCount);
            int stepsDone = gained / perCraft;
            if (stepsDone > 0) {
                if (engine.packController.craftingShulkerOnSpot) {
                    engine.packController.consumeShulkerPrepStep(activeCraftStep, stepsDone);
                } else {
                    int craftedNow = stepsDone * perCraft;
                    engine.totalCraftedItems += craftedNow;
                    engine.collectedItemKeys.add(outKey);
                    engine.packController.updateSchematicShulkerReservationOnCraft(
                            activeCraftStep, outItemSample, outKey, stepsDone, craftedNow);
                    craftPackRetriesForStep = 0;
                    extractZeroMoveRetriesForStep = 0;
                }
                activeCraftRemaining = Math.max(0, activeCraftRemaining - stepsDone);
            }
            if (!slotCleared) {
                AutoCrafter.clearCraftingGrid(engine.mc, menu, gridSize);
            }
            engine.actionCooldown = Math.max(2, engine.module.fetchClickDelayTicks.get());
            if (activeCraftRemaining <= 0) {
                activeCraftStep = null;
                engine.phase = Phase.CRAFT_START;
            } else {
                engine.phase = Phase.CRAFT_FILL_STEP;
            }
            return;
        }
        if (engine.mc.level.getGameTime() < engine.deadlineTick) {
            return;
        }
        AutoCrafter.clearCraftingGrid(engine.mc, menu, gridSize);
        if (engine.packController.craftingShulkerOnSpot) {
            engine.packController.shulkerCraftBlockedInTask = true;
            engine.packController.finishOnSpotShulkerCraft();
            return;
        }
        Debug.chat("§e[LitematicaHelper] 跳过合成 §f"
                + ItemMatchUtils.displayLabel(activeCraftStep.recipe().output())
                + "§e（产物格同步超时，剩余 "
                + activeCraftRemaining
                + " 次）");
        activeCraftStep = null;
        engine.phase = Phase.CRAFT_START;
    }

    @Nullable
    private ItemStack findFirstMissingIngredientSample(AbstractContainerMenu menu, CraftStep step) {
        List<ItemStack> pattern = step.gridPattern();
        for (int i = 0; i < pattern.size(); i++) {
            ItemStack req = pattern.get(i);
            if (req == null || req.isEmpty()) {
                continue;
            }
            int occ = 0;
            for (ItemStack other : pattern) {
                if (other != null && !other.isEmpty() && ItemMatchUtils.sameItem(other, req)) {
                    occ++;
                }
            }
            if (AutoCrafter.countMatchingInPlayerSlots(menu, req) < occ) {
                return req;
            }
        }
        return null;
    }

    private int computeMissingIngredientCount(
            AbstractContainerMenu menu, CraftStep step, int remainingCrafts, ItemStack sample) {
        int occPerCraft = 0;
        for (ItemStack req : step.gridPattern()) {
            if (req != null && !req.isEmpty() && ItemMatchUtils.sameItem(req, sample)) {
                occPerCraft++;
            }
        }
        int totalNeed = occPerCraft * Math.max(1, remainingCrafts);
        int have = AutoCrafter.countMatchingInPlayerSlots(menu, sample);
        return Math.max(1, totalNeed - have);
    }

    private int findCarriedShulkerSlotWithKey(String targetKey) {
        if (engine.mc.player == null || targetKey == null || targetKey.isEmpty()) {
            return -1;
        }
        Inventory inv = engine.mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            if (exhaustedExtractSlots.contains(extractExhaustKey(i, targetKey))) {
                continue;
            }
            ItemStack st = inv.getItem(i);
            if (!ShulkerBoxUtils.isNonEmptyShulkerBox(st)) {
                continue;
            }
            for (ItemStack inside : ShulkerBoxUtils.readShulkerContents(st)) {
                if (inside != null && !inside.isEmpty() && targetKey.equals(ItemMatchUtils.toCacheKey(inside))) {
                    return i;
                }
            }
        }
        return -1;
    }

    void startExtractFromCarriedShulker(String targetKey, int invSlot, int neededCount) {
        extractTargetKey = targetKey;
        extractTargetSlot = invSlot;
        extractNeededCount = Math.max(1, neededCount);
        extractMovedCount = 0;
        extractBlockedByFull = false;
        extractSawRemainingInBox = false;
        if (ShulkerBoxSessionHelper.tryOpenViaQuickShulker(
                engine,
                invSlot,
                Phase.EXTRACT_QS_WAIT_OPEN,
                "§b[LitematicaHelper] §d快捷开盒提取合成原料...")) {
            extractUsingQuickShulker = true;
            return;
        }
        extractUsingQuickShulker = false;
        BlockHitResult hit = ShulkerBoxUtils.findPlacementTarget(engine.mc, engine.badPlacePositions);
        if (hit == null) {
            markExtractSlotExhausted(invSlot, targetKey);
            finishExtractCycle();
            return;
        }
        BlockPos placePos = ShulkerBoxSessionHelper.tryPlaceBoxFromSlot(
                engine, invSlot, hit, false, Phase.EXTRACT_PLACE_WAIT, null);
        if (placePos == null) {
            markExtractSlotExhausted(invSlot, targetKey);
            finishExtractCycle();
            return;
        }
        extractShulkerPos = placePos;
    }

    void tickExtractQsWaitOpen() {
        if (ContainerApproachOps.isOpenReady(engine)) {
            engine.phase = Phase.EXTRACT_MOVE_ITEMS;
            return;
        }
        if (--engine.waitTicksLeft <= 0) {
            engine.quickShulker.recoverIfOpenFailed(engine.mc);
            extractUsingQuickShulker = false;
            // 快捷开盒未响应时与装箱一致，自动回退放地开盒模式
            int invSlot = extractTargetSlot;
            if (invSlot >= 0 && invSlot < 36
                    && ShulkerBoxUtils.isNonEmptyShulkerBox(engine.mc.player.getInventory().getItem(invSlot))) {
                BlockHitResult hit = ShulkerBoxUtils.findPlacementTarget(engine.mc, engine.badPlacePositions);
                if (hit != null) {
                    BlockPos placePos = ShulkerBoxSessionHelper.tryPlaceBoxFromSlot(
                            engine, invSlot, hit, false, Phase.EXTRACT_PLACE_WAIT, null);
                    if (placePos != null) {
                        extractShulkerPos = placePos;
                        return;
                    }
                }
            }
            markExtractSlotExhausted(extractTargetSlot, extractTargetKey);
            if (!extractReturnToPack) {
                extractZeroMoveRetriesForStep++;
            }
            finishExtractCycle();
        }
    }

    void tickExtractPlaceWait() {
        ShulkerBoxSessionHelper.tickPlaceWait(
                engine,
                extractShulkerPos,
                Phase.EXTRACT_OPEN_WAIT,
                this::finishExtractCycle,
                () -> {
                    extractShulkerPos = null;
                    if (!extractReturnToPack) {
                        extractZeroMoveRetriesForStep++;
                    }
                    finishExtractCycle();
                });
    }

    void tickExtractOpenWait() {
        ShulkerBoxSessionHelper.tickOpenWait(
                engine,
                extractShulkerPos,
                () -> engine.phase = Phase.EXTRACT_MOVE_ITEMS,
                () -> {
                    if (!extractReturnToPack) {
                        extractZeroMoveRetriesForStep++;
                    }
                    ShulkerBoxSessionHelper.beginBreakShulker(engine, Phase.EXTRACT_BREAK_SHULKER, null);
                });
    }

    void tickExtractMoveItems() {
        AbstractContainerMenu menu = engine.mc.player.containerMenu;
        if (menu == null || menu == engine.mc.player.inventoryMenu || extractTargetKey == null) {
            engine.packClosePendingTicks = 0;
            engine.phase = Phase.EXTRACT_CLOSE_WAIT;
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        for (int slotIdx = 0; slotIdx < topSize && slotIdx < menu.slots.size(); slotIdx++) {
            ItemStack st = menu.getSlot(slotIdx).getItem();
            if (st.isEmpty() || !extractTargetKey.equals(ItemMatchUtils.toCacheKey(st))) {
                continue;
            }
            if (!FetchInventoryHelper.playerMenuCanAccept(menu, topSize, st)) {
                extractBlockedByFull = true;
                extractSawRemainingInBox = true;
                break;
            }
            int remainingNeed = extractNeededCount - extractMovedCount;
            if (remainingNeed <= 0) {
                extractSawRemainingInBox = true;
                break;
            }
            int moved = engine.withdrawHandler.transferUpToAmount(
                    menu, topSize, slotIdx, st, remainingNeed, extractTargetKey);
            if (moved <= 0) {
                extractBlockedByFull = true;
                extractSawRemainingInBox = true;
                break;
            }
            extractMovedCount += moved;
            if (extractMovedCount >= extractNeededCount) {
                if (FetchInventoryHelper.containerStillHasKey(menu, topSize, extractTargetKey)) {
                    extractSawRemainingInBox = true;
                }
                engine.packClosePendingTicks = 1;
                engine.phase = Phase.EXTRACT_CLOSE_WAIT;
                return;
            }
            engine.actionCooldown = engine.module.fetchClickDelayTicks.get();
            return;
        }
        engine.packClosePendingTicks = 1;
        engine.phase = Phase.EXTRACT_CLOSE_WAIT;
    }

    void tickExtractCloseWait() {
        if (engine.packClosePendingTicks > 0) {
            engine.packClosePendingTicks--;
            return;
        }
        ShulkerBoxSessionHelper.snapshotBeforeQsClose(engine, extractUsingQuickShulker, extractTargetSlot);
        RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
        if (extractMovedCount > 0) {
            engine.packController.exhaustedPartialPackSlots.clear();
        }
        if (extractUsingQuickShulker) {
            if (extractTargetSlot >= 0
                    && (!extractSawRemainingInBox || (extractMovedCount == 0 && !extractBlockedByFull))) {
                markExtractSlotExhausted(extractTargetSlot, extractTargetKey);
            }
            if (!extractReturnToPack) {
                if (extractMovedCount > 0) {
                    extractZeroMoveRetriesForStep = 0;
                } else if (!extractBlockedByFull) {
                    extractZeroMoveRetriesForStep++;
                }
            }
            extractUsingQuickShulker = false;
            if (extractMovedCount > 0) {
                ShulkerBoxSessionHelper.beginQsPostCloseSync(engine, 10, Phase.EXTRACT_QS_POST_CLOSE_SYNC);
                return;
            }
            engine.qsCloseBeforeContents = null;
            finishExtractCycle();
            return;
        }
        // 放地提取挖回后潜影盒可能落入任意空槽，故不按槽位号拉黑，通过零进展重试上限防止死循环
        if (!extractReturnToPack) {
            if (extractMovedCount > 0) {
                extractZeroMoveRetriesForStep = 0;
            } else if (!extractBlockedByFull) {
                extractZeroMoveRetriesForStep++;
            }
        }
        if (extractShulkerPos != null && ShulkerBoxUtils.isShulkerBlockAt(engine.mc, extractShulkerPos)) {
            ShulkerBoxSessionHelper.beginBreakShulker(engine, Phase.EXTRACT_BREAK_SHULKER, null);
            return;
        }
        extractShulkerPos = null;
        finishExtractCycle();
    }

    void tickExtractQsPostCloseSync() {
        if (ShulkerBoxSessionHelper.tickQsPostCloseSync(engine, extractTargetSlot)) {
            finishExtractCycle();
        }
    }

    /** 检查主背包内扣除剩余合成步骤所需后的富余木板是否足够在 2×2 中先合成 1 个工作台。 */
    @Nullable
    private CraftStep tryBuildSpareCraftingTableStep() {
        if (engine.mc.player == null) {
            return null;
        }
        Map<String, Integer> neededPlanks = new HashMap<>();
        addRemainingStepPlankNeeds(activeCraftStep, activeCraftRemaining, neededPlanks);
        for (CraftStep step : pendingCraftSteps) {
            addRemainingStepPlankNeeds(step, step.craftTimes(), neededPlanks);
        }
        Map<String, Integer> invPlanks = new LinkedHashMap<>();
        Map<String, ItemStack> samples = new LinkedHashMap<>();
        Inventory inv = engine.mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!ItemMatchUtils.isPlainVanillaItem(st) || !st.is(ItemTags.PLANKS)) {
                continue;
            }
            String k = ItemMatchUtils.toCacheKey(st);
            if (!k.isEmpty()) {
                invPlanks.merge(k, st.getCount(), Integer::sum);
                samples.putIfAbsent(k, st.copyWithCount(1));
            }
        }
        List<ItemStack> chosen = new ArrayList<>(4);
        for (Map.Entry<String, Integer> e : invPlanks.entrySet()) {
            int spare = e.getValue() - neededPlanks.getOrDefault(e.getKey(), 0);
            if (spare <= 0) {
                continue;
            }
            ItemStack sample = samples.get(e.getKey());
            int take = Math.min(spare, 4 - chosen.size());
            for (int t = 0; t < take; t++) {
                chosen.add(sample);
            }
            if (chosen.size() >= 4) {
                break;
            }
        }
        if (chosen.size() < 4) {
            return null;
        }
        ItemStack table = new ItemStack(Items.CRAFTING_TABLE);
        List<List<ItemStack>> slots = new ArrayList<>(4);
        for (ItemStack p : chosen) {
            slots.add(List.of(p));
        }
        CraftRecipeDef tableDef = new CraftRecipeDef(table, ItemMatchUtils.toCacheKey(table), true, slots);
        return new CraftStep(tableDef, List.copyOf(chosen), 1, 1);
    }

    private static void addRemainingStepPlankNeeds(
            @Nullable CraftStep step, int times, Map<String, Integer> acc) {
        if (step == null || times <= 0) {
            return;
        }
        for (ItemStack req : step.gridPattern()) {
            if (req != null && !req.isEmpty() && req.is(ItemTags.PLANKS)) {
                String k = ItemMatchUtils.toCacheKey(req);
                if (!k.isEmpty()) {
                    acc.merge(k, times, Integer::sum);
                }
            }
        }
    }

    void tickExtractBreakShulker() {
        ShulkerBoxSessionHelper.tickBreakShulker(
                engine,
                extractShulkerPos,
                Phase.EXTRACT_PICKUP_SHULKER,
                null,
                () -> {
                    extractShulkerPos = null;
                    finishExtractCycle();
                },
                () -> {
                    extractShulkerPos = null;
                    finishExtractCycle();
                });
    }

    void tickExtractPickupShulker() {
        ShulkerBoxSessionHelper.tickPickupShulker(engine, extractShulkerPos, () -> {
            extractShulkerPos = null;
            finishExtractCycle();
        });
    }

    private void markExtractSlotExhausted(int invSlot, @Nullable String targetKey) {
        if (invSlot < 0) {
            return;
        }
        // 按「槽位 + 物品键」标记已取空，避免取空盒内某一种原料后把同一盒子里其余原料也一并跳过
        String exhaustKey = extractExhaustKey(invSlot, targetKey);
        if (extractReturnToPack) {
            exhaustedPrepExtractSlots.add(exhaustKey);
        } else {
            exhaustedExtractSlots.add(exhaustKey);
        }
    }

    private void finishExtractCycle() {
        if (extractReturnToPack) {
            extractReturnToPack = false;
            extractBlockedByFull = false;
            extractSawRemainingInBox = false;
            engine.phase = Phase.PACK_START;
            return;
        }
        boolean needPack = extractBlockedByFull
                && extractMovedCount == 0
                && engine.module.fetchAutoPackEmptyShulker.get()
                && engine.hasPackableCollectedItemsInInv()
                && craftPackRetriesForStep < 4;
        extractBlockedByFull = false;
        extractSawRemainingInBox = false;
        if (needPack) {
            craftPackRetriesForStep++;
            engine.craftingReturnAfterPack = true;
            engine.phase = Phase.PACK_START;
            engine.updateProgress("§b[LitematicaHelper] §d提取合成原料无空位，准备装箱腾位...");
            return;
        }
        engine.phase = Phase.CRAFT_START;
    }
}
