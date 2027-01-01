package me.zuogeren.slimefunhelperplus.module.hotbar;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.OptionalInt;
import me.matl114.accessors.hacks.PlayerInteractionAccess;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.events.impl.MouseScrollAction;
import me.matl114.hacks.CombatTasks;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.MovTasks;
import me.matl114.hacks.modules.combat.AutoTotem;
import me.matl114.hacks.modules.inv.InvExtra;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ScrollWheelHandler;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector2i;

/**
 * 扩展快捷栏的状态机与换手控制器：维护视觉栏位到背包物理行的映射，处理滚轮跨栏、1~9 选槽与切栏热键，
 * 并带防抖延迟执行服务端背包交换（在宿主幽灵手或使用物品期间顺延）。
 */
public final class HotbarController {
    private static final int SLOTS_PER_BAR = 9;
    private static final int TOTAL_ROWS = 4;

    private final HotbarModule module;
    private final Minecraft mc = Minecraft.getInstance();
    private final ScrollWheelHandler scrollWheelHandler = new ScrollWheelHandler();

    /** 下标为 {@link HotbarRowType#initialPhysicalRow()}，值为该行当前实际所在的物理行号 (0..3)。 */
    private final int[] visualRowToPhysicalRow = new int[] {0, 1, 2, 3};

    private HotbarRowType selectedRow = HotbarRowType.HOTBAR;
    private int selectedColumn = 0;

    /** 单格借位模式下记录被借出的热键槽 (0..8) 与对应背包原始槽 (9..35)。 */
    private int borrowedHotbarSlot = -1;
    private int borrowedBackpackInitialSlot = -1;

    /** 延迟防抖任务状态。 */
    private boolean pendingSwap = false;
    private HotbarRowType pendingTargetRow = HotbarRowType.HOTBAR;
    private int pendingTargetColumn = 0;
    private long pendingDeadlineNanos = 0L;

    /** 模块刚开启时从当前原版选中槽对齐一次，避免首次开启高亮位置错位。 */
    private boolean cursorInitialized = false;

    /** 发送本地 Listener 事件时的重入保护标记，防止自己触发的同步被当成外部 1~9 按键。 */
    private boolean internalVanillaSelectGuard = false;

    public HotbarController(HotbarModule module) {
        this.module = module;
    }

    public List<HotbarRowType> displayedRows() {
        List<HotbarRowType> rows = new ArrayList<>(TOTAL_ROWS);
        rows.add(HotbarRowType.HOTBAR);
        if (module.showBottomRow.get()) {
            rows.add(HotbarRowType.BACKPACK_BOTTOM);
        }
        if (module.showMiddleRow.get()) {
            rows.add(HotbarRowType.BACKPACK_MIDDLE);
        }
        if (module.showTopRow.get()) {
            rows.add(HotbarRowType.BACKPACK_TOP);
        }
        return rows;
    }

    public HotbarRowType selectedRow() {
        return selectedRow;
    }

    public int selectedColumn() {
        return selectedColumn;
    }

    /** 根据当前所选行，返回渲染层应高亮显示的栏位（当所选行被临时隐藏时回落到第 1 栏）。 */
    public HotbarRowType effectiveSelectedRow(List<HotbarRowType> displayed) {
        return displayed.contains(selectedRow) ? selectedRow : HotbarRowType.HOTBAR;
    }

    /** 计算某一格在视觉上应当展示的物理槽位下标（0..35）。 */
    public int resolveVisualInventorySlot(HotbarRowType row, int column) {
        HotbarSwitchMode mode = module.switchMode.get();
        if (mode == HotbarSwitchMode.SINGLE_RESTORE
                && borrowedHotbarSlot >= 0
                && borrowedBackpackInitialSlot >= SLOTS_PER_BAR) {
            int baseSlot = row.initialPhysicalRow() * SLOTS_PER_BAR + column;
            if (baseSlot == borrowedHotbarSlot) {
                return borrowedBackpackInitialSlot;
            }
            if (baseSlot == borrowedBackpackInitialSlot) {
                return borrowedHotbarSlot;
            }
            return baseSlot;
        }
        if (mode == HotbarSwitchMode.ROW_SWAP || mode == HotbarSwitchMode.ON_USE_CONFIRM) {
            int physicalRow = visualRowToPhysicalRow[row.initialPhysicalRow()];
            return physicalRow * SLOTS_PER_BAR + column;
        }
        return row.initialPhysicalRow() * SLOTS_PER_BAR + column;
    }

