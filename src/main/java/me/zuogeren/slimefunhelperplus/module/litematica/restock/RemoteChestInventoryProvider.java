package me.zuogeren.slimefunhelperplus.module.litematica.restock;

import me.aleksilassila.litematica.printer.integration.inventory.InventoryProvider;
import me.aleksilassila.litematica.printer.integration.inventory.MaterialRequest;
import me.aleksilassila.litematica.printer.integration.inventory.MaterialReservation;
import me.aleksilassila.litematica.printer.printer.action.ActionPort;
import me.zuogeren.slimefunhelperplus.module.litematica.LitematicaHelperModule;
import org.jetbrains.annotations.Nullable;

/**
 * 挂载进 {@code Litematica-Printer} {@code MaterialRequestCoordinator} 补货链末尾的选区远程取物提供者。
 */
public final class RemoteChestInventoryProvider implements InventoryProvider {
    private static final long PROVIDER_TIMEOUT_TICKS = 160L;

    private final ActionPort actionBroker;

    public RemoteChestInventoryProvider(ActionPort actionBroker) {
        this.actionBroker = actionBroker;
    }

    @Nullable
    private RemoteChestRestockEngine engine() {
        LitematicaHelperModule mod = LitematicaHelperModule.INSTANCE;
        RestockRuntime rt = mod != null ? mod.getRestockRuntime() : null;
        return rt != null ? rt.getEngine() : null;
    }

    @Override
    public String id() {
        return "sfhplus_remote_chest";
    }

    @Override
    public boolean supports(MaterialRequest request) {
        LitematicaHelperModule mod = LitematicaHelperModule.INSTANCE;
        return mod != null
                && mod.isRestockActive()
                && !request.hasCustomComponents()
                && request.source() != MaterialRequest.Source.PICK_BLOCK;
    }

    @Override
    public MaterialReservation request(MaterialRequest request) {
        return request(request, false);
    }

    @Override
    public MaterialReservation request(MaterialRequest request, boolean inventoryChecked) {
        RemoteChestRestockEngine eng = engine();
        if (eng == null) {
            return new MaterialReservation(request.token(), MaterialReservation.State.UNAVAILABLE);
        }
        return eng.beginRequest(actionBroker, request, inventoryChecked);
    }

    @Override
    public MaterialReservation status(MaterialRequest request) {
        RemoteChestRestockEngine eng = engine();
        if (eng == null) {
            return new MaterialReservation(request.token(), MaterialReservation.State.UNAVAILABLE);
        }
        return eng.pollStatus(actionBroker, request);
    }

    @Override
    public long pendingTimeoutTicks() {
        return PROVIDER_TIMEOUT_TICKS;
    }

    @Override
    public boolean blocksPrinterWhilePending() {
        return true;
    }

    @Override
    public void cancelWork() {
        RemoteChestRestockEngine eng = engine();
        if (eng != null) {
            eng.cancelOrReset();
        }
    }

    @Override
    public void reset() {
        cancelWork();
    }
}
