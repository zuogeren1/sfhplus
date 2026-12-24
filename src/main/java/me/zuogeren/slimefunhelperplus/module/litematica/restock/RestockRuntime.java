package me.zuogeren.slimefunhelperplus.module.litematica.restock;

import me.matl114.events.Event;
import me.zuogeren.slimefunhelperplus.module.litematica.LitematicaHelperModule;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;

/**
 * {@link LitematicaHelperModule} 托管的打印远程补货运行时。
 *
 * <p>仅在安装 {@code litematica-printer} 时由宿主模块实例化，避免缺失打印机依赖时触发类加载错误。
 */
public final class RestockRuntime {
    private final LitematicaHelperModule owner;
    private final RemoteContainerCache cache = new RemoteContainerCache();
    private final RemoteChestRestockEngine engine;
    private final SelectionContainerScanner scanner;

    public RestockRuntime(LitematicaHelperModule owner) {
        this.owner = owner;
        this.engine = new RemoteChestRestockEngine(owner, this);
        this.scanner = new SelectionContainerScanner(owner, this);
    }

    public boolean isActive() {
        return owner.isRestockActive();
    }

    public boolean isBusy() {
        return engine.isBusy() || scanner.isRunning();
    }

    public RemoteContainerCache getCache() {
        return cache;
    }

    public RemoteChestRestockEngine getEngine() {
        return engine;
    }

    public SelectionContainerScanner getScanner() {
        return scanner;
    }

    public boolean toggleScan() {
        return scanner.toggleScan();
    }

    public boolean clearDimensionCache() {
        return scanner.clearDimensionCache();
    }

    public void onPreSetScreen(Event<Screen> event) {
        engine.onPreSetScreen(event);
        scanner.onPreSetScreen(event);
    }

    public void onOpenScreenPacket(Event<ClientboundOpenScreenPacket> event) {
        engine.onOpenScreenPacket(event);
        scanner.onOpenScreenPacket(event);
    }

    public void onSetContentPacket(Event<ClientboundContainerSetContentPacket> event) {
        engine.onSetContentPacket(event);
        scanner.onSetContentPacket(event);
        if (isActive() && !engine.shouldSuppressScreen() && !scanner.shouldSuppressScreen()) {
            cache.onSetContentPacket(Minecraft.getInstance(), event.context().containerId());
        }
    }

    public void onManualScreenOpened(AbstractContainerScreen<?> screen) {
        if (isActive() && !engine.shouldSuppressScreen() && !scanner.shouldSuppressScreen()) {
            cache.onManualScreenOpened(Minecraft.getInstance(), screen);
        }
    }

    public void onClosePacket(Event<ClientboundContainerClosePacket> event) {
        engine.onClosePacket(event);
        scanner.onClosePacket(event);
    }

    public void onPreTick() {
        engine.onPreTick();
        scanner.onPreTick();
        if (isActive() && !engine.shouldSuppressScreen() && !scanner.shouldSuppressScreen()) {
            cache.onPreTick(Minecraft.getInstance());
        }
    }

    public void onServerJoin() {
        cache.onServerJoin();
    }

    public void onLeaveOrWorldSwitch() {
        engine.onLeaveOrWorldSwitch();
        scanner.onLeaveOrWorldSwitch();
        cache.onLeaveOrWorldSwitch();
    }

    public void onModuleDisabled() {
        engine.onModuleDisabled();
    }
}
