package me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import me.matl114.hacks.modules.inv.ChestHistory;
import me.matl114.hacks.utils.ClientUtils;
import me.matl114.hacks.utils.move.goal.GoalBlockPos;
import me.matl114.hacks.utils.move.goal.GoalNear;
import me.matl114.utils.Debug;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchInventoryIndex.WarehouseEmptyShulker;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.QuickShulkerMode;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.ActiveGoal;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.FetchGoalRequest;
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
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

/**
 * 投影自动收集子控制器：负责潜影盒自动装箱、优先续装未满收集盒、按需仓库取盒、缺盒现场合成与满包暂丢腾位。
 */
final class ShulkerPackController {
    private record CarriedPrepMatch(int invSlot, String key, ItemStack sample, int neededCount) {}

    private final MaterialFetchEngine engine;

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
    private int shulkerPrepFindRetries;
    private final List<CraftStep> savedCraftSteps = new ArrayList<>();
    @Nullable
    private CraftStep savedActiveCraftStep;
    private int savedActiveCraftRemaining;
    private boolean savedCraftingReturnAfterPack;
    private boolean tempDropActive;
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
            // 若尚未预备专用合盒原料，优先去仓库寻找已有空潜影盒，避免无谓消耗背包里的箱子/木料/潜影壳
            if (engine.shulkerPrepReserved.isEmpty()
                    && engine.module.fetchAutoFindShulkerMaterials.get()
                    && !shulkerCraftBlockedInTask
                    && shulkerPrepFindRetries < 6
                    && tryFetchEmptyShulkerFromWarehouse()) {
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
            if (tryAutoFindShulkerMaterialsForPack()) {
                return;
            }
            if (engine.finalPackingMode) {
                engine.finalPackBlocked = true;
                engine.finalPackingMode = false;
                Debug.chat("§e[LitematicaHelper] 备货已完成，但无可用潜影盒，剩余散装材料保留在背包");
                engine.resumePostPackPhase();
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
        if (engine.module.fetchQuickShulkerEnabled.get()) {
            QuickShulkerMode qsMode = engine.module.fetchQuickShulkerMode.get();
            if (engine.quickShulker.canUseMode(qsMode)
                    && engine.quickShulker.tryOpenCarriedShulker(engine.mc, packBoxSlot, qsMode)) {
                packUsingQuickShulker = true;
                engine.sawOpenPacket = false;
                engine.sawContentPacket = false;
                engine.waitTicksLeft = engine.module.fetchResponseTimeoutTicks.get();
                engine.phase = Phase.PACK_QS_WAIT_OPEN;
                engine.updateProgress(isPartialBox
                        ? "§b[LitematicaHelper] §d快捷潜影盒续装未满收集盒..."
                        : "§b[LitematicaHelper] §d快捷潜影盒打开空盒装箱...");
                return;
            }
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
        BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
        boolean placed = isPartialBox
                ? ShulkerBoxUtils.placeFromSlot(engine.mc, packBoxSlot, hit, ShulkerBoxUtils::isNonEmptyShulkerBox)
                : ShulkerBoxUtils.placeEmptyShulker(engine.mc, packBoxSlot, hit);
        if (!placed) {
            engine.badPlacePositions.add(placePos);
            engine.actionCooldown = 2;
            return;
        }
        placedShulkerPos = placePos;
        engine.waitTicksLeft = 15;
        engine.phase = Phase.PACK_PLACE_WAIT;
        engine.updateProgress(
                isPartialBox ? "§b[LitematicaHelper] §d放置未满收集盒中..." : "§b[LitematicaHelper] §d放置空潜影盒中...");
    }

    void tickPackQsWaitOpen() {
        AbstractContainerMenu menu = engine.mc.player.containerMenu;
        if (engine.sawContentPacket && menu != null && menu != engine.mc.player.inventoryMenu) {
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
            BlockPos placePos = hit.getBlockPos().relative(hit.getDirection());
            boolean placed = isPartial
                    ? ShulkerBoxUtils.placeFromSlot(engine.mc, boxSlot, hit, ShulkerBoxUtils::isNonEmptyShulkerBox)
                    : ShulkerBoxUtils.placeEmptyShulker(engine.mc, boxSlot, hit);
            if (!placed) {
                engine.badPlacePositions.add(placePos);
                engine.pauseDueToFullInventory("放置潜影盒失败");
                return;
            }
            placedShulkerPos = placePos;
            engine.waitTicksLeft = 15;
            engine.phase = Phase.PACK_PLACE_WAIT;
        }
    }

    void tickPackPlaceWait() {
        if (placedShulkerPos == null) {
            engine.phase = Phase.PACK_START;
            return;
        }
        if (ShulkerBoxUtils.isShulkerBlockAt(engine.mc, placedShulkerPos)) {
            engine.sawOpenPacket = false;
            engine.sawContentPacket = false;
            engine.waitTicksLeft = engine.module.fetchResponseTimeoutTicks.get();
            engine.phase = Phase.PACK_OPEN_WAIT;
            engine.mc.gameMode.useItemOn(
                    engine.mc.player, InteractionHand.MAIN_HAND, ShulkerBoxUtils.openHitResult(placedShulkerPos));
            return;
        }
        if (--engine.waitTicksLeft <= 0) {
            engine.badPlacePositions.add(placedShulkerPos);
            placedShulkerPos = null;
            engine.phase = Phase.PACK_START;
        }
    }

    void tickPackOpenWait() {
        AbstractContainerMenu menu = engine.mc.player.containerMenu;
        if (engine.sawContentPacket && menu != null && menu != engine.mc.player.inventoryMenu) {
            packMovedInCurrentBox = 0;
            engine.phase = Phase.PACK_MOVE_ITEMS;
            return;
        }
        if (--engine.waitTicksLeft <= 0) {
            RemoteContainerOps.closeSilentContainerIfOpen(engine.mc);
            if (placedShulkerPos != null) {
                engine.badPlacePositions.add(placedShulkerPos);
                engine.shulkerBreakStarted = false;
                engine.shulkerCountBeforeBreak = ShulkerBoxUtils.countAllShulkerBoxes(engine.mc);
                engine.phaseStartTick = engine.mc.level.getGameTime();
                engine.deadlineTick = engine.phaseStartTick + 160L;
                engine.phase = Phase.PACK_BREAK_SHULKER;
            } else {
                engine.phase = Phase.PICK_NEXT;
            }
        }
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
                if (reserved > 0
                        && FetchInventoryHelper.countPlayerItemInMenu(menu, topSize, key) - stack.getCount()
                                < reserved) {
                    continue;
                }
                if (!ShulkerBoxUtils.hasSpaceFor(menu, stack)) {
                    continue;
                }
                engine.mc.gameMode.handleContainerInput(
                        menu.containerId, slotIdx, 0, ContainerInput.QUICK_MOVE, engine.mc.player);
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
        if (packUsingQuickShulker && packTargetSlot >= 0 && packTargetSlot < 36) {
            ItemStack targetBox = engine.mc.player.getInventory().getItem(packTargetSlot);
            engine.qsCloseBeforeContents = targetBox.isEmpty() ? null : targetBox.get(DataComponents.CONTAINER);
        } else {
            engine.qsCloseBeforeContents = null;
        }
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
            engine.qsPostCloseTicksLeft = 14;
            engine.qsPostCloseElapsed = 0;
            engine.phase = Phase.PACK_QS_POST_CLOSE_SYNC;
            return;
        }
        packTargetSlot = -1;
        packTargetIsPartial = false;
        if (placedShulkerPos != null && ShulkerBoxUtils.isShulkerBlockAt(engine.mc, placedShulkerPos)) {
            engine.shulkerBreakStarted = false;
            engine.shulkerCountBeforeBreak = ShulkerBoxUtils.countAllShulkerBoxes(engine.mc);
            engine.phaseStartTick = engine.mc.level.getGameTime();
            engine.deadlineTick = engine.phaseStartTick + 160L;
            engine.phase = Phase.PACK_BREAK_SHULKER;
            engine.updateProgress("§b[LitematicaHelper] §d正在挖回潜影盒...");
            return;
        }
        placedShulkerPos = null;
        continueAfterPackOrDump();
    }

    void tickPackQsPostCloseSync() {
        engine.qsPostCloseElapsed++;
        boolean synced = false;
        if (packTargetSlot >= 0 && packTargetSlot < 36) {
            ItemStack st = engine.mc.player.getInventory().getItem(packTargetSlot);
            ItemContainerContents nowContents = st.isEmpty() ? null : st.get(DataComponents.CONTAINER);
            if (!Objects.equals(nowContents, engine.qsCloseBeforeContents)) {
                synced = true;
            }
        }
        if ((synced && engine.qsPostCloseElapsed >= 2) || --engine.qsPostCloseTicksLeft <= 0) {
            packTargetSlot = -1;
            packTargetIsPartial = false;
            engine.qsCloseBeforeContents = null;
            continueAfterPackOrDump();
        }
    }

    void tickPackBreakShulker() {
        if (placedShulkerPos == null || !ShulkerBoxUtils.isShulkerBlockAt(engine.mc, placedShulkerPos)) {
            beginPickupDroppedShulker();
            return;
        }
        if (engine.mc.level.getGameTime() >= engine.deadlineTick) {
            placedShulkerPos = null;
            engine.pauseDueToFullInventory("挖回已装箱潜影盒超时，请手动检查坐标后继续");
            return;
        }
        BaritoneContainerHelper.selectAndEquipBestTool(engine.mc, placedShulkerPos);
        Direction face = BaritoneContainerHelper.bestBreakFace(engine.mc.player, placedShulkerPos);
        if (!engine.shulkerBreakStarted) {
            engine.shulkerBreakStarted = engine.mc.gameMode.startDestroyBlock(placedShulkerPos, face);
        } else if (!engine.mc.gameMode.continueDestroyBlock(placedShulkerPos, face)) {
            engine.shulkerBreakStarted = engine.mc.gameMode.startDestroyBlock(placedShulkerPos, face);
        }
        ClientUtils.swing(engine.mc.player, InteractionHand.MAIN_HAND);
    }

    private void beginPickupDroppedShulker() {
        if (placedShulkerPos == null) {
            continueAfterPackOrDump();
            return;
        }
        engine.sawDroppedShulkerEntity = false;
        engine.phaseStartTick = engine.mc.level.getGameTime();
        engine.deadlineTick = engine.phaseStartTick + (BaritoneContainerHelper.isBaritoneAvailable() ? 120L : 25L);
        engine.phase = Phase.PACK_PICKUP_SHULKER;
        engine.updateProgress("§b[LitematicaHelper] §d捡取已装箱潜影盒...");
    }

    void tickPackPickupShulker() {
        BlockPos anchor = placedShulkerPos != null ? placedShulkerPos : engine.mc.player.blockPosition();
        ItemEntity drop = BaritoneContainerHelper.findDroppedShulker(engine.mc.level, anchor, 6.0D);
        if (drop != null) {
            engine.sawDroppedShulkerEntity = true;
            if (BaritoneContainerHelper.isBaritoneAvailable()) {
                engine.setBaritoneGoal(new GoalBlockPos(drop.blockPosition()));
            }
            if (engine.mc.level.getGameTime() < engine.deadlineTick) {
                return;
            }
        }
        long now = engine.mc.level.getGameTime();
        boolean pickedUp = ShulkerBoxUtils.countAllShulkerBoxes(engine.mc) > engine.shulkerCountBeforeBreak;
        boolean spawnWindowPassed = now - engine.phaseStartTick >= 15L;
        if (pickedUp || (drop == null && (engine.sawDroppedShulkerEntity || spawnWindowPassed)) || now >= engine.deadlineTick) {
            engine.cancelBaritone();
            placedShulkerPos = null;
            continueAfterPackOrDump();
        }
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
            if (total - st.getCount() < reserved) {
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

    /**
     * 途中可用空潜影盒耗尽且随身散装材料不足时，按「仓库已有空盒 → 随身非空潜影盒合盒材料 → 仓库合盒材料」顺序自动寻找。
     */
    private boolean tryAutoFindShulkerMaterialsForPack() {
        if (!engine.module.fetchAutoFindShulkerMaterials.get()
                || shulkerCraftBlockedInTask
                || shulkerPrepFindRetries >= 6
                || engine.mc.player == null
                || engine.mc.level == null) {
            return false;
        }
        // 优先级 1：先在锁定半径内白名单仓库寻找不与投影材料冲突的已有空潜影盒
        if (tryFetchEmptyShulkerFromWarehouse()) {
            return true;
        }
        boolean needTable = !hasUsableCraftingTableNow();
        int shellsMissing = Math.max(0, 2 - ShulkerBoxUtils.countShulkerShells(engine.mc));
        int chestsHave = ShulkerBoxUtils.countChests(engine.mc);
        boolean needChest = chestsHave < 1;
        int plankEquiv = ShulkerBoxUtils.countPlanks(engine.mc) + ShulkerBoxUtils.countLogs(engine.mc) * 4;
        int planksTotalNeed = (needChest ? 8 : 0) + (needTable ? 4 : 0);
        int planksDeficit = Math.max(0, planksTotalNeed - plankEquiv);
        if (shellsMissing == 0 && planksDeficit == 0) {
            return false;
        }
        if (tryExtractShulkerPrepFromCarried(shellsMissing, needChest, needTable, planksDeficit)) {
            return true;
        }
        return tryFetchShulkerPrepFromWarehouse(shellsMissing, needChest, needTable, plankEquiv);
    }

    private boolean tryFetchEmptyShulkerFromWarehouse() {
        if (engine.mc.level == null
                || engine.mc.player == null
                || engine.lockedAnchorPos == null
                || ChestHistory.INSTANCE == null
                || FetchInventoryHelper.countEmptyMainSlots(engine.mc) < 1) {
            return false;
        }
        ContainerPosition dumpPos = engine.getExcludedDumpChest();
        List<ContainerPosition> candidates = engine.module
                .getWhitelist()
                .queryInRadius(engine.mc.level.dimension(), engine.lockedAnchorPos, engine.lockedRadius);
        List<WarehouseEmptyShulker> emptyList = FetchInventoryIndex.collectWarehouseEmptyShulkers(
                engine.mc,
                candidates,
                pos -> !engine.failedContainers.contains(pos)
                        && (dumpPos == null || !dumpPos.equals(pos))
                        && SelectionChestFinder.isValidOpenableContainer(engine.mc, pos));
        if (emptyList.isEmpty()) {
            return false;
        }

        // 扣除尚未取完的投影潜影盒目标数量，并优先挑选投影未使用的潜影盒颜色
        WarehouseEmptyShulker best = null;
        boolean bestIsSchematicColor = true;
        int bestSpareCount = 0;
        for (WarehouseEmptyShulker item : emptyList) {
            String key = item.cacheKey();
            ActiveGoal mainGoal = engine.goals.get(key);
            int remainingMainNeed = mainGoal != null ? Math.max(0, mainGoal.remaining) : 0;
            int spare = item.count() - remainingMainNeed;
            if (spare <= 0) {
                continue;
            }
            boolean isSchematicColor = mainGoal != null || engine.schematicShulkerReserved.containsKey(key);
            if (best == null
                    || (bestIsSchematicColor && !isSchematicColor)
                    || (bestIsSchematicColor == isSchematicColor && spare > bestSpareCount)) {
                best = item;
                bestIsSchematicColor = isSchematicColor;
                bestSpareCount = spare;
            }
        }
        if (best == null || best.sample() == null) {
            return false;
        }
        String bestKey = best.cacheKey();
        ItemStack sample = best.sample();
        ActiveGoal existing = engine.prepGoals.get(bestKey);
        if (existing != null) {
            existing.requested += 1;
            existing.remaining += 1;
        } else {
            engine.prepGoals.put(
                    bestKey,
                    new ActiveGoal(new FetchGoalRequest(bestKey, sample, ItemMatchUtils.displayLabel(sample), 1)));
        }
        for (ContainerPosition pos : best.containers()) {
            if (!engine.failedContainers.contains(pos) && (dumpPos == null || !dumpPos.equals(pos))) {
                engine.depletedOrFailed.remove(pos);
            }
        }
        engine.packAfterPrepGoals = true;
        shulkerPrepFindRetries++;
        engine.phase = Phase.PICK_NEXT;
        engine.updateProgress(
                "§b[LitematicaHelper] §d空盒不足，前往仓库寻找已有空潜影盒：" + ItemMatchUtils.displayLabel(sample));
        return true;
    }

    private boolean tryExtractShulkerPrepFromCarried(
            int shellsMissing, boolean needChest, boolean needTable, int planksDeficit) {
        if (engine.mc.player == null) {
            return false;
        }
        CarriedPrepMatch found = findBestCarriedPrep(shellsMissing, needChest, needTable, planksDeficit, true);
        if (found == null) {
            // 满包但随身潜影盒里有合盒材料时，先暂丢 1 格腾出空位再提取
            if (FetchInventoryHelper.countEmptyMainSlots(engine.mc) == 0
                    && !tempDropActive
                    && findBestCarriedPrep(shellsMissing, needChest, needTable, planksDeficit, false) != null
                    && ShulkerBoxUtils.findTempDropSlotForCraft(engine.mc, engine.collectedItemKeys, needTable) >= 0) {
                beginTempDropForShulkerCraft(true);
                return true;
            }
            return false;
        }
        shulkerPrepFindRetries++;
        engine.craftController.extractReturnToPack = true;
        int targetReserve = FetchInventoryHelper.countMainInvByKey(engine.mc, found.key()) + found.neededCount();
        engine.shulkerPrepReserved.merge(found.key(), targetReserve, Math::max);
        engine.craftController.startExtractFromCarriedShulker(found.key(), found.invSlot(), found.neededCount());
        engine.updateProgress(
                "§b[LitematicaHelper] §d从随身潜影盒提取合盒材料：" + ItemMatchUtils.displayLabel(found.sample()));
        return true;
    }

    @Nullable
    private CarriedPrepMatch findBestCarriedPrep(
            int shellsMissing,
            boolean needChest,
            boolean needTable,
            int planksDeficit,
            boolean requireInvSpace) {
        CarriedPrepMatch found = null;
        if (shellsMissing > 0) {
            found = findCarriedPrepCandidate(stack -> stack.is(Items.SHULKER_SHELL), shellsMissing, requireInvSpace);
        }
        if (found == null && needChest) {
            found = findCarriedPrepCandidate(stack -> stack.is(Items.CHEST), 1, requireInvSpace);
        }
        if (found == null && needTable) {
            found = findCarriedPrepCandidate(stack -> stack.is(Items.CRAFTING_TABLE), 1, requireInvSpace);
        }
        if (found == null && planksDeficit > 0) {
            found = findCarriedPrepCandidate(stack -> stack.is(ItemTags.PLANKS), planksDeficit, requireInvSpace);
        }
        if (found == null && planksDeficit > 0) {
            found = findCarriedPrepCandidate(
                    stack -> stack.is(ItemTags.LOGS), (planksDeficit + 3) / 4, requireInvSpace);
        }
        return found;
    }

    @Nullable
    private CarriedPrepMatch findCarriedPrepCandidate(
            Predicate<ItemStack> predicate, int neededCount, boolean requireInvSpace) {
        Inventory inv = engine.mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack st = inv.getItem(i);
            if (!ShulkerBoxUtils.isNonEmptyShulkerBox(st)) {
                continue;
            }
            for (ItemStack inside : ShulkerBoxUtils.readShulkerContents(st)) {
                if (inside == null
                        || inside.isEmpty()
                        || ItemMatchUtils.getSlimefunId(inside) != null
                        || !predicate.test(inside)) {
                    continue;
                }
                if (requireInvSpace
                        && FetchInventoryHelper.countEmptyMainSlots(engine.mc) == 0
                        && !FetchInventoryHelper.canMergeIntoMainInv(engine.mc, inside)) {
                    continue;
                }
                String key = ItemMatchUtils.toCacheKey(inside);
                if (!key.isEmpty()
                        && !engine.craftController.exhaustedPrepExtractSlots.contains(
                                WarehouseCraftController.extractExhaustKey(i, key))) {
                    return new CarriedPrepMatch(i, key, inside.copyWithCount(1), Math.max(1, neededCount));
                }
            }
        }
        return null;
    }

    private boolean tryFetchShulkerPrepFromWarehouse(
            int shellsMissing, boolean needChest, boolean needTable, int plankEquiv) {
        if (engine.mc.level == null
                || engine.mc.player == null
                || engine.lockedAnchorPos == null
                || ChestHistory.INSTANCE == null) {
            return false;
        }
        ContainerPosition dumpPos = engine.getExcludedDumpChest();
        List<ContainerPosition> candidates = engine.module
                .getWhitelist()
                .queryInRadius(engine.mc.level.dimension(), engine.lockedAnchorPos, engine.lockedRadius);

        record LooseEntry(String key, ItemStack sample, int count, Set<ContainerPosition> containers) {}
        Map<String, LooseEntry> looseMap = new LinkedHashMap<>();
        Map<String, Integer> looseCounts = new LinkedHashMap<>();
        Map<String, ItemStack> looseSamples = new LinkedHashMap<>();
        Map<String, Set<ContainerPosition>> looseContainers = new LinkedHashMap<>();

        for (ContainerPosition pos : candidates) {
            if (engine.failedContainers.contains(pos)
                    || (dumpPos != null && dumpPos.equals(pos))
                    || !SelectionChestFinder.isValidOpenableContainer(engine.mc, pos)) {
                continue;
            }
            ChestHistory.Entry entry = ChestHistory.INSTANCE.getEntry(pos);
            if (entry == null || entry.getInventory() == null) {
                continue;
            }
            Container inv = entry.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack stack = inv.getItem(i);
                if (stack == null || stack.isEmpty() || ItemMatchUtils.getSlimefunId(stack) != null) {
                    continue;
                }
                if (!(stack.is(Items.SHULKER_SHELL)
                        || stack.is(Items.CHEST)
                        || stack.is(Items.CRAFTING_TABLE)
                        || stack.is(ItemTags.PLANKS)
                        || stack.is(ItemTags.LOGS))) {
                    continue;
                }
                String key = ItemMatchUtils.toCacheKey(stack);
                if (key.isEmpty()) {
                    continue;
                }
                looseCounts.merge(key, stack.getCount(), Integer::sum);
                looseSamples.putIfAbsent(key, stack.copyWithCount(1));
                looseContainers.computeIfAbsent(key, k -> new HashSet<>()).add(pos);
            }
        }
        for (Map.Entry<String, Integer> e : looseCounts.entrySet()) {
            looseMap.put(
                    e.getKey(),
                    new LooseEntry(
                            e.getKey(),
                            looseSamples.get(e.getKey()),
                            e.getValue(),
                            looseContainers.getOrDefault(e.getKey(), Set.of())));
        }
        if (looseMap.isEmpty()) {
            return false;
        }

        // 先尝试优先复用仓库现成箱子/工作台，若空槽不足再退化为纯木板/原木方案以减少占用格子数
        int emptyMainSlots = FetchInventoryHelper.countEmptyMainSlots(engine.mc);
        Map<String, FetchGoalRequest> chosenPlan = planSingleBoxWarehouseFetch(
                shellsMissing, needChest, needTable, plankEquiv, looseCounts, looseSamples, true);
        if (chosenPlan == null || FetchInventoryHelper.countNewSlotsNeeded(engine.mc, chosenPlan) > emptyMainSlots) {
            Map<String, FetchGoalRequest> woodOnlyPlan = planSingleBoxWarehouseFetch(
                    shellsMissing, needChest, needTable, plankEquiv, looseCounts, looseSamples, false);
            if (woodOnlyPlan != null
                    && FetchInventoryHelper.countNewSlotsNeeded(engine.mc, woodOnlyPlan) <= emptyMainSlots) {
                chosenPlan = woodOnlyPlan;
            } else {
                return false;
            }
        }
        if (chosenPlan.isEmpty()) {
            return false;
        }

        for (FetchGoalRequest req : chosenPlan.values()) {
            ActiveGoal existing = engine.prepGoals.get(req.cacheKey());
            if (existing != null) {
                existing.requested += req.amount();
                existing.remaining += req.amount();
            } else {
                engine.prepGoals.put(req.cacheKey(), new ActiveGoal(req));
            }
            int reserveTarget = FetchInventoryHelper.countMainInvByKey(engine.mc, req.cacheKey()) + req.amount();
            engine.shulkerPrepReserved.merge(req.cacheKey(), reserveTarget, Math::max);
            LooseEntry le = looseMap.get(req.cacheKey());
            if (le != null) {
                for (ContainerPosition pos : le.containers()) {
                    if (!engine.failedContainers.contains(pos) && (dumpPos == null || !dumpPos.equals(pos))) {
                        engine.depletedOrFailed.remove(pos);
                    }
                }
            }
        }
        engine.packAfterPrepGoals = true;
        shulkerPrepFindRetries++;
        engine.phase = Phase.PICK_NEXT;
        engine.updateProgress("§b[LitematicaHelper] §d空盒不足，前往仓库寻找合盒材料...");
        return true;
    }

    @Nullable
    private Map<String, FetchGoalRequest> planSingleBoxWarehouseFetch(
            int shellsMissing,
            boolean needChest,
            boolean needTable,
            int plankEquiv,
            Map<String, Integer> looseCounts,
            Map<String, ItemStack> looseSamples,
            boolean allowDirectChestAndTable) {
        Map<String, FetchGoalRequest> plan = new LinkedHashMap<>();
        if (shellsMissing > 0) {
            String shellKey = ItemMatchUtils.toCacheKey(new ItemStack(Items.SHULKER_SHELL));
            if (looseCounts.getOrDefault(shellKey, 0) < shellsMissing) {
                return null;
            }
            ItemStack sample = looseSamples.getOrDefault(shellKey, new ItemStack(Items.SHULKER_SHELL));
            plan.put(shellKey, new FetchGoalRequest(
                    shellKey, sample, ItemMatchUtils.displayLabel(sample), shellsMissing));
        }

        boolean stillNeedChest = needChest;
        boolean stillNeedTable = needTable;
        if (allowDirectChestAndTable) {
            if (stillNeedTable) {
                String tableKey = ItemMatchUtils.toCacheKey(new ItemStack(Items.CRAFTING_TABLE));
                if (looseCounts.getOrDefault(tableKey, 0) >= 1) {
                    ItemStack sample = looseSamples.getOrDefault(tableKey, new ItemStack(Items.CRAFTING_TABLE));
                    plan.put(tableKey, new FetchGoalRequest(
                            tableKey, sample, ItemMatchUtils.displayLabel(sample), 1));
                    stillNeedTable = false;
                }
            }
            if (stillNeedChest) {
                String chestKey = ItemMatchUtils.toCacheKey(new ItemStack(Items.CHEST));
                if (looseCounts.getOrDefault(chestKey, 0) >= 1) {
                    ItemStack sample = looseSamples.getOrDefault(chestKey, new ItemStack(Items.CHEST));
                    plan.put(chestKey, new FetchGoalRequest(
                            chestKey, sample, ItemMatchUtils.displayLabel(sample), 1));
                    stillNeedChest = false;
                }
            }
        }

        int woodNeed = (stillNeedChest ? 8 : 0) + (stillNeedTable ? 4 : 0);
        int woodMissing = Math.max(0, woodNeed - plankEquiv);
        if (woodMissing > 0) {
            List<Map.Entry<String, Integer>> plankEntries = new ArrayList<>();
            List<Map.Entry<String, Integer>> logEntries = new ArrayList<>();
            for (Map.Entry<String, Integer> e : looseCounts.entrySet()) {
                ItemStack s = looseSamples.get(e.getKey());
                if (s == null || e.getValue() <= 0) {
                    continue;
                }
                if (s.is(ItemTags.PLANKS)) {
                    plankEntries.add(e);
                } else if (s.is(ItemTags.LOGS)) {
                    logEntries.add(e);
                }
            }
            // 按库存从多到少优先选同一种木板或原木，尽量只占 1 个背包槽位
            plankEntries.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
            logEntries.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
            for (Map.Entry<String, Integer> e : plankEntries) {
                if (woodMissing <= 0) {
                    break;
                }
                int take = Math.min(e.getValue(), woodMissing);
                ItemStack s = looseSamples.get(e.getKey());
                plan.put(e.getKey(), new FetchGoalRequest(
                        e.getKey(), s, ItemMatchUtils.displayLabel(s), take));
                woodMissing -= take;
            }
            for (Map.Entry<String, Integer> e : logEntries) {
                if (woodMissing <= 0) {
                    break;
                }
                int logsNeeded = (woodMissing + 3) / 4;
                int takeLogs = Math.min(e.getValue(), logsNeeded);
                ItemStack s = looseSamples.get(e.getKey());
                plan.put(e.getKey(), new FetchGoalRequest(
                        e.getKey(), s, ItemMatchUtils.displayLabel(s), takeLogs));
                woodMissing = Math.max(0, woodMissing - takeLogs * 4);
            }
            if (woodMissing > 0) {
                return null;
            }
        }
        return plan;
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

    private void beginTempDropForShulkerCraft(boolean forPrepExtract) {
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
