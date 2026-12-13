package fi.dy.masa.litematica.materials;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

public class MaterialCache {
    public static MaterialCache getInstance() {
        return null;
    }

    public ItemStack getRequiredBuildItemForState(BlockState state) {
        return ItemStack.EMPTY;
    }
}
