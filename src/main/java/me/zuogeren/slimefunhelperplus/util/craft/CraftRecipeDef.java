package me.zuogeren.slimefunhelperplus.util.craft;

import java.util.List;
import net.minecraft.world.item.ItemStack;

/**
 * 归一化后的单条合成配方：
 * <ul>
 *   <li>{@code fits2x2=true} 时 {@code slotOptions} 长度为 4（按 2×2 行主序对应槽位 1..4）；
 *   <li>{@code fits2x2=false} 时 {@code slotOptions} 长度为 9（按 3×3 行主序对应槽位 1..9）。
 * </ul>
 */
public record CraftRecipeDef(
        ItemStack output,
        String outputCacheKey,
        boolean fits2x2,
        List<List<ItemStack>> slotOptions) {}
