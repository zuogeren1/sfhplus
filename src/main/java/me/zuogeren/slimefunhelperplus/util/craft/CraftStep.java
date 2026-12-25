package me.zuogeren.slimefunhelperplus.util.craft;

import java.util.List;
import net.minecraft.world.item.ItemStack;

/**
 * 可直接送入 {@link AutoCrafter} 执行的单步合成指令。
 */
public record CraftStep(
        CraftRecipeDef recipe,
        List<ItemStack> gridPattern,
        int craftTimes,
        int expectedOutputs) {}
