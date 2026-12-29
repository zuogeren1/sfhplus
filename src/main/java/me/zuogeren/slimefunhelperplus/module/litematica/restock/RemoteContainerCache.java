package me.zuogeren.slimefunhelperplus.module.litematica.restock;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import me.matl114.accessors.interfaces.TileInventory;
import me.matl114.hacks.utils.CommonUtils;
import me.matl114.utils.world.ContainerPosition;
import me.zuogeren.slimefunhelperplus.module.litematica.fetch.FetchWhitelistStore;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * {@code PrinterRemoteRestock} 模块专用的本地容器内容缓存。
 *
 * <p>完全独立于宿主 {@code ChestHistory}，扫盒、远程取料同步与清空缓存操作均仅作用在此缓存中，
 * 避免影响或误清宿主原版箱子记录。
 */
public final class RemoteContainerCache {
    public record CachedContainer(
            ContainerPosition position, Container inventory, long updatedAtEpochMs) {}

    private static final int PRUNE_INTERVAL_TICKS = 40;

    private final Map<ContainerPosition, CachedContainer> entries = new ConcurrentHashMap<>();
    private String lastServerKey = "";
    private int pruneCooldown = 0;

    @Nullable
    private ContainerPosition activeManualPos;
    private int activeManualSyncId = -1;
    @Nullable
    private AbstractContainerMenu activeManualMenu;
    private boolean sawManualContent;

    public synchronized void onServerJoin() {
        String serverKey = CommonUtils.getServerName();
        if (!Objects.equals(serverKey, lastServerKey)) {
            entries.clear();
            lastServerKey = serverKey;
        }
        pruneCooldown = 0;
        clearManualTracking();
    }

    public synchronized void onLeaveOrWorldSwitch() {
        pruneCooldown = 0;
        clearManualTracking();
    }

    public boolean contains(@Nullable ContainerPosition pos) {
        return pos != null && entries.containsKey(pos);
    }

    @Nullable
    public CachedContainer get(@Nullable ContainerPosition pos) {
        return pos == null ? null : entries.get(pos);
    }

    public List<CachedContainer> getAllEntries() {
        return new ArrayList<>(entries.values());
    }

    public synchronized void put(@Nullable ContainerPosition pos, @Nullable Container inventory) {
        if (pos == null || inventory == null) {
            return;
        }
        if (lastServerKey.isEmpty()) {
            lastServerKey = CommonUtils.getServerName();
        }
        if (pos.isDouble()) {
            entries.remove(ContainerPosition.ofPosition(pos.getFirst()));
            entries.remove(ContainerPosition.ofPosition(pos.getSecond()));
        }
        entries.put(pos, new CachedContainer(pos, inventory, System.currentTimeMillis()));
    }

    public void updateFromMenu(
            @Nullable ContainerPosition pos, @Nullable AbstractContainerMenu menu, int topSize) {
        if (pos == null || menu == null || topSize <= 0) {
            return;
        }
        put(pos, RemoteContainerOps.snapshotTop(menu, topSize));
    }

    public void remove(@Nullable ContainerPosition pos) {
        if (pos != null) {
            entries.remove(pos);
        }
    }

    public synchronized int clearDimension(@Nullable ResourceKey<Level> dimension) {
        clearManualTracking();
        if (dimension == null) {
            int total = entries.size();
            entries.clear();
            return total;
        }
        int removed = 0;
        var it = entries.entrySet().iterator();
        while (it.hasNext()) {
            ContainerPosition pos = it.next().getKey();
            if (pos != null && dimension.equals(pos.world())) {
                it.remove();
                removed++;
            }
        }
        return removed;
    }

    public synchronized void onManualScreenOpened(
            Minecraft mc, @Nullable AbstractContainerScreen<?> screen) {
        if (mc == null || mc.level == null || !(screen instanceof TileInventory tile) || tile.isVirtual()) {
            clearManualTracking();
            return;
        }
        ContainerPosition pos = tile.getContainerPosition();
        if (pos == null) {
            clearManualTracking();
            return;
        }
        AbstractContainerMenu menu = screen.getMenu();
        this.activeManualPos = pos;
        this.activeManualSyncId = menu.containerId;
        this.activeManualMenu = menu;
        int topSize = RemoteContainerOps.countTopSlots(menu);
        this.sawManualContent = topSize > 0 && hasAnyNonEmptySlot(menu, topSize);
        if (this.sawManualContent) {
            updateFromMenu(pos, menu, topSize);
        }
    }

    public synchronized void onSetContentPacket(Minecraft mc, int containerId) {
        if (activeManualPos == null
                || mc == null
                || mc.player == null
                || containerId == 0
                || containerId != activeManualSyncId) {
            return;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null || menu.containerId != containerId) {
            return;
        }
        int topSize = RemoteContainerOps.countTopSlots(menu);
        if (topSize > 0) {
            this.sawManualContent = true;
            updateFromMenu(activeManualPos, menu, topSize);
        }
    }

    /** 清理当前维度已加载区块内被破坏或单双箱形态已变化的容器缓存，未加载区块与待确认方块保持不动。 */
    public int pruneLoadedContainers(@Nullable Minecraft mc) {
        if (mc == null || mc.level == null || entries.isEmpty()) {
            return 0;
        }
        int removed = 0;
        var it = entries.entrySet().iterator();
        while (it.hasNext()) {
            ContainerPosition pos = it.next().getKey();
            if (FetchWhitelistStore.isConfirmedInvalidInLoadedWorld(mc.level, pos)) {
                it.remove();
                removed++;
            }
        }
        return removed;
    }

    public synchronized void onPreTick(Minecraft mc) {
        if (mc != null && mc.level != null) {
            if (pruneCooldown > 0) {
                pruneCooldown--;
            } else {
                pruneCooldown = PRUNE_INTERVAL_TICKS;
                pruneLoadedContainers(mc);
            }
        }
        if (activeManualPos == null) {
            return;
        }
        if (mc == null || mc.player == null || mc.level == null) {
            clearManualTracking();
            return;
        }
        AbstractContainerMenu tracked = activeManualMenu;
        if (mc.player.containerMenu == tracked) {
            if (tracked != null) {
                int topSize = RemoteContainerOps.countTopSlots(tracked);
                if (topSize > 0) {
                    if (!sawManualContent && hasAnyNonEmptySlot(tracked, topSize)) {
                        sawManualContent = true;
                    }
                    if (sawManualContent) {
                        updateFromMenu(activeManualPos, tracked, topSize);
                    }
                }
            }
            return;
        }
        if (tracked != null) {
            int topSize = RemoteContainerOps.countTopSlots(tracked);
            if (topSize > 0 && (sawManualContent || hasAnyNonEmptySlot(tracked, topSize))) {
                updateFromMenu(activeManualPos, tracked, topSize);
            }
        }
        clearManualTracking();
    }

    private void clearManualTracking() {
        this.activeManualPos = null;
        this.activeManualSyncId = -1;
        this.activeManualMenu = null;
        this.sawManualContent = false;
    }

    private static boolean hasAnyNonEmptySlot(AbstractContainerMenu menu, int topSize) {
        int limit = Math.min(topSize, menu.slots.size());
        for (int i = 0; i < limit; i++) {
            if (!menu.getSlot(i).getItem().isEmpty()) {
                return true;
            }
        }
        return false;
    }
}
