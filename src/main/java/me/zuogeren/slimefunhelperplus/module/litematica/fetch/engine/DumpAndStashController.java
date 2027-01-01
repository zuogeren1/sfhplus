package me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import me.matl114.utils.Debug;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.engine.MaterialFetchEngine.Phase;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.RemoteContainerOps;
import me.zuogeren.slimefunhelperplus.module.litematica.restock.SelectionChestFinder;
import me.zuogeren.slimefunhelperplus.util.ItemMatchUtils;
import me.zuogeren.slimefunhelperplus.util.ShulkerBoxUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 投影自动收集子控制器：负责已装箱收集盒存入卸货容器、开始前暂存原背包以及结束后逐格还原原位。
 */
final class DumpAndStashController {
    private record StashedSlotRecord(int originalInvSlot, int dumpChestSlot, ItemStack expectedStack) {}

    private final MaterialFetchEngine engine;

    @Nullable
    private ContainerPosition dumpTargetPos;
    private boolean dumpAllowPartial;
    boolean emergencyDumpAttempted;
    private int dumpMovedCount;
    private boolean finalDumpAttempted;

    @Nullable
    private ContainerPosition stashDumpPos;
    private final List<StashedSlotRecord> stashedSlots = new ArrayList<>();
    private final List<StashedSlotRecord> pendingRestoreSlots = new ArrayList<>();
    private int stashedItemCount;
    private int restoredItemCount;
    private int stashOverflowToDumpCount;
    private int stashUnrestoredCount;
    private boolean stashRestoreAttempted;

    DumpAndStashController(MaterialFetchEngine engine) {
        this.engine = engine;
    }

    int getStashedSlotCount() {
        return stashedSlots.size();
    }

    int getRestoredItemCount() {
        return restoredItemCount;
    }

    String getStashPosText() {
        return stashDumpPos != null ? stashDumpPos.getFirst().getPos().toShortString() : "";
    }

    void resetForResume() {
        finalDumpAttempted = false;
        dumpAllowPartial = false;
        emergencyDumpAttempted = false;
        stashRestoreAttempted = false;
    }

    void clearAll() {
        dumpTargetPos = null;
        dumpAllowPartial = false;
        emergencyDumpAttempted = false;
        dumpMovedCount = 0;
        finalDumpAttempted = false;
        stashDumpPos = null;
        stashedSlots.clear();
        pendingRestoreSlots.clear();
        stashedItemCount = 0;
        restoredItemCount = 0;
        stashOverflowToDumpCount = 0;
        stashUnrestoredCount = 0;
        stashRestoreAttempted = false;
    }

    @Nullable
    ContainerPosition getExcludedDumpChest() {
        if (stashDumpPos != null) {
            return stashDumpPos;
        }
        if (engine.mc.level != null
                && (engine.module.fetchDumpEnabled.get() || engine.module.fetchStashInventoryInDump.get())) {
            return engine.module.getWhitelist().getDumpChest(engine.mc.level.dimension());
        }
        return null;
    }

    boolean tryStartFinalDump(boolean fromCraft) {
        if (finalDumpAttempted
                || !engine.module.fetchDumpEnabled.get()
                || !hasPackedShulkerToDump(false)) {
            return false;
        }
        ContainerPosition dumpPos = engine.module.getWhitelist().getDumpChest(engine.mc.level.dimension());
        if (dumpPos == null || !SelectionChestFinder.isValidOpenableContainer(engine.mc, dumpPos)) {
            return false;
        }
        finalDumpAttempted = true;
        engine.craftingReturnAfterPack = fromCraft;
        beginDumpToChest(dumpPos, true);
        return true;
    }

    boolean tryStartStashRestore(boolean fromCraft) {
        if (stashRestoreAttempted || stashedSlots.isEmpty() || stashDumpPos == null) {
            return false;
        }
        stashRestoreAttempted = true;
        engine.craftingReturnAfterPack = fromCraft;
        beginRestoreStashedInventory();
        return true;
    }

