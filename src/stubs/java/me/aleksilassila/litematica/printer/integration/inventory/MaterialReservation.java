package me.aleksilassila.litematica.printer.integration.inventory;

import net.minecraft.world.item.Item;

public record MaterialReservation(long token, State state, Item selectedItem) {
    public MaterialReservation(long token, State state) {
        this(token, state, null);
    }

    public static MaterialReservation available(MaterialRequest request, Item item) {
        return new MaterialReservation(request.token(), State.AVAILABLE, item);
    }

    public enum State {
        AVAILABLE,
        PENDING,
        UNAVAILABLE,
        CANCELLED
    }
}