    public ItemStack resolveVisualItem(Inventory inventory, HotbarRowType row, int column) {
        int slot = resolveVisualInventorySlot(row, column);
        if (slot < 0 || slot >= Inventory.INVENTORY_SIZE) {
            return ItemStack.EMPTY;
        }
        return inventory.getItem(slot);
    }

    /**
     * 每帧渲染前同步一次状态：确保模块刚开启时高亮与玩家当前主手槽对齐，
     * 并在未挂起防抖时把外部（如 AutoTotem 强制切槽）改动的物理槽同步到 HUD。
     */
    public void syncCursorForRender(LocalPlayer player) {
        if (player == null) {
            return;
        }
        int vanillaSelected = clampSlot(player.getInventory().getSelectedSlot());
        if (!cursorInitialized) {
            cursorInitialized = true;
            selectedRow = HotbarRowType.HOTBAR;
            selectedColumn = vanillaSelected;
            return;
        }
        if (pendingSwap) {
            return;
        }
        HotbarSwitchMode mode = module.switchMode.get();
        if ((mode == HotbarSwitchMode.ROW_SWAP)
                && visualRowToPhysicalRow[selectedRow.initialPhysicalRow()] == 0) {
            selectedColumn = vanillaSelected;
        } else if (mode == HotbarSwitchMode.SINGLE_RESTORE
                && selectedRow == HotbarRowType.HOTBAR
                && borrowedHotbarSlot < 0) {
            selectedColumn = vanillaSelected;
        } else if (mode == HotbarSwitchMode.SINGLE_KEEP && selectedRow == HotbarRowType.HOTBAR) {
            selectedColumn = vanillaSelected;
        }
    }

    public void onEnable() {
        resetStateOnly();
        if (mc.player != null) {
            selectedRow = HotbarRowType.HOTBAR;
            selectedColumn = clampSlot(mc.player.getInventory().getSelectedSlot());
            cursorInitialized = true;
        }
    }

    public void onDisable() {
        pendingSwap = false;
        restoreBorrowedOrRowsOnDisable();
        resetStateOnly();
    }

    public void onResetWorldOrPlayer() {
        pendingSwap = false;
        resetStateOnly();
        if (mc.player != null) {
            selectedColumn = clampSlot(mc.player.getInventory().getSelectedSlot());
            cursorInitialized = true;
        }
    }

    /** 一键重置视觉映射，直接重新对齐当前真实背包排布（不发任何背包交换包）。 */
    public boolean resetVisualMappingToPhysical() {
        if (!isInGameContext()) {
            return false;
        }
        pendingSwap = false;
        resetIdentityMapping();
        borrowedHotbarSlot = -1;
        borrowedBackpackInitialSlot = -1;
        selectedRow = HotbarRowType.HOTBAR;
        selectedColumn = clampSlot(mc.player.getInventory().getSelectedSlot());
        cursorInitialized = true;
        return true;
    }

    public void onMouseScroll(Event<MouseScrollAction> event) {
        if (!module.isActive() || event.isCancelled()) {
            return;
        }
        if (!isInGameContext()) {
            return;
        }
        if (HostScreens.current(mc) != null || HostScreens.hasOverlay()) {
            return;
        }
        if (mc.player.isSpectator()) {
            return;
        }

        // 无条件接管游戏内滚轮（包括触摸板累积未满 1 格的微滚动），避免原版 ScrollWheelHandler 重复处理
        event.cancel();

        MouseScrollAction scroll = event.context;
        boolean discrete = mc.options.discreteMouseScroll().get();
        double sensitivity = mc.options.mouseWheelSensitivity().get();
        double scaledX = (discrete ? Math.signum(scroll.horizontal()) : scroll.horizontal()) * sensitivity;
        double scaledY = (discrete ? Math.signum(scroll.vertical()) : scroll.vertical()) * sensitivity;
        Vector2i wheelXY = scrollWheelHandler.onMouseScroll(scaledX, scaledY);
        if (wheelXY.x == 0 && wheelXY.y == 0) {
            return;
        }
        int wheel = wheelXY.y == 0 ? -wheelXY.x : wheelXY.y;
        advanceByWheel(wheel);
    }