    boolean hasPackedShulkerToDump(boolean fullOnly) {
        if (engine.mc.player == null || engine.collectedItemKeys.isEmpty()) {
            return false;
        }
        Set<String> protectedCraftKeys = engine.collectPendingCraftIngredientKeys();
        Inventory inv = engine.mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            if (isDumpableShulker(inv.getItem(i), protectedCraftKeys, fullOnly)) {
                return true;
            }
        }
        return false;
    }

    private boolean isDumpableShulker(ItemStack stack, Set<String> protectedCraftKeys, boolean fullOnly) {
        if (!isPackedCollectedShulker(stack)) {
            return false;
        }
        if (fullOnly && !FetchInventoryHelper.isFullShulkerBox(stack)) {
            return false;
        }
        if (protectedCraftKeys.isEmpty()) {
            return true;
        }
        for (ItemStack inside : ShulkerBoxUtils.readShulkerContents(stack)) {
            if (inside == null || inside.isEmpty()) {
                continue;
            }
            if (protectedCraftKeys.contains(ItemMatchUtils.toCacheKey(inside))) {
                return false;
            }
        }
        return true;
    }

    boolean isPackedCollectedShulker(ItemStack stack) {
        if (!ShulkerBoxUtils.isNonEmptyShulkerBox(stack) || ItemMatchUtils.getSlimefunId(stack) != null) {
            return false;
        }
        List<ItemStack> contents = ShulkerBoxUtils.readShulkerContents(stack);
        if (contents.isEmpty()) {
            return false;
        }
        for (ItemStack inside : contents) {
            if (inside == null || inside.isEmpty()) {
                continue;
            }
            if (!engine.collectedItemKeys.contains(ItemMatchUtils.toCacheKey(inside))) {
                return false;
            }
        }
        return true;
    }

    void beginDumpToChest(ContainerPosition dumpPos, boolean allowPartial) {
        dumpTargetPos = dumpPos;
        dumpAllowPartial = allowPartial;
        dumpMovedCount = 0;
        BlockPos blockPos = engine.pickCloserBlock(dumpPos);
        engine.currentTargetBlock = blockPos;
        if (ContainerApproachOps.tryStartApproach(
                engine,
                dumpPos,
                blockPos,
                Phase.DUMP_ROUTE_APPROACH,
                Phase.DUMP_BARITONE_APPROACH,
                200L,
                false,
                null,
                null,
                "§b[LitematicaHelper] §d前往卸货容器存入潜影盒...",
                () -> beginOpenDumpChest(blockPos))) {
            return;
        }
        dumpTargetPos = null;
        engine.currentTargetBlock = null;
        engine.resumePostPackPhase();
    }

    void tickDumpBaritoneApproach() {
        ContainerApproachOps.tickBaritoneApproach(
                engine,
                dumpTargetPos,
                engine.currentTargetBlock,
                false,
                closer -> {
                    engine.currentTargetBlock = closer;
                    beginOpenDumpChest(closer);
                },
                engine::resumePostPackPhase,
                () -> {
                    dumpTargetPos = null;
                    engine.currentTargetBlock = null;
                    engine.resumePostPackPhase();
                });
    }

    void tickDumpRouteApproach() {
        ContainerApproachOps.tickRouteApproach(
                engine,
                dumpTargetPos,
                engine.currentTargetBlock,
                Phase.DUMP_BARITONE_APPROACH,
                200L,
                "§b[LitematicaHelper] §d传送失败，回退 Baritone 前往卸货容器...",
                0.0D,
                this::beginOpenDumpChest,
                () -> {
                    dumpTargetPos = null;
                    engine.currentTargetBlock = null;
                    engine.resumePostPackPhase();
                });
    }

    private void beginOpenDumpChest(BlockPos blockPos) {
        ContainerApproachOps.beginOpenContainer(engine, blockPos, Phase.DUMP_OPEN_WAIT);
    }

    void tickDumpOpenWait() {
        ContainerApproachOps.tickOpenWait(engine, Phase.DUMP_DEPOSIT_ITEMS, () -> {
            dumpTargetPos = null;
            engine.currentTargetBlock = null;
            engine.resumePostPackPhase();
        });
    }

    void tickDumpDepositItems() {
        AbstractContainerMenu menu = engine.mc.player.containerMenu;
        if (menu == null || menu == engine.mc.player.inventoryMenu) {
            engine.packClosePendingTicks = 0;
            engine.phase = Phase.DUMP_CLOSE_WAIT;
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        Set<String> protectedCraftKeys = engine.collectPendingCraftIngredientKeys();
        for (int slotIdx = topSize; slotIdx < menu.slots.size(); slotIdx++) {
            ItemStack st = menu.getSlot(slotIdx).getItem();
            if (!isDumpableShulker(st, protectedCraftKeys, !dumpAllowPartial)) {
                continue;
            }
            if (!FetchInventoryHelper.containerHasEmptySlot(menu, topSize)) {
                break;
            }
            int beforeCount = st.getCount();
            engine.mc.gameMode.handleContainerInput(
                    menu.containerId, slotIdx, 0, ContainerInput.QUICK_MOVE, engine.mc.player);
            if (menu.getSlot(slotIdx).getItem().getCount() >= beforeCount) {
                continue;
            }
            dumpMovedCount++;
            engine.depositedShulkerCount++;
            engine.actionCooldown = engine.module.fetchPackDelayTicks.get();
            return;
        }
        engine.packClosePendingTicks = 1;
        engine.phase = Phase.DUMP_CLOSE_WAIT;
    }

    void tickDumpCloseWait() {
        ContainerApproachOps.tickCloseWithHistory(engine, dumpTargetPos, () -> {
            if (dumpMovedCount > 0) {
                emergencyDumpAttempted = false;
                engine.updateProgress(
                        "§b[LitematicaHelper] §d已存入卸货容器 §a" + engine.depositedShulkerCount + " §d盒");
            }
            dumpTargetPos = null;
            engine.currentTargetBlock = null;
            engine.resumePostPackPhase();
        });
    }

    // ==================== 开始前暂存原背包至卸货箱 / 结束后取回原位 ====================

    void beginStashInventoryToDump(ContainerPosition dumpPos) {
        stashDumpPos = dumpPos;
        stashedSlots.clear();
        stashedItemCount = 0;
        BlockPos blockPos = engine.pickCloserBlock(dumpPos);
        engine.currentTargetBlock = blockPos;
        if (ContainerApproachOps.tryStartApproach(
                engine,
                dumpPos,
                blockPos,
                Phase.STASH_ROUTE_APPROACH,
                Phase.STASH_BARITONE_APPROACH,
                200L,
                false,
                null,
                null,
                "§b[LitematicaHelper] §d前往卸货容器暂存原背包物品...",
                () -> beginOpenStashChest(blockPos))) {
            return;
        }
        stashDumpPos = null;
        engine.currentTargetBlock = null;
        Debug.chat("§e[LitematicaHelper] 卸货容器超出交互距离且无法前往，本次跳过暂存背包");
    }

    void tickStashBaritoneApproach() {
        ContainerApproachOps.tickBaritoneApproach(
                engine,
                stashDumpPos,
                engine.currentTargetBlock,
                false,
                closer -> {
                    engine.currentTargetBlock = closer;
                    beginOpenStashChest(closer);
                },
                this::finishStashAndBeginFetch,
                () -> {
                    stashDumpPos = null;
                    engine.currentTargetBlock = null;
                    Debug.chat("§e[LitematicaHelper] 前往卸货容器暂存背包超时，跳过暂存继续收集");
                    finishStashAndBeginFetch();
                });
    }

    void tickStashRouteApproach() {
        ContainerApproachOps.tickRouteApproach(
                engine,
                stashDumpPos,
                engine.currentTargetBlock,
                Phase.STASH_BARITONE_APPROACH,
                200L,
                "§b[LitematicaHelper] §d传送失败，回退 Baritone 前往卸货容器暂存背包...",
                0.0D,
                this::beginOpenStashChest,
                () -> {
                    boolean hadTarget = stashDumpPos != null;
                    stashDumpPos = null;
                    engine.currentTargetBlock = null;
                    if (hadTarget) {
                        Debug.chat("§e[LitematicaHelper] 传送至卸货容器暂存背包失败，跳过暂存继续收集");
                    }
                    finishStashAndBeginFetch();
                });
    }

    private void beginOpenStashChest(BlockPos blockPos) {
        ContainerApproachOps.beginOpenContainer(engine, blockPos, Phase.STASH_OPEN_WAIT);
    }

    void tickStashOpenWait() {
        ContainerApproachOps.tickOpenWait(engine, Phase.STASH_DEPOSIT_ITEMS, () -> {
            stashDumpPos = null;
            engine.currentTargetBlock = null;
            Debug.chat("§e[LitematicaHelper] 打开卸货容器暂存背包超时，跳过暂存继续收集");
            finishStashAndBeginFetch();
        });
    }

    void tickStashDepositItems() {
        AbstractContainerMenu menu = engine.mc.player.containerMenu;
        if (menu == null || menu == engine.mc.player.inventoryMenu || stashDumpPos == null) {
            engine.packClosePendingTicks = 0;
            engine.phase = Phase.STASH_CLOSE_WAIT;
            return;
        }
        if (!menu.getCarried().isEmpty()) {
            engine.packClosePendingTicks = 1;
            engine.phase = Phase.STASH_CLOSE_WAIT;
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        // 先暂存主背包（9..35），再暂存快捷栏（0..8）；卸货容器空间有限时优先保留快捷栏常用物品
        for (int pass = 0; pass < 2; pass++) {
            int start = pass == 0 ? 9 : 0;
            int end = pass == 0 ? 36 : 9;
            for (int invSlot = start; invSlot < end; invSlot++) {
                int playerMenuSlot = FetchInventoryHelper.findPlayerMenuSlotForInvIndex(menu, topSize, invSlot);
                if (playerMenuSlot < 0) {
                    continue;
                }
                ItemStack stack = menu.getSlot(playerMenuSlot).getItem();
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                int chestSlot = findEmptyChestSlotForStash(menu, topSize, stack);
                if (chestSlot < 0) {
                    if (!FetchInventoryHelper.containerHasEmptySlot(menu, topSize)) {
                        engine.packClosePendingTicks = 1;
                        engine.phase = Phase.STASH_CLOSE_WAIT;
                        return;
                    }
                    continue;
                }
                ItemStack expected = stack.copy();
                // 使用精确 PICKUP 点放至独立空箱格，避免 QUICK_MOVE 与卸货箱已有同名物品合并而无法无损还原
                engine.mc.gameMode.handleContainerInput(
                        menu.containerId, playerMenuSlot, 0, ContainerInput.PICKUP, engine.mc.player);
                engine.mc.gameMode.handleContainerInput(
                        menu.containerId, chestSlot, 0, ContainerInput.PICKUP, engine.mc.player);
                if (!menu.getCarried().isEmpty()) {
                    engine.mc.gameMode.handleContainerInput(
                            menu.containerId, playerMenuSlot, 0, ContainerInput.PICKUP, engine.mc.player);
                    continue;
                }
                stashedSlots.add(new StashedSlotRecord(invSlot, chestSlot, expected));
                stashedItemCount++;
                if (ShulkerBoxUtils.isShulkerBox(expected)) {
                    decrementSchematicShulkerReservation(
                            ItemMatchUtils.toCacheKey(expected), Math.max(1, expected.getCount()));
                }
                engine.actionCooldown = engine.module.fetchPackDelayTicks.get();
                engine.updateProgress("§b[LitematicaHelper] §d暂存原背包至卸货容器 §7(" + stashedItemCount + " 格)");
                return;
            }
        }
        engine.packClosePendingTicks = 1;
        engine.phase = Phase.STASH_CLOSE_WAIT;
    }

    private int findEmptyChestSlotForStash(AbstractContainerMenu menu, int topSize, ItemStack stack) {
        int limit = Math.min(topSize, menu.slots.size());
        for (int i = 0; i < limit; i++) {
            if (!menu.getSlot(i).getItem().isEmpty()) {
                continue;
            }
            if (!menu.getSlot(i).mayPlace(stack)) {
                continue;
            }
            boolean alreadyUsed = false;
            for (StashedSlotRecord rec : stashedSlots) {
                if (rec.dumpChestSlot() == i) {
                    alreadyUsed = true;
                    break;
                }
            }
            if (!alreadyUsed) {
                return i;
            }
        }
        return -1;
    }

    private void decrementSchematicShulkerReservation(String key, int amount) {
        if (key == null || key.isEmpty() || amount <= 0 || engine.schematicShulkerReserved.isEmpty()) {
            return;
        }
        Integer cur = engine.schematicShulkerReserved.get(key);
        if (cur == null || cur <= 0) {
            return;
        }
        int next = cur - amount;
        if (next <= 0) {
            engine.schematicShulkerReserved.remove(key);
        } else {
            engine.schematicShulkerReserved.put(key, next);
        }
    }

    void tickStashCloseWait() {
        ContainerApproachOps.tickCloseWithHistory(engine, stashDumpPos, () -> {
            engine.currentTargetBlock = null;
            if (stashedSlots.isEmpty()) {
                stashDumpPos = null;
            } else if (FetchInventoryHelper.hasAnyItemInMainInv(engine.mc)) {
                Debug.chat("§e[LitematicaHelper] 卸货容器空间有限，已暂存 " + stashedItemCount + " 格背包物品，其余保留在背包");
            }
            finishStashAndBeginFetch();
        });
    }

    private void finishStashAndBeginFetch() {
        engine.phase = (engine.goals.isEmpty() && engine.prepGoals.isEmpty()) ? Phase.CRAFT_START : Phase.PICK_NEXT;
    }

    void beginRestoreStashedInventory() {
        if (stashDumpPos == null || stashedSlots.isEmpty()) {
            engine.resumePostPackPhase();
            return;
        }
        if (!SelectionChestFinder.isValidOpenableContainer(engine.mc, stashDumpPos)) {
            Debug.chat(String.format(
                    "§e[LitematicaHelper] 卸货容器（%s）当前不可打开，原有 %d 格暂存物品仍在其中，请手动取回",
                    stashDumpPos.getFirst().getPos().toShortString(),
                    stashedSlots.size()));
            stashedSlots.clear();
            engine.resumePostPackPhase();
            return;
        }
        pendingRestoreSlots.clear();
        pendingRestoreSlots.addAll(stashedSlots);
        restoredItemCount = 0;
        stashOverflowToDumpCount = 0;
        stashUnrestoredCount = 0;
        BlockPos blockPos = engine.pickCloserBlock(stashDumpPos);
        engine.currentTargetBlock = blockPos;
        if (ContainerApproachOps.tryStartApproach(
                engine,
                stashDumpPos,
                blockPos,
                Phase.RESTORE_ROUTE_APPROACH,
                Phase.RESTORE_BARITONE_APPROACH,
                200L,
                false,
                null,
                null,
                "§b[LitematicaHelper] §d前往卸货容器取回原背包物品...",
                () -> beginOpenRestoreChest(blockPos))) {
            return;
        }
        Debug.chat(String.format(
                "§e[LitematicaHelper] 无法返回卸货容器（%s）取回原背包物品，共 %d 格仍在容器内，请手动取回",
                stashDumpPos.getFirst().getPos().toShortString(),
                stashedSlots.size()));
        stashedSlots.clear();
        engine.currentTargetBlock = null;
        engine.resumePostPackPhase();
    }

    void tickRestoreBaritoneApproach() {
        ContainerApproachOps.tickBaritoneApproach(
                engine,
                stashDumpPos,
                engine.currentTargetBlock,
                false,
                closer -> {
                    engine.currentTargetBlock = closer;
                    beginOpenRestoreChest(closer);
                },
                engine::resumePostPackPhase,
                () -> {
                    Debug.chat(String.format(
                            "§e[LitematicaHelper] 返回卸货容器（%s）超时，原有 %d 格暂存物品仍在其中，请手动取回",
                            stashDumpPos.getFirst().getPos().toShortString(),
                            stashedSlots.size()));
                    stashedSlots.clear();
                    engine.currentTargetBlock = null;
                    engine.resumePostPackPhase();
                });
    }

    void tickRestoreRouteApproach() {
        ContainerApproachOps.tickRouteApproach(
                engine,
                stashDumpPos,
                engine.currentTargetBlock,
                Phase.RESTORE_BARITONE_APPROACH,
                200L,
                "§b[LitematicaHelper] §d传送失败，回退 Baritone 前往卸货容器取回原背包...",
                0.0D,
                this::beginOpenRestoreChest,
                () -> {
                    if (stashDumpPos != null) {
                        Debug.chat(String.format(
                                "§e[LitematicaHelper] 传送回卸货容器（%s）失败，原有 %d 格暂存物品仍在其中，请手动取回",
                                stashDumpPos.getFirst().getPos().toShortString(),
                                stashedSlots.size()));
                        stashedSlots.clear();
                        engine.currentTargetBlock = null;
                    }
                    engine.resumePostPackPhase();
                });
    }

    private void beginOpenRestoreChest(BlockPos blockPos) {
        ContainerApproachOps.beginOpenContainer(engine, blockPos, Phase.RESTORE_OPEN_WAIT);
    }

    void tickRestoreOpenWait() {
        ContainerApproachOps.tickOpenWait(engine, Phase.RESTORE_TAKE_ITEMS, () -> {
            if (stashDumpPos != null && !stashedSlots.isEmpty()) {
                Debug.chat(String.format(
                        "§e[LitematicaHelper] 打开卸货容器（%s）取回原背包超时，共 %d 格仍在容器内，请手动取回",
                        stashDumpPos.getFirst().getPos().toShortString(),
                        stashedSlots.size()));
            }
            stashedSlots.clear();
            pendingRestoreSlots.clear();
            engine.currentTargetBlock = null;
            engine.resumePostPackPhase();
        });
    }

    void tickRestoreTakeItems() {
        AbstractContainerMenu menu = engine.mc.player.containerMenu;
        if (menu == null || menu == engine.mc.player.inventoryMenu) {
            engine.packClosePendingTicks = 0;
            engine.phase = Phase.RESTORE_CLOSE_WAIT;
            return;
        }
        if (!menu.getCarried().isEmpty() || pendingRestoreSlots.isEmpty()) {
            engine.packClosePendingTicks = 1;
            engine.phase = Phase.RESTORE_CLOSE_WAIT;
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        Set<Integer> pendingOrigSlots = new HashSet<>();
        for (StashedSlotRecord rec : pendingRestoreSlots) {
            pendingOrigSlots.add(rec.originalInvSlot());
        }

        // 1. 先把占着待还原原位的收集盒/收集物挪到非原位空槽，让原位腾空便于精准归位
        int freeUnreservedMenuSlot =
                FetchInventoryHelper.findEmptyPlayerMenuSlot(menu, topSize, pendingOrigSlots, false);
        if (freeUnreservedMenuSlot >= 0) {
            for (StashedSlotRecord rec : pendingRestoreSlots) {
                int origMenuSlot = FetchInventoryHelper.findPlayerMenuSlotForInvIndex(
                        menu, topSize, rec.originalInvSlot());
                if (origMenuSlot >= 0 && !menu.getSlot(origMenuSlot).getItem().isEmpty()) {
                    engine.mc.gameMode.handleContainerInput(
                            menu.containerId, origMenuSlot, 0, ContainerInput.PICKUP, engine.mc.player);
                    engine.mc.gameMode.handleContainerInput(
                            menu.containerId, freeUnreservedMenuSlot, 0, ContainerInput.PICKUP, engine.mc.player);
                    engine.actionCooldown = engine.module.fetchPackDelayTicks.get();
                    return;
                }
            }
        }

        // 2. 将原位已空的暂存物品直接精准放回原本槽位
        for (int idx = 0; idx < pendingRestoreSlots.size(); idx++) {
            StashedSlotRecord rec = pendingRestoreSlots.get(idx);
            int origMenuSlot =
                    FetchInventoryHelper.findPlayerMenuSlotForInvIndex(menu, topSize, rec.originalInvSlot());
            if (origMenuSlot >= 0 && menu.getSlot(origMenuSlot).getItem().isEmpty()) {
                int chestSlot = resolveStashedChestSlot(menu, topSize, rec);
                pendingRestoreSlots.remove(idx);
                if (chestSlot < 0) {
                    stashUnrestoredCount++;
                    return;
                }
                engine.mc.gameMode.handleContainerInput(
                        menu.containerId, chestSlot, 0, ContainerInput.PICKUP, engine.mc.player);
                engine.mc.gameMode.handleContainerInput(
                        menu.containerId, origMenuSlot, 0, ContainerInput.PICKUP, engine.mc.player);
                if (!menu.getCarried().isEmpty()) {
                    engine.mc.gameMode.handleContainerInput(
                            menu.containerId, chestSlot, 0, ContainerInput.PICKUP, engine.mc.player);
                    stashUnrestoredCount++;
                    return;
                }
                restoredItemCount++;
                engine.actionCooldown = engine.module.fetchPackDelayTicks.get();
                engine.updateProgress("§b[LitematicaHelper] §d取回原背包物品归位 §7("
                        + restoredItemCount + "/" + stashedItemCount + ")");
                return;
            }
        }

        // 3. 此时背包 36 格已全满且待还原项原位均被占用：若占位物为本次收集盒/收集物，则与卸货槽互换以保证原物归位
        StashedSlotRecord rec = pendingRestoreSlots.removeFirst();
        int origMenuSlot =
                FetchInventoryHelper.findPlayerMenuSlotForInvIndex(menu, topSize, rec.originalInvSlot());
        int chestSlot = resolveStashedChestSlot(menu, topSize, rec);
        if (origMenuSlot < 0 || chestSlot < 0) {
            stashUnrestoredCount++;
            return;
        }
        ItemStack occupant = menu.getSlot(origMenuSlot).getItem();
        boolean occupantCanSwapToDump = (isPackedCollectedShulker(occupant)
                        || (!ShulkerBoxUtils.isShulkerBox(occupant)
                                && engine.collectedItemKeys.contains(ItemMatchUtils.toCacheKey(occupant))))
                && menu.getSlot(chestSlot).mayPlace(occupant);
        if (!occupantCanSwapToDump) {
            stashUnrestoredCount++;
            return;
        }
        engine.mc.gameMode.handleContainerInput(
                menu.containerId, chestSlot, 0, ContainerInput.PICKUP, engine.mc.player);
        engine.mc.gameMode.handleContainerInput(
                menu.containerId, origMenuSlot, 0, ContainerInput.PICKUP, engine.mc.player);
        if (!menu.getCarried().isEmpty()) {
            engine.mc.gameMode.handleContainerInput(
                    menu.containerId, chestSlot, 0, ContainerInput.PICKUP, engine.mc.player);
        }
        restoredItemCount++;
        stashOverflowToDumpCount++;
        engine.actionCooldown = engine.module.fetchPackDelayTicks.get();
        engine.updateProgress("§b[LitematicaHelper] §d取回原背包物品归位 §7("
                + restoredItemCount + "/" + stashedItemCount + ")");
    }

    private int resolveStashedChestSlot(
            AbstractContainerMenu menu, int topSize, StashedSlotRecord rec) {
        int limit = Math.min(topSize, menu.slots.size());
        ItemStack expected = rec.expectedStack();
        int preferred = rec.dumpChestSlot();
        if (preferred >= 0 && preferred < limit) {
            ItemStack cur = menu.getSlot(preferred).getItem();
            if (!cur.isEmpty()
                    && ItemStack.isSameItemSameComponents(cur, expected)
                    && cur.getCount() == expected.getCount()) {
                return preferred;
            }
        }
        Set<Integer> claimedByOthers = new HashSet<>();
        for (StashedSlotRecord other : pendingRestoreSlots) {
            if (other != rec && other.dumpChestSlot() >= 0 && other.dumpChestSlot() < limit) {
                ItemStack cur = menu.getSlot(other.dumpChestSlot()).getItem();
                if (!cur.isEmpty() && ItemStack.isSameItemSameComponents(cur, other.expectedStack())) {
                    claimedByOthers.add(other.dumpChestSlot());
                }
            }
        }
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < limit; i++) {
                if (claimedByOthers.contains(i)) {
                    continue;
                }
                ItemStack cur = menu.getSlot(i).getItem();
                if (cur.isEmpty() || !ItemStack.isSameItemSameComponents(cur, expected)) {
                    continue;
                }
                if (pass == 0 && cur.getCount() != expected.getCount()) {
                    continue;
                }
                return i;
            }
        }
        return -1;
    }

    void tickRestoreCloseWait() {
        ContainerApproachOps.tickCloseWithHistory(engine, stashDumpPos, () -> {
            stashedSlots.clear();
            pendingRestoreSlots.clear();
            engine.currentTargetBlock = null;
            if (stashOverflowToDumpCount > 0) {
                Debug.chat("§e[LitematicaHelper] 原背包已归位，因背包空间不足有 "
                        + stashOverflowToDumpCount + " 格已收集物品/潜影盒暂存在卸货容器内");
            }
            if (stashUnrestoredCount > 0) {
                Debug.chat("§e[LitematicaHelper] 有 " + stashUnrestoredCount + " 格原暂存物品未能自动取回，请检查卸货容器");
            }
            engine.resumePostPackPhase();
        });
    }
}
