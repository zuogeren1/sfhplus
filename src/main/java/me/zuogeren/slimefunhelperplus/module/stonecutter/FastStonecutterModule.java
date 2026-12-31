package me.zuogeren.slimefunhelperplus.module.stonecutter;

import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import me.matl114.accessors.access.HandledScreenAccess;
import me.matl114.events.Event;
import me.matl114.events.Listener;
import me.matl114.gui.basic.ButtonAction;
import me.matl114.gui.basic.DynamicSubScreenWidget;
import me.matl114.gui.elements.SlotElement;
import me.matl114.hacks.InvTasks;
import me.matl114.hacks.api.BaseModule;
import me.matl114.hacks.api.ModulePath;
import me.zuogeren.slimefunhelperplus.hostgui.HostScreens;
import me.matl114.hacks.utils.HotKeyUtils;
import me.matl114.managers.TaskManagers;
import me.matl114.managers.config.Config;
import me.matl114.managers.config.FlagRef;
import me.matl114.managers.config.KeyBindRef;
import me.matl114.managers.input.MultiKeyBind;
import me.matl114.utils.ScreenUtils;
import me.matl114.utils.algorithms.LimitedSpeedExecutor;
import me.matl114.utils.config.ValueAccessor;
import me.zuogeren.slimefunhelperplus.config.PluginConfig;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.StonecutterScreen;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.SelectableRecipe;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import org.jetbrains.annotations.Nullable;

/**
 * 快捷切石（FastStonecutter）模块。
 *
 * <p>参照宿主 {@code FastCraft} 对工作台的交互方式，在切石机界面内提供「切石 / 锁 / 喷射」按钮、
 * 记住的成品预览图标以及快速切石快捷键；可选开启「连续切完背包全部同类材料」模式，在服务端同步确认后
 * 逐组推进，兼容单人与多人联机及 26.1.2~26.4.1 全版本。
 */
public class FastStonecutterModule extends BaseModule {
    public static FastStonecutterModule INSTANCE;

    private static final Config CONFIG = PluginConfig.get();
    private static final int MAX_BATCH_ROUNDS = 64;
    private static final int MAX_SYNC_WAIT_TICKS = 40;
    private static final int MAX_DISPATCH_WAIT_TICKS = 60;
    private static final int MAX_STALL_TICKS_AFTER_SYNC = 5;

    public final ModulePath root = makePath(CONFIG, "fast-stonecutter");

    public final FlagRef enable = flagBuilder(root.addEnable()).defaultValue(true).build();

    public final KeyBindRef hotkey = moduleEntry(root.addHotkey(), new MultiKeyBind(), root.addEnable())
            .build();

    public final FlagRef dropCut = flagBuilder(root.add("drop-cut")).defaultValue(false).build();

    public final FlagRef cutAllStacks =
            flagBuilder(root.add("cut-all-stacks")).defaultValue(false).build();

    public final KeyBindRef cutHotkey = hotkey(root.add("cut-hotkey"), new MultiKeyBind())
            .registerHotkey(HotKeyUtils.asNonInputHandler(this::cutCurrentScreen))
            .build();

    @Getter
    private boolean lock;

    @Nullable
    private StonecutterRecipeRecord lastRecord;

    private boolean sendingOwnButtonClick;

    @Nullable
    private BatchCutSession batchSession;

    public record StonecutterRecipeRecord(ItemStack inputSample, ItemStack resultDisplay, int lastIndex) {
        public ItemStack displayStack() {
            return resultDisplay.copy();
        }
    }

    private static final class BatchCutSession {
        final StonecutterMenu menu;
        final StonecutterRecipeRecord record;
        final boolean drop;
        int roundsDone;
        int dispatchWaitTicks;
        int waitTicks;
        int ticksSinceSyncWithoutProgress;
        int totalInputBeforeCut;
        boolean roundDispatched;
        boolean syncReceived;

        BatchCutSession(StonecutterMenu menu, StonecutterRecipeRecord record, boolean drop) {
            this.menu = menu;
            this.record = record;
            this.drop = drop;
        }