    /** 响应键盘 1~9 快捷键（由宿主 MinecraftClientEvents 包装的 setSelectedSlot 触发）。 */
    public void onVanillaHotbarSelect(Event<Integer> event) {
        if (internalVanillaSelectGuard || !module.isActive() || event.isCancelled()) {
            return;
        }
        if (!isInGameContext() || mc.player.isSpectator()) {
            return;
        }
        int col = clampSlot(event.context);
        if (module.numberKeysReturnFirstBar.get()) {
            pendingSwap = false;
            selectedRow = HotbarRowType.HOTBAR;
            selectedColumn = col;
            HotbarSwitchMode mode = module.switchMode.get();
            if (mode == HotbarSwitchMode.ROW_SWAP || mode == HotbarSwitchMode.ON_USE_CONFIRM) {
                if (visualRowToPhysicalRow[0] != 0) {
                    if (!executeRowSwapToFront(HotbarRowType.HOTBAR, col)) {
                        scheduleImmediateRetry(HotbarRowType.HOTBAR, col);
                    }
                }
            } else if (mode == HotbarSwitchMode.SINGLE_RESTORE && borrowedHotbarSlot >= 0) {
                if (!returnBorrowedSlot()) {
                    scheduleImmediateRetry(HotbarRowType.HOTBAR, col);
                }
            }
        } else {
            // 留在当前选中栏，仅更新列号；若当前栏还没换进 0..8 则顺便触发一次换手
            selectedColumn = col;
            if (module.switchMode.get() == HotbarSwitchMode.ROW_SWAP
                    && visualRowToPhysicalRow[selectedRow.initialPhysicalRow()] != 0) {
                if (!executeRowSwapToFront(selectedRow, col)) {
                    scheduleImmediateRetry(selectedRow, col);
                }
            }
        }
    }

    /** 在攻击或使用物品前（Minecraft#handleKeybinds 之前）立即冲刷挂起的交换或预选状态。 */
    public void onPreHandleInput() {
        if (!module.isActive() || !isInGameContext() || mc.player.isSpectator()) {
            return;
        }
        if (HostScreens.current(mc) != null || HostScreens.hasOverlay()) {
            return;
        }
        boolean wantAction = mc.options.keyAttack.isDown() || mc.options.keyUse.isDown();
        if (!wantAction) {
            return;
        }
        if (pendingSwap) {
            flushPendingSwap();
            return;
        }
        if (module.switchMode.get() == HotbarSwitchMode.ON_USE_CONFIRM
                && visualRowToPhysicalRow[selectedRow.initialPhysicalRow()] != 0) {
            executeRowSwapToFront(selectedRow, selectedColumn);
        }
    }

    public void tick() {
        if (!module.isActive() || !isInGameContext()) {
            return;
        }
        // 确保所选行被用户勾选取消后，指针能自动回到仍可见的栏位
        List<HotbarRowType> displayed = displayedRows();
        if (!displayed.contains(selectedRow)) {
            selectRowAndColumn(HotbarRowType.HOTBAR, selectedColumn, true);
        }

        if (pendingSwap && System.nanoTime() >= pendingDeadlineNanos) {
            flushPendingSwap();
        }
    }

    public boolean stepDisplayedRow(int delta) {
        if (!module.isActive() || !isInGameContext() || mc.player.isSpectator()) {
            return false;
        }
        if (HostScreens.current(mc) != null || HostScreens.hasOverlay()) {
            return false;
        }
        List<HotbarRowType> ordered = scrollOrderedRows();
        if (ordered.size() <= 1) {
            return false;
        }
        int currentRowIdx = Math.max(0, ordered.indexOf(selectedRow));
        int nextRowIdx = Math.floorMod(currentRowIdx + delta, ordered.size());
        selectRowAndColumn(ordered.get(nextRowIdx), selectedColumn, false);
        return true;
    }

