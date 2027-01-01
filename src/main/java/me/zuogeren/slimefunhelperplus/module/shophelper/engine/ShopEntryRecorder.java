package me.zuogeren.slimefunhelperplus.module.shophelper.engine;

import java.util.ArrayList;
import java.util.List;
import me.matl114.events.Event;
import me.matl114.events.impl.SlotClickAction;
import me.matl114.utils.Debug;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopHelperModule;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopItemMatcher;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerProfile;
import me.zuogeren.slimefunhelperplus.module.shophelper.ShopServerStore;
import me.zuogeren.slimefunhelperplus.module.shophelper.adapter.DynamicShopAdapter;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/**
 * 服务器商店菜单入口录制与步骤槽位解析器。
 */
public final class ShopEntryRecorder {
    private final Minecraft mc;
    private final ShopHelperModule module;
    private final ShopServerStore store;

    private boolean recordingEntry = false;
    private String recordedEntryCommand = "";
    private final List<ShopServerProfile.RecordedClickStep> recordedSteps = new ArrayList<>();

    public ShopEntryRecorder(Minecraft mc, ShopHelperModule module, ShopServerStore store) {
        this.mc = mc;
        this.module = module;
        this.store = store;
    }

    public boolean isRecordingEntry() {
        return recordingEntry;
    }

    public int getRecordedStepCount() {
        return recordedSteps.size();
    }

    public void toggleRecording(String optionalCommand, boolean engineRunning) {
        if (recordingEntry) {
            stopAndSaveRecording();
            return;
        }
        if (engineRunning) {
            Debug.chat("§e[ShopHelper] 当前有静默任务正在运行，请先 !!shophelper cancel");
            return;
        }
        recordingEntry = true;
        recordedSteps.clear();
        if (optionalCommand != null && !optionalCommand.isBlank()) {
            recordedEntryCommand = normalizeCommand(optionalCommand);
        } else {
            ShopServerProfile profile = store.getCurrentProfile();
            recordedEntryCommand = profile.entryCommand != null && !profile.entryCommand.isBlank()
                    ? profile.entryCommand
                    : module.defaultEntryCommand.get();
        }
        Debug.chat(
                "§a[ShopHelper] 开始录制服务器入口（当前服: "
                        + store.currentServerKey()
                        + "）。请发送打开菜单命令并依次点击到商店首页，完成后再执行 §f!!shophelper record§a 保存。");
    }

    public void stopAndSaveRecording() {
        if (!recordingEntry) {
            return;
        }
        recordingEntry = false;
        ShopServerProfile profile = store.getCurrentProfile();
        profile.entryCommand = normalizeCommand(recordedEntryCommand);
        profile.entrySteps = new ArrayList<>(recordedSteps);
        profile.catalogComplete = false;
        profile.catalogEntrySignature = "";
        store.saveProfile(profile);
        Debug.chat(
                "§a[ShopHelper] 已保存服务器 §f"
                        + profile.serverKey
                        + "§a 的入口路径：命令 §e"
                        + profile.entryCommand
                        + "§a + §e"
                        + profile.entrySteps.size()
                        + "§a 步点击。");
    }

    public void clearRecordedEntry() {
        recordingEntry = false;
        recordedSteps.clear();
        ShopServerProfile profile = store.getCurrentProfile();
        profile.entrySteps.clear();
        profile.entryCommand = "";
        profile.catalogComplete = false;
        profile.catalogEntrySignature = "";
        store.saveProfile(profile);
        Debug.chat("§a[ShopHelper] 已清除服务器 §f" + profile.serverKey + "§a 的入口配置与录制步骤。");
    }

    public void onChatSend(Event<String> event) {
        if (!recordingEntry || mc.player == null) {
            return;
        }
        String text = event.context();
        if (text == null || !text.startsWith("/") || text.startsWith("/!!")) {
            return;
        }
        // 仅当在未打开箱子时输入服务器命令，将其视为新的菜单入口命令
        if (mc.player.containerMenu == mc.player.inventoryMenu) {
            recordedEntryCommand = normalizeCommand(text);
            recordedSteps.clear();
            Debug.chat("§7[ShopHelper] 录制入口命令: §f" + recordedEntryCommand);
        }
    }

    public void onPreClickSlot(AbstractContainerMenu menu, SlotClickAction action, int topSize) {
        if (!recordingEntry) {
            return;
        }
        if (action.slotId() < 0 || action.slotId() >= topSize) {
            return;
        }
        ItemStack stack = menu.getSlot(action.slotId()).getItem();
        String itemId = ShopItemMatcher.getItemId(stack);
        String itemName = ShopItemMatcher.stripColor(stack.getHoverName().getString()).trim();
        recordedSteps.add(new ShopServerProfile.RecordedClickStep(
                action.slotId(), action.button(), topSize, itemId, itemName));
        Debug.chat("§7[ShopHelper] 已记录第 " + recordedSteps.size() + " 步: slot=" + action.slotId());
    }

    public void onLeaveOrWorldSwitch() {
        if (recordingEntry) {
            recordingEntry = false;
            recordedSteps.clear();
        }
    }

    public int resolveRecordedSlot(
            AbstractContainerMenu menu, ShopServerProfile.RecordedClickStep step) {
        int topSize = DynamicShopAdapter.getTopSize(menu);
        if (step.slotIndex >= 0 && step.slotIndex < topSize) {
            ItemStack atSlot = menu.getSlot(step.slotIndex).getItem();
            if (!step.itemIdHint.isEmpty()
                    && ShopItemMatcher.getItemId(atSlot).equals(step.itemIdHint)) {
                return step.slotIndex;
            }
            if (step.itemIdHint.isEmpty() || !atSlot.isEmpty()) {
                // 若位置上有同图标或名字相符，直接复用；否则按提示名称兜底扫一遍
                String currentName =
                        ShopItemMatcher.stripColor(atSlot.getHoverName().getString()).trim();
                if (step.itemNameHint.isEmpty() || currentName.equals(step.itemNameHint)) {
                    return step.slotIndex;
                }
            }
        }
        if (!step.itemNameHint.isEmpty()) {
            for (int i = 0; i < topSize && i < menu.slots.size(); i++) {
                ItemStack stack = menu.getSlot(i).getItem();
                if (stack.isEmpty()) {
                    continue;
                }
                String name = ShopItemMatcher.stripColor(stack.getHoverName().getString()).trim();
                if (name.equals(step.itemNameHint)) {
                    return i;
                }
            }
        }
        return step.slotIndex >= 0 && step.slotIndex < topSize ? step.slotIndex : -1;
    }

    public static String normalizeCommand(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        return trimmed.startsWith("/") ? trimmed : "/" + trimmed;
    }
}
