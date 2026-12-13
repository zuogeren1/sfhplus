package me.aleksilassila.litematica.printer.integration.inventory;

import java.util.List;
import java.util.Map;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

public record MaterialRequest(
        long token,
        List<Item> acceptedItems,
        Item preferredItem,
        int minimumCount,
        Source source,
        boolean emptyShulkerOnly,
        DataComponentPatch requiredComponents,
        Map<Item, Integer> otherReserveMinimums) {
    public boolean hasCustomComponents() {
        return false;
    }

    public boolean accepts(Item item) {
        return false;
    }

    public boolean acceptsStack(ItemStack stack) {
        return false;
    }

    public Item findAvailableItem(LocalPlayer player) {
        return null;
    }

    public enum Source {
        PRINT,
        FILL,
        FLUID,
        MINE,
        COVER,
        BEDROCK,
        PICK_BLOCK,
        OTHER
    }
}