    public void onSwitchModeChanged() {
        if (!isInGameContext()) {
            return;
        }
        pendingSwap = false;
        if (borrowedHotbarSlot >= 0) {
            returnBorrowedSlot();
        }
        if (module.switchMode.get() == HotbarSwitchMode.SINGLE_KEEP && visualRowToPhysicalRow[0] != 0) {
            executeRowSwapToFront(HotbarRowType.HOTBAR, clampSlot(mc.player.getInventory().getSelectedSlot()));
        }
    }

    private void advanceByWheel(int wheel) {
        List<HotbarRowType> ordered = scrollOrderedRows();
        int totalSlots = ordered.size() * SLOTS_PER_BAR;
        int currentRowIdx = Math.max(0, ordered.indexOf(selectedRow));
        int flatIndex = currentRowIdx * SLOTS_PER_BAR + selectedColumn;
        int nextFlatIndex = ScrollWheelHandler.getNextScrollWheelSelection(wheel, flatIndex, totalSlots);
        int nextRowIdx = nextFlatIndex / SLOTS_PER_BAR;
        int nextCol = nextFlatIndex % SLOTS_PER_BAR;
        selectRowAndColumn(ordered.get(nextRowIdx), nextCol, false);
    }

    /** 按当前排版与纵向移动方向返回滚轮遍历的栏位顺序（正序 +1 沿该列表向后移动，反序 -1 向前移动）。 */
    private List<HotbarRowType> scrollOrderedRows() {
        List<HotbarRowType> rows = displayedRows();
        if (module.layoutMode.get() == HotbarLayoutMode.VERTICAL
                && module.verticalDirection.get() == HotbarVerticalDirection.TOP_TO_BOTTOM) {
            Collections.reverse(rows);
        }
        return rows;
    }

    private void selectRowAndColumn(HotbarRowType targetRow, int targetCol, boolean forceImmediate) {
        targetCol = clampSlot(targetCol);
        HotbarSwitchMode mode = module.switchMode.get();

        // 若正停留或回到当前已在主快捷栏的同一行，尊重宿主滚轮事件（AutoEat / AutoTotem）
        if (mode == HotbarSwitchMode.ROW_SWAP && visualRowToPhysicalRow[targetRow.initialPhysicalRow()] == 0) {
            int resolved = dispatchVanillaScrollEvent(targetCol);
            if (resolved < 0) {
                return;
            }
            pendingSwap = false;
            selectedRow = targetRow;
            selectedColumn = resolved;
            applyVanillaSelectedSlot(resolved);
            return;
        }

        if (mode == HotbarSwitchMode.ON_USE_CONFIRM) {
            // 预选模式只在切换第 1 栏自身格子时询问宿主事件；跨栏只移动高亮框
            if (targetRow == HotbarRowType.HOTBAR && visualRowToPhysicalRow[0] == 0) {
                int resolved = dispatchVanillaScrollEvent(targetCol);
                if (resolved < 0) {
                    return;
                }
                targetCol = resolved;
                applyVanillaSelectedSlot(targetCol);
            }
            pendingSwap = false;
            selectedRow = targetRow;
            selectedColumn = targetCol;
            return;
        }

        // 先询问宿主滚轮监听（如 AutoEat 进食中途阻止切换）
        int resolved = dispatchVanillaScrollEvent(targetCol);
        if (resolved < 0) {
            return;
        }
        targetCol = resolved;

        selectedRow = targetRow;
        selectedColumn = targetCol;

        if (mode == HotbarSwitchMode.SINGLE_KEEP) {
            if (targetRow == HotbarRowType.HOTBAR) {
                applyVanillaSelectedSlot(targetCol);
            } else {
                int invSlot = targetRow.initialPhysicalRow() * SLOTS_PER_BAR + targetCol;
                int hotbarSlot = clampSlot(mc.player.getInventory().getSelectedSlot());
                if (executeSingleSlotSwap(invSlot, hotbarSlot)) {
                    selectedRow = HotbarRowType.HOTBAR;
                    selectedColumn = hotbarSlot;
                    applyVanillaSelectedSlot(hotbarSlot);
                }
            }
            return;
        }

        int debounce = forceImmediate ? 0 : Math.max(0, module.debounceMs.get());
        if (debounce == 0) {
            pendingSwap = false;
            if (!executeSwapForMode(mode, targetRow, targetCol)) {
                scheduleImmediateRetry(targetRow, targetCol);
            }
        } else {
            pendingSwap = true;
            pendingTargetRow = targetRow;
            pendingTargetColumn = targetCol;
            pendingDeadlineNanos = System.nanoTime() + debounce * 1_000_000L;
        }
    }

