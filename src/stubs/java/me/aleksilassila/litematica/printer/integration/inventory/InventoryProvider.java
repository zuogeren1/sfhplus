package me.aleksilassila.litematica.printer.integration.inventory;

import java.util.function.BooleanSupplier;
import org.jetbrains.annotations.Nullable;

public interface InventoryProvider {
    String id();

    default boolean supportsCarriedBoxFallback() {
        return false;
    }

    default boolean supports(MaterialRequest request) {
        return !request.hasCustomComponents();
    }

    MaterialReservation request(MaterialRequest request);

    default MaterialReservation request(MaterialRequest request, boolean inventoryChecked) {
        return this.request(request);
    }

    default MaterialReservation status(MaterialRequest request) {
        return new MaterialReservation(request.token(), MaterialReservation.State.UNAVAILABLE);
    }

    default long pendingTimeoutTicks() {
        return 80L;
    }

    default boolean isWaitingToStart() {
        return false;
    }

    @Nullable
    default MaterialRequest unsettledDelivery() {
        return null;
    }

    default boolean guardUnopenedPrint(MaterialRequest request, BooleanSupplier stillReachable) {
        return false;
    }

    default boolean blocksPrinterWhilePending() {
        return true;
    }

    default void tick() {}

    default void cancelWork() {
        this.reset();
    }

    default void reset() {}
}
