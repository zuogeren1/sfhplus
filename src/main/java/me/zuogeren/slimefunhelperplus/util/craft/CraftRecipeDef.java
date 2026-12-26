package me.zuogeren.slimefunhelperplus.util.craft;

import java.util.Collections;
import java.util.List;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 归一化后的单条合成配方：
 * <ul>
 *   <li>{@code fits2x2=true} 时 {@code slotOptions} 与 {@code slotTags} 长度为 4（按 2×2 行主序对应槽位 1..4）；
 *   <li>{@code fits2x2=false} 时 {@code slotOptions} 与 {@code slotTags} 长度为 9（按 3×3 行主序对应槽位 1..9）；
 *   <li>{@code slotTags} 记录每个槽位对应的原版物品标签（例如 {@code #minecraft:planks}），精确单品或空槽位为 {@code null}。
 * </ul>
 */
public record CraftRecipeDef(
        ItemStack output,
        String outputCacheKey,
        boolean fits2x2,
        List<List<ItemStack>> slotOptions,
        List<@Nullable TagKey<Item>> slotTags) {

    public CraftRecipeDef(
            ItemStack output,
            String outputCacheKey,
            boolean fits2x2,
            List<List<ItemStack>> slotOptions) {
        this(output, outputCacheKey, fits2x2, slotOptions, emptyTags(slotOptions));
    }

    @Nullable
    public TagKey<Item> slotTag(int index) {
        if (slotTags == null || index < 0 || index >= slotTags.size()) {
            return null;
        }
        return slotTags.get(index);
    }

    private static List<@Nullable TagKey<Item>> emptyTags(@Nullable List<List<ItemStack>> slotOptions) {
        int size = slotOptions == null ? 0 : slotOptions.size();
        return size == 0 ? List.of() : Collections.nCopies(size, null);
    }
}