    private void flushPendingSwap() {
        HotbarRowType targetRow = pendingTargetRow;
        int targetCol = pendingTargetColumn;
        HotbarSwitchMode mode = module.switchMode.get();
        if (executeSwapForMode(mode, targetRow, targetCol)) {
            pendingSwap = false;
        }
    }

    private boolean executeSwapForMode(HotbarSwitchMode mode, HotbarRowType targetRow, int targetCol) {
        return switch (mode) {
            case ROW_SWAP -> executeRowSwapToFront(targetRow, targetCol);
            case SINGLE_RESTORE -> executeSingleBorrowToHand(targetRow, targetCol);
            case SINGLE_KEEP, ON_USE_CONFIRM -> true;
        };
    }

    private boolean executeRowSwapToFront(HotbarRowType targetRow, int targetCol) {
        int targetInitialRow = targetRow.initialPhysicalRow();
        int currentPhysicalRow = visualRowToPhysicalRow[targetInitialRow];
        if (currentPhysicalRow == 0) {
            applyVanillaSelectedSlot(targetCol);
            return true;
        }
        if (!canSendInventoryPackets()) {
            return false;
        }
        AbstractContainerMenu handler = InvTasks.getCurrentServerScreenHandler(mc.player);
        Inventory inventory = mc.player.getInventory();
        int holderInitialRow = findInitialRowAtPhysical(0);

        int[] screenSlots = new int[SLOTS_PER_BAR];
        for (int i = 0; i < SLOTS_PER_BAR; i++) {
            int backpackInvSlot = currentPhysicalRow * SLOTS_PER_BAR + i;
            OptionalInt screenSlot = handler.findSlot(inventory, backpackInvSlot);
            if (screenSlot.isEmpty()) {
                return false;
            }
            screenSlots[i] = screenSlot.getAsInt();
        }

        MovTasks.getMovExtra().sendPacketsForInventoryAction();
        for (int i = 0; i < SLOTS_PER_BAR; i++) {
            mc.gameMode.handleContainerInput(
                    handler.containerId, screenSlots[i], i, ContainerInput.SWAP, mc.player);
        }

        if (holderInitialRow >= 0) {
            visualRowToPhysicalRow[holderInitialRow] = currentPhysicalRow;
        }
        visualRowToPhysicalRow[targetInitialRow] = 0;
        applyVanillaSelectedSlot(targetCol);
        return true;
    }

    private boolean executeSingleBorrowToHand(HotbarRowType targetRow, int targetCol) {
        if (targetRow == HotbarRowType.HOTBAR) {
            if (borrowedHotbarSlot >= 0 && !returnBorrowedSlot()) {
                return false;
            }
            applyVanillaSelectedSlot(targetCol);
            return true;
        }
        if (!canSendInventoryPackets()) {
            return false;
        }
        int targetBackpackSlot = targetRow.initialPhysicalRow() * SLOTS_PER_BAR + targetCol;
        int borrowSlot = chooseBorrowHotbarSlot();
        AbstractContainerMenu handler = InvTasks.getCurrentServerScreenHandler(mc.player);
        Inventory inventory = mc.player.getInventory();

        OptionalInt nextTargetScreenSlot = handler.findSlot(inventory, targetBackpackSlot);
        if (nextTargetScreenSlot.isEmpty()) {
            return false;
        }

        MovTasks.getMovExtra().sendPacketsForInventoryAction();
        if (borrowedHotbarSlot >= 0 && borrowedBackpackInitialSlot >= SLOTS_PER_BAR) {
            OptionalInt oldBackScreenSlot = handler.findSlot(inventory, borrowedBackpackInitialSlot);
            if (oldBackScreenSlot.isPresent()) {
                mc.gameMode.handleContainerInput(
                        handler.containerId,
                        oldBackScreenSlot.getAsInt(),
                        borrowedHotbarSlot,
                        ContainerInput.SWAP,
                        mc.player);
            }
            borrowedHotbarSlot = -1;
            borrowedBackpackInitialSlot = -1;
        }

        // 若新目标刚好落在借用槽刚刚还原的那一行同一格，上面的查找索引在 InventoryMenu 中保持不变
        OptionalInt refreshedTargetScreenSlot = handler.findSlot(inventory, targetBackpackSlot);
        if (refreshedTargetScreenSlot.isEmpty()) {
            return false;
        }
        mc.gameMode.handleContainerInput(
                handler.containerId, refreshedTargetScreenSlot.getAsInt(), borrowSlot, ContainerInput.SWAP, mc.player);

        borrowedHotbarSlot = borrowSlot;
        borrowedBackpackInitialSlot = targetBackpackSlot;
        applyVanillaSelectedSlot(borrowSlot);
        return true;
    }