        void prepareRound() {
            this.roundDispatched = false;
            this.syncReceived = false;
            this.dispatchWaitTicks = 0;
            this.waitTicks = 0;
            this.ticksSinceSyncWithoutProgress = 0;
            this.totalInputBeforeCut = -1;
        }

        void markDispatched(int totalInputBeforeCut) {
            this.totalInputBeforeCut = totalInputBeforeCut;
            this.roundDispatched = true;
            this.waitTicks = 0;
            this.ticksSinceSyncWithoutProgress = 0;
            this.roundsDone++;
        }
    }

    /** 标记本模块挂载在切石机界面上的子容器，便于 26.4.1 窗口缩放重排时防重。 */
    private static final class StonecutterFastWidget extends DynamicSubScreenWidget {
        StonecutterFastWidget(ValueAccessor<Integer> xCoord, ValueAccessor<Integer> yCoord) {
            super(xCoord, yCoord);
        }
    }

    public FastStonecutterModule() {
        super("FastStonecutter");
        bindFlag(enable);
        INSTANCE = this;
    }

    @Override
    public void registerAll() {
        super.registerAll();
        registerListener(
                Listener.getPostInitializeScreen().getChannel(AbstractContainerScreen.class),
                this::onScreenInitialize);
        registerListener(
                Listener.getPostCloseScreen().getChannel(AbstractContainerScreen.class),
                this::onScreenClose);
        registerListener(
                Listener.getPacketPoint().getChannel(ServerboundContainerButtonClickPacket.class),
                this::onButtonClickSend);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundContainerSetContentPacket.class),
                this::onContainerSetContent);
        registerListener(
                Listener.getPacketPostHandlePoint().getChannel(ClientboundContainerSetSlotPacket.class),
                this::onContainerSetSlot);
        registerListener(Listener.getPostGameTick(), this::onPostGameTick);
        registerListener(Listener.getServerLeavePoint(), this::onResetSession);
        registerListener(Listener.getWorldSwitchPoint(), this::onResetSession);
        TaskManagers.getToggleManager()
                .register(TaskManagers.PREFIX_BUTTON_TOGGLE + ".fast-stonecutter-drop-cut", dropCut);
    }

    @Override
    public void onDisableModule() {
        cancelBatchSession();
        super.onDisableModule();
    }

    private void onResetSession(Event<?> event) {
        cancelBatchSession();
    }

    private void onScreenClose(Event<Screen> event) {
        if (event.context instanceof StonecutterScreen) {
            cancelBatchSession();
        }
    }

    private void onScreenInitialize(Event<Screen> event) {
        if (checkNull() || !enable.get()) {
            return;
        }
        if (event.context instanceof StonecutterScreen stonecutterScreen) {
            addStonecutterButtons(stonecutterScreen);
        }
    }

    private void onButtonClickSend(Event<ServerboundContainerButtonClickPacket> event) {
        if (checkNull() || !enable.get() || lock || sendingOwnButtonClick) {
            return;
        }
        ServerboundContainerButtonClickPacket packet = event.context();
        if (packet == null) {
            return;
        }
        if (mc.getConnection() == null || event.getArgs(0) != mc.getConnection().getConnection()) {
            return;
        }
        if (!(HostScreens.current(mc) instanceof StonecutterScreen screen)) {
            return;
        }
        StonecutterMenu menu = screen.getMenu();
        if (menu.containerId != packet.containerId()) {
            return;
        }
        ItemStack input = menu.getSlot(StonecutterMenu.INPUT_SLOT).getItem();
        if (input.isEmpty()) {
            return;
        }
        SelectableRecipe.SingleInputSet<StonecutterRecipe> visible = menu.getVisibleRecipes();
        int buttonId = packet.buttonId();
        if (buttonId < 0 || buttonId >= visible.size()) {
            return;
        }
        if (mc.level == null) {
            return;
        }
        ContextMap ctx = SlotDisplayContext.fromLevel(mc.level);
        ItemStack resultDisplay =
                visible.entries().get(buttonId).recipe().optionDisplay().resolveForFirstStack(ctx);
        if (resultDisplay.isEmpty()) {
            return;
        }
        lastRecord = new StonecutterRecipeRecord(input.copyWithCount(1), resultDisplay.copy(), buttonId);
    }

    private void onContainerSetContent(Event<ClientboundContainerSetContentPacket> event) {
        BatchCutSession session = this.batchSession;
        if (session == null || !session.roundDispatched) {
            return;
        }
        if (event.context.containerId() == session.menu.containerId) {
            session.syncReceived = true;
        }
    }

    private void onContainerSetSlot(Event<ClientboundContainerSetSlotPacket> event) {
        BatchCutSession session = this.batchSession;
        if (session == null || !session.roundDispatched) {
            return;
        }
        if (event.context.getContainerId() == session.menu.containerId
                && event.context.getSlot() == StonecutterMenu.INPUT_SLOT) {
            session.syncReceived = true;
        }
    }

    private void onPostGameTick(Event<LocalPlayer> event) {
        BatchCutSession session = this.batchSession;
        if (session == null) {
            return;
        }
        if (checkNull()
                || !enable.get()
                || mc.gameMode == null
                || !(HostScreens.current(mc) instanceof StonecutterScreen screen)
                || screen.getMenu() != session.menu
                || InvTasks.getCurrentHandler() != session.menu
                || !session.menu.getCarried().isEmpty()) {
            cancelBatchSession();
            return;
        }
        if (!session.roundDispatched) {
            if (++session.dispatchWaitTicks > MAX_DISPATCH_WAIT_TICKS) {
                cancelBatchSession();
            }
            return;
        }
        session.waitTicks++;
        int nowTotal = countMatchingInput(session.menu, session.record.inputSample());
        boolean progressed = session.totalInputBeforeCut >= 0 && nowTotal < session.totalInputBeforeCut;
        if (progressed) {
            if (nowTotal <= 0
                    || session.roundsDone >= MAX_BATCH_ROUNDS
                    || (!session.drop && !hasInventorySpaceFor(session.menu, session.record.resultDisplay()))) {
                cancelBatchSession();
                return;
            }
            session.prepareRound();
            queueSingleRound(session.menu, session.record, true, session.drop, session, false);
            return;
        }
        if (session.syncReceived) {
            if (++session.ticksSinceSyncWithoutProgress >= MAX_STALL_TICKS_AFTER_SYNC) {
                cancelBatchSession();
            }
            return;
        }
        if (session.waitTicks >= MAX_SYNC_WAIT_TICKS) {
            cancelBatchSession();
        }
    }

    private boolean cutCurrentScreen() {
        if (checkNull() || !enable.get()) {
            return false;
        }
        if (HostScreens.current(mc) instanceof StonecutterScreen stonecutterScreen) {
            triggerStonecutterAction(stonecutterScreen, true);
            return true;
        }
        return false;
    }

    public void triggerStonecutterAction(StonecutterScreen screen, boolean doCut) {
        if (checkNull() || mc.gameMode == null || mc.player == null) {
            return;
        }
        // 连续切石运行期间再次点击按钮或按下快捷键视为手动中止
        if (batchSession != null) {
            cancelBatchSession();
            return;
        }
        StonecutterRecipeRecord record = this.lastRecord;
        if (record == null) {
            logI18N("message.module.fast-stonecutter.history-empty");
            return;
        }
        StonecutterMenu menu = screen.getMenu();
        if (InvTasks.getCurrentHandler() != menu) {
            return;
        }
        if (!menu.getCarried().isEmpty()) {
            logI18N("message.module.fast-stonecutter.cursor-not-empty");
            return;
        }
        if (findRecipeIndex(menu, record.inputSample(), record) < 0) {
            logI18N("message.module.fast-stonecutter.recipe-missing");
            return;
        }
        ItemStack inputSlotStack = menu.getSlot(StonecutterMenu.INPUT_SLOT).getItem();
        if (!inputSlotStack.isEmpty() && !ItemStack.isSameItemSameComponents(inputSlotStack, record.inputSample())) {
            if (!hasInventorySpaceFor(menu, inputSlotStack)) {
                logI18N("message.module.fast-stonecutter.input-slot-blocked");
                return;
            }
        }
        if (countMatchingInput(menu, record.inputSample()) <= 0) {
            logI18N("message.module.fast-stonecutter.material-missing");
            return;
        }
        boolean drop = dropCut.get();
        if (doCut && cutAllStacks.get()) {
            BatchCutSession session = new BatchCutSession(menu, record, drop);
            session.prepareRound();
            this.batchSession = session;
            queueSingleRound(menu, record, true, drop, session, true);
        } else {
            queueSingleRound(menu, record, doCut, drop, null, true);
        }
    }

    private void queueSingleRound(
            StonecutterMenu menu,
            StonecutterRecipeRecord record,
            boolean doCut,
            boolean drop,
            @Nullable BatchCutSession session,
            boolean notifyErrors) {
        LimitedSpeedExecutor executor = InvTasks.getClickExecutor();

        // 1. 若输入格占着其他物品，先退回玩家背包
        ItemStack initialInput = menu.getSlot(StonecutterMenu.INPUT_SLOT).getItem();
        if (!initialInput.isEmpty() && !ItemStack.isSameItemSameComponents(initialInput, record.inputSample())) {
            executor.execute(() -> {
                MultiPlayerGameMode gameMode = mc.gameMode;
                LocalPlayer player = mc.player;
                if (gameMode == null || player == null || !isMenuReady(menu, session)) {
                    abortIfSession(session);
                    return false;
                }
                ItemStack current = menu.getSlot(StonecutterMenu.INPUT_SLOT).getItem();
                if (current.isEmpty() || ItemStack.isSameItemSameComponents(current, record.inputSample())) {
                    return false;
                }
                if (!hasInventorySpaceFor(menu, current)) {
                    if (notifyErrors) {
                        logI18N("message.module.fast-stonecutter.input-slot-blocked");
                    }
                    abortIfSession(session);
                    return false;
                }
                gameMode.handleContainerInput(
                        menu.containerId, StonecutterMenu.INPUT_SLOT, 0, ContainerInput.QUICK_MOVE, player);
                return true;
            });
        }

        // 2. 从背包填入或补满同类输入材料到输入格，并选中记住的切石配方
        executor.execute(() -> {
            MultiPlayerGameMode gameMode = mc.gameMode;
            LocalPlayer player = mc.player;
            if (gameMode == null || player == null || !isMenuReady(menu, session)) {
                abortIfSession(session);
                return false;
            }
            ItemStack current = menu.getSlot(StonecutterMenu.INPUT_SLOT).getItem();
            if (!current.isEmpty() && !ItemStack.isSameItemSameComponents(current, record.inputSample())) {
                abortIfSession(session);
                return false;
            }
            boolean clicked = false;
            int safety = 0;
            while (safety++ < 36) {
                ItemStack slot0 = menu.getSlot(StonecutterMenu.INPUT_SLOT).getItem();
                if (!slot0.isEmpty() && slot0.getCount() >= slot0.getMaxStackSize()) {
                    break;
                }
                int sourceSlot = findLargestMatchingInventorySlot(menu, record.inputSample());
                if (sourceSlot < 0) {
                    break;
                }
                int before = slot0.getCount();
                gameMode.handleContainerInput(menu.containerId, sourceSlot, 0, ContainerInput.QUICK_MOVE, player);
                clicked = true;
                int after = menu.getSlot(StonecutterMenu.INPUT_SLOT).getItem().getCount();
                if (after <= before) {
                    break;
                }
            }

            ItemStack filled = menu.getSlot(StonecutterMenu.INPUT_SLOT).getItem();
            if (filled.isEmpty() || !ItemStack.isSameItemSameComponents(filled, record.inputSample())) {
                if (notifyErrors) {
                    logI18N("message.module.fast-stonecutter.material-missing");
                }
                abortIfSession(session);
                return clicked;
            }

            int recipeIndex = findRecipeIndex(menu, filled, record);
            if (recipeIndex < 0) {
                if (notifyErrors) {
                    logI18N("message.module.fast-stonecutter.recipe-missing");
                }
                abortIfSession(session);
                return clicked;
            }
            selectRecipeIndex(menu, recipeIndex);
            return clicked;
        });

        // 3. 若需要批量切石，紧接着触发输出格快移或整组喷射
        if (doCut) {
            executor.execute(() -> {
                MultiPlayerGameMode gameMode = mc.gameMode;
                LocalPlayer player = mc.player;
                if (gameMode == null || player == null || !isMenuReady(menu, session)) {
                    abortIfSession(session);
                    return false;
                }
                ItemStack filled = menu.getSlot(StonecutterMenu.INPUT_SLOT).getItem();
                if (filled.isEmpty() || !ItemStack.isSameItemSameComponents(filled, record.inputSample())) {
                    abortIfSession(session);
                    return false;
                }
                int recipeIndex = findRecipeIndex(menu, filled, record);
                if (recipeIndex < 0) {
                    abortIfSession(session);
                    return false;
                }
                selectRecipeIndex(menu, recipeIndex);
                if (!drop && !hasInventorySpaceFor(menu, record.resultDisplay())) {
                    abortIfSession(session);
                    return false;
                }
                if (session != null) {
                    session.markDispatched(countMatchingInput(menu, record.inputSample()));
                }
                gameMode.handleContainerInput(
                        menu.containerId,
                        StonecutterMenu.RESULT_SLOT,
                        1,
                        drop ? ContainerInput.THROW : ContainerInput.QUICK_MOVE,
                        player);
                return true;
            });
        }
    }

    private boolean isMenuReady(StonecutterMenu menu, @Nullable BatchCutSession session) {
        if (checkNull() || mc.gameMode == null || mc.player == null) {
            return false;
        }
        if (session != null && this.batchSession != session) {
            return false;
        }
        return InvTasks.getCurrentHandler() == menu && menu.getCarried().isEmpty();
    }

    private void abortIfSession(@Nullable BatchCutSession session) {
        if (session != null && this.batchSession == session) {
            cancelBatchSession();
        }
    }

    private void cancelBatchSession() {
        this.batchSession = null;
    }

    private void selectRecipeIndex(StonecutterMenu menu, int recipeIndex) {
        if (mc.player == null || mc.gameMode == null || menu.getSelectedRecipeIndex() == recipeIndex) {
            return;
        }
        sendingOwnButtonClick = true;
        try {
            if (menu.clickMenuButton(mc.player, recipeIndex)) {
                mc.gameMode.handleInventoryButtonClick(menu.containerId, recipeIndex);
            }
        } finally {
            sendingOwnButtonClick = false;
        }
    }

    private int findRecipeIndex(StonecutterMenu menu, ItemStack inputStack, StonecutterRecipeRecord record) {
        if (mc.level == null || inputStack.isEmpty()) {
            return -1;
        }
        SelectableRecipe.SingleInputSet<StonecutterRecipe> recipes = menu.getVisibleRecipes();
        ItemStack currentSlot0 = menu.getSlot(StonecutterMenu.INPUT_SLOT).getItem();
        if (recipes.isEmpty() || !ItemStack.isSameItemSameComponents(currentSlot0, inputStack)) {
            recipes = mc.level.recipeAccess().stonecutterRecipes().selectByInput(inputStack);
        }
        List<SelectableRecipe.SingleInputEntry<StonecutterRecipe>> entries = recipes.entries();
        if (entries.isEmpty()) {
            return -1;
        }
        ContextMap ctx = SlotDisplayContext.fromLevel(mc.level);
        int sameItemFallback = -1;
        for (int i = 0; i < entries.size(); i++) {
            ItemStack candidate = entries.get(i).recipe().optionDisplay().resolveForFirstStack(ctx);
            if (ItemStack.isSameItemSameComponents(candidate, record.resultDisplay())
                    && candidate.getCount() == record.resultDisplay().getCount()) {
                return i;
            }
            if (sameItemFallback < 0 && candidate.is(record.resultDisplay().getItem())) {
                sameItemFallback = i;
            }
        }
        return sameItemFallback;
    }

    private static int findLargestMatchingInventorySlot(StonecutterMenu menu, ItemStack sample) {
        int bestSlot = -1;
        int bestCount = 0;
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.slots.get(i);
            if (!(slot.container instanceof Inventory)) {
                continue;
            }
            ItemStack stack = slot.getItem();
            if (!stack.isEmpty() && ItemStack.isSameItemSameComponents(stack, sample) && stack.getCount() > bestCount) {
                bestCount = stack.getCount();
                bestSlot = i;
                if (bestCount >= stack.getMaxStackSize()) {
                    return bestSlot;
                }
            }
        }
        return bestSlot;
    }

    private static int countMatchingInput(StonecutterMenu menu, ItemStack sample) {
        int total = 0;
        ItemStack slot0 = menu.getSlot(StonecutterMenu.INPUT_SLOT).getItem();
        if (!slot0.isEmpty() && ItemStack.isSameItemSameComponents(slot0, sample)) {
            total += slot0.getCount();
        }
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.slots.get(i);
            if (!(slot.container instanceof Inventory)) {
                continue;
            }
            ItemStack stack = slot.getItem();
            if (!stack.isEmpty() && ItemStack.isSameItemSameComponents(stack, sample)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    private static boolean hasInventorySpaceFor(StonecutterMenu menu, ItemStack sample) {
        if (sample.isEmpty()) {
            return true;
        }
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.slots.get(i);
            if (!(slot.container instanceof Inventory)) {
                continue;
            }
            ItemStack existing = slot.getItem();
            if (existing.isEmpty()) {
                return true;
            }
            if (existing.getCount() < existing.getMaxStackSize()
                    && ItemStack.isSameItemSameComponents(existing, sample)) {
                return true;
            }
        }
        return false;
    }

    private ItemStack getDisplayItemStack() {
        StonecutterRecipeRecord record = this.lastRecord;
        return record != null ? record.displayStack() : new ItemStack(Items.BARRIER);
    }

    private ItemStack getLockItem() {
        return lock ? new ItemStack(Items.BARRIER) : ItemStack.EMPTY;
    }

    private void addStonecutterButtons(StonecutterScreen screen) {
        HandledScreenAccess access = HandledScreenAccess.of(screen);
        List<GuiEventListener> stale = new ArrayList<>();
        for (GuiEventListener child : screen.children()) {
            if (child instanceof StonecutterFastWidget) {
                stale.add(child);
            }
        }
        for (GuiEventListener old : stale) {
            access.removeChildFrom(old);
        }

        // 所有控件相对 (leftPos, topPos) 排布，留在 176x166 面板内空白区，避免遮挡配方表、滚动条、槽位或右侧 JEI
        StonecutterFastWidget subScreen = new StonecutterFastWidget(
                ValueAccessor.ofIgnore(access::getScreenX), ValueAccessor.ofIgnore(access::getScreenY));

        Runnable dropToggle = HotKeyUtils.wrapFlagAsToggle("fast-stonecutter.drop-cut", dropCut);
        ELEMENT_FACTORY
                .createToggleButton(
                        "widget.fast-stonecutter.toggle-drop",
                        ValueAccessor.of(dropCut::get, bl -> {
                            boolean next = Boolean.TRUE.equals(bl);
                            if (next != dropCut.get()) {
                                dropToggle.run();
                            }
                        }),
                        139,
                        13,
                        24,
                        12)
                .addToSub(subScreen);

        ELEMENT_FACTORY
                .createToggleButton(
                        "widget.fast-stonecutter.lock",
                        ValueAccessor.of(() -> lock, bl -> lock = Boolean.TRUE.equals(bl)),
                        100,
                        70,
                        24,
                        12)
                .addToSub(subScreen);

        ELEMENT_FACTORY
                .createExecuteButton(
                        "widget.fast-stonecutter.cut",
                        ButtonAction.run(() -> triggerStonecutterAction(screen, ScreenUtils.hasShiftDown())),
                        126,
                        70,
                        24,
                        12)
                .addToSub(subScreen);

        createElement(
                        new SlotElement(this::getDisplayItemStack).setSlotFrame(false),
                        null,
                        null,
                        153,
                        64,
                        18,
                        18)
                .addToSub(subScreen);

        createElement(
                        new SlotElement(this::getLockItem)
                                .setInSlot(false)
                                .setSlotFrame(false)
                                .setShowItemTooltips(false)
                                .withRenderCondition(v -> isLock()),
                        null,
                        null,
                        153 + 10,
                        64 + 10,
                        7,
                        7)
                .addToSub(subScreen);

        access.addDrawableChildTo(subScreen);
    }
}