    private boolean executeSingleSlotSwap(int invSlot, int hotbarSlot) {
        if (!canSendInventoryPackets()) {
            return false;
        }
        AbstractContainerMenu handler = InvTasks.getCurrentServerScreenHandler(mc.player);
        OptionalInt screenSlot = handler.findSlot(mc.player.getInventory(), invSlot);
        if (screenSlot.isEmpty()) {
            return false;
        }
        MovTasks.getMovExtra().sendPacketsForInventoryAction();
        mc.gameMode.handleContainerInput(
                handler.containerId, screenSlot.getAsInt(), hotbarSlot, ContainerInput.SWAP, mc.player);
        return true;
    }

    private boolean returnBorrowedSlot() {
        if (borrowedHotbarSlot < 0 || borrowedBackpackInitialSlot < SLOTS_PER_BAR) {
            borrowedHotbarSlot = -1;
            borrowedBackpackInitialSlot = -1;
            return true;
        }
        if (!canSendInventoryPackets()) {
            return false;
        }
        AbstractContainerMenu handler = InvTasks.getCurrentServerScreenHandler(mc.player);
        OptionalInt screenSlot = handler.findSlot(mc.player.getInventory(), borrowedBackpackInitialSlot);
        if (screenSlot.isEmpty()) {
            return false;
        }
        MovTasks.getMovExtra().sendPacketsForInventoryAction();
        mc.gameMode.handleContainerInput(
                handler.containerId, screenSlot.getAsInt(), borrowedHotbarSlot, ContainerInput.SWAP, mc.player);
        borrowedHotbarSlot = -1;
        borrowedBackpackInitialSlot = -1;
        return true;
    }

    private void restoreBorrowedOrRowsOnDisable() {
        if (!canSendInventoryPackets()) {
            return;
        }
        if (borrowedHotbarSlot >= 0) {
            returnBorrowedSlot();
        }
        // 按循环置换拆解把所有对调过的背包行复原：每一步把当前占着物理 0 行的那个槽位“本家”换上来，
        // 于是物理 0 行上的元素直接落回自己原始物理行（4 行最多 5 次交换即可全归位）。
        for (int guard = 0; guard < TOTAL_ROWS + 2; guard++) {
            int holderAtZero = findInitialRowAtPhysical(0);
            if (holderAtZero > 0) {
                int occupantInHolderHome = findInitialRowAtPhysical(holderAtZero);
                if (occupantInHolderHome < 0 || occupantInHolderHome == holderAtZero) {
                    break;
                }
                if (!executeRowSwapToFront(HotbarRowType.byInitialPhysicalRow(occupantInHolderHome), selectedColumn)) {
                    break;
                }
                continue;
            }
            // 第 0 行已回到物理 0，检查是否有另外两行还在互相换位
            int mismatched = -1;
            for (int r = 1; r < TOTAL_ROWS; r++) {
                if (visualRowToPhysicalRow[r] != r) {
                    mismatched = r;
                    break;
                }
            }
            if (mismatched < 0) {
                break;
            }
            if (!executeRowSwapToFront(HotbarRowType.byInitialPhysicalRow(mismatched), selectedColumn)) {
                break;
            }
        }
        if (visualRowToPhysicalRow[0] != 0) {
            executeRowSwapToFront(HotbarRowType.HOTBAR, clampSlot(mc.player.getInventory().getSelectedSlot()));
        }
    }

    private int chooseBorrowHotbarSlot() {
        if (borrowedHotbarSlot >= 0 && borrowedHotbarSlot < SLOTS_PER_BAR) {
            return borrowedHotbarSlot;
        }
        int current = mc.player == null ? 0 : clampSlot(mc.player.getInventory().getSelectedSlot());
        int totemForcedSlot = getAutoTotemForcedSlot();
        if (current != totemForcedSlot) {
            return current;
        }
        for (int i = SLOTS_PER_BAR - 1; i >= 0; i--) {
            if (i != totemForcedSlot) {
                return i;
            }
        }
        return current;
    }

    private static int getAutoTotemForcedSlot() {
        AutoTotem autoTotem = CombatTasks.getAutoTotem();
        if (autoTotem != null && autoTotem.enable.get() && autoTotem.mainHandTotem.get()) {
            int slot = autoTotem.forcedHotbarSlot.get();
            if (slot >= 0 && slot < SLOTS_PER_BAR) {
                return slot;
            }
        }
        return -1;
    }

    private boolean canSendInventoryPackets() {
        if (!isInGameContext() || mc.player.isSpectator()) {
            return false;
        }
        if (HostScreens.current(mc) != null || HostScreens.hasOverlay()) {
            return false;
        }
        // 玩家正在进食/拉弓/举盾，或宿主幽灵手正在该 tick 内临时换手时延后处理，防止抢槽位
        if (mc.player.isUsingItem()) {
            return false;
        }
        InvExtra invExtra = InvExtra.INSTANCE;
        if (invExtra != null && (invExtra.hasPostTickGhostHandCallback() || invExtra.hasNextTickGhostHandCallback())) {
            return false;
        }
        AbstractContainerMenu handler = InvTasks.getCurrentServerScreenHandler(mc.player);
        return handler == mc.player.inventoryMenu && handler.getCarried().isEmpty();
    }

    private int dispatchVanillaScrollEvent(int targetHotbarSlot) {
        Event<Integer> hotbarEvent = new Event<>(targetHotbarSlot, true, true);
        internalVanillaSelectGuard = true;
        try {
            Listener.getPlayerScrollHotBar().handleValue(hotbarEvent);
        } finally {
            internalVanillaSelectGuard = false;
        }
        if (hotbarEvent.isCancelled()) {
            return -1;
        }
        return clampSlot(hotbarEvent.context());
    }

    private void applyVanillaSelectedSlot(int slot) {
        if (mc.player == null || mc.gameMode == null) {
            return;
        }
        int clamped = clampSlot(slot);
        mc.player.getInventory().setSelectedSlot(clamped);
        PlayerInteractionAccess.of(mc.gameMode).syncSelectedHotbar(clamped);
    }

    private void scheduleImmediateRetry(HotbarRowType targetRow, int targetCol) {
        pendingSwap = true;
        pendingTargetRow = targetRow;
        pendingTargetColumn = targetCol;
        pendingDeadlineNanos = System.nanoTime();
    }

    private int findInitialRowAtPhysical(int physicalRow) {
        for (int i = 0; i < TOTAL_ROWS; i++) {
            if (visualRowToPhysicalRow[i] == physicalRow) {
                return i;
            }
        }
        return -1;
    }

    private boolean isInGameContext() {
        return mc.player != null && mc.level != null && mc.gameMode != null;
    }

    private void resetStateOnly() {
        resetIdentityMapping();
        borrowedHotbarSlot = -1;
        borrowedBackpackInitialSlot = -1;
        selectedRow = HotbarRowType.HOTBAR;
        selectedColumn = 0;
        pendingSwap = false;
        pendingTargetRow = HotbarRowType.HOTBAR;
        pendingTargetColumn = 0;
        pendingDeadlineNanos = 0L;
        cursorInitialized = false;
    }

    private void resetIdentityMapping() {
        for (int i = 0; i < TOTAL_ROWS; i++) {
            visualRowToPhysicalRow[i] = i;
        }
    }

    private static int clampSlot(int slot) {
        return Math.max(0, Math.min(SLOTS_PER_BAR - 1, slot));
    }
}
